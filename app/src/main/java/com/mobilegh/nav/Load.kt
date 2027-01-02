package com.mobilegh.nav

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import com.mobilegh.data.Api
import com.mobilegh.data.ApiException
import com.mobilegh.data.AppLog
import com.mobilegh.data.BrowseCache
import com.mobilegh.data.BrowseSlot
import com.mobilegh.data.BrowseValue
import com.mobilegh.data.RepoChanges
import com.mobilegh.data.RepoWrite
import com.mobilegh.data.Session
import com.mobilegh.data.networkHint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import com.mobilegh.i18n.tr

fun Throwable.friendly(): String = when (this) {
    is ApiException -> message
    // 解析失败通常是代理或接口返回了非预期内容：只给用户一句中文提示，原始错误留给日志
    is kotlinx.serialization.SerializationException -> tr("无法读取返回的数据，请稍后再试")
    else -> networkHint() ?: message ?: tr("操作未完成，请稍后再试")
}

/** 单个异步数据 */
class Loader<T>(private val scope: CoroutineScope, private val block: suspend (force: Boolean) -> T) {
    private val generation = Session.generation
    var data by mutableStateOf<T?>(null)
    var error by mutableStateOf<String?>(null)
    internal var apiErrorKind by mutableStateOf<ApiException.Kind?>(null)
        private set
    var httpErrorCode by mutableStateOf<Int?>(null)
        private set
    var loading by mutableStateOf(false)
    var refreshing by mutableStateOf(false)
    var silentRefreshing by mutableStateOf(false)
        private set
    internal var silentErrorCode by mutableStateOf<Int?>(null)
        private set
    internal var silentErrorMessage by mutableStateOf<String?>(null)
        private set
    /** 每次请求成功完成（无论数据是否变化）加一，供调用方记录“已确认到最新”的时间点 */
    var successVersion by mutableIntStateOf(0)
        private set
    private var job: Job? = null
    private var operation = 0
    private var cache: BrowseSlot<T>? = null
    private var populated = false
    private var verifyCached = false

    internal fun cached(slot: BrowseSlot<T>?, verifyCached: Boolean = false) = apply {
        cache = slot
        this.verifyCached = verifyCached
    }

    fun load(force: Boolean = false) {
        request(force, silent = cache != null && populated)
    }

    internal val started get() = operation != 0

    internal fun startIfNeeded() {
        if (!started) load()
    }

    /** 专用磁盘缓存的初始值和后续网络校验共用一次请求，刷新或写入会取消两者。 */
    internal fun loadInitial(initial: suspend () -> T?) {
        if (!started) request(force = false, silent = false, initial = initial)
    }

    private fun request(force: Boolean, silent: Boolean, initial: (suspend () -> T?)? = null) {
        if (Session.generation != generation) return
        val slot = cache
        val restore = !force && !populated && slot != null && slot.mayHaveSnapshot()
        val memory = if (restore) slot.peek() else null
        val id = ++operation
        job?.cancel()
        loading = !silent && memory == null
        refreshing = force && loading
        silentRefreshing = silent
        error = null
        httpErrorCode = null
        job = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            val version = slot?.version()
            fun current() = id == operation && Session.generation == generation
            fun canPublish() = current() && (!populated || slot?.version() == version)
            try {
                if (initial != null) {
                    val value = initial()
                    if (!current()) return@launch
                    if (value != null) {
                        data = value
                        populated = true
                        loading = false
                        silentRefreshing = true
                    }
                }
                if (restore) {
                    val snapshot = memory ?: slot.read()
                    if (!current()) return@launch
                    if (snapshot != null && slot.version() == version) {
                        data = snapshot.data
                        populated = true
                        loading = false
                        if (!slot.stale(snapshot) && !verifyCached) return@launch
                        silentRefreshing = true
                    }
                }
                val refresh = force || silentRefreshing
                val result = withContext(Dispatchers.Default) {
                    if (Session.generation != generation) throw CancellationException("Account changed")
                    block(refresh)
                }
                if (canPublish()) {
                    data = result
                    apiErrorKind = null
                    populated = true
                    silentErrorCode = null
                    silentErrorMessage = null
                    successVersion++
                    if (version != null) slot.save(result, version)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                if (canPublish()) {
                    val apiError = e as? ApiException
                    apiErrorKind = apiError?.kind
                    val code = apiError?.code
                    val removed = slot?.version() == version && slot?.discardIfGone(e) == true
                    if (removed) {
                        populated = false
                        data = null
                    }
                    if (!silentRefreshing || removed) {
                        silentErrorCode = null
                        silentErrorMessage = null
                        httpErrorCode = code
                        error = e.friendly()
                    } else {
                        silentErrorCode = code ?: -1
                        silentErrorMessage = e.friendly()
                    }
                }
            } finally {
                if (id == operation) { loading = false; refreshing = false; silentRefreshing = false }
            }
        }
    }

    fun accept(value: T, persist: Boolean = true) {
        if (Session.generation != generation) return
        operation++
        job?.cancel()
        data = value
        apiErrorKind = null
        populated = true
        silentErrorCode = null
        silentErrorMessage = null
        if (persist) cache?.save(value)
        error = null
        httpErrorCode = null
        loading = false
        refreshing = false
        silentRefreshing = false
    }

    fun refresh(fromPull: Boolean = false) {
        if (!fromPull) load(true)
        else if (!refreshing) request(force = true, silent = false)
    }

    /** 附属区块独立更新。已在读取时复用当前请求，保留原有内容和首次加载失败的重试入口。 */
    internal fun refreshIfIdle() {
        if (!loading && !silentRefreshing) request(force = true, silent = populated && error == null)
    }

    /**
     * 静默刷新：强制取最新数据，但不切换 loading / refreshing，界面没有加载态（按钮不变灰、下拉圈不出现）。
     * 正在加载时跳过，避免和进行中的请求互相覆盖；失败时保留现有数据，不弹错误。
     */
    fun refreshSilently() {
        if (!loading) request(true, silent = true)
    }
}

/**
 * 一页结果及其元数据。[totalPages] 为数据源已知的总页数（如搜索结果的 total_count 换算），未知时为 null。
 * [onCommit] 只会在请求仍是最新时、于 Pager 所在主线程执行。
 */
data class PagerPage<T>(
    val items: List<T>,
    val hasMore: Boolean? = null,
    val totalPages: Int? = null,
    val metadata: PageMetadata = PageMetadata(),
    val onCommit: () -> Unit = {},
)

@Serializable
data class PageMetadata(
    val totalCount: Int = 0,
    val incomplete: Boolean = false,
    val nextCursor: String? = null,
    val restrictedCount: Int? = null,
)

/** [Pager.loadAll] 默认的条目上限：不限制 */
const val PAGER_UNLIMITED = Int.MAX_VALUE

/** 分块加载每一步最多读取的页数 */
const val CHUNK_PAGES_PER_STEP = 3

/** 分块加载两步之间的停顿（毫秒），给列表留出渲染与滚动的时间 */
const val CHUNK_PAUSE_MS = 300L

/** GitHub 搜索 API 最多返回的结果条数（超过的页直接返回 422） */
const val GITHUB_SEARCH_RESULT_CAP = 1000

/**
 * 计算分块加载的一步要读取的页码区间（页码从 1 开始，闭区间）。
 * [nextPage] 为下一个未读页，[pagesPerStep] 为每步上限，[totalPages] 已知时不会越过最后一页。
 * 返回空区间表示没有可读的页。
 */
fun planChunk(nextPage: Int, pagesPerStep: Int, totalPages: Int?): IntRange {
    require(nextPage >= 1 && pagesPerStep >= 1) { "nextPage and pagesPerStep must be positive" }
    val last = (nextPage.toLong() + pagesPerStep - 1).coerceAtMost(Int.MAX_VALUE.toLong())
    val bound = totalPages?.let { minOf(it.toLong(), last) } ?: last
    return nextPage..bound.toInt()
}

/**
 * 分块加载是否应因条目上限而停止：已加载条目数达到上限，且服务端仍有下一页。
 * 没有下一页时即使超过上限也不算截断（列表已经读完）。
 */
fun chunkLimitReached(loaded: Int, maxItems: Int, hasNext: Boolean): Boolean = hasNext && loaded >= maxItems

/**
 * 失败后续读的页码：最后一次成功提交的页之后的那一页。失败的那一页没有提交，所以正好是它本身。
 */
fun resumePage(lastCommittedPage: Int): Int = lastCommittedPage.coerceAtLeast(0) + 1

/** GitHub 搜索在第 [page] 页之后是否还有可读的结果（上限取 [cap] 与 [totalCount] 的较小值） */
fun searchHasNextPage(page: Int, perPage: Int, totalCount: Int, cap: Int = GITHUB_SEARCH_RESULT_CAP): Boolean =
    page.toLong() * perPage < minOf(totalCount, cap)

/** GitHub 搜索可读的总页数（超过上限的部分不计入） */
fun searchTotalPages(perPage: Int, totalCount: Int, cap: Int = GITHUB_SEARCH_RESULT_CAP): Int {
    val readable = minOf(totalCount, cap).coerceAtLeast(0)
    return (readable + perPage - 1) / perPage
}

internal data class PagerRestore<T>(
    val items: List<T>,
    val pages: Int,
    val ended: Boolean,
    val onRestore: () -> Unit = {},
)

@Serializable
internal data class BrowsePages<T>(
    val items: List<T>,
    val pages: Int,
    val ended: Boolean,
    val totalPages: Int?,
    val metadata: PageMetadata = PageMetadata(),
)

/** 分页列表 */
class Pager<T>(
    private val scope: CoroutineScope,
    private val pageSize: Int = 30,
    /** 服务端游标分页在过滤 null 节点后可能不足 pageSize，此时由数据源明确报告是否还有下一页。 */
    private val hasMore: ((page: Int) -> Boolean)? = null,
    private val fetchPage: (suspend (page: Int, force: Boolean) -> PagerPage<T>)? = null,
    private val fetch: suspend (page: Int, force: Boolean) -> List<T> = { _, _ -> error(tr("暂时无法加载列表，请重新打开页面")) },
) {
    private val generation = Session.generation
    val items = mutableStateListOf<T>()
    var loading by mutableStateOf(false)
    var refreshing by mutableStateOf(false)
    var end by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)
    var loadedOnce by mutableStateOf(false)
    internal var contentVersion by mutableIntStateOf(0)
        private set
    var silentRefreshVersion by mutableIntStateOf(0)
        private set
    var silentRefreshSucceeded by mutableStateOf(false)
        private set
    private var page = 0
    private var job: Job? = null
    private var operation = 0
    var silentRefreshing by mutableStateOf(false)
        private set
    /** Advances when a network page commits, even if a later page in the scan fails. */
    internal var successVersion by mutableIntStateOf(0)
        private set
    private enum class Request { More, Refresh, RefreshWindow, SilentRefresh, All, Chunked }
    private var failed: Request? = null
    /** 最近一次请求的类型，供 [cancelLoadAll] 判断当前是否在全量加载 */
    private var active: Request? = null
    /** 全量加载的已加载条目上限；[retry] 沿用同一上限 */
    private var allLimit = PAGER_UNLIMITED
    /** 分块加载的每步页数与步间停顿；[retry] 沿用同一设置 */
    private var chunkPages = CHUNK_PAGES_PER_STEP
    private var chunkPauseMs = CHUNK_PAUSE_MS
    /** 最近一次提交的页所报告的总页数；未知时为 null */
    private var knownTotalPages: Int? = null
    private var cache: BrowseSlot<BrowsePages<T>>? = null
    // A long conversation should neither serialize its entire history on every append
    // nor fetch every previously visited page when its snapshot becomes stale.
    private var cacheFirstPageOnly = false
    private var independentPages = false
    internal var windowVersion by mutableIntStateOf(0)
        private set
    internal val usesBrowseCache get() = cache != null
    private var fetchAfter: (suspend (String?, Boolean) -> PagerPage<T>)? = null
    var metadata by mutableStateOf(PageMetadata())
        private set

    /** 全量加载因达到条目上限而停止、后面仍有未读页时为 true；新请求开始时复位 */
    var truncated by mutableStateOf(false)
        private set

    /** 正在进行的是全量或分块加载（而非普通翻页与刷新），界面据此决定是否显示“停止”按钮 */
    val fullScanning: Boolean get() = loading && isFullScan(active)

    /** 已经提交的页数（即最后一个成功加载的页码） */
    val committedPages: Int get() = page

    /**
     * 用之前缓存的结果恢复状态，不发起请求。只在从未加载过、且没有条目时有效，返回是否恢复成功。
     */
    fun restoreFrom(cached: List<T>, pages: Int, ended: Boolean): Boolean {
        if (loadedOnce || items.isNotEmpty() || pages <= 0) return false
        items.addAll(cached)
        contentVersion++
        page = pages
        end = ended
        loadedOnce = true
        return true
    }

    private fun restore(snapshot: PagerRestore<T>): Boolean {
        // Legacy offset-based feeds may contain every page from a previous local search.
        val firstOnly = cacheFirstPageOnly && snapshot.pages > 1 && fetchAfter == null && fetchPage == null
        if (firstOnly) {
            if (!restoreFrom(snapshot.items.take(pageSize), 1, false)) return false
        } else if (!restoreFrom(snapshot.items, snapshot.pages, snapshot.ended)) return false
        snapshot.onRestore()
        return true
    }

    internal fun loadInitial(
        readCache: suspend () -> PagerRestore<T>?,
        restoreMemory: (() -> Boolean)? = null,
        onRestored: () -> Unit = {},
    ) {
        val id = ++operation
        loading = true
        job = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            val restored = try {
                val cached = withContext(Dispatchers.IO) {
                    try {
                        readCache()
                    } catch (_: SecurityException) {
                        null
                    }
                }
                if (id != operation || Session.generation != generation) return@launch
                restoreMemory?.invoke() == true || (cached != null && restore(cached))
            } finally {
                if (id == operation) loading = false
            }
            job = null
            if (restored) onRestored() else loadMore()
        }
    }

    internal fun loadCached(
        slot: BrowseSlot<BrowsePages<T>>?,
        fetchAfter: (suspend (String?, Boolean) -> PagerPage<T>)? = null,
        verifyCached: Boolean = false,
        fallback: (() -> PagerRestore<T>?)? = null,
        cacheFirstPageOnly: Boolean = false,
        independentPages: Boolean = false,
    ) {
        this.cacheFirstPageOnly = cacheFirstPageOnly
        this.independentPages = independentPages
        cache = slot
        this.fetchAfter = fetchAfter
        if (slot == null) return loadMore()
        var stale = false
        fun snapshotOf(snapshot: BrowseValue<BrowsePages<T>>): PagerRestore<T> {
            val saved = snapshot.data
            return PagerRestore(saved.items, saved.pages, saved.ended) {
                knownTotalPages = saved.totalPages
                metadata = saved.metadata
                stale = verifyCached || slot.stale(snapshot)
            }
        }
        val memory = slot.peek()
        if (memory != null) {
            if (restore(snapshotOf(memory)) && stale) refreshSilently()
        } else if (fallback == null && !slot.mayHaveSnapshot()) {
            loadMore()
        } else {
            loadInitial({
                slot.read()?.let(::snapshotOf) ?: fallback?.invoke()?.also { stale = true }
            }, onRestored = { if (stale) refreshSilently() })
        }
    }

    fun loadMore() {
        if (canLoadMore) request(Request.More)
    }

    internal val canLoadMore get() = !loading && !silentRefreshing && !end

    fun refresh() = request(if (cache != null && page > 0) Request.SilentRefresh else Request.Refresh)

    fun pullRefresh(keepPages: Boolean = false, onRefreshed: () -> Unit = {}) {
        if (refreshing) return
        val kind = if (keepPages && cache != null && page > 1) Request.RefreshWindow else Request.Refresh
        request(kind, onRefreshed)
    }

    /** Refresh an already populated pager without showing the pull-to-refresh indicator or clearing its rows. */
    fun refreshSilently() {
        if (loading || silentRefreshing || !loadedOnce) return
        request(Request.SilentRefresh)
    }

    /**
     * 加载全部剩余页（用于本地搜索过滤）。[maxItems] 为已加载条目的上限：达到后停止翻页，
     * 并把 [truncated] 置为 true；已加载的条目与游标保留，之后仍可 [loadMore] 继续。默认不限制。
     */
    fun loadAll(maxItems: Int = PAGER_UNLIMITED) {
        if (canLoadMore) {
            allLimit = maxItems
            request(Request.All)
        }
    }

    /**
     * 分块加载剩余页（用于本地搜索过滤）：每步最多读取 [pagesPerStep] 页，步与步之间停顿 [pauseMs] 毫秒。
     * 每一页取回后立即加入列表，已加载的条目不会因后续某一块失败而丢弃；失败后 [error] 非空，
     * [retry] 从失败的那一页继续。[maxItems]、停止与 [truncated] 的语义与 [loadAll] 相同。
     */
    fun loadChunked(
        maxItems: Int = PAGER_UNLIMITED,
        pagesPerStep: Int = CHUNK_PAGES_PER_STEP,
        pauseMs: Long = CHUNK_PAUSE_MS,
    ) {
        if (canLoadMore) {
            allLimit = maxItems
            chunkPages = pagesPerStep
            chunkPauseMs = pauseMs
            request(Request.Chunked)
        }
    }

    /**
     * 停止正在进行的全量加载（搜索词变化、清空或用户点击停止时调用）。只取消 [loadAll] 与 [loadChunked]，
     * 不影响普通翻页与刷新；已加载的条目和页码保持不变，之后可再次加载从断点继续。
     */
    fun cancelLoadAll() {
        truncated = false
        if (!loading || !isFullScan(active)) return
        operation++
        job?.cancel()
        job = null
        loading = false
        refreshing = false
    }

    /** 停止无人查看的自动翻页，不清空游标，也不打断用户手动刷新。 */
    internal fun cancelPageRead() {
        if (!loading || active != Request.More) return
        operation++
        job?.cancel()
        job = null
        active = null
        loading = false
    }

    fun retry() {
        if (loading || silentRefreshing) return
        when (val kind = failed) {
            Request.Refresh, Request.RefreshWindow -> request(kind)
            Request.All -> loadAll(allLimit)
            Request.Chunked -> loadChunked(allLimit, chunkPages, chunkPauseMs)
            else -> loadMore()
        }
    }

    private fun isFullScan(kind: Request?) = kind == Request.All || kind == Request.Chunked

    private fun current(id: Int, version: Long?, firstPage: Boolean = false) =
        id == operation && Session.generation == generation && (firstPage || cache?.version() == version)

    private fun request(kind: Request, onRefreshed: (() -> Unit)? = null) {
        if (Session.generation != generation) return
        val id = ++operation
        job?.cancel()
        silentRefreshing = kind == Request.SilentRefresh
        if (kind == Request.SilentRefresh) silentRefreshSucceeded = false
        loading = !silentRefreshing
        refreshing = kind == Request.Refresh || kind == Request.RefreshWindow
        error = null
        failed = null
        truncated = false
        active = kind
        job = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            val version = cache?.version()
            try {
                val before = successVersion
                if ((kind == Request.SilentRefresh || kind == Request.RefreshWindow) && version != null && page > 1) {
                    refreshWindow(id, version)
                } else {
                    loadPages(id, version, kind)
                }
                if (id == operation && successVersion != before) onRefreshed?.invoke()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                if (current(id, version)) {
                    val removed = cache?.discardIfGone(e) == true
                    if (removed) {
                        items.clear()
                        contentVersion++
                        windowVersion++
                        page = 0
                        end = false
                        knownTotalPages = null
                        metadata = PageMetadata()
                    }
                    if (kind != Request.SilentRefresh || removed) {
                        error = e.friendly()
                        failed = if (removed) Request.Refresh else kind
                    }
                }
            } finally {
                if (id == operation) {
                    loading = false
                    refreshing = false
                    silentRefreshing = false
                    loadedOnce = true
                    if (kind == Request.SilentRefresh) silentRefreshVersion++
                }
            }
        }
    }

    private suspend fun refreshWindow(id: Int, version: Long) {
        val pages = mutableListOf<PagerPage<T>>()
        var ended = false
        // 只并行刷新已有的独立页码。游标和依赖上页结果的回调仍顺序执行。
        val parallel = fetchAfter == null && hasMore == null && (fetchPage == null || independentPages)
        val count = page
        while (!ended && pages.size < count) {
            if (!current(id, version)) return
            val start = pages.size + 1
            if (!parallel || start == count || Api.prefetchLimited()) {
                val result = fetchResult(start, true, pages.lastOrNull()?.metadata?.nextCursor)
                if (!current(id, version)) return
                pages += result
                ended = isLastPage(result, start)
                continue
            }
            // 数据缩短时，末页之后的请求可能先返回 404。只处理按顺序实际需要的结果。
            supervisorScope {
                val requests = planChunk(start, CHUNK_PAGES_PER_STEP, count).map { number ->
                    async { fetchResult(number, true, null) }
                }
                try {
                    for (request in requests) {
                        val result = request.await()
                        if (!current(id, version)) break
                        pages += result
                        ended = isLastPage(result, pages.size)
                        if (ended) break
                    }
                } finally {
                    requests.forEach { it.cancel() }
                }
            }
        }
        if (!current(id, version)) return
        pages.forEach { it.onCommit() }
        replaceItems(pages.flatMap { it.items })
        publish(pages.last(), pages.size, ended, version)
        if (cacheFirstPageOnly && pages.size > 1) {
            val first = pages.first()
            cache?.save(BrowsePages(first.items, 1, false, first.totalPages, first.metadata), version)
        }
    }

    private suspend fun fetchResult(next: Int, force: Boolean, cursor: String?) = withContext(Dispatchers.Default) {
        if (Session.generation != generation) throw CancellationException("Account changed")
        fetchAfter?.invoke(cursor, force) ?: fetchPage?.invoke(next, force) ?: PagerPage(fetch(next, force))
    }

    private suspend fun loadPages(id: Int, version: Long?, kind: Request) {
        val refresh = kind == Request.Refresh || kind == Request.RefreshWindow || kind == Request.SilentRefresh
        val scan = isFullScan(kind)
        var stepEnd = 0
        do {
            if (scan && chunkLimitReached(items.size, allLimit, !end)) {
                truncated = true
                return
            }
            val next = if (refresh) 1 else resumePage(page)
            if (kind == Request.Chunked && next > stepEnd) {
                val step = planChunk(next, chunkPages, knownTotalPages)
                if (step.isEmpty()) return
                if (stepEnd > 0) delay(chunkPauseMs)
                stepEnd = step.last
            }
            if (!current(id, version)) return
            val result = fetchResult(next, refresh, if (next == 1) null else metadata.nextCursor)
            if (!current(id, version, firstPage = page == 0)) return
            result.onCommit()
            if (refresh) replaceItems(result.items) else items.addAll(result.items)
            publish(result, next, isLastPage(result, next), version)
        } while (scan && !end)
    }

    private fun isLastPage(result: PagerPage<T>, number: Int): Boolean =
        result.hasMore?.not() ?: hasMore?.invoke(number)?.not() ?: (result.items.size < pageSize)

    private fun replaceItems(refreshed: List<T>) {
        if (items == refreshed) return
        items.clear()
        items.addAll(refreshed)
    }

    private fun publish(result: PagerPage<T>, number: Int, ended: Boolean, version: Long?) {
        page = number
        end = ended
        knownTotalPages = result.totalPages
        metadata = result.metadata
        if (silentRefreshing) silentRefreshSucceeded = true
        successVersion++
        contentVersion++
        if (number == 1 || refreshing || silentRefreshing) windowVersion++
        if (version != null && (!cacheFirstPageOnly || page == 1)) {
            cache?.save(BrowsePages(items.toList(), page, end, knownTotalPages, metadata), version)
        }
    }

    /** 已确认的本地写操作会使旧响应失效，避免进行中的刷新把已删除条目加回来。 */
    fun update(transform: (MutableList<T>) -> Unit) {
        operation++
        job?.cancel()
        loading = false
        refreshing = false
        silentRefreshing = false
        transform(items)
        contentVersion++
    }
}

@Composable
fun <T> rememberLoader(key: String, block: suspend (force: Boolean) -> T): Loader<T> =
    retain(key) { e -> Loader(e.scope, block).also { it.load() } }

@Composable
internal inline fun <reified T> rememberBrowseLoader(
    key: String,
    group: String,
    cacheKey: String = key,
    freshMs: Long = BrowseCache.FRESH_MS,
    verifyCached: Boolean = false,
    deferred: Boolean = false,
    noinline block: suspend (force: Boolean) -> T,
): Loader<T> = retain(key) { entry ->
    Loader(entry.scope, block).cached(BrowseCache.slot<T>(group, cacheKey, freshMs), verifyCached).also { if (!deferred) it.load() }
}

@Composable
internal inline fun <reified T> rememberBrowsePager(
    key: String,
    group: String,
    pageSize: Int = 30,
    cacheKey: String = key,
    verifyCached: Boolean = false,
    cacheFirstPageOnly: Boolean = false,
    independentPages: Boolean = false,
    noinline fetchPage: (suspend (page: Int, force: Boolean) -> PagerPage<T>)? = null,
    noinline fetchAfter: (suspend (cursor: String?, force: Boolean) -> PagerPage<T>)? = null,
    noinline fetch: suspend (page: Int, force: Boolean) -> List<T> = { _, _ -> error(tr("暂时无法加载列表，请重新打开页面")) },
): Pager<T> = retain(key) { entry ->
    Pager(entry.scope, pageSize, fetchPage = fetchPage, fetch = fetch).also {
        it.loadCached(BrowseCache.slot<BrowsePages<T>>(group, cacheKey), fetchAfter, verifyCached,
            cacheFirstPageOnly = cacheFirstPageOnly, independentPages = independentPages)
    }
}

@Composable
internal fun <T> rememberPager(
    key: String,
    pageSize: Int = 30,
    hasMore: ((page: Int) -> Boolean)? = null,
    restore: ((Pager<T>) -> Boolean)? = null,
    readCache: (() -> PagerRestore<T>?)? = null,
    onRestored: (Pager<T>) -> Unit = {},
    fetchPage: (suspend (page: Int, force: Boolean) -> PagerPage<T>)? = null,
    fetch: suspend (page: Int, force: Boolean) -> List<T> = { _, _ -> error(tr("暂时无法加载列表，请重新打开页面")) },
): Pager<T> = retain(key) { e ->
    Pager(e.scope, pageSize, hasMore, fetchPage, fetch).also { pager ->
        when {
            restore?.invoke(pager) == true -> onRestored(pager)
            readCache == null -> pager.loadMore()
            else -> pager.loadInitial(readCache, restore?.let { { it(pager) } }) { onRestored(pager) }
        }
    }
}

/**
 * 在页面作用域内执行一次性操作（如 star、合并），并返回错误提示。
 * 失败会写入诊断日志：HTTP 错误记一行摘要；网络错误记摘要；解析异常和其它未知异常记录堆栈。
 * [label] 是操作名（如「创建 Issue」），写进日志便于定位是哪一步出的问题。
 */
fun Entry.act(onError: (String) -> Unit = {}, onDone: () -> Unit = {}, label: String? = null, block: suspend () -> Unit) {
    scope.launch {
        try {
            block()
            onDone()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            logActionFailure(label, e)
            onError(e.friendly())
        }
    }
}

private fun logActionFailure(label: String?, e: Throwable) {
    val what = (label ?: tr("操作")) + " " + tr("失败")
    val msg = e.message?.takeIf { it.isNotBlank() }?.let { " - $it" } ?: ""
    when (e) {
        is ApiException -> AppLog.warn("action", "$what：HTTP ${e.code} ${e.message}")
        is java.io.IOException -> AppLog.warn("action", "$what：${e.javaClass.simpleName}$msg", e)
        // 其余都是意外情况（解析异常、空指针等），需要堆栈才能定位
        else -> AppLog.error("action", "$what：${e.javaClass.simpleName}$msg", e)
    }
}

/**
 * 该仓库发生写入后刷新本页数据。首次打开以当前版本为基准。
 * [canRefresh] 可以读取加载状态，直到能够发起刷新才记下已处理的版本。
 */
@Composable
fun OnRepoChanged(
    owner: String,
    name: String,
    kind: String = RepoWrite.CODE,
    canRefresh: () -> Boolean = { true },
    refresh: () -> Unit,
) {
    val entry = LocalEntry.current
    val version = RepoChanges.version(owner, name, kind)
    // 同一页面可在多个位置各自监听同一种写入。
    val site = androidx.compose.runtime.currentCompositeKeyHashCode
    val seen = retain("repo-change:${owner.lowercase()}/${name.lowercase()}:$kind:$site") { intArrayOf(version) }
    val currentCanRefresh by rememberUpdatedState(canRefresh)
    val currentRefresh by rememberUpdatedState(refresh)
    LaunchedEffect(seen, version) {
        if (version != seen[0]) {
            snapshotFlow { currentCanRefresh() }.first { it }
            val latestVersion = RepoChanges.version(owner, name, kind)
            if (entry.sameAccount() && latestVersion != seen[0]) {
                currentRefresh()
                seen[0] = latestVersion
            }
        }
    }
}

/**
 * 从下级页面返回本页时自动触发一次静默刷新，及时同步最新评论数、状态变更与新条目。
 * 首次进入不触发；通过 [minIntervalMs] 防抖避免快速往返重复请求。
 */
@Composable
fun OnReturnSilentRefresh(
    key: Any = Unit,
    minIntervalMs: Long = 3_000L,
    minAwayMs: Long = 400L,
    canRefresh: () -> Boolean = { true },
    refresh: () -> Unit,
) {
    val nav = LocalNav.current
    val entry = LocalEntry.current
    val isTop = nav.top === entry
    val site = androidx.compose.runtime.currentCompositeKeyHashCode
    // [0]=leftAtMs (>0 表示离开过本页), [1]=lastSyncMs
    val state = retain("return-sync:$key:$site") { LongArray(2) }
    val currentCanRefresh by rememberUpdatedState(canRefresh)
    val currentRefresh by rememberUpdatedState(refresh)
    LaunchedEffect(isTop, key) {
        val now = android.os.SystemClock.elapsedRealtime()
        if (!isTop) {
            if (state[0] == 0L) state[0] = now
            return@LaunchedEffect
        }
        val leftAt = state[0]
        if (leftAt > 0L) {
            state[0] = 0L
            if (entry.sameAccount() && now - leftAt >= minAwayMs &&
                now - state[1] >= minIntervalMs && currentCanRefresh()
            ) {
                state[1] = now
                currentRefresh()
            }
        }
    }
}

/** 当前账号仍是打开此页面时的账号 */
fun Entry.sameAccount(): Boolean = Session.token != null && Session.generation == generation && Session.login == login

/**
 * 写操作（发评论、加星标、删除等）：发出前确认仍是打开页面时的账号；
 * 完成后再确认一次，账号已切换时不再把结果写回页面。
 */
fun <T> Entry.write(onError: (String) -> Unit = {}, onDone: (T) -> Unit = {}, block: suspend () -> T) {
    scope.launch {
        try {
            val result = guarded(block)
            onDone(result)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            onError(e.friendly())
        }
    }
}

/** 在调用方自己的协程里执行写操作，前后各确认一次账号未切换 */
suspend fun <T> Entry.guarded(block: suspend () -> T): T {
    check(sameAccount()) { tr("账号已切换，请重新打开页面") }
    val result = block()
    check(sameAccount()) { tr("账号已切换，本页不再显示原账号的操作结果") }
    return result
}

/** 写入成功后刷新导航栈中其他页面保留的数据（如返回后的列表），只刷新符合条件的页面 */
fun Navigator.refreshRetained(match: (Screen) -> Boolean) {
    stack.forEach { e ->
        if (e != top && match(e.screen)) e.bag.values.forEach { v ->
            when (v) {
                is Pager<*> -> v.refresh()
                is Loader<*> -> v.load(true)
            }
        }
    }
}
