package com.mobilegh.ui.screens

import com.mobilegh.data.Content
import com.mobilegh.data.Repo
import com.mobilegh.data.Run
import org.junit.Assert.*
import org.junit.Test

class BrowseStatsTest {
    @Test fun languagesCountEachRepositoryOnceAndPreserveRankingInsideGroups() {
        val a = Repo(id = 4, language = "Kotlin", stargazersCount = 3)
        val b = Repo(id = 5, language = " Kotlin ", stargazersCount = 8)
        val c = Repo(id = 9, language = null, stargazersCount = 7)
        val stats = languageBreakdown(listOf(a, b, a, c))
        assertEquals(3L, stats.total)
        assertEquals(listOf(b, c, a), stats.rows)
        assertEquals(BreakdownGroup("Kotlin", 2, listOf(b, a)), stats.groups.first())
        assertEquals("", stats.groups.last().key)
    }

    @Test fun directoryIgnoresLinksAndSubmodulesAndHandlesLargeAndEmptyFiles() {
        val big = Content(name = "a.MP4", size = 5_000_000_000L)
        val other = Content(name = "b.mp4", size = 200)
        val empty = Content(name = ".gitignore")
        val stats = directoryBreakdown(listOf(
            Content(type = "dir", size = 123), Content(type = "symlink", size = 456),
            Content(type = "submodule", size = 20), Content(submoduleGitUrl = "url", size = 300),
            empty, other, big,
        ))
        assertEquals(5_000_000_200L, stats.total)
        assertEquals(listOf(big, other, empty), stats.rows)
        assertEquals(BreakdownGroup("mp4", stats.total, listOf(big, other)), stats.groups.first())
        assertEquals("", stats.groups.last().key)
        assertEquals(0, chartWeight(0, 0))
        assertEquals(1, chartWeight(1, stats.total))
        assertEquals(500_000, chartWeight(2_500_000_100, stats.total))
        assertEquals(Long.MAX_VALUE, directoryBreakdown(listOf(big, Content(size = Long.MAX_VALUE))).total)
    }

    @Test fun tailIsGroupedWithoutHidingFiles() {
        val rows = (1..8).map { Content(name = "file.$it", size = it.toLong()) }
        val stats = directoryBreakdown(rows)
        assertEquals(6, stats.groups.size)
        assertEquals(BreakdownGroup(null, 6L, rows.take(3).reversed()), stats.groups.last())
        assertEquals(stats.total, stats.groups.sumOf { it.amount })
    }

    private fun run(id: Long, result: String?) = Run(
        id = id, status = if (result == null) "in_progress" else "completed", conclusion = result,
        runStartedAt = "2026-01-01T00:01:00Z", updatedAt = "2026-01-01T00:01:35Z",
    )

    @Test fun trendExcludesNonDecisionsAndInvalidDurations() {
        val trend = recentRuns(listOf(
            run(6, null), run(5, "skipped"), run(4, "cancelled"),
            run(3, "success").copy(runStartedAt = null),
            run(2, "failure").copy(updatedAt = "2026-01-01T00:00:00Z"), run(1, "success"),
        ))
        assertEquals(67, trend.successRate)
        assertEquals(3, trend.completed)
        assertEquals(listOf(35L, null, null, null, null, null), trend.points.map { it.seconds })
        assertNull(recentRuns(listOf(run(1, "neutral"), run(2, null))).successRate)
    }

    @Test fun trendUsesLatestTenDistinctRunsFromLeftToRight() {
        val trend = recentRuns(listOf(run(20, "timed_out")) + (20L downTo 1L).map { run(it, "success") })
        assertEquals((11L..20L).toList(), trend.points.map { it.run.id })
        assertEquals(90, trend.successRate)
    }
}
