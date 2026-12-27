package com.mobilegh.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mobilegh.R
import com.mobilegh.data.Api
import com.mobilegh.data.GitHub
import com.mobilegh.data.GitHubStarList
import com.mobilegh.data.ListedRepository
import com.mobilegh.data.LocalStarList
import com.mobilegh.data.LocalStarListsStore
import com.mobilegh.data.Repo
import com.mobilegh.data.RepositoryListMemberships
import com.mobilegh.data.Session
import com.mobilegh.data.StarListAccount
import com.mobilegh.data.StarListCache
import com.mobilegh.data.ProcessRefreshClaims
import com.mobilegh.data.StarListCatalogCache
import com.mobilegh.data.StarLists
import com.mobilegh.data.UserLists
import com.mobilegh.data.UserListsClient
import com.mobilegh.data.starListsForRepository
import com.mobilegh.nav.Loader
import com.mobilegh.nav.retain
import com.mobilegh.nav.LocalNav
import com.mobilegh.nav.Screen
import com.mobilegh.nav.friendly
import com.mobilegh.ui.components.Card
import com.mobilegh.ui.components.FilterSheet
import com.mobilegh.ui.components.GhButton
import com.mobilegh.ui.components.MenuAction
import com.mobilegh.ui.components.MoreMenu
import com.mobilegh.ui.components.Oc
import com.mobilegh.ui.components.OcButton
import com.mobilegh.ui.components.HDivider
import com.mobilegh.ui.components.InlineError
import com.mobilegh.ui.components.Loading
import com.mobilegh.ui.components.rememberCtx
import com.mobilegh.ui.components.toast
import com.mobilegh.ui.components.verticalScrollWithBar
import com.mobilegh.ui.theme.Gh
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import com.mobilegh.i18n.tr
import com.mobilegh.i18n.trf

private fun catalogKey(account: StarListAccount, login: String) =
    "star-lists:${account.login.lowercase(Locale.ROOT)}:${login.lowercase(Locale.ROOT)}:${account.generation}"

internal fun starListCatalogSnapshot(account: StarListAccount) =
    StarListCache.snapshot<List<GitHubStarList>>(catalogKey(account, account.login), account.generation)

/**
 * 首页「收藏列表」和仓库长按弹窗共用同一份 Star 列表读取入口：
 * 同一个 GraphQL 查询、同一个账号校验，列表顺序也保持一致。
 *
 * 数据来源依次为：进程内快照 → 磁盘缓存（冷启动）→ 网络。有缓存时立即显示；
 * 进入页面时只有「本次启动第一次进入」或「Star / 列表已变化」才静默刷新，数据不变则界面不动。
 */
@Composable
internal fun rememberStarListCatalog(login: String): Loader<List<GitHubStarList>> {
    val active = Session.login ?: login
    val account = remember(active, login, Session.generation) { StarListAccount(active, Session.generation) }
    val key = catalogKey(account, login)
    val snapshot = StarListCache.snapshot<List<GitHubStarList>>(key, account.generation)
    val diskCache = remember { StarListCatalogCache(File(Api.cacheDir, "star-lists")) }
    val loader = retain(key) { e ->
        Loader(e.scope) { _ ->
            // 版本在请求前取：请求期间若列表有变化，存下的版本与之不符，下次进入会再刷新
            val revision = UserLists.changes.value
            UserLists.lists(account, login).also { lists ->
                if (UserLists.changes.value != revision) return@Loader snapshot.value ?: lists
                snapshot.value = lists
                snapshot.loadedRevision = revision
                snapshot.loadedAtMs = System.currentTimeMillis()
                if (Session.generation == account.generation) diskCache.write(active, login, lists)
            }
        }.also { l ->
            val cached = snapshot.value
            if (cached != null) l.accept(cached) else l.loadInitial {
                val revision = UserLists.changes.value
                val saved = withContext(Dispatchers.IO) { diskCache.read(active, login) }
                if (account.generation != Session.generation) throw CancellationException("Account changed")
                // 读取期间可能已在另一页改过列表，不能以旧磁盘值覆盖内存。
                if (saved != null && snapshot.value == null && revision == UserLists.changes.value) {
                    snapshot.value = saved
                    snapshot.loadedRevision = -1L
                    StarListCache.takeEntryRefresh(snapshot, true, claimed = true, revision = revision)
                }
                snapshot.value
            }
        }
    }
    val claimed = remember(key) { ProcessRefreshClaims.claim(key) }
    LaunchedEffect(loader) {
        if (loader.loading || loader.silentRefreshing) return@LaunchedEffect
        snapshot.value?.takeIf { it != loader.data }?.let { loader.accept(it) }
        if (StarListCache.takeEntryRefresh(snapshot, hasData = snapshot.value != null, claimed = claimed && loader.successVersion == 0, revision = UserLists.changes.value)) loader.refreshSilently()
    }
    return loader
}

/** 一次写入成功后给用户的反馈：加入了哪些列表、移出了哪些列表；没有变化时返回 null。 */
internal fun starListChangeMessage(before: Set<String>, after: Set<String>, lists: List<GitHubStarList>): String? {
    val added = after - before
    val removed = before - after
    if (added.isEmpty() && removed.isEmpty()) return null
    val names = lists.associate { it.id to it.name }
    fun label(ids: Set<String>): String {
        val known = ids.mapNotNull { names[it] }
        return if (known.size == ids.size && known.size <= 3) known.joinToString("、") { "「$it」" }
        else trf("{0} 个列表", ids.size)
    }
    return when {
        removed.isEmpty() -> trf("已加入 {0}", label(added))
        added.isEmpty() -> trf("已从 {0} 移出", label(removed))
        else -> trf("已加入 {0}，已从 {1} 移出", label(added), label(removed))
    }
}

internal fun applyStarListCountDelta(
    lists: List<GitHubStarList>,
    before: Set<String>,
    after: Set<String>,
): List<GitHubStarList> = lists.map { list ->
    val delta = (if (list.id in after && list.id !in before) 1 else 0) -
        (if (list.id !in after && list.id in before) 1 else 0)
    if (delta == 0) list else list.copy(count = (list.count + delta).coerceAtLeast(0))
}

internal fun updateStarListCatalogSnapshot(account: StarListAccount, lists: List<GitHubStarList>) {
    starListCatalogSnapshot(account).apply {
        value = lists
        loadedRevision = UserLists.changes.value
        loadedAtMs = System.currentTimeMillis()
    }
}

internal fun canCreateListWithRepository(snapshot: RepositoryListMemberships?, mine: Boolean): Boolean =
    snapshot != null && (snapshot.starred || mine)

/** 仓库菜单 / Star 长按的唯一入口：与首页同源的 Star 列表多选。 */
@Composable
fun AddToStarListsDialog(repo: Repo, onDismiss: () -> Unit) {
    val login = Session.login ?: return
    if (Session.token == null) return
    key(login.lowercase(Locale.ROOT), Session.generation, repo.id) {
        var local by remember { mutableStateOf(false) }
        if (local) LocalOnlyStarListDialog(repo, StarListAccount(login, Session.generation), onDismiss)
        else StarListsPickerDialog(repo, StarListAccount(login, Session.generation), onDismiss) { local = true }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun StarListsPickerDialog(repo: Repo, account: StarListAccount, onDismiss: () -> Unit, onLocal: () -> Unit) {
    val g = Gh.c
    val nav = LocalNav.current
    val scope = rememberCoroutineScope()
    val catalog = rememberStarListCatalog(account.login)
    val ctx = rememberCtx().applicationContext
    val selection = remember(account, repo.id) { StarPickerState.forRepo(account, repo) }
    val snapshot = selection.confirmed
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var creating by remember { mutableStateOf(false) }
    var mine by remember { mutableStateOf(false) }

    fun sync() = selection.sync(account, repo, catalog, mine) { ctx.toast(it) }

    fun toggle(id: String) {
        selection.toggle(id)
        sync()
    }

    LaunchedEffect(selection) { sync() }
    LaunchedEffect(catalog, snapshot) {
        val current = starListCatalogSnapshot(account)
        if (current.loadedRevision == UserLists.changes.value) {
            current.value?.takeIf { it != catalog.data }?.let { catalog.accept(it) }
        }
    }
    // 自己拥有但尚未 Star 的仓库沿用旧行为：确认所有者后仍可加入列表；长按入口本身只对已 Star 开放。
    LaunchedEffect(snapshot?.starred, account, repo.owner.login, repo.name) {
        mine = when {
            snapshot?.starred != false -> false
            !repo.owner.login.equals(account.login, true) -> false
            repo.permissions?.admin == true -> true
            else -> try {
                GitHub.repo(repo.owner.login, repo.name, force = true).permissions?.admin == true
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                false
            }
        }
    }

    // Repository.lists 只含已加入的列表，不能在目录读取失败时冒充完整目录。
    val base = catalog.data
    val lists = base.orEmpty()
    // 用打开弹窗时的归属排序，勾选过程中行不会跳动
    val joinedAtOpen = remember(selection) { selection.applied }
    val ordered = remember(lists, joinedAtOpen) { starListsForRepository(lists, joinedAtOpen) }

    if (creating) {
        GitHubListEditor(null, saving, error, onDismiss = { if (!saving) { creating = false; error = null } }) { name, description, privateList ->
            if (!saving) {
                saving = true
                error = null
                scope.launch {
                    if (!canCreateListWithRepository(snapshot, mine)) {
                        error = tr("仓库归属尚未确认，请返回后重试")
                        saving = false
                        return@launch
                    }
                    try {
                        val list = UserLists.create(account, name, description, privateList)
                        if (Session.generation != account.generation || !account.login.equals(Session.login, true)) return@launch
                        val current = catalog.data
                        if (current != null) {
                            val updated = (current + list).distinctBy { it.id }
                            catalog.accept(updated)
                            updateStarListCatalogSnapshot(account, updated)
                        } else catalog.refresh()
                        // 创建入口已确认归属和可添加状态；新列表与手动勾选走同一条写入通道。
                        toggle(list.id)
                        creating = false
                    } catch (cancel: CancellationException) {
                        throw cancel
                    } catch (failure: Exception) {
                        error = failure.friendly()
                    } finally {
                        saving = false
                    }
                }
            }
        }
        return
    }

    val repoName = repo.fullName.ifBlank { "${repo.owner.login}/${repo.name}" }
    val maxHeight = (LocalConfiguration.current.screenHeightDp * 0.6f).dp.coerceAtMost(480.dp)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = g.canvas,
        tonalElevation = 0.dp,
        shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp),
        dragHandle = {
            Box(Modifier.padding(top = 8.dp, bottom = 4.dp).width(34.dp).height(4.dp).background(g.borderMuted, RoundedCornerShape(2.dp)))
        },
    ) {
        Column(Modifier.fillMaxWidth().heightIn(max = maxHeight)) {
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 2.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(tr("Star 列表"), fontSize = 16.sp, color = g.fg, fontWeight = FontWeight.SemiBold)
                        if (selection.pending) Oc(R.drawable.oc_sync, g.fgMuted, 14.dp, contentDescription = tr("保存中…"))
                    }
                    Text(repoName, color = g.fgMuted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (lists.size < UserListsClient.MAX_LISTS) OcButton(R.drawable.oc_plus, {
                    error = null
                    creating = true
                }, enabled = base != null && canCreateListWithRepository(snapshot, mine), description = tr("新建列表"))
                MoreMenu(listOf(
                    MenuAction(tr("管理列表"), icon = R.drawable.oc_checklist) {
                        onDismiss()
                        nav.push(Screen.StarLists(account.login))
                    },
                    MenuAction(tr("改用本机列表"), icon = R.drawable.oc_bookmark, onClick = onLocal),
                ))
                OcButton(R.drawable.oc_x, onDismiss)
            }
            HDivider()
            Column(Modifier.weight(1f, fill = false).verticalScrollWithBar(compact = true).padding(bottom = 8.dp)) {
                if (snapshot?.starred == false && !mine) Text(
                    tr("请先 Star 仓库再添加；仍可移除已有分类。"), Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                    fontSize = 12.sp, color = g.fgMuted,
                )
                selection.error?.let { message ->
                    InlineError(message, Modifier.padding(horizontal = 16.dp)) {
                        selection.retry()
                        sync()
                    }
                }
                catalog.error?.let { message ->
                    InlineError(trf("列表读取失败：{0}", message), Modifier.padding(horizontal = 16.dp)) { catalog.refresh() }
                }
                when {
                    base == null && catalog.error == null -> Loading(Modifier.fillMaxWidth().height(72.dp))
                    base != null && ordered.isEmpty() -> Text(
                        tr("还没有 GitHub 列表，新建一个后即可加入。"),
                        Modifier.padding(16.dp), fontSize = 13.sp, color = g.fgMuted,
                    )
                    else -> ordered.forEach { list ->
                        key(list.id) {
                            val checked = selection.checked(list.id)
                            val delta = when {
                                checked == (list.id in selection.applied) -> 0
                                checked -> 1
                                else -> -1
                            }
                            ListPickRow(
                                name = list.name, isPrivate = list.isPrivate, count = (list.count + delta).coerceAtLeast(0),
                                checked = checked, enabled = snapshot?.starred != false || mine || checked,
                            ) { toggle(list.id) }
                        }
                    }
                }
            }
        }
    }
}

/** 本机分类是明确独立的存储，不把它包装成会同步到 GitHub 的列表。 */
@Composable
private fun LocalOnlyStarListDialog(repo: Repo, account: StarListAccount, onDismiss: () -> Unit) {
    LocalOnlyStarListDialogContent(repo, account, onDismiss)
}

/** 仅测试可见的入口：本机弹窗走底部弹层（单独窗口），截图测试需要直接渲染内容 */
@Composable
internal fun LocalOnlyStarListDialogForTest(repo: Repo, account: StarListAccount, onDismiss: () -> Unit = {}) {
    LocalOnlyStarListDialogContent(repo, account, onDismiss)
}

@Composable
private fun LocalOnlyStarListDialogContent(repo: Repo, account: StarListAccount, onDismiss: () -> Unit) {
    val ctx = rememberCtx()
    val nav = LocalNav.current
    val store = remember { StarLists.store(ctx) }
    val scope = rememberCoroutineScope()
    val g = Gh.c
    var lists by remember { mutableStateOf<List<LocalStarList>?>(null) }
    var selected by remember { mutableStateOf<Set<String>>(emptySet()) }
    var starred by remember { mutableStateOf<Boolean?>(null) }
    var loading by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var creating by remember { mutableStateOf(false) }
    var createError by remember { mutableStateOf<String?>(null) }
    val original = lists?.filter { list -> list.repositories.any { it.id == repo.id } }?.map { it.id }?.toSet().orEmpty()

    fun load() {
        if (loading || saving) return
        loading = true
        error = null
        scope.launch {
            try {
                val local = withContext(Dispatchers.IO) { store.read(account) }
                lists = local
                selected = local.filter { list -> list.repositories.any { it.id == repo.id } }.map { it.id }.toSet()
                starred = GitHub.isStarred(repo.owner.login, repo.name)
                check(Session.generation == account.generation && account.login.equals(Session.login, true) && Session.token != null) {
                    tr("账号已切换，请重新打开列表")
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                error = failure.friendly()
            } finally {
                loading = false
            }
        }
    }

    LaunchedEffect(account, repo.id) { load() }

    if (creating) {
        ListEditor(null, saving, createError, onDismiss = { if (!saving) { creating = false; createError = null } }) { name, description ->
            if (!saving) {
                saving = true
                createError = null
                scope.launch {
                    try {
                        val updated = withContext(Dispatchers.IO) { store.create(account, name, description) }
                        lists = updated
                        // 新建后直接勾上：和 GitHub 列表新建后的行为一致
                        updated.lastOrNull()?.let { selected = selected + it.id }
                        creating = false
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (failure: Exception) {
                        createError = failure.friendly()
                    } finally {
                        saving = false
                    }
                }
            }
        }
        return
    }

    // 与 GitHub 列表选择器同一套底部弹层：说明写在标题下，列表行整行可点，操作放底部
    FilterSheet(
        title = tr("本机列表"),
        subtitle = repo.fullName.ifBlank { "${repo.owner.login}/${repo.name}" },
        closeDescription = tr("关闭"),
        onDismiss = { if (!saving) onDismiss() },
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        contentSpacing = 12.dp,
        footer = {
            if ((lists?.size ?: 0) < LocalStarListsStore.MAX_LISTS) GhButton(
                tr("新建列表"),
                icon = R.drawable.oc_plus,
                enabled = !saving && !loading,
            ) {
                createError = null
                creating = true
            }
            Spacer(Modifier.width(8.dp))
            GhButton(
                if (saving) tr("保存中…") else tr("保存"),
                primary = true,
                enabled = !saving && !loading && lists != null && selected != original &&
                    (starred == true || selected.all { it in original }),
            ) {
                saving = true
                error = null
                scope.launch {
                    try {
                        withContext(Dispatchers.IO) {
                            store.setRepositoryLists(account, ListedRepository.from(repo), selected, original)
                        }
                        onDismiss()
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (failure: Exception) {
                        error = failure.friendly()
                    } finally {
                        saving = false
                    }
                }
            }
            Spacer(Modifier.width(8.dp))
            GhButton(tr("管理"), enabled = !saving) {
                onDismiss()
                nav.push(Screen.StarLists(account.login, local = true))
            }
        },
    ) {
        if (starred == false) Text(
            tr("请先 Star 此仓库再添加；仍可移除已有的本机分类。"),
            fontSize = 12.sp, color = g.fgMuted,
        )
        Text(tr("仅保存在当前设备，不会同步到 GitHub。"), fontSize = 12.sp, color = g.fgMuted)
        error?.let { InlineError(it, Modifier.fillMaxWidth()) { load() } }
        if (loading) Loading(Modifier.fillMaxWidth().height(72.dp))
        if (lists?.isEmpty() == true) Text(
            tr("还没有本机列表，新建一个后即可加入。"),
            fontSize = 13.sp, color = g.fgMuted,
        )
        val localLists = lists.orEmpty()
        if (localLists.isNotEmpty()) Card {
            Column {
                localLists.forEachIndexed { index, list ->
                    if (index > 0) HDivider()
                    val checked = list.id in selected
                    val enabled = !saving && !loading && (starred == true || checked)
                    val delta = (if (checked && list.id !in original) 1 else 0) -
                        (if (!checked && list.id in original) 1 else 0)
                    val displayCount = (list.repositories.size + delta).coerceAtLeast(0)
                    ListPickRow(
                        name = list.name,
                        isPrivate = false,
                        count = displayCount,
                        checked = checked,
                        enabled = enabled,
                    ) { selected = if (checked) selected - list.id else selected + list.id }
                }
            }
        }
    }
}
