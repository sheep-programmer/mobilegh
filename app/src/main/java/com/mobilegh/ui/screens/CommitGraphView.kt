package com.mobilegh.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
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
import com.mobilegh.i18n.trf
import com.mobilegh.ui.components.HDivider
import com.mobilegh.ui.components.NetImage
import com.mobilegh.ui.components.Oc
import com.mobilegh.ui.components.sizedAvatar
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
    commit: Commit,
    branches: List<String>,
    tags: List<String>,
    onOpen: () -> Unit,
) {
    val colors = Gh.c
    val layout = remember(row) { row.layout() }
    val merge = commit.parents.size > 1
    val avatar = layout.linear && !merge
    val tip = branches.isNotEmpty() || tags.isNotEmpty()
    val folded = layout.below.folded
    val description = listOfNotNull(
        if (merge) tr("合并提交") else null,
        if (folded > 0) trf("已折叠 {0} 条支线", folded) else null,
    ).joinToString(", ")
    Box(
        Modifier.fillMaxWidth().clickable(onClick = onOpen)
            .semantics { if (description.isNotEmpty()) stateDescription = description }
            .drawWithCache {
                fun center(column: Int): Float {
                    val start = graphCenterDp(column).dp.toPx()
                    return if (layoutDirection == LayoutDirection.Ltr) start else size.width - start
                }
                val node = Offset(center(layout.node), size.height / 2f)
                val stroke = Stroke(1.7.dp.toPx())
                val dashed = if (folded > 0 || layout.above.folded > 0) Stroke(
                    2.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 2.dp.toPx())),
                ) else stroke
                fun paths(half: GraphHalf, end: Float) = buildList<Pair<Path, Color?>> {
                    val bend = (end - node.y).coerceIn(-23.dp.toPx(), 23.dp.toPx())
                    var bundleStart = node.y + bend
                    for (edge in half.edges) {
                        val from = center(edge.center)
                        val to = center(edge.boundary)
                        val intoBundle = half.folded > 0 && edge.boundary == FOLDED_COLUMN
                        if (intoBundle && from == to) {
                            bundleStart = node.y
                            continue
                        }
                        val path = Path()
                        path.moveTo(from, node.y)
                        if (from != to) {
                            path.cubicTo(from, node.y + bend * 0.5f, to, node.y + bend * 0.5f, to, node.y + bend)
                        }
                        if (!intoBundle) path.lineTo(to, end)
                        val color = when {
                            edge.lane == null -> null
                            half.edges.size == 1 -> colors.border
                            else -> colors.track(edge.lane)
                        }
                        add(path to color)
                    }
                    if (half.folded > 0) {
                        val bundle = Path()
                        bundle.moveTo(center(FOLDED_COLUMN), bundleStart)
                        bundle.lineTo(center(FOLDED_COLUMN), end)
                        add(bundle to null)
                    }
                }
                val paths = paths(layout.above, 0f) + paths(layout.below, size.height)
                onDrawBehind {
                    for ((path, color) in paths) {
                        drawPath(path, color ?: colors.fgMuted, style = if (color == null) dashed else stroke)
                    }
                    if (!avatar) {
                        val color = colors.track(row.lane)
                        drawCircle(colors.canvas, 6.dp.toPx(), node)
                        if (tip) drawCircle(color.copy(alpha = 0.15f), 7.dp.toPx(), node)
                        drawCircle(color, (if (tip || merge) 4.5.dp else 3.5.dp).toPx(), node)
                        if (merge || tip) drawCircle(colors.canvas, 2.2.dp.toPx(), node)
                    }
                }
            },
    ) {
        if (avatar) {
            Box(Modifier.align(Alignment.CenterStart).width((graphCenterDp(0) * 2).dp), contentAlignment = Alignment.Center) {
                TimelineAvatar(commit)
            }
        }
        if (folded > 0 && folded != layout.above.folded) {
            Box(Modifier.align(Alignment.BottomStart).padding(start = (graphCenterDp(FOLDED_COLUMN) - 13).dp, bottom = 2.dp).width(26.dp),
                contentAlignment = Alignment.Center) {
                Text(if (folded > 99) "99+" else "+$folded",
                    Modifier.clearAndSetSemantics {}.background(colors.canvasSubtle, RoundedCornerShape(4.dp)).padding(horizontal = 2.dp),
                    fontSize = with(LocalDensity.current) { 10.dp.toSp() }, color = colors.fgMuted, maxLines = 1)
            }
        }
        Column(Modifier.padding(start = layout.gutterDp.dp, end = 12.dp)) {
            Column(Modifier.padding(vertical = 10.dp)) {
                CommitSummary(commit, branches, tags, row.lane, showAvatar = !avatar)
            }
            HDivider()
        }
    }
}

@Composable
private fun TimelineAvatar(commit: Commit) {
    val author = commit.authorName
    val color = Gh.c.track(author.hashCode().mod(6))
    val size = 24.dp
    Box(
        Modifier.clearAndSetSemantics {}.background(Gh.c.canvas, CircleShape).padding(3.dp)
            .size(size).clip(CircleShape).background(color.copy(alpha = 0.12f)).border(1.dp, Gh.c.borderMuted, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        if (author.isEmpty()) Oc(R.drawable.oc_person, Gh.c.fgMuted, 15.dp)
        else Text(author.substring(0, author.offsetByCodePoints(0, 1)).uppercase(), fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold, maxLines = 1, color = color)
        val url = commit.author?.avatarUrl
        if (!url.isNullOrBlank()) {
            val pixels = with(LocalDensity.current) { size.roundToPx() }.coerceAtLeast(40)
            NetImage(sizedAvatar(url, pixels), Modifier.matchParentSize(), placeholder = false, targetDim = pixels)
        }
    }
}

@Composable
internal fun CommitRefs(branches: List<String>, tags: List<String>, lane: Int, modifier: Modifier) {
    FlowRow(
        modifier, horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.End),
        verticalArrangement = Arrangement.spacedBy(4.dp), itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        if (branches.isNotEmpty()) RefBadge(branches, R.drawable.oc_git_branch, Gh.c.track(lane))
        if (tags.isNotEmpty()) RefBadge(tags, R.drawable.oc_tag, Gh.c.attention)
    }
}

@Composable
private fun RefBadge(names: List<String>, icon: Int, tint: Color) {
    Row(
        Modifier.background(tint.copy(alpha = 0.11f), RoundedCornerShape(6.dp)).padding(horizontal = 6.dp, vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Oc(icon, tint, 13.dp)
        Text(names.first(), Modifier.weight(1f, false), fontSize = 12.sp, color = tint, fontWeight = FontWeight.Medium,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (names.size > 1) Text("+${names.size - 1}", fontSize = 11.sp, color = tint)
    }
}
