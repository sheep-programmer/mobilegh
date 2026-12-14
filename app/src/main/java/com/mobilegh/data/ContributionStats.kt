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
)

/** One page of GET /contributors; [hasNext] comes from the Link header (or a full page when absent). */
data class ContributorPage(
    val records: List<ContributionRecord>,
    val hasNext: Boolean,
    /** 这一步实际读取的上游页数（提交分页时一步可能读多页）；游标按它前进。 */
    val pagesRead: Int = 1,
    val commitRef: String? = null,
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
    if (commitPaged || preview?.status != ContributionStatus.Ready || preview.commitPaged) return this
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

internal fun Resp.contributorListTooLarge() = code == 403 && body.contains("too large", ignoreCase = true) &&
    headers["Retry-After"] == null && headers["X-RateLimit-Remaining"] != "0" && !body.contains("rate limit", true)

object ContributionStats {
    private val lastRelation = Regex(""";\s*rel\s*=\s*"?last"?(?=\s*[,;]|$)""", RegexOption.IGNORE_CASE)
    private val lastPage = Regex("""[?&]page=(\d+)(?:&[^>]*)?>\s*;\s*rel\s*=\s*"?last"?(?=\s*[,;]|$)""", RegexOption.IGNORE_CASE)

    private val Resp.links: String?
        get() = headers.values("Link").joinToString(",").trim().ifEmpty { null }

    internal suspend fun currentPreview(owner: String, name: String): ContributionSnapshot {
        val preview = preview(owner, name, force = true)
        if (Session.token == null) return preview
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

    /** 仓库首页展示累计提交最多的三位贡献者，不读周统计，也不多取。 */
    suspend fun preview(
        owner: String,
        name: String,
        force: Boolean = false,
        request: suspend (String, Boolean) -> Resp = { path, refresh -> Api.call("GET", path, force = refresh) },
    ): ContributionSnapshot {
        val response = request("/repos/$owner/$name/contributors?anon=1&per_page=3&page=1", force)
        if (response.code == 204) return ContributionSnapshot(source = ContributionSource.ContributorList, status = ContributionStatus.Empty)
        if (response.code == 202) return ContributionSnapshot(source = ContributionSource.ContributorList,
            status = ContributionStatus.Pending, message = tr("GitHub 正在生成贡献者列表，请稍后重试"))
        // 超大仓库拿不到贡献者列表（404/403 too large）：首页只给出入口，详细页会逐页读取最近的提交
        if (response.contributorListTooLarge()) {
            return ContributionSnapshot(source = ContributionSource.ContributorList, status = ContributionStatus.Unavailable,
                message = tr("仓库过大，GitHub 不提供贡献者列表；点「详细统计」可按最近的提交逐页查看。"))
        }
        Api.ensureOk(response)
        if (response.code != 200) throw ApiException(response.code, trf("贡献者列表尚未就绪 ({0})", response.code))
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
            if (records.isEmpty()) ContributionStatus.Empty else ContributionStatus.Ready)
    }

    /** 不超过这个人数的仓库读周统计（含增删行数与按时间筛选）；超过的只读分页的累计提交列表。 */
    private const val LARGE_REPOSITORY = 200L

    /**
     * 贡献者列表。
     * - 小仓库（不超过 [LARGE_REPOSITORY] 人）：读 /stats/contributors，有周数据、增删行数和时间筛选；统计仍在生成时退回累计提交列表。
     * - 大仓库：只读分页的累计提交数，点开某一位贡献者时才由 [personActivity] 单独统计其最近一年的周趋势。
     * - 超大仓库（/contributors 返回 403 too large）：GitHub 不提供任何完整名单，改为逐页读取默认分支最近的提交，
     *   按作者汇总最近提交的数量；一次只读一页，滚到底再由界面请求下一页。
     */
    suspend fun load(
        owner: String,
        name: String,
        force: Boolean = false,
        request: suspend (String, Boolean) -> Resp = { path, refresh -> Api.call("GET", path, force = refresh) },
        pause: suspend (Long) -> Unit = { delay(it) },
    ): ContributionSnapshot {
        val base = "/repos/$owner/$name"
        val probe = request("$base/contributors?anon=1&per_page=1&page=1", force)
        when {
            // 超大仓库没有贡献者列表：改读最近提交，第 1 页立即返回，其余页由界面懒加载
            probe.contributorListTooLarge() ->
                return loadCommitPaged(base, force, request)
            probe.code == 504 -> return ContributionSnapshot(
                source = ContributionSource.ContributorList, status = ContributionStatus.Unavailable,
                message = tr("GitHub 处理贡献者列表超时，请稍后重试"),
            )
            probe.code == 202 -> return ContributionSnapshot(
                source = ContributionSource.ContributorList, status = ContributionStatus.Pending,
                message = tr("GitHub 正在生成贡献者列表，请稍后重试"),
            )
            probe.code == 204 -> return ContributionSnapshot(source = ContributionSource.ContributorList, status = ContributionStatus.Empty)
        }
        Api.ensureOk(probe)
        if (probe.code != 200) throw ApiException(probe.code, trf("贡献者列表尚未就绪 ({0})", probe.code))
        val count = countFromFirstPage(probe)
        if (count == 0L) return ContributionSnapshot(source = ContributionSource.ContributorList, status = ContributionStatus.Empty)
        var status = ContributionStatus.Ready
        var message: String? = null
        if (count != null && count <= LARGE_REPOSITORY) {
            val weekly = loadWeeklyStatistics(base, force, request, pause)
            if (weekly.status == ContributionStatus.Ready && weekly.records.size >= count &&
                weekly.records.mapIndexedTo(HashSet()) { index, record -> record.author.contributorKey(index) }.size >= count
            ) return weekly
            if (weekly.status == ContributionStatus.Pending || weekly.status == ContributionStatus.Unavailable) {
                status = weekly.status
                message = weekly.message
            } else {
                message = tr("GitHub 返回的周统计不完整，已改用贡献者列表。")
            }
        }
        val response = request("$base/contributors?anon=1&per_page=$CONTRIBUTOR_PAGE_SIZE&page=1", force)
        if (response.contributorListTooLarge()) return loadCommitPaged(base, force, request)
        val first = contributorPage(response)
        val paging = if (first.hasNext) tr("贡献者很多，已按累计提交排名分页加载；向下滚动可加载更多，搜索时会继续检索其余贡献者。") else null
        return ContributionSnapshot(
            first.records, ContributionSource.ContributorList,
            if (first.records.isEmpty() && status == ContributionStatus.Ready) ContributionStatus.Empty else status,
            listOfNotNull(message, paging).joinToString("\n").ifBlank { null },
            truncated = first.hasNext, nextPage = if (first.hasNext) 2 else null,
        )
    }

    /** 周统计（含增删行数）。GitHub 仍在计算时最多等待约 7 秒；结果的状态决定调用方是否退回累计列表。 */
    private suspend fun loadWeeklyStatistics(
        base: String,
        force: Boolean,
        request: suspend (String, Boolean) -> Resp,
        pause: suspend (Long) -> Unit,
    ): ContributionSnapshot {
        for (attempt in 0 until 4) {
            val response = request("$base/stats/contributors", force || attempt > 0)
            when (response.code) {
                200 -> {
                    val records = withContext(Dispatchers.Default) {
                        Api.json.decodeFromString(ListSerializer(ContributionRecord.serializer()), response.body)
                    }
                    return ContributionSnapshot(records, ContributionSource.Statistics,
                        if (records.isEmpty()) ContributionStatus.Empty else ContributionStatus.Ready)
                }
                204 -> return ContributionSnapshot(source = ContributionSource.Statistics, status = ContributionStatus.Empty)
                202 -> if (attempt < 3) {
                    val retryAfter = response.headers["Retry-After"]?.toLongOrNull()?.coerceIn(1L, 8L)
                    pause((retryAfter ?: (1L shl attempt)) * 1000L)
                }
                else -> {
                    // 认证与限流失败不再尝试其他接口
                    if (response.code in listOf(401, 403, 429)) Api.ensureOk(response)
                    return ContributionSnapshot(source = ContributionSource.Statistics, status = ContributionStatus.Unavailable,
                        message = trf("周统计暂不可用 ({0})", response.code))
                }
            }
        }
        return ContributionSnapshot(source = ContributionSource.Statistics, status = ContributionStatus.Pending,
            message = tr("GitHub 仍在生成周统计，请稍后刷新"))
    }

    /** 这些错误不再降级：鉴权失效或限流时换数据源也一样失败。 */
    private val NO_FALLBACK_CODES = setOf(401, 403, 429, -1)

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
     * 超大仓库（/contributors 返回 403 too large）：GitHub 不提供任何完整名单，统计接口又常常 504 或要读 28 MB。
     * 这里从默认分支最近的提交读起，凑够 [AUTHORS_PER_STEP]（30）位作者就停（最多读 [MAX_COMMIT_PAGES_PER_STEP] 页）；
     * 之后每一批也只在界面滚到底时才请求，所以第一次打开不会卡住，也不会一次拿完整个历史。
     */
    private suspend fun loadCommitPaged(
        base: String,
        force: Boolean,
        request: suspend (String, Boolean) -> Resp,
    ): ContributionSnapshot {
        val first = try {
            fetchCommitAuthorPage(base, 1, force, request)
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
                message = tr("最近提交里没有关联 GitHub 账号的作者。"),
                truncated = first.hasNext, nextPage = next, commitPaged = true, commitRef = first.commitRef)
        }
        return ContributionSnapshot(
            first.records, ContributionSource.ContributorList, ContributionStatus.Ready,
            tr("仓库过大，GitHub 不提供完整名单，按最近的提交列出。"),
            truncated = first.hasNext, nextPage = next, commitPaged = true, commitRef = first.commitRef,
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
    ): ContributorPage {
        val counts = LinkedHashMap<String, Pair<User, Long>>()
        val seen = HashSet<String>()
        var reference = commitRef
        var newAuthors = 0
        var read = 0
        var hasNext = true
        // 一批凑够 AUTHORS_PER_STEP 位新作者就停；提交集中在少数人时多读几页，但有上限
        while (hasNext && read < MAX_COMMIT_PAGES_PER_STEP) {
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
            if (response.code != 200) throw ApiException(response.code, trf("提交记录尚未就绪 ({0})", response.code))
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
            if (newAuthors >= AUTHORS_PER_STEP || response.headers["X-RateLimit-Remaining"] == "0") break
        }
        // 保持提交出现的先后顺序（最近活跃的在前），不按次数重排，列表只会往后追加
        return ContributorPage(
            counts.values.map { (user, count) -> ContributionRecord(author = user, total = count) },
            hasNext = hasNext, pagesRead = read.coerceAtLeast(1), commitRef = reference,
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
        if (response.code != 200) throw ApiException(response.code, trf("贡献者列表尚未就绪 ({0})", response.code))
        val records = withContext(Dispatchers.Default) { decodeContributors(response.body) }
        return ContributorPage(records, hasNext = hasNextContributorPage(response.links, records.size))
    }

    internal fun contributorCount(response: Resp): Int {
        if (response.code == 204) return 0
        Api.ensureOk(response)
        if (response.code != 200) throw ApiException(response.code, trf("贡献者列表尚未就绪 ({0})", response.code))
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
        if (response.code != 200) throw ApiException(response.code, trf("提交记录尚未就绪 ({0})", response.code))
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

    /** 搜索框找不到已加载的人时使用：只用 per_page=1 的 Link 头算出该作者在默认分支上的提交总数。 */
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
        if (response.code != 200) throw ApiException(response.code, trf("提交记录尚未就绪 ({0})", response.code))
        return countFromFirstPage(response)
            ?: throw IllegalStateException(tr("GitHub 没有提供该作者在这个仓库的提交总数"))
    }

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
