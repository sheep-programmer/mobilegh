package com.mobilegh.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.mobilegh.ui.theme.Gh
import kotlin.math.PI
import kotlin.math.cos

/** A compact indicator for waits where the shape of the content is unknown. */
@Composable
internal fun LoadingDots(modifier: Modifier) {
    val color = Gh.c.accent
    val phase = rememberInfiniteTransition(label = "Loading dots").animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1050, easing = LinearEasing)),
        label = "Pulse phase",
    )
    Box(modifier, contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(width = 40.dp, height = 28.dp).loadingProgress()) {
            val time = phase.value
            val scale = minOf(size.width / 40.dp.toPx(), size.height / 28.dp.toPx()).coerceIn(0.4f, 1f)
            val step = 11.dp.toPx() * scale
            repeat(3) { index ->
                val pulse = ((1.0 + cos(2.0 * PI * (time - index * 0.18))) * 0.5).toFloat()
                val lift = (2.2f * pulse).dp.toPx() * scale
                drawCircle(
                    color = color.copy(alpha = 0.40f + pulse * 0.52f),
                    radius = (2.6f + 0.9f * pulse).dp.toPx() * scale,
                    center = Offset(center.x + (index - 1) * step, center.y - lift),
                )
            }
        }
    }
}

private val paragraphWidths = listOf(0.62f, 0.96f, 0.83f, 0.47f)
private val listWidths = listOf(0.52f, 0.78f, 0.61f, 0.43f, 0.67f, 0.50f)

/** One highlight travels across the whole placeholder, and only the canvas updates per frame. */
@Composable
internal fun LoadingSkeleton(modifier: Modifier = Modifier, list: Boolean = false, animated: Boolean = true) {
    val colors = Gh.c
    val base = colors.borderMuted
    val highlight = colors.canvas
    val phase = if (animated) rememberInfiniteTransition(label = "Loading skeleton").animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1600, easing = LinearEasing)),
        label = "Highlight position",
    ) else null
    Canvas(modifier.fillMaxWidth().height(if (list) 148.dp else 120.dp).loadingProgress()) {
        val band = size.width * 0.38f
        val brush = if (phase == null) SolidColor(base) else {
            val start = (size.width + band) * phase.value - band
            Brush.horizontalGradient(listOf(base, highlight, base), startX = start, endX = start + band)
        }
        val radius = CornerRadius(4.dp.toPx())
        val widths = if (list) listWidths else paragraphWidths
        for ((index, width) in widths.withIndex()) {
            val y = if (list) (12 + index / 2 * 48 + index % 2 * 17).dp else (22 + index * 22).dp
            drawRoundRect(
                brush = brush,
                topLeft = Offset(0f, y.toPx()),
                size = Size(size.width * width, if (index == 0 || list && index % 2 == 0) 11.dp.toPx() else 8.dp.toPx()),
                cornerRadius = radius,
            )
        }
    }
}

private fun Modifier.loadingProgress(): Modifier = semantics {
    progressBarRangeInfo = ProgressBarRangeInfo.Indeterminate
}
