package com.mobilegh.ui.screens

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mobilegh.R
import com.mobilegh.data.BrowseCache
import com.mobilegh.data.DiscussionPage
import com.mobilegh.data.Net
import com.mobilegh.data.ProjectColumn
import com.mobilegh.data.ProjectDetail
import com.mobilegh.data.ProjectErrorKind
import com.mobilegh.data.ProjectErrors
import com.mobilegh.data.ProjectField
import com.mobilegh.data.ProjectFieldValue
import com.mobilegh.data.ProjectItem
import com.mobilegh.data.ProjectItemType
import com.mobilegh.data.ProjectLayout
import com.mobilegh.data.ProjectOption
import com.mobilegh.data.ProjectOwnerKind
import com.mobilegh.data.ProjectRoadmapFields
import com.mobilegh.data.ProjectSummary
import com.mobilegh.data.ProjectValueKind
import com.mobilegh.data.Projects
import com.mobilegh.data.ProjectsClient
import com.mobilegh.data.Session
import com.mobilegh.data.applyProjectEdits
import com.mobilegh.data.boardGroupField
import com.mobilegh.data.cardFieldValues
import com.mobilegh.data.filterProjectItems
import com.mobilegh.data.groupProjectItems
import com.mobilegh.data.isProjectNumber
import com.mobilegh.data.normalizeProjectFieldInput
import com.mobilegh.data.parseProjectItemRef
import com.mobilegh.data.withSingleSelect
import com.mobilegh.data.withFieldValue
import com.mobilegh.i18n.tr
import com.mobilegh.i18n.trf
import com.mobilegh.nav.LocalNav
import com.mobilegh.nav.Screen
import com.mobilegh.nav.friendly
import com.mobilegh.nav.rememberBrowseLoader
import com.mobilegh.nav.rememberBrowsePager
import com.mobilegh.nav.PageMetadata
import com.mobilegh.nav.PagerPage
import com.mobilegh.nav.retain
import com.mobilegh.ui.components.Skeleton
import com.mobilegh.ui.components.Card
import com.mobilegh.ui.components.Chips
import com.mobilegh.ui.components.Counter
import com.mobilegh.ui.components.Dropdown
import com.mobilegh.ui.components.ErrorState
import com.mobilegh.ui.components.GhDialog
import com.mobilegh.ui.components.GhField
import com.mobilegh.ui.components.HDivider
import com.mobilegh.ui.components.InlineError
import com.mobilegh.ui.components.Loading
import com.mobilegh.ui.components.MenuAction
import com.mobilegh.ui.components.MoreMenu
import com.mobilegh.ui.components.Oc
import com.mobilegh.ui.components.OcButton
import com.mobilegh.ui.components.Page
import com.mobilegh.ui.components.PagedList
import com.mobilegh.ui.components.RefreshBox
import com.mobilegh.ui.components.Pill
import com.mobilegh.ui.components.RadioRow
import com.mobilegh.ui.components.Segmented
import com.mobilegh.ui.components.SectionActionChip
import com.mobilegh.ui.components.boxedItems
import com.mobilegh.ui.components.addLinkActions
import com.mobilegh.ui.components.emptyItem
import com.mobilegh.ui.components.issueState
import com.mobilegh.ui.components.openHtmlLink
import com.mobilegh.ui.components.relTime
import com.mobilegh.ui.components.rememberCtx
import com.mobilegh.ui.components.stateVisual
import com.mobilegh.ui.components.toast
import com.mobilegh.ui.theme.Gh
import com.mobilegh.ui.theme.projectBg
import com.mobilegh.ui.theme.projectFg
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

// ======================= 项目列表 =======================

@Composable
fun ProjectsScreen(kind: ProjectOwnerKind, login: String, name: String, number: Int? = null, view: Int? = null) {
    if (number != null) {
        ProjectDetailScreen("$kind:$login:$number", "$login / #$number", view) { Projects.detail(kind, login, number) }
        return
    }
    val nav = LocalNav.current
    val pager = rememberBrowsePager("projects:$kind:$login:$name", "projects", ProjectsClient.LIST_PAGE, fetchAfter = { cursor, _ ->
        val result = Projects.list(kind, login, name, cursor)
        PagerPage(result.items, result.hasNextPage, metadata = PageMetadata(result.totalCount, nextCursor = result.endCursor))
    })
    var filter by rememberSaveable { mutableIntStateOf(0) }
    Page(tr("项目"), subtitle = if (kind == ProjectOwnerKind.Repo) "$login/$name" else login) { pad ->
        val err = pager.error
        if (err != null && pager.items.isEmpty() && ProjectErrors.ofMessage(err) in setOf(ProjectErrorKind.Scope, ProjectErrorKind.Forbidden)) {
            ProjectErrorState(err, Modifier.padding(pad).fillMaxSize()) { pager.error = null; pager.refresh() }
        } else {
            Column(Modifier.padding(pad)) {
                Chips(listOf(tr("开放"), tr("已关闭"), tr("全部")), filter) { filter = it }
                HDivider()
                PagedList(
                    pager,
                    empty = if (kind == ProjectOwnerKind.Repo) tr("此仓库没有关联的项目") else tr("暂无可见的项目"),
                    emptyIcon = R.drawable.oc_table,
                    itemKey = { it.id },
                    itemFilter = { p -> when (filter) { 0 -> !p.closed; 1 -> p.closed; else -> true } },
                    skeleton = Skeleton.Issue,
                ) { p -> ProjectRow(p) { nav.push(Screen.ProjectDetail(p.id, p.title)) } }
            }
        }
    }
}

@Composable
private fun ProjectRow(p: ProjectSummary, onClick: () -> Unit) {
    val g = Gh.c
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 12.dp)) {
        Oc(R.drawable.oc_table, if (p.closed) g.done else g.success, 16.dp, Modifier.padding(top = 2.dp))
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(p.title, Modifier.weight(1f, false), color = g.fg, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (p.closed) { Spacer(Modifier.width(6.dp)); Pill(tr("已关闭"), g.done) }
                if (!p.public) { Spacer(Modifier.width(6.dp)); Pill(tr("私有")) }
            }
            p.shortDescription?.let { Text(it, color = g.fgMuted, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis) }
            val parts = listOfNotNull(
                "#${p.number}",
                p.itemCount?.let { trf("{0} 个条目", it) },
                p.updatedAt?.let { trf("更新于 {0}", relTime(it)) },
            )
            com.mobilegh.ui.components.MetadataRow { parts.forEach { Text(it) } }
        }
    }
}

/** Projects 专用错误：缺少 scope / 被组织限制时说明原因并提供重新授权 */
@Composable
private fun ProjectErrorState(msg: String, modifier: Modifier = Modifier.fillMaxSize(), retry: () -> Unit) {
    val nav = LocalNav.current
    when (ProjectErrors.ofMessage(msg)) {
        ProjectErrorKind.Scope -> ErrorState(msg, modifier, retry, action = tr("重新授权")) { nav.push(Screen.Reauthorize) }
        ProjectErrorKind.Forbidden -> ErrorState(
            "$msg\n\n" + tr("如果组织限制了 OAuth 应用访问，请联系组织管理员批准此应用。你也可以重新授权后再试。"),
            modifier, retry, action = tr("重新授权"),
        ) { nav.push(Screen.Reauthorize) }
        else -> ErrorState(msg, modifier, retry)
    }
}

/** 弹窗内的写入错误；缺少 project scope 时附带重新授权入口 */
@Composable
private fun WriteError(msg: String) {
    val nav = LocalNav.current
    Column {
        InlineError(msg)
        if (ProjectErrors.ofMessage(msg) == ProjectErrorKind.Scope) SectionActionChip(tr("重新授权")) { nav.push(Screen.Reauthorize) }
    }
}

// ======================= 项目详情 =======================

private data class AddTarget(val option: ProjectOption?)
private data class EditTarget(val item: ProjectItem, val dates: ProjectRoadmapFields? = null)

@Composable
fun ProjectDetailScreen(id: String, title: String, initialView: Int? = null, load: suspend () -> ProjectDetail = { Projects.detail(id) }) {
    val nav = LocalNav.current
    val ctx = rememberCtx()
    val project = rememberBrowseLoader("project:$id", "projects") { load() }
    val items = retain("project:items:$id") { e -> DiscussionCursorPager<ProjectItem>(e.scope, ProjectsClient.MAX_ITEMS) { it.id } }
    val edits = retain("project:edits:$id") { mutableStateMapOf<String, ProjectItem?>() }
    val added = retain("project:added:$id") { mutableStateListOf<ProjectItem>() }
    val seeded = retain("project:seeded:$id") { mutableStateOf<ProjectDetail?>(null) }
    val d = project.data
    LaunchedEffect(d) {
        if (d != null && seeded.value !== d) {
            seeded.value = d
            edits.clear()
            added.clear()
            items.restart({ cursor -> Projects.items(d.id, cursor) }, d.items,
                BrowseCache.slot<List<DiscussionPage<ProjectItem>>>("projects", "items:${d.id}"))
        }
    }
    // 看板分列需要完整数据：逐页自动加载，直至上限
    LaunchedEffect(items.items.size, items.hasMore, items.loading, items.error) {
        if (seeded.value != null && items.loaded && items.hasMore && !items.loading && items.error == null) items.loadMore()
    }
    Page(
        d?.title ?: title, subtitle = d?.let { trf("项目 #{0}", it.number) + if (it.closed) " (${tr("已关闭")})" else "" },
        actions = {
            MoreMenu(buildList {
                add(MenuAction(tr("刷新"), icon = R.drawable.oc_sync) { project.refresh() })
                if (d != null) add(MenuAction(tr("自动化规则"), icon = R.drawable.oc_workflow) { nav.push(Screen.ProjectWorkflows(d.id, d.title)) })
                if (d != null && d.url.isNotBlank()) addLinkActions(ctx, d.url)
            })
        },
    ) { pad ->
        when {
            d == null && project.error != null -> ProjectErrorState(project.error!!, Modifier.padding(pad).fillMaxSize()) { project.load(true) }
            d == null -> Loading(Modifier.padding(pad).fillMaxSize())
            else -> Box(Modifier.padding(pad)) {
                ProjectBody(d, applyProjectEdits(items.items, edits, added), items, edits, added, project.refreshing, project.error, initialView) {
                    project.refresh(fromPull = true)
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ProjectBody(
    d: ProjectDetail,
    all: List<ProjectItem>,
    pager: DiscussionCursorPager<ProjectItem>,
    edits: MutableMap<String, ProjectItem?>,
    added: MutableList<ProjectItem>,
    refreshing: Boolean,
    refreshError: String?,
    initialView: Int?,
    onRefresh: () -> Unit,
) {
    val g = Gh.c
    val nav = LocalNav.current
    val ctx = rememberCtx()
    val scope = rememberCoroutineScope()
    val account = remember { Session.login to Session.generation }
    val roadmapState = rememberSaveableStateHolder()
    var viewIndex by rememberSaveable(d.id, initialView) { mutableIntStateOf(d.views.indexOfFirst { it.number == initialView }.coerceAtLeast(0)) }
    var mode by rememberSaveable(d.id, initialView) { mutableStateOf<ProjectLayout?>(null) }
    var moving by remember { mutableStateOf<ProjectItem?>(null) }
    var removing by remember { mutableStateOf<ProjectItem?>(null) }
    var addingExisting by rememberSaveable(d.id) { mutableStateOf(false) }
    var addTarget by remember { mutableStateOf<AddTarget?>(null) }
    var viewingDraft by remember { mutableStateOf<ProjectItem?>(null) }
    var editing by remember { mutableStateOf<EditTarget?>(null) }
    var query by rememberSaveable { mutableStateOf("") }

    val view = d.views.getOrNull(viewIndex) ?: d.views.firstOrNull()
    val groupField = boardGroupField(d.fields, view)
    val layout = mode ?: view?.layout ?: if (groupField != null) ProjectLayout.Board else ProjectLayout.Table
    val board = layout == ProjectLayout.Board
    val shown = remember(all, query) { filterProjectItems(all, query) }
    fun sameAccount() = Session.login == account.first && Session.generation == account.second && Session.token != null && !Session.authExpired
    val canUpdate = d.viewerCanUpdate && sameAccount()
    val editableFields = remember(d.fields) { d.fields.filter { it.editableValueKind() != null } }

    /** 写入：发出前与返回后都校验账号未切换，避免旧账号的结果写进当前页面 */
    fun <Result> guarded(onError: (String) -> Unit, onFinally: () -> Unit, block: suspend () -> Result, onDone: (Result) -> Unit) {
        scope.launch {
            try {
                check(sameAccount()) { tr("账号已切换或登录已过期，请重新打开页面") }
                check(d.viewerCanUpdate) { tr("只读") }
                val result = block()
                check(sameAccount()) { tr("账号已切换。请切回原账号查看修改结果。") }
                BrowseCache.invalidate("projects")
                onDone(result)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                onError(e.friendly())
            } finally {
                onFinally()
            }
        }
    }

    fun open(item: ProjectItem) {
        val repo = item.repoParts
        when {
            item.type == ProjectItemType.DraftIssue -> viewingDraft = item
            repo != null && item.number != null -> nav.push(Screen.IssueDetail(repo.first, repo.second, item.number, item.type == ProjectItemType.PullRequest))
            item.url != null -> openHtmlLink(ctx, nav, item.url, item.title)
            else -> ctx.toast(tr("当前账号无权查看此条目"))
        }
    }

    fun actions(item: ProjectItem, dates: ProjectRoadmapFields? = null): List<MenuAction> = buildList {
        if (canUpdate && groupField != null) add(MenuAction(tr("移动到…")) { moving = item })
        if (canUpdate && editableFields.isNotEmpty() && item.type != ProjectItemType.Redacted) {
            add(MenuAction(tr("编辑字段")) { editing = EditTarget(item, dates) })
        }
        if (item.url != null) addLinkActions(ctx, item.url)
        if (canUpdate) {
            val label = if (item.type == ProjectItemType.DraftIssue) tr("删除草稿") else tr("从项目移除")
            add(MenuAction(label, danger = true) { removing = item })
        }
    }

    val longPress: (ProjectItem) -> Unit = { item -> if (canUpdate && groupField != null) moving = item }

    Column(Modifier.fillMaxSize()) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (view != null) {
                    Dropdown(view.name.ifBlank { trf("视图 {0}", view.number) }, d.views.map { "${it.name.ifBlank { trf("视图 {0}", it.number) }} (${layoutLabel(it.layout)})" }, {
                        viewIndex = it
                        mode = null
                    }, Modifier.weight(1f))
                }
                Segmented(listOf(tr("看板"), tr("列表"), tr("路线图")), layout.ordinal, Modifier.weight(2f)) {
                    mode = ProjectLayout.entries[it]
                }
            }
            GhField(
                query,
                { query = it },
                tr("搜索条目"),
                modifier = Modifier.fillMaxWidth(),
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                val status = buildList {
                    val remaining = (pager.totalCount - pager.items.size).coerceAtLeast(0)
                    add(trf("已加载 {0}/{1} 个条目", all.size, all.size + remaining))
                    if (query.isNotBlank()) add(trf("匹配 {0} 项", shown.size))
                    if (pager.loading) add(tr("加载中…"))
                    if (!canUpdate) add(tr("只读"))
                }
                com.mobilegh.ui.components.MetadataRow(Modifier.weight(1f)) { status.forEach { Text(it) } }
                if (canUpdate && !d.closed) {
                    SectionActionChip(tr("添加 Issue/PR")) { addingExisting = true }
                    if (!board) Spacer(Modifier.width(6.dp))
                }
                if (canUpdate && !d.closed && !board) SectionActionChip(tr("添加草稿")) { addTarget = AddTarget(null) }
            }
            if (canUpdate && !d.closed) ProjectRulePreview(d, all) { updated -> edits[updated.id] = updated }
            view?.filter?.let { Text(trf("这里会显示已加载的条目，不受视图筛选条件「{0}」限制。", it), color = g.fgMuted, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis) }
            if (pager.limited) Text(trf("仅显示前 {0} 个条目", ProjectsClient.MAX_ITEMS), color = g.fgMuted, fontSize = 12.sp)
            pager.error?.let { InlineError(it, retry = pager::retry) }
        }
        HDivider()
        RefreshBox(refreshing, onRefresh, Modifier.fillMaxSize(), refreshError) {
            if (layout == ProjectLayout.Roadmap) {
                roadmapState.SaveableStateProvider("${d.id}:${view?.id}") {
                    ProjectRoadmapView(
                        fields = d.fields,
                        items = shown,
                        emptyMessage = when {
                            pager.loading || pager.error != null -> null
                            query.isBlank() -> tr("项目中暂无条目")
                            else -> tr("没有匹配的条目")
                        },
                        canUpdate = canUpdate,
                        onOpen = ::open,
                        onEdit = { item, dates -> editing = EditTarget(item, dates) },
                        actions = ::actions,
                    )
                }
            } else if (board) {
                val columns = remember(shown, groupField) { groupProjectItems(shown, groupField) }
                LazyRow(
                    Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    flingBehavior = com.mobilegh.ui.components.rememberDampedFlingBehavior(),
                ) {
                    items(columns, key = { it.key }) { col ->
                        BoardColumn(
                            col,
                            groupField,
                            d,
                            canUpdate,
                            emptyMessage = if (query.isBlank()) tr("暂无条目") else tr("没有匹配的条目"),
                            onAdd = { addTarget = AddTarget(col.option) },
                        ) { item ->
                            ItemCard(item, d, groupField, actions(item), Modifier.combinedClickable(onClick = { open(item) }, onLongClick = { longPress(item) }))
                        }
                    }
                }
            } else {
                val listState = rememberLazyListState()
                LazyColumn(Modifier.fillMaxSize(), state = listState, contentPadding = PaddingValues(top = 12.dp, bottom = 24.dp), flingBehavior = com.mobilegh.ui.components.rememberDampedFlingBehavior()) {
                    boxedItems(shown, key = { it.id }) { item ->
                        ItemRow(item, d, groupField, actions(item), Modifier.combinedClickable(onClick = { open(item) }, onLongClick = { longPress(item) }))
                    }
                    if (shown.isEmpty() && !pager.loading && pager.error == null) {
                        emptyItem(
                            listState,
                            if (query.isBlank()) tr("项目中暂无条目") else tr("没有匹配的条目"),
                            R.drawable.oc_table,
                            if (query.isBlank() && canUpdate && !d.closed) tr("添加草稿") else null,
                        ) { addTarget = AddTarget(null) }
                    }
                }
            }
        }
    }

    moving?.let { item ->
        val field = groupField ?: return@let
        val current = item.value(field.id)?.optionId?.takeIf { id -> field.options.any { it.id == id } }
        var selected by remember(item.id) { mutableStateOf(current) }
        var busy by remember(item.id) { mutableStateOf(false) }
        var error by remember(item.id) { mutableStateOf<String?>(null) }
        GhDialog(
            tr("移动到…"), { if (!busy) moving = null }, confirm = if (busy) tr("移动中…") else tr("移动"),
            confirmEnabled = !busy && selected != current,
            onConfirm = {
                val option = field.options.firstOrNull { it.id == selected }
                busy = true
                error = null
                guarded({ error = it }, { busy = false }, { Projects.setSingleSelect(d.id, item.id, field.id, option?.id) }) {
                    edits[item.id] = item.withSingleSelect(field, option)
                    moving = null
                }
            },
        ) {
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                Text(item.title, color = g.fgMuted, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(8.dp))
                RadioRow(selected == null, trf("未设置{0}", field.name), enabled = !busy) { selected = null }
                field.options.forEach { o -> RadioRow(selected == o.id, o.name, enabled = !busy) { selected = o.id } }
                error?.let { WriteError(it) }
            }
        }
    }

    removing?.let { item ->
        var busy by remember(item.id) { mutableStateOf(false) }
        var error by remember(item.id) { mutableStateOf<String?>(null) }
        val draft = item.type == ProjectItemType.DraftIssue
        GhDialog(
            if (draft) tr("删除草稿") else tr("从项目移除"), { if (!busy) removing = null },
            confirm = if (draft) tr("删除草稿") else tr("移除"), danger = true,
            confirmEnabled = canUpdate && !busy, dismissEnabled = !busy,
            onConfirm = {
                if (busy || !canUpdate) return@GhDialog
                busy = true
                error = null
                guarded({ error = it }, { busy = false }, { Projects.delete(d.id, item.id) }) {
                    edits[item.id] = null
                    removing = null
                    ctx.toast(if (draft) tr("草稿已删除") else tr("已从项目移除"))
                }
            },
        ) {
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                item.reference?.let { Text(it, color = g.fgMuted, fontSize = 13.sp) }
                Text(
                    if (draft) trf("草稿「{0}」将被永久删除，无法恢复。", item.title)
                    else trf("将「{0}」从项目「{1}」移除？原 Issue 或 PR 会保留。", item.title, d.title),
                    fontSize = 14.sp,
                )
                error?.let { WriteError(it) }
            }
        }
    }

    if (addingExisting && canUpdate && !d.closed) {
        val source = nav.stack.getOrNull(nav.stack.lastIndex - 1)?.screen as? Screen.Projects
        var repository by rememberSaveable(d.id) {
            mutableStateOf(if (source?.kind == ProjectOwnerKind.Repo) "${source.login}/${source.name}" else "")
        }
        var input by rememberSaveable(d.id) { mutableStateOf("") }
        var busy by remember { mutableStateOf(false) }
        var error by remember { mutableStateOf<String?>(null) }
        val numberOnly = isProjectNumber(input)
        val ref = remember(input, repository) { parseProjectItemRef(input, repository, Net.apiHost) }
        val duplicate = ref != null && all.any { it.reference.equals(ref.reference, ignoreCase = true) }
        GhDialog(
            tr("添加已有 Issue 或 PR"), { if (!busy) addingExisting = false },
            confirm = if (busy) tr("添加中…") else tr("添加"),
            confirmEnabled = !busy && ref != null && !duplicate, dismissEnabled = !busy,
            onConfirm = {
                if (busy || ref == null || duplicate) return@GhDialog
                busy = true
                error = null
                guarded({ error = it }, { busy = false }, {
                    val contentId = Projects.resolveContentId(ref)
                    check(sameAccount() && !Session.authExpired) { tr("账号已切换，请重新打开项目") }
                    Projects.addExisting(d.id, contentId)
                }) { item ->
                    if (item.archived) {
                        error = tr("该条目已在项目中归档")
                    } else {
                        edits.remove(item.id)
                        added.removeAll { it.id == item.id }
                        added.add(0, item)
                        query = ""
                        addingExisting = false
                        ctx.toast(tr("已添加到项目"))
                    }
                }
            },
        ) {
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                GhField(input, { input = it; error = null }, tr("链接或编号"), enabled = !busy, placeholder = "owner/repo#123")
                if (numberOnly) {
                    GhField(repository, { repository = it; error = null }, tr("仓库"), enabled = !busy, placeholder = "owner/repo")
                }
                when {
                    duplicate -> Text(tr("该条目已在项目中"), color = g.fgMuted, fontSize = 13.sp)
                    ref != null -> Text(ref.reference, color = g.fgMuted, fontSize = 13.sp)
                    numberOnly -> Text(tr("请填写仓库名，格式为 owner/repo"), color = g.fgMuted, fontSize = 13.sp)
                    else -> Text(tr("粘贴 GitHub 链接，或输入 owner/repo#123、#123 或 123"), color = g.fgMuted, fontSize = 13.sp)
                }
                error?.let { WriteError(it) }
            }
        }
    }

    addTarget?.let { target ->
        var draftTitle by rememberSaveable { mutableStateOf("") }
        var draftBody by rememberSaveable { mutableStateOf("") }
        var busy by remember { mutableStateOf(false) }
        var error by remember { mutableStateOf<String?>(null) }
        val option = target.option
        GhDialog(
            tr("添加草稿"), { if (!busy) addTarget = null }, confirm = if (busy) tr("添加中…") else tr("添加"),
            confirmEnabled = !busy && draftTitle.isNotBlank(),
            onConfirm = {
                busy = true
                error = null
                var created: ProjectItem? = null
                var statusError: String? = null
                guarded<Unit>({ error = it }, { busy = false }, {
                    val item = Projects.addDraft(d.id, draftTitle, draftBody)
                    created = item
                    if (option != null && groupField != null) {
                        try {
                            Projects.setSingleSelect(d.id, item.id, groupField.id, option.id)
                            created = item.withSingleSelect(groupField, option)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            statusError = e.friendly()
                        }
                    }
                }) {
                    created?.let { added.add(0, it) }
                    statusError?.let { ctx.toast(trf("草稿已添加，但「{0}」设置失败。{1}", groupField?.name ?: tr("状态"), it)) }
                    draftTitle = ""
                    draftBody = ""
                    addTarget = null
                }
            },
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (option != null && groupField != null) Text(trf("添加到「{0}」", option.name), color = g.fgMuted, fontSize = 13.sp)
                GhField(draftTitle, { if (!busy) draftTitle = it }, tr("标题"), allowEmoji = true)
                GhField(draftBody, { if (!busy) draftBody = it }, tr("正文（可选）"), singleLine = false, minLines = 3, allowEmoji = true)
                error?.let { WriteError(it) }
            }
        }
    }

    viewingDraft?.let { item ->
        GhDialog(item.title, { viewingDraft = null }) {
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Oc(R.drawable.oc_issue_draft, g.fgMuted, 14.dp)
                    Spacer(Modifier.width(6.dp))
                    Text(tr("草稿"), color = g.fgMuted, fontSize = 13.sp)
                }
                val body = item.body?.takeIf { it.isNotBlank() }
                Text(body ?: tr("没有正文"), color = if (body == null) g.fgMuted else g.fg, fontSize = 14.sp)
                val values = cardFieldValues(item, limit = 8)
                if (values.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    values.forEach { ValuePill(it, d) }
                }
            }
        }
    }

    editing?.let { target ->
        val fields = editableFields
        val current = all.firstOrNull { it.id == target.item.id }
        if (fields.isEmpty() || current == null) {
            editing = null
        } else {
            val dates = target.dates
            var fieldId by remember(target) { mutableStateOf(dates?.editField(current)?.id ?: fields.first().id) }
            val field = fields.firstOrNull { it.id == fieldId }
            val isDate = field?.editableValueKind() == ProjectValueKind.Date
            var value by remember(target, fieldId) { mutableStateOf(current.value(fieldId)?.text.orEmpty()) }
            var busy by remember(target) { mutableStateOf(false) }
            var error by remember(target, fieldId) { mutableStateOf<String?>(null) }
            val enabled = canUpdate && field != null && current.type != ProjectItemType.Redacted && !busy
            GhDialog(
                tr("编辑字段"),
                { if (!busy) editing = null },
                confirm = if (busy) tr("保存中…") else tr("保存"),
                confirmEnabled = enabled,
                dismissEnabled = !busy,
                onConfirm = {
                    if (!enabled || busy) return@GhDialog
                    val normalized = try {
                        normalizeProjectFieldInput(field, value)
                    } catch (invalid: IllegalArgumentException) {
                        error = invalid.message ?: tr("字段值无效")
                        return@GhDialog
                    }
                    val updated = current.withFieldValue(field, normalized)
                    if (dates != null && (field.id == dates.start?.id || field.id == dates.end?.id) && dates.entry(updated).reversed) {
                        error = tr("开始日期不能晚于结束日期")
                        return@GhDialog
                    }
                    busy = true
                    error = null
                    guarded({ error = it }, { busy = false }, { Projects.setFieldValue(d.id, current.id, field, normalized) }) {
                        edits[current.id] = updated
                        editing = null
                    }
                },
            ) {
                Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(current.title, color = g.fgMuted, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    val labels = fields.map { dates?.label(it) ?: it.name }
                    Dropdown(
                        field?.let { dates?.label(it) ?: it.name } ?: tr("字段值无效"),
                        labels,
                        { fieldId = fields[it].id },
                        Modifier.fillMaxWidth(),
                        enabled = !busy,
                    )
                    if (field != null) {
                        GhField(
                            value,
                            { value = it; error = null },
                            field.name,
                            singleLine = field.editableValueKind() != ProjectValueKind.Text,
                            minLines = if (field.editableValueKind() == ProjectValueKind.Text) 3 else 1,
                            enabled = enabled,
                            placeholder = if (isDate) "YYYY-MM-DD" else null,
                            trailing = if (isDate) {
                                { ProjectRoadmapDatePicker(field.name, value, enabled) { value = it; error = null } }
                            } else null,
                        )
                        Text(tr("留空并保存即可清除原来的值。"), color = g.fgMuted, fontSize = 12.sp)
                    }
                    error?.let { WriteError(it) }
                }
            }
        }
    }
}

private fun layoutLabel(l: ProjectLayout) = when (l) {
    ProjectLayout.Board -> tr("看板")
    ProjectLayout.Table -> tr("表格")
    ProjectLayout.Roadmap -> tr("路线图")
}

@Composable
private fun OptionDot(option: ProjectOption?) {
    val g = Gh.c
    val color = option?.color
    Box(
        Modifier.size(12.dp).clip(CircleShape)
            .background(if (color == null) g.canvas else g.projectBg(color))
            .border(1.5.dp, if (color == null) g.fgMuted else g.projectFg(color), CircleShape),
    )
}

@Composable
private fun BoardColumn(
    col: ProjectColumn,
    field: ProjectField?,
    d: ProjectDetail,
    canUpdate: Boolean,
    emptyMessage: String,
    onAdd: () -> Unit,
    card: @Composable (ProjectItem) -> Unit,
) {
    val g = Gh.c
    Column(
        Modifier.width(280.dp).fillMaxHeight()
            .background(g.canvasSubtle, RoundedCornerShape(6.dp))
            .border(1.dp, g.borderMuted, RoundedCornerShape(6.dp)),
    ) {
        Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp).heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
            OptionDot(col.option)
            Spacer(Modifier.width(8.dp))
            Text(
                col.option?.name ?: if (field == null) tr("全部条目") else trf("未设置{0}", field.name),
                Modifier.weight(1f, false), color = g.fg, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.width(6.dp))
            Counter(col.items.size)
            Spacer(Modifier.weight(1f))
            if (canUpdate && !d.closed) OcButton(R.drawable.oc_plus, onAdd, g.fgMuted, description = tr("添加草稿"))
        }
        HDivider()
        LazyColumn(
            Modifier.fillMaxWidth().weight(1f),
            contentPadding = PaddingValues(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(col.items, key = { it.id }) { card(it) }
            if (col.items.isEmpty()) item {
                Text(emptyMessage, Modifier.fillMaxWidth().padding(vertical = 16.dp), color = g.fgMuted, fontSize = 13.sp,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            }
        }
    }
}

@Composable
internal fun projectItemIcon(item: ProjectItem): Pair<Int, Color> {
    val g = Gh.c
    return when (item.type) {
        ProjectItemType.DraftIssue -> R.drawable.oc_issue_draft to g.fgMuted
        ProjectItemType.Redacted -> R.drawable.oc_lock to g.fgMuted
        else -> {
            val s = issueState(item.state.orEmpty().lowercase(), item.stateReason?.lowercase(), item.type == ProjectItemType.PullRequest, item.merged, item.isDraft)
            stateVisual(s).let { it.first to it.second }
        }
    }
}

private fun itemSubtitle(item: ProjectItem) = item.reference ?: when (item.type) {
    ProjectItemType.DraftIssue -> tr("草稿")
    ProjectItemType.Redacted -> tr("无权访问")
    else -> ""
}

@Composable
private fun ItemCard(item: ProjectItem, d: ProjectDetail, groupField: ProjectField?, actions: List<MenuAction>, click: Modifier) {
    val g = Gh.c
    val (icon, color) = projectItemIcon(item)
    Card(Modifier.clip(RoundedCornerShape(6.dp)).then(click)) {
        Column(Modifier.padding(start = 12.dp, bottom = 10.dp, top = if (actions.isEmpty()) 10.dp else 0.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Oc(icon, color, 14.dp)
                Spacer(Modifier.width(6.dp))
                Text(itemSubtitle(item), Modifier.weight(1f), color = g.fgMuted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (actions.isNotEmpty()) MoreMenu(actions, g.fgMuted) else Spacer(Modifier.width(12.dp))
            }
            Text(item.title, Modifier.padding(end = 12.dp), color = g.fg, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            val values = cardFieldValues(item, setOfNotNull(groupField?.id))
            if (values.isNotEmpty()) {
                FlowRow(Modifier.padding(top = 8.dp, end = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    values.forEach { ValuePill(it, d) }
                }
            }
        }
    }
}

@Composable
private fun ItemRow(item: ProjectItem, d: ProjectDetail, groupField: ProjectField?, actions: List<MenuAction>, click: Modifier) {
    val g = Gh.c
    val (icon, color) = projectItemIcon(item)
    Row(Modifier.fillMaxWidth().then(click).padding(start = 16.dp, top = 10.dp, bottom = 10.dp, end = 4.dp)) {
        Oc(icon, color, 16.dp, Modifier.padding(top = 2.dp))
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(item.title, color = g.fg, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(itemSubtitle(item), color = g.fgMuted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val status = groupField?.let { item.value(it.id) }
            val values = listOfNotNull(status) + cardFieldValues(item, setOfNotNull(groupField?.id))
            if (values.isNotEmpty()) {
                FlowRow(Modifier.padding(top = 2.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    values.forEach { ValuePill(it, d) }
                }
            }
        }
        if (actions.isNotEmpty()) MoreMenu(actions, g.fgMuted) else Spacer(Modifier.width(12.dp))
    }
}

@Composable
private fun ValuePill(v: ProjectFieldValue, d: ProjectDetail) {
    val g = Gh.c
    val color = if (v.kind == ProjectValueKind.SingleSelect) {
        d.fields.firstOrNull { it.id == v.fieldId }?.options?.firstOrNull { it.id == v.optionId }?.color?.let { g.projectFg(it) }
    } else null
    val text = if (v.text.length > 28) v.text.take(27) + "…" else v.text
    val label = when (v.kind) {
        ProjectValueKind.SingleSelect, ProjectValueKind.Labels, ProjectValueKind.Users, ProjectValueKind.Milestone -> text
        else -> "${v.fieldName}: $text"
    }
    Pill(label, color ?: g.fgMuted)
}
