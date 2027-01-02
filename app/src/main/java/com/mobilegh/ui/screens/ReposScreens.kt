package com.mobilegh.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import com.mobilegh.ui.aboveNavigation
import com.mobilegh.ui.components.Skeleton
import com.mobilegh.ui.components.openBrowser
import com.mobilegh.ui.components.MenuRow
import com.mobilegh.ui.components.MenuGroup
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Arrangement
import com.mobilegh.ui.components.verticalScrollWithBar
import com.mobilegh.ui.components.ScrollbarLazyColumn
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.LocalTextStyle
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import com.mobilegh.ui.theme.Dimens
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.draw.clip
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mobilegh.data.GitHub
import com.mobilegh.data.RepoWrite
import com.mobilegh.data.Invitation
import com.mobilegh.data.InvitationChanges
import com.mobilegh.data.OrgMembership
import com.mobilegh.data.OrganizationCreator
import com.mobilegh.data.Repo
import com.mobilegh.data.Session
import com.mobilegh.data.WebSessionMissing
import com.mobilegh.data.canManageEnterprise
import com.mobilegh.nav.friendly
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import com.mobilegh.ui.components.GitHubWebLogin
import com.mobilegh.nav.act
import com.mobilegh.nav.LocalEntry
import com.mobilegh.nav.LocalNav
import com.mobilegh.nav.Loader
import com.mobilegh.nav.Pager
import com.mobilegh.nav.retain
import com.mobilegh.nav.rememberLoader
import com.mobilegh.nav.rememberBrowseLoader
import com.mobilegh.nav.Screen
import com.mobilegh.nav.Tab
import com.mobilegh.R
import com.mobilegh.ui.components.ActiveFilterChips
import com.mobilegh.ui.components.Avatar
import com.mobilegh.ui.components.boxedItems
import com.mobilegh.ui.components.ChoicePicker
import com.mobilegh.ui.components.Dropdown
import com.mobilegh.ui.components.EmptyState
import com.mobilegh.ui.components.ErrorState
import com.mobilegh.ui.components.EventCat
import com.mobilegh.ui.components.EventItem
import com.mobilegh.ui.components.FilterEntry
import com.mobilegh.ui.components.CompactSearchField
import com.mobilegh.ui.components.FieldAction
import com.mobilegh.ui.components.GhButton
import com.mobilegh.ui.components.ButtonRowAdaptive
import com.mobilegh.ui.components.GhDialog
import com.mobilegh.ui.components.GhField
import com.mobilegh.ui.components.HDivider
import com.mobilegh.ui.components.Loading
import com.mobilegh.ui.components.loadingItem
import com.mobilegh.ui.components.Oc
import com.mobilegh.ui.components.OcButton
import com.mobilegh.ui.components.Page
import com.mobilegh.ui.components.fastScrollToTop
import com.mobilegh.ui.components.PagedList
import com.mobilegh.ui.components.RefreshBox
import com.mobilegh.ui.components.relTime
import com.mobilegh.ui.components.rememberCtx
import com.mobilegh.ui.components.RepoItem
import com.mobilegh.ui.components.SectionActionChip
import com.mobilegh.ui.components.SectionTitle
import com.mobilegh.ui.components.SwitchRow
import com.mobilegh.ui.components.TextLink
import com.mobilegh.ui.components.toast
import com.mobilegh.ui.components.UserItem
import com.mobilegh.ui.theme.Gh
import com.mobilegh.i18n.tr
import com.mobilegh.i18n.trf
import kotlinx.coroutines.flow.first
import androidx.compose.material3.TextButton
import androidx.compose.material3.Button

internal data class RepoSortOption(
    val apiSort: String,
    val label: String,
    val defaultDescending: Boolean,
    val localOnly: Boolean = false,
)

internal val SORTS get() = listOf(
    RepoSortOption("pushed", tr("最近推送"), defaultDescending = true),
    RepoSortOption("updated", tr("最近更新"), defaultDescending = true),
    RepoSortOption("full_name", tr("名称"), defaultDescending = false),
    RepoSortOption("created", tr("创建时间"), defaultDescending = true),
    RepoSortOption("stars", tr("Star 数"), defaultDescending = true, localOnly = true),
    RepoSortOption("forks", tr("Fork 数"), defaultDescending = true, localOnly = true),
)

internal fun repoComparator(sortKey: String, descending: Boolean): Comparator<Repo> = Comparator { a, b ->
    val primary = when (sortKey) {
        "stars" -> a.stargazersCount.compareTo(b.stargazersCount)
        "forks" -> a.forksCount.compareTo(b.forksCount)
        "updated" -> (a.updatedAt.orEmpty()).compareTo(b.updatedAt.orEmpty())
        "created" -> (a.createdAt.orEmpty()).compareTo(b.createdAt.orEmpty())
        "full_name" -> a.fullName.compareTo(b.fullName, ignoreCase = true)
        else -> (a.pushedAt ?: a.updatedAt.orEmpty()).compareTo(b.pushedAt ?: b.updatedAt.orEmpty())
    }
    val ordered = if (descending) -primary else primary
    if (ordered != 0) ordered else a.id.compareTo(b.id)
}

/** 关键词筛选时最多读取的仓库条数；超过后停止翻页并提示，避免一次搜索拉完整个账号的仓库 */
internal const val REPO_FILTER_LOAD_LIMIT = 1000

/**
 * 通知页与邀请页共用的「已处理邀请」集合：key 为 `r{id}`（仓库邀请）或 `o{login}`（组织邀请）。
 * 只删除以 [prefix] 开头、且已不在服务端列表里的 key：服务端仍列出的保留隐藏，直到确认消失。
 */
internal fun pruneHiddenInvites(hidden: Set<String>, prefix: String, live: Set<String>): Set<String> =
    hidden.filterTo(HashSet()) { !it.startsWith(prefix) || it in live }

/** 已处理邀请集合随 rememberSaveable 保存，切换 Tab 或重建页面后仍然隐藏 */
private val InviteHiddenSaver = listSaver<Set<String>, Any>(
    save = { it.toList() },
    restore = { it.filterIsInstance<String>().toSet() },
)

private enum class RepositoryFilter(val icon: Int, val affiliation: String?, val label: () -> String) {
    All(R.drawable.oc_repo, "owner,collaborator,organization_member", { tr("全部") }),
    Owned(R.drawable.oc_person, "owner", { tr("我的") }),
    Collaborating(R.drawable.oc_people, "collaborator", { tr("协作") }),
    Organizations(R.drawable.oc_organization, null, { tr("组织") }),
}

@Composable
internal fun RepositoryTabs(selected: Int, onSelect: (Int) -> Unit) {
    val filters = RepositoryFilter.entries
    val labels = filters.map { it.label() }
    val g = Gh.c
    val density = LocalDensity.current
    val measure = rememberTextMeasurer()
    val style = LocalTextStyle.current.copy(fontSize = 14.sp, lineHeight = 18.sp, fontWeight = FontWeight.SemiBold)
    // 用选中态的字宽排版，切换时图标和按钮不会来回跳动。
    val widest = remember(labels, style, measure, density) {
        with(density) { labels.maxOf { measure.measure(it, style, maxLines = 1).size.width }.toDp() }
    }
    val gap = 8.dp
    val iconSize = 16.dp
    val iconGap = 4.dp
    val inset = 6.dp
    val shape = RoundedCornerShape(Dimens.radius)
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = Dimens.pagePadding).selectableGroup()) {
        fun cellWidth(count: Int) = (maxWidth - gap * (count - 1)) / count
        val columns = if (widest + inset * 2 <= cellWidth(filters.size)) filters.size else 2
        val icons = widest + inset * 2 + iconSize + iconGap <= cellWidth(columns)
        Column {
            labels.indices.chunked(columns).forEach { indices ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap)) {
                    indices.forEach { index ->
                        val active = index == selected
                        val color = if (active) g.accent else g.fgMuted
                        Box(
                            Modifier.weight(1f).heightIn(min = 48.dp)
                                .selectable(selected = active, role = Role.Tab) { onSelect(index) },
                            contentAlignment = Alignment.Center,
                        ) {
                            Row(
                                Modifier.fillMaxWidth().padding(vertical = 6.dp)
                                    .background(if (active) g.accentSubtle else g.canvas, shape)
                                    .border(1.dp, if (active) g.accent else g.border, shape)
                                    .padding(horizontal = inset, vertical = 9.dp),
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                if (icons) {
                                    Oc(filters[index].icon, color, iconSize)
                                    Spacer(Modifier.width(iconGap))
                                }
                                Text(labels[index], style = style, color = if (active) color else g.fg,
                                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                                    textAlign = TextAlign.Center)
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Repositories available to the signed-in account, including collaborators and organizations. */
@Composable
fun ReposTab() {
    val nav = LocalNav.current
    val vis = listOf("all" to tr("全部可见性"), "public" to tr("公开"), "private" to tr("私有"))
    var filter by rememberSaveable { mutableIntStateOf(0) }
    val selectedFilter = RepositoryFilter.entries[filter]
    val organizations = selectedFilter == RepositoryFilter.Organizations
    var sort by rememberSaveable { mutableIntStateOf(0) }
    var descending by rememberSaveable { mutableStateOf(SORTS[0].defaultDescending) }
    var visibility by rememberSaveable { mutableIntStateOf(0) }
    var query by rememberSaveable { mutableStateOf("") }
    var hideForks by rememberSaveable { mutableStateOf(false) }
    var selectedOrg by rememberSaveable { mutableStateOf<String?>(null) }
    // 组织视图下的标签：0 仓库，1 组织动态
    var orgTab by rememberSaveable { mutableIntStateOf(0) }
    val directory = if (organizations) {
        rememberBrowseLoader("repo-orgs", RepoWrite.REPOS) { GitHub.orgAccess(it) }
    } else null
    val orgs = remember(directory?.data) { directory?.data?.orgs.orEmpty().map { it.login } }
    val safeOrg = selectedOrg?.takeIf { it in orgs }
    val activityOnly = organizations && orgTab == 1
    val keyword = query.trim()
    val sortOption = SORTS[sort.coerceIn(0, SORTS.lastIndex)]
    val localSort = remember(sortOption.apiSort, descending) {
        if (sortOption.localOnly) repoComparator(sortOption.apiSort, descending) else null
    }
    val apiSort = if (sortOption.localOnly) "pushed" else sortOption.apiSort
    val apiDirection = if (sortOption.localOnly) "desc" else if (descending) "desc" else "asc"
    val affiliation = selectedFilter.affiliation
    val apiVisibility = vis[visibility].first
    val key = "repos:${Session.login.orEmpty()}:$filter:$apiSort:$apiDirection:$visibility"
    val pager = rememberCachedRepoPager(key, cacheFirstPageOnly = true) { page, force ->
        if (affiliation == null) emptyList() else GitHub.myRepos(affiliation, apiSort, apiVisibility, page, force, apiDirection)
    }
    // 新建、编辑、删除或 Fork 仓库后回到列表时自动静默刷新
    com.mobilegh.nav.OnRepoChanged(com.mobilegh.data.RepoWrite.ANY, com.mobilegh.data.RepoWrite.ANY, com.mobilegh.data.RepoWrite.REPOS) {
        if (pager.items.isNotEmpty()) pager.refreshSilently() else pager.refresh()
    }
    // 从仓库详情返回仓库列表时自动静默刷新，及时同步最新更新时间与 Star/Issue 变化
    com.mobilegh.nav.OnReturnSilentRefresh(
        key = key,
        minIntervalMs = 6_000L,
        canRefresh = { pager.loadedOnce && pager.items.isNotEmpty() && !pager.loading && !pager.silentRefreshing && !pager.refreshing },
    ) {
        pager.refreshSilently()
    }
    val state = rememberLazyListState()
    // 双击「仓库」标签：优先快速回到顶部；若当前已在顶部且加载失败则顺便重试
    if (!organizations) com.mobilegh.nav.OnTabReselect(Tab.Repos) {
        val atTop = state.firstVisibleItemIndex == 0 && state.firstVisibleItemScrollOffset == 0
        state.fastScrollToTop()
        if (atTop && pager.error != null) pager.retry()
    }
    val scan = !organizations && (keyword.isNotEmpty() || localSort != null)
    DisposableEffect(pager, scan) { onDispose { pager.cancelLoadAll() } }
    LaunchedEffect(pager, scan, pager.refreshing) {
        if (!scan || pager.refreshing) return@LaunchedEffect
        kotlinx.coroutines.delay(350)
        snapshotFlow { !pager.loading && !pager.silentRefreshing }.first { it }
        if (!pager.end && pager.error == null) pager.loadChunked(REPO_FILTER_LOAD_LIMIT)
    }
    var sheet by rememberSaveable { mutableStateOf(false) }
    // 非默认的排序、顺序、可见性、Fork、组织都以可撤销标签展示，一眼能看出当前列表被什么收窄
    val active = buildList {
        if (!activityOnly && (sort != 0 || descending != sortOption.defaultDescending)) {
            add("sort" to "${sortOption.label}  ${if (descending) tr("倒序") else tr("正序")}")
        }
        if (!activityOnly && visibility != 0) add("visibility" to trf("仅{0}", vis[visibility].second))
        if (!activityOnly && hideForks) add("forks" to tr("隐藏 Fork"))
        if (organizations && safeOrg != null) add("org" to safeOrg)
    }
    fun resetFilters() {
        if (!activityOnly) {
            sort = 0
            descending = SORTS.first().defaultDescending
            visibility = 0
            hideForks = false
        }
        if (organizations) selectedOrg = null
    }
    Page(Tab.Repos.title, back = false, contentWindowInsets = WindowInsets(0), actions = {
        OcButton(R.drawable.oc_repo_push, { nav.push(Screen.ImportRepo) }, description = tr("导入仓库"))
        OcButton(R.drawable.oc_plus, { nav.push(Screen.CreateRepo) })
        OcButton(R.drawable.oc_shield_lock, { nav.push(Screen.OrgDiagnostics) }, description = tr("权限诊断"))
    }) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (activityOnly) Text(safeOrg ?: tr("全部组织"), Modifier.weight(1f), fontWeight = FontWeight.SemiBold,
                    color = Gh.c.fg, fontSize = 15.sp, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                else CompactSearchField(
                    query, { query = it }, tr("筛选仓库"), Modifier.weight(1f), hint = tr("名称或描述"),
                    trailing = if (query.isEmpty()) null else { { FieldAction(R.drawable.oc_x, tr("清空筛选关键词")) { query = "" } } },
                )
                Spacer(Modifier.width(8.dp))
                FilterEntry(active.size) { sheet = true }
            }
            RepositoryTabs(filter) { filter = it }
            if (active.isNotEmpty() && !activityOnly) ActiveFilterChips(
                active,
                onRemove = { k ->
                    when (k) {
                        "sort" -> { sort = 0; descending = SORTS[0].defaultDescending }
                        "visibility" -> visibility = 0
                        "forks" -> hideForks = false
                        "org" -> selectedOrg = null
                    }
                },
                onClear = ::resetFilters,
            )
            if (directory != null) {
                when {
                    directory.data == null && directory.loading -> Loading(Modifier.weight(1f).fillMaxWidth())
                    directory.data == null && directory.error != null -> ErrorState(directory.error!!, Modifier.weight(1f)) { directory.refresh() }
                    else -> {
                        // 组织视图的两个标签：仓库 / 动态，紧跟在上方筛选之下切换
                        com.mobilegh.ui.components.Segmented(
                            options = listOf(tr("仓库"), tr("动态")), selected = orgTab,
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                        ) { orgTab = it }
                        OrganizationReposPanel(if (safeOrg == null) orgs else listOf(safeOrg), vis[visibility].first,
                            sortOption, descending, keyword, hideForks, directory.data?.warnings.orEmpty(), orgTab, Modifier.weight(1f), directory::refreshIfIdle)
                    }
                }
            } else {
                RepoPrefetch.Metadata(state, pager)
                if (scan) RepoFilterStatus(pager)
                // 关键词筛选时关闭自动翻页：达到上限后只能通过底部“加载更多”继续，不会无限读取
                PagedList(pager, Modifier.weight(1f), state = state, empty = tr("没有匹配的仓库"), emptyIcon = R.drawable.oc_repo,
                    emptyAction = if (query.isNotBlank() || hideForks || visibility != 0 || filter != 0) tr("清除筛选") else tr("创建仓库"),
                    onEmptyAction = {
                        if (query.isNotBlank() || hideForks || visibility != 0 || filter != 0) {
                            query = ""; hideForks = false; visibility = 0; filter = 0
                        } else nav.push(Screen.CreateRepo)
                    }, autoLoad = !scan && !hideForks && (visibility == 0 || affiliation == "owner"),
                    itemSort = localSort,
                    itemKey = { it.id },
                    itemFilter = {
                        (visibility == 0 || (visibility == 2) == it.isPrivate) && (!hideForks || !it.fork) &&
                            (keyword.isEmpty() || it.fullName.contains(keyword, true) || it.description?.contains(keyword, true) == true)
                    },
                    boxed = true, skeleton = Skeleton.Repo,
                ) { RepoItem(it) }
            }
        }
    }
    if (sheet) RepositoryFilterSheet(
        sorts = if (activityOnly) emptyList() else SORTS.map { it.label },
        sort = sort, onSort = { picked -> sort = picked; descending = SORTS[picked].defaultDescending },
        descending = descending, onDescending = { descending = it },
        visibility = visibility, onVisibility = { visibility = it },
        hideForks = hideForks, onHideForks = { hideForks = it },
        extra = directory?.let { access ->
            FilterChoices(
                tr("组织"), R.drawable.oc_organization, orgs, safeOrg, tr("全部组织"),
                avatars = remember(access.data) { access.data?.orgs.orEmpty().associate { it.login to it.avatarUrl } },
                loading = access.loading || access.silentRefreshing, error = access.error, refresh = { access.refresh() },
            ) { selectedOrg = it }
        },
        canReset = active.isNotEmpty(),
        onReset = ::resetFilters,
        onDismiss = { sheet = false },
    )
}

/**
 * 关键词筛选时的加载状态条：进行中显示已检索数量并可停止；失败时保留已加载结果并可重试；
 * 停止后可继续；达到 [REPO_FILTER_LOAD_LIMIT] 上限时提示结果可能不完整。
 */
@Composable
private fun RepoFilterStatus(pager: Pager<*>) {
    val g = Gh.c
    val loaded = pager.items.size
    val failure = pager.error
    when {
        pager.fullScanning -> FilterStatusLine(
            trf("已筛选 {0} 个仓库，正在加载更多…", loaded), g.fgMuted, tr("停止"), pager::cancelLoadAll,
        )
        failure != null && loaded > 0 -> FilterStatusLine(
            trf("已筛选 {0} 个仓库，加载中断。{1}", loaded, failure), g.attention, tr("重试"), pager::retry,
        )
        pager.truncated -> FilterStatusLine(
            trf("仅筛选前 {0} 个仓库，结果可能不完整", REPO_FILTER_LOAD_LIMIT), g.attention, null, {},
        )
        loaded > 0 && !pager.loading && !pager.end && failure == null -> FilterStatusLine(
            trf("已停止加载，已筛选 {0} 个仓库", loaded), g.fgMuted, tr("继续加载"), { pager.loadChunked(REPO_FILTER_LOAD_LIMIT) },
        )
    }
}

@Composable
private fun FilterStatusLine(text: String, color: Color, action: String?, onAction: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, Modifier.weight(1f), color = color, fontSize = 12.sp)
        if (action != null) SectionActionChip(action, onClick = onAction)
    }
}

@Composable
private fun OrganizationReposPanel(
    orgs: List<String>, visibility: String, sortOption: RepoSortOption, descending: Boolean, query: String, hideForks: Boolean,
    warnings: List<String>, tab: Int, modifier: Modifier, refreshDirectory: () -> Unit,
) {
    val g = Gh.c
    val nav = LocalNav.current
    val login = Session.login ?: return
    val apiSort = if (sortOption.localOnly) "pushed" else sortOption.apiSort
    val orgKey = remember(orgs) { orgs.joinToString(",") }
    // 两个页签都需要访问多个组织。只启动实际打开的页签，返回时复用已加载的数据。
    val repos = rememberBrowseLoader("org-repos:$orgKey:$apiSort", RepoWrite.REPOS, deferred = tab != 0) {
        GitHub.organizationRepos(orgs, apiSort, it)
    }
    val events = rememberBrowseLoader("org-events:$orgKey", "events", deferred = tab != 1) {
        GitHub.organizationEvents(login, orgs, it)
    }
    val visible = if (tab == 0) repos else events
    LaunchedEffect(visible) { visible.startIfNeeded() }
    com.mobilegh.nav.OnRepoChanged(RepoWrite.ANY, RepoWrite.ANY, RepoWrite.REPOS, canRefresh = {
        tab == 0 && !repos.loading && !repos.silentRefreshing
    }) {
        repos.refreshSilently()
    }
    var category by rememberSaveable { mutableStateOf(EventCat.All) }
    val filtered = remember(repos.data, visibility, hideForks, query, sortOption, descending) {
        val tokens = com.mobilegh.data.CodeReading.splitQueryTokens(query)
        repos.data.orEmpty().filter {
            (visibility == "all" || (visibility == "private") == it.isPrivate) && (!hideForks || !it.fork) &&
                com.mobilegh.data.CodeReading.matchesAllTokens(tokens, it.fullName, it.description, it.language)
        }.sortedWith(repoComparator(sortOption.apiSort, descending))
    }
    val grouped = remember(filtered) {
        filtered.groupBy { it.owner.login }.toSortedMap(String.CASE_INSENSITIVE_ORDER)
    }
    val listState = rememberEntryLazyListState(
        if (tab == 0) "org-repos:$login:$orgKey" else "org-events:$login:$orgKey:${category.name}",
    )
    com.mobilegh.nav.OnTabReselect(Tab.Repos) {
        if (nav.top === nav.root && !visible.loading && !visible.silentRefreshing) visible.refreshSilently()
        listState.fastScrollToTop()
    }
    val index = if (tab == 1 && events.data != null) {
        rememberFeedIndex("org:$login:$orgKey", listState, category) { events.data.orEmpty() }
    } else null
    val activity = index?.get(category).orEmpty()
    val awaitingEvents = activity.isEmpty() && (events.loading || index?.source != events.data)
    RefreshBox(
        visible.refreshing,
        {
            refreshDirectory()
            visible.refresh(fromPull = true)
        },
        modifier.fillMaxWidth(),
        visible.error,
    ) {
        ScrollbarLazyColumn(Modifier.fillMaxSize(), state = listState, contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 24.dp).aboveNavigation()) {
            if (tab == 0) {
                item {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(trf("{0} 个组织仓库", filtered.size), Modifier.weight(1f), fontWeight = FontWeight.SemiBold, color = g.fg)
                    }
                }
                // 第一次加载时才显示整块加载状态
                if (repos.loading && repos.data == null) loadingItem(listState, Skeleton.Repo)
                repos.error?.let { msg -> item { ErrorState(msg, Modifier.fillMaxWidth()) { repos.refresh() } } }
                if (filtered.isEmpty() && !repos.loading && repos.error == null) item {
                    EmptyState(if (orgs.isEmpty()) tr("当前授权下看不到组织。请查看「权限诊断」或待处理的邀请。") else tr("没有匹配的仓库。查看私有仓库需要访问权限和 SSO 授权。"), R.drawable.oc_organization)
                }
                grouped.forEach { (org, group) ->
                    item(key = "group:$org") { SectionTitle(org) { SectionActionChip(tr("组织"), tooltip = tr("查看组织")) { nav.push(Screen.Org(org)) } } }
                    boxedItems(group, key = { "repo:${it.id}" }) { RepoItem(it, showOwner = false) }
                }
            } else {
                item {
                    SectionTitle(tr("组织动态"), trailing = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Dropdown(
                                label = category.label,
                                options = EventCat.filterOptions.map { it.label },
                                onSelect = { category = EventCat.filterOptions[it] },
                                active = category != EventCat.All,
                            )
                        }
                    })
                }
                boxedItems(activity, key = { it.key }) { EventItem(it.event) }
                if (awaitingEvents) loadingItem(listState, Skeleton.Issue)
                events.error?.let { msg -> item { ErrorState(msg, Modifier.fillMaxWidth()) { events.refresh() } } }
                if (activity.isEmpty() && !awaitingEvents && events.error == null) item { EmptyState(tr("该分类暂时没有动态"), R.drawable.oc_pulse) }
                item { Text(tr("GitHub 的动态可能有延迟，下拉即可刷新。"), Modifier.padding(16.dp), color = g.fgMuted, fontSize = 12.sp) }
            }
        }
    }
}

@Composable
fun CreateRepoScreen() {
    val nav = LocalNav.current
    val entry = LocalEntry.current
    val ctx = rememberCtx()
    val orgs = rememberLoader("orgs") { GitHub.myOrgs(it) }
    var owner by rememberSaveable { mutableIntStateOf(0) }
    var name by rememberSaveable { mutableStateOf("") }
    var desc by rememberSaveable { mutableStateOf("") }
    var private by rememberSaveable { mutableStateOf(false) }
    var readme by rememberSaveable { mutableStateOf(true) }
    var gitignore by rememberSaveable { mutableStateOf<String?>(null) }
    var license by rememberSaveable { mutableStateOf<String?>(null) }
    var licenseName by rememberSaveable { mutableStateOf<String?>(null) }
    var connectApps by rememberSaveable { mutableStateOf(false) }
    var picking by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val gitignores = rememberLoader("gitignore-templates") { GitHub.gitignoreTemplates(it) }
    val licenses = rememberLoader("licenses") { GitHub.licenses(it) }
    val owners = listOf(Session.login ?: "") + orgs.data.orEmpty().map { it.login }
    Page(tr("创建仓库")) { pad ->
        Column(Modifier.padding(pad).verticalScrollWithBar().padding(vertical = 12.dp)) {
            Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(tr("所有者"), color = Gh.c.fgMuted, fontSize = 14.sp)
                Spacer(Modifier.width(12.dp))
                Dropdown(owners.getOrElse(owner) { "" }, owners, { owner = it })
            }
            Spacer(Modifier.height(12.dp))
            GhField(name, { name = it.replace(' ', '-') }, tr("仓库名称"), Modifier.padding(horizontal = 16.dp))
            Spacer(Modifier.height(10.dp))
            GhField(desc, { desc = it }, tr("描述（可选）"), Modifier.padding(horizontal = 16.dp), singleLine = false, minLines = 2, allowEmoji = true)
            Spacer(Modifier.height(8.dp))
            SwitchRow(tr("私有仓库"), tr("仅你和获得授权的人可见。关闭后，任何人都能查看仓库。"), private) { private = it }
            SwitchRow(tr("添加 README"), tr("创建仓库时一并提交 README 文件"), readme) { readme = it }
            // 与网页版新建仓库一致：.gitignore 模板与许可证
            SectionTitle(tr("初始化"))
            MenuGroup {
                MenuRow(R.drawable.oc_file, tr("添加 .gitignore"), Gh.c.fgMuted, value = gitignore ?: tr("无")) { picking = "gitignore" }
                MenuRow(R.drawable.oc_law, tr("添加许可证"), Gh.c.fgMuted, value = licenseName ?: tr("无")) { picking = "license" }
            }
            Text(
                tr("选中的 .gitignore 和许可证会放进首次提交。"),
                Modifier.padding(horizontal = 16.dp, vertical = 6.dp), color = Gh.c.fgMuted, fontSize = 12.sp,
            )
            // GitHub Apps 的安装只能在网页上授权完成：创建后直接打开该仓库的 GitHub Apps 设置页
            SwitchRow(tr("创建后安装 GitHub Apps"), tr("创建仓库后，在应用内打开 GitHub Apps 安装设置。"), connectApps) { connectApps = it }
            Spacer(Modifier.height(16.dp))
            GhButton(tr("创建仓库"), Modifier.padding(horizontal = 16.dp).fillMaxWidth(), primary = true, enabled = name.isNotBlank() && !busy) {
                busy = true
                entry.act({ busy = false; ctx.toast(it) }) {
                    val r = GitHub.createRepo(if (owner == 0) null else owners[owner], name.trim(), desc.trim(), private, readme, gitignore, license)
                    ctx.toast(trf("已创建 {0}", r.fullName))
                    nav.replace(Screen.Repo(r.owner.login, r.name))
                    if (connectApps) GitHubWebLogin.request("GitHub Apps", "https://github.com/${r.owner.login}/${r.name}/settings/installations")
                }
            }
            Spacer(Modifier.height(8.dp))
            Text(
                tr("导入已有仓库"),
                Modifier.fillMaxWidth().clickable { nav.push(Screen.ImportRepo) }.padding(horizontal = 16.dp, vertical = 12.dp),
                color = Gh.c.fg, fontSize = 15.sp,
            )
        }
    }
    when (picking) {
        "gitignore" -> TemplatePicker(
            tr("选择 .gitignore 模板"), listOf<Pair<String?, String>>(null to tr("无")) + gitignores.data.orEmpty().map { it to it },
            gitignores.loading, gitignores.error, { picking = null },
        ) { key, _ -> gitignore = key; picking = null }
        "license" -> TemplatePicker(
            tr("选择许可证"), listOf<Pair<String?, String>>(null to tr("无")) + licenses.data.orEmpty().map { it.key to it.name },
            licenses.loading, licenses.error, { picking = null },
        ) { key, label -> license = key; licenseName = label; picking = null }
    }
}

@Composable
fun CreateOrgScreen() {
    val nav = LocalNav.current
    val entry = LocalEntry.current
    val ctx = rememberCtx()
    val g = Gh.c
    val viewer = rememberLoader("me") { GitHub.viewer(it) }
    var orgLogin by rememberSaveable { mutableStateOf("") }
    var billingEmail by rememberSaveable { mutableStateOf("") }
    var corporate by rememberSaveable { mutableStateOf(false) }
    var companyName by rememberSaveable { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(viewer.data?.email) {
        if (billingEmail.isBlank() && !viewer.data?.email.isNullOrBlank()) {
            billingEmail = viewer.data?.email.orEmpty()
        }
    }

    fun submit(verified: Boolean = false) {
        val cleanLogin = orgLogin.trim()
        val cleanEmail = billingEmail.trim()
        if (!OrganizationCreator.isValidOrgLogin(cleanLogin)) {
            error = tr("组织名称只能包含字母、数字和连字符。连字符不能连用，也不能放在开头或结尾。")
            return
        }
        if (!cleanEmail.contains('@') || !cleanEmail.contains('.')) {
            error = tr("请输入有效的联系邮箱")
            return
        }
        busy = true
        error = null
        entry.act({ msg ->
            busy = false
            error = msg
        }) {
            try {
                when (val result = OrganizationCreator.createFreeOrganization(cleanLogin, cleanEmail, corporate, companyName)) {
                    is OrganizationCreator.CreateOrgResult.Created -> {
                        ctx.toast(trf("已创建组织 {0}", result.login))
                        nav.replace(Screen.Org(result.login))
                    }
                    OrganizationCreator.CreateOrgResult.CaptchaRequired -> {
                        busy = false
                        error = tr("GitHub 需要人机验证，正在应用内打开验证页面…")
                        GitHubWebLogin.request(
                            customTitle = tr("完成人机验证以创建组织"),
                            urlToOpen = OrganizationCreator.NEW_FREE_ORG_URL,
                        )
                    }
                    is OrganizationCreator.CreateOrgResult.Failed -> {
                        busy = false
                        error = result.message
                    }
                }
            } catch (_: WebSessionMissing) {
                busy = false
                if (verified) error = tr("GitHub 拒绝了操作，请检查账号权限后重试。")
                else GitHubWebLogin.verify { submit(verified = true) }
            }
        }
    }

    Page(tr("新建组织")) { pad ->
        Column(Modifier.padding(pad).verticalScrollWithBar().padding(vertical = 12.dp)) {
            val infoShape = RoundedCornerShape(6.dp)
            Column(
                Modifier.fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .clip(infoShape)
                    .background(g.canvasSubtle, infoShape)
                    .border(1.dp, g.borderMuted, infoShape)
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(tr("GitHub Free 组织方案"), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = g.fg)
                Text(
                    tr("可以创建不限数量的公开和私有仓库，并使用基础团队协作功能。"),
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                    color = g.fgMuted,
                )
            }
            Spacer(Modifier.height(14.dp))
            GhField(
                orgLogin,
                { orgLogin = it.replace(' ', '-'); error = null },
                tr("组织名称（GitHub 账号名）"),
                Modifier.padding(horizontal = 16.dp),
            )
            Spacer(Modifier.height(10.dp))
            GhField(
                billingEmail,
                { billingEmail = it; error = null },
                tr("联系邮箱"),
                Modifier.padding(horizontal = 16.dp),
            )
            Spacer(Modifier.height(14.dp))
            Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                ChoicePicker(
                    tr("组织归属"),
                    listOf(tr("个人账号"), tr("公司或机构")),
                    if (corporate) 1 else 0,
                ) { corporate = (it == 1) }
                if (corporate) {
                    GhField(companyName, { companyName = it }, tr("公司或机构名称"))
                }
            }
            error?.let { msg ->
                Spacer(Modifier.height(10.dp))
                Text(msg, Modifier.padding(horizontal = 16.dp), color = g.danger, fontSize = 12.sp)
            }
            Spacer(Modifier.height(18.dp))
            GhButton(
                if (busy) tr("创建中…") else tr("创建组织"),
                Modifier.padding(horizontal = 16.dp).fillMaxWidth(),
                primary = true,
                enabled = orgLogin.isNotBlank() && billingEmail.isNotBlank() && !busy,
            ) { submit() }
        }
    }
}

/** 可搜索的单选列表：.gitignore 模板（上百个）与许可证 */
@Composable
private fun TemplatePicker(title: String, options: List<Pair<String?, String>>, loading: Boolean, error: String?, onDismiss: () -> Unit, onPick: (String?, String?) -> Unit) {
    var query by remember { mutableStateOf("") }
    val shown = remember(options, query) {
        val tokens = com.mobilegh.data.CodeReading.splitQueryTokens(query)
        options.filter { com.mobilegh.data.CodeReading.matchesAllTokens(tokens, it.second) }
    }
    GhDialog(title, onDismiss, confirm = tr("关闭"), onConfirm = onDismiss) {
        Column {
            GhField(query, { query = it }, tr("搜索"), Modifier.fillMaxWidth())
            Spacer(Modifier.height(8.dp))
            when {
                loading && options.size <= 1 -> Loading(Modifier.fillMaxWidth().height(80.dp))
                error != null && options.size <= 1 -> Text(error, color = Gh.c.danger, fontSize = 13.sp)
                else -> ScrollbarLazyColumn(Modifier.fillMaxWidth().heightIn(max = 380.dp)) {
                    items(shown, key = { it.first ?: "" }) { (key, label) ->
                        Text(
                            label,
                            Modifier.fillMaxWidth().clickable { onPick(key, if (key == null) null else label) }.padding(vertical = 12.dp, horizontal = 4.dp),
                            color = Gh.c.fg, fontSize = 15.sp,
                        )
                        HDivider()
                    }
                }
            }
        }
    }
}

@Composable
fun OrgsScreen() {
    val nav = LocalNav.current
    val g = Gh.c
    val access = rememberBrowseLoader("myorgs", RepoWrite.REPOS, "repo-orgs") { GitHub.orgAccess(it) }
    Page(tr("我的组织"), actions = {
        OcButton(R.drawable.oc_plus, { nav.push(Screen.CreateOrg) }, description = tr("新建组织"))
        OcButton(R.drawable.oc_shield_lock, { nav.push(Screen.OrgDiagnostics) }, description = tr("权限诊断"))
    }) { pad ->
        com.mobilegh.ui.components.LoadBox(access, Modifier.padding(pad).fillMaxSize()) { data ->
            ScrollbarLazyColumn(Modifier.fillMaxSize()) {
                item { SectionTitle(trf("可访问的组织（{0}）", data.orgs.size)) { SectionActionChip(tr("权限诊断")) { nav.push(Screen.OrgDiagnostics) } } }
                if (data.warnings.isNotEmpty()) item {
                    Text(data.warnings.joinToString("\n"), Modifier.padding(16.dp), color = g.attention, fontSize = 13.sp)
                }
                if (data.orgs.isEmpty()) item { EmptyState(tr("当前授权下看不到组织。请检查访问权限、组织策略、SSO 授权和待处理的邀请。"), R.drawable.oc_organization) }
                boxedItems(data.orgs, key = { it.login }) { o ->
                    UserItem(com.mobilegh.data.User(login = o.login, avatarUrl = o.avatarUrl, type = "Organization", description = o.description))
                }
                item {
                    Spacer(Modifier.height(16.dp))
                    GhButton(tr("刷新组织列表"), Modifier.padding(horizontal = 16.dp).fillMaxWidth(), icon = R.drawable.oc_sync) { access.refresh() }
                    Spacer(Modifier.height(8.dp))
                    GhButton(tr("待处理组织邀请"), Modifier.padding(horizontal = 16.dp).fillMaxWidth(), icon = R.drawable.oc_mail) { nav.push(Screen.Invitations) }
                    Spacer(Modifier.height(8.dp))
                    if (canManageEnterprise(Session.grantedScopes)) GhButton(tr("企业策略"), Modifier.padding(horizontal = 16.dp).fillMaxWidth(), icon = R.drawable.oc_shield_lock) { nav.push(Screen.EnterprisePolicies()) }
                }
            }
        }
    }
}

@Composable
internal fun rememberInvitations(): Pair<Loader<List<Invitation>>, Loader<List<OrgMembership>>> {
    val repoInv = rememberBrowseLoader("rinv", "invitations") { GitHub.repoInvitations(it) }
    val orgInv = rememberBrowseLoader("oinv", "invitations") { GitHub.orgInvitations(it) }
    val version by InvitationChanges.version.collectAsState()
    val observed = retain("invitations:version") { mutableIntStateOf(version) }
    LaunchedEffect(version) {
        if (observed.intValue != version) {
            observed.intValue = version
            repoInv.refresh()
            orgInv.refresh()
        }
    }
    val generation = Session.generation
    LaunchedEffect(repoInv.successVersion) {
        if (repoInv.successVersion > 0) repoInv.data?.let { list ->
            InvitationChanges.prune(generation, "r", list.mapTo(HashSet()) { it.id.toString() })
        }
    }
    LaunchedEffect(orgInv.successVersion) {
        if (orgInv.successVersion > 0) orgInv.data?.let { list ->
            InvitationChanges.prune(generation, "o", list.mapTo(HashSet()) { it.organization.login })
        }
    }
    return repoInv to orgInv
}

private fun launchInvitationMutation(
    ctx: android.content.Context,
    generation: Int,
    prefix: String,
    id: String,
    successToast: String,
    block: suspend () -> Unit,
) {
    InvitationChanges.markHidden(generation, prefix, id)
    InvitationChanges.scope.launch {
        try {
            block()
            if (Session.generation == generation) {
                ctx.toast(successToast)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            InvitationChanges.unmarkHidden(generation, prefix, id)
            if (Session.generation == generation) ctx.toast(e.friendly())
        }
    }
}

/**
 * 通知页顶部的待处理邀请：和「仓库 → 待处理邀请」用同一批数据、同一套接受 / 拒绝操作。
 * 没有邀请时整块不占位；邀请处理后立即从这里移除，且离开页面不中断请求。
 */
@Composable
internal fun InvitationBlock() {
    val g = Gh.c
    val nav = LocalNav.current
    val entry = LocalEntry.current
    val ctx = rememberCtx()
    val generation = entry.generation
    val (repoInv, orgInv) = rememberInvitations()
    val hidden by InvitationChanges.hidden.collectAsState()
    val orgs = orgInv.data.orEmpty().filterNot { InvitationChanges.isHidden(hidden, generation, "o", it.organization.login) }
    val repos = repoInv.data.orEmpty().filterNot { InvitationChanges.isHidden(hidden, generation, "r", it.id.toString()) }
    if (orgs.isEmpty() && repos.isEmpty()) return
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(trf("待处理邀请 {0}", orgs.size + repos.size), fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = g.fg)
        orgs.forEach { m ->
            OrgInviteRow(
                m = m,
                onOpenOrg = { nav.push(Screen.Org(m.organization.login)) },
                onAccept = {
                    launchInvitationMutation(
                        ctx, generation, "o", m.organization.login,
                        trf("已加入 {0}", m.organization.login),
                    ) { GitHub.acceptOrg(m.organization.login) }
                },
            )
        }
        repos.forEach { inv ->
            RepoInviteRow(
                inv,
                onAccept = {
                    launchInvitationMutation(
                        ctx, generation, "r", inv.id.toString(),
                        tr("已接受邀请，可在「仓库 → 协作」查看这个仓库"),
                    ) { GitHub.acceptInvitation(inv.id) }
                },
                onDecline = {
                    launchInvitationMutation(
                        ctx, generation, "r", inv.id.toString(),
                        tr("已拒绝邀请"),
                    ) { GitHub.declineInvitation(inv.id) }
                },
                onOpen = { nav.push(Screen.Repo(inv.repository.owner.login, inv.repository.name)) },
                onOpenInviter = inv.inviter?.takeIf { it.login.isNotBlank() }?.let { inviter ->
                    {
                        nav.push(if (inviter.type == "Organization") Screen.Org(inviter.login) else Screen.Profile(inviter.login))
                    }
                },
            )
        }
    }
}

/** 仓库协作邀请 / 组织邀请（官方 App 不能处理） */
@Composable
fun InvitationsScreen() {
    val g = Gh.c
    val nav = LocalNav.current
    val entry = LocalEntry.current
    val ctx = rememberCtx()
    val generation = entry.generation
    val (repoInv, orgInv) = rememberInvitations()
    val hidden by InvitationChanges.hidden.collectAsState()
    Page(tr("待处理邀请")) { pad ->
        val list = repoInv.data
        when {
            list == null && repoInv.error != null -> ErrorState(repoInv.error!!, Modifier.padding(pad).fillMaxSize()) { repoInv.load(true) }
            list == null -> Loading(Modifier.padding(pad).fillMaxSize())
            else -> RefreshBox(
                repoInv.refreshing || orgInv.refreshing,
                {
                    repoInv.refresh(fromPull = true)
                    orgInv.refresh(fromPull = true)
                },
                Modifier.padding(pad),
                repoInv.error ?: orgInv.error,
            ) {
                ScrollbarLazyColumn(Modifier.fillMaxSize()) {
                    val orgs = orgInv.data.orEmpty().filterNot { InvitationChanges.isHidden(hidden, generation, "o", it.organization.login) }
                    if (orgs.isNotEmpty()) {
                        item { SectionTitle(tr("组织邀请")) }
                        boxedItems(orgs) { m ->
                            OrgInviteRow(
                                m = m,
                                onOpenOrg = { nav.push(Screen.Org(m.organization.login)) },
                                onAccept = {
                                    launchInvitationMutation(
                                        ctx, generation, "o", m.organization.login,
                                        trf("已加入 {0}", m.organization.login),
                                    ) { GitHub.acceptOrg(m.organization.login) }
                                },
                            )
                        }
                    }
                    item { SectionTitle(tr("仓库协作邀请")) }
                    val repos = list.filterNot { InvitationChanges.isHidden(hidden, generation, "r", it.id.toString()) }
                    if (repos.isEmpty()) item { EmptyState(tr("没有待处理的仓库邀请"), R.drawable.oc_mail) }
                    boxedItems(repos, key = { it.id }) { inv ->
                        RepoInviteRow(
                            inv,
                            onAccept = {
                                launchInvitationMutation(
                                    ctx, generation, "r", inv.id.toString(),
                                    tr("已接受邀请，可在「仓库 → 协作」查看这个仓库"),
                                ) { GitHub.acceptInvitation(inv.id) }
                            },
                            onDecline = {
                                launchInvitationMutation(
                                    ctx, generation, "r", inv.id.toString(),
                                    tr("已拒绝邀请"),
                                ) { GitHub.declineInvitation(inv.id) }
                            },
                            onOpen = { nav.push(Screen.Repo(inv.repository.owner.login, inv.repository.name)) },
                            onOpenInviter = inv.inviter?.takeIf { it.login.isNotBlank() }?.let { inviter ->
                                {
                                    nav.push(if (inviter.type == "Organization") Screen.Org(inviter.login) else Screen.Profile(inviter.login))
                                }
                            },
                        )
                    }
                    item {
                        Text(
                            tr("接受邀请后，在「仓库 → 协作」查看你参与协作的仓库。"),
                            Modifier.padding(16.dp), fontSize = 12.sp, color = g.fgMuted,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun RepoInviteRow(
    inv: Invitation,
    onAccept: () -> Unit,
    onDecline: () -> Unit,
    onOpen: () -> Unit,
    onOpenInviter: (() -> Unit)? = null,
) {
    val g = Gh.c
    var askDecline by remember { mutableStateOf(false) }
    if (askDecline) GhDialog(tr("拒绝仓库邀请？"), { askDecline = false }, confirm = tr("拒绝"), danger = true, onConfirm = {
        askDecline = false
        onDecline()
    }) { Text(trf("拒绝后，{0} 的这次邀请会失效。要加入协作，需要对方重新邀请。", inv.repository.fullName), color = g.fg) }
    val inviterLogin = inv.inviter?.login?.takeIf { it.isNotBlank() }
    Column(Modifier.fillMaxWidth().padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Avatar(
                inv.inviter?.avatarUrl,
                34.dp,
                Modifier
                    .clip(CircleShape)
                    .then(if (onOpenInviter != null) Modifier.clickable(onClick = onOpenInviter) else Modifier),
            )
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    inv.repository.fullName,
                    fontWeight = FontWeight.SemiBold,
                    color = g.accent,
                    fontSize = 15.sp,
                    modifier = Modifier.clip(RoundedCornerShape(4.dp)).clickable(onClick = onOpen).padding(vertical = 1.dp),
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (inviterLogin != null) {
                        Text(
                            inviterLogin,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            color = if (onOpenInviter != null) g.accent else g.fg,
                            modifier = Modifier
                                .clip(RoundedCornerShape(4.dp))
                                .then(if (onOpenInviter != null) Modifier.clickable(onClick = onOpenInviter) else Modifier)
                                .padding(end = 4.dp, top = 2.dp, bottom = 2.dp),
                        )
                    }
                    Text(
                        trf("{1} 邀请你协作，权限为「{0}」", permZh(inv.permissions), relTime(inv.createdAt)),
                        fontSize = 12.sp,
                        color = g.fgMuted,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
        if (inv.expired) Text(tr("邀请已过期"), color = g.danger, fontSize = 12.sp)
        Spacer(Modifier.height(10.dp))
        ButtonRowAdaptive {
            GhButton(tr("接受"), primary = true, enabled = !inv.expired, onClick = onAccept)
            GhButton(tr("拒绝"), danger = true, onClick = { askDecline = true })
            GhButton(tr("查看"), onClick = onOpen)
        }
    }
}

@Composable
private fun OrgInviteRow(m: OrgMembership, onOpenOrg: () -> Unit, onAccept: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier.weight(1f).clip(RoundedCornerShape(6.dp)).clickable(onClick = onOpenOrg).padding(vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Avatar(m.organization.avatarUrl, 36.dp, square = true)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(m.organization.login, fontWeight = FontWeight.SemiBold, color = Gh.c.fg)
                Text(trf("角色：{0}", if (m.role == "admin") tr("管理员") else tr("成员")), fontSize = 12.sp, color = Gh.c.fgMuted)
            }
        }
        Spacer(Modifier.width(8.dp))
        GhButton(tr("加入"), primary = true, onClick = onAccept)
    }
}

fun permZh(p: String) = when (p) {
    "read", "pull" -> tr("只读")
    "triage" -> tr("分类管理")
    "write", "push" -> tr("写入")
    "maintain" -> tr("维护")
    "admin" -> tr("管理员")
    else -> p
}
