package com.mobilegh.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.getValue
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import com.mobilegh.R
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mobilegh.ui.theme.Gh
import com.mobilegh.ui.theme.langColor
import com.mobilegh.data.CodeFrequencyWeek
import com.mobilegh.data.PunchCardSummary
import com.mobilegh.i18n.I18n
import com.mobilegh.i18n.tr
import com.mobilegh.i18n.trf
import kotlin.math.abs
import kotlin.math.atan2
import java.text.NumberFormat
import androidx.compose.ui.platform.LocalLocale
import kotlin.math.abs

@Composable
fun LangDot(name: String?, hex: String? = null, size: Dp = 10.dp) {
    Box(Modifier.size(size).clip(CircleShape).background(langColor(name, hex)))
}

/** 仓库语言占比条 */
@Composable
fun LanguageBar(langs: Map<String, Long>, modifier: Modifier = Modifier) {
    val total = langs.values.sum().toFloat().coerceAtLeast(1f)
    val sorted = langs.entries.sortedByDescending { it.value }
    Column(modifier) {
        Row(Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp))) {
            sorted.forEach { (k, v) ->
                val w = v / total
                if (w > 0.002f) Box(Modifier.weight(w).height(8.dp).background(langColor(k)))
            }
        }
        Spacer(Modifier.height(10.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            sorted.take(10).forEach { (k, v) ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    LangDot(k, size = 8.dp)
                    Spacer(Modifier.width(5.dp))
                    Text(k, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Gh.c.fg)
                    Spacer(Modifier.width(4.dp))
                    Text("%.1f%%".format(v * 100 / total), fontSize = 12.sp, color = Gh.c.fgMuted)
                }
            }
        }
    }
}

/**
 * 双序列折线图（总数/独立），用于流量统计。
 * 点按、长按或左右拖动会选中最近的一天，在图上方弹出气泡，写明日期和两条线各自的数值。
 */
@Composable
fun LineChart(
    labels: List<String>,
    a: List<Int>,
    b: List<Int>,
    colorA: Color,
    colorB: Color,
    modifier: Modifier = Modifier,
    nameA: String = tr("总数"),
    nameB: String = tr("独立"),
) {
    val g = Gh.c
    val measurer = rememberTextMeasurer()
    val style = TextStyle(fontSize = 9.sp, color = g.fgMuted)
    var selected by remember(a, b) { mutableIntStateOf(-1) }
    val leftInset = 28.dp
    val summary = remember(labels, a, b, nameA, nameB, I18n.isEnglish) { lineChartSummary(labels, a, b, nameA, nameB) }
    val peak = remember(a, b) { maxOf(a.maxOrNull() ?: 0, b.maxOrNull() ?: 0) }
    Canvas(modifier.fillMaxWidth().height(160.dp + ChartBubbleSpace).testTag("chart").semantics { contentDescription = summary }.chartSelectPoints(a.size, leftInset) { selected = it }) {
        if (a.isEmpty()) return@Canvas
        // 刻度取 3 的倍数，避免出现 1/0/0/0 这样的重复刻度
        val max = ((peak + 2) / 3 * 3).coerceAtLeast(3)
        val leftPad = leftInset.toPx()
        val bottomPad = 16.dp.toPx()
        val top = ChartBubbleSpace.toPx()
        val w = size.width - leftPad
        val h = size.height - bottomPad - top - 4.dp.toPx()
        val stepX = if (a.size > 1) w / (a.size - 1) else w
        fun yOf(v: Int) = top + h - h * v / max
        for (k in 0..3) {
            val y = top + h * k / 3
            drawLine(g.borderMuted, Offset(leftPad, y), Offset(size.width, y), 1f)
            val v = max * (3 - k) / 3
            drawText(measurer, fmtCount(v), Offset(0f, y - 6.dp.toPx()), style)
        }
        if (selected in a.indices) drawLine(g.border, Offset(leftPad + selected * stepX, top), Offset(leftPad + selected * stepX, top + h), 1.dp.toPx())
        fun series(vals: List<Int>, c: Color) {
            val p = Path()
            vals.forEachIndexed { i, v ->
                val x = leftPad + i * stepX
                if (i == 0) p.moveTo(x, yOf(v)) else p.lineTo(x, yOf(v))
            }
            drawPath(p, c, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round))
            vals.forEachIndexed { i, v ->
                drawCircle(c, if (i == selected) 4.5.dp.toPx() else 2.5.dp.toPx(), Offset(leftPad + i * stepX, yOf(v)))
            }
        }
        series(a, colorA)
        series(b, colorB)
        val every = (labels.size / 5).coerceAtLeast(1)
        labels.forEachIndexed { i, s ->
            if (i % every == 0) drawText(measurer, s, Offset(leftPad + i * stepX - 10.dp.toPx(), size.height - 12.dp.toPx()), style)
        }
        if (selected in a.indices) drawValueBubble(
            measurer,
            listOf(labels.getOrElse(selected) { "" }, "$nameA ${a[selected]}", "$nameB ${b.getOrElse(selected) { 0 }}"),
            leftPad + selected * stepX, minOf(yOf(a[selected]), yOf(b.getOrElse(selected) { 0 })),
            g.canvas, g.fg, borderColor = g.border,
        ) else drawText(measurer, tr("点按或长按图表查看每天的数值"), Offset(leftPad, 4.dp.toPx()), style)
    }
}

@Composable
fun BarChart(
    values: List<Int>,
    color: Color,
    modifier: Modifier = Modifier,
    height: Dp = 100.dp,
    labels: List<String> = emptyList(),
    unit: String = "",
    onDoubleTap: ((Int) -> Unit)? = null,
) {
    var selected by remember(values, labels) { mutableIntStateOf(-1) }
    val summary = remember(values, labels, unit, I18n.isEnglish) { barChartSummary(values, labels, unit) }
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        val caption = when {
            values.isEmpty() -> tr("暂无数据")
            selected in values.indices -> listOfNotNull(labels.getOrNull(selected), "${values[selected]}$unit").joinToString("  ")
            onDoubleTap != null -> tr("点按查看数值，双击查看明细")
            else -> tr("点按或长按柱子查看数值")
        }
        Text(caption, fontSize = 12.sp, lineHeight = 17.sp, color = if (selected < 0) Gh.c.fgMuted else Gh.c.fg)
        LabeledBars(
            remember(values) { values.map(Int::toLong) }, height, color, selected.takeIf { it in values.indices },
            Modifier.fillMaxWidth().testTag("chart").semantics { contentDescription = summary }
                .chartSelect(values.size, selected = { selected }, onDoubleTap = onDoubleTap) { selected = it },
        )
    }
}

internal data class BarLabel(val index: Int, val left: Float, val right: Float)

internal fun placeBarLabels(
    chartWidth: Float, widths: List<Int>, gap: Float, selected: Int?, peak: Int?,
): List<BarLabel> {
    if (widths.isEmpty() || chartWidth <= 0f) return emptyList()
    val slot = chartWidth / widths.size
    val candidates = widths.mapIndexedNotNull { index, width ->
        if (width <= 0 || width > chartWidth) return@mapIndexedNotNull null
        val left = ((index + 0.5f) * slot - width / 2f).coerceIn(0f, chartWidth - width)
        BarLabel(index, left, left + width)
    }
    val placed = mutableListOf<BarLabel>()
    val order = compareBy<BarLabel> { it.index != selected }.thenBy { it.index != peak }.thenBy { it.right }
    for (label in candidates.sortedWith(order)) {
        if (placed.none { it.left < label.right + gap && label.left < it.right + gap }) placed.add(label)
    }
    return placed
}

@Composable
internal fun LabeledBars(values: List<Long?>, height: Dp, color: Color, selected: Int?, modifier: Modifier) {
    if (values.isEmpty()) return
    val palette = Gh.c
    val measurer = rememberTextMeasurer()
    val locale = LocalLocale.current.platformLocale
    val labels = remember(values, measurer, locale) {
        val style = TextStyle(fontSize = 11.sp, fontWeight = FontWeight.Medium)
        val formatter = NumberFormat.getIntegerInstance(locale)
        values.map { value -> value?.takeIf { values.size <= 16 && it > 0 }?.let { measurer.measure(formatter.format(it), style) } }
    }
    val labelHeight = with(LocalDensity.current) { labels.maxOf { it?.size?.height ?: 0 }.toDp() }
    val widths = remember(labels) { labels.map { it?.size?.width ?: 0 } }
    val peak = remember(values) { values.filterNotNull().maxOrNull() }
    val peakIndex = peak?.let { values.indexOf(it) }
    Canvas(modifier.height(maxOf(48.dp, height + labelHeight + 4.dp))) {
        val slot = size.width / values.size
        val barWidth = minOf(slot * 0.7f, 24.dp.toPx())
        val gap = 4.dp.toPx()
        val plotHeight = minOf(height.toPx(), size.height - labelHeight.toPx() - gap).coerceAtLeast(0f)
        val positions = placeBarLabels(size.width, widths, gap, selected, peakIndex).associateBy { it.index }
        val dense = positions.keys.any { widths[it] + gap > slot }
        selected?.let { index ->
            drawRoundRect(palette.accentSubtle, Offset(index * slot, 0f), Size(slot, size.height), CornerRadius(4.dp.toPx()))
        }
        drawLine(palette.border, Offset(0f, size.height), Offset(size.width, size.height))
        values.forEachIndexed { index, count ->
            val center = (index + 0.5f) * slot
            if (count == null) {
                drawLine(palette.fgMuted, Offset(center, size.height - plotHeight), Offset(center, size.height), 1.dp.toPx())
                return@forEachIndexed
            }
            val barHeight = if (count <= 0L) 0f else {
                val scaled = plotHeight * (count.toDouble() / (peak ?: 1L).coerceAtLeast(1L))
                scaled.toFloat().coerceIn(minOf(2.dp.toPx(), plotHeight), plotHeight)
            }
            val barTop = size.height - barHeight
            val active = index == selected
            if (barHeight > 0f) {
                drawRoundRect(
                    if (selected == null || active) color else color.copy(alpha = 0.65f),
                    Offset(center - barWidth / 2, barTop), Size(barWidth, barHeight), CornerRadius(2.dp.toPx()),
                )
            }
            val position = positions[index] ?: return@forEachIndexed
            val label = labels[index] ?: return@forEachIndexed
            val bottom = (if (dense) size.height - plotHeight else barTop) - gap
            if (dense && count > 0 && barTop > bottom + gap) {
                drawLine(if (active) palette.accent else palette.border, Offset(center, bottom + gap / 2), Offset(center, barTop))
            }
            drawText(label, color = if (active) palette.accent else palette.fg, topLeft = Offset(position.left, bottom - label.size.height))
        }
    }
}

@Composable
fun CodeFrequencyChart(weeks: List<CodeFrequencyWeek>, modifier: Modifier = Modifier) {
    val palette = Gh.c
    val measurer = rememberTextMeasurer()
    var selected by remember(weeks) { mutableIntStateOf(-1) }
    val labels = remember(weeks) { weeks.map { java.time.Instant.ofEpochSecond(it.timestamp).atZone(java.time.ZoneOffset.UTC).toLocalDate().toString().takeLast(5) } }
    Canvas(
        modifier.fillMaxWidth().height(188.dp).testTag("code-frequency-chart")
            .chartSelect(weeks.size, selected = { selected }) { selected = it },
    ) {
        if (weeks.isEmpty()) return@Canvas
        val top = ChartBubbleSpace.toPx()
        val bottom = 22.dp.toPx()
        val baseline = top + (size.height - top - bottom) / 2f
        val half = (size.height - top - bottom) / 2f - 4.dp.toPx()
        val max = weeks.maxOf { maxOf(it.additions, abs(it.deletions)).coerceAtLeast(1) }
        val slot = size.width / weeks.size
        val barWidth = minOf(slot * 0.64f, 22.dp.toPx())
        drawLine(palette.border, Offset(0f, baseline), Offset(size.width, baseline), 1.dp.toPx())
        weeks.forEachIndexed { index, week ->
            val x = (index + .5f) * slot
            val addHeight = half * week.additions.coerceAtLeast(0) / max
            val delHeight = half * abs(week.deletions) / max
            if (index == selected) drawRoundRect(palette.accentSubtle, Offset(index * slot, top), Size(slot, size.height - top - bottom), CornerRadius(4.dp.toPx()))
            drawRoundRect(palette.success, Offset(x - barWidth / 2, baseline - addHeight), Size(barWidth, addHeight), CornerRadius(2.dp.toPx()))
            drawRoundRect(palette.danger, Offset(x - barWidth / 2, baseline), Size(barWidth, delHeight), CornerRadius(2.dp.toPx()))
        }
        labels.forEachIndexed { index, label ->
            if (index % (weeks.size / 5).coerceAtLeast(1) == 0) drawText(measurer, label, Offset((index + .5f) * slot - 12.dp.toPx(), size.height - 14.dp.toPx()), TextStyle(fontSize = 9.sp, color = palette.fgMuted))
        }
        if (selected in weeks.indices) {
            val week = weeks[selected]
            drawValueBubble(measurer, listOf(labels[selected], "+${week.additions}", "-${abs(week.deletions)}"), (selected + .5f) * slot, baseline - half, palette.canvas, palette.fg, palette.border)
        } else {
            drawText(measurer, tr("点按或拖动查看每周新增与删除行数"), Offset(4.dp.toPx(), 4.dp.toPx()), TextStyle(fontSize = 10.sp, color = palette.fgMuted))
        }
    }
}

@Composable
fun PunchCardChart(summary: PunchCardSummary, modifier: Modifier = Modifier) {
    val palette = Gh.c
    val measurer = rememberTextMeasurer()
    var selected by remember(summary) { mutableStateOf<Pair<Int, Int>?>(null) }
    val cells = remember(summary) { summary.cells.associateBy { it.day to it.hour } }
    val peak = remember(summary) { summary.cells.maxByOrNull { it.commits } }
    val days = listOf(tr("日"), tr("一"), tr("二"), tr("三"), tr("四"), tr("五"), tr("六"))
    Column(modifier.fillMaxWidth().padding(14.dp)) {
        Canvas(
            Modifier.fillMaxWidth().height(150.dp).pointerInput(summary) {
                detectTapGestures { point ->
                    val cellW = size.width / 24f
                    val cellH = size.height / 7f
                    selected = (point.y / cellH).toInt().coerceIn(0, 6) to (point.x / cellW).toInt().coerceIn(0, 23)
                }
            },
        ) {
            val cellW = size.width / 24f
            val cellH = size.height / 7f
            val max = summary.cells.maxOfOrNull { it.commits }?.coerceAtLeast(1) ?: 1
            repeat(7) { day ->
                repeat(24) { hour ->
                    val count = cells[day to hour]?.commits ?: 0
                    val alpha = if (count == 0) .08f else .2f + .8f * count / max
                    drawCircle(palette.success.copy(alpha = alpha), minOf(cellW, cellH) * (.18f + .22f * count / max), Offset((hour + .5f) * cellW, (day + .5f) * cellH))
                }
            }
            selected?.let { (day, hour) ->
                val count = cells[day to hour]?.commits ?: 0
                drawValueBubble(measurer, listOf("${days[day]} ${hour.toString().padStart(2, '0')}:00", trf("{0} 次提交", count)), (hour + .5f) * cellW, (day + .5f) * cellH, palette.canvas, palette.fg, palette.border)
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            listOf("0", "6", "12", "18", "23").forEach { Text(it, fontSize = 10.sp, color = palette.fgMuted) }
        }
        peak?.takeIf { it.commits > 0 }?.let { Text(trf("最活跃：周{0} {1}:00 · {2} 次", days[it.day], it.hour.toString().padStart(2, '0'), it.commits), fontSize = 12.sp, color = palette.fgMuted, modifier = Modifier.padding(top = 6.dp)) }
    }
}

/**
 * 柱状图的读屏摘要：合计、最高值（有标签时附上最高值所在的标签）和范围。纯函数，只依赖传入的数据。
 * [unit] 与 [BarChart] 的后缀相同，拼在数字后面。
 */
fun barChartSummary(values: List<Int>, labels: List<String>, unit: String = ""): String {
    if (values.isEmpty()) return tr("暂无数据")
    val total = values.sum()
    val peak = values.maxOrNull() ?: 0
    val peakLabel = labels.getOrNull(values.indexOf(peak))?.takeIf { it.isNotBlank() }
    val first = labels.firstOrNull()?.takeIf { it.isNotBlank() }
    val last = labels.lastOrNull()?.takeIf { it.isNotBlank() }
    return if (peakLabel != null && first != null && last != null) {
        trf("柱状图，合计 {0}{2}，最高 {1}{2}（{3}），范围 {4} 至 {5}", total, peak, unit, peakLabel, first, last)
    } else {
        trf("柱状图，合计 {0}{2}，最高 {1}{2}", total, peak, unit)
    }
}

/**
 * 双序列折线图的读屏摘要：A 序列合计与峰值、B 序列峰值，以及标签范围。
 * B 序列（如独立访客）按天相加没有意义，所以只报峰值。纯函数。
 */
fun lineChartSummary(labels: List<String>, a: List<Int>, b: List<Int>, nameA: String, nameB: String): String {
    if (a.isEmpty()) return tr("暂无数据")
    val peakA = a.maxOrNull() ?: 0
    val peakB = b.maxOrNull() ?: 0
    val first = labels.firstOrNull()?.takeIf { it.isNotBlank() }
    val last = labels.lastOrNull()?.takeIf { it.isNotBlank() }
    return if (first != null && last != null) {
        trf("折线图，{0}合计 {1}，{0}峰值 {2}，{3}峰值 {4}，范围 {5} 至 {6}", nameA, a.sum(), peakA, nameB, peakB, first, last)
    } else {
        trf("折线图，{0}合计 {1}，{0}峰值 {2}，{3}峰值 {4}", nameA, a.sum(), peakA, nameB, peakB)
    }
}

@Composable
fun Legend(color: Color, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(10.dp).background(color, CircleShape))
        Spacer(Modifier.width(5.dp))
        Text(text, fontSize = 12.sp, color = Gh.c.fgMuted)
    }
}

data class PieSlice(
    val label: String,
    val value: Int,
    val color: Color,
    val description: String = "",
)

internal data class PieArc(val index: Int, val start: Float, val sweep: Float)

internal fun pieArcs(values: List<Int>): List<PieArc> {
    val total = values.sumOf { it.coerceAtLeast(0).toLong() }
    if (total == 0L) return emptyList()
    var start = 0f
    return values.mapIndexedNotNull { index, value ->
        if (value <= 0) return@mapIndexedNotNull null
        val sweep = 360f * value / total
        val gap = if (value.toLong() == total) 0f else minOf(1.4f, sweep * 0.1f)
        PieArc(index, start + gap / 2, sweep - gap).also { start += sweep }
    }
}

internal fun pieSliceAt(arcs: List<PieArc>, relative: Offset, radius: Float, stroke: Float): Int? {
    if (radius <= 0 || abs(relative.getDistance() - radius) > stroke / 2) return null
    val angle = (Math.toDegrees(atan2(relative.y, relative.x).toDouble()).toFloat() + 450f) % 360f
    return arcs.firstOrNull { angle >= it.start && angle < it.start + it.sweep }?.index
}

/**
 * 环形饼状图：展示各成分比例，中间可放置总数或选中项信息，支持扇区轻触选中。
 */
@Composable
fun PieChart(
    slices: List<PieSlice>,
    modifier: Modifier = Modifier,
    selectedSlice: Int = -1,
    onSelectSlice: ((Int) -> Unit)? = null,
    centerContent: (@Composable () -> Unit)? = null,
) {
    val g = Gh.c
    val arcs = remember(slices) { pieArcs(slices.map { it.value }) }
    val opacity = arcs.map { arc ->
        animateFloatAsState(
            if (selectedSlice < 0 || selectedSlice == arc.index) 1f else 0.32f,
            tween(140), label = "pie-sector",
        )
    }
    val stroke = 28.dp
    val inset = 4.dp
    val currentOnSelect by rememberUpdatedState(onSelectSlice)

    Box(modifier, contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize().pointerInput(arcs) {
            awaitEachGesture {
                val down = awaitFirstDown()
                val center = Offset(size.width / 2f, size.height / 2f)
                val radius = minOf(center.x, center.y) - stroke.toPx() / 2 - inset.toPx()
                val index = pieSliceAt(arcs, down.position - center, radius, stroke.toPx()) ?: return@awaitEachGesture
                while (true) {
                    val change = awaitPointerEvent().changes.singleOrNull() ?: break
                    if (change.id != down.id || change.isConsumed ||
                        (change.position - down.position).getDistance() > viewConfiguration.touchSlop
                    ) break
                    if (!change.pressed) {
                        if (pieSliceAt(arcs, change.position - center, radius, stroke.toPx()) == index) {
                            change.consume()
                            currentOnSelect?.invoke(index)
                        }
                        break
                    }
                }
            }
        }) {
            val strokeWidth = stroke.toPx()
            val radius = (size.minDimension - strokeWidth) / 2 - inset.toPx()
            if (radius <= 0f) return@Canvas
            if (arcs.isEmpty()) {
                drawCircle(
                    color = g.neutralMuted,
                    radius = radius,
                    style = Stroke(width = strokeWidth),
                )
                return@Canvas
            }
            arcs.forEachIndexed { index, arc ->
                drawArc(
                    color = slices[arc.index].color,
                    alpha = opacity[index].value,
                    startAngle = arc.start - 90f,
                    sweepAngle = arc.sweep,
                    useCenter = false,
                    topLeft = Offset(center.x - radius, center.y - radius),
                    size = Size(radius * 2, radius * 2),
                    style = Stroke(width = strokeWidth, cap = StrokeCap.Butt),
                )
            }
        }
        if (centerContent != null) {
            centerContent()
        }
    }
}

/** 横向比例条（如贡献类型占比），支持点击查看详情 */
@Composable
fun RatioRow(
    label: String,
    value: Int,
    total: Int,
    color: Color,
    modifier: Modifier = Modifier,
    badge: (@Composable () -> Unit)? = null,
    onClick: (() -> Unit)? = null,
) {
    Column(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(6.dp))
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(vertical = 4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, fontSize = 13.sp, color = Gh.c.fg, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (badge != null) {
                badge()
                Spacer(Modifier.width(8.dp))
            }
            Text("$value", fontSize = 13.sp, color = Gh.c.fgMuted)
            if (onClick != null) {
                Spacer(Modifier.width(4.dp))
                Oc(R.drawable.oc_chevron_right, Gh.c.fgMuted, 12.dp)
            }
        }
        Spacer(Modifier.height(4.dp))
        Box(Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)).background(Gh.c.neutralMuted)) {
            val f = if (total == 0) 0f else value.toFloat() / total
            if (f > 0f) Box(Modifier.fillMaxWidth(f).height(6.dp).clip(RoundedCornerShape(3.dp)).background(color))
        }
    }
}
