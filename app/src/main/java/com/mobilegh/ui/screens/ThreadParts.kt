package com.mobilegh.ui.screens

import androidx.compose.foundation.background
import com.mobilegh.ui.components.GhSpinner
import com.mobilegh.ui.components.verticalScrollWithBar
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mobilegh.R
import com.mobilegh.data.CopilotAssign
import com.mobilegh.data.GitHub
import com.mobilegh.data.Issue
import com.mobilegh.data.Pull
import com.mobilegh.data.Reactions
import com.mobilegh.data.User
import com.mobilegh.data.IssueTimelineEvent
import com.mobilegh.data.closeReason
import com.mobilegh.data.crossReference
import com.mobilegh.data.summary
import com.mobilegh.nav.LocalNav
import com.mobilegh.nav.Screen
import com.mobilegh.ui.components.Avatar
import com.mobilegh.ui.components.InlineError
import com.mobilegh.ui.components.GhDialog
import com.mobilegh.ui.components.GhField
import com.mobilegh.ui.components.HDivider
import com.mobilegh.ui.components.HtmlView
import com.mobilegh.ui.components.LabelChip
import com.mobilegh.ui.components.MarkdownEditor
import com.mobilegh.ui.components.editorValue
import com.mobilegh.ui.components.MarkdownFullscreenSheet
import com.mobilegh.ui.components.EmojiInsertButton
import com.mobilegh.ui.components.GhTooltip
import com.mobilegh.ui.components.OcButton
import com.mobilegh.ui.components.DraftBinding
import com.mobilegh.data.DraftController
import com.mobilegh.data.DraftValue
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.ImeAction
import com.mobilegh.ui.components.MenuAction
import com.mobilegh.ui.components.MoreMenu
import com.mobilegh.ui.components.Oc
import com.mobilegh.ui.components.Pill
import com.mobilegh.ui.components.rememberCtx
import com.mobilegh.ui.components.relTime
import com.mobilegh.ui.components.toast
import com.mobilegh.ui.theme.Gh
import kotlinx.coroutines.launch
import com.mobilegh.i18n.tr
import com.mobilegh.i18n.trc
import com.mobilegh.i18n.trf
import androidx.compose.runtime.LaunchedEffect
import com.mobilegh.ui.components.HtmlBlock
import com.mobilegh.ui.components.QuoteInfo
import com.mobilegh.ui.components.toQuoteInfo
import com.mobilegh.ui.components.CompactSearchField

val REACTIONS = listOf(
    "+1" to "👍", "-1" to "👎", "laugh" to "😄", "hooray" to "🎉",
    "confused" to "😕", "heart" to "❤️", "rocket" to "🚀", "eyes" to "👀",
)

/** 表情的文字说明，供无障碍朗读（按钮只有 emoji 时 TalkBack 读不出含义） */
fun reactionLabel(key: String): String = when (key) {
    "+1" -> tr("赞")
    "-1" -> tr("踩")
    "laugh" -> tr("大笑")
    "hooray" -> tr("庆祝")
    "confused" -> tr("困惑")
    "heart" -> tr("爱心")
    "rocket" -> tr("火箭")
    "eyes" -> tr("眼睛")
    else -> key
}

/**
 * 表情栏：已有的表情显示计数（点按切换自己的表态），「+」展开全部 8 种表情。
 * 先乐观更新，再以服务端结果为准（POST 返回 200 表示原本就有，等价于取消）。
 */
@OptIn(ExperimentalLayoutApi::class)
/** 回应胶囊的最小高度：有回应的胶囊和「+」按钮一样高 */
private val REACTION_CHIP_HEIGHT = 30.dp

@Composable
fun ReactionBar(initial: Reactions?, modifier: Modifier = Modifier, onToggle: suspend (String) -> Boolean) {
    val g = Gh.c
    val ctx = rememberCtx()
    val scope = rememberCoroutineScope()
    val counts = remember(initial) { mutableStateMapOf<String, Int>().also { m -> REACTIONS.forEach { (k, _) -> m[k] = initial?.count(k) ?: 0 } } }
    val mine = remember { mutableStateMapOf<String, Boolean>() }
    val pending = remember { mutableStateMapOf<String, Boolean>() }
    var picking by remember { mutableStateOf(false) }

    fun toggle(key: String) {
        if (pending[key] == true) return
        pending[key] = true
        val before = counts[key] ?: 0
        val knownMine = optimisticReactionKnownMine(mine[key], before)
        val was = knownMine == true
        if (knownMine != null) {
            counts[key] = if (was) (before - 1).coerceAtLeast(0) else before + 1
            mine[key] = !was
        }
        picking = false
        scope.launch {
            try {
                val on = onToggle(key)
                counts[key] = settledReactionCount(before, was, on)
                mine[key] = on
            } catch (e: kotlinx.coroutines.CancellationException) {
                counts[key] = before
                if (knownMine != null) mine[key] = was else mine.remove(key)
                throw e
            } catch (e: Throwable) {
                counts[key] = before
                if (knownMine != null) mine[key] = was else mine.remove(key)
                ctx.toast(e.message ?: tr("操作失败"))
            } finally {
                pending.remove(key)
            }
        }
    }

    Column(modifier) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            REACTIONS.filter { (k, _) -> (counts[k] ?: 0) > 0 }.forEach { (k, e) ->
                val on = mine[k] == true
                // 回应与「+」统一高度、垂直居中、圆角胶囊，和网页版一致
                Row(
                    Modifier.align(Alignment.CenterVertically).heightIn(min = REACTION_CHIP_HEIGHT)
                        .clip(RoundedCornerShape(50))
                        .clickable(enabled = pending[k] != true) { toggle(k) }
                        .semantics(mergeDescendants = true) { contentDescription = reactionLabel(k) }
                        .background(if (on) g.accentSubtle else g.canvas, RoundedCornerShape(50))
                        .border(1.dp, if (on) g.accent else g.border, RoundedCornerShape(50))
                        .padding(horizontal = 10.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(e, fontSize = 14.sp)
                    Spacer(Modifier.width(4.dp))
                    Text("${counts[k]}", fontSize = 12.sp, color = if (on) g.accent else g.fgMuted, fontWeight = FontWeight.Medium)
                }
            }
            Box(
                Modifier.align(Alignment.CenterVertically).heightIn(min = REACTION_CHIP_HEIGHT).widthIn(min = REACTION_CHIP_HEIGHT)
                    .clip(RoundedCornerShape(50))
                    .clickable { picking = !picking }
                    .semantics { contentDescription = tr("添加回应") }
                    .background(if (picking) g.canvasSubtle else g.canvas, RoundedCornerShape(50))
                    .border(1.dp, g.border, RoundedCornerShape(50))
                    .padding(horizontal = 8.dp, vertical = 2.dp),
                contentAlignment = Alignment.Center,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Oc(R.drawable.oc_plus, g.fgMuted, 16.dp)
                    // 已经有回应时只留一个 + 按钮（与 GitHub 一致），没有时才带文字提示
                    if (REACTIONS.none { (k, _) -> (counts[k] ?: 0) > 0 }) {
                        Spacer(Modifier.width(4.dp))
                        Text(tr("回应"), fontSize = 13.sp, color = g.fgMuted)
                    }
                }
            }
        }
        if (picking) {
            Row(
                Modifier.padding(top = 8.dp).background(g.canvasSubtle, RoundedCornerShape(6.dp)).padding(horizontal = 6.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                REACTIONS.forEach { (k, e) ->
                    Box(
                        Modifier.size(36.dp).clickable(enabled = pending[k] != true) { toggle(k) }
                            .semantics { contentDescription = reactionLabel(k) }
                            .background(if (mine[k] == true) g.accentSubtle else androidx.compose.ui.graphics.Color.Transparent, RoundedCornerShape(6.dp)),
                        contentAlignment = Alignment.Center,
                    ) { Text(e, fontSize = 20.sp) }
                }
            }
        }
    }
}

/** 时间线上的一条评论（或 Issue 正文）：头部 + 正文 + 表情栏，右上角 ⋯ 菜单 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TimelineCard(
    user: User?,
    time: String?,
    badge: String?,
    html: String?,
    baseUrl: String,
    menu: List<MenuAction>,
    modifier: Modifier = Modifier,
    borderColor: androidx.compose.ui.graphics.Color = Gh.c.border,
    badgeColor: androidx.compose.ui.graphics.Color = Gh.c.fgMuted,
    emptyText: String = tr("没有提供描述。"),
    commentId: String? = null,
    visibility: com.mobilegh.data.CommentVisibility? = null,
    onTasklistToggle: ((Int) -> Unit)? = null,
    compactQuotes: Boolean = false,
    resolveQuoteJump: ((com.mobilegh.ui.components.QuoteInfo) -> (() -> Unit)?)? = null,
    highlighted: Boolean = false,
    footer: (@Composable () -> Unit)? = null,
) {
    val g = Gh.c
    val nav = LocalNav.current
    val shape = RoundedCornerShape(6.dp)
    val effectiveBorder = if (highlighted) g.accent else borderColor
    val borderWidth = if (highlighted) 1.5.dp else 1.dp
    val headerBg = if (highlighted) g.accent.copy(alpha = if (g.dark) 0.18f else 0.10f) else g.canvasSubtle
    Column(modifier.padding(horizontal = 16.dp, vertical = 6.dp).fillMaxWidth().clip(shape).background(g.canvas).border(borderWidth, effectiveBorder, shape)) {
        Row(
            Modifier.fillMaxWidth().background(headerBg, RoundedCornerShape(topStart = 6.dp, topEnd = 6.dp)),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // 作者名很长时，徽章换到下一行完整显示，而不是被挤成竖排
            FlowRow(
                Modifier.weight(1f).padding(start = 12.dp, top = 2.dp, bottom = 2.dp),
                verticalArrangement = Arrangement.Center,
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Avatar(user?.avatarUrl, 24.dp, if (user != null) Modifier.clickable { nav.push(Screen.Profile(user.login)) } else Modifier)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        user?.login ?: "ghost", fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                        color = g.fg, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
                // 时间与徽章各自成项：放不下就整体换行，不会被压窄
                Text(
                    relTime(time), Modifier.padding(start = 6.dp),
                    fontSize = 12.sp, color = g.fgMuted, maxLines = 1,
                )
                if (badge != null) Pill(badge, badgeColor, Modifier.padding(start = 6.dp))
            }
            if (menu.isNotEmpty()) MoreMenu(menu)
        }
        ModeratedBody(commentId, visibility) {
            if (html.isNullOrBlank()) {
                Text(emptyText, Modifier.padding(12.dp), fontSize = 13.sp, color = g.fgMuted)
            } else {
                HtmlView(
                    html,
                    Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
                    baseUrl = baseUrl,
                    onTasklistToggle = onTasklistToggle,
                    compactQuotes = compactQuotes,
                    resolveQuoteJump = resolveQuoteJump,
                )
            }
            if (footer != null) Box(Modifier.padding(start = 12.dp, end = 12.dp, top = 2.dp, bottom = 12.dp)) { footer() }
        }
    }
}

private val eventInset = 24.dp
private val eventBadge = 30.dp

/** Draw behind opaque cards so the rail remains visible only in the gaps. */
@Composable
internal fun TimelineEntryFrame(first: Boolean, last: Boolean, content: @Composable () -> Unit) {
    val rail = Gh.c.borderMuted
    Box(Modifier.fillMaxWidth().drawBehind {
        val inset = (eventInset + eventBadge / 2).toPx()
        val x = if (layoutDirection == LayoutDirection.Rtl) size.width - inset else inset
        if (!first || !last) drawLine(
            rail, Offset(x, if (first) center.y else 0f),
            Offset(x, if (last) center.y else size.height), strokeWidth = 2.dp.toPx(),
        )
    }) { content() }
}

internal fun timelineIcon(kind: String, reason: String?, isPull: Boolean): Int = when (kind) {
    "labeled", "unlabeled" -> R.drawable.oc_tag
    "closed" -> when {
        isPull -> R.drawable.oc_git_pull_request_closed
        reason == "not_planned" -> R.drawable.oc_skip
        reason == "duplicate" -> R.drawable.oc_copy
        else -> R.drawable.oc_issue_closed
    }
    "reopened" -> if (isPull) R.drawable.oc_git_pull_request else R.drawable.oc_issue_reopened
    "merged" -> R.drawable.oc_git_merge
    "assigned", "unassigned" -> R.drawable.oc_person
    "milestoned", "demilestoned" -> R.drawable.oc_milestone
    "renamed" -> R.drawable.oc_pencil
    "pinned", "unpinned" -> R.drawable.oc_pin
    "locked" -> R.drawable.oc_lock
    "unlocked" -> R.drawable.oc_unlock
    "referenced", "committed" -> R.drawable.oc_git_commit
    "cross-referenced" -> R.drawable.oc_cross_reference
    "head_ref_force_pushed", "head_ref_deleted", "head_ref_restored", "base_ref_changed" -> R.drawable.oc_git_branch
    "transferred" -> R.drawable.oc_arrow_switch
    "convert_to_draft" -> R.drawable.oc_git_pull_request_draft
    "ready_for_review" -> R.drawable.oc_git_pull_request
    "review_requested", "review_request_removed", "review_dismissed" -> R.drawable.oc_eye
    "mentioned" -> R.drawable.oc_mention
    "added_to_project", "removed_from_project", "moved_columns_in_project" -> R.drawable.oc_project
    else -> R.drawable.oc_history
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TimelineAction(
    icon: Int,
    tint: Color,
    actor: User?,
    summary: String,
    time: String?,
    modifier: Modifier = Modifier,
    label: com.mobilegh.data.Label? = null,
    authorName: String? = null,
    menu: List<MenuAction> = emptyList(),
) {
    val g = Gh.c
    val nav = LocalNav.current
    val login = actor?.login?.takeIf { it.isNotBlank() }
    Row(
        modifier.fillMaxWidth().padding(start = eventInset, end = 16.dp, top = 9.dp, bottom = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        Box(Modifier.size(eventBadge).background(g.canvasSubtle, CircleShape).border(1.dp, g.borderMuted, CircleShape),
            contentAlignment = Alignment.Center) { Oc(icon, tint, 17.dp) }
        FlowRow(
            Modifier.weight(1f),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                if (login == null) Modifier else Modifier.clickable { nav.push(Screen.Profile(login)) },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                if (login != null) Avatar(actor.avatarUrl, 19.dp)
                Text(login ?: authorName?.takeIf { it.isNotBlank() } ?: "ghost",
                    fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = g.fg,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Text(summary, fontSize = 13.sp, lineHeight = 19.sp, color = g.fgMuted,
                maxLines = 3, overflow = TextOverflow.Ellipsis)
            if (label != null) LabelChip(label.name, label.color)
            val elapsed = relTime(time)
            if (elapsed.isNotBlank()) Text(elapsed, fontSize = 12.sp, color = g.fgMuted, maxLines = 1)
        }
        if (menu.isNotEmpty()) MoreMenu(menu)
    }
}

@Composable
internal fun TimelineEventRow(event: IssueTimelineEvent, owner: String, name: String, issue: Issue, isPull: Boolean) {
    val g = Gh.c
    val nav = LocalNav.current
    val kind = event.event.lowercase()
    val reason = event.closeReason(issue)
    val label = event.label?.takeIf { it.name.isNotBlank() && (kind == "labeled" || kind == "unlabeled") }
    val summary = when {
        label == null -> event.summary(reason, isPull)
        kind == "labeled" -> tr("添加了标签")
        else -> tr("移除了此标签")
    }
    val tint = when (kind) {
        "closed" -> when {
            isPull -> g.danger
            reason == "not_planned" || reason == "duplicate" -> g.fgMuted
            else -> g.done
        }
        "merged" -> g.done
        "reopened", "ready_for_review" -> g.success
        else -> g.fgMuted
    }
    val commit = event.commitId?.takeIf { it.isNotBlank() && (kind == "committed" || kind == "referenced") }
    val reference = event.crossReference()
    val target = when {
        commit != null -> Screen.CommitDetail(owner, name, commit)
        reference != null -> {
            val parts = reference.repo.split('/', limit = 2)
            if (parts.size == 2) Screen.IssueDetail(parts[0], parts[1], reference.number, reference.isPull) else null
        }
        else -> null
    }
    TimelineAction(
        timelineIcon(kind, reason, isPull), tint, event.actor, summary, event.createdAt ?: event.author?.date,
        modifier = if (target == null) Modifier else Modifier.clickable { nav.push(target) },
        label = label, authorName = event.author?.name,
    )
}

/**
 * 标签 / 指派人 / 里程碑 三行元数据，点按进入编辑。
 * PR 额外传入 reviewers（审查者 + 最新审查状态，null 表示已请求、尚未审查），显示在最上方。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun MetaBlock(
    issue: Issue,
    reviewers: ReviewerListState? = null,
    reviewersLoading: Boolean = false,
    onViewReviewers: (() -> Unit)? = null,
    copilot: CopilotAction? = null,
    issueType: com.mobilegh.data.IssueType? = null,
    showIssueType: Boolean = false,
    issueTypeLoading: Boolean = false,
    issueTypeError: String? = null,
    onIssueTypeRetry: () -> Unit = {},
    onRerequestReview: ((String) -> Unit)? = null,
    onEdit: ((String) -> Unit)?,
) = MetaRows(
    labels = issue.labels.map { it.name to it.color },
    assignees = issue.assignees.map { it.login to it.avatarUrl },
    milestone = issue.milestone?.title,
    reviewers = reviewers,
    reviewersLoading = reviewersLoading,
    onViewReviewers = onViewReviewers,
    copilot = copilot,
    issueType = issueType?.toMetaOpt(),
    showIssueType = showIssueType,
    issueTypeLoading = issueTypeLoading,
    issueTypeError = issueTypeError,
    onIssueTypeRetry = onIssueTypeRetry,
    onRerequestReview = onRerequestReview,
    onEdit = onEdit,
)

/** 元数据三行的展示部分：labels 为（名称, 颜色），assignees 为（登录名, 头像）；新建 Issue 时也用它 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun MetaRows(
    labels: List<Pair<String, String>>,
    assignees: List<Pair<String, String?>>,
    milestone: String?,
    reviewers: ReviewerListState? = null,
    reviewersLoading: Boolean = false,
    onViewReviewers: (() -> Unit)? = null,
    copilot: CopilotAction? = null,
    issueType: MetaOpt? = null,
    showIssueType: Boolean = false,
    issueTypeLoading: Boolean = false,
    issueTypeError: String? = null,
    onIssueTypeRetry: () -> Unit = {},
    onRerequestReview: ((String) -> Unit)? = null,
    /** null 表示只读（没有 triage 权限），不显示铅笔也不可点 */
    onEdit: ((String) -> Unit)?,
) {
    val g = Gh.c
    Column(
        Modifier.padding(horizontal = 16.dp, vertical = 4.dp).fillMaxWidth().clip(RoundedCornerShape(6.dp)).border(1.dp, g.border, RoundedCornerShape(6.dp)),
    ) {
        @Composable
        fun row(icon: Int, title: String, kind: String, content: @Composable () -> Unit) {
            Row(Modifier.fillMaxWidth().clickable(enabled = onEdit != null) { onEdit?.invoke(kind) }.padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.Top) {
                Oc(icon, g.fgMuted, 16.dp, Modifier.padding(top = 2.dp))
                Spacer(Modifier.width(10.dp))
                Text(title, Modifier.width(56.dp), fontSize = 13.sp, color = g.fgMuted)
                Box(Modifier.weight(1f)) { content() }
                if (onEdit != null) Oc(R.drawable.oc_pencil, g.fgMuted, 14.dp, Modifier.padding(top = 2.dp))
            }
        }
        if (reviewers != null) {
            row(R.drawable.oc_code_review, tr("审查者"), "reviewers") {
                when {
                    reviewersLoading && reviewers.sorted.isEmpty() -> Text(tr("加载中…"), fontSize = 13.sp, color = g.fgMuted)
                    reviewers.total > 0 || onViewReviewers != null -> ReviewerList(
                        model = reviewers,
                        onViewAll = onViewReviewers,
                        rerequest = onRerequestReview,
                    )
                    else -> Text(tr("无"), fontSize = 13.sp, color = g.fgMuted)
                }
            }
            HDivider()
        }
        row(R.drawable.oc_tag, tr("标签"), "labels") {
            if (labels.isEmpty()) Text(tr("无"), fontSize = 13.sp, color = g.fgMuted)
            else FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                labels.forEach { (n, c) -> LabelChip(n, c) }
            }
        }
        HDivider()
        row(R.drawable.oc_person, tr("指派人"), "assignees") {
            Column {
                if (assignees.isEmpty()) Text(tr("无"), fontSize = 13.sp, color = g.fgMuted)
                else FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    assignees.forEach { (login, avatar) ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (CopilotAssign.isCopilot(login)) Oc(R.drawable.oc_copilot, g.fg, 18.dp) else Avatar(avatar, 18.dp)
                            Spacer(Modifier.width(4.dp))
                            Text(login, fontSize = 13.sp, color = g.fg)
                        }
                    }
                }
                if (copilot != null && assignees.none { CopilotAssign.isCopilot(it.first) }) {
                    Row(
                        Modifier.padding(top = 6.dp)
                            .clip(RoundedCornerShape(50))
                            .background(g.accentSubtle)
                            .border(1.dp, g.accent.copy(alpha = 0.35f), RoundedCornerShape(50))
                            .clickable(enabled = !copilot.busy, onClick = copilot.onClick)
                            .padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Oc(R.drawable.oc_copilot, if (copilot.busy) g.fgMuted else g.accent, 15.dp)
                        Spacer(Modifier.width(6.dp))
                        Text(if (copilot.busy) tr("正在指派…") else tr("指派给 Copilot"), fontSize = 12.sp, color = if (copilot.busy) g.fgMuted else g.accent, fontWeight = FontWeight.Medium)
                    }
                }
            }
        }
        row(R.drawable.oc_milestone, tr("里程碑"), "milestone") {
            Text(milestone ?: tr("无"), fontSize = 13.sp, color = if (milestone == null) g.fgMuted else g.fg)
        }
        if (showIssueType) {
            HDivider()
            row(R.drawable.oc_issue_opened, tr("类型"), "issueType") {
                when {
                    issueTypeError != null -> InlineError(issueTypeError, retry = onIssueTypeRetry)
                    issueTypeLoading -> GhSpinner(Modifier.size(18.dp), color = g.fgMuted, strokeWidth = 2.dp)
                    issueType == null -> Text(tr("无"), fontSize = 13.sp, color = g.fgMuted)
                    else -> LabelChip(issueType.label, issueType.color ?: "6e7781")
                }
            }
        }
    }
}

/** 标签 / 指派人 / 里程碑的一个候选项 */
class MetaOpt(val key: String, val label: String, val avatar: String? = null, val color: String? = null)

/**
 * 读取仓库的候选项；milestoneByTitle 为 true 时里程碑以标题为 key（用于搜索筛选）。
 * reviewers 排除 exclude（PR 作者不能审查自己的 PR，GitHub 会直接返回 422）
 */
suspend fun loadMetaOptions(kind: String, owner: String, name: String, milestoneByTitle: Boolean = false, exclude: String? = null, optionByName: Boolean = false): List<MetaOpt> = when (kind) {
    "labels" -> GitHub.repoLabels(owner, name).map { MetaOpt(it.name, it.name, color = it.color) }
    "assignees" -> GitHub.repoAssignees(owner, name).map { MetaOpt(it.login, it.login, avatar = it.avatarUrl) }
    "reviewers" -> GitHub.reviewerCandidates(owner, name).filter { !it.login.equals(exclude, true) }
        .map { MetaOpt(it.login, it.login, avatar = it.avatarUrl) }
    "issueType" -> GitHub.issueTypeOptions(owner, name).filter { it.enabled }.map {
        if (optionByName) MetaOpt(it.name, it.name, color = issueTypeHex(it.color)) else it.toMetaOpt()
    }
    else -> GitHub.repoMilestones(owner, name).map { MetaOpt(if (milestoneByTitle) it.title else it.number.toString(), it.title) }
}

private class MetaOptions(val options: List<MetaOpt>?, val error: String?, val retry: () -> Unit)

/** 指派人一行里的「指派给 Copilot」入口 */
class CopilotAction(val busy: Boolean, val onClick: () -> Unit)

@Composable
private fun rememberMetaOptions(kind: String, owner: String, name: String, milestoneByTitle: Boolean = false, exclude: String? = null, optionByName: Boolean = false): MetaOptions {
    var loadError by remember { mutableStateOf<String?>(null) }
    var attempt by remember { mutableStateOf(0) }
    val options by produceState<List<MetaOpt>?>(null, kind, attempt) {
        value = null
        loadError = null
        value = try {
            loadMetaOptions(kind, owner, name, milestoneByTitle, exclude, optionByName)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Throwable) {
            loadError = e.message ?: tr("加载失败")
            null
        }
    }
    return MetaOptions(options, loadError) { attempt++ }
}

/** 候选项列表：多选为复选框，单选为单选框并带一个「无」选项 */
@Composable
private fun MetaOptionList(
    kind: String,
    state: MetaOptions,
    selected: MutableList<String>,
    single: Boolean,
    noneLabel: String,
    filter: String = "",
    enabled: Boolean = true,
    /** 多选时最多可选的个数；已达上限后未选中的选项不可再选，而不是静默丢弃 */
    maxSelect: Int? = null,
    requireSelection: Boolean = false,
) {
    val g = Gh.c
    val opts = state.options?.filter { filter.isBlank() || it.label.contains(filter.trim(), true) }
    when {
        state.error != null -> InlineError(state.error, retry = state.retry)
        opts == null -> com.mobilegh.ui.components.Loading(Modifier.fillMaxWidth().height(64.dp))
        state.options.isEmpty() -> Text(
            when (kind) { "labels" -> tr("这个仓库还没有标签"); "assignees" -> tr("没有可指派的人"); "reviewers" -> tr("没有可请求审查的协作者"); "issueType" -> tr("这个仓库还没有 Issue 类型"); else -> tr("没有开放的里程碑") },
            color = g.fgMuted, fontSize = 14.sp,
        )
        else -> Column(Modifier.heightIn(max = 360.dp).verticalScrollWithBar()) {
            if (single && !requireSelection) Row(
                Modifier.fillMaxWidth().clickable(enabled = enabled) { selected.clear() }, verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(selected.isEmpty(), { selected.clear() }, enabled = enabled)
                Text(noneLabel, color = g.fgMuted, fontSize = 14.sp)
            }
            opts.forEach { o ->
                val on = o.key in selected
                fun flip() {
                    if (single) { selected.clear(); selected.add(o.key) }
                    else if (on) selected.remove(o.key) else selected.add(o.key)
                }
                val locked = optionLocked(single, selected.size, on, maxSelect)
                val itemEnabled = enabled && !locked
                Row(Modifier.fillMaxWidth().clickable(enabled = itemEnabled) { flip() }, verticalAlignment = Alignment.CenterVertically) {
                    if (single) RadioButton(on, { flip() }, enabled = enabled)
                    else Checkbox(on, { flip() }, enabled = itemEnabled)
                    if (o.avatar != null) { Avatar(o.avatar, 22.dp); Spacer(Modifier.width(8.dp)) }
                    if (o.color != null) LabelChip(o.label, o.color) else Text(o.label, color = g.fg, fontSize = 14.sp)
                }
            }
            if (opts.isEmpty()) Text(tr("没有匹配的选项"), Modifier.padding(vertical = 8.dp), color = g.fgMuted, fontSize = 14.sp)
        }
    }
}

/**
 * 标签（多选）/ 指派人（多选）/ 审查者（多选，仅 PR）/ 里程碑（单选，可清空）选择框，保存后调用 onSaved 刷新
 */
@Composable
fun MetaDialog(
    kind: String,
    owner: String,
    name: String,
    number: Int,
    issue: Issue,
    pull: Pull? = null,
    issueType: com.mobilegh.data.IssueType? = null,
    onDismiss: () -> Unit,
    onSaved: () -> Unit,
) {
    val ctx = rememberCtx()
    val scope = rememberCoroutineScope()
    val single = kind == "milestone" || kind == "issueType"
    val title = when (kind) { "labels" -> tr("编辑标签"); "assignees" -> tr("编辑指派人"); "reviewers" -> trc("请求审查", "action"); "issueType" -> tr("选择 Issue 类型"); else -> tr("选择里程碑") }
    val initialReviewers = remember { mutableStateListOf<String>().apply { addAll(pull?.requestedReviewers.orEmpty().map { it.login }) } }
    val state = rememberMetaOptions(kind, owner, name, exclude = pull?.user?.login)
    val selected = remember {
        mutableStateListOf<String>().also {
            when (kind) {
                "labels" -> it.addAll(issue.labels.map { l -> l.name })
                "assignees" -> it.addAll(issue.assignees.map { a -> a.login })
                "reviewers" -> it.addAll(initialReviewers)
                "issueType" -> issueType?.let { type -> it.add(type.id) }
                else -> issue.milestone?.let { m -> it.add(m.number.toString()) }
            }
        }
    }
    var saving by remember { mutableStateOf(false) }

    GhDialog(title, { if (!saving) onDismiss() }, confirm = if (saving) tr("保存中…") else tr("保存"), confirmEnabled = !saving && state.options != null, onConfirm = {
        if (saving) return@GhDialog
        saving = true
        val submitted = selected.toList()
        scope.launch {
            try {
                when (kind) {
                    "labels" -> GitHub.setLabels(owner, name, number, submitted)
                    "assignees" -> GitHub.setAssignees(owner, name, number, submitted)
                    "reviewers" -> updateReviewers(
                        initialReviewers, submitted,
                        request = { GitHub.requestReviewers(owner, name, number, it) },
                        remove = { GitHub.removeReviewers(owner, name, number, it) },
                        onChanged = onSaved,
                    )
                    "issueType" -> GitHub.setIssueType(issue.nodeId ?: throw IllegalStateException(tr("缺少 Issue 节点 ID")), submitted.firstOrNull())
                    else -> GitHub.setMilestone(owner, name, number, submitted.firstOrNull()?.toIntOrNull())
                }
                ctx.toast(tr("已保存"))
                if (kind != "reviewers") onSaved()
                onDismiss()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Throwable) {
                ctx.toast(e.message ?: tr("保存失败，请检查是否有权限"))
            } finally {
                saving = false
            }
        }
    }) {
        var filter by remember { mutableStateOf("") }
        Column {
            // 选项较多时（超过 8 个）与列表筛选一样提供筛选框，方便在详情页找到标签 / 指派人
            if ((state.options?.size ?: 0) > 8) {
                CompactSearchField(filter, { filter = it }, tr("筛选"))
                Spacer(Modifier.height(8.dp))
            }
            MetaOptionList(kind, state, selected, single, if (kind == "issueType") tr("无类型") else tr("无里程碑"), filter = filter, enabled = !saving)
        }
    }
}

/**
 * 不直接写入 GitHub 的选择框：用于新建 Issue 的元数据和列表筛选。
 * freeText 允许直接输入用户名（候选列表之外的作者）；选择结果按候选项返回。
 */
@Composable
fun MetaPicker(
    kind: String,
    owner: String,
    name: String,
    title: String,
    initial: List<String>,
    onDismiss: () -> Unit,
    single: Boolean = kind == "milestone" || kind == "issueType",
    noneLabel: String = tr("无"),
    freeText: Boolean = false,
    milestoneByTitle: Boolean = false,
    /** Issue Type 搜索以名称为 key；详情和新建仍以 Node ID 为 key。 */
    optionByName: Boolean = false,
    /** 多选上限：达到后其余选项禁用，并在框内显示 [limitNote] */
    maxSelect: Int? = null,
    limitNote: String? = null,
    requireSelection: Boolean = false,
    onPick: (List<MetaOpt>) -> Unit,
) {
    val g = Gh.c
    val state = rememberMetaOptions(kind, owner, name, milestoneByTitle, optionByName = optionByName)
    val selected = remember { mutableStateListOf<String>().also { it.addAll(initial) } }
    var text by remember { mutableStateOf("") }
    val canConfirm = (state.options != null && (!requireSelection || selected.isNotEmpty())) || (freeText && text.isNotBlank())
    GhDialog(title, onDismiss, confirm = tr("确定"), confirmEnabled = canConfirm, onConfirm = {
        val opts = state.options.orEmpty()
        val typed = text.trim().removePrefix("@")
        val keys = if (freeText && single && typed.isNotEmpty() && selected.none { k -> opts.any { it.key == k } }) listOf(typed) else selected.toList()
        onPick(keys.map { k -> opts.firstOrNull { it.key == k } ?: MetaOpt(k, k) })
        onDismiss()
    }) {
        Column {
            val long = (state.options?.size ?: 0) > 8
            if (freeText || long) {
                GhField(
                    text, { text = it; if (freeText && single && it.isNotBlank()) selected.clear() },
                    if (freeText) tr("用户名") else tr("筛选"),
                    placeholder = if (freeText) tr("输入用户名或从下方选择") else null,
                )
                Spacer(Modifier.height(8.dp))
            }
            if (maxSelect != null && limitNote != null) {
                Text(limitNote, color = g.fgMuted, fontSize = 12.sp, modifier = Modifier.padding(bottom = 6.dp))
            }
            if (state.error != null && freeText) Text(tr("没能加载用户列表，可以直接输入用户名"), color = g.fgMuted, fontSize = 12.sp)
            else MetaOptionList(kind, state, selected, single, noneLabel, text.removePrefix("@"), maxSelect = maxSelect, requireSelection = requireSelection)
        }
    }
}

/** 编辑评论 / Issue 正文（带 Markdown 工具栏与预览）；title 非空时同时可改标题 */
@Composable
fun EditDialog(
    heading: String,
    initialTitle: String?,
    initialBody: String,
    contextRepo: String?,
    onDismiss: () -> Unit,
    busy: Boolean = false,
    onSave: (title: String, body: String) -> Unit,
) {
    var title by remember { mutableStateOf(initialTitle.orEmpty()) }
    var body by remember { mutableStateOf(editorValue(initialBody)) }
    var confirmDiscard by remember { mutableStateOf(false) }
    // 编辑已有内容不写草稿（服务器上的原文才是准的，草稿会过期）：有未保存的改动时先确认
    val dirty = isUnsavedChange(initialBody, body.text) || (initialTitle != null && isUnsavedChange(initialTitle, title))
    fun requestDismiss() {
        if (busy) return
        if (dirty) confirmDiscard = true else onDismiss()
    }
    GhDialog(
        heading, { requestDismiss() }, confirm = if (busy) tr("保存中…") else tr("保存"),
        confirmEnabled = !busy && body.text.isNotBlank() && (initialTitle == null || title.isNotBlank()),
        onConfirm = { onSave(title.trim(), body.text) },
    ) {
        Column(Modifier.heightIn(max = 420.dp).verticalScrollWithBar()) {
            if (initialTitle != null) {
                GhField(title, { if (!busy) title = it }, tr("标题"), allowEmoji = true)
            }
            MarkdownEditor(body, { if (!busy) body = it }, contextRepo = contextRepo, minLines = 6, modifier = Modifier.padding(top = if (initialTitle != null) 8.dp else 0.dp))
        }
    }
    if (confirmDiscard) DiscardChangesDialog(
        onKeep = { confirmDiscard = false },
        onDiscard = { confirmDiscard = false; onDismiss() },
    )
}

/** 关闭带未保存内容的对话框前的确认：「放弃」会丢失输入，「取消」回到编辑 */
@Composable
fun DiscardChangesDialog(onKeep: () -> Unit, onDiscard: () -> Unit) {
    GhDialog(tr("放弃修改？"), onKeep, confirm = tr("放弃"), danger = true, onConfirm = onDiscard) {
        Text(tr("未保存的内容将丢失。"), color = Gh.c.fg)
    }
}

/** 回复时附加在输入栏上方的引用条数据，不把大段 Markdown 塞进编辑框。 */
internal data class ReplyQuote(
    val author: String?,
    val excerpt: String,
    val sourceUrl: String? = null,
    val targetId: Long? = null,
    val mediaCount: Int = 0,
)

private val MD_IMAGE_REGEX = Regex("""!\[[^\]\n]*]\([^)\n]+\)""")
private val HTML_IMG_REGEX = Regex("""(?is)<img\b[^>]*>""")
private val HTML_VIDEO_REGEX = Regex("""(?is)<video\b[^>]*>.*?</video>|<video\b[^>]*>""")
private val MD_LINK_REGEX = Regex("""\[([^\]\n]+)]\([^)\n]+\)""")
private val HTML_TAG_REGEX = Regex("""<[^>]+>""")
private val MD_HEADING_PREFIX = Regex("""^#{1,6}\s+""")
private val MD_TASK_PREFIX = Regex("""^[-*+]\s+\[([ xX])]\s+""")
private val MULTI_SPACE_REGEX = Regex("""\s+""")
private val COMMENT_FRAGMENT_REGEX = Regex("""#(?:issuecomment|discussioncomment)-(\d+)""")
private val THREAD_URL_REGEX = Regex("""/(?:issues|pull|discussions)/(\d+)(?:$|\?|#(?!issuecomment-|discussioncomment-))""")
private val LEADING_MENTION_REGEX = Regex("""^@([A-Za-z0-9-]+)(?:\s*(?:写道|wrote)\s*[:：]?)?\s*$""")

/** 从原消息提取简洁的引用摘要，去掉原图/视频外链，避免编辑框塞满大串 Markdown 以及发出后重复加载图片。 */
internal fun buildReplyQuote(
    author: String?,
    rawBody: String?,
    sourceUrl: String? = null,
    targetId: Long? = null,
): ReplyQuote {
    val source = rawBody.orEmpty().replace("\r\n", "\n").trim()
    val rawLines = source.lines()
    // 若原消息本身包含引用头，优先取发言人自己的正文，避免层层套娃引用
    val nonQuoted = rawLines.filterNot { it.trimStart().startsWith(">") }
    val working = (if (nonQuoted.any { it.isNotBlank() }) nonQuoted else rawLines.map { it.trimStart().removePrefix(">").trimStart() })
        .joinToString("\n")

    var mediaCount = 0
    val imageTag = "[${tr("图片")}]"
    val videoTag = "[${tr("视频")}]"
    var cleaned = MD_IMAGE_REGEX.replace(working) { mediaCount++; " $imageTag " }
    cleaned = HTML_IMG_REGEX.replace(cleaned) { mediaCount++; " $imageTag " }
    cleaned = HTML_VIDEO_REGEX.replace(cleaned) { mediaCount++; " $videoTag " }
    cleaned = MD_LINK_REGEX.replace(cleaned) { it.groupValues[1] }
    cleaned = HTML_TAG_REGEX.replace(cleaned, " ")

    val lines = cleaned.lines().mapNotNull { raw ->
        var line = raw.trim()
        if (line.isEmpty()) return@mapNotNull null
        line = MD_HEADING_PREFIX.replace(line, "")
        line = MD_TASK_PREFIX.replace(line) { m -> if (m.groupValues[1].equals("x", true)) "☑ " else "☐ " }
        line = line.replace("**", "").replace("__", "").replace("`", "")
        line = MULTI_SPACE_REGEX.replace(line, " ").trim()
        line.takeIf { it.isNotEmpty() }
    }
    val joined = lines.take(4).joinToString(" ").trim()
    val excerpt = when {
        joined.isNotBlank() -> if (joined.length > 220) joined.take(219).trimEnd() + "…" else joined
        mediaCount > 1 -> "[${trf("图片 ×{0}", mediaCount)}]"
        mediaCount == 1 -> imageTag
        else -> tr("查看原文")
    }
    return ReplyQuote(
        author = author?.takeIf { it.isNotBlank() },
        excerpt = excerpt,
        sourceUrl = sourceUrl?.takeIf { it.isNotBlank() },
        targetId = targetId,
        mediaCount = mediaCount,
    )
}

/** 发送评论时将上方引用条拼装为标准 GitHub 引用块，保留原文跳转链接且不携带图片地址。 */
internal fun composeReplyWithQuote(replyText: String, quote: ReplyQuote?): String {
    val body = replyText.trim()
    if (quote == null) return body
    val header = when {
        !quote.author.isNullOrBlank() && !quote.sourceUrl.isNullOrBlank() -> "> **[@${quote.author}](${quote.sourceUrl})**"
        !quote.author.isNullOrBlank() -> "> **@${quote.author}**"
        !quote.sourceUrl.isNullOrBlank() -> "> **[${tr("查看原文")}](${quote.sourceUrl})**"
        else -> null
    }
    val quoteLines = quote.excerpt.trim().lines().map { it.trim() }.filter { it.isNotEmpty() }.take(3).map { "> $it" }
    val block = (listOfNotNull(header) + quoteLines).joinToString("\n")
    return if (body.isEmpty()) block else "$block\n\n$body"
}

internal data class QuotedSourceCandidate(
    val key: String,
    val listIndex: Int,
    val author: String?,
    val rawText: String?,
    val html: String? = null,
    val commentId: Long? = null,
    val isBody: Boolean = false,
)

private fun normalizeForQuoteMatch(text: String): String {
    var s = MD_IMAGE_REGEX.replace(text, " ")
    s = HTML_IMG_REGEX.replace(s, " ")
    s = HTML_VIDEO_REGEX.replace(s, " ")
    s = MD_LINK_REGEX.replace(s) { it.groupValues[1] }
    s = HTML_TAG_REGEX.replace(s, " ")
    return MULTI_SPACE_REGEX.replace(s, " ").trim().lowercase()
}

/** 将评论里的引用块解析到同线程中对应的原文卡片（优先按评论锚点精确匹配，再按正文片段回退匹配）。 */
internal fun resolveThreadQuoteTarget(
    block: HtmlBlock.Quote,
    candidates: List<QuotedSourceCandidate>,
    threadNumber: Int? = null,
): QuotedSourceCandidate? = resolveThreadQuoteTarget(block.toQuoteInfo(), candidates, threadNumber)

internal fun resolveThreadQuoteTarget(
    quote: com.mobilegh.ui.components.QuoteInfo,
    candidates: List<QuotedSourceCandidate>,
    threadNumber: Int? = null,
): QuotedSourceCandidate? {
    if (candidates.isEmpty()) return null
    val links = quote.links
    for (link in links) {
        COMMENT_FRAGMENT_REGEX.find(link)?.groupValues?.get(1)?.toLongOrNull()?.let { cid ->
            candidates.firstOrNull { it.commentId == cid }?.let { return it }
        }
    }
    if (threadNumber != null) {
        for (link in links) {
            val match = THREAD_URL_REGEX.find(link)?.groupValues?.get(1)?.toIntOrNull()
            if (match == threadNumber) {
                candidates.firstOrNull { it.isBody }?.let { return it }
            }
        }
    }
    val plain = quote.text
    val lines = plain.lines().map { it.trim() }.filter { it.isNotEmpty() }
    var hintedAuthor: String? = null
    val contentLines = mutableListOf<String>()
    lines.forEachIndexed { idx, line ->
        val m = if (idx == 0) LEADING_MENTION_REGEX.matchEntire(line) else null
        if (m != null) {
            hintedAuthor = m.groupValues[1]
        } else {
            val cleaned = line.replace("[${tr("图片")}]", "").replace("[${tr("视频")}]", "").trim()
            if (cleaned.length >= 4) contentLines.add(cleaned)
        }
    }
    val ordered = buildList {
        if (hintedAuthor != null) {
            addAll(candidates.asReversed().filter { it.author.equals(hintedAuthor, ignoreCase = true) })
        }
        addAll(candidates.asReversed().filterNot { hintedAuthor != null && it.author.equals(hintedAuthor, ignoreCase = true) })
    }
    val snippets = buildList {
        val full = normalizeForQuoteMatch(contentLines.joinToString(" ")).removeSuffix("…")
        if (full.length >= 4) {
            add(full.take(48))
            if (full.length > 20) add(full.take(20))
        }
        contentLines.forEach { line ->
            val norm = normalizeForQuoteMatch(line).removeSuffix("…")
            if (norm.length >= 4) add(norm.take(36))
        }
    }.distinct()
    if (snippets.isNotEmpty()) {
        for (candidate in ordered) {
            val source = normalizeForQuoteMatch(candidate.rawText ?: candidate.html.orEmpty())
            if (source.isBlank()) continue
            if (snippets.any { it in source }) return candidate
        }
    }
    if (hintedAuthor != null) {
        ordered.firstOrNull { it.author.equals(hintedAuthor, ignoreCase = true) }?.let { return it }
    }
    if (quote.hasMedia || "[${tr("图片")}]" in plain || "[${tr("视频")}]" in plain) {
        return ordered.firstOrNull { candidate ->
            val raw = candidate.rawText.orEmpty()
            val html = candidate.html.orEmpty()
            "<img" in html || "<video" in html || "![" in raw
        }
    }
    return null
}

@Composable
internal fun ReplyQuoteBanner(
    quote: ReplyQuote,
    onClear: () -> Unit,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
) {
    val g = Gh.c
    val shape = RoundedCornerShape(8.dp)
    val title = quote.author?.let { trf("引用 @{0}", it) } ?: tr("引用正文")
    Row(
        modifier
            .fillMaxWidth()
            .clip(shape)
            .background(g.canvasSubtle)
            .border(1.dp, g.borderMuted, shape)
            .then(if (onClick != null) Modifier.clickable(onClickLabel = tr("跳转到引用原文"), onClick = onClick) else Modifier)
            .drawBehind {
                drawRect(g.accent, topLeft = Offset.Zero, size = Size(3.dp.toPx(), size.height))
            }
            .padding(start = 10.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Oc(R.drawable.oc_quote, g.accent, 12.dp)
                Text(title, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = g.accent, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (quote.mediaCount > 0) {
                    Row(
                        Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .background(g.canvas)
                            .border(1.dp, g.borderMuted, RoundedCornerShape(4.dp))
                            .padding(horizontal = 5.dp, vertical = 1.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        Oc(R.drawable.oc_file_media, g.fgMuted, 10.dp)
                        Text(
                            if (quote.mediaCount > 1) trf("图片 ×{0}", quote.mediaCount) else tr("图片"),
                            fontSize = 10.sp,
                            color = g.fgMuted,
                            maxLines = 1,
                        )
                    }
                }
            }
            Text(
                quote.excerpt,
                fontSize = 12.5.sp,
                lineHeight = 17.sp,
                color = g.fgMuted,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        IconButton(
            onClick = onClear,
            modifier = Modifier.size(32.dp).semantics { contentDescription = tr("取消引用") },
        ) {
            Oc(R.drawable.oc_x, g.fgMuted, 15.dp)
        }
    }
}

/**
 * 页面底部的评论输入栏。胶囊只放正文和表情，附件与发送独立在外，把宽度让给文字。
 * 点正文打开全屏；表情在胶囊里直接插入，不进入全屏。草稿仍绑在这一栏上。
 */
@Composable
internal fun CommentComposerBar(
    value: TextFieldValue,
    onValueChange: (TextFieldValue) -> Unit,
    preview: Boolean,
    onPreviewChange: (Boolean) -> Unit,
    contextRepo: String?,
    sending: Boolean,
    draft: DraftController,
    placeholder: String = tr("写评论…"),
    onSend: () -> Unit,
    /** 非空时工具栏显示附件按钮（Issue / PR 评论）；[onAttach] 弹文件选择并负责上传与插入 */
    onAttach: (() -> Unit)? = null,
    uploading: String? = null,
    quote: ReplyQuote? = null,
    onClearQuote: (() -> Unit)? = null,
    onQuoteClick: (() -> Unit)? = null,
    openEditorSignal: Int = 0,
) {
    val g = Gh.c
    var fullscreenEdit by remember { mutableStateOf(false) }
    LaunchedEffect(openEditorSignal) {
        if (openEditorSignal > 0) fullscreenEdit = true
    }
    val canSend = !sending && uploading == null && value.text.isNotBlank()
    val attachmentLabel = trc("添加附件", "comment")

    Column(Modifier.background(g.canvas).navigationBarsPadding()) {
        HDivider()
        if (uploading != null) {
            Row(
                Modifier.fillMaxWidth().background(g.canvasSubtle).padding(horizontal = 14.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                GhSpinner(Modifier.size(14.dp), strokeWidth = 2.dp)
                Text(trf("正在上传 {0}", uploading), fontSize = 12.sp, color = g.fgMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (quote != null && onClearQuote != null) {
            ReplyQuoteBanner(
                quote = quote,
                onClear = onClearQuote,
                onClick = onQuoteClick,
                modifier = Modifier.padding(start = 12.dp, end = 12.dp, top = 8.dp),
            )
        }
        Row(
            Modifier.fillMaxWidth().padding(start = if (onAttach == null) 12.dp else 4.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (onAttach != null) {
                OcButton(R.drawable.oc_paperclip, onAttach, g.fgMuted, description = attachmentLabel)
            }
            Row(
                Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(24.dp))
                    .background(g.canvasSubtle)
                    .border(1.dp, g.borderMuted, RoundedCornerShape(24.dp)),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .clickable(role = Role.Button, onClick = { fullscreenEdit = true })
                        .padding(start = 16.dp, end = 2.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    Text(
                        text = if (value.text.isBlank()) placeholder else value.text,
                        color = if (value.text.isBlank()) g.fgMuted else g.fg,
                        fontSize = 15.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                EmojiInsertButton(value, onValueChange, enabled = !sending, description = tr("在评论中插入表情"))
            }
            CommentSendButton(canSend, sending, onSend)
        }
        DraftBinding(draft, DraftValue(body = value.text))
    }

    val sendButton: @Composable () -> Unit = {
        if (onAttach != null) {
            OcButton(R.drawable.oc_paperclip, onAttach, g.fgMuted, description = attachmentLabel)
        }
        CommentSendButton(canSend, sending) {
            fullscreenEdit = false
            onPreviewChange(false)
            onSend()
        }
    }

    if (fullscreenEdit || preview) {
        MarkdownFullscreenSheet(
            value = value,
            onValueChange = onValueChange,
            preview = preview,
            onPreviewChange = onPreviewChange,
            contextRepo = contextRepo,
            onDismiss = {
                fullscreenEdit = false
                onPreviewChange(false)
            },
            placeholder = tr("发表评论（支持 Markdown）"),
            header = if ((quote != null && onClearQuote != null) || uploading != null) ({
                Column {
                    if (uploading != null) {
                        Row(
                            Modifier.fillMaxWidth().background(g.canvasSubtle).padding(horizontal = 14.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            GhSpinner(Modifier.size(14.dp), strokeWidth = 2.dp)
                            Text(trf("正在上传 {0}", uploading), fontSize = 12.sp, color = g.fgMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    if (quote != null && onClearQuote != null) {
                        ReplyQuoteBanner(
                            quote = quote,
                            onClear = onClearQuote,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        )
                    }
                }
            }) else null,
            previewText = composeReplyWithQuote(value.text, quote),
            trailing = sendButton,
        )
    }
}

@Composable
private fun CommentSendButton(enabled: Boolean, sending: Boolean, onSend: () -> Unit) {
    val g = Gh.c
    val label = tr("发表评论")
    GhTooltip(label) {
        IconButton(onClick = onSend, enabled = enabled, modifier = Modifier.semantics { contentDescription = label }) {
            Box(
                Modifier.size(40.dp).background(if (enabled) g.accent else g.neutralMuted, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                if (sending) GhSpinner(Modifier.size(19.dp), color = g.fgMuted, strokeWidth = 2.dp)
                else Oc(R.drawable.oc_arrow_up, if (enabled) MaterialTheme.colorScheme.onPrimary else g.fgMuted, 22.dp)
            }
        }
    }
}

/** Keep each confirmed reviewer change so a retry only sends the remaining work. */
internal suspend fun updateReviewers(
    current: MutableList<String>,
    submitted: List<String>,
    request: suspend (List<String>) -> Unit,
    remove: suspend (List<String>) -> Unit,
    onChanged: () -> Unit = {},
) {
    val added = submitted.filter { it !in current }
    val removed = current.filter { it !in submitted }
    if (added.isNotEmpty()) {
        request(added)
        current.addAll(added)
        onChanged()
    }
    if (removed.isNotEmpty()) {
        remove(removed)
        current.removeAll(removed)
        onChanged()
    }
}

/** Reconcile the optimistic count with the server's final toggle state. */
internal fun optimisticReactionKnownMine(recorded: Boolean?, beforeCount: Int): Boolean? =
    recorded ?: if (beforeCount == 0) false else null

internal fun settledReactionCount(before: Int, wasMine: Boolean, isMine: Boolean): Int =
    (before + if (isMine) { if (wasMine) 0 else 1 } else -1).coerceAtLeast(0)

/** 多选已达上限时，未选中的选项不可再选（单选从不锁定） */
internal fun optionLocked(single: Boolean, selectedCount: Int, isSelected: Boolean, maxSelect: Int?): Boolean =
    !single && maxSelect != null && !isSelected && selectedCount >= maxSelect

/** 有未保存的输入需要确认：内容非空且与打开时不同 */
internal fun isUnsavedChange(initial: String, current: String): Boolean = current.isNotBlank() && current != initial

/** Quoting must never replace a comment that the user has already composed. */
internal fun appendQuotedReply(current: String, login: String?, text: String?): String {
    val quote = text.orEmpty().trim().lines().joinToString("\n") { "> $it" }
    val heading = login?.let { trf("@{0} 写道：\n\n", it) }.orEmpty()
    val prefix = if (current.isEmpty()) "" else current + if (current.endsWith("\n\n")) "" else "\n\n"
    return "$prefix$heading$quote\n\n"
}

internal typealias Reviewer = Pair<User, String?>

internal class ReviewerListState(val sorted: List<Reviewer>, totalCount: Int? = null) {
    val preview = sorted.take(3)
    val total = (totalCount ?: sorted.size).coerceAtLeast(sorted.size)
    val remaining = (total - preview.size).coerceAtLeast(0)
}

internal fun reviewerListState(reviewers: List<Reviewer>, totalCount: Int? = null) = ReviewerListState(
    reviewers.sortedBy { (_, state) ->
        when (state) {
            "CHANGES_REQUESTED" -> 0
            "APPROVED" -> 1
            null -> 2
            "COMMENTED" -> 3
            else -> 4
        }
    },
    totalCount = totalCount,
)

private fun reviewLabel(state: String?) = when (state) {
    "CHANGES_REQUESTED" -> tr("请求修改")
    "APPROVED" -> tr("已批准")
    "COMMENTED" -> tr("已评论")
    "DISMISSED" -> tr("已驳回")
    else -> tr("等待审查")
}

internal fun filterReviewers(reviewers: List<Reviewer>, input: String): List<Reviewer> {
    val term = input.trim()
    if (term.isEmpty()) return reviewers
    return reviewers.filter { (user, state) ->
        user.login.contains(term, true) || reviewLabel(state).contains(term, true) || state?.contains(term, true) == true
    }
}

@Composable
private fun ReviewerList(
    model: ReviewerListState,
    onViewAll: (() -> Unit)?,
    rerequest: ((String) -> Unit)?,
) {
    val g = Gh.c
    val nav = LocalNav.current
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (model.total > 0) Text(trf("共 {0} 位", model.total), fontSize = 12.sp, color = g.fgMuted)
        model.preview.forEach { (user, state) ->
            Row(
                Modifier.fillMaxWidth().clickable { nav.push(Screen.Profile(user.login)) }.padding(vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Avatar(user.avatarUrl, 18.dp)
                Spacer(Modifier.width(6.dp))
                Column(Modifier.weight(1f)) {
                    Text(user.login, fontSize = 13.sp, color = g.fg, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    ReviewStatus(state)
                }
                RerequestButton(user.login, state, rerequest)
            }
        }
        if (onViewAll != null) Text(
            if (model.remaining > 0) trf("还有 {1} 位，查看全部 {0} 位", model.total, model.remaining) else tr("查看全部审查者"),
            Modifier.fillMaxWidth().clickable(onClick = onViewAll).padding(vertical = 10.dp),
            fontSize = 13.sp, color = g.accent,
        )
    }
}

@Composable
internal fun ReviewStatus(state: String?) {
    val g = Gh.c
    val (icon, color) = when (state) {
        "APPROVED" -> R.drawable.oc_check to g.success
        "CHANGES_REQUESTED" -> R.drawable.oc_file_diff to g.danger
        "COMMENTED" -> R.drawable.oc_comment to g.fgMuted
        "DISMISSED" -> R.drawable.oc_circle_slash to g.fgMuted
        else -> R.drawable.oc_dot_fill to g.attention
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Oc(icon, color, 14.dp)
        Spacer(Modifier.width(4.dp))
        Text(reviewLabel(state), fontSize = 13.sp, color = color)
    }
}

@Composable
internal fun RerequestButton(login: String, state: String?, rerequest: ((String) -> Unit)?, enabled: Boolean = true) {
    if (rerequest != null && (state == "APPROVED" || state == "CHANGES_REQUESTED" || state == "COMMENTED")) {
        OcButton(R.drawable.oc_sync, { rerequest(login) }, tint = Gh.c.fgMuted, enabled = enabled, description = tr("重新请求审查"))
    }
}
