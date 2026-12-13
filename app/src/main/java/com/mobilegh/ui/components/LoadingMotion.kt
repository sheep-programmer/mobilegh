package com.mobilegh.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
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

private fun Modifier.loadingProgress(): Modifier = semantics {
    progressBarRangeInfo = ProgressBarRangeInfo.Indeterminate
}
