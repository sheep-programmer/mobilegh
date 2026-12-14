package com.mobilegh.ui.screens

import androidx.compose.foundation.background
import com.mobilegh.ui.components.lazyScrollbar
import com.mobilegh.ui.components.ScrollbarLazyColumn
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
import com.mobilegh.data.GitHub
import com.mobilegh.data.AppLog
import com.mobilegh.data.ApiException
import com.mobilegh.data.BrowseCache
import com.mobilegh.data.Job
import com.mobilegh.data.Step
import com.mobilegh.data.actionActive
import com.mobilegh.data.hasLogSource
import com.mobilegh.data.liveStep
import com.mobilegh.data.Run
import com.mobilegh.data.Session
import com.mobilegh.data.firstFailedJob
import com.mobilegh.data.logStepTarget
import com.mobilegh.data.nextLogTarget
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
import com.mobilegh.ui.components.SectionActionChip
import com.mobilegh.ui.components.Dropdown
import com.mobilegh.ui.components.ErrorState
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
import com.mobilegh.ui.components.RegisterScrollTop
import com.mobilegh.ui.components.SectionTitle
import com.mobilegh.ui.components.copy
import com.mobilegh.ui.components.CompactSearchField
import com.mobilegh.ui.components.shareLog
import com.mobilegh.ui.components.fmtSize
import com.mobilegh.ui.components.share
import com.mobilegh.ui.components.parseInstant
import com.mobilegh.ui.components.relTime
import com.mobilegh.ui.components.rememberCtx
import com.mobilegh.ui.components.toast
import com.mobilegh.ui.theme.CodeStyle
import com.mobilegh.ui.components.MdText
import com.mobilegh.ui.theme.Gh
import java.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import com.mobilegh.i18n.tr
import com.mobilegh.i18n.trf
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.SpanStyle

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
    val runs = rememberBrowsePager("runs:$workflowRef", group, verifyCached = true) { page, force ->
        GitHub.runs(owner, name, workflowRef, page, force || page == 1)
    }
    val active = runs.items.any { actionActive(it.status) }
    val interval = if (active) 5_000L else 25_000L
    TrackActions(runs, interval * runs.committedPages.coerceAtLeast(1)) { runs.refreshSilently() }
    var choose by remember { mutableStateOf(false) }
    fun run(w: com.mobilegh.data.Workflow) = nav.push(Screen.RunWorkflow(owner, name, w.id, w.path, w.name))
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
            if (canRun) OcButton(R.drawable.oc_play, { if (selected != null) run(selected) else choose = true }, description = tr("运行工作流"))
            MoreMenu(buildList {
                selected?.let { w ->
                    if (canRun) add(MenuAction(tr("运行此工作流")) { run(w) })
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
            PagedList(runs, empty = tr("没有运行记录"), itemKey = { it.id }, onRefresh = { wfs.refresh() }) {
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
                Text(tr("只有声明了 workflow_dispatch 触发器的工作流可以手动运行，下一步会读取工作流文件中的输入参数。"), fontSize = 12.sp, color = g.fgMuted)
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
        .padding(horizontal = 14.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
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

@Composable
fun RunDetailScreen(owner: String, name: String, runId: Long) {
    val nav = LocalNav.current
    val entry = LocalEntry.current
    val ctx = rememberCtx()
    val g = Gh.c
    val group = repoGroup(owner, name, RepoWrite.ACTIONS)
    val run = rememberBrowseLoader("run", group, "run:$runId", verifyCached = true) { GitHub.run(owner, name, runId, true) }
    val jobs = rememberBrowseLoader("jobs", group, "jobs:$runId", verifyCached = true) { GitHub.jobs(owner, name, runId, true) }
    val arts = rememberBrowseLoader("arts", group, "artifacts:$runId", verifyCached = true) { GitHub.artifacts(owner, name, runId, true) }
    val repo = rememberRepoInfo(owner, name)
    // 审批是独立 GraphQL 能力，schema 或权限错误不能阻断 REST 运行详情
    val deployments = retain("deployment-reviews") {
        Loader(entry.scope) {
            run.data?.nodeId?.takeIf { it.isNotBlank() }?.let { GitHub.pendingDeploymentRequests(it) }
        }
    }
    val canRun = repo.data?.let { it.permissions?.push == true && !it.archived } == true
    val r = run.data
    val running = actionActive(r?.status)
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
    val wasRunning = retain("run-active") { booleanArrayOf(false) }
    LaunchedEffect(r?.status) {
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
        if (waitingNode != null) deployments.load(true)
    }
    fun openJob(job: Job, step: Int, focusFailure: Boolean = false) {
        if (entry.generation == Session.generation) nav.openJob(Screen.RunDetail(owner, name, runId), job, step, focusFailure)
    }
    var reviewingDeployment by remember { mutableStateOf(false) }
    var askCancel by remember { mutableStateOf(false) }
    var rerunFailedOnly by remember { mutableStateOf<Boolean?>(null) }
    var rerunDebug by remember { mutableStateOf(false) }
    rerunFailedOnly?.let { failedOnly ->
        GhDialog(
            if (failedOnly) tr("重跑失败任务？") else tr("重新运行？"),
            { rerunFailedOnly = null },
            confirm = if (failedOnly) tr("重跑失败任务") else tr("重新运行"),
            onConfirm = {
                val debug = rerunDebug
                rerunFailedOnly = null
                entry.act({ ctx.toast(it) }) {
                    AppLog.info("actions", (if (failedOnly) tr("重跑失败任务 Run #") else tr("重新运行 Run #")) + runId + " (debug=$debug)")
                    GitHub.rerun(owner, name, runId, failedOnly, debug)
                    ctx.toast(if (failedOnly) tr("已重跑失败任务") else tr("已重新运行"))
                    delay(2000)
                    reload()
                }
            },
        ) {
            Column {
                Text(tr("重跑会使用当前工作流和提交，调试日志仅对这次重跑启用。"), color = g.fg)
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
    }) { Text(tr("取消后本次运行会停止，已完成的步骤不会回滚，之后只能重新运行。"), color = g.fg) }
    Page(
        r?.let { "${it.name} #${it.runNumber}" } ?: tr("运行详情"), subtitle = "$owner/$name",
        actions = {
            MoreMenu(buildList {
                r?.let { addLinkActions(ctx, it.htmlUrl) }
                r?.let { add(MenuAction(tr("复制提交 SHA")) { ctx.copy(it.headSha) }) }
            })
        },
    ) { pad ->
        LoadBox(run, Modifier.padding(pad).fillMaxSize(), onRefresh = { reload(true) },
            alsoRefreshing = jobs.refreshing || arts.refreshing, refreshError = run.error ?: jobs.error ?: arts.error) { rr ->
            val expandedJobs = remember { mutableStateMapOf<Long, Boolean>() }
            val failed = remember(jobs.data) { firstFailedJob(jobs.data.orEmpty()) }
            ScrollbarLazyColumn(Modifier.fillMaxSize()) {
                item {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        MetadataRow {
                            ActionStatus(rr.status, rr.conclusion)
                            Text(trf("{0} 触发", eventZh(rr.event)))
                            Text(relTime(rr.createdAt))
                            ActionDuration(rr.runStartedAt ?: rr.createdAt, if (running) null else rr.updatedAt, running)
                        }
                        MdText(rr.displayTitle ?: rr.name.orEmpty(), fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
                        MetadataRow {
                            rr.headBranch?.let { IconText(R.drawable.oc_git_branch, it, g.accent) }
                            if (rr.headSha.isNotBlank()) IconText(R.drawable.oc_git_commit, rr.headSha.take(7), g.accent,
                                Modifier.clickable { nav.push(Screen.CommitDetail(owner, name, rr.headSha)) })
                            if (rr.runAttempt > 1) Pill(trf("第 {0} 次尝试", rr.runAttempt))
                        }
                        if (canRun) ButtonRowAdaptive(Modifier.fillMaxWidth()) {
                            if (rr.status == "completed") {
                                GhButton(tr("重新运行"), icon = R.drawable.oc_sync) {
                                    rerunDebug = false
                                    rerunFailedOnly = false
                                }
                                if (rr.conclusion == "failure") GhButton(tr("重跑失败任务")) {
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
                                Text(tr("定位首个失败"), color = g.danger, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                Text(listOfNotNull(failedJob.name, failedStep?.name).joinToString(" / "), color = g.fg, fontSize = 13.sp)
                            }
                        }
                    }
                }
                val js = jobs.data
                if (run.silentErrorCode != null || jobs.silentErrorCode != null) item {
                    InlineError(tr("进度更新失败，当前显示上次获取的状态。"), Modifier.padding(horizontal = 16.dp), retry = { reload() })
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
                        RunJobCard(job, expanded, toggle = { expandedJobs[job.id] = !expanded }) { step ->
                            openJob(job, step)
                        }
                    }
                }
                arts.error?.let { message ->
                    item { InlineError(message, Modifier.padding(horizontal = 16.dp), retry = { arts.load(true) }) }
                }
                val a = arts.data.orEmpty()
                if (a.isNotEmpty()) {
                    item { SectionTitle(tr("产物 Artifacts")) }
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

private val TS = Regex("""^\d{4}-\d\d-\d\dT\d\d:\d\d:\d\d(?:\.\d+)?Z ?""")
private val ANSI = Regex("""\u001B\[[0-9;]*[A-Za-z]""")

/** kind：0 普通 1 错误 2 警告 3 分组标题 4 命令 5 通知；group 为所属分组编号（-1 不在分组内），header 表示分组标题行 */
private data class LogLine(val ts: String, val text: String, val kind: Int, val group: Int = -1, val header: Boolean = false)
private data class JobLogContent(val lines: List<LogLine>, val raw: String?)

private fun parseJobLog(raw: String): JobLogContent {
    val truncated = raw.length > 3_000_000
    val text = if (truncated) raw.takeLast(3_000_000).substringAfter('\n', "") else raw
    val out = ArrayList<LogLine>()
    var group = -1
    var groups = 0
    for (rawLine in text.lineSequence()) {
        val line = ANSI.replace(rawLine.trimEnd('\r'), "")
        val ts = TS.find(line)?.value ?: ""
        val body = line.substring(ts.length)
        when {
            body.startsWith("##[endgroup]") -> group = -1
            body.startsWith("##[group]") -> {
                group = groups++
                out += LogLine(ts, body.removePrefix("##[group]"), 3, group, header = true)
            }
            body.startsWith("##[error]") -> out += LogLine(ts, body.removePrefix("##[error]"), 1, group)
            body.startsWith("##[warning]") -> out += LogLine(ts, body.removePrefix("##[warning]"), 2, group)
            body.startsWith("##[notice]") -> out += LogLine(ts, body.removePrefix("##[notice]"), 5, group)
            body.startsWith("[command]") -> out += LogLine(ts, "$ " + body.removePrefix("[command]"), 4, group)
            else -> out += LogLine(ts, body, 0, group)
        }
    }
    return JobLogContent(out, raw.takeUnless { truncated })
}

@Composable
private fun JobProgressView(
    owner: String, name: String, job: Job, selected: Int, retry: Int, syncFailed: Boolean,
    error: String?, errorCode: Int?, onRetry: () -> Unit, onSelect: (Int) -> Unit, openArchive: (() -> Unit)?,
) {
    val colors = Gh.c
    val live = actionActive(job.status)
    val scroll = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val activeRow = remember { BringIntoViewRequester() }
    val current = job.steps.firstOrNull { it.status == "in_progress" }
    val step = job.liveStep(selected)
    val showOutput = (live || openArchive != null) && (selected > 0 || step != null || job.status == "in_progress")
    val output = if (showOutput) rememberStepOutput(owner, name, job, step, selected, retry) else null
    ScrollbarLazyColumn(Modifier.fillMaxSize(), state = scroll) {
        item(key = "summary") {
            Card(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        ActionStatus(job.status, job.conclusion)
                        if (current != null && job.steps.size > 7) {
                            SectionActionChip(trf("定位 #{0}", current.number)) {
                                scope.launch {
                                    if (scroll.layoutInfo.visibleItemsInfo.none { it.key == "steps" }) {
                                        scroll.scrollToItem(scroll.layoutInfo.totalItemsCount - 1)
                                    }
                                    activeRow.bringIntoView()
                                }
                            }
                        }
                        Spacer(Modifier.weight(1f))
                        ActionDuration(job.startedAt, job.completedAt, job.status == "in_progress")
                        if (openArchive != null) SectionActionChip(tr("作业日志"), onClick = openArchive)
                    }
                    val runner = job.labels.joinToString(" / ").ifBlank { job.runnerName.orEmpty() }
                    if (runner.isNotBlank()) IconText(R.drawable.oc_gear, runner, maxLines = 2)
                    if (selected > 0 && current != null && selected != current.number) {
                        IconText(R.drawable.oc_pulse, trf("正在运行：{0}", "#${current.number}  ${current.name}"), colors.attention, maxLines = 2)
                    }
                    StepProgress(job)
                    if (syncFailed) Text(tr("进度更新失败，当前显示上次获取的状态。"), color = colors.attention, fontSize = 13.sp)
                    if (!live && openArchive == null) {
                        val message = when {
                            error == null -> tr("正在获取作业日志…")
                            errorCode == 403 -> tr("GitHub 拒绝了日志请求，请检查 Actions 读取权限和请求额度。")
                            errorCode == 404 -> tr("日志尚未生成、已过期或不可访问。")
                            else -> error
                        }
                        Text(message, color = if (error == null) colors.fgMuted else colors.attention, fontSize = 13.sp)
                        if (error != null) SectionActionChip(tr("重试"), onClick = onRetry)
                    }
                }
            }
        }
        if (output != null) item(key = "output") {
            LiveOutput(step, selected, output, follow = if (live && selected > 0) ({ onSelect(0) }) else null)
        }
        item(key = "steps") {
            Card(Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp)) {
                Column {
                    JobSteps(job, selected, activeRow = activeRow) { number ->
                        onSelect(number)
                        if (scroll.layoutInfo.visibleItemsInfo.none { it.key == "output" && it.offset >= 0 }) {
                            scope.launch { scroll.animateScrollToItem(1) }
                        }
                    }
                }
            }
        }
    }
}

private data class StepOutput(val lines: List<String> = emptyList(), val previous: String? = null, val error: String? = null)

@Composable
private fun rememberStepOutput(owner: String, name: String, job: Job, step: Step?, selected: Int, retry: Int): StepOutput {
    val number = step?.number?.takeIf { it > 0 }
    val previous = if (selected == 0 && step?.status == "in_progress") {
        job.steps.lastOrNull { it.status == "completed" && it.hasLogSource() }
    } else null
    val visible = actionsVisible()
    val executable = step?.hasLogSource() ?: (selected == 0 && job.steps.isEmpty() && job.status == "in_progress")
    var output by remember(job.id, selected, number, executable) { mutableStateOf(StepOutput()) }
    LaunchedEffect(job.id, number, step?.status, selected, visible, retry, executable) {
        if (!visible || !executable) return@LaunchedEffect
        output = output.copy(error = null)
        suspend fun read(stepNumber: Int?): List<String>? {
            val tail = try {
                GitHub.actionLogTail(owner, name, job.id, stepNumber)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: ApiException) {
                val error = when (failure.code) {
                    401, 403, 429 -> tr("GitHub 拒绝了日志请求，请检查 Actions 读取权限和请求额度。")
                    410 -> tr("日志尚未生成、已过期或不可访问。")
                    else -> null
                }
                if (error != null) output = output.copy(error = error)
                null
            } catch (_: java.io.IOException) {
                null
            }
            return tail?.lineSequence()?.map { line -> ANSI.replace(TS.replaceFirst(line, ""), "") }
                ?.filter { it.isNotBlank() }?.toList()?.takeIf { it.isNotEmpty() }
        }
        var attempts = 0
        while (true) {
            attempts++
            val tail = read(number)
            if (tail != null) {
                output = StepOutput(tail)
                if (step?.status == "completed") break
            } else if (output.error == null && output.lines.isEmpty() && previous != null && attempts == 1) {
                read(previous.number)?.let { text -> output = StepOutput(text, previous.name) }
            }
            if (output.error != null) break
            if (step?.status == "completed" && attempts >= 3) {
                output = output.copy(error = tr("暂时无法读取步骤日志，请稍后刷新重试。"))
                break
            }
            delay(if (tail == null && attempts > 1) 9_000L else 3_000L)
        }
    }
    return output
}

@Composable
private fun LiveOutput(step: Step?, selected: Int, output: StepOutput, follow: (() -> Unit)?) {
    val palette = terminalPalette(Gh.c.dark)
    var expanded by rememberSaveable(selected, step?.number, output.previous) { mutableStateOf(false) }
    Card(Modifier.padding(horizontal = 16.dp)) {
        Column {
            if (step != null || selected > 0) StepHeader(step, selected, follow)
            if (step?.hasLogSource() == false || step == null && selected > 0) return@Column
            Row(Modifier.fillMaxWidth().background(palette.bar).padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Oc(R.drawable.oc_log, palette.muted, 16.dp)
                val label = when {
                    output.previous != null -> trf("最近完成 / {0}", output.previous)
                    step == null -> tr("作业日志")
                    selected == 0 && step.status == "in_progress" -> tr("当前步骤输出")
                    else -> tr("步骤输出")
                }
                Text(label, color = palette.fg, fontSize = 13.sp, fontWeight = FontWeight.Medium,
                    maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            }
            val lines = output.lines
            if (lines.isNotEmpty()) {
                val text = remember(lines, expanded) { (if (expanded) lines else lines.takeLast(10)).joinToString("\n") }
                SelectionContainer {
                    Text(text, Modifier.fillMaxWidth().background(palette.bg).padding(12.dp), style = CodeStyle, color = palette.fg)
                }
                if (lines.size > 10) Box(Modifier.fillMaxWidth().background(palette.bg).padding(start = 12.dp, bottom = 10.dp)) {
                    SectionActionChip(if (expanded) tr("收起") else trf("展开最近 {0} 行", lines.size)) { expanded = !expanded }
                }
            }
            if (lines.isEmpty() || output.error != null) {
                val hint = output.error ?: tr("等待 GitHub 提供输出，可点选下方已完成的步骤查看日志。")
                Text(hint, Modifier.fillMaxWidth().background(palette.bg).padding(12.dp), color = palette.muted, fontSize = 13.sp, lineHeight = 19.sp)
            }
        }
    }
}

/** 终端配色跟随应用主题（即系统的明暗设置）：暗色是深色终端，亮色是浅色终端 */
private class TerminalPalette(
    val bg: Color, val bar: Color, val fg: Color, val muted: Color, val prompt: Color,
    val group: Color, val error: Color, val warning: Color, val notice: Color,
)

private fun terminalPalette(dark: Boolean) = if (dark) TerminalPalette(
    bg = Color(0xFF0D1117), bar = Color(0xFF161B22), fg = Color(0xFFE6EDF3), muted = Color(0xFF8B949E),
    prompt = Color(0xFF7EE787), group = Color(0xFF79C0FF), error = Color(0xFFFF7B72), warning = Color(0xFFE3B341), notice = Color(0xFF58A6FF),
) else TerminalPalette(
    bg = Color(0xFFF6F8FA), bar = Color(0xFFEAEEF2), fg = Color(0xFF1F2328), muted = Color(0xFF656D76),
    prompt = Color(0xFF1A7F37), group = Color(0xFF0969DA), error = Color(0xFFCF222E), warning = Color(0xFF9A6700), notice = Color(0xFF0969DA),
)

@Composable
fun JobLogScreen(owner: String, name: String, jobId: Long, title: String, runId: Long = 0, stepNumber: Int = 0, focusFailure: Boolean = false) {
    val g = Gh.c
    val t = terminalPalette(g.dark)
    val ctx = rememberCtx()
    val nav = LocalNav.current
    val scope = rememberCoroutineScope()

    val job = retain("job:$jobId") { entry ->
        val slot = BrowseCache.slot<Job>(repoGroup(owner, name, RepoWrite.ACTIONS), "job:$jobId")
        Loader(entry.scope) { GitHub.job(owner, name, jobId, true) }.cached(slot, verifyCached = true).also { loader ->
            entry.jobPreview?.takeIf { entry.generation == Session.generation && it.id == jobId }?.let {
                loader.accept(it, persist = false)
            }
            loader.load()
        }
    }
    val log = retain("log:$jobId") { entry ->
        Loader(entry.scope) { parseJobLog(GitHub.jobLog(owner, name, jobId)) }
    }

    val j = job.data
    val jobTitle = j?.name?.takeIf { it.isNotBlank() } ?: title
    val isRunning = actionActive(j?.status)
    var selected by rememberSaveable(jobId) { mutableIntStateOf(stepNumber) }
    var stepsMode by rememberSaveable(jobId) { mutableStateOf(stepNumber > 0 && !focusFailure) }
    val showingArchive = !isRunning && !stepsMode && log.data != null
    val effectiveRunId = if (runId > 0) runId else (j?.runId ?: 0)
    val targetUrl = j?.htmlUrl?.takeIf { it.isNotBlank() }
        ?: (if (effectiveRunId > 0) "https://github.com/$owner/$name/actions/runs/$effectiveRunId/job/$jobId" else "https://github.com/$owner/$name/actions")

    TrackActions(job, if (isRunning) job.actionInterval() else null) { job.pollActions() }
    val visible = actionsVisible()
    var sawLiveJob by rememberSaveable(jobId) { mutableStateOf(false) }
    var archiving by remember(jobId) { mutableStateOf(false) }
    var retry by remember(jobId) { mutableIntStateOf(0) }
    LaunchedEffect(visible, j?.status, retry, stepsMode) {
        if (!visible || j == null) return@LaunchedEffect
        if (isRunning) {
            sawLiveJob = true
            return@LaunchedEffect
        }
        if (stepsMode || log.data != null) return@LaunchedEffect
        val recent = sawLiveJob || parseInstant(j.completedAt)?.isAfter(Instant.now().minusSeconds(120)) == true
        archiving = true
        try {
            for (pause in listOf(0L, 2_000L, 4_000L, 8_000L)) {
                delay(pause)
                if (!log.loading && log.data == null) log.load(true)
                snapshotFlow { !log.loading }.first { it }
                if (log.data != null || !recent || log.httpErrorCode !in setOf(202, 204, 404, 409, 502, 503, 504)) break
            }
        } finally {
            archiving = false
        }
    }

    var showTs by rememberSaveable { mutableStateOf(false) }
    var onlyErrors by rememberSaveable { mutableStateOf(false) }
    val state = rememberLazyListState()
    // 分组默认折叠：点击分组标题展开或收起；只看错误时平铺显示所有错误和警告
    var expanded by remember(jobId) { mutableStateOf(emptySet<Int>()) }
    val lines = log.data?.lines.orEmpty()
    val groupIds = remember(lines) { lines.filter { it.header }.map { it.group }.toSet() }
    val errors = remember(lines) { lines.indices.filter { lines[it].kind == 1 } }
    val shown = remember(lines, onlyErrors, expanded) {
        lines.indices.filter { index ->
            val line = lines[index]
            if (onlyErrors) line.kind == 1 || line.kind == 2 else line.group < 0 || line.header || line.group in expanded
        }
    }
    var searching by rememberSaveable { mutableStateOf(false) }
    var keyword by rememberSaveable { mutableStateOf("") }
    var jump by remember { mutableStateOf<Int?>(null) }
    var selectedLine by rememberSaveable { mutableIntStateOf(-1) }
    var initialJumpDone by rememberSaveable { mutableStateOf(false) }
    val matches = remember(lines, keyword) {
        val needle = keyword.trim()
        if (needle.isEmpty()) emptyList() else lines.indices.filter { lines[it].text.contains(needle, ignoreCase = true) }
    }
    fun goTo(index: Int) {
        val line = lines.getOrNull(index) ?: return
        if (onlyErrors && line.kind != 1 && line.kind != 2) onlyErrors = false
        if (line.group >= 0) expanded = expanded + line.group
        selectedLine = index
        jump = index
    }
    fun navigate(targets: List<Int>, forward: Boolean) {
        val selectedVisible = state.layoutInfo.visibleItemsInfo.any { it.key == selectedLine }
        val visible = shown.getOrNull(state.firstVisibleItemIndex) ?: 0
        val start = jump ?: if (selectedVisible) selectedLine else visible - if (forward) 1 else 0
        nextLogTarget(targets, start, forward)?.let(::goTo)
    }
    LaunchedEffect(jump, shown, showingArchive) {
        if (!showingArchive) return@LaunchedEffect
        val target = jump ?: return@LaunchedEffect
        val index = shown.binarySearch(target)
        if (index >= 0) {
            state.scrollToItem(index)
            jump = null
        }
    }
    LaunchedEffect(lines, j, selected, showingArchive) {
        if (!showingArchive || initialJumpDone || lines.isEmpty() || j == null) return@LaunchedEffect
        val step = j.steps.firstOrNull { it.number == selected }
        val seekFailure = focusFailure && selected == stepNumber
        val target = step?.takeIf { it.hasLogSource() || seekFailure }?.let { logStepTarget(lines.map(LogLine::ts), it, errors, seekFailure) }
            ?: errors.firstOrNull().takeIf { seekFailure }
        target?.let(::goTo)
        initialJumpDone = true
    }
    // 已经滚到最下面时不显示「跳到最下面」，只有向上翻过之后才需要它
    val atBottom by remember(state) {
        androidx.compose.runtime.derivedStateOf {
            val info = state.layoutInfo
            val last = info.visibleItemsInfo.lastOrNull()
            last == null || (last.index >= info.totalItemsCount - 1 && last.offset + last.size <= info.viewportEndOffset)
        }
    }

    Page(
        jobTitle,
        subtitle = if (showingArchive) tr("作业日志") else tr("作业进度"),
        actions = {
            if (!showingArchive) OcButton(R.drawable.oc_sync, {
                job.pollActions()
                retry++
            }, description = tr("刷新"))
            if (showingArchive && lines.isNotEmpty()) {
                OcButton(
                    R.drawable.oc_wrap_text,
                    { Session.toggleWrap() },
                    tint = if (Session.codeWrap) g.accent else g.fgMuted,
                    description = if (Session.codeWrap) tr("自动换行（已开启）") else tr("自动换行（已关闭）"),
                )
                OcButton(if (onlyErrors) R.drawable.oc_filter_remove else R.drawable.oc_filter, { onlyErrors = !onlyErrors }, if (onlyErrors) g.danger else g.fg)
                OcButton(R.drawable.oc_search, { searching = !searching; if (!searching) keyword = "" }, if (searching) g.accent else g.fg, description = tr("搜索日志"))
            }
            MoreMenu(buildList {
                if (showingArchive && lines.isNotEmpty()) {
                    add(MenuAction(if (showTs) tr("隐藏时间戳") else tr("显示时间戳")) { showTs = !showTs })
                    add(MenuAction(
                        if (Session.codeWrap) tr("自动换行（已开启）") else tr("自动换行（已关闭）"),
                        icon = R.drawable.oc_wrap_text,
                    ) { Session.toggleWrap() })
                    add(MenuAction(tr("复制全部日志"), icon = R.drawable.oc_copy) { ctx.copy(lines.joinToString("\n") { it.text }) })
                    add(MenuAction(tr("导出作业日志"), icon = R.drawable.oc_download) {
                        val raw = log.data?.raw
                        ctx.shareLog(scope, "actions-$jobId") { raw ?: GitHub.jobLog(owner, name, jobId) }
                    })
                    if (groupIds.isNotEmpty()) {
                        val allOpen = expanded.size >= groupIds.size
                        add(MenuAction(if (allOpen) tr("折叠全部分组") else tr("展开全部分组"), icon = R.drawable.oc_chevron_down) {
                            expanded = if (allOpen) emptySet() else groupIds
                        })
                    }
                }
                if (effectiveRunId > 0) add(MenuAction(tr("运行详情"), icon = R.drawable.oc_log) {
                    val run = Screen.RunDetail(owner, name, effectiveRunId)
                    if (nav.stack.getOrNull(nav.stack.lastIndex - 1)?.screen == run) nav.pop() else nav.push(run)
                })
                add(MenuAction(tr("复制作业链接"), icon = R.drawable.oc_copy) { ctx.copy(targetUrl) })
                add(MenuAction(tr("分享"), icon = R.drawable.oc_share_android) { ctx.share(targetUrl) })
            })
        },
        floating = {
            if (showingArchive && lines.isNotEmpty() && !atBottom) {
                FloatingActionButton({ scope.launch { state.scrollToItem((shown.size - 1).coerceAtLeast(0)) } }, containerColor = g.btnBg, contentColor = g.fg) {
                    Oc(R.drawable.oc_chevron_down, g.fg, 20.dp)
                }
            }
        },
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize().background(if (showingArchive) t.bg else g.canvas)) {
            when {
                j == null && job.error != null -> ErrorState(job.error.orEmpty(), Modifier.fillMaxSize()) { job.load(true) }
                j == null -> Loading(Modifier.fillMaxSize())
                !showingArchive -> {
                    JobProgressView(owner, name, j, selected, retry, job.silentErrorCode != null,
                        if (archiving) null else log.error, if (archiving) null else log.httpErrorCode,
                        onRetry = { retry++ },
                        onSelect = { number ->
                            selected = number
                            stepsMode = number > 0
                            initialJumpDone = false
                            selectedLine = -1
                        },
                        openArchive = if (!isRunning && stepsMode) ({ stepsMode = false }) else null,
                    )
                }
                else -> {
                    Row(Modifier.fillMaxWidth().background(t.bar).padding(horizontal = 12.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        ActionStatus(j.status, j.conclusion)
                        Text(jobTitle, color = t.muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                        ActionDuration(j.startedAt, j.completedAt, false)
                        if (j.steps.isNotEmpty()) SectionActionChip(tr("查看步骤")) { stepsMode = true }
                    }
                    if (log.data?.raw == null && lines.isNotEmpty()) {
                        Text(tr("仅显示日志末尾，完整内容可从菜单导出"), Modifier.padding(horizontal = 12.dp, vertical = 4.dp), color = g.fgMuted, fontSize = 12.sp)
                    }
                    if (searching) {
                        CompactSearchField(keyword, { keyword = it }, tr("搜索日志"), Modifier.padding(horizontal = 12.dp), onSearch = { navigate(matches, true) })
                    }
                    val targets = if (searching) matches else errors
                    if (targets.isNotEmpty()) {
                        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                            val position = targets.binarySearch(selectedLine)
                            Text(if (position >= 0) "${position + 1}/${targets.size}" else trf("{0} 处", targets.size), Modifier.weight(1f), fontSize = 12.sp, color = g.fgMuted)
                            OcButton(R.drawable.oc_arrow_up, { navigate(targets, false) }, description = if (searching) tr("上一处匹配") else tr("上一处错误"))
                            OcButton(R.drawable.oc_arrow_down, { navigate(targets, true) }, description = if (searching) tr("下一处匹配") else tr("下一处错误"))
                        }
                    } else if (searching && keyword.isNotBlank()) {
                        Text(tr("没有匹配的日志"), Modifier.padding(horizontal = 12.dp, vertical = 4.dp), color = g.fgMuted, fontSize = 12.sp)
                    }
                    val hs = rememberScrollState()
                    val logFling = com.mobilegh.ui.components.rememberDampedFlingBehavior()
                    Box(Modifier.fillMaxSize().lazyScrollbar(state).then(if (Session.codeWrap) Modifier else Modifier.horizontalScroll(hs, flingBehavior = logFling))) {
                        SelectionContainer {
                            RegisterScrollTop(state)
                            LazyColumn(if (Session.codeWrap) Modifier.fillMaxSize() else Modifier.width(2400.dp).fillMaxSize(), state = state, flingBehavior = logFling) {
                                if (shown.isEmpty()) item { Text(if (onlyErrors) tr("没有错误或警告") else tr("日志为空"), Modifier.padding(16.dp), color = g.fgMuted) }
                                itemsIndexed(shown, key = { _, index -> index }) { _, index ->
                                    val l = lines[index]
                                    val color = when (l.kind) {
                                        1 -> t.error
                                        2 -> t.warning
                                        3 -> t.group
                                        4 -> t.prompt
                                        5 -> t.notice
                                        else -> t.fg
                                    }
                                    val open = l.group in expanded
                                    // 分组标题可点按展开 / 收起；只看错误时标题不可点
                                    val foldable = l.header && !onlyErrors
                                    Text(
                                        buildAnnotatedString {
                                            if (showTs && l.ts.isNotEmpty()) withStyle(SpanStyle(color = t.muted)) { append(l.ts.substring(11, 19) + "  ") }
                                            val label = if (l.header) (if (open) "▾ " else "▸ ") + l.text else l.text
                                            withStyle(SpanStyle(color = color, fontWeight = if (l.kind == 3) FontWeight.SemiBold else null)) { append(label) }
                                        },
                                        Modifier.fillMaxWidth()
                                            .background(if (index == selectedLine) g.accent.copy(alpha = 0.2f) else if (l.kind == 1) t.error.copy(alpha = 0.12f) else if (l.kind == 2) t.warning.copy(alpha = 0.12f) else Color.Transparent)
                                            .then(if (foldable) Modifier.clickable { expanded = if (open) expanded - l.group else expanded + l.group } else Modifier)
                                            .padding(horizontal = 10.dp, vertical = 1.dp),
                                        style = CodeStyle, softWrap = Session.codeWrap,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
