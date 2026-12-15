package com.mobilegh.ui.screens

import android.os.SystemClock
import android.util.LruCache
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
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
import org.jsoup.Jsoup
import java.io.File
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters
import kotlin.random.Random

private data class RecommendationSearch(val query: String, val seed: Int)

/**
 * 探索主页：对标官方 GitHub App 设计。
 * 顶部支持「活动」与「动态」双标签切换，默认展示「活动」。
 * 「活动」展示发现入口与最近热门推荐仓库（含简介与一半内容预览）；「动态」展示关注事件流。
 */
@Composable
fun ExploreScreen() {
    val nav = LocalNav.current
    val g = Gh.c
    val login = Session.login
    var selectedTab by rememberSaveable { mutableIntStateOf(0) } // 0: 活动 (默认), 1: 动态
    var cat by rememberSaveable { mutableStateOf(EventCat.All) }
    var refreshSeed by retain("explore-shuffle") { mutableIntStateOf(Random.nextInt()) }

    val activityState = rememberLazyListState()
    val feedState = rememberEntryLazyListState("explore-feed:$login:${cat.name}")

    com.mobilegh.nav.OnTabReselect(Tab.Explore) {
        if (selectedTab == 0) {
            activityState.animateScrollToItem(0)
        } else {
            feedState.animateScrollToItem(0)
        }
    }

    Page(
        title = tr("探索"),
        back = false,
        contentWindowInsets = WindowInsets(0),
        actions = {
            if (selectedTab == 0 || login != null) {
                ExploreNextButton(if (selectedTab == 0) activityState else feedState, if (selectedTab == 0) 2 else 1)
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
                    val apiBase = Net.apiBase
                    val generation = Session.generation
                    val refreshClaim = "explore-activity-stream:$apiBase"
                    val pagerKey = "$refreshClaim:$generation"
                    var refreshCached by retain("$pagerKey:refresh-cache") { mutableStateOf(false) }
                    var committedSearch by retain("$pagerKey:search") { mutableStateOf<RecommendationSearch?>(null) }
                    val isCurrent = { Net.apiBase == apiBase && Session.generation == generation }
                    val hotPager = rememberPager(pagerKey, GitHub.PER, fetchPage = { page, force ->
                        val search = if (page == 1) {
                            // 按周取整，同一周内可复用磁盘缓存。
                            val monday = LocalDate.now().with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
                            RecommendationSearch("is:public created:>${monday.minusDays(45)} stars:>30", refreshSeed)
                        } else checkNotNull(committedSearch)
                        val q = search.query
                        val cache = if (page == 1 && apiBase == "https://api.github.com") {
                            ExplorePageCache(File(Api.cacheDir, "explore-recommendations.json"))
                        } else null
                        val cached = if (force || cache == null) null else withContext(Dispatchers.IO) { cache.read(q) }
                        if (!isCurrent()) throw CancellationException("Explore source changed")
                        val result = cached?.result ?: GitHub.searchRepos(q, "stars", page, force)
                        if (!isCurrent()) throw CancellationException("Explore source changed")
                        PagerPage(
                            result.items.shuffled(Random(search.seed + page * 41L)),
                            hasMore = result.items.isNotEmpty() && searchHasNextPage(page, GitHub.PER, result.totalCount),
                            onCommit = {
                                if (page == 1) {
                                    committedSearch = search
                                    refreshCached = cached?.stale == true && ProcessRefreshClaims.claim(refreshClaim)
                                    if (cached == null) cache?.writeAfterCommit(q, result, isCurrent)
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
                    PagedList(
                        pager = hotPager,
                        modifier = Modifier.fillMaxSize(),
                        state = activityState,
                        contentPadding = PaddingValues(bottom = 16.dp),
                        boxed = false,
                        divider = false,
                        onRefresh = {
                            refreshCached = false
                            refreshSeed = Random.nextInt()
                        },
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
                                    SectionActionChip(tr("换一批"), enabled = !hotPager.loading) {
                                        refreshCached = false
                                        refreshSeed = Random.nextInt()
                                        hotPager.refresh()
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

/** 仓库内容及简介预览缓存 */
private object RepoPreviewCache {
    data class Preview(val text: String?, val retryAfter: Long = 0)

    val snippets = LruCache<String, Preview>(128)
    val metadata = LruCache<String, Pair<String?, String?>>(128)
}

internal object ExplorePreviewGate {
    private val permits = Semaphore(2)

    suspend fun <T> withPermit(block: suspend () -> T): T = permits.withPermit { block() }
}

private data class SnippetState(val text: String? = null, val resolved: Boolean = false)

@Composable
private fun rememberRepoPreviewSnippet(owner: String, name: String, visible: Boolean): SnippetState {
    val generation = Session.generation
    val apiBase = Net.apiBase
    val key = "$apiBase:$generation:$owner/$name"
    var state by remember(key) {
        val cached = RepoPreviewCache.snippets.get(key)
        val now = android.os.SystemClock.elapsedRealtime()
        val resolved = cached != null && (cached.text != null || now < cached.retryAfter)
        mutableStateOf(SnippetState(text = cached?.text, resolved = resolved))
    }
    LaunchedEffect(key, visible) {
        if (!visible || state.resolved || owner.isBlank() || name.isBlank()) return@LaunchedEffect
        val loaded = ExplorePreviewGate.withPermit {
            val cached = RepoPreviewCache.snippets.get(key)
            val now = android.os.SystemClock.elapsedRealtime()
            if (cached != null && (cached.text != null || now < cached.retryAfter)) {
                return@withPermit SnippetState(text = cached.text, resolved = true)
            }
            val text = try {
                defaultReadmeHtml(owner, name)?.let { html ->
                    withContext(Dispatchers.Default) { repoPreviewText(html) }
                }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                null
            }
            if (Session.generation != generation || Net.apiBase != apiBase) return@withPermit null
            val retryAfter = if (text == null) android.os.SystemClock.elapsedRealtime() + 60_000 else 0L
            RepoPreviewCache.snippets.put(key, RepoPreviewCache.Preview(text, retryAfter))
            SnippetState(text = text, resolved = true)
        }
        if (loaded != null) state = loaded
    }
    return state
}

private fun repoPreviewText(html: String): String? {
    val body = Jsoup.parseBodyFragment(html).body()
    body.select("script, style, img").remove()
    return buildString {
        for (element in body.select("h1, h2, h3, h4, h5, h6, p, li, blockquote, pre")) {
            if (length >= 1500) break
            if (element.parents().any { it.tagName() == "li" }) continue
            val text = element.text().trim()
            if (text.isEmpty()) continue
            if (element.tagName().startsWith("h")) append('\n')
            appendLine(text.take((1500 - length).coerceAtLeast(0)))
        }
    }.trim().takeIf { it.isNotEmpty() }
}

@Composable
internal fun rememberRepoDesc(o: String, r: String): String? {
    return rememberRepoMeta(o, r).first
}

@Composable
private fun rememberRepoMeta(o: String, r: String): Pair<String?, String?> {
    val generation = Session.generation
    val apiBase = Net.apiBase
    val key = "$apiBase:$generation:$o/$r"
    var metadata by remember(key) { mutableStateOf<Pair<String?, String?>?>(RepoPreviewCache.metadata.get(key)) }
    LaunchedEffect(key) {
        if (metadata != null || o.isBlank() || r.isBlank()) return@LaunchedEffect
        metadata = ExplorePreviewGate.withPermit {
            RepoPreviewCache.metadata.get(key)?.let { return@withPermit it }
            val repo = try {
                GitHub.repo(o, r)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                return@withPermit null
            }
            if (Session.generation != generation || Net.apiBase != apiBase) return@withPermit null
            val loaded = repo.description?.takeIf { it.isNotBlank() } to repo.owner.avatarUrl.takeIf { it.isNotBlank() }
            RepoPreviewCache.metadata.put(key, loaded)
            loaded
        }
    }
    return metadata ?: (null to null)
}

/** 推荐仓库精美卡片（保证简介展示，限制一半内容预览，点击进入仓库详情） */
@Composable
private fun RecommendedRepoCard(repo: Repo, visible: Boolean) {
    val nav = LocalNav.current
    val g = Gh.c
    val owner = repo.owner.login
    val name = repo.name
    val snippetState = rememberRepoPreviewSnippet(owner, name, visible)
    val snippet = snippetState.text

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

            Text(
                text = desc,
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

                    Text(
                        preview,
                        Modifier.fillMaxWidth(),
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

/** 活动动态卡片描述数据 */
private data class ExploreCardDesc(
    val actorAction: String,
    val badgeIcon: Int,
    val badgeColor: Color,
    val title: String,
    val body: String?,
    val actionLabel: String,
    val target: Screen,
)

/** 构造与官方 GitHub App 一致的活动卡片内容 */
private fun buildExploreCard(e: Event, o: String, r: String, colors: GhColors): ExploreCardDesc {
    val p = e.payload
    val repo = Screen.Repo(o, r)
    return when (e.type) {
        "ReleaseEvent" -> {
            val rel = p.obj("release")
            val tag = rel.str("tag_name")
            val name = rel.str("name")?.takeIf { it.isNotBlank() } ?: tag ?: "$o/$r"
            ExploreCardDesc(
                actorAction = tr("发布了一个版本"),
                badgeIcon = R.drawable.oc_tag,
                badgeColor = colors.success,
                title = name,
                body = rel.str("body"),
                actionLabel = tr("查看发布详情"),
                target = Screen.Releases(o, r, tag = tag),
            )
        }
        "PullRequestEvent" -> {
            val pr = p.obj("pull_request")
            val merged = pr.str("merged") == "true"
            val act = if (merged) tr("合并了 PR") else if (p.str("action") == "opened") tr("发起了 PR") else tr("更新了 PR")
            val n = p.int("number") ?: pr.int("number") ?: 0
            ExploreCardDesc(
                actorAction = act,
                badgeIcon = R.drawable.oc_git_pull_request,
                badgeColor = if (merged) colors.done else colors.accent,
                title = pr.str("title") ?: trf("PR #{0}", n),
                body = pr.str("body"),
                actionLabel = tr("查看 PR"),
                target = Screen.IssueDetail(o, r, n, true),
            )
        }
        "IssuesEvent" -> {
            val issue = p.obj("issue")
            val closed = p.str("action") == "closed"
            val act = if (closed) tr("关闭了 Issue") else if (p.str("action") == "opened") tr("发起了 Issue") else tr("更新了 Issue")
            val n = issue.int("number") ?: 0
            ExploreCardDesc(
                actorAction = act,
                badgeIcon = if (closed) R.drawable.oc_issue_closed else R.drawable.oc_issue_opened,
                badgeColor = if (closed) colors.done else colors.success,
                title = issue.str("title") ?: trf("Issue #{0}", n),
                body = issue.str("body"),
                actionLabel = tr("查看 Issue"),
                target = Screen.IssueDetail(o, r, n, false),
            )
        }
        "WatchEvent" -> {
            ExploreCardDesc(
                actorAction = tr("Star 了仓库"),
                badgeIcon = R.drawable.oc_star_fill,
                badgeColor = colors.star,
                title = "$o / $r",
                body = tr("已将此项目加入关注收藏"),
                actionLabel = tr("查看仓库"),
                target = repo,
            )
        }
        "ForkEvent" -> {
            val forkee = p.obj("forkee").str("full_name") ?: "$o/$r"
            val fo = forkee.substringBefore('/')
            val fn = forkee.substringAfter('/')
            ExploreCardDesc(
                actorAction = tr("Fork 了仓库"),
                badgeIcon = R.drawable.oc_repo_forked,
                badgeColor = colors.accent,
                title = forkee,
                body = p.obj("forkee").str("description") ?: trf("从 {0} fork 该仓库", "$o/$r"),
                actionLabel = tr("查看 Fork 仓库"),
                target = Screen.Repo(fo, fn),
            )
        }
        "CreateEvent" -> {
            val t = p.str("ref_type")
            val act = if (t == "repository") tr("创建了仓库") else if (t == "tag") trf("创建了标签 {0}", p.str("ref") ?: "") else trf("创建了分支 {0}", p.str("ref") ?: "")
            val icon = if (t == "tag") R.drawable.oc_tag else if (t == "repository") R.drawable.oc_repo else R.drawable.oc_git_branch
            ExploreCardDesc(
                actorAction = act,
                badgeIcon = icon,
                badgeColor = colors.accent,
                title = if (t == "repository") "$o / $r" else trf("{0} 分支", p.str("ref") ?: ""),
                body = p.str("description"),
                actionLabel = tr("查看仓库"),
                target = repo,
            )
        }
        "PushEvent" -> {
            val branch = p.str("ref")?.removePrefix("refs/heads/") ?: "main"
            val commits = (p["commits"] as? JsonArray)?.mapNotNull { it.str("message")?.lineSequence()?.firstOrNull() }
            val size = p.int("size") ?: commits?.size ?: 1
            ExploreCardDesc(
                actorAction = trf("推送了 {0} 个提交到 {1}", size, branch),
                badgeIcon = R.drawable.oc_repo_push,
                badgeColor = colors.accent,
                title = commits?.firstOrNull() ?: trf("向 {0} 推送提交", branch),
                body = commits?.drop(1)?.take(3)?.joinToString("\n"),
                actionLabel = tr("查看提交"),
                target = pushEventTarget(o, r, branch, p),
            )
        }
        else -> {
            ExploreCardDesc(
                actorAction = e.type?.removeSuffix("Event") ?: tr("动态"),
                badgeIcon = R.drawable.oc_pulse,
                badgeColor = colors.fgMuted,
                title = "$o / $r",
                body = null,
                actionLabel = tr("查看仓库"),
                target = repo,
            )
        }
    }
}

/** 类似官方 GitHub App 的精美活动卡片 */
@Composable
internal fun ExploreActivityCard(e: Event) {
    val nav = LocalNav.current
    val g = Gh.c
    val (o, r) = remember(e.repo.name) { e.repo.name.substringBefore('/') to e.repo.name.substringAfter('/', "") }
    val card = remember(e, g, I18n.isEnglish) { buildExploreCard(e, o, r, g) }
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
                        .background(card.badgeColor),
                    contentAlignment = Alignment.Center,
                ) {
                    Oc(card.badgeIcon, g.canvas, 9.dp)
                }
            }
            Spacer(Modifier.width(10.dp))
            Text(
                buildAnnotatedString {
                    withStyle(SpanStyle(fontWeight = FontWeight.SemiBold, color = g.fg)) {
                        append(e.actor.displayLogin ?: e.actor.login)
                    }
                    withStyle(SpanStyle(color = g.fgMuted)) {
                        append("  ${card.actorAction}")
                    }
                },
                fontSize = 13.sp,
                maxLines = 1,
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
                .clickable { nav.push(card.target) },
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(Dimens.cardPadding),
            ) {
                // 仓库行（小头像 + owner/repo）
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(4.dp)).clickable { nav.push(Screen.Repo(o, r)) },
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

                // 大标题
                Text(
                    card.title,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = g.fg,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )

                // 预览正文（保证每个仓库起码简介要有）
                val displayBody = if (!repoDesc.isNullOrBlank() && (card.body.isNullOrBlank() || e.type == "WatchEvent")) {
                    repoDesc
                } else {
                    card.body
                }

                if (!displayBody.isNullOrBlank()) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        displayBody.trim(),
                        fontSize = 13.sp,
                        color = g.fgMuted,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                        lineHeight = 18.sp,
                    )
                }

                Spacer(Modifier.height(10.dp))

                SectionActionChip(card.actionLabel) { nav.push(card.target) }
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
