package com.mobilegh.ui.screens

import com.mobilegh.data.Commit
import com.mobilegh.data.ShaRef
import com.mobilegh.data.User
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
        val layouts = graph.rows.mapValues { it.value.layout() }
        assertTrue(layouts.getValue("before").linear)
        assertTrue(layouts.getValue("after").linear)
        assertTrue(layouts.values.all { it.gutterDp <= 70 })
        assertEquals(7, layouts.getValue("merge").below.folded)
        assertEquals(7, layouts.getValue("base").above.folded)
        assertEquals(0, layouts.getValue("base").below.folded)
        assertEquals(4, layouts.getValue("branch-10").node)
        assertTrue(layouts.getValue("branch-10").above.edges.contains(GraphEdge(4, 3, 9)))
        assertTrue(layouts.getValue("branch-10").above.edges.contains(GraphEdge(3, 3, null)))
        layouts.values.zipWithNext { previous, next ->
            assertEquals(previous.below.folded, next.above.folded)
            assertEquals(previous.below.edges.map { it.boundary }.toSet(), next.above.edges.map { it.boundary }.toSet())
        }
    }

    @Test fun differentAuthorsOnOneBranchKeepAVerifiedSinglePath() {
        val commits = List(80) { index ->
            commit("sha-$index", "sha-${index + 1}").copy(author = User(login = "user-$index"))
        }
        val layouts = CommitGraph(commits, false).rows.values.map { it.layout() }
        assertTrue(layouts.all { it.linear && it.gutterDp == 40 })
        assertTrue(layouts.first().above.edges.isEmpty())
        assertTrue(layouts.last().below.edges.isEmpty())
        layouts.zipWithNext { previous, next ->
            assertEquals(listOf(GraphEdge(0, 0, 0)), previous.below.edges)
            assertEquals(previous.below, next.above)
        }
    }

    @Test fun wideMergeOnAnotherPageCannotSqueezeExistingTracks() {
        val first = listOf(commit("tip", "main", "topic"), commit("topic", "join"), commit("main", "join"))
        val parents = List(40) { "branch-$it" }
        val page = CommitGraph(first, true)
        val full = CommitGraph(first + commit("join", *parents.toTypedArray()), true)
        for ((sha, row) in page.rows) assertEquals(row.layout(), full.rows.getValue(sha).layout())
        assertEquals(1, full.rows.getValue("topic").layout().node)
        assertEquals(37, full.rows.getValue("join").layout().below.folded)
    }

    @Test fun passingTracksSlideInWhenASlotClosesWithoutChangingTheirColor() {
        val graph = CommitGraph(listOf(
            commit("tip", "main", "side", "other"), commit("side"), commit("other", "main"), commit("main"),
        ), false)
        val side = graph.rows.getValue("side").layout()
        val other = graph.rows.getValue("other").layout()
        assertTrue(side.above.edges.contains(GraphEdge(2, 2, 2)))
        assertTrue(side.below.edges.contains(GraphEdge(2, 1, 2)))
        assertTrue(other.above.edges.contains(GraphEdge(1, 1, 2)))
        assertEquals(1, other.node)
        assertEquals(40, other.gutterDp)
    }

    @Test fun denseHistoryKeepsBoundedPassingTracksAndUnfoldsAsBranchesEnd() {
        val branches = List(2_000) { "topic-$it" }
        val history = listOf(commit("merge", *branches.toTypedArray())) + branches.map { commit(it) }
        val graph = CommitGraph(history, false)
        assertEquals(1_999, graph.rows.getValue("topic-0").passingCount)
        assertTrue(graph.rows.values.all { it.passing.size <= 4 })
        val layouts = graph.rows.values.map { it.layout() }
        layouts.zipWithNext { previous, next ->
            assertEquals(previous.below.folded, next.above.folded)
            assertEquals(previous.below.edges.map { it.boundary }.toSet(), next.above.edges.map { it.boundary }.toSet())
        }
        assertEquals(2, layouts[1_996].above.folded)
        assertEquals(0, layouts[1_997].above.folded)
        assertTrue(layouts.last().linear)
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
        assertTrue(graph.rows.values.all { it.layout().above.edges.isEmpty() && it.layout().below.edges.isEmpty() })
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
