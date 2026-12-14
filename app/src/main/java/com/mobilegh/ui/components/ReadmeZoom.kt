package com.mobilegh.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.rememberScrollableState
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.center
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.toSize
import com.mobilegh.R
import com.mobilegh.i18n.tr
import com.mobilegh.ui.theme.Gh
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sign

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

internal class ReadmePinch(
    private var span: Float,
    private var scale: Float,
    private val slop: Float,
    private val padding: Float,
) {
    private var active = false

    fun scaleAt(distance: Float): Float {
        if (!active) {
            val change = distance - span
            if (abs(change) <= slop) return scale
            span += sign(change) * slop
            active = true
        }
        val target = scale * (distance + padding) / (span + padding)
        if (target < 1f || target > 4f) {
            span = distance
            scale = target.coerceIn(1f, 4f)
        }
        return if (target <= 1.02f) 1f else target.coerceAtMost(4f)
    }
}

internal class ReadmeFocus(
    val scale: Float,
    val start: Offset,
    origin: Offset,
    private val apply: (Float, Offset) -> Unit,
) {
    private val point = (start - origin) / scale

    fun move(center: Offset, target: Float) = apply(target, center - point * target)
}

@Composable
private fun Modifier.readmeGestures(
    inList: Boolean,
    zoomed: () -> Boolean,
    panOnDown: Boolean = true,
    focus: (Offset) -> ReadmeFocus?,
): Modifier {
    val canPan by rememberUpdatedState(zoomed)
    val locate by rememberUpdatedState(focus)
    return pointerInput(inList, panOnDown) {
        val slop = viewConfiguration.touchSlop
        val padding = 24.dp.toPx()
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            if (down.isConsumed) return@awaitEachGesture
            var anchor = if (panOnDown && canPan()) locate(down.position) else null
            var firstId = down.id
            var secondId: PointerId? = null
            var pinch: ReadmePinch? = null
            var captured = false
            var allowPan = anchor != null
            do {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                if (!allowPan && !captured && event.changes.size == 1) continue
                val pressed = event.changes.filter { it.pressed }
                if (pressed.size >= 2) {
                    val first = pressed[0]
                    val second = pressed[1]
                    val center = (first.position + second.position) / 2f
                    val span = (first.position - second.position).getDistance()
                    val currentPinch = pinch
                    val initial = anchor
                    if (currentPinch == null || initial == null || first.id != firstId || second.id != secondId) {
                        anchor = locate(center) ?: return@awaitEachGesture
                        firstId = first.id
                        secondId = second.id
                        pinch = ReadmePinch(span, anchor.scale, slop, padding)
                        captured = true
                    } else {
                        val target = currentPinch.scaleAt(span)
                        if (target > 1f || initial.scale > 1f || canPan()) initial.move(center, target)
                    }
                } else if (pressed.size == 1) {
                    val position = pressed.first().position
                    if (secondId != null) {
                        secondId = null
                        anchor = if (canPan()) locate(position) else null
                        allowPan = anchor != null
                    } else if (allowPan && anchor != null) {
                        val initial = anchor
                        val change = position - initial.start
                        if (!captured && change.getDistance() > slop) {
                            allowPan = !inList || abs(change.x) >= abs(change.y)
                            captured = allowPan
                        }
                        if (captured) initial.move(position, initial.scale)
                    }
                }
                if (captured) event.changes.forEach { it.consume() }
            } while (event.changes.any { it.pressed })
        }
    }
}

@Stable
internal class ReadmeZoomState(
    val list: LazyListState,
    scale: Float = 1f,
    shift: Float = 0f,
) {
    var scale by mutableFloatStateOf(scale)
        private set
    var shift by mutableFloatStateOf(shift)
        private set
    var viewport: LayoutCoordinates? = null
    val sections = mutableMapOf<String, LayoutCoordinates>()

    fun panBy(distance: Float): Float {
        val width = viewport?.takeIf { it.isAttached }?.size?.width ?: return 0f
        if (width <= 0 || scale <= 1f) return 0f
        val visibleWidth = width / scale
        val previous = shift
        shift = (previous + distance / visibleWidth).coerceIn(1f - scale, 0f)
        return (shift - previous) * visibleWidth
    }

    private fun bounds(key: String): Rect? {
        val parent = viewport?.takeIf { it.isAttached } ?: return null
        val section = sections[key]?.takeIf { it.isAttached && it.size.width > 0 } ?: return null
        return Rect(parent.localPositionOf(section, Offset.Zero), section.size.toSize())
    }

    fun focus(center: Offset): ReadmeFocus? {
        for (item in list.layoutInfo.visibleItemsInfo) {
            val key = item.key as? String ?: continue
            val bounds = bounds(key) ?: continue
            if (center !in bounds) continue
            val origin = bounds.topLeft + Offset(shift * bounds.width, 0f)
            val inset = bounds.top - item.offset
            return ReadmeFocus(scale, center, origin) { target, position ->
                val current = list.layoutInfo.visibleItemsInfo.firstOrNull { it.key == key }
                val resized = scale != target
                scale = target
                shift = ((position.x - bounds.left) / bounds.width).coerceIn(1f - target, 0f)
                val offset = (inset - position.y).roundToInt()
                if (resized || current?.offset != -offset) list.requestScrollToItem(current?.index ?: item.index, offset)
            }
        }
        return null
    }

    fun reset() {
        val center = viewport?.size?.toSize()?.center
        val anchor = center?.let(::focus)
        if (anchor != null) anchor.move(anchor.start, 1f)
        scale = 1f
        shift = 0f
    }
}

@Composable
internal fun rememberReadmeZoom(list: LazyListState): ReadmeZoomState = rememberSaveable(
    list,
    saver = listSaver(
        save = { listOf(it.scale, it.shift) },
        restore = { ReadmeZoomState(list, it[0], it[1]) },
    ),
) { ReadmeZoomState(list) }

@Composable
internal fun Modifier.readmeZoomViewport(zoom: ReadmeZoomState, panOnDown: Boolean = true): Modifier {
    DisposableEffect(zoom) {
        onDispose { zoom.viewport = null }
    }
    return onGloballyPositioned { zoom.viewport = it }
        .readmeGestures(inList = true, zoomed = { zoom.scale > 1f }, panOnDown = panOnDown, focus = zoom::focus)
}

@Composable
internal fun Modifier.markdownPan(zoom: ReadmeZoomState): Modifier {
    val zoomed by remember(zoom) { derivedStateOf { zoom.scale > 1f } }
    return scrollable(
        state = rememberScrollableState(zoom::panBy),
        orientation = Orientation.Horizontal,
        enabled = zoomed,
        flingBehavior = rememberDampedFlingBehavior(),
    )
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
        modifier.clipToBounds().onSizeChanged { contentSize = it }
            .readmeGestures(inList = false, zoomed = { scale > 1f }) { center ->
                ReadmeFocus(scale, center, offset) { target, position ->
                    onTransform(target, clampReadmeOffset(position, target, contentSize))
                }
            }
    ) {
        Box(Modifier.fillMaxSize().graphicsLayer {
            scaleX = scale
            scaleY = scale
            transformOrigin = TransformOrigin(0f, 0f)
            translationX = offset.x
            translationY = offset.y
        }) { content() }
    }
}

/** Each lazy item takes up its scaled height; vertical gestures still scroll the outer list. */
@Composable
internal fun ReadmeChunkZoomBox(
    zoom: ReadmeZoomState,
    itemKey: String,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    DisposableEffect(zoom, itemKey) {
        onDispose { zoom.sections.remove(itemKey) }
    }
    Box(modifier.fillMaxWidth().clipToBounds().onGloballyPositioned { zoom.sections[itemKey] = it }) {
        Box(
            Modifier.fillMaxWidth().layout { measurable, constraints ->
                val body = measurable.measure(constraints)
                val factor = zoom.scale
                val height = (body.height * factor).roundToInt().coerceIn(constraints.minHeight, constraints.maxHeight)
                layout(body.width, height) {
                    body.placeWithLayer(0, 0) {
                        scaleX = factor
                        scaleY = factor
                        transformOrigin = TransformOrigin(0f, 0f)
                        translationX = zoom.shift * body.width
                    }
                }
            },
        ) { content() }
    }
}

/**
 * 缩放状态下显示的“瞬间还原”悬浮胶囊按钮。
 * 当 scale <= 1.02f 时完全不显示，不占空间、无多余按钮。
 */
@Composable
fun ReadmeZoomResetPill(
    scale: Float,
    onReset: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (scale <= 1.02f) return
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
                text = "${(scale * 100).toInt()}%  " + tr("还原"),
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                color = g.fg,
            )
        }
    }
}
