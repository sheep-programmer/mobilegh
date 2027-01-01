package com.mobilegh.ui.screens

import android.content.Context
import android.net.ConnectivityManager
import android.os.SystemClock
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import com.mobilegh.nav.LocalEntry
import com.mobilegh.nav.Navigator
import com.mobilegh.nav.Tab
import com.mobilegh.data.GitHub
import com.mobilegh.data.Repo
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import com.mobilegh.nav.Pager
import com.mobilegh.nav.retain
import androidx.compose.ui.platform.LocalContext
import com.mobilegh.data.Api
import com.mobilegh.data.AppNetwork
import com.mobilegh.data.Session
import com.mobilegh.ui.components.HtmlParser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

internal object RepoPrefetch {
    private val readers = Semaphore(2)
    private val recent = ArrayDeque<Long>()
    private val prepared = LinkedHashMap<String, Long>()
    private var account = Session.generation
    private var endpoint = Api.BASE

    fun canPrefetch(context: Context): Boolean {
        if (Session.token == null || Api.prefetchLimited() || !AppNetwork.routeAvailable) return false
        AppNetwork.unmeteredForPrefetch?.let { return it }
        // 首次回调到达前或系统不支持监听时再主动查询。
        val connectivity = context.getSystemService(ConnectivityManager::class.java) ?: return false
        return connectivity.activeNetwork != null && !connectivity.isActiveNetworkMetered
    }

    fun allowNetwork(context: Context, directory: Boolean): Boolean {
        if (!canPrefetch(context)) return false
        if (account != Session.generation || endpoint != Api.BASE) {
            recent.clear()
            prepared.clear()
            account = Session.generation
            endpoint = Api.BASE
        }
        val now = SystemClock.elapsedRealtime()
        while (recent.isNotEmpty() && now - recent.first() >= 60_000) recent.removeFirst()
        val limit = if (directory) 8 else 6
        if (recent.size >= limit) return false
        recent.addLast(now)
        return true
    }

    // 只跳过刚才这一次预取的重复校验。磁盘恢复和后续重新打开仍按原策略刷新。
    fun consumeMetadata(key: String, savedAt: Long, generation: Int): Boolean =
        account == generation && endpoint == Api.BASE && prepared.remove(key) == savedAt &&
            System.currentTimeMillis() - savedAt in 0..10_000L

    /** 仅为停稳后的首个可见仓库准备详情，和 README 共用限额，不把列表摘要当成完整仓库。 */
    @Composable
    fun Metadata(state: LazyListState, pager: Pager<Repo>) {
        Metadata(state, pager) {
            val id = if (state.isScrollInProgress) null else state.layoutInfo.visibleItemsInfo.firstOrNull()?.key as? Long
            if (id == null || pager.refreshing) null else pager.items.firstOrNull { it.id == id }
        }
    }

    @Composable
    fun Metadata(state: Any, pager: Pager<Repo>, firstVisible: () -> Repo?) {
        val context = LocalContext.current
        val generation = Session.generation
        val base = Api.BASE
        LaunchedEffect(state, pager, generation, base) {
            snapshotFlow { firstVisible() }.collectLatest { row ->
                if (row == null || row.owner.login.isBlank() || row.name.isBlank()) return@collectLatest
                delay(480)
                val slot = repoSlot(row.owner.login, row.name) ?: return@collectLatest
                val version = slot.version()
                val cached = slot.peek() ?: slot.takeIf { it.mayHaveSnapshot() }?.read()
                if (cached != null || generation != Session.generation || base != Api.BASE ||
                    !slot.current() || !allowNetwork(context, directory = false)) return@collectLatest
                try {
                    val info = withContext(Dispatchers.Default) { GitHub.repo(row.owner.login, row.name) }
                    if (slot.current() && slot.version() == version && slot.peek() == null &&
                        info.fullName.equals(row.owner.login + "/" + row.name, true) &&
                        (row.id == 0L || info.id == row.id)) {
                        slot.save(info, version)
                        slot.peek()?.takeIf { it.data === info }?.let { prepared[slot.key] = it.savedAt }
                        if (prepared.size > 12) prepared.remove(prepared.keys.first())
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    // 预取失败时，打开详情页仍按正常流程加载。
                }
            }
        }
    }

    @Composable
    fun Readme(owner: String, name: String, branch: String? = null) {
        val context = LocalContext.current
        val account = Session.generation
        val base = Api.BASE
        LaunchedEffect(owner, name, branch, account, base) {
            if (owner.isBlank() || name.isBlank()) return@LaunchedEffect
            delay(350)
            readers.withPermit {
                if (account != Session.generation || base != Api.BASE) return@withPermit
                val slot = readmeSlot(owner, name, null) ?: return@withPermit
                val cached = slot.peek() ?: slot.takeIf { it.mayHaveSnapshot() }?.read()
                if (!slot.current()) return@withPermit
                val html = if (cached != null) cached.data?.html else {
                    if (!allowNetwork(context, directory = false)) return@withPermit
                    try {
                        defaultReadmeHtml(owner, name)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        null
                    }
                }
                if (html == null || !slot.current()) return@withPermit
                val repo = repoSlot(owner, name)
                val metadata = repo?.peek() ?: repo?.takeIf { it.mayHaveSnapshot() }?.read()
                val ref = metadata?.data?.defaultBranch ?: branch ?: "HEAD"
                withContext(Dispatchers.Default) {
                    if (slot.current()) HtmlParser.parseCached(html, readmeBaseUrl(owner, name, ref, html))
                }
            }
        }
    }
}

/** 首页空闲后只准备两个默认页的数据。使用各自的 Entry，切到对应标签时复用已有请求和游标。 */
@Composable
internal fun WarmBrowseTabs(nav: Navigator) {
    val login = Session.login ?: return
    val generation = Session.generation
    val base = Api.BASE
    val context = LocalContext.current
    val stars = nav.tabEntries.getValue(Tab.Star)
    val explore = nav.tabEntries.getValue(Tab.Explore)
    val warmStars = remember(nav, login, generation, base) { mutableStateOf(false) }
    val warmExplore = remember(nav, login, generation, base) { mutableStateOf(false) }
    LaunchedEffect(nav, login, generation, base) {
        delay(1100)
        fun allowed() = nav.tab == Tab.Home && nav.top === nav.root && generation == Session.generation &&
            base == Api.BASE && RepoPrefetch.allowNetwork(context, directory = false)
        if (stars.generation == generation && stars.bag.isEmpty() && allowed()) warmStars.value = true
        delay(400)
        if (explore.generation == generation && explore.bag.isEmpty() && allowed()) warmExplore.value = true
    }
    if (warmStars.value) CompositionLocalProvider(LocalEntry provides stars) {
        val feed = rememberStarFeedPager(login, isMe = true, serverQuery = null, index = 0, descending = true)
        rememberWarmPage(feed.pager, warming = true)
    }
    if (warmExplore.value) CompositionLocalProvider(LocalEntry provides explore) {
        val feed = rememberRecommendations(ExploreChannel.Recommended)
        rememberWarmPage(feed.pager, warming = true)
        if (Session.exploreWaterfall) {
            PrepareExploreCovers(feed) { nav.tab == Tab.Home && nav.top === nav.root }
        }
    }
}

/** 首页预取失败不能让用户第一次打开标签就看到旧错误，也不能循环重试。 */
@Composable
internal fun rememberWarmPage(pager: Pager<Repo>, warming: Boolean = false) {
    val warm = retain("warm-first-page") { arrayOfNulls<Pager<Repo>>(1) }
    LaunchedEffect(pager, warming) {
        if (warming) {
            warm[0] = pager
        } else if (warm[0] === pager) {
            snapshotFlow { pager.loading }.first { !it }
            warm[0] = null
            if (pager.items.isEmpty() && pager.error != null && !Api.prefetchLimited()) pager.retry()
        }
    }
}
