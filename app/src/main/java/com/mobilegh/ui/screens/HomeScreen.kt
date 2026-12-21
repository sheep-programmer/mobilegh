package com.mobilegh.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Badge
import androidx.compose.material3.IconButton
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mobilegh.R
import com.mobilegh.data.BuiltinShortcut
import com.mobilegh.data.Downloads
import com.mobilegh.data.FavoriteRepo
import com.mobilegh.data.GitHub
import com.mobilegh.data.GitHubStarList
import com.mobilegh.data.HomeLayout
import com.mobilegh.data.HomePrefs
import com.mobilegh.data.InvitationChanges
import com.mobilegh.data.Involvement
import com.mobilegh.data.IssueQuery
import com.mobilegh.data.ProjectOwnerKind
import com.mobilegh.data.Repo
import com.mobilegh.data.RepoWrite
import com.mobilegh.data.Session
import com.mobilegh.data.StarListAccount
import com.mobilegh.data.UserLists
import com.mobilegh.data.UserListsClient
import com.mobilegh.data.UserStatusApi
import com.mobilegh.data.canReadProjects
import com.mobilegh.data.canUseCodespaces
import com.mobilegh.i18n.tr
import com.mobilegh.i18n.trf
import com.mobilegh.nav.LocalNav
import com.mobilegh.nav.Screen
import com.mobilegh.nav.Tab
import com.mobilegh.nav.friendly
import com.mobilegh.nav.rememberBrowseLoader
import com.mobilegh.nav.rememberLoader
import com.mobilegh.nav.retain
import com.mobilegh.ui.Badges
import com.mobilegh.ui.components.*
import com.mobilegh.ui.theme.Dimens
import com.mobilegh.ui.theme.Gh
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
fun HomeScreen() {
    val nav = LocalNav.current
    val login = Session.login ?: return
    val me = rememberBrowseLoader("me", RepoWrite.SOCIAL, "user:$login") { GitHub.viewer(it) }
    val lists = rememberStarListCatalog(login)
    val listsRevision by UserLists.changes.collectAsState()
    val observedRevision = retain("home-collections-revision:$login") { mutableLongStateOf(listsRevision) }
    LaunchedEffect(listsRevision) {
        if (observedRevision.longValue != listsRevision) {
            observedRevision.longValue = listsRevision
            lists.refreshSilently()
        }
    }
    RefreshProfileOnChange(me)
    com.mobilegh.nav.OnRepoChanged(RepoWrite.ANY, RepoWrite.ANY, RepoWrite.SOCIAL) { me.refreshSilently() }
    com.mobilegh.nav.OnRepoChanged(RepoWrite.ANY, RepoWrite.ANY, RepoWrite.REPOS) { me.refreshSilently() }
    val userStatus = rememberBrowseLoader("home-status:$login", RepoWrite.SOCIAL, "status:$login") { UserStatusApi.getStatus(login, isViewer = true) }
    var showStatusSheet by remember { mutableStateOf(false) }
    var showProfilePopup by remember { mutableStateOf(false) }
    val (repoInvites, orgInvites) = rememberInvitations()
    val hiddenInvites by InvitationChanges.hidden.collectAsState()
    val homeGeneration = Session.generation
    val invitationCount = remember(repoInvites.data, orgInvites.data, hiddenInvites, homeGeneration) {
        val repositoryCount = repoInvites.data.orEmpty().count {
            !InvitationChanges.isHidden(hiddenInvites, homeGeneration, "r", it.id.toString())
        }
        val organizationCount = orgInvites.data.orEmpty().count {
            val orgLogin = it.organization.login
            orgLogin.isBlank() || !InvitationChanges.isHidden(hiddenInvites, homeGeneration, "o", orgLogin)
        }
        (repositoryCount + organizationCount).takeIf { it > 0 }
    }
    val pinned = rememberBrowseLoader("home-pinned:$login", RepoWrite.SOCIAL, "pinned:$login") { GitHub.pinned(login) }
    val state = rememberLazyListState()
    val layout = HomePrefs.layout()
    val workLayout = remember(layout.shortcuts, layout.searches) {
        HomeLayout(shortcuts = layout.shortcuts, searches = layout.searches)
    }
    // 首次进入或未同步过时，自动将 GitHub 官方置顶仓库同步至收藏夹
    LaunchedEffect(pinned.data, layout.pinnedSynced) {
        val pins = pinned.data
        if (pins != null && !layout.pinnedSynced) {
            if (pins.isNotEmpty() && layout.favorites.isEmpty()) {
                HomePrefs.syncWithPinned(pins, merge = true)
            } else {
                HomePrefs.markPinnedSynced()
            }
        }
    }
    com.mobilegh.nav.OnTabReselect(Tab.Home) { state.animateScrollToItem(0) }
    var creatingList by remember { mutableStateOf(false) }
    var showCreateSheet by remember { mutableStateOf(false) }
    var pickingIssueRepo by remember { mutableStateOf(false) }
    var creatingBusy by remember { mutableStateOf(false) }
    var creatingError by remember { mutableStateOf<String?>(null) }
    var syncingPinned by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val context = rememberCtx()
    val loaders = remember(me, userStatus, lists, pinned, repoInvites, orgInvites) {
        listOf(me, userStatus, lists, pinned, repoInvites, orgInvites)
    }

    fun syncPinned(addIfEmpty: Boolean) {
        if (syncingPinned) return
        syncingPinned = true
        scope.launch {
            val message = try {
                val pins = GitHub.pinned(login)
                if (Session.generation != homeGeneration) return@launch
                when {
                    pins.isNotEmpty() -> {
                        HomePrefs.syncWithPinned(pins, merge = true)
                        trf("已同步 {0} 个 GitHub 置顶仓库", pins.size)
                    }
                    addIfEmpty -> {
                        context.toast(tr("GitHub 暂无置顶仓库，去添加常用仓库"))
                        nav.push(Screen.AddFavorites)
                        return@launch
                    }
                    else -> tr("GitHub 暂无置顶仓库")
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                trf("同步失败：{0}", failure.friendly())
            } finally {
                syncingPinned = false
            }
            snackbar.showSnackbar(message)
        }
    }

    Page(
        title = tr("首页"),
        back = false,
        contentWindowInsets = WindowInsets(0),
        snackbar = snackbar,
        actions = {
            OcButton(R.drawable.oc_search, { nav.push(Screen.Search()) }, description = tr("搜索"))
            OcButton(R.drawable.oc_plus, { showCreateSheet = true }, description = tr("新建"))
            HomeDownloadsButton()
            HomeNotificationsButton { nav.push(Screen.Notifications) }
            IconButton(onClick = { showProfilePopup = true }, modifier = Modifier.testTag("home_avatar_btn")) {
                Avatar(me.data?.avatarUrl?.ifBlank { null } ?: Session.avatar, size = 28.dp, contentDescription = tr("我的"))
            }
        },
    ) { pad ->
        RefreshBox(
            isRefreshing = loaders.any { it.refreshing },
            onRefresh = { loaders.forEach { it.refresh(fromPull = true) } },
            modifier = Modifier.padding(pad).fillMaxSize(),
            error = me.error,
        ) {
            ScrollbarLazyColumn(
                modifier = Modifier.fillMaxSize(),
                state = state,
                contentPadding = PaddingValues(bottom = 32.dp),
            ) {
                item(key = "invitations", contentType = "invitations") {
                    AnimatedContent(
                        targetState = invitationCount,
                        contentKey = { it != null },
                        label = "home-invitations",
                    ) { count ->
                        if (count != null) HomeInviteBanner(count) { nav.push(Screen.Invitations) }
                    }
                }
                item(key = "work", contentType = "work") {
                    HomeSectionHeader(tr("我的工作")) {
                        SectionActionChip(tr("仓库订阅")) { nav.push(Screen.WatchedRepositories) }
                        SectionActionChip(tr("编辑"), tooltip = tr("自定义快捷入口")) {
                            nav.push(Screen.HomeCustomize)
                        }
                    }
                    HomeWorkGrid(login, workLayout, invitationCount)
                }
                item(key = "favorites-header", contentType = "favorites-header") {
                    HomeSectionHeader(tr("收藏夹")) {
                        SectionActionChip(tr("同步"), tooltip = tr("同步 GitHub 置顶仓库"), enabled = !syncingPinned) {
                            syncPinned(addIfEmpty = false)
                        }
                        SectionActionChip(tr("添加"), tooltip = tr("添加收藏")) { nav.push(Screen.AddFavorites) }
                        if (layout.favorites.isNotEmpty()) {
                            SectionActionChip(tr("整理"), tooltip = tr("整理收藏")) { nav.push(Screen.FavoritesOrganize) }
                        }
                        if (layout.favorites.size > HOME_FAVORITES_MAX) {
                            SectionActionChip(tr("全部"), tooltip = trf("查看全部 {0} 个收藏", layout.favorites.size)) {
                                nav.push(Screen.Favorites)
                            }
                        }
                    }
                }
                item(key = "favorites", contentType = "favorites") {
                    if (layout.favorites.isEmpty()) {
                        EmptyHomeFavorites(
                            syncing = syncingPinned,
                            onSync = { syncPinned(addIfEmpty = true) },
                            onAdd = { nav.push(Screen.AddFavorites) },
                        )
                    } else {
                        Column(Modifier.fillMaxWidth().padding(horizontal = Dimens.pagePadding).homeCard()) {
                            val favorites = layout.favorites
                            repeat(minOf(favorites.size, HOME_FAVORITES_MAX)) { index ->
                                val repo = favorites[index]
                                key(repo.fullName) {
                                    if (index > 0) HDivider(Modifier.padding(start = 48.dp))
                                    RepoPrefetch.Readme(repo.owner, repo.name)
                                    HomeFavoriteRow(
                                        repo = repo,
                                        canUp = index > 0,
                                        canDown = index < favorites.lastIndex,
                                        onOpen = { nav.push(Screen.Repo(repo.owner, repo.name)) },
                                        onMove = { delta -> HomePrefs.moveFavorite(index, delta) },
                                        onRemove = { removeFavoriteWithUndo(scope, snackbar, index, repo) },
                                    )
                                }
                            }
                        }
                    }
                }

                item(key = "star-lists", contentType = "star-lists") {
                    HomeStarListsSection(
                        catalog = lists.data?.takeUnless { it.isEmpty() && lists.loading },
                        error = lists.error,
                        onList = { nav.push(Screen.StarLists(login, it.id)) },
                        onAll = { nav.push(Screen.StarLists(login)) },
                        onCreate = { creatingList = true },
                        onRetry = { lists.load(true) },
                    )
                }
            }
        }
    }

    if (showProfilePopup) {
        HomeProfileDialog(
            login = login,
            user = me.data,
            avatar = Session.avatar,
            status = userStatus.data,
            onSetStatus = { showStatusSheet = true },
            onViewProfile = { nav.push(Screen.Me) },
            onDismiss = { showProfilePopup = false },
        )
    }

    if (creatingList) GitHubListEditor(null, creatingBusy, creatingError, onDismiss = {
        if (!creatingBusy) { creatingList = false; creatingError = null }
    }) { name, description, privateList ->
        creatingBusy = true
        creatingError = null
        scope.launch {
            try {
                UserLists.create(StarListAccount(login, Session.generation), name, description, privateList)
                creatingList = false
            } catch (cancelled: CancellationException) { throw cancelled } catch (failure: Exception) { creatingError = failure.friendly() }
            finally { creatingBusy = false }
        }
    }

    if (showStatusSheet) {
        UserStatusBottomSheet(
            current = userStatus.data,
            onDismiss = { showStatusSheet = false },
            onSaved = { userStatus.refresh(); me.refresh() },
        )
    }

    if (showCreateSheet) {
        HomeCreateSheet(
            canCreateList = lists.data.orEmpty().size < UserListsClient.MAX_LISTS,
            onDismiss = { showCreateSheet = false },
            onNewIssue = { showCreateSheet = false; pickingIssueRepo = true },
            onCreateRepo = { showCreateSheet = false; nav.push(Screen.CreateRepo) },
            onCreateOrg = { showCreateSheet = false; nav.push(Screen.CreateOrg) },
            onImportRepo = { showCreateSheet = false; nav.push(Screen.ImportRepo) },
            onCreateGist = { showCreateSheet = false; nav.push(Screen.GistEditor(null)) },
            onCreateList = { showCreateSheet = false; creatingList = true },
            onNewShortcut = { showCreateSheet = false; nav.push(Screen.NewShortcut) },
        )
    }

    if (pickingIssueRepo) {
        HomeNewIssueRepoPicker(
            favorites = layout.favorites,
            onDismiss = { pickingIssueRepo = false },
            onPick = { owner, name ->
                pickingIssueRepo = false
                nav.push(Screen.NewIssue(owner, name))
            },
        )
    }
}

@Composable
internal fun HomeWorkGrid(login: String, layout: HomeLayout, invitationCount: Int?) {
    val nav = LocalNav.current
    val builtins = homeShortcuts(
        onActivity = { nav.push(Screen.Feed) },
        onIssues = { nav.push(Screen.MyIssues(false)) },
        onPulls = { nav.push(Screen.MyIssues(true)) },
        onRepos = { nav.select(Tab.Repos) },
        onOrgs = { nav.push(Screen.Orgs) },
        onStars = { nav.select(Tab.Star) },
        onLists = { nav.push(Screen.StarLists(login)) },
        onGists = { nav.push(Screen.Gists(null)) },
        onRecent = { nav.push(Screen.RecentRepositories) },
        onFavorites = { nav.push(Screen.Favorites) },
        onSaved = { nav.push(Screen.Saved) },
        onProjects = { nav.push(Screen.Projects(ProjectOwnerKind.User, login)) },
        onCodespaces = { nav.push(Screen.Codespaces()) },
        onMarketplace = { nav.push(Screen.Marketplace()) },
        onDrafts = { nav.push(Screen.Drafts) },
        onSettings = { nav.push(Screen.Settings) },
        onInvitations = { nav.push(Screen.Invitations) },
        invitationsCount = invitationCount,
    )
    val shortcuts = arrangedShortcuts(layout, builtins) { nav.push(savedSearchScreen(it.query)) }
    val displayed = shortcuts.filterNot { shortcut ->
        ((shortcut.id == BuiltinShortcut.Favorites.id || shortcut.id == BuiltinShortcut.Lists.id) &&
            layout.shortcuts?.any { it.id == shortcut.id && it.visible } != true) ||
            (shortcut.id == BuiltinShortcut.Projects.id && !canReadProjects(Session.grantedScopes)) ||
            (shortcut.id == BuiltinShortcut.Codespaces.id && !canUseCodespaces(Session.grantedScopes))
    }
    if (displayed.isEmpty()) {
        Text(
            tr("所有快捷入口都已隐藏，点「编辑」可重新显示"),
            Modifier.fillMaxWidth().padding(horizontal = Dimens.pagePadding).homeCard().padding(Dimens.cardPadding),
            fontSize = 13.sp, lineHeight = 18.sp, color = Gh.c.fgMuted,
        )
    } else {
        HomeShortcuts(displayed)
    }
}

@Composable
private fun EmptyHomeFavorites(syncing: Boolean, onSync: () -> Unit, onAdd: () -> Unit) {
    val colors = Gh.c
    Column(
        Modifier.fillMaxWidth().padding(horizontal = Dimens.pagePadding).homeCard().padding(Dimens.cardPadding),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Oc(R.drawable.oc_bookmark, colors.fgMuted, 20.dp)
            Text(
                tr("将仓库加入收藏夹以便随时快速访问，而无需搜索"),
                fontSize = 13.sp, lineHeight = 18.sp, color = colors.fgMuted,
            )
        }
        ButtonRowAdaptive {
            GhButton(tr("同步 GitHub 置顶"), icon = R.drawable.oc_sync, primary = true, enabled = !syncing, onClick = onSync)
            GhButton(tr("添加收藏"), icon = R.drawable.oc_plus, onClick = onAdd)
        }
    }
}

@Composable
internal fun HomeStarListsSection(
    catalog: List<GitHubStarList>?,
    error: String?,
    onList: (GitHubStarList) -> Unit,
    onAll: () -> Unit,
    onCreate: () -> Unit,
    onRetry: () -> Unit,
) {
    HomeSectionHeader(tr("Star 列表")) {
        if (catalog != null && catalog.isEmpty() && error == null) {
            SectionActionChip(tr("创建"), tooltip = tr("新建 Star 列表"), onClick = onCreate)
        } else {
            SectionActionChip(tr("全部"), tooltip = tr("全部 Star 列表"), onClick = onAll)
        }
    }
    HomeLists(
        shown = remember(catalog) { catalog?.take(8) },
        total = catalog?.size ?: 0,
        error = error,
        onList = onList,
        onAll = onAll,
        onCreate = onCreate,
        onRetry = onRetry,
    )
}

@Composable
private fun HomeCreateSheet(
    canCreateList: Boolean,
    onDismiss: () -> Unit,
    onNewIssue: () -> Unit,
    onCreateRepo: () -> Unit,
    onCreateOrg: () -> Unit,
    onImportRepo: () -> Unit,
    onCreateGist: () -> Unit,
    onCreateList: () -> Unit,
    onNewShortcut: () -> Unit,
) {
    FilterSheet(
        title = tr("新建"),
        subtitle = tr("选择要创建的内容"),
        closeDescription = tr("关闭"),
        onDismiss = onDismiss,
        contentPadding = PaddingValues(horizontal = Dimens.pagePadding, vertical = Dimens.cardPadding),
        contentSpacing = 0.dp,
        footer = {},
    ) {
        Column(Modifier.fillMaxWidth().homeCard()) {
            CreateActionRow(R.drawable.oc_issue_opened, tr("新建 Issue"), tr("选择仓库并提交新的 Issue"), onClick = onNewIssue)
            HDivider(Modifier.padding(start = 52.dp))
            CreateActionRow(R.drawable.oc_repo, tr("新建仓库"), tr("创建一个新的个人或组织仓库"), onClick = onCreateRepo)
            HDivider(Modifier.padding(start = 52.dp))
            CreateActionRow(R.drawable.oc_organization, tr("新建组织"), tr("创建一个新的 GitHub 团队或组织"), onClick = onCreateOrg)
            HDivider(Modifier.padding(start = 52.dp))
            CreateActionRow(R.drawable.oc_repo_push, tr("导入仓库"), tr("从其他 Git 地址导入已有代码仓库"), onClick = onImportRepo)
            HDivider(Modifier.padding(start = 52.dp))
            CreateActionRow(R.drawable.oc_code, tr("新建 Gist"), tr("创建公开或私密代码片段"), onClick = onCreateGist)
            if (canCreateList) {
                HDivider(Modifier.padding(start = 52.dp))
                CreateActionRow(R.drawable.oc_checklist, tr("新建 Star 列表"), tr("创建用于归类收藏仓库的列表"), onClick = onCreateList)
            }
            HDivider(Modifier.padding(start = 52.dp))
            CreateActionRow(R.drawable.oc_plus, tr("添加首页快捷方式"), tr("将常用仓库或页面固定到首页"), onClick = onNewShortcut)
        }
    }
}

@Composable
private fun CreateActionRow(
    icon: Int,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
) {
    val g = Gh.c
    Row(
        Modifier.fillMaxWidth().homeClickable(onClick = onClick).padding(Dimens.cardPadding),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        IconBadge(icon, g.accent, g.accentSubtle, 28)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold, color = g.fg)
            Text(subtitle, fontSize = 12.sp, lineHeight = 16.sp, color = g.fgMuted)
        }
        Oc(R.drawable.oc_chevron_right, g.fgMuted, 16.dp)
    }
}

@Composable
private fun HomeNewIssueRepoPicker(
    favorites: List<FavoriteRepo>,
    onDismiss: () -> Unit,
    onPick: (owner: String, name: String) -> Unit,
) {
    val g = Gh.c
    var query by remember { mutableStateOf("") }
    val mine = rememberLoader("home-new-issue-repos") {
        GitHub.myRepos("owner,collaborator,organization_member", "pushed", "all", 1, it)
    }
    val trimmed = query.trim()
    var remoteResults by remember(trimmed) { mutableStateOf<List<Repo>>(emptyList()) }
    var searching by remember(trimmed) { mutableStateOf(trimmed.length >= 2) }
    LaunchedEffect(trimmed) {
        if (trimmed.length < 2) return@LaunchedEffect
        kotlinx.coroutines.delay(300)
        try {
            remoteResults = GitHub.searchRepos(trimmed, null, 1, false).items
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            remoteResults = emptyList()
        } finally {
            searching = false
        }
    }
    val localCandidates = remember(favorites, mine.data) {
        val seen = HashSet<String>()
        buildList {
            favorites.forEach { fav ->
                if (seen.add(fav.fullName.lowercase())) add(fav.owner to fav.name)
            }
            mine.data.orEmpty().forEach { repo ->
                val fn = "${repo.owner.login}/${repo.name}"
                if (seen.add(fn.lowercase())) add(repo.owner.login to repo.name)
            }
        }
    }
    val shown = remember(localCandidates, remoteResults, trimmed) {
        if (trimmed.isEmpty()) localCandidates
        else {
            val seen = HashSet<String>()
            buildList {
                localCandidates.filter { (o, n) -> "$o/$n".contains(trimmed, ignoreCase = true) }
                    .forEach { (o, n) -> if (seen.add("$o/$n".lowercase())) add(o to n) }
                remoteResults.forEach { repo ->
                    val pair = repo.owner.login to repo.name
                    if (seen.add("${pair.first}/${pair.second}".lowercase())) add(pair)
                }
            }
        }
    }
    FilterSheet(
        title = tr("新建 Issue"),
        subtitle = tr("选择要提交 Issue 的仓库"),
        closeDescription = tr("关闭"),
        onDismiss = onDismiss,
        contentPadding = PaddingValues(horizontal = Dimens.pagePadding, vertical = Dimens.cardPadding),
        contentSpacing = 12.dp,
        footer = {},
    ) {
        GhField(query, { query = it }, tr("搜索仓库 (owner/name)"), singleLine = true)
        when {
            (mine.loading && localCandidates.isEmpty()) || searching && shown.isEmpty() ->
                Loading(Modifier.fillMaxWidth().height(72.dp))
            shown.isEmpty() ->
                Text(tr("没有匹配的仓库，试试输入完整仓库名"), fontSize = 13.sp, color = g.fgMuted, modifier = Modifier.padding(vertical = 8.dp))
            else -> {
                ScrollbarLazyColumn(
                    modifier = Modifier.fillMaxWidth().heightIn(max = 340.dp).homeCard(),
                    state = key(trimmed) { rememberLazyListState() },
                ) {
                    itemsIndexed(shown, contentType = { _, _ -> "repo" }, key = { _, repo -> "${repo.first}/${repo.second}" }) { index, (owner, name) ->
                        if (index > 0) HDivider(Modifier.padding(start = 40.dp))
                        Row(
                            Modifier.fillMaxWidth()
                                .homeClickable { onPick(owner, name) }
                                .heightIn(min = 48.dp).padding(Dimens.cardPadding),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Oc(R.drawable.oc_repo, g.fgMuted, 16.dp)
                            Text("$owner / $name", Modifier.weight(1f), fontSize = 14.sp, lineHeight = 20.sp, color = g.fg)
                            Oc(R.drawable.oc_chevron_right, g.fgMuted, 14.dp)
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun HomeDownloadsButton() {
    HomeCountButton(R.drawable.oc_download, tr("下载记录"), Downloads.activeCount, Gh.c.danger, Downloads::openHistory)
}

@Composable
private fun HomeNotificationsButton(onClick: () -> Unit) {
    val unread by Badges.unreadFlow.collectAsState()
    HomeCountButton(R.drawable.oc_bell, tr("通知"), unread, Gh.c.accent, onClick)
}

@Composable
private fun HomeCountButton(icon: Int, label: String, count: Int, badgeColor: Color, onClick: () -> Unit) {
    GhTooltip(label) {
        Box {
            IconButton(
                onClick = onClick,
                modifier = Modifier.semantics { if (count > 0) stateDescription = count.toString() },
            ) {
                Oc(icon, Gh.c.fg, 20.dp, contentDescription = label)
            }
            if (count > 0) {
                Badge(
                    modifier = Modifier.align(Alignment.TopEnd).clearAndSetSemantics {},
                    containerColor = badgeColor,
                    contentColor = Gh.c.canvas,
                ) {
                    Text(if (count > 99) "99+" else count.toString(), fontSize = 10.sp, lineHeight = 12.sp, maxLines = 1)
                }
            }
        }
    }
}

/** 我的 Issues / PR（官方网页的 github.com/issues 页面） */
@Composable
fun MyIssuesScreen(pulls: Boolean, preset: IssueQuery? = null) {
    val start = (preset ?: IssueQuery()).copy(pulls = pulls, repo = null)
    val query = rememberIssueQuery(if (start.involves == null) start.copy(involves = Involvement.Created) else start)
    var saving by remember { mutableStateOf(false) }
    val q = query.value
    Page(
        if (pulls) tr("我的 Pull Requests") else tr("我的 Issues"),
        actions = {
            MoreMenu(buildList {
                add(MenuAction(tr("保存到首页…")) { saving = true })
                if (q.hasFilters) add(MenuAction(tr("清除筛选")) { query.value = q.cleared() })
            })
        },
    ) { pad ->
        Column(Modifier.padding(pad)) {
            IssueFilterBar(q, { query.value = it.normalized() }, segments = true)
            IssueResults(q, { query.value = it.normalized() }, null, null)
        }
    }
    if (saving) SaveSearchDialog(q, "${q.involves?.label ?: ""}${if (pulls) " Pull Requests" else " Issues"}".trim()) { saving = false }
}

/** 首页收藏夹最多直接显示的个数 */
internal const val HOME_FAVORITES_MAX = 8
