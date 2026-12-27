package com.mobilegh.data

import com.mobilegh.i18n.tr
import kotlinx.coroutines.delay
import kotlinx.serialization.Serializable
import java.time.LocalDate
import java.time.format.DateTimeParseException

internal object RepoInsights {
    suspend fun activity(
        owner: String,
        name: String,
        force: Boolean,
        request: suspend (String, Boolean) -> Resp = { path, refresh -> Api.call("GET", path, force = refresh) },
    ): List<WeekActivity> {
        val path = "/repos/$owner/$name/stats/commit_activity"
        repeat(4) { attempt ->
            if (attempt > 0) delay(1500L * attempt)
            val response = request(path, force || attempt > 0)
            when (response.code) {
                202 -> Unit
                204 -> return emptyList()
                else -> return Api.decodeJson(path, Api.ensureOk(response).body)
            }
        }
        throw ApiException(202, tr("GitHub 正在统计，请稍后下拉刷新"))
    }

    suspend fun contributors(owner: String, name: String, force: Boolean): ContributionSnapshot {
        val ranking = rankingSlot(owner, name, compact = true)
        val saved = ranking?.peek() ?: ranking?.takeIf { it.mayHaveSnapshot() }?.read()
        if (saved != null && ranking != null && !ranking.stale(saved)) {
            return saved.data.copy(records = saved.data.records.take(10).map { it.copy(weeks = emptyList()) })
        }
        val page = ContributionStats.firstPage(owner, name, force)
        if (page.status == ContributionStatus.Unavailable) throw ApiException(503, page.message ?: tr("暂时无法加载贡献者列表"))
        return page.copy(records = page.records.take(10), nextPage = null)
    }

    fun trafficDate(timestamp: String): String = try {
        LocalDate.parse(timestamp.substringBefore('T')).toString().takeLast(5)
    } catch (_: DateTimeParseException) {
        tr("未知")
    }

    suspend fun codeFrequency(owner: String, name: String, force: Boolean = false): List<CodeFrequencyWeek> =
        statsGet("/repos/$owner/$name/stats/code_frequency", force, empty = { emptyList() }) { parseCodeFrequency(Api.json.decodeFromString<List<List<Long>>>(it)) }

    suspend fun punchCard(owner: String, name: String, force: Boolean = false): PunchCardSummary =
        statsGet("/repos/$owner/$name/stats/punch_card", force, empty = { aggregatePunchCard(emptyList()) }) { aggregatePunchCard(Api.json.decodeFromString<List<List<Int>>>(it)) }

    suspend fun participation(owner: String, name: String, force: Boolean = false): ParticipationStats =
        statsGet("/repos/$owner/$name/stats/participation", force, empty = { ParticipationStats() }) { Api.json.decodeFromString(it) }

    suspend fun sbom(owner: String, name: String, force: Boolean = false): SbomDocument =
        statsGet("/repos/$owner/$name/dependency-graph/sbom", force, empty = { SbomDocument() }) { parseSbomResponse(it) }

    private suspend fun <T> statsGet(path: String, force: Boolean, empty: () -> T, decode: (String) -> T): T {
        repeat(3) { attempt ->
            if (attempt > 0) delay(1200L * attempt)
            val response = Api.call("GET", path, force = force || attempt > 0)
            if (response.code == 202) return@repeat
            if (response.code == 204) return empty()
            if (response.code == 422 && path.endsWith("/stats/code_frequency") &&
                response.body.contains("10000 commits", ignoreCase = true)) {
                throw ApiException(422, tr("提交次数达到 10,000 次后，GitHub 不再提供增删行数。你可以查看上方的提交活跃度。"), ApiException.Kind.Notice)
            }
            return decode(Api.ensureOk(response).body)
        }
        throw ApiException(202, tr("GitHub 正在统计，请稍后下拉刷新"))
    }
}

@kotlinx.serialization.Serializable
data class CodeFrequencyWeek(val timestamp: Long = 0, val additions: Int = 0, val deletions: Int = 0) {
    val net: Int get() = additions + deletions
}

@kotlinx.serialization.Serializable
data class ParticipationStats(val all: List<Int> = emptyList(), val owner: List<Int> = emptyList())

/** Returns the most recent active run, trimming long inactive periods. */
fun activeWeeklyRange(counts: List<Int>, breakWeeks: Int = 3, minWeeks: Int = 6): IntRange {
    if (counts.isEmpty()) return IntRange.EMPTY
    val firstNonZero = counts.indexOfFirst { it > 0 }
    if (firstNonZero < 0) return counts.indices
    val lastNonZero = counts.indexOfLast { it > 0 }
    var start = firstNonZero
    var cursor = lastNonZero - 1
    val requiredBreak = breakWeeks.coerceAtLeast(1)
    while (cursor >= firstNonZero) {
        if (counts[cursor] > 0) {
            cursor--
            continue
        }
        val gapEnd = cursor
        while (cursor >= firstNonZero && counts[cursor] <= 0) cursor--
        val gapStart = cursor + 1
        if (gapEnd - gapStart + 1 >= requiredBreak) {
            start = gapEnd + 1
            break
        }
    }
    var end = minOf(counts.lastIndex, lastNonZero + 1)
    val minimum = minWeeks.coerceAtLeast(1)
    if (end - start + 1 < minimum) {
        // Prefer pulling the left edge back into the active history. When the
        // active run starts at index zero, also borrow a few trailing weeks so
        // short-lived repositories still get a balanced chart window.
        start = maxOf(firstNonZero, (end - minimum + 1).coerceAtLeast(0))
        if (end - start + 1 < minimum) {
            end = minOf(counts.lastIndex, start + minimum - 1)
            if (end - start + 1 < minimum) start = maxOf(0, end - minimum + 1)
        }
    }
    return start..end
}

@Serializable
data class PunchCardCell(val day: Int, val hour: Int, val commits: Int)

@Serializable
data class PunchCardSummary(
    val commits: Int = 0,
    val byDay: List<Int> = emptyList(),
    val byHour: List<Int> = emptyList(),
    val cells: List<PunchCardCell> = emptyList(),
)

fun parseCodeFrequency(values: List<List<Long>>): List<CodeFrequencyWeek> = values.mapNotNull { row ->
    if (row.size < 3) null else CodeFrequencyWeek(row[0], row[1].coerceIn(Int.MIN_VALUE.toLong(), Int.MAX_VALUE.toLong()).toInt(), row[2].coerceIn(Int.MIN_VALUE.toLong(), Int.MAX_VALUE.toLong()).toInt())
}

fun aggregatePunchCard(values: List<List<Int>>): PunchCardSummary {
    val days = MutableList(7) { 0 }
    val hours = MutableList(24) { 0 }
    val cells = MutableList(7 * 24) { 0 }
    values.forEach { row ->
        if (row.size >= 3) {
            val day = row[0].coerceIn(0, 6); val hour = row[1].coerceIn(0, 23); val count = row[2].coerceAtLeast(0)
            days[day] += count; hours[hour] += count
            cells[day * 24 + hour] += count
        }
    }
    return PunchCardSummary(
        values.sumOf { it.getOrNull(2)?.coerceAtLeast(0) ?: 0 }, days, hours,
        cells.mapIndexed { index, commits -> PunchCardCell(index / 24, index % 24, commits) },
    )
}

@kotlinx.serialization.Serializable
data class SbomExternalRef(val referenceType: String = "", val referenceLocator: String = "")

@kotlinx.serialization.Serializable
data class SbomPackage(
    val name: String = "",
    val versionInfo: String? = null,
    val licenseConcluded: String? = null,
    val purl: String? = null,
    val externalRefs: List<SbomExternalRef> = emptyList(),
) {
    val resolvedPurl: String?
        get() = purl?.takeIf { it.isNotBlank() }
            ?: externalRefs.firstOrNull { it.referenceType.equals("purl", true) }?.referenceLocator?.takeIf { it.isNotBlank() }
}

@kotlinx.serialization.Serializable
data class SbomDocument(val spdxVersion: String? = null, val packages: List<SbomPackage> = emptyList())

@kotlinx.serialization.Serializable
private data class SbomEnvelope(val sbom: SbomDocument? = null)

internal fun parseSbomResponse(body: String): SbomDocument {
    val envelope = Api.plain.decodeFromString<SbomEnvelope>(body)
    val doc = envelope.sbom ?: Api.plain.decodeFromString<SbomDocument>(body)
    return doc.copy(packages = doc.packages.map { pkg -> pkg.copy(purl = pkg.resolvedPurl) })
}

/** Stable cache envelopes for insight panels. Keep these serializable when adding fields. */
@Serializable
data class CodeFrequencySummary(val weeks: List<CodeFrequencyWeek> = emptyList())

@Serializable
data class ParticipationSummary(val all: List<Int> = emptyList(), val owner: List<Int> = emptyList())

@Serializable
data class PulseSummary(
    val mergedPullRequests: Int = 0,
    val openPullRequests: Int = 0,
    val closedIssues: Int = 0,
    val openIssues: Int = 0,
    val days: Int = 7,
)

fun sbomPackages(document: SbomDocument): List<SbomPackage> = document.packages.filter { it.name.isNotBlank() }.distinctBy { it.purl ?: "${it.name}@${it.versionInfo}" }
