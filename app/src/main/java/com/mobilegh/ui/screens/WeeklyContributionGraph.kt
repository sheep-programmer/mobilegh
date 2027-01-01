package com.mobilegh.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mobilegh.R
import com.mobilegh.data.ContributionPoint
import com.mobilegh.i18n.tr
import com.mobilegh.i18n.trf
import com.mobilegh.ui.components.LabeledBars
import com.mobilegh.ui.components.Oc
import com.mobilegh.ui.theme.Gh
import java.text.NumberFormat
import java.time.LocalDate
import java.time.ZoneOffset
import androidx.compose.ui.platform.LocalLocale

private fun weekAt(position: Float, width: Int, count: Int): Int =
    (position * count / width.coerceAtLeast(1)).toInt().coerceIn(0, count - 1)

@Composable
internal fun WeeklyContributionGraph(
    points: List<ContributionPoint>,
    height: Dp,
    hasEarlier: Boolean = false,
    initiallySelected: Boolean = true,
    onLoadEarlier: (() -> Unit)? = null,
) {
    // 按日期从末尾分段。保留空周和缺失周，不能把不相邻的活跃期接到一起。
    val end = points.lastOrNull()?.start
    var page by remember(end) { mutableStateOf(0) }
    val lastPage = (points.size - 1).coerceAtLeast(0) / 52
    val currentPage = page.coerceAtMost(lastPage)
    val visible = remember(points, currentPage) {
        val until = points.size - currentPage * 52
        points.subList((until - 52).coerceAtLeast(0), until)
    }
    val locale = LocalLocale.current.platformLocale
    val formatter = remember(locale) { NumberFormat.getIntegerInstance(locale) }
    fun countText(point: ContributionPoint) = point.commits?.let { trf("{0} 次提交", formatter.format(it)) } ?: tr("数据缺失")
    if (visible.isEmpty()) {
        WeekCaption(tr("暂无每周趋势数据"))
        return
    }
    if (points.size == 1) {
        val point = visible.single()
        WeekCaption(trf("{0} 起的一周（UTC）：{1}", point.start, countText(point)))
        return
    }
    val first = visible.first().start
    val last = visible.last().start
    val dates = "$first — ${minOf(last.plusDays(6), LocalDate.now(ZoneOffset.UTC))}"
    val peak = visible.mapNotNull { it.commits }.maxOrNull()
    val peakLabel = peak?.let { formatter.format(it) } ?: "—"
    val missing = visible.count { it.commits == null }
    val description = trf("{0} 至 {1} 的每周提交记录，已知单周最高 {2} 次，缺少 {3} 周的数据", first, last, peakLabel, missing)
    var selectedDate by remember(end) { mutableStateOf<LocalDate?>(if (initiallySelected) end else null) }
    val selected = selectedDate?.let { date -> visible.indexOfFirst { it.start >= date }.coerceAtLeast(0) }
    val earlier = if (hasEarlier) onLoadEarlier else null
    val previousLabel = if (selected == 0 && currentPage == lastPage && earlier != null) tr("再往前看 3 周") else tr("上一周")
    val nextLabel = tr("下一周")
    val previous: (() -> Unit)? = when {
        selected == null -> null
        selected > 0 -> ({ selectedDate = visible[selected - 1].start })
        currentPage < lastPage -> ({
            selectedDate = first.minusWeeks(1)
            page = currentPage + 1
        })
        earlier != null -> ({
            selectedDate = first.minusWeeks(1)
            earlier()
        })
        else -> null
    }
    val next: (() -> Unit)? = when {
        selected == null -> null
        selected < visible.lastIndex -> ({ selectedDate = visible[selected + 1].start })
        currentPage > 0 -> ({
            selectedDate = last.plusWeeks(1)
            page = currentPage - 1
        })
        else -> null
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (lastPage > 0) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            IconButton(enabled = currentPage < lastPage, onClick = {
                selectedDate = null
                page = currentPage + 1
            }) {
                Oc(R.drawable.oc_arrow_left, if (currentPage < lastPage) Gh.c.accent else Gh.c.border, 18.dp,
                    contentDescription = tr("查看更早的周"))
            }
            Text(dates, Modifier.weight(1f), color = Gh.c.fgMuted, fontSize = 12.sp, textAlign = TextAlign.Center)
            IconButton(enabled = currentPage > 0, onClick = {
                selectedDate = null
                page = currentPage - 1
            }) {
                Oc(R.drawable.oc_arrow_right, if (currentPage > 0) Gh.c.accent else Gh.c.border, 18.dp,
                    contentDescription = tr("查看更新的周"))
            }
        }
        LabeledBars(
            remember(visible) { visible.map { it.commits } }, height, Gh.c.accent, selected,
            Modifier.fillMaxWidth().semantics {
                contentDescription = description
                if (selected == null) {
                    onClick(tr("展开")) {
                        selectedDate = last
                        true
                    }
                } else {
                    val point = visible[selected]
                    stateDescription = trf("{0} 起的一周（UTC）：{1}", point.start, countText(point))
                    customActions = buildList {
                        if (previous != null) add(CustomAccessibilityAction(previousLabel) { previous(); true })
                        if (next != null) add(CustomAccessibilityAction(nextLabel) { next(); true })
                    }
                }
            }.pointerInput(visible) {
                detectTapGestures { position ->
                    val date = visible[weekAt(position.x, size.width, visible.size)].start
                    selectedDate = if (selectedDate?.coerceAtLeast(first) == date) null else date
                }
            }.pointerInput(visible) {
                detectHorizontalDragGestures { change, _ ->
                    selectedDate = visible[weekAt(change.position.x, size.width, visible.size)].start
                }
            },
        )
        if (selected != null) {
            val point = visible[selected]
            WeekDetails(
                countText(point), trf("{0} 起的一周（UTC）", point.start),
                previousLabel, previous, nextLabel, next, onClose = { selectedDate = null },
            )
        }
        val total = remember(visible, formatter) {
            val counts = visible.mapNotNull { it.commits }
            val prefix = if (counts.size < visible.size) "≥" else ""
            if (counts.isEmpty()) "—" else prefix + formatter.format(counts.sumOf { it.toBigInteger() })
        }
        val caption = trf("共 {0} 周，提交 {1} 次", visible.size, total)
        WeekCaption(if (lastPage == 0) "$dates · $caption" else caption)
        if (missing > 0) WeekCaption(tr("灰色竖线表示缺少数据，空白表示当周没有提交。"))
    }
}

@Composable
private fun WeekDetails(
    count: String,
    date: String,
    previousLabel: String,
    previous: (() -> Unit)?,
    nextLabel: String,
    next: (() -> Unit)?,
    onClose: () -> Unit,
) {
    val palette = Gh.c
    val shape = RoundedCornerShape(6.dp)
    val measurer = rememberTextMeasurer()
    val countStyle = TextStyle(fontSize = 14.sp, lineHeight = 19.sp, fontWeight = FontWeight.SemiBold)
    val dateStyle = TextStyle(fontSize = 12.sp, lineHeight = 16.sp)
    val required = with(LocalDensity.current) {
        maxOf(measurer.measure(count, countStyle).size.width, measurer.measure(date, dateStyle).size.width).toDp()
    }
    val close = tr("关闭")
    @Composable
    fun control(icon: Int, label: String, action: (() -> Unit)?) {
        IconButton(onClick = { action?.invoke() }, enabled = action != null) {
            Oc(icon, if (action == null) palette.border else palette.fg, 18.dp, contentDescription = label)
        }
    }
    @Composable
    fun reading(modifier: Modifier) {
        Column(
            modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }.padding(vertical = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(count, color = palette.fg, style = countStyle, textAlign = TextAlign.Center)
            Text(date, color = palette.fgMuted, style = dateStyle, textAlign = TextAlign.Center)
        }
    }
    BoxWithConstraints(Modifier.fillMaxWidth().background(palette.canvasSubtle, shape)) {
        if (required + 136.dp <= maxWidth) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                control(R.drawable.oc_arrow_left, previousLabel, previous)
                Row(
                    Modifier.weight(1f).heightIn(min = 48.dp).clip(shape)
                        .clickable(role = Role.Button, onClickLabel = close, onClick = onClose).padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    reading(Modifier.weight(1f))
                    Oc(R.drawable.oc_x, palette.fgMuted, 14.dp)
                }
                control(R.drawable.oc_arrow_right, nextLabel, next)
            }
        } else {
            Column {
                reading(Modifier.fillMaxWidth().padding(horizontal = 6.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    control(R.drawable.oc_arrow_left, previousLabel, previous)
                    control(R.drawable.oc_x, close, onClose)
                    control(R.drawable.oc_arrow_right, nextLabel, next)
                }
            }
        }
    }
}

@Composable
private fun WeekCaption(text: String) {
    Text(text, color = Gh.c.fgMuted, fontSize = 12.sp, lineHeight = 16.sp)
}
