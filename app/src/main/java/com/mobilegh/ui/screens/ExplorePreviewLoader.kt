package com.mobilegh.ui.screens

import android.content.Context
import android.os.SystemClock
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.asAndroidBitmap
import com.mobilegh.data.ApiException
import com.mobilegh.data.BrowseCache
import com.mobilegh.data.BrowseSlot
import com.mobilegh.data.ExploreThumbnails
import com.mobilegh.data.ImageFetch
import com.mobilegh.data.MediaProxy
import com.mobilegh.data.Net
import com.mobilegh.data.Repo
import com.mobilegh.data.bool
import com.mobilegh.data.browseKey
import com.mobilegh.data.repoGroup
import com.mobilegh.data.str
import com.mobilegh.nav.LocalNav
import com.mobilegh.nav.Pager
import com.mobilegh.nav.Tab
import com.mobilegh.ui.components.Images
import com.mobilegh.nav.retain
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

// 当前屏幕的请求不必等待后台预取或动态页的仓库元数据。
private val visibleReads = Semaphore(3)
private val nearbyReads = Semaphore(1)
// 在登记共享下载前限流。可见卡片不需要等尚未启动的预取。
private val nearbyCovers = Semaphore(3)
private val previewParser = Dispatchers.Default.limitedParallelism(2)

internal fun explorePreviewSlot(repo: Repo) = BrowseCache.slot<ExplorePreview>(
    repoGroup(repo.owner.login, repo.name),
    browseKey("explore-preview-v1", repo.id, repo.defaultBranch),
    freshMs = 10 * 60_000L,
)

private suspend fun BrowseSlot<ExplorePreview>.cachedPreview() = peek() ?: takeIf { mayHaveSnapshot() }?.read()

internal suspend fun loadExplorePreview(
    repo: Repo,
    slot: BrowseSlot<ExplorePreview>,
    prefetchAllowed: (() -> Boolean)? = null,
    batches: ExploreCoverBatches? = null,
    allowIndividual: (() -> Boolean)? = null,
    display: (ExplorePreview?) -> Unit,
) {
    val owner = repo.owner.login
    val name = repo.name
    if (repo.isPrivate || repo.visibility == "internal" || Net.isPrivate(owner, name)) return
    val version = slot.version()
    fun current() = slot.current() && slot.version() == version && !Net.isPrivate(owner, name)
    val stored = slot.cachedPreview()
    if (!current()) return
    val changed = stored != null && stored.data.pushedAt != repo.pushedAt
    val expiredCover = MediaProxy.hasExpiredToken(stored?.data?.cover.orEmpty())
    if (stored != null) {
        display(if (expiredCover) stored.data.copy(cover = null, alternate = null) else stored.data)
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
        var custom: String? = null
        // 已有全文继续使用原来的缓存校验。只有摘要的卡片过期后仍可批量更新。
        if (saved == null && !expiredCover && batches?.eligible(repo) == true) {
            val node = batches.node(repo) { current() && prefetchAllowed?.invoke() != false }
            if (!current()) return
            if (node?.bool("isPrivate") == true && node.str("nameWithOwner").equals("$owner/$name", true)) {
                Net.markPrivate("$owner/$name")
                return
            }
            if (node != null) {
                val result = withContext(previewParser) {
                    try {
                        exploreNodePreview(repo, node)
                    } catch (_: IllegalArgumentException) {
                        null
                    }
                }
                if (result != null) {
                    if (current()) {
                        slot.save(result, version)
                        display(result)
                    }
                    return
                }
                // README 文件名不同或内容被截断时，已验证的项目海报可先显示，全文继续加载。
                if (!current()) return
                custom = customExploreCover(repo, node)
                if (custom != null && (fallback?.cover == null || expiredCover)) {
                    display(ExplorePreview(text = fallback?.text, cover = custom, pushedAt = repo.pushedAt))
                }
            }
        }
        // 只为远处的项目补齐批量索引，缺项等进入图片窗口后再单独读取。
        if (allowIndividual?.invoke() == false) return
        val html = visibleReads.withPermit {
            // 首屏常会占满并发名额。排到时再检查卡片是否仍在附近，避免慢网下直接漏掉下一排。
            if (!current() || (allowIndividual ?: prefetchAllowed)?.invoke() == false) return
            defaultReadmeHtml(owner, name, force = refresh)
        }
        val parsed = if (!refresh && html != null && html === cachedHtml && fallback != null) fallback else parse(html)
        val result = when {
            custom == null || parsed.cover == custom -> parsed
            parsed.cover == null -> parsed.copy(cover = custom)
            else -> parsed.copy(alternate = parsed.alternate ?: custom)
        }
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

/** 刷到过的卡片不再占用预读名额。跳过的卡片仍保留一分钟，限制连续跳转的额外流量。 */
internal class ExploreLookahead {
    private val unseen = mutableMapOf<Long, Long>()

    fun visible(ids: List<Long>) {
        for (id in ids) unseen.remove(id)
    }

    fun reserve(id: Long, now: Long): Boolean {
        unseen.values.removeAll { now - it >= 60_000 }
        if (id in unseen) return true
        if (unseen.size >= EXPLORE_COVER_BATCH) return false
        unseen[id] = now
        return true
    }
}

/** 列表和瀑布流交接时保留正在加载的卡片。最后一个观察者离开后，短暂等待再取消。 */
internal class ExploreReads(private val scope: CoroutineScope) {
    private data class Key(val slot: String, val version: Long, val pushedAt: String?)
    private class Reader(val allowed: (() -> Boolean)?, val indexOnly: Boolean)
    private class Read(initial: ExplorePreview?) {
        val value = mutableStateOf(initial)
        val readers = mutableSetOf<Reader>()
        val visible get() = readers.any { it.allowed == null }
        var skipped = false
        fun permitted(individual: Boolean): Boolean {
            val ok = visible || readers.any { (!individual || !it.indexOnly) && it.allowed?.invoke() == true }
            skipped = !ok
            return ok
        }
        var release: Job? = null
        lateinit var job: Job
        fun running() = ::job.isInitialized && job.isActive
    }
    private val reads = mutableMapOf<Key, Read>()
    private val batches = ExploreCoverBatches(scope, visibleReads)
    val lookahead = ExploreLookahead()

    fun canBatch(repo: Repo) = batches.eligible(repo)

    // 首页和探索页共用探索标签的生命周期。首帧测量较慢时也不能中断已经发出的下载。
    private var warmRow: Job? = null

    fun warmFirstRow(keep: () -> Boolean, prepare: suspend () -> Unit) {
        stopWarming()
        warmRow = scope.launch {
            val worker = launch { prepare() }
            val monitor = launch {
                snapshotFlow { keep() }.first { !it }
                worker.cancel()
            }
            worker.join()
            monitor.cancel()
        }
    }

    fun stopWarming() {
        warmRow?.cancel()
        warmRow = null
    }

    suspend fun observe(repo: Repo, slot: BrowseSlot<ExplorePreview>, display: suspend (ExplorePreview?) -> Unit) {
        withRead(repo, slot, null) { read -> snapshotFlow { read.value.value }.collect { display(it) } }
    }

    suspend fun prefetch(
        repo: Repo, slot: BrowseSlot<ExplorePreview>, indexOnly: Boolean = false, allowed: () -> Boolean,
    ): ExplorePreview? =
        withRead(repo, slot, allowed, indexOnly) { read ->
            read.job.join()
            read.value.value
        }

    // 预取中的卡片滚进视口后接手同一个任务，避免重新下载和解析。
    private suspend fun <T> withRead(
        repo: Repo, slot: BrowseSlot<ExplorePreview>, allowed: (() -> Boolean)?,
        indexOnly: Boolean = false, use: suspend (Read) -> T,
    ): T {
        val key = Key(slot.key, slot.version(), repo.pushedAt)
        val read = reads.getOrPut(key) { Read(slot.peek()?.data) }
        read.release?.cancel()
        val reader = Reader(allowed, indexOnly)
        read.readers.add(reader)
        if (!read.running() && (read.readers.size == 1 || !indexOnly && read.skipped)) {
            read.skipped = false
            read.job = scope.launch {
                loadExplorePreview(repo, slot, batches = batches,
                    prefetchAllowed = { read.permitted(individual = false) },
                    allowIndividual = { read.permitted(individual = true) },
                ) { read.value.value = it }
                if (read.value.value == null && read.visible) {
                    read.value.value = ExplorePreview(pushedAt = repo.pushedAt)
                }
            }
        }
        try {
            return use(read)
        } finally {
            read.readers.remove(reader)
            if (read.readers.isEmpty()) {
                read.release = scope.launch {
                    if (read.job.isActive) delay(180)
                    if (read.readers.isEmpty() && reads[key] === read) {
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

/** 首页只预热首排，探索页按可见范围预读。 */
private suspend fun ExploreReads.prepareRow(
    context: Context, row: List<Repo>, coverPixels: Int?, firstRow: Boolean = false,
    onScreen: Boolean = false, indexOnly: Boolean = false, active: () -> Boolean,
) = coroutineScope {
    for (repo in row) {
        if (repo.isPrivate || repo.visibility == "internal" || repo.owner.login.isBlank() || repo.name.isBlank() ||
            Net.isPrivate(repo.owner.login, repo.name)) continue
        val slot = explorePreviewSlot(repo) ?: continue
        val version = slot.version()
        launch {
            // 同一个项目只占一个预取名额。读取 README 期间网络或账号可能已经切换。
            var reserved = false
            fun allowed(): Boolean {
                if (!active() || !slot.current() || slot.version() != version || Net.isPrivate(repo.owner.login, repo.name)) return false
                if (onScreen) return true
                if (reserved) return RepoPrefetch.canPrefetch(context)
                reserved = if (!firstRow && coverPixels != null) {
                    RepoPrefetch.canPrefetch(context) && lookahead.reserve(repo.id, SystemClock.elapsedRealtime())
                } else RepoPrefetch.allowNetwork(context, directory = false)
                return reserved
            }
            // 仓库没有新推送时，先用已知地址准备封面。卡片进入视口再按原策略校验过期的 README。
            val known = if (coverPixels != null && (repo.pushedAt != null || indexOnly)) {
                slot.cachedPreview()?.data?.takeIf {
                    it.cover != null && it.pushedAt == repo.pushedAt && !MediaProxy.hasExpiredToken(it.cover)
                }
            } else null
            if (!active() || !slot.current() || slot.version() != version) return@launch
            if (indexOnly) {
                if (known == null && canBatch(repo)) prefetch(repo, slot, indexOnly = true, allowed = ::allowed)
                return@launch
            }
            val preview = known ?: if (firstRow || coverPixels != null && canBatch(repo)) prefetch(repo, slot, allowed = ::allowed) else nearbyReads.withPermit {
                if (!active()) return@launch
                prefetch(repo, slot, allowed = ::allowed)
            }
            val url = preview?.cover ?: return@launch
            if (coverPixels == null || preview.pushedAt != repo.pushedAt || MediaProxy.hasExpiredToken(url)) return@launch
            if (checkedCover(url, coverPixels) != null) return@launch
            val thumbnail = ExploreThumbnails.key(repo, slot, url, ImageFetch.version(url))
            if (thumbnail != null) {
                if (thumbnail.cachedCover() != null) return@launch
                val alternative = preview.alternate
                if (alternative != null &&
                    ExploreThumbnails.key(repo, slot, alternative, ImageFetch.version(alternative))?.cachedCover() != null) return@launch
            }
            // 预取和可见卡片共享同一尺寸、下载及解码任务，离开时释放当前读者。
            // 解码完成直接在后台校验并发布，滑动时不必等主线程调度两次。
            withContext(previewParser) {
                suspend fun prepare() = Images.prepareExploreCover(url, coverPixels, firstRow, ::allowed)
                val cover = if (firstRow) prepare() else nearbyCovers.withPermit { prepare() }
                if (cover?.usableCover() != null && thumbnail != null) ExploreThumbnails.save(thumbnail, cover.asAndroidBitmap())
            }
        }
    }
}

@Composable
internal fun PrepareExploreCovers(feed: ExploreRecommendations, onScreen: Boolean = false, active: () -> Boolean) {
    val context = LocalContext.current.applicationContext
    val nav = LocalNav.current
    val reads = rememberExploreReads()
    val count = if (LocalConfiguration.current.screenWidthDp < 300) 1 else 2
    val pixels = exploreCoverPixels()
    LaunchedEffect(feed, reads, count, pixels, onScreen) {
        val initial = feed.awaitFirstRow(if (onScreen) EXPLORE_COVER_BATCH else count)
        val row = initial.take(count)
        if (!onScreen) {
            if (!active()) return@LaunchedEffect
            fun entering() = nav.tab == Tab.Explore && nav.top === nav.root
            reads.warmFirstRow(keep = { active() || entering() }) {
                reads.prepareRow(context, row, pixels, firstRow = true, active = active)
            }
            try {
                snapshotFlow { active() }.first { !it }
            } finally {
                if (!entering()) reads.stopWarming()
            }
            return@LaunchedEffect
        }
        // 可见任务会复用同一份下载，也可补齐首页因网络配额而跳过的图片。
        try {
            if (!active()) return@LaunchedEffect
            val prepare = launch {
                // 复用首排查询剩余的位置，在网格完成测量前开始找下一排的地址。
                launch { reads.prepareRow(context, initial.drop(count), pixels, indexOnly = true, active = active) }
                reads.prepareRow(context, row, pixels, firstRow = true, onScreen = true, active = active)
            }
            snapshotFlow { active() }.first { !it }
            prepare.cancel()
        } finally {
            reads.stopWarming()
        }
    }
}

/** 位置变化而卡片没变时，复用上次的 ID 列表。页头和页尾没有仓库 ID。 */
internal class ExploreVisibleIds {
    private var previous: List<Long> = emptyList()

    fun <T> update(items: List<T>, key: (T) -> Any): List<Long> {
        var count = 0
        for (i in items.indices) {
            val id = key(items[i]) as? Long ?: continue
            if (previous.getOrNull(count) != id) {
                previous = items.mapNotNull { key(it) as? Long }
                return previous
            }
            count++
        }
        if (count < previous.size) previous = previous.take(count)
        return previous
    }
}

/** 只准备滑动方向上的卡片。跳转、换批时，旧布局的锚点可能已经不在新列表里。 */
internal fun nearbyExploreRepos(
    repos: List<Repo>, visible: List<Long>, backward: Boolean, count: Int, anchorIndex: Int = -1,
): List<Repo> {
    if (visible.isEmpty() || repos.isEmpty()) return emptyList()
    val anchor = if (backward) visible.first() else visible.last()
    val start = if (repos.getOrNull(anchorIndex)?.id == anchor) anchorIndex else repos.indexOfFirst { it.id == anchor }
    if (start < 0) return emptyList()
    val step = if (backward) -1 else 1
    return buildList {
        for (i in 1..count) {
            val repo = repos.getOrNull(start + step * i) ?: break
            if (repo.id !in visible) add(repo)
        }
    }
}

internal fun nextExploreReads(window: List<Repo>, preparing: Set<Repo>, columns: Int): List<Repo> {
    val missing = window.filterNot { it in preparing }
    // 瀑布流常常一次只移出一张。近处一排已经在准备时，远端攒够两张再合并请求。
    if (columns > 0 && missing.size == 1 && window.indexOf(missing.first()) >= columns) return emptyList()
    return missing
}

/** 滑动时跟随可见卡片，只有详情页元数据需要等到列表停稳。 */
@Composable
internal fun rememberExploreViewport(
    pager: Pager<Repo>, state: ScrollableState, columns: Int = 0,
    anchorIndex: (Boolean) -> Int = { -1 }, visibleIds: () -> List<Long>,
): State<Set<Long>> {
    val context = LocalContext.current
    val reads = rememberExploreReads()
    val nav = LocalNav.current
    val pixels = if (columns > 0) exploreCoverPixels() else null
    val visible = remember(pager, state) { mutableStateOf(emptySet<Long>()) }
    RepoPrefetch.Metadata(state, pager) {
        val id = if (nav.top === nav.root && !state.isScrollInProgress) visible.value.firstOrNull() else null
        if (id == null || pager.refreshing) null else {
            pager.items.getOrNull(anchorIndex(true))?.takeIf { it.id == id } ?: pager.items.firstOrNull { it.id == id }
        }
    }
    LaunchedEffect(pager, state, pixels, columns) {
        val preparing = mutableMapOf<Repo, Job>()
        val indexing = mutableMapOf<Repo, Job>()
        snapshotFlow {
            val ids = if (nav.top === nav.root) visibleIds() else emptyList()
            val canPrepare = !pager.refreshing && (columns > 0 || !state.isScrollInProgress)
            val rows = if (columns > 0 && state.isScrollInProgress) 3 else 2
            val count = if (columns > 0) (columns * rows).coerceAtMost(EXPLORE_COVER_BATCH) else 2
            ExploreWindow(ids, if (canPrepare) pager.items.toList() else emptyList(), state.lastScrolledBackward, count)
        }.collect { (ids, repos, backward, count) ->
            visible.value = ids.toSet()
            reads.lookahead.visible(ids)
            val window = nearbyExploreRepos(repos, ids, backward, if (columns > 0) EXPLORE_COVER_BATCH else count, anchorIndex(backward))
            val row = window.take(count)
            // 松手时让已经发出的下一排请求读完，反向或跳屏才取消。
            val distant = window.drop(count).filterNot { it in preparing }
            for (repo in indexing.keys.toList()) if (repo !in distant) indexing.remove(repo)?.cancel()
            // 同一排每次只移走一张时，另一张的下载与解码继续，不重新排队。
            for (repo in preparing.keys.toList()) if (repo !in window) preparing.remove(repo)?.cancel()
            val near = nextExploreReads(row, preparing.keys, columns)
            val far = distant.filterNot { it in indexing }
            // 索引和图片同时发起，近处优先。只剩一个远处仓库时留到下一批。
            for (repo in near + far.takeIf { it.size + near.size > 1 }.orEmpty()) {
                val indexOnly = repo in distant
                val jobs = if (indexOnly) indexing else preparing
                jobs[repo] = launch {
                    // 封面已有在途上限，批量地址查询自身也有合并窗口。
                    if (columns == 0) delay(240L)
                    reads.prepareRow(context, listOf(repo), pixels, indexOnly = indexOnly) {
                        nav.top === nav.root && !pager.refreshing && repo in jobs
                    }
                }
            }
        }
    }
    return visible
}

private data class ExploreWindow(val ids: List<Long>, val repos: List<Repo>, val backward: Boolean, val count: Int)
