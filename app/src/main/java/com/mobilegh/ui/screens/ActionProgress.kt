package com.mobilegh.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import com.mobilegh.R
import com.mobilegh.data.Job
import com.mobilegh.data.Step
import com.mobilegh.data.actionActive
import com.mobilegh.i18n.tr
import com.mobilegh.i18n.trf
import com.mobilegh.nav.Loader
import com.mobilegh.nav.LocalEntry
import com.mobilegh.nav.LocalNav
import com.mobilegh.ui.components.Card
import com.mobilegh.ui.components.GhDialog
import com.mobilegh.ui.components.HDivider
import com.mobilegh.ui.components.OcButton
import com.mobilegh.ui.components.Oc
import com.mobilegh.ui.components.SectionActionChip
import com.mobilegh.ui.components.fmtDuration
import com.mobilegh.ui.theme.Gh
import kotlinx.coroutines.delay

@Composable
internal fun actionsVisible(): Boolean {
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    return lifecycle.isAtLeast(Lifecycle.State.RESUMED) && LocalNav.current.top === LocalEntry.current
}

internal fun Loader<*>.pollActions() {
    if (!loading && !silentRefreshing) load(true)
}

internal fun Loader<*>.actionInterval(): Long = when (silentErrorCode ?: httpErrorCode) {
    401, 403, 429 -> 60_000L
    null -> 3_000L
    else -> 6_000L
}

@Composable
internal fun TrackActions(key: Any, intervalMs: Long?, refresh: () -> Unit) {
    val visible = actionsVisible()
    val latest by rememberUpdatedState(refresh)
    LaunchedEffect(key, visible) {
        if (visible) latest()
    }
    LaunchedEffect(key, visible, intervalMs) {
        if (!visible || intervalMs == null) return@LaunchedEffect
        while (true) {
            delay(intervalMs)
            latest()
        }
    }
}

@Composable
internal fun ActionDuration(start: String?, end: String?, live: Boolean) {
    if (start == null || (!live && end == null)) return
    val ticking = live && end == null && actionsVisible()
    var duration by remember(start, end) { mutableStateOf(fmtDuration(start, end)) }
    LaunchedEffect(start, ticking) {
        if (ticking) while (true) {
            duration = fmtDuration(start, null)
            delay(1_000)
        }
    }
    if (duration.isNotEmpty()) Text(duration, fontSize = 12.sp, color = Gh.c.fgMuted, maxLines = 1)
}

@Composable
internal fun ActionStatus(status: String?, conclusion: String?) {
    val (icon, color) = runVisual(status, conclusion)
    Row(Modifier.background(color.copy(alpha = 0.10f), RoundedCornerShape(50)).padding(horizontal = 8.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        Oc(icon, color, 13.dp)
        Text(statusZh(status, conclusion), color = color, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

@Composable
internal fun ActionProgress(label: String, finished: Int, total: Int, color: Color) {
    if (total == 0) return
    val colors = Gh.c
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(label, color = colors.fgMuted, fontSize = 12.sp)
        Box(Modifier.weight(1f).height(5.dp).clip(RoundedCornerShape(50)).background(colors.borderMuted)) {
            if (finished > 0) Box(Modifier.fillMaxHeight().fillMaxWidth(finished.toFloat() / total).background(color))
        }
    }
}

@Composable
internal fun StepProgress(job: Job) {
    val finished = job.steps.count { it.status == "completed" }
    val color = if (actionActive(job.status)) Gh.c.accent else runVisual(job.status, job.conclusion).second
    ActionProgress(trf("步骤 {0}/{1}", finished, job.steps.size), finished, job.steps.size, color)
}

@Composable
internal fun JobSteps(
    job: Job, compact: Boolean = false, open: (Int) -> Unit,
) {
    val colors = Gh.c
    if (job.steps.isEmpty()) {
        val text = when {
            job.status == "waiting" -> tr("等待审批")
            actionActive(job.status) -> tr("等待 GitHub 分配运行器并列出步骤")
            else -> tr("GitHub 没有提供步骤详情")
        }
        Text(text, Modifier.padding(14.dp), fontSize = 13.sp, color = colors.fgMuted)
    }
    var showAll by rememberSaveable(job.id) { mutableStateOf(false) }
    val current = job.steps.indexOfFirst { it.status == "in_progress" }
    val condensed = compact && !showAll && current >= 0 && job.steps.size > 7
    val steps = if (condensed) {
        val first = (current - 2).coerceIn(0, job.steps.size - 5)
        job.steps.subList(first, first + 5)
    } else job.steps
    steps.forEachIndexed { index, step ->
        val active = step.status == "in_progress"
        val (icon, tint) = runVisual(step.status, step.conclusion)
        val background = when {
            active -> colors.attentionSubtle
            else -> colors.canvas
        }
        Row(Modifier.fillMaxWidth().background(background)
            .clickable(enabled = step.number > 0) { open(step.number) }
            .drawBehind {
                val center = 22.dp.toPx()
                val gap = 11.dp.toPx()
                if (index > 0) drawLine(colors.borderMuted, Offset(center, 0f), Offset(center, size.height / 2 - gap), 1.dp.toPx())
                if (index < steps.lastIndex) drawLine(colors.borderMuted, Offset(center, size.height / 2 + gap), Offset(center, size.height), 1.dp.toPx())
            }.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Oc(icon, if (step.status == "queued") colors.fgMuted else tint, 16.dp)
            if (step.number > 0) Text("#${step.number}", color = colors.fgMuted, fontSize = 12.sp)
            Column(Modifier.weight(1f)) {
                Text(step.name, color = colors.fg, fontSize = 13.sp, maxLines = 3, overflow = TextOverflow.Ellipsis,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal)
                if (active || step.conclusion != null && step.conclusion != "success") {
                    Text(statusZh(step.status, step.conclusion), color = tint, fontSize = 11.sp)
                }
            }
            ActionDuration(step.startedAt, step.completedAt, active)
            if (step.number > 0) Oc(R.drawable.oc_chevron_right, colors.fgMuted, 14.dp)
        }
    }
    if (condensed) {
        Box(Modifier.fillMaxWidth().padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
            SectionActionChip(trf("查看全部 {0} 个步骤", job.steps.size)) { showAll = true }
        }
    }
}

@Composable
internal fun RunJobCard(job: Job, expanded: Boolean, toggle: () -> Unit, rerun: (() -> Unit)? = null, open: (Int) -> Unit) {
    val colors = Gh.c
    val active = actionActive(job.status)
    Card(Modifier.padding(horizontal = 16.dp, vertical = 5.dp)) {
        Column {
            Row(Modifier.fillMaxWidth().clickable { open(0) }.padding(end = 12.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OcButton(if (expanded) R.drawable.oc_chevron_down else R.drawable.oc_chevron_right, toggle,
                    description = if (expanded) tr("折叠步骤") else tr("展开步骤"))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text(job.name, fontSize = 15.sp, color = colors.fg, fontWeight = FontWeight.SemiBold)
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ActionStatus(job.status, job.conclusion)
                        ActionDuration(job.startedAt, job.completedAt, job.status == "in_progress")
                    }
                }
                Column(verticalArrangement = Arrangement.spacedBy(4.dp), horizontalAlignment = Alignment.End) {
                    SectionActionChip(if (active) tr("实时终端") else tr("查看日志")) { open(0) }
                    if (rerun != null) SectionActionChip(tr("重新运行此作业"), onClick = rerun)
                }
            }
            if (active && job.steps.isNotEmpty()) {
                Column(Modifier.padding(start = 14.dp, end = 14.dp, bottom = 12.dp)) { StepProgress(job) }
            }
            if (expanded) {
                HDivider()
                JobSteps(job, compact = true, open = open)
            }
        }
    }
}

@Composable
internal fun RerunJobDialog(job: Job, dismiss: () -> Unit, submit: (Boolean) -> Unit) {
    var debug by remember(job.id) { mutableStateOf(false) }
    GhDialog(tr("重新运行此作业"), dismiss, confirm = tr("重新运行"), onConfirm = {
        dismiss()
        submit(debug)
    }) {
        Column {
            Text(trf("重新运行「{0}」及依赖它的作业？", job.name), color = Gh.c.fg)
            Row(Modifier.fillMaxWidth().clickable { debug = !debug }, verticalAlignment = Alignment.CenterVertically) {
                Checkbox(debug, { debug = it })
                Text(tr("启用调试日志"), color = Gh.c.fg)
            }
        }
    }
}
