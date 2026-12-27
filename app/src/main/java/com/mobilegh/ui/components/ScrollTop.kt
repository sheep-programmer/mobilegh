package com.mobilegh.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridState
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.unit.dp
import com.mobilegh.R
import com.mobilegh.ui.theme.Gh
import com.mobilegh.i18n.tr
import kotlinx.coroutines.launch

/** 页面里当前的主滚动列表，「回到顶部」按钮读取它的位置。 */
class ScrollTopTarget {
    var list: LazyListState? by mutableStateOf(null)
    internal var grid: LazyStaggeredGridState? by mutableStateOf(null)
}

val LocalScrollTopTarget = compositionLocalOf<ScrollTopTarget?> { null }

/**
 * 快速回到列表顶部：距离较远时先无感瞬移至前段再平滑收尾，
 * 既保证“双击底部栏快速回顶”的干脆响应，又保留视觉收尾的顺滑感。
 */
internal suspend fun LazyListState.fastScrollToTop() {
    if (firstVisibleItemIndex == 0 && firstVisibleItemScrollOffset == 0) return
    if (firstVisibleItemIndex > 12) scrollToItem(8)
    animateScrollToItem(0)
}

internal suspend fun LazyStaggeredGridState.fastScrollToTop() {
    if (!canScrollBackward) return
    if (firstVisibleItemIndex > 24) scrollToItem(12)
    animateScrollToItem(0)
}

@Composable
internal fun RegisterScrollTop(state: LazyStaggeredGridState) {
    val target = LocalScrollTopTarget.current ?: return
    DisposableEffect(target, state) {
        target.grid = state
        onDispose { if (target.grid === state) target.grid = null }
    }
}

/** 把页面的主列表登记给所在页面的「回到顶部」按钮；离开组合时自动撤销。 */
@Composable
fun RegisterScrollTop(state: LazyListState) {
    val target = LocalScrollTopTarget.current ?: return
    DisposableEffect(target, state) {
        target.list = state
        onDispose { if (target.list === state) target.list = null }
    }
}

/** 首项滑出或在超长首项内翻过一屏后显示，点按平滑滚回顶部。 */
@Composable
fun ScrollToTopButton(target: ScrollTopTarget) {
    // 默认不显示：在「设置 → 外观与语言」里打开后才出现
    if (!com.mobilegh.data.Session.scrollToTopButton) return
    val g = Gh.c
    val state = target.list
    val grid = target.grid
    val scope = key(state, grid) { rememberCoroutineScope() }
    val away by remember(state, grid) {
        derivedStateOf {
            when {
                grid != null -> grid.firstVisibleItemIndex > 0 ||
                    grid.firstVisibleItemScrollOffset >= grid.layoutInfo.viewportSize.height.coerceAtLeast(1)
                state != null -> state.firstVisibleItemIndex > 0 ||
                    state.firstVisibleItemScrollOffset >= state.layoutInfo.viewportSize.height.coerceAtLeast(1)
                else -> false
            }
        }
    }
    AnimatedVisibility(
        visible = away,
        enter = fadeIn(tween(120)) + scaleIn(
            initialScale = 0.78f,
            animationSpec = spring(
                dampingRatio = Spring.DampingRatioMediumBouncy,
                stiffness = Spring.StiffnessMedium,
            ),
        ),
        exit = fadeOut(tween(100)) + scaleOut(
            targetScale = 0.84f,
            animationSpec = spring(
                dampingRatio = Spring.DampingRatioNoBouncy,
                stiffness = Spring.StiffnessMedium,
            ),
        ),
    ) {
        SmallFloatingActionButton(
            onClick = {
                scope.launch {
                    if (grid != null && target.grid === grid) grid.fastScrollToTop()
                    else if (state != null && target.list === state) state.fastScrollToTop()
                }
            },
            containerColor = g.canvas,
            contentColor = g.fg,
            elevation = FloatingActionButtonDefaults.elevation(0.dp, 0.dp, 0.dp, 0.dp),
            modifier = Modifier
                .padding(bottom = 8.dp)
                .pressScale()
                .border(1.dp, g.border, CircleShape)
                .semantics { contentDescription = tr("回到顶部") },
        ) {
            Oc(R.drawable.oc_arrow_up, g.fg, 18.dp)
        }
    }
}
