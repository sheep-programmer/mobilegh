package com.mobilegh.ui.screens

import com.mobilegh.data.Content
import com.mobilegh.data.Repo
import com.mobilegh.data.Run
import com.mobilegh.ui.components.parseInstant
import java.time.Duration
import kotlin.math.roundToInt

internal data class BreakdownGroup<T>(val key: String?, val amount: Long, val rows: List<T>)
internal data class Breakdown<T>(val rows: List<T>, val total: Long, val groups: List<BreakdownGroup<T>>)

// 文件大小保留 Long，只在绘制扇区时换算成比例。
internal fun chartWeight(value: Long, total: Long): Int = when {
    value <= 0L || total <= 0L -> 0
    total <= Int.MAX_VALUE -> value.toInt()
    else -> (value.toDouble() / total * 1_000_000).roundToInt().coerceAtLeast(1)
}

private fun <T> breakdown(rows: List<T>, category: (T) -> String, amount: (T) -> Long): Breakdown<T> {
    fun sum(items: List<T>) = items.fold(0L) { acc, row -> acc + amount(row).coerceIn(0L, Long.MAX_VALUE - acc) }
    val grouped = rows.groupBy(category).map { (key, list) -> BreakdownGroup(key, sum(list), list) }
        .sortedByDescending { it.amount }
    // 合并尾部小项，但保留它们原本的排名和点击入口。
    val groups = if (grouped.size <= 6) grouped else {
        val top = grouped.take(5)
        val keep = top.map { it.key }.toSet()
        val rest = rows.filterNot { category(it) in keep }
        top + BreakdownGroup(null, sum(rest), rest)
    }
    return Breakdown(rows, sum(rows), groups)
}

internal fun languageBreakdown(repos: List<Repo>) = breakdown(
    repos.distinctBy { it.id }.sortedByDescending { it.stargazersCount },
    { it.language?.trim().orEmpty() }, { 1L },
)

internal fun directoryBreakdown(contents: List<Content>) = breakdown(
    contents.filter { it.type == "file" && it.submoduleGitUrl == null && it.size >= 0 }.sortedByDescending { it.size },
    { if (it.name.lastIndexOf('.') > 0) ext(it.name) else "" }, { it.size },
)

internal data class RunSample(val run: Run, val seconds: Long?)
internal data class RunTrend(val points: List<RunSample>, val successes: Int, val failures: Int) {
    val completed get() = successes + failures
    val successRate get() = if (completed == 0) null else (100.0 * successes / completed).roundToInt()
}

internal fun recentRuns(runs: List<Run>): RunTrend {
    var successes = 0
    var failures = 0
    // GitHub 返回顺序从新到旧。取消、跳过和未结束的运行不影响成功率和耗时比例。
    val points = runs.asSequence().distinctBy { it.id }.take(10).toList().asReversed().map { run ->
        if (run.status != "completed") return@map RunSample(run, null)
        when (run.conclusion) {
            "success" -> successes++
            "failure", "timed_out", "startup_failure" -> failures++
            else -> return@map RunSample(run, null)
        }
        val start = parseInstant(run.runStartedAt)
        val end = parseInstant(run.updatedAt)
        RunSample(run, if (start == null || end == null || end < start) null else Duration.between(start, end).seconds)
    }
    return RunTrend(points, successes, failures)
}
