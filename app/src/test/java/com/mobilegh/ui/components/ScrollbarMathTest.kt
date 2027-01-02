package com.mobilegh.ui.components

import androidx.compose.animation.core.FloatExponentialDecaySpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ScrollbarMathTest {
    @Test fun dragFractionCentersThumbAndClamps() {
        // 轨道 0..1000，滑块高 200：手指在 100（滑块中心在顶）→ 0；在 900 → 1；在 500 → 0.5
        assertEquals(0f, scrollbarFraction(100f, 0f, 1000f, 200f), 1e-4f)
        assertEquals(1f, scrollbarFraction(900f, 0f, 1000f, 200f), 1e-4f)
        assertEquals(0.5f, scrollbarFraction(500f, 0f, 1000f, 200f), 1e-4f)
        assertEquals(0f, scrollbarFraction(-50f, 0f, 1000f, 200f), 1e-4f)
        assertEquals(0f, scrollbarFraction(300f, 0f, 200f, 200f), 1e-4f)
    }

    @Test fun scrollTargetUsesKnownAndEstimatedSizes() {
        // 10 项每项 100px，视口 300：可滚动 700。拖到一半 → 350px → 第 3 项偏移 50
        val known = (0 until 10).associateWith { 100 }
        assertEquals(3 to 50, estimateScrollTarget(10, known, 300f, 0.5f))
        assertEquals(0 to 0, estimateScrollTarget(10, known, 300f, 0f))
        // 只见过前两项：其余按中位数（100）估算
        assertEquals(3 to 50, estimateScrollTarget(10, mapOf(0 to 100, 1 to 100), 300f, 0.5f))
        assertEquals(0 to 0, estimateScrollTarget(0, emptyMap(), 300f, 0.5f))
    }

    @Test fun dampedFlingDeceleratesSmoothlyAndMonotonically() {
        val spec = FloatExponentialDecaySpec(
            frictionMultiplier = DAMPED_FLING_FRICTION,
            absVelocityThreshold = DAMPED_FLING_VELOCITY_THRESHOLD,
        )
        val initialVelocity = 4000f
        val durationNanos = spec.getDurationNanos(0f, initialVelocity)
        val totalDistance = spec.getTargetValue(0f, initialVelocity)
        assertTrue("expected noticeable damped glide distance, got $totalDistance", totalDistance > 1000f)
        assertTrue("expected gradual stop duration > 1s, got ${durationNanos / 1_000_000L}ms", durationNanos > 1_000_000_000L)
        val vQuarter = spec.getVelocityFromNanos(durationNanos / 4, 0f, initialVelocity)
        val vHalf = spec.getVelocityFromNanos(durationNanos / 2, 0f, initialVelocity)
        val vThreeQuarters = spec.getVelocityFromNanos(durationNanos * 3 / 4, 0f, initialVelocity)
        assertTrue(initialVelocity > vQuarter && vQuarter > vHalf && vHalf > vThreeQuarters && vThreeQuarters > 0f)
    }

    @Test fun readmeScrollbarNodesMapHeadingsAndTrackActiveSectionOnlyInsideReadme() {
        val headings = listOf(
            ReadmeHeading(1, "简介", "intro"),
            ReadmeHeading(2, "快速开始", "start"),
            ReadmeHeading(2, "配置说明", "config"),
            ReadmeHeading(2, "常见问题", "faq"),
        )
        val chunkMap = mapOf("intro" to 0, "start" to 2, "config" to 5, "faq" to 8)
        val nodes = buildReadmeScrollbarNodes(headings, readmeIndex = 5, totalItems = 16) { chunkMap[it] }
        assertEquals(4, nodes.size)
        // 分数单调递增，且都落在 README 项下标区间内
        for (i in 1 until nodes.size) {
            assertTrue("expected monotonic fractions", nodes[i].fraction > nodes[i - 1].fraction)
        }
        // 在 README 之上拖拽时返回 -1（不显示大纲）
        assertEquals(-1, activeScrollbarNodeIndex(nodes, dragFraction = 0.05f, firstVisibleIndex = 1, readmeIndex = 5))
        // 拖进 README 区间后能精准定位对应标题
        assertEquals(0, activeScrollbarNodeIndex(nodes, dragFraction = nodes[0].fraction, firstVisibleIndex = 6, readmeIndex = 5))
        assertEquals(2, activeScrollbarNodeIndex(nodes, dragFraction = nodes[2].fraction + 0.01f, firstVisibleIndex = 10, readmeIndex = 5))
        assertEquals(3, activeScrollbarNodeIndex(nodes, dragFraction = 0.99f, firstVisibleIndex = 14, readmeIndex = 5))
    }

    @Test fun translatedReadmeHeightsKeepTheOutlineOnTheHeadingTheDragLandsOn() {
        val headings = listOf(
            ReadmeHeading(2, "安装", "install"),
            ReadmeHeading(2, "配置", "config"),
            ReadmeHeading(2, "许可", "license"),
        )
        val chunks = mapOf("install" to 0, "config" to 2, "license" to 4)
        val nodes = buildReadmeScrollbarNodes(headings, readmeIndex = 4, totalItems = 10) { chunks[it] }
        // 页头四项各 100px，六段 README 在译文后各 800px。等分下标会把中段标题标到更靠近底部。
        val heights = (0 until 4).associateWith { 100 } + (4 until 10).associateWith { 800 }
        val sizes = ScrollMeasurements(heights)
        val measured = measuredSectionFractions(nodes, sizes, total = 10, viewportPx = 400f)
        assertEquals(listOf(5, 7, 9), nodes.map { it.itemIndex })
        assertTrue(measured[1] < nodes[1].fraction)
        val (index, offset) = sizes.target(10, 400f, measured[1])
        assertEquals(nodes[1].itemIndex, index)
        assertEquals(0, offset)
        assertEquals(
            1,
            activeScrollbarNodeIndex(nodes, measured[1], firstVisibleIndex = index, readmeIndex = 4, measuredFractions = measured),
        )
        assertEquals(0, activeScrollbarNodeIndex(nodes, measured[1], firstVisibleIndex = index, readmeIndex = 4))
    }

    @Test fun headingsInsideOneTranslatedItemStayInsideThatItem() {
        val headings = listOf(
            ReadmeHeading(1, "上", "top"),
            ReadmeHeading(1, "中", "mid"),
            ReadmeHeading(1, "下", "bottom"),
        )
        val nodes = buildReadmeScrollbarNodes(headings, readmeIndex = 2, totalItems = 4) { null }
        assertTrue(nodes.all { it.itemIndex == 2 })
        assertEquals(0f, nodes.first().intra, 0.001f)
        assertEquals(1f, nodes.last().intra, 0.001f)
        val sizes = ScrollMeasurements(mapOf(0 to 100, 1 to 100, 2 to 3000, 3 to 100))
        val measured = measuredSectionFractions(nodes, sizes, total = 4, viewportPx = 400f)
        val (index, offset) = sizes.target(4, 400f, measured[1])
        assertEquals(2, index)
        assertTrue("offset $offset should stay inside the translated item", offset in 1 until 3000)
        assertEquals(
            1,
            activeScrollbarNodeIndex(nodes, measured[1], firstVisibleIndex = index, readmeIndex = 2, measuredFractions = measured),
        )
    }

    @Test fun trackMarkerSamplingAndOutlineWindowAlwaysIncludeActiveHeading() {
        val sampled = sampleTrackMarkerIndices(total = 30, activeIndex = 17, maxMarkers = 12)
        assertTrue(sampled.size <= 13)
        assertTrue("active marker must always be included", 17 in sampled)
        assertEquals(sampled.sorted(), sampled)

        val window = visibleOutlineWindow(total = 30, activeIndex = 17, maxVisible = 9)
        assertEquals(9, window.count())
        assertTrue(17 in window)
        assertEquals(0..4, visibleOutlineWindow(total = 5, activeIndex = 2, maxVisible = 9))
    }

    @Test fun thumbLengthIsCappedSoShortOverflowCardsNeverShowAGiantBar() {
        // 弹窗/卡片内容仅超出一点（viewportFraction = 0.88f）时，滑块会被压在紧凑上限以内，不会拉成一整条粗长灰杠
        assertEquals(52f, computeScrollbarThumbLength(trackPx = 500f, viewportFraction = 0.88f, minThumbPx = 26f, maxThumbPx = 52f), 1e-4f)
        // 超长列表仍能缩到 minThumbPx 便于拖拽
        assertEquals(26f, computeScrollbarThumbLength(trackPx = 500f, viewportFraction = 0.01f, minThumbPx = 26f, maxThumbPx = 88f), 1e-4f)
        // 中等长度按比例计算
        assertEquals(60f, computeScrollbarThumbLength(trackPx = 600f, viewportFraction = 0.10f, minThumbPx = 26f, maxThumbPx = 88f), 1e-4f)
    }

    @Test fun buildReleaseScrollbarNodesTracksDynamicallyGrowingVersions() {
        val page1 = (1..10).map { "rel:$it" to "v1.$it.0" }
        val nodes1 = buildReleaseScrollbarNodes(page1, firstItemIndex = 0, totalItems = 11)
        assertEquals(10, nodes1.size)
        assertEquals("v1.1.0", nodes1.first().title)
        assertEquals(0, nodes1.first().itemIndex)
        assertEquals("v1.10.0", nodes1.last().title)
        assertEquals(9, nodes1.last().itemIndex)

        val page2 = (1..20).map { "rel:$it" to "v1.$it.0" }
        val nodes2 = buildReleaseScrollbarNodes(page2, firstItemIndex = 0, totalItems = 21)
        assertEquals(20, nodes2.size)
        assertEquals("v1.20.0", nodes2.last().title)
        assertEquals(19, nodes2.last().itemIndex)
        assertTrue(nodes2[10].fraction > nodes2[0].fraction)
    }
}
