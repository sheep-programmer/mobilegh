package com.mobilegh.ui.screens

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import com.mobilegh.ui.components.Oc
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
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
import com.mobilegh.ui.components.HDivider
import com.mobilegh.ui.components.InlineError
import com.mobilegh.ui.components.Loading
import com.mobilegh.ui.components.rememberCtx
import com.mobilegh.ui.components.toast
import com.mobilegh.ui.theme.Gh
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import com.mobilegh.i18n.tr
import com.mobilegh.i18n.trf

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
    val key = "star-lists:${active.lowercase(Locale.ROOT)}:${login.lowercase(Locale.ROOT)}:${account.generation}"
    val snapshot = StarListCache.snapshot<List<GitHubStarList>>(key, account.generation)
    val diskCache = remember { StarListCatalogCache(File(Api.cacheDir, "star-lists")) }
    val loader = retain(key) { e ->
        Loader(e.scope) { _ ->
            // 版本在请求前取：请求期间若列表有变化，存下的版本与之不符，下次进入会再刷新
            val revision = UserLists.changes.value
            UserLists.lists(account, login).also { lists ->
                snapshot.value = lists
                snapshot.loadedRevision = revision
                snapshot.loadedAtMs = System.currentTimeMillis()
                if (Session.generation == account.generation) diskCache.write(active, login, lists)
            }
        }.also { l ->
            if (snapshot.value == null) {
                // 冷启动：磁盘上的上次结果先显示，版本记为 -1，必定视为过期并刷新一次
                diskCache.read(active, login)?.let { cached ->
                    snapshot.value = cached
                    snapshot.loadedRevision = -1L
                }
            }
            val cached = snapshot.value
            if (cached != null) l.accept(cached) else l.load()
        }
    }
    val claimed = remember(key) { ProcessRefreshClaims.claim(key) }
    LaunchedEffect(loader) {
        if (StarListCache.takeEntryRefresh(snapshot, hasData = snapshot.value != null, claimed = claimed, revision = UserLists.changes.value)) loader.refreshSilently()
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

internal fun starListPickedAfterWrite(wanted: Set<String>, picked: Set<String>, confirmed: Set<String>): Set<String> =
    if (picked == wanted) confirmed else picked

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
    val norm = account.login.lowercase(Locale.ROOT)
    val key = "star-lists:$norm:$norm:${account.generation}"
    StarListCache.snapshot<List<GitHubStarList>>(key, account.generation).value = lists
}

internal fun canCreateListWithRepository(snapshot: RepositoryListMemberships?, mine: Boolean): Boolean =
    snapshot != null && (snapshot.starred || mine)

/** 写入结束后是否收起弹层：只有用户点过收起且这次写入成功才收起；失败时保留弹层和错误 */
internal fun pickerDismissesAfterWrite(closeRequested: Boolean, failed: Boolean): Boolean =
    closeRequested && !failed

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

/**
 * 多选弹窗，与官方客户端的列表选择面板一致：勾上就写，没有保存/取消按钮。
 *
 * 三个容易踩的点：
 * 1. 勾选状态一律在「行」里直接读，不在外面读成普通变量再传进去——否则行的重组取决于
 *    外层是否恰好把新值传下来，可能出现点了没反应、或第二次勾选把第一次的勾选覆盖掉。
 * 2. 归属（仓库已在哪些列表）由 `Repository.lists` 一个请求给出；它没回来之前不允许勾选，
 *    因为没有仓库节点 id 就写不了。
 * 3. 连点几下只保留最后一次结果：写入是串行的，写的时候界面先按最新选择显示；失败保留选择并允许重试，
 *    因为响应丢失不代表服务端没有提交，不能直接回滚到可能已过期的旧归属。
 */
@Composable
internal fun StarListsPickerDialog(repo: Repo, account: StarListAccount, onDismiss: () -> Unit, onLocal: () -> Unit) {
    val g = Gh.c
    val nav = LocalNav.current
    val scope = rememberCoroutineScope()
    val catalog = rememberStarListCatalog(account.login)
    val ctx = rememberCtx()
    var snapshot by remember { mutableStateOf<RepositoryListMemberships?>(null) }
    // 界面上的选择；null 表示还没读到归属
    var picked by remember { mutableStateOf<Set<String>?>(null) }
    // 最后一次服务端确认的完整归属；requested 单独记录用户上一次提交的选择。
    var applied by remember { mutableStateOf<Set<String>>(emptySet()) }
    var writing by remember { mutableStateOf(false) }
    // 写入中点了遮罩收起：等写完再关，不打断正在进行的写入
    var closeAfterWrite by remember { mutableStateOf(false) }
    var membershipError by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var creating by remember { mutableStateOf(false) }
    var mine by remember { mutableStateOf(false) }

    fun loadMembership() {
        if (writing || saving || snapshot != null) return
        membershipError = null
        scope.launch {
            try {
                val data = UserLists.memberships(account, repo.owner.login, repo.name)
                if (Session.generation != account.generation || !account.login.equals(Session.login, true)) return@launch
                snapshot = data
                applied = data.memberships
                picked = data.memberships
                error = null
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (failure: Exception) {
                membershipError = failure.friendly()
            }
        }
    }

    /** 串行写入用户增量；服务端同时出现的其它归属不纳入下一次删除范围。 */
    fun writePending() {
        if (snapshot == null || writing) return
        writing = true
        scope.launch {
            // requested 只含用户提交的选择；applied 保存服务端实际确认的完整归属。
            var requested = applied
            var failed = false
            try {
                while (true) {
                    val wanted = picked ?: break
                    if (wanted == requested) break
                    val before = applied
                    val confirmed = UserLists.setRepositoryLists(
                        account, repo.owner.login, repo.name,
                        selected = wanted, original = requested, allowUnstarred = mine,
                    )
                    requested = wanted
                    applied = confirmed
                    catalog.data?.let { current ->
                        val updated = applyStarListCountDelta(current, before, confirmed)
                        catalog.accept(updated)
                        updateStarListCatalogSnapshot(account, updated)
                    }
                    // 写入成功才提示；提示的是服务器确认后的变化，不是用户的点击
                    starListChangeMessage(before, confirmed, catalog.data.orEmpty())?.let { ctx.toast(it) }
                    picked = starListPickedAfterWrite(wanted, picked ?: wanted, confirmed)
                    if (picked == confirmed) {
                        error = null
                        break
                    }
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (failure: Exception) {
                failed = true
                error = failure.friendly()
            } finally {
                writing = false
                // 失败时不收起：错误显示在弹层里，用户可以重试，或之后再点遮罩收起
                val dismiss = pickerDismissesAfterWrite(closeAfterWrite, failed)
                closeAfterWrite = false
                if (dismiss) onDismiss()
            }
        }
    }

    /** 勾选 => 立刻写入；正在写的时候只更新界面，写完会用最新的选择再写一次。 */
    fun toggle(id: String) {
        if (snapshot == null) return
        val base = picked ?: applied
        picked = if (id in base) base - id else base + id
        error = null
        writePending()
    }

    LaunchedEffect(account, repo.id) { loadMembership() }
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
    val ordered = remember(lists, snapshot) { starListsForRepository(lists, snapshot?.memberships.orEmpty()) }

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
                        picked = (picked ?: applied) + list.id
                        writePending()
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

    // 底部弹层：点遮罩或下滑即可收起；勾选即生效，没有保存/取消按钮。写入中收起会等这次写入结束再关，避免写一半被取消
    val repoName = repo.fullName.ifBlank { "${repo.owner.login}/${repo.name}" }
    FilterSheet(
        title = tr("Star 列表"),
        subtitle = if (writing) "$repoName · ${tr("保存中…")}" else repoName,
        closeDescription = tr("关闭"),
        onDismiss = { if (saving || writing) closeAfterWrite = true else onDismiss() },
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        contentSpacing = 12.dp,
        footerArrangement = Arrangement.SpaceBetween,
        footer = {
            if (lists.size < UserListsClient.MAX_LISTS) GhButton(
                tr("新建列表"),
                icon = R.drawable.oc_plus,
                enabled = !saving && !writing && canCreateListWithRepository(snapshot, mine),
            ) {
                error = null
                creating = true
            } else {
                Spacer(Modifier.width(1.dp))
            }
            TextButton(
                onClick = {
                    onDismiss()
                    nav.push(Screen.StarLists(account.login))
                },
                enabled = !saving && !writing,
            ) { Text(tr("管理列表")) }
        },
    ) {
        if (snapshot?.starred == false) Text(
            if (mine) tr("这是你拥有的仓库，可以直接加入列表。") else tr("请先 Star 仓库再添加；仍可移除已有分类。"),
            fontSize = 12.sp, color = g.fgMuted,
        )
        error?.let {
            InlineError(it, Modifier.fillMaxWidth()) {
                if (!saving && !writing) {
                    error = null
                    writePending()
                }
            }
        }
        if (base != null && catalog.error != null) {
            InlineError(trf("列表刷新失败：{0}", catalog.error), Modifier.fillMaxWidth()) { catalog.refresh() }
        }

        when {
            base == null && catalog.error != null -> InlineError(trf("列表读取失败：{0}", catalog.error), Modifier.fillMaxWidth()) { catalog.refresh() }
            base == null -> Loading(Modifier.fillMaxWidth().height(72.dp))
            else -> {
                // 归属是后台读的，不占大块版面；用细进度条提示正在同步归属
                val failure = membershipError
                if (snapshot == null && failure == null) {
                    Column(Modifier.fillMaxWidth().animateContentSize(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        LinearProgressIndicator(
                            Modifier.fillMaxWidth().height(2.dp).clip(RoundedCornerShape(1.dp)),
                            color = g.accent,
                            trackColor = g.neutralMuted,
                        )
                        Text(tr("正在同步当前仓库归属…"), fontSize = 11.sp, color = g.fgMuted)
                    }
                } else if (snapshot == null && failure != null) {
                    InlineError(trf("列表归属读取失败：{0}", failure), Modifier.fillMaxWidth()) { loadMembership() }
                }
                if (ordered.isEmpty()) Text(
                    tr("还没有 GitHub 列表，新建一个后即可加入。"),
                    Modifier.padding(vertical = 8.dp), fontSize = 13.sp, color = g.fgMuted,
                )
                else Card(Modifier.animateContentSize()) {
                    Column {
                        ordered.forEachIndexed { index, list ->
                            if (index > 0) HDivider()
                            // 直接在行内读状态：勾选变化一定让这一行自己重组，不依赖外层是否传下新值
                            val chosen = picked ?: applied
                            val checked = list.id in chosen
                            val addable = snapshot?.starred != false || mine
                            // 未 Star 时只允许移除已有分类；移除后不能绕过数据层校验再次添加。
                            val enabled = snapshot != null && !saving && (addable || checked)
                            val pendingDelta = if (writing) {
                                (if (list.id in chosen && list.id !in applied) 1 else 0) -
                                    (if (list.id !in chosen && list.id in applied) 1 else 0)
                            } else 0
                            val displayCount = (list.count + pendingDelta).coerceAtLeast(0)
                            ListPickRow(
                                name = list.name,
                                isPrivate = list.isPrivate,
                                meta = trf("{0} 个仓库", displayCount),
                                checked = checked,
                                enabled = enabled,
                            ) { toggle(list.id) }
                        }
                    }
                }
            }
        }
        val localShape = RoundedCornerShape(8.dp)
        Row(
            Modifier.fillMaxWidth()
                .clip(localShape)
                .background(g.canvasSubtle, localShape)
                .border(1.dp, g.borderMuted, localShape)
                .clickable(enabled = !saving && !writing, onClick = onLocal)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Oc(R.drawable.oc_bookmark, g.fgMuted, 16.dp)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text(tr("改用本机列表"), fontSize = 13.sp, fontWeight = FontWeight.Medium, color = g.fg)
                Text(tr("仅保存在当前设备，不同步 GitHub"), fontSize = 11.sp, color = g.fgMuted)
            }
            Oc(R.drawable.oc_chevron_right, g.fgMuted, 14.dp)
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
            TextButton(
                onClick = { onDismiss(); nav.push(Screen.StarLists(account.login, local = true)) },
                enabled = !saving,
            ) { Text(tr("管理")) }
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
                        meta = trf("{0} 个仓库", displayCount),
                        checked = checked,
                        enabled = enabled,
                    ) { selected = if (checked) selected - list.id else selected + list.id }
                }
            }
        }
    }
}
