package com.mobilegh.ui.components

import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Shader
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.progressSemantics
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.mobilegh.ui.theme.Dimens
import com.mobilegh.ui.theme.Gh
import com.mobilegh.ui.theme.Motion

/** 骨架屏的样式，行高和缩进与真实内容一致，内容到达时位置不跳动。 */
enum class Skeleton { Issue, Repo, User, File, Feed, Cards, Text, Thread, Profile }

/**
 * Primer SkeletonBox：按即将出现的内容画出占位色块，并有一道柔和的明暗扫过。
 * 所有色块合成一条路径、只占一个布局节点；每帧只平移渐变，不重组、不测量。
 */
@Composable
internal fun SkeletonLoader(kind: Skeleton, modifier: Modifier, announce: Boolean = true) {
    val colors = Gh.c
    val sweep = rememberInfiniteTransition(label = "skeleton").animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1400, easing = Motion.InOut)),
        label = "sweep",
    )
    // 用空 Box 而不是 Spacer：列表占位只给最小高度，Spacer 会量成 0
    Box(
        (if (announce) modifier.progressSemantics() else modifier).revealAfterDelay().clipToBounds().drawWithCache {
            val blocks = Path()
            val lines = Path()
            SkeletonShapes(this, size, blocks, lines).draw(kind)
            val base = colors.skeleton
            val dim = base.copy(alpha = base.alpha * 0.5f).toArgb()
            val band = size.width.coerceAtLeast(1f)
            val shader = LinearGradient(
                0f, 0f, band, 0f, intArrayOf(base.toArgb(), dim, base.toArgb()), null, Shader.TileMode.CLAMP,
            )
            val brush = ShaderBrush(shader)
            val matrix = Matrix()
            val line = colors.borderMuted
            val rtl = layoutDirection == LayoutDirection.Rtl
            onDrawBehind {
                matrix.setTranslate(band * (sweep.value * 2f - 1f), 0f)
                shader.setLocalMatrix(matrix)
                scale(if (rtl) -1f else 1f, 1f) {
                    drawPath(blocks, brush)
                    drawPath(lines, line)
                }
            }
        },
    )
}

private val LINE_WIDTHS = floatArrayOf(0.74f, 0.56f, 0.82f, 0.48f, 0.66f)

private class SkeletonShapes(density: Density, private val size: Size, private val blocks: Path, private val lines: Path) : Density by density {
    private val width = size.width.toDp()
    private val page = Dimens.pagePadding

    private fun block(x: Dp, y: Dp, w: Dp, h: Dp, radius: Dp = 3.dp) {
        if (w <= 0.dp || y.toPx() >= size.height) return
        blocks.addRoundRect(RoundRect(Rect(x.toPx(), y.toPx(), (x + w).toPx(), (y + h).toPx()), CornerRadius(radius.toPx())))
    }

    private fun divider(y: Dp, start: Dp = page, end: Dp = 0.dp) {
        lines.addRect(Rect(start.toPx(), y.toPx() - 1.dp.toPx(), size.width - end.toPx(), y.toPx()))
    }

    private fun frame(x: Dp, y: Dp, w: Dp, h: Dp) {
        val stroke = 1.dp.toPx()
        val outer = Rect(x.toPx(), y.toPx(), (x + w).toPx(), (y + h).toPx())
        val ring = Path().apply {
            fillType = androidx.compose.ui.graphics.PathFillType.EvenOdd
            addRoundRect(RoundRect(outer, CornerRadius(Dimens.cardRadius.toPx())))
            addRoundRect(RoundRect(outer.deflate(stroke), CornerRadius(Dimens.cardRadius.toPx() - stroke)))
        }
        lines.fillType = androidx.compose.ui.graphics.PathFillType.EvenOdd
        lines.addPath(ring)
    }

    /** 从 [top] 起重复画行，直到填满可用高度 */
    private fun rows(height: Dp, top: Dp = 0.dp, row: (index: Int, y: Dp) -> Unit) {
        var index = 0
        var y = top
        while (y.toPx() < size.height && index < 40) {
            row(index, y)
            y += height
            index++
        }
    }

    private fun boxedRows(height: Dp, top: Dp = 0.dp, row: (index: Int, y: Dp, left: Dp) -> Unit) {
        if (width <= (page + 1.dp) * 2) return
        val count = kotlin.math.ceil((size.height - top.toPx()) / height.toPx()).toInt().coerceIn(1, 40)
        frame(page, 0.dp, width - page * 2, top + height * count)
        repeat(count) { i ->
            val y = top + height * i
            if (y > 0.dp) divider(y, page + 1.dp, page + 1.dp)
            row(i, y, page + Dimens.cardPadding)
        }
    }

    private fun share(index: Int, left: Dp, scale: Float = 1f): Dp =
        (width - left - page) * (LINE_WIDTHS[index % LINE_WIDTHS.size] * scale)

    fun draw(kind: Skeleton) = when (kind) {
        Skeleton.Issue -> rows(72.dp) { i, y ->
            block(page, y + 15.dp, 16.dp, 16.dp, 8.dp)
            block(42.dp, y + 15.dp, share(i, 42.dp, 1.15f).coerceAtMost(width - 58.dp), 14.dp)
            block(42.dp, y + 42.dp, share(i + 2, 42.dp, 0.6f), 12.dp)
            divider(y + 72.dp)
        }
        Skeleton.Repo -> boxedRows(108.dp, row = ::repo)
        Skeleton.User -> rows(74.dp) { i, y ->
            block(page, y + 14.dp, 42.dp, 42.dp, 21.dp)
            block(70.dp, y + 17.dp, share(i, 70.dp, 0.6f), 14.dp)
            block(70.dp, y + 41.dp, share(i + 2, 70.dp), 12.dp)
            divider(y + 74.dp)
        }
        Skeleton.File -> boxedRows(60.dp, top = 40.dp) { i, y, left ->
            val text = left + 28.dp
            if (i == 0) {
                block(left, 10.dp, 20.dp, 20.dp, 10.dp)
                block(text, 13.dp, share(2, text), 14.dp)
            }
            block(left, y + 22.dp, 16.dp, 16.dp)
            block(text, y + 13.dp, share(i + 1, text, 0.55f), 14.dp)
            block(text, y + 36.dp, share(i, text, 0.9f), 10.dp)
        }
        Skeleton.Feed -> rows(136.dp, top = page) { i, y ->
            frame(page, y, width - page * 2, 124.dp)
            block(28.dp, y + 12.dp, 36.dp, 36.dp, 18.dp)
            block(74.dp, y + 15.dp, share(i, 90.dp, 0.5f), 14.dp)
            block(74.dp, y + 36.dp, share(i + 2, 90.dp, 0.8f), 12.dp)
            block(28.dp, y + 62.dp, width - 56.dp, 44.dp, Dimens.cardRadius)
        }
        Skeleton.Cards -> repeat(3) { i ->
            val x = page + 272.dp * i
            frame(x, 0.dp, 260.dp, size.height.toDp())
            block(x + 12.dp, 14.dp, 16.dp, 16.dp)
            block(x + 36.dp, 15.dp, 110.dp, 14.dp)
            block(x + 12.dp, 44.dp, 226.dp, 12.dp)
            block(x + 12.dp, 62.dp, 160.dp, 12.dp)
            block(x + 12.dp, 90.dp, 56.dp, 12.dp)
            block(x + 80.dp, 90.dp, 40.dp, 12.dp)
        }
        Skeleton.Text -> {
            block(page, page, (width - page * 2) * 0.5f, 20.dp)
            rows(24.dp, top = 54.dp) { i, y -> block(page, y, (width - page * 2) * floatArrayOf(1f, 0.94f, 0.98f, 0.62f)[i % 4], 12.dp) }
        }
        Skeleton.Profile -> {
            block(page, page, 76.dp, 76.dp, 38.dp)
            block(108.dp, 30.dp, (width - 124.dp) * 0.62f, 20.dp)
            block(108.dp, 62.dp, (width - 124.dp) * 0.4f, 14.dp)
            block(page, 112.dp, (width - page * 2) * 0.9f, 14.dp)
            block(page, 136.dp, (width - page * 2) * 0.55f, 14.dp)
            block(page, 168.dp, width - page * 2, 40.dp, Dimens.radius)
            block(page, 236.dp, 96.dp, 16.dp)
            rows(124.dp, top = 268.dp) { i, y -> frame(page, y, width - page * 2, 112.dp); repo(i, y, page + 12.dp) }
        }
        Skeleton.Thread -> {
            val inner = width - page * 2
            block(page, page, inner * 0.92f, 20.dp)
            block(page, 44.dp, inner * 0.54f, 20.dp)
            block(page, 80.dp, 76.dp, 26.dp, 13.dp)
            block(100.dp, 86.dp, (width - 116.dp) * 0.66f, 14.dp)
            divider(122.dp, 0.dp)
            rows(188.dp, top = 138.dp) { _, y ->
                frame(page, y, inner, 172.dp)
                block(28.dp, y + 12.dp, 28.dp, 28.dp, 14.dp)
                block(66.dp, y + 19.dp, 128.dp, 14.dp)
                for (i in 0..3) block(28.dp, y + 60.dp + 26.dp * i, (inner - 24.dp) * floatArrayOf(0.96f, 1f, 0.9f, 0.58f)[i], 12.dp)
            }
        }
    }

    private fun repo(i: Int, y: Dp, left: Dp = page) {
        val right = width - left * 2
        block(left, y + 14.dp, 20.dp, 20.dp)
        block(left + 28.dp, y + 17.dp, share(i, left + 28.dp, 0.7f), 14.dp)
        block(left, y + 46.dp, right * (0.8f + 0.18f * LINE_WIDTHS[i % LINE_WIDTHS.size]), 12.dp)
        block(left, y + 78.dp, 64.dp, 12.dp)
        block(left + 80.dp, y + 78.dp, 40.dp, 12.dp)
        block(left + 136.dp, y + 78.dp, 88.dp, 12.dp)
    }
}
