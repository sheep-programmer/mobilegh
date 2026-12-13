package com.mobilegh.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mobilegh.R
import com.mobilegh.data.Commit
import com.mobilegh.i18n.tr
import com.mobilegh.ui.components.HDivider
import com.mobilegh.ui.components.Oc
import com.mobilegh.ui.theme.Gh
import com.mobilegh.ui.theme.GhColors

private fun GhColors.track(lane: Int) = when (lane % 6) {
    0 -> accent
    1 -> done
    2 -> success
    3 -> severe
    4 -> sponsors
    else -> if (dark) Color(0xFF56D4DD) else Color(0xFF0A7884)
}

@Composable
internal fun GraphCommitRow(
    row: CommitGraphRow,
    laneCount: Int,
    commit: Commit,
    branches: List<String>,
    tags: List<String>,
    onOpen: () -> Unit,
) {
    val colors = Gh.c
    val pitch = minOf(18f, 76f / (laneCount - 1).coerceAtLeast(1))
    val gutter = (42f + pitch * (laneCount - 1)).dp
    val merge = commit.parents.size > 1
    val description = if (merge) tr("合并提交") else null
    Column(
        Modifier.clickable(onClick = onOpen)
            .semantics { if (description != null) stateDescription = description }
            .drawBehind {
                fun center(lane: Int): Float {
                    val start = (22f + lane * pitch).dp.toPx()
                    return if (layoutDirection == LayoutDirection.Ltr) start else size.width - start
                }
                val node = Offset(center(row.lane), size.height / 2f)
                val stroke = 2.dp.toPx()
                fun connect(lane: Int, edge: Float) {
                    val target = center(lane)
                    if (lane == row.lane) {
                        drawLine(colors.track(lane), node, Offset(target, edge), stroke)
                    } else {
                        val bend = (edge - node.y).coerceIn(-22.dp.toPx(), 22.dp.toPx())
                        val path = Path().apply {
                            moveTo(node.x, node.y)
                            cubicTo(target, node.y, target, node.y + bend * 0.3f, target, node.y + bend)
                            lineTo(target, edge)
                        }
                        drawPath(path, colors.track(lane), style = Stroke(stroke))
                    }
                }
                row.passing.forEach { lane ->
                    val position = center(lane)
                    drawLine(colors.track(lane), Offset(position, 0f), Offset(position, size.height), stroke)
                }
                row.incoming.forEach { connect(it, 0f) }
                row.outgoing.forEach { connect(it, size.height) }
                val color = colors.track(row.lane)
                val tip = branches.isNotEmpty() || tags.isNotEmpty()
                if (tip) drawCircle(color.copy(alpha = 0.15f), 10.dp.toPx(), node)
                drawCircle(color, (if (tip || merge) 6.dp else 4.5.dp).toPx(), node)
                if (merge || tip) drawCircle(colors.canvas, 3.dp.toPx(), node)
            }
            .padding(start = gutter, end = 16.dp),
    ) {
        Column(Modifier.padding(vertical = 10.dp)) {
            if (branches.isNotEmpty() || tags.isNotEmpty()) {
                Row(Modifier.padding(bottom = 5.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (branches.isNotEmpty()) RefBadge(branches, R.drawable.oc_git_branch, colors.track(row.lane), Modifier.weight(1f, false))
                    if (tags.isNotEmpty()) RefBadge(tags, R.drawable.oc_tag, colors.attention, Modifier.weight(1f, false))
                }
            }
            CommitSummary(commit)
        }
        HDivider()
    }
}

@Composable
private fun RefBadge(names: List<String>, icon: Int, tint: Color, modifier: Modifier) {
    Row(
        modifier.background(tint.copy(alpha = 0.11f), RoundedCornerShape(6.dp)).padding(horizontal = 6.dp, vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Oc(icon, tint, 13.dp)
        Text(names.first(), Modifier.weight(1f, false), fontSize = 12.sp, color = tint, fontWeight = FontWeight.Medium,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (names.size > 1) Text("+${names.size - 1}", fontSize = 11.sp, color = tint)
    }
}
