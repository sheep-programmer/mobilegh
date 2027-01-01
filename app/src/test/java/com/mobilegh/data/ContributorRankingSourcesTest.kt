package com.mobilegh.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant

class ContributorRankingSourcesTest {
    private val weeks = listOf(47, 300, 97, 185, 212, 210, 78).mapIndexed { index, count ->
        """{"w":${1794700800L + index * 604800L},"c":$count,"a":2,"d":1}"""
    }.joinToString(",")
    private val graph = """[{"author":{"id":77,"login":"dev","avatar":"https://avatars.githubusercontent.com/u/77"},"total":1129,"weeks":[$weeks]}]"""
    private val weekly = readContributorRanking(graph.byteInputStream(), web = true)

    @Test fun graphAndStatsUseTheirOwnTotalsEvenWhenAnonymousContributorsOnlyAppearInTheList() {
        val rest = readContributorRanking(graph.replace("\"avatar\"", "\"avatar_url\"").byteInputStream(), false)
        assertEquals(rest.records, weekly.records)
        assertEquals("https://avatars.githubusercontent.com/u/77", weekly.records.single().author?.avatarUrl)
        val list = ContributionSnapshot(listOf(
            ContributionRecord(User(login = "dev", id = 77), 1180),
            ContributionRecord(User(type = "Anonymous", name = "Anon"), 7),
        ), ContributionSource.ContributorList)
        assertFalse(weekly.covers(list))
        val shown = aggregateContributions(weekly, ContributionRange.All, now = Instant.parse("2027-01-02T00:00:00Z"))
        assertEquals(1129L, shown.commits)
        assertEquals(7, shown.weekly.size)
        assertEquals(1129L, shown.weekly.sumOf { requireNotNull(it.commits) })
        assertEquals(1187L, aggregateContributions(list, ContributionRange.All).commits)
    }

    @Test fun graphIsRequestedFirstAndDoesNotNeedStatsOrRetries() = runBlocking {
        assertSame(weekly, resolveContributorRanking({ error("unexpected REST") }, { weekly }, { error("unexpected wait") }))
    }

    @Test fun unavailableGraphImmediatelyFallsBackToStats() = runBlocking {
        for (invalid in listOf(null, weekly.previewRows())) {
            val order = mutableListOf<String>()
            val result = resolveContributorRanking({ order += "stats"; weekly }, { order += "graph"; invalid })
            assertSame(weekly, result)
            assertEquals(listOf("graph", "stats"), order)
        }
        assertSame(weekly, resolveContributorRanking({ weekly }, { throw kotlinx.serialization.SerializationException("html") }))
    }

    @Test fun slowGraphIsCancelledWhenStatsAreReady() = runBlocking {
        var cancelled = false
        val result = resolveContributorRanking({ weekly }, {
            try { kotlinx.coroutines.awaitCancellation() } finally { cancelled = true }
        })
        assertSame(weekly, result)
        assertTrue(cancelled)
    }

    @Test fun temporaryStatsFailureDoesNotDiscardAnInFlightGraph() = runBlocking {
        val started = kotlinx.coroutines.CompletableDeferred<Unit>()
        val result = resolveContributorRanking({ started.complete(Unit); throw ApiException(503, "busy") }, {
            started.await()
            weekly
        })
        assertSame(weekly, result)
    }

    @Test fun graphFailureDoesNotStopLimitedStatsRetries() = runBlocking {
        val attempts = mutableListOf<Int>()
        var graphs = 0
        val result = resolveContributorRanking({
            attempts += it
            if (it < 2) throw ApiException(202, "pending")
            weekly
        }, { graphs++; throw java.io.IOException() }, {})
        assertEquals(listOf(0, 1, 2), attempts)
        assertEquals(1, graphs)
        assertSame(weekly, result)
        val failure = runCatching {
            resolveContributorRanking({ throw ApiException(202, "pending") }, { null }, {})
        }.exceptionOrNull()
        assertEquals(202, (failure as ApiException).code)
    }

    @Test fun permissionsRateLimitsAndCancellationStopRetries() = runBlocking {
        for (code in listOf(401, 403, 404, 429)) {
            var statsCalls = 0
            val error = runCatching {
                resolveContributorRanking({ statsCalls++; throw ApiException(code, "denied") }, { null })
            }.exceptionOrNull()
            assertEquals(code, (error as ApiException).code)
            assertEquals(1, statsCalls)
        }
        val error = runCatching {
            resolveContributorRanking({ error("unexpected stats") }, { throw CancellationException() })
        }.exceptionOrNull()
        assertTrue(error is CancellationException)
    }

    @Test fun graphPathCannotLeaveGitHubOrChangeTheRoute() {
        assertEquals("https://github.com/octocat/project/graphs/contributors-data", contributorGraphUrl("octocat", "project"))
        for (bad in listOf("", " ", ".", "..", "a/b", "a\\b", "https://example.org")) {
            assertNull(contributorGraphUrl("owner", bad))
            assertNull(contributorGraphUrl(bad, "repo"))
        }
    }
}
