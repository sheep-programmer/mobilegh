package com.mobilegh.ui.screens

import com.mobilegh.data.Commit
import java.util.PriorityQueue

private const val MAX_TRACKS = 4
internal const val FOLDED_COLUMN = MAX_TRACKS - 1

internal fun graphCenterDp(column: Int) = 20 + column * 10

internal data class GraphEdge(val center: Int, val boundary: Int, val lane: Int?)

internal data class GraphHalf(val edges: List<GraphEdge>, val folded: Int) {
    val lastColumn = edges.maxOfOrNull { maxOf(it.center, it.boundary) } ?: 0
}

internal data class CommitGraphLayout(val node: Int, val above: GraphHalf, val below: GraphHalf) {
    private val lastColumn = maxOf(node, above.lastColumn, below.lastColumn)
    val linear = lastColumn == 0
    val gutterDp = if (above.folded > 0 || below.folded > 0) graphCenterDp(MAX_TRACKS) + 10
        else maxOf(40, graphCenterDp(lastColumn) + 10)
}

private class GraphColumns(passing: List<Int>, connected: List<Int>, count: Int) {
    private val limit = if (count > MAX_TRACKS) FOLDED_COLUMN else count
    val folded = count - limit
    private val visible = (passing + connected.take(MAX_TRACKS)).sorted().take(limit)

    fun column(lane: Int): Int = visible.indexOf(lane).let { if (it < 0) FOLDED_COLUMN else it }
    fun hides(lane: Int) = folded > 0 && lane !in visible
}

internal data class CommitGraphRow(
    val index: Int,
    val lane: Int,
    val incoming: List<Int>,
    val passing: List<Int>,
    val outgoing: List<Int>,
    val passingCount: Int = passing.size,
) {
    fun layout(): CommitGraphLayout {
        val middle = GraphColumns(passing, listOf(lane), passingCount + 1)
        val node = if (middle.hides(lane)) MAX_TRACKS else middle.column(lane)
        fun half(connected: List<Int>): GraphHalf {
            val boundary = GraphColumns(passing, connected, passingCount + connected.size)
            val edges = buildList {
                for (track in passing) {
                    val colorLane = track.takeUnless { middle.hides(it) && boundary.hides(it) }
                    add(GraphEdge(middle.column(track), boundary.column(track), colorLane))
                    if (colorLane == null) break
                }
                for (track in connected) {
                    add(GraphEdge(node, boundary.column(track), track.takeUnless { boundary.hides(it) && connected.size > 1 }))
                    if (boundary.hides(track)) break
                }
            }
            return GraphHalf(edges, boundary.folded)
        }
        return CommitGraphLayout(node, half(incoming), half(outgoing.sorted()))
    }
}

internal class CommitGraph(commits: List<Commit>, continueParents: Boolean) {
    val rows = LinkedHashMap<String, CommitGraphRow>()
    var laneCount = 0
        private set
    val order: Comparator<Commit>?

    init {
        val history = commits.distinctBy { it.sha }
        val positions = history.mapIndexed { index, commit -> commit.sha to index }.toMap()
        val waiting = mutableMapOf<String, MutableList<Int>>()
        val active = sortedSetOf<Int>()
        val available = PriorityQueue<Int>()
        fun freeLane(): Int = available.poll() ?: laneCount++
        val sorted = childrenFirst(history, positions)
        order = if (sorted === history) null else compareBy { rows[it.sha]?.index }
        for (commit in sorted) {
            val incoming = waiting.remove(commit.sha)?.sorted().orEmpty()
            val lane = incoming.firstOrNull() ?: freeLane()
            for (track in incoming) {
                active.remove(track)
                if (track != lane) available.add(track)
            }
            val passing = active.take(MAX_TRACKS)
            val passingCount = active.size
            val outgoing = mutableListOf<Int>()
            for (parent in commit.parents.distinctBy { it.sha }) {
                val target = parent.sha
                if (target.isBlank() || target == commit.sha || target in rows) continue
                if (target !in positions && !continueParents) continue
                val next = if (outgoing.isEmpty()) lane else freeLane()
                waiting.getOrPut(target) { mutableListOf() }.add(next)
                active.add(next)
                outgoing.add(next)
            }
            if (outgoing.isEmpty()) available.add(lane)
            rows[commit.sha] = CommitGraphRow(rows.size, lane, incoming, passing, outgoing, passingCount)
        }
    }

    private fun childrenFirst(history: List<Commit>, positions: Map<String, Int>): List<Commit> {
        val children = IntArray(history.size)
        var ordered = true
        history.forEachIndexed { index, commit ->
            for (parent in commit.parents) {
                val position = positions[parent.sha] ?: continue
                children[position]++
                if (position < index) ordered = false
            }
        }
        if (ordered) return history
        val ready = children.indices.filterTo(PriorityQueue()) { children[it] == 0 }
        val result = ArrayList<Commit>(history.size)
        while (ready.isNotEmpty()) {
            val commit = history[ready.remove()]
            result.add(commit)
            for (parent in commit.parents) {
                val position = positions[parent.sha] ?: continue
                if (--children[position] == 0) ready.add(position)
            }
        }
        return if (result.size == history.size) result else history
    }
}
