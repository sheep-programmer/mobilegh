package com.mobilegh.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mobilegh.R
import com.mobilegh.data.TranslationEngine
import com.mobilegh.i18n.tr
import com.mobilegh.nav.LocalNav
import com.mobilegh.nav.Screen
import com.mobilegh.ui.theme.Gh
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** 根据悬浮球中心横坐标判断是否吸附到右侧边缘。 */
internal fun snapBallEdge(centerX: Float, containerWidth: Float): Boolean =
    centerX >= containerWidth / 2f

/** 将悬浮球纵向坐标折算为安全区内的相对比例（0.14..0.86）。 */
internal fun clampBallYFraction(centerY: Float, minY: Float, maxY: Float): Float {
    val span = (maxY - minY).coerceAtLeast(1f)
    return ((centerY - minY) / span).coerceIn(0.14f, 0.86f)
}

/** 拖动悬浮球时，判断球心是否进入底部中央的「拖到此处关闭」热区。 */
internal fun isInDismissZone(
    ballCenterX: Float,
    ballCenterY: Float,
    containerWidth: Float,
    containerHeight: Float,
    zoneRadiusPx: Float,
    bottomMarginPx: Float,
): Boolean {
    if (containerWidth <= 0f || containerHeight <= 0f) return false
    val targetX = containerWidth / 2f
    val targetY = (containerHeight - bottomMarginPx).coerceAtLeast(0f)
    return hypot(ballCenterX - targetX, ballCenterY - targetY) <= zoneRadiusPx
}

/** 计算展开后的悬浮快捷面板位置：优先贴近球体并避开屏幕边缘裁切。 */
internal fun computePanelOffset(
    ballX: Int,
    ballY: Int,
    ballSizePx: Int,
    panelWidthPx: Int,
    panelHeightPx: Int,
    containerWidth: Int,
    containerHeight: Int,
    marginPx: Int,
): Pair<Int, Int> {
    val gap = marginPx
    val preferLeft = ballX + ballSizePx / 2 >= containerWidth / 2
    val rawX = if (preferLeft) {
        ballX - panelWidthPx - gap
    } else {
        ballX + ballSizePx + gap
    }
    val maxX = (containerWidth - panelWidthPx - marginPx).coerceAtLeast(marginPx)
    val clampedX = rawX.coerceIn(marginPx, maxX)

    val rawY = ballY + ballSizePx / 2 - panelHeightPx / 2
    val maxY = (containerHeight - panelHeightPx - marginPx).coerceAtLeast(marginPx)
    val clampedY = rawY.coerceIn(marginPx, maxY)
    return clampedX to clampedY
}

/** 悬浮球与顶栏共用全局翻译开关。轻点只打开菜单，长按直接切换。 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun TranslationBallHost(
    pageTranslation: PageTranslation?,
    bottomBarVisible: Boolean,
) {
    if (!TranslationEngine.floatingBallVisible || pageTranslation == null) return

    val g = Gh.c
    val nav = LocalNav.current
    val ctx = rememberCtx()
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val quickTranslate = LocalQuickTranslate.current

    var panelOpen by remember(pageTranslation) { mutableStateOf(false) }
    var showTargetPicker by remember(pageTranslation) { mutableStateOf(false) }
    var dragging by remember { mutableStateOf(false) }
    var inDismiss by remember { mutableStateOf(false) }
    var interactionTick by remember { mutableIntStateOf(0) }
    var idle by remember { mutableStateOf(false) }

    BackHandler(enabled = panelOpen) { panelOpen = false }

    val active = pageTranslation.active
    LaunchedEffect(interactionTick, dragging, panelOpen, active, TranslationEngine.floatingBallAutoFade) {
        if (dragging || panelOpen || active || !TranslationEngine.floatingBallAutoFade) {
            idle = false
        } else {
            delay(3200L)
            idle = true
        }
    }

    val ballAlpha by animateFloatAsState(
        targetValue = if (idle) 0.54f else 1f,
        animationSpec = tween(260),
        label = "ball-alpha",
    )
    val ballScale by animateFloatAsState(
        targetValue = when {
            inDismiss -> 0.84f
            dragging -> 1.07f
            else -> 1f
        },
        animationSpec = spring(dampingRatio = 0.72f, stiffness = Spring.StiffnessMedium),
        label = "ball-scale",
    )

    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .imePadding()
            .padding(bottom = if (bottomBarVisible) 76.dp else 0.dp),
    ) {
        val containerW = constraints.maxWidth.toFloat()
        val containerH = constraints.maxHeight.toFloat()
        if (containerW <= 0f || containerH <= 0f) return@BoxWithConstraints

        val ballSizeDp = 48.dp
        val ballSizePx = with(density) { ballSizeDp.toPx() }
        val edgePadPx = with(density) { 10.dp.toPx() }
        val topGuardPx = with(density) { 58.dp.toPx() }
        val bottomGuardPx = with(density) { 16.dp.toPx() }
        val minY = topGuardPx.coerceAtMost((containerH - ballSizePx).coerceAtLeast(0f))
        val maxY = (containerH - ballSizePx - bottomGuardPx).coerceAtLeast(minY)
        val dismissBottomMarginPx = with(density) { 46.dp.toPx() }
        val dismissRadiusPx = with(density) { 78.dp.toPx() }
        val edgeTuckPx by animateFloatAsState(
            targetValue = if (idle) {
                val shift = with(density) { 8.dp.toPx() }
                if (TranslationEngine.floatingBallDockedRight) shift else -shift
            } else 0f,
            animationSpec = tween(260),
            label = "ball-tuck",
        )

        val targetDockedX = if (TranslationEngine.floatingBallDockedRight) {
            (containerW - ballSizePx - edgePadPx).coerceAtLeast(edgePadPx)
        } else {
            edgePadPx
        }
        val targetDockedY = (minY + (maxY - minY) * TranslationEngine.floatingBallYFraction).coerceIn(minY, maxY)

        val offsetX = remember { Animatable(targetDockedX) }
        val offsetY = remember { Animatable(targetDockedY) }

        // 容器尺寸或外部停靠配置变化时平滑同步位置
        LaunchedEffect(containerW, containerH, TranslationEngine.floatingBallDockedRight, TranslationEngine.floatingBallYFraction) {
            if (!dragging) {
                offsetX.snapTo(targetDockedX)
                offsetY.snapTo(targetDockedY)
            }
        }

        // 面板展开时，点击屏幕空白处立即收起
        if (panelOpen) {
            Box(
                Modifier
                    .fillMaxSize()
                    .pointerInput(Unit) {
                        detectTapGestures { panelOpen = false }
                    },
            )
        }

        // 拖动时在底部中央显示「拖到此处关闭翻译球」目标区
        AnimatedVisibility(
            visible = dragging,
            enter = fadeIn(tween(140)) + slideInVertically(tween(180)) { it / 2 },
            exit = fadeOut(tween(120)) + slideOutVertically(tween(140)) { it / 2 },
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 20.dp),
        ) {
            val targetBg = if (inDismiss) g.danger else g.canvasSubtle
            val targetFg = if (inDismiss) Color.White else g.fgMuted
            val targetBorder = if (inDismiss) g.danger else g.border
            val targetScale by animateFloatAsState(
                targetValue = if (inDismiss) 1.08f else 1f,
                animationSpec = spring(dampingRatio = 0.7f, stiffness = Spring.StiffnessMedium),
                label = "dismiss-pill-scale",
            )
            Surface(
                shape = RoundedCornerShape(50),
                color = targetBg,
                border = BorderStroke(1.dp, targetBorder),
                shadowElevation = 6.dp,
                modifier = Modifier
                    .graphicsLayer {
                        scaleX = targetScale
                        scaleY = targetScale
                    }
                    .testTag("translation-ball-dismiss-zone"),
            ) {
                Row(
                    Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Oc(R.drawable.oc_x_circle, targetFg, 16.dp)
                    Text(
                        if (inDismiss) tr("松手关闭翻译球") else tr("拖到此处关闭翻译球"),
                        color = targetFg,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }
        }

        // 展开后的悬浮快捷控制面板
        val panelWidthDp = (maxWidth - ballSizeDp - 30.dp).coerceIn(200.dp, 292.dp)
        val panelMaxHeight = (maxHeight - 20.dp).coerceAtLeast(0.dp)
        var panelHeightPx by remember { mutableIntStateOf(0) }
        val panelWidthPx = with(density) { panelWidthDp.toPx().roundToInt() }
        val panelMarginPx = with(density) { 10.dp.toPx().roundToInt() }
        val (panelX, panelY) = computePanelOffset(
            ballX = offsetX.value.roundToInt(),
            ballY = offsetY.value.roundToInt(),
            ballSizePx = ballSizePx.roundToInt(),
            panelWidthPx = panelWidthPx,
            panelHeightPx = panelHeightPx,
            containerWidth = containerW.roundToInt(),
            containerHeight = containerH.roundToInt(),
            marginPx = panelMarginPx,
        )

        AnimatedVisibility(
            visible = panelOpen && !dragging,
            enter = fadeIn(tween(140)) + scaleIn(tween(160), initialScale = 0.92f),
            exit = fadeOut(tween(110)) + scaleOut(tween(110), targetScale = 0.94f),
            modifier = Modifier.offset { IntOffset(panelX, panelY) },
        ) {
            TranslationBallPanel(
                pageTranslation = pageTranslation,
                modifier = Modifier.width(panelWidthDp).heightIn(max = panelMaxHeight)
                    .onSizeChanged { panelHeightPx = it.height },
                onDismiss = { panelOpen = false },
                onPickLanguage = {
                    panelOpen = false
                    showTargetPicker = true
                },
                onQuickTranslate = quickTranslate?.let { open ->
                    {
                        panelOpen = false
                        open("")
                    }
                },
                onOpenSettings = {
                    panelOpen = false
                    if (nav.top.screen !is Screen.TranslationSettings) nav.push(Screen.TranslationSettings)
                },
                onHideSession = {
                    panelOpen = false
                    TranslationEngine.hideFloatingBallForSession()
                    ctx.toast(tr("翻译球已隐藏，可从顶栏或设置中恢复"))
                },
                onDisableForever = {
                    panelOpen = false
                    TranslationEngine.chooseFloatingBallEnabled(false)
                    ctx.toast(tr("翻译球已关闭，可在「设置」里的「翻译」中重新开启"))
                },
            )
        }

        // 悬浮翻译球本体
        val ballDesc = if (active) tr("翻译球，全局翻译已开启") else tr("翻译球，全局翻译已关闭")

        Box(
            Modifier
                .offset { IntOffset((offsetX.value + edgeTuckPx).roundToInt(), offsetY.value.roundToInt()) }
                .size(ballSizeDp)
                .graphicsLayer {
                    alpha = ballAlpha
                    scaleX = ballScale
                    scaleY = ballScale
                }
                .testTag("translation-floating-ball")
                .semantics { contentDescription = ballDesc; selected = active },
        ) {
            Surface(
                shape = CircleShape,
                color = if (active) g.accent else g.canvasSubtle,
                border = BorderStroke(
                    width = if (active) 1.5.dp else 1.dp,
                    color = if (active) g.accent else g.border,
                ),
                shadowElevation = if (dragging) 10.dp else 6.dp,
                modifier = Modifier
                    .fillMaxSize()
                    .clip(CircleShape)
                    .combinedClickable(
                        role = Role.Button,
                        onClickLabel = if (panelOpen) tr("收起翻译菜单") else tr("打开翻译菜单"),
                        onLongClickLabel = if (active) tr("关闭全局翻译") else tr("开启全局翻译"),
                        onClick = {
                            if (dragging) return@combinedClickable
                            interactionTick++
                            panelOpen = !panelOpen
                        },
                        onLongClick = {
                            if (dragging) return@combinedClickable
                            interactionTick++
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            panelOpen = false
                            pageTranslation.toggleQuick()
                        },
                    )
                    .pointerInput(containerW, containerH, minY, maxY) {
                        detectDragGestures(
                            onDragStart = {
                                dragging = true
                                panelOpen = false
                                inDismiss = false
                                interactionTick++
                            },
                            onDragCancel = {
                                dragging = false
                                inDismiss = false
                                interactionTick++
                                scope.launch {
                                    offsetX.animateTo(targetDockedX, spring(dampingRatio = 0.78f, stiffness = Spring.StiffnessMediumLow))
                                    offsetY.animateTo(offsetY.value.coerceIn(minY, maxY), spring(dampingRatio = 0.8f, stiffness = Spring.StiffnessMediumLow))
                                }
                            },
                            onDragEnd = {
                                val shouldDismiss = inDismiss
                                dragging = false
                                inDismiss = false
                                interactionTick++
                                if (shouldDismiss) {
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    TranslationEngine.chooseFloatingBallEnabled(false)
                                    ctx.toast(tr("翻译球已关闭，可在「设置」里的「翻译」中重新开启"))
                                } else {
                                    val cx = offsetX.value + ballSizePx / 2f
                                    val cy = offsetY.value + ballSizePx / 2f
                                    val dockRight = snapBallEdge(cx, containerW)
                                    val frac = clampBallYFraction(cy - ballSizePx / 2f, minY, maxY)
                                    TranslationEngine.updateFloatingBallDock(dockRight, frac)
                                    val snapX = if (dockRight) (containerW - ballSizePx - edgePadPx).coerceAtLeast(edgePadPx) else edgePadPx
                                    val snapY = (minY + (maxY - minY) * frac).coerceIn(minY, maxY)
                                    scope.launch {
                                        launch { offsetX.animateTo(snapX, spring(dampingRatio = 0.76f, stiffness = Spring.StiffnessMediumLow)) }
                                        launch { offsetY.animateTo(snapY, spring(dampingRatio = 0.8f, stiffness = Spring.StiffnessMediumLow)) }
                                    }
                                }
                            },
                        ) { change, dragAmount ->
                            change.consume()
                            val maxDragX = (containerW - ballSizePx).coerceAtLeast(0f)
                            val maxDragY = (containerH - ballSizePx).coerceAtLeast(0f)
                            val nextX = (offsetX.value + dragAmount.x).coerceIn(0f, maxDragX)
                            val nextY = (offsetY.value + dragAmount.y).coerceIn(0f, maxDragY)
                            val hitDismiss = isInDismissZone(
                                ballCenterX = nextX + ballSizePx / 2f,
                                ballCenterY = nextY + ballSizePx / 2f,
                                containerWidth = containerW,
                                containerHeight = containerH,
                                zoneRadiusPx = dismissRadiusPx,
                                bottomMarginPx = dismissBottomMarginPx,
                            )
                            if (hitDismiss && !inDismiss) {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            }
                            inDismiss = hitDismiss
                            scope.launch {
                                offsetX.snapTo(nextX)
                                offsetY.snapTo(nextY)
                            }
                        }
                    },
            ) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Oc(
                        R.drawable.oc_translate,
                        tint = if (active) Color.White else g.fg,
                        size = 21.dp,
                    )
                }
            }
        }
    }

    if (showTargetPicker) TranslationTargetPicker(pageTranslation) { showTargetPicker = false }
}

@Composable
private fun TranslationBallPanel(
    pageTranslation: PageTranslation,
    modifier: Modifier,
    onDismiss: () -> Unit,
    onPickLanguage: () -> Unit,
    onQuickTranslate: (() -> Unit)?,
    onOpenSettings: () -> Unit,
    onHideSession: () -> Unit,
    onDisableForever: () -> Unit,
) {
    val g = Gh.c
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = g.canvas,
        border = BorderStroke(1.dp, g.border),
        shadowElevation = 10.dp,
        modifier = modifier.testTag("translation-ball-panel"),
    ) {
        Column(Modifier.verticalScrollWithBar().padding(horizontal = 12.dp, vertical = 8.dp)) {
            TranslationControls(pageTranslation, onPickLanguage, onChoose = {})
            HDivider()
            if (onQuickTranslate != null) TranslationAction(R.drawable.oc_pencil, tr("翻译文本"), onClick = onQuickTranslate)
            TranslationAction(R.drawable.oc_gear, tr("翻译设置"),
                detail = TranslationEngine.shortProviderLabel(TranslationEngine.provider), onClick = onOpenSettings)
            HDivider()
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    tr("本次隐藏"), Modifier.weight(1f).clip(RoundedCornerShape(6.dp))
                        .clickable(role = Role.Button, onClick = onHideSession)
                        .padding(horizontal = 6.dp, vertical = 10.dp),
                    fontSize = 13.sp, color = g.fgMuted,
                )
                Text(
                    tr("关闭翻译球"), Modifier.weight(1.3f).clip(RoundedCornerShape(6.dp))
                        .clickable(role = Role.Button, onClick = onDisableForever)
                        .padding(horizontal = 6.dp, vertical = 10.dp),
                    fontSize = 13.sp, color = g.fgMuted,
                )
                OcButton(R.drawable.oc_x, onDismiss, description = tr("收起翻译菜单"))
            }
        }
    }
}
