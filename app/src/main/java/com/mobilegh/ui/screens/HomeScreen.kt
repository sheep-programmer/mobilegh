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
import com.mobilegh.ui.aboveNavigation
import com.mobilegh.R
import com.mobilegh.data.BuiltinShortcut
import com.mobilegh.data.CloudFavoritesSupport
import com.mobilegh.data.Downloads
import com.mobilegh.data.FavoriteRepo
import com.mobilegh.data.GitHub
import com.mobilegh.data.GitHubStarList
import com.mobilegh.data.HomeLayout
import com.mobilegh.data.HomePrefs
import com.mobilegh.data.InvitationChanges
import com.mobilegh.data.Involvement
import com.mobilegh.data.IssueQuery
import com.mobilegh.data.OfficialFavorites
import com.mobilegh.data.ProjectOwnerKind
import com.mobilegh.data.Repo
import com.mobilegh.data.RepoWrite
import com.mobilegh.data.Session
import com.mobilegh.data.StarListAccount
import com.mobilegh.data.UserLists
import com.mobilegh.data.UserListsClient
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
    var showStatusSheet by remember { mutableStateOf(false) }
    var showProfilePopup by remember { mutableStateOf(false) }
    val userStatus = rememberViewerStatus(login, deferred = true)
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
    val showcase = rememberBrowseLoader("home-showcase:$login", MY_SHOWCASE, "showcase:$login") { GitHub.profileShowcase(login, force = it) }
    val editPins = rememberEditPins(showcase)
    val cloudFavs by OfficialFavorites.state.collectAsState()
    LaunchedEffect(login, homeGeneration) {
        HomePrefs.warmFavoritesAsync()
    }
    val state = rememberLazyListState()
    val layout = HomePrefs.layout()
    val workLayout = remember(layout.shortcuts, layout.searches) {
        HomeLayout(shortcuts = layout.shortcuts, searches = layout.searches)
    }
    com.mobilegh.nav.OnTabReselect(Tab.Home) { state.fastScrollToTop() }
    var creatingList by remember { mutableStateOf(false) }
    var showCreateSheet by remember { mutableStateOf(false) }
    var pickingIssueRepo by remember { mutableStateOf(false) }
    var creatingBusy by remember { mutableStateOf(false) }
    var creatingError by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val context = rememberCtx()

    Page(
        title = tr("首页"),
        back = false,
        snackbar = snackbar,
        actions = {
            OcButton(R.drawable.oc_search, { nav.push(Screen.Search()) }, description = tr("搜索"))
            OcButton(R.drawable.oc_plus, { showCreateSheet = true }, description = tr("新建"))
            HomeDownloadsButton()
            HomeNotificationsButton { nav.push(Screen.Notifications) }
            IconButton(onClick = { userStatus.startIfNeeded(); showProfilePopup = true }, modifier = Modifier.testTag("home_avatar_btn")) {
                Avatar(me.data?.avatarUrl?.ifBlank { null } ?: Session.avatar, size = 28.dp, contentDescription = tr("我的"))
            }
        },
    ) { pad ->
        RefreshBox(
            // 首屏的账号和邀请就绪后即可再次下拉。其余卡片和云端配置各自更新。
            isRefreshing = me.refreshing || repoInvites.refreshing || orgInvites.refreshing,
            onRefresh = {
                me.refresh(fromPull = true)
                repoInvites.refresh(fromPull = true)
                orgInvites.refresh(fromPull = true)
                showcase.refreshIfIdle()
                lists.refreshIfIdle()
                if (userStatus.started) userStatus.refreshIfIdle()
                HomePrefs.warmFavoritesAsync(force = true)
            },
            modifier = Modifier.padding(pad).fillMaxSize(),
            error = me.error,
        ) {
            ScrollbarLazyColumn(
                modifier = Modifier.fillMaxSize(),
                state = state,
                contentPadding = PaddingValues(bottom = 32.dp).aboveNavigation(),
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
                    HomeSectionHeader(tr("收藏仓库")) {
                        if (layout.favorites.isNotEmpty()) {
                            SectionActionChip(tr("整理"), tooltip = tr("整理与排序收藏仓库")) {
                                nav.push(Screen.FavoritesOrganize)
                            }
                        }
                        if (layout.favorites.size > HOME_FAVORITES_MAX) {
                            SectionActionChip(tr("全部"), tooltip = trf("查看全部 {0} 个收藏", layout.favorites.size)) {
                                nav.push(Screen.Favorites)
                            }
                        }
                        SectionActionChip(tr("添加"), tooltip = tr("添加收藏仓库")) {
                            nav.push(Screen.AddFavorites)
                        }
                    }
                }
                item(key = "favorites", contentType = "favorites") {
                    when {
                        layout.favorites.isEmpty() && !layout.cloudFavoritesSynced && cloudFavs.syncing ->
                            Loading(Modifier.fillMaxWidth().height(84.dp))
                        layout.favorites.isEmpty() -> EmptyHomeFavorites(
                            cloudSupported = cloudFavs.support != CloudFavoritesSupport.Unavailable,
                            onAdd = { nav.push(Screen.AddFavorites) },
                        )
                        else -> Column(Modifier.fillMaxWidth().padding(horizontal = Dimens.pagePadding).homeCard()) {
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
                                        onMove = { delta ->
                                            scope.launch {
                                                runCatching { OfficialFavorites.moveBy(index, delta) }
                                                    .onFailure { snackbar.showSnackbar(trf("收藏顺序同步失败：{0}", it.friendly())) }
                                            }
                                        },
                                        onRemove = { removeFavoriteWithUndo(scope, snackbar, index, repo) },
                                    )
                                }
                            }
                        }
                    }
                }
                item(key = "pinned-header", contentType = "pinned-header") {
                    HomeSectionHeader(tr("置顶仓库")) {
                        SectionActionChip(
                            tr("刷新"),
                            tooltip = tr("刷新 GitHub 主页置顶仓库"),
                            enabled = !showcase.loading && !showcase.silentRefreshing,
                        ) {
                            showcase.refreshIfIdle()
                        }
                        EditPinsButton(editPins)
                    }
                }
                item(key = "pinned", contentType = "pinned") {
                    val showcaseData = showcase.data
                    val pins = showcaseData?.items
                    when {
                        showcaseData == null && showcase.loading -> Loading(Modifier.fillMaxWidth().height(118.dp), Skeleton.Cards)
                        showcaseData == null && showcase.error != null -> InlineError(showcase.error!!, Modifier.padding(horizontal = Dimens.pagePadding)) {
                            showcase.load(true)
                        }
                        pins.isNullOrEmpty() -> EmptyHomePinned()
                        else -> Column {
                            if (!showcaseData.hasPinnedItems) PopularReposHint()
                            HomePinnedRow(
                                pins = pins,
                                onOpen = { p -> nav.push(Screen.Repo(p.owner.login, p.name)) },
                            )
                        }
                    }
                }

                item(key = "star-lists", contentType = "star-lists") {
                    HomeStarListsSection(
                        catalog = lists.data?.takeUnless { it.isEmpty() && lists.loading },
                        error = lists.error ?: lists.silentErrorMessage,
                        onList = { nav.push(Screen.StarLists(login, it.id)) },
                        onAll = { nav.push(Screen.StarLists(login)) },
                        onCreate = { creatingList = true },
                        onRetry = { lists.refreshIfIdle() },
                    )
                }
            }
        }
    }

    val visibleStatus = activeStatus(userStatus.data)
    if (showProfilePopup) {
        HomeProfileDialog(
            login = login,
            user = me.data,
            avatar = Session.avatar,
            status = visibleStatus,
            loadingStatus = userStatus.loading && userStatus.data == null,
            onRetryStatus = if (userStatus.error != null) ({ userStatus.refresh() }) else null,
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
            current = visibleStatus,
            onDismiss = { showStatusSheet = false },
            onSaved = { userStatus.accept(it) },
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
    val shortcuts = arrangedShortcuts(layout, builtins) { s ->
        val raw = s.rawQuery?.trim().orEmpty()
        val dest = when {
            s.searchType.equals("REPOSITORIES", ignoreCase = true) && raw.isNotBlank() ->
                Screen.Search(com.mobilegh.data.SearchType.REPO, raw)
            s.searchType.equals("DISCUSSIONS", ignoreCase = true) && raw.isNotBlank() ->
                Screen.Search(com.mobilegh.data.SearchType.DISCUSSION, raw)
            else -> savedSearchScreen(s.query)
        }
        nav.push(dest)
    }
    val displayed = shortcuts.filterNot { shortcut ->
        ((shortcut.id == BuiltinShortcut.Favorites.id || shortcut.id == BuiltinShortcut.Lists.id) &&
            layout.shortcuts?.any { it.id == shortcut.id && it.visible } != true) ||
            (shortcut.id == BuiltinShortcut.Projects.id && !canReadProjects(Session.grantedScopes)) ||
            (shortcut.id == BuiltinShortcut.Codespaces.id && !canUseCodespaces(Session.grantedScopes))
    }
    if (displayed.isEmpty()) {
        Text(
            tr("还没有快捷入口，点「编辑」添加"),
            Modifier.fillMaxWidth().padding(horizontal = Dimens.pagePadding).homeCard().padding(Dimens.cardPadding),
            fontSize = 13.sp, lineHeight = 18.sp, color = Gh.c.fgMuted,
        )
    } else {
        HomeShortcuts(displayed)
    }
}

@Composable
private fun EmptyHomeFavorites(cloudSupported: Boolean, onAdd: () -> Unit) {
    val colors = Gh.c
    Row(
        Modifier.fillMaxWidth().padding(horizontal = Dimens.pagePadding).homeCard().homeClickable(onClick = onAdd).padding(Dimens.cardPadding),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Oc(R.drawable.oc_star, colors.fgMuted, 20.dp)
        Text(
            if (cloudSupported) tr("收藏常用仓库，可与 GitHub Mobile 同步")
            else tr("添加常用仓库，收藏只保存在本机"),
            fontSize = 13.sp,
            lineHeight = 18.sp,
            color = colors.fgMuted,
            modifier = Modifier.weight(1f),
        )
        Oc(R.drawable.oc_plus, colors.accent, 18.dp)
    }
}

@Composable
private fun EmptyHomePinned() {
    val colors = Gh.c
    Row(
        Modifier.fillMaxWidth().padding(horizontal = Dimens.pagePadding).homeCard().padding(Dimens.cardPadding),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Oc(R.drawable.oc_pin, colors.fgMuted, 20.dp)
        Text(
            tr("你的 GitHub 主页还没有置顶仓库"),
            fontSize = 13.sp,
            lineHeight = 18.sp,
            color = colors.fgMuted,
        )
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
        subtitle = null,
        closeDescription = tr("关闭"),
        onDismiss = onDismiss,
        contentPadding = PaddingValues(horizontal = Dimens.pagePadding, vertical = Dimens.cardPadding),
        contentSpacing = 0.dp,
        footer = {},
    ) {
        Column(Modifier.fillMaxWidth().homeCard()) {
            CreateActionRow(R.drawable.oc_issue_opened, tr("新建 Issue"), onClick = onNewIssue)
            HDivider(Modifier.padding(start = 52.dp))
            CreateActionRow(R.drawable.oc_repo, tr("创建仓库"), tr("可建在个人账号或组织下"), onClick = onCreateRepo)
            HDivider(Modifier.padding(start = 52.dp))
            CreateActionRow(R.drawable.oc_organization, tr("新建组织"), onClick = onCreateOrg)
            HDivider(Modifier.padding(start = 52.dp))
            CreateActionRow(R.drawable.oc_repo_push, tr("导入仓库"), tr("从其他 Git 地址导入代码"), onClick = onImportRepo)
            HDivider(Modifier.padding(start = 52.dp))
            CreateActionRow(R.drawable.oc_code, tr("新建 Gist"), tr("创建公开或私密的代码片段"), onClick = onCreateGist)
            if (canCreateList) {
                HDivider(Modifier.padding(start = 52.dp))
                CreateActionRow(R.drawable.oc_checklist, tr("新建 Star 列表"), tr("按列表整理已 Star 的仓库"), onClick = onCreateList)
            }
            HDivider(Modifier.padding(start = 52.dp))
            CreateActionRow(R.drawable.oc_plus, tr("新建快捷入口"), tr("保存常用的 Issue 或 PR 搜索条件"), onClick = onNewShortcut)
        }
    }
}

@Composable
private fun CreateActionRow(
    icon: Int,
    title: String,
    subtitle: String? = null,
    onClick: () -> Unit,
) {
    val g = Gh.c
    Row(
        Modifier.fillMaxWidth().homeClickable(onClick = onClick).padding(Dimens.cardPadding),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        IconBadge(icon, g.accent, 28)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold, color = g.fg)
            if (subtitle != null) Text(subtitle, fontSize = 12.sp, lineHeight = 16.sp, color = g.fgMuted)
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
        subtitle = tr("选择仓库"),
        closeDescription = tr("关闭"),
        onDismiss = onDismiss,
        contentPadding = PaddingValues(horizontal = Dimens.pagePadding, vertical = Dimens.cardPadding),
        contentSpacing = 12.dp,
        footer = {},
    ) {
        GhField(query, { query = it }, tr("搜索仓库（owner/name）"), singleLine = true)
        when {
            (mine.loading && localCandidates.isEmpty()) || searching && shown.isEmpty() ->
                Loading(Modifier.fillMaxWidth().height(72.dp))
            shown.isEmpty() ->
                Text(tr("没找到仓库，试试输入完整的 owner/name"), fontSize = 13.sp, color = g.fgMuted, modifier = Modifier.padding(vertical = 8.dp))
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
    val snackbar = rememberIssueSnackbar()
    Page(
        if (pulls) tr("我的 Pull Requests") else tr("我的 Issues"),
        snackbar = snackbar,
        actions = {
            MoreMenu(buildList {
                add(MenuAction(tr("保存到首页…")) { saving = true })
                if (q.hasFilters) add(MenuAction(tr("清除筛选")) { query.value = q.cleared() })
            })
        },
    ) { pad ->
        Column(Modifier.padding(pad)) {
            IssueFilterBar(q, { query.value = it.normalized() }, segments = true)
            IssueResults(q, { query.value = it.normalized() }, null, null, snackbar)
        }
    }
    if (saving) SaveSearchDialog(q, "${q.involves?.label ?: ""}${if (pulls) " Pull Requests" else " Issues"}".trim()) { saving = false }
}

/** 首页收藏夹最多直接显示的个数 */
internal const val HOME_FAVORITES_MAX = 8
