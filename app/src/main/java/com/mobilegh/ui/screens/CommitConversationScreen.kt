package com.mobilegh.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mobilegh.R
import com.mobilegh.data.Comment
import com.mobilegh.data.CommitCommentLine
import com.mobilegh.data.CommitComments
import com.mobilegh.data.CommitFile
import com.mobilegh.data.GitHub
import com.mobilegh.data.Session
import com.mobilegh.data.ThreadAccess
import com.mobilegh.data.repoGroup
import com.mobilegh.i18n.tr
import com.mobilegh.i18n.trf
import com.mobilegh.nav.LocalEntry
import com.mobilegh.nav.rememberBrowseLoader
import com.mobilegh.nav.rememberBrowsePager
import com.mobilegh.nav.retain
import com.mobilegh.nav.sameAccount
import com.mobilegh.nav.write
import com.mobilegh.ui.components.*
import com.mobilegh.ui.theme.Gh
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun CommitConversationScreen(owner: String, name: String, sha: String) {
    val context = rememberCtx()
    val entry = LocalEntry.current
    val repoInfo = rememberRepoInfo(owner, name)
    val repo = repoInfo.data
    val enabled = entry.sameAccount() && !Session.authExpired && repo != null && !repo.archived && !repo.disabled
    val canModerate = ThreadAccess.of(repo?.permissions, !enabled, null, null).write
    val pager = rememberBrowsePager("commit-comments:$sha", repoGroup(owner, name), GitHub.PER, verifyCached = true) { page, force ->
        CommitComments.list(owner, name, sha, page, force)
    }
    var editor by remember { mutableStateOf<Comment?>(null) }
    var pickingLine by remember(entry, sha) { mutableStateOf(false) }
    var removing by remember { mutableStateOf<Comment?>(null) }
    var busy by retain("comment:busy") { mutableStateOf(false) }
    fun change(request: suspend () -> Unit) {
        if (!enabled || !entry.sameAccount() || Session.authExpired || busy) return
        busy = true
        entry.write({ busy = false; context.toast(it) }, {
            busy = false
            editor = null
            pickingLine = false
            removing = null
            pager.refresh()
            context.toast(tr("已更新"))
        }, request)
    }
    Page(tr("提交评论"), subtitle = "$owner/$name  ${sha.take(7)}", actions = {
        if (enabled) {
            OcButton(R.drawable.oc_file_diff, { pickingLine = true }, enabled = !busy, description = tr("添加行内评论"))
            OcButton(R.drawable.oc_plus, { editor = Comment() }, enabled = !busy, description = tr("添加评论"))
        }
        MoreMenu(listOf(MenuAction(tr("刷新")) { pager.refresh(); repoInfo.load(true) }))
    }) { padding ->
        PagedList(pager, Modifier.padding(padding), state = rememberEntryLazyListState("comments"),
            empty = tr("暂无评论"), emptyIcon = R.drawable.oc_comment, divider = false, boxed = false, itemKey = { it.id }) { comment ->
            val own = enabled && comment.user?.login?.equals(Session.login, true) == true
            val menu = buildList {
                if (own) add(MenuAction(tr("编辑评论"), enabled = !busy) { editor = comment })
                if (comment.htmlUrl.isNotBlank()) addLinkActions(context, comment.htmlUrl)
                if (own || canModerate) add(MenuAction(tr("删除评论"), danger = true, enabled = !busy) { removing = comment })
            }
            val location = comment.path?.let { file -> file + (comment.line?.let { "#L$it" } ?: "") }
            TimelineCard(comment.user, comment.createdAt, null, comment.bodyHtml, "https://github.com/$owner/$name/commit/$sha",
                menu, emptyText = comment.body.orEmpty(), footer = location?.let { { Text(it) } })
        }
    }
    if (pickingLine && enabled) {
        CommitLinePicker(owner, name, sha, busy, { pickingLine = false }) { line, body ->
            change { CommitComments.save(owner, name, sha, null, body, line) }
        }
    }
    editor?.let { comment ->
        val id = comment.id.takeIf { it > 0 }
        EditDialog(if (id == null) tr("添加评论") else tr("编辑评论"), null, comment.body.orEmpty(), "$owner/$name",
            onDismiss = { editor = null }, busy = busy) { _, body ->
            change { CommitComments.save(owner, name, sha, id, body) }
        }
    }
    removing?.let { comment ->
        GhDialog(tr("删除评论"), { if (!busy) removing = null }, confirm = tr("删除"), danger = true, confirmEnabled = !busy,
            dismissEnabled = !busy, onConfirm = { change { CommitComments.delete(owner, name, comment.id) } }) {
            Text(tr("删除后无法恢复。"))
        }
    }
}

@Composable
private fun CommitLinePicker(
    owner: String, name: String, sha: String, busy: Boolean,
    onDismiss: () -> Unit, onSave: (CommitCommentLine, String) -> Unit,
) {
    val loader = rememberBrowseLoader("commit-files:$sha", repoGroup(owner, name), "commit:$sha") { force ->
        GitHub.commit(owner, name, sha, force)
    }
    var filter by remember { mutableStateOf("") }
    val fileState = rememberLazyListState()
    var selected by remember(loader.data) { mutableStateOf<CommitFile?>(null) }
    val file = selected
    val lineState = remember(file) { LazyListState() }
    var target by remember { mutableStateOf<CommitCommentLine?>(null) }
    val line = target
    if (line != null) {
        val label = if (line.kind == '-') trf("评论已删除的第 {0} 行", line.oldNo) else trf("评论第 {0} 行", line.newNo)
        val path = if (line.path.length > 36) "…${line.path.takeLast(36)}" else line.path
        EditDialog("$label\n$path", null, "", "$owner/$name", onDismiss = { target = null }, busy = busy) { _, body ->
            onSave(line, body)
        }
        return
    }
    GhDialog(
        if (file == null) tr("选择文件") else tr("选择新增或删除的代码行"),
        { if (file == null) onDismiss() else selected = null },
        dismissText = if (file == null) tr("关闭") else tr("返回"),
    ) {
        LoadBox(loader, Modifier.fillMaxWidth().heightIn(max = 420.dp)) { commit ->
            if (!CommitComments.matches(sha, commit.sha)) {
                ErrorState(tr("提交信息不完整")) { loader.refresh() }
                return@LoadBox
            }
            if (file == null) {
                val files = remember(commit) { commit.files.orEmpty().filter { it.patch?.startsWith("@@ ") == true } }
                val visible = remember(files, filter) { files.filter { it.filename.contains(filter.trim(), ignoreCase = true) } }
                Column {
                    if (files.size > 1) CompactSearchField(filter, { filter = it }, tr("筛选变更文件"))
                    if (visible.isEmpty()) Text(
                        if (files.isEmpty()) tr("没有可评论的变更行") else tr("无匹配结果"),
                        Modifier.padding(vertical = 12.dp), color = Gh.c.fgMuted,
                    )
                    ScrollbarLazyColumn(state = fileState) {
                        items(visible) { candidate ->
                            Text(candidate.filename, Modifier.fillMaxWidth().clickable { selected = candidate }.padding(vertical = 12.dp),
                                fontSize = 13.sp, fontFamily = FontFamily.Monospace, color = Gh.c.accent)
                            HDivider()
                        }
                    }
                }
            } else {
                val rows by produceState<List<CommitCommentLine>?>(null, commit, file) {
                    value = withContext(Dispatchers.Default) { CommitCommentLine.parse(commit, file) }
                }
                Column {
                    Text(file.filename, Modifier.padding(bottom = 8.dp), fontFamily = FontFamily.Monospace,
                        fontSize = 12.sp, color = Gh.c.fgMuted, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    when {
                        rows == null -> Loading()
                        rows.isNullOrEmpty() -> Text(tr("补丁不完整或没有可评论的变更行"), color = Gh.c.fgMuted)
                        else -> ScrollbarLazyColumn(state = lineState) {
                            items(rows.orEmpty()) { row ->
                                DiffRow(DiffLine(row.text, row.kind, row.oldNo, row.newNo), Gh.c, row.path,
                                    onLineClick = if (row.selectable) ({ target = row }) else null)
                            }
                        }
                    }
                }
            }
        }
    }
}
