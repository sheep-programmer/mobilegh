package com.mobilegh.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import com.mobilegh.ui.components.openBrowser
import com.mobilegh.ui.components.MenuRow
import com.mobilegh.ui.components.MenuGroup
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Arrangement
import com.mobilegh.ui.components.verticalScrollWithBar
import com.mobilegh.ui.components.ScrollbarLazyColumn
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.draw.clip
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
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
import com.mobilegh.data.Invitation
import com.mobilegh.data.InvitationChanges
import com.mobilegh.data.OrgMembership
import com.mobilegh.data.OrganizationCreator
import com.mobilegh.data.Repo
import com.mobilegh.data.Session
import com.mobilegh.data.WebSessionMissing
import com.mobilegh.nav.friendly
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import com.mobilegh.ui.components.GitHubWebLogin
import com.mobilegh.nav.act
import com.mobilegh.nav.LocalEntry
import com.mobilegh.nav.LocalNav
import com.mobilegh.nav.Pager
import com.mobilegh.nav.rememberLoader
import com.mobilegh.nav.Screen
import com.mobilegh.nav.Tab
import com.mobilegh.R
import com.mobilegh.ui.components.ActiveFilterChips
import com.mobilegh.ui.components.Avatar
import com.mobilegh.ui.components.boxedItems
import com.mobilegh.ui.components.Chips
import com.mobilegh.ui.components.ChoicePicker
import com.mobilegh.ui.components.Dropdown
import com.mobilegh.ui.components.EmptyState
import com.mobilegh.ui.components.ErrorState
import com.mobilegh.ui.components.EventCat
import com.mobilegh.ui.components.eventCat
import com.mobilegh.ui.components.EventItem
import com.mobilegh.ui.components.FilterCard
import com.mobilegh.ui.components.FilterEntry
import com.mobilegh.ui.components.FilterSheet
import com.mobilegh.ui.components.CompactSearchField
import com.mobilegh.ui.components.FieldAction
import com.mobilegh.ui.components.GhButton
import com.mobilegh.ui.components.ButtonRowAdaptive
import com.mobilegh.ui.components.GhDialog
import com.mobilegh.ui.components.GhField
import com.mobilegh.ui.components.HDivider
import com.mobilegh.ui.components.Loading
import com.mobilegh.ui.components.Oc
import com.mobilegh.ui.components.OcButton
import com.mobilegh.ui.components.Page
import com.mobilegh.ui.components.PagedList
import com.mobilegh.ui.components.relTime
import com.mobilegh.ui.components.parseInstant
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
        "full_name" -> a.fullName.lowercase().compareTo(b.fullName.lowercase())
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

/** Repositories available to the signed-in account, including collaborators and organizations. */
@Composable
fun ReposTab() {
    val nav = LocalNav.current
    val filters = listOf(tr("全部") to "owner,collaborator,organization_member", tr("我的") to "owner", tr("协作") to "collaborator", tr("组织") to "organization_member")
    val vis = listOf("all" to tr("全部可见性"), "public" to tr("公开"), "private" to tr("私有"))
    var filter by rememberSaveable { mutableIntStateOf(0) }
    var sort by rememberSaveable { mutableIntStateOf(0) }
    var descending by rememberSaveable { mutableStateOf(SORTS[0].defaultDescending) }
    var visibility by rememberSaveable { mutableIntStateOf(0) }
    var query by rememberSaveable { mutableStateOf("") }
    var hideForks by rememberSaveable { mutableStateOf(false) }
    var selectedOrg by rememberSaveable { mutableStateOf<String?>(null) }
    // 组织视图下的标签：0 仓库，1 组织动态
    var orgTab by rememberSaveable { mutableIntStateOf(0) }
    val directory = rememberLoader("repo-orgs") { GitHub.orgAccess(it) }
    val orgs = directory.data?.orgs.orEmpty().map { it.login }
    val safeOrg = selectedOrg?.takeIf { it in orgs }
    val sortOption = SORTS[sort.coerceIn(0, SORTS.lastIndex)]
    val apiSort = if (sortOption.localOnly) "pushed" else sortOption.apiSort
    val apiDirection = if (sortOption.localOnly) "desc" else if (descending) "desc" else "asc"
    val key = "repos:${Session.login.orEmpty()}:$filter:$apiSort:$apiDirection:$visibility"
    val pager = rememberCachedRepoPager(key) { p, force ->
        if (filter == 3) emptyList() else GitHub.myRepos(filters[filter].second, apiSort, vis[visibility].first, p, force, apiDirection)
    }
    // 新建、编辑、删除或 Fork 仓库后回到列表时自动静默刷新
    com.mobilegh.nav.OnRepoChanged(com.mobilegh.data.RepoWrite.ANY, com.mobilegh.data.RepoWrite.ANY, com.mobilegh.data.RepoWrite.REPOS) {
        if (pager.items.isNotEmpty()) pager.refreshSilently() else pager.refresh()
    }
    val state = rememberLazyListState()
    com.mobilegh.nav.OnTabReselect(Tab.Repos) { state.animateScrollToItem(0) }
    // 离开页面或切到组织视图时停掉全量加载；个人/公开/私有/Fork 列表初次加载即边获取边分块展示，输入搜索词时不打断已有加载
    DisposableEffect(pager) { onDispose { pager.cancelLoadAll() } }
    LaunchedEffect(pager, filter) {
        if (filter != 3) {
            snapshotFlow { !pager.loading && !pager.silentRefreshing }.first { it }
            if (!pager.end && pager.error == null) pager.loadChunked(REPO_FILTER_LOAD_LIMIT)
        } else {
            pager.cancelLoadAll()
        }
    }
    var sheet by rememberSaveable { mutableStateOf(false) }
    // 非默认的排序、顺序、可见性、Fork、组织都以可撤销标签展示，一眼能看出当前列表被什么收窄
    val active = buildList {
        if (sort != 0 || descending != sortOption.defaultDescending) {
            add("sort" to "${sortOption.label} · ${if (descending) tr("倒序") else tr("正序")}")
        }
        if (visibility != 0) add("visibility" to trf("仅{0}", vis[visibility].second))
        if (hideForks) add("forks" to tr("隐藏 Fork"))
        if (filter == 3 && safeOrg != null) add("org" to safeOrg)
    }
    Page(tr("仓库"), back = false, contentWindowInsets = WindowInsets(0), actions = {
        OcButton(R.drawable.oc_repo_push, { nav.push(Screen.ImportRepo) }, description = tr("导入仓库"))
        OcButton(R.drawable.oc_plus, { nav.push(Screen.CreateRepo) })
        OcButton(R.drawable.oc_shield_lock, { nav.push(Screen.OrgDiagnostics) })
    }) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                CompactSearchField(
                    query, { query = it }, tr("筛选仓库"), Modifier.weight(1f), hint = tr("名称或描述"),
                    trailing = if (query.isEmpty()) null else { { FieldAction(R.drawable.oc_x, tr("清空筛选关键词")) { query = "" } } },
                )
                Spacer(Modifier.width(8.dp))
                FilterEntry(active.size) { sheet = true }
            }
            val filterOptions = filters.map { it.first }
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(tr("类型"), color = Gh.c.fgMuted, fontSize = 13.sp)
                Spacer(Modifier.weight(1f))
                Dropdown(
                    label = filterOptions.getOrElse(filter) { tr("全部") },
                    options = filterOptions,
                    onSelect = { filter = it },
                    active = filter != 0,
                )
            }
            if (active.isNotEmpty()) ActiveFilterChips(
                active,
                onRemove = { k ->
                    when (k) {
                        "sort" -> { sort = 0; descending = SORTS[0].defaultDescending }
                        "visibility" -> visibility = 0
                        "forks" -> hideForks = false
                        "org" -> selectedOrg = null
                    }
                },
                onClear = { sort = 0; descending = SORTS[0].defaultDescending; visibility = 0; hideForks = false; selectedOrg = null },
            )
            HDivider()
            if (filter == 3) {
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
                            sortOption, descending, query.trim(), hideForks, directory.data?.warnings.orEmpty(), orgTab, Modifier.weight(1f), directory::refresh)
                    }
                }
            } else {
                if (query.isNotBlank()) RepoFilterStatus(pager)
                // 关键词筛选时关闭自动翻页：达到上限后只能通过底部“加载更多”继续，不会无限读取
                PagedList(pager, Modifier.weight(1f), state = state, empty = tr("没有匹配的仓库"), emptyIcon = R.drawable.oc_repo,
                    emptyAction = if (query.isNotBlank() || hideForks || visibility != 0 || filter != 0) tr("清除筛选") else tr("新建仓库"),
                    onEmptyAction = {
                        if (query.isNotBlank() || hideForks || visibility != 0 || filter != 0) {
                            query = ""; hideForks = false; visibility = 0; filter = 0
                        } else nav.push(Screen.CreateRepo)
                    }, autoLoad = query.isBlank(),
                    itemSort = if (sortOption.localOnly) repoComparator(sortOption.apiSort, descending) else null,
                    itemKey = { it.id }, itemFilter = {
                    (visibility == 0 || (visibility == 2) == it.isPrivate) && (!hideForks || !it.fork) &&
                        (query.isBlank() || it.fullName.contains(query.trim(), true) || it.description?.contains(query.trim(), true) == true)
                }) { RepoItem(it) }
            }
        }
    }
    if (sheet) ReposFilterSheet(
        sort = sort, onSort = { picked -> sort = picked; descending = SORTS[picked].defaultDescending },
        descending = descending, onDescending = { descending = it },
        visibility = visibility, onVisibility = { visibility = it },
        hideForks = hideForks, onHideForks = { hideForks = it },
        orgs = if (filter == 3) orgs else null, selectedOrg = safeOrg, orgsLoading = directory.loading,
        onOrg = { selectedOrg = it }, onRefreshOrgs = { directory.refresh() },
        canReset = active.isNotEmpty(),
        onReset = { sort = 0; descending = SORTS[0].defaultDescending; visibility = 0; hideForks = false; selectedOrg = null },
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
            trf("已检索 {0} 个仓库，正在加载更多…", loaded), g.fgMuted, tr("停止"), pager::cancelLoadAll,
        )
        failure != null && loaded > 0 -> FilterStatusLine(
            trf("已检索 {0} 个仓库，加载中断：{1}", loaded, failure), g.attention, tr("重试"), pager::retry,
        )
        pager.truncated -> FilterStatusLine(
            trf("仅筛选前 {0} 个仓库，结果可能不完整", REPO_FILTER_LOAD_LIMIT), g.attention, null, {},
        )
        loaded > 0 && !pager.loading && !pager.end && failure == null -> FilterStatusLine(
            trf("已检索 {0} 个仓库，已停止", loaded), g.fgMuted, tr("继续加载"), { pager.loadChunked(REPO_FILTER_LOAD_LIMIT) },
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

/** 仓库列表的排序与筛选：选项即时生效，背后的列表同步更新 */
@Composable
private fun ReposFilterSheet(
    sort: Int, onSort: (Int) -> Unit,
    descending: Boolean, onDescending: (Boolean) -> Unit,
    visibility: Int, onVisibility: (Int) -> Unit,
    hideForks: Boolean, onHideForks: (Boolean) -> Unit,
    orgs: List<String>?, selectedOrg: String?, orgsLoading: Boolean,
    onOrg: (String?) -> Unit, onRefreshOrgs: () -> Unit,
    canReset: Boolean, onReset: () -> Unit, onDismiss: () -> Unit,
) {
    val g = Gh.c
    FilterSheet(
        tr("排序与筛选"), tr("选择后立即生效"), tr("关闭筛选"), onDismiss,
        footer = {
            GhButton(tr("重置"), enabled = canReset, onClick = onReset)
            GhButton(tr("完成"), primary = true) { onDismiss() }
        },
    ) {
        FilterCard(null) {
            ChoicePicker(tr("排序"), SORTS.map { it.label }, sort, onSort)
            ChoicePicker(tr("顺序"), listOf(tr("倒序"), tr("正序")), if (descending) 0 else 1) { onDescending(it == 0) }
        }
        FilterCard(null) {
            ChoicePicker(tr("可见性"), listOf(tr("全部"), tr("公开"), tr("私有")), visibility, onVisibility)
            ChoicePicker("Fork", listOf(tr("包含 Fork"), tr("隐藏 Fork")), if (hideForks) 1 else 0) { onHideForks(it == 1) }
        }
        if (orgs != null) FilterCard(tr("组织")) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(if (orgsLoading) tr("读取中…") else trf("{0} 个组织", orgs.size), Modifier.weight(1f), color = g.fgMuted, fontSize = 13.sp)
                OcButton(R.drawable.oc_sync, onRefreshOrgs, g.fgMuted, description = tr("刷新组织列表"))
            }
            Dropdown(selectedOrg ?: tr("全部组织"), listOf(tr("全部组织")) + orgs, { onOrg(orgs.getOrNull(it - 1)) }, active = selectedOrg != null)
        }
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
    val repos = rememberLoader("org-repos:${orgs.joinToString(",")}:$apiSort") { GitHub.organizationRepos(orgs, apiSort, it) }
    val events = rememberLoader("org-events:${orgs.joinToString(",")}") { GitHub.organizationEvents(login, orgs, it) }
    com.mobilegh.nav.OnRepoChanged(com.mobilegh.data.RepoWrite.ANY, com.mobilegh.data.RepoWrite.ANY, com.mobilegh.data.RepoWrite.REPOS) {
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
    PullToRefreshBox(repos.refreshing || events.refreshing, { refreshDirectory(); repos.refresh(); events.refresh() }, modifier.fillMaxWidth()) {
        ScrollbarLazyColumn(Modifier.fillMaxSize(), contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 24.dp)) {
            if (tab == 0) {
                item {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(trf("{0} 个组织仓库", filtered.size), Modifier.weight(1f), fontWeight = FontWeight.SemiBold, color = g.fg)
                        // 刷新时只在标题旁放一个小圈，不再占出一大块空白
                        if (repos.loading && repos.data != null) androidx.compose.material3.CircularProgressIndicator(Modifier.size(14.dp), color = g.fgMuted, strokeWidth = 2.dp)
                    }
                }
                // 第一次加载时才显示整块加载状态
                if (repos.loading && repos.data == null) item { Loading(Modifier.fillMaxWidth().height(80.dp)) }
                repos.error?.let { msg -> item { ErrorState(msg, Modifier.fillMaxWidth()) { repos.refresh() } } }
                if (filtered.isEmpty() && !repos.loading && repos.error == null) item {
                    EmptyState(if (orgs.isEmpty()) tr("当前授权未返回组织，查看权限诊断或待处理邀请") else tr("没有匹配仓库；私有仓库需相应权限和 SSO 授权"), R.drawable.oc_organization)
                }
                grouped.forEach { (org, group) ->
                    item(key = "group:$org") { SectionTitle(org) { SectionActionChip(tr("组织"), tooltip = tr("查看组织")) { nav.push(Screen.Org(org)) } } }
                    boxedItems(group, key = { "repo:${it.id}" }) { RepoItem(it, showOwner = false) }
                }
            } else {
                item {
                    SectionTitle(tr("组织动态"), trailing = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (events.loading && events.data != null) androidx.compose.material3.CircularProgressIndicator(Modifier.size(14.dp), color = g.fgMuted, strokeWidth = 2.dp)
                            Dropdown(
                                label = category.label,
                                options = EventCat.filterOptions.map { it.label },
                                onSelect = { category = EventCat.filterOptions[it] },
                                active = category != EventCat.All,
                            )
                        }
                    })
                }
                val activity = events.data.orEmpty().distinctBy { it.id }
                    .filter { category == EventCat.All || eventCat(it) == category }
                    .sortedByDescending { parseInstant(it.createdAt)?.toEpochMilli() ?: Long.MIN_VALUE }
                boxedItems(activity, key = { "event:${it.id}" }) { EventItem(it) }
                if (events.loading && events.data == null) item { Loading(Modifier.fillMaxWidth().height(80.dp)) }
                events.error?.let { msg -> item { ErrorState(msg, Modifier.fillMaxWidth()) { events.refresh() } } }
                if (activity.isEmpty() && !events.loading && events.error == null) item { EmptyState(tr("该分类暂时没有动态"), R.drawable.oc_pulse) }
                item { Text(tr("事件由 GitHub 提供，可能延迟；下拉刷新更新。"), Modifier.padding(16.dp), color = g.fgMuted, fontSize = 12.sp) }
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
    Page(tr("新建仓库")) { pad ->
        Column(Modifier.padding(pad).verticalScrollWithBar().padding(vertical = 12.dp)) {
            Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(tr("所有者"), color = Gh.c.fgMuted, fontSize = 14.sp)
                Spacer(Modifier.width(12.dp))
                Dropdown(owners.getOrElse(owner) { "" }, owners, { owner = it })
            }
            Spacer(Modifier.height(12.dp))
            GhField(name, { name = it.replace(' ', '-') }, tr("仓库名称"), Modifier.padding(horizontal = 16.dp))
            Spacer(Modifier.height(10.dp))
            GhField(desc, { desc = it }, tr("描述（可选）"), Modifier.padding(horizontal = 16.dp), singleLine = false, minLines = 2)
            Spacer(Modifier.height(8.dp))
            SwitchRow(tr("私有仓库"), tr("只有你和你授权的人可以看到"), private) { private = it }
            SwitchRow(tr("添加 README"), tr("用 README 文件初始化仓库"), readme) { readme = it }
            // 与网页版新建仓库一致：.gitignore 模板与许可证
            SectionTitle(tr("初始化"))
            MenuGroup {
                MenuRow(R.drawable.oc_file, tr("添加 .gitignore"), Gh.c.fgMuted, value = gitignore ?: tr("无")) { picking = "gitignore" }
                MenuRow(R.drawable.oc_law, tr("添加许可证"), Gh.c.fgMuted, value = licenseName ?: tr("无")) { picking = "license" }
            }
            Text(
                tr("选择 .gitignore 或许可证时，GitHub 会用它们生成第一个提交。"),
                Modifier.padding(horizontal = 16.dp, vertical = 6.dp), color = Gh.c.fgMuted, fontSize = 12.sp,
            )
            // GitHub Apps 的安装只能在网页上授权完成：创建后直接打开该仓库的 GitHub Apps 设置页
            SwitchRow(tr("连接 GitHub Apps"), tr("创建后在浏览器中打开该仓库的 GitHub Apps 设置，为它安装应用"), connectApps) { connectApps = it }
            Spacer(Modifier.height(16.dp))
            GhButton(tr("创建仓库"), Modifier.padding(horizontal = 16.dp).fillMaxWidth(), primary = true, enabled = name.isNotBlank() && !busy) {
                busy = true
                entry.act({ busy = false; ctx.toast(it) }) {
                    val r = GitHub.createRepo(if (owner == 0) null else owners[owner], name.trim(), desc.trim(), private, readme, gitignore, license)
                    ctx.toast(trf("已创建 {0}", r.fullName))
                    nav.replace(Screen.Repo(r.owner.login, r.name))
                    if (connectApps) ctx.openBrowser("https://github.com/${r.owner.login}/${r.name}/settings/installations")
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

    fun submit() {
        val cleanLogin = orgLogin.trim()
        val cleanEmail = billingEmail.trim()
        if (!OrganizationCreator.isValidOrgLogin(cleanLogin)) {
            error = tr("组织名称只能包含字母、数字和单个连字符，不能以连字符开头或结尾")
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
                        error = tr("GitHub 要求完成人机验证，正在应用内打开验证窗口…")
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
                GitHubWebLogin.request(
                    customTitle = tr("登录 GitHub 网页会话以创建组织"),
                    urlToOpen = "https://github.com/login",
                ) {
                    submit()
                }
            }
        }
    }

    Page(tr("新建组织")) { pad ->
        Column(Modifier.padding(pad).verticalScrollWithBar().padding(vertical = 12.dp)) {
            val infoShape = RoundedCornerShape(10.dp)
            Column(
                Modifier.fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .clip(infoShape)
                    .background(g.canvasSubtle, infoShape)
                    .border(1.dp, g.borderMuted, infoShape)
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(tr("免费组织方案 (Free)"), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = g.fg)
                Text(
                    tr("支持无限公开与私有仓库及基础团队协作；无需离开应用即可完成创建。"),
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                    color = g.fgMuted,
                )
            }
            Spacer(Modifier.height(14.dp))
            GhField(
                orgLogin,
                { orgLogin = it.replace(' ', '-'); error = null },
                tr("组织名称 (GitHub 账号名)"),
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
    val access = rememberLoader("myorgs") { GitHub.orgAccess(it) }
    Page(tr("我的组织"), actions = {
        OcButton(R.drawable.oc_plus, { nav.push(Screen.CreateOrg) }, description = tr("新建组织"))
        OcButton(R.drawable.oc_shield_lock, { nav.push(Screen.OrgDiagnostics) })
    }) { pad ->
        com.mobilegh.ui.components.LoadBox(access, Modifier.padding(pad).fillMaxSize()) { data ->
            ScrollbarLazyColumn(Modifier.fillMaxSize()) {
                item { SectionTitle(trf("{0} 个可访问组织", data.orgs.size)) { SectionActionChip(tr("权限诊断")) { nav.push(Screen.OrgDiagnostics) } } }
                if (data.warnings.isNotEmpty()) item {
                    Text(data.warnings.joinToString("\n"), Modifier.padding(16.dp), color = g.attention, fontSize = 13.sp)
                }
                if (data.orgs.isEmpty()) item { EmptyState(tr("当前授权没有返回组织。请检查权限、组织策略、SSO 和邀请状态。"), R.drawable.oc_organization) }
                boxedItems(data.orgs, key = { it.login }) { o ->
                    UserItem(com.mobilegh.data.User(login = o.login, avatarUrl = o.avatarUrl, type = "Organization", description = o.description))
                }
                item {
                    Spacer(Modifier.height(16.dp))
                    GhButton(tr("重新读取组织"), Modifier.padding(horizontal = 16.dp).fillMaxWidth(), icon = R.drawable.oc_sync) { access.refresh() }
                    Spacer(Modifier.height(8.dp))
                    GhButton(tr("待处理组织邀请"), Modifier.padding(horizontal = 16.dp).fillMaxWidth(), icon = R.drawable.oc_mail) { nav.push(Screen.Invitations) }
                }
            }
        }
    }
}

private fun launchInvitationMutation(
    ctx: android.content.Context,
    generation: Int,
    prefix: String,
    id: String,
    successToast: String,
    onDone: () -> Unit,
    block: suspend () -> Unit,
) {
    InvitationChanges.markHidden(generation, prefix, id)
    InvitationChanges.scope.launch {
        try {
            block()
            if (Session.generation == generation) {
                ctx.toast(successToast)
                onDone()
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
    val repoInv = rememberLoader("rinv") { GitHub.repoInvitations(true) }
    val orgInv = rememberLoader("oinv") { runCatching { GitHub.orgInvitations(true) }.getOrDefault(emptyList()) }
    val inviteVersion by InvitationChanges.version.collectAsState()
    val hidden by InvitationChanges.hidden.collectAsState()
    LaunchedEffect(inviteVersion) {
        if (inviteVersion > 0) {
            repoInv.refreshSilently()
            orgInv.refreshSilently()
        }
    }
    LaunchedEffect(repoInv.data, repoInv.successVersion) {
        repoInv.data?.let { list -> InvitationChanges.prune(generation, "r", list.mapTo(HashSet()) { it.id.toString() }) }
    }
    LaunchedEffect(orgInv.data, orgInv.successVersion) {
        orgInv.data?.let { list -> InvitationChanges.prune(generation, "o", list.mapTo(HashSet()) { it.organization.login }) }
    }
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
                        onDone = { orgInv.refreshSilently() },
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
                        tr("已接受，现在可以在「仓库 → 协作」中找到它"),
                        onDone = { repoInv.refreshSilently() },
                    ) { GitHub.acceptInvitation(inv.id) }
                },
                onDecline = {
                    launchInvitationMutation(
                        ctx, generation, "r", inv.id.toString(),
                        tr("已拒绝邀请"),
                        onDone = { repoInv.refreshSilently() },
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
    val repoInv = rememberLoader("rinv") { GitHub.repoInvitations(true) }
    val orgInv = rememberLoader("oinv") { runCatching { GitHub.orgInvitations(true) }.getOrDefault(emptyList()) }
    val inviteVersion by InvitationChanges.version.collectAsState()
    val hidden by InvitationChanges.hidden.collectAsState()
    LaunchedEffect(inviteVersion) {
        if (inviteVersion > 0) {
            repoInv.refreshSilently()
            orgInv.refreshSilently()
        }
    }
    LaunchedEffect(repoInv.data, repoInv.successVersion) {
        repoInv.data?.let { list -> InvitationChanges.prune(generation, "r", list.mapTo(HashSet()) { it.id.toString() }) }
    }
    LaunchedEffect(orgInv.data, orgInv.successVersion) {
        orgInv.data?.let { list -> InvitationChanges.prune(generation, "o", list.mapTo(HashSet()) { it.organization.login }) }
    }
    Page(tr("待处理邀请")) { pad ->
        val list = repoInv.data
        when {
            list == null && repoInv.error != null -> ErrorState(repoInv.error!!, Modifier.padding(pad).fillMaxSize()) { repoInv.load(true) }
            list == null -> Loading(Modifier.padding(pad).fillMaxSize())
            else -> PullToRefreshBox(repoInv.refreshing, { repoInv.refresh(); orgInv.refresh() }, Modifier.padding(pad)) {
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
                                        onDone = { orgInv.refreshSilently() },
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
                                    tr("已接受，现在可以在「仓库 → 协作」中找到它"),
                                    onDone = { repoInv.refreshSilently() },
                                ) { GitHub.acceptInvitation(inv.id) }
                            },
                            onDecline = {
                                launchInvitationMutation(
                                    ctx, generation, "r", inv.id.toString(),
                                    tr("已拒绝邀请"),
                                    onDone = { repoInv.refreshSilently() },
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
                            tr("提示：接受邀请后，官方 App 的仓库列表仍只显示你创建的仓库，而本应用的「仓库 → 协作」会显示它们。"),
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
    }) { Text(trf("拒绝后，对 {0} 的这次邀请将作废，需要对方重新邀请才能协作。", inv.repository.fullName), color = g.fg) }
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
                        trf("邀请你以「{0}」权限协作 · {1}", permZh(inv.permissions), relTime(inv.createdAt)),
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
    "triage" -> tr("分类")
    "write", "push" -> tr("写入")
    "maintain" -> tr("维护")
    "admin" -> tr("管理员")
    else -> p
}
