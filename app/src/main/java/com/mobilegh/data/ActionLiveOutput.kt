package com.mobilegh.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull

private val ownerPattern = Regex("[A-Za-z0-9][A-Za-z0-9-]{0,38}")
private val repoPattern = Regex("[A-Za-z0-9._-]{1,100}")

/** Only a canonical dotcom job is eligible for the signed-in web session. */
internal fun liveJobUrl(owner: String, repo: String, runId: Long, jobId: Long, htmlUrl: String? = null): String? {
    if (!ownerPattern.matches(owner) || !repoPattern.matches(repo) || repo == "." || repo == ".." ||
        runId <= 0 || jobId <= 0) return null
    val base = "https://github.com/$owner/$repo"
    val target = "$base/actions/runs/$runId/job/$jobId"
    val source = htmlUrl?.substringBefore('#')?.substringBefore('?')
    if (!source.isNullOrBlank() && !source.equals(target, true) &&
        !source.equals("$base/runs/$runId/jobs/$jobId", true) && !source.equals("$base/runs/$jobId", true)) return null
    return target
}

internal fun stepPollDelay(misses: Int): Long = when (misses) {
    0, 1 -> 2_500L
    2 -> 5_000L
    3 -> 10_000L
    else -> 20_000L
}

internal data class LiveOutput(
    val step: Int, val lines: List<ActionLine>, val truncated: Boolean, val numbers: List<Int>,
) {
    // The page can unmount older rows. Preserve previously observed lines, including
    // repeated messages, by their source line number rather than comparing text.
    fun extend(previous: LiveOutput?): LiveOutput {
        if (previous == null || previous.step != step || numbers.first() <= 0 || previous.numbers.first() <= 0) return this
        if (numbers.last() < previous.numbers.last()) return previous
        val keep = previous.numbers.indexOfFirst { it >= numbers.first() }.let { if (it < 0) previous.lines.size else it }
        if (keep == 0) return this
        var start = keep
        var remaining = 131072 - lines.sumOf { it.text.length }
        while (start > 0 && keep - start + lines.size < 500) {
            remaining -= previous.lines[start - 1].text.length
            if (remaining < 0) break
            start--
        }
        val merged = previous.lines.subList(start, keep) + lines
        return LiveOutput(step, merged.mapIndexed { i, line -> line.copy(position = LogPosition(step, i + 1)) },
            truncated || previous.truncated || start != 0 || previous.numbers[keep - 1] + 1 < numbers.first(),
            previous.numbers.subList(start, keep) + numbers)
    }
}

internal fun decodeLiveOutput(raw: String, step: Int): LiveOutput? {
    if (step <= 0 || raw.length > 1_000_000) return null
    val data = runCatching { Json.parseToJsonElement(raw) as? JsonObject }.getOrNull() ?: return null
    if ((data["step"] as? JsonPrimitive)?.intOrNull != step) return null
    val rows = data["rows"] as? JsonArray ?: return null
    if (rows.size !in 1..500) return null
    var size = 0
    val numbers = ArrayList<Int>(rows.size)
    val lines = rows.mapIndexed { index, element ->
        val row = element as? JsonArray ?: return null
        if (row.size !in 3..4) return null
        val number = (row.getOrNull(3) as? JsonPrimitive)?.intOrNull ?: 0
        if (number < 0 || (number > 0 && number <= (numbers.lastOrNull() ?: 0))) return null
        numbers += number
        val text = (row[0] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return null
        size += text.length
        if (size > 131072 || text.length > 8192) return null
        val time = (row[1] as? JsonPrimitive)?.content.orEmpty().take(40)
        val kind = when ((row[2] as? JsonPrimitive)?.content) {
            "error" -> LogKind.Error
            "warning" -> LogKind.Warning
            "notice" -> LogKind.Notice
            "command" -> LogKind.Command
            else -> LogKind.Plain
        }
        ActionLine(LogPosition(step, index + 1), time, text, emptyList(), kind, emptyList())
    }
    if (numbers.any { it == 0 }) numbers.fill(0)
    return LiveOutput(step, lines, (data["truncated"] as? JsonPrimitive)?.content == "true", numbers)
}
