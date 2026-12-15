package com.mobilegh.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Checkbox
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mobilegh.data.BatchAction
import com.mobilegh.data.BatchTarget
import com.mobilegh.data.IssueBatchEdit
import com.mobilegh.data.IssueStateFilter
import com.mobilegh.data.RepoWrite
import com.mobilegh.data.Session
import com.mobilegh.i18n.tr
import com.mobilegh.i18n.trc
import com.mobilegh.i18n.trf
import com.mobilegh.nav.LocalEntry
import com.mobilegh.nav.friendly
import com.mobilegh.nav.guarded
import com.mobilegh.nav.sameAccount
import com.mobilegh.ui.components.GhDialog
import com.mobilegh.ui.components.MenuAction
import com.mobilegh.ui.components.MoreMenu
import com.mobilegh.ui.components.SectionActionChip
import com.mobilegh.ui.components.rememberCtx
import com.mobilegh.ui.components.toast
import com.mobilegh.ui.components.verticalScrollWithBar
import com.mobilegh.ui.theme.Gh
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val MAX_SELECTED = 30

internal class IssueBatchSelection {
    var selected by mutableStateOf(emptyList<BatchTarget>())
    var running by mutableStateOf(false)
    var stop by mutableStateOf(false)
    var total by mutableStateOf(0)
    var error by mutableStateOf<String?>(null)
}

@Composable
internal fun BatchSelectLoaded(selection: IssueBatchSelection, state: IssueStateFilter, targets: Sequence<BatchTarget>) {
    val loaded = targets.filter { it.number > 0 && issueMatchesStateFilter(it.state, state) }
        .distinctBy { it.number }.take(MAX_SELECTED + 1).toList()
    if (loaded.isEmpty()) return
    val selectedNumbers = selection.selected.mapTo(mutableSetOf()) { it.number }
    val remaining = loaded.filterNot { it.number in selectedNumbers }.take(MAX_SELECTED - selectedNumbers.size)
    val label = when {
        remaining.isEmpty() -> tr("取消全选")
        selectedNumbers.isNotEmpty() -> trf("再选 {0} 条", remaining.size)
        loaded.size > MAX_SELECTED -> trf("选择前 {0} 条", MAX_SELECTED)
        else -> trf("选择已加载的 {0} 条", loaded.size)
    }
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Text(tr("批量编辑"), color = Gh.c.fgMuted, fontSize = 13.sp)
        SectionActionChip(label, enabled = !selection.running) {
            selection.selected = if (remaining.isEmpty()) emptyList() else selection.selected + remaining
        }
    }
}

@Composable
internal fun IssueBatchRow(selection: IssueBatchSelection, target: BatchTarget, title: String) {
    val context = rememberCtx()
    val checked = selection.selected.any { it.number == target.number }
    Row(Modifier.fillMaxWidth().background(if (checked) Gh.c.accentSubtle else Gh.c.canvas)
        .toggleable(checked, enabled = target.number > 0 && !selection.running, role = Role.Checkbox) {
            when {
                checked -> selection.selected = selection.selected.filterNot { it.number == target.number }
                selection.selected.size >= MAX_SELECTED -> context.toast(trf("每次最多选择 {0} 条", MAX_SELECTED))
                else -> selection.selected += target
            }
        }.padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Checkbox(checked, onCheckedChange = null)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, color = Gh.c.fg, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            val state = when {
                target.merged -> tr("已合并")
                target.state == "closed" -> tr("已关闭")
                else -> tr("开放")
            }
            Text("#${target.number}  $state", color = Gh.c.fgMuted, fontSize = 12.sp)
        }
    }
}

private fun BatchAction.title(): String = when (this) {
    BatchAction.AddLabels -> trc("添加标签", "issue")
    BatchAction.RemoveLabel -> tr("移除标签")
    BatchAction.Assign -> tr("添加指派人")
    BatchAction.Unassign -> tr("移除指派人")
    BatchAction.SetMilestone -> tr("设置里程碑")
    BatchAction.ClearMilestone -> tr("移除里程碑")
    BatchAction.Reopen -> trc("重新开启", "action")
    BatchAction.Close -> tr("关闭所选")
}

@Composable
internal fun IssueBatchActions(owner: String, name: String, pulls: Boolean, selection: IssueBatchSelection, finish: () -> Unit) {
    val entry = LocalEntry.current
    val context = rememberCtx()
    var picker by remember { mutableStateOf<BatchAction?>(null) }
    var confirm by remember { mutableStateOf<BatchAction?>(null) }
    var options by remember { mutableStateOf(emptyList<MetaOpt>()) }
    val selected = selection.selected
    if (selected.isNotEmpty() && !selection.running) {
        SectionActionChip(tr("清空")) { selection.selected = emptyList() }
        MoreMenu(BatchAction.entries.map { action ->
            MenuAction(action.title(), danger = action == BatchAction.Close, enabled = selected.all(action::supports)) {
                options = emptyList()
                if (action.picker != null) picker = action else confirm = action
            }
        })
    }
    picker?.let { action ->
        MetaPicker(requireNotNull(action.picker), owner, name, action.title(), emptyList(), { picker = null },
            single = action == BatchAction.SetMilestone || action == BatchAction.RemoveLabel,
            maxSelect = if (action.picker == "assignees") 10 else null, requireSelection = true) { picked ->
            options = picked
            confirm = action
        }
    }
    confirm?.let { action ->
        val destructive = action in setOf(BatchAction.Close, BatchAction.RemoveLabel, BatchAction.Unassign, BatchAction.ClearMilestone)
        GhDialog(action.title(), { confirm = null }, confirm = trc("应用", "action"), danger = destructive,
            confirmEnabled = !selection.running && selected.isNotEmpty(), onConfirm = {
                if (selection.running || selected.isEmpty()) return@GhDialog
                confirm = null
                selection.total = selected.size
                selection.stop = false
                selection.running = true
                entry.scope.launch {
                    try {
                        val edit = IssueBatchEdit(action, options.map { it.key })
                        for ((index, target) in selected.withIndex()) {
                            if (index > 0 && !selection.stop) delay(1000)
                            if (selection.stop) break
                            entry.guarded {
                                check(!Session.authExpired) { tr("账号已切换或登录已过期，请重新打开页面") }
                                edit.apply(owner, name, pulls, target)
                            }
                            selection.selected = selection.selected - target
                        }
                        if (selection.selected.isEmpty()) {
                            context.toast(tr("已更新"))
                            finish()
                        }
                    } catch (failure: CancellationException) {
                        throw failure
                    } catch (failure: Exception) {
                        selection.error = selection.selected.firstOrNull()?.let {
                            trf("在 #{0} 停止，未完成的条目仍已选中。{1}", it.number, failure.friendly())
                        } ?: failure.friendly()
                    } finally {
                        selection.running = false
                        if (entry.sameAccount()) withContext(NonCancellable) { RepoWrite.changed(owner, name, RepoWrite.ISSUES) }
                    }
                }
            }) {
            Column(Modifier.heightIn(max = 240.dp).verticalScrollWithBar(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("$owner/$name", fontWeight = FontWeight.SemiBold)
                if (options.isNotEmpty()) Text(options.joinToString(", ") { it.label }, color = Gh.c.accent)
                Text(selected.joinToString(", ") { "#${it.number}" }, color = Gh.c.fgMuted)
            }
        }
    }
    if (selection.running) {
        val completed = selection.total - selected.size
        GhDialog(tr("批量编辑"), { selection.stop = true }, dismissEnabled = !selection.stop,
            dismissText = if (selection.stop) tr("正在停止…") else tr("停止"), dismissOnClickOutside = false) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(trf("已更新 {0}/{1} 条", completed, selection.total))
                LinearProgressIndicator(progress = { completed.toFloat() / selection.total }, Modifier.fillMaxWidth(), color = Gh.c.accent)
            }
        }
    }
    selection.error?.let { message ->
        GhDialog(tr("操作失败"), { selection.error = null }) { Text(message) }
    }
}
