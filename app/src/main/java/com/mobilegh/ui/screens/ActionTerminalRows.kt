package com.mobilegh.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mobilegh.R
import com.mobilegh.data.ActionLine
import com.mobilegh.data.AnsiStyle
import com.mobilegh.data.CheckAnnotation
import com.mobilegh.data.Job
import com.mobilegh.data.LogKind
import com.mobilegh.data.Session
import com.mobilegh.data.Step
import com.mobilegh.data.actionActive
import com.mobilegh.i18n.tr
import com.mobilegh.i18n.trf
import com.mobilegh.ui.components.GhDialog
import com.mobilegh.ui.components.HDivider
import com.mobilegh.ui.components.Oc
import com.mobilegh.ui.components.Pill
import com.mobilegh.ui.components.SectionActionChip
import com.mobilegh.ui.theme.CodeStyle
import com.mobilegh.ui.theme.Gh

internal class TerminalPalette(val dark: Boolean) {
    val bg = if (dark) Color(0xFF0D1117) else Color(0xFFF6F8FA)
    val bar = if (dark) Color(0xFF161B22) else Color(0xFFEAEEF2)
    val fg = if (dark) Color(0xFFE6EDF3) else Color(0xFF1F2328)
    val muted = if (dark) Color(0xFF8B949E) else Color(0xFF656D76)
    val prompt = if (dark) Color(0xFF7EE787) else Color(0xFF1A7F37)
    val accent = if (dark) Color(0xFF79C0FF) else Color(0xFF0969DA)
    val error = if (dark) Color(0xFFFF7B72) else Color(0xFFCF222E)
    val warning = if (dark) Color(0xFFE3B341) else Color(0xFF916000)
    val match = if (dark) Color(0xFF765516) else Color(0xFFFFDF83)
}

private fun AnsiStyle.span(t: TerminalPalette, base: Color): SpanStyle {
    val foreground = fg?.let { Color(it.resolve(t.dark) or 0xff000000.toInt()) } ?: base
    val background = bg?.let { Color(it.resolve(t.dark) or 0xff000000.toInt()) }
    val ink = if (reverse) background ?: t.bg else foreground
    return SpanStyle(
        color = if (dim) ink.copy(alpha = 0.65f) else ink,
        background = if (reverse) foreground else background ?: Color.Unspecified,
        fontWeight = if (bold) FontWeight.Bold else null,
        fontStyle = if (italic) FontStyle.Italic else null,
        textDecoration = when {
            strike && underline -> TextDecoration.combine(listOf(TextDecoration.Underline, TextDecoration.LineThrough))
            strike -> TextDecoration.LineThrough
            underline -> TextDecoration.Underline
            else -> null
        },
    )
}

@Composable
internal fun TerminalLine(
    line: ActionLine, t: TerminalPalette, open: Boolean, selected: Boolean, showTime: Boolean,
    needle: String, select: () -> Unit, copy: () -> Unit, displayNumber: Int = line.lineInStep,
) {
    val color = when (line.kind) {
        LogKind.Error -> t.error
        LogKind.Warning -> t.warning
        LogKind.Group, LogKind.Notice -> t.accent
        LogKind.Command -> t.prompt
        LogKind.Debug -> t.muted
        else -> t.fg
    }
    val fill = when {
        selected -> t.accent.copy(alpha = 0.22f)
        line.issue -> color.copy(alpha = 0.12f)
        else -> Color.Transparent
    }
    val text = remember(line, t, needle) {
        buildAnnotatedString {
            append(line.text)
            for (span in line.spans) addStyle(span.style.span(t, color), span.start, span.end)
            if (needle.isNotEmpty()) {
                var start = line.text.indexOf(needle, ignoreCase = true)
                while (start >= 0) {
                    addStyle(SpanStyle(background = t.match, color = t.fg), start, start + needle.length)
                    start = line.text.indexOf(needle, start + needle.length, ignoreCase = true)
                }
            }
        }
    }
    Row(Modifier.fillMaxWidth().background(fill).combinedClickable(onClick = select, onLongClick = copy)
        .padding(start = 6.dp, end = 10.dp, top = 1.dp, bottom = 1.dp)) {
        Text(displayNumber.toString(), Modifier.widthIn(min = 36.dp), color = if (selected) t.accent else t.muted,
            style = CodeStyle, textAlign = TextAlign.End)
        if (showTime) Text(line.timestamp.takeIf { it.length >= 19 }?.substring(11, 19) ?: "        ",
            Modifier.padding(start = 10.dp), color = t.muted, style = CodeStyle)
        val group = line.kind == LogKind.Group
        val indent = 10 + line.parents.size.coerceAtMost(5) * 8
        val prefix = when (line.kind) {
            LogKind.Group -> if (open) "▾ " else "▸ "
            LogKind.Command -> "$ "
            else -> ""
        }
        if (prefix.isNotEmpty()) Text(prefix, Modifier.padding(start = indent.dp), color = color, style = CodeStyle)
        // Keep the gutter and the step controls fixed when inspecting very long lines.
        val scroll = if (Session.codeWrap) Modifier else Modifier.horizontalScroll(rememberScrollState())
        Text(text, Modifier.weight(1f).padding(start = if (prefix.isEmpty()) indent.dp else 0.dp).then(scroll),
            style = CodeStyle, color = color, softWrap = Session.codeWrap, fontWeight = if (group) FontWeight.SemiBold else null)
    }
}

@Composable
internal fun TerminalStep(step: Step, open: Boolean, t: TerminalPalette, toggle: () -> Unit) {
    val (icon, tint) = runVisual(step.status, step.conclusion)
    HDivider()
    Row(Modifier.fillMaxWidth().background(t.bar).clickable(onClick = toggle).padding(horizontal = 12.dp, vertical = 11.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Oc(if (open) R.drawable.oc_chevron_down else R.drawable.oc_chevron_right, t.muted, 14.dp)
        Oc(icon, tint, 15.dp)
        Text(step.name, Modifier.weight(1f), color = t.fg, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        ActionDuration(step.startedAt, step.completedAt, step.status == "in_progress")
    }
}

@Composable
internal fun TerminalHeader(job: Job, jobs: List<Job>, t: TerminalPalette, switchJob: (Job) -> Unit) {
    var choosing by remember(job.id) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().background(t.bar).padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ActionStatus(job.status, job.conclusion)
            ActionDuration(job.startedAt, job.completedAt, actionActive(job.status))
            Text(job.runnerName?.takeIf { it.isNotBlank() } ?: job.labels.joinToString(", "), Modifier.weight(1f),
                color = t.muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (jobs.size > 1) SectionActionChip(tr("切换作业")) { choosing = true }
        }
        StepProgress(job)
    }
    if (choosing) GhDialog(tr("切换作业"), { choosing = false }) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            jobs.forEach { other ->
                val (icon, tint) = runVisual(other.status, other.conclusion)
                Row(Modifier.fillMaxWidth().clickable {
                    choosing = false
                    if (other.id != job.id) switchJob(other)
                }.padding(vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Oc(icon, tint)
                    Text(other.name, Modifier.weight(1f), color = if (other.id == job.id) Gh.c.accent else Gh.c.fg)
                    ActionDuration(other.startedAt, other.completedAt, actionActive(other.status))
                }
            }
        }
    }
}

@Composable
internal fun TerminalAnnotations(notes: List<CheckAnnotation>, t: TerminalPalette, open: (CheckAnnotation) -> Unit) {
    if (notes.isEmpty()) return
    var expanded by remember { mutableStateOf(false) }
    val counts = remember(notes) { notes.groupingBy { it.annotationLevel }.eachCount() }
    Row(Modifier.fillMaxWidth().clickable { expanded = !expanded }.padding(horizontal = 12.dp, vertical = 7.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        Oc(if (expanded) R.drawable.oc_chevron_down else R.drawable.oc_chevron_right, t.muted, 14.dp)
        Text(trf("{0} 条标注：错误 {1} · 警告 {2} · 提示 {3}", notes.size, counts["failure"] ?: 0,
            counts["warning"] ?: 0, counts["notice"] ?: 0), color = t.fg, fontSize = 12.sp)
    }
    if (expanded) {
        Column(Modifier.fillMaxWidth().heightIn(max = 180.dp).verticalScroll(rememberScrollState())) {
            notes.forEach { note ->
                val (level, color) = when (note.annotationLevel) {
                    "failure" -> tr("错误") to t.error
                    "warning" -> tr("警告") to t.warning
                    else -> tr("提示") to t.accent
                }
                val valid = note.path.isNotBlank() && note.path != ".github" &&
                    note.path.split('/').none { it.isEmpty() || it == ".." || it == "." }
                Column(Modifier.fillMaxWidth().clickable(enabled = valid) { open(note) }
                    .padding(horizontal = 14.dp, vertical = 6.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Pill(level, color)
                        val location = if (note.startLine > 0) "${note.path}:${note.startLine}" else note.path
                        Text(location, color = if (valid) t.accent else t.muted, fontSize = 12.sp)
                    }
                    note.title?.takeIf { it.isNotBlank() }?.let {
                        Text(it, color = t.fg, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    }
                    Text(note.message, color = t.fg, fontSize = 13.sp)
                }
                HDivider()
            }
        }
    }
}
