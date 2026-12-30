package com.mobilegh.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mobilegh.R
import com.mobilegh.data.ActionLine
import com.mobilegh.data.BrowseCache
import com.mobilegh.data.GitHub
import com.mobilegh.data.Job
import com.mobilegh.data.LogKind
import com.mobilegh.data.LogPosition
import com.mobilegh.data.RepoWrite
import com.mobilegh.data.Session
import com.mobilegh.data.GitHubSession
import com.mobilegh.data.Step
import com.mobilegh.data.actionActive
import com.mobilegh.data.failedStep
import com.mobilegh.data.hasLogSource
import com.mobilegh.data.liveJobUrl
import com.mobilegh.data.mergeJobLog
import com.mobilegh.data.nextLogTarget
import com.mobilegh.data.repoGroup
import com.mobilegh.data.targets
import com.mobilegh.i18n.tr
import com.mobilegh.i18n.trf
import com.mobilegh.nav.Loader
import com.mobilegh.nav.LocalEntry
import com.mobilegh.nav.LocalNav
import com.mobilegh.nav.Screen
import com.mobilegh.nav.act
import com.mobilegh.nav.retain
import com.mobilegh.ui.components.CompactSearchField
import com.mobilegh.ui.components.ErrorState
import com.mobilegh.ui.components.GhDialog
import com.mobilegh.ui.components.GitHubWebLogin
import com.mobilegh.ui.components.InlineError
import com.mobilegh.ui.components.Loading
import com.mobilegh.ui.components.MenuAction
import com.mobilegh.ui.components.MoreMenu
import com.mobilegh.ui.components.OcButton
import com.mobilegh.ui.components.Page
import com.mobilegh.ui.components.SectionActionChip
import com.mobilegh.ui.components.copy
import com.mobilegh.ui.components.lazyScrollbar
import com.mobilegh.ui.components.openBrowser
import com.mobilegh.ui.components.rememberCtx
import com.mobilegh.ui.components.rememberDampedFlingBehavior
import com.mobilegh.ui.components.share
import com.mobilegh.ui.components.shareLog
import com.mobilegh.ui.components.toast
import com.mobilegh.ui.theme.Gh
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun JobLogScreen(
    owner: String, name: String, jobId: Long, title: String, runId: Long = 0,
    stepNumber: Int = 0, focusFailure: Boolean = false,
) {
    val loader = retain("job:$jobId") { entry ->
        val slot = BrowseCache.slot<Job>(repoGroup(owner, name, RepoWrite.ACTIONS), "job:$jobId")
        Loader(entry.scope) { GitHub.job(owner, name, jobId, true) }.cached(slot, verifyCached = true).also { job ->
            entry.jobPreview?.takeIf { entry.generation == Session.generation && it.id == jobId }?.let {
                job.accept(it, persist = false)
            }
            job.load()
        }
    }
    val job = loader.data
    val entry = LocalEntry.current
    if (entry.generation != Session.generation || entry.login != Session.login) return
    val dark = Gh.c.dark
    val t = remember(dark) { TerminalPalette(dark) }
    TrackActions(loader, if (actionActive(job?.status)) loader.actionInterval() else null) { loader.pollActions() }
    if (job == null) {
        Page(title, subtitle = tr("作业日志")) { pad ->
            val modifier = Modifier.padding(pad).fillMaxSize().background(t.bg)
            val error = loader.error
            if (error == null) Loading(modifier) else ErrorState(error, modifier) { loader.load(true) }
        }
        return
    }
    key(jobId) {
        Terminal(owner, name, job, title, runId.takeIf { it > 0 } ?: job.runId, stepNumber, focusFailure, t, loader)
    }
}

private enum class OutputAction { Copy, Export }

private class TerminalView(requested: Int, focus: Boolean) {
    var expanded by mutableStateOf(emptySet<Int>())
    var groups by mutableStateOf(emptySet<LogPosition>())
    var expandAll by mutableStateOf(false)
    var selected by mutableStateOf<ActionLine?>(null)
    var jump by mutableStateOf<LogPosition?>(null)
    var following by mutableStateOf(requested == 0 && !focus)
    var onlyIssues by mutableStateOf(false)
    var showTime by mutableStateOf(false)
    var searching by mutableStateOf(false)
    var query by mutableStateOf("")
    var initialStep = true
    var initialFailure = focus

    fun reveal(line: ActionLine) {
        following = false
        if (!line.issue) onlyIssues = false
        expanded += line.position.step
        groups += line.parents
        selected = line
        jump = line.position
    }

    fun toggleStep(number: Int) {
        following = false
        expandAll = false
        jump = null
        expanded = if (number in expanded) expanded - number else expanded + number
    }
}

@Composable
private fun Terminal(
    owner: String, name: String, job: Job, title: String, runId: Long, stepNumber: Int,
    focusFailure: Boolean, t: TerminalPalette, loader: Loader<Job>,
) {
    val entry = LocalEntry.current
    val nav = LocalNav.current
    val ctx = rememberCtx()
    val scope = rememberCoroutineScope()
    val colors = Gh.c
    val id = job.id
    val running = actionActive(job.status)
    val active = job.steps.firstOrNull { it.status == "in_progress" && it.number > 0 }?.number
    val failed = job.failedStep()?.number
    val canRun = rememberRepoInfo(owner, name).data?.let { it.permissions?.push == true && !it.archived } == true
    val targetUrl = job.htmlUrl?.takeIf { it.isNotBlank() } ?: if (runId > 0) {
        "https://github.com/$owner/$name/actions/runs/$runId/job/$id"
    } else "https://github.com/$owner/$name/runs/$id"
    val siblings = retain("siblings:$runId:${job.runAttempt}") {
        Loader(it.scope) {
            if (job.runAttempt > 0) GitHub.runAttemptJobs(owner, name, runId, job.runAttempt, true)
            else GitHub.jobs(owner, name, runId, true)
        }
    }
    val annotations = retain("annotations:$id") {
        Loader(it.scope) { GitHub.checkRunAnnotations(owner, name, id, true) }
    }
    var retry by remember { mutableIntStateOf(0) }
    TrackActions(Triple(siblings, job.status, retry), if (running) 15_000L else null) {
        if (runId > 0) siblings.pollActions()
        annotations.load(true)
    }
    val view = retain("terminal:$id") { TerminalView(stepNumber, focusFailure) }
    val state = rememberLazyListState()
    val dragged by state.interactionSource.collectIsDraggedAsState()
    LaunchedEffect(dragged) {
        if (dragged) {
            view.following = false
            view.jump = null
        }
    }
    var output by remember { mutableStateOf<OutputAction?>(null) }
    val needle = view.query.trim()
    val needAll = needle.isNotEmpty() || view.onlyIssues || output != null
    val logs = rememberTerminalLogs(owner, name, job, view.expanded, needAll, retry)
    val webUrl = liveJobUrl(owner, name, job.runId.takeIf { it > 0 } ?: runId, id, job.htmlUrl)
    val login = entry.login
    val webSession = login != null && logs.unpublished != null && GitHubSession.available
    val stream = running && active != null && active == logs.unpublished && active !in logs.errors &&
        entry.generation == Session.generation && login == Session.login && !Session.authExpired && webUrl != null
    val preview = logs.live?.takeIf { logs.archive == null && it.step !in logs.outputs }
    val outputs = logs.visibleOutputs()
    val lines = remember(logs.archive, outputs, job.steps) {
        mergeJobLog(job.steps, logs.archive, outputs)
    }
    val sections = remember(lines) { lines.groupBy { it.position.step } }
    val steps = remember(job.steps) { job.steps.filter { it.number > 0 }.associateBy(Step::number) }
    val groupIds = remember(lines) {
        lines.mapNotNullTo(LinkedHashSet()) { if (it.kind == LogKind.Group) it.position else null }
    }
    val pending = logs.archive == null && job.steps.any {
        it.hasLogSource() && it.status == "completed" && it.number !in logs.errors && logs.finished[it.number] != true
    }
    val targets = remember(lines, view.searching, needle) { lines.targets(if (view.searching) needle else null) }
    val selected = view.selected?.position
    val current = remember(selected, targets, lines) {
        if (selected == null) -1 else targets.indexOfFirst { lines[it].position == selected }
    }
    fun navigate(forward: Boolean) {
        val anchor = when {
            current >= 0 -> targets[current]
            selected != null -> lines.indexOfFirst { it.position == selected }
            forward -> -1
            else -> lines.size
        }
        nextLogTarget(targets, anchor, forward)?.let { view.reveal(lines[it]) }
    }
    fun refresh() {
        loader.pollActions()
        retry++
    }
    fun signInForLogs() = GitHubWebLogin.verify()
    fun openJobPage() {
        if (webUrl != null) GitHubWebLogin.request(tr("实时终端"), webUrl)
        else ctx.openBrowser(targetUrl)
    }
    LaunchedEffect(output, pending, logs.archive, logs.archiveError, logs.errors.toMap()) {
        val action = output ?: return@LaunchedEffect
        if (pending || (!running && logs.archive == null && logs.archiveError == null)) return@LaunchedEffect
        val complete = logs.archive ?: lines
        if ((logs.archive == null && logs.errors.isNotEmpty()) || complete.isEmpty()) {
            ctx.toast(logs.errors.values.firstOrNull() ?: tr("日志为空"))
        } else if (action == OutputAction.Copy) {
            val text = withContext(Dispatchers.Default) { complete.joinToString("\n") { it.text } }
            runCatching { ctx.copy(text) }.onFailure { ctx.toast(tr("日志太长，无法复制。请导出为文件。")) }
        } else {
            ctx.shareLog(scope, "actions-$id") {
                if (logs.archive != null) logs.rawArchive ?: GitHub.jobLog(owner, name, id)
                else lines.joinToString("\n") { it.text }
            }
        }
        output = null
    }
    LaunchedEffect(active, failed, steps, view.expandAll, groupIds) {
        if (view.expandAll) {
            view.expanded = steps.keys
            view.groups = groupIds
        }
        if (view.initialStep && steps.isNotEmpty()) {
            val chosen = stepNumber.takeIf { it > 0 } ?: failed ?: active
            if (chosen != null && chosen in steps) {
                view.expanded += chosen
                if (chosen == active && !focusFailure) view.following = true
                else if (stepNumber > 0 || failed != null) view.jump = LogPosition(chosen, 0)
            }
            if (stepNumber == 0 || stepNumber in steps) view.initialStep = false
        }
    }
    LaunchedEffect(active) { if (active != null) view.expanded += active }
    LaunchedEffect(failed) { if (failed != null) view.expanded += failed }
    val targetStep = stepNumber.takeIf { it > 0 } ?: failed
    val waitingForTarget = targetStep != null && steps[targetStep]?.hasLogSource() == true &&
        logs.finished[targetStep] != true && targetStep !in logs.errors
    LaunchedEffect(lines, targetStep, waitingForTarget) {
        if (view.initialFailure && !waitingForTarget) {
            val first = lines.firstOrNull { it.kind == LogKind.Error && (targetStep == null || it.position.step == targetStep) }
            if (first != null) {
                view.reveal(first)
                view.initialFailure = false
            }
        }
        // A search jump may have opened an archive estimate. Track the selected
        // record across a correction to its step, line number or enclosing groups.
        val previous = view.selected ?: return@LaunchedEffect
        val position = previous.position
        if (sections[position.step]?.getOrNull(position.line - 1) == previous) return@LaunchedEffect
        val corrected = lines.firstOrNull {
            it.timestamp == previous.timestamp && it.kind == previous.kind && it.text == previous.text &&
                (it.position.step == position.step || it.timestamp.isNotEmpty())
        }
        if (corrected == null) view.selected = null else view.reveal(corrected)
    }
    // A zero line is a section header. Stable step/line keys preserve the scroll anchor
    // when earlier steps arrive or a live step is replaced by the archive.
    val rows = remember(sections, steps, view.expanded, view.groups, view.onlyIssues) {
        buildList {
            fun appendLines(number: Int) {
                if (!view.onlyIssues && number != 0 && number !in view.expanded) return
                for (line in sections[number].orEmpty()) {
                    if (line.visible(view.expanded, view.groups, view.onlyIssues)) add(line.position)
                }
            }
            appendLines(0)
            for (step in steps.values) {
                if (view.onlyIssues && sections[step.number].orEmpty().none { it.issue }) continue
                add(LogPosition(step.number, 0))
                appendLines(step.number)
            }
        }
    }
    LaunchedEffect(view.jump, rows, waitingForTarget) {
        val target = view.jump ?: return@LaunchedEffect
        val index = rows.indexOf(target)
        if (index >= 0) {
            state.scrollToItem(index)
            // The initial outline can be too short to scroll. Retry the requested
            // header after its exact log arrives, unless the user moved elsewhere.
            if (view.jump == target && (target.line != 0 || !waitingForTarget)) view.jump = null
        }
    }
    LaunchedEffect(active, view.following, rows, lines.lastOrNull(), preview?.numbers?.lastOrNull(), running) {
        if (!view.following || active == null || !running || dragged) return@LaunchedEffect
        val last = rows.indexOfLast { it.step == active }
        if (last < 0) return@LaunchedEffect
        val height = state.layoutInfo.viewportEndOffset
        if (state.layoutInfo.visibleItemsInfo.none { it.index == last }) {
            state.scrollToItem(last, -(height - 60).coerceAtLeast(0))
        }
        state.layoutInfo.visibleItemsInfo.firstOrNull { it.index == last }?.let { item ->
            val overflow = item.offset + item.size - state.layoutInfo.viewportEndOffset
            if (overflow > 0) state.scrollBy(overflow.toFloat())
        }
    }

    var rerun by remember { mutableStateOf(false) }
    var cancel by remember { mutableStateOf(false) }
    fun runDetails() {
        val run = Screen.RunDetail(owner, name, runId)
        if (nav.stack.getOrNull(nav.stack.lastIndex - 1)?.screen == run) nav.pop() else nav.push(run)
    }
    if (rerun) RerunJobDialog(job, { rerun = false }) { debug ->
        entry.act({ ctx.toast(it) }) {
            GitHub.rerunJob(owner, name, id, debug)
            ctx.toast(tr("已重新运行"))
            if (nav.top === entry && runId > 0) runDetails()
        }
    }
    if (cancel) GhDialog(tr("取消运行？"), { cancel = false }, confirm = tr("取消运行"), danger = true, onConfirm = {
        cancel = false
        entry.act({ ctx.toast(it) }) {
            GitHub.cancelRun(owner, name, runId)
            ctx.toast(tr("已请求取消"))
            refresh()
        }
    }) { Text(tr("本次运行会停止，已完成的步骤不会回滚。之后只能重新运行。"), color = colors.fg) }

    Page(job.name.ifBlank { title }, subtitle = if (running) tr("实时终端") else tr("作业日志"), actions = {
        if (running) OcButton(R.drawable.oc_sync, ::refresh, description = tr("刷新"))
        OcButton(if (view.onlyIssues) R.drawable.oc_filter_remove else R.drawable.oc_filter, {
            view.onlyIssues = !view.onlyIssues
            view.following = false
        }, if (view.onlyIssues) colors.danger else colors.fg, description = tr("只看错误和警告"))
        OcButton(R.drawable.oc_search, {
            view.searching = !view.searching
            view.following = false
            if (!view.searching) view.query = ""
        }, if (view.searching) colors.accent else colors.fg, description = tr("搜索日志"))
        MoreMenu(buildList {
            if (!running) add(MenuAction(tr("刷新"), icon = R.drawable.oc_sync) { refresh() })
            val all = steps.keys.all { it in view.expanded } && groupIds.all { it in view.groups }
            if (steps.isNotEmpty() || groupIds.isNotEmpty()) {
                add(MenuAction(if (all) tr("全部折叠") else tr("全部展开"), icon = R.drawable.oc_chevron_down) {
                    view.onlyIssues = false
                    view.following = false
                    view.expandAll = !all
                    view.expanded = if (all) emptySet() else steps.keys
                    view.groups = if (all) emptySet() else groupIds
                })
            }
            add(MenuAction(if (view.showTime) tr("隐藏时间戳") else tr("显示时间戳")) { view.showTime = !view.showTime })
            add(MenuAction(if (Session.codeWrap) tr("自动换行（已开启）") else tr("自动换行（已关闭）"),
                icon = R.drawable.oc_wrap_text) { Session.toggleWrap() })
            add(MenuAction(tr("复制全部日志"), icon = R.drawable.oc_copy, enabled = output == null) { output = OutputAction.Copy })
            add(MenuAction(tr("导出作业日志"), icon = R.drawable.oc_download, enabled = output == null) { output = OutputAction.Export })
            if (canRun && job.status == "completed") add(MenuAction(tr("重新运行此作业")) { rerun = true })
            if (canRun && running && runId > 0) add(MenuAction(tr("取消运行"), danger = true) { cancel = true })
            if (running && webUrl != null) add(MenuAction(tr("在 GitHub 网页上查看实时日志")) { openJobPage() })
            if (runId > 0) add(MenuAction(tr("运行详情"), icon = R.drawable.oc_log) { runDetails() })
            add(MenuAction(tr("复制作业链接"), icon = R.drawable.oc_copy) { ctx.copy(targetUrl) })
            add(MenuAction(tr("分享"), icon = R.drawable.oc_share_android) { ctx.share(targetUrl) })
        })
    }, floating = {
        if (running && !view.following && active != null) {
            FloatingActionButton({
                view.searching = false
                view.query = ""
                view.onlyIssues = false
                view.selected = null
                view.expanded += active
                view.following = true
            }, containerColor = colors.btnBg, contentColor = colors.fg) {
                Text(tr("跟随实时日志"), Modifier.padding(horizontal = 14.dp), fontSize = 13.sp)
            }
        }
    }) { pad ->
        Column(Modifier.padding(pad).fillMaxSize().background(t.bg)) {
            if (stream && login != null && webSession && actionsVisible() && GitHubWebLogin.url == null) {
                LiveJobOutput(webUrl, login, active, retry, logs)
            }
            TerminalHeader(job, siblings.data.orEmpty(), t) { other ->
                nav.replace(Screen.JobLog(owner, name, other.id, other.name, runId))
            }
            if (stream && preview != null && preview.step == active) {
                val message = when {
                    logs.connection == LiveConnection.Unavailable -> tr("实时连接已中断，保留上次输出。点刷新重连。")
                    logs.connection == LiveConnection.Connecting -> tr("正在连接 GitHub 实时日志…")
                    preview.truncated || preview.numbers.first() > 1 -> tr("实时预览仅显示最近的输出，结束后载入完整日志")
                    else -> tr("正在接收 GitHub 网页实时输出")
                }
                if (!GitHubSession.changing && (!webSession || logs.connection == LiveConnection.SignIn)) {
                    SectionActionChip(tr("验证账号"), onClick = ::signInForLogs)
                } else TerminalMessage(message, t)
            }
            TerminalAnnotations(annotations.data.orEmpty(), t) { note ->
                val range = note.startLine.takeIf { it > 0 }?.let { it..maxOf(it, note.endLine) }
                nav.push(Screen.FileView(owner, name, note.path, job.headSha, range))
            }
            val error = loader.silentErrorMessage ?: logs.archiveError
            if (error != null) InlineError(error, Modifier.padding(horizontal = 12.dp), retry = { refresh() })
            if (stepNumber > 0 && stepNumber !in steps && view.initialStep) {
                TerminalMessage(trf("GitHub 还没有提供第 {0} 步的详情", stepNumber), t)
            }
            if (view.searching) {
                CompactSearchField(view.query, { view.query = it }, tr("搜索日志"), Modifier.padding(horizontal = 10.dp),
                    onSearch = { navigate(true) })
            }
            if (output != null || (pending && needAll)) TerminalMessage(tr("正在加载步骤日志…"), t)
            if (targets.isNotEmpty()) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(if (current >= 0) "${current + 1}/${targets.size}" else trf("{0} 处", targets.size),
                        Modifier.weight(1f), fontSize = 12.sp, color = t.muted)
                    OcButton(R.drawable.oc_arrow_up, { navigate(false) }, description = if (view.searching) tr("上一处匹配") else tr("上一处错误"))
                    OcButton(R.drawable.oc_arrow_down, { navigate(true) }, description = if (view.searching) tr("下一处匹配") else tr("下一处错误"))
                }
            } else if (needle.isNotEmpty() && !pending) TerminalMessage(tr("没有匹配的日志"), t)
            if (selected != null) sections[selected.step]?.getOrNull(selected.line - 1)?.let { line ->
                Row(Modifier.fillMaxWidth().background(t.bar).padding(horizontal = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    val source = preview?.takeIf { it.step == selected.step }?.numbers?.getOrNull(selected.line - 1) ?: selected.line
                    Text("#${selected.step}:${source.takeIf { it > 0 } ?: selected.line}", Modifier.weight(1f), color = t.muted, fontSize = 12.sp)
                    SectionActionChip(tr("复制此行")) { ctx.copy(line.text) }
                    if (selected.step > 0 && source > 0) SectionActionChip(tr("复制行链接")) {
                        ctx.copy(selected.copy(line = source).permalink(targetUrl))
                    }
                    OcButton(R.drawable.oc_x, { view.selected = null })
                }
            }
            if (rows.isEmpty()) {
                val message = when {
                    view.onlyIssues && !pending -> tr("没有错误或警告")
                    running -> tr("等待 GitHub 分配运行器并列出步骤")
                    logs.archive != null -> tr("日志为空")
                    else -> tr("日志正在生成")
                }
                TerminalMessage(message, t)
            }
            LazyColumn(Modifier.weight(1f).fillMaxWidth().lazyScrollbar(state), state = state,
                flingBehavior = rememberDampedFlingBehavior()) {
                items(rows, key = { position ->
                    val original = preview?.takeIf { it.step == position.step }?.numbers?.getOrNull(position.line - 1)
                    "${position.step}:${original?.takeIf { it > 0 } ?: position.line}"
                }, contentType = { it.line == 0 }) { position ->
                    val number = position.step
                    if (position.line == 0) {
                        val step = steps.getValue(number)
                        val open = view.onlyIssues || number in view.expanded
                        TerminalStep(step, open, t) {
                            if (view.onlyIssues) {
                                view.onlyIssues = false
                                view.expanded += number
                            }
                            view.toggleStep(number)
                        }
                        if (open && sections[number].isNullOrEmpty()) {
                            val error = logs.errors[number]
                            when {
                                error != null -> InlineError(error, Modifier.padding(horizontal = 12.dp), retry = { refresh() })
                                step.conclusion == "skipped" -> TerminalMessage(tr("已跳过"), t)
                                step.status == "in_progress" -> LiveLogPending(
                                    t, if (stream && webSession) logs.connection else null,
                                    canSignIn = stream && login != null && !GitHubSession.changing && (!webSession || logs.connection == LiveConnection.SignIn),
                                    signIn = ::signInForLogs, openJob = ::openJobPage,
                                )
                                actionActive(step.status) -> TerminalMessage(tr("等待中"), t)
                                step.hasLogSource() && logs.finished[number] != true -> TerminalMessage(tr("正在加载步骤日志…"), t)
                                else -> TerminalMessage(tr("日志为空"), t)
                            }
                        }
                    } else {
                        val line = sections.getValue(number)[position.line - 1]
                        val groupOpen = position in view.groups
                        TerminalLine(line, t, groupOpen, selected == position, view.showTime, needle,
                            displayNumber = preview?.takeIf { it.step == number }
                                ?.numbers?.getOrNull(position.line - 1)?.takeIf { it > 0 } ?: line.lineInStep,
                            select = {
                                view.following = false
                                view.selected = line
                                view.jump = null
                                if (line.kind == LogKind.Group) {
                                    view.expandAll = false
                                    view.groups = if (groupOpen) view.groups - position else view.groups + position
                                }
                            },
                            copy = {
                                view.following = false
                                view.selected = line
                                ctx.copy(line.text)
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TerminalMessage(message: String, t: TerminalPalette) {
    Text(message, Modifier.padding(horizontal = 14.dp, vertical = 8.dp), color = t.muted, fontSize = 12.sp)
}

@Composable
private fun LiveLogPending(
    t: TerminalPalette, connection: LiveConnection?, canSignIn: Boolean, signIn: () -> Unit, openJob: () -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        val message = when {
            canSignIn -> tr("步骤日志尚未发布。验证当前账号后，可在这里接收实时输出。")
            connection == LiveConnection.Connecting -> tr("正在连接 GitHub 实时日志…")
            connection == LiveConnection.Waiting -> tr("正在等待这一步的第一行输出…")
            connection == LiveConnection.Unavailable -> tr("暂时无法连接实时日志。将继续检查步骤输出，也可以点刷新重连。")
            else -> tr("这一步还在运行，GitHub 可能要等它结束后才会显示日志。你可以先展开已完成的步骤查看输出。")
        }
        Text(message, color = t.muted, fontSize = 12.sp, lineHeight = 18.sp)
        if (canSignIn) SectionActionChip(tr("验证账号"), onClick = signIn)
        SectionActionChip(tr("在 GitHub 网页上查看实时日志"), onClick = openJob)
    }
}
