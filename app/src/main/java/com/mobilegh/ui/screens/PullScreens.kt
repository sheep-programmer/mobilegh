package com.mobilegh.ui.screens

import com.mobilegh.ui.theme.Mono
import androidx.compose.foundation.background
import com.mobilegh.ui.components.Skeleton
import com.mobilegh.ui.components.GhProgressBar
import com.mobilegh.ui.components.verticalScrollWithBar
import com.mobilegh.ui.components.CardDropdownMenu
import com.mobilegh.ui.components.Loading
import com.mobilegh.ui.components.MetadataRow
import com.mobilegh.ui.components.ScrollbarLazyColumn
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mobilegh.R
import com.mobilegh.data.ApiException
import com.mobilegh.data.BodySegment
import com.mobilegh.data.Checks
import com.mobilegh.data.CheckRun
import com.mobilegh.data.CheckAnnotation
import com.mobilegh.data.CommitFile
import com.mobilegh.data.repoGroup
import com.mobilegh.data.RepoWrite
import com.mobilegh.data.CommitStatus
import com.mobilegh.data.SuggestionCommit
import com.mobilegh.data.commit
import com.mobilegh.ui.components.GhField
import com.mobilegh.ui.components.CompactSearchField
import com.mobilegh.ui.components.OcButton
import com.mobilegh.data.GitHub
import com.mobilegh.data.FileReviewState
import com.mobilegh.data.ReviewPosition
import com.mobilegh.data.ReviewProgressApi
import com.mobilegh.data.Pull
import com.mobilegh.nav.Pager
import com.mobilegh.nav.PagerPage
import com.mobilegh.nav.rememberBrowsePager
import com.mobilegh.data.ReviewComment
import com.mobilegh.data.Suggestion
import com.mobilegh.data.filterDiffWhitespace
import com.mobilegh.data.groupCheckRunAnnotations
import com.mobilegh.data.Session
import com.mobilegh.data.DraftValue
import com.mobilegh.data.ThreadAccess
import com.mobilegh.data.splitSuggestions
import com.mobilegh.ui.components.DraftBinding
import com.mobilegh.ui.components.rememberDraft
import com.mobilegh.nav.LocalEntry
import com.mobilegh.nav.LocalNav
import com.mobilegh.nav.Screen
import com.mobilegh.nav.act
import com.mobilegh.nav.rememberLoader
import com.mobilegh.nav.rememberBrowseLoader
import com.mobilegh.nav.retain
import com.mobilegh.ui.components.Avatar
import com.mobilegh.ui.components.DiffLine
import com.mobilegh.ui.components.DiffModeToggle
import com.mobilegh.ui.components.DiffRow
import com.mobilegh.ui.components.SplitDiffRow
import com.mobilegh.ui.components.SplitScroll
import com.mobilegh.ui.components.splitRows
import com.mobilegh.ui.components.GhButton
import com.mobilegh.ui.components.GhDialog
import com.mobilegh.ui.components.HDivider
import com.mobilegh.ui.components.HtmlView
import com.mobilegh.ui.components.InlineError
import com.mobilegh.ui.components.LoadBox
import com.mobilegh.ui.components.MarkdownEditor
import com.mobilegh.ui.components.editorValue
import com.mobilegh.ui.components.MarkdownPreview
import com.mobilegh.ui.components.MenuAction
import com.mobilegh.ui.components.Oc
import com.mobilegh.ui.components.openHtmlLink
import com.mobilegh.ui.components.TranslationMoreMenu
import com.mobilegh.ui.components.MoreMenu
import com.mobilegh.ui.components.addNumberAction
import com.mobilegh.ui.components.Page
import com.mobilegh.ui.components.Pill
import com.mobilegh.ui.components.SectionActionChip
import com.mobilegh.ui.components.Segmented
import com.mobilegh.ui.components.copy
import com.mobilegh.ui.components.fmtDuration
import com.mobilegh.ui.components.parsePatch
import com.mobilegh.ui.components.relTime
import com.mobilegh.ui.components.rememberCtx
import com.mobilegh.ui.components.toast
import com.mobilegh.ui.components.MdText
import com.mobilegh.ui.theme.CodeStyle
import com.mobilegh.ui.theme.Gh
import kotlinx.coroutines.launch
import kotlinx.coroutines.async
import com.mobilegh.i18n.tr
import com.mobilegh.i18n.trf

// ============ 行内审查评论 ============

/** 讨论串：根评论 + 按时间排序的回复 */
class ReviewThread(val root: ReviewComment, val replies: List<ReviewComment>) {
    val path: String get() = root.path.orEmpty()
    val resolved: Boolean get() = root.resolved
    val outdated: Boolean get() = root.outdated
    val id: Long get() = root.id
    val size: Int get() = replies.size + 1

    /** 评论锚定的行号：side=LEFT 指旧文件的行，RIGHT（默认）指新文件的行 */
    val side: String get() = (root.side ?: "RIGHT").uppercase()
    val line: Int? get() = root.line
    val startLine: Int? get() = root.startLine
    val diffHunk: String? get() = root.diffHunk
}

/** 按 inReplyToId 组装讨论串（REST 里回复是独立的一条评论） */
fun groupReviewThreads(comments: List<ReviewComment>): List<ReviewThread> {
    if (comments.isEmpty()) return emptyList()
    val byId = comments.associateBy { it.id }
    val replies = HashMap<Long, MutableList<ReviewComment>>()
    val roots = ArrayList<ReviewComment>()
    comments.forEach { c ->
        val parent = c.inReplyToId
        if (parent != null && byId.containsKey(parent)) replies.getOrPut(parent) { ArrayList() }.add(c) else roots.add(c)
    }
    return roots.map { r ->
        ReviewThread(r, replies[r.id].orEmpty().sortedBy { it.createdAt ?: "" })
    }.sortedBy { it.root.createdAt ?: "" }
}

private class FileThreads(
    val level: List<ReviewThread>,
    /** 键为 "R:新行号" 或 "L:旧行号" */
    val byLine: Map<String, List<ReviewThread>>,
    val outdated: List<ReviewThread>,
) {
    val comments: Int get() = level.sumOf { it.size } + byLine.values.sumOf { l -> l.sumOf { it.size } } + outdated.sumOf { it.size }
}

internal const val PULL_FILE_LIMIT = 3000
private const val FILE_PAGE_SIZE = 50

internal fun morePullFiles(page: Int, received: Int, total: Int) =
    received == FILE_PAGE_SIZE && page * FILE_PAGE_SIZE < minOf(PULL_FILE_LIMIT, total)

@kotlinx.serialization.Serializable
private data class PullFileSnapshot(val revision: Pull, val raw: List<CommitFile>) {
    val files by lazy { raw.map(::ParsedFile) }
}

private class FilePages {
    var first: PullFileSnapshot? = null
    var pager: Pager<ParsedFile>? = null
}

private fun lineKeys(d: DiffLine): List<String> = when (d.kind) {
    '+' -> listOfNotNull(d.newNo?.let { "R:$it" })
    '-' -> listOfNotNull(d.oldNo?.let { "L:$it" })
    ' ' -> listOfNotNull(d.newNo?.let { "R:$it" }, d.oldNo?.let { "L:$it" })
    else -> emptyList()
}

/** 把讨论串挂到 diff 行上；行不在当前 diff 中（已过时或超出 hunk）的放到文件末尾 */
private fun anchorThreads(threads: List<ReviewThread>, pf: ParsedFile): FileThreads {
    val scope = threads
    if (scope.isEmpty()) return FileThreads(emptyList(), emptyMap(), emptyList())
    val visible = pf.lines.flatMap(::lineKeys).toHashSet()
    val level = ArrayList<ReviewThread>()
    val byLine = HashMap<String, MutableList<ReviewThread>>()
    val outdated = ArrayList<ReviewThread>()
    scope.forEach { t ->
        val line = t.line
        val key = line?.let { (if (t.side == "LEFT") "L:" else "R:") + it }
        when {
            t.root.fileLevel && !t.outdated -> level.add(t)
            !t.outdated && key != null && key in visible -> byLine.getOrPut(key) { ArrayList() }.add(t)
            else -> outdated.add(t)
        }
    }
    return FileThreads(level, byLine, outdated)
}

/** 评论所在行在原文件中的内容（用于「应用建议」的对照） */
private fun originalLines(pf: ParsedFile, t: ReviewThread): List<String>? {
    if (t.side == "LEFT" || t.root.startSide == "LEFT" || t.outdated) return null
    val line = t.line ?: return null
    val from = t.startLine ?: line
    if (from !in 1..line) return null
    val picked = pf.lines.filter { it.newNo != null && it.newNo in from..line && it.kind != '-' }.map { it.text }
    return picked.takeIf { it.size == line - from + 1 }?.map { it.removeSuffix("\r") }
}

@Composable
private fun ReviewThreadCard(
    owner: String,
    name: String,
    thread: ReviewThread,
    original: List<String>?,
    expanded: Boolean,
    onToggle: () -> Unit,
    onReply: () -> Unit,
    /** null 表示没有权限（需要写权限或是 PR 作者），不显示「标记为已解决」 */
    onResolve: ((Boolean) -> Unit)?,
    onEdit: (ReviewComment) -> Unit,
    onDelete: (ReviewComment) -> Unit,
    onApply: ((String) -> Unit)?,
    moderation: CommentModeration,
) {
    val g = Gh.c
    val nav = LocalNav.current
    val ctx = rememberCtx()
    val base = "https://github.com/$owner/$name/blob/HEAD/"
    val me = Session.login
    val shape = RoundedCornerShape(6.dp)
    Column(Modifier.padding(horizontal = 8.dp, vertical = 4.dp)) {
        if (!expanded) {
            Row(
                Modifier.fillMaxWidth().clip(shape).background(g.canvasSubtle)
                    .border(1.dp, g.border, shape).clickable(onClick = onToggle)
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Oc(
                    when {
                        thread.outdated -> R.drawable.oc_clock
                        thread.resolved -> R.drawable.oc_check_circle
                        else -> R.drawable.oc_comment
                    },
                    if (thread.resolved) g.done else if (thread.outdated) g.fgMuted else g.accent, 14.dp,
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    trf("{0} 发起的讨论，共 {1} 条评论", thread.root.user?.login ?: "ghost", thread.size) +
                        if (thread.resolved) tr("（已解决）") else if (thread.outdated) tr("（已过时）") else "",
                    Modifier.weight(1f), fontSize = 12.sp, color = g.fgMuted, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Text(tr("展开"), fontSize = 12.sp, color = g.accent)
            }
            return@Column
        }
        Column(Modifier.fillMaxWidth().clip(shape).border(1.dp, g.border, shape)) {
            Row(
                Modifier.fillMaxWidth().background(g.canvasSubtle)
                    .padding(start = 10.dp, end = 0.dp, top = 2.dp, bottom = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (thread.resolved) { Pill(tr("已解决"), g.done); Spacer(Modifier.width(6.dp)) }
                if (thread.outdated) { Pill(tr("已过时"), g.attention); Spacer(Modifier.width(6.dp)) }
                Text(
                    when {
                        thread.root.fileLevel -> tr("文件评论")
                        thread.line != null -> trf("第 {0} 行", thread.line) + if (thread.side == "LEFT") tr("（删除）") else ""
                        else -> thread.root.originalLine?.let { trf("原第 {0} 行", it) } ?: ""
                    },
                    Modifier.weight(1f), fontSize = 12.sp, color = g.fgMuted, maxLines = 1,
                )
                SectionActionChip(tr("收起"), onClick = onToggle)
            }
            // 已过时的评论无法挂到当前 diff，用评论时的 diff 片段（最后几行）还原上下文
            if (thread.outdated) thread.diffHunk?.let { hunk ->
                val tail = remember(hunk) { parsePatch(hunk).filter { it.kind != '@' }.takeLast(4) }
                tail.forEach { d -> DiffRow(d, g, thread.path) }
            }
            val all = listOf(thread.root) + thread.replies
            all.forEachIndexed { i, c ->
                if (i > 0) HDivider()
                Row(
                    Modifier.fillMaxWidth().padding(start = 10.dp, end = 10.dp, top = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val commentAuthor = c.user?.login
                    Avatar(c.user?.avatarUrl, 22.dp, if (commentAuthor != null) Modifier.clickable { nav.push(Screen.Profile(commentAuthor)) } else Modifier)
                    Spacer(Modifier.width(8.dp))
                    Text(c.user?.login ?: "ghost", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = g.fg, maxLines = 1)
                    Spacer(Modifier.width(6.dp))
                    Text(relTime(c.createdAt), fontSize = 12.sp, color = g.fgMuted, maxLines = 1)
                    Spacer(Modifier.weight(1f))
                    com.mobilegh.ui.components.MoreMenu(buildList {
                        add(MenuAction(tr("复制链接")) { ctx.copy(c.htmlUrl) })
                        moderation.action(c.nodeId)?.let { add(it) }
                        if (c.user?.login == me) {
                            add(MenuAction(tr("编辑")) { onEdit(c) })
                            add(MenuAction(tr("删除"), danger = true) { onDelete(c) })
                        }
                    }, g.fgMuted)
                }
                ModeratedBody(c.nodeId, c.nodeId?.let(moderation.comments::get)) {
                    CommentBody(c, "$owner/$name", base, original, onApply)
                    if (Session.token != null) ReactionBar(c.reactions, Modifier.padding(horizontal = 10.dp, vertical = 4.dp)) {
                        GitHub.toggleReviewReaction(owner, name, c.id, it)
                    }
                }
            }
            Row(
                Modifier.fillMaxWidth().padding(start = 6.dp, end = 8.dp, top = 2.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SectionActionChip(tr("回复")) { onReply() }
                if (thread.root.threadId != null && onResolve != null) {
                    SectionActionChip(if (thread.resolved) tr("重新打开") else tr("标记为已解决")) { onResolve(!thread.resolved) }
                }
            }
        }
    }
}

/** 一条评论的正文：含```suggestion 块时按「文字段 + 建议框」渲染 */
@Composable
private fun CommentBody(c: ReviewComment, repo: String, baseUrl: String, original: List<String>?, onApply: ((String) -> Unit)?) {
    val g = Gh.c
    val body = c.body.orEmpty()
    val segments = remember(body) {
        if (body.contains("```")) splitSuggestions(body, c.line ?: 1).takeIf { l -> l.any { it is BodySegment.Suggest } }.orEmpty() else emptyList()
    }
    if (segments.isEmpty()) {
        val html = c.bodyHtml
        if (html.isNullOrBlank()) Text(body, Modifier.padding(horizontal = 10.dp, vertical = 6.dp), fontSize = 14.sp, color = g.fg)
        else HtmlView(html, Modifier.padding(horizontal = 4.dp, vertical = 2.dp), baseUrl = baseUrl)
        return
    }
    Column(Modifier.padding(horizontal = 8.dp, vertical = 4.dp)) {
        segments.forEach { seg ->
            when (seg) {
                // 文字部分交给 GitHub 渲染（与网页一致）；建议块在本地绘制成对照框
                is BodySegment.Text -> if (seg.text.isNotBlank()) MarkdownPreview(seg.text.trim(), repo)
                is BodySegment.Suggest -> SuggestionBox(seg.suggestion, original, onApply)
            }
        }
    }
}

/** 建议更改：左为原文（红），右为建议（绿），底部「应用建议 / 复制建议」 */
@Composable
private fun SuggestionBox(s: Suggestion, original: List<String>?, onApply: ((String) -> Unit)?) {
    val g = Gh.c
    val ctx = rememberCtx()
    val canvas = g.canvas
    Column(Modifier.fillMaxWidth().padding(vertical = 6.dp).clip(RoundedCornerShape(6.dp)).border(1.dp, g.border, RoundedCornerShape(6.dp))) {
        Row(
            Modifier.fillMaxWidth().background(g.canvasSubtle).padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Oc(R.drawable.oc_light_bulb, g.attention, 14.dp)
            Spacer(Modifier.width(6.dp))
            Text(tr("建议的更改"), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = g.fg)
            Spacer(Modifier.weight(1f))
            if (original != null && original.isNotEmpty()) Text(trf("第 {0} 行", s.startLine), fontSize = 11.sp, color = g.fgMuted)
        }
        original?.forEach { line ->
            Row(Modifier.fillMaxWidth().background(g.diffDel).padding(horizontal = 8.dp, vertical = 2.dp)) {
                Text("−", Modifier.width(12.dp), style = CodeStyle, color = g.danger)
                Text(line, Modifier.weight(1f), style = CodeStyle, color = g.fg)
            }
        }
        s.newText.split('\n').forEach { line ->
            Row(Modifier.fillMaxWidth().background(g.diffAdd).padding(horizontal = 8.dp, vertical = 2.dp)) {
                Text("+", Modifier.width(12.dp), style = CodeStyle, color = g.success)
                Text(line, Modifier.weight(1f), style = CodeStyle, color = g.fg)
            }
        }
        Row(Modifier.fillMaxWidth().background(canvas).padding(6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (!original.isNullOrEmpty() && onApply != null) {
                GhButton(tr("应用建议"), icon = R.drawable.oc_check) { onApply(s.newText) }
            }
            GhButton(tr("复制建议"), icon = R.drawable.oc_copy) { ctx.copy(s.newText, tr("建议代码已复制")) }
        }
    }
}

// ============ 发表评论的输入框 ============

/** 行内评论的目标：文件 / 行号 / 回复对象 */
class CommentTarget(
    val path: String,
    val line: Int?,
    val side: String = "RIGHT",
    val preview: String? = null,
    val replyTo: ReviewComment? = null,
    val edit: ReviewComment? = null,
    val startLine: Int? = null,
) {
    fun includes(path: String, side: String, number: Int?): Boolean =
        this.path == path && this.side == side && line != null && number != null && number in (startLine ?: line)..line
}

@Composable
private fun CommentComposer(
    owner: String,
    name: String,
    number: Int,
    commitId: String?,
    target: CommentTarget,
    onRange: () -> Unit,
    onDismiss: () -> Unit,
    onDone: () -> Unit,
) {
    val g = Gh.c
    val ctx = rememberCtx()
    val entry = LocalEntry.current
    // 新评论与回复按位置保存草稿（关闭后再打开仍在）；编辑已有评论不写草稿，以服务器上的原文为准
    val draftKey = when {
        target.replyTo != null -> "review-reply:${owner.lowercase()}/${name.lowercase()}:$number:${target.replyTo.id}"
        else -> "review-new:${owner.lowercase()}/${name.lowercase()}:$number:${target.path}:${target.line ?: "file"}:${target.side}"
    }
    val draft = rememberDraft(target.startLine?.let { "$draftKey:$it" } ?: draftKey)
    val isEdit = target.edit != null
    val initialText = target.edit?.body.orEmpty()
    var body by remember { mutableStateOf(editorValue(if (isEdit) initialText else draft.initial.body)) }
    var sending by remember { mutableStateOf(false) }
    var directComment by remember { mutableStateOf(false) }
    var confirmDiscard by remember { mutableStateOf(false) }
    val line = target.line
    val canSuggest = target.replyTo == null && line != null && target.side != "LEFT" && !target.preview.isNullOrEmpty()
    fun requestDismiss() {
        if (sending) return
        // 草稿会保留，直接关闭；编辑已有内容时若有改动，先确认是否放弃
        if (isEdit && isUnsavedChange(initialText, body.text)) confirmDiscard = true else onDismiss()
    }

    fun submit() {
        val text = body.text
        if (text.isBlank() || sending) return
        sending = true
        val submitted = DraftValue(body = text)
        if (!isEdit) draft.update(submitted)
        entry.act({
            sending = false
            ctx.toast(it)
        }) {
            when {
                target.edit != null -> GitHub.editReviewComment(owner, name, target.edit.id, text)
                target.replyTo != null -> GitHub.replyReviewComment(owner, name, number, target.replyTo.id, text)
                else -> {
                    val sha = commitId
                    if (sha.isNullOrBlank()) throw ApiException(400, tr("PR 还没加载完，请稍后重试"))
                    if (directComment) {
                        GitHub.addSinglePullComment(owner, name, number, sha, target.path, text, line, target.side,
                            target.startLine, target.startLine?.let { target.side })
                    } else {
                        // 新的行内评论先进入当前用户的待提交审查，提交审查后才对所有人可见
                        GitHub.addPendingReviewComment(owner, name, number, text, sha, target.path, line, target.side,
                            target.startLine, target.startLine?.let { target.side })
                    }
                }
            }
            // 服务器确认后才清除草稿
            if (!isEdit) draft.submitted(submitted)
            sending = false
            ctx.toast(
                when {
                    isEdit -> tr("已保存")
                    target.replyTo != null || directComment -> tr("评论已发表")
                    else -> tr("已加入审查，提交后其他人才能看到")
                },
            )
            onDone()
        }
    }

    if (confirmDiscard) DiscardChangesDialog(
        onKeep = { confirmDiscard = false },
        onDiscard = { confirmDiscard = false; onDismiss() },
    )
    GhDialog(
        when {
            target.edit != null -> tr("编辑评论")
            target.replyTo != null -> tr("回复评论")
            line == null -> tr("评论整个文件")
            target.startLine != null -> trf("评论 L{0}–L{1}", target.startLine, line)
            target.side == "LEFT" -> trf("评论已删除的第 {0} 行", line)
            else -> trf("评论第 {0} 行", line)
        },
        { requestDismiss() },
        confirm = when {
            sending -> tr("发送中…")
            isEdit -> tr("保存")
            target.replyTo != null -> tr("回复")
            directComment -> tr("发表评论")
            else -> tr("加入审查")
        },
        confirmEnabled = body.text.isNotBlank() && !sending,
        onConfirm = { submit() },
    ) {
        Column(Modifier.heightIn(max = 480.dp).verticalScrollWithBar()) {
            Text(target.path, fontSize = 12.sp, fontFamily = Mono, color = g.fgMuted, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (!isEdit && target.replyTo == null) {
                Spacer(Modifier.height(8.dp))
                Segmented(
                    listOf(tr("加入审查"), tr("立即发表")), if (directComment) 1 else 0,
                    Modifier.fillMaxWidth(), enabled = !sending,
                ) { directComment = it == 1 }
                Text(
                    if (directComment) tr("发表后，能查看此 PR 的人就能看到评论。")
                    else tr("提交审查后，其他人才能看到这条评论。"),
                    Modifier.padding(top = 4.dp), fontSize = 12.sp, color = g.fgMuted,
                )
            }
            if (!isEdit && target.replyTo == null && line != null && target.startLine == null && body.text.isBlank()) {
                SectionActionChip(tr("选择多行"), onClick = onRange)
            }
            target.preview?.takeIf { it.isNotBlank() }?.let { p ->
                Spacer(Modifier.height(6.dp))
                Box(
                    Modifier.fillMaxWidth().background(if (target.side == "LEFT") g.diffDel else g.canvasSubtle, RoundedCornerShape(4.dp))
                        .border(1.dp, g.borderMuted, RoundedCornerShape(4.dp)).padding(horizontal = 8.dp, vertical = 4.dp),
                ) {
                    Text(p, fontFamily = Mono, fontSize = 12.sp, color = g.fg, maxLines = 3, overflow = TextOverflow.Ellipsis)
                }
            }
            Spacer(Modifier.height(8.dp))
            MarkdownEditor(body, { body = it }, placeholder = tr("发表评论（支持 Markdown）"), contextRepo = "$owner/$name", minLines = 4)
            if (!isEdit) DraftBinding(draft, DraftValue(body = body.text))
            if (canSuggest) {
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SectionActionChip(tr("插入代码建议")) {
                        val block = "```suggestion\n${target.preview}\n```"
                        val text = body.text
                        body = TextFieldValue(
                            if (text.isBlank()) block else "$text\n$block",
                            androidx.compose.ui.text.TextRange(Int.MAX_VALUE),
                        )
                    }
                    Text(tr("作者可以直接应用这段代码"), fontSize = 11.sp, color = g.fgMuted)
                }
            }
        }
    }
}

/** 待提交审查的提示行：行内评论尚未发布，可在这里放弃整份待提交审查 */
@Composable
fun PendingReviewLine(commentCount: Int, onDiscard: () -> Unit) {
    val g = Gh.c
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(trf("{0} 条行内评论尚未提交", commentCount), Modifier.weight(1f), fontSize = 13.sp, color = g.attention)
        Spacer(Modifier.width(8.dp))
        GhButton(tr("放弃待提交审查"), danger = true, onClick = onDiscard)
    }
}

/** 放弃待提交审查的确认：尚未提交的行内评论会一并删除 */
@Composable
fun DiscardPendingReviewDialog(onDismiss: () -> Unit, onConfirm: () -> Unit) {
    GhDialog(tr("放弃待提交审查"), onDismiss, confirm = tr("放弃"), danger = true, onConfirm = onConfirm) {
        Text(tr("放弃审查会删除所有未提交的行内评论，无法恢复。"), color = Gh.c.fg)
    }
}

// ============ PR 文件（含行内评论） ============

/**
 * PR 文件变更页：diff + 行内审查评论 + 逐文件「已查看」。
 * 点按某一行发表单行评论；文件标题右侧 ⋯ 可对整份文件评论或查看原文件。
 */
@Composable
fun PullFilesScreen(owner: String, name: String, number: Int) {
    val g = Gh.c
    val nav = LocalNav.current
    val entry = LocalEntry.current
    val ctx = rememberCtx()
    val group = repoGroup(owner, name, RepoWrite.ISSUES)
    suspend fun readFiles(revision: Pull, page: Int, force: Boolean): List<CommitFile> {
        val part = GitHub.pullFiles(owner, name, number, page, force)
        val latest = GitHub.pull(owner, name, number, force = true)
        if (latest.head.sha != revision.head.sha || latest.base.sha != revision.base.sha) {
            throw ApiException(409, tr("PR 已更新，请刷新文件变更"))
        }
        return part
    }
    val files = rememberBrowseLoader("files", group, "pull-files-v2:$number") {
        val revision = GitHub.pull(owner, name, number, force = true)
        PullFileSnapshot(revision, readFiles(revision, 1, true))
    }
    val first = files.data
    val pr = first?.revision
    val stored = retain("file-pages") { FilePages() }
    val pages = remember(first) {
        if (first != null && stored.first !== first) {
            stored.first = first
            stored.pager = Pager(entry.scope, FILE_PAGE_SIZE, fetchPage = { page, _ ->
                val part = readFiles(first.revision, page, true)
                PagerPage(part.map(::ParsedFile), hasMore = morePullFiles(page, part.size, first.revision.changedFiles))
            }).apply {
                restoreFrom(first.files, 1, !morePullFiles(1, first.raw.size, first.revision.changedFiles))
            }
        }
        stored.pager.takeIf { first != null }
    }
    val loadedFiles = remember(pages, pages?.successVersion) { pages?.items?.distinctBy { it.file.filename } }
    val repo = rememberRepoInfo(owner, name)
    val readOnly = repo.data?.archived == true || repo.data?.disabled == true || Session.token == null || Session.authExpired
    val access = ThreadAccess.of(repo.data?.permissions, readOnly, pr?.user?.login, Session.login)
    val comments = rememberBrowsePager("review-comments", group, GitHub.COMMENT_PAGE_SIZE, "review-comments-v2:$number",
        cacheFirstPageOnly = true) { page, force -> GitHub.reviewComments(owner, name, number, page, force) }
    val states = rememberBrowsePager("review-thread-states", group, cacheKey = "thread-states:$number",
        cacheFirstPageOnly = true, fetchAfter = { cursor, force ->
            val (values, next) = GitHub.reviewThreads(owner, name, number, cursor, force)
            PagerPage(values, hasMore = next != null, metadata = com.mobilegh.nav.PageMetadata(nextCursor = next))
        })
    val pending = rememberLoader("pending-review") { GitHub.pendingReviewSummary(owner, name, number) }
    val review = rememberLoader("review-progress") { ReviewProgressApi.read(owner, name, number, entry.generation, pageLimit = 1) }
    val collapsed = retain("collapsed") { mutableStateMapOf<String, Boolean>() }
    val expandedThreads = retain("thread-expanded") { mutableStateMapOf<Long, Boolean>() }
    var target by remember { mutableStateOf<CommentTarget?>(null) }
    var applying by remember { mutableStateOf<SuggestionCommit?>(null) }
    var rangeStart by remember { mutableStateOf<CommentTarget?>(null) }
    var filter by rememberSaveable { mutableStateOf("") }
    var filtering by rememberSaveable { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<ReviewComment?>(null) }
    var discardingPending by remember { mutableStateOf(false) }
    var unresolvedOnly by rememberSaveable { mutableStateOf(false) }
    var ignoreWhitespace by rememberSaveable { mutableStateOf(false) }
    var selectedCommitSha by rememberSaveable { mutableStateOf<String?>(null) }
    val prCommits = rememberBrowseLoader("pr-commits", group, "pr-commits:$number") { GitHub.pullCommits(owner, name, number, it) }
    val selectedCommit = selectedCommitSha?.let { sha ->
        rememberBrowseLoader("commit-files:$sha", repoGroup(owner, name), "commit:$sha") {
            GitHub.commit(owner, name, sha, it)
        }
    }
    var focusUnresolvedPath by remember { mutableStateOf<String?>(null) }
    var batchDialog by remember { mutableStateOf(false) }
    var batchRunning by remember { mutableStateOf(false) }
    var batchStopRequested by remember { mutableStateOf(false) }
    var batchOutcomes by remember { mutableStateOf<Map<String, PullReviewResolveOutcome>>(emptyMap()) }
    val headSha = pr?.head?.sha
    val checkRuns = rememberBrowseLoader("pr-check-runs:$headSha", group, "check-runs:$headSha") { force ->
        headSha?.takeIf { it.isNotBlank() }?.let { GitHub.checkRuns(owner, name, it, force) }.orEmpty()
    }
    val annotationLoader = rememberBrowseLoader("pr-check-annotations:$headSha", group, "check-annotations:$headSha") {
        val runs = checkRuns.data.orEmpty().filter { it.output?.annotationsCount ?: 0 > 0 }.take(8)
        kotlinx.coroutines.coroutineScope {
            runs.map { run ->
                async { runCatching { GitHub.checkRunAnnotations(owner, name, run.id, force = true) }.getOrDefault(emptyList()) }
            }.flatMap { it.await() }
        }
    }
    LaunchedEffect(checkRuns.data) { if (checkRuns.data != null) annotationLoader.load(true) }
    val cloud = review.data?.takeIf { pr != null && it.matches(pr.head.sha, pr.base.sha) }
    var pagingProgress by remember { mutableStateOf(false) }
    LaunchedEffect(cloud, loadedFiles?.size, review.loading) {
        if (cloud?.nextCursor == null || cloud.states.size >= (loadedFiles?.size ?: 0) || review.loading) return@LaunchedEffect
        pagingProgress = true
        try {
            val next = ReviewProgressApi.read(owner, name, number, entry.generation, previous = cloud, pageLimit = 1)
            if (review.data === cloud && next.states.size > cloud.states.size) review.accept(next)
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            review.error = error.message ?: tr("暂时无法从 GitHub 更新已阅进度")
        } finally {
            pagingProgress = false
        }
    }
    val local = remember(Session.viewedRevision, Session.login) { Session.viewedFiles(owner, name, number) }
    val viewed = remember(cloud, loadedFiles, local) {
        if (cloud == null) local else {
            val loaded = loadedFiles.orEmpty().map(ParsedFile::file)
            val synced = cloud.viewedFiles(loaded)
            if (cloud.nextCursor == null && loaded.size >= (pr?.changedFiles ?: 0)) synced
            else local.filterKeys { it !in cloud.states } + synced
        }
    }
    var threads by remember { mutableStateOf<List<ReviewThread>>(emptyList()) }
    LaunchedEffect(comments.contentVersion, states.contentVersion) {
        val rows = comments.items.toList()
        val metadata = states.items.toList()
        threads = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            val byId = metadata.associateBy { it.comment }
            groupReviewThreads(rows.distinctBy { it.id }.map { c ->
                byId[c.id]?.let { c.copy(resolved = it.resolved, isOutdated = it.outdated, threadId = it.id) } ?: c
            })
        }
    }
    val moderation = rememberModeration(remember(comments.contentVersion) { comments.items.mapNotNull { it.nodeId } },
        access.triage, comments.windowVersion)
    val head = pr?.head
    val headRepo = head?.repo
    val fork = headRepo?.takeUnless { it.owner.login.equals(owner, true) && it.name.equals(name, true) }
    val writableHead = if (fork == null) repo else rememberBrowseLoader("head:${fork.fullName}", repoGroup(fork.owner.login, fork.name)) {
        GitHub.repo(fork.owner.login, fork.name, it)
    }
    val canApply = !readOnly && selectedCommitSha == null &&
        pr?.state == "open" && !pr.merged && headRepo != null && head.ref.isNotBlank() &&
        head.sha == headSha && writableHead.data?.let { it.permissions?.push == true && !it.archived && !it.disabled } == true
    LaunchedEffect(headSha, selectedCommitSha, filter) { rangeStart = null }
    val discussionSummary = remember(threads) { PullReviewDiscussions(threads) }
    val annotationGroups = remember(annotationLoader.data) {
        groupCheckRunAnnotations(annotationLoader.data.orEmpty()).entries.groupBy { it.key.path }
            .mapValues { (_, items) -> items.associate { it.key.line to it.value } }
    }
    val threadsByPath = remember(threads) { threads.groupBy { it.path } }
    val batchTargets = remember(threads, access) { pullReviewResolveTargets(threads, access) }
    val listState = rememberLazyListState()
    var restored by rememberSaveable { mutableStateOf(false) }
    var updating by remember { mutableStateOf(false) }

    fun refreshReview(fromPull: Boolean = false) {
        files.refresh(fromPull)
        review.load(true)
    }

    fun refreshChanges(fromPull: Boolean = false) {
        if (updating) return
        refreshReview(fromPull)
        if (fromPull) {
            comments.pullRefresh()
            states.pullRefresh()
        } else {
            comments.refresh()
            states.refresh()
        }
        prCommits.refresh()
        selectedCommit?.refresh()
        pending.refreshSilently()
    }

    if (headRepo != null) {
        com.mobilegh.nav.OnRepoChanged(headRepo.owner.login, headRepo.name, canRefresh = {
            nav.top === entry && !updating && !files.loading && !files.silentRefreshing
        }) { refreshChanges() }
    }

    LaunchedEffect(cloud, viewed) {
        if (cloud != null && Session.generation == entry.generation) Session.setViewedFiles(owner, name, number, viewed)
    }

    val rawDisplayedFiles = if (selectedCommit != null) remember(selectedCommit.data) {
        selectedCommit.data?.let { it.files.orEmpty().map(::ParsedFile) }
    } else loadedFiles
    val displayedFiles = remember(rawDisplayedFiles, ignoreWhitespace) {
        if (!ignoreWhitespace) rawDisplayedFiles else rawDisplayedFiles?.map { pf ->
            val patch = pf.file.patch ?: return@map pf
            ParsedFile(pf.file.copy(patch = filterDiffWhitespace(patch)))
        }
    }
    val filesByPath = remember(displayedFiles) { displayedFiles.orEmpty().associateBy { it.file.filename } }
    val unresolvedFiles = remember(displayedFiles, discussionSummary, unresolvedOnly, filter) {
        displayedFiles.orEmpty().filter {
            (!unresolvedOnly || it.file.filename in discussionSummary.unresolvedByPath) &&
                it.file.filename.contains(filter.trim(), ignoreCase = true)
        }
    }
    LaunchedEffect(filter) { if (filter.isNotEmpty()) listState.scrollToItem(0) }
    LaunchedEffect(focusUnresolvedPath, unresolvedFiles) {
        val path = focusUnresolvedPath ?: return@LaunchedEffect
        val index = unresolvedFiles.indexOfFirst { it.file.filename == path }
        if (index >= 0) {
            listState.animateScrollToItem(index + 1)
            focusUnresolvedPath = null
        }
    }
    LaunchedEffect(displayedFiles, comments.loading) {
        if (restored || displayedFiles == null || comments.loading) return@LaunchedEffect
        val position = Session.reviewPosition(owner, name, number)
        val index = displayedFiles.indexOfFirst { it.file.filename == position?.path }
        if (position != null && index >= 0) {
            val parsed = displayedFiles[index]
            val row = position.rowFor(parsed.file, Session.diffSplit)
            val rows = if (row == null) 0 else if (Session.diffSplit) splitRows(parsed.lines).size else parsed.lines.size
            if (row != null && row in 0 until rows) {
                collapsed[position.path] = false
                val level = if (anchorThreads(threadsByPath[parsed.file.filename].orEmpty(), parsed).level.isNotEmpty()) 1 else 0
                listState.requestScrollToItem(index + 2 + level + row, position.offset.coerceAtLeast(0))
            } else listState.requestScrollToItem(index + 1, if (position.row == null) position.offset.coerceAtLeast(0) else 0)
        }
        restored = true
    }
    LaunchedEffect(restored, filesByPath) {
        if (!restored) return@LaunchedEffect
        snapshotFlow {
            if (listState.isScrollInProgress) return@snapshotFlow null
            val key = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.index == listState.firstVisibleItemIndex }?.key as? String
                ?: return@snapshotFlow null
            val direct = listOf("h:", "e:", "fl:", "ot:").firstNotNullOfOrNull { prefix ->
                key.takeIf { it.startsWith(prefix) }?.removePrefix(prefix)?.takeIf { it in filesByPath }
            }
            val path = direct ?: key.substringBeforeLast(':')
            val file = filesByPath[path]?.file ?: return@snapshotFlow null
            val row = if (direct == null) key.substringAfterLast(':').toIntOrNull() else null
            val offset = if (row != null || key == "h:$path") listState.firstVisibleItemScrollOffset else 0
            ReviewPosition(path, file.sha, row, offset, Session.diffSplit)
        }.collect { position ->
            if (position != null && Session.generation == entry.generation) Session.setReviewPosition(owner, name, number, position)
        }
    }

    fun setViewed(file: CommitFile, on: Boolean) {
        if (updating || review.loading || files.loading || Session.generation != entry.generation) return
        if (cloud != null && file.filename in cloud.states) {
            updating = true
            entry.act(onError = { error ->
                updating = false
                ctx.toast(error)
                refreshReview()
            }, onDone = { updating = false }) {
                val latest = GitHub.pull(owner, name, number, force = true)
                if (!cloud.matches(latest.head.sha, latest.base.sha)) throw ApiException(409, tr("PR 已更新，请刷新文件变更"))
                ReviewProgressApi.setViewed(cloud, file.filename, on, entry.generation)
                review.accept(cloud.copy(states = cloud.states + (file.filename to if (on) FileReviewState.VIEWED else FileReviewState.UNVIEWED)))
                if (on) collapsed[file.filename] = true
            }
            return
        }
        if (review.data != null || review.error == null) {
            ctx.toast(tr("PR 已更新，请刷新文件变更"))
            return
        }
        val map = LinkedHashMap(Session.viewedFiles(owner, name, number))
        if (on) {
            map[file.filename] = file.sha.orEmpty()
            collapsed[file.filename] = true
        } else {
            map.remove(file.filename)
        }
        Session.setViewedFiles(owner, name, number, map)
    }

    fun reloadComments() {
        comments.refresh()
        states.refresh()
    }

    fun focusUnresolved(path: String) {
        filter = ""
        unresolvedOnly = true
        unresolvedFiles.forEach { collapsed[it.file.filename] = true }
        focusUnresolvedPath = path
    }

    fun startBatchResolve() {
        batchDialog = true
        batchRunning = true
        batchStopRequested = false
        batchOutcomes = emptyMap()
        entry.scope.launch {
            runPullReviewResolveBatch(
                batchTargets,
                shouldStop = { batchStopRequested },
                resolve = { id -> GitHub.resolveThread(id, true) },
                report = { target, outcome -> batchOutcomes = batchOutcomes + (target.nodeId to outcome) },
            )
            batchRunning = false
            reloadComments()
        }
    }

    Page(tr("文件变更"), subtitle = "$owner/$name #$number", translationInMenu = true, actions = {
        OcButton(R.drawable.oc_search, { filtering = !filtering; if (!filtering) filter = "" }, description = tr("筛选变更文件"))
        TranslationMoreMenu(buildList {
            add(MenuAction(tr("刷新文件和已阅进度")) { refreshChanges() })
            if (displayedFiles.orEmpty().any { it.file.sha != null && viewed[it.file.filename] == it.file.sha }) {
                add(MenuAction(tr("折叠已阅")) {
                    displayedFiles.orEmpty().filter { it.file.sha != null && viewed[it.file.filename] == it.file.sha }
                        .forEach { collapsed[it.file.filename] = true }
                })
            }
            addNumberAction(ctx, number)
        })
    }) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            if (filtering) CompactSearchField(filter, { filter = it }, tr("筛选变更文件"), Modifier.padding(10.dp),
                trailing = { Text("${unresolvedFiles.size}/${displayedFiles.orEmpty().size}", color = g.fgMuted, fontSize = 12.sp) })
            rangeStart?.let { start ->
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(trf("已选 L{0}，请点同一侧的结束行", start.line), Modifier.weight(1f), color = g.accent, fontSize = 13.sp)
                    SectionActionChip(tr("取消")) { rangeStart = null }
                }
            }
            LoadBox(
                files, Modifier.weight(1f).fillMaxWidth(), { refreshChanges(fromPull = true) },
                alsoRefreshing = comments.refreshing,
                refreshError = files.error ?: comments.error,
                skeleton = Skeleton.Thread,
            ) { snapshot ->
                val list = displayedFiles ?: snapshot.files
                // 文件内容变了（sha 不同）就不再算已查看
                val current = remember(list) { list.mapNotNull { pf -> pf.file.sha?.let { pf.file.filename to it } }.toMap() }
                val stale = cloud?.states?.containsValue(FileReviewState.DISMISSED) ?: current.any { (path, sha) -> viewed[path] != null && viewed[path] != sha }
                val count = remember(current, viewed) { current.count { (path, sha) -> viewed[path] == sha } }
                val total = if (selectedCommit == null) snapshot.revision.changedFiles else list.size
                val additions = remember(list) { list.sumOf { it.file.additions } }
                val deletions = remember(list) { list.sumOf { it.file.deletions } }
                ScrollbarLazyColumn(Modifier.fillMaxSize(), state = listState) {
                    item(key = "files-summary", contentType = "summary") {
                        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                            if (total > PULL_FILE_LIMIT) Text(
                                trf("这个 PR 改动了 {0} 个文件。GitHub 最多只提供前 {1} 个。", total, PULL_FILE_LIMIT),
                                fontSize = 13.sp, color = g.attention,
                            )
                            if (total > list.size) Text(trf("已加载 {0}/{1} 个文件", list.size, total), fontSize = 12.sp, color = g.fgMuted)
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(trf("{0} 个文件  ", list.size), fontSize = 14.sp, color = g.fg, fontWeight = FontWeight.SemiBold)
                                Text("+$additions ", fontSize = 14.sp, color = g.success, fontWeight = FontWeight.SemiBold)
                                Text("−$deletions", fontSize = 14.sp, color = g.danger, fontWeight = FontWeight.SemiBold)
                                Spacer(Modifier.weight(1f))
                                SectionActionChip(tr("全部折叠")) { list.forEach { collapsed[it.file.filename] = true } }
                            }
                            Spacer(Modifier.height(8.dp))
                            DiffModeToggle()
                            Spacer(Modifier.height(6.dp))
                            SectionActionChip(if (ignoreWhitespace) tr("显示空白改动") else tr("忽略空白")) { ignoreWhitespace = !ignoreWhitespace }
                            val commitList = prCommits.data.orEmpty()
                            if (commitList.size > 1) {
                                Spacer(Modifier.height(8.dp))
                                var commitMenu by remember { mutableStateOf(false) }
                                val activeCommit = commitList.firstOrNull { it.sha == selectedCommitSha }
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    Box(Modifier.weight(1f)) {
                                        Row(
                                            Modifier.fillMaxWidth()
                                                .clip(RoundedCornerShape(6.dp))
                                                .border(1.dp, g.border, RoundedCornerShape(6.dp))
                                                .clickable { commitMenu = true }
                                                .padding(horizontal = 10.dp, vertical = 7.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Oc(R.drawable.oc_git_commit, if (activeCommit != null) g.accent else g.fgMuted, 14.dp)
                                            Spacer(Modifier.width(6.dp))
                                            Text(
                                                activeCommit?.let { "${it.sha.take(7)}  ${it.commit.message.lineSequence().first()}" }
                                                    ?: trf("全部提交（{0} 个）", commitList.size),
                                                Modifier.weight(1f),
                                                fontSize = 12.sp, color = if (activeCommit != null) g.accent else g.fg,
                                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                                            )
                                            Oc(R.drawable.oc_chevron_down, g.fgMuted, 14.dp)
                                        }
                                        CardDropdownMenu(
                                            expanded = commitMenu,
                                            onDismissRequest = { commitMenu = false },
                                            actions = listOf(
                                                MenuAction(trf("全部提交（{0} 个）", commitList.size)) {
                                                    selectedCommitSha = null
                                                },
                                            ) + commitList.map { c ->
                                                val title = "${c.sha.take(7)}  ${c.commit.message.lineSequence().first()}"
                                                MenuAction(title) { selectedCommitSha = c.sha }
                                            },
                                        )
                                    }
                                    if (selectedCommitSha != null) {
                                        Spacer(Modifier.width(8.dp))
                                        SectionActionChip(tr("全部")) { selectedCommitSha = null }
                                    }
                                }
                            }
                            Spacer(Modifier.height(8.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(trf("{0}/{1} 个文件已查看", count, list.size), fontSize = 13.sp, color = if (count == list.size && list.isNotEmpty()) g.success else g.fgMuted)
                                Spacer(Modifier.width(8.dp))
                                GhProgressBar(
                                    progress = { if (list.isEmpty()) 0f else count.toFloat() / list.size },
                                    modifier = Modifier.weight(1f).height(6.dp).clip(RoundedCornerShape(3.dp)),
                                    color = if (count == list.size && list.isNotEmpty()) g.success else g.accent,
                                    trackColor = g.neutralMuted,
                                )
                            }
                            if (comments.items.isNotEmpty()) {
                                Spacer(Modifier.height(6.dp))
                                Text(trf("共 {0} 个讨论。点按代码行可评论。", threads.size), fontSize = 12.sp, color = g.fgMuted)
                            } else {
                                Spacer(Modifier.height(6.dp))
                                Text(tr("点按代码行即可评论"), fontSize = 12.sp, color = g.fgMuted)
                            }
                            if (discussionSummary.unresolvedCount > 0 || discussionSummary.unknownCount > 0) {
                                Spacer(Modifier.height(8.dp))
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        trf("{0} 个讨论未解决", discussionSummary.unresolvedCount),
                                        fontSize = 13.sp, color = if (discussionSummary.unresolvedCount > 0) g.attention else g.fgMuted,
                                        fontWeight = FontWeight.Medium,
                                    )
                                    if (discussionSummary.unknownCount > 0) {
                                        Spacer(Modifier.width(8.dp))
                                        Text(trf("{0} 个状态未确认", discussionSummary.unknownCount), fontSize = 12.sp, color = g.fgMuted)
                                    }
                                    Spacer(Modifier.weight(1f))
                                    SectionActionChip(if (unresolvedOnly) tr("显示全部文件") else tr("只看未解决")) {
                                        unresolvedOnly = !unresolvedOnly
                                        if (unresolvedOnly) list.forEach { collapsed[it.file.filename] = true }
                                    }
                                }
                                discussionSummary.unresolvedByPath.entries.take(5).forEach { (path, pathThreads) ->
                                    Row(
                                        Modifier.fillMaxWidth().clickable { focusUnresolved(path) }.padding(vertical = 3.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(path, Modifier.weight(1f), fontSize = 12.sp, fontFamily = Mono, color = g.fg, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(trf("{0} 个", pathThreads.size), fontSize = 12.sp, color = g.fgMuted)
                                        Spacer(Modifier.width(4.dp))
                                        Oc(R.drawable.oc_chevron_right, g.fgMuted, 13.dp)
                                    }
                                }
                                if (batchTargets.isNotEmpty()) {
                                    Spacer(Modifier.height(4.dp))
                                    GhButton(
                                        tr("批量解决讨论"),
                                        primary = true,
                                        enabled = !batchRunning,
                                        modifier = Modifier.fillMaxWidth(),
                                    ) { batchDialog = true }
                                }
                            }
                            if (stale) Text(tr("有些文件在你查看后又有改动，已重新标为未查看"), fontSize = 12.sp, color = g.attention)
                            when {
                                review.loading || updating -> Text(tr("正在同步已阅进度…"), fontSize = 12.sp, color = g.fgMuted)
                                review.error != null -> InlineError(
                                    if (cloud == null) tr("已阅进度暂时无法同步，只保存在本机") else tr("暂时无法从 GitHub 更新已阅进度"),
                                    retry = ::refreshReview,
                                )
                                cloud == null -> InlineError(tr("PR 已更新，请刷新文件变更"), retry = ::refreshReview)
                            }
                            ThreadNextPage(comments, tr("加载更多行内评论"))
                            ThreadNextPage(states, tr("加载更多讨论的解决状态"))
                            pending.data?.let { p ->
                                Spacer(Modifier.height(6.dp))
                                PendingReviewLine(p.commentCount) { discardingPending = true }
                            }
                        }
                        HDivider()
                    }
                    if (selectedCommit != null && selectedCommit.data == null) {
                        item(key = "commit-files-state") {
                            val err = selectedCommit.error
                            if (err != null) InlineError(err, Modifier.padding(16.dp)) { selectedCommit.refresh() }
                            else Loading(Modifier.fillMaxWidth().height(72.dp))
                        }
                    }
                    if (filter.isNotBlank() && unresolvedFiles.isEmpty()) item {
                        Text(tr("无匹配结果"), Modifier.padding(16.dp), color = g.fgMuted)
                    }
                    unresolvedFiles.forEach { pf ->
                        pullFileDiff(
                            owner, name, pf, collapsed, viewed, ::setViewed,
                            anchorThreads(threadsByPath[pf.file.filename].orEmpty(), pf), expandedThreads,
                            annotations = annotationGroups[pf.file.filename].orEmpty(),
                            viewedEnabled = !updating && !review.loading && !pagingProgress && !files.loading && (cloud?.states?.containsKey(pf.file.filename) == true || (review.error != null && review.data == null)),
                            selection = rangeStart ?: target,
                            moderation = moderation,
                            onLineClick = { d, left ->
                                val side = if (left) "LEFT" else "RIGHT"
                                val end = if (left) d.oldNo else d.newNo
                                val start = rangeStart
                                val path = pf.file.filename
                                if (start == null || start.line == null || end == null) {
                                    target = CommentTarget(path, end, side, d.text)
                                } else if (path != start.path || side != start.side) {
                                    ctx.toast(tr("请选择同一文件同一侧的代码行"))
                                } else {
                                    val range = minOf(start.line, end)..maxOf(start.line, end)
                                    val selected = pf.lines.filter { (if (left) it.oldNo else it.newNo)?.let(range::contains) == true }
                                    if (selected.size != range.last - range.first + 1) {
                                        ctx.toast(tr("所选范围包含未显示的代码行"))
                                    } else {
                                        rangeStart = null
                                        target = CommentTarget(path, range.last, side, selected.joinToString("\n") { it.text },
                                            startLine = range.first.takeIf { it != range.last })
                                    }
                                }
                            },
                            onCopyPath = { ctx.copy(pf.file.filename) },
                            onFileComment = { target = CommentTarget(pf.file.filename, null) },
                            onOpen = {
                                val head = pr?.head
                                nav.push(Screen.FileView(head?.repo?.owner?.login ?: owner, head?.repo?.name ?: name, pf.file.filename, head?.sha))
                            },
                            onEditFile = if (canApply && pf.file.status != "removed" && !pf.file.sha.isNullOrBlank()) ({
                                nav.push(Screen.EditFile(headRepo.owner.login, headRepo.name, head.ref, pf.file.filename))
                            }) else null,
                            onReply = { t -> target = CommentTarget(t.path, t.line, t.side, replyTo = t.root) },
                            onEdit = { c -> target = CommentTarget(c.path.orEmpty(), c.line, c.side ?: "RIGHT", edit = c) },
                            onDelete = { c -> deleting = c },
                            onApply = if (canApply && !pf.file.sha.isNullOrBlank()) { t, text ->
                                val line = requireNotNull(t.line)
                                applying = SuggestionCommit(headRepo.owner.login, headRepo.name, head.ref, head.sha,
                                    t.path, requireNotNull(pf.file.sha), (t.startLine ?: line)..line, requireNotNull(originalLines(pf, t)), text)
                            } else null,
                            onToggleThread = { t -> expandedThreads[t.id] = !threadExpanded(expandedThreads, t) },
                            onResolve = if (access.write || access.author) { t, resolve ->
                                entry.act({ ctx.toast(it) }, ::reloadComments) {
                                    GitHub.resolveThread(t.root.threadId!!, resolve)
                                    ctx.toast(if (resolve) tr("已标记为已解决") else tr("已重新打开"))
                                }
                            } else null,
                        )
                    }
                    if (selectedCommit == null && pages != null && !pages.end) {
                        item(key = "files-more", contentType = "pages") {
                            Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                                when {
                                    pages.error != null -> InlineError(pages.error.orEmpty()) { pages.retry() }
                                    pages.loading -> Loading(Modifier.fillMaxWidth().height(48.dp))
                                    else -> SectionActionChip(tr("加载更多文件")) { pages.loadMore() }
                                }
                            }
                        }
                    }
                    item { Spacer(Modifier.height(32.dp)) }
                }
            }
        }
    }
    target?.let { t ->
        CommentComposer(owner, name, number, selectedCommitSha ?: headSha, t, { rangeStart = t; target = null }, { target = null }) {
            target = null
            reloadComments()
            pending.load(true)
        }
    }
    applying?.let { commit ->
        var title by remember(commit) { mutableStateOf("Update ${commit.path.substringAfterLast('/')}") }
        var description by remember(commit) { mutableStateOf("") }
        var saving by remember(commit) { mutableStateOf(false) }
        GhDialog(tr("应用建议"), { if (!saving) applying = null }, confirm = tr("提交更改"),
            confirmEnabled = !saving && title.isNotBlank() && canApply && commit.head == headSha,
            onConfirm = {
                saving = true
                entry.act({ saving = false; ctx.toast(it) }) {
                    commit.commit(owner, name, number, RepoWrite.commitMessage(title, description))
                    applying = null
                    ctx.toast(tr("建议已提交到 PR 分支"))
                    // RepoWrite.changed 已通知上方的分支监听器。
                }
            }) {
            Column(Modifier.verticalScrollWithBar(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("${commit.owner}/${commit.repo} · ${commit.branch}", color = g.accent)
                Text("${commit.path} L${commit.range.first}–L${commit.range.last}", color = g.fgMuted, fontSize = 12.sp)
                Text(commit.original.joinToString("\n"), Modifier.fillMaxWidth().background(g.diffDel).padding(6.dp), style = CodeStyle, color = g.fg)
                if (commit.replacement.isNotEmpty()) Text(commit.replacement,
                    Modifier.fillMaxWidth().background(g.diffAdd).padding(6.dp), style = CodeStyle, color = g.fg)
                GhField(title, { title = it }, tr("提交标题"), allowEmoji = true)
                GhField(description, { description = it }, tr("详细说明（可选）"), singleLine = false, allowEmoji = true)
            }
        }
    }
    deleting?.let { c ->
        GhDialog(tr("删除评论"), { deleting = null }, confirm = tr("删除"), danger = true, onConfirm = {
            deleting = null
            entry.act({ ctx.toast(it) }, ::reloadComments) { GitHub.deleteReviewComment(owner, name, c.id); ctx.toast(tr("已删除")) }
        }) { Text(tr("删除后无法恢复。"), color = g.fg) }
    }
    if (discardingPending) DiscardPendingReviewDialog(
        onDismiss = { discardingPending = false },
        onConfirm = {
            discardingPending = false
            entry.act({ ctx.toast(it) }, { reloadComments(); pending.load(true) }) {
                GitHub.discardPendingReview(owner, name, number)
                ctx.toast(tr("已放弃待提交审查"))
            }
        },
    )
    if (batchDialog) {
        val completed = batchOutcomes.values.count { it is PullReviewResolveOutcome.Resolved }
        val failed = batchOutcomes.values.count { it is PullReviewResolveOutcome.Failed }
        val skipped = batchOutcomes.values.count { it is PullReviewResolveOutcome.Skipped }
        val finished = !batchRunning && batchOutcomes.isNotEmpty()
        GhDialog(
            tr("批量解决讨论"),
            onDismiss = { if (!batchRunning) batchDialog = false },
            confirm = when {
                batchRunning && !batchStopRequested -> tr("停止")
                batchRunning -> tr("正在停止…")
                finished -> tr("关闭")
                else -> tr("标记为已解决")
            },
            confirmEnabled = !batchStopRequested,
            dismissEnabled = !batchRunning,
            onConfirm = {
                if (batchRunning) batchStopRequested = true
                else if (finished) batchDialog = false
                else startBatchResolve()
            },
        ) {
            if (!batchRunning && !finished) {
                Text(trf("将依次在 GitHub 上把下列最多 {0} 个讨论标为已解决。中途停止不会撤销已完成的更改。", batchTargets.size), fontSize = 13.sp, color = g.fg)
                if (discussionSummary.unknownCount > 0) {
                    Spacer(Modifier.height(6.dp))
                    Text(tr("会跳过状态未确认的讨论。"), fontSize = 12.sp, color = g.fgMuted)
                }
                Spacer(Modifier.height(8.dp))
                Column(Modifier.heightIn(max = 280.dp).verticalScroll(rememberScrollState())) {
                    batchTargets.forEach { target ->
                        Text(
                            target.thread.path + (target.thread.line?.let { ":$it" } ?: ""),
                            fontSize = 12.sp, fontFamily = Mono, color = g.fg,
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(vertical = 2.dp),
                        )
                    }
                }
            } else if (batchRunning) {
                Text(trf("已解决 {0} 个，失败 {1} 个，待处理 {2} 个。", completed, failed, batchTargets.size - batchOutcomes.size), fontSize = 13.sp, color = g.fg)
                Spacer(Modifier.height(8.dp))
                GhProgressBar(
                    progress = { batchOutcomes.size.toFloat() / batchTargets.size.coerceAtLeast(1) },
                    Modifier.fillMaxWidth(),
                )
            } else {
                Text(trf("已解决 {0} 个，失败 {1} 个，未处理 {2} 个。", completed, failed, skipped), fontSize = 13.sp, color = g.fg)
                batchOutcomes.entries.filter { it.value is PullReviewResolveOutcome.Failed }.take(5).forEach { (id, outcome) ->
                    val error = (outcome as PullReviewResolveOutcome.Failed).error.message ?: tr("操作失败")
                    Text(trf("{0}：{1}", id, error), fontSize = 12.sp, color = g.danger, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

/** 单个文件的 diff：标题（含「已查看」）+ 行内评论 + 行 */
private fun LazyListScope.pullFileDiff(
    owner: String,
    name: String,
    pf: ParsedFile,
    collapsed: MutableMap<String, Boolean>,
    viewed: Map<String, String>,
    onViewed: (CommitFile, Boolean) -> Unit,
    threads: FileThreads,
    expanded: MutableMap<Long, Boolean>,
    selection: CommentTarget?,
    moderation: CommentModeration,
    onLineClick: (DiffLine, Boolean) -> Unit,
    onCopyPath: () -> Unit,
    onFileComment: () -> Unit,
    onOpen: () -> Unit,
    onEditFile: (() -> Unit)?,
    onReply: (ReviewThread) -> Unit,
    onEdit: (ReviewComment) -> Unit,
    onDelete: (ReviewComment) -> Unit,
    onApply: ((ReviewThread, String) -> Unit)?,
    onToggleThread: (ReviewThread) -> Unit,
    onResolve: ((ReviewThread, Boolean) -> Unit)?,
    viewedEnabled: Boolean,
    annotations: Map<Int, List<CheckAnnotation>> = emptyMap(),
) {
    val f = pf.file
    val path = f.filename
    val isViewed = f.sha != null && viewed[path] == f.sha
    // 与提交详情一致，默认只显示文件清单，点标题展开
    val isCollapsed = collapsed[path] ?: true
    @Composable
    fun thread(t: ReviewThread) {
        ReviewThreadCard(
            owner, name, t, originalLines(pf, t),
            threadExpanded(expanded, t),
            { onToggleThread(t) },
            { onReply(t) },
            onResolve?.let { r -> { resolve -> r(t, resolve) } },
            onEdit,
            onDelete,
            onApply?.let { apply -> { text -> apply(t, text) } },
            moderation,
        )
    }
    item(key = "h:$path", contentType = "file-header") {
        FileDiffHeader(
            f, isCollapsed, { collapsed[path] = !isCollapsed }, onOpen,
            viewed = isViewed,
            onViewed = { onViewed(f, it) },
            viewedEnabled = viewedEnabled,
            comments = threads.comments,
            menu = buildList {
                if (f.status != "removed") add(MenuAction(tr("查看文件")) { onOpen() })
                if (onEditFile != null) add(MenuAction(tr("编辑 PR 分支上的文件")) { onEditFile() })
                add(MenuAction(tr("评论此文件")) { onFileComment() })
                add(MenuAction(tr("复制文件路径")) { onCopyPath() })
            },
        )
    }
    if (isCollapsed) return
    if (pf.lines.isEmpty()) {
        item(key = "e:$path", contentType = "empty-diff") {
            val g = Gh.c
            Text(
                if (f.status == "renamed") tr("文件已重命名（无内容变化）") else tr("二进制文件或变更过大，无法显示 diff"),
                Modifier.padding(16.dp), fontSize = 13.sp, color = g.fgMuted,
            )
        }
    } else {
        if (threads.level.isNotEmpty()) item(key = "fl:$path", contentType = "thread") {
            Column(Modifier.padding(vertical = 4.dp)) { threads.level.forEach { thread(it) } }
        }
        if (Session.diffSplit) {
            val rows = splitRows(pf.lines)
            val scroll = SplitScroll.of("pr:$path")
            itemsIndexed(rows, contentType = { _, _ -> "split-diff" }, key = { i, _ -> "$path:$i" }) { _, r ->
                Column {
                    SplitDiffRow(r, Gh.c, path, scroll,
                        selectedLeft = selection?.includes(path, "LEFT", r.left?.oldNo) == true,
                        selectedRight = selection?.includes(path, "RIGHT", r.right?.newNo) == true,
                        onLeftClick = { onLineClick(it, true) }, onLineClick = { onLineClick(it, false) })
                    // 行内评论挂在对应那一行的下方：左右两侧各自的评论都显示
                    listOfNotNull(r.left, r.right).distinct().forEach { d ->
                        lineKeys(d).forEach { k -> threads.byLine[k]?.forEach { thread(it) } }
                    }
                    r.right?.newNo?.let { annotations[it] }?.forEach { CheckAnnotationBanner(it) }
                }
            }
        } else itemsIndexed(pf.lines, contentType = { _, _ -> "diff" }, key = { i, _ -> "$path:$i" }) { _, d ->
            Column {
                val left = d.kind == '-' || (d.kind == ' ' && selection?.side == "LEFT")
                val selected = selection?.includes(path, if (left) "LEFT" else "RIGHT", if (left) d.oldNo else d.newNo) == true
                DiffRow(d, Gh.c, path, selected = selected, onLineClick = { onLineClick(d, left) })
                lineKeys(d).forEach { k -> threads.byLine[k]?.forEach { thread(it) } }
                d.newNo?.let { annotations[it] }?.forEach { CheckAnnotationBanner(it) }
            }
        }
    }
    if (threads.outdated.isNotEmpty()) item(key = "ot:$path") {
        Column(Modifier.padding(vertical = 4.dp)) {
            Text(
                trf("这 {0} 个讨论对应的代码已改动", threads.outdated.size),
                Modifier.padding(horizontal = 16.dp, vertical = 4.dp), fontSize = 12.sp, color = Gh.c.fgMuted,
            )
            threads.outdated.forEach { thread(it) }
        }
    }
}

@Composable
private fun CheckAnnotationBanner(annotation: CheckAnnotation) {
    val g = Gh.c
    val color = when (annotation.annotationLevel.lowercase()) {
        "failure" -> g.danger
        "warning" -> g.attention
        else -> g.accent
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = 40.dp, vertical = 2.dp).background(color.copy(alpha = 0.10f), RoundedCornerShape(4.dp)).padding(6.dp)) {
        Text(annotation.title?.takeIf { it.isNotBlank() } ?: tr("检查提示"), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = color)
        Text(annotation.message, fontSize = 12.sp, color = g.fg)
    }
}

/** 已解决、已过时的讨论默认收起，与 GitHub 网页一致 */
private fun threadExpanded(state: Map<Long, Boolean>, t: ReviewThread) = state[t.id] ?: !(t.resolved || t.outdated)

// ============ 检查结果 ============

/** 检查与状态汇总的紧凑一行，点按进入详情 */
@Composable
fun ChecksSummaryRow(checks: Checks, onOpen: (() -> Unit)? = null) {
    val g = Gh.c
    val (icon, color, text) = when {
        checks.total == 0 -> Triple(R.drawable.oc_skip, g.fgMuted, tr("未配置检查"))
        checks.failed > 0 -> Triple(R.drawable.oc_x_circle_fill, g.danger, trf("{0} 项检查未通过", checks.failed))
        checks.pending > 0 -> Triple(R.drawable.oc_dot_fill, g.attention, trf("{0} 项检查进行中", checks.pending))
        else -> Triple(R.drawable.oc_check_circle_fill, g.success, trf("全部 {0} 项检查通过", checks.total))
    }
    Row(
        Modifier.fillMaxWidth().then(if (onOpen != null) Modifier.clickable(onClick = onOpen) else Modifier).padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Oc(icon, color, 14.dp)
        Spacer(Modifier.width(6.dp))
        Text(text, Modifier.weight(1f), fontSize = 13.sp, color = color, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (checks.total > 0) Text(trf("{0} 通过  {1} 失败  {2} 进行中", checks.passed, checks.failed, checks.pending), fontSize = 11.sp, color = g.fgMuted, maxLines = 1)
        if (onOpen != null) {
            Spacer(Modifier.width(4.dp))
            Oc(R.drawable.oc_chevron_right, g.fgMuted, 14.dp)
        }
    }
}

@Composable
fun PullChecksScreen(owner: String, name: String, number: Int?, sha: String) {
    val g = Gh.c
    val nav = LocalNav.current
    val ctx = rememberCtx()
    val group = repoGroup(owner, name, RepoWrite.ISSUES)
    val pr = number?.let { rememberBrowseLoader("pr", group, "pull:$number:true", verifyCached = true) { GitHub.pull(owner, name, number, it) } }
    val revision = pr?.data?.head?.sha?.takeIf { it.isNotBlank() } ?: sha
    if (pr != null && revision.isBlank()) {
        Page(tr("检查"), subtitle = "$owner/$name #$number") { padding ->
            LoadBox(pr, Modifier.padding(padding).fillMaxSize()) { InlineError(tr("无法读取这个 PR 的最新提交")) { pr.refresh() } }
        }
        return
    }
    val checks = rememberBrowseLoader("checks:$revision", group, verifyCached = true) { GitHub.checks(owner, name, revision, it) }
    Page(tr("检查"), subtitle = if (pr == null) "$owner/$name" else "$owner/$name #$number", actions = {
        MoreMenu(buildList {
            add(MenuAction(tr("刷新")) { checks.refresh(); pr?.refresh() })
            if (number != null) addNumberAction(ctx, number)
        })
    }) { pad ->
        ScrollbarLazyColumn(Modifier.padding(pad).fillMaxSize()) {
            item(key = "checks-header") {
                Column(Modifier.padding(16.dp)) {
                    pr?.data?.title?.let { MdText(it, fontSize = 16.sp, fontWeight = FontWeight.SemiBold) }
                    if (pr?.data?.title != null) Spacer(Modifier.height(6.dp))
                    checks.data?.let { c ->
                        ChecksSummaryRow(c)
                        Spacer(Modifier.height(4.dp))
                    }
                    Text(trf("提交 {0}", revision.take(7)), fontSize = 12.sp, fontFamily = Mono, color = g.fgMuted)
                }
                HDivider()
            }
            val c = checks.data
            if (c == null) {
                item(key = "checks-state") {
                    val err = checks.error
                    if (err != null) {
                        InlineError(err, Modifier.padding(16.dp)) { checks.refresh() }
                    } else {
                        Loading(Modifier.fillMaxWidth().height(120.dp))
                    }
                }
            } else {
                if (c.runs.isNotEmpty()) {
                    item { Text(tr("检查"), Modifier.padding(start = 16.dp, top = 16.dp, bottom = 6.dp), fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = g.fg) }
                    items(c.runs, contentType = { "run" }, key = { "r${it.id}" }) { r ->
                        CheckRunRow(owner, name, revision, r) { openCheck(ctx, nav, r.htmlUrl ?: r.detailsUrl) }
                    }
                }
                if (c.statuses.isNotEmpty()) {
                    item { Text(tr("状态"), Modifier.padding(start = 16.dp, top = 20.dp, bottom = 6.dp), fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = g.fg) }
                    items(c.statuses, contentType = { "status" }, key = { "s${it.id}" }) { s ->
                        Row(
                            Modifier.fillMaxWidth().clickable { openCheck(ctx, nav, s.targetUrl) }.padding(horizontal = 16.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            val (icon, color) = statusVisual(s.state)
                            Oc(icon, color, 16.dp)
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text(s.context, fontSize = 14.sp, color = g.fg, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(
                                    listOfNotNull(s.description?.takeIf { it.isNotBlank() }, relTime(s.createdAt).takeIf { it.isNotBlank() }).joinToString("  "),
                                    fontSize = 12.sp, color = g.fgMuted, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                )
                            }
                            if (s.targetUrl != null) Oc(R.drawable.oc_link_external, g.fgMuted, 14.dp)
                        }
                    }
                }
                if (c.total == 0) item {
                    Text(tr("这个提交没有检查结果。"), Modifier.padding(16.dp), fontSize = 13.sp, color = g.fgMuted)
                }
            }
            item { Spacer(Modifier.height(32.dp)) }
        }
    }
}

@Composable
private fun CheckRunRow(owner: String, name: String, sha: String, r: CheckRun, onOpen: () -> Unit) {
    val g = Gh.c
    val nav = LocalNav.current
    val scope = rememberCoroutineScope()
    val (icon, color) = runVisual(r.status, r.conclusion)
    val annotationCount = r.output?.annotationsCount ?: 0
    val hasAnnotations = r.id > 0 && (annotationCount > 0 || r.conclusion in setOf("failure", "timed_out", "action_required"))
    var expanded by remember(r.id) { mutableStateOf(false) }
    var annotations by remember(r.id) { mutableStateOf<List<com.mobilegh.data.CheckAnnotation>?>(null) }
    var loadingAnnotations by remember(r.id) { mutableStateOf(false) }
    var annotationError by remember(r.id) { mutableStateOf<String?>(null) }

    fun toggleAnnotations() {
        expanded = !expanded
        if (expanded && annotations == null && !loadingAnnotations) {
            loadingAnnotations = true
            annotationError = null
            scope.launch {
                try {
                    annotations = GitHub.checkRunAnnotations(owner, name, r.id)
                } catch (e: Throwable) {
                    annotationError = e.message ?: tr("加载标注失败")
                } finally {
                    loadingAnnotations = false
                }
            }
        }
    }

    Column(Modifier.fillMaxWidth().clickable(onClick = onOpen).padding(horizontal = 16.dp, vertical = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Oc(icon, color, 16.dp)
            Spacer(Modifier.width(10.dp))
            Text(r.name, Modifier.weight(1f), fontSize = 14.sp, color = g.fg, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (hasAnnotations) {
                Text(
                    if (expanded) tr("收起标注") else if (annotationCount > 0) trf("标注 ({0})", annotationCount) else tr("标注"),
                    fontSize = 12.sp, color = g.accent, fontWeight = FontWeight.Medium,
                    modifier = Modifier.clickable(onClick = ::toggleAnnotations).padding(horizontal = 8.dp, vertical = 4.dp),
                )
            }
            if (r.htmlUrl != null || r.detailsUrl != null) Oc(R.drawable.oc_link_external, g.fgMuted, 14.dp)
        }
        r.output?.title?.takeIf { it.isNotBlank() }?.let {
            Text(it, Modifier.padding(start = 26.dp, top = 2.dp), fontSize = 12.sp, color = g.fgMuted, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        MetadataRow(Modifier.padding(start = 26.dp, top = 2.dp)) {
            r.app?.name?.takeIf { it.isNotBlank() }?.let { Text(it, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            statusZh(r.status, r.conclusion).takeIf { it.isNotBlank() }?.let { Text(it, color = color) }
            duration(r).takeIf { it.isNotBlank() }?.let { Text(it) }
        }
        if (expanded) {
            Column(
                Modifier.padding(start = 26.dp, top = 8.dp).fillMaxWidth()
                    .background(g.canvasSubtle, RoundedCornerShape(6.dp))
                    .border(1.dp, g.borderMuted, RoundedCornerShape(6.dp))
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                when {
                    loadingAnnotations -> Text(tr("正在加载代码标注…"), fontSize = 12.sp, color = g.fgMuted)
                    annotationError != null -> Text(annotationError!!, fontSize = 12.sp, color = g.danger)
                    annotations.isNullOrEmpty() -> Text(tr("此检查没有行内代码标注。"), fontSize = 12.sp, color = g.fgMuted)
                    else -> annotations!!.forEach { a ->
                        val levelColor = when (a.annotationLevel) {
                            "failure" -> g.danger
                            "warning" -> g.attention
                            else -> g.accent
                        }
                        val lineRange = a.startLine.takeIf { it > 0 }?.let { it..(a.endLine.coerceAtLeast(it)) }
                        Column(
                            Modifier.fillMaxWidth().let { mod ->
                                if (a.path.isNotBlank()) mod.clickable {
                                    nav.push(Screen.Blob(owner, name, "$sha/${a.path}", lineRange))
                                } else mod
                            },
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            if (a.path.isNotBlank()) {
                                val loc = if (a.startLine > 0) "${a.path}:${a.startLine}" else a.path
                                Text(loc, fontSize = 12.sp, fontFamily = Mono, color = levelColor, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            a.title?.takeIf { it.isNotBlank() }?.let {
                                Text(it, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = g.fg)
                            }
                            if (a.message.isNotBlank()) {
                                Text(a.message, fontSize = 12.sp, color = g.fgMuted)
                            }
                        }
                    }
                }
            }
        }
    }
}

/** 运行中显示已耗时，排队时显示已等待，完成时显示总耗时 */
private fun duration(r: CheckRun): String {
    val start = r.startedAt ?: r.completedAt
    return if (start == null) "" else when (r.status) {
        "completed" -> tr("耗时 ") + fmtDuration(start, r.completedAt)
        "in_progress" -> tr("已运行 ") + fmtDuration(start, null)
        else -> tr("已等待 ") + fmtDuration(start, null)
    }
}

@Composable
private fun statusVisual(state: String): Pair<Int, Color> {
    val g = Gh.c
    return when (state) {
        "success" -> R.drawable.oc_check_circle_fill to g.success
        "failure", "error" -> R.drawable.oc_x_circle_fill to g.danger
        "pending" -> R.drawable.oc_dot_fill to g.attention
        else -> R.drawable.oc_alert to g.attention
    }
}

/** 详情链接优先在应用内打开（Actions 运行页），否则交给浏览器 */
private fun openCheck(ctx: android.content.Context, nav: com.mobilegh.nav.Navigator, url: String?) {
    if (url.isNullOrBlank()) {
        ctx.toast(tr("这项检查没有详情链接"))
        return
    }
    openHtmlLink(ctx, nav, url)
}
