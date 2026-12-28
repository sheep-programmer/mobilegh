package com.mobilegh.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mobilegh.R
import com.mobilegh.data.IssueCatalog
import com.mobilegh.data.IssueQuery
import com.mobilegh.data.IssueStateFilter
import com.mobilegh.data.Label
import com.mobilegh.data.Milestone
import com.mobilegh.data.RepoWrite
import com.mobilegh.data.Session
import com.mobilegh.data.ThreadAccess
import com.mobilegh.data.repoGroup
import com.mobilegh.i18n.tr
import com.mobilegh.i18n.trc
import com.mobilegh.i18n.trf
import com.mobilegh.nav.LocalEntry
import com.mobilegh.nav.LocalNav
import com.mobilegh.nav.OnRepoChanged
import com.mobilegh.nav.Screen
import com.mobilegh.nav.rememberBrowsePager
import com.mobilegh.nav.retain
import com.mobilegh.nav.write
import com.mobilegh.ui.components.*
import com.mobilegh.ui.theme.Gh
import java.time.LocalDate

private data class CatalogItem(val label: Label? = null, val milestone: Milestone? = null) {
    val title get() = label?.name ?: milestone?.title.orEmpty()
}

@Composable
internal fun IssueCatalogScreen(owner: String, name: String, milestones: Boolean, pulls: Boolean) {
    val entry = LocalEntry.current
    val nav = LocalNav.current
    val context = rememberCtx()
    val repo = rememberRepoInfo(owner, name).data
    val canWrite = Session.token != null && !Session.authExpired &&
        ThreadAccess.of(repo?.permissions, repo?.archived != false || repo.disabled, null, null).write
    val group = repoGroup(owner, name, RepoWrite.ISSUES)
    var closed by rememberSaveable { mutableStateOf(false) }
    var keyword by rememberSaveable { mutableStateOf("") }
    var edit by remember { mutableStateOf<CatalogItem?>(null) }
    var remove by remember { mutableStateOf<CatalogItem?>(null) }
    var busy by retain("catalog:busy") { mutableStateOf(false) }
    val create = if (milestones) tr("新建里程碑") else tr("新建标签")
    val labels = if (!milestones) rememberBrowsePager("labels", group, IssueCatalog.PAGE) { page, force ->
        IssueCatalog.labels(owner, name, page, force)
    } else null
    val archived = closed
    val dates = if (milestones) rememberBrowsePager("milestones:$archived", group, IssueCatalog.PAGE) { page, force ->
        IssueCatalog.milestones(owner, name, archived, page, force)
    } else null
    val pager = labels ?: requireNotNull(dates)
    val query = keyword.trim()
    DisposableEffect(pager) { onDispose { pager.cancelLoadAll() } }
    LaunchedEffect(pager, query, pager.canLoadMore) {
        if (query.isEmpty()) pager.cancelLoadAll()
        else if (pager.canLoadMore && pager.error == null) pager.loadChunked()
    }
    key(closed) {
        OnRepoChanged(owner, name, RepoWrite.ISSUES) { pager.refresh() }
    }
    fun change(request: suspend () -> Unit) {
        if (busy || !canWrite) return
        busy = true
        entry.write({ busy = false; context.toast(it) }, {
            busy = false
            edit = null
            remove = null
            context.toast(tr("已更新"))
        }, request)
    }
    fun open(item: CatalogItem) {
        nav.push(Screen.Issues(owner, name, pulls, IssueQuery(labels = listOfNotNull(item.label?.name),
            milestone = item.milestone?.title, state = IssueStateFilter.All)))
    }
    @Composable fun Actions(item: CatalogItem) {
        if (canWrite) MoreMenu(buildList {
            add(MenuAction(tr("编辑"), enabled = !busy) { edit = item })
            item.milestone?.let { milestone ->
                add(MenuAction(if (closed) trc("重新开启", "action") else tr("关闭里程碑"), enabled = !busy) {
                    change { IssueCatalog.setClosed(owner, name, milestone, milestone.state == "open") }
                })
            }
            add(MenuAction(tr("删除"), danger = true, enabled = !busy) { remove = item })
        })
    }
    Page(if (milestones) tr("里程碑") else tr("管理标签"), subtitle = "$owner/$name", actions = {
        if (canWrite) OcButton(R.drawable.oc_plus, { edit = CatalogItem() }, enabled = !busy, description = create)
        MoreMenu(listOf(MenuAction(tr("刷新")) { pager.refresh() }))
    }) { padding ->
        Column(Modifier.padding(padding)) {
            if (milestones) Segmented(listOf(tr("开放"), tr("已关闭")), if (closed) 1 else 0,
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) { closed = it == 1 }
            CompactSearchField(keyword, { keyword = it }, tr("筛选"), Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
            if (labels != null) PagedList(labels, itemKey = { it.name }, itemFilter = {
                it.name.contains(query, true) || it.description.orEmpty().contains(query, true)
            }, autoLoad = query.isEmpty(), emptyIcon = R.drawable.oc_tag) { label ->
                val item = CatalogItem(label = label)
                Row(Modifier.fillMaxWidth().clickable { open(item) }.padding(start = 14.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).padding(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        LabelChip(label.name, label.color)
                        label.description?.takeIf { it.isNotBlank() }?.let { Text(it, fontSize = 13.sp, color = Gh.c.fgMuted) }
                    }
                    Actions(item)
                }
            }
            if (dates != null) PagedList(dates, state = rememberEntryLazyListState("milestones:$closed"),
                itemKey = { it.number }, itemFilter = { it.title.contains(query, true) || it.description.orEmpty().contains(query, true) },
                autoLoad = query.isEmpty(), emptyIcon = R.drawable.oc_milestone) { milestone ->
                val item = CatalogItem(milestone = milestone)
                val total = milestone.closedIssues + milestone.openIssues
                val progress = milestone.closedIssues.toFloat() / total.coerceAtLeast(1)
                Row(Modifier.fillMaxWidth().clickable { open(item) }.padding(start = 14.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).padding(vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                        Text(milestone.title, fontWeight = FontWeight.SemiBold, color = Gh.c.accent)
                        milestone.dueOn?.let { Text(trf("截止日期：{0}", it.take(10)), color = Gh.c.fgMuted, fontSize = 12.sp) }
                        milestone.description?.takeIf { it.isNotBlank() }?.let { MdText(it, fontSize = 13.sp, maxLines = 3) }
                        LinearProgressIndicator(progress = { progress }, Modifier.fillMaxWidth(), color = Gh.c.success, trackColor = Gh.c.neutralMuted)
                        Text(trf("已完成 {0}%，{1} 个仍开放，{2} 个已关闭", (progress * 100).toInt(), milestone.openIssues, milestone.closedIssues),
                            fontSize = 12.sp, color = Gh.c.fgMuted)
                    }
                    Actions(item)
                }
            }
        }
    }
    edit?.let { item ->
        var title by rememberSaveable { mutableStateOf(item.title) }
        var description by rememberSaveable { mutableStateOf(item.label?.description ?: item.milestone?.description.orEmpty()) }
        var color by rememberSaveable { mutableStateOf(item.label?.color ?: "0969da") }
        var date by rememberSaveable { mutableStateOf(item.milestone?.dueOn?.take(10).orEmpty()) }
        val valid = if (milestones) date.isBlank() || runCatching { LocalDate.parse(date) }.isSuccess else IssueCatalog.hexColor.matches(color)
        GhDialog(if (item.title.isEmpty()) create else tr("编辑"), { if (!busy) edit = null }, confirm = tr("保存"),
            confirmEnabled = !busy && valid && title.isNotBlank(), dismissEnabled = !busy, onConfirm = {
                change {
                    if (milestones) IssueCatalog.saveMilestone(owner, name, item.milestone, title, description, date)
                    else IssueCatalog.saveLabel(owner, name, item.label, title, color, description)
                }
            }) {
            Column(Modifier.verticalScrollWithBar(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                GhField(title, { title = it }, tr("名称"), enabled = !busy)
                GhField(description, { description = it }, tr("描述"), singleLine = !milestones, enabled = !busy, allowEmoji = true)
                if (milestones) GhField(date, { date = it.trim() }, tr("截止日期（UTC）"), placeholder = "YYYY-MM-DD", enabled = !busy)
                else {
                    GhField(color, { color = it.removePrefix("#") }, tr("颜色（6 位十六进制）"), enabled = !busy)
                    if (valid && title.isNotBlank()) LabelChip(title, color)
                }
                if (!valid) Text(if (milestones) tr("请输入有效日期，格式为 YYYY-MM-DD") else tr("请输入 6 位十六进制颜色值"), color = Gh.c.danger)
            }
        }
    }
    remove?.let { item ->
        GhDialog(if (milestones) tr("删除里程碑？") else tr("删除标签？"), { if (!busy) remove = null }, confirm = tr("删除"), danger = true, confirmEnabled = !busy,
            dismissEnabled = !busy, onConfirm = { change { IssueCatalog.delete(owner, name, item.label, item.milestone) } }) {
            Text(trf("所有关联的 Issue 和 PR 都会移除「{0}」。Issue 和 PR 本身会保留。", item.title))
        }
    }
}

@Composable
internal fun LockConversationDialog(lock: Boolean, busy: Boolean, dismiss: () -> Unit, confirm: (String) -> Unit) {
    var reason by rememberSaveable { mutableStateOf(0) }
    val title = if (lock) tr("锁定对话") else tr("解锁对话")
    GhDialog(title, { if (!busy) dismiss() }, confirm = title, confirmEnabled = !busy, dismissEnabled = !busy,
        onConfirm = { confirm(IssueCatalog.reasons[reason]) }) {
        if (lock) Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(tr("锁定后，只有具备写入权限的协作者能继续评论。"))
            ChoicePicker(tr("锁定原因"), listOf(tr("不指定"), tr("偏离主题"), tr("讨论过激"), tr("已解决"), tr("垃圾内容")), reason) { reason = it }
        } else Text(tr("解锁后，其他人也能继续评论。"))
    }
}
