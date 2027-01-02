package com.mobilegh.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import com.mobilegh.ui.aboveNavigation
import com.mobilegh.ui.components.Skeleton
import com.mobilegh.ui.components.GhSpinner
import com.mobilegh.ui.components.ScrollbarLazyColumn
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mobilegh.R
import com.mobilegh.data.GitHub
import com.mobilegh.data.Api
import com.mobilegh.data.GitHubStarList
import com.mobilegh.data.Repo
import com.mobilegh.data.ProcessRefreshClaims
import com.mobilegh.data.Session
import com.mobilegh.data.StarFeed
import com.mobilegh.data.StarFeedClient
import com.mobilegh.data.StarListAccount
import com.mobilegh.data.StarListCache
import com.mobilegh.data.StarSnapshot
import com.mobilegh.data.StarSearchUnavailable
import com.mobilegh.data.StarredRepos
import com.mobilegh.data.StarredReposClient
import com.mobilegh.data.UserLists
import com.mobilegh.data.UserListsClient
import com.mobilegh.data.RepoFeedCache
import com.mobilegh.data.RepoWrite
import com.mobilegh.data.starMatches
import com.mobilegh.nav.Loader
import com.mobilegh.nav.LocalEntry
import com.mobilegh.nav.LocalNav
import com.mobilegh.nav.OnRepoChanged
import com.mobilegh.nav.Screen
import com.mobilegh.nav.Pager
import com.mobilegh.nav.PagerPage
import com.mobilegh.nav.act
import com.mobilegh.nav.rememberPager
import com.mobilegh.nav.retain
import com.mobilegh.ui.components.ActiveFilterChips
import com.mobilegh.ui.components.Avatar
import com.mobilegh.ui.components.boxedItems
import com.mobilegh.ui.components.Dropdown
import com.mobilegh.ui.components.EmptyState
import com.mobilegh.ui.components.ErrorState
import com.mobilegh.ui.components.FilterEntry
import com.mobilegh.ui.components.InlineError
import com.mobilegh.ui.components.Loading
import com.mobilegh.ui.components.Page
import com.mobilegh.ui.components.RegisterScrollTop
import com.mobilegh.ui.components.fastScrollToTop
import com.mobilegh.ui.components.PagedList
import com.mobilegh.ui.components.Oc
import com.mobilegh.ui.components.MenuAction
import com.mobilegh.ui.components.MoreMenu
import com.mobilegh.ui.components.RepoItem
import com.mobilegh.ui.components.Segmented
import com.mobilegh.ui.components.SectionActionChip
import com.mobilegh.ui.components.relTime
import com.mobilegh.ui.theme.Gh
import com.mobilegh.ui.theme.Dimens
import com.mobilegh.i18n.tr
import com.mobilegh.i18n.trf
import java.io.File

/**
 * 「已 Star」页：上面两个页签（全部 Star / 列表），两个页签各管各的状态。
 *
 * - 全部 Star：官方 GraphQL 星标连接（按 Star 时间，ASC / DESC 都由服务端排好）或 REST 排序，
 *   搜索走服务端；服务端拒绝 `query` 参数时自动退回本地过滤并说明原因。
 * - 列表：GitHub 列表（Star 的分类）的目录与详情，搜索与排序都在客户端完成。
 *
 * 页面本身只负责页签与数据加载，控件和列表都拆成了下面这些小组件，
 * 免得一个 Composable 把「加载 + 搜索 + 排序 + 翻页 + 增删」全揽在自己身上。
 */
@Composable
fun StarTab() {
    val login = Session.login ?: return
    StarredRepoPage(login, "", isRootTab = true)
}

@Composable
internal fun StarredRepoPage(login: String, name: String, isRootTab: Boolean = false) {
    val isMe = login.equals(Session.login, true)
    val signedIn = Session.token != null
    // 列表是 Star 的子集，网页版也放在 Stars 页；别人的公开列表可以看，但只有本人能新建
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var selectedList by rememberSaveable { mutableStateOf<String?>(null) }
    val listsTab = tab == 1 && signedIn
    val feed = rememberStarFeedSelection(login, isMe, signedIn, active = !listsTab)
    val feedState = rememberSaveableStateHolder()
    val account = remember { StarListAccount(Session.login ?: login, Session.generation) }
    // 换账号后重新尝试服务端搜索；只在页面级执行，切换页签不能重置支持状态。
    LaunchedEffect(Session.generation) { StarredRepos.resetSupport() }
    // 默认进入“全部 Star”时不加载列表目录。列表目录只在用户切到“列表”页签后需要。
    val lists = if (shouldLoadStarListCatalog(signedIn, tab)) rememberStarListCatalog(login) else null
    val revision by UserLists.changes.collectAsState()
    // 只有页面可见期间列表真的变化才刷新；进入页面时由快照决定要不要请求（见 rememberStarListCatalog）
    val observedRevision = retain("star-page-revision:$login") { mutableLongStateOf(revision) }
    LaunchedEffect(revision) {
        if (observedRevision.longValue != revision) {
            observedRevision.longValue = revision
            if (lists?.data != null) lists.refreshSilently()
        }
    }
    val subtitle = if (name.isNotEmpty()) "$login/$name" else login
    val inDetail = listsTab && selectedList != null
    val root = isRootTab && !inDetail
    // 在某个列表里时，返回键先回到列表目录，而不是直接退出已 Star 页
    androidx.activity.compose.BackHandler(enabled = inDetail) { selectedList = null }
    Page(
        starredTitle(listsTab, selectedList, lists?.data), subtitle = subtitle.takeUnless { root },
        back = !root,
        onBack = if (inDetail) ({ selectedList = null }) else null,
        actions = {
            if (root) {
                val nav = LocalNav.current
                Row(
                    Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(Dimens.radius))
                        .clickable { nav.push(Screen.Profile(login)) }.padding(horizontal = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        login, Modifier.widthIn(max = 120.dp), color = Gh.c.fgMuted, fontSize = 13.sp,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    Avatar(Session.avatar, size = 28.dp)
                }
            }
        },
        // 作为底部导航的根页签时，底部系统栏的留白已经由外层处理，这里再留一次会在列表下面多出一截空白
        contentWindowInsets = if (isRootTab) androidx.compose.foundation.layout.WindowInsets(0) else null,
    ) { pad ->
        Column(Modifier.fillMaxSize().padding(pad)) {
            // 进入某个列表后不再显示「全部 Star / 列表」页签，只有标题栏的返回，界面更干净
            if (signedIn && !inDetail) {
                Segmented(
                    listOf(tr("全部 Star"), tr("列表")), tab,
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                    animateSelection = false,
                ) { index ->
                    tab = index
                    if (index == 0) selectedList = null
                }
            }
            // Keep one scrollable hierarchy mounted at a time. Animating two LazyColumns
            // here makes their cards overlap the search controls during the transition.
            if (lists != null) {
                StarListsTab(lists, isMe, login, account, selectedList, isRootTab = isRootTab) { selectedList = it }
            } else if (feed != null) {
                feedState.SaveableStateProvider("star-feed:$login:${Session.generation}") {
                    StarFeedTab(login, isMe, signedIn, feed, isRootTab = isRootTab)
                }
            }
        }
    }
}

internal fun shouldLoadStarListCatalog(signedIn: Boolean, tab: Int): Boolean = signedIn && tab == 1

/** 标题：列表页签里显示当前列表名，其余情况就是「已 Star」 */
private fun starredTitle(listsTab: Boolean, selectedList: String?, lists: List<GitHubStarList>?): String {
    if (!listsTab) return tr("已 Star")
    val id = selectedList ?: return tr("列表")
    return lists?.firstOrNull { it.id == id }?.name ?: tr("列表")
}

// ---------------- 全部 Star ----------------

private const val STAR_INITIAL_LOAD_LIMIT = 1000

internal fun canAddStarListFromLongPress(isMe: Boolean, signedIn: Boolean): Boolean = isMe && signedIn

private class StarFeedSelection(
    val query: MutableState<String>,
    val index: MutableState<Int>,
    val descending: MutableState<Boolean>,
    val searching: Boolean,
    val feed: StarFeedView,
)

/** 在布局前按恢复的查询和排序启动唯一分页器，不预先读取别的排序或列表目录。 */
@Composable
private fun rememberStarFeedSelection(
    login: String, isMe: Boolean, signedIn: Boolean, active: Boolean,
): StarFeedSelection? {
    // 切换到列表时保留查询条件，返回时直接接上原来的游标，不先启动默认查询。
    val query = rememberSaveable(login, Session.generation) { mutableStateOf("") }
    val index = rememberSaveable(login, Session.generation) { mutableIntStateOf(0) }
    val descending = rememberSaveable(login, Session.generation) { mutableStateOf(STAR_SORTS[0].descending) }
    if (!active) return null
    val supported by StarredRepos.searchSupported.collectAsState()
    val serverQuery = query.value.takeIf { it.isNotEmpty() && signedIn && supported }
    val feed = rememberStarFeedPager(login, isMe, serverQuery, restoredStarSortIndex(index.intValue), descending.value)
    return StarFeedSelection(query, index, descending, serverQuery != null, feed)
}

@Composable
private fun ColumnScope.StarFeedTab(
    login: String, isMe: Boolean, signedIn: Boolean, selection: StarFeedSelection, isRootTab: Boolean,
) {
    var input by rememberSaveable { mutableStateOf("") }
    var query by selection.query
    LaunchedEffect(input) {
        val trimmed = input.trim()
        if (trimmed.isEmpty()) {
            query = ""
        } else if (trimmed != query) {
            delay(300)
            query = trimmed
        }
    }
    var index by selection.index
    var descending by selection.descending
    var localSort by rememberSaveable { mutableIntStateOf(-1) }
    var visibility by rememberSaveable { mutableIntStateOf(0) }
    var hideForks by rememberSaveable { mutableStateOf(false) }
    var selectedLanguage by rememberSaveable { mutableStateOf<String?>(null) }
    var sheet by rememberSaveable { mutableStateOf(false) }
    val canManageStarLists = canAddStarListFromLongPress(isMe, signedIn)
    var listsRepo by remember(login, Session.generation, canManageStarLists) { mutableStateOf<Repo?>(null) }
    val sortIndex = restoredStarSortIndex(index)
    val liveQuery = input.trim()
    val searching = selection.searching
    val feed = selection.feed
    val pager = feed.pager
    if (isRootTab && isMe) rememberWarmPage(pager)
    if (isMe) {
        OnRepoChanged(RepoWrite.ANY, RepoWrite.ANY, RepoWrite.STARS) {
            if (pager.items.isNotEmpty()) pager.refreshSilently() else pager.refresh()
        }
        com.mobilegh.nav.OnReturnSilentRefresh(
            key = "star:$login:$index:$descending",
            minIntervalMs = 6_000L,
            canRefresh = { pager.loadedOnce && pager.items.isNotEmpty() && !pager.loading && !pager.silentRefreshing && !pager.refreshing },
        ) {
            pager.refreshSilently()
        }
    }
    // 普通浏览由 PagedList 靠近底部时续页，只有本地筛选或排序才需要扩大搜索范围。
    val scan = !searching && (query.isNotBlank() || localSort >= 0 || visibility != 0 || hideForks || selectedLanguage != null)
    DisposableEffect(pager) { onDispose { pager.cancelLoadAll() } }
    LaunchedEffect(pager, scan) {
        if (scan) {
            snapshotFlow { !pager.loading && !pager.silentRefreshing }.first { it }
            if (!pager.end && pager.error == null) pager.loadChunked(STAR_INITIAL_LOAD_LIMIT)
        } else {
            pager.cancelLoadAll()
        }
    }
    val languages = remember(pager, pager.contentVersion) {
        pager.items.mapNotNull { it.language?.takeIf(String::isNotBlank) }.distinct().sortedWith(String.CASE_INSENSITIVE_ORDER)
    }
    val safeLang = selectedLanguage?.takeIf { lang -> languages.any { it.equals(lang, ignoreCase = true) } } ?: selectedLanguage
    val localSortOptions = listOf(
        RepoSortOption("stars", tr("Star 数"), defaultDescending = true, localOnly = true),
        RepoSortOption("forks", tr("Fork 数"), defaultDescending = true, localOnly = true),
        RepoSortOption("full_name", tr("名称"), defaultDescending = false, localOnly = true),
        RepoSortOption("pushed", tr("最近推送"), defaultDescending = true, localOnly = true),
    )
    val remoteSorts = if (searching) STAR_SORTS.take(1) else STAR_SORTS
    val currentSort = if (searching) 0 else sortIndex
    val selectedSortChoice = if (localSort in localSortOptions.indices) remoteSorts.size + localSort else currentSort
    val sortLabels = remoteSorts.map { it.label } + localSortOptions.map { it.label }
    fun pickSort(picked: Int) {
        if (picked < remoteSorts.size) {
            localSort = -1
            index = picked
            descending = remoteSorts[picked].descending
        } else {
            localSort = picked - remoteSorts.size
            descending = localSortOptions[localSort].defaultDescending
        }
    }
    val active = buildList {
        if (localSort in localSortOptions.indices) {
            val opt = localSortOptions[localSort]
            add("sort" to "${opt.label}  ${if (descending) tr("倒序") else tr("正序")}")
        } else if (currentSort != 0 || descending != STAR_SORTS[currentSort].descending) {
            add("sort" to "${STAR_SORTS[currentSort].label}  ${if (descending) tr("倒序") else tr("正序")}")
        }
        if (visibility != 0) add("visibility" to if (visibility == 1) tr("仅公开") else tr("仅私有"))
        if (hideForks) add("forks" to tr("隐藏 Fork"))
        if (safeLang != null) add("lang" to safeLang)
    }
    StarSearchControls(
        input = input, query = query, index = selectedSortChoice, descending = descending,
        searching = searching && localSort < 0, status = starStatus(query, searching, feed.truncated.value, pager.items.size),
        filterCount = active.size,
        onFilter = { sheet = true },
        onInput = { input = it },
        onApply = { query = input.trim() },
        onClear = { input = ""; query = "" },
        sortLabels = sortLabels, onPick = ::pickSort,
        onFlip = { descending = !descending },
    )
    if (active.isNotEmpty()) ActiveFilterChips(
        active,
        onRemove = { k ->
            when (k) {
                "sort" -> { localSort = -1; index = 0; descending = STAR_SORTS[0].descending }
                "visibility" -> visibility = 0
                "forks" -> hideForks = false
                "lang" -> selectedLanguage = null
            }
        },
        onClear = {
            localSort = -1; index = 0; descending = STAR_SORTS[0].descending
            visibility = 0; hideForks = false; selectedLanguage = null
        },
    )
    val state = rememberLazyListState()
    RepoPrefetch.Metadata(state, pager)
    if (isRootTab) {
        com.mobilegh.nav.OnTabReselect(com.mobilegh.nav.Tab.Star) { state.fastScrollToTop() }
    }
    PagedList(
        pager,
        Modifier.fillMaxWidth().weight(1f),
        state = state,
        itemKey = { it.id },
        empty = starFeedEmpty(login, isMe, query),
        emptyIcon = R.drawable.oc_star,
        filteredEmpty = tr("已加载的仓库里没有匹配的结果"),
        autoLoad = autoPageStarFeed(query, searching),
        itemSort = if (localSort in localSortOptions.indices) repoComparator(localSortOptions[localSort].apiSort, descending) else null,
        // 服务端搜索结果已对应当前输入时直接展示；输入变化期间先按 liveQuery 实时本地过滤
        itemFilter = {
            ((searching && query == liveQuery) || starMatches(it, liveQuery)) &&
                (visibility == 0 || (visibility == 2) == it.isPrivate) &&
                (!hideForks || !it.fork) &&
                (safeLang == null || it.language.equals(safeLang, ignoreCase = true))
        },
        boxed = true, skeleton = Skeleton.Repo,
    ) { repo ->
        val actions = if (canManageStarLists) {
            listOf(MenuAction(tr("加入 Star 列表…"), icon = R.drawable.oc_checklist) { listsRepo = repo })
        } else {
            emptyList()
        }
        RepoItem(repo, longPressActions = actions)
    }
    listsRepo?.let { repo ->
        AddToStarListsDialog(repo) { listsRepo = null }
    }
    if (sheet) {
        RepositoryFilterSheet(
            sorts = sortLabels, sort = selectedSortChoice, onSort = ::pickSort,
            descending = descending, onDescending = { descending = it },
            visibility = visibility, onVisibility = { visibility = it },
            hideForks = hideForks, onHideForks = { hideForks = it },
            extra = if (languages.isEmpty() && safeLang == null) null else FilterChoices(
                tr("语言"), R.drawable.oc_code, languages, safeLang, tr("全部语言"),
            ) { selectedLanguage = it },
            canReset = active.isNotEmpty(),
            onReset = {
                localSort = -1; index = 0; descending = STAR_SORTS[0].descending
                visibility = 0; hideForks = false; selectedLanguage = null
            },
            onDismiss = { sheet = false },
        )
    }
}

internal fun autoPageStarFeed(query: String, searching: Boolean): Boolean = query.isEmpty() || searching

@Composable
private fun starFeedEmpty(login: String, isMe: Boolean, query: String): String = when {
    query.isNotEmpty() -> tr("没有匹配的已 Star 仓库")
    isMe -> tr("还没有 Star 任何仓库")
    else -> trf("{0} 还没有 Star 任何仓库", login)
}

/** 搜索框 + 排序下拉 + 方向按钮 + 状态说明 */
@Composable
internal fun StarSearchControls(
    input: String,
    query: String,
    index: Int,
    descending: Boolean,
    searching: Boolean,
    status: String,
    filterCount: Int = 0,
    onFilter: (() -> Unit)? = null,
    sortLabels: List<String> = STAR_SORTS.map { it.label },
    onInput: (String) -> Unit,
    onApply: () -> Unit,
    onClear: () -> Unit,
    onPick: (Int) -> Unit,
    onFlip: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        SearchBox(
            input, query, onInput, onApply, onClear,
            tr("搜索已 Star 的仓库"), tr("仓库名称或描述"),
            Modifier.weight(1f),
        )
        if (onFilter != null) FilterEntry(filterCount, onClick = onFilter)
    }
    Row(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // 服务端搜索只认 Star 时间，这时只留方向切换，不假装能按更新时间排
        if (searching) Text(
            tr("搜索结果按 Star 时间排列"), Modifier.weight(1f), fontSize = 12.sp,
            color = Gh.c.fgMuted, maxLines = 2, overflow = TextOverflow.Ellipsis,
        ) else {
            Box(Modifier.weight(1f)) {
                Dropdown(sortLabels[index], sortLabels, onPick, active = index != 0)
            }
        }
        DirectionButton(descending, onClick = onFlip)
    }
    if (status.isNotEmpty()) {
        Text(
            status, Modifier.padding(horizontal = 16.dp, vertical = 2.dp),
            fontSize = 12.sp, color = Gh.c.fgMuted, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * 状态说明：服务端搜索确实生效时如实告知，退回本地过滤时说明「只过滤已加载的」，
 * 别让人误以为已经搜过全部 Star。[loaded] 是本地回退路径下能过滤的条目数。
 */
private fun starStatus(query: String, searching: Boolean, truncated: Boolean, loaded: Int) = when {
    query.isEmpty() -> if (truncated) tr("GitHub 只返回了部分已 Star 的仓库") else ""
    Session.token == null -> trf("只搜索已加载的 {0} 个仓库。登录后可搜索全部 Star。", loaded)
    searching -> trf("在全部 Star 中搜索「{0}」", query)
    else -> trf("只搜索已加载的 {0} 个仓库", loaded)
}

/**
 * 星标页分页器。Star 时间走官方 GraphQL 连接（`orderBy: STARRED_AT` + ASC / DESC），游标由服务端给；
 * 更新时间走 REST。每页条数必须与对应接口一致，否则 REST 最后一页会被判错。
 */
@Composable
internal fun rememberStarFeedPager(
    login: String,
    isMe: Boolean,
    serverQuery: String?,
    index: Int,
    descending: Boolean,
): StarFeedView {
    // 本地筛选不改变请求：回退、换词和清空都复用浏览的分页与游标。
    // 保留旧的空查询及服务端查询磁盘键（旧后缀 true 表示允许服务端搜索）。
    val cacheKey = "rl-starred:${Session.login.orEmpty()}:$login:$index:$descending:${serverQuery.orEmpty()}:true"
    val generation = Session.generation
    val pagerKey = "$cacheKey:session:$generation"
    val timeFeeds = Session.token != null && index == 0
    // 快照和截断状态跟随同一个 Pager，而不是跟随当前输入框的词。
    val truncated = retain("$pagerKey:truncated") { mutableStateOf(false) }
    val onTruncated = { truncated.value = true }
    val pageSize = when {
        serverQuery != null -> StarredReposClient.PAGE_SIZE
        timeFeeds -> StarFeedClient.PAGE_SIZE
        else -> GitHub.STARRED_PER
    }
    val pager = rememberCachedStarPager(pagerKey, cacheKey, pageSize, generation) { cursors, page, force ->
        when {
            serverQuery != null -> searchStarPage(login, serverQuery, descending, page, cursors, onTruncated)
            timeFeeds -> starTimePage(login, descending, page, cursors, onTruncated)
            else -> PagerPage(GitHub.starred(
                if (isMe) null else login, page, force,
                STAR_SORTS[index].value, if (descending) "desc" else "asc",
            ))
        }
    }
    return StarFeedView(pager, truncated)
}

internal class StarFeedView(
    val pager: Pager<Repo>,
    val truncated: androidx.compose.runtime.State<Boolean>,
)

/** 星标分页的内存快照、磁盘恢复和后台更新。 */
@Composable
private fun rememberCachedStarPager(
    pagerKey: String,
    cacheKey: String,
    pageSize: Int,
    generation: Int,
    revision: () -> Long = { StarListCache.starRevision },
    fetchPage: suspend (MutableMap<Int, String?>, Int, Boolean) -> PagerPage<Repo>,
): Pager<Repo> {
    val snapshot = retain("$pagerKey:snapshot") { StarListCache.snapshot<Repo>(cacheKey, generation) }
    // 每个 Pager 持有自己的游标。另一页刷新时不能改掉这里正在续读的游标。
    val cursors = retain("$pagerKey:cursors") { mutableMapOf<Int, String?>() }
    val loadedRevision = retain("$pagerKey:loaded-revision") { longArrayOf(-1L) }
    val claimed = retain("$pagerKey:refresh-claim") { ProcessRefreshClaims.claim(cacheKey) }
    fun refreshCached(pager: Pager<Repo>, firstEntry: Boolean = false) {
        if (pager.loading || pager.silentRefreshing) return
        if (StarListCache.takeEntryRefresh(
                snapshot, pager.loadedOnce, firstEntry && claimed, revision(), loadedRevision = loadedRevision[0],
            )) {
            pager.refreshSilently()
        }
    }
    val pager = rememberPager(
        pagerKey,
        pageSize,
        restore = { p ->
            p.restoreFrom(snapshot.items, snapshot.pages, snapshot.ended).also {
                if (it) {
                    cursors.putAll(snapshot.cursors)
                    loadedRevision[0] = snapshot.loadedRevision
                }
            }
        },
        readCache = { readRepoFeed(cacheKey) { cursors.putAll(it) } },
        onRestored = { refreshCached(it, firstEntry = true) },
        fetchPage = { page, force ->
            val requestRevision = revision()
            val result = fetchPage(cursors, page, force)
            PagerPage(result.items, result.hasMore, result.totalPages) {
                if (page == 1) {
                    cursors.clear()
                    // Later pages extend this snapshot and cannot make its first page current.
                    loadedRevision[0] = requestRevision
                }
                result.onCommit()
            }
        },
    )
    val saved = retain("$pagerKey:saved-version") { IntArray(2) }
    LaunchedEffect(pager) {
        snapshotFlow { pager.successVersion.takeUnless { pager.loading } }.collect { version ->
            if (version != null && version > saved[0]) {
                saveStarPager(snapshot, pager, cacheKey, loadedRevision[0], cursors.toMap())
                saved[0] = version
            }
        }
    }
    val silentVersion = pager.silentRefreshVersion
    LaunchedEffect(pager, silentVersion) {
        if (silentVersion > saved[1]) {
            snapshot.silentRetryAfterMs = if (pager.silentRefreshSucceeded) 0L
                else System.currentTimeMillis() + StarListCache.SILENT_RETRY_BACKOFF_MS
            saved[1] = silentVersion
        }
    }
    LaunchedEffect(pager) {
        if (pager.loadedOnce) {
            snapshotFlow { !pager.loading && !pager.silentRefreshing }.first { it }
            refreshCached(pager)
        }
    }
    return pager
}

private suspend fun saveStarPager(
    snapshot: StarSnapshot<Repo>, pager: Pager<Repo>, key: String, revision: Long, cursors: Map<Int, String?>,
) {
    val items = pager.items.toList()
    val pages = pager.committedPages
    val ended = pager.end
    snapshot.items = items
    snapshot.pages = pages
    snapshot.ended = ended
    snapshot.cursors.clear()
    snapshot.cursors.putAll(cursors)
    snapshot.loadedAtMs = System.currentTimeMillis()
    snapshot.loadedRevision = revision
    kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable + kotlinx.coroutines.Dispatchers.IO) {
        RepoFeedCache(File(Api.cacheDir, "repo-feeds")).write(key, items, pages, ended, cursors = cursors)
    }
}

/** 服务端搜索：与官方 App 同一条查询；服务端不认关键字时抛 [StarSearchUnavailable] */
private suspend fun searchStarPage(
    login: String,
    query: String,
    descending: Boolean,
    page: Int,
    cursors: MutableMap<Int, String?>,
    onTruncated: () -> Unit,
): PagerPage<Repo> {
    if (page > 1 && cursors[page] == null) return PagerPage(emptyList(), hasMore = false)
    val result = try {
        StarredRepos.page(login, query, cursors[page], if (descending) "DESC" else "ASC")
    } catch (unavailable: StarSearchUnavailable) {
        // searchSupported 已置 false，页面会切回原有浏览分页并在本地过滤。
        return PagerPage(emptyList(), hasMore = false)
    }
    return PagerPage(result.repos, hasMore = result.nextCursor != null) {
        cursors[page + 1] = result.nextCursor
        if (result.truncated) onTruncated()
    }
}

/** Star 时间：官方星标连接，ASC（最早在前）/ DESC（最近在前）都由服务端排好 */
private suspend fun starTimePage(
    login: String,
    descending: Boolean,
    page: Int,
    cursors: MutableMap<Int, String?>,
    onTruncated: () -> Unit,
): PagerPage<Repo> {
    if (page > 1 && cursors[page] == null) return PagerPage(emptyList(), hasMore = false)
    val result = StarFeed.page(login, cursors[page], if (descending) "DESC" else "ASC")
    return PagerPage(result.items.map { it.repo }, hasMore = result.nextCursor != null) {
        cursors[page + 1] = result.nextCursor
        if (result.truncated) onTruncated()
    }
}

// ---------------- 列表（Star 的分类） ----------------

@Composable
private fun ColumnScope.StarListsTab(
    lists: Loader<List<GitHubStarList>>,
    isMe: Boolean,
    login: String,
    account: StarListAccount,
    selectedList: String?,
    isRootTab: Boolean = false,
    onSelect: (String?) -> Unit,
) {
    // 列表条目默认倒序（从列表尾部往回读）；方向一变就换一整套请求
    var itemDesc by rememberSaveable(selectedList) { mutableStateOf(true) }
    val all = lists.data
    when {
        all == null && lists.error != null -> ErrorState(lists.error!!, Modifier.weight(1f).fillMaxWidth()) { lists.load(true) }
        all == null -> Loading(Modifier.weight(1f).fillMaxWidth())
        selectedList == null -> StarListDirectory(lists, all, isMe, login, account, isRootTab = isRootTab) { onSelect(it) }
        else -> StarListDetail(
            pager = rememberListDetailPager(selectedList, itemDesc, lists, account),
            list = all.firstOrNull { it.id == selectedList },
            descending = itemDesc,
            isMe = isMe,
            account = account,
            isRootTab = isRootTab,
            onFlip = { itemDesc = !itemDesc },
            onBack = { onSelect(null) },
        )
    }
}

/** 列表目录：新建 / 刷新 + 搜索 + 排序 + 目录本身。列表最多 32 个，过滤与排序都在客户端完成 */
@Composable
private fun StarListDirectory(
    lists: Loader<List<GitHubStarList>>,
    all: List<GitHubStarList>,
    isMe: Boolean,
    login: String,
    account: StarListAccount,
    isRootTab: Boolean = false,
    onSelect: (String) -> Unit,
) {
    val entry = LocalEntry.current
    var picker by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val browser = rememberListBrowser("star-lists:$login")
    val header: @Composable () -> Unit = {
        if (all.isNotEmpty()) {
            val privateCount = all.count { it.isPrivate }
            ListsSummaryCard(
                R.drawable.oc_checklist, trf("{0} 个列表", all.size), trf("{0} 个公开，{1} 个私有", all.size - privateCount, privateCount),
                if (isMe) tr("列表会同步到 GitHub。任何人都能查看公开列表。") else "",
                Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                action = if (isMe) tr("新建列表") else null,
                actionIcon = R.drawable.oc_plus,
                actionEnabled = all.size < UserListsClient.MAX_LISTS && !lists.loading,
            ) { picker = true }
        }
        lists.error?.let { InlineError(it, Modifier.padding(horizontal = 16.dp)) { lists.load(true) } }
        Row(
            Modifier.fillMaxWidth().padding(start = 12.dp, end = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            SearchBox(
                browser.input, browser.query, { browser.input = it; browser.apply() }, { browser.apply() }, { browser.clear() },
                tr("搜索列表"), tr("名称或描述"),
                Modifier.weight(1f),
            )
            val g = Gh.c
            Box(
                Modifier.size(40.dp)
                    .clip(androidx.compose.foundation.shape.CircleShape)
                    .background(g.canvasSubtle)
                    .border(1.dp, g.border, androidx.compose.foundation.shape.CircleShape)
                    .clickable(enabled = !lists.loading) { lists.load(true) },
                contentAlignment = Alignment.Center,
            ) {
                if (lists.loading) {
                    GhSpinner(
                        Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = g.accent,
                    )
                } else {
                    Oc(R.drawable.oc_sync, g.fg, 18.dp, contentDescription = tr("刷新"))
                }
            }
        }
        SortBar(LIST_SORTS, browser.sort, browser.descending, { browser.pick(it) }, { browser.descending = !browser.descending })
    }
    StarListRows(
        all = all,
        shown = browser.shown(all),
        silentRefreshing = lists.silentRefreshing,
        isMe = isMe,
        login = login,
        isRootTab = isRootTab,
        header = header,
        onNewList = { picker = true },
        onRetry = { lists.load(true) },
        onClearSearch = { browser.clear() },
        onOpen = onSelect,
    )
    if (picker) GitHubListEditor(null, saving, error, onDismiss = { if (!saving) { picker = false; error = null } }) { nameOf, desc, priv ->
        saving = true
        error = null
        entry.act({ error = it; saving = false }) {
            val created = UserLists.create(account, nameOf, desc, priv)
            saving = false
            picker = false
            // 先把服务端已创建的列表放进目录；即使随后刷新失败，详情也不能误报“已删除”。
            lists.accept((lists.data.orEmpty() + created).distinctBy { it.id })
            onSelect(created.id)
        }
    }
}

/** 目录的三种结果：完全没有列表、过滤后为空、正常列出 */
@Composable
private fun StarListRows(
    all: List<GitHubStarList>,
    shown: List<GitHubStarList>,
    silentRefreshing: Boolean = false,
    isMe: Boolean,
    login: String,
    isRootTab: Boolean = false,
    header: @Composable () -> Unit,
    onNewList: () -> Unit,
    onRetry: () -> Unit,
    onClearSearch: () -> Unit,
    onOpen: (String) -> Unit,
) {
    when {
        all.isEmpty() -> {
            header()
            EmptyState(
                if (isMe) tr("还没有 GitHub 列表") else trf("{0} 还没有公开的 GitHub 列表", login),
                R.drawable.oc_checklist, Modifier.fillMaxSize(),
                if (isMe) tr("新建列表") else tr("刷新"),
                if (isMe) onNewList else onRetry,
            )
        }
        shown.isEmpty() -> {
            header()
            EmptyState(
                tr("没有匹配的列表"), R.drawable.oc_checklist, Modifier.fillMaxSize(), tr("清除搜索"), onClearSearch,
            )
        }
        else -> Box(Modifier.fillMaxSize()) {
            val state = rememberLazyListState()
            RegisterScrollTop(state)
            if (isRootTab) {
                com.mobilegh.nav.OnTabReselect(com.mobilegh.nav.Tab.Star) { state.fastScrollToTop() }
            }
            ScrollbarLazyColumn(Modifier.fillMaxSize(), state = state, contentPadding = PaddingValues(vertical = 6.dp).aboveNavigation()) {
                item(contentType = "controls") { header() }
                boxedItems(shown, key = { it.id }) { list -> StarListRow(list) { onOpen(list.id) } }
            }
            if (silentRefreshing) com.mobilegh.ui.components.SilentRefreshBanner(Modifier.align(Alignment.TopCenter))
        }
    }
}

/** 目录中的紧凑行：名称在左，数量 / 私有状态在下方，右侧保留轻量选择指示。 */
@Composable
internal fun StarListRow(list: GitHubStarList, enabled: Boolean = true, onClick: () -> Unit) =
    StarListCard(list.name, list.description, list.count, list.isPrivate, list.lastAddedAt, enabled, onClick)

/** GitHub 列表与本机列表共用的紧凑目录行，不再使用大卡片、徽标或多行标签。 */
@Composable
internal fun StarListCard(
    name: String,
    description: String,
    count: Int,
    isPrivate: Boolean,
    updatedAt: String = "",
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val g = Gh.c
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = Dimens.cardPadding, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(
                name,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
                color = if (enabled) g.fg else g.fgMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                compactStarListMeta(count, isPrivate),
                fontSize = 12.sp,
                color = g.fgMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Box(
            Modifier
                .size(20.dp)
                .border(1.dp, if (enabled) g.fgMuted else g.borderMuted, androidx.compose.foundation.shape.CircleShape),
        )
    }
}

internal fun compactStarListMeta(count: Int, isPrivate: Boolean): String =
    if (isPrivate) trf("私有（{0} 个仓库）", count) else trf("{0} 个仓库", count)

/** 仓库内容独占整行，移除按钮放在下方，避免窄屏和大字体挤压仓库名称。 */
@Composable
internal fun RemovableRepoItem(repo: Repo, enabled: Boolean, onRemove: (() -> Unit)?) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
        Box(Modifier.weight(1f)) { RepoItem(repo) }
        // 移除收进右侧的「更多」菜单，和其他列表的行操作一致；不再单独占一行
        if (onRemove != null && enabled) MoreMenu(listOf(MenuAction(tr("移除"), danger = true, onClick = onRemove)))
    }
}

private fun starListDetailKey(accountLogin: String, listId: String, descending: Boolean): String =
    "rl-list:$accountLogin:$listId:$descending"

@Suppress("UNCHECKED_CAST")
internal fun removeRetainedListRepository(bag: MutableMap<String, Any>, accountLogin: String, listId: String, fullName: String) {
    listOf(false, true).forEach { descending ->
        val key = starListDetailKey(accountLogin, listId, descending)
        (bag[key] as? Pager<Repo>)?.update { items ->
            items.removeAll { it.fullName.equals(fullName, true) }
        }
    }
}

/** 列表详情：只保留 GitHub 顺序的正 / 倒序，加一个只在已加载内容里生效的搜索 */
@Composable
private fun ColumnScope.StarListDetail(
    pager: Pager<Repo>,
    list: GitHubStarList?,
    descending: Boolean,
    isMe: Boolean,
    account: StarListAccount,
    isRootTab: Boolean = false,
    onFlip: () -> Unit,
    onBack: () -> Unit,
) {
    val entry = LocalEntry.current
    var removing by remember(list?.id) { mutableStateOf(false) }
    var mutationError by remember(list?.id) { mutableStateOf<String?>(null) }
    var input by rememberSaveable(list?.id) { mutableStateOf("") }
    var query by rememberSaveable(list?.id) { mutableStateOf("") }
    if (list == null) {
        EmptyState(tr("列表已被删除"), R.drawable.oc_checklist, Modifier.fillMaxSize(), tr("返回"), onBack)
        return
    }
    val g = Gh.c
    // 列表信息头：名称、说明、可见性与数量，一眼看清自己在哪个列表里
    ListDetailHeader(
        name = list.name,
        description = list.description,
        isPrivate = list.isPrivate,
        meta = trf("共 {0} 个仓库，已加载 {1} 个", list.count, pager.items.size),
        hint = if (isMe) tr("从列表移出仓库不会取消 Star。") else null,
    )
    // 搜索与排序方向并成一行，不再占三行
    Row(
        Modifier.fillMaxWidth().padding(start = 12.dp, end = 16.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        SearchBox(
            input, query, { input = it; query = it.trim() }, { query = input.trim() }, { input = ""; query = "" },
            tr("搜索列表中的仓库"), tr("名称或描述"), Modifier.weight(1f),
        )
        DirectionButton(descending, onClick = onFlip)
    }
    mutationError?.let {
        Text(it, Modifier.padding(horizontal = 16.dp, vertical = 4.dp), color = Gh.c.danger, fontSize = 12.sp)
    }
    // 倒序的每页在数据层已经倒着放好，这里不再反转，只做搜索过滤
    val state = rememberLazyListState()
    if (isRootTab) {
        com.mobilegh.nav.OnTabReselect(com.mobilegh.nav.Tab.Star) { state.fastScrollToTop() }
    }
    PagedList(
        pager,
        Modifier.fillMaxWidth().weight(1f),
        state = state,
        itemKey = { it.id },
        autoLoad = autoPageStarFeed(query, searching = false),
        empty = if (isMe) tr("列表里还没有仓库。到「全部 Star」长按仓库，选择「加入 Star 列表」。")
        else tr("列表里还没有仓库"),
        emptyIcon = R.drawable.oc_checklist,
        filteredEmpty = tr("已加载的仓库里没有匹配的结果"),
        itemFilter = { starMatches(it, query) },
        boxed = true, skeleton = Skeleton.Repo,
    ) { repo ->
        RemovableRepoItem(
            repo = repo,
            enabled = !removing,
            onRemove = if (isMe) ({
                val listId = list.id
                removing = true
                mutationError = null
                entry.act({ mutationError = it; removing = false }) {
                    // 只提交“从这个列表移除”的增量，不取消 Star，也不覆盖其它列表归属。
                    UserLists.setRepositoryLists(account, repo.owner.login, repo.name, emptySet(), setOf(listId))
                    removeRetainedListRepository(entry.bag, account.login, listId, repo.fullName)
                    removing = false
                }
            }) else null,
        )
    }
}

/** 列表详情的分页器：正序读 items(first, after) 从头部，倒序读 items(last, before) 从尾部 */
@Composable
private fun rememberListDetailPager(
    selectedList: String,
    descending: Boolean,
    lists: Loader<List<GitHubStarList>>,
    account: StarListAccount,
): Pager<Repo> {
    // 列表详情：进程快照 + 磁盘缓存，冷启动后直接显示上次的条目；只在列表内容变更或每次启动首次进入时静默刷新
    val pagerKey = starListDetailKey(account.login, selectedList, descending)
    return rememberCachedStarPager(
        pagerKey, pagerKey, UserListsClient.DETAIL_PAGE_SIZE, account.generation,
        revision = { UserLists.changes.value },
    ) { cursors, page, _ ->
        val list = lists.data?.firstOrNull { it.id == selectedList }
            ?: return@rememberCachedStarPager PagerPage(emptyList(), hasMore = false)
        if (page > 1 && cursors[page] == null) return@rememberCachedStarPager PagerPage(emptyList(), hasMore = false)
        val result = UserLists.items(account, list, cursors[page], descending = descending)
        PagerPage(result.items.map { it.repo }, hasMore = result.nextCursor != null) {
            cursors[page + 1] = result.nextCursor
        }
    }
}
