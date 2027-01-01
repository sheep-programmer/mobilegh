package com.mobilegh.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.util.Locale
import com.mobilegh.i18n.tr
import com.mobilegh.i18n.trf

/** Nullable counts preserve the distinction between a missing metric and a reported zero. */
@Serializable
data class ContributionWeek(
    @SerialName("w") val start: Long = 0,
    @SerialName("c") val commits: Long? = null,
    @SerialName("a") val additions: Long? = null,
    @SerialName("d") val deletions: Long? = null,
)

@Serializable
data class ContributionRecord(
    val author: User? = null,
    val total: Long? = null,
    val weeks: List<ContributionWeek> = emptyList(),
)

enum class ContributionSource { Statistics, ContributorList }
enum class ContributionStatus { Ready, Empty, Pending, Unavailable }

@Serializable
data class ContributionSnapshot(
    val records: List<ContributionRecord> = emptyList(),
    val source: ContributionSource = ContributionSource.Statistics,
    val status: ContributionStatus = ContributionStatus.Ready,
    val message: String? = null,
    /** True while the contributor list has further pages that have not been loaded yet. */
    val truncated: Boolean = false,
    @kotlinx.serialization.Transient val loadedAt: Instant = Instant.now(),
    /** Next page the screen should request; null when the list is complete. */
    val nextPage: Int? = null,
    /**
     * 列表由默认分支最近的提交逐页汇总而来（超大仓库）：每一行的数字是最近这段历史里的提交数，
     * 不是累计提交数；后续页要用 [ContributionStats.commitAuthorPage] 读取。
     */
    val commitPaged: Boolean = false,
    val commitRef: String? = null,
    val partialRanking: Boolean = false,
    val historyTrimmed: Boolean = false,
    val fromWebGraph: Boolean = false,
    val totalAuthors: Int? = null,
    val rankedAuthors: Int? = null,
    val weeklyEligible: Boolean = false,
    val oversized: Boolean = false,
    val rateLimited: Boolean = false,
)

/** One page of GET /contributors; [hasNext] comes from the Link header (or a full page when absent). */
data class ContributorPage(
    val records: List<ContributionRecord>,
    val hasNext: Boolean,
    /** 这一步实际读取的上游页数（提交分页时一步可能读多页）；游标按它前进。 */
    val pagesRead: Int = 1,
    val commitRef: String? = null,
    val rateLimited: Boolean = false,
)

@Serializable
internal data class AuthorCount(val value: Long, val indexed: Boolean = false)

internal fun ContributionSnapshot.previewRows() = copy(
    records = records.take(3).map { it.copy(weeks = emptyList()) }, nextPage = null,
)

enum class ContributionRange(private val labelZh: String, val days: Long? = null) {
    All("全部提交"), Year("最近一年", 365), HalfYear("最近半年", 182),
    NinetyDays("最近 90 天", 90), ThirtyDays("最近 30 天", 30), Custom("自定义");
    val label: String get() = tr(labelZh)
}

/** Dates are inclusive in the UI. All calculations use UTC, matching GitHub's weekly buckets. */
data class ContributionDates(val start: LocalDate, val end: LocalDate) {
    init { require(!start.isAfter(end)) }
}

data class ContributionDateValidation(val dates: ContributionDates? = null, val error: String? = null)

fun validateContributionDates(start: String, end: String, today: LocalDate): ContributionDateValidation {
    fun parse(value: String): LocalDate? {
        if (!Regex("\\d{4}-\\d{2}-\\d{2}").matches(value.trim())) return null
        return try { LocalDate.parse(value.trim(), DateTimeFormatter.ISO_LOCAL_DATE) }
        catch (_: DateTimeParseException) { null }
    }
    val first = parse(start) ?: return ContributionDateValidation(error = tr("开始日期无效，请使用 YYYY-MM-DD"))
    val last = parse(end) ?: return ContributionDateValidation(error = tr("结束日期无效，请使用 YYYY-MM-DD"))
    return when {
        first.isBefore(LocalDate.of(1970, 1, 1)) -> ContributionDateValidation(error = tr("开始日期不能早于 1970-01-01"))
        first.isAfter(last) -> ContributionDateValidation(error = tr("开始日期不能晚于结束日期"))
        last.isAfter(today) -> ContributionDateValidation(error = tr("结束日期不能晚于今天（UTC）"))
        else -> ContributionDateValidation(ContributionDates(first, last))
    }
}

data class ContributionPoint(val start: LocalDate, val commits: Long?)

data class ContributorContribution(
    val key: String,
    val author: User?,
    val commits: Long?,
    val additions: Long?,
    val deletions: Long?,
    val share: Double?,
    val weekly: List<ContributionPoint>,
    val activeWeeks: Int?,
    val firstActiveWeek: LocalDate?,
    val lastActiveWeek: LocalDate?,
    val linesCoverAllCommits: Boolean,
)

data class ContributionSummary(
    val contributors: List<ContributorContribution>,
    val commits: Long?,
    val additions: Long?,
    val deletions: Long?,
    val weekly: List<ContributionPoint>,
    val requestedDates: ContributionDates?,
    val availableDates: ContributionDates?,
    val includedDates: ContributionDates?,
    val rangeUnavailable: Boolean,
    val partialCoverage: Boolean,
    val boundaryWeeksIncluded: Boolean,
    val linesCoverAllCommits: Boolean,
)

private fun Long?.validCount() = this?.takeIf { it >= 0 }

// Fail closed on overflow rather than displaying a wrapped, negative total or inventing a value.
internal fun Long?.addCount(extra: Long?): Long? {
    val total = validCount() ?: return null
    val count = extra.validCount() ?: return null
    return if (Long.MAX_VALUE - total < count) null else total + count
}

private inline fun <Record> Iterable<Record>.sumCounts(value: (Record) -> Long?): Long? {
    var sum = 0L
    for (record in this) sum = sum.addCount(value(record)) ?: return null
    return sum
}

private fun weekDate(start: Long, today: LocalDate): LocalDate? {
    if (start <= 0) return null
    val day = try { Instant.ofEpochSecond(start).atOffset(ZoneOffset.UTC).toLocalDate() }
    catch (_: java.time.DateTimeException) { return null }
    return day.takeIf { !it.isAfter(today) }
}

private fun User?.contributorKey(index: Int): String = when {
    this != null && id > 0 -> "id:$id"
    !this?.login.isNullOrBlank() -> "login:${login.lowercase(Locale.ROOT)}"
    else -> "anonymous:$index"
}

internal fun ContributionSnapshot.withPreviewTotals(preview: ContributionSnapshot?): ContributionSnapshot {
    if (commitPaged || partialRanking || preview?.partialRanking == true || preview?.status != ContributionStatus.Ready || preview.commitPaged) return this
    val authors = preview.records.filter { !it.author?.login.isNullOrBlank() && it.total != null }
    if (authors.isEmpty()) return this
    val missing = authors.toMutableSet()
    val updated = records.map { record ->
        val user = record.author ?: return@map record
        val match = authors.firstOrNull { candidate ->
            val other = candidate.author ?: return@firstOrNull false
            if (user.id > 0 && other.id > 0) user.id == other.id else user.login.equals(other.login, true)
        } ?: return@map record
        missing.remove(match)
        record.copy(author = match.author, total = match.total)
    }
    return copy(records = updated + missing, status = if (status == ContributionStatus.Empty) ContributionStatus.Ready else status)
}

fun aggregateContributions(
    snapshot: ContributionSnapshot,
    range: ContributionRange,
    custom: ContributionDates? = null,
    now: Instant = snapshot.loadedAt,
    /** 为 true 时保持快照里的先后顺序（边滚动边追加的列表不能因数字变化而换位）。 */
    keepOrder: Boolean = false,
): ContributionSummary {
    val today = now.atOffset(ZoneOffset.UTC).toLocalDate()
    val requested = when (range) {
        ContributionRange.All -> null
        ContributionRange.Custom -> custom
        else -> ContributionDates(today.minusDays(range.days!! - 1), today)
    }
    val invalidRange = range == ContributionRange.Custom &&
        (custom == null || custom.end.isAfter(today) || custom.start.isBefore(LocalDate.of(1970, 1, 1)))
    class Normalized(val key: String, var user: User?, var total: Long? = null) {
        val weeks = HashMap<LocalDate, ContributionWeek>()
    }
    val groups = LinkedHashMap<String, Normalized>(snapshot.records.size)
    val starts = HashMap<Long, LocalDate>()
    snapshot.records.forEachIndexed { index, record ->
        val user = record.author
        val key = user.contributorKey(index)
        val row = groups.getOrPut(key) { Normalized(key, user) }
        row.user = user
        record.total.validCount()?.let { row.total = maxOf(row.total ?: 0L, it) }
        for (week in record.weeks) {
            val date = starts[week.start] ?: weekDate(week.start, today)?.also { starts[week.start] = it } ?: continue
            row.weeks[date] = week
        }
    }
    val normalized = groups.values
    val availableStarts = starts.values.toSortedSet()
    val available = availableStarts.firstOrNull()?.let {
        ContributionDates(it, minOf(availableStarts.last().plusDays(6), today))
    }
    val selectedStarts = if (invalidRange) emptyList() else availableStarts.filter { start ->
        requested == null || (!start.isAfter(requested.end) && !start.plusDays(6).isBefore(requested.start))
    }
    // Keep a shared, continuous axis so absent/zero weeks do not slide other contributors' bars.
    val axis = if (selectedStarts.isEmpty()) emptyList() else generateSequence(selectedStarts.first()) { it.plusWeeks(1) }
        .takeWhile { !it.isAfter(selectedStarts.last()) }.toList()
    val rangeUnavailable = invalidRange || (range != ContributionRange.All && (available == null || axis.isEmpty()))
    val cumulative = if (normalized.isEmpty() && snapshot.status != ContributionStatus.Empty) null else normalized.sumCounts { it.total }
    val commitTotal = when {
        range == ContributionRange.All -> cumulative
        rangeUnavailable -> null
        else -> normalized.sumCounts { row -> axis.sumCounts { row.weeks[it]?.commits } }
    }
    val largeRepository = (cumulative ?: 0L) >= 10_000L || normalized.any { (it.total ?: 0L) >= 10_000L }
    val suppressedLines = largeRepository && normalized.all { row ->
        row.weeks.values.all { (it.additions ?: 0L) == 0L && (it.deletions ?: 0L) == 0L }
    }
    val rows = normalized.map { row ->
        val points = if (axis.isEmpty()) emptyList() else axis.map { day ->
            ContributionPoint(day, row.weeks[day]?.commits.validCount())
        }
        val commits = if (range == ContributionRange.All) row.total else if (rangeUnavailable) null else points.sumCounts { it.commits }
        val hasWeeks = row.weeks.isNotEmpty() && axis.isNotEmpty()
        val active = if (hasWeeks) points.filter { (it.commits ?: 0L) > 0 } else emptyList()
        val complete = hasWeeks && row.total != null && row.total == row.weeks.values.sumCounts { it.commits }
        ContributorContribution(
            row.key, row.user, commits,
            if (hasWeeks && !suppressedLines) axis.sumCounts { row.weeks[it]?.additions } else null,
            if (hasWeeks && !suppressedLines) axis.sumCounts { row.weeks[it]?.deletions } else null,
            if (commits != null && commitTotal != null && commitTotal > 0) commits.toDouble() / commitTotal else null,
            points, if (points.isEmpty() || points.any { it.commits == null }) null else active.size,
            active.firstOrNull()?.start, active.lastOrNull()?.start, complete,
        )
    }.filter { range == ContributionRange.All || it.commits == null || it.commits > 0 ||
        (it.additions ?: 0L) > 0 || (it.deletions ?: 0L) > 0 }
        .let { list ->
            if (keepOrder) list
            else list.sortedWith(compareByDescending<ContributorContribution> { it.commits ?: -1 }
                .thenBy { it.author?.login?.lowercase(Locale.ROOT).orEmpty() }.thenBy { it.key })
        }
    val included = axis.firstOrNull()?.let { ContributionDates(it, minOf(axis.last().plusDays(6), today)) }
    val partial = requested != null && (available == null || requested.start.isBefore(available.start) ||
        requested.end.isAfter(available.end) || axis.any { it !in availableStarts })
    val boundary = requested != null && included != null &&
        (included.start.isBefore(requested.start) || included.end.isAfter(requested.end))
    return ContributionSummary(
        rows, if (rangeUnavailable) null else commitTotal,
        if (axis.isEmpty() || suppressedLines) null else rows.sumCounts { it.additions },
        if (axis.isEmpty() || suppressedLines) null else rows.sumCounts { it.deletions },
        axis.map { day -> ContributionPoint(day, normalized.sumCounts { it.weeks[day]?.commits }) },
        requested, available, included, rangeUnavailable, partial, boundary,
        rows.isNotEmpty() && rows.all { it.linesCoverAllCommits },
    )
}

/** 一年内的每周提交，给大仓库里展开的那一个人用；[truncated] 表示只取到了最近的一部分提交。 */
data class PersonActivity(val weekly: List<ContributionPoint>, val truncated: Boolean)

/**
 * 某个人已经读到的周提交：按周累计，[loadedWeeks] 是已覆盖的周数（从本周往回数）。
 * 往回翻时只读新窗口，已读的部分直接沿用。
 */
class PersonHistory {
    internal val counts = mutableMapOf<LocalDate, Long>()
    internal val missing = mutableSetOf<LocalDate>()
    internal var anchor: LocalDate? = null
        private set
    var loadedWeeks = 0
        private set
    var truncated = false
        private set

    internal fun restore(currentWeek: LocalDate, weekly: List<Long?>): PersonActivity {
        require(weekly.size in 1..52 && (anchor == null || anchor == currentWeek))
        weekly.dropLast(loadedWeeks).forEachIndexed { index, count ->
            val start = currentWeek.minusWeeks((weekly.lastIndex - index).toLong())
            if (count == null) missing.add(start) else counts[start] = count
        }
        anchor = currentWeek
        loadedWeeks = maxOf(loadedWeeks, weekly.size)
        truncated = truncated || missing.isNotEmpty()
        return snapshot(currentWeek, loadedWeeks, emptyMap(), 0, 0, incomplete = false)
    }

    internal fun commit(window: Map<LocalDate, Long>, currentWeek: LocalDate, first: Int, last: Int, incomplete: Boolean) {
        anchor = currentWeek
        counts.putAll(window)
        missing += missingWeeks(window, currentWeek, first, last, incomplete)
        truncated = truncated || incomplete
        loadedWeeks = last + 1
    }

    /** 窗口没读完时，读到的最早一周及更早的周数据不完整，标为缺失 */
    private fun missingWeeks(window: Map<LocalDate, Long>, currentWeek: LocalDate, first: Int, last: Int, incomplete: Boolean): Set<LocalDate> {
        if (!incomplete) return emptySet()
        val oldest = window.keys.minOrNull()
        return (first..last).map { currentWeek.minusWeeks(it.toLong()) }
            .filter { oldest == null || !it.isAfter(oldest) }.toSet()
    }

    internal fun snapshot(
        currentWeek: LocalDate, weeks: Int, window: Map<LocalDate, Long>, first: Int, last: Int, incomplete: Boolean,
    ): PersonActivity {
        val missingNow = missing + missingWeeks(window, currentWeek, first, last, incomplete)
        val weekly = ((weeks - 1) downTo 0).map { back ->
            val start = currentWeek.minusWeeks(back.toLong())
            ContributionPoint(start, if (start in missingNow) null else (counts[start] ?: 0L) + (window[start] ?: 0L))
        }
        return PersonActivity(weekly, truncated || incomplete)
    }
}

private val Resp.pauseRequests: Boolean
    get() = headers["Retry-After"] != null || headers["X-RateLimit-Remaining"] == "0"

internal fun Resp.contributorListTooLarge() = code == 403 && body.contains("too large", ignoreCase = true) &&
    !pauseRequests && !body.contains("rate limit", true)

object ContributionStats {
    private val lastRelation = Regex(""";\s*rel\s*=\s*"?last"?(?=\s*[,;]|$)""", RegexOption.IGNORE_CASE)
    private val lastPage = Regex("""[?&]page=(\d+)(?:&[^>]*)?>\s*;\s*rel\s*=\s*"?last"?(?=\s*[,;]|$)""", RegexOption.IGNORE_CASE)

    private val Resp.links: String?
        get() = headers.values("Link").joinToString(",").trim().ifEmpty { null }

    internal suspend fun checkedTotals(owner: String, name: String, preview: ContributionSnapshot): ContributionSnapshot {
        if (Session.token == null || preview.commitPaged || preview.partialRanking || preview.rateLimited) return preview
        return try {
            withTimeoutOrNull(4_000L) {
                verifyTotals(preview) { declarations, fields, variables ->
                    val query = """query ContributorTotals(${'$'}owner: String!, ${'$'}name: String!, $declarations) {
                        repository(owner: ${'$'}owner, name: ${'$'}name) {
                            defaultBranchRef { target { ... on Commit { $fields } } }
                        }
                    }"""
                    Api.graphql(query, variables + mapOf("owner" to owner, "name" to name), force = true)
                        .obj("repository").obj("defaultBranchRef").obj("target")
                }
            } ?: preview
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            preview
        }
    }

    internal suspend fun verifyTotals(
        preview: ContributionSnapshot,
        history: suspend (String, String, Map<String, String>) -> JsonObject?,
    ): ContributionSnapshot {
        val ids = preview.records.mapIndexedNotNull { index, record ->
            val user = record.author ?: return@mapIndexedNotNull null
            if (user.type != "User" || user.login.isBlank() || user.nodeId.isNullOrBlank()) return@mapIndexedNotNull null
            "author$index" to user.nodeId
        }.toMap()
        if (ids.isEmpty()) return preview
        val declarations = ids.keys.joinToString { "\$$it: ID!" }
        val fields = ids.keys.joinToString(" ") { "$it: history(first: 1, author: {id: \$$it}) { totalCount }" }
        val totals = history(declarations, fields, ids) ?: return preview
        val records = preview.records.mapIndexed { index, record ->
            val count = totals.obj("author$index").str("totalCount")?.toLongOrNull().validCount()
            if (count == null) record else record.copy(total = count)
        }
        return preview.copy(records = records.sortedByDescending { it.total })
    }

    /** 仓库首页只取前三位，个人统计另行校验。 */
    suspend fun preview(
        owner: String,
        name: String,
        force: Boolean = false,
        request: suspend (String, Boolean) -> Resp = { path, refresh -> Api.call("GET", path, force = refresh) },
    ): ContributionSnapshot {
        val response = request("/repos/$owner/$name/contributors?anon=1&per_page=3&page=1", force)
        return preview(response)
    }

    /** 人数请求已带回排名第一的作者。名单为空或只有一人时，这就是完整预览。 */
    internal fun contributorHeader(response: Resp): ContributionSnapshot {
        val count = contributorCount(response)
        val first = preview(response)
        return first.copy(totalAuthors = count, truncated = count > first.records.size,
            rateLimited = response.pauseRequests)
    }

    private fun preview(response: Resp): ContributionSnapshot {
        if (response.code == 204) return ContributionSnapshot(source = ContributionSource.ContributorList, status = ContributionStatus.Empty)
        if (response.code == 202) return ContributionSnapshot(source = ContributionSource.ContributorList,
            status = ContributionStatus.Pending, message = tr("GitHub 正在生成贡献者列表，请稍后重试"),
            rateLimited = response.pauseRequests)
        // 仅当服务端明确拒绝列出大仓库的贡献者时切换数据源。
        if (response.contributorListTooLarge()) {
            return ContributionSnapshot(source = ContributionSource.ContributorList, status = ContributionStatus.Unavailable,
                message = tr("仓库太大，GitHub 无法列出所有贡献者。点「详细统计」可逐页查看最近提交的作者。"))
        }
        Api.ensureOk(response)
        if (response.code != 200) throw ApiException(response.code, trf("暂时无法加载贡献者列表（{0}），请稍后再试", response.code))
        val decoded = decodeContributors(response.body)
        // GitHub 本就按提交数降序返回；这里再排一次，确保展示的是最多的三位。
        // 若排序键缺失，就保持接口顺序，随便取三位即可。
        val ranked = if (decoded.isNotEmpty() && decoded.all { it.total != null }) {
            decoded.sortedByDescending { it.total }
        } else {
            decoded
        }
        val records = ranked.take(3)
        return ContributionSnapshot(records, ContributionSource.ContributorList,
            if (records.isEmpty()) ContributionStatus.Empty else ContributionStatus.Ready,
            rateLimited = response.pauseRequests)
    }

    /** 列表先显示。周统计独立读取，202 和慢统计不再阻塞首屏。 */
    suspend fun load(
        owner: String,
        name: String,
        force: Boolean = false,
        request: suspend (String, Boolean) -> Resp = { path, refresh -> Api.call("GET", path, force = refresh) },
        knownLarge: Boolean = false,
    ): ContributionSnapshot {
        val base = "/repos/$owner/$name"
        if (knownLarge) return loadCommitPaged(base, force, request).copy(oversized = true)
        val response = try {
            withTimeoutOrNull(5_000) {
                request("$base/contributors?anon=1&per_page=$CONTRIBUTOR_PAGE_SIZE&page=1", force)
            }
        } catch (error: ApiException) {
            if (error.code != -1 && error.code !in 500..599) throw error
            null
        }
        val oversized = response?.contributorListTooLarge() == true
        if (oversized || response == null || response.code == 202 || response.code in 500..599) {
            if (response?.pauseRequests == true) {
                Api.ensureOk(response)
                throw ApiException(202, tr("GitHub 正在生成贡献者列表，请稍后重试"))
            }
            return loadCommitPaged(base, force, request).copy(oversized = oversized)
        }
        val first = contributorPage(response)
        val exact = first.records.size.takeIf { !first.hasNext && it < CONTRIBUTOR_PAGE_SIZE }
        val pages = response.links?.let { lastPage.find(it)?.groupValues?.get(1)?.toIntOrNull() }
        return ContributionSnapshot(
            first.records, ContributionSource.ContributorList,
            if (first.records.isEmpty()) ContributionStatus.Empty else ContributionStatus.Ready,
            truncated = first.hasNext, nextPage = if (first.hasNext) 2 else null,
            totalAuthors = exact, weeklyEligible = !first.hasNext || pages == 2,
            rateLimited = response.pauseRequests,
        )
    }

    internal suspend fun firstPage(owner: String, name: String, force: Boolean): ContributionSnapshot {
        val recent = BrowseCache.slot<ContributionSnapshot>(repoGroup(owner, name), "contributor-recent-v1", 120_000L)
        val version = recent?.version()
        val large = oversizedContributors(owner, name)
        if (large && !force && recent != null) {
            val cached = recent.peek() ?: recent.takeIf { it.mayHaveSnapshot() }?.read()
            if (cached != null && !recent.stale(cached)) return cached.data
        }
        val result = load(owner, name, force, request = { path, refresh ->
            if (recent?.current() == false) throw CancellationException("Session changed")
            if ("/contributors?" in path) contributorRequest(owner, name, path, refresh)
            else Api.call("GET", path, force = refresh)
        }, knownLarge = large)
        if (result.status == ContributionStatus.Unavailable && recent != null && recent.current()) {
            val cached = recent.peek() ?: recent.takeIf { it.mayHaveSnapshot() }?.read()
            if (cached != null && cached.data.records.isNotEmpty()) throw ApiException(503, result.message ?: tr("暂时无法加载贡献者列表"))
        }
        if (result.oversized && result.commitPaged && version != null) recent.save(result, version)
        return result
    }

    internal suspend fun currentPreview(owner: String, name: String, force: Boolean): ContributionSnapshot {
        if (!oversizedContributors(owner, name)) {
            val preview = try {
                withTimeoutOrNull(5_000) {
                    preview(owner, name, force) { path, refresh ->
                        val response = contributorRequest(owner, name, path, refresh)
                        if (response.code in 500..599 && response.pauseRequests) {
                            throw ApiException(429, tr("API 调用次数已达上限，请稍后再试"))
                        }
                        response
                    }
                }
            } catch (e: ApiException) {
                if (e.code !in 500..599 && e.code != -1) throw e
                null
            }
            if (preview?.rateLimited == true) return preview
            if (preview == null || preview.status == ContributionStatus.Pending) {
                return loadCommitPaged("/repos/$owner/$name", force) { path, refresh ->
                    Api.call("GET", path, force = refresh)
                }.previewRows()
            }
            if (preview.status != ContributionStatus.Unavailable) return preview
        }
        val slot = rankingSlot(owner, name)
        val ranking = slot?.peek() ?: slot?.takeIf { it.mayHaveSnapshot() }?.read()
        if (!force && ranking != null && slot != null && !slot.stale(ranking)) return ranking.data.asPartialRanking().previewRows()
        return firstPage(owner, name, force).previewRows()
    }

    /** 这些错误不再降级：鉴权失效或限流时换数据源也一样失败。 */
    private val NO_FALLBACK_CODES = setOf(401, 403, 404, 429)

    @Serializable
    private data class CommitRow(val sha: String? = null, val author: User? = null, val commit: CommitDetails? = null) {
        fun contributor(): User? {
            author?.takeIf { it.login.isNotBlank() }?.let { return it }
            val identity = commit?.author ?: return null
            val email = identity.email?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            return User(name = identity.name, email = email, type = "Anonymous")
        }
    }

    @Serializable
    private data class CommitDetails(val author: CommitIdentity? = null)

    @Serializable
    private data class CommitIdentity(val name: String? = null, val email: String? = null, val date: String? = null)

    /**
     * 贡献者列表暂不可用时，从默认分支的最近提交按作者汇总。
     * 首屏只读一页，后续按固定的分支头继续读取，作者集中时也不必等多页。
     */
    private suspend fun loadCommitPaged(
        base: String,
        force: Boolean,
        request: suspend (String, Boolean) -> Resp,
    ): ContributionSnapshot {
        val first = try {
            fetchCommitAuthorPage(base, 1, force, request, maxPages = 1)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: ApiException) {
            if (error.code in NO_FALLBACK_CODES) throw error
            return ContributionSnapshot(source = ContributionSource.ContributorList, status = ContributionStatus.Unavailable,
                message = trf("这个仓库的提交记录暂时不可用 ({0})，可稍后重试", error.code))
        }
        val next = if (first.hasNext) 1 + first.pagesRead else null
        if (first.records.isEmpty()) {
            return ContributionSnapshot(source = ContributionSource.ContributorList,
                status = if (first.hasNext) ContributionStatus.Ready else ContributionStatus.Empty,
                message = tr("最近这些提交的作者都没有关联 GitHub 账号。"),
                truncated = first.hasNext, nextPage = next, commitPaged = true, commitRef = first.commitRef, rateLimited = first.rateLimited)
        }
        return ContributionSnapshot(
            first.records, ContributionSource.ContributorList, ContributionStatus.Ready,
            null,
            truncated = first.hasNext, nextPage = next, commitPaged = true, commitRef = first.commitRef, rateLimited = first.rateLimited,
        )
    }

    suspend fun commitAuthorPage(
        owner: String,
        name: String,
        page: Int,
        force: Boolean = false,
        request: suspend (String, Boolean) -> Resp = { path, refresh -> Api.call("GET", path, force = refresh) },
        known: Set<String> = emptySet(),
        commitRef: String? = null,
    ): ContributorPage = fetchCommitAuthorPage("/repos/$owner/$name", page, force, request, known, commitRef)

    private suspend fun fetchCommitAuthorPage(
        base: String,
        page: Int,
        force: Boolean,
        request: suspend (String, Boolean) -> Resp,
        known: Set<String> = emptySet(),
        commitRef: String? = null,
        maxPages: Int = MAX_COMMIT_PAGES_PER_STEP,
    ): ContributorPage {
        val counts = LinkedHashMap<String, Pair<User, Long>>()
        val seen = HashSet<String>()
        var reference = commitRef
        var newAuthors = 0
        var read = 0
        var hasNext = true
        var limited = false
        // 一批凑够 AUTHORS_PER_STEP 位新作者就停；提交集中在少数人时多读几页，但有上限
        while (hasNext && read < maxPages) {
            currentCoroutineContext().ensureActive()
            val branch = reference?.let { "&sha=${Api.q(it)}" }.orEmpty()
            val response = try {
                request("$base/commits?per_page=$COMMIT_AUTHOR_PAGE_SIZE&page=${page + read}$branch", force)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: ApiException) {
                // 已经读到一部分时先交出已有的，下一批再从失败的那一页重试
                if (read == 0 || error.code != -1 && error.code !in 500..599) throw error
                break
            }
            if (response.code == 204 || response.code == 409 && (response.body.isBlank() || response.body.contains("empty", true))) {
                hasNext = false
                break
            }
            if (read > 0 && response.code in 500..599) break
            Api.ensureOk(response)
            if (response.code != 200) throw ApiException(response.code, trf("暂时无法加载提交记录（{0}），请稍后再试", response.code))
            val rows = withContext(Dispatchers.Default) {
                Api.json.decodeFromString(ListSerializer(CommitRow.serializer()), response.body)
            }
            if (page == 1 && read == 0) reference = reference ?: rows.firstOrNull()?.sha?.takeIf { it.isNotBlank() }
            read++
            for (row in rows) {
                val author = row.contributor() ?: continue
                val key = author.commitAuthorKey() ?: continue
                if (!row.sha.isNullOrBlank() && !seen.add(row.sha)) continue
                val previous = counts[key]
                if (previous == null && key !in known) newAuthors++
                counts[key] = (previous?.first ?: author) to ((previous?.second ?: 0L) + 1L)
            }
            hasNext = hasNextContributorPage(response.links, rows.size, COMMIT_AUTHOR_PAGE_SIZE)
            limited = response.pauseRequests
            if (newAuthors >= AUTHORS_PER_STEP || limited) break
        }
        // 保持提交出现的先后顺序（最近活跃的在前），不按次数重排，列表只会往后追加
        return ContributorPage(
            counts.values.map { (user, count) -> ContributionRecord(author = user, total = count) },
            hasNext = hasNext, pagesRead = read.coerceAtLeast(1), commitRef = reference, rateLimited = limited,
        )
    }

    /** 超大仓库每批列出的作者数：滚到底才读下一批。 */
    private const val AUTHORS_PER_STEP = 30

    /** 一批最多读取的提交页数：提交集中在少数人手里时，限制一次滚动触发的请求数。 */
    private const val MAX_COMMIT_PAGES_PER_STEP = 3

    /** 每页读取的提交数；与 /contributors 的分页大小保持一致。 */
    private const val COMMIT_AUTHOR_PAGE_SIZE = CONTRIBUTOR_PAGE_SIZE

    /**
     * Reads one further page of the cumulative contributor list (anonymous authors included).
     * The screen calls this lazily: one request at a time, as the user scrolls or searches.
     */
    suspend fun contributorPage(
        owner: String,
        name: String,
        page: Int,
        force: Boolean = false,
        request: suspend (String, Boolean) -> Resp = { path, refresh -> Api.call("GET", path, force = refresh) },
    ): ContributorPage = contributorPage(request("/repos/$owner/$name/contributors?anon=1&per_page=$CONTRIBUTOR_PAGE_SIZE&page=$page", force))

    private suspend fun contributorPage(response: Resp): ContributorPage {
        if (response.code == 204) return ContributorPage(emptyList(), hasNext = false)
        Api.ensureOk(response)
        if (response.code != 200) throw ApiException(response.code, trf("暂时无法加载贡献者列表（{0}），请稍后再试", response.code))
        val records = withContext(Dispatchers.Default) { decodeContributors(response.body) }
        return ContributorPage(records, hasNext = hasNextContributorPage(response.links, records.size), rateLimited = response.pauseRequests)
    }

    internal fun contributorCount(response: Resp): Int {
        if (response.code == 204) return 0
        Api.ensureOk(response)
        if (response.code != 200) throw ApiException(response.code, trf("暂时无法加载贡献者列表（{0}），请稍后再试", response.code))
        return countFromFirstPage(response)?.takeIf { it <= Int.MAX_VALUE }?.toInt()
            ?: throw IllegalStateException(tr("GitHub 未提供贡献者总数"))
    }

    private fun countFromFirstPage(response: Resp): Long? {
        val links = response.links
        if (links != null) {
            if (lastRelation.containsMatchIn(links)) {
                return lastPage.find(links)?.groupValues?.get(1)?.toLongOrNull()?.takeIf { it > 0 }
            }
            if (hasNextContributorPage(links, 1)) return null
        }
        val rows = Api.json.parseToJsonElement(response.body) as? JsonArray ?: return null
        return rows.size.toLong().takeIf { it <= 1 }
    }

    /**
     * 展开某一位贡献者时调用：逐页读取其最近 [weeksCount] 周的提交（默认 3 周），按周数。
     * 往回翻时再加载更多周，避免大仓库加载一年导致大量请求或超时。
     * 每读完一页就通过 [onProgress] 交出当前结果（还没读到的更早的周为缺失）；全部读完才不算截断。
     */
    suspend fun personActivity(
        owner: String,
        name: String,
        login: String,
        weeksCount: Int = 3,
        force: Boolean = false,
        request: suspend (String, Boolean) -> Resp = { path, refresh -> Api.call("GET", path, force = refresh) },
        now: Instant = Instant.now(),
        onProgress: (PersonActivity) -> Unit = {},
    ): PersonActivity = readPersonWindow(
        owner, name, login, PersonHistory(), weeksCount.coerceAtLeast(1), force, request, now, onProgress,
        maxPages = ((weeksCount * 3) / 2).coerceIn(5, MAX_PERSON_PAGES),
    )

    /** 最多读取的提交页数：约 5000 条提交，超过的部分较早的周显示为缺失。 */
    private const val MAX_PERSON_PAGES = 50

    /** 增量加载时每个窗口（一次「往回 3 周」）最多读取的提交页数：约 3000 条提交 */
    private const val PAGES_PER_WINDOW = 30

    /**
     * 增量读取某人的周提交：只请求 [addWeeks] 周的新窗口（since / until 限定范围），
     * 已经读过的周保留在 [history] 里，往回翻时不会重新请求。
     * 窗口内提交太多读不完时，该窗口里较早的周标为缺失（null），较新的周仍然完整。
     * 每读完一页通过 [onProgress] 交出当前结果。
     */
    suspend fun personActivityMore(
        owner: String,
        name: String,
        login: String,
        history: PersonHistory,
        addWeeks: Int = 3,
        force: Boolean = false,
        request: suspend (String, Boolean) -> Resp = { path, refresh -> Api.call("GET", path, force = refresh) },
        now: Instant = Instant.now(),
        onProgress: (PersonActivity) -> Unit = {},
    ): PersonActivity = readPersonWindow(owner, name, login, history, addWeeks, force, request, now, onProgress, PAGES_PER_WINDOW)

    @Serializable
    private data class ActivityCommit(val sha: String? = null, val commit: CommitDetails? = null)

    private suspend fun readPersonWindow(
        owner: String,
        name: String,
        login: String,
        history: PersonHistory,
        addWeeks: Int,
        force: Boolean,
        request: suspend (String, Boolean) -> Resp,
        now: Instant,
        onProgress: (PersonActivity) -> Unit,
        maxPages: Int,
    ): PersonActivity {
        require(addWeeks > 0)
        val currentWeek = history.anchor ?: weekStart(now.atOffset(ZoneOffset.UTC).toLocalDate())
        val first = history.loadedWeeks
        val last = first + addWeeks - 1
        val oldestWeek = currentWeek.minusWeeks(last.toLong())
        val newestWeek = currentWeek.minusWeeks(first.toLong())
        val since = oldestWeek.atStartOfDay(ZoneOffset.UTC).toInstant()
        // until 是闭区间：取上一个窗口起点的前一秒，避免同一条提交被两个窗口各算一次
        val until = if (first == 0) null
            else newestWeek.plusWeeks(1).atStartOfDay(ZoneOffset.UTC).toInstant().minusSeconds(1)
        val range = "&since=$since" + (until?.let { "&until=$it" } ?: "")
        val path = "/repos/$owner/$name/commits?author=${Api.q(login)}$range&per_page=$COMMIT_AUTHOR_PAGE_SIZE"
        val windowCounts = mutableMapOf<LocalDate, Long>()
        val seen = HashSet<String>()
        val more = coroutineScope {
            var page = 1
            var readPair = false
            while (page <= maxPages) {
                val end = if (readPair && page < maxPages) page + 1 else page
                val pending = (page..end).map { number ->
                    async { request("$path&page=$number", force) }
                }
                for (call in pending) {
                    val response = call.await()
                    val size = countActivityPage(response, seen, windowCounts, oldestWeek, newestWeek)
                    val links = response.links
                    if (!hasNextContributorPage(links, size, COMMIT_AUTHOR_PAGE_SIZE)) {
                        pending.last().cancel()
                        return@coroutineScope size == 0 && links != null && hasNextContributorPage(links, 1)
                    }
                    onProgress(history.snapshot(currentWeek, last + 1, windowCounts, first, last, incomplete = true))
                    currentCoroutineContext().ensureActive()
                    page++
                    val lastNumber = links?.let { lastPage.find(it)?.groupValues?.get(1)?.toIntOrNull() }
                    val remaining = response.headers["X-RateLimit-Remaining"]?.toIntOrNull()
                    if (remaining == 0 && page > end && page <= maxPages) {
                        throw IllegalStateException(tr("API 调用次数已达上限，请稍后再试"))
                    }
                    readPair = lastNumber != null && lastNumber > page && (remaining == null || remaining >= 5) &&
                        response.headers["Retry-After"] == null && !Api.prefetchLimited()
                }
            }
            true
        }
        val result = history.snapshot(currentWeek, last + 1, windowCounts, first, last, incomplete = more)
        currentCoroutineContext().ensureActive()
        // 提交：窗口读完（或读到上限）后才写入历史，中途取消不会留下半个窗口
        history.commit(windowCounts, currentWeek, first, last, incomplete = more)
        return result
    }

    private suspend fun countActivityPage(
        response: Resp,
        seen: MutableSet<String>,
        counts: MutableMap<LocalDate, Long>,
        oldest: LocalDate,
        newest: LocalDate,
    ): Int = withContext(Dispatchers.Default) {
        if (response.code == 204) return@withContext 0
        Api.ensureOk(response)
        if (response.code != 200) throw ApiException(response.code, trf("暂时无法加载提交记录（{0}），请稍后再试", response.code))
        val items = try {
            Api.json.decodeFromString(ListSerializer(ActivityCommit.serializer()), response.body)
        } catch (error: SerializationException) {
            throw IllegalStateException(tr("提交数据格式无效"), error)
        }
        for (item in items) {
            if (!item.sha.isNullOrBlank() && !seen.add(item.sha)) continue
            val date = item.commit?.author?.date ?: throw IllegalStateException(tr("提交数据格式无效"))
            val week = weekStart(Instant.parse(date).atOffset(ZoneOffset.UTC).toLocalDate())
            if (week in oldest..newest) counts[week] = (counts[week] ?: 0L) + 1
        }
        items.size
    }

    internal suspend fun branchCommitCount(owner: String, name: String, force: Boolean): Long {
        val response = Api.call("GET", "/repos/$owner/$name/commits?per_page=1&page=1", force = force)
        if (response.code == 204) return 0L
        Api.ensureOk(response)
        return countFromFirstPage(response) ?: throw IllegalStateException(tr("GitHub 未提供提交总数"))
    }

    /** 只有 GitHub 给出明确末页或唯一一页时才返回精确计数。 */
    suspend fun authorCommits(
        owner: String,
        name: String,
        login: String,
        force: Boolean = false,
        request: suspend (String, Boolean) -> Resp = { path, refresh -> Api.call("GET", path, force = refresh) },
    ): Long {
        val response = request("/repos/$owner/$name/commits?author=${Api.q(login)}&per_page=1&page=1", force)
        if (response.code == 204) return 0L
        Api.ensureOk(response)
        if (response.code != 200) throw ApiException(response.code, trf("暂时无法加载提交记录（{0}），请稍后再试", response.code))
        countFromFirstPage(response)?.let { return it }
        if (hasNextContributorPage(response.links, 1) && !lastRelation.containsMatchIn(response.links.orEmpty()) &&
            !response.pauseRequests) throw MissingLastPage()
        throw IllegalStateException(tr("GitHub 没有提供该作者在这个仓库的提交总数"))
    }

    internal suspend fun lookupAuthor(
        owner: String, name: String, login: String, force: Boolean,
        request: suspend (String, Boolean) -> Resp = { path, refresh -> Api.call("GET", path, force = refresh) },
    ): AuthorCount {
        require(Regex("[A-Za-z0-9-]{1,39}").matches(login))
        val generation = Session.generation
        val base = Api.BASE
        val count = try {
            authorCommits(owner, name, login, force, request)
        } catch (_: MissingLastPage) {
            null
        }
        if (count != null) return AuthorCount(count)
        if (generation != Session.generation || base != Api.BASE) throw CancellationException("Session changed")
        val query = Api.q("repo:$owner/$name author:$login")
        val result = request("/search/commits?q=$query&per_page=1", force)
        Api.ensureOk(result)
        val root = Api.json.parseToJsonElement(result.body) as? JsonObject
        val indexed = root.long("total_count")
        if (result.code != 200 || root?.bool("incomplete_results") != false || indexed == null || indexed <= 0) {
            throw IllegalStateException(tr("GitHub 没有提供该作者在这个仓库的提交总数"))
        }
        return AuthorCount(indexed, indexed = true)
    }

    private class MissingLastPage : IllegalStateException(tr("GitHub 没有提供该作者在这个仓库的提交总数"))

    internal fun weekStart(day: LocalDate): LocalDate = day.minusDays((day.dayOfWeek.value % 7).toLong())

    private fun decodeContributors(body: String): List<ContributionRecord> {
        val array = Api.json.parseToJsonElement(body) as? JsonArray
            ?: throw IllegalStateException(tr("贡献者列表数据格式无效"))
        return array.map { element ->
            val item = element as? JsonObject ?: throw IllegalStateException(tr("贡献者数据格式无效"))
            val user = Api.json.decodeFromJsonElement(User.serializer(), JsonObject(item.filterKeys { it != "contributions" }))
            ContributionRecord(user, item["contributions"]?.jsonPrimitive?.longOrNull.validCount())
        }
    }
}
