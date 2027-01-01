package com.mobilegh.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.progressSemantics
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.mobilegh.ui.theme.Gh
import com.mobilegh.ui.theme.Motion
import kotlinx.coroutines.delay

// 所有动画值只在绘制阶段读取：每帧只重画自己这一层，不触发重组和重新测量。

/** Primer Spinner：淡色圆环上匀速转动的四分之一圆弧，一秒一圈。 */
@Composable
fun GhSpinner(modifier: Modifier = Modifier.size(24.dp), color: Color = Gh.c.fgMuted, strokeWidth: Dp = 2.dp) {
    val turn = rememberInfiniteTransition(label = "spinner").animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(1000, easing = LinearEasing)),
        label = "turn",
    )
    Drawing(modifier.progressSemantics().defaultMinSize(16.dp, 16.dp)) {
        val width = strokeWidth.toPx()
        val diameter = size.minDimension - width
        if (diameter <= 0f) return@Drawing
        val topLeft = Offset((size.width - diameter) / 2f, (size.height - diameter) / 2f)
        drawCircle(color.copy(alpha = color.alpha * 0.25f), diameter / 2f, style = Stroke(width))
        drawArc(
            color, startAngle = turn.value - 90f, sweepAngle = 90f, useCenter = false,
            topLeft = topLeft, size = Size(diameter, diameter), style = Stroke(width, cap = StrokeCap.Round),
        )
    }
}

/** 内容形状未知时的加载提示，在 [modifier] 给出的区域内居中。 */
@Composable
internal fun CenteredSpinner(modifier: Modifier) {
    Box(modifier.revealAfterDelay(), contentAlignment = Alignment.Center) { GhSpinner() }
}

/** 命中缓存的页面通常一两帧内就有内容：加载提示稍后再淡入，避免一闪而过。 */
@Composable
internal fun Modifier.revealAfterDelay(): Modifier {
    val alpha = remember { Animatable(0f) }
    LaunchedEffect(alpha) {
        delay(REVEAL_DELAY_MS)
        alpha.animateTo(1f, tween(Motion.NORMAL, easing = Motion.Out))
    }
    return graphicsLayer { this.alpha = alpha.value }
}

private const val REVEAL_DELAY_MS = 120L

/** Primer ProgressBar：没有间隙和末端圆点的平直进度条。高度默认 4dp，可用 [modifier] 覆盖。 */
@Composable
fun GhProgressBar(
    progress: () -> Float,
    modifier: Modifier = Modifier,
    color: Color = Gh.c.accent,
    trackColor: Color = Gh.c.neutralMuted,
) {
    fun value() = progress().let { if (it.isNaN()) 0f else it.coerceIn(0f, 1f) }
    Drawing(
        modifier.semantics(mergeDescendants = true) { progressBarRangeInfo = ProgressBarRangeInfo(value(), 0f..1f) }
            .defaultMinSize(minWidth = 48.dp, minHeight = 4.dp),
    ) {
        drawBar(trackColor, 0f, 1f)
        drawBar(color, 0f, value())
    }
}

/** 总量未知时的进度条：一段色条匀速来回经过。 */
@Composable
fun GhProgressBar(
    modifier: Modifier = Modifier,
    color: Color = Gh.c.accent,
    trackColor: Color = Gh.c.neutralMuted,
) {
    val phase = rememberInfiniteTransition(label = "progress").animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1400, easing = LinearEasing)),
        label = "phase",
    )
    Drawing(modifier.progressSemantics().defaultMinSize(minWidth = 48.dp, minHeight = 4.dp)) {
        drawBar(trackColor, 0f, 1f)
        // 从中段起步：系统关闭动画时停在初始值，也能看到色条而不是空轨道
        val head = (phase.value + 0.5f) % 1f * 1.4f
        drawBar(color, (head - 0.4f).coerceAtLeast(0f), head.coerceAtMost(1f))
    }
}

/** 空 Box 会占满最小约束；Canvas / Spacer 在没有固定尺寸时量出来是 0，画不出任何内容。 */
@Composable
private fun Drawing(modifier: Modifier, draw: DrawScope.() -> Unit) = Box(modifier.drawBehind(draw))

private fun DrawScope.drawBar(color: Color, from: Float, to: Float) {
    val width = (to - from) * size.width
    if (width <= 0f) return
    val left = if (layoutDirection == LayoutDirection.Rtl) size.width - from * size.width - width else from * size.width
    drawRoundRect(color, Offset(left, 0f), Size(width, size.height), CornerRadius(minOf(size.height, width) / 2f))
}
