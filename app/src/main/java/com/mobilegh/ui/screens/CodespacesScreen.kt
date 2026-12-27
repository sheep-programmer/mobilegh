package com.mobilegh.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mobilegh.R
import com.mobilegh.data.*
import com.mobilegh.i18n.tr
import com.mobilegh.i18n.trf
import com.mobilegh.nav.Loader
import com.mobilegh.nav.LocalEntry
import com.mobilegh.nav.LocalNav
import com.mobilegh.nav.Screen
import com.mobilegh.nav.friendly
import com.mobilegh.nav.rememberBrowseLoader
import com.mobilegh.nav.rememberPager
import com.mobilegh.nav.retain
import com.mobilegh.nav.sameAccount
import com.mobilegh.ui.components.*
import com.mobilegh.ui.theme.Gh
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun CodespacesScreen(owner: String?, name: String?, ref: String?) {
    val entry = LocalEntry.current
    val context = rememberCtx()
    val title = tr("Codespaces 工作区")
    val repo = if (owner != null && name != null) "$owner/$name" else null
    fun active() = entry.sameAccount() && !entry.login.isNullOrBlank() && !Session.authExpired
    val blocked = when {
        !active() -> tr("账号已切换或登录已过期，请重新打开页面")
        owner == null && name == null -> null
        repo == null || codespaceRepository(repo) == null -> tr("无效的仓库地址")
        else -> null
    }
    if (blocked != null) {
        Page(title) { pad -> EmptyState(blocked, modifier = Modifier.padding(pad).fillMaxSize()) }
        return
    }
    val client = remember(entry) { CodespacesClient(entry.login.orEmpty(), ::active) }
    val loader = rememberBrowseLoader("codespaces:$repo", "codespaces", verifyCached = true) { client.list(repo) }
    var query by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableStateOf<String?>(null) }
    var creating by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<Codespace?>(null) }
    var busy by retain("codespaces-busy") { mutableStateOf(false) }
    var failure by retain("codespaces-failure") { mutableStateOf<String?>(null) }
    var followUps by retain("codespaces-follow-ups") { mutableIntStateOf(0) }
    val error = loader.error ?: loader.silentErrorMessage
    val filteredRepo = filter?.takeIf { chosen -> loader.data.orEmpty().any { it.repository.fullName == chosen } }

    fun ready() = active() && !busy && !loader.loading && !loader.silentRefreshing
    fun refresh() {
        if (!ready()) return
        failure = null
        loader.refresh(fromPull = true)
    }

    fun submit(write: suspend () -> Unit) {
        if (!ready() || failure != null || loader.error != null || loader.silentErrorMessage != null) return
        busy = true
        creating = false
        selected = null
        entry.scope.launch {
            try {
                write()
                if (!active()) return@launch
                BrowseCache.invalidate("codespaces")
                query = ""
                followUps = 2
                context.toast(tr("已提交请求。刷新工作区列表可查看最新状态。"))
                loader.refresh()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (active()) {
                    failure = if (error is ApiException && (error.code < 0 || error.code >= 500)) {
                        error.friendly() + "\n" + tr("无法确认操作结果，请先刷新工作区列表")
                    } else error.friendly()
                }
            } finally {
                busy = false
            }
        }
    }

    val modal = creating || selected != null
    LaunchedEffect(loader, busy, modal, failure, loader.refreshing) {
        if (busy || modal || failure != null || loader.refreshing) return@LaunchedEffect
        repeat(12) {
            delay(5000)
            if (!active() || loader.error != null || loader.silentErrorMessage != null) return@LaunchedEffect
            if (ready() && !creating && selected == null) {
                if (followUps == 0 && loader.data.orEmpty().none { it.transitioning }) return@LaunchedEffect
                if (followUps > 0) followUps--
                loader.refreshSilently()
            }
        }
    }

    val canOpen = ready() && error == null && failure == null && loader.data != null
    val createLabel = tr("创建工作区")
    Page(title, subtitle = repo ?: entry.login, actions = {
        OcButton(R.drawable.oc_sync, ::refresh, enabled = ready(), description = tr("刷新"))
        OcButton(R.drawable.oc_plus, { creating = true }, enabled = canOpen, description = createLabel)
    }) { pad ->
        val content = Modifier.padding(pad).fillMaxSize()
        if (error != null && (loader.data == null || loader.silentErrorCode in listOf(401, 403, 404))) {
            val nav = LocalNav.current
            val needsAccess = (loader.httpErrorCode ?: loader.silentErrorCode) in listOf(403, 404)
            ErrorState(error, content, ::refresh, if (needsAccess) tr("重新授权") else null) { nav.push(Screen.Reauthorize) }
            return@Page
        }
        LoadBox(loader, content, onRefresh = ::refresh, refreshError = error) { spaces ->
            val repos = remember(spaces) { spaces.map { it.repository.fullName }.distinct().sortedBy { it.lowercase() } }
            val shown = remember(spaces, query, filteredRepo) {
                filterCodespaces(spaces, query).filter { filteredRepo == null || it.repository.fullName == filteredRepo }
            }
            Column(Modifier.fillMaxSize()) {
                if (spaces.isNotEmpty()) {
                    Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CompactSearchField(query, { query = it }, tr("搜索工作区、仓库或分支"), Modifier.weight(1f))
                        if (repo == null && repos.size > 1) {
                            Dropdown(filteredRepo ?: tr("全部仓库"), listOf(tr("全部仓库")) + repos,
                                { filter = repos.getOrNull(it - 1) }, Modifier.widthIn(max = 148.dp), active = filteredRepo != null)
                        }
                    }
                }
                if (busy) Text(tr("处理中…"), Modifier.padding(16.dp), color = Gh.c.fgMuted, fontSize = 13.sp)
                failure?.let { InlineError(it, Modifier.padding(horizontal = 16.dp), ::refresh) }
                when {
                    spaces.isEmpty() -> EmptyState(tr("暂无工作区"), R.drawable.oc_code_square,
                        action = if (canOpen) createLabel else null, onAction = { creating = true })
                    shown.isEmpty() -> EmptyState(tr("无匹配结果"))
                    else -> ScrollbarLazyColumn(Modifier.fillMaxSize(), state = key(query, filteredRepo) { rememberLazyListState() }) {
                        items(shown, key = { it.id }) { space ->
                            CodespaceRow(space, canOpen) { selected = space }
                            HDivider()
                        }
                    }
                }
            }
        }
    }

    if (creating) {
        CreateCodespace(client, repo ?: filteredRepo,
            ref.takeIf { repo != null }, onDismiss = { creating = false }) { target, branch ->
            submit { client.create(target, branch) }
        }
    }
    selected?.let { space ->
        CodespaceDetails(client, space, onDismiss = { selected = null }, onRead = { fresh ->
            if (ready()) loader.accept(loader.data.orEmpty().map { if (it.id == fresh.id) fresh else it })
        }) { current, action ->
            submit { client.change(current, action) }
        }
    }
}

@Composable
private fun CodespaceRow(space: Codespace, enabled: Boolean, onOpen: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(enabled = enabled, onClick = onOpen).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(space.title, color = Gh.c.fg, fontWeight = FontWeight.SemiBold, fontSize = 15.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(listOfNotNull(space.repository.fullName, space.gitStatus?.ref).joinToString("   "),
                color = Gh.c.fgMuted, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            val summary = listOfNotNull(space.machine?.displayName, relTime(space.lastUsedAt).ifBlank { null })
            if (summary.isNotEmpty()) Text(summary.joinToString("   "), color = Gh.c.fgMuted, fontSize = 12.sp)
        }
        CodespaceStatus(space)
        Oc(R.drawable.oc_chevron_right, Gh.c.fgMuted, 14.dp)
    }
}

@Composable
private fun CodespaceStatus(space: Codespace) {
    val label = when (space.state) {
        "Available" -> tr("运行中")
        "Shutdown" -> tr("已停止")
        "Starting" -> tr("启动中")
        "ShuttingDown" -> tr("停止中")
        "Created", "Provisioning" -> tr("创建中")
        "Queued" -> tr("排队中")
        "Awaiting" -> tr("等待中")
        "Failed" -> tr("失败")
        "Unavailable" -> tr("不可用")
        "Deleted" -> tr("已删除")
        "Archived" -> tr("已归档")
        "Moved" -> tr("已移动")
        "Exporting" -> tr("导出中")
        "Updating" -> tr("更新中")
        "Rebuilding" -> tr("重建中")
        "Unknown" -> tr("未知")
        else -> space.state
    }
    val color = when {
        space.transitioning -> Gh.c.attention
        space.state == "Available" -> Gh.c.success
        space.state == "Failed" || space.state == "Unavailable" -> Gh.c.danger
        else -> Gh.c.fgMuted
    }
    Pill(label, color)
}

@Composable
private fun CreateCodespace(
    client: CodespacesClient, initialRepo: String?, ref: String?,
    onDismiss: () -> Unit, onCreate: (String, String) -> Unit,
) {
    var chosen by remember { mutableStateOf(initialRepo) }
    var branch by remember { mutableStateOf<String?>(null) }
    val repo = chosen
    val preferred = ref?.removePrefix("refs/heads/")
    val pager = if (repo == null) {
        rememberPager("codespace-repos", GitHub.PER) { page, _ -> client.repositories(page) }
    } else {
        rememberPager("codespace-branches:$repo", 100) { page, _ -> client.branches(repo, page) }
    }
    var query by remember(repo) { mutableStateOf("") }
    val term = query.trim()
    LaunchedEffect(pager, pager.canLoadMore, pager.error, term) {
        if (repo != null && pager.canLoadMore && pager.error == null &&
            (term.isNotEmpty() || (preferred != null && preferred !in pager.items))) pager.loadMore()
    }
    val exact = if (repo == null && codespaceRepository(term) != null) term else null
    val showBack = initialRepo == null && repo != null
    FilterSheet(
        title = if (repo == null) tr("选择仓库") else tr("请选择目标分支"),
        subtitle = repo ?: tr("创建工作区"), closeDescription = tr("关闭"), onDismiss = onDismiss,
        onBack = if (showBack) ({ chosen = null }) else null, scrollContent = false, footer = null, contentSpacing = 8.dp,
    ) {
        key(repo) {
            CompactSearchField(query, { query = it }, if (repo == null) tr("搜索仓库 (owner/name)") else tr("筛选"),
                Modifier.fillMaxWidth())
        }
        if (exact != null && exact !in pager.items) {
            GhButton(exact, Modifier.fillMaxWidth(), icon = R.drawable.oc_repo) { chosen = exact }
        }
        PagedList(
            pager, Modifier.fillMaxWidth().heightIn(max = 360.dp), state = key(term, repo) { rememberLazyListState() },
            empty = if (repo == null) tr("没找到匹配的仓库。试试输入完整的「所有者/仓库名」。") else tr("没有分支"),
            filteredEmpty = tr("无匹配结果"), autoLoad = term.isEmpty(), boxed = false, itemKey = { it },
            itemFilter = { it.contains(term, ignoreCase = true) },
            itemSort = if (repo != null && preferred != null) compareByDescending<String> { it == preferred } else null,
        ) { value ->
            val current = repo != null && value == preferred
            Row(Modifier.fillMaxWidth().clickable {
                if (repo == null) chosen = value else branch = value
            }.padding(vertical = 13.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Oc(if (repo == null) R.drawable.oc_repo else R.drawable.oc_git_branch, Gh.c.fgMuted, 16.dp)
                Text(value, Modifier.weight(1f), color = if (current) Gh.c.accent else Gh.c.fg, fontSize = 14.sp)
                if (current) Oc(R.drawable.oc_check, Gh.c.accent, 16.dp)
            }
        }
    }
    val target = branch
    if (repo != null && target != null) {
        GhDialog(tr("创建工作区"), onDismiss = { branch = null }, confirm = tr("创建"),
            onConfirm = { onCreate(repo, target) }) {
            Column(Modifier.verticalScrollWithBar(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("$repo @ $target", fontWeight = FontWeight.SemiBold)
                Text(tr("请只选择你信任的仓库和分支。工作区会使用 GitHub 的默认配置，可能会运行仓库里的代码。"))
                Text(codespaceCost(), color = Gh.c.attention)
            }
        }
    }
}

private fun codespaceCost() = tr("工作区运行时会消耗计算额度，停止后仍占用存储空间。超出免费额度可能产生费用。")

@Composable
private fun CodespaceDetails(
    client: CodespacesClient, selected: Codespace, onDismiss: () -> Unit, onRead: (Codespace) -> Unit,
    onChange: (Codespace, CodespaceAction) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val loader = remember(selected) { Loader(scope) { client.detail(selected) } }
    var pending by remember { mutableStateOf<CodespaceAction?>(null) }
    LaunchedEffect(loader) { loader.load(true) }
    val space = loader.data
    val error = loader.error
    LaunchedEffect(space) { if (space != null) onRead(space) }
    val enabled = space != null && error == null && !loader.loading
    FilterSheet(
        title = space?.title ?: selected.title, subtitle = selected.repository.fullName,
        closeDescription = tr("关闭"), onDismiss = onDismiss, contentSpacing = 10.dp,
        footer = {
            OcButton(R.drawable.oc_sync, { loader.refresh() }, enabled = !loader.loading, description = tr("刷新"))
            Spacer(Modifier.weight(1f))
            if (space != null && error == null) {
                if (space.allows(CodespaceAction.Delete)) {
                    GhButton(tr("删除"), danger = true, enabled = enabled) { pending = CodespaceAction.Delete }
                }
                if (space.allows(CodespaceAction.Start)) {
                    GhButton(tr("启动"), primary = true, enabled = enabled) { pending = CodespaceAction.Start }
                }
                if (space.allows(CodespaceAction.Stop)) {
                    GhButton(tr("停止"), enabled = enabled) { pending = CodespaceAction.Stop }
                }
            }
        },
    ) {
        when {
            error != null -> InlineError(error) { loader.refresh() }
            space == null || loader.loading -> Loading(Modifier.fillMaxWidth().height(110.dp))
            else -> {
                CodespaceStatus(space)
                if (space.pendingOperation) {
                    Text(space.pendingOperationDisabledReason ?: tr("处理中…"), color = Gh.c.attention, fontSize = 13.sp)
                }
                CodespaceField(tr("名称"), space.name)
                CodespaceField(tr("分支"), space.gitStatus?.ref)
                if (space.gitStatus?.atRisk == true) {
                    Text(tr("有未提交或未推送的更改"), color = Gh.c.attention, fontSize = 13.sp)
                }
                HDivider()
                CodespaceField(tr("机器规格"), space.machine?.displayName ?: space.machine?.name)
                CodespaceField(tr("区域"), space.location)
                CodespaceField(tr("计费账号"), space.billableOwner?.login)
                CodespaceField(tr("创建时间"), fmtDateTime(space.createdAt))
                CodespaceField(tr("上次使用"), fmtDateTime(space.lastUsedAt))
                CodespaceField(tr("空闲后停止"), space.idleTimeoutMinutes?.let { trf("{0} 分钟", it) })
                CodespaceField(tr("自动删除时间"), fmtDateTime(space.retentionExpiresAt))
            }
        }
    }
    val action = pending ?: return
    if (space == null || !enabled || !space.allows(action)) return
    val dismiss = { pending = null }
    if (action == CodespaceAction.Delete) {
        TypeToConfirmDialog(
            title = tr("删除工作区？"), expected = space.name, hint = tr("输入下面的工作区名称以确认删除"),
            fieldLabel = tr("名称"), confirm = tr("永久删除"), onDismiss = dismiss, onConfirm = { onChange(space, action) },
        ) {
            Text(trf("此操作会永久删除 {0} 的这个工作区。未提交的改动和未推送的提交都会丢失，无法恢复。", space.repository.fullName),
                color = Gh.c.danger)
            if (space.gitStatus?.atRisk == true) Text(tr("有未提交或未推送的更改"), fontWeight = FontWeight.SemiBold)
        }
    } else {
        val starting = action == CodespaceAction.Start
        GhDialog(if (starting) tr("启动工作区？") else tr("停止工作区？"), onDismiss = dismiss,
            confirm = if (starting) tr("启动") else tr("停止"), onConfirm = { onChange(space, action) }) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(space.name, fontWeight = FontWeight.SemiBold)
                Text(if (starting) codespaceCost() else tr("停止工作区会断开当前连接，终止正在运行的进程。停止后仍可能收取存储费。"))
            }
        }
    }
}

@Composable
private fun CodespaceField(label: String, value: String?) {
    if (value.isNullOrBlank()) return
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(label, Modifier.weight(1f), color = Gh.c.fgMuted, fontSize = 13.sp)
        Text(value, Modifier.weight(2f), color = Gh.c.fg, fontSize = 14.sp)
    }
}
