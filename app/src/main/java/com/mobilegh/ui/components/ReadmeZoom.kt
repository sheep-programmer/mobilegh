package com.mobilegh.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mobilegh.R
import com.mobilegh.i18n.tr
import com.mobilegh.ui.theme.Gh
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * 约束缩放后的偏移量，防止内容被拖拽移出可视区域。
 */
fun clampReadmeOffset(newOffset: Offset, currentScale: Float, size: IntSize): Offset {
    if (currentScale <= 1.02f || size.width <= 0 || size.height <= 0) {
        return Offset.Zero
    }
    val contentW = size.width.toFloat() * currentScale
    val contentH = size.height.toFloat() * currentScale
    val viewW = size.width.toFloat()
    val viewH = size.height.toFloat()

    val minX = if (contentW > viewW) viewW - contentW else 0f
    val maxX = 0f
    val clampedX = newOffset.x.coerceIn(minX, maxX)

    val minY = if (contentH > viewH) viewH - contentH else 0f
    val maxY = 0f
    val clampedY = newOffset.y.coerceIn(minY, maxY)

    return Offset(clampedX, clampedY)
}

/**
 * README 页面内直接双指捏合缩放与拖动平移手势检测器：
 * - 当 scale == 1.0f 时：单指滑动完全不拦截、不消费，父级列表垂直滚动与文字/链接点击 100% 顺畅工作；
 * - 只有检测到双指同时按下时才触发缩放，并拦截父级列表滚动；
 * - 当 scale > 1.05f 处于缩放状态时：支持单指全向拖动平移、双指继续缩放；
 * - 双指捏合缩小至 <= 1.02f 时自动归位重置。
 */
@Composable
fun Modifier.readmeInlineZoom(
    scale: Float,
    offset: Offset,
    contentSize: IntSize,
    onTransform: (newScale: Float, newOffset: Offset) -> Unit,
    horizontalOnly: Boolean = false,
): Modifier {
    val currentScale by rememberUpdatedState(scale)
    val currentOffset by rememberUpdatedState(offset)
    val currentContentSize by rememberUpdatedState(contentSize)
    val currentOnTransform by rememberUpdatedState(onTransform)

    return pointerInput(horizontalOnly) {
        fun clamp(offset: Offset, scale: Float): Offset {
            val bounded = clampReadmeOffset(offset, scale, currentContentSize)
            return if (horizontalOnly) Offset(bounded.x, 0f) else bounded
        }
        val touchSlop = viewConfiguration.touchSlop
        awaitEachGesture {
            val firstDown = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)

            var isZooming = false
            var isPanning = false
            var prevDist = 0f
            var prevCentroid = firstDown.position
            var downPos = firstDown.position
            var localScale = currentScale
            var localOffset = currentOffset

            do {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                val pressed = event.changes.filter { it.pressed }

                if (pressed.size >= 2) {
                    val p0 = pressed[0].position
                    val p1 = pressed[1].position
                    val dist = hypot(p0.x - p1.x, p0.y - p1.y)
                    val centroid = Offset((p0.x + p1.x) / 2f, (p0.y + p1.y) / 2f)

                    if (!isZooming) {
                        isZooming = true
                        isPanning = false
                        prevDist = dist
                        prevCentroid = centroid
                    } else {
                        if (prevDist > 0f && dist > 0f) {
                            val zoomRatio = dist / prevDist
                            val pan = centroid - prevCentroid
                            val oldScale = localScale
                            val targetScale = (oldScale * zoomRatio).coerceIn(1.0f, 4.0f)
                            val anchored = centroid - (centroid - localOffset) * (targetScale / oldScale)
                            val targetOffset = clamp(anchored + pan, targetScale)

                            if (targetScale <= 1.02f) {
                                localScale = 1.0f
                                localOffset = Offset.Zero
                                currentOnTransform(1.0f, Offset.Zero)
                            } else {
                                localScale = targetScale
                                localOffset = targetOffset
                                currentOnTransform(targetScale, targetOffset)
                            }
                        }
                        prevDist = dist
                        prevCentroid = centroid
                    }
                    event.changes.forEach { it.consume() }
                } else if (pressed.size == 1 && localScale > 1.05f) {
                    val p = pressed[0]
                    if (isZooming) {
                        isZooming = false
                        isPanning = true
                        prevCentroid = p.position
                        downPos = p.position
                    } else {
                        if (!isPanning) {
                            val moved = p.position - downPos
                            if (hypot(moved.x, moved.y) > touchSlop) {
                                isPanning = true
                                prevCentroid = downPos
                            }
                        }
                        if (isPanning) {
                            val pan = p.position - prevCentroid
                            val targetOffset = clamp(localOffset + pan, localScale)
                            val dx = targetOffset.x - localOffset.x
                            val dy = targetOffset.y - localOffset.y
                            val horizontalDominant = abs(pan.x) >= abs(pan.y)
                            // 横向拖动或纵向仍在缩放范围内移动时拦截，避免子级表格横向滚动抢走平移；
                            // 纵向已顶到缩放边界时放行给外层 LazyColumn 继续上下滚页面。
                            if (horizontalDominant || abs(dx) > 0.5f || abs(dy) > 0.5f) {
                                localOffset = targetOffset
                                currentOnTransform(localScale, targetOffset)
                                p.consume()
                            }
                        }
                    }
                    prevCentroid = p.position
                } else {
                    isZooming = false
                    isPanning = false
                    prevDist = 0f
                }
            } while (event.changes.any { it.pressed })

            if (localScale <= 1.02f && (currentScale != 1.0f || currentOffset != Offset.Zero)) {
                currentOnTransform(1.0f, Offset.Zero)
            }
        }
    }
}

/**
 * 页面内 README 原位缩放容器：
 * 将 README 内容包裹在 GPU 图层中，支持就地两指无级缩放与拖动平移。
 */
@Composable
fun ReadmeInlineZoomBox(
    scale: Float,
    offset: Offset,
    onTransform: (newScale: Float, newOffset: Offset) -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    var contentSize by remember { mutableStateOf(IntSize.Zero) }

    Box(
        modifier = modifier
            .clipToBounds()
            .readmeInlineZoom(
                scale = scale,
                offset = offset,
                contentSize = contentSize,
                onTransform = onTransform,
            ),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                    transformOrigin = TransformOrigin(0f, 0f)
                    translationX = offset.x
                    translationY = offset.y
                }
                .onSizeChanged { contentSize = it },
        ) {
            content()
        }
    }
}

/** Each lazy item takes up its scaled height; vertical gestures still scroll the outer list. */
@Composable
internal fun ReadmeChunkZoomBox(
    scale: Float,
    offset: Offset,
    onTransform: (Float, Offset) -> Unit,
    content: @Composable () -> Unit,
) {
    var size by remember { mutableStateOf(IntSize.Zero) }
    Box(
        Modifier.fillMaxWidth().clipToBounds().onSizeChanged { size = it }
            .readmeInlineZoom(scale, offset, size, onTransform, horizontalOnly = true),
    ) {
        Box(
            Modifier.layout { measurable, constraints ->
                val content = measurable.measure(constraints)
                layout(content.width, (content.height * scale).roundToInt().coerceIn(constraints.minHeight, constraints.maxHeight)) {
                    content.place(0, 0)
                }
            }.graphicsLayer {
                scaleX = scale
                scaleY = scale
                transformOrigin = TransformOrigin(0f, 0f)
                translationX = offset.x.coerceIn(size.width * (1f - scale), 0f)
            },
        ) { content() }
    }
}

/**
 * 缩放状态下显示的“瞬间还原”悬浮胶囊按钮。
 * 当 scale <= 1.05f 时完全不显示，不占空间、无多余按钮。
 */
@Composable
fun ReadmeZoomResetPill(
    scale: Float,
    onReset: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (scale <= 1.05f) return
    val g = Gh.c
    Surface(
        modifier = modifier
            .clip(RoundedCornerShape(24.dp))
            .clickable(onClick = onReset),
        shape = RoundedCornerShape(24.dp),
        color = g.canvasSubtle.copy(alpha = 0.96f),
        border = BorderStroke(1.dp, g.border),
        shadowElevation = 0.dp,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Oc(R.drawable.oc_sync, g.accent, 16.dp)
            Text(
                text = "${(scale * 100).toInt()}% · " + tr("还原"),
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                color = g.fg,
            )
        }
    }
}
