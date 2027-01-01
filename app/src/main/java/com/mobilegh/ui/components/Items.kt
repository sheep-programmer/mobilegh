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
import androidx.compose.runtime.derivedStateOf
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
import com.mobilegh.data.Label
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
import com.mobilegh.data.long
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
    if (!rememberOpened(expanded)) return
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
            .padding(horizontal = Dimens.pagePadding, vertical = 14.dp),
    ) {
        LinkActionsMenu(menu, { menu = false }, repo.htmlUrl, longPressActions)
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (repo.owner.avatarUrl.isNullOrBlank()) Oc(R.drawable.oc_repo, g.fgMuted, 20.dp)
            else Avatar(repo.owner.avatarUrl, 20.dp, square = repo.owner.type == "Organization")
            Spacer(Modifier.width(8.dp))
            Text(
                buildAnnotatedString {
                    if (showOwner) withStyle(SpanStyle(color = g.fgMuted)) { append(repo.owner.login + " / ") }
                    withStyle(SpanStyle(fontWeight = FontWeight.SemiBold, color = g.fg)) { append(repo.name) }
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
fun UserItem(
    user: User,
    subtitle: String? = null,
    status: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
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
            if (status != null) {
                Spacer(Modifier.height(3.dp))
                status()
            } else if (!sub.isNullOrBlank()) {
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
        trailing?.invoke()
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
            ThreadHeadline(if (repoName != null) "$repoName #${issue.number}" else "#${issue.number}", issue.updatedAt ?: issue.createdAt, issue.comments)
            MdText(issue.title, fontSize = 15.sp, lineHeight = 21.sp, fontWeight = FontWeight.SemiBold, maxLines = 3, linkLongPress = false)
            ThreadLabels(issue.labels)
            Spacer(Modifier.height(4.dp))
            MetadataRow { Text(trf("{0} 开启于 {1}", issue.user?.login ?: "", relTime(issue.createdAt))) }
        }
    }
}

/** Issue / PR 行的第一行：编号在左，最近更新时间和评论数在右 */
@Composable
private fun ThreadHeadline(reference: String, updatedAt: String?, comments: Int) {
    val g = Gh.c
    Row(Modifier.fillMaxWidth().padding(bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            reference, Modifier.weight(1f), fontSize = 13.sp, lineHeight = 18.sp, color = g.fgMuted,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        if (comments > 0) {
            Spacer(Modifier.width(8.dp))
            Oc(R.drawable.oc_comment, g.fgMuted, 12.dp)
            Spacer(Modifier.width(4.dp))
            Text(comments.toString(), fontSize = 12.sp, color = g.fgMuted)
        }
        val time = relTime(updatedAt)
        if (time.isNotEmpty()) {
            Spacer(Modifier.width(8.dp))
            Text(time, fontSize = 12.sp, color = g.fgMuted)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ThreadLabels(labels: List<Label>) {
    if (labels.isEmpty()) return
    FlowRow(
        Modifier.padding(top = 6.dp, bottom = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp),
    ) { labels.forEach { LabelChip(it.name, it.color) } }
}

/** Primer BranchName：浅蓝底等宽字的分支标签 */
@Composable
internal fun BranchName(name: String, modifier: Modifier = Modifier) {
    val g = Gh.c
    Text(
        name, modifier.background(g.accentSubtle, RoundedCornerShape(Dimens.radiusSmall)).padding(horizontal = 6.dp, vertical = 2.dp),
        fontFamily = Mono, fontSize = 11.5.sp, lineHeight = 16.sp, color = g.accent, maxLines = 1, overflow = TextOverflow.Ellipsis,
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun PullItem(pr: Pull, onClick: () -> Unit) {
    val g = Gh.c
    val st = issueState(pr.state, null, true, pr.mergedAt != null, pr.draft)
    val (icon, color, statusText) = stateVisual(st)
    // 审查与 CI 状态由列表页加载时后台补充；未到达或读取失败时这里为 null，行上不显示
    val statusKey = PullRequestStatuses.key(Session.generation, pr.nodeId)
    val statuses = PullRequestStatuses.flow.collectAsState()
    val status by remember(statuses, statusKey) { derivedStateOf { statuses.value[statusKey] } }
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
            ThreadHeadline("#${pr.number}", pr.updatedAt ?: pr.createdAt, pr.comments)
            MdText(pr.title, fontSize = 15.sp, lineHeight = 21.sp, fontWeight = FontWeight.SemiBold, maxLines = 3, linkLongPress = false)
            ThreadLabels(pr.labels)
            Spacer(Modifier.height(4.dp))
            MetadataRow { Text(trf("{0} 开启于 {1}", pr.user?.login ?: "", relTime(pr.createdAt))) }
            if (pr.head.label.isNotBlank() && pr.base.ref.isNotBlank()) Row(
                Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                BranchName(pr.base.ref, Modifier.widthIn(max = 120.dp))
                Oc(R.drawable.oc_arrow_left, g.fgMuted, 12.dp)
                BranchName(pr.head.label, Modifier.weight(1f, fill = false))
            }
            status?.let { PullStatusPills(it) }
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
    val iconColor = eventToneColor(description.tone, colors)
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
                fullName, Modifier.weight(1f), color = colors.fg, fontSize = 16.sp, lineHeight = 21.sp,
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
        } else if (description.commits.isNotEmpty()) {
            // 推送摘要来自同一批提交，逐条显示时无需再排版、翻译一次摘要。
            description.commits.forEach { commit -> EventCommit(repo, commit, openEvent) }
        } else {
            val repoDisplay = "${repo.owner} / ${repo.name}"
            val title = description.cardTitle
            if (title.isNotBlank() && title != repoDisplay && title != fullName) {
                TranslatableText(
                    title,
                    Modifier.fillMaxWidth().clickable(onClick = openEvent),
                    color = colors.fg,
                    fontSize = 14.sp,
                    lineHeight = 20.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    translatable = description.translatableTitle,
                )
            }
            if (!description.detail.isNullOrBlank()) {
                TranslatableText(
                    description.detail,
                    Modifier.fillMaxWidth().clickable(onClick = openEvent),
                    color = colors.fgMuted,
                    fontSize = 13.sp,
                    lineHeight = 19.sp,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                    translatable = description.translatableDetail,
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun EventCommit(repo: Screen.Repo, commit: EventCommitPreview, onOpenEvent: () -> Unit) {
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
            fontSize = 14.sp, lineHeight = 20.sp, maxLines = 2,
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

private fun isIssuePayloadPullRequest(issue: kotlinx.serialization.json.JsonObject?): Boolean =
    issue?.obj("pull_request") != null || issue?.str("html_url")?.contains("/pull/") == true

fun eventCat(e: Event): EventCat = when (e.type) {
    "PushEvent", "CreateEvent", "DeleteEvent", "GollumEvent", "CommitCommentEvent" -> EventCat.Push
    "PullRequestEvent", "PullRequestReviewEvent", "PullRequestReviewCommentEvent" -> EventCat.Pr
    "IssuesEvent", "DiscussionEvent", "DiscussionCommentEvent" -> EventCat.Issue
    "IssueCommentEvent" -> if (isIssuePayloadPullRequest(e.payload.obj("issue"))) EventCat.Pr else EventCat.Issue
    "ReleaseEvent" -> EventCat.Release
    "WatchEvent", "ForkEvent", "PublicEvent", "MemberEvent", "SponsorshipEvent" -> EventCat.Social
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

internal enum class EventTone { Neutral, Accent, Success, Done, Danger, Attention, Star, Sponsors }

internal fun eventToneColor(tone: EventTone, colors: com.mobilegh.ui.theme.GhColors) = when (tone) {
    EventTone.Neutral -> colors.fgMuted
    EventTone.Accent -> colors.accent
    EventTone.Success -> colors.success
    EventTone.Done -> colors.done
    EventTone.Danger -> colors.danger
    EventTone.Attention -> colors.attention
    EventTone.Star -> colors.star
    EventTone.Sponsors -> colors.sponsors
}

internal data class EventCommitPreview(val sha: String?, val message: String)

internal data class EventDesc(
    val icon: Int,
    val tone: EventTone,
    val action: String,
    val title: String,
    val detail: String?,
    val actionLabel: String,
    val target: Screen,
    val allowRepoDescFallback: Boolean = false,
    val translatableTitle: Boolean = false,
    val translatableDetail: Boolean = false,
    val commits: List<EventCommitPreview> = emptyList(),
) {
    // 卡片上方的操作已带编号，标题保留原文。其他使用场景仍取完整的 title。
    val cardTitle: String
        get() = if (target is Screen.IssueDetail && action.endsWith(" #${target.number}")) {
            title.removePrefix("#${target.number} ")
        } else title
}

private val eventHtmlCommentRegex = Regex("<!--[\\s\\S]*?-->")
private val eventHtmlTagRegex = Regex("</?[a-zA-Z][^>]*>")
private val eventMultiBlankRegex = Regex("\\n{3,}")

internal fun cleanEventBody(raw: String?, maxLength: Int = 260): String? {
    if (raw.isNullOrBlank()) return null
    val cleaned = raw
        .replace(eventHtmlCommentRegex, " ")
        .replace(eventHtmlTagRegex, " ")
        .replace("\r\n", "\n")
        .lines()
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .joinToString("\n")
        .replace(eventMultiBlankRegex, "\n\n")
        .trim()
    if (cleaned.isEmpty()) return null
    return if (cleaned.length <= maxLength) cleaned else cleaned.take(maxLength).trimEnd() + "…"
}

internal fun describeEvent(event: Event, repo: Screen.Repo): EventDesc {
    val payload = event.payload
    val action = payload.str("action")
    val repoDisplay = if (repo.name.isNotBlank()) "${repo.owner} / ${repo.name}" else repo.owner
    fun issueTarget(number: Int?, pull: Boolean, commentId: Long? = null): Screen =
        if (number != null && number > 0) Screen.IssueDetail(repo.owner, repo.name, number, pull, commentId = commentId) else repo
    fun issueLabel(number: Int?, pull: Boolean): String {
        val kind = if (pull) "PR" else "Issue"
        return if (number != null && number > 0) "$kind #$number" else kind
    }
    fun issueHeadline(number: Int?, title: String?, pull: Boolean): String {
        val cleanTitle = title?.trim()?.takeIf { it.isNotEmpty() }
        return when {
            cleanTitle != null && number != null && number > 0 -> "#$number $cleanTitle"
            cleanTitle != null -> cleanTitle
            else -> issueLabel(number, pull)
        }
    }
    fun branchFlow(pull: kotlinx.serialization.json.JsonObject?): String? {
        val head = pull?.obj("head")?.str("ref")?.takeIf { it.isNotBlank() }
        val base = pull?.obj("base")?.str("ref")?.takeIf { it.isNotBlank() }
        return when {
            head != null && base != null -> "$head → $base"
            head != null -> head
            base != null -> base
            else -> null
        }
    }

    return when (event.type) {
        "WatchEvent" -> EventDesc(
            icon = R.drawable.oc_star_fill,
            tone = EventTone.Star,
            action = tr("Star 了仓库"),
            title = repoDisplay,
            detail = tr("已将此项目加入关注收藏"),
            actionLabel = tr("查看仓库"),
            target = repo,
            allowRepoDescFallback = true,
        )
        "ForkEvent" -> {
            val forkee = payload.obj("forkee")
            val forkFull = forkee.str("full_name")?.takeIf { it.isNotBlank() }
            val forkTarget = forkFull?.let { Links.fromInput(it) as? Screen.Repo } ?: repo
            val forkDesc = cleanEventBody(forkee.str("description"))
            EventDesc(
                icon = R.drawable.oc_repo_forked,
                tone = EventTone.Accent,
                action = tr("Fork 了仓库"),
                title = forkFull ?: repoDisplay,
                detail = forkDesc ?: trf("从 {0} Fork 而来", "${repo.owner}/${repo.name}"),
                actionLabel = tr("查看 Fork 仓库"),
                target = forkTarget,
                allowRepoDescFallback = forkDesc == null,
                translatableDetail = forkDesc != null,
            )
        }
        "CreateEvent" -> {
            val refType = payload.str("ref_type")
            val ref = payload.str("ref")?.trim().orEmpty()
            when (refType) {
                "repository" -> EventDesc(
                    icon = R.drawable.oc_repo,
                    tone = EventTone.Success,
                    action = tr("创建了仓库"),
                    title = repoDisplay,
                    detail = cleanEventBody(payload.str("description")),
                    actionLabel = tr("查看仓库"),
                    target = repo,
                    allowRepoDescFallback = true,
                    translatableDetail = true,
                )
                "tag" -> EventDesc(
                    icon = R.drawable.oc_tag,
                    tone = EventTone.Success,
                    action = if (ref.isNotEmpty()) trf("创建了标签 {0}", ref) else tr("创建了标签"),
                    title = if (ref.isNotEmpty()) trf("标签 {0}", ref) else tr("新建标签"),
                    detail = if (ref.isNotEmpty()) trf("已在仓库中创建标签 {0}", ref) else null,
                    actionLabel = tr("浏览标签代码"),
                    target = if (ref.isNotEmpty()) Screen.Files(repo.owner, repo.name, "", ref) else Screen.Releases(repo.owner, repo.name),
                )
                else -> {
                    val master = payload.str("master_branch")?.takeIf { it.isNotBlank() && it != ref }
                    EventDesc(
                        icon = R.drawable.oc_git_branch,
                        tone = EventTone.Accent,
                        action = if (ref.isNotEmpty()) trf("创建了分支 {0}", ref) else tr("创建了分支"),
                        title = if (ref.isNotEmpty()) trf("分支 {0}", ref) else tr("新建分支"),
                        detail = when {
                            ref.isNotEmpty() && master != null -> trf("已创建分支 {0}（默认分支：{1}）", ref, master)
                            ref.isNotEmpty() -> trf("已在仓库中创建分支 {0}", ref)
                            else -> null
                        },
                        actionLabel = tr("浏览分支代码"),
                        target = if (ref.isNotEmpty()) Screen.Files(repo.owner, repo.name, "", ref) else Screen.Branches(repo.owner, repo.name),
                    )
                }
            }
        }
        "DeleteEvent" -> {
            val refType = payload.str("ref_type")
            val ref = payload.str("ref")?.trim().orEmpty()
            when (refType) {
                "tag" -> EventDesc(
                    icon = R.drawable.oc_trash,
                    tone = EventTone.Danger,
                    action = if (ref.isNotEmpty()) trf("删除了标签 {0}", ref) else tr("删除了标签"),
                    title = if (ref.isNotEmpty()) trf("标签 {0}", ref) else tr("已删除标签"),
                    detail = if (ref.isNotEmpty()) trf("已删除标签 {0}", ref) else tr("已删除仓库标签"),
                    actionLabel = tr("查看发布列表"),
                    target = Screen.Releases(repo.owner, repo.name),
                )
                "branch" -> EventDesc(
                    icon = R.drawable.oc_trash,
                    tone = EventTone.Danger,
                    action = if (ref.isNotEmpty()) trf("删除了分支 {0}", ref) else tr("删除了分支"),
                    title = if (ref.isNotEmpty()) trf("分支 {0}", ref) else tr("已删除分支"),
                    detail = if (ref.isNotEmpty()) trf("已删除分支 {0}", ref) else tr("已删除仓库分支"),
                    actionLabel = tr("查看分支列表"),
                    target = Screen.Branches(repo.owner, repo.name),
                )
                else -> EventDesc(
                    icon = R.drawable.oc_trash,
                    tone = EventTone.Danger,
                    action = if (ref.isNotEmpty()) trf("删除了 {0}", ref) else tr("删除了引用"),
                    title = ref.ifEmpty { repoDisplay },
                    detail = if (ref.isNotEmpty()) trf("已删除 {0}", ref) else null,
                    actionLabel = tr("查看仓库"),
                    target = repo,
                )
            }
        }
        "PushEvent" -> {
            val rawRef = payload.str("ref").orEmpty()
            val isTag = rawRef.startsWith("refs/tags/")
            val refName = rawRef.removePrefix("refs/heads/").removePrefix("refs/tags/").ifBlank { null }
            val commits = payload.arr("commits")
            val count = payload.int("size") ?: commits?.size?.takeIf { it > 0 }
            val kind = if (isTag) trc("标签", "event") else trc("分支", "event")
            val summary = when {
                refName == null && count != null -> trf("推送了 {0} 个提交", count)
                refName == null -> tr("推送了代码")
                count == null -> trf("推送代码到{0} {1}", kind, refName)
                else -> trf("向{1} {2} 推送了 {0} 个提交", count, kind, refName)
            }
            val previews = commits.orEmpty().asSequence().mapNotNull { commit ->
                val message = commit.str("message")?.take(240)?.lineSequence()?.firstOrNull()?.trim()
                if (message.isNullOrBlank()) return@mapNotNull null
                EventCommitPreview(commit.str("sha")?.takeIf { it.isNotBlank() }, message)
            }.take(3).toList()
            val before = payload.str("before")?.takeIf { it.isNotBlank() && it.any { c -> c != '0' } }
            val head = payload.str("head")?.takeIf { it.isNotBlank() }
            val target = pushEventTarget(repo.owner, repo.name, refName, payload)
            val headline = previews.firstOrNull()?.message ?: when {
                refName != null && isTag -> trf("标签 {0}", refName)
                refName != null -> trf("分支 {0}", refName)
                else -> repoDisplay
            }
            val detail = when {
                previews.size > 1 -> previews.drop(1).joinToString("\n") { it.message }
                previews.isEmpty() && before != null && head != null -> trf("变更范围：{0} → {1}", before.take(7), head.take(7))
                previews.isEmpty() && head != null -> trf("最新提交：{0}", head.take(7))
                else -> null
            }
            EventDesc(
                icon = R.drawable.oc_repo_push,
                tone = EventTone.Accent,
                action = summary,
                title = headline,
                detail = detail,
                actionLabel = if (target is Screen.Compare) tr("查看提交变更") else tr("查看提交记录"),
                target = target,
                translatableTitle = previews.isNotEmpty(),
                translatableDetail = previews.size > 1,
                commits = previews,
            )
        }
        "IssuesEvent" -> {
            val issue = payload.obj("issue")
            val number = issue.int("number")
            val issueTitle = issue.str("title")?.trim()?.takeIf { it.isNotEmpty() }
            val deleted = action == "deleted"
            val labelName = payload.obj("label").str("name")?.takeIf { it.isNotBlank() }
            val assignee = payload.obj("assignee").str("login")?.takeIf { it.isNotBlank() }
            val (icon, tone, verb) = when (action) {
                "opened" -> Triple(R.drawable.oc_issue_opened, EventTone.Success, tr("发起了"))
                "closed" -> Triple(R.drawable.oc_issue_closed, EventTone.Done, tr("关闭了"))
                "reopened" -> Triple(R.drawable.oc_issue_reopened, EventTone.Success, tr("重新开启了"))
                "deleted" -> Triple(R.drawable.oc_trash, EventTone.Danger, tr("删除了"))
                "edited" -> Triple(R.drawable.oc_pencil, EventTone.Accent, tr("编辑了"))
                "labeled" -> Triple(R.drawable.oc_tag, EventTone.Accent, tr("标记了"))
                "unlabeled" -> Triple(R.drawable.oc_tag, EventTone.Neutral, tr("移除了标签"))
                "assigned" -> Triple(R.drawable.oc_person, EventTone.Accent, tr("指派了"))
                "unassigned" -> Triple(R.drawable.oc_person, EventTone.Neutral, tr("取消指派了"))
                "pinned" -> Triple(R.drawable.oc_pin, EventTone.Accent, tr("置顶了"))
                else -> Triple(R.drawable.oc_issue_opened, EventTone.Accent, tr("更新了"))
            }
            val meta = when {
                deleted -> tr("该 Issue 已被删除")
                labelName != null && action == "labeled" -> trf("添加标签：{0}", labelName)
                labelName != null && action == "unlabeled" -> trf("移除标签：{0}", labelName)
                assignee != null && action == "assigned" -> trf("指派给 @{0}", assignee)
                assignee != null && action == "unassigned" -> trf("取消指派 @{0}", assignee)
                else -> null
            }
            val body = cleanEventBody(issue.str("body"))
            val detail = listOfNotNull(meta, body).joinToString("\n").takeIf { it.isNotBlank() }
            EventDesc(
                icon = icon,
                tone = tone,
                action = "$verb ${issueLabel(number, false)}",
                title = issueHeadline(number, issueTitle, false),
                detail = detail,
                actionLabel = if (deleted) tr("查看 Issues") else tr("查看 Issue"),
                target = if (deleted) Screen.Issues(repo.owner, repo.name, pulls = false) else issueTarget(number, false),
                translatableTitle = issueTitle != null,
                translatableDetail = body != null,
            )
        }
        "IssueCommentEvent" -> {
            val issue = payload.obj("issue")
            val comment = payload.obj("comment")
            val number = issue.int("number")
            val issueTitle = issue.str("title")?.trim()?.takeIf { it.isNotEmpty() }
            val pull = isIssuePayloadPullRequest(issue)
            val deleted = action == "deleted"
            val commentId = if (deleted) null else comment.long("id")
            val label = issueLabel(number, pull)
            val (icon, tone, act) = when (action) {
                "deleted" -> Triple(R.drawable.oc_trash, EventTone.Danger, trf("删除了 {0} 的评论", label))
                "edited" -> Triple(R.drawable.oc_pencil, EventTone.Accent, trf("编辑了 {0} 的评论", label))
                else -> Triple(R.drawable.oc_comment, EventTone.Accent, trf("评论了 {0}", label))
            }
            val body = cleanEventBody(comment.str("body"))
            val detail = body ?: if (deleted) tr("该条评论已被删除") else null
            EventDesc(
                icon = icon,
                tone = tone,
                action = act,
                title = issueHeadline(number, issueTitle, pull),
                detail = detail,
                actionLabel = when {
                    !deleted && number != null && number > 0 -> tr("查看评论")
                    pull -> tr("查看 PR")
                    else -> tr("查看 Issue")
                },
                target = issueTarget(number, pull, commentId = commentId),
                translatableTitle = issueTitle != null,
                translatableDetail = body != null,
            )
        }
        "PullRequestEvent" -> {
            val pull = payload.obj("pull_request")
            val number = payload.int("number") ?: pull.int("number")
            val pullTitle = pull.str("title")?.trim()?.takeIf { it.isNotEmpty() }
            val merged = action == "merged" || (action == "closed" && pull.str("merged") == "true")
            val labelName = payload.obj("label").str("name")?.takeIf { it.isNotBlank() }
            val reviewer = payload.obj("requested_reviewer").str("login")?.takeIf { it.isNotBlank() }
            val (icon, tone, act) = when {
                merged -> Triple(R.drawable.oc_git_merge, EventTone.Done, trf("合并了 {0}", issueLabel(number, true)))
                action == "opened" -> Triple(R.drawable.oc_git_pull_request, EventTone.Success, trf("发起了 {0}", issueLabel(number, true)))
                action == "closed" -> Triple(R.drawable.oc_git_pull_request_closed, EventTone.Danger, trf("关闭了 {0}", issueLabel(number, true)))
                action == "reopened" -> Triple(R.drawable.oc_git_pull_request, EventTone.Success, trf("重新开启了 {0}", issueLabel(number, true)))
                action == "synchronize" -> Triple(R.drawable.oc_repo_push, EventTone.Accent, trf("更新了 {0} 的代码", issueLabel(number, true)))
                action == "labeled" -> Triple(R.drawable.oc_tag, EventTone.Accent, trf("给 {0} 添加了标签", issueLabel(number, true)))
                action == "unlabeled" -> Triple(R.drawable.oc_tag, EventTone.Neutral, trf("移除了 {0} 的标签", issueLabel(number, true)))
                action == "ready_for_review" -> Triple(R.drawable.oc_git_pull_request, EventTone.Success, trf("将 {0} 标为可审查", issueLabel(number, true)))
                action == "converted_to_draft" -> Triple(R.drawable.oc_git_pull_request_draft, EventTone.Neutral, trf("将 {0} 转为草稿", issueLabel(number, true)))
                action == "review_requested" -> Triple(R.drawable.oc_eye, EventTone.Accent, trf("请求审查 {0}", issueLabel(number, true)))
                action == "edited" -> Triple(R.drawable.oc_pencil, EventTone.Accent, trf("编辑了 {0}", issueLabel(number, true)))
                else -> Triple(R.drawable.oc_git_pull_request, EventTone.Accent, trf("更新了 {0}", issueLabel(number, true)))
            }
            val meta = when {
                labelName != null && action == "labeled" -> trf("标签：{0}", labelName)
                labelName != null && action == "unlabeled" -> trf("移除标签：{0}", labelName)
                reviewer != null && action == "review_requested" -> trf("审查者：@{0}", reviewer)
                else -> null
            }
            val flow = branchFlow(pull)
            val body = cleanEventBody(pull.str("body"))
            val detail = listOfNotNull(meta, body ?: flow).joinToString("\n").takeIf { it.isNotBlank() }
            EventDesc(
                icon = icon,
                tone = tone,
                action = act,
                title = issueHeadline(number, pullTitle, true),
                detail = detail,
                actionLabel = tr("查看 PR"),
                target = issueTarget(number, true),
                translatableTitle = pullTitle != null,
                translatableDetail = body != null,
            )
        }
        "PullRequestReviewEvent" -> {
            val pull = payload.obj("pull_request")
            val review = payload.obj("review")
            val number = pull.int("number") ?: payload.int("number")
            val pullTitle = pull.str("title")?.trim()?.takeIf { it.isNotEmpty() }
            val state = review.str("state")?.lowercase(java.util.Locale.ROOT)
            val reviewId = review.long("id")
            val label = issueLabel(number, true)
            val (icon, tone, act) = when {
                action == "dismissed" || state == "dismissed" -> Triple(R.drawable.oc_circle_slash, EventTone.Neutral, trf("撤销了 {0} 的审查", label))
                state == "approved" -> Triple(R.drawable.oc_check_circle, EventTone.Success, trf("批准了 {0}", label))
                state == "changes_requested" -> Triple(R.drawable.oc_file_diff, EventTone.Danger, trf("请求修改 {0}", label))
                else -> Triple(R.drawable.oc_code_review, EventTone.Accent, trf("审查了 {0}", label))
            }
            val reviewBody = cleanEventBody(review.str("body"))
            val detail = reviewBody ?: branchFlow(pull)
            EventDesc(
                icon = icon,
                tone = tone,
                action = act,
                title = issueHeadline(number, pullTitle, true),
                detail = detail,
                actionLabel = tr("查看审查"),
                target = issueTarget(number, true, commentId = reviewId),
                translatableTitle = pullTitle != null,
                translatableDetail = reviewBody != null,
            )
        }
        "PullRequestReviewCommentEvent" -> {
            val pull = payload.obj("pull_request")
            val comment = payload.obj("comment")
            val number = pull.int("number") ?: payload.int("number")
            val pullTitle = pull.str("title")?.trim()?.takeIf { it.isNotEmpty() }
            val deleted = action == "deleted"
            val commentId = if (deleted) null else comment.long("id")
            val path = comment.str("path")?.takeIf { it.isNotBlank() }
            val label = issueLabel(number, true)
            val (icon, tone, act) = when (action) {
                "deleted" -> Triple(R.drawable.oc_trash, EventTone.Danger, trf("删除了 {0} 的代码评论", label))
                "edited" -> Triple(R.drawable.oc_pencil, EventTone.Accent, trf("编辑了 {0} 的代码评论", label))
                else -> Triple(R.drawable.oc_code_review, EventTone.Accent, trf("评论了 {0} 的代码", label))
            }
            val headline = when {
                path != null && number != null && number > 0 -> "$path · PR #$number"
                path != null -> path
                else -> issueHeadline(number, pullTitle, true)
            }
            val body = cleanEventBody(comment.str("body"))
            val detail = body ?: if (deleted) tr("该条代码评论已被删除") else null
            EventDesc(
                icon = icon,
                tone = tone,
                action = act,
                title = headline,
                detail = detail,
                actionLabel = if (!deleted && number != null && number > 0) tr("查看代码评论") else tr("查看 PR"),
                target = issueTarget(number, true, commentId = commentId),
                translatableTitle = path == null && pullTitle != null,
                translatableDetail = body != null,
            )
        }
        "CommitCommentEvent" -> {
            val comment = payload.obj("comment")
            val sha = comment.str("commit_id")?.takeIf { it.isNotBlank() }
            val shortSha = sha?.take(7)
            val path = comment.str("path")?.takeIf { it.isNotBlank() }
            val (icon, tone, act) = when (action) {
                "deleted" -> Triple(R.drawable.oc_trash, EventTone.Danger, if (shortSha != null) trf("删除了提交 {0} 的评论", shortSha) else tr("删除了提交评论"))
                "edited" -> Triple(R.drawable.oc_pencil, EventTone.Accent, if (shortSha != null) trf("编辑了提交 {0} 的评论", shortSha) else tr("编辑了提交评论"))
                else -> Triple(R.drawable.oc_comment, EventTone.Accent, if (shortSha != null) trf("评论了提交 {0}", shortSha) else tr("评论了提交"))
            }
            val headline = when {
                path != null && shortSha != null -> "$path ($shortSha)"
                path != null -> path
                shortSha != null -> trf("提交 {0}", shortSha)
                else -> tr("提交评论")
            }
            val body = cleanEventBody(comment.str("body"))
            EventDesc(
                icon = icon,
                tone = tone,
                action = act,
                title = headline,
                detail = body,
                actionLabel = if (sha != null) tr("查看提交评论") else tr("查看仓库"),
                target = if (sha != null) Screen.CommitConversation(repo.owner, repo.name, sha) else repo,
                translatableDetail = body != null,
            )
        }
        "ReleaseEvent" -> {
            val release = payload.obj("release")
            val tag = release.str("tag_name")?.takeIf { it.isNotBlank() }
            val name = release.str("name")?.takeIf { it.isNotBlank() }
            val releaseId = release.long("id")
            val deleted = action == "deleted"
            val headline = when {
                tag != null && name != null && name != tag -> "$tag · $name"
                name != null -> name
                tag != null -> tag
                else -> repoDisplay
            }
            val (icon, tone, act) = when (action) {
                "deleted" -> Triple(R.drawable.oc_trash, EventTone.Danger, if (tag != null) trf("删除了版本 {0}", tag) else tr("删除了发布"))
                "edited" -> Triple(R.drawable.oc_pencil, EventTone.Accent, if (tag != null) trf("编辑了版本 {0}", tag) else tr("编辑了发布"))
                "prereleased" -> Triple(R.drawable.oc_tag, EventTone.Attention, if (tag != null) trf("发布了预发行版 {0}", tag) else tr("发布了预发行版"))
                else -> Triple(R.drawable.oc_tag, EventTone.Success, if (tag != null) trf("发布了版本 {0}", tag) else tr("发布了新版本"))
            }
            val body = cleanEventBody(release.str("body"))
            EventDesc(
                icon = icon,
                tone = tone,
                action = act,
                title = headline,
                detail = body ?: if (deleted && tag != null) trf("已删除版本 {0}", tag) else null,
                actionLabel = if (deleted) tr("查看发布列表") else tr("查看发布详情"),
                target = if (deleted) Screen.Releases(repo.owner, repo.name) else Screen.Releases(repo.owner, repo.name, tag = tag, releaseId = releaseId),
                translatableTitle = name != null && name != tag,
                translatableDetail = body != null,
            )
        }
        "GollumEvent" -> {
            val pages = payload.arr("pages").orEmpty().mapNotNull { it as? kotlinx.serialization.json.JsonObject }
            val first = pages.firstOrNull()
            val firstTitle = first?.str("title")?.takeIf { it.isNotBlank() } ?: first?.str("page_name")?.takeIf { it.isNotBlank() }
            val firstPageName = first?.str("page_name")?.takeIf { it.isNotBlank() } ?: firstTitle
            val firstAct = first?.str("action")
            val act = when {
                pages.size > 1 -> trf("更新了 {0} 个 Wiki 页面", pages.size)
                firstAct == "created" -> tr("创建了 Wiki 页面")
                else -> tr("编辑了 Wiki 页面")
            }
            val detail = pages.take(3).mapNotNull { page ->
                val t = page.str("title")?.takeIf { it.isNotBlank() } ?: page.str("page_name") ?: return@mapNotNull null
                val verb = if (page.str("action") == "created") trc("创建", "event") else trc("编辑", "event")
                "$verb $t"
            }.joinToString(" · ").takeIf { it.isNotBlank() }
            EventDesc(
                icon = R.drawable.oc_book,
                tone = EventTone.Accent,
                action = act,
                title = firstTitle ?: "Wiki",
                detail = detail,
                actionLabel = tr("查看 Wiki"),
                target = Screen.Wiki(repo.owner, repo.name, page = firstPageName),
            )
        }
        "DiscussionEvent", "DiscussionCommentEvent" -> {
            val discussion = payload.obj("discussion")
            val comment = payload.obj("comment")
            val number = discussion.int("number")
            val deleted = action == "deleted"
            val isComment = event.type == "DiscussionCommentEvent" || comment != null
            val discLabel = if (number != null && number > 0) trf("讨论 #{0}", number) else tr("讨论")
            val (icon, tone, act) = when {
                isComment && deleted -> Triple(R.drawable.oc_trash, EventTone.Danger, trf("删除了{0}的评论", discLabel))
                isComment -> Triple(R.drawable.oc_comment_discussion, EventTone.Accent, trf("评论了{0}", discLabel))
                deleted -> Triple(R.drawable.oc_trash, EventTone.Danger, trf("删除了{0}", discLabel))
                action == "closed" -> Triple(R.drawable.oc_comment_discussion, EventTone.Done, trf("关闭了{0}", discLabel))
                action == "answered" -> Triple(R.drawable.oc_check_circle, EventTone.Success, trf("采纳了{0}的回答", discLabel))
                action == "created" || action == "opened" -> Triple(R.drawable.oc_comment_discussion, EventTone.Success, trf("发起了{0}", discLabel))
                else -> Triple(R.drawable.oc_comment_discussion, EventTone.Accent, trf("更新了{0}", discLabel))
            }
            val cleanTitle = discussion.str("title")?.trim()?.takeIf { it.isNotEmpty() }
            val headline = when {
                cleanTitle != null && number != null && number > 0 -> "#$number $cleanTitle"
                cleanTitle != null -> cleanTitle
                else -> discLabel
            }
            val detail = cleanEventBody(comment.str("body") ?: discussion.str("body"))
            val target = if (!deleted && number != null && number > 0) Screen.DiscussionDetail(repo.owner, repo.name, number)
            else Screen.Discussions(repo.owner, repo.name)
            EventDesc(
                icon = icon,
                tone = tone,
                action = act,
                title = headline,
                detail = detail,
                actionLabel = if (target is Screen.DiscussionDetail) tr("查看讨论") else tr("查看讨论列表"),
                target = target,
                translatableTitle = cleanTitle != null,
                translatableDetail = detail != null,
            )
        }
        "MemberEvent" -> {
            val member = payload.obj("member").str("login")?.takeIf { it.isNotBlank() }
            val (icon, tone, act) = when (action) {
                "deleted", "removed" -> Triple(R.drawable.oc_trash, EventTone.Danger, tr("移除了协作者"))
                "edited" -> Triple(R.drawable.oc_pencil, EventTone.Accent, tr("更新了协作者权限"))
                else -> Triple(R.drawable.oc_person, EventTone.Success, tr("添加了协作者"))
            }
            EventDesc(
                icon = icon,
                tone = tone,
                action = act,
                title = member?.let { "@$it" } ?: repoDisplay,
                detail = member?.let {
                    if (action == "deleted" || action == "removed") trf("已将 @{0} 移出协作者", it)
                    else trf("协作者：@{0}", it)
                },
                actionLabel = if (member != null) tr("查看成员主页") else tr("查看仓库"),
                target = if (member != null) Screen.Profile(member) else repo,
            )
        }
        "PublicEvent" -> EventDesc(
            icon = R.drawable.oc_globe,
            tone = EventTone.Success,
            action = tr("公开了仓库"),
            title = repoDisplay,
            detail = tr("已将该仓库设为公开"),
            actionLabel = tr("查看仓库"),
            target = repo,
            allowRepoDescFallback = true,
        )
        "SponsorshipEvent" -> EventDesc(
            icon = R.drawable.oc_heart,
            tone = EventTone.Sponsors,
            action = tr("赞助了项目"),
            title = repoDisplay,
            detail = null,
            actionLabel = tr("查看仓库"),
            target = repo,
            allowRepoDescFallback = true,
        )
        else -> EventDesc(
            icon = R.drawable.oc_pulse,
            tone = EventTone.Neutral,
            action = event.type?.removeSuffix("Event") ?: tr("动态"),
            title = repoDisplay,
            detail = null,
            actionLabel = tr("查看仓库"),
            target = repo,
            allowRepoDescFallback = true,
        )
    }
}
