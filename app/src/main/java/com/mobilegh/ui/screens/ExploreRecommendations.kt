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
private data class RecommendationSearch(val query: String, val seed: Int, val perPage: Int = EXPLORE_PAGE_SIZE)

internal fun recommendationKey(channel: ExploreChannel) =
    "explore-activity-stream:${Net.apiBase}:${channel.name}:${Session.generation}"

/** 导航和页面共用同一个分页器。每个频道独立保留查询、排序和下一页位置。 */
internal class ExploreRecommendations(entry: Entry, private val channel: ExploreChannel) {
    private val apiBase = Net.apiBase
    private val generation = Session.generation
    private val refreshClaim = recommendationKey(channel)
    private var seed = Random.nextInt()
    private var committed: RecommendationSearch? = null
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
            RecommendationSearch(channel.query(monday), seed)
        } else checkNotNull(committed)
        val cache = if (page == 1 && apiBase == "https://api.github.com") {
            ExplorePageCache(File(Api.cacheDir, channel.cacheFile))
        } else null
        // 周一的查询日期会变化。先显示同频道最近一周的缓存，再静默刷新。
        val cached = if (force || cache == null || monday == null) null else withContext(Dispatchers.IO) {
            cache.read(search.query, previousQuery = channel.query(monday.minusWeeks(1)))
        }
        if (!current()) throw CancellationException("Explore source changed")
        val order = cached?.seed ?: search.seed
        val perPage = cached?.perPage ?: search.perPage
        val result = cached?.result ?: GitHub.searchRepos(search.query, "stars", page, force, perPage)
        if (!current()) throw CancellationException("Explore source changed")
        val items = result.items.shuffled(Random(order + page * 41L))
        return PagerPage(
            items,
            hasMore = result.items.isNotEmpty() && searchHasNextPage(page, perPage, result.totalCount),
            onCommit = {
                if (page == 1) {
                    seed = order
                    // 刷新失败时，翻页仍须沿用屏幕上这批项目的查询。
                    committed = RecommendationSearch(cached?.query ?: search.query, order, perPage)
                    // 直接通知首排，不等下一帧观察到列表变化。
                    if (!firstRow.isCompleted) firstRow.complete(items.take(2))
                    refreshCached = cached?.stale == true && ProcessRefreshClaims.claim("$refreshClaim:${search.query}")
                    if (cached == null) cache?.writeAfterCommit(search.query, result, order, perPage, ::current)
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
