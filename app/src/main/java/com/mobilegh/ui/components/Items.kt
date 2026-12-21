package com.mobilegh.ui.components

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mobilegh.R
import com.mobilegh.data.Event
import com.mobilegh.data.Issue
import com.mobilegh.data.PullCiState
import com.mobilegh.data.PullReviewState
import com.mobilegh.data.PullRequestStatuses
import com.mobilegh.data.PullStatus
import com.mobilegh.data.Session
import com.mobilegh.data.Pull
import com.mobilegh.data.Repo
import com.mobilegh.data.User
import com.mobilegh.data.arr
import com.mobilegh.data.int
import com.mobilegh.data.obj
import com.mobilegh.data.str
import com.mobilegh.nav.LocalNav
import com.mobilegh.nav.Links
import com.mobilegh.nav.Screen
import com.mobilegh.ui.theme.Dimens
import com.mobilegh.ui.theme.Gh
import com.mobilegh.ui.theme.Mono
import com.mobilegh.i18n.I18n
import com.mobilegh.i18n.tr
import com.mobilegh.i18n.trc
import com.mobilegh.i18n.trf

/** 长按列表行弹出的菜单，包含可选的行操作和链接操作。 */
@Composable
fun LinkActionsMenu(
    expanded: Boolean,
    onDismiss: () -> Unit,
    url: String,
    extraActions: List<MenuAction> = emptyList(),
) {
    val ctx = LocalContext.current
    val actions = remember(ctx, url, extraActions) {
        buildList {
            addAll(extraActions)
            if (url.isNotBlank()) addLinkActions(ctx, url)
        }
    }
    CardDropdownMenu(expanded = expanded && actions.isNotEmpty(), onDismissRequest = onDismiss, actions = actions)
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun RepoItem(
    repo: Repo,
    showOwner: Boolean = true,
    extra: String? = null,
    longPressActions: List<MenuAction> = emptyList(),
) {
    com.mobilegh.ui.screens.RepoPrefetch.Readme(repo.owner.login, repo.name, repo.defaultBranch)
    val nav = LocalNav.current
    val g = Gh.c
    var menu by remember { mutableStateOf(false) }
    Column(
        Modifier.fillMaxWidth().clipToBounds()
            .combinedClickable(
                onClick = { nav.openRepo(repo) },
                onLongClick = if (repo.htmlUrl.isBlank() && longPressActions.isEmpty()) null else ({ menu = true }),
            )
            .padding(Dimens.cardPadding),
    ) {
        LinkActionsMenu(menu, { menu = false }, repo.htmlUrl, longPressActions)
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (repo.owner.avatarUrl.isNullOrBlank()) Oc(R.drawable.oc_repo, g.fgMuted, 20.dp)
            else Avatar(repo.owner.avatarUrl, 20.dp, square = repo.owner.type == "Organization")
            Spacer(Modifier.width(8.dp))
            Text(
                buildAnnotatedString {
                    if (showOwner) withStyle(SpanStyle(color = g.fgMuted)) { append(repo.owner.login + " / ") }
                    withStyle(SpanStyle(fontWeight = FontWeight.SemiBold, color = g.accent)) { append(repo.name) }
                },
                fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false),
            )
            Spacer(Modifier.width(8.dp))
            when {
                repo.archived -> Pill(tr("归档"), g.attention)
                repo.isPrivate -> VisibilityBadge(true)
                repo.isTemplate -> Pill(tr("模板"))
            }
        }
        if (repo.fork && repo.parent != null) {
            Text(trf("Fork 自 {0}", repo.parent.fullName), fontSize = 12.sp, color = g.fgMuted, modifier = Modifier.padding(top = 2.dp))
        }
        if (!repo.description.isNullOrBlank()) {
            Spacer(Modifier.height(4.dp))
            MdText(repo.description, fontSize = 14.sp, color = g.fgMuted, maxLines = 2, linkLongPress = false)
        }
        Spacer(Modifier.height(8.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            if (repo.language != null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    LangDot(repo.language)
                    Spacer(Modifier.width(5.dp))
                    Text(repo.language, fontSize = 12.sp, color = g.fgMuted)
                }
            }
            IconText(R.drawable.oc_star, fmtCount(repo.stargazersCount))
            if (repo.forksCount > 0) IconText(R.drawable.oc_repo_forked, fmtCount(repo.forksCount))
            if (repo.fork && repo.parent == null) IconText(R.drawable.oc_repo_forked, "Fork")
            val metadata = extra ?: relTime(repo.pushedAt ?: repo.updatedAt).takeIf { it.isNotEmpty() }?.let { tr("更新于 ") + it }
            if (!metadata.isNullOrBlank()) Text(metadata, fontSize = 12.sp, color = g.fgMuted)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun UserItem(user: User, subtitle: String? = null) {
    val nav = LocalNav.current
    val g = Gh.c
    val isOrg = user.type == "Organization"
    val days = remember(user.createdAt) { registrationDays(user.createdAt) }
    val hasRichMeta = days != null || user.followers > 0 || user.publicRepos > 0 || !user.location.isNullOrBlank()
    Row(
        Modifier.fillMaxWidth().clickable {
            nav.push(if (isOrg) Screen.Org(user.login) else Screen.Profile(user.login))
        }.padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.Top,
    ) {
        // 多行文字时头像与第一行对齐（GitHub 的用户列表同样顶部对齐）
        Avatar(user.avatarUrl, 42.dp, square = isOrg)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    user.name?.takeIf { it.isNotBlank() } ?: user.login,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 15.sp,
                    color = g.fg,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (!user.name.isNullOrBlank() && !user.name.equals(user.login, ignoreCase = true)) {
                    Text(
                        "@${user.login}",
                        fontSize = 12.5.sp,
                        color = g.fgMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (isOrg) {
                    Text(
                        tr("组织"),
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = g.accent,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(g.accent.copy(alpha = 0.12f))
                            .padding(horizontal = 6.dp, vertical = 1.dp),
                    )
                }
            }
            val sub = subtitle ?: user.bio?.takeIf { it.isNotBlank() } ?: user.description?.takeIf { it.isNotBlank() }
            if (!sub.isNullOrBlank()) {
                Spacer(Modifier.height(3.dp))
                MdText(sub, fontSize = 13.sp, color = g.fgMuted, maxLines = 2)
            }
            if (hasRichMeta) {
                Spacer(Modifier.height(6.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    if (!isOrg && (user.followers > 0 || days != null)) {
                        IconText(R.drawable.oc_people, trf("{0} 粉丝", fmtCount(user.followers)), g.fgMuted)
                    }
                    if (user.publicRepos > 0) {
                        IconText(R.drawable.oc_repo, trf("{0} 仓库", fmtCount(user.publicRepos)), g.fgMuted)
                    }
                    if (days != null) {
                        IconText(R.drawable.oc_calendar, trf("已注册 {0} 天", days), g.fgMuted)
                    }
                    user.location?.takeIf { it.isNotBlank() }?.let { loc ->
                        IconText(R.drawable.oc_location, loc, g.fgMuted, maxLines = 1)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun IssueItem(issue: Issue, repoName: String? = null, onClick: () -> Unit) {
    val g = Gh.c
    val isPull = issue.pullRequest != null
    val st = issueState(issue.state, issue.stateReason, isPull, issue.pullRequest?.mergedAt != null, issue.draft)
    val (icon, color, statusText) = stateVisual(st)
    var menu by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().clipToBounds()
            .combinedClickable(
                onClick = onClick,
                onLongClick = if (issue.htmlUrl.isBlank()) null else ({ menu = true }),
            )
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        LinkActionsMenu(menu, { menu = false }, issue.htmlUrl)
        // 状态图标带上文字（开启/已关闭/草稿等），行的整体读屏描述才包含状态
        Oc(icon, color, 16.dp, Modifier.padding(top = 2.dp), contentDescription = statusText)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            if (repoName != null) Text("$repoName #${issue.number}", fontSize = 12.sp, color = g.fgMuted)
            MdText(issue.title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 3, linkLongPress = false)
            if (issue.labels.isNotEmpty()) {
                Spacer(Modifier.height(4.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    issue.labels.forEach { LabelChip(it.name, it.color) }
                }
            }
            Spacer(Modifier.height(4.dp))
            MetadataRow {
                if (repoName == null) Text("#${issue.number}")
                Text(trf("{0} 开启于 {1}", issue.user?.login ?: "", relTime(issue.createdAt)))
            }
        }
        if (issue.comments > 0) {
            Spacer(Modifier.width(8.dp))
            IconText(R.drawable.oc_comment, issue.comments.toString())
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun PullItem(pr: Pull, onClick: () -> Unit) {
    val g = Gh.c
    val st = issueState(pr.state, null, true, pr.mergedAt != null, pr.draft)
    val (icon, color, statusText) = stateVisual(st)
    // 审查与 CI 状态由列表页加载时后台补充；未到达或读取失败时这里为 null，行上不显示
    val statusKey = PullRequestStatuses.key(Session.generation, pr.nodeId)
    val status by remember(statusKey) {
        PullRequestStatuses.flow.map { it[statusKey] }.distinctUntilChanged()
    }.collectAsState(initial = PullRequestStatuses.flow.value[statusKey])
    var menu by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().clipToBounds()
            .combinedClickable(
                onClick = onClick,
                onLongClick = if (pr.htmlUrl.isBlank()) null else ({ menu = true }),
            )
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        LinkActionsMenu(menu, { menu = false }, pr.htmlUrl)
        // 状态图标带上文字（开启/已合并/草稿等），行的整体读屏描述才包含状态
        Oc(icon, color, 16.dp, Modifier.padding(top = 2.dp), contentDescription = statusText)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            MdText(pr.title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 3, linkLongPress = false)
            if (pr.labels.isNotEmpty()) {
                Spacer(Modifier.height(4.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    pr.labels.forEach { LabelChip(it.name, it.color) }
                }
            }
            Spacer(Modifier.height(4.dp))
            MetadataRow {
                Text("#${pr.number}")
                Text(trf("{0} 开启于 {1}", pr.user?.login ?: "", relTime(pr.createdAt)))
            }
            if (pr.head.label.isNotBlank() && pr.base.ref.isNotBlank())
                Text("${pr.head.label} → ${pr.base.ref}", fontSize = 12.sp, color = g.accent, maxLines = 1, overflow = TextOverflow.Ellipsis)
            status?.let { PullStatusPills(it) }
        }
        if (pr.comments > 0) {
            Spacer(Modifier.width(8.dp))
            IconText(R.drawable.oc_comment, pr.comments.toString())
        }
    }
}

/** 审查结论与 CI 状态的小标签；仓库没有审查要求（NONE）时不显示审查标签 */
@Composable
private fun PullStatusPills(status: PullStatus) {
    val g = Gh.c
    val review = when (status.review) {
        PullReviewState.APPROVED -> tr("审查通过") to g.success
        PullReviewState.CHANGES_REQUESTED -> tr("需要修改") to g.danger
        PullReviewState.REVIEW_REQUIRED -> tr("待审查") to g.attention
        PullReviewState.NONE -> null
    }
    val ci = when (status.ci) {
        PullCiState.SUCCESS -> tr("CI 成功") to g.success
        PullCiState.FAILURE -> tr("CI 失败") to g.danger
        PullCiState.PENDING -> tr("CI 进行中") to g.attention
        PullCiState.NONE -> tr("CI 无") to g.fgMuted
    }
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
        modifier = Modifier.padding(top = 4.dp),
    ) {
        review?.let { (text, color) -> Pill(text, color) }
        Pill(ci.first, ci.second)
    }
}

/** 动态流条目（关注的人 star/fork/push 等） */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun EventItem(e: Event, modifier: Modifier = Modifier) {
    val nav = LocalNav.current
    val colors = Gh.c
    val fullName = e.repo.name
    val repo = remember(fullName) { Screen.Repo(fullName.substringBefore('/'), fullName.substringAfter('/', "")) }
    val description = remember(e, I18n.isEnglish) { describeEvent(e, repo) }
    val openEvent = { nav.push(description.target) }
    val login = e.actor.login
    val actor = e.actor.displayLogin?.takeIf { it.isNotBlank() } ?: login.ifBlank { tr("未知作者") }
    val time = relTime(e.createdAt)
    val iconColor = when (description.icon) {
        R.drawable.oc_star_fill -> colors.star
        R.drawable.oc_git_merge, R.drawable.oc_issue_closed -> colors.done
        R.drawable.oc_issue_opened, R.drawable.oc_git_pull_request -> colors.success
        R.drawable.oc_trash, R.drawable.oc_git_pull_request_closed -> colors.danger
        R.drawable.oc_heart -> colors.sponsors
        else -> colors.fgMuted
    }
    Column(
        modifier.fillMaxWidth()
            .pointerInput(openEvent) { detectTapGestures { openEvent() } }
            .padding(Dimens.cardPadding),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Avatar(
                e.actor.avatarUrl, 36.dp,
                Modifier.combinedClickable(
                    enabled = login.isNotBlank(),
                    onClick = { nav.push(Screen.Profile(login)) },
                    onLongClick = { LinkMenu.show("https://github.com/$login", login) },
                ),
                contentDescription = actor,
            )
            Column(
                Modifier.weight(1f).clickable(onClick = openEvent),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        actor, Modifier.weight(1f), color = colors.fg, fontSize = 15.sp, lineHeight = 20.sp,
                        fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    if (time.isNotBlank()) {
                        Text(
                            time, Modifier.widthIn(max = 116.dp), color = colors.fgMuted, fontSize = 12.sp,
                            lineHeight = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Oc(description.icon, iconColor, 14.dp, Modifier.padding(top = 2.dp))
                    Text(
                        description.action, color = colors.fgMuted, fontSize = 13.sp, lineHeight = 18.sp,
                        maxLines = 2, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp)).background(colors.canvasSubtle)
                .combinedClickable(
                    onClick = { nav.push(repo) },
                    onLongClick = { LinkMenu.show("https://github.com/$fullName", fullName) },
                )
                .padding(horizontal = 10.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Oc(if (e.public) R.drawable.oc_repo else R.drawable.oc_lock, colors.fgMuted, 16.dp)
            Text(
                fullName, Modifier.weight(1f), color = colors.accent, fontSize = 16.sp, lineHeight = 21.sp,
                fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
            Oc(R.drawable.oc_chevron_right, colors.fgMuted, 14.dp)
        }
        if (description.target is Screen.Repo && description.target != repo) {
            val fork = "${description.target.owner}/${description.target.name}"
            Row(
                Modifier.fillMaxWidth().combinedClickable(
                    onClick = openEvent,
                    onLongClick = { LinkMenu.show("https://github.com/$fork", fork) },
                ).padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Oc(R.drawable.oc_repo_forked, colors.fgMuted, 16.dp)
                Text(fork, color = colors.accent, fontSize = 14.sp, lineHeight = 20.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        } else if (!description.detail.isNullOrBlank()) {
            MdText(
                description.detail, Modifier.fillMaxWidth().clickable(onClick = openEvent),
                fontSize = 14.sp, lineHeight = 20.sp, maxLines = 3,
            )
        }
        description.commits.forEach { commit ->
            EventCommit(repo, commit, openEvent)
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun EventCommit(repo: Screen.Repo, commit: EventCommitPreview, onOpenEvent: () -> Unit) {
    val nav = LocalNav.current
    val colors = Gh.c
    val sha = commit.sha
    Row(
        Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (sha == null) {
            Oc(R.drawable.oc_git_commit, colors.fgMuted, 16.dp)
        } else {
            val shape = RoundedCornerShape(6.dp)
            Row(
                Modifier.clip(shape).background(colors.btnBg).border(1.dp, colors.borderMuted, shape)
                    .combinedClickable(
                        onClick = { nav.push(Screen.CommitDetail(repo.owner, repo.name, sha)) },
                        onLongClick = { LinkMenu.show("https://github.com/${repo.owner}/${repo.name}/commit/$sha", sha) },
                    )
                    .padding(horizontal = 6.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Oc(R.drawable.oc_git_commit, colors.fgMuted, 14.dp)
                Text(
                    sha.take(7), fontFamily = Mono, fontSize = 12.sp, lineHeight = 16.sp,
                    color = colors.accent, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
        }
        MdText(
            commit.message, Modifier.weight(1f).clickable(onClick = onOpenEvent).padding(vertical = 2.dp),
            fontSize = 14.sp, lineHeight = 20.sp, maxLines = 1,
        )
    }
}

/** 动态分类（用于按类型筛选信息流，去掉无意义的「其他」） */
enum class EventCat(private val labelZh: String) {
    All("全部"), Push("提交"), Pr("PR"), Issue("Issue"), Release("发布"), Social("Star/Fork"), Other("其他");
    val label: String get() = trc(labelZh, "cat")

    companion object {
        /** 供用户筛选的选项集合（去掉无意义的「其他」） */
        val filterOptions = listOf(All, Push, Pr, Issue, Release, Social)
    }
}

fun eventCat(e: Event): EventCat = when (e.type) {
    "PushEvent", "CreateEvent", "DeleteEvent", "GollumEvent", "CommitCommentEvent" -> EventCat.Push
    "PullRequestEvent", "PullRequestReviewEvent", "PullRequestReviewCommentEvent" -> EventCat.Pr
    "IssuesEvent" -> EventCat.Issue
    "IssueCommentEvent" -> if (e.payload.obj("issue")?.obj("pull_request") != null) EventCat.Pr else EventCat.Issue
    "ReleaseEvent" -> EventCat.Release
    "WatchEvent", "ForkEvent", "PublicEvent" -> EventCat.Social
    else -> EventCat.Other
}

/**
 * 推送动态点开后要打开的位置：这次推送本身的提交范围（before → head），而不是整个分支的提交历史。
 * 新建分支时 before 是全零，没有可比较的基准，退回该分支的提交列表；缺少 head 时同样退回。
 */
internal fun pushEventTarget(o: String, r: String, branch: String?, payload: kotlinx.serialization.json.JsonObject): Screen {
    val before = payload.str("before")?.takeIf { it.isNotBlank() && it.any { c -> c != '0' } }
    val head = payload.str("head")
    return if (before != null && !head.isNullOrBlank()) Screen.Compare(o, r, base = before, head = head)
    else Screen.Commits(o, r, branch)
}

private data class EventCommitPreview(val sha: String?, val message: String)

private data class EventDesc(
    val icon: Int,
    val action: String,
    val detail: String?,
    val target: Screen,
    val commits: List<EventCommitPreview> = emptyList(),
)

private fun describeEvent(event: Event, repo: Screen.Repo): EventDesc {
    val payload = event.payload
    val action = payload.str("action")
    fun issueTarget(number: Int?, pull: Boolean) =
        if (number != null && number > 0) Screen.IssueDetail(repo.owner, repo.name, number, pull) else repo
    fun issueLabel(number: Int?, pull: Boolean): String {
        val kind = if (pull) "PR" else "Issue"
        return if (number != null && number > 0) "$kind #$number" else kind
    }
    return when (event.type) {
        "WatchEvent" -> EventDesc(R.drawable.oc_star_fill, tr("Star 了仓库"), null, repo)
        "ForkEvent" -> {
            val fork = payload.obj("forkee").str("full_name")?.let { Links.fromInput(it) as? Screen.Repo }
            EventDesc(R.drawable.oc_repo_forked, tr("Fork 了仓库"), null, fork ?: repo)
        }
        "CreateEvent", "DeleteEvent" -> {
            val type = payload.str("ref_type")
            if (type == "repository" && event.type == "CreateEvent") {
                EventDesc(R.drawable.oc_repo, tr("创建了仓库"), payload.str("description"), repo)
            } else {
                val kind = if (type == "tag") trc("标签", "event") else trc("分支", "event")
                val ref = "$kind ${payload.str("ref").orEmpty()}"
                if (event.type == "DeleteEvent") EventDesc(R.drawable.oc_trash, trf("已删除 {0}", ref), null, repo)
                else EventDesc(if (type == "tag") R.drawable.oc_tag else R.drawable.oc_git_branch, trf("已创建 {0}", ref), null, repo)
            }
        }
        "PushEvent" -> {
            val branch = payload.str("ref")?.removePrefix("refs/heads/")
            val tag = branch?.startsWith("refs/tags/") == true
            val kind = if (tag) trc("标签", "event") else trc("分支", "event")
            val ref = branch?.removePrefix("refs/tags/")
            val commits = payload.arr("commits")
            val count = payload.int("size") ?: commits?.size?.takeIf { it > 0 }
            val summary = when {
                ref.isNullOrBlank() -> tr("推送") + (count?.let { trf(" {0} 个提交", it) } ?: "")
                count == null -> trf("{0} 推送到{1} {2}", "", kind, ref)
                count == 1 -> trf("{0} 推送了 1 个提交到{1} {2}", "", kind, ref)
                else -> trf("{0} 推送了 {1} 个提交到{2} {3}", "", count, kind, ref)
            }
            val previews = commits.orEmpty().asSequence().mapNotNull { commit ->
                val message = commit.str("message")?.take(240)?.lineSequence()?.firstOrNull()?.trim()
                if (message.isNullOrBlank()) return@mapNotNull null
                EventCommitPreview(commit.str("sha")?.takeIf { it.isNotBlank() }, message)
            }.take(3).toList()
            EventDesc(
                R.drawable.oc_repo_push, summary.trimStart(), null,
                pushEventTarget(repo.owner, repo.name, branch, payload), previews,
            )
        }
        "IssuesEvent" -> {
            val issue = payload.obj("issue")
            val number = issue.int("number")
            val icon = if (action == "closed") R.drawable.oc_issue_closed else R.drawable.oc_issue_opened
            EventDesc(icon, "${actionZh(action)} ${issueLabel(number, false)}", issue.str("title"), issueTarget(number, false))
        }
        "IssueCommentEvent", "PullRequestReviewCommentEvent" -> {
            val issue = payload.obj("issue") ?: payload.obj("pull_request")
            val number = issue.int("number")
            val pull = event.type == "PullRequestReviewCommentEvent" || issue.obj("pull_request") != null
            EventDesc(
                R.drawable.oc_comment, trf("评论 {0}", issueLabel(number, pull)),
                payload.obj("comment").str("body")?.take(200), issueTarget(number, pull),
            )
        }
        "PullRequestEvent" -> {
            val pull = payload.obj("pull_request")
            val number = payload.int("number") ?: pull.int("number")
            val merged = action == "closed" && pull.str("merged") == "true"
            val icon = when {
                merged -> R.drawable.oc_git_merge
                action == "closed" -> R.drawable.oc_git_pull_request_closed
                else -> R.drawable.oc_git_pull_request
            }
            val verb = if (merged) tr("合并") else actionZh(action)
            EventDesc(icon, "$verb ${issueLabel(number, true)}", pull.str("title"), issueTarget(number, true))
        }
        "PullRequestReviewEvent" -> {
            val pull = payload.obj("pull_request")
            val number = pull.int("number")
            EventDesc(R.drawable.oc_eye, "${tr("评审")} ${issueLabel(number, true)}", pull.str("title"), issueTarget(number, true))
        }
        "ReleaseEvent" -> {
            val release = payload.obj("release")
            val tag = release.str("tag_name")
            val title = release.str("name")?.takeUnless { it == tag }
            EventDesc(R.drawable.oc_tag, trf("已发布 {0}", tag.orEmpty()), title, Screen.Releases(repo.owner, repo.name))
        }
        "PublicEvent" -> EventDesc(R.drawable.oc_globe, tr("公开了"), null, repo)
        "MemberEvent" -> EventDesc(R.drawable.oc_person, "${tr("添加")} ${tr("协作者")}", payload.obj("member").str("login"), repo)
        "GollumEvent" -> EventDesc(R.drawable.oc_book, tr("编辑了 Wiki"), null, repo)
        "CommitCommentEvent" -> EventDesc(R.drawable.oc_comment, trf("评论 {0}", trc("提交", "noun")), payload.obj("comment").str("body")?.take(200), repo)
        "DiscussionEvent" -> EventDesc(R.drawable.oc_comment_discussion, tr("新讨论"), payload.obj("discussion").str("title"), repo)
        "SponsorshipEvent" -> EventDesc(R.drawable.oc_heart, tr("赞助了"), null, repo)
        else -> EventDesc(R.drawable.oc_pulse, event.type?.removeSuffix("Event") ?: tr("动态"), null, repo)
    }
}

private fun actionZh(a: String?) = when (a) {
    "opened" -> trc("开启", "event")
    "closed" -> trc("关闭", "event")
    "reopened" -> tr("重新开启")
    "edited" -> trc("编辑", "event")
    "assigned" -> trc("指派", "event")
    "labeled" -> trc("标记", "event")
    "synchronize" -> trc("更新", "event")
    "review_requested" -> trc("请求审查", "event")
    else -> a ?: ""
}
