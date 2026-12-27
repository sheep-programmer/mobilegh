package com.mobilegh.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mobilegh.R
import com.mobilegh.data.Content
import com.mobilegh.data.Repo
import com.mobilegh.data.Run
import com.mobilegh.i18n.tr
import com.mobilegh.i18n.trf
import com.mobilegh.ui.components.*
import com.mobilegh.ui.theme.Gh
import com.mobilegh.ui.theme.langColor
import kotlin.math.roundToInt

@Composable
internal fun ExploreLanguagesSheet(repos: List<Repo>, onDismiss: () -> Unit, open: (Repo) -> Unit) {
    val stats = remember(repos) { languageBreakdown(repos) }
    BreakdownSheet(
        stats, tr("项目语言分布"), trf("按主语言统计此分类中已加载的 {0} 个仓库", stats.total),
        tr("按 Star 数排序"), tr("仓库"), onDismiss,
        label = { it.ifBlank { tr("未标注") } }, color = { name, _ -> langColor(name) },
        format = { it.toString() },
    ) { index, repo ->
        RankRow(index, repo.fullName.ifBlank { "${repo.owner.login}/${repo.name}" },
            fmtCount(repo.stargazersCount), R.drawable.oc_star, Gh.c.star) { open(repo) }
    }
}

@Composable
internal fun DirectorySizeSheet(rows: List<Content>, onDismiss: () -> Unit, open: (Content) -> Unit) {
    val stats = remember(rows) { directoryBreakdown(rows) }
    val g = Gh.c
    val palette = listOf(g.accent, g.done, g.success, g.severe, g.sponsors, g.attention)
    BreakdownSheet(
        stats, tr("目录空间分布"), trf("只统计当前目录已加载的 {0} 个文件，不含子目录和链接", stats.rows.size),
        tr("按文件大小排序"), tr("总大小"), onDismiss,
        label = { if (it.isBlank()) tr("无扩展名") else ".$it" },
        color = { _, i -> palette[i] }, format = ::fmtSize,
    ) { index, file ->
        RankRow(index, file.name, fmtSize(file.size), null, g.fgMuted) { open(file) }
    }
}

@Composable
private fun <T> BreakdownSheet(
    stats: Breakdown<T>, title: String, subtitle: String, ranking: String, unit: String, onDismiss: () -> Unit,
    label: (String) -> String, color: (String, Int) -> Color, format: (Long) -> String,
    row: @Composable (Int, T) -> Unit,
) {
    val g = Gh.c
    var selected by remember(stats) { mutableIntStateOf(-1) }
    val group = stats.groups.getOrNull(selected)
    val rows = group?.rows ?: stats.rows
    val slices = stats.groups.mapIndexed { i, item ->
        PieSlice(item.key?.let(label) ?: tr("其他"), chartWeight(item.amount, stats.total),
            item.key?.let { color(it, i) } ?: g.fgMuted, format(item.amount))
    }
    FilterSheet(title, subtitle, tr("关闭"), onDismiss, scrollContent = false, footer = null) {
        if (rows.isEmpty()) {
            Text(tr("当前目录没有可统计的文件"), Modifier.padding(vertical = 18.dp), color = g.fgMuted)
            return@FilterSheet
        }
        ScrollbarLazyColumn(Modifier.fillMaxWidth()) {
            item {
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    @Composable fun chart() {
                        PieChart(slices, Modifier.size(154.dp), selected, { selected = if (it == selected) -1 else it }) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(88.dp)) {
                                val percent = if (stats.total == 0L) 0 else ((group?.amount ?: 0) * 100.0 / stats.total).roundToInt()
                                Text(if (group == null) format(stats.total) else "$percent%", color = g.fg, fontWeight = FontWeight.Bold,
                                    fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(slices.getOrNull(selected)?.label ?: unit, fontSize = 12.sp, color = g.fgMuted,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                    @Composable fun legend(modifier: Modifier) {
                        Column(modifier) {
                            slices.forEachIndexed { index, slice ->
                                val active = selected == index
                                Row(
                                    Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
                                        .background(if (active) g.accentSubtle else Color.Transparent)
                                        .clickable { selected = if (active) -1 else index }
                                        .heightIn(min = 40.dp).padding(horizontal = 6.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp),
                                ) {
                                    Spacer(Modifier.size(10.dp).background(slice.color, CircleShape))
                                    Text(slice.label, Modifier.weight(1f), fontSize = 13.sp, color = g.fg,
                                        fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(slice.description, color = g.fgMuted, fontSize = 12.sp)
                                }
                            }
                        }
                    }
                    if (maxWidth < 336.dp || androidx.compose.ui.platform.LocalDensity.current.fontScale > 1.25f) {
                        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                            chart()
                            legend(Modifier.fillMaxWidth())
                        }
                    } else {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            chart()
                            legend(Modifier.weight(1f))
                        }
                    }
                }
                Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(ranking, Modifier.weight(1f), fontWeight = FontWeight.SemiBold, fontSize = 15.sp, color = g.fg)
                    if (group != null) SectionActionChip(tr("查看全部")) { selected = -1 }
                }
                HDivider()
            }
            itemsIndexed(rows) { index, value -> row(index, value) }
        }
    }
}

@Composable
private fun RankRow(index: Int, name: String, value: String, icon: Int?, tint: Color, open: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = open).heightIn(min = 48.dp).padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text("${index + 1}", Modifier.widthIn(min = 24.dp), color = Gh.c.fgMuted, fontSize = 12.sp)
        Text(name, Modifier.weight(1f), color = Gh.c.fg, fontSize = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (icon != null) Oc(icon, tint, 14.dp)
        Text(value, color = Gh.c.fgMuted, fontSize = 13.sp)
        Oc(R.drawable.oc_chevron_right, Gh.c.fgMuted, 14.dp)
    }
}

@Composable
internal fun RunTrendCard(trend: RunTrend, open: (Run) -> Unit) {
    val g = Gh.c
    val longest = trend.points.maxByOrNull { it.seconds ?: -1 }?.takeIf { it.seconds != null }
    val maxSeconds = longest?.seconds?.coerceAtLeast(1L) ?: 1L
    Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 10.dp)) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(trf("最近 {0} 次运行", trend.points.size), Modifier.weight(1f), color = g.fg, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                trend.successRate?.let {
                    Text(trf("成功率 {0}%", it), color = g.fg, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                }
            }
            Row(Modifier.fillMaxWidth()) {
                trend.points.forEach { (run, seconds) ->
                    val (icon, tint) = runVisual(run.status, run.conclusion)
                    val duration = if (seconds != null) fmtDuration(run.runStartedAt, run.updatedAt) else ""
                    val description = listOfNotNull(run.name, "#${run.runNumber}", statusZh(run.status, run.conclusion),
                        duration.takeIf { it.isNotBlank() }).joinToString(" · ")
                    Column(
                        Modifier.weight(1f).clip(RoundedCornerShape(6.dp)).clickable { open(run) }
                            .semantics { contentDescription = description }.padding(vertical = 4.dp),
                        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        if (longest != null) {
                            Box(Modifier.height(50.dp).fillMaxWidth(), contentAlignment = Alignment.BottomCenter) {
                                if (seconds != null) {
                                    Spacer(Modifier.widthIn(max = 24.dp).fillMaxWidth(0.74f)
                                        .height((50f * seconds / maxSeconds).coerceAtLeast(2f).dp)
                                        .background(tint, RoundedCornerShape(3.dp)))
                                }
                            }
                        }
                        Oc(icon, tint, 14.dp)
                    }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val result = if (trend.completed > 0) trf("{0} 成功 · {1} 失败", trend.successes, trend.failures)
                    else tr("尚无成功或失败记录")
                Text(result, Modifier.weight(1f), fontSize = 12.sp, color = g.fgMuted)
                if (longest != null) Text(trf("最长 {0}", fmtDuration(longest.run.runStartedAt, longest.run.updatedAt)), color = g.fgMuted, fontSize = 12.sp)
                Text(tr("最新 →"), fontSize = 12.sp, color = g.fgMuted)
            }
        }
    }
}
