package com.mobilegh.ui.screens

import android.app.DatePickerDialog
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mobilegh.R
import com.mobilegh.data.ProjectField
import com.mobilegh.data.ProjectItem
import com.mobilegh.data.ProjectItemType
import com.mobilegh.data.ProjectRoadmap
import com.mobilegh.data.ProjectRoadmapAxis
import com.mobilegh.data.ProjectRoadmapEntry
import com.mobilegh.data.ProjectRoadmapFields
import com.mobilegh.data.ProjectValueKind
import com.mobilegh.data.parseProjectDate
import com.mobilegh.data.projectRoadmapFields
import com.mobilegh.i18n.tr
import com.mobilegh.i18n.trf
import com.mobilegh.ui.components.Counter
import com.mobilegh.ui.components.Dropdown
import com.mobilegh.ui.components.HDivider
import com.mobilegh.ui.components.MenuAction
import com.mobilegh.ui.components.MoreMenu
import com.mobilegh.ui.components.Oc
import com.mobilegh.ui.components.OcButton
import com.mobilegh.ui.components.SectionActionChip
import com.mobilegh.ui.components.emptyItem
import com.mobilegh.ui.components.lazyScrollbar
import com.mobilegh.ui.components.rememberDampedFlingBehavior
import com.mobilegh.ui.theme.Gh
import kotlinx.coroutines.launch
import java.time.LocalDate

internal fun ProjectRoadmapFields.label(field: ProjectField) = when (field.id) {
    start?.id -> trf("开始：{0}", field.name)
    end?.id -> trf("结束：{0}", field.name)
    else -> field.name
}

@Composable
internal fun ProjectRoadmapView(
    fields: List<ProjectField>,
    items: List<ProjectItem>,
    emptyMessage: String?,
    canUpdate: Boolean,
    onOpen: (ProjectItem) -> Unit,
    onEdit: (ProjectItem, ProjectRoadmapFields) -> Unit,
    actions: (ProjectItem, ProjectRoadmapFields) -> List<MenuAction>,
) {
    val colors = Gh.c
    val options = remember(fields) { fields.filter { it.editableValueKind() == ProjectValueKind.Date } }
    var startId by rememberSaveable { mutableStateOf<String?>(null) }
    var endId by rememberSaveable { mutableStateOf<String?>(null) }
    val dates = remember(options, startId, endId) { projectRoadmapFields(options, startId, endId) }
    val roadmap = remember(items, dates) { ProjectRoadmap(items, dates) }
    val axis = roadmap.axis
    val today = LocalDate.now()
    val scope = rememberCoroutineScope()
    val scroll = key(dates, axis?.first, axis?.daysPerTick) { rememberScrollState() }
    val list = key(dates) { rememberLazyListState() }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val tickWidth = maxOf(94.dp, maxWidth / (axis?.ticks ?: 1))
        val tickPixels = with(LocalDensity.current) { tickWidth.roundToPx() }
        fun reveal(date: LocalDate) {
            if (axis == null) return
            val offset = (axis.position(date) * tickPixels - scroll.viewportSize / 3).toInt()
            scope.launch { scroll.animateScrollTo(offset.coerceIn(0, scroll.maxValue)) }
        }
        Column(Modifier.fillMaxSize()) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (dates.start != null && dates.end != null) {
                    val names = options.map { it.name }
                    Dropdown(dates.label(dates.start), names, { index ->
                        val selected = options[index].id
                        endId = if (selected == dates.end.id) dates.start.id else dates.end.id
                        startId = selected
                    }, Modifier.weight(1f))
                    Dropdown(dates.label(dates.end), names, { index ->
                        val selected = options[index].id
                        startId = if (selected == dates.start.id) dates.end.id else dates.start.id
                        endId = selected
                    }, Modifier.weight(1f))
                } else {
                    Text(
                        options.firstOrNull()?.let(dates::label) ?: tr("项目中没有日期字段"),
                        Modifier.weight(1f), color = colors.fgMuted, fontSize = 13.sp,
                    )
                }
                if (axis != null && today >= axis.first && today < axis.tick(axis.ticks)) {
                    SectionActionChip(tr("今天")) { reveal(today) }
                }
            }
            if (axis != null) {
                Row(Modifier.fillMaxWidth().background(colors.canvasSubtle).horizontalScroll(scroll)) {
                    repeat(axis.ticks) { index ->
                        val active = today >= axis.tick(index) && today < axis.tick(index + 1)
                        Text(
                            axis.tick(index).toString(), Modifier.width(tickWidth).padding(start = 4.dp, top = 4.dp, bottom = 4.dp),
                            color = if (active) colors.accent else colors.fgMuted, fontSize = 12.sp, maxLines = 1,
                        )
                    }
                }
            }
            HDivider()
            LazyColumn(
                Modifier.fillMaxSize().lazyScrollbar(list), state = list,
                contentPadding = PaddingValues(bottom = 24.dp), flingBehavior = rememberDampedFlingBehavior(),
            ) {
                if (axis != null) {
                    items(roadmap.scheduled, key = { it.item.id }) { entry ->
                        Column(Modifier.scrollable(scroll, Orientation.Horizontal, reverseDirection = true)) {
                            RoadmapItem(entry, actions(entry.item, dates), canUpdate, onOpen, { onEdit(it, dates) }) {
                                reveal(requireNotNull(entry.first))
                            }
                            RoadmapBar(entry, axis, scroll, tickPixels, today) { onOpen(entry.item) }
                            HDivider()
                        }
                    }
                }
                if (roadmap.unscheduled.isNotEmpty()) {
                    item {
                        Row(
                            Modifier.fillMaxWidth().background(colors.canvasSubtle).padding(horizontal = 14.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(tr("未排期"), color = colors.fg, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                            Counter(roadmap.unscheduled.size)
                        }
                    }
                    items(roadmap.unscheduled, key = { it.item.id }) { entry ->
                        RoadmapItem(entry, actions(entry.item, dates), canUpdate && options.isNotEmpty(), onOpen, { onEdit(it, dates) })
                        HDivider()
                    }
                }
                if (items.isEmpty() && emptyMessage != null) emptyItem(list, emptyMessage, R.drawable.oc_calendar)
            }
        }
    }
}

@Composable
private fun RoadmapItem(
    entry: ProjectRoadmapEntry,
    actions: List<MenuAction>,
    canEdit: Boolean,
    onOpen: (ProjectItem) -> Unit,
    onEdit: (ProjectItem) -> Unit,
    onReveal: (() -> Unit)? = null,
) {
    val colors = Gh.c
    val item = entry.item
    val (icon, tint) = projectItemIcon(item)
    val label = when {
        entry.malformed -> tr("请修正日期范围")
        entry.start != null && entry.end != null -> "${entry.start} – ${entry.end}"
        entry.start != null -> trf("开始：{0}", entry.start)
        entry.end != null -> trf("结束：{0}", entry.end)
        else -> null
    }
    Row(
        Modifier.fillMaxWidth().clickable { onOpen(item) }.padding(start = 12.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Oc(icon, tint, 16.dp)
        Column(Modifier.weight(1f).padding(horizontal = 8.dp, vertical = 6.dp)) {
            Text(
                if (item.type == ProjectItemType.Redacted) tr("无权访问的条目") else item.title,
                color = colors.fg, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (label != null) {
                    Text(
                        label, if (onReveal == null) Modifier else Modifier.clickable(onClick = onReveal),
                        color = if (entry.scheduled) colors.accent else colors.danger, fontSize = 12.sp,
                    )
                }
                item.reference?.let {
                    Text(it, Modifier.weight(1f), color = colors.fgMuted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        if (canEdit && item.type != ProjectItemType.Redacted) {
            OcButton(R.drawable.oc_calendar, { onEdit(item) }, colors.accent, description = tr("编辑日期"))
        }
        if (actions.isNotEmpty()) MoreMenu(actions, colors.fgMuted)
    }
}

@Composable
private fun RoadmapBar(
    entry: ProjectRoadmapEntry,
    axis: ProjectRoadmapAxis,
    scroll: ScrollState,
    tickPixels: Int,
    today: LocalDate,
    onOpen: () -> Unit,
) {
    val colors = Gh.c
    val first = requireNotNull(entry.first)
    val last = requireNotNull(entry.last)
    val start = axis.position(first) * tickPixels
    val end = axis.position(last.plusDays(1)) * tickPixels
    val todayOffset = (axis.position(today) + 0.5f / axis.daysPerTick) * tickPixels
    Canvas(Modifier.fillMaxWidth().height(24.dp).clipToBounds().clickable(onClick = onOpen)) {
        val offset = scroll.value.toFloat()
        drawRect(colors.canvasSubtle)
        repeat(axis.ticks) { index ->
            val boundary = index * tickPixels - offset
            drawLine(colors.border, Offset(boundary, 0f), Offset(boundary, size.height))
        }
        val radius = 5.dp.toPx()
        val middle = size.height / 2
        if (first == last) {
            drawCircle(colors.accent, radius, Offset((start + end) / 2 - offset, middle))
        } else {
            drawRoundRect(
                colors.accent, Offset(start - offset, middle - radius),
                Size((end - start).coerceAtLeast(radius), radius * 2), CornerRadius(radius),
            )
        }
        val marker = todayOffset - offset
        drawLine(colors.danger, Offset(marker, 0f), Offset(marker, size.height), 1.5.dp.toPx())
    }
}

@Composable
internal fun ProjectRoadmapDatePicker(label: String, value: String, enabled: Boolean, onChange: (String) -> Unit) {
    val context = LocalContext.current
    val focus = LocalFocusManager.current
    var picking by remember { mutableStateOf(false) }
    OcButton(R.drawable.oc_calendar, {
        focus.clearFocus()
        picking = true
    }, Gh.c.accent, enabled = enabled, description = trf("选择{0}", label))
    if (picking && enabled) {
        DisposableEffect(context, label) {
            val date = parseProjectDate(value.trim()) ?: LocalDate.now()
            val dialog = DatePickerDialog(context, { _, year, month, day ->
                onChange(LocalDate.of(year, month + 1, day).toString())
            }, date.year, date.monthValue - 1, date.dayOfMonth)
            dialog.setOnDismissListener { picking = false }
            dialog.show()
            onDispose { dialog.dismiss() }
        }
    }
}
