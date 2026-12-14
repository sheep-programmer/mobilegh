package com.mobilegh.ui.screens

import com.mobilegh.data.Commit
import java.util.PriorityQueue

internal data class CommitGraphRow(
    val index: Int,
    val lane: Int,
    val incoming: List<Int>,
    val passing: List<Int>,
    val outgoing: List<Int>,
) {
    val lastLane = maxOf(lane, incoming.lastOrNull() ?: 0, passing.lastOrNull() ?: 0, outgoing.maxOrNull() ?: 0)

    fun gutterDp(pitch: Float): Float = 28f + lastLane * pitch
}

internal fun graphPitchDp(laneCount: Int) = minOf(11f, 40f / (laneCount - 1).coerceAtLeast(1))

internal class CommitGraph(commits: List<Commit>, continueParents: Boolean) {
    val rows = LinkedHashMap<String, CommitGraphRow>()
    val laneCount: Int
    val order: Comparator<Commit>?

    init {
        val history = commits.distinctBy { it.sha }
        val positions = history.mapIndexed { index, commit -> commit.sha to index }.toMap()
        val targets = mutableListOf<String?>()
        fun freeLane(): Int {
            val available = targets.indexOf(null)
            if (available >= 0) return available
            targets.add(null)
            return targets.lastIndex
        }
        val sorted = childrenFirst(history, positions)
        order = if (sorted === history) null else compareBy { rows[it.sha]?.index }
        for (commit in sorted) {
            val incoming = targets.indices.filter { targets[it] == commit.sha }
            val lane = incoming.firstOrNull() ?: freeLane()
            incoming.forEach { targets[it] = null }
            val passing = targets.indices.filter { targets[it] != null }
            val outgoing = mutableListOf<Int>()
            for (parent in commit.parents.distinctBy { it.sha }) {
                val target = parent.sha
                if (target.isBlank() || target == commit.sha || target in rows) continue
                if (target !in positions && !continueParents) continue
                val next = if (outgoing.isEmpty()) lane else freeLane()
                targets[next] = target
                outgoing.add(next)
            }
            rows[commit.sha] = CommitGraphRow(rows.size, lane, incoming, passing, outgoing)
        }
        laneCount = targets.size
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
