package com.mobilegh.data

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class InsightsSmartWindowTest {
    @Test fun trimsLeadingZerosAndKeepsOneTrailingWeek() {
        assertEquals(2..7, activeWeeklyRange(listOf(0, 0, 0, 2, 1, 0, 0, 0)))
    }

    @Test fun startsAfterAnInteriorThreeWeekBreak() {
        assertEquals(6..7, activeWeeklyRange(listOf(2, 1, 0, 0, 0, 0, 4, 2), minWeeks = 1))
    }

    @Test fun shortActiveStreakExpandsToBalancedMinimumWindow() {
        val range = activeWeeklyRange(List(10) { if (it == 8) 3 else 0 })
        assertEquals(4..9, range)
        assertTrue(range.last - range.first + 1 >= 6)
    }

    @Test fun allZeroDataFallsBackToTheWholeInput() {
        assertEquals((0..4), activeWeeklyRange(List(5) { 0 }))
        assertTrue(activeWeeklyRange(emptyList()).isEmpty())
    }

    @Test fun trailingZerosAreCappedAtOneWeek() {
        assertEquals(2..5, activeWeeklyRange(listOf(0, 0, 2, 3, 4, 0, 0, 0), minWeeks = 1))
    }

    @Test fun punchCardPreservesTheSevenByTwentyFourMatrixAcrossSerialization() {
        val source = listOf(listOf(0, 0, 2), listOf(3, 12, 4), listOf(6, 23, 1))
        val summary = aggregatePunchCard(source)
        assertEquals(7 * 24, summary.cells.size)
        val encoded = Json.encodeToString(PunchCardSummary.serializer(), summary)
        val decoded = Json.decodeFromString(PunchCardSummary.serializer(), encoded)
        assertEquals(summary, decoded)
        assertEquals(4, decoded.cells.first { it.day == 3 && it.hour == 12 }.commits)
    }
}
