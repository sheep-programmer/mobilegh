package com.mobilegh.ui.screens

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalContext
import com.mobilegh.data.ApiException
import com.mobilegh.data.BrowseCache
import com.mobilegh.data.BrowseSlot
import com.mobilegh.data.MediaProxy
import com.mobilegh.data.Net
import com.mobilegh.data.Repo
import com.mobilegh.data.browseKey
import com.mobilegh.data.repoGroup
import com.mobilegh.nav.Pager
import com.mobilegh.nav.retain
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

// 当前屏幕的请求不必等待后台预取或动态页的仓库元数据。
private val visibleReads = Semaphore(4)
private val previewParser = Dispatchers.Default.limitedParallelism(2)

internal fun explorePreviewSlot(repo: Repo) = BrowseCache.slot<ExplorePreview>(
    repoGroup(repo.owner.login, repo.name),
    browseKey("explore-preview-v1", repo.id, repo.defaultBranch),
    freshMs = 10 * 60_000L,
)

internal suspend fun loadExplorePreview(
    repo: Repo,
    slot: BrowseSlot<ExplorePreview>,
    prefetchAllowed: (() -> Boolean)? = null,
    display: (ExplorePreview?) -> Unit,
) {
    val owner = repo.owner.login
    val name = repo.name
    if (repo.isPrivate || Net.isPrivate(owner, name)) return
    val version = slot.version()
    fun current() = slot.current() && slot.version() == version && !Net.isPrivate(owner, name)
    val stored = slot.peek() ?: slot.takeIf { it.mayHaveSnapshot() }?.read()
    if (!current()) return
    val changed = stored != null && stored.data.pushedAt != repo.pushedAt
    val expiredCover = MediaProxy.hasExpiredToken(stored?.data?.cover.orEmpty())
    if (stored != null) {
        display(if (expiredCover) stored.data.copy(cover = null) else stored.data)
        if (!slot.stale(stored) && !changed && !expiredCover) return
    }

    // 旧版本只有 README 全文缓存。直接用它补出摘要，不等网络回包。
    val readme = readmeSlot(owner, name, null) ?: return
    val saved = readme.peek() ?: readme.takeIf { it.mayHaveSnapshot() }?.read()
    if (!current()) return
    suspend fun parse(html: String?) = if (html == null) ExplorePreview(pushedAt = repo.pushedAt)
        else withContext(previewParser) { explorePreview(repo, html) }

    val cachedHtml = saved?.data?.html
    val refresh = changed || expiredCover
    val fallback = if (saved != null && !refresh && (stored == null || saved.savedAt > stored.savedAt)) {
        val result = parse(cachedHtml)
        if (!current()) return
        display(result)
        if (!readme.stale(saved)) {
            slot.save(result, version)
            return
        }
        result
    } else stored?.data

    if (!current() || prefetchAllowed?.invoke() == false) return
    try {
        val html = visibleReads.withPermit {
            if (!current()) return
            defaultReadmeHtml(owner, name, force = refresh)
        }
        val result = if (!refresh && html != null && html === cachedHtml && fallback != null) fallback else parse(html)
        if (current()) {
            slot.save(result, version)
            display(result)
        }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        if (current() && error is ApiException && (error.code == 401 || error.code == 410 ||
                error.code == 403 && error.kind == ApiException.Kind.Unavailable)) {
            slot.save(ExplorePreview(pushedAt = repo.pushedAt), version)
            display(null)
        }
        // 临时断网或 GitHub 限流时保留上次摘要。
    }
}

/** 列表和瀑布流交接时保留正在加载的卡片。最后一个观察者离开后，短暂等待再取消。 */
internal class ExploreReads(private val scope: CoroutineScope) {
    private data class Key(val slot: String, val version: Long, val pushedAt: String?)
    private class Read(initial: ExplorePreview?) {
        val value = mutableStateOf(initial)
        var readers = 0
        var visible = 0
        var release: Job? = null
        lateinit var job: Job
        fun running() = ::job.isInitialized && job.isActive
    }
    private val reads = mutableMapOf<Key, Read>()

    suspend fun observe(repo: Repo, slot: BrowseSlot<ExplorePreview>, display: suspend (ExplorePreview?) -> Unit) {
        withRead(repo, slot, null) { read -> snapshotFlow { read.value.value }.collect { display(it) } }
    }

    suspend fun prefetch(repo: Repo, slot: BrowseSlot<ExplorePreview>, allowed: () -> Boolean) {
        withRead(repo, slot, allowed) { read -> read.job.join() }
    }

    // 预取中的卡片滚进视口后接手同一个任务，避免重新下载和解析。
    private suspend fun withRead(
        repo: Repo, slot: BrowseSlot<ExplorePreview>, allowed: (() -> Boolean)?, use: suspend (Read) -> Unit,
    ) {
        val key = Key(slot.key, slot.version(), repo.pushedAt)
        val read = reads.getOrPut(key) { Read(slot.peek()?.data) }
        read.release?.cancel()
        if (allowed == null) read.visible++
        if (read.readers++ == 0 && !read.running()) {
            read.job = scope.launch {
                loadExplorePreview(repo, slot, prefetchAllowed = {
                    read.visible > 0 || (read.readers > 0 && allowed?.invoke() == true)
                }) { read.value.value = it }
            }
        }
        try {
            use(read)
        } finally {
            if (allowed == null) read.visible--
            if (--read.readers == 0) {
                read.release = scope.launch {
                    if (read.job.isActive) delay(180)
                    if (read.readers == 0 && reads[key] === read) {
                        reads.remove(key)
                        read.job.cancel()
                    }
                }
            }
        }
    }
}

@Composable
internal fun rememberExploreReads() = retain("explore-active-reads") { ExploreReads(it.scope) }

/** 列表和瀑布流只在停稳时计算一次可见仓库。滚动过程中保留当前卡片，不为路过的项目发请求。 */
@Composable
internal fun rememberExploreViewport(
    pager: Pager<Repo>, state: Any, visibleIds: () -> List<Long>?,
): State<Set<Long>> {
    val context = LocalContext.current
    val reads = rememberExploreReads()
    val visible = remember(pager, state) { mutableStateOf(emptySet<Long>()) }
    RepoPrefetch.Metadata(state, pager) {
        val id = visibleIds()?.firstOrNull()
        if (id == null || pager.refreshing) null else pager.items.firstOrNull { it.id == id }
    }
    LaunchedEffect(pager, state) {
        snapshotFlow {
            visibleIds()?.let { Triple(it, pager.items.size, pager.refreshing) }
        }.collectLatest { viewport ->
            if (viewport == null) return@collectLatest
            val ids = viewport.first
            visible.value = ids.toSet()
            val anchor = ids.lastOrNull() ?: return@collectLatest
            if (viewport.third) return@collectLatest
            delay(240)
            val start = pager.items.indexOfFirst { it.id == anchor }
            if (start < 0) return@collectLatest
            for (index in start + 1..start + 2) {
                val repo = pager.items.getOrNull(index) ?: break
                if (repo.isPrivate || repo.owner.login.isBlank() || repo.name.isBlank()) continue
                val slot = explorePreviewSlot(repo) ?: continue
                reads.prefetch(repo, slot) {
                    visibleReads.availablePermits >= 2 && RepoPrefetch.allowNetwork(context, directory = false)
                }
            }
        }
    }
    return visible
}
