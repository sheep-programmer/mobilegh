package com.mobilegh.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ListContentTypeTest {
    @Test fun contentTypeUsesStableRuntimeType() {
        assertEquals("String", lazyContentType("item"))
        assertEquals("Int", lazyContentType(1))
    }
}

class ListScrollProgressTest {
    // 10 项：前 4 项各 100px，第 4 项是 2000px 的 README，其余 5 项未见过（估算为中位数 100px）
    private val known = mapOf(0 to 100, 1 to 100, 2 to 100, 3 to 100, 4 to 2000)

    @Test fun incrementalMeasurementsMatchRebuildAfterJumpsResizesAndTruncation() {
        val sizes = ScrollMeasurements()
        val rows = mutableMapOf<Int, Int>()
        fun compare(total: Int) {
            val rebuilt = ScrollMeasurements(rows)
            for (fraction in listOf(0f, 0.125f, 0.5f, 0.875f, 1f)) {
                val expected = rebuilt.target(total, 320f, fraction)
                assertEquals(expected, sizes.target(total, 320f, fraction))
                val (index, offset) = expected
                assertEquals(
                    rebuilt.progress(total, 320f, index, offset, false),
                    sizes.progress(total, 320f, index, offset, false),
                )
            }
        }
        sizes.updateLayout(200, 360, 0, 0)
        for (step in 0 until 120) {
            val index = step * 17 % 71
            val height = if (step % 7 == 0) 0 else 60 + step % 5 * 20
            rows[index] = height
            sizes.record(index, height)
            sizes.record(index, height)
            compare(200)
        }
        rows.keys.removeAll { it >= 20 }
        sizes.updateLayout(20, 360, 0, 0)
        compare(20)
        sizes.updateLayout(200, 360, 0, 0)
        compare(200)
        sizes.updateLayout(200, 720, 0, 0)
        assertNull(sizes.progress(200, 320f, 0, 0, false))
        sizes.record(80, 50)
        assertEquals(96 to 40, sizes.target(200, 320f, 0.5f))
    }

    @Test fun paddingAndGapsCountTowardsTravelButThereIsNoTrailingGap() {
        val sizes = ScrollMeasurements()
        sizes.updateLayout(total = 4, widthPx = 320, spacingPx = 20, paddingPx = 40)
        sizes.record(0, 100)
        val middle = sizes.progress(4, 260f, 1, 0, false)!!
        assertEquals(260f / 500f, middle.size, 0.0001f)
        assertEquals(0.5f, middle.offset, 0.0001f)
        assertEquals(1 to 0, sizes.target(4, 260f, 0.5f))
        assertEquals(0 to 105, sizes.target(4, 260f, 0.4375f))
        assertEquals(2 to 0, sizes.target(4, 260f, 1f))
        assertNull(sizes.progress(4, 500f, 0, 0, false))
    }

    @Test fun sparseMeasurementsMapBackToTheirOriginalPositionWithoutScanningUnseenRows() {
        val sizes = ScrollMeasurements(mapOf(1 to 80, 4 to 1250, 100 to 80, 20_000 to 0))
        for (fraction in listOf(0f, 0.03f, 0.5f, 0.937f, 1f)) {
            val (index, offset) = sizes.target(10_000_000, 800f, fraction)
            val progress = sizes.progress(10_000_000, 800f, index, offset, atEnd = false)!!
            assertEquals(fraction, progress.offset, 0.000001f)
        }
    }

    @Test fun dragKeepsItsInitialMeasurementsUntilRelease() {
        val heights = known.toMutableMap()
        val frozen = ScrollMeasurements(heights)
        heights[4] = 100
        assertEquals(4 to 800, frozen.target(10, 500f, 0.5f))
        assertEquals(2 to 50, ScrollMeasurements(heights).target(10, 500f, 0.5f))
    }

    @Test fun noKnownItemsOrContentThatFitsShowsNoBar() {
        assertNull(estimateScrollProgress(10, 500f, 0, 0, emptyMap(), atEnd = false))
        // 两项共 200px，一屏 500px 放得下，不需要滚动条
        assertNull(estimateScrollProgress(2, 500f, 0, 0, mapOf(0 to 100, 1 to 100), atEnd = false))
    }

    @Test fun topOfListIsExactlyZero() {
        val p = estimateScrollProgress(10, 500f, 0, 0, known, atEnd = false)!!
        assertEquals(0.0, p.offset.toDouble(), 0.0)
    }

    @Test fun bigReadmeDoesNotPushTheThumbToTheBottom() {
        // 内容估算：400 + 2000 + 5 × 100 = 2900，可滚动距离 2400。滚到 README 顶部时应在 400 / 2400 ≈ 0.167
        val p = estimateScrollProgress(10, 500f, 4, 0, known, atEnd = false)!!
        assertEquals(400.0 / 2400.0, p.offset.toDouble(), 0.001)
        assertEquals(500.0 / 2900.0, p.size.toDouble(), 0.001)
    }

    @Test fun lastItemFullyVisibleIsTheBottom() {
        val p = estimateScrollProgress(10, 500f, 7, 0, known, atEnd = true)!!
        assertEquals(1.0, p.offset.toDouble(), 0.0)
    }
}
