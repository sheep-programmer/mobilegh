package com.mobilegh.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mobilegh.data.Branch
import com.mobilegh.data.BranchOperations
import com.mobilegh.data.GitHub
import com.mobilegh.data.Repo
import com.mobilegh.data.canRenameBranch
import com.mobilegh.data.canSyncFork
import com.mobilegh.data.validBranchRename
import com.mobilegh.i18n.tr
import com.mobilegh.i18n.trf
import com.mobilegh.nav.Entry
import com.mobilegh.nav.LocalEntry
import com.mobilegh.nav.guarded
import com.mobilegh.nav.sameAccount
import com.mobilegh.nav.write
import com.mobilegh.ui.components.GhDialog
import com.mobilegh.ui.components.GhField
import com.mobilegh.ui.components.InlineError
import com.mobilegh.ui.components.rememberCtx
import com.mobilegh.ui.components.toast
import com.mobilegh.ui.theme.Gh

internal class RepoRefSelection {
    var value by mutableStateOf<String?>(null)
        private set
    var isTag by mutableStateOf(false)
        private set

    fun pick(selected: String, tag: Boolean, defaultBranch: String) {
        isTag = tag
        value = selected.takeUnless { !tag && it == defaultBranch }
    }

    fun renamed(old: String, newName: String) {
        if (!isTag && value == old) value = newName
    }
}

private suspend fun Entry.reloadRepo(owner: String, name: String, snapshot: Repo): Repo {
    val current = guarded { GitHub.repo(owner, name, force = true) }
    check(current.id == snapshot.id && current.fullName.equals("$owner/$name", true)) {
        tr("仓库已变化，请刷新后重试")
    }
    return current
}

@Composable
internal fun ForkSyncDialog(owner: String, name: String, fork: Repo, target: String, onDismiss: () -> Unit) {
    val entry = LocalEntry.current
    val context = rememberCtx()
    val colors = Gh.c
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    GhDialog(
        title = tr("同步上游"),
        onDismiss = { if (!busy) onDismiss() },
        confirm = if (busy) tr("同步中…") else tr("确认同步"),
        confirmEnabled = !busy && entry.sameAccount() && fork.canSyncFork() && target.isNotBlank(),
        dismissEnabled = !busy,
        onConfirm = {
            if (busy) return@GhDialog
            busy = true
            error = null
            entry.write<String?>(
                onError = { busy = false; error = it },
                onDone = { mergeType ->
                    onDismiss()
                    context.toast(when (mergeType) {
                        "none" -> trf("分支 {0} 已与上游同步，无需更新", target)
                        "fast-forward" -> trf("分支 {0} 已快进到上游版本", target)
                        "merge" -> trf("已合并上游更改到分支 {0}", target)
                        else -> trf("已同步分支 {0}", target)
                    })
                },
            ) {
                val current = entry.reloadRepo(owner, name, fork)
                check(current.canSyncFork() && current.parent?.id == fork.parent?.id &&
                    current.parent?.fullName == fork.parent?.fullName) {
                    tr("上游仓库或写入权限已变化，请刷新后重试")
                }
                entry.guarded { BranchOperations.loadBranch(owner, name, target) }
                BranchOperations.sync(owner, name, target)
            }
        },
    ) {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(trf("上游仓库：{0}", fork.parent?.fullName.orEmpty()), color = colors.fg)
            Text(trf("目标分支：{0} → {1}", "$owner/$name", target), color = colors.fg)
            Text(tr("GitHub 会尝试快进或合并上游更改。遇到冲突就停止同步，不会强制推送。"), color = colors.fgMuted, fontSize = 13.sp)
            error?.let { InlineError(it) }
        }
    }
}

@Composable
internal fun RenameBranchDialog(
    owner: String,
    name: String,
    repo: Repo,
    branch: Branch,
    loaded: List<Branch>,
    onDismiss: () -> Unit,
    onRenamed: (String) -> Unit,
) {
    val entry = LocalEntry.current
    val colors = Gh.c
    var proposed by remember { mutableStateOf(branch.name) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val isDefault = branch.name == repo.defaultBranch
    val validation = when {
        proposed == branch.name -> tr("请输入不同的分支名称")
        !validBranchRename(branch.name, proposed) -> tr("分支名称无效，请检查空格、路径和特殊字符")
        loaded.any { it.name == proposed } -> trf("分支 {0} 已存在", proposed)
        else -> null
    }
    GhDialog(
        title = tr("重命名分支"),
        onDismiss = { if (!busy) onDismiss() },
        confirm = if (busy) tr("重命名中…") else tr("确认重命名"),
        confirmEnabled = !busy && validation == null && entry.sameAccount() && repo.canRenameBranch(branch),
        dismissEnabled = !busy,
        onConfirm = {
            if (busy || validation != null) return@GhDialog
            val newName = proposed
            busy = true
            error = null
            entry.write(
                onError = { busy = false; error = it },
                onDone = { onRenamed(newName) },
            ) {
                val current = entry.reloadRepo(owner, name, repo)
                val fresh = entry.guarded { BranchOperations.loadBranch(owner, name, branch.name) }
                check(current.canRenameBranch(fresh) && fresh.protected == branch.protected &&
                    (current.defaultBranch == branch.name) == isDefault) {
                    tr("分支保护、默认分支或写入权限已变化，请刷新后重试")
                }
                BranchOperations.rename(owner, name, branch.name, newName, isDefault)
            }
        },
    ) {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(trf("当前分支：{0} → {1}", "$owner/$name", branch.name), color = colors.fg)
            GhField(proposed, { proposed = it; error = null }, tr("新分支名称"), enabled = !busy)
            if (validation != null && proposed != branch.name) Text(validation, color = colors.danger, fontSize = 13.sp)
            if (isDefault) Text(tr("这是仓库的默认分支，只有管理员才能改名。改名后默认分支仍指向它。"), color = colors.attention, fontSize = 13.sp)
            if (branch.protected) Text(tr("此分支受保护，仓库或组织规则可能不允许改名。"), color = colors.attention, fontSize = 13.sp)
            Text(tr("从此分支发起的拉取请求都会关闭。请通知协作者更新本地分支，并检查工作流是否还在使用旧名称。"), color = colors.fgMuted, fontSize = 13.sp)
            error?.let { InlineError(it) }
        }
    }
}
