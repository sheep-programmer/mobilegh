package com.mobilegh.ui.screens

import com.mobilegh.ui.components.Skeleton
import com.mobilegh.ui.components.ScrollbarLazyColumn
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mobilegh.R
import com.mobilegh.data.Workflow
import com.mobilegh.data.GitHub
import com.mobilegh.data.AppLog
import com.mobilegh.data.Job
import com.mobilegh.data.actionActive
import com.mobilegh.data.Run
import com.mobilegh.data.Session
import com.mobilegh.data.firstFailedJob
import com.mobilegh.nav.LocalEntry
import com.mobilegh.nav.Loader
import com.mobilegh.nav.retain
import com.mobilegh.nav.LocalNav
import com.mobilegh.nav.Screen
import com.mobilegh.nav.act
import com.mobilegh.nav.OnRepoChanged
import com.mobilegh.data.RepoWrite
import com.mobilegh.nav.rememberBrowsePager
import com.mobilegh.nav.rememberBrowseLoader
import com.mobilegh.data.repoGroup
import com.mobilegh.ui.components.addLinkActions
import com.mobilegh.ui.components.Avatar
import com.mobilegh.ui.components.MetadataRow
import com.mobilegh.ui.components.IconText
import com.mobilegh.ui.components.Card
import com.mobilegh.ui.components.ButtonRowAdaptive
import com.mobilegh.ui.components.Dropdown
import com.mobilegh.ui.components.GhButton
import com.mobilegh.ui.components.GhDialog
import com.mobilegh.ui.components.HDivider
import com.mobilegh.ui.components.InlineError
import com.mobilegh.ui.components.LoadBox
import com.mobilegh.ui.components.Loading
import com.mobilegh.ui.components.MenuAction
import com.mobilegh.ui.components.MoreMenu
import com.mobilegh.ui.components.Oc
import com.mobilegh.ui.components.OcButton
import com.mobilegh.ui.components.Page
import com.mobilegh.ui.components.PagedList
import com.mobilegh.ui.components.Pill
import com.mobilegh.ui.components.SectionTitle
import com.mobilegh.ui.components.copy
import com.mobilegh.ui.components.fmtSize
import com.mobilegh.ui.components.relTime
import com.mobilegh.ui.components.rememberCtx
import com.mobilegh.ui.components.toast
import com.mobilegh.ui.components.MdText
import com.mobilegh.ui.theme.Gh
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import com.mobilegh.i18n.tr
import com.mobilegh.i18n.trf

@Composable
fun runVisual(status: String?, conclusion: String?): Pair<Int, Color> {
    val g = Gh.c
    return when {
        status == "in_progress" -> R.drawable.oc_pulse to g.attention
        actionActive(status) -> R.drawable.oc_clock to g.fgMuted
        conclusion == "success" -> R.drawable.oc_check_circle_fill to g.success
        conclusion in setOf("failure", "timed_out", "startup_failure") -> R.drawable.oc_x_circle_fill to g.danger
        conclusion == "cancelled" -> R.drawable.oc_stop to g.fgMuted
        conclusion == "skipped" -> R.drawable.oc_skip to g.fgMuted
        conclusion == "neutral" || conclusion == "stale" -> R.drawable.oc_dot to g.fgMuted
        status == "completed" && conclusion == null -> R.drawable.oc_check_circle to g.fgMuted
        else -> R.drawable.oc_alert to g.attention
    }
}

internal fun eventZh(e: String) = when (e) {
    "push" -> tr("推送")
    "pull_request" -> "PR"
    "workflow_dispatch" -> tr("手动")
    "schedule" -> tr("定时")
    "release" -> tr("发布")
    else -> e
}

@Composable
fun ActionsScreen(owner: String, name: String, workflow: String? = null) {
    val nav = LocalNav.current
    val entry = LocalEntry.current
    val ctx = rememberCtx()
    val g = Gh.c
    val group = repoGroup(owner, name, RepoWrite.ACTIONS)
    val wfs = rememberBrowseLoader("wfs", group) { GitHub.workflows(owner, name, it) }
    val repo = rememberRepoInfo(owner, name)
    // 手动触发、重跑、取消都需要写权限；没有时不给入口，免得点了才报 403
    val canRun = repo.data?.let { it.permissions?.push == true && !it.archived } == true
    val canConfigure = repo.data?.let { it.permissions?.admin == true && !it.archived } == true
    var filter by rememberSaveable(workflow) { mutableStateOf(workflow) }
    val list = wfs.data.orEmpty()
    val selected = list.firstOrNull { it.id.toString() == filter || it.path.substringAfterLast('/') == filter }
    val workflowRef = filter
    var status by rememberSaveable { mutableStateOf<String?>(null) }
    var event by rememberSaveable { mutableStateOf<String?>(null) }
    val statusRef = status
    val eventRef = event
    val runs = rememberBrowsePager("runs:$workflowRef:$statusRef:$eventRef", group, verifyCached = true) { page, force ->
        GitHub.runs(owner, name, workflowRef, page, force || page == 1, status = statusRef, event = eventRef)
    }
    val active = runs.items.any { actionActive(it.status) }
    val interval = if (active) 5_000L else 25_000L
    TrackActions(runs, interval * runs.committedPages.coerceAtLeast(1)) { runs.refreshSilently() }
    var choose by remember { mutableStateOf(false) }
    var changeWorkflow by remember { mutableStateOf<Workflow?>(null) }
    changeWorkflow?.let { target ->
        val enable = target.state != "active"
        val label = if (enable) tr("启用工作流") else tr("停用工作流")
        GhDialog(label, { changeWorkflow = null }, confirm = label, danger = !enable, onConfirm = {
            changeWorkflow = null
            entry.act({ ctx.toast(it) }) {
                GitHub.setWorkflowEnabled(owner, name, target.id, enable)
                wfs.refresh()
                runs.refreshSilently()
            }
        }) {
            Text(if (enable) trf("启用工作流「{0}」？", target.name) else trf("停用工作流「{0}」？", target.name), color = g.fg)
        }
    }
    fun run(w: Workflow) = nav.push(Screen.RunWorkflow(owner, name, w.id, w.path, w.name))
    // 触发工作流后，GitHub 需要一点时间才会生成新的运行记录
    OnRepoChanged(owner, name, RepoWrite.ACTIONS) {
        entry.scope.launch { delay(2500); if (nav.top === entry) runs.refreshSilently() }
    }

    Page(
        "Actions", subtitle = "$owner/$name",
        actions = {
            if (canConfigure) OcButton(
                R.drawable.oc_gear,
                { nav.push(Screen.ActionsSettings(owner, name)) },
                description = tr("Actions 设置"),
            )
            if (canRun && (selected == null || selected.state == "active")) OcButton(R.drawable.oc_play, { if (selected != null) run(selected) else choose = true }, description = tr("运行工作流"))
            MoreMenu(buildList {
                selected?.let { w ->
                    if (canRun) {
                        if (w.state == "active") add(MenuAction(tr("运行此工作流")) { run(w) })
                        add(MenuAction(if (w.state == "active") tr("停用工作流") else tr("启用工作流")) { changeWorkflow = w })
                    }
                    if (w.path.startsWith(".github/workflows/")) add(MenuAction(tr("查看工作流文件")) { nav.push(Screen.FileView(owner, name, w.path, null)) })
                }
                val path = workflowRef?.let { "/workflows/${com.mobilegh.data.Api.encodePath(it)}" }.orEmpty()
                addLinkActions(ctx, "https://github.com/$owner/$name/actions$path")
            })
        },
    ) { pad ->
        Column(Modifier.padding(pad)) {
            if (list.isNotEmpty() || workflowRef != null) {
                val options = listOf(tr("全部工作流")) + list.map { it.name + if (it.state != "active") tr("（已停用）") else "" }
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(tr("工作流"), color = g.fgMuted, fontSize = 13.sp)
                    Spacer(Modifier.weight(1f))
                    Dropdown(
                        label = selected?.let { options[list.indexOf(it) + 1] } ?: workflowRef ?: options.first(),
                        options = options,
                        onSelect = { filter = list.getOrNull(it - 1)?.id?.toString() },
                        active = workflowRef != null,
                    )
                }
                HDivider()
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val statuses = listOf(null, "in_progress", "success", "failure", "cancelled", "queued")
                val events = listOf(null, "push", "pull_request", "workflow_dispatch", "schedule", "release")
                Dropdown(status?.let { statusZh(it, it) } ?: tr("全部状态"),
                    statuses.map { it?.let { value -> statusZh(value, value) } ?: tr("全部状态") },
                    { status = statuses[it] }, active = status != null)
                Dropdown(event?.let(::eventZh) ?: tr("全部事件"),
                    events.map { it?.let(::eventZh) ?: tr("全部事件") },
                    { event = events[it] }, active = event != null)
            }
            HDivider()
            PagedList(runs, empty = tr("没有运行记录"), itemKey = { it.id }, onRefresh = { wfs.refreshIfIdle() }, header = {
                item(key = "run-trend") {
                    val trend = remember(runs, runs.contentVersion) { recentRuns(runs.items) }
                    if (trend.points.size >= 2) {
                        RunTrendCard(trend) { nav.push(Screen.RunDetail(owner, name, it.id)) }
                    }
                }
            }, skeleton = Skeleton.Issue) {
                RunRow(owner, name, it)
            }
        }
    }

    if (choose) {
        // 动态工作流（如 Dependabot、Pages）不在 .github/workflows 中，不能手动触发
        val runnable = list.filter { it.path.startsWith(".github/workflows/") && it.state == "active" }
        GhDialog(tr("选择要运行的工作流"), onDismiss = { choose = false }, confirm = tr("取消"), onConfirm = { choose = false }) {
            Column {
                when {
                    wfs.data == null && wfs.error == null -> Text(tr("加载中…"), color = g.fgMuted)
                    wfs.error != null -> Text(wfs.error!!, color = g.fgMuted, fontSize = 13.sp)
                    runnable.isEmpty() -> Text(tr("该仓库没有可手动运行的工作流"), color = g.fgMuted)
                    else -> runnable.forEach { w ->
                        Row(
                            Modifier.fillMaxWidth().clickable { choose = false; run(w) }.padding(vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Oc(R.drawable.oc_workflow, g.fgMuted)
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text(w.name, fontSize = 15.sp, color = g.fg, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(w.path.removePrefix(".github/workflows/"), fontSize = 12.sp, color = g.fgMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
                Spacer(Modifier.height(6.dp))
                Text(tr("只有配置了 workflow_dispatch 的工作流才能手动运行。选好后可在下一步填写参数。"), fontSize = 12.sp, color = g.fgMuted)
            }
        }
    }
}

@Composable
private fun RunRow(owner: String, name: String, r: Run) {
    val nav = LocalNav.current
    val g = Gh.c
    val active = actionActive(r.status)
    Column(Modifier.fillMaxWidth().clickable { nav.push(Screen.RunDetail(owner, name, r.id)) }
        .padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            ActionStatus(r.status, r.conclusion)
            Text("${r.name.orEmpty()} #${r.runNumber}".trimStart(), Modifier.weight(1f), color = g.fgMuted,
                fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            ActionDuration(r.runStartedAt ?: r.createdAt, if (active) null else r.updatedAt, active)
        }
        MdText(r.displayTitle ?: r.name.orEmpty(), fontWeight = FontWeight.SemiBold, fontSize = 15.sp, maxLines = 2)
        MetadataRow {
            r.actor?.let { actor ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Avatar(actor.avatarUrl, 16.dp)
                    Text(actor.login, Modifier.padding(start = 5.dp))
                }
            }
            Text(eventZh(r.event))
            r.headBranch?.takeIf { it.isNotBlank() }?.let { IconText(R.drawable.oc_git_branch, it, g.accent) }
            Text(relTime(r.createdAt))
        }
    }
}

private enum class RunDeletion { Logs, Record }

@Composable
fun RunDetailScreen(owner: String, name: String, runId: Long) {
    val nav = LocalNav.current
    val entry = LocalEntry.current
    val ctx = rememberCtx()
    val g = Gh.c
    val group = repoGroup(owner, name, RepoWrite.ACTIONS)
    val latest = rememberBrowseLoader("run", group, "run:$runId", verifyCached = true) { GitHub.run(owner, name, runId, true) }
    var selectedAttempt by rememberSaveable(runId) { mutableStateOf<Int?>(null) }
    var chooseAttempt by remember { mutableStateOf(false) }
    val attempt = selectedAttempt
    val run = if (attempt == null) latest else rememberBrowseLoader("attempt:$runId:$attempt", group) {
        GitHub.runAttempt(owner, name, runId, attempt, it)
    }
    val jobs = if (attempt == null) {
        rememberBrowseLoader("jobs", group, "jobs:$runId", verifyCached = true) { GitHub.jobs(owner, name, runId, true) }
    } else rememberBrowseLoader("jobs:$runId:$attempt", group) {
        GitHub.runAttemptJobs(owner, name, runId, attempt, it)
    }
    val attempts = latest.data?.runAttempt ?: 1
    if (chooseAttempt) {
        GhDialog(tr("选择运行记录"), { chooseAttempt = false }) {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                for (number in attempts downTo 1) {
                    Text(trf("第 {0} 次运行", number), Modifier.fillMaxWidth().clickable {
                        selectedAttempt = number.takeUnless { it == attempts }
                        chooseAttempt = false
                    }.padding(vertical = 12.dp), color = if (number == (attempt ?: attempts)) g.accent else g.fg)
                }
            }
        }
    }
    val arts = rememberBrowseLoader("arts", group, "artifacts:$runId", verifyCached = true) { GitHub.artifacts(owner, name, runId, true) }
    val timing = rememberBrowseLoader("timing", group, "timing:$runId", verifyCached = true) { GitHub.runTiming(owner, name, runId, it) }
    val repo = rememberRepoInfo(owner, name)
    // 审批是独立 GraphQL 能力，schema 或权限错误不能阻断 REST 运行详情
    val deployments = retain("deployment-reviews:$attempt") {
        Loader(entry.scope) {
            run.data?.nodeId?.takeIf { it.isNotBlank() }?.let { GitHub.pendingDeploymentRequests(it) }
        }
    }
    val canRun = repo.data?.let { it.permissions?.push == true && !it.archived } == true
    val r = run.data
    val running = actionActive(r?.status)
    var artifactToDelete by remember { mutableStateOf<Long?>(null) }
    val waitingNode = r?.nodeId?.takeIf { it.isNotBlank() && r.status == "waiting" }
    LaunchedEffect(waitingNode) {
        if (waitingNode != null) deployments.pollActions()
    }
    val tracking = running || jobs.data.orEmpty().any { actionActive(it.status) }
    TrackActions(run, if (tracking) maxOf(run.actionInterval(), jobs.actionInterval()) else null) {
        run.pollActions()
        jobs.pollActions()
        if (waitingNode != null && !deployments.loading && !deployments.silentRefreshing) deployments.refreshSilently()
    }
    val wasRunning = retain("run-active:$attempt") { booleanArrayOf(false) }
    LaunchedEffect(attempt, r?.status) {
        if (running) wasRunning[0] = true
        if (wasRunning[0] && r?.status == "completed") {
            snapshotFlow { !jobs.loading && !jobs.silentRefreshing && !arts.loading && !arts.silentRefreshing }.first { it }
            wasRunning[0] = false
            jobs.pollActions()
            arts.pollActions()
        }
    }
    fun reload(fromPull: Boolean = false) {
        run.refresh(fromPull)
        jobs.refresh(fromPull)
        arts.refresh(fromPull)
        if (fromPull) timing.refreshIfIdle() else timing.refresh()
        if (waitingNode != null) {
            if (fromPull) deployments.refreshIfIdle() else deployments.load(true)
        }
    }
    artifactToDelete?.let { artifactId ->
        GhDialog(tr("删除工作流产物"), { artifactToDelete = null }, confirm = tr("删除"), danger = true, onConfirm = {
            artifactToDelete = null
            entry.act({ ctx.toast(it) }) { GitHub.deleteArtifact(owner, name, artifactId); arts.refresh(true) }
        }) { Text(tr("确定删除这个工作流产物吗？删除后无法恢复。"), color = g.fg) }
    }
    fun openJob(job: Job, step: Int, focusFailure: Boolean = false) {
        if (entry.generation == Session.generation) nav.openJob(Screen.RunDetail(owner, name, runId), job, step, focusFailure)
    }
    var deleteAction by remember { mutableStateOf<RunDeletion?>(null) }
    deleteAction?.let { action ->
        val record = action == RunDeletion.Record
        val label = if (record) tr("删除运行记录") else tr("删除运行日志")
        GhDialog(label, { deleteAction = null }, confirm = label, danger = true, onConfirm = {
            deleteAction = null
            entry.act({ ctx.toast(it) }) {
                if (record) {
                    GitHub.deleteRun(owner, name, runId)
                    if (nav.top === entry) nav.pop()
                } else {
                    GitHub.deleteRunLogs(owner, name, runId)
                    ctx.toast(tr("已删除运行日志"))
                    reload()
                }
            }
        }) {
            Text(if (record) trf("永久删除运行 #{0} 及其日志和产物？", r?.runNumber)
                else trf("永久删除运行 #{0} 的所有日志？", r?.runNumber), color = g.fg)
        }
    }
    var rerunJob by remember { mutableStateOf<Job?>(null) }
    rerunJob?.let { job ->
        RerunJobDialog(job, { rerunJob = null }) { debug ->
            entry.act({ ctx.toast(it) }) {
                GitHub.rerunJob(owner, name, job.id, debug)
                ctx.toast(tr("已重新运行"))
                delay(2000)
                reload()
            }
        }
    }
    var reviewingDeployment by remember { mutableStateOf(false) }
    var askCancel by remember { mutableStateOf(false) }
    var rerunFailedOnly by remember { mutableStateOf<Boolean?>(null) }
    var rerunDebug by remember { mutableStateOf(false) }
    rerunFailedOnly?.let { failedOnly ->
        GhDialog(
            if (failedOnly) tr("重新运行失败的作业？") else tr("重新运行？"),
            { rerunFailedOnly = null },
            confirm = if (failedOnly) tr("重新运行失败的作业") else tr("重新运行"),
            onConfirm = {
                val debug = rerunDebug
                rerunFailedOnly = null
                entry.act({ ctx.toast(it) }) {
                    AppLog.info("actions", (if (failedOnly) tr("重跑失败任务 Run #") else tr("重新运行 Run #")) + runId + " (debug=$debug)")
                    GitHub.rerun(owner, name, runId, failedOnly, debug)
                    ctx.toast(if (failedOnly) tr("已开始重新运行失败的作业") else tr("已重新运行"))
                    delay(2000)
                    reload()
                }
            },
        ) {
            Column {
                Text(tr("这次仍使用原来的工作流和提交。勾选后，只为这次运行记录调试日志。"), color = g.fg)
                Row(
                    Modifier.fillMaxWidth().clickable { rerunDebug = !rerunDebug }.padding(top = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(rerunDebug, { rerunDebug = it })
                    Text(tr("启用调试日志"), color = g.fg)
                }
            }
        }
    }
    if (askCancel) GhDialog(tr("取消运行？"), { askCancel = false }, confirm = tr("取消运行"), danger = true, onConfirm = {
        askCancel = false
        entry.act({ ctx.toast(it) }) { AppLog.info("actions", tr("取消 Run #") + runId); GitHub.cancelRun(owner, name, runId); ctx.toast(tr("已请求取消")); reload() }
    }) { Text(tr("本次运行会停止，已完成的步骤不会回滚。之后只能重新运行。"), color = g.fg) }
    Page(
        r?.let { "${it.name} #${it.runNumber}" } ?: tr("运行详情"), subtitle = "$owner/$name",
        actions = {
            MoreMenu(buildList {
                if (attempt != null) add(MenuAction(tr("查看最近一次运行")) { selectedAttempt = null })
                if (canRun && attempt == null && r?.status == "completed") {
                    add(MenuAction(tr("删除运行日志"), danger = true) { deleteAction = RunDeletion.Logs })
                    add(MenuAction(tr("删除运行记录"), danger = true) { deleteAction = RunDeletion.Record })
                }
                if (canRun && running) add(MenuAction(tr("强制停止运行"), danger = true) {
                    entry.act({ ctx.toast(it) }) { GitHub.forceCancelRun(owner, name, runId); reload() }
                })
                r?.let { addLinkActions(ctx, it.htmlUrl) }
                r?.let { add(MenuAction(tr("复制提交 SHA")) { ctx.copy(it.headSha) }) }
            })
        },
    ) { pad ->
        LoadBox(run, Modifier.padding(pad).fillMaxSize(), onRefresh = { reload(true) },
            alsoRefreshing = jobs.refreshing || (attempt == null && arts.refreshing),
            refreshError = run.error ?: jobs.error ?: arts.error.takeIf { attempt == null }, skeleton = Skeleton.Thread) { rr ->
            val expandedJobs = remember { mutableStateMapOf<Long, Boolean>() }
            val failed = remember(jobs.data) { firstFailedJob(jobs.data.orEmpty()) }
            ScrollbarLazyColumn(Modifier.fillMaxSize()) {
                item {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (canRun && rr.status == "action_required") {
                            Card(Modifier.fillMaxWidth()) {
                                Column(Modifier.padding(12.dp)) {
                                    Text(tr("这个 PR 来自 Fork，工作流需获批后才能运行。"), color = g.attention, fontWeight = FontWeight.SemiBold)
                                    GhButton(tr("批准此次运行"), primary = true, onClick = {
                                        entry.act({ ctx.toast(it) }) { GitHub.approveRun(owner, name, runId); reload() }
                                    })
                                }
                            }
                        }
                        MetadataRow {
                            ActionStatus(rr.status, rr.conclusion)
                            Text(trf("{0} 触发", eventZh(rr.event)))
                            Text(relTime(rr.createdAt))
                            ActionDuration(rr.runStartedAt ?: rr.createdAt, if (running) null else rr.updatedAt, running)
                        }
                        timing.data?.takeIf { it.isNotEmpty() }?.let { value ->
                            Card(Modifier.fillMaxWidth()) { Text(trf("计费时长：{0}", value.toString()), color = g.fgMuted, fontSize = 12.sp, modifier = Modifier.padding(10.dp)) }
                        }
                        MdText(rr.displayTitle ?: rr.name.orEmpty(), fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
                        MetadataRow {
                            rr.headBranch?.let { IconText(R.drawable.oc_git_branch, it, g.accent) }
                            if (rr.headSha.isNotBlank()) IconText(R.drawable.oc_git_commit, rr.headSha.take(7), g.accent,
                                Modifier.clickable { nav.push(Screen.CommitDetail(owner, name, rr.headSha)) })
                            if (attempts > 1) Pill(trf("第 {0} 次运行", attempt ?: attempts), g.accent,
                                Modifier.clickable { chooseAttempt = true })
                        }
                        if (canRun && attempt == null) ButtonRowAdaptive(Modifier.fillMaxWidth()) {
                            if (rr.status == "completed") {
                                GhButton(tr("重新运行"), icon = R.drawable.oc_sync) {
                                    rerunDebug = false
                                    rerunFailedOnly = false
                                }
                                if (rr.conclusion == "failure") GhButton(tr("重新运行失败的作业")) {
                                    rerunDebug = false
                                    rerunFailedOnly = true
                                }
                            } else {
                                GhButton(tr("取消运行"), danger = true, icon = R.drawable.oc_stop) { askCancel = true }
                            }
                        }
                    }
                    HDivider()
                }
                val pendingReviews = deployments.data
                val deploymentDisplay = deploymentReviewDisplay(rr.status, rr.nodeId, pendingReviews, deployments.error)
                if (deploymentDisplay == DeploymentReviewDisplay.Loading || deploymentDisplay == DeploymentReviewDisplay.Content) {
                    item(key = "deployment-reviews") {
                        if (deploymentDisplay == DeploymentReviewDisplay.Loading) {
                            Loading(Modifier.fillMaxWidth().height(80.dp))
                        } else {
                            DeploymentReviewCard(rr.status, rr.nodeId, pendingReviews.orEmpty(), reviewingDeployment) { input, approve ->
                                reviewingDeployment = true
                                entry.act({ ctx.toast(it) }) {
                                    try {
                                        AppLog.info("actions", (if (approve) tr("批准部署 Run #") else tr("拒绝部署 Run #")) + runId + " (environments=${input.environmentIds.size})")
                                        GitHub.reviewDeployments(input, approve)
                                        com.mobilegh.data.RepoWrite.changed(owner, name, com.mobilegh.data.RepoWrite.ACTIONS)
                                        deployments.accept(pendingReviews.orEmpty().filterNot { it.environmentId in input.environmentIds })
                                        ctx.toast(if (approve) tr("已批准部署") else tr("已拒绝部署"))
                                        reload()
                                    } finally {
                                        reviewingDeployment = false
                                    }
                                }
                            }
                        }
                    }
                }
                deployments.error?.takeIf { waitingNode != null }?.let { message ->
                    item(key = "deployment-reviews-error") {
                        InlineError(message, Modifier.padding(horizontal = 16.dp), retry = { deployments.load(true) })
                    }
                }
                failed?.let { (failedJob, failedStep) ->
                    item(key = "first-failure") {
                        Card(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
                            Column(Modifier.fillMaxWidth().clickable {
                                openJob(failedJob, failedStep?.number ?: 0, focusFailure = true)
                            }.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(tr("跳到首个失败的作业"), color = g.danger, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                Text(listOfNotNull(failedJob.name, failedStep?.name).joinToString(" / "), color = g.fg, fontSize = 13.sp)
                            }
                        }
                    }
                }
                val js = jobs.data
                if (run.silentErrorCode != null || jobs.silentErrorCode != null) item {
                    InlineError(tr("进度更新失败，暂时显示上次的状态。"), Modifier.padding(horizontal = 16.dp), retry = { reload() })
                }
                if (js == null && jobs.error == null) item { Loading(Modifier.fillMaxWidth().height(120.dp)) }
                jobs.error?.let { message ->
                    item { InlineError(message, Modifier.padding(horizontal = 16.dp), retry = { jobs.load(true) }) }
                }
                if (js != null && js.isEmpty()) item {
                    Text(if (running) tr("等待 GitHub 创建作业") else tr("暂无作业"), Modifier.padding(16.dp),
                        color = g.fgMuted, fontSize = 13.sp)
                }
                if (!js.isNullOrEmpty()) {
                    item(key = "job-progress") {
                        val finished = js.count { it.status == "completed" }
                        val color = when {
                            failed != null -> g.danger
                            running -> g.accent
                            rr.conclusion == "success" -> g.success
                            else -> g.fgMuted
                        }
                        Box(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                            ActionProgress(trf("作业 {0}/{1}", finished, js.size), finished, js.size, color)
                        }
                    }
                    itemsIndexed(js, key = { _, job -> "job:${job.id}" }) { _, job ->
                        val expanded = expandedJobs[job.id] ?: (job.status == "in_progress" || job.conclusion == "failure")
                        RunJobCard(job, expanded, toggle = { expandedJobs[job.id] = !expanded },
                            rerun = if (canRun && attempt == null && rr.status == "completed" && job.status == "completed") {
                                { rerunJob = job }
                            } else null,
                        ) { step ->
                            openJob(job, step)
                        }
                    }
                }
                if (attempt == null) arts.error?.let { message ->
                    item { InlineError(message, Modifier.padding(horizontal = 16.dp), retry = { arts.load(true) }) }
                }
                val a = arts.data.orEmpty()
                if (attempt == null && a.isNotEmpty()) {
                    item { SectionTitle(tr("工作流产物")) }
                    itemsIndexed(a, key = { _, art -> "artifact:${art.id}" }) { _, art ->
                        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Oc(R.drawable.oc_package, g.fgMuted)
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text(art.name, fontSize = 14.sp, color = g.fg)
                                Text(fmtSize(art.sizeInBytes) + if (art.expired) tr("（已过期）") else "", fontSize = 12.sp, color = g.fgMuted)
                            }
                            if (!art.expired) OcButton(R.drawable.oc_download, {
                                com.mobilegh.data.Downloads.start(
                                    "https://api.github.com/repos/$owner/$name/actions/artifacts/${art.id}/zip",
                                    "${art.name}.zip",
                                    isPrivate = true,
                                    mimeType = "application/zip",
                                    digest = art.digest,
                                    actionsArchive = true,
                                    openDialog = true,
                                )
                            })
                            if (canRun) OcButton(R.drawable.oc_trash, { artifactToDelete = art.id }, description = tr("删除工作流产物"))
                        }
                    }
                }
                item { Spacer(Modifier.height(32.dp)) }
            }
        }
    }
}

internal fun statusZh(s: String?, c: String?) = when {
    s == "in_progress" -> tr("运行中")
    s == "queued" || s == "requested" -> tr("排队中")
    s == "waiting" || s == "pending" -> tr("等待中")
    c == "success" -> tr("成功")
    c == "failure" -> tr("失败")
    c == "cancelled" -> tr("已取消")
    c == "skipped" -> tr("已跳过")
    c == "timed_out" -> tr("超时")
    c == "startup_failure" -> tr("启动失败")
    c == "action_required" -> tr("需要操作")
    c == "stale" -> tr("已过时")
    s == "completed" && (c == null || c == "neutral") -> tr("已完成")
    else -> c ?: s ?: ""
}
