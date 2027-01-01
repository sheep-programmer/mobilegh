package com.mobilegh.ui.screens

import androidx.annotation.DrawableRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.IconButton
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.mobilegh.R
import com.mobilegh.data.Achievement
import com.mobilegh.data.BuiltinShortcut
import com.mobilegh.data.FavoriteRepo
import com.mobilegh.data.GitHubStarList
import com.mobilegh.data.HomeLayout
import com.mobilegh.data.HomePrefs
import com.mobilegh.data.PinnedRepo
import com.mobilegh.data.SavedSearch
import com.mobilegh.data.Session
import com.mobilegh.data.User
import com.mobilegh.data.UserStatus
import com.mobilegh.i18n.tr
import com.mobilegh.i18n.trc
import com.mobilegh.i18n.trf
import com.mobilegh.nav.LocalNav
import com.mobilegh.nav.Screen
import com.mobilegh.nav.Tab
import com.mobilegh.nav.UserKind
import com.mobilegh.nav.friendly
import com.mobilegh.ui.components.IconTile
import com.mobilegh.ui.components.Avatar
import com.mobilegh.ui.components.ButtonRowAdaptive
import com.mobilegh.ui.components.CardDropdownMenu
import com.mobilegh.ui.components.GitHubEmojiIcon
import com.mobilegh.ui.components.GhButton
import com.mobilegh.ui.components.GhDialog
import com.mobilegh.ui.components.GhTooltip
import com.mobilegh.ui.components.IconText
import com.mobilegh.ui.components.LangDot
import com.mobilegh.ui.components.MenuAction
import com.mobilegh.ui.components.NetImage
import com.mobilegh.ui.components.Oc
import com.mobilegh.ui.components.OcButton
import com.mobilegh.ui.components.Pill
import com.mobilegh.ui.components.StatusMessage
import com.mobilegh.ui.components.SectionActionChip
import com.mobilegh.ui.components.VisibilityBadge
import com.mobilegh.ui.components.fmtCount
import com.mobilegh.ui.components.offerUndo
import com.mobilegh.ui.components.rememberCtx
import com.mobilegh.ui.components.rememberDampedFlingBehavior
import com.mobilegh.ui.components.rememberTick
import com.mobilegh.ui.components.toast
import com.mobilegh.ui.components.verticalScrollWithBar
import com.mobilegh.ui.theme.Dimens
import com.mobilegh.ui.theme.Gh
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

private val homeCardShape = RoundedCornerShape(Dimens.cardRadius)

@Composable
internal fun Modifier.homeCard(background: Color = Gh.c.canvas, outline: Color = Gh.c.borderMuted): Modifier =
    clip(homeCardShape).background(background).border(1.dp, outline, homeCardShape)

internal fun Modifier.homeClickable(label: String? = null, onClick: () -> Unit): Modifier =
    clickable(interactionSource = null, indication = ripple(), role = Role.Button, onClickLabel = label, onClick = onClick)

@Composable
internal fun HomeSectionHeader(title: String, actions: @Composable () -> Unit) {
    FlowRow(
        Modifier.fillMaxWidth().padding(start = Dimens.pagePadding, end = Dimens.pagePadding, top = 16.dp, bottom = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalArrangement = Arrangement.spacedBy(8.dp),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            title, Modifier.padding(end = 12.dp).semantics { heading() },
            fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold, color = Gh.c.fg,
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) { actions() }
    }
}

@Composable
private fun HomeIdentity(login: String, user: User?, avatar: String?, trailing: @Composable () -> Unit) {
    val colors = Gh.c
    val name = user?.name?.takeIf { it.isNotBlank() && !it.equals(login, ignoreCase = true) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Avatar(user?.avatarUrl?.ifBlank { null } ?: avatar, 48.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                name ?: "@$login", fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold,
                color = colors.fg, maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
            if (name != null) {
                Text("@$login", fontSize = 13.sp, lineHeight = 18.sp, color = colors.fgMuted, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
        trailing()
    }
}

@Composable
private fun HomeStatus(status: UserStatus?, onSetStatus: (() -> Unit)?) {
    val colors = Gh.c
    val busy = status?.indicatesLimitedAvailability == true
    val hasStatus = status != null && !status.isEmpty
    if (!hasStatus && onSetStatus == null) return
    val action = tr("设置状态")
    val clickable = if (onSetStatus == null) Modifier else Modifier.homeClickable(action, onSetStatus)
    Row(
        Modifier.fillMaxWidth().homeCard(colors.canvasSubtle).then(clickable)
            .heightIn(min = 48.dp).padding(horizontal = Dimens.cardPadding, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        val emoji = status?.displayEmoji.orEmpty()
        if (emoji.isNotBlank()) GitHubEmojiIcon(emoji, 16.sp)
        else Oc(R.drawable.oc_comment, colors.fgMuted, 16.dp)
        val message = status?.message
        when {
            !hasStatus -> Text(action, Modifier.weight(1f), fontSize = 14.sp, color = colors.fgMuted)
            !message.isNullOrBlank() -> StatusMessage(message, Modifier.weight(1f), 14.sp, maxLines = 3, lineHeight = 20.sp)
            else -> Spacer(Modifier.weight(1f))
        }
        if (busy) Pill(tr("忙碌"), colors.attention)
        if (onSetStatus != null) Oc(if (hasStatus) R.drawable.oc_pencil else R.drawable.oc_plus, colors.fgMuted, 16.dp)
    }
}

/** 首页顶部的个人信息条，点击进入「我的」 */
@Composable
fun HomeProfile(
    login: String,
    user: User?,
    avatar: String?,
    status: UserStatus? = null,
    onSetStatus: (() -> Unit)? = null,
    onClick: () -> Unit,
) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = Dimens.pagePadding, vertical = Dimens.cardPadding),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.fillMaxWidth().homeClickable(onClick = onClick)) {
            HomeIdentity(login, user, avatar) {
                Oc(R.drawable.oc_chevron_right, Gh.c.fgMuted, 16.dp)
            }
            if (user != null) {
                Spacer(Modifier.height(8.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    HomeStat(fmtCount(user.publicRepos + (user.ownedPrivateRepos ?: 0)), tr("仓库"))
                    HomeStat(fmtCount(user.followers), tr("关注者"))
                    HomeStat(fmtCount(user.following), tr("关注中"))
                    if (user.publicGists > 0) {
                        HomeStat(fmtCount(user.publicGists), "Gists")
                    }
                }
            }
        }
        HomeStatus(status, onSetStatus)
    }
}

@Composable
private fun HomeStat(value: String, label: String) {
    val g = Gh.c
    Row(verticalAlignment = Alignment.Bottom) {
        Text(value, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = g.fg)
        Spacer(Modifier.width(4.dp))
        Text(label, fontSize = 13.sp, color = g.fgMuted)
    }
}

/** id 对应 [BuiltinShortcut.id] 或保存的搜索的 slot id，用于按用户布局排序 */
data class HomeShortcut(
    @get:DrawableRes val icon: Int, val label: String, val color: Color, val onClick: () -> Unit, val id: String = label,
    /** 非空时在图标右上角显示角标（与 GitHub 标签页的计数一致），标签文字保持干净 */
    val count: Int? = null,
    val unavailable: String? = null,
    val minimumCount: Int? = null,
)

/** 首页默认的入口；颜色取自 Primer，暗色模式用对应的亮色版本 */
@Composable
fun homeShortcuts(
    onActivity: () -> Unit = {},
    onIssues: () -> Unit = {},
    onPulls: () -> Unit = {},
    onRepos: () -> Unit = {},
    onOrgs: () -> Unit = {},
    onStars: () -> Unit = {},
    onLists: () -> Unit = {},
    onGists: () -> Unit = {},
    onRecent: () -> Unit = {},
    onFavorites: () -> Unit = {},
    onSaved: () -> Unit = {},
    onProjects: () -> Unit = {},
    onDrafts: () -> Unit = {},
    onSettings: () -> Unit = {},
    onInvitations: () -> Unit = {},
    invitationsCount: Int? = null,
    onCodespaces: () -> Unit = {},
    onMarketplace: () -> Unit = {},
): List<HomeShortcut> {
    val g = Gh.c
    return listOf(
        HomeShortcut(R.drawable.oc_pulse, tr("动态"), g.accent, onActivity, BuiltinShortcut.Activity.id),
        HomeShortcut(R.drawable.oc_issue_opened, "Issues", g.success, onIssues, BuiltinShortcut.Issues.id),
        HomeShortcut(R.drawable.oc_git_pull_request, "Pull Requests", g.accent, onPulls, BuiltinShortcut.Pulls.id),
        HomeShortcut(R.drawable.oc_bookmark, tr("收藏夹"), g.severe, onFavorites, BuiltinShortcut.Favorites.id),
        HomeShortcut(R.drawable.oc_bookmark_fill, tr("稍后阅读"), g.accent, onSaved, BuiltinShortcut.Saved.id, count = com.mobilegh.data.SavedItems.count().takeIf { it > 0 }),
        HomeShortcut(R.drawable.oc_repo, trc("仓库", "shortcut"), g.fgMuted, onRepos, BuiltinShortcut.Repos.id),
        HomeShortcut(R.drawable.oc_organization, trc("组织", "shortcut"), g.severe, onOrgs, BuiltinShortcut.Orgs.id),
        HomeShortcut(R.drawable.oc_star_fill, tr("已 Star"), g.attention, onStars, BuiltinShortcut.Stars.id),
        HomeShortcut(R.drawable.oc_checklist, tr("Star 列表"), g.done, onLists, BuiltinShortcut.Lists.id),
        HomeShortcut(R.drawable.oc_code_square, "Gists", g.sponsors, onGists, BuiltinShortcut.Gists.id),
        HomeShortcut(R.drawable.oc_history, tr("最近浏览"), g.accent, onRecent, BuiltinShortcut.Recent.id),
        HomeShortcut(R.drawable.oc_table, tr("项目"), g.success, onProjects, BuiltinShortcut.Projects.id),
        HomeShortcut(R.drawable.oc_pencil, tr("草稿"), g.attention, onDrafts, BuiltinShortcut.Drafts.id),
        HomeShortcut(R.drawable.oc_gear, tr("设置"), g.fgMuted, onSettings, BuiltinShortcut.Settings.id),
        HomeShortcut(R.drawable.oc_mail, tr("待处理邀请"), g.done, onInvitations, BuiltinShortcut.Invitations.id, count = invitationsCount),
        HomeShortcut(R.drawable.oc_code_square, "Codespaces", g.accent, onCodespaces, BuiltinShortcut.Codespaces.id),
        HomeShortcut(R.drawable.oc_apps, "Marketplace", g.done, onMarketplace, BuiltinShortcut.Marketplace.id),
    )
}

/** 顶栏头像弹出的个人信息悬浮窗：展示头像、状态、仓库数、关注者、关注中等核心数据 */
@Composable
fun HomeProfileDialog(
    login: String,
    user: User?,
    avatar: String?,
    status: UserStatus? = null,
    loadingStatus: Boolean = false,
    onRetryStatus: (() -> Unit)? = null,
    onSetStatus: () -> Unit,
    onViewProfile: () -> Unit,
    onDismiss: () -> Unit,
) {
    val g = Gh.c
    val nav = LocalNav.current

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier.padding(Dimens.pagePadding).widthIn(max = 440.dp).fillMaxWidth(),
            shape = homeCardShape,
            border = BorderStroke(1.dp, g.borderMuted),
            color = g.canvas,
        ) {
            Column(
                Modifier.verticalScrollWithBar().padding(Dimens.cardPadding),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                HomeIdentity(login, user, avatar) {
                    OcButton(R.drawable.oc_x, onDismiss, g.fgMuted, description = tr("关闭"))
                }
                if (loadingStatus) {
                    com.mobilegh.ui.components.Loading(Modifier.fillMaxWidth().heightIn(min = 48.dp, max = 48.dp))
                } else if (onRetryStatus != null) {
                    GhButton(tr("加载失败，点击重试"), Modifier.fillMaxWidth(), onClick = onRetryStatus)
                } else HomeStatus(status) {
                    onDismiss()
                    onSetStatus()
                }
                ButtonRowAdaptive {
                    DialogStat(user?.let { it.publicRepos + (it.ownedPrivateRepos ?: 0) }, tr("仓库")) {
                        onDismiss()
                        nav.select(Tab.Repos)
                    }
                    DialogStat(user?.followers, tr("关注者")) {
                        onDismiss()
                        nav.push(Screen.Users(UserKind.Followers, login))
                    }
                    DialogStat(user?.following, tr("关注中")) {
                        onDismiss()
                        nav.push(Screen.Users(UserKind.Following, login))
                    }
                }
                ButtonRowAdaptive {
                    GhButton(tr("设置"), icon = R.drawable.oc_gear) {
                        onDismiss()
                        nav.push(Screen.Settings)
                    }
                    GhButton(tr("查看个人主页"), primary = true, icon = R.drawable.oc_person) {
                        onDismiss()
                        onViewProfile()
                    }
                }
            }
        }
    }
}

@Composable
private fun DialogStat(value: Int?, label: String, onClick: () -> Unit) {
    val g = Gh.c
    Column(
        modifier = Modifier.homeCard().homeClickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = Dimens.cardPadding),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(value?.let(::fmtCount) ?: "—", fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold, color = g.fg)
        Text(label, fontSize = 12.sp, lineHeight = 16.sp, color = g.fgMuted)
    }
}

/** 保存的搜索在首页显示为快捷入口：Issue 用绿色、PR 用蓝色 */
@Composable
fun savedSearchShortcut(s: SavedSearch, onClick: () -> Unit): HomeShortcut =
    HomeShortcut(savedSearchIcon(s.icon), s.name, if (s.query.pulls) Gh.c.accent else Gh.c.success, onClick, HomeLayout.searchSlotId(s.id))

@Composable
fun arrangedShortcuts(layout: HomeLayout, builtins: List<HomeShortcut>, onSearch: (SavedSearch) -> Unit): List<HomeShortcut> {
    val slots = remember(layout.shortcuts, layout.searches) { layout.visibleSlots() }
    val byId = remember(builtins) { builtins.associateBy { it.id } }
    return slots.mapNotNull { slot ->
        byId[slot.id] ?: layout.search(slot.id)?.let { s -> savedSearchShortcut(s) { onSearch(s) } }
    }
}

/** 首页收藏的仓库：点按打开，长按可调整顺序或移出 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun HomeFavoriteRow(repo: FavoriteRepo, canUp: Boolean, canDown: Boolean, onOpen: () -> Unit, onMove: (Int) -> Unit, onRemove: () -> Unit) {
    val g = Gh.c
    var menu by remember(repo.fullName) { mutableStateOf(false) }
    val adjust = tr("调整收藏顺序")
    Row(
        Modifier.fillMaxWidth()
            .combinedClickable(
                interactionSource = null,
                indication = ripple(),
                role = Role.Button,
                onClickLabel = tr("打开仓库"),
                onLongClickLabel = adjust,
                onLongClick = { menu = true },
                onClick = onOpen,
            )
            .padding(start = Dimens.cardPadding),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Avatar("https://avatars.githubusercontent.com/${repo.owner}", 24.dp, square = true)
        Spacer(Modifier.width(12.dp))
        FlowRow(Modifier.weight(1f).padding(vertical = Dimens.cardPadding), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("${repo.owner} /", fontSize = 14.sp, lineHeight = 20.sp, color = g.fgMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(repo.name, fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold, color = g.fg, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Box {
            IconButton(onClick = { menu = true }) {
                Oc(R.drawable.oc_kebab_horizontal, g.fgMuted, 16.dp, contentDescription = "$adjust ${repo.fullName}")
            }
            if (menu) {
                val tick = rememberTick()
                CardDropdownMenu(
                    expanded = true,
                    onDismissRequest = { menu = false },
                    actions = buildList {
                        if (canUp) add(MenuAction(tr("上移"), icon = R.drawable.oc_arrow_up) { tick(); onMove(-1) })
                        if (canDown) add(MenuAction(tr("下移"), icon = R.drawable.oc_arrow_down) { tick(); onMove(1) })
                        add(MenuAction(tr("移出收藏"), danger = true, icon = R.drawable.oc_trash) { tick(); onRemove() })
                    },
                )
            }
        }
    }
}

private const val HOME_COLUMNS = 4

@Composable
fun HomeShortcuts(items: List<HomeShortcut>) {
    val density = LocalDensity.current
    val badgeInset = with(density) { (14.sp.toDp() - 6.dp).coerceAtLeast(4.dp) }
    val labelLines = if (density.fontScale >= 1.4f) 3 else 2
    Column(
        Modifier.fillMaxWidth().padding(horizontal = Dimens.pagePadding).homeCard().padding(Dimens.cardPadding),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        for (start in items.indices step HOME_COLUMNS) {
            Row(Modifier.fillMaxWidth()) {
                repeat(HOME_COLUMNS) { column ->
                    val shortcut = items.getOrNull(start + column)
                    if (shortcut == null) Spacer(Modifier.weight(1f))
                    else key(shortcut.id) {
                        Box(Modifier.weight(1f)) {
                            GhTooltip(shortcut.unavailable, Modifier.fillMaxWidth()) {
                                ShortcutCell(shortcut, badgeInset, labelLines, Modifier.fillMaxWidth())
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ShortcutCell(shortcut: HomeShortcut, badgeInset: Dp, labelLines: Int, modifier: Modifier) {
    val colors = Gh.c
    val enabled = shortcut.unavailable == null
    val description = if (enabled) trf("打开{0}", shortcut.label) else shortcut.label
    val minimum = shortcut.minimumCount?.takeIf { shortcut.count == null && it > 0 }
    val badge = shortcut.count?.let(::fmtCount) ?: minimum?.let { "$it+" }
    val muted = colors.fgMuted.copy(alpha = 0.65f)
    Column(
        modifier.clip(homeCardShape)
            .then(if (enabled) Modifier.homeClickable(onClick = shortcut.onClick) else Modifier)
            .semantics(mergeDescendants = true) {
                contentDescription = description
                if (!enabled) disabled()
                (shortcut.unavailable ?: shortcut.count?.toString() ?: minimum?.let { trf("至少 {0} 位贡献者", it) })
                    ?.let { stateDescription = it }
            }
            .padding(bottom = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.widthIn(max = 68.dp).fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
            if (enabled) IconTile(shortcut.icon, shortcut.color, 36.dp, 20.dp, Modifier.padding(top = badgeInset))
            else Box(
                Modifier.padding(top = badgeInset).size(36.dp).background(colors.canvasSubtle, RoundedCornerShape(8.dp)),
                contentAlignment = Alignment.Center,
            ) { Oc(shortcut.icon, muted, 20.dp) }
            badge?.takeIf { enabled }?.let { count ->
                Text(
                    count,
                    Modifier.align(Alignment.TopEnd).background(colors.btnBg, homeCardShape)
                        .border(1.dp, colors.borderMuted, homeCardShape).padding(horizontal = 5.dp, vertical = 1.dp),
                    fontSize = 11.sp, lineHeight = 14.sp, fontWeight = FontWeight.SemiBold, color = colors.fg, maxLines = 1,
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            shortcut.label, Modifier.padding(horizontal = 2.dp), fontSize = 12.sp, lineHeight = 16.sp, color = if (enabled) colors.fg else muted,
            textAlign = TextAlign.Center, maxLines = labelLines, overflow = TextOverflow.Ellipsis,
        )
    }
}

/** 有待处理邀请时才出现的提醒条 */
@Composable
fun HomeInviteBanner(count: Int, onClick: () -> Unit) {
    val g = Gh.c
    Row(
        Modifier.fillMaxWidth().padding(start = Dimens.pagePadding, end = Dimens.pagePadding, top = 16.dp)
            .homeCard(g.attentionSubtle, g.attention.copy(alpha = 0.3f))
            .homeClickable(onClick = onClick).heightIn(min = 48.dp).padding(Dimens.cardPadding),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Oc(R.drawable.oc_mail, g.attention, 16.dp)
        Text(trf("你有 {0} 个待处理邀请", count), Modifier.weight(1f).padding(horizontal = 10.dp), fontSize = 14.sp, color = g.fg)
        Oc(R.drawable.oc_chevron_right, g.fgMuted, 14.dp)
    }
}

@Composable
fun HomeLists(
    shown: List<GitHubStarList>?,
    total: Int,
    error: String?,
    onList: (GitHubStarList) -> Unit,
    onAll: () -> Unit,
    onCreate: () -> Unit,
    onRetry: () -> Unit,
) {
    val g = Gh.c
    if (shown.isNullOrEmpty() && error != null) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = Dimens.pagePadding).homeCard().padding(Dimens.cardPadding),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(tr("暂时无法加载 Star 列表"), Modifier.weight(1f), fontSize = 13.sp, color = g.fgMuted)
            SectionActionChip(tr("重试"), onClick = onRetry)
        }
        return
    }
    if (shown != null && total == 0) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = Dimens.pagePadding).homeCard()
                .homeClickable(onClick = onCreate).padding(Dimens.cardPadding),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Oc(R.drawable.oc_checklist, g.fgMuted, 20.dp)
            Text(
                tr("新建 Star 列表"), Modifier.weight(1f),
                fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold, color = g.fg,
            )
            Oc(R.drawable.oc_plus, g.accent, 16.dp)
        }
        return
    }
    val density = LocalDensity.current
    val width = with(density) { (12.sp.toDp() * 11 + Dimens.cardPadding * 2).coerceIn(152.dp, 268.dp) }
    LazyRow(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = Dimens.pagePadding),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        flingBehavior = rememberDampedFlingBehavior(),
        userScrollEnabled = shown != null,
    ) {
        if (shown == null) {
            val height = with(density) { 52.dp + 20.sp.toDp() * 2 + 16.sp.toDp() }
            items(3) {
                Box(Modifier.size(width, height).background(g.canvasSubtle, homeCardShape))
            }
            return@LazyRow
        }
        if (shown.isEmpty()) {
            item(key = "no-match") {
                ListTile(width, R.drawable.oc_search, tr("没有匹配的列表"), tr("换个关键词试试"), tr("没有匹配的列表"), onClick = onAll)
            }
        }
        items(shown, key = { "list:${it.id}" }) { list ->
            ListTile(
                width, if (list.isPrivate) R.drawable.oc_lock else R.drawable.oc_checklist,
                list.name, trf("{0} 个仓库", list.count), trf("打开列表 {0}", list.name),
            ) { onList(list) }
        }
        item(key = "manage") {
            ListTile(width, R.drawable.oc_list_unordered, tr("管理列表"), trf("{0} 个列表", total), tr("打开 Star 列表"), muted = true, onClick = onAll)
        }
    }
}

@Composable
private fun ListTile(
    width: Dp,
    @DrawableRes icon: Int,
    title: String,
    subtitle: String,
    description: String,
    muted: Boolean = false,
    onClick: () -> Unit,
) {
    val g = Gh.c
    Column(
        Modifier.width(width).homeCard(if (muted) g.canvasSubtle else g.canvas)
            .homeClickable(onClick = onClick)
            .semantics {
                contentDescription = description
                stateDescription = if (icon == R.drawable.oc_lock) "${tr("私有")} $subtitle" else subtitle
            }
            .padding(Dimens.cardPadding),
    ) {
        Oc(icon, if (muted) g.fgMuted else g.done, 16.dp)
        Spacer(Modifier.height(8.dp))
        Text(title, fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold, color = g.fg, minLines = 2, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(4.dp))
        Text(subtitle, fontSize = 12.sp, lineHeight = 16.sp, color = g.fgMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** 成就行的显示状态；[count] 为 null 表示徽章列表尚未读到 */
enum class AchievementRowState { Loading, Empty, Badges, Error }

/** 纯逻辑：由徽章数量和是否出错决定成就行显示什么（有数据时优先于错误） */
fun achievementRowState(count: Int?, hasError: Boolean): AchievementRowState = when {
    count == null && hasError -> AchievementRowState.Error
    count == null -> AchievementRowState.Loading
    count == 0 -> AchievementRowState.Empty
    else -> AchievementRowState.Badges
}

/** 贡献卡片底部的成就行：缩略徽章 + 数量；重试是独立的可聚焦控件，不放进整行的合并描述里 */
@Composable
fun HomeAchievementsRow(badges: List<Achievement>?, error: String?, onOpen: () -> Unit, onRetry: () -> Unit) {
    val g = Gh.c
    val state = achievementRowState(badges?.size, error != null)
    val status = when (state) {
        AchievementRowState.Badges -> trf("{0} 个徽章", badges?.size ?: 0)
        AchievementRowState.Empty -> tr("暂无公开徽章")
        AchievementRowState.Error -> tr("暂时无法读取")
        AchievementRowState.Loading -> null
    }
    val description = listOfNotNull(tr("打开我的成就"), status).joinToString("，")
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier.weight(1f).clickable(role = Role.Button, onClick = onOpen)
                .semantics(mergeDescendants = true) { contentDescription = description },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Oc(R.drawable.oc_verified, g.done, 16.dp)
            Spacer(Modifier.width(8.dp))
            Text(tr("成就"), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = g.fg)
            Spacer(Modifier.width(10.dp))
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                when (state) {
                    AchievementRowState.Badges -> badges.orEmpty().take(5).forEach { b ->
                        NetImage(b.imageUrl, Modifier.size(26.dp), contentScale = ContentScale.Fit, placeholder = false)
                    }
                    AchievementRowState.Empty -> Text(tr("暂无公开徽章"), fontSize = 13.sp, color = g.fgMuted)
                    AchievementRowState.Error -> Text(tr("暂时无法读取"), fontSize = 13.sp, color = g.fgMuted)
                    AchievementRowState.Loading -> Unit
                }
            }
            if (state == AchievementRowState.Badges) Text(status.orEmpty(), fontSize = 13.sp, color = g.fgMuted)
            Spacer(Modifier.width(4.dp))
            Oc(R.drawable.oc_chevron_right, g.fgMuted, 14.dp)
        }
        if (state == AchievementRowState.Error) SectionActionChip(tr("重试"), onClick = onRetry)
    }
}

/**
 * 移出首页收藏：立即更新界面并同步调用官方 `deleteUserDashboardPin`；
 * 撤销窗口内按原位放回，并同步恢复官方云端顺序（`updateUserDashboardPins`）。
 */
fun removeFavoriteWithUndo(scope: CoroutineScope, snackbar: SnackbarHostState, index: Int, repo: FavoriteRepo) {
    scope.launch {
        val synced = try {
            com.mobilegh.data.OfficialFavorites.remove(repo.owner, repo.name, repo.nodeId)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Throwable) {
            snackbar.showSnackbar(trf("移出收藏失败：{0}", e.friendly()))
            return@launch
        }
        val msg = if (synced) trf("已将 {0}/{1} 移出收藏并同步到 GitHub", repo.owner, repo.name)
        else trf("已将 {0}/{1} 移出收藏", repo.owner, repo.name)
        if (snackbar.offerUndo(msg)) {
            runCatching { com.mobilegh.data.OfficialFavorites.restore(index, repo) }
                .onFailure { snackbar.showSnackbar(trf("恢复收藏失败：{0}", it.friendly())) }
        }
    }
}

/** 删除保存的搜索前的确认 */
@Composable
fun ConfirmDeleteSearchDialog(search: SavedSearch, onDismiss: () -> Unit) {
    val g = Gh.c
    val ctx = rememberCtx()
    val scope = rememberCoroutineScope()
    GhDialog(tr("删除保存的搜索？"), onDismiss, confirm = tr("删除"), danger = true, onConfirm = {
        scope.launch {
            val synced = runCatching { com.mobilegh.data.OfficialDashboard.removeSearch(search) }.getOrDefault(false)
            ctx.toast(
                if (synced) trf("已删除「{0}」并同步至 GitHub", search.name)
                else trf("已删除「{0}」", search.name),
            )
        }
        onDismiss()
    }) {
        Text(trf("删除后，首页将不再保留「{0}」这个搜索入口。", search.name), color = g.fg)
    }
}

/** 首页横向摆放的置顶仓库卡片 */
@Composable
fun HomePinnedCard(
    p: PinnedRepo,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val g = Gh.c
    Box(
        modifier.width(260.dp).homeCard().homeClickable(onClick = onClick),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(Dimens.cardPadding),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Oc(
                    if (p.isPrivate) R.drawable.oc_lock else R.drawable.oc_repo,
                    g.fgMuted,
                    16.dp,
                )
                Spacer(Modifier.width(6.dp))
                val fullName = if (p.owner.login.isNotEmpty() && !p.owner.login.equals(Session.login, ignoreCase = true)) {
                    "${p.owner.login}/${p.name}"
                } else {
                    p.name
                }
                Text(
                    text = fullName,
                    color = g.fg,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 14.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(6.dp))
                VisibilityBadge(p.isPrivate)
            }

            Spacer(Modifier.height(8.dp))

            com.mobilegh.ui.components.TranslatableText(
                text = p.description.orEmpty(),
                fontSize = 12.sp,
                color = g.fgMuted,
                minLines = 2,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                lineHeight = 17.sp,
            )

            Spacer(Modifier.height(10.dp))

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                p.primaryLanguage?.let {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f, fill = false),
                    ) {
                        LangDot(it.name, it.color)
                        Spacer(Modifier.width(4.dp))
                        Text(
                            it.name,
                            fontSize = 12.sp,
                            color = g.fgMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                IconText(R.drawable.oc_star, fmtCount(p.stargazerCount))
                if (p.forkCount > 0) {
                    IconText(R.drawable.oc_repo_forked, fmtCount(p.forkCount))
                }
            }
        }
    }
}

/** 首页置顶仓库横向滚动排布 */
@Composable
fun HomePinnedRow(
    pins: List<PinnedRepo>,
    onOpen: (PinnedRepo) -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyRow(
        contentPadding = PaddingValues(horizontal = Dimens.pagePadding),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        flingBehavior = rememberDampedFlingBehavior(),
        modifier = modifier.fillMaxWidth(),
    ) {
        items(pins, key = { it.owner.login + "/" + it.name }) { p ->
            HomePinnedCard(p = p, onClick = { onOpen(p) })
        }
    }
}
