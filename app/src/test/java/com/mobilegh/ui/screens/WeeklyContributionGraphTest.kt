package com.mobilegh.ui.screens

import com.mobilegh.ui.components.BarLabel as WeekLabel
import com.mobilegh.ui.components.placeBarLabels as placeWeekLabels
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WeeklyContributionGraphTest {
    @Test fun enoughSpaceShowsEveryKnownCountEvenPastEightWeeks() {
        val widths = List(13) { if (it == 4) 0 else 16 }
        val labels = placeWeekLabels(260f, widths, 4f, selected = 12, peak = 1)
        assertEquals(widths.indices.filter { it != 4 }, labels.map { it.index }.sorted())
    }

    @Test fun denseLabelsFavorSelectionAndPeakAndStayWithinThePlot() {
        val widths = List(52) { index -> if (index % 5 == 0) 34 else 16 }
        val labels = placeWeekLabels(180f, widths, 4f, selected = 51, peak = 0)
        assertTrue(labels.any { it.index == 51 && it.right == 180f })
        assertTrue(labels.any { it.index == 0 && it.left == 0f })
        assertTrue(labels.size > 2)
        assertSpacing(labels, widths, 180f, 4f)
    }

    @Test fun adjacentPeakDoesNotCoverTheSelectedValue() {
        val labels = placeWeekLabels(120f, List(6) { 22 }, 4f, selected = 3, peak = 2)
        assertTrue(labels.any { it.index == 3 })
        assertFalse(labels.any { it.index == 2 })
    }

    @Test fun oversizedAndMissingValuesDoNotHideReadableCounts() {
        val labels = placeWeekLabels(100f, listOf(201, 18, 0, 12), 4f, selected = 0, peak = 0)
        assertEquals(listOf(1, 3), labels.map { it.index })
        assertTrue(placeWeekLabels(180f, listOf(0, 0), 4f, null, null).isEmpty())
        assertTrue(placeWeekLabels(0f, listOf(10), 4f, 0, 0).isEmpty())
        assertTrue(placeWeekLabels(180f, emptyList(), 4f, null, null).isEmpty())
    }

    @Test fun narrowWidthsAndScaledTextKeepEveryPlacedNumberWhole() {
        for (count in listOf(3, 6, 12, 26, 52)) {
            for (chartWidth in listOf(128f, 180f, 263f, 340f, 720f)) {
                for (scale in 1..3) {
                    val widths = List(count) { index -> listOf(7, 0, 16, 28, 10, 134)[index % 6] * scale }
                    for (selected in widths.indices) {
                        val labels = placeWeekLabels(chartWidth, widths, 4f, selected, count - 1)
                        if (widths[selected] > 0 && widths[selected] <= chartWidth) {
                            assertTrue(labels.any { it.index == selected })
                        }
                        assertSpacing(labels, widths, chartWidth, 4f)
                    }
                }
            }
        }
    }

    private fun assertSpacing(labels: List<WeekLabel>, widths: List<Int>, chartWidth: Float, gap: Float) {
        for (label in labels) {
            assertTrue(label.left >= 0f && label.right <= chartWidth)
            assertEquals(widths[label.index].toFloat(), label.right - label.left, 0.001f)
            val center = (label.index + 0.5f) * chartWidth / widths.size
            assertTrue(center in label.left..label.right)
        }
        labels.sortedBy { it.left }.zipWithNext { left, right ->
            assertTrue(left.right + gap <= right.left)
        }
    }
}
