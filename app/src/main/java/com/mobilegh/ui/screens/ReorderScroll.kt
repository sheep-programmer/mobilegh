package com.mobilegh.ui.screens

import androidx.compose.foundation.MutatePriority
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

@Composable
internal fun rememberReorderScroll(state: ScrollableState): ReorderScroll {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    return remember(state, density) {
        with(density) { ReorderScroll(state, scope, 44.dp.toPx(), 720.dp.toPx()) }
    }
}

internal class ReorderScroll(
    private val state: ScrollableState,
    private val scope: CoroutineScope,
    private val edge: Float,
    private val maxSpeed: Float,
) {
    private var bounds = Rect.Zero
    private var speed = 0f
    private var job: Job? = null

    fun measure(coordinates: LayoutCoordinates) {
        bounds = coordinates.boundsInRoot()
    }

    fun update(pointerY: Float, onScroll: (Float) -> Unit) {
        val zone = minOf(edge, bounds.height / 3f)
        if (zone <= 0f) return stop()
        val pressure = when {
            pointerY < bounds.top + zone -> (pointerY - bounds.top) / zone - 1f
            pointerY > bounds.bottom - zone -> (pointerY - bounds.bottom) / zone + 1f
            else -> return stop()
        }
        speed = pressure.coerceIn(-1f, 1f) * maxSpeed
        if (job?.isActive == true) return
        job = scope.launch {
            state.scroll(MutatePriority.PreventUserInput) {
                var previous = withFrameNanos { it }
                while (true) {
                    val frame = withFrameNanos { it }
                    val seconds = (frame - previous).coerceAtMost(50_000_000L) / 1_000_000_000f
                    previous = frame
                    val consumed = scrollBy(speed * seconds)
                    if (consumed == 0f) break
                    onScroll(consumed)
                }
            }
        }
    }

    fun stop() {
        job?.cancel()
        job = null
    }
}
