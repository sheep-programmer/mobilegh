package com.mobilegh.ui.screens

import android.os.SystemClock
import android.util.LruCache
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mobilegh.R
import com.mobilegh.data.*
import com.mobilegh.i18n.I18n
import com.mobilegh.i18n.tr
import com.mobilegh.i18n.trc
import com.mobilegh.i18n.trf
import com.mobilegh.nav.LocalNav
import com.mobilegh.nav.Pager
import com.mobilegh.nav.PagerPage
import com.mobilegh.nav.Screen
import com.mobilegh.nav.Tab
import com.mobilegh.nav.rememberBrowsePager
import com.mobilegh.nav.rememberPager
import com.mobilegh.nav.retain
import com.mobilegh.nav.searchHasNextPage
import com.mobilegh.ui.components.*
import com.mobilegh.ui.theme.Dimens
import com.mobilegh.ui.theme.Gh
import com.mobilegh.ui.theme.GhColors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.json.JsonArray
import java.io.File
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters
import kotlin.random.Random

private data class RecommendationSearch(val query: String, val seed: Int)

/** 「活动」的列表和瀑布流共用每个分类的分页数据，滚动位置各自保留。「动态」独立加载。 */
@Composable
fun ExploreScreen() {
    val nav = LocalNav.current
    val login = Session.login
    var selectedTab by rememberSaveable { mutableIntStateOf(0) } // 0: 活动 (默认), 1: 动态
    var cat by rememberSaveable { mutableStateOf(EventCat.All) }
    val waterfall = Session.exploreWaterfall
    var selectedChannel by rememberSaveable { mutableStateOf(ExploreChannel.Recommended) }
    val channel = selectedChannel
    val apiBase = Net.apiBase
    val generation = Session.generation
    val refreshClaim = "explore-activity-stream:$apiBase:${channel.name}"
    val pagerKey = "$refreshClaim:$generation"
    var refreshSeed by retain("$pagerKey:shuffle") { mutableIntStateOf(Random.nextInt()) }
    val activityState = rememberEntryLazyListState("$pagerKey:list")
    val gridState = retain("$pagerKey:grid") { LazyStaggeredGridState() }
    val feedState = rememberEntryLazyListState("explore-feed:$login:${cat.name}")

    com.mobilegh.nav.OnTabReselect(Tab.Explore) {
        when {
            selectedTab != 0 -> feedState.fastScrollToTop()
            waterfall -> gridState.fastScrollToTop()
            else -> activityState.fastScrollToTop()
        }
    }

    Page(
        title = tr("探索"),
        back = false,
        contentWindowInsets = WindowInsets(0),
        actions = {
            if (selectedTab == 0) {
                OcButton(
                    if (waterfall) R.drawable.oc_list_unordered else R.drawable.oc_apps,
                    onClick = { Session.chooseExploreWaterfall(!waterfall) },
                    description = if (waterfall) tr("切换到列表视图") else tr("切换到瀑布流"),
                )
                if (waterfall) ExploreGridNextButton(gridState) else ExploreNextButton(activityState, 2)
            } else if (login != null) {
                ExploreNextButton(feedState, 1)
            }
            OcButton(R.drawable.oc_search, { nav.push(Screen.Search()) }, description = tr("搜索"))
        },
    ) { pad ->
        Column(
            Modifier
                .padding(pad)
                .fillMaxSize(),
        ) {
            // 两个标签切换：一个是「活动」，一个是「动态」，默认是「活动」
            Segmented(
                options = listOf(trc("活动", "explore"), tr("动态")),
                selected = selectedTab,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = Dimens.pagePadding, vertical = 8.dp),
            ) { selectedTab = it }

            // 直接切换内容，不做滑动/淡入淡出：两段内容同时过渡时透明度会回落，表现为闪烁；
            // 两个标签的列表状态都已保留（retain / 外提的 LazyListState），切换无需动画。
            Box(Modifier.weight(1f).fillMaxWidth()) {
                val tab = selectedTab
                if (tab == 0) {
                    var refreshCached by retain("$pagerKey:refresh-cache") { mutableStateOf(false) }
                    var committedSearch by retain("$pagerKey:search") { mutableStateOf<RecommendationSearch?>(null) }
                    val isCurrent = { Net.apiBase == apiBase && Session.generation == generation }
                    val hotPager = rememberPager(pagerKey, GitHub.PER, fetchPage = { page, force ->
                        val search = if (page == 1) {
                            // 按周取整，同一周内可复用磁盘缓存。
                            val monday = LocalDate.now().with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
                            RecommendationSearch(channel.query(monday), refreshSeed)
                        } else checkNotNull(committedSearch)
                        val q = search.query
                        val cache = if (page == 1 && apiBase == "https://api.github.com") {
                            ExplorePageCache(File(Api.cacheDir, channel.cacheFile))
                        } else null
                        val cached = if (force || cache == null) null else withContext(Dispatchers.IO) { cache.read(q) }
                        if (!isCurrent()) throw CancellationException("Explore source changed")
                        val order = cached?.seed ?: search.seed
                        val result = cached?.result ?: GitHub.searchRepos(q, "stars", page, force)
                        if (!isCurrent()) throw CancellationException("Explore source changed")
                        PagerPage(
                            result.items.shuffled(Random(order + page * 41L)),
                            hasMore = result.items.isNotEmpty() && searchHasNextPage(page, GitHub.PER, result.totalCount),
                            onCommit = {
                                if (page == 1) {
                                    refreshSeed = order
                                    committedSearch = search.copy(seed = order)
                                    refreshCached = cached?.stale == true && ProcessRefreshClaims.claim(refreshClaim)
                                    if (cached == null) cache?.writeAfterCommit(q, result, order, isCurrent)
                                }
                            },
                        )
                    })
                    LaunchedEffect(hotPager, refreshCached, hotPager.loading) {
                        if (refreshCached && !hotPager.loading) {
                            refreshCached = false
                            hotPager.refreshSilently()
                        }
                    }
                    val shuffle = {
                        refreshCached = false
                        refreshSeed = Random.nextInt()
                    }
                    val changeBatch = {
                        shuffle()
                        hotPager.refresh()
                        if (waterfall) gridState.requestScrollToItem(0) else activityState.requestScrollToItem(0)
                    }
                    var languages by remember(hotPager) { mutableStateOf<List<Repo>?>(null) }
                    val openLanguages = { languages = hotPager.items.toList() }
                    languages?.let { repos ->
                        ExploreLanguagesSheet(repos, onDismiss = { languages = null }) {
                            languages = null
                            nav.openRepo(it)
                        }
                    }
                    Column(Modifier.fillMaxSize()) {
                        if (waterfall || channel != ExploreChannel.Recommended) {
                            ExploreChannelBar(
                                channel, onSelect = { selectedChannel = it },
                                shuffleEnabled = !hotPager.loading && !hotPager.silentRefreshing,
                                onShuffle = changeBatch,
                                onLanguages = openLanguages.takeIf { hotPager.items.isNotEmpty() },
                            )
                        }
                        if (waterfall) {
                            ExploreWaterfall(hotPager, gridState, onRefresh = shuffle)
                        } else {
                            ExploreList(hotPager, activityState, shuffle, changeBatch, channel == ExploreChannel.Recommended, openLanguages)
                        }
                    }
                } else if (login == null) {
                    EmptyState(
                        tr("登录 GitHub 查看你关注的动态"), R.drawable.oc_pulse,
                        Modifier.fillMaxSize(), tr("去登录"), { nav.push(Screen.Login) },
                    )
                } else {
                    val feed = rememberBrowsePager("explore-activity:$login", "events", cacheKey = "feed:$login") { page, force ->
                        GitHub.received(login, page, force)
                    }
                    val index = rememberFeedIndex(login, feedState, cat) { feed.items.toList() }
                    RegisterScrollTop(feedState)
                    Column(Modifier.fillMaxSize()) {
                        SectionTitle(tr("关注动态")) {
                            Dropdown(
                                label = cat.label,
                                options = EventCat.filterOptions.map { it.label },
                                onSelect = { cat = EventCat.filterOptions[it] },
                                active = cat != EventCat.All,
                            )
                        }
                        RefreshBox(
                            feed.refreshing,
                            { feed.pullRefresh(keepPages = cat != EventCat.All || feedState.canScrollBackward) },
                            Modifier.fillMaxSize().clipToBounds(), feed.error.takeIf { feed.items.isNotEmpty() },
                        ) {
                            FeedList(
                                feed, feedState, index, cat,
                                onClear = { cat = EventCat.All },
                                onExplore = { selectedTab = 0 },
                                renderEvent = { ExploreActivityCard(it) },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ExploreList(
    hotPager: Pager<Repo>,
    activityState: LazyListState,
    shuffle: () -> Unit,
    changeBatch: () -> Unit,
    showShuffle: Boolean,
    openLanguages: () -> Unit,
) {
    val nav = LocalNav.current
    val g = Gh.c
    PrefetchExplorePreviews(hotPager, activityState) {
        if (activityState.isScrollInProgress) null else activityState.layoutInfo.visibleItemsInfo
            .lastOrNull { it.key is Long }?.key as? Long
    }
    PagedList(
        pager = hotPager,
        modifier = Modifier.fillMaxSize(),
        state = activityState,
        contentPadding = PaddingValues(bottom = 16.dp),
        boxed = false,
        divider = false,
        onRefresh = shuffle,
        header = {
            item(key = "discover") {
                SectionTitle(tr("发现"))
                Card(Modifier.fillMaxWidth().padding(horizontal = Dimens.pagePadding)) {
                    Column {
                        DiscoverEntryRow(
                            icon = R.drawable.oc_flame,
                            tint = g.severe,
                            title = tr("热门仓库"),
                            subtitle = tr("查看 GitHub 每日、每周、每月热门趋势"),
                            onClick = { nav.push(Screen.Trending) },
                        )
                        HDivider()
                        DiscoverEntryRow(
                            icon = R.drawable.oc_bookmark,
                            tint = g.done,
                            title = tr("精选列表"),
                            subtitle = tr("探索优质开源项目集合与技术指南"),
                            onClick = { nav.push(Screen.CuratedLists) },
                        )
                        HDivider()
                        DiscoverEntryRow(
                            icon = R.drawable.oc_apps,
                            tint = g.accent,
                            title = "GitHub Marketplace",
                            subtitle = tr("查找应用和工作流组件"),
                            onClick = { nav.push(Screen.Marketplace()) },
                        )
                    }
                }
            }
            item(key = "recommendations") {
                SectionTitle(tr("热门推荐")) {
                    if (showShuffle) Row(verticalAlignment = Alignment.CenterVertically) {
                        OcButton(R.drawable.oc_graph, openLanguages, enabled = hotPager.items.isNotEmpty(), description = tr("项目语言分布"))
                        SectionActionChip(tr("换一批"), enabled = !hotPager.loading, onClick = changeBatch)
                    }
                }
            }
        },
        itemKey = { it.id },
    ) { repo ->
        val visible by remember(activityState, repo.id) {
            derivedStateOf { activityState.layoutInfo.visibleItemsInfo.any { it.key == repo.id } }
        }
        Box(Modifier.padding(horizontal = Dimens.pagePadding).padding(bottom = 12.dp)) {
            RecommendedRepoCard(repo, visible)
        }
    }
}

@Composable
private fun ExploreNextButton(listState: LazyListState, firstContentIndex: Int) {
    val scope = key(listState) { rememberCoroutineScope() }
    OcButton(
        R.drawable.oc_arrow_down,
        description = tr("继续下滑"),
        enabled = listState.canScrollForward,
        onClick = {
            scope.launch {
                val last = listState.layoutInfo.totalItemsCount - 1
                if (last < 0) return@launch
                val next = (listState.firstVisibleItemIndex + 1).coerceAtLeast(firstContentIndex).coerceAtMost(last)
                listState.animateScrollToItem(next)
            }
        },
    )
}

internal object ExplorePreviewGate {
    private val permits = Semaphore(2)

    suspend fun <T> withPermit(block: suspend () -> T): T = permits.withPermit { block() }
}

@Composable
internal fun rememberRepoPreview(repo: Repo, visible: Boolean): ExplorePreview? {
    if (repo.isPrivate || repo.owner.login.isBlank() || repo.name.isBlank() || Net.isPrivate(repo.owner.login, repo.name)) return null
    val slot = remember(repo.id, repo.owner.login, repo.name, repo.defaultBranch, Session.generation, Net.apiBase) {
        explorePreviewSlot(repo)
    } ?: return null
    var preview by remember(slot) { mutableStateOf(slot.peek()?.data) }
    val scrolling = LocalListScrolling.current
    val reads = rememberExploreReads()
    LaunchedEffect(reads, slot, visible, repo.pushedAt) {
        if (!visible) return@LaunchedEffect
        if (scrolling() && !slot.mayHaveSnapshot()) kotlinx.coroutines.delay(80)
        reads.observe(repo, slot) { preview = it }
    }
    return preview
}

@Composable
internal fun rememberRepoDesc(o: String, r: String): String? {
    return rememberRepoMeta(o, r).first
}

@Composable
private fun rememberRepoMeta(o: String, r: String): Pair<String?, String?> {
    if (o.isBlank() || r.isBlank()) return null to null
    val slot = remember(o, r, Session.generation, Net.apiBase) { repoSlot(o, r) } ?: return null to null
    var repo by remember(slot) { mutableStateOf(slot.peek()?.data) }
    LaunchedEffect(slot) {
        if (slot.peek() == null && slot.mayHaveSnapshot()) Net.deferImageMirrors(o, r)
        val version = slot.version()
        fun current() = slot.current() && slot.version() == version
        val cached = slot.peek() ?: slot.takeIf { it.mayHaveSnapshot() }?.read()
        if (!current()) return@LaunchedEffect
        if (cached != null) {
            repo = cached.data
            if (!slot.stale(cached)) return@LaunchedEffect
        }
        ExplorePreviewGate.withPermit {
            if (!current()) return@withPermit
            val latest = slot.peek()
            if (latest != null && latest !== cached) {
                repo = latest.data
                return@withPermit
            }
            try {
                val loaded = GitHub.repo(o, r, force = cached != null)
                if (current()) {
                    if (slot.peek() === latest) slot.save(loaded, version)
                    repo = slot.peek()?.data ?: loaded
                }
            } catch (error: CancellationException) {
                throw error
            } catch (failure: Exception) {
                if (current() && slot.peek() === latest && slot.discardIfGone(failure)) repo = null
            }
        }
    }
    return repo?.description?.takeIf { it.isNotBlank() } to repo?.owner?.avatarUrl?.takeIf { it.isNotBlank() }
}

/** 推荐仓库精美卡片（保证简介展示，限制一半内容预览，点击进入仓库详情） */
@Composable
private fun RecommendedRepoCard(repo: Repo, visible: Boolean) {
    val nav = LocalNav.current
    val g = Gh.c
    val owner = repo.owner.login
    val name = repo.name
    val snippet = rememberRepoPreview(repo, visible)?.text

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(Dimens.cardRadius))
            .clickable { nav.openRepo(repo) },
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(Dimens.cardPadding),
        ) {
            // 头部行：仓库头像 + owner / repo + 语言与 Star
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Avatar(
                    repo.owner.avatarUrl,
                    size = 20.dp,
                    square = repo.owner.type == "Organization",
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    buildAnnotatedString {
                        withStyle(SpanStyle(color = g.fgMuted)) { append("$owner / ") }
                        withStyle(SpanStyle(fontWeight = FontWeight.SemiBold, color = g.accent)) { append(name) }
                    },
                    fontSize = 15.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                if (!repo.language.isNullOrBlank()) {
                    LangDot(repo.language)
                    Spacer(Modifier.width(4.dp))
                    Text(repo.language, Modifier.widthIn(max = 88.dp), fontSize = 12.sp, color = g.fgMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Spacer(Modifier.width(8.dp))
                }
                IconText(R.drawable.oc_star, fmtCount(repo.stargazersCount))
            }

            Spacer(Modifier.height(8.dp))

            // 简介 (Description): 保证展示，每个仓库起码简介要有
            val desc = repo.description?.takeIf { it.isNotBlank() }
                ?: repo.topics.takeIf { it.isNotEmpty() }?.joinToString(", ") { "#$it" }
                ?: tr("热门开源项目，点击查看代码与详细文档")

            TranslatableText(
                text = desc,
                translatable = !repo.description.isNullOrBlank(),
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                color = g.fg,
                lineHeight = 20.sp,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )

            // Topics tags 标签
            if (repo.topics.isNotEmpty()) {
                Spacer(Modifier.height(6.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    repo.topics.take(4).forEach { topic ->
                        Box(
                            Modifier
                                .background(g.accentSubtle, RoundedCornerShape(50))
                                .padding(horizontal = 8.dp, vertical = 2.dp),
                        ) {
                            Text(
                                topic,
                                fontSize = 11.sp,
                                color = g.accent,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(10.dp))

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(g.canvasSubtle)
                    .border(0.5.dp, g.borderMuted, RoundedCornerShape(8.dp))
                    .padding(horizontal = 12.dp, vertical = 10.dp),
            ) {
                Column(Modifier.fillMaxWidth()) {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Oc(R.drawable.oc_book, g.fgMuted, 13.dp)
                        Spacer(Modifier.width(6.dp))
                        Text(
                            if (snippet == null) tr("仓库概览") else "README",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = g.fgMuted,
                        )
                        Spacer(Modifier.weight(1f))
                        Text(
                            repo.defaultBranch,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            fontSize = 12.sp,
                            color = g.fgMuted,
                        )
                    }

                    Spacer(Modifier.height(8.dp))

                    val preview = snippet ?: remember(repo, I18n.isEnglish) {
                        buildString {
                            append(trf("最新推送：{0}", relTime(repo.pushedAt ?: repo.updatedAt)))
                            append("\nForks  ${fmtCount(repo.forksCount)}")
                            append("\nIssues  ${fmtCount(repo.openIssuesCount)}")
                            if (repo.license != null) {
                                append('\n').append(trf("协议：{0}", repo.license.name))
                            }
                        }
                    }

                    TranslatableText(
                        preview,
                        Modifier.fillMaxWidth(),
                        translatable = snippet != null,
                        fontSize = 13.sp,
                        color = g.fgMuted,
                        lineHeight = 20.sp,
                        minLines = 6,
                        maxLines = 6,
                        overflow = TextOverflow.Ellipsis,
                    )

                    Spacer(Modifier.height(6.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            tr("查看仓库全部内容与代码"),
                            fontSize = 12.sp,
                            color = g.accent,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Oc(R.drawable.oc_chevron_right, g.accent, 12.dp)
                    }
                }
            }
        }
    }
}

/** 发现区入口行（热门仓库 / 精选列表） */
@Composable
private fun DiscoverEntryRow(
    icon: Int,
    tint: Color,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
) {
    val g = Gh.c
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = onClick)
            .padding(Dimens.cardPadding),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MenuIcon(icon, tint)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = g.fg)
            Spacer(Modifier.height(2.dp))
            Text(subtitle, fontSize = 12.sp, color = g.fgMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Oc(R.drawable.oc_chevron_right, g.fgMuted, 16.dp)
    }
}

/** 类似官方 GitHub App 的精美活动卡片（统一使用 describeEvent，支持全量事件详情与直达跳转） */
@Composable
internal fun ExploreActivityCard(e: Event) {
    val nav = LocalNav.current
    val g = Gh.c
    val (o, r) = remember(e.repo.name) { e.repo.name.substringBefore('/') to e.repo.name.substringAfter('/', "") }
    val repo = remember(o, r) { Screen.Repo(o, r) }
    val desc = remember(e, I18n.isEnglish) { describeEvent(e, repo) }
    val badgeColor = eventToneColor(desc.tone, g)
    val (repoDesc, repoOwnerAvatar) = rememberRepoMeta(o, r)
    val repoAvatarUrl = remember(e.actor, o, repoOwnerAvatar) {
        repoOwnerAvatar?.takeIf { it.isNotBlank() }
            ?: e.actor.avatarUrl.takeIf { e.actor.login.equals(o, ignoreCase = true) && it.isNotBlank() }
            ?: o.takeIf { it.isNotBlank() }?.let { "https://avatars.githubusercontent.com/$it" }
    }

    Column(Modifier.fillMaxWidth()) {
        // 头部：用户头像 + 角标 + 行为描述 + 时间
        Row(
            Modifier.fillMaxWidth().padding(bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(36.dp)) {
                Avatar(
                    e.actor.avatarUrl,
                    size = 32.dp,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .clickable { nav.push(Screen.Profile(e.actor.login)) },
                )
                Box(
                    modifier = Modifier
                        .size(16.dp)
                        .align(Alignment.BottomEnd)
                        .clip(CircleShape)
                        .background(g.canvas)
                        .padding(1.dp)
                        .clip(CircleShape)
                        .background(badgeColor),
                    contentAlignment = Alignment.Center,
                ) {
                    Oc(desc.icon, g.canvas, 9.dp)
                }
            }
            Spacer(Modifier.width(10.dp))
            Text(
                buildAnnotatedString {
                    withStyle(SpanStyle(fontWeight = FontWeight.SemiBold, color = g.fg)) {
                        append(e.actor.displayLogin ?: e.actor.login)
                    }
                    withStyle(SpanStyle(color = g.fgMuted)) {
                        append("  ${desc.action}")
                    }
                },
                fontSize = 13.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(8.dp))
            Text(relTime(e.createdAt), fontSize = 12.sp, color = g.fgMuted)
        }

        // 卡片主体
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { nav.push(desc.target) },
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(Dimens.cardPadding),
            ) {
                // 仓库行（小头像 + owner/repo）
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(4.dp)).clickable { nav.push(repo) },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Avatar(repoAvatarUrl, size = 16.dp)
                    Spacer(Modifier.width(6.dp))
                    Text(
                        "$o / $r",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = g.fgMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                }
                Spacer(Modifier.height(8.dp))

                // 对象大标题（评论所属 Issue/PR、删除的分支/标签名、提交首行、讨论标题等）
                TranslatableText(
                    desc.title,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = g.fg,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    translatable = desc.translatableTitle,
                )

                // 仅仓库级动态允许回退展示仓库简介；具体操作始终展示事件自身内容
                val usingRepoDesc = (e.type == "WatchEvent" && !repoDesc.isNullOrBlank()) ||
                    (desc.detail.isNullOrBlank() && desc.allowRepoDescFallback && !repoDesc.isNullOrBlank())
                val displayBody = when {
                    usingRepoDesc -> repoDesc
                    !desc.detail.isNullOrBlank() -> desc.detail
                    else -> null
                }

                if (!displayBody.isNullOrBlank()) {
                    Spacer(Modifier.height(6.dp))
                    TranslatableText(
                        displayBody.trim(),
                        fontSize = 13.sp,
                        color = g.fgMuted,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                        lineHeight = 18.sp,
                        translatable = usingRepoDesc || desc.translatableDetail,
                    )
                }

                if (desc.commits.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        desc.commits.forEach { commit ->
                            EventCommit(repo, commit) { nav.push(desc.target) }
                        }
                    }
                }

                Spacer(Modifier.height(10.dp))

                SectionActionChip(desc.actionLabel) { nav.push(desc.target) }
            }
        }
    }
}

private class ExploreFirstPages<T> {
    private data class Entry<T>(val result: SearchResult<T>, val at: Long)

    private val pages = LruCache<String, Entry<T>>(24)

    fun read(key: String): SearchResult<T>? {
        val entry = pages.get(key) ?: return null
        return entry.result.takeIf { SystemClock.elapsedRealtime() - entry.at <= 2 * 60_000L }
    }

    fun write(key: String, result: SearchResult<T>) {
        if (!result.incompleteResults) pages.put(key, Entry(result, SystemClock.elapsedRealtime()))
    }
}

private val exploreRepoFirstPages by lazy { ExploreFirstPages<Repo>() }
private val exploreUserFirstPages by lazy { ExploreFirstPages<User>() }

@Composable
private fun <T> rememberExploreSearchPager(
    key: String,
    firstPages: ExploreFirstPages<T>,
    queryForFirstPage: () -> String,
    fetch: suspend (query: String, page: Int, force: Boolean) -> SearchResult<T>,
): Pager<T> {
    val apiBase = Net.apiBase
    val generation = Session.generation
    val pagerKey = "$key:$apiBase:$generation"
    var committedQuery by retain("$pagerKey:query") { mutableStateOf<String?>(null) }
    return rememberPager(pagerKey, GitHub.PER, fetchPage = { page, force ->
        val query = if (page == 1) queryForFirstPage() else checkNotNull(committedQuery)
        val cacheKey = "$pagerKey:$query"
        val cached = if (page == 1 && !force) firstPages.read(cacheKey) else null
        if (Net.apiBase != apiBase) throw CancellationException("Explore source changed")
        val result = cached ?: fetch(query, page, force)
        if (Net.apiBase != apiBase) throw CancellationException("Explore source changed")
        PagerPage(
            result.items,
            hasMore = result.items.isNotEmpty() && searchHasNextPage(page, GitHub.PER, result.totalCount),
            onCommit = {
                if (page == 1) {
                    committedQuery = query
                    if (cached == null) firstPages.write(cacheKey, result)
                }
            },
        )
    })
}

/** 热门趋势页面：热门仓库 + 热门开发者，支持按周期和语言筛选 */
@Composable
fun TrendingScreen() {
    val g = Gh.c
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var trend by rememberSaveable { mutableIntStateOf(0) }
    var langIndex by rememberSaveable { mutableIntStateOf(0) }
    val trendRanges = listOf(7L to tr("本周"), 30L to tr("本月"), 1L to tr("今天"))
    val languages = listOf(
        tr("全部语言"), "Kotlin", "Java", "Python", "Go", "Rust", "TypeScript", "JavaScript", "Swift", "C++", "C#"
    )
    val repoState = rememberLazyListState()
    val userState = rememberLazyListState()

    var lastRepoFilter by rememberSaveable { mutableStateOf<Pair<Int, Int>?>(null) }
    LaunchedEffect(trend, langIndex) {
        val current = trend to langIndex
        if (lastRepoFilter != null && lastRepoFilter != current) {
            repoState.scrollToItem(0)
        }
        lastRepoFilter = current
    }

    var lastUserLang by rememberSaveable { mutableStateOf<Int?>(null) }
    LaunchedEffect(langIndex) {
        if (lastUserLang != null && lastUserLang != langIndex) {
            userState.scrollToItem(0)
        }
        lastUserLang = langIndex
    }

    Page(tr("热门仓库"), back = true) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            Spacer(Modifier.height(10.dp))
            Chips(listOf(tr("热门仓库"), tr("热门开发者")), tab) { tab = it }
            val langPart = if (langIndex == 0) "" else " language:${languages[langIndex]}"

            if (tab == 0) {
                val days = trendRanges[trend].first
                val trending = rememberExploreSearchPager(
                    "trend-repo:$trend:$langIndex",
                    exploreRepoFirstPages,
                    queryForFirstPage = { "created:>${LocalDate.now().minusDays(days)}$langPart" },
                ) { query, page, force ->
                    GitHub.searchRepos(query, "stars", page, force)
                }
                PagedList(trending, state = repoState, itemKey = { it.id }, header = {
                    item {
                        FlowRow(
                            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            itemVerticalAlignment = Alignment.CenterVertically,
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Oc(R.drawable.oc_flame, g.attention, 18.dp, Modifier.padding(end = 6.dp))
                                Text(tr("新晋热门仓库"), fontWeight = FontWeight.SemiBold, fontSize = 16.sp, color = g.fg)
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                Dropdown(languages[langIndex], languages, { langIndex = it })
                                Dropdown(trendRanges[trend].second, trendRanges.map { it.second }, { trend = it })
                            }
                        }
                        HDivider()
                    }
                }) { RepoItem(it, extra = it.createdAt?.take(10)?.let { d -> trf("创建于 {0}", d) }) }
            } else {
                val trendingUsers = rememberExploreSearchPager(
                    "trend-user:$langIndex",
                    exploreUserFirstPages,
                    queryForFirstPage = { "type:user followers:>30$langPart" },
                ) { query, page, force ->
                    GitHub.searchUsers(query, page, force = force)
                }
                PagedList(trendingUsers, state = userState, itemKey = { it.id }, header = {
                    item {
                        FlowRow(
                            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            itemVerticalAlignment = Alignment.CenterVertically,
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Oc(R.drawable.oc_people, g.accent, 18.dp, Modifier.padding(end = 6.dp))
                                Text(tr("热门开发者"), fontWeight = FontWeight.SemiBold, fontSize = 16.sp, color = g.fg)
                            }
                            Dropdown(languages[langIndex], languages, { langIndex = it })
                        }
                        HDivider()
                    }
                }) { UserItem(it) }
            }
        }
    }
}

/** 精选列表页面：Awesome 系列与优质开源项目集合 */
@Composable
fun CuratedListsScreen() {
    val nav = LocalNav.current
    var catIndex by rememberSaveable { mutableIntStateOf(0) }
    val categories = remember {
        listOf(
            tr("全部") to "topic:awesome stars:>5000",
            tr("移动开发") to "awesome-android OR awesome-ios OR awesome-flutter OR awesome-swift OR awesome-kotlin in:name stars:>300",
            tr("AI 与大模型") to "awesome-machine-learning OR awesome-llm OR awesome-chatgpt OR awesome-deep-learning OR awesome-generative-ai in:name stars:>300",
            tr("前端开发") to "awesome-react OR awesome-vue OR awesome-javascript OR awesome-frontend OR awesome-css in:name stars:>500",
            tr("后端与架构") to "awesome-go OR awesome-python OR awesome-java OR awesome-rust OR awesome-kubernetes OR awesome-docker in:name stars:>1000",
            tr("学习与面试") to "roadmap OR interview in:name stars:>5000",
        )
    }
    val query = categories[catIndex].second
    val pager = rememberExploreSearchPager(
        "curated:$catIndex",
        exploreRepoFirstPages,
        queryForFirstPage = { query },
    ) { q, page, force ->
        GitHub.searchRepos(q, "stars", page, force)
    }
    val state = rememberLazyListState()
    LaunchedEffect(catIndex) {
        state.scrollToItem(0)
    }

    Page(tr("精选列表"), back = true) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            Spacer(Modifier.height(8.dp))
            Chips(categories.map { it.first }, catIndex) { catIndex = it }
            Spacer(Modifier.height(6.dp))
            PagedList(
                pager,
                state = state,
                itemKey = { it.id },
            ) { repo ->
                RepoItem(repo)
            }
        }
    }
}
