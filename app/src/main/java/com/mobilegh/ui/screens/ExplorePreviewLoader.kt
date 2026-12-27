package com.mobilegh.ui.screens

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import com.mobilegh.data.ApiException
import com.mobilegh.data.BrowseCache
import com.mobilegh.data.BrowseSlot
import com.mobilegh.data.MediaProxy
import com.mobilegh.data.Net
import com.mobilegh.data.Repo
import com.mobilegh.data.browseKey
import com.mobilegh.data.repoGroup
import com.mobilegh.nav.LocalNav
import com.mobilegh.nav.Pager
import com.mobilegh.ui.components.Images
import com.mobilegh.nav.retain
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

// 当前屏幕的请求不必等待后台预取或动态页的仓库元数据。
private val visibleReads = Semaphore(3)
private val nearbyReads = Semaphore(1)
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

    if (!current()) return
    try {
        val html = visibleReads.withPermit {
            // 首屏常会占满并发名额。排到时再检查卡片是否仍在附近，避免慢网下直接漏掉下一排。
            if (!current() || prefetchAllowed?.invoke() == false) return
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

    suspend fun prefetch(repo: Repo, slot: BrowseSlot<ExplorePreview>, allowed: () -> Boolean): ExplorePreview? =
        withRead(repo, slot, allowed) { read ->
            read.job.join()
            read.value.value
        }

    // 预取中的卡片滚进视口后接手同一个任务，避免重新下载和解析。
    private suspend fun <T> withRead(
        repo: Repo, slot: BrowseSlot<ExplorePreview>, allowed: (() -> Boolean)?, use: suspend (Read) -> T,
    ): T {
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
            return use(read)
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

/** 首页和瀑布流只提前准备一排。两张卡片独立读取，慢的 README 不阻塞另一张封面。 */
private suspend fun ExploreReads.prepareRow(
    context: Context, row: List<Repo>, coverPixels: Int?, firstRow: Boolean = false,
    onScreen: Boolean = false, active: () -> Boolean,
) = coroutineScope {
    for (repo in row) {
        if (repo.isPrivate || repo.owner.login.isBlank() || repo.name.isBlank() || Net.isPrivate(repo.owner.login, repo.name)) continue
        val slot = explorePreviewSlot(repo) ?: continue
        val version = slot.version()
        launch {
            // 同一个项目只占一个预取名额。读取 README 期间网络或账号可能已经切换。
            var reserved = false
            fun allowed(): Boolean {
                if (!active() || !slot.current() || slot.version() != version || Net.isPrivate(repo.owner.login, repo.name)) return false
                if (onScreen) return true
                if (reserved) return RepoPrefetch.canPrefetch(context)
                reserved = RepoPrefetch.allowNetwork(context, directory = false)
                return reserved
            }
            val preview = if (firstRow) prefetch(repo, slot, ::allowed) else nearbyReads.withPermit {
                if (!active()) return@launch
                prefetch(repo, slot, ::allowed)
            }
            val url = preview?.cover ?: return@launch
            if (coverPixels == null || preview.pushedAt != repo.pushedAt || MediaProxy.hasExpiredToken(url)) return@launch
            // 预取和可见卡片共享同一尺寸、下载及解码任务，离开时释放当前读者。
            if (!isExploreGif(url) && allowed()) Images.prepareExploreCover(url, coverPixels, firstRow)
        }
    }
}

@Composable
internal fun PrepareExploreCovers(feed: ExploreRecommendations, onScreen: Boolean = false, active: () -> Boolean) {
    val context = LocalContext.current
    val reads = rememberExploreReads()
    val count = if (LocalConfiguration.current.screenWidthDp < 300) 1 else 2
    val pixels = exploreCoverPixels()
    LaunchedEffect(feed, reads, count, pixels, onScreen) {
        val row = feed.awaitFirstRow(count)
        if (!active()) return@LaunchedEffect
        val prepare = launch {
            reads.prepareRow(context, row, pixels, firstRow = true, onScreen = onScreen, active = active)
        }
        // 首排滚出屏幕后，仅保留仍被可见卡片使用的请求。
        val monitor = launch {
            snapshotFlow { active() }.first { !it }
            prepare.cancel()
        }
        prepare.join()
        monitor.cancel()
    }
}

/** 列表和瀑布流只在停稳时计算一次可见仓库。短滑保留当前卡片，持续滚动时停止旧任务。 */
@Composable
internal fun rememberExploreViewport(
    pager: Pager<Repo>, state: Any, covers: Boolean = false, visibleIds: () -> List<Long>?,
): State<Set<Long>> {
    val context = LocalContext.current
    val reads = rememberExploreReads()
    val nav = LocalNav.current
    val pixels = if (covers) exploreCoverPixels() else null
    val visible = remember(pager, state) { mutableStateOf(emptySet<Long>()) }
    RepoPrefetch.Metadata(state, pager) {
        val id = if (nav.top === nav.root) visibleIds()?.firstOrNull() else null
        if (id == null || pager.refreshing) null else pager.items.firstOrNull { it.id == id }
    }
    LaunchedEffect(pager, state, pixels) {
        snapshotFlow {
            if (nav.top !== nav.root) null else visibleIds()?.let { Triple(it, pager.items.size, pager.refreshing) }
        }.collectLatest { viewport ->
            if (viewport == null) {
                if (nav.top === nav.root) delay(120)
                visible.value = emptySet()
                return@collectLatest
            }
            val ids = viewport.first
            visible.value = ids.toSet()
            val anchor = ids.lastOrNull() ?: return@collectLatest
            if (viewport.third) return@collectLatest
            delay(240)
            val start = pager.items.indexOfFirst { it.id == anchor }
            if (start < 0) return@collectLatest
            val row = listOfNotNull(pager.items.getOrNull(start + 1), pager.items.getOrNull(start + 2))
            reads.prepareRow(context, row, pixels) {
                nav.top === nav.root && !pager.refreshing && visibleIds() != null
            }
        }
    }
    return visible
}
