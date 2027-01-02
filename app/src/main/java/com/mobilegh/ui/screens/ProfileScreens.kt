package com.mobilegh.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontFamily
import com.mobilegh.ui.aboveNavigation
import com.mobilegh.ui.components.Skeleton
import com.mobilegh.ui.components.GhSpinner
import com.mobilegh.ui.components.fmtRegistrationSpan
import com.mobilegh.ui.components.registrationDays
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import com.mobilegh.ui.components.ScrollbarLazyColumn
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalFocusManager
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mobilegh.R
import com.mobilegh.data.Contributions
import com.mobilegh.data.Event
import com.mobilegh.ui.components.Oc
import com.mobilegh.ui.components.ReadmeChunkZoomBox
import com.mobilegh.ui.components.ReadmeZoomState
import com.mobilegh.ui.components.readmeZoomViewport
import com.mobilegh.ui.components.rememberReadmeZoom
import com.mobilegh.ui.components.ImageViewer
import com.mobilegh.data.GitHub
import com.mobilegh.data.AccountExtras
import com.mobilegh.data.PinnedRepo
import com.mobilegh.data.ProjectOwnerKind
import com.mobilegh.data.Session
import com.mobilegh.data.StargazerPage
import com.mobilegh.data.User
import com.mobilegh.data.UserStatus
import com.mobilegh.data.UserStatusApi
import com.mobilegh.data.canManageBlocks
import com.mobilegh.data.canReadPackages
import com.mobilegh.data.canReadProjects
import com.mobilegh.data.RepoWrite
import com.mobilegh.nav.LocalEntry
import com.mobilegh.nav.OnRepoChanged
import com.mobilegh.nav.LocalNav
import com.mobilegh.nav.Loader
import com.mobilegh.nav.PagerPage
import com.mobilegh.nav.RepoKind
import com.mobilegh.nav.Screen
import com.mobilegh.nav.Tab
import com.mobilegh.nav.UserKind
import com.mobilegh.nav.act
import com.mobilegh.nav.rememberLoader
import com.mobilegh.nav.rememberBrowsePager
import com.mobilegh.nav.rememberBrowseLoader
import com.mobilegh.nav.PageMetadata
import com.mobilegh.data.BrowseCache
import com.mobilegh.data.repoGroup
import com.mobilegh.nav.retain
import com.mobilegh.ui.components.Avatar
import com.mobilegh.ui.components.BarChart
import com.mobilegh.ui.components.Card
import com.mobilegh.ui.components.Chips
import com.mobilegh.ui.components.CompactSearchField
import com.mobilegh.ui.components.Dropdown
import com.mobilegh.ui.components.EmptyState
import com.mobilegh.ui.components.ErrorState
import com.mobilegh.ui.components.EventCat
import com.mobilegh.ui.components.EventItem
import com.mobilegh.ui.components.FieldAction
import com.mobilegh.ui.components.GhButton
import com.mobilegh.ui.components.GhDialog
import com.mobilegh.ui.components.GhField
import com.mobilegh.ui.components.ContributionBreakdown
import com.mobilegh.ui.components.HDivider
import com.mobilegh.ui.components.Heatmap
import com.mobilegh.ui.components.IconText
import com.mobilegh.ui.components.LangDot
import com.mobilegh.ui.components.Loading
import com.mobilegh.ui.components.MenuAction
import com.mobilegh.ui.components.MenuRow
import com.mobilegh.ui.components.MenuGroup
import com.mobilegh.ui.components.MoreMenu
import com.mobilegh.ui.components.TranslationMoreMenu
import com.mobilegh.ui.components.HtmlView
import com.mobilegh.ui.components.OcButton
import com.mobilegh.ui.components.Page
import com.mobilegh.ui.components.PagedList
import com.mobilegh.ui.components.RefreshBox
import com.mobilegh.ui.components.Pill
import com.mobilegh.ui.components.RatioRow
import com.mobilegh.ui.components.RegisterScrollTop
import com.mobilegh.ui.components.fastScrollToTop
import com.mobilegh.ui.components.RepoItem
import com.mobilegh.ui.components.SectionTitle
import com.mobilegh.ui.components.SectionActionChip
import com.mobilegh.ui.components.StatCell
import com.mobilegh.ui.components.TextLink
import com.mobilegh.ui.components.UserItem
import com.mobilegh.ui.components.StatusMessage
import com.mobilegh.ui.components.GitHubEmojiIcon
import com.mobilegh.ui.components.UserStatusBottomSheet
import com.mobilegh.ui.components.VisibilityBadge
import com.mobilegh.ui.components.parseInstant
import com.mobilegh.ui.components.contribStats
import com.mobilegh.ui.components.copy
import com.mobilegh.ui.components.addLinkActions
import com.mobilegh.ui.components.fmtCount
import com.mobilegh.ui.components.fmtDate
import com.mobilegh.ui.components.fmtSize
import com.mobilegh.ui.components.openHtmlLink
import com.mobilegh.ui.components.rememberCtx
import com.mobilegh.ui.components.toast
import com.mobilegh.ui.components.MdText
import com.mobilegh.ui.theme.Gh
import kotlinx.coroutines.CoroutineScope
import com.mobilegh.i18n.tr
import com.mobilegh.i18n.trf

// ======================= 贡献热力图 =======================

class ContribState(private val scope: CoroutineScope, val login: String) {
    var year by mutableStateOf<Int?>(null)
    private var available by mutableStateOf<List<Int>>(emptyList())
    val years get() = loader.data?.contributionYears?.takeIf { it.isNotEmpty() } ?: available
    private fun forYear(selected: Int?) = Loader(scope) { GitHub.contributions(login, selected) }
        .cached(BrowseCache.slot<Contributions>(RepoWrite.SOCIAL, "contributions:$login:$selected"))
    var loader by mutableStateOf(forYear(null))
        private set

    fun select(y: Int?) {
        if (year == y && loader.error == null) return
        available = years
        year = y
        loader = forYear(y).also { it.load() }
    }

    fun refresh() = loader.refreshIfIdle()
}

@Composable
fun rememberContrib(login: String): ContribState = retain("contrib:$login") { e -> ContribState(e.scope, login).also { it.loader.load() } }

@Composable
fun ContributionBody(state: ContribState, full: Boolean) {
    val g = Gh.c
    val nav = LocalNav.current
    val c = state.loader.data

    Column(Modifier.padding(vertical = 12.dp)) {
        Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (c == null) tr("贡献") else trf("{0} · {1} 次贡献", state.year?.let { trf("{0} 年", it) } ?: tr("最近一年"), fmtCount(c.contributionCalendar.totalContributions)),
                fontWeight = FontWeight.SemiBold, fontSize = 15.sp, color = g.fg, modifier = Modifier.weight(1f),
            )
            if (state.loader.loading) GhSpinner(Modifier.size(14.dp), strokeWidth = 2.dp, color = g.fgMuted)
            if (full && state.years.size > 1) {
                val yearOptions = listOf(tr("最近一年")) + state.years.map { "$it" }
                Spacer(Modifier.width(8.dp))
                Dropdown(
                    label = state.year?.toString() ?: tr("最近一年"),
                    options = yearOptions,
                    onSelect = { i -> state.select(if (i == 0) null else state.years[i - 1]) },
                    active = state.year != null,
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        when {
            c != null -> {
                Heatmap(
                    c.contributionCalendar,
                    Modifier.padding(horizontal = 12.dp),
                    onDoubleTapDay = { day, week -> nav.push(Screen.ContributionDay(state.login, day, week)) },
                )
                val st = remember(c.contributionCalendar) { contribStats(c.contributionCalendar) }
                Spacer(Modifier.height(8.dp))
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                        .background(g.canvasSubtle, RoundedCornerShape(6.dp))
                        .border(1.dp, g.borderMuted, RoundedCornerShape(6.dp)),
                ) {
                    // 读作「当前连续 N 天」：标签是类别，数值带单位
                    StatCell(trf("{0} 天", st.current), tr("当前连续"), Modifier.weight(1f))
                    StatCell(trf("{0} 天", st.longest), tr("最长连续"), Modifier.weight(1f))
                    StatCell("${st.activeDays}", tr("活跃天数"), Modifier.weight(1f))
                    StatCell("${st.best?.contributionCount ?: 0}", tr("单日最高"), Modifier.weight(1f))
                }
                if (full) {
                    HDivider()
                    Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                        ContributionBreakdown(state.login, c, year = state.year)
                        if (c.restrictedContributionsCount > 0) {
                            Text(trf("另有 {0} 次私有贡献，你无法查看详情", c.restrictedContributionsCount), fontSize = 12.sp, color = g.fgMuted, modifier = Modifier.padding(top = 4.dp))
                        }
                        st.best?.let { Text(trf("单日最高：{0}，{1} 次", it.date, it.contributionCount), fontSize = 12.sp, color = g.fgMuted, modifier = Modifier.padding(top = 4.dp)) }

                        Spacer(Modifier.height(14.dp))
                        Text(tr("按星期统计贡献次数"), fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = g.fg)
                        Spacer(Modifier.height(8.dp))
                        val openWeekday: (Int) -> Unit = { nav.push(Screen.ContributionWeekday(state.login, state.year, it)) }
                        BarChart(
                            st.byWeekday.toList(),
                            g.success,
                            height = 64.dp,
                            labels = listOf(tr("周日"), tr("周一"), tr("周二"), tr("周三"), tr("周四"), tr("周五"), tr("周六")),
                            unit = tr(" 次贡献"),
                            onDoubleTap = openWeekday,
                        )
                        Row(Modifier.fillMaxWidth()) {
                            listOf(tr("日"), tr("一"), tr("二"), tr("三"), tr("四"), tr("五"), tr("六")).forEachIndexed { index, label ->
                                Text(
                                    label,
                                    Modifier
                                        .weight(1f)
                                        .clickable { openWeekday(index) }
                                        .padding(vertical = 8.dp),
                                    fontSize = 11.sp,
                                    color = g.fgMuted,
                                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                )
                            }
                        }
                        if (c.commitContributionsByRepository.isNotEmpty()) {
                            Spacer(Modifier.height(14.dp))
                            Text(tr("提交最多的仓库"), fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = g.fg)
                            val max = c.commitContributionsByRepository.maxOf { it.contributions.totalCount }
                            c.commitContributionsByRepository.forEach { rc ->
                                val name = rc.repository.nameWithOwner
                                Box(Modifier.clickable {
                                    val (o, r) = name.split('/').let { it[0] to it.getOrElse(1) { "" } }
                                    nav.push(Screen.Repo(o, r))
                                }) {
                                    RatioRow(name, rc.contributions.totalCount, max, g.success, badge = { VisibilityBadge(rc.repository.isPrivate) })
                                }
                            }
                        }
                    }
                }
            }
            state.loader.error != null -> ErrorState(state.loader.error!!, Modifier.fillMaxWidth().height(160.dp)) { state.loader.load() }
            else -> Loading(Modifier.fillMaxWidth().height(140.dp))
        }
    }
}

// ======================= 个人主页 =======================

/** 首页弹窗和自己的资料页共用一个状态，保存和清除时同步取消旧请求。 */
@Composable
internal fun rememberViewerStatus(login: String, deferred: Boolean = false): Loader<UserStatus?> {
    val root = LocalNav.current.root
    val generation = Session.generation
    val status = remember(root, login, generation) {
        @Suppress("UNCHECKED_CAST")
        root.bag.getOrPut("viewer-status:$login:$generation") {
            Loader(root.scope) { force -> UserStatusApi.getStatus(login, isViewer = true, force = force) }
                // 旧缓存没有组织可见范围，不能用于编辑自己的状态。
                .cached(BrowseCache.slot<UserStatus?>(RepoWrite.SOCIAL, "viewer-status-v2:$login"))
        } as Loader<UserStatus?>
    }
    if (!deferred) LaunchedEffect(status) { status.startIfNeeded() }
    return status
}

/** 页面一直打开或离线读取缓存时，过期状态也要按时隐藏。 */
@Composable
internal fun activeStatus(status: UserStatus?): UserStatus? {
    val expiry = remember(status?.expiresAt) {
        runCatching { parseInstant(status?.expiresAt)?.toEpochMilli() }.getOrNull()
    } ?: return status
    var expired by remember(expiry) { mutableStateOf(expiry <= System.currentTimeMillis()) }
    LaunchedEffect(expiry) {
        kotlinx.coroutines.delay(expiry - System.currentTimeMillis())
        expired = true
    }
    return status.takeUnless { expired }
}

@Composable
fun MeScreen() {
    val login = Session.login ?: return
    ProfileContent(login, me = true)
}

@Composable
fun ProfileScreen(login: String) {
    if (login.equals(Session.login, true)) ProfileContent(login, me = false, isSelf = true) else ProfileContent(login, me = false)
}

@Composable
private fun ProfileContent(login: String, me: Boolean, isSelf: Boolean = me) {
    val nav = LocalNav.current
    val entry = LocalEntry.current
    val ctx = rememberCtx()
    val g = Gh.c
    val user = rememberBrowseLoader("user:$login", RepoWrite.SOCIAL) { if (isSelf) GitHub.viewer(it) else GitHub.user(login, it) }
    if (isSelf) com.mobilegh.ui.components.RefreshProfileOnChange(user)
    val u = user.data
    if (u != null && u.type == "Organization") {
        OrgScreen(login)
        return
    }
    val profileReadme = rememberReadmeLoader(login, login)
    val achievements = rememberAchievements(login)
    val contrib = rememberContrib(login)
    val showcase = rememberBrowseLoader(
        "showcase:$login", if (isSelf) MY_SHOWCASE else RepoWrite.SOCIAL,
        cacheKey = "showcase:${if (isSelf) Session.login else login}",
    ) { GitHub.profileShowcase(login, force = it) }
    val editPins = if (isSelf) rememberEditPins(showcase) else null
    val orgs = rememberBrowseLoader("orgs:$login", RepoWrite.SOCIAL) { if (isSelf) GitHub.myOrgs(it) else GitHub.userOrgs(login, it) }
    val userStatus = if (isSelf) rememberViewerStatus(Session.login ?: login)
    else rememberBrowseLoader("status:$login", RepoWrite.SOCIAL) { UserStatusApi.getStatus(login, force = it) }
    val visibleStatus = activeStatus(userStatus.data)
    var showStatusDialog by remember { mutableStateOf(false) }
    val following = if (isSelf) null else rememberBrowseLoader("following:$login", RepoWrite.SOCIAL) { GitHub.isFollowing(login) }
    val blockedState = if (isSelf) null else rememberBrowseLoader("blocked:$login", RepoWrite.SOCIAL) { AccountExtras.isBlocked(login) }
    val followBusy = retain("following-busy:$login") { mutableStateOf(false) }
    fun refreshProfile(fromPull: Boolean = false) {
        user.refresh(fromPull)
        profileReadme.refresh(fromPull)
        contrib.refresh()
        showcase.refreshIfIdle()
        achievements.refreshIfIdle()
        orgs.refreshIfIdle()
        userStatus.refreshIfIdle()
        if (!followBusy.value) following?.refreshIfIdle()
    }
    var showOrgs by remember(login) { mutableStateOf(false) }
    val state = rememberLazyListState()
    val zoom = rememberReadmeZoom(state)
    if (isSelf) {
        OnRepoChanged(RepoWrite.ANY, RepoWrite.ANY, RepoWrite.SOCIAL) { user.refreshSilently() }
        OnRepoChanged(RepoWrite.ANY, RepoWrite.ANY, RepoWrite.REPOS) { user.refreshSilently() }
    }
    if (me) com.mobilegh.nav.OnTabReselect(Tab.Me) { state.fastScrollToTop() }

    Page(
        if (me) tr("我的") else login,
        translationInMenu = !profileReadme.data?.html.isNullOrBlank(),
        back = !me || nav.stack.isNotEmpty(),
        contentWindowInsets = if (me && nav.stack.isEmpty()) WindowInsets(0) else null,
        actions = {
            if (me || isSelf) OcButton(R.drawable.oc_gear, { nav.push(Screen.Settings) }, description = tr("设置"))
            TranslationMoreMenu(
                buildList {
                    add(MenuAction(tr("刷新")) { refreshProfile() })
                    if (canReadPackages(Session.grantedScopes)) add(MenuAction(tr("软件包"), icon = R.drawable.oc_package) { nav.push(Screen.Packages(ProjectOwnerKind.User, login)) })
                    if (canManageBlocks(Session.grantedScopes) && !isSelf && blockedState?.data != null) add(MenuAction(if (blockedState.data == true) tr("解除屏蔽") else tr("屏蔽该用户"), danger = blockedState.data == true) {
                        entry.act({ ctx.toast(it) }) {
                            val willBlock = blockedState.data != true
                            if (willBlock) AccountExtras.block(login) else AccountExtras.unblock(login)
                            blockedState.accept(willBlock)
                            ctx.toast(if (willBlock) tr("已屏蔽此用户") else tr("已解除屏蔽"))
                        }
                    })
                    addLinkActions(ctx, "https://github.com/$login")
                },
            )
        },
    ) { pad ->
        when {
            u == null && user.error != null -> ErrorState(user.error!!, Modifier.padding(pad).fillMaxSize()) { user.load(true) }
            u == null -> Loading(Modifier.padding(pad).fillMaxSize(), Skeleton.Profile)
            else -> RefreshBox(
                user.refreshing || profileReadme.refreshing,
                { refreshProfile(fromPull = true) },
                Modifier.padding(pad),
                user.error ?: profileReadme.error,
            ) {
                RegisterScrollTop(state)
                ScrollbarLazyColumn(Modifier.fillMaxSize().readmeZoomViewport(zoom), state = state, contentPadding = PaddingValues(0.dp).aboveNavigation()) {
                    item { ProfileHeader(
                        u, isSelf, following?.data, following?.error != null,
                        followBusy = followBusy.value,
                        status = visibleStatus,
                        onEditStatus = if (isSelf && !userStatus.loading && userStatus.error == null) ({ showStatusDialog = true }) else null,
                        onRetryStatus = if (isSelf && userStatus.error != null) ({ userStatus.refresh() }) else null,
                        onRetryFollow = { following?.refresh() },
                    ) { on ->
                        if (followBusy.value) return@ProfileHeader
                        followBusy.value = true
                        entry.act(
                            onError = { followBusy.value = false; ctx.toast(it) },
                            onDone = { followBusy.value = false },
                        ) {
                            GitHub.follow(login, on)
                            following?.accept(on)
                            user.refreshSilently()
                        }
                    } }
                    profileReadme.data?.takeIf { it.html.isNotBlank() }?.let { readme ->
                        item(key = "profile-readme") {
                            ProfileReadmeCard(login, readme, zoom)
                        }
                    }
                    val orgList = orgs.data.orEmpty()
                    if (orgList.isNotEmpty()) item(key = "profile-orgs") {
                        SectionTitle(tr("组织")) {
                            SectionActionChip(tr("查看全部")) {
                                when (orgRowTarget(isSelf, orgList.size)) {
                                    OrgRowTarget.MyOrgs -> nav.push(Screen.Orgs)
                                    OrgRowTarget.Single -> nav.push(Screen.Org(orgList.first().login))
                                    OrgRowTarget.List -> showOrgs = true
                                }
                            }
                        }
                        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp)) {
                            orgList.forEach { org ->
                                Box(Modifier.clickable { nav.push(Screen.Org(org.login)) }.minimumInteractiveComponentSize()) {
                                    Avatar(org.avatarUrl, 36.dp, square = true, contentDescription = org.login)
                                }
                            }
                        }
                    }
                    val pins = showcase.data?.items.orEmpty()
                    if (isSelf || pins.isNotEmpty()) {
                        item {
                            SectionTitle(tr("置顶仓库")) {
                                if (editPins != null) EditPinsButton(editPins)
                            }
                            if (pins.isNotEmpty() && showcase.data?.hasPinnedItems == false) PopularReposHint()
                        }
                        items(pins, key = { it.owner.login + "/" + it.name }) { PinnedCard(it) }
                    }
                    item(key = "profile-achievements") { AchievementsStrip(login, achievements.data.orEmpty()) }
                    item { SectionTitle(tr("贡献活动")) { SectionActionChip(text = tr("动态"), tooltip = tr("动态")) { nav.push(Screen.Activity(login)) } } }
                    item { Card(Modifier.padding(horizontal = 16.dp)) { ContributionBody(contrib, full = true) } }
                    item { Spacer(Modifier.height(16.dp)) }
                    if (!isSelf) {
                        item {
                            MenuGroup {
                                MenuRow(R.drawable.oc_star, "Star", g.attention) {
                                    nav.push(Screen.Repos(RepoKind.Starred, login))
                                }
                                MenuRow(R.drawable.oc_code_square, "Gists", g.sponsors, count = u.publicGists) {
                                    nav.push(Screen.Gists(login))
                                }
                                if (canReadProjects(Session.grantedScopes)) MenuRow(R.drawable.oc_table, tr("项目"), g.success) {
                                    nav.push(Screen.Projects(ProjectOwnerKind.User, login))
                                }
                            }
                        }
                    }
                    item { Spacer(Modifier.height(24.dp)) }
                }
            }
        }
    }
    if (showOrgs) GhDialog(tr("组织"), { showOrgs = false }) {
        val list = orgs.data.orEmpty()
        Column {
            if (list.isEmpty()) Text(tr("暂无公开组织"), color = g.fgMuted, fontSize = 13.sp)
            list.forEach { o ->
                Row(
                    Modifier.fillMaxWidth().clickable { showOrgs = false; nav.push(Screen.Org(o.login)) }.padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Avatar(o.avatarUrl, 32.dp, square = true)
                    Spacer(Modifier.width(12.dp))
                    Text(o.login, color = g.fg, fontSize = 15.sp)
                }
            }
        }
    }
    if (showStatusDialog) {
        UserStatusBottomSheet(
            current = visibleStatus,
            onDismiss = { showStatusDialog = false },
            onSaved = { userStatus.accept(it) },
        )
    }
}

/** 其他用户主页的「组织」行去向：自己的组织走组织页，只有一个直接进入，多个或没有则弹出列表 */
enum class OrgRowTarget { MyOrgs, Single, List }

/** 纯逻辑：根据是否本人与组织数量决定组织行的行为 */
fun orgRowTarget(isSelf: Boolean, orgCount: Int): OrgRowTarget = when {
    isSelf -> OrgRowTarget.MyOrgs
    orgCount == 1 -> OrgRowTarget.Single
    else -> OrgRowTarget.List
}

@Composable
private fun ProfileHeader(
    u: User,
    isSelf: Boolean,
    following: Boolean?,
    followFailed: Boolean,
    followBusy: Boolean = false,
    status: UserStatus? = null,
    onEditStatus: (() -> Unit)? = null,
    onRetryStatus: (() -> Unit)? = null,
    onRetryFollow: () -> Unit,
    onFollow: (Boolean) -> Unit,
) {
    val g = Gh.c
    val nav = LocalNav.current
    val ctx = rememberCtx()
    Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (u.avatarUrl.isNotBlank()) {
                Avatar(u.avatarUrl, 76.dp, Modifier.clip(CircleShape).clickable { ImageViewer.open(u.avatarUrl, u.login) }, contentDescription = u.login)
            } else {
                Box(Modifier.size(76.dp).background(g.canvasSubtle, CircleShape), contentAlignment = Alignment.Center) {
                    Text(u.login.take(1).uppercase(), fontSize = 28.sp, fontWeight = FontWeight.SemiBold, color = g.fgMuted)
                }
            }
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                val name = u.name?.trim()?.takeUnless { it.isBlank() || it.equals(u.login, true) }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                    Text(name ?: u.login, fontSize = 22.sp, lineHeight = 27.sp, fontWeight = FontWeight.SemiBold, color = g.fg)
                    if (u.siteAdmin) Pill("Staff", g.done)
                }
                if (name != null) Text("@${u.login}", fontSize = 15.sp, color = g.fgMuted)
                if (status != null && !status.isEmpty) {
                    Spacer(Modifier.height(6.dp))
                    Row(
                        Modifier
                            .border(1.dp, g.border, RoundedCornerShape(16.dp))
                            .background(g.canvasSubtle, RoundedCornerShape(16.dp))
                            .clip(RoundedCornerShape(16.dp))
                            .clickable(enabled = onEditStatus != null) { onEditStatus?.invoke() }
                            .padding(horizontal = 8.dp, vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        if (status.displayEmoji.isNotBlank()) GitHubEmojiIcon(status.displayEmoji, 13.sp)
                        if (!status.message.isNullOrBlank()) StatusMessage(status.message, Modifier.weight(1f, fill = false), 12.sp, maxLines = 2)
                        if (status.indicatesLimitedAvailability) Pill(tr("忙碌"), g.attention)
                    }
                } else if (onRetryStatus != null) {
                    Text(tr("加载失败，点击重试"), Modifier.clickable(onClick = onRetryStatus).padding(vertical = 6.dp),
                        fontSize = 12.sp, color = g.accent)
                } else if (isSelf && onEditStatus != null) {
                    Spacer(Modifier.height(6.dp))
                    Row(
                        Modifier
                            .border(1.dp, g.borderMuted, RoundedCornerShape(16.dp))
                            .clip(RoundedCornerShape(16.dp))
                            .clickable { onEditStatus() }
                            .padding(horizontal = 8.dp, vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Oc(R.drawable.oc_comment, g.fgMuted, 13.dp)
                        Text(tr("设置状态"), fontSize = 12.sp, color = g.fgMuted)
                    }
                }
            }
            if (isSelf) OcButton(R.drawable.oc_pencil, { nav.push(Screen.EditProfile) }, g.fgMuted, description = tr("编辑资料"))
        }
        if (!u.bio.isNullOrBlank()) {
            Spacer(Modifier.height(12.dp))
            MdText(u.bio, fontSize = 15.sp)
        }
        FlowRow(
            Modifier.fillMaxWidth().padding(top = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            val wrap = Int.MAX_VALUE
            u.company?.takeIf { it.isNotBlank() }?.let { IconText(R.drawable.oc_organization, it, maxLines = wrap) }
            u.location?.takeIf { it.isNotBlank() }?.let { IconText(R.drawable.oc_location, it, maxLines = wrap) }
            u.blog?.takeIf { it.isNotBlank() }?.let { blog ->
                val url = if (blog.startsWith("http")) blog else "https://$blog"
                IconText(R.drawable.oc_link, blog, g.accent, Modifier.clickable { openHtmlLink(ctx, nav, url, blog) }, maxLines = wrap)
            }
            u.email?.takeIf { it.isNotBlank() }?.let { IconText(R.drawable.oc_mail, it, g.accent, Modifier.clickable { ctx.copy(it) }, maxLines = wrap) }
            u.twitterUsername?.takeIf { it.isNotBlank() }?.let { IconText(R.drawable.oc_mention, it) }
            u.pronouns?.takeIf { it.isNotBlank() }?.let { IconText(R.drawable.oc_person, it) }
            u.socialAccounts.forEach { social ->
                if (social.url.isNotBlank()) IconText(R.drawable.oc_link, social.provider.ifBlank { social.url }, g.accent, Modifier.clickable { openHtmlLink(ctx, nav, social.url, social.provider) })
            }
        }
        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            val cell = Modifier.weight(1f).clip(RoundedCornerShape(6.dp))
            val divider = Modifier.width(1.dp).height(26.dp).background(g.borderMuted)
            StatCell(fmtCount(u.publicRepos), tr("公开仓库"), cell.clickable { nav.push(Screen.Repos(RepoKind.User, u.login)) })
            Spacer(divider)
            StatCell(fmtCount(u.followers), tr("关注者"), cell.clickable { nav.push(Screen.Users(UserKind.Followers, u.login)) })
            Spacer(divider)
            StatCell(fmtCount(u.following), tr("关注中"), cell.clickable { nav.push(Screen.Users(UserKind.Following, u.login)) })
        }
        ProfileDetailsCard(u, isSelf = isSelf)
        if (!isSelf) {
            Spacer(Modifier.height(12.dp))
            if (following == true) GhButton(tr("取消关注"), Modifier.fillMaxWidth(), enabled = !followBusy) { onFollow(false) }
            // 状态未知时：查询中禁用；查询失败则允许直接关注（PUT 是幂等的，已关注时也只会确认），并提供重试
            else GhButton(tr("关注"), Modifier.fillMaxWidth(), enabled = !followBusy && (following != null || followFailed)) { onFollow(true) }
            if (following == null && followFailed) Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(tr("无法查看关注状态"), Modifier.weight(1f), fontSize = 13.sp, color = g.fgMuted)
                SectionActionChip(tr("重试"), onClick = onRetryFollow)
            }
        }
    }
}

@Composable
private fun ProfileCardHeader(icon: Int, title: String, expanded: Boolean, toggle: () -> Unit, trailing: @Composable () -> Unit = {}) {
    val colors = Gh.c
    val chevronRotation by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = tween(200),
        label = "profile-chevron",
    )
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(onClick = toggle).padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Oc(icon, colors.fgMuted, 16.dp)
        Text(title, Modifier.weight(1f), fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = colors.fg,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
        trailing()
        Oc(R.drawable.oc_chevron_down, colors.fgMuted, 16.dp, Modifier.graphicsLayer { rotationZ = chevronRotation },
            contentDescription = if (expanded) tr("收起") else tr("展开"))
    }
}

@Composable
internal fun ProfileDetailsCard(u: User, isSelf: Boolean, initiallyExpanded: Boolean = false) {
    val g = Gh.c
    val ctx = rememberCtx()
    var expanded by rememberSaveable("profile-details:${u.login}:$initiallyExpanded") { mutableStateOf(initiallyExpanded) }
    val days = remember(u.createdAt) { registrationDays(u.createdAt) }
    val span = remember(days) { days?.let(::fmtRegistrationSpan) }
    val createdDate = remember(u.createdAt) { fmtDate(u.createdAt) }
    val updatedDate = remember(u.updatedAt) { fmtDate(u.updatedAt) }
    Card(Modifier.fillMaxWidth()) {
        Column {
            ProfileCardHeader(R.drawable.oc_info, tr("详细信息"), expanded, { expanded = !expanded }) {
                if (!expanded && days != null) Text(trf("已注册 {0} 天", days), color = g.fgMuted, fontSize = 12.sp)
            }
            AnimatedVisibility(
                visible = expanded,
                enter = fadeIn(tween(180)) + expandVertically(tween(220)),
                exit = fadeOut(tween(150)) + shrinkVertically(tween(200)),
            ) {
                Column(Modifier.fillMaxWidth()) {
                    HDivider()
                    Column(Modifier.padding(horizontal = 12.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        // 顶部三格概览卡片：注册天数 / 公开仓库 / 公开 Gist（等高对齐）
                        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            ProfileMetricTile(
                                label = tr("已加入 GitHub"),
                                value = days?.let { trf("{0} 天", it) } ?: "-",
                                hint = span,
                                accent = true,
                                modifier = Modifier.weight(1f).fillMaxHeight(),
                            )
                            ProfileMetricTile(
                                label = tr("公开仓库"),
                                value = fmtCount(u.publicRepos),
                                modifier = Modifier.weight(1f).fillMaxHeight(),
                            )
                            ProfileMetricTile(
                                label = tr("公开 Gist"),
                                value = fmtCount(u.publicGists),
                                hint = if (isSelf && (u.privateGists ?: 0) > 0) trf("+{0} 私有", u.privateGists!!) else null,
                                modifier = Modifier.weight(1f).fillMaxHeight(),
                            )
                        }
                        // 结构化键值明细（ID 支持一键复制）
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(6.dp))
                                .background(g.canvasSubtle)
                                .border(1.dp, g.borderMuted.copy(alpha = 0.7f), RoundedCornerShape(6.dp))
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(7.dp),
                        ) {
                            if (createdDate.isNotEmpty()) {
                                ProfileDetailRow(R.drawable.oc_calendar, tr("注册时间"), createdDate)
                            }
                            if (updatedDate.isNotEmpty()) {
                                ProfileDetailRow(R.drawable.oc_clock, tr("最近更新"), updatedDate)
                            }
                            if (u.id > 0L) {
                                ProfileDetailRow(
                                    R.drawable.oc_key,
                                    tr("数字 ID"),
                                    u.id.toString(),
                                    mono = true,
                                    onCopy = { ctx.copy(u.id.toString(), tr("已复制数字 ID")) },
                                )
                            }
                            u.nodeId?.takeIf { it.isNotBlank() }?.let { nid ->
                                ProfileDetailRow(
                                    R.drawable.oc_code,
                                    "Node ID",
                                    nid,
                                    mono = true,
                                    onCopy = { ctx.copy(nid, tr("已复制 Node ID")) },
                                )
                            }
                            Row(
                                Modifier.fillMaxWidth().padding(vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                com.mobilegh.ui.components.Oc(R.drawable.oc_people, g.fgMuted, 13.dp)
                                Spacer(Modifier.width(7.dp))
                                Text(tr("账号类型"), fontSize = 12.sp, color = g.fgMuted, modifier = Modifier.width(68.dp), maxLines = 1)
                                Row(
                                    Modifier.weight(1f),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Text(
                                        if (u.type == "Organization") tr("组织") else tr("个人用户"),
                                        fontSize = 12.5.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = g.fg,
                                    )
                                    if (u.siteAdmin) Pill("GitHub Staff", g.done)
                                    if (u.hireable == true) Pill(tr("接受工作机会"), g.success)
                                }
                            }
                            if (isSelf) {
                                val owned = u.ownedPrivateRepos
                                val total = u.totalPrivateRepos
                                if (owned != null || total != null) {
                                    val counts = when {
                                        owned == null -> total.toString()
                                        total == null -> trf("自己拥有 {0} 个", owned)
                                        else -> trf("共 {1} 个，其中 {0} 个归你所有", owned, total)
                                    }
                                    ProfileDetailRow(R.drawable.oc_repo, tr("私有仓库"), counts)
                                }
                                u.plan?.name?.takeIf { it.isNotBlank() }?.let { plan ->
                                    ProfileDetailRow(R.drawable.oc_star, tr("套餐"), plan)
                                }
                                u.diskUsage?.let { kb ->
                                    ProfileDetailRow(R.drawable.oc_repo, tr("磁盘占用"), fmtSize(kb * 1024))
                                }
                                u.twoFactorAuthentication?.let { twoFa ->
                                    ProfileDetailRow(R.drawable.oc_info, tr("两步验证"), if (twoFa) tr("已开启") else tr("未开启"))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ProfileMetricTile(
    label: String,
    value: String,
    hint: String? = null,
    accent: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val g = Gh.c
    Column(
        modifier
            .clip(RoundedCornerShape(6.dp))
            .background(if (accent) g.accent.copy(alpha = 0.08f) else g.canvasSubtle)
            .border(1.dp, if (accent) g.accent.copy(alpha = 0.25f) else g.borderMuted.copy(alpha = 0.7f), RoundedCornerShape(6.dp))
            .padding(horizontal = 10.dp, vertical = 8.dp),
    ) {
        Text(label, fontSize = 11.sp, color = g.fgMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(3.dp))
        Text(value, fontSize = 15.sp, fontWeight = FontWeight.Bold, color = if (accent) g.accent else g.fg, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (!hint.isNullOrBlank()) {
            Spacer(Modifier.height(1.dp))
            Text(hint, fontSize = 10.5.sp, color = g.fgMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun ProfileDetailRow(
    icon: Int,
    label: String,
    value: String,
    mono: Boolean = false,
    onCopy: (() -> Unit)? = null,
) {
    val g = Gh.c
    Row(
        Modifier
            .fillMaxWidth()
            .then(if (onCopy != null) Modifier.clip(RoundedCornerShape(6.dp)).clickable(onClick = onCopy) else Modifier)
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        com.mobilegh.ui.components.Oc(icon, g.fgMuted, 13.dp)
        Spacer(Modifier.width(7.dp))
        Text(label, fontSize = 12.sp, color = g.fgMuted, modifier = Modifier.width(84.dp))
        Text(
            value,
            fontSize = 12.5.sp,
            fontFamily = if (mono) FontFamily.Monospace else FontFamily.Default,
            fontWeight = FontWeight.Medium,
            color = g.fg,
            modifier = Modifier.weight(1f),
        )
        if (onCopy != null) {
            Spacer(Modifier.width(6.dp))
            com.mobilegh.ui.components.Oc(R.drawable.oc_copy, g.accent, 13.dp)
        }
    }
}

@Composable
private fun PinnedCard(p: PinnedRepo) {
    val g = Gh.c
    val nav = LocalNav.current
    Card(Modifier.padding(horizontal = 16.dp, vertical = 5.dp).clickable { nav.push(Screen.Repo(p.owner.login, p.name)) }) {
        Column(Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                com.mobilegh.ui.components.Oc(R.drawable.oc_repo, g.fgMuted)
                Spacer(Modifier.width(6.dp))
                Text(p.name, color = g.fg, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, modifier = Modifier.weight(1f, false), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.width(6.dp))
                com.mobilegh.ui.components.VisibilityBadge(p.isPrivate)
            }
            if (!p.description.isNullOrBlank()) {
                Spacer(Modifier.height(6.dp))
                MdText(p.description, fontSize = 13.sp, color = g.fgMuted, maxLines = 2)
            }
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                p.primaryLanguage?.let {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        LangDot(it.name, it.color)
                        Spacer(Modifier.width(4.dp))
                        Text(it.name, fontSize = 12.sp, color = g.fgMuted)
                    }
                }
                IconText(R.drawable.oc_star, fmtCount(p.stargazerCount))
                IconText(R.drawable.oc_repo_forked, fmtCount(p.forkCount))
            }
        }
    }
}

// ======================= 组织 =======================

@Composable
fun OrgScreen(login: String) {
    val g = Gh.c
    val nav = LocalNav.current
    val ctx = rememberCtx()
    val scope = rememberCoroutineScope()
    var showInvitations by remember { mutableStateOf(false) }
    val org = rememberBrowseLoader("org:$login", RepoWrite.REPOS) { GitHub.org(login, it) }
    val orgShowcase = rememberBrowseLoader("org-showcase:$login", RepoWrite.SOCIAL) { GitHub.profileShowcase(login, force = it) }
    val membership = rememberLoader("org-membership:$login") { GitHub.orgMembership(login) }
    val isAdmin = membership.data?.let { it.role.equals("admin", true) && it.state.equals("active", true) } == true
    val publicMember = if (Session.login != null) rememberLoader("org-public-member:$login") { AccountExtras.isPublicMember(login, Session.login!!) } else null
    val invitations = if (isAdmin) rememberLoader("org-invitations:$login") { AccountExtras.orgInvitations(login, it) } else null
    var sort by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableIntStateOf(0) }
    val sorts = listOf("pushed" to tr("最近推送"), "updated" to tr("最近更新"), "full_name" to tr("名称"), "created" to tr("创建时间"))
    val apiSort = sorts[sort].first
    val repos = rememberBrowsePager("orgrepos:$login:$apiSort", RepoWrite.REPOS) { page, force -> GitHub.orgRepos(login, apiSort, page, force) }
    OnRepoChanged(login, RepoWrite.ANY, RepoWrite.REPOS) { org.refreshSilently() }
    OnRepoChanged(RepoWrite.ANY, RepoWrite.ANY, RepoWrite.REPOS) {
        if (repos.items.isNotEmpty()) repos.refreshSilently() else repos.refresh()
    }
    val state = rememberLazyListState()
    Page(
        org.data?.name ?: login, subtitle = tr("组织"),
        actions = {
            MoreMenu(buildList {
                if (isAdmin) add(MenuAction(tr("编辑组织信息")) { nav.push(Screen.EditOrg(login)) })
                if (isAdmin) add(MenuAction(tr("组织邀请"), icon = R.drawable.oc_mail) { showInvitations = true })
                if (publicMember?.data != null && Session.login != null) add(MenuAction(if (publicMember.data == true) tr("隐藏我的组织成员身份") else tr("公开我的组织成员身份")) {
                    val makePublic = publicMember.data != true
                    scope.launch { runCatching { if (makePublic) AccountExtras.publicizeMembership(login, Session.login!!) else AccountExtras.concealMembership(login, Session.login!!) }.onSuccess { publicMember.accept(makePublic) }.onFailure { ctx.toast(it.message ?: tr("操作失败")) } }
                })
                add(MenuAction(tr("团队"), icon = R.drawable.oc_people) { nav.push(Screen.OrgTeams(login)) })
                add(MenuAction(tr("成员")) { nav.push(Screen.Users(UserKind.Members, login)) })
                if (canReadProjects(Session.grantedScopes)) add(MenuAction(tr("项目")) { nav.push(Screen.Projects(ProjectOwnerKind.Org, login)) })
                if (canReadPackages(Session.grantedScopes)) add(MenuAction(tr("软件包"), icon = R.drawable.oc_package) { nav.push(Screen.Packages(ProjectOwnerKind.Org, login)) })
                addLinkActions(ctx, "https://github.com/orgs/$login")
            })
        },
    ) { pad ->
        PagedList(repos, Modifier.padding(pad), state = state, itemKey = { it.id }, empty = tr("没有可见的仓库"), onRefresh = { org.refreshIfIdle(); orgShowcase.refreshIfIdle() }, header = {
            item {
                val o = org.data
                Column(Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            Modifier.clip(RoundedCornerShape(12.dp))
                                .then(if (isAdmin) Modifier.clickable { nav.push(Screen.EditOrg(login)) } else Modifier),
                        ) {
                            Avatar(o?.avatarUrl, 60.dp, square = true)
                        }
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(o?.name ?: login, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, color = g.fg)
                                if (o?.isVerified == true) { Spacer(Modifier.width(6.dp)); Pill(tr("已验证"), g.success) }
                            }
                            Text(login, color = g.fgMuted, fontSize = 14.sp)
                        }
                    }
                    o?.description?.takeIf { it.isNotBlank() }?.let { Spacer(Modifier.height(10.dp)); MdText(it, fontSize = 14.sp) }
                    Spacer(Modifier.height(8.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        // 同一行放两个长文本时，窄屏下都会被挤成省略号；改为各占一行并允许折行
                        o?.location?.takeIf { it.isNotBlank() }?.let { IconText(R.drawable.oc_location, it, maxLines = Int.MAX_VALUE) }
                        o?.blog?.takeIf { it.isNotBlank() }?.let { b ->
                            val u = if (b.startsWith("http")) b else "https://$b"
                            IconText(R.drawable.oc_link, b, g.accent, Modifier.clickable { openHtmlLink(ctx, nav, u, b) }, maxLines = Int.MAX_VALUE)
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        GhButton(tr("成员"), icon = R.drawable.oc_people) { nav.push(Screen.Users(UserKind.Members, login)) }
                        if (isAdmin) {
                            GhButton(tr("编辑组织"), icon = R.drawable.oc_pencil) { nav.push(Screen.EditOrg(login)) }
                        }
                        o?.let { IconText(R.drawable.oc_repo, trf("{0} 个仓库", fmtCount(it.publicRepos + (it.totalPrivateRepos ?: 0)))) }
                    }
                }
                MenuGroup(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp)) {
                    MenuRow(R.drawable.oc_people, tr("团队"), g.accent) { nav.push(Screen.OrgTeams(login)) }
                    if (canReadProjects(Session.grantedScopes)) MenuRow(R.drawable.oc_table, tr("项目"), g.success) { nav.push(Screen.Projects(ProjectOwnerKind.Org, login)) }
                }
                val orgPins = orgShowcase.data?.items.orEmpty()
                if (orgPins.isNotEmpty()) {
                    SectionTitle(tr("置顶仓库"))
                    orgPins.forEach { PinnedCard(it) }
                    Spacer(Modifier.height(6.dp))
                }
                HDivider()
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(tr("仓库"), fontWeight = FontWeight.SemiBold, color = g.fg, modifier = Modifier.weight(1f))
                    com.mobilegh.ui.components.Dropdown(sorts[sort].second, sorts.map { it.second }, { sort = it })
                }
                HDivider()
            }
        }, boxed = true, skeleton = Skeleton.Repo) { RepoItem(it, showOwner = false) }
    }
    if (showInvitations && isAdmin) GhDialog(tr("组织邀请"), { showInvitations = false }) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            invitations?.data.orEmpty().forEach { invitation ->
                Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(invitation.login ?: invitation.email.orEmpty(), Modifier.weight(1f), color = g.fg)
                    com.mobilegh.ui.components.OcButton(R.drawable.oc_x, {
                        scope.launch { runCatching { AccountExtras.deleteOrgInvitation(login, invitation.id) }.onSuccess { invitations?.load(true) }.onFailure { ctx.toast(it.message ?: tr("操作失败")) } }
                    }, description = trf("撤回发给 {0} 的邀请", invitation.login ?: invitation.email.orEmpty()))
                }
            }
            if (invitations?.data.orEmpty().isEmpty()) {
                when {
                    invitations?.loading == true -> Loading(Modifier.fillMaxWidth().height(80.dp))
                    invitations?.error != null -> com.mobilegh.ui.components.InlineError(invitations.error!!) { invitations.load(true) }
                    else -> Text(tr("没有待处理的邀请"), color = g.fgMuted)
                }
            }
        }
    }
}

// ======================= 用户列表 / 动态 =======================

internal fun userMatchesQuery(user: User, query: String): Boolean {
    val q = query.trim().removePrefix("@")
    if (q.isEmpty()) return true
    return user.login.contains(q, ignoreCase = true) ||
        user.name?.contains(q, ignoreCase = true) == true ||
        user.bio?.contains(q, ignoreCase = true) == true ||
        user.company?.contains(q, ignoreCase = true) == true ||
        user.location?.contains(q, ignoreCase = true) == true
}

@Composable
fun UsersScreen(kind: UserKind, a: String, b: String) {
    val title = when (kind) {
        UserKind.Followers -> tr("关注者")
        UserKind.Following -> tr("关注中")
        UserKind.Stargazers -> tr("Star 了此仓库的人")
        UserKind.Watchers -> tr("订阅此仓库的人")
        UserKind.Contributors -> return ContributorsScreen(a, b)
        UserKind.Members -> tr("成员")
    }
    val key = "users:$kind:$a:$b"
    val group = if (kind == UserKind.Stargazers) repoGroup(a, b, RepoWrite.STARS) else RepoWrite.SOCIAL
    val pager = if (kind == UserKind.Watchers) rememberBrowsePager(key, group, fetchAfter = { cursor, force ->
        val result = GitHub.watchers(a, b, cursor, force)
        PagerPage(result.users, hasMore = result.nextCursor != null, metadata = PageMetadata(nextCursor = result.nextCursor))
    }) else rememberBrowsePager(key, group, fetchPage = { page, force ->
        when (kind) {
            UserKind.Stargazers -> when (val result = GitHub.stargazers(a, b, page, force)) {
                is StargazerPage.Visible -> PagerPage(result.users)
                is StargazerPage.Restricted -> PagerPage(emptyList(), hasMore = false, metadata = PageMetadata(restrictedCount = result.count))
            }
            UserKind.Watchers -> error("Cursor required")
            UserKind.Followers -> PagerPage(GitHub.followers(a, page, force))
            UserKind.Following -> PagerPage(GitHub.following(a, page, force))
            UserKind.Contributors -> error("Dedicated contributor screen")
            UserKind.Members -> PagerPage(GitHub.orgMembers(a, page, force))
        }
    })
    val state = rememberLazyListState()
    var query by rememberSaveable(key) { mutableStateOf("") }
    val searching = query.isNotBlank()
    val focus = LocalFocusManager.current
    var autoPages by rememberSaveable(key, query) { mutableIntStateOf(0) }
    val matchCount = remember(pager.contentVersion, query) {
        if (!searching) 0 else pager.items.count { userMatchesQuery(it, query) }
    }
    LaunchedEffect(pager, query, matchCount, pager.successVersion, pager.canLoadMore, pager.error) {
        if (!searching || !pager.canLoadMore || pager.error != null || matchCount >= 10 || autoPages >= 4) return@LaunchedEffect
        delay(250)
        if (pager.canLoadMore && pager.error == null) {
            autoPages++
            pager.loadMore()
        }
    }
    var prevQuery by remember { mutableStateOf(query) }
    LaunchedEffect(query) {
        if (prevQuery != query) {
            prevQuery = query
            state.scrollToItem(0)
        }
    }
    when (kind) {
        UserKind.Followers, UserKind.Following -> OnRepoChanged(RepoWrite.ANY, RepoWrite.ANY, RepoWrite.SOCIAL) {
            if (pager.items.isNotEmpty()) pager.refreshSilently() else pager.refresh()
        }
        UserKind.Stargazers -> OnRepoChanged(a, b, RepoWrite.STARS) {
            if (pager.items.isNotEmpty()) pager.refreshSilently() else pager.refresh()
        }
        else -> Unit
    }
    com.mobilegh.nav.OnReturnSilentRefresh(
        key = key,
        minIntervalMs = 4_000L,
        canRefresh = { pager.loadedOnce && !pager.loading && !pager.silentRefreshing && !pager.refreshing },
    ) {
        if (pager.items.isNotEmpty()) pager.refreshSilently() else pager.refresh()
    }
    Page(title, subtitle = if (b.isNotEmpty()) "$a/$b" else a) { pad ->
        val restriction = pager.metadata.restrictedCount
        if (restriction != null) {
            val count = trf("{0} Star", fmtCount(restriction))
            EmptyState(
                "$count\n\n${tr("只有仓库管理员和协作者能在 GitHub 上查看这份名单。")}",
                R.drawable.oc_lock,
                Modifier.fillMaxSize().padding(pad),
            )
        } else {
            val empty = when (kind) {
                UserKind.Watchers -> tr("还没有人订阅这个仓库")
                UserKind.Stargazers -> tr("还没有人 Star 这个仓库")
                else -> tr("暂无内容")
            }
            Column(Modifier.padding(pad).fillMaxSize()) {
                CompactSearchField(
                    query, { query = it }, tr("搜索用户名或姓名"),
                    Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    onSearch = { focus.clearFocus() },
                ) {
                    if (query.isNotEmpty()) FieldAction(R.drawable.oc_x, tr("清空搜索")) { query = "" }
                }
                HDivider()
                PagedList(
                    pager,
                    Modifier.weight(1f).fillMaxWidth(),
                    state = state,
                    empty = empty,
                    emptyIcon = R.drawable.oc_people,
                    emptyAction = if (searching) tr("清空搜索") else tr("刷新"),
                    onEmptyAction = if (searching) ({ query = "" }) else null,
                    autoLoad = !searching,
                    itemFilter = if (searching) ({ userMatchesQuery(it, query) }) else null,
                    filteredEmpty = tr("已加载的用户中没有匹配结果"),
                    itemKey = { user -> if (kind == UserKind.Watchers) user.login else user.id },
                    boxed = true,
                    skeleton = Skeleton.User,
                ) { user ->
                    UserItem(user, subtitle = user.contributions?.let { trf("{0} 次提交", it) })
                }
            }
        }
    }
}

@Composable
fun ActivityScreen(login: String) {
    val pager = rememberBrowsePager("events:$login", "events") { p, f -> GitHub.userEvents(login, p, f) }
    var cat by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(com.mobilegh.ui.components.EventCat.All) }
    val state = rememberLazyListState()
    Page(
        tr("动态"),
        subtitle = login,
        actions = {
            Dropdown(
                label = cat.label,
                options = EventCat.filterOptions.map { it.label },
                onSelect = { cat = EventCat.filterOptions[it] },
                active = cat != EventCat.All,
            )
        },
    ) { pad ->
        PagedList(
            pager, Modifier.padding(pad), state = state, empty = tr("最近 90 天没有动态"),
            itemKey = { it.id },
            // 按发生时间倒序严格排列；没有时间的事件放到最后
            itemSort = compareByDescending<Event> { parseInstant(it.createdAt)?.toEpochMilli() ?: Long.MIN_VALUE },
            // 非「全部」分类是本地过滤：关闭自动翻页，避免稀有分类连续拉取空页；底部保留「加载更多」
            autoLoad = cat == com.mobilegh.ui.components.EventCat.All,
            itemFilter = { cat == com.mobilegh.ui.components.EventCat.All || com.mobilegh.ui.components.eventCat(it) == cat },
            skeleton = Skeleton.Issue,
        ) { EventItem(it) }
    }
}

@Composable
private fun ProfileReadmeCard(login: String, readme: LoadedReadme, zoom: ReadmeZoomState) {
    val g = Gh.c
    val baseUrl = remember(login, readme) { readmeBaseUrl(login, login, "HEAD", readme.html, readme.path) }
    var expanded by rememberSaveable(login) { mutableStateOf(true) }
    Card(
        Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
    ) {
        Column {
            ProfileCardHeader(R.drawable.oc_book, "$login / README.md", expanded, { expanded = !expanded }) {
                if (expanded && zoom.scale > 1.02f) {
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(12.dp))
                            .background(g.accent.copy(alpha = 0.12f))
                            .clickable(onClick = zoom::reset)
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Oc(R.drawable.oc_sync, g.accent, 12.dp)
                        Text(
                            text = "${(zoom.scale * 100).toInt()}%  " + tr("还原"),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = g.accent,
                        )
                    }
                }
            }
            if (expanded) {
                HDivider()
                ReadmeChunkZoomBox(zoom, "profile-readme", Modifier.padding(14.dp)) {
                    HtmlView(readme.html, baseUrl = baseUrl, linkedImagesOpenLink = true)
                }
            }
        }
    }
}
