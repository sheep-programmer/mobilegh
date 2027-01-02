package com.mobilegh.ui.screens

import androidx.compose.foundation.border
import com.mobilegh.ui.components.ScrollbarLazyColumn
import com.mobilegh.ui.components.Oc
import androidx.annotation.DrawableRes
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mobilegh.R
import com.mobilegh.data.Achievement
import com.mobilegh.data.AchievementText
import com.mobilegh.data.GitHub
import com.mobilegh.data.ListedRepository
import com.mobilegh.data.LocalStarList
import com.mobilegh.data.LocalStarListsStore
import com.mobilegh.data.Repo
import com.mobilegh.data.Session
import com.mobilegh.data.StarListAccount
import com.mobilegh.data.StarListCache
import com.mobilegh.data.StarLists
import com.mobilegh.data.StarSnapshot
import com.mobilegh.data.Web
import com.mobilegh.data.GitHubStarList
import com.mobilegh.data.UserListRepository
import com.mobilegh.data.UserLists
import com.mobilegh.data.UserListsClient
import com.mobilegh.data.starMatches
import com.mobilegh.nav.LocalNav
import com.mobilegh.nav.Screen
import com.mobilegh.nav.friendly
import com.mobilegh.nav.rememberLoader
import com.mobilegh.ui.components.Card
import com.mobilegh.ui.components.MenuAction
import com.mobilegh.ui.components.MoreMenu
import com.mobilegh.ui.components.OcButton
import com.mobilegh.ui.components.boxedItems
import com.mobilegh.ui.components.Segmented
import com.mobilegh.ui.components.EmptyState
import com.mobilegh.ui.components.emptyItem
import com.mobilegh.ui.components.ErrorState
import com.mobilegh.ui.components.GhButton
import com.mobilegh.ui.components.SectionActionChip
import com.mobilegh.ui.components.GhDialog
import com.mobilegh.ui.components.GhField
import com.mobilegh.ui.components.HDivider
import com.mobilegh.ui.components.InlineError
import com.mobilegh.ui.components.Loading
import com.mobilegh.ui.components.LoadBox
import com.mobilegh.ui.components.NetImage
import com.mobilegh.ui.components.Page
import com.mobilegh.ui.components.Pill
import com.mobilegh.ui.components.RepoItem
import com.mobilegh.ui.components.SectionTitle
import com.mobilegh.nav.RepoKind
import com.mobilegh.ui.components.rememberCtx
import com.mobilegh.ui.components.toast
import com.mobilegh.ui.theme.Gh
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import com.mobilegh.i18n.tr
import com.mobilegh.i18n.trf
import com.mobilegh.ui.components.CompactSearchField
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.graphics.Brush
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.background

/**
 * 后台刷新发现成就有变化时，用新缓存更新页面（先显示的是缓存里的旧内容）。
 * 用 accept 直接换数据：不触发新的网络请求，也不出现加载状态。
 */
@Composable
fun SyncAchievements(login: String, loader: com.mobilegh.nav.Loader<List<Achievement>>) {
    val version = Web.achievementsVersion
    LaunchedEffect(version) {
        if (version > 0 && !loader.loading) Web.cachedAchievements(login)?.let { loader.accept(it) }
    }
}

@Composable
internal fun rememberAchievements(login: String): com.mobilegh.nav.Loader<List<Achievement>> {
    val loader = rememberLoader("ach-public:${login.lowercase(Locale.ROOT)}") { force ->
        Web.achievements(login, login.equals(Session.login, true), force)
    }
    SyncAchievements(login, loader)
    return loader
}

@Composable
internal fun AchievementsStrip(login: String, badges: List<Achievement>) {
    if (badges.isEmpty()) return
    val nav = LocalNav.current
    var picked by remember(login) { mutableStateOf<Achievement?>(null) }
    Column {
        SectionTitle(tr("成就")) {
            SectionActionChip(tr("查看全部")) { nav.push(Screen.Achievements(login)) }
        }
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            badges.forEach { badge ->
                AchievementBadge(badge, Modifier.clickable { picked = badge })
            }
        }
    }
    picked?.let { badge -> AchievementDetailDialog(badge, login) { picked = null } }
}

@Composable
internal fun AchievementBadge(badge: Achievement, modifier: Modifier = Modifier) {
    val tier = when (badge.tier) {
        "bronze" -> tr("铜级")
        "silver" -> tr("银级")
        "gold" -> tr("金级")
        "platinum" -> tr("白金级")
        "diamond" -> tr("钻石级")
        else -> ""
    }
    val achievementName = AchievementText.name(badge.slug, badge.name)
    Column(
        modifier.width(76.dp).semantics(mergeDescendants = true) {
            contentDescription = listOf(achievementName, tier, "x${badge.count}").filter(String::isNotEmpty).joinToString("，")
        }, horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.size(60.dp), contentAlignment = Alignment.BottomEnd) {
            NetImage(badge.imageUrl, Modifier.size(60.dp), contentScale = ContentScale.Fit, placeholder = false)
            if (badge.count > 1) Pill("x${badge.count}", Gh.c.accent)
        }
        Spacer(Modifier.height(4.dp))
        Text(achievementName, fontSize = 11.sp, lineHeight = 13.sp, color = Gh.c.fgMuted, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (tier.isNotEmpty()) Text(tier, fontSize = 11.sp, color = Gh.c.fgMuted)
    }
}

@Composable
fun AchievementsScreen(login: String) {
    val self = login.equals(Session.login, true)
    val badges = rememberAchievements(login)
    var picked by remember { mutableStateOf<Achievement?>(null) }
    Page(if (self) tr("我的成就") else tr("成就"), subtitle = trf("来自 {0} 的公开主页", login), actions = {
        OcButton(R.drawable.oc_sync, { badges.refresh() }, description = tr("刷新"))
    }) { pad ->
        LoadBox(badges, Modifier.padding(pad).fillMaxSize()) { data ->
            val listState = rememberLazyListState()
            ScrollbarLazyColumn(Modifier.fillMaxSize(), state = listState, contentPadding = PaddingValues(16.dp)) {
                if (data.isEmpty()) emptyItem(listState, tr("公开主页上还没有成就。隐藏的徽章不会显示在这里。"), R.drawable.oc_verified, tr("重新加载")) {
                    badges.refresh()
                }
                else item {
                    FlowRow(Modifier.fillMaxWidth().padding(top = 20.dp), horizontalArrangement = Arrangement.SpaceEvenly, verticalArrangement = Arrangement.spacedBy(24.dp), maxItemsInEachRow = 3) {
                        data.forEach { badge -> AchievementBadge(badge, Modifier.clickable { picked = badge }) }
                        picked?.let { badge -> AchievementDetailDialog(badge, login) { picked = null } }
                    }
                }
            }
        }
    }
}

/** All local detail/edit/picker states live inside the existing Screen.StarLists(login) route. */
@Composable
fun StarListsScreen(login: String, initialListId: String? = null, initialLocal: Boolean = false) {
    key(login.lowercase(Locale.ROOT), Session.generation) {
        var local by rememberSaveable(login, Session.generation) { mutableStateOf(initialLocal) }
        val self = Session.token != null && login.equals(Session.login, true)
        BackHandler(enabled = local) { local = false }
        if (local && self) StarListsContent(login, Session.generation) { local = false }
        else GitHubListsContent(login, Session.generation, initialListId, onLocal = if (self) ({ local = true }) else null)
    }
}

@Composable
private fun StarListsContent(login: String, generation: Int, onGitHub: () -> Unit) {
    val ctx = rememberCtx()
    val nav = LocalNav.current
    val scope = rememberCoroutineScope()
    val account = remember { StarListAccount(login, generation) }
    val store = remember { StarLists.store(ctx) }
    val self = Session.token != null && login.equals(Session.login, true)
    var lists by remember { mutableStateOf<List<LocalStarList>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    var selectedId by rememberSaveable(account) { mutableStateOf<String?>(null) }
    var editing by remember { mutableStateOf<LocalStarList?>(null) }
    var editorOpen by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<LocalStarList?>(null) }
    var pickerOpen by remember { mutableStateOf(false) }
    var query by rememberSaveable(account) { mutableStateOf("") }
    val selected = lists?.firstOrNull { it.id == selectedId }

    fun load() {
        scope.launch {
            try {
                lists = withContext(Dispatchers.IO) { store.read(account) }
                error = null
            } catch (cancelled: CancellationException) { throw cancelled } catch (failure: Exception) { error = failure.friendly() }
        }
    }

    fun change(onDone: () -> Unit = {}, action: () -> List<LocalStarList>) {
        if (saving) return
        saving = true
        error = null
        scope.launch {
            try {
                lists = withContext(Dispatchers.IO) { action() }
                onDone()
            } catch (cancelled: CancellationException) { throw cancelled } catch (failure: Exception) { error = failure.friendly() }
            finally { saving = false }
        }
    }

    LaunchedEffect(account, self) { if (self) load() }
    BackHandler(enabled = selectedId != null && !editorOpen && deleting == null && !pickerOpen) {
        selectedId = null
        query = ""
    }
    Page(selected?.name ?: tr("Star 列表"), subtitle = trf("{0} 的本机列表", login), onBack = if (selected != null) ({ selectedId = null; query = "" }) else null, actions = {
        if (selected != null) {
            OcButton(R.drawable.oc_plus, { pickerOpen = true }, enabled = !saving && selected.repositories.size < LocalStarListsStore.MAX_REPOSITORIES)
            MoreMenu(listOf(
                MenuAction(tr("编辑列表"), enabled = !saving) { editing = selected; editorOpen = true },
                MenuAction(tr("删除列表"), danger = true, enabled = !saving) { deleting = selected },
            ))
        } else OcButton(R.drawable.oc_star, { nav.push(Screen.Repos(RepoKind.Starred, login)) }, description = tr("Star 的仓库"))
    }) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            if (selectedId == null && self) Segmented(listOf("GitHub", tr("本机")), 1, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), enabled = !saving) { if (it == 0) onGitHub() }
            Column(Modifier.weight(1f)) {
                if (selected != null) Text(tr("各账号的列表分开保存在本机，不会同步到 GitHub。"), Modifier.padding(horizontal = 16.dp, vertical = 6.dp), fontSize = 12.sp, color = Gh.c.fgMuted)
                if (error != null && lists != null) Text(error!!, Modifier.padding(horizontal = 16.dp, vertical = 6.dp), color = Gh.c.danger, fontSize = 13.sp)
                when {
                    lists == null && error != null -> ErrorState(error!!, Modifier.weight(1f)) { load() }
                    lists == null -> Loading(Modifier.weight(1f).fillMaxWidth())
                    selected == null -> {
                        val all = lists!!
                        val canCreate = !saving && all.size < LocalStarListsStore.MAX_LISTS
                        if (all.isEmpty()) ListsEmptyHero(
                            R.drawable.oc_device_mobile, tr("还没有本机列表"), tr("各账号的列表分开保存在本机，不会同步到 GitHub。"),
                            Modifier.weight(1f).fillMaxWidth(), tr("新建本机列表"), R.drawable.oc_plus,
                        ) { editing = null; editorOpen = true }
                        else ScrollbarLazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(bottom = 16.dp)) {
                            item(key = "summary") {
                                ListsSummaryCard(
                                    R.drawable.oc_device_mobile, trf("{0} 个本机列表", all.size), trf("共 {0} 条仓库记录", all.sumOf { it.repositories.size }),
                                    tr("各账号的列表分开保存在本机，不会同步到 GitHub。") + "\n" +
                                        trf("最多可建 {0} 个列表，每个列表最多放 {1} 个仓库，合计不超过 {2} 条记录。", LocalStarListsStore.MAX_LISTS, LocalStarListsStore.MAX_REPOSITORIES, LocalStarListsStore.MAX_MEMBERSHIPS),
                                    Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                                    action = tr("新建本机列表"), actionIcon = R.drawable.oc_plus, actionEnabled = canCreate,
                                ) { editing = null; editorOpen = true }
                            }
                            boxedItems(all, key = { it.id }) { list ->
                                StarListCard(list.name, list.description, list.repositories.size, isPrivate = false) { selectedId = list.id; query = "" }
                            }
                        }
                    }
                    else -> {
                        if (selected.description.isNotEmpty()) Text(selected.description, Modifier.padding(horizontal = 16.dp, vertical = 6.dp), color = Gh.c.fgMuted, fontSize = 13.sp)
                        CompactSearchField(query, { query = it }, tr("搜索此列表"), modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
                        val filtered = selected.repositories.filter { it.fullName.contains(query.trim(), true) }
                        if (filtered.isEmpty()) {
                            if (selected.repositories.isEmpty()) EmptyState(tr("还没有仓库，可以从已 Star 的仓库里添加"), R.drawable.oc_star, Modifier.weight(1f).fillMaxWidth(), tr("添加仓库")) { pickerOpen = true }
                            else EmptyState(tr("没有匹配的仓库"), R.drawable.oc_search, Modifier.weight(1f).fillMaxWidth(), tr("清除搜索")) { query = "" }
                        }
                        else ScrollbarLazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(bottom = 16.dp)) {
                            boxedItems(filtered, key = { it.id }) { repo ->
                                Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f).clickable { nav.push(Screen.Repo(repo.owner, repo.name)) }.padding(vertical = 12.dp)) {
                                        Text(repo.fullName, fontWeight = FontWeight.SemiBold, color = Gh.c.fg, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                        if (repo.isPrivate) Text(tr("私有仓库"), fontSize = 11.sp, color = Gh.c.fgMuted)
                                    }
                                    SectionActionChip(tr("移除"), enabled = !saving) { change { store.removeRepository(account, selected.id, repo.id) } }
                                }
                            }
                        }
                        Text(tr("移出仓库或删除本机列表，都不会取消 GitHub 上的 Star。"), Modifier.padding(horizontal = 16.dp, vertical = 6.dp), fontSize = 12.sp, color = Gh.c.fgMuted)
                    }
                }
            }
        }
    }

    if (editorOpen) ListEditor(editing, saving, error, onDismiss = { if (!saving) { editorOpen = false; error = null } }) { name, description ->
        val id = editing?.id
        change(onDone = { editorOpen = false }) {
            if (id == null) store.create(account, name, description) else store.update(account, id, name, description)
        }
    }
    deleting?.let { list ->
        GhDialog(tr("删除本机列表？"), onDismiss = { if (!saving) { deleting = null; error = null } }, confirm = tr("删除"), danger = true, confirmEnabled = !saving, onConfirm = {
            change(onDone = { deleting = null; selectedId = null }) { store.delete(account, list.id) }
        }) {
            Column {
                Text(trf("「{0}」和本机保存的分类记录会一起删除。GitHub 上的 Star 会保留。", list.name))
                if (error != null) Text(error!!, color = Gh.c.danger)
            }
        }
    }
    if (pickerOpen && selected != null) StarredRepositoryPicker(account, selected, saving, error, onDismiss = { if (!saving) { pickerOpen = false; error = null } }) { repos ->
        pickerOpen = false
        val app = ctx.applicationContext
        StarPickerState.saveInBackground(account, { lists = it; error = null }, { error = it; app.toast(it) }) {
            store.addRepositories(account, selected.id, repos)
        }
    }
}

@Composable
internal fun ListEditor(list: LocalStarList?, saving: Boolean, error: String?, onDismiss: () -> Unit, onSave: (String, String) -> Unit) {
    var name by remember(list?.id) { mutableStateOf(list?.name.orEmpty()) }
    var description by remember(list?.id) { mutableStateOf(list?.description.orEmpty()) }
    val g = Gh.c
    GhDialog(
        if (list == null) tr("新建本机列表") else tr("编辑本机列表"),
        onDismiss = onDismiss,
        confirm = if (saving) tr("保存中…") else tr("保存"),
        confirmEnabled = !saving && name.isNotBlank(),
        onConfirm = { onSave(name, description) },
    ) {
        // 和 GitHub 列表编辑器保持同一套排版：名称、描述各自带字数，底部一句存储范围说明
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            GhField(
                name, { if (it.length <= LocalStarListsStore.MAX_NAME) name = it }, tr("名称"),
                enabled = !saving,
                trailing = { Text("${name.length}/${LocalStarListsStore.MAX_NAME}", fontSize = 12.sp, color = g.fgMuted) },
            )
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                GhField(
                    description, { if (it.length <= LocalStarListsStore.MAX_DESCRIPTION) description = it }, tr("描述（可选）"),
                    singleLine = false, minLines = 2, enabled = !saving,
                )
                Text(
                    "${description.length}/${LocalStarListsStore.MAX_DESCRIPTION}",
                    Modifier.fillMaxWidth(), textAlign = TextAlign.End, fontSize = 12.sp, color = g.fgMuted,
                )
            }
            Text(tr("只保存在本机，不会同步到 GitHub。"), color = g.fgMuted, fontSize = 12.sp)
            if (error != null) Text(error, color = g.danger, fontSize = 12.sp)
        }
    }
}

/** Uses the supported /user/starred endpoint; no browser session is needed, including PAT login. */
@Composable
private fun StarredRepositoryPicker(
    account: StarListAccount,
    list: LocalStarList,
    saving: Boolean,
    saveError: String?,
    onDismiss: () -> Unit,
    onAdd: (List<ListedRepository>) -> Unit,
) {
    StarredRepoSelectionDialog(account, list.repositories.map { it.id }.toSet(), LocalStarListsStore.MAX_REPOSITORIES - list.repositories.size, saving, saveError, onDismiss) { repos ->
        onAdd(repos.map(ListedRepository::from))
    }
}

@Composable
private fun StarredRepoSelectionDialog(
    account: StarListAccount,
    existing: Set<Long>,
    available: Int,
    saving: Boolean,
    saveError: String?,
    onDismiss: () -> Unit,
    pending: Set<Long> = emptySet(),
    onAdd: (List<Repo>) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var repos by remember { mutableStateOf<List<Repo>>(emptyList()) }
    var page by remember { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(false) }
    var end by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var query by remember { mutableStateOf("") }
    var selected by remember { mutableStateOf<Set<Long>>(emptySet()) }
    val maxPages = 100 // 3,000 candidates at the current API page size; never load all unboundedly.

    fun loadMore() {
        if (loading || end || saving) return
        loading = true
        error = null
        scope.launch {
            try {
                check(Session.generation == account.generation && account.login.equals(Session.login, true) && Session.token != null) { tr("账号已切换，请重新打开列表") }
                val next = page + 1
                val loaded = GitHub.starred(null, next, false)
                check(Session.generation == account.generation && account.login.equals(Session.login, true) && Session.token != null) { tr("账号已切换，请重新打开列表") }
                repos = (repos + loaded).distinctBy { it.id }
                page = next
                end = loaded.size < GitHub.STARRED_PER || page >= maxPages
            } catch (cancelled: CancellationException) { throw cancelled } catch (failure: Exception) { error = failure.friendly() }
            finally { loading = false }
        }
    }

    LaunchedEffect(account) { loadMore() }
    val filtered = repos.filter { repo ->
        repo.fullName.contains(query.trim(), true) || repo.name.contains(query.trim(), true) || repo.owner.login.contains(query.trim(), true)
    }
    GhDialog(tr("添加已 Star 的仓库"), onDismiss = onDismiss, confirm = if (saving) tr("保存中…") else trf("添加 ({0})", selected.size), confirmEnabled = !saving && selected.isNotEmpty(), onConfirm = {
        onAdd(repos.filter { it.id in selected })
    }) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            CompactSearchField(query, { query = it }, tr("搜索已加载的仓库"))
            Text(trf("已加载 {0} 个仓库，列表还可添加 {1} 个。", repos.size, available), color = Gh.c.fgMuted, fontSize = 12.sp)
            if (saveError != null) Text(saveError, color = Gh.c.danger, fontSize = 12.sp)
            if (error != null) Text(error!!, color = Gh.c.danger, fontSize = 12.sp)
            ScrollbarLazyColumn(Modifier.fillMaxWidth().heightIn(min = 80.dp, max = 300.dp)) {
                items(filtered, key = { it.id }) { repo ->
                    val already = repo.id in existing || repo.id in pending
                    val checked = already || repo.id in selected
                    val enabled = !saving && !already && (checked || selected.size < available)
                    fun toggle() { selected = if (repo.id in selected) selected - repo.id else selected + repo.id }
                    Row(Modifier.fillMaxWidth().clickable(enabled = enabled) { toggle() }.padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked, onCheckedChange = { toggle() }, enabled = enabled)
                        Column(Modifier.weight(1f)) {
                            Text(repo.fullName.ifBlank { "${repo.owner.login}/${repo.name}" }, color = Gh.c.fg, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            if (repo.id in pending) Text(tr("保存中…"), color = Gh.c.fgMuted, fontSize = 11.sp)
                            else if (already) Text(tr("已在列表中"), color = Gh.c.fgMuted, fontSize = 11.sp)
                            else if (repo.isPrivate) Text(tr("私有仓库"), color = Gh.c.fgMuted, fontSize = 11.sp)
                        }
                    }
                }
                if (filtered.isEmpty() && !loading) item { Text(if (repos.isEmpty() && error == null) tr("暂无已 Star 的仓库") else tr("已加载的仓库里没有匹配的结果"), color = Gh.c.fgMuted, fontSize = 12.sp, modifier = Modifier.padding(vertical = 12.dp)) }
            }
            if (loading) Loading(Modifier.fillMaxWidth().height(36.dp))
            else if (!end) GhButton(if (error == null) tr("加载更早 Star 的仓库") else tr("重试加载"), enabled = !saving) { loadMore() }
            else if (page >= maxPages) Text(trf("最多可加载 {0} 个仓库供你选择。", maxPages * GitHub.STARRED_PER), color = Gh.c.fgMuted, fontSize = 12.sp)
        }
    }
}

/** Owns each detail request so leaving a list also invalidates its results and retry state. */
internal class UserListDetailLoader<T>(
    private val scope: CoroutineScope,
    private val limit: Int,
    private val id: (T) -> String,
) {
    var items by mutableStateOf<List<T>>(emptyList())
        private set
    var total by mutableIntStateOf(0)
        private set
    var loaded by mutableStateOf(false)
        private set
    var loading by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var hasMore by mutableStateOf(false)
        private set
    var limited by mutableStateOf(false)
        private set
    private data class CachedDetail<T>(
        val items: List<T>,
        val total: Int,
        val cursor: String?,
        val hasMore: Boolean,
        val limited: Boolean,
    )

    private var cursor: String? = null
    private var source: (suspend (String?) -> com.mobilegh.data.UserListPage<T>)? = null
    private var job: Job? = null
    private var operation = 0
    private var replaceOnRetry = true
    private var cacheSnapshot: StarSnapshot<CachedDetail<T>>? = null
    private var revisionProvider: (() -> Long)? = null

    fun open(
        listId: String?,
        cacheKey: String? = null,
        generation: Int = 0,
        revisionProvider: (() -> Long)? = null,
        fetch: (suspend (String?) -> com.mobilegh.data.UserListPage<T>)? = null,
    ) {
        operation++
        job?.cancel()
        loading = false
        items = emptyList(); cursor = null; loaded = false; error = null; total = 0
        hasMore = listId != null; limited = false
        source = fetch
        this.revisionProvider = revisionProvider
        cacheSnapshot = if (listId != null && cacheKey != null) StarListCache.snapshot(cacheKey, generation) else null
        val snap = cacheSnapshot
        val cached = snap?.value
        if (listId != null && snap != null && cached != null) {
            items = cached.items
            total = cached.total
            cursor = cached.cursor
            hasMore = cached.hasMore
            limited = cached.limited
            loaded = true
            val rev = revisionProvider?.invoke() ?: 0L
            if (StarListCache.isStale(snap.loadedRevision, rev)) {
                refresh()
            }
            return
        }
        if (listId != null) refresh()
    }

    fun loadMore() { if (!loading && hasMore && !limited) request(false) }
    fun refresh() { request(true) }
    fun retry() { if (!loading) request(replaceOnRetry) }

    private fun request(replace: Boolean) {
        val fetch = source ?: return
        val version = ++operation
        job?.cancel()
        val after = if (replace) null else cursor
        loading = true
        error = null
        replaceOnRetry = replace
        job = scope.launch {
            try {
                val page = fetch(after)
                currentCoroutineContext().ensureActive()
                if (version != operation) return@launch
                val next = if (replace) page.items else items + page.items
                check(next.map(id).distinct().size == next.size && (page.nextCursor == null || page.nextCursor != after)) { tr("GitHub 返回了重复的仓库数据，请刷新列表") }
                check(next.size <= page.totalCount && (page.nextCursor != null || next.size == page.totalCount)) { tr("没能加载 GitHub 列表中的所有仓库，请刷新") }
                items = next.take(limit)
                total = page.totalCount
                cursor = page.nextCursor
                hasMore = cursor != null
                limited = next.size > limit || (hasMore && items.size >= limit)
                loaded = true
                cacheSnapshot?.let { snap ->
                    snap.value = CachedDetail(items, total, cursor, hasMore, limited)
                    snap.loadedAtMs = System.currentTimeMillis()
                    snap.loadedRevision = revisionProvider?.invoke() ?: 0L
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                if (version == operation) error = failure.friendly()
            } finally {
                if (version == operation) loading = false
            }
        }
    }
}

@Composable
private fun GitHubListsContent(login: String, generation: Int, initialListId: String?, onLocal: (() -> Unit)?) {
    val ctx = rememberCtx()
    val nav = LocalNav.current
    val scope = rememberCoroutineScope()
    val account = remember { StarListAccount(Session.login.orEmpty(), generation) }
    val self = login.equals(account.login, true)
    val revision by UserLists.changes.collectAsState()
    val catalogKey = "star-lists:${account.login.lowercase(Locale.ROOT)}:${login.lowercase(Locale.ROOT)}:$generation"
    val catalogSnapshot = StarListCache.snapshot<List<GitHubStarList>>(catalogKey, generation)
    var handledRevision by remember(account, login) {
        val fresh = catalogSnapshot.value != null && !StarListCache.isStale(catalogSnapshot.loadedRevision, UserLists.changes.value)
        mutableLongStateOf(if (fresh) catalogSnapshot.loadedRevision else -1L)
    }
    var lists by remember { mutableStateOf(catalogSnapshot.value) }
    var selectedId by rememberSaveable(account, login, initialListId) { mutableStateOf(initialListId) }
    val detail = remember(account, login) { UserListDetailLoader<UserListRepository>(scope, UserListsClient.MAX_DETAIL_ITEMS) { it.nodeId } }
    var pendingAdds by remember(account) { mutableStateOf(emptySet<Pair<String, Long>>()) }
    val repositories = detail.items
    val detailTotal = detail.total
    val detailLoaded = detail.loaded
    var listLoading by remember { mutableStateOf(false) }
    val loading = listLoading || detail.loading
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var editorOpen by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<GitHubStarList?>(null) }
    var deleting by remember { mutableStateOf<GitHubStarList?>(null) }
    var pickerOpen by remember { mutableStateOf(false) }
    var query by rememberSaveable(account, login) { mutableStateOf("") }
    // 列表条目的方向，默认倒序：true = 倒序（从尾部 before 往回翻），false = 正序（从头部 after 往后翻）
    var itemDesc by rememberSaveable(account, login) { mutableStateOf(true) }
    val selected = lists?.firstOrNull { it.id == selectedId }

    suspend fun reload() {
        val loaded = UserLists.lists(account, login)
        lists = loaded
        catalogSnapshot.value = loaded
        catalogSnapshot.loadedAtMs = System.currentTimeMillis()
        catalogSnapshot.loadedRevision = UserLists.changes.value
        if (selectedId != null && loaded.none { it.id == selectedId }) selectedId = null
    }
    fun load() {
        if (listLoading || saving) return
        listLoading = true
        scope.launch {
            try { reload(); error = null } catch (cancelled: CancellationException) { throw cancelled } catch (failure: Exception) { error = failure.friendly() }
            finally { listLoading = false }
        }
    }
    fun mutate(onDone: () -> Unit = {}, action: suspend () -> Unit) {
        if (saving || loading) return
        saving = true
        error = null
        scope.launch {
            try {
                action()
                onDone()
                // 本次 mutation 已在这里刷新，revision 观察者只处理其他页面的修改。
                handledRevision = UserLists.changes.value
                try { reload() } catch (cancelled: CancellationException) { throw cancelled } catch (failure: Exception) {
                    error = trf("已保存到 GitHub，但刷新失败：{0}", failure.friendly())
                }
                if (selected != null) detail.refresh()
            } catch (cancelled: CancellationException) { throw cancelled } catch (failure: Exception) { error = failure.friendly() }
            finally { saving = false }
        }
    }
    LaunchedEffect(selected?.id, itemDesc) {
        val list = selected
        if (list == null) detail.open(null)
        // 正序从头部 after 往后翻，倒序从尾部 before 往回翻：方向变了就重新请求，不在本地反转；同方向直接命中进程快照缓存
        else detail.open(
            list.id,
            cacheKey = "gh-list-detail:${list.id}:$itemDesc",
            generation = generation,
            revisionProvider = { UserLists.changes.value },
        ) { cursor -> UserLists.items(account, list, cursor, descending = itemDesc) }
    }
    LaunchedEffect(account, login, revision, pendingAdds.isEmpty()) {
        // 批量添加逐条确认，完成或部分失败后只刷新一次。
        if (pendingAdds.isNotEmpty()) return@LaunchedEffect
        while (saving || listLoading) kotlinx.coroutines.delay(30)
        if (handledRevision == revision) return@LaunchedEffect
        handledRevision = revision
        load()
        if (selected != null) detail.refresh()
    }
    BackHandler(enabled = selectedId != null && !editorOpen && !pickerOpen && deleting == null) {
        selectedId = null; query = ""
    }
    Page(selected?.name ?: tr("Star 列表"), subtitle = "@$login  GitHub${if (!self) tr("（只读）") else ""}", onBack = if (selected != null) ({ selectedId = null; query = "" }) else null, actions = {
        if (selected != null) {
            if (self) OcButton(R.drawable.oc_plus, { pickerOpen = true }, enabled = !saving && !loading, description = tr("添加仓库"))
            MoreMenu(buildList {
                add(MenuAction(tr("刷新"), enabled = !saving && !loading) { if (!saving && !loading) { load(); detail.refresh() } })
                if (self) {
                    add(MenuAction(tr("编辑列表"), enabled = !saving && !loading) { editing = selected; editorOpen = true })
                    add(MenuAction(tr("删除列表"), danger = true, enabled = !saving && !loading) { deleting = selected })
                }
            })
        } else MoreMenu(listOf(
            MenuAction(tr("刷新"), enabled = !saving && !loading) { if (!saving && !loading) load() },
        ))
    }) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            if (selected == null && onLocal != null) Segmented(listOf("GitHub", tr("本机")), 0, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), enabled = !saving && !loading) { if (it == 1) onLocal() }
            val visibleError = error ?: detail.error
            if (visibleError != null && lists != null) Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
                Text(visibleError, fontSize = 13.sp, color = Gh.c.danger)
                if (!saving && !loading) SectionActionChip(tr("重新加载")) {
                    if (error != null || selected == null) load() else detail.retry()
                }
            }
            if (lists == null) {
                if (error != null && !loading) ErrorState(error!!, Modifier.weight(1f).fillMaxWidth()) { load() }
                else Loading(Modifier.weight(1f).fillMaxWidth())
            } else if (selected == null) {
                // 列表目录：和首页卡片区共用同一份搜索/排序状态
                val browser = rememberSharedListBrowser("home-lists:$login")
                val all = lists!!
                val shownLists = browser.shown(all)
                val canCreate = self && !saving && !loading && all.size < UserListsClient.MAX_LISTS
                when {
                    all.isEmpty() -> if (self) ListsEmptyHero(
                        R.drawable.oc_checklist, tr("还没有 GitHub 列表"), tr("用列表整理已 Star 的仓库。列表会同步到 GitHub。"),
                        Modifier.weight(1f).fillMaxWidth(), tr("新建 GitHub 列表"), R.drawable.oc_plus,
                    ) { editing = null; editorOpen = true }
                    else ListsEmptyHero(
                        R.drawable.oc_checklist, trf("{0} 还没有公开的 GitHub 列表", login), "",
                        Modifier.weight(1f).fillMaxWidth(), tr("刷新"),
                    ) { load() }
                    else -> ScrollbarLazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(bottom = 16.dp)) {
                        item(key = "summary") {
                            val privateCount = all.count { it.isPrivate }
                            ListsSummaryCard(
                                R.drawable.oc_checklist, trf("{0} 个列表", all.size), trf("{0} 个公开，{1} 个私有", all.size - privateCount, privateCount),
                                if (self) tr("列表会同步到 GitHub。任何人都能查看公开列表。") else "",
                                Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                                action = if (self) tr("新建 GitHub 列表") else null, actionIcon = R.drawable.oc_plus, actionEnabled = canCreate,
                            ) { editing = null; editorOpen = true }
                        }
                        item(key = "controls") {
                            Column(Modifier.padding(bottom = 8.dp)) {
                                SearchBox(
                                    browser.input, browser.query, { browser.input = it }, { browser.apply() }, { browser.clear() },
                                    tr("搜索列表"), tr("名称或描述"),
                                    Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                                )
                                SortBar(
                                    LIST_SORTS, browser.sort, browser.descending,
                                    { browser.pick(it) }, { browser.descending = !browser.descending },
                                    enabled = !saving && !loading,
                                )
                            }
                        }
                        if (shownLists.isEmpty()) item(key = "no-match") {
                            ListsEmptyHero(R.drawable.oc_search, tr("没有匹配的列表"), "", Modifier.fillMaxWidth(), tr("清除搜索")) { browser.clear() }
                        } else boxedItems(shownLists, key = { it.id }) { list ->
                            StarListRow(list, enabled = !saving && !loading) { selectedId = list.id; query = "" }
                        }
                    }
                }
            } else {
                // 列表详情：和官方 FetchList 一样按 items 的原始顺序翻页，只提供正序 / 倒序
                var itemInput by rememberSaveable(selected.id) { mutableStateOf("") }
                var itemQuery by rememberSaveable(selected.id) { mutableStateOf("") }
                ListDetailHeader(
                    name = selected.name,
                    description = selected.description,
                    isPrivate = selected.isPrivate,
                    meta = trf("已加载 {0} / {1} 个仓库", repositories.size, detailTotal),
                    hint = if (self) tr("从列表移出仓库不会取消 Star。") else null,
                )
                SearchBox(
                    itemInput, itemQuery, { itemInput = it }, { itemQuery = itemInput.trim() },
                    { itemInput = ""; itemQuery = "" },
                    tr("搜索列表中的仓库"), tr("名称或描述"),
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                )
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(tr("GitHub 顺序"), Modifier.weight(1f), color = Gh.c.fgMuted, fontSize = 13.sp)
                    DirectionButton(itemDesc) { itemDesc = !itemDesc }
                }
                // 方向由服务端决定（正序 after 往后、倒序 before 往回），这里只做搜索过滤
                run {
                    val filtered = repositories.filter { starMatches(it.repo, itemQuery) }
                    if (filtered.isEmpty() && detailLoaded && !detail.hasMore && !loading) {
                        if (repositories.isNotEmpty()) EmptyState(tr("已加载的仓库里没有匹配的结果"), R.drawable.oc_search, Modifier.weight(1f).fillMaxWidth(), tr("清除搜索")) { itemInput = ""; itemQuery = "" }
                        else if (self) EmptyState(tr("还没有仓库，可以从已 Star 的仓库里添加"), R.drawable.oc_star, Modifier.weight(1f).fillMaxWidth(), tr("添加仓库")) { pickerOpen = true }
                        else EmptyState(tr("列表里还没有仓库"), R.drawable.oc_star, Modifier.weight(1f).fillMaxWidth())
                    } else if (filtered.isEmpty() && !detailLoaded) {
                        if (loading) Loading(Modifier.weight(1f).fillMaxWidth())
                        else Spacer(Modifier.weight(1f))
                    } else ScrollbarLazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(bottom = 12.dp)) {
                        boxedItems(filtered, key = { it.nodeId }) { item ->
                            RemovableRepoItem(
                                repo = item.repo,
                                enabled = !saving && !loading,
                                onRemove = if (self) ({
                                    mutate { UserLists.setRepositoryLists(account, item.repo.owner.login, item.repo.name, emptySet(), setOf(selected.id)) }
                                }) else null,
                            )
                        }
                        // 滚到底自动加载下一页，不放「加载更多」按钮
                        item(key = "list-footer") {
                            when {
                                loading -> Loading(Modifier.fillMaxWidth().height(40.dp))
                                detail.limited -> Text(trf("仅显示前 {0} 个仓库。", UserListsClient.MAX_DETAIL_ITEMS), Modifier.padding(16.dp), color = Gh.c.fgMuted, fontSize = 12.sp)
                                detail.hasMore -> LaunchedEffect(detail.loaded, detail.hasMore) {
                                    // 尾部一旦进入组合（即滑到底）就继续拉下一页
                                    if (detail.hasMore && !detail.loading && !saving) detail.loadMore()
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    if (editorOpen) GitHubListEditor(editing, saving, error, onDismiss = { if (!saving) { editorOpen = false; error = null } }) { name, description, privateList ->
        val target = editing
        mutate(onDone = { editorOpen = false }) {
            if (target == null) UserLists.create(account, name, description, privateList)
            else UserLists.update(account, target, name, description, privateList)
        }
    }
    deleting?.let { list ->
        GhDialog(tr("删除 GitHub 列表？"), onDismiss = { if (!saving) deleting = null }, confirm = tr("删除"), danger = true, confirmEnabled = !saving, onConfirm = {
            mutate(onDone = { deleting = null; selectedId = null }) { UserLists.delete(account, list) }
        }) {
            Column {
                Text(trf("「{0}」会从 GitHub 删除，仓库的 Star 会保留。", list.name))
                if (error != null) Text(error!!, color = Gh.c.danger, fontSize = 12.sp)
            }
        }
    }
    if (pickerOpen && selected != null) StarredRepoSelectionDialog(
        account, repositories.map { it.repo.id }.filter { it > 0 }.toSet(), UserListsClient.MAX_BATCH_ADD, saving, error,
        onDismiss = { pickerOpen = false; error = null },
        pending = pendingAdds.filter { it.first == selected.id }.map { it.second }.toSet(),
    ) { repos ->
        pickerOpen = false
        val batch = repos.map { selected.id to it.id }.toSet()
        if (batch.none { it in pendingAdds }) {
            pendingAdds += batch
            error = null
            val app = ctx.applicationContext
            StarPickerState.saveInBackground(account, onSuccess = {
                pendingAdds -= batch
                app.toast(trf("已添加到 {0}", "「" + selected.name + "」"))
            }, onError = {
                pendingAdds -= batch
                error = it
                app.toast(it)
            }) { UserLists.addRepositories(account, selected.id, repos) }
        }
    }
}

@Composable
fun GitHubListEditor(list: GitHubStarList?, saving: Boolean, error: String?, onDismiss: () -> Unit, onSave: (String, String, Boolean) -> Unit) {
    var name by remember(list?.id) { mutableStateOf(list?.name.orEmpty()) }
    var description by remember(list?.id) { mutableStateOf(list?.description.orEmpty()) }
    var privateList by remember(list?.id) { mutableStateOf(list?.isPrivate ?: false) }
    val g = Gh.c
    GhDialog(
        if (list == null) tr("新建列表") else tr("编辑列表"),
        onDismiss = onDismiss,
        confirm = if (saving) tr("保存中…") else tr("保存到 GitHub"),
        confirmEnabled = !saving && name.isNotBlank(),
        onConfirm = { onSave(name, description, privateList) },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            GhField(
                name, { if (it.length <= UserListsClient.MAX_NAME) name = it }, tr("名称"),
                enabled = !saving,
                trailing = { Text("${name.length}/${UserListsClient.MAX_NAME}", fontSize = 12.sp, color = g.fgMuted) },
            )
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                GhField(
                    description, { if (it.length <= UserListsClient.MAX_DESCRIPTION) description = it }, tr("描述（可选）"),
                    singleLine = false, minLines = 2, enabled = !saving,
                )
                Text(
                    "${description.length}/${UserListsClient.MAX_DESCRIPTION}",
                    Modifier.fillMaxWidth(), textAlign = TextAlign.End, fontSize = 12.sp, color = g.fgMuted,
                )
            }
            Text(tr("可见性"), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = g.fg)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                VisibilityOption(
                    R.drawable.oc_globe, tr("公开"), tr("所有人都可以看到"),
                    selected = !privateList, enabled = !saving, modifier = Modifier.weight(1f),
                ) { privateList = false }
                VisibilityOption(
                    R.drawable.oc_lock, tr("私有"), tr("仅自己可以看到"),
                    selected = privateList, enabled = !saving, modifier = Modifier.weight(1f),
                ) { privateList = true }
            }
            if (error != null) Text(error, color = g.danger, fontSize = 12.sp)
        }
    }
}

/** 可见性的一张选项卡：图标 + 标题 + 一句说明，选中时有强调色底和边框 */
@Composable
private fun VisibilityOption(
    @DrawableRes icon: Int,
    title: String,
    hint: String,
    selected: Boolean,
    enabled: Boolean,
    modifier: Modifier,
    onSelect: () -> Unit,
) {
    val g = Gh.c
    val shape = RoundedCornerShape(12.dp)
    Column(
        modifier
            .clip(shape)
            .background(if (selected) g.accentSubtle else g.canvas, shape)
            .border(1.dp, if (selected) g.accent else g.border, shape)
            .selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = onSelect)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Oc(icon, if (selected) g.accent else g.fgMuted, 16.dp)
            Spacer(Modifier.width(6.dp))
            Text(title, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = g.fg)
        }
        Text(hint, fontSize = 12.sp, lineHeight = 16.sp, color = g.fgMuted)
    }
}

@Composable
internal fun AchievementDetailDialog(badge: Achievement, login: String, onDismiss: () -> Unit) {
    val g = Gh.c
    val tier = when (badge.tier) {
        "bronze" -> tr("铜级")
        "silver" -> tr("银级")
        "gold" -> tr("金级")
        "platinum" -> tr("白金级")
        "diamond" -> tr("钻石级")
        else -> ""
    }
    val achievementName = AchievementText.name(badge.slug, badge.name)
    val detail = rememberLoader("ach-detail:${login.lowercase(Locale.ROOT)}:${badge.slug}") { Web.achievementDetail(login, badge.slug) }
    GhDialog(achievementName, onDismiss = onDismiss, confirm = tr("关闭"), onConfirm = onDismiss) {
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
            // 第一次打开这枚徽章时，金色辉光从中心闪一次；之后再打开不再播放
            val playGlow = remember { FirstOpenGlow.claim("${login.lowercase(Locale.ROOT)}/${badge.slug}") }
            val glow = remember { Animatable(0f) }
            LaunchedEffect(Unit) {
                if (playGlow) {
                    glow.animateTo(1f, tween(durationMillis = 450))
                    glow.animateTo(0f, tween(durationMillis = 450))
                }
            }
            Box(Modifier.size(120.dp), contentAlignment = Alignment.Center) {
                Box(
                    Modifier.size(120.dp).graphicsLayer { alpha = glow.value }
                        .background(Brush.radialGradient(listOf(Color(0xFFFFD33D), Color(0x00FFD33D))), CircleShape),
                )
                NetImage(badge.imageUrl, Modifier.size(96.dp), contentScale = ContentScale.Fit, placeholder = false)
            }
            if (tier.isNotEmpty()) Text(tier, fontSize = 14.sp, color = g.fg, fontWeight = FontWeight.SemiBold)
            if (badge.count > 1) Text(trf("倍数 x{0}", badge.count), fontSize = 13.sp, color = g.fgMuted)
            val data = detail.data
            when {
                data != null -> Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (data.description.isNotBlank()) Text(AchievementText.description(data.description), fontSize = 14.sp, color = g.fg)
                    if (data.history.isNotEmpty()) {
                        HDivider()
                        Text(tr("解锁历史"), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = g.fgMuted)
                        // 一条历史可能用「·」连着多个事件（如等级与首次解锁时间）：拆成独立的行，逐行排列
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            data.history.flatMap { AchievementText.historyLine(it).split(" · ") }
                                .map { it.trim() }.filter { it.isNotEmpty() }
                                .forEach { Text(it, fontSize = 13.sp, lineHeight = 18.sp, color = g.fg) }
                        }
                    }
                }
                detail.error != null -> InlineError(trf("说明加载失败：{0}", detail.error!!), Modifier.fillMaxWidth()) { detail.refresh() }
                else -> Loading(Modifier.fillMaxWidth().height(48.dp))
            }
        }
    }
}

/** 本次运行里已经播放过辉光的徽章：同一枚徽章只在第一次打开时闪一次，重启应用后重新计算 */
internal object FirstOpenGlow {
    private val played = HashSet<String>()
    @Synchronized fun claim(key: String): Boolean = played.add(key)
}
