package com.mobilegh.ui

import androidx.compose.ui.Alignment
import com.mobilegh.ui.components.ExternalLinkDialogHost
import com.mobilegh.ui.components.GitHubWebLoginHost
import com.mobilegh.ui.components.LinkMenuHost
import android.app.Activity
import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.SaveableStateHolder
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.mobilegh.R
import com.mobilegh.data.AppLock
import com.mobilegh.data.GitHub
import com.mobilegh.data.Session
import com.mobilegh.nav.LocalEntry
import com.mobilegh.nav.LocalNav
import com.mobilegh.nav.Navigator
import com.mobilegh.nav.RepoKind
import com.mobilegh.nav.Screen
import com.mobilegh.nav.Tab
import com.mobilegh.ui.components.AppLockScreen
import com.mobilegh.ui.components.GhDialog
import com.mobilegh.ui.components.DownloadHost
import com.mobilegh.ui.components.DownloadOverlayLayout
import com.mobilegh.ui.components.ClipboardLinkHost
import com.mobilegh.ui.components.ConnectivityBanner
import com.mobilegh.ui.components.HDivider
import com.mobilegh.ui.components.Oc
import com.mobilegh.ui.components.ContributionDayScreen
import com.mobilegh.ui.components.ContributionPieScreen
import com.mobilegh.ui.components.ContributionWeekdayScreen
import com.mobilegh.ui.screens.*
import com.mobilegh.ui.theme.Gh
import com.mobilegh.i18n.tr
import kotlinx.coroutines.launch

/**
 * 未读数用 StateFlow 保存，界面在组合里用 collectAsState 读取。
 * 不用 mutableIntStateOf：它在第一次访问时才创建，若第一次访问发生在组合快照里，其他快照读取会报「快照读取」错误。
 */
object Badges {
    private val flow = kotlinx.coroutines.flow.MutableStateFlow(0)
    val unreadFlow: kotlinx.coroutines.flow.StateFlow<Int> get() = flow
    var unread: Int
        get() = flow.value
        set(value) { flow.value = value }
}

/** 未读数两次拉取之间的最短间隔 */
internal const val BADGE_REFRESH_MIN_INTERVAL_MS = 60_000L

/** 距离上一次拉取开始是否已满足最短间隔；从未拉取过（[lastStartedMs] 为 null）时需要拉取。 */
internal fun badgeRefreshDue(lastStartedMs: Long?, nowMs: Long, minIntervalMs: Long = BADGE_REFRESH_MIN_INTERVAL_MS): Boolean =
    lastStartedMs == null || nowMs - lastStartedMs >= minIntervalMs

@Composable
fun AppRoot(nav: Navigator) {
    val dark = Gh.c.dark
    val view = LocalView.current
    SideEffect {
        val w = (view.context as? Activity)?.window ?: return@SideEffect
        WindowCompat.getInsetsController(w, view).apply {
            isAppearanceLightStatusBars = !dark
            isAppearanceLightNavigationBars = !dark
        }
    }
    // 锁定时整体移出内容（连同其中的弹窗），可保存的界面状态由 holder 保留，解锁后原样恢复。
    // 两步验证弹窗也在内容内：锁定期间不弹出，请求保留在 MobileApprovalMonitor 中，解锁后再显示。
    val holder = rememberSaveableStateHolder()
    CompositionLocalProvider(LocalNav provides nav) {
        Box(Modifier.fillMaxSize().background(Gh.c.canvas)) {
            if (AppLock.locked && Session.token != null) {
                AppLockScreen()
            } else {
                holder.SaveableStateProvider("app") {
                    Box(Modifier.fillMaxSize()) {
                        if (Session.token == null) {
                            CompositionLocalProvider(LocalEntry provides nav.root) {
                                Column(Modifier.fillMaxSize()) {
                                    Box(Modifier.weight(1f)) { LoginScreen() }
                                    ConnectivityBanner(Modifier.navigationBarsPadding())
                                }
                            }
                        } else {
                            MainNavigation(nav)
                        }
                        BoxWithConstraints(Modifier.fillMaxSize()) {
                            DownloadOverlayLayout(
                                bottomBarVisible = Session.token != null && nav.stack.isEmpty() && maxWidth < 840.dp,
                            ) { DownloadHost() }
                        }
                        com.mobilegh.ui.components.ApkArchiveDialogHost()
                        com.mobilegh.ui.components.ImageViewerHost()
                        com.mobilegh.ui.components.VideoViewerHost()
                        com.mobilegh.ui.components.MobileApprovalHost()
                        com.mobilegh.ui.components.NotificationPermissionHost()                        // 启动检查发现新版本时自动弹出更新提示
                        if (Session.token != null) UpdatePromptHost()
                        LinkMenuHost()
                        ExternalLinkDialogHost()
                        GitHubWebLoginHost()
                    }
                }
            }
        }
    }
}

private val pageEasing = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)

@Composable
internal fun MainNavigation(nav: Navigator) {
    val holder = rememberSaveableStateHolder()
    BackHandler(enabled = nav.stack.isNotEmpty() || nav.tab != Tab.Home) {
        if (!nav.pop()) nav.tab = Tab.Home
    }
    val hidden = remember(nav) { HashSet<String>() }
    val stack = nav.stack.toList()
    LaunchedEffect(stack) {
        val retained = stack.mapTo(HashSet()) { it.id }
        hidden.removeAll { id ->
            if (id in retained) false else {
                holder.removeState(id)
                true
            }
        }
    }
    // 未读通知数：启动和每次回到前台时刷新（否则在其他页面读过通知后，角标会一直停在旧数字），60 秒内只拉取一次
    val scope = rememberCoroutineScope()
    val lifecycleOwner = LocalLifecycleOwner.current
    var lastBadgeFetch by remember { mutableStateOf<Long?>(null) }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event != Lifecycle.Event.ON_RESUME) return@LifecycleEventObserver
            val now = SystemClock.elapsedRealtime()
            if (!badgeRefreshDue(lastBadgeFetch, now)) return@LifecycleEventObserver
            lastBadgeFetch = now
            scope.launch {
                runCatching {
                    val login = Session.login
                    val list = GitHub.notifications(false, false, 1, true)
                    Badges.unread = list.count { it.unread }
                    if (login != null && login == Session.login) com.mobilegh.data.WidgetStore.saveInbox(login, list, list.size >= GitHub.PER)
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    // Token 被 GitHub 判定失效（账号登录的授权过期等）：引导重新登录
    if (Session.authExpired && nav.stack.lastOrNull()?.screen !in listOf(Screen.Login, Screen.Reauthorize)) {
        GhDialog(
            tr("GitHub 授权已失效"),
            onDismiss = { Session.authExpired = false },
            dismissOnClickOutside = false,
            confirm = tr("重新登录"),
            onConfirm = {
                Session.authExpired = false
                nav.push(Screen.Reauthorize)
            },
        ) { Text(tr("授权可能已过期或被撤销。请重新登录，新的账号授权默认长期有效。"), fontSize = 14.sp) }
    }

    // 登录时按 X-OAuth-Scopes 比对应用所需权限，缺权限一次性告知（参考 gh auth refresh 的提示思路）
    if (Session.scopeNoticeVisible && nav.stack.lastOrNull()?.screen !in listOf(Screen.Login, Screen.Reauthorize)) {
        val missing = Session.missingScopes
        GhDialog(
            tr("授权权限不完整"),
            onDismiss = { Session.dismissScopeNotice() },
            dismissOnClickOutside = false,
            confirm = tr("重新登录补齐"),
            onConfirm = {
                Session.dismissScopeNotice()
                nav.push(Screen.Reauthorize)
            },
        ) {
            Column {
                Text(tr("当前授权缺少以下权限，对应功能将无法使用："), fontSize = 14.sp)
                missing.forEach {
                    Text("• ${it}：${com.mobilegh.data.DeviceAuth.scopeFeature(it)}", Modifier.padding(top = 6.dp), fontSize = 13.sp, color = Gh.c.fgMuted)
                }
            }
        }
    }

    val slideDirection = if (LocalLayoutDirection.current == LayoutDirection.Ltr) 1 else -1
    // 剪贴板提示与链接菜单叠在最上层，任何页面（包括详情页自己的 Scaffold）都不会把它们挡住
    Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)), contentAlignment = Alignment.TopCenter) {
        RootAdaptiveLayout(nav) { useRail ->
            Scaffold(
                modifier = Modifier.fillMaxSize(),
                containerColor = Gh.c.canvas,
                contentWindowInsets = WindowInsets(0),
            ) { pad ->
                AnimatedContent(
                    modifier = Modifier.padding(pad).fillMaxSize().clipToBounds(),
                    targetState = nav.stack.lastOrNull(),
                    contentKey = { it?.id ?: "root" },
                    transitionSpec = {
                        val forward = nav.lastWasPush
                        val move = tween<IntOffset>(if (forward) 240 else 220, easing = pageEasing)
                        // 两层页面均保持完全不透明、纯 GPU 平移：
                        // 前进：新页从右侧 +100% 滑入盖在上方，旧页微左移 -20%；
                        // 返回：当前页从 0% 完整滑出右侧 +100%，底层旧页从 -20% 平滑归位到 0%。
                        ContentTransform(
                            targetContentEnter = slideInHorizontally(move) { slideDirection * if (forward) it else -it / 5 },
                            initialContentExit = slideOutHorizontally(move) { slideDirection * if (forward) -it / 5 else it },
                            targetContentZIndex = if (forward) 1f else -1f,
                            sizeTransform = null,
                        )
                    },
                    label = "nav",
                ) { entry ->
                    // 底部 Tab 栏和网络提示属于各自这一层页面，随页面一起滑入滑出。
                    // 不在转场内容 lambda 内读取逐帧动画状态，确保滑出全程零重组、稳定满帧。
                    if (entry == null) {
                        Column(Modifier.fillMaxSize().background(Gh.c.canvas)) {
                            Box(Modifier.weight(1f).fillMaxWidth()) { RootTabs(nav, holder) }
                            ConnectivityBanner()
                            if (!useRail) RootNavigationBar(nav)
                        }
                    } else {
                        DisposableEffect(entry) {
                            hidden.remove(entry.id)
                            onDispose {
                                if (entry in nav.stack) hidden.add(entry.id)
                                else holder.removeState(entry.id)
                            }
                        }
                        CompositionLocalProvider(LocalEntry provides entry) {
                            holder.SaveableStateProvider(entry.id) {
                                Column(Modifier.fillMaxSize().background(Gh.c.canvas)) {
                                    Box(Modifier.weight(1f).fillMaxWidth()) { ScreenHost(entry.screen) }
                                    ConnectivityBanner(Modifier.navigationBarsPadding())
                                }
                            }
                        }
                    }
                }
            }
            // 根页面底部有标签栏，提示要抬高到标签栏之上；详情页没有标签栏
            ClipboardLinkHost(
                nav,
                Modifier.align(Alignment.BottomCenter)
                    .padding(bottom = if (!useRail && nav.stack.isEmpty()) 80.dp else 0.dp)
                    .navigationBarsPadding().imePadding(),
            )
        }
    }
}

/** Use the actual available width so split-screen windows retain phone navigation. */
@Composable
internal fun RootAdaptiveLayout(nav: Navigator, content: @Composable BoxScope.(Boolean) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val useRail = maxWidth >= 840.dp
        Row(Modifier.fillMaxSize()) {
            if (useRail) RootNavigationRail(nav)
            Box(Modifier.weight(1f).fillMaxHeight()) { content(useRail) }
        }
    }
}

@Composable
internal fun RootNavigationRail(nav: Navigator) {
    val g = Gh.c
    NavigationRail(
        modifier = Modifier.fillMaxHeight(),
        containerColor = g.header,
        contentColor = g.fg,
        windowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical),
    ) {
        listOf(Tab.Home, Tab.Repos, Tab.Star, Tab.Explore).forEach { tab ->
            val selected = nav.tab == tab
            val icon = when (tab) {
                Tab.Home -> if (selected) R.drawable.oc_home_fill else R.drawable.oc_home
                Tab.Repos -> R.drawable.oc_repo
                Tab.Star -> if (selected) R.drawable.oc_star_fill else R.drawable.oc_star
                else -> if (selected) R.drawable.oc_telescope_fill else R.drawable.oc_telescope
            }
            val labelColor by animateColorAsState(
                if (selected) g.accent else g.fgMuted,
                tween(180, easing = pageEasing),
                label = "rail-label-${tab.name}",
            )
            NavigationRailItem(
                selected = selected,
                onClick = { nav.popToRoot(); nav.select(tab) },
                icon = { RootTabIcon(icon, selected) },
                label = { Text(tab.title, fontSize = 12.sp, color = labelColor) },
                colors = NavigationRailItemDefaults.colors(
                    indicatorColor = Color.Transparent,
                    selectedIconColor = g.accent,
                    unselectedIconColor = g.fgMuted,
                    selectedTextColor = g.accent,
                    unselectedTextColor = g.fgMuted,
                ),
            )
        }
    }
}

@Composable
internal fun RootNavigationBar(nav: Navigator, floating: Boolean = Session.floatingNavigation) {
    val g = Gh.c
    val bottomTabs = listOf(Tab.Home, Tab.Repos, Tab.Star, Tab.Explore)
    val shape = RoundedCornerShape(22.dp)
    val frame = if (floating) Modifier.navigationBarsPadding().padding(horizontal = 14.dp, vertical = 8.dp) else Modifier
    Column(frame.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        if (!floating) HDivider()
        NavigationBar(
            modifier = if (floating) Modifier.widthIn(max = 520.dp).height(64.dp).clip(shape).border(1.dp, g.borderMuted, shape) else Modifier,
            containerColor = g.header,
            tonalElevation = 0.dp,
            windowInsets = if (floating) WindowInsets(0) else androidx.compose.material3.NavigationBarDefaults.windowInsets,
        ) {
            bottomTabs.forEach { t ->
                val sel = nav.tab == t
                val icon = when (t) {
                    Tab.Home -> if (sel) R.drawable.oc_home_fill else R.drawable.oc_home
                    Tab.Repos -> R.drawable.oc_repo
                    Tab.Star -> if (sel) R.drawable.oc_star_fill else R.drawable.oc_star
                    Tab.Explore -> if (sel) R.drawable.oc_telescope_fill else R.drawable.oc_telescope
                    Tab.Notifications -> if (sel) R.drawable.oc_bell_fill else R.drawable.oc_bell
                    Tab.Me -> if (sel) R.drawable.oc_person_fill else R.drawable.oc_person
                }
                val labelColor by animateColorAsState(
                    if (sel) g.accent else g.fgMuted,
                    tween(180, easing = pageEasing),
                    label = "bar-label-${t.name}",
                )
                NavigationBarItem(
                    selected = sel,
                    onClick = { nav.select(t) },
                    icon = { RootTabIcon(icon, sel) },
                    label = { Text(t.title, fontSize = 11.sp, color = labelColor) },
                    colors = NavigationBarItemDefaults.colors(
                        indicatorColor = Color.Transparent,
                        selectedIconColor = g.accent,
                        unselectedIconColor = g.fgMuted,
                        selectedTextColor = g.accent,
                        unselectedTextColor = g.fgMuted,
                    ),
                )
            }
        }
    }
}

@Composable
private fun RootTabIcon(icon: Int, selected: Boolean) {
    val g = Gh.c
    val scale by animateFloatAsState(
        targetValue = if (selected) 1.10f else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMedium,
        ),
        label = "root-tab-icon-scale",
    )
    val indicator by animateColorAsState(
        targetValue = if (selected) g.accent.copy(alpha = if (g.dark) 0.18f else 0.11f) else Color.Transparent,
        animationSpec = tween(180, easing = pageEasing),
        label = "root-tab-indicator",
    )
    val tint by animateColorAsState(
        targetValue = if (selected) g.accent else g.fgMuted,
        animationSpec = tween(160, easing = pageEasing),
        label = "root-tab-icon-tint",
    )
    Box(
        Modifier.width(46.dp).height(30.dp).clip(RoundedCornerShape(50)).background(indicator),
        contentAlignment = Alignment.Center,
    ) {
        Oc(icon, tint, 22.dp, Modifier.graphicsLayer { scaleX = scale; scaleY = scale })
    }
}

@Composable
private fun RootTabs(nav: Navigator, holder: SaveableStateHolder) {
    val tab = nav.tab
    TabPageMotion(tab) {
        val entry = nav.tabEntries.getValue(tab)
        CompositionLocalProvider(LocalEntry provides entry) {
            holder.SaveableStateProvider("tab-${tab.name}") {
                when (tab) {
                    Tab.Home -> HomeScreen()
                    Tab.Repos -> ReposTab()
                    Tab.Star -> StarTab()
                    Tab.Explore -> ExploreScreen()
                    Tab.Notifications -> NotificationsScreen()
                    Tab.Me -> MeScreen()
                }
            }
        }
    }
}

@Composable
internal fun TabPageMotion(tab: Tab, content: @Composable () -> Unit) {
    val direction = if (LocalLayoutDirection.current == LayoutDirection.Ltr) 1 else -1
    val lastTab = remember { mutableStateOf(tab) }
    val offset = remember(tab) { Animatable(tab.ordinal.compareTo(lastTab.value.ordinal).toFloat()) }
    SideEffect { lastTab.value = tab }
    LaunchedEffect(offset) {
        if (offset.value != 0f) offset.animateTo(0f, tween(170, easing = pageEasing))
    }
    // The previous tab leaves composition immediately, including its tab-specific effects.
    Box(Modifier.fillMaxSize().clipToBounds()) {
        Box(Modifier.fillMaxSize().graphicsLayer {
            translationX = direction * 16.dp.toPx() * offset.value
        }) { content() }
    }
}

@Composable
private fun ScreenHost(s: Screen) {
    when (s) {
        Screen.Root -> {}
        is Screen.Repo -> RepoScreen(s.owner, s.name)
        is Screen.Files -> FilesScreen(s.owner, s.name, s.path, s.ref)
        is Screen.Wiki -> WikiScreen(s.owner, s.name, s.page)
        is Screen.FileView -> FileViewScreen(s.owner, s.name, s.path, s.ref, s.lines)
        is Screen.Blob -> BlobScreen(s.owner, s.name, s.rest, s.lines)
        is Screen.FileFinder -> FileFinderScreen(s.owner, s.name, s.ref)
        is Screen.CodeSearch -> CodeSearchScreen(s.owner, s.name)
        is Screen.Search -> SearchScreen(s.type, s.query)
        is Screen.Blame -> BlameScreen(s.owner, s.name, s.path, s.ref)
        is Screen.EditFile -> EditFileScreen(s.owner, s.name, s.ref, s.path, s.dir)
        is Screen.UploadFiles -> UploadFilesScreen(s.owner, s.name, s.path, s.ref)
        is Screen.NewPull -> NewPullScreen(s.owner, s.name, s.head, s.base, s.title, s.body)
        is Screen.EditRelease -> EditReleaseScreen(s.owner, s.name, s.releaseId)
        is Screen.RunWorkflow -> RunWorkflowScreen(s.owner, s.name, s.workflowId, s.path, s.title, s.ref)
        Screen.RecentRepositories -> RecentRepositoriesScreen()
        Screen.SearchHistory -> SearchHistoryScreen()
        Screen.EditProfile -> EditProfileScreen()
        is Screen.Commits -> CommitsScreen(s.owner, s.name, s.ref, s.path, s.author, s.since, s.until)
        is Screen.CommitDetail -> CommitDetailScreen(s.owner, s.name, s.sha)
        is Screen.Compare -> CompareScreen(s.owner, s.name, s.base, s.head)
        is Screen.Issues -> IssuesScreen(s.owner, s.name, s.pulls, s.preset)
        is Screen.IssueDetail -> IssueDetailScreen(s.owner, s.name, s.number, s.isPull, s.commentId)
        is Screen.PullFiles -> PullFilesScreen(s.owner, s.name, s.number)
        is Screen.PullChecks -> PullChecksScreen(s.owner, s.name, s.number, s.sha)
        is Screen.NewIssue -> NewIssueScreen(s.owner, s.name, s.parentNodeId, s.parentNumber, s.shareId)
        is Screen.ShareIssue -> ShareIssueScreen(s.shareId)
        is Screen.Actions -> ActionsScreen(s.owner, s.name)
        is Screen.ActionsSettings -> ActionsSettingsScreen(s.owner, s.name, s.section)
        is Screen.RunDetail -> RunDetailScreen(s.owner, s.name, s.runId)
        is Screen.JobLog -> JobLogScreen(s.owner, s.name, s.jobId, s.title, s.runId, s.stepNumber, s.focusFailure)
        is Screen.Releases -> ReleasesScreen(s.owner, s.name, s.tag, s.releaseId)
        is Screen.Pushes -> PushesScreen(s.owner, s.name)
        is Screen.Branches -> BranchesScreen(s.owner, s.name)
        is Screen.Insights -> InsightsScreen(s.owner, s.name)
        is Screen.SecurityAlerts -> SecurityAlertsScreen(s.owner, s.name)
        is Screen.MergeQueue -> MergeQueueScreen(s.owner, s.name)
        is Screen.BranchRules -> BranchRulesScreen(s.owner, s.name)
        is Screen.Contributors -> ContributorsScreen(s.owner, s.name)
        is Screen.Discussions -> DiscussionsScreen(s.owner, s.name)
        is Screen.DiscussionDetail -> DiscussionDetailScreen(s.owner, s.name, s.number)
        is Screen.RepoSettings -> RepoSettingsScreen(s.owner, s.name)
        is Screen.Projects -> ProjectsScreen(s.kind, s.login, s.name)
        is Screen.ProjectDetail -> ProjectDetailScreen(s.id, s.title)
        is Screen.Collaborators -> CollaboratorsScreen(s.owner, s.name)
        is Screen.Profile -> ProfileScreen(s.login)
        is Screen.ContributionDay -> ContributionDayScreen(s)
        is Screen.ContributionWeekday -> ContributionWeekdayScreen(s)
        is Screen.ContributionPie -> ContributionPieScreen(s)
        is Screen.Org -> OrgScreen(s.login)
        is Screen.Users -> UsersScreen(s.kind, s.a, s.b)
        is Screen.Repos -> when (s.kind) {
            RepoKind.Starred -> StarredRepoPage(s.login, s.name)
            RepoKind.Forks -> ForkListScreen(s.login, s.name)
            else -> RepoFeedScreen(s.kind, s.login, s.name)
        }
        Screen.Orgs -> OrgsScreen()
        Screen.Invitations -> InvitationsScreen()
        is Screen.Gists -> GistsScreen(s.login)
        is Screen.GistDetail -> GistDetailScreen(s.id)
        is Screen.GistEditor -> GistEditorScreen(s.id)
        is Screen.Activity -> ActivityScreen(s.login)
        is Screen.StarLists -> StarListsScreen(s.login, s.initialListId, s.local)
        is Screen.Achievements -> AchievementsScreen(s.login)
        Screen.Settings -> SettingsScreen()
        Screen.Logs -> LogsScreen()
        Screen.Drafts -> DraftsScreen()
        Screen.AddFavorites -> AddFavoritesScreen()
        Screen.Favorites -> FavoritesScreen(initialOrganize = false)
        Screen.FavoritesOrganize -> FavoritesScreen(initialOrganize = true)
        Screen.Saved -> SavedScreen()
        Screen.Authenticator -> AuthenticatorScreen()
        Screen.OrgDiagnostics -> OrgDiagnosticsScreen()
        Screen.CreateRepo -> CreateRepoScreen()
        Screen.CreateOrg -> CreateOrgScreen()
        is Screen.EditOrg -> EditOrgScreen(s.login)
        Screen.ImportRepo -> ImportRepoScreen()
        Screen.Login -> LoginScreen(adding = true)
        Screen.Reauthorize -> LoginScreen(reauthorizing = true)
        is Screen.MyIssues -> MyIssuesScreen(s.pulls, s.preset)
        Screen.HomeCustomize -> HomeCustomizeScreen()
        Screen.NewShortcut -> NewShortcutScreen()
        Screen.Feed -> FeedScreen()
        Screen.Notifications -> NotificationsScreen()
        Screen.Me -> MeScreen()
        Screen.Trending -> TrendingScreen()
        Screen.CuratedLists -> CuratedListsScreen()
    }
}
