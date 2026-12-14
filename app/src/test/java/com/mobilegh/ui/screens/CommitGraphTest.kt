package com.mobilegh.ui.screens

import com.mobilegh.data.Commit
import com.mobilegh.data.ShaRef
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CommitGraphTest {
    private fun commit(sha: String, vararg parents: String) = Commit(sha, parents = parents.map { ShaRef(it) })

    @Test fun graphReservesOnlyTheTracksCrossingEachRowAndCapsWideMerges() {
        val parents = (1..10).map { "branch-$it" }
        val graph = CommitGraph(listOf(commit("before", "merge"), commit("merge", *parents.toTypedArray())) +
            parents.map { commit(it, "base") } + listOf(commit("base", "after"), commit("after")), false)
        val pitch = graphPitchDp(graph.laneCount)
        assertEquals(28f, graph.rows.getValue("before").gutterDp(pitch), 0.01f)
        assertEquals(68f, graph.rows.getValue("merge").gutterDp(pitch), 0.01f)
        assertEquals(68f, graph.rows.getValue("base").gutterDp(pitch), 0.01f)
        assertEquals(28f, graph.rows.getValue("after").gutterDp(pitch), 0.01f)
        assertEquals(11f, graphPitchDp(2), 0.01f)
    }

    @Test fun firstParentStaysOnMainLaneAndSideLaneEndsAtTheCommonAncestor() {
        val graph = CommitGraph(listOf(
            commit("merge", "main", "topic"), commit("topic", "root"), commit("main", "root"), commit("root"),
        ), false)
        assertNull(graph.order)
        assertEquals(2, graph.laneCount)
        assertEquals(CommitGraphRow(0, 0, emptyList(), emptyList(), listOf(0, 1)), graph.rows["merge"])
        assertEquals(CommitGraphRow(1, 1, listOf(1), listOf(0), listOf(1)), graph.rows["topic"])
        assertEquals(CommitGraphRow(2, 0, listOf(0), listOf(1), listOf(0)), graph.rows["main"])
        assertEquals(CommitGraphRow(3, 0, listOf(0, 1), emptyList(), emptyList()), graph.rows["root"])
    }

    @Test fun paginationKeepsTheSameLanesAcrossRepeatedPageBoundaries() {
        val page = listOf(commit("tip", "first", "second", "third"), commit("second", "base"))
        val first = CommitGraph(page, true)
        val full = CommitGraph(page + page.last() + listOf(commit("first", "base"), commit("third", "base"), commit("base")), false)
        first.rows.forEach { (sha, row) -> assertEquals(row, full.rows[sha]) }
        assertEquals(5, full.rows.size)
        assertEquals(listOf(0, 1, 2), full.rows.getValue("base").incoming)
    }

    @Test fun filteredOutParentsDoNotConnectUnrelatedCommitsOrConsumeLanes() {
        val graph = CommitGraph(List(100) { commit("visible-$it", "missing-$it") }, false)
        assertEquals(1, graph.laneCount)
        assertTrue(graph.rows.values.all { it.incoming.isEmpty() && it.outgoing.isEmpty() && it.passing.isEmpty() })
    }

    @Test fun handlesClockSkewWithoutChangingTheSourceList() {
        val original = listOf(commit("parent", "base"), commit("child", "parent"), commit("base"))
        val graph = CommitGraph(original, false)
        assertEquals(listOf("child", "parent", "base"), original.sortedWith(graph.order!!).map { it.sha })
        assertEquals("parent", original.first().sha)
        assertEquals(1, graph.laneCount)
        assertEquals(listOf(0), graph.rows.getValue("parent").incoming)
    }

    @Test fun closedTracksAreReusedAndDuplicateParentsDoNotFork() {
        val graph = CommitGraph(listOf(
            commit("merge", "base", "feature", "feature", ""), commit("feature", "base"),
            commit("base", "root", "fix"), commit("fix", "root"), commit("root"),
        ), false)
        assertEquals(2, graph.laneCount)
        assertEquals(listOf(0, 1), graph.rows.getValue("base").outgoing)
        assertEquals(1, graph.rows.getValue("fix").lane)
    }
}
