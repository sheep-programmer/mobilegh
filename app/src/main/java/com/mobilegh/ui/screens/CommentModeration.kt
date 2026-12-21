package com.mobilegh.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mobilegh.data.CommentClassifier
import com.mobilegh.data.CommentVisibility
import com.mobilegh.data.GitHub
import com.mobilegh.data.Session
import com.mobilegh.i18n.tr
import com.mobilegh.i18n.trf
import com.mobilegh.nav.LocalEntry
import com.mobilegh.nav.act
import com.mobilegh.ui.components.GhDialog
import com.mobilegh.ui.components.MenuAction
import com.mobilegh.ui.components.RadioRow
import com.mobilegh.ui.components.rememberCtx
import com.mobilegh.ui.components.toast
import com.mobilegh.ui.components.verticalScrollWithBar
import com.mobilegh.ui.theme.Gh
import kotlinx.coroutines.CancellationException

internal class CommentModeration {
    val comments = mutableStateMapOf<String, CommentVisibility>()
    var selected by mutableStateOf<String?>(null)
    var busy by mutableStateOf(false)
    var revision by mutableStateOf(0)
    var mayModerate = false

    fun action(id: String?): MenuAction? {
        val state = id?.let(comments::get) ?: return null
        if (!mayModerate || !state.canChange) return null
        return MenuAction(if (state.minimized) tr("取消隐藏") else tr("隐藏评论"), enabled = !busy) { selected = id }
    }
}

@Composable
internal fun rememberModeration(ids: List<String>, allowed: Boolean, refresh: Any?): CommentModeration {
    val entry = LocalEntry.current
    val ctx = rememberCtx()
    val model = remember(entry) { CommentModeration() }
    model.mayModerate = allowed
    val latestIds by rememberUpdatedState(ids)
    LaunchedEffect(model, refresh) {
        if (Session.token == null) return@LaunchedEffect
        val requested = HashSet<String>()
        // Let in-flight batches finish while another page arrives. A refresh starts a new window.
        snapshotFlow { latestIds }.collect { current ->
            val added = current.filter(requested::add)
            if (added.isEmpty()) return@collect
            val version = model.revision
            try {
                val result = GitHub.commentVisibility(added)
                if (version == model.revision) model.comments.putAll(result)
                else result.forEach { (id, value) -> if (id !in model.comments) model.comments[id] = value }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // A missing GraphQL scope must not block the REST timeline.
            }
        }
    }
    model.selected?.let { id ->
        val hidden = model.comments[id]?.minimized == true
        var reason by remember(id) { mutableStateOf<CommentClassifier?>(null) }
        val label = if (hidden) tr("取消隐藏") else tr("隐藏评论")
        GhDialog(label, { if (!model.busy) model.selected = null }, confirm = label,
            confirmEnabled = !model.busy && (hidden || reason != null), onConfirm = {
                model.busy = true
                entry.act({ ctx.toast(it) }) {
                    try {
                        model.comments[id] = GitHub.setCommentMinimized(id, if (hidden) null else reason)
                        model.revision++
                        model.selected = null
                    } finally {
                        model.busy = false
                    }
                }
            }) {
            if (hidden) Text(tr("恢复显示这条评论？"), color = Gh.c.fg)
            else Column(Modifier.verticalScrollWithBar()) {
                CommentClassifier.entries.forEach { option ->
                    RadioRow(reason == option, option.label()) { reason = option }
                }
            }
        }
    }
    return model
}

@Composable
internal fun ModeratedBody(id: String?, state: CommentVisibility?, content: @Composable () -> Unit) {
    if (state?.minimized != true) {
        content()
        return
    }
    var revealed by rememberSaveable(id, state.reason) { mutableStateOf(false) }
    val reason = CommentClassifier.entries.find { it.name == state.reason }?.label() ?: state.reason
    val label = when {
        revealed -> tr("收起隐藏的评论")
        reason.isNullOrBlank() -> tr("此评论已被隐藏")
        else -> trf("此评论已被隐藏（{0}）", reason)
    }
    Text((if (revealed) "▾ " else "▸ ") + label,
        Modifier.fillMaxWidth().clickable { revealed = !revealed }.padding(12.dp), color = Gh.c.fgMuted, fontSize = 13.sp)
    if (revealed) content()
}
