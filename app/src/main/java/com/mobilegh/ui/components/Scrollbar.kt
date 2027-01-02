package com.mobilegh.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.DecayAnimationSpec
import androidx.compose.animation.core.animateDecay
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.exponentialDecay
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.MutatePriority
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.FlingBehavior
import androidx.compose.foundation.gestures.ScrollScope
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.gestures.stopScroll
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mobilegh.R
import com.mobilegh.i18n.tr
import com.mobilegh.ui.theme.Gh
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/** 指数阻尼惯性滑动参数：平滑减速、自然渐停，不突兀急刹 */
internal const val DAMPED_FLING_FRICTION = 0.72f
internal const val DAMPED_FLING_VELOCITY_THRESHOLD = 12f
private const val LAST_ITEM_END_OFFSET = Int.MAX_VALUE / 2

internal class DampedFlingBehavior(
    private val decay: DecayAnimationSpec<Float>,
) : FlingBehavior {
    override suspend fun ScrollScope.performFling(initialVelocity: Float): Float {
        if (!initialVelocity.isFinite()) return 0f
        if (abs(initialVelocity) <= DAMPED_FLING_VELOCITY_THRESHOLD) return initialVelocity
        var velocityLeft = 0f
        var lastValue = 0f
        AnimationState(initialValue = 0f, initialVelocity = initialVelocity)
            .animateDecay(decay) {
                val delta = value - lastValue
                lastValue = value
                if (delta != 0f && abs(delta - scrollBy(delta)) > 0.5f) {
                    velocityLeft = velocity
                    cancelAnimation()
                }
            }
        return velocityLeft
    }
}

/** 丝滑指数阻尼滑动：松手后按粘性阻尼渐进减速至停止，触边立即把余速交给弹性过滚。 */
@Composable
fun rememberDampedFlingBehavior(
    frictionMultiplier: Float = DAMPED_FLING_FRICTION,
): FlingBehavior {
    val decay = remember(frictionMultiplier) {
        exponentialDecay<Float>(
            frictionMultiplier = frictionMultiplier,
            absVelocityThreshold = DAMPED_FLING_VELOCITY_THRESHOLD,
        )
    }
    return remember(decay) { DampedFlingBehavior(decay) }
}

/**
 * 右侧滚动进度条（所有可滚动的列表和页面共用）。
 *
 * - 内容超过一屏时始终保持淡雅可见，滚动时高亮加深，停下约 1.2 秒后回落到静止透明度；
 * - 静止状态仅在沿纵轴拖动超过阈值后接管滑块，不拦截右侧按钮点击和边缘横向手势；
 * - 滚动中或高亮期间按住滑块即可立即拖动快速定位（长讨论、长文件不用一直甩）；
 * - 直接画在列表上（绘制阶段读取滚动位置），滚动时不会触发额外的重组。
 */
private class ScrollbarThumb(val persistent: Boolean = true) {
    val idleAlpha = if (persistent) 0.68f else 0f
    val opacity = Animatable(idleAlpha)
    var start = 0f
    var length = 0f
    var travel = 0f
    var dragging by mutableStateOf(false)
    var dragFraction by mutableFloatStateOf(0f)
}

@Composable
private fun ScrollbarVisibility(
    state: ScrollableState,
    thumb: ScrollbarThumb,
    recentAlpha: Float,
) {
    val active = thumb.dragging || state.isScrollInProgress
    LaunchedEffect(thumb, active) {
        val opacity = thumb.opacity
        if (active) {
            opacity.animateTo(1f)
        } else if (opacity.targetValue != thumb.idleAlpha || opacity.value != thumb.idleAlpha) {
            if (opacity.value != recentAlpha) launch { opacity.animateTo(recentAlpha) }
            delay(1200)
            opacity.animateTo(thumb.idleAlpha)
        }
    }
}

@Composable
private fun Modifier.thumbDrag(
    state: ScrollableState,
    thumb: ScrollbarThumb,
    vertical: Boolean,
    onDrag: (Float) -> Unit,
    onDragStateChange: ((ScrollbarDragState) -> Unit)? = null,
    sectionFractions: () -> List<Float> = { emptyList() },
): Modifier = key(state) {
    ScrollbarVisibility(state, thumb, recentAlpha = if (vertical) 1f else 0.85f)
    val drag by rememberUpdatedState(onDrag)
    val notifyDrag by rememberUpdatedState(onDragStateChange)
    val fractionsOf by rememberUpdatedState(sectionFractions)
    pointerInput(thumb, vertical) {
        val touchWidth = (if (vertical) 32.dp else 30.dp).toPx()
        val slack = (if (vertical) 24.dp else 20.dp).toPx()
        val inset = (if (vertical) 8.dp else 6.dp).toPx()
        val touchSlop = viewConfiguration.touchSlop
        coroutineScope {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                if (down.isConsumed || currentEvent.changes.size != 1) return@awaitEachGesture
                if (!thumb.persistent && thumb.opacity.value <= 0.5f) return@awaitEachGesture
                val distance = if (vertical) size.width - down.position.x else size.height - down.position.y
                val origin = if (vertical) down.position.y else down.position.x
                val travel = thumb.travel
                if (distance < 0f || distance > touchWidth || thumb.length <= 0f || travel <= 0f ||
                    origin < thumb.start - slack || origin > thumb.start + thumb.length + slack
                ) return@awaitEachGesture

                val immediateGrab = !vertical || !thumb.persistent || state.isScrollInProgress || thumb.opacity.value > thumb.idleAlpha + 0.12f
                val length = thumb.length
                val center = thumb.start + length / 2f
                var startPosition = origin
                if (immediateGrab) {
                    down.consume()
                } else {
                    // 静止态不吞掉右侧按钮点击或横向手势，沿纵轴拖过阈值后再接管滚动条。
                    var confirmed = false
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val change = event.changes.singleOrNull() ?: return@awaitEachGesture
                        if (change.id != down.id || change.isConsumed || !change.pressed || thumb.length <= 0f) return@awaitEachGesture
                        val dy = change.position.y - down.position.y
                        val dx = change.position.x - down.position.x
                        if (abs(dx) > touchSlop && abs(dx) > abs(dy)) return@awaitEachGesture
                        if (abs(dy) > touchSlop && abs(dy) >= abs(dx)) {
                            change.consume()
                            startPosition = change.position.y
                            confirmed = true
                            break
                        }
                    }
                    if (!confirmed) return@awaitEachGesture
                }
                if (state.isScrollInProgress) {
                    launch(start = CoroutineStart.UNDISPATCHED) { state.stopScroll(MutatePriority.UserInput) }
                }
                val initialPosition = if (immediateGrab) center else center + (startPosition - origin)
                val start = scrollbarFraction(initialPosition, inset, travel + length, length)
                thumb.dragFraction = start
                thumb.dragging = true
                try {
                    if (!immediateGrab) drag(start)
                    notifyDrag?.invoke(ScrollbarDragState(true, start, fractionsOf()))
                    while (true) {
                        val change = awaitPointerEvent(PointerEventPass.Initial).changes.singleOrNull() ?: break
                        if (change.id != down.id || change.isConsumed || thumb.length <= 0f) break
                        change.consume()
                        val position = if (vertical) change.position.y else change.position.x
                        val fraction = scrollbarFraction(center + (position - origin), inset, travel + length, length)
                        if (fraction != thumb.dragFraction) {
                            thumb.dragFraction = fraction
                            drag(fraction)
                            notifyDrag?.invoke(ScrollbarDragState(true, fraction, fractionsOf()))
                        }
                        if (!change.pressed) break
                    }
                } finally {
                    thumb.dragging = false
                    notifyDrag?.invoke(ScrollbarDragState(false, thumb.dragFraction))
                }
            }
        }
    }
}

/** 拖动位置换算成滑块进度（0 顶部，1 底部）：手指对准滑块中心 */
internal fun scrollbarFraction(touchY: Float, trackTop: Float, trackHeight: Float, thumbHeight: Float): Float {
    val range = trackHeight - thumbHeight
    if (range <= 0f) return 0f
    return ((touchY - trackTop - thumbHeight / 2f) / range).coerceIn(0f, 1f)
}

/**
 * 进度换算成列表位置（第几项、项内偏移）。见过的项用真实高度，没见过的用中位数估算，
 * 与 [estimateScrollProgress] 用同一套估算，拖到哪里滑块就停在哪里。
 */
internal fun estimateScrollTarget(total: Int, knownSizes: Map<Int, Int>, viewportPx: Float, fraction: Float): Pair<Int, Int> =
    ScrollMeasurements(knownSizes).target(total, viewportPx, fraction)

/** 滚动条上的章节节点（例如 README 大纲标题），仅在直接拖拽滚动条且处于对应区间时展开圆点与大纲。 */
@Immutable
data class ScrollbarSectionNode(
    val id: String,
    val title: String,
    val level: Int,
    val fraction: Float,
    val itemIndex: Int,
    /** 标题在所属列表项内的位置，0 为项顶。译文改变项高后仍按这个比例落在项内。 */
    val intra: Float = 0f,
)

/** 滚动条直接拖拽状态快照：只有用户按住右侧滑块拖拽时 [dragging] 才为 true；普通滑动列表始终为 false。 */
@Immutable
data class ScrollbarDragState(
    val dragging: Boolean = false,
    val fraction: Float = 0f,
    /** 拖动期间按行高算出的大纲进度，与 [fraction] 同一套坐标。松手后清空。 */
    val sectionFractions: List<Float> = emptyList(),
)

/** 将 README 标题映射为滚动条上的单调进度节点（0f..1f）。 */
internal fun buildReadmeScrollbarNodes(
    headings: List<ReadmeHeading>,
    readmeIndex: Int,
    totalItems: Int,
    chunkFor: (String) -> Int?,
): List<ScrollbarSectionNode> {
    if (headings.isEmpty() || totalItems <= 0) return emptyList()
    val denom = (totalItems - 1).coerceAtLeast(1).toFloat()
    val readmeStart = (readmeIndex.toFloat() / denom).coerceIn(0f, 0.92f)
    val rawItems = headings.map { h ->
        val chunk = chunkFor(h.anchor)
        if (chunk != null) (readmeIndex + 1 + chunk).coerceIn(readmeIndex, totalItems - 1) else readmeIndex
    }
    val allInSingleItem = rawItems.all { it == readmeIndex }
    if (allInSingleItem) {
        val span = (0.98f - readmeStart).coerceAtLeast(0.08f)
        return headings.mapIndexed { i, h ->
            val t = if (headings.size == 1) 0f else i.toFloat() / (headings.size - 1)
            ScrollbarSectionNode(
                id = h.anchor,
                title = h.text,
                level = h.level,
                fraction = (readmeStart + span * t).coerceIn(0f, 1f),
                itemIndex = readmeIndex,
                intra = t,
            )
        }
    }
    val out = ArrayList<ScrollbarSectionNode>(headings.size)
    var i = 0
    while (i < headings.size) {
        val itemIdx = rawItems[i]
        var j = i + 1
        while (j < headings.size && rawItems[j] == itemIdx) j++
        val startFrac = (itemIdx.toFloat() / denom).coerceIn(0f, 1f)
        val endFrac = ((itemIdx + 1).coerceAtMost(totalItems - 1).toFloat() / denom).coerceIn(startFrac, 1f)
        val groupCount = j - i
        for (k in 0 until groupCount) {
            val h = headings[i + k]
            val sub = if (groupCount == 1) 0f else k.toFloat() / groupCount
            val frac = (startFrac + (endFrac - startFrac) * sub).coerceIn(0f, 1f)
            out += ScrollbarSectionNode(
                id = h.anchor,
                title = h.text,
                level = h.level,
                fraction = frac,
                itemIndex = itemIdx,
                intra = sub,
            )
        }
        i = j
    }
    return out
}

/** 为 Release 列表构造滚动条版本预览节点；随分页加载动态扩展。 */
internal fun buildReleaseScrollbarNodes(
    items: List<Pair<String, String>>,
    firstItemIndex: Int,
    totalItems: Int,
): List<ScrollbarSectionNode> {
    if (items.isEmpty()) return emptyList()
    val span = (totalItems - 1).coerceAtLeast(1).toFloat()
    return items.mapIndexed { idx, (id, title) ->
        val itemIndex = firstItemIndex + idx
        ScrollbarSectionNode(
            id = id,
            title = title,
            level = 1,
            itemIndex = itemIndex,
            fraction = (itemIndex / span).coerceIn(0f, 1f),
        )
    }
}

/**
 * 用滚动条同一套高度估算放置大纲节点。
 * 节点上的 [ScrollbarSectionNode.fraction] 只按列表下标等分；译文把 README 块拉高后，
 * 等分位置会和按行高拖动落到的章节错开。没有测量时保留等分结果。
 */
internal fun measuredSectionFractions(
    nodes: List<ScrollbarSectionNode>,
    measurements: ScrollMeasurements,
    total: Int,
    viewportPx: Float,
    reverseLayout: Boolean = false,
): List<Float> {
    if (nodes.isEmpty() || total <= 0) return emptyList()
    return nodes.map { node ->
        val height = measurements.itemContentHeight(node.itemIndex)
        // 比例为 1 时停在项内最后一像素，避免落到下一项的顶部。
        val offset = if (height <= 1 || node.intra <= 0f) 0 else (node.intra * (height - 1)).toInt()
        val fraction = measurements.fractionAt(total, viewportPx, node.itemIndex, offset) ?: node.fraction
        if (reverseLayout) 1f - fraction else fraction
    }
}

/** 计算当前拖拽位置对应的 README 大纲节点下标；未进入 README 区域时返回 -1。 */
internal fun activeScrollbarNodeIndex(
    nodes: List<ScrollbarSectionNode>,
    dragFraction: Float,
    firstVisibleIndex: Int,
    readmeIndex: Int,
    measuredFractions: List<Float> = emptyList(),
): Int {
    if (nodes.isEmpty()) return -1
    val measured = if (measuredFractions.size == nodes.size) measuredFractions else emptyList()
    fun at(idx: Int) = measured.getOrElse(idx) { nodes[idx].fraction }
    val firstFrac = at(0)
    if (firstVisibleIndex < readmeIndex && dragFraction < firstFrac - 0.02f) return -1
    var active = 0
    for (idx in nodes.indices) {
        if (at(idx) <= dragFraction + 0.015f) active = idx else break
    }
    return active
}

/** 轨道上最多展示 [maxMarkers] 个圆点，避免长文档节点过密堆叠，但始终保留当前激活节点。 */
internal fun sampleTrackMarkerIndices(total: Int, activeIndex: Int, maxMarkers: Int = 12): List<Int> {
    if (total <= 0) return emptyList()
    if (total <= maxMarkers) return (0 until total).toList()
    val picked = LinkedHashSet<Int>(maxMarkers + 1)
    for (k in 0 until maxMarkers) {
        val idx = ((k.toFloat() / (maxMarkers - 1)) * (total - 1)).roundToInt().coerceIn(0, total - 1)
        picked.add(idx)
    }
    if (activeIndex in 0 until total) picked.add(activeIndex)
    return picked.sorted()
}

/** 左侧悬浮大纲卡的滑动窗口：长 README 有几十个标题时始终把当前定位标题居中展示。 */
internal fun visibleOutlineWindow(total: Int, activeIndex: Int, maxVisible: Int = 9): IntRange {
    if (total <= 0) return IntRange.EMPTY
    if (total <= maxVisible) return 0 until total
    val center = activeIndex.coerceIn(0, total - 1)
    val half = maxVisible / 2
    val start = (center - half).coerceIn(0, total - maxVisible)
    return start until (start + maxVisible)
}

/** 计算滑块显示高度：在常规页与卡片弹窗内分别限制最大长度，避免内容仅略微超出时滑块拉成一整条粗长灰杠。 */
internal fun computeScrollbarThumbLength(
    trackPx: Float,
    viewportFraction: Float,
    minThumbPx: Float,
    maxThumbPx: Float,
): Float {
    if (trackPx <= 0f) return 0f
    val minClamped = minThumbPx.coerceAtMost(trackPx)
    val maxClamped = maxThumbPx.coerceIn(minClamped, trackPx)
    return (trackPx * viewportFraction).coerceIn(minClamped, maxClamped)
}

/**
 * 公共部分：显示 / 淡出、绘制滑块、拖动。[progress] 在绘制阶段调用，返回 null 表示内容不足一屏（不显示）；
 * [onDrag] 收到 0..1 的目标进度。
 */
@Composable
private fun Modifier.scrollbar(
    state: ScrollableState,
    progress: () -> ScrollProgress?,
    onDrag: (Float) -> Unit,
    compact: Boolean = false,
    sectionNodes: List<ScrollbarSectionNode> = emptyList(),
    showSectionNodes: () -> Boolean = { false },
    activeSectionIndex: () -> Int = { -1 },
    onDragStateChange: ((ScrollbarDragState) -> Unit)? = null,
    sectionFractions: () -> List<Float> = { emptyList() },
): Modifier {
    val g = Gh.c
    val density = LocalDensity.current
    val geo = remember(state) { ScrollbarThumb(persistent = true) }
    val showExpandedTrack = sectionNodes.isNotEmpty() && geo.dragging && showSectionNodes()
    var lastActiveSection by remember(state, sectionNodes) { mutableIntStateOf(-1) }
    if (showExpandedTrack) {
        val current = activeSectionIndex()
        if (current >= 0) lastActiveSection = current
    }
    val activeIdx = lastActiveSection
    val markers = remember(sectionNodes.size, activeIdx) {
        sampleTrackMarkerIndices(sectionNodes.size, activeIdx)
    }
    val expansion = if (sectionNodes.isEmpty()) null else animateFloatAsState(
        targetValue = if (showExpandedTrack) 1f else 0f,
        animationSpec = tween(durationMillis = if (showExpandedTrack) 160 else 280),
        label = "scrollbarExpand",
    )
    val color = g.fgMuted
    val railFill = g.canvas
    val railBorder = g.border
    val accent = g.accent
    val margin = with(density) { 2.dp.toPx() }
    val inset = with(density) { 8.dp.toPx() }
    val thinNormal = with(density) { 3.5.dp.toPx() }
    val thickNormal = with(density) { 6.dp.toPx() }
    val thinCompact = with(density) { 3.dp.toPx() }
    val thickCompact = with(density) { 5.dp.toPx() }
    val compactHeightThreshold = with(density) { 560.dp.toPx() }
    val maxThumbNormal = with(density) { 88.dp.toPx() }
    val maxThumbCompact = with(density) { 52.dp.toPx() }
    val expandedRailW = with(density) { 16.dp.toPx() }
    val expandedMargin = with(density) { 4.dp.toPx() }
    val dotRadius = with(density) { 3.dp.toPx() }
    val activeDotRadius = with(density) { 4.5.dp.toPx() }
    val activeHaloRadius = with(density) { 7.5.dp.toPx() }
    val strokeW = with(density) { 1.25.dp.toPx() }
    val stroke = remember(strokeW) { Stroke(width = strokeW) }
    val minThumb = with(density) { 26.dp.toPx() }
    return this
        .thumbDrag(state, geo, vertical = true, onDrag, onDragStateChange, sectionFractions)
        .drawWithContent {
            drawContent()
            val alpha = geo.opacity.value
            val track = size.height - inset * 2
            if (alpha <= 0f || track <= 0f || (!state.canScrollForward && !state.canScrollBackward)) {
                geo.length = 0f
                return@drawWithContent
            }
            val isCompact = compact || size.height < compactHeightThreshold
            val dragging = geo.dragging
            val offset = if (dragging) {
                geo.dragFraction
            } else {
                val position = progress() ?: run { geo.length = 0f; return@drawWithContent }
                val maxThumb = if (isCompact) minOf(track * 0.20f, maxThumbCompact) else minOf(track * 0.26f, maxThumbNormal)
                geo.length = computeScrollbarThumbLength(track, position.size, minThumb, maxThumb)
                position.offset
            }
            val thumb = geo.length.coerceAtMost(track)
            geo.travel = track - thumb
            val top = inset + geo.travel * offset
            val w = if (isCompact) {
                if (dragging) thickCompact else thinCompact
            } else {
                if (dragging) thickNormal else thinNormal
            }
            geo.start = top
            val nodes = sectionNodes
            val expandAlpha = expansion?.value ?: 0f
            if (expandAlpha > 0.01f && nodes.isNotEmpty() && track > thumb) {
                val railLeft = size.width - expandedRailW - expandedMargin
                val railCenterX = railLeft + expandedRailW / 2f
                val railCorner = CornerRadius(expandedRailW / 2f, expandedRailW / 2f)
                // 展开的节点轨道底条
                drawRoundRect(
                    color = railFill.copy(alpha = 0.92f * expandAlpha),
                    topLeft = Offset(railLeft, inset),
                    size = Size(expandedRailW, track),
                    cornerRadius = railCorner,
                )
                drawRoundRect(
                    color = railBorder.copy(alpha = 0.85f * expandAlpha),
                    topLeft = Offset(railLeft, inset),
                    size = Size(expandedRailW, track),
                    cornerRadius = railCorner,
                    style = stroke,
                )
                // 轨道内当前滑块区段高亮
                drawRoundRect(
                    color = accent.copy(alpha = 0.22f * expandAlpha),
                    topLeft = Offset(railLeft + strokeW, top),
                    size = Size((expandedRailW - strokeW * 2f).coerceAtLeast(2f), thumb),
                    cornerRadius = CornerRadius(expandedRailW / 2f, expandedRailW / 2f),
                )
                // 绘制 README 章节圆点节点
                val usableRange = track - thumb
                val measured = sectionFractions()
                for (marker in markers.indices) {
                    val mIdx = markers[marker]
                    val node = nodes[mIdx]
                    val frac = measured.getOrElse(mIdx) { node.fraction }
                    val cy = inset + thumb / 2f + usableRange * frac.coerceIn(0f, 1f)
                    if (mIdx == activeIdx) {
                        drawCircle(
                            color = accent.copy(alpha = 0.24f * expandAlpha),
                            radius = activeHaloRadius * expandAlpha,
                            center = Offset(railCenterX, cy),
                        )
                        drawCircle(
                            color = accent.copy(alpha = expandAlpha),
                            radius = activeDotRadius * expandAlpha,
                            center = Offset(railCenterX, cy),
                        )
                    } else {
                        drawCircle(
                            color = railFill.copy(alpha = expandAlpha),
                            radius = dotRadius * expandAlpha,
                            center = Offset(railCenterX, cy),
                        )
                        drawCircle(
                            color = color.copy(alpha = 0.85f * expandAlpha),
                            radius = dotRadius * expandAlpha,
                            center = Offset(railCenterX, cy),
                            style = stroke,
                        )
                    }
                }
            } else {
                drawRoundRect(
                    color = color.copy(alpha = (if (dragging) 0.94f else 0.72f) * alpha),
                    topLeft = Offset(size.width - w - margin, top),
                    size = Size(w, thumb),
                    cornerRadius = CornerRadius(w / 2f, w / 2f),
                )
            }
        }
}

/** LazyColumn 的滚动条：加在列表自身（或列表所在的可视区域）的 Modifier 上 */
@Composable
fun Modifier.lazyScrollbar(
    state: LazyListState,
    sectionNodes: List<ScrollbarSectionNode> = emptyList(),
    showSectionNodes: () -> Boolean = { false },
    activeSectionIndex: () -> Int = { -1 },
    onDragStateChange: ((ScrollbarDragState) -> Unit)? = null,
): Modifier {
    val sizes = remember(state) { ScrollMeasurements() }
    val sectionFractions = {
        val info = state.layoutInfo
        val viewport = (info.viewportEndOffset - info.viewportStartOffset).toFloat()
        measuredSectionFractions(sectionNodes, sizes, info.totalItemsCount, viewport, info.reverseLayout)
    }
    return scrollbar(
        state = state,
        sectionNodes = sectionNodes,
        showSectionNodes = showSectionNodes,
        activeSectionIndex = activeSectionIndex,
        onDragStateChange = onDragStateChange,
        sectionFractions = sectionFractions,
        progress = {
            val info = state.layoutInfo
            sizes.updateLayout(
                total = info.totalItemsCount,
                widthPx = info.viewportSize.width,
                spacingPx = info.mainAxisItemSpacing,
                paddingPx = info.beforeContentPadding + info.afterContentPadding,
            )
            val visible = info.visibleItemsInfo
            for (position in visible.indices) {
                val item = visible[position]
                sizes.record(item.index, item.size)
            }
            val progress = sizes.progress(
                total = info.totalItemsCount,
                viewportPx = (info.viewportEndOffset - info.viewportStartOffset).toFloat(),
                firstIndex = state.firstVisibleItemIndex,
                firstOffsetPx = state.firstVisibleItemScrollOffset,
                atEnd = !state.canScrollForward,
            )
            if (info.reverseLayout && progress != null) progress.copy(offset = 1f - progress.offset) else progress
        },
        onDrag = { fraction ->
            val info = state.layoutInfo
            val total = info.totalItemsCount
            val target = if (info.reverseLayout) 1f - fraction else fraction
            if (total > 0 && target == 1f) {
                state.requestScrollToItem(total - 1, LAST_ITEM_END_OFFSET)
            } else if (total > 0) {
                val viewport = (info.viewportEndOffset - info.viewportStartOffset).toFloat()
                val (index, offset) = sizes.target(total, viewport, target)
                if (index != state.firstVisibleItemIndex || offset != state.firstVisibleItemScrollOffset) {
                    state.requestScrollToItem(index, offset)
                }
            }
        },
    )
}

private fun ScrollState.dragToFraction(fraction: Float) {
    val max = maxValue
    if (max !in 1 until Int.MAX_VALUE) return
    val delta = (fraction * max).roundToInt() - value
    if (delta != 0) dispatchRawDelta(delta.toFloat())
}

/** verticalScroll 页面的滚动条：放在 verticalScroll 之前，画在可视区域上 */
@Composable
fun Modifier.columnScrollbar(state: ScrollState, compact: Boolean = false): Modifier = scrollbar(
    state = state,
    compact = compact,
    progress = {
        val max = state.maxValue
        val viewport = state.viewportSize
        if (max <= 0 || max == Int.MAX_VALUE || viewport <= 0) null
        else ScrollProgress(
            size = (viewport.toFloat() / (viewport + max)).coerceIn(0.05f, 1f),
            offset = (state.value.toFloat() / max).coerceIn(0f, 1f),
        )
    },
    onDrag = state::dragToFraction,
)

/** 带滚动条的 verticalScroll（使用指数阻尼惯性渐停） */
@Composable
fun Modifier.verticalScrollWithBar(
    state: ScrollState = rememberScrollState(),
    enabled: Boolean = true,
    compact: Boolean = false,
): Modifier = (if (enabled) columnScrollbar(state, compact = compact) else this)
    .verticalScroll(state, enabled = enabled, flingBehavior = rememberDampedFlingBehavior())

internal fun hScrollbarFraction(touchX: Float, trackLeft: Float, trackWidth: Float, thumbWidth: Float): Float {
    return scrollbarFraction(touchX, trackLeft, trackWidth, thumbWidth)
}

/**
 * 横向滚动条（表格、代码块等横向滚动区域共用）。
 *
 * - 当内容超出可视宽度时显示横向滚动条，帮助用户感知总宽度与当前滑动进度；
 * - 滑动中高亮显示，停止后保持微弱可见（告知用户该块可横向滑动及整体宽度）；
 * - 支持按住滑块左右拖动快速定位；
 * - 直接画在可视区域底部，不触发额外的重组。
 */
@Composable
fun Modifier.horizontalScrollbar(
    state: ScrollState,
    persistent: Boolean = true,
): Modifier {
    val g = Gh.c
    val density = LocalDensity.current
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val geo = remember(state, persistent) { ScrollbarThumb(persistent) }
    val color = g.fgMuted
    val trackBg = g.borderMuted
    val margin = with(density) { 2.dp.toPx() }
    val inset = with(density) { 6.dp.toPx() }
    val thin = with(density) { 3.dp.toPx() }
    val thick = with(density) { 5.dp.toPx() }
    val minThumb = with(density) { 24.dp.toPx() }

    return this
        .thumbDrag(
            state, geo, vertical = false,
            onDrag = { state.dragToFraction(if (rtl) 1f - it else it) },
        )
        .drawWithContent {
            drawContent()
            val alpha = geo.opacity.value
            val max = state.maxValue
            val viewport = state.viewportSize
            val track = size.width - inset * 2
            if (max <= 0 || max == Int.MAX_VALUE || viewport <= 0 || alpha <= 0f || track <= 0f) {
                geo.length = 0f
                return@drawWithContent
            }
            val dragging = geo.dragging
            val offset = if (dragging) {
                geo.dragFraction
            } else {
                val progressSize = (viewport.toFloat() / (viewport + max)).coerceIn(0.05f, 1f)
                geo.length = (track * progressSize).coerceIn(minThumb.coerceAtMost(track), track)
                val progress = (state.value.toFloat() / max).coerceIn(0f, 1f)
                if (rtl) 1f - progress else progress
            }
            val thumb = geo.length.coerceAtMost(track)
            geo.travel = track - thumb
            val left = inset + geo.travel * offset
            val h = if (dragging) thick else thin
            val top = size.height - h - margin
            geo.start = left

            // 绘制横向轨道底色，直观展示横向总长度
            drawRoundRect(
                color = trackBg.copy(alpha = 0.42f * alpha),
                topLeft = Offset(inset, top),
                size = Size(track, h),
                cornerRadius = CornerRadius(h / 2f, h / 2f),
            )
            // 绘制横向滑块
            drawRoundRect(
                color = color.copy(alpha = (if (dragging) 0.94f else 0.72f) * alpha),
                topLeft = Offset(left, top),
                size = Size(thumb, h),
                cornerRadius = CornerRadius(h / 2f, h / 2f),
            )
        }
}

/** 带横向滚动条的 horizontalScroll（使用指数阻尼惯性渐停） */
@Composable
fun Modifier.horizontalScrollWithBar(
    state: ScrollState = rememberScrollState(),
    persistent: Boolean = true,
): Modifier = horizontalScrollbar(state, persistent).horizontalScroll(state, flingBehavior = rememberDampedFlingBehavior())

/**
 * 当前所在列表是否正在滑动的零重组读取入口：
 * 通过 lambda 仅在协程（如翻译防抖、滚动稳态提交）中读取 `state.isScrollInProgress`，
 * 避免在组合阶段读取导致起滑/停滑触发全树重组。
 */
internal val LocalListScrolling = androidx.compose.runtime.staticCompositionLocalOf<() -> Boolean> { { false } }

/** 带右侧滚动条的 LazyColumn，参数与 LazyColumn 一致，默认启用指数阻尼惯性渐停 */
@Composable
fun ScrollbarLazyColumn(
    modifier: Modifier = Modifier,
    state: LazyListState = rememberLazyListState(),
    contentPadding: PaddingValues = PaddingValues(0.dp),
    reverseLayout: Boolean = false,
    verticalArrangement: Arrangement.Vertical = if (!reverseLayout) Arrangement.Top else Arrangement.Bottom,
    horizontalAlignment: Alignment.Horizontal = Alignment.Start,
    flingBehavior: FlingBehavior = rememberDampedFlingBehavior(),
    userScrollEnabled: Boolean = true,
    sectionNodes: List<ScrollbarSectionNode> = emptyList(),
    showSectionNodes: () -> Boolean = { false },
    activeSectionIndex: () -> Int = { -1 },
    onDragStateChange: ((ScrollbarDragState) -> Unit)? = null,
    content: LazyListScope.() -> Unit,
) {
    val isScrolling = remember(state) { { state.isScrollInProgress } }
    androidx.compose.runtime.CompositionLocalProvider(LocalListScrolling provides isScrolling) {
        LazyColumn(
            modifier = if (!userScrollEnabled) modifier else modifier.lazyScrollbar(
                state = state,
                sectionNodes = sectionNodes,
                showSectionNodes = showSectionNodes,
                activeSectionIndex = activeSectionIndex,
                onDragStateChange = onDragStateChange,
            ),
            state = state,
            contentPadding = contentPadding,
            reverseLayout = reverseLayout,
            verticalArrangement = verticalArrangement,
            horizontalAlignment = horizontalAlignment,
            flingBehavior = flingBehavior,
            userScrollEnabled = userScrollEnabled,
            content = content,
        )
    }
}

/**
 * 拖拽右侧滚动条时在滚动条左侧淡入显示的 README 大纲悬浮卡：
 * - 仅在直接拖拽滚动条且位于 README 区间时淡入，松手后自然淡出；普通滑动屏幕绝不出现。
 * - 高亮当前所在章节，与右侧展开轨道上的圆点节点同步联动。
 */
@Composable
fun ScrollbarOutlineOverlay(
    visible: Boolean,
    nodes: List<ScrollbarSectionNode>,
    activeIndex: Int,
    modifier: Modifier = Modifier,
    title: String = tr("README 大纲"),
    @androidx.annotation.DrawableRes icon: Int = R.drawable.oc_book,
) {
    val g = Gh.c
    var lastActive by remember { mutableIntStateOf(0) }
    if (activeIndex in nodes.indices) lastActive = activeIndex
    val alpha by animateFloatAsState(
        targetValue = if (visible && nodes.isNotEmpty() && activeIndex in nodes.indices) 1f else 0f,
        animationSpec = tween(durationMillis = if (visible) 160 else 280),
        label = "scrollbarOutlineAlpha",
    )
    val rendered by remember { derivedStateOf { alpha > 0.01f } }
    if (!rendered || nodes.isEmpty()) return
    val safeActive = lastActive.coerceIn(0, nodes.lastIndex)
    val window = visibleOutlineWindow(nodes.size, safeActive, maxVisible = 9)
    val minLevel = remember(nodes) { nodes.minOfOrNull { it.level } ?: 1 }
    Surface(
        modifier = modifier
            .widthIn(min = 176.dp, max = 232.dp)
            .graphicsLayer {
                this.alpha = alpha
                translationX = (1f - alpha) * 14.dp.toPx()
            },
        shape = RoundedCornerShape(12.dp),
        color = g.canvas,
        border = BorderStroke(1.dp, g.border),
        shadowElevation = 6.dp,
    ) {
        Column(Modifier.padding(vertical = 8.dp)) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Oc(icon, g.accent, 13.dp)
                Spacer(Modifier.width(6.dp))
                Text(
                    title,
                    color = g.fg,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    "${safeActive + 1}/${nodes.size}",
                    color = g.accent,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(g.accent.copy(alpha = 0.12f))
                        .padding(horizontal = 6.dp, vertical = 1.dp),
                )
            }
            HDivider(Modifier.padding(vertical = 4.dp))
            if (window.first > 0) {
                Text(
                    "···",
                    color = g.fgMuted,
                    fontSize = 11.sp,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 1.dp),
                )
            }
            for (idx in window) {
                val node = nodes[idx]
                val isCurrent = idx == safeActive
                val indent = ((node.level - minLevel).coerceIn(0, 2) * 10).dp
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 6.dp, vertical = 1.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(if (isCurrent) g.accent.copy(alpha = 0.14f) else Color.Transparent)
                        .padding(start = 8.dp + indent, end = 8.dp, top = 5.dp, bottom = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier
                            .size(if (isCurrent) 7.dp else 5.dp)
                            .clip(CircleShape)
                            .then(
                                if (isCurrent) Modifier.background(g.accent)
                                else Modifier.border(1.2.dp, g.fgMuted.copy(alpha = 0.75f), CircleShape)
                            ),
                    )
                    Spacer(Modifier.width(7.dp))
                    Text(
                        node.title,
                        color = if (isCurrent) g.accent else g.fgMuted,
                        fontSize = if (isCurrent) 12.sp else 11.5.sp,
                        fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Normal,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (window.last < nodes.lastIndex) {
                Text(
                    "···",
                    color = g.fgMuted,
                    fontSize = 11.sp,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 1.dp),
                )
            }
        }
    }
}
