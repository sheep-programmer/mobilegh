package com.mobilegh.ui.screens

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.mobilegh.data.Api
import com.mobilegh.data.AppLock
import com.mobilegh.data.ExplorePageCache
import com.mobilegh.data.GitHub
import com.mobilegh.data.Net
import com.mobilegh.data.ProcessRefreshClaims
import com.mobilegh.data.Repo
import com.mobilegh.data.Session
import com.mobilegh.nav.Entry
import com.mobilegh.nav.Navigator
import com.mobilegh.nav.Pager
import com.mobilegh.nav.PagerPage
import com.mobilegh.nav.Tab
import com.mobilegh.nav.retain
import com.mobilegh.nav.searchHasNextPage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters
import kotlin.random.Random

private const val EXPLORE_PAGE_SIZE = 20
private data class RecommendationSearch(
    val monday: LocalDate, val seed: Int, val perPage: Int = EXPLORE_PAGE_SIZE,
    val window: Int = 0, val page: Int = 1,
)

internal fun recommendationKey(channel: ExploreChannel) =
    "explore-activity-stream:${Net.apiBase}:${channel.name}:${Session.generation}"

/** 导航和页面共用同一个分页器。每个频道独立保留查询、排序和下一页位置。 */
internal class ExploreRecommendations(entry: Entry, private val channel: ExploreChannel) {
    private val apiBase = Net.apiBase
    private val generation = Session.generation
    private val refreshClaim = recommendationKey(channel)
    private var seed = Random.nextInt()
    private var committed: RecommendationSearch? = null
    private val seen = HashSet<Long>()
    private val firstRow = CompletableDeferred<List<Repo>>()
    var refreshCached by mutableStateOf(false)
    val pager = Pager<Repo>(entry.scope, EXPLORE_PAGE_SIZE, fetchPage = ::fetch).also { it.loadMore() }

    private val scope = entry.scope
    private var release: Job? = null
    private var readers = 0

    // 从点下底栏到首帧之间也可能再次切页，此时还没有可负责清理的页面。
    fun untilMounted(nav: Navigator) {
        release = scope.launch {
            snapshotFlow { nav.tab != Tab.Explore || nav.top !== nav.root }.first { it }
            if (readers == 0) pager.cancelPageRead()
        }
    }

    fun attach() {
        readers++
        release?.cancel()
        release = null
        if (!pager.loadedOnce && !pager.loading) pager.loadMore()
    }

    fun detach() {
        if (--readers > 0) return
        release = scope.launch {
            delay(180) // 首页预热切到探索时，两个页面共用这次请求。
            if (readers == 0) pager.cancelPageRead()
        }
    }

    suspend fun awaitFirstRow(count: Int): List<Repo> =
        if (pager.loadedOnce) pager.items.take(count) else firstRow.await().take(count)

    fun shuffle() {
        refreshCached = false
        seed = Random.nextInt()
    }

    private fun current() = Net.apiBase == apiBase && Session.generation == generation

    private suspend fun fetch(page: Int, force: Boolean): PagerPage<Repo> {
        val monday = if (page == 1) LocalDate.now().with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)) else null
        val search = if (monday != null) {
            RecommendationSearch(monday, seed)
        } else checkNotNull(committed)
        val query = channel.query(search.monday, search.window)
        val cache = if (page == 1 && apiBase == "https://api.github.com") {
            ExplorePageCache(File(Api.cacheDir, channel.cacheFile))
        } else null
        // 周一的查询日期会变化。先显示同频道最近一周的缓存，再静默刷新。
        val cached = if (force || cache == null || monday == null) null else withContext(Dispatchers.IO) {
            cache.read(query, previousQuery = channel.query(monday.minusWeeks(1)))
        }
        if (!current()) throw CancellationException("Explore source changed")
        val order = cached?.seed ?: search.seed
        val perPage = cached?.perPage ?: search.perPage
        val result = cached?.result ?: GitHub.searchRepos(query, "stars", search.page, force, perPage)
        if (!current()) throw CancellationException("Explore source changed")
        // 只检查刚到的一页。排名在翻页期间可能变化，首个位置保留不动。
        val unique = result.items.distinctBy { it.id }
        val items = (if (page == 1) unique else synchronized(seen) { unique.filterNot { it.id in seen } })
            .shuffled(Random(order + page * 41L))
        val effective = search.copy(
            monday = if (cached != null && cached.query != query) search.monday.minusWeeks(1) else search.monday,
            seed = order, perPage = perPage,
        )
        val more = searchHasNextPage(search.page, perPage, result.totalCount)
        // 一段日期的搜索结果读完后接上更早的一段。空页、重复页或不完整结果不自动探测更远的日期。
        val older = !more && !result.incompleteResults && items.isNotEmpty() && result.totalCount >= perPage &&
            items.any { if (channel == ExploreChannel.Recommended) it.createdAt != null else it.pushedAt != null }
        val next = if (older) effective.copy(window = search.window + 1, page = 1)
            else effective.copy(page = search.page + 1)
        return PagerPage(
            items,
            hasMore = result.items.isNotEmpty() && (more || older),
            onCommit = {
                synchronized(seen) {
                    if (page == 1) seen.clear()
                    for (repo in items) seen.add(repo.id)
                }
                committed = next
                if (page == 1) {
                    seed = order
                    // 直接通知首排，不等下一帧观察到列表变化。
                    if (!firstRow.isCompleted) firstRow.complete(items.take(EXPLORE_COVER_BATCH))
                    refreshCached = cached?.stale == true && ProcessRefreshClaims.claim("$refreshClaim:$query")
                    if (cached == null) cache?.writeAfterCommit(query, result, order, perPage, ::current)
                }
            },
        )
    }
}

/** 只在首次明确进入探索时提前读取。返回已浏览的频道或动态页时不额外请求推荐。 */
internal fun startExploreIfNew(nav: Navigator) {
    if (nav.tab != Tab.Explore || nav.stack.isNotEmpty() || Session.token == null || AppLock.locked) return
    val entry = nav.tabEntries.getValue(Tab.Explore)
    if (entry.generation != Session.generation || entry.bag.isNotEmpty()) return
    val channel = ExploreChannel.Recommended
    entry.bag[recommendationKey(channel)] = ExploreRecommendations(entry, channel).also { it.untilMounted(nav) }
}

@Composable
internal fun rememberRecommendations(channel: ExploreChannel): ExploreRecommendations {
    val feed = retain(recommendationKey(channel)) { ExploreRecommendations(it, channel) }
    DisposableEffect(feed) {
        feed.attach()
        onDispose { feed.detach() }
    }
    val pager = feed.pager
    LaunchedEffect(feed, feed.refreshCached, pager.loading) {
        if (feed.refreshCached && !pager.loading) {
            feed.refreshCached = false
            pager.refreshSilently()
        }
    }
    return feed
}
