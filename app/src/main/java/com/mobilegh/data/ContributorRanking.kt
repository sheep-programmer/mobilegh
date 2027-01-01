package com.mobilegh.data

import com.mobilegh.i18n.tr
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.DecodeSequenceMode
import kotlinx.serialization.json.decodeToSequence
import okhttp3.HttpUrl
import java.io.InputStream
import java.util.concurrent.TimeUnit

@Serializable
private data class GraphAuthor(val login: String = "", val id: Long = 0, val avatar: String = "")

@Serializable
private data class GraphRecord(
    val author: GraphAuthor? = null, val total: Long? = null, val weeks: List<ContributionWeek> = emptyList(),
) {
    fun record() = ContributionRecord(
        author?.let { User(login = it.login, id = it.id, avatarUrl = it.avatar) }, total, weeks,
    )
}

/** 大仓库可能返回数十 MB 的历史。每次只解析一个作者，全期总数由服务端提供。 */
@OptIn(ExperimentalSerializationApi::class)
internal fun readContributorRanking(
    input: InputStream,
    web: Boolean = false,
    weekBudget: Int = 90_000,
    checkActive: () -> Unit = {},
): ContributionSnapshot {
    val rows = ArrayList<ContributionRecord>()
    val ids = HashSet<Long>()
    val logins = HashSet<String>()
    val records = if (web) Api.json.decodeToSequence<GraphRecord>(input, DecodeSequenceMode.ARRAY_WRAPPED).map { it.record() }
        else Api.json.decodeToSequence<ContributionRecord>(input, DecodeSequenceMode.ARRAY_WRAPPED)
    require(weekBudget > 0)
    var retained = 0
    var maxWeeks = Int.MAX_VALUE
    var trimmed = false
    for (record in records) {
        checkActive()
        val user = record.author
        if (user != null && user.id > 0 && !ids.add(user.id)) continue
        if (!user?.login.isNullOrBlank() && !logins.add(user.login.lowercase())) continue
        // 按所有作者的实际周数控制内存。超预算时统一收窄窗口，累计值始终保留。
        if (rows.size >= weekBudget) throw ApiException(413, tr("贡献者过多"))
        if (retained + minOf(record.weeks.size, maxWeeks) > weekBudget) {
            maxWeeks = (weekBudget / (rows.size + maxOf(1, rows.size / 8))).coerceAtLeast(1)
            retained = 0
            for (index in rows.indices) {
                val row = rows[index]
                if (row.weeks.size > maxWeeks) rows[index] = row.copy(weeks = row.weeks.takeLast(maxWeeks))
                retained += rows[index].weeks.size
            }
            trimmed = true
        }
        rows.add(if (record.weeks.size > maxWeeks) record.copy(weeks = record.weeks.takeLast(maxWeeks)) else record)
        retained += rows.last().weeks.size
    }
    if (rows.isEmpty()) throw ApiException(204, tr("GitHub 未返回贡献统计"))
    return ContributionSnapshot(
        records = rows.sortedByDescending { it.total },
        source = ContributionSource.Statistics,
        historyTrimmed = trimmed,
        fromWebGraph = web,
    )
}

internal fun ContributionSnapshot.asPartialRanking() = copy(
    partialRanking = true, rankedAuthors = records.count { !it.author?.login.isNullOrBlank() },
)

internal fun rankingSlot(owner: String, name: String) =
    BrowseCache.slot<ContributionSnapshot>(repoGroup(owner, name), "contributor-ranking-v3", 30 * 60_000L)

private val graphClient by lazy {
    Api.http.newBuilder().followRedirects(false).retryOnConnectionFailure(false)
        .callTimeout(8, TimeUnit.SECONDS).build()
}

/** GitHub Insights 的公开图表。只访问原站，不携带网站会话或 API 授权。 */
internal fun contributorGraphUrl(owner: String, name: String): String? {
    if (listOf(owner, name).any { it.isBlank() || it == "." || it == ".." || '/' in it || '\\' in it }) return null
    return HttpUrl.Builder().scheme("https").host("github.com").addPathSegment(owner).addPathSegment(name)
        .addPathSegments("graphs/contributors-data").build().toString()
}

internal fun canReadPublicGraph(owner: String, name: String) =
    Api.BASE == "https://api.github.com" && !Net.isPrivate(owner, name) &&
        !Net.visibilityPending(owner, name) && !Api.prefetchLimited()

private suspend fun publicContributorGraph(owner: String, name: String, force: Boolean): ContributionSnapshot? {
    if (!canReadPublicGraph(owner, name)) return null
    val url = contributorGraphUrl(owner, name) ?: return null
    val request = Api.buildApiRequest("GET", url, accept = "application/json", force = force, callToken = null)
    val context = currentCoroutineContext()
    return graphClient.routed().newCall(request).readResponse { response ->
        if (response.code == 429) throw ApiException(429, tr("请求过于频繁，请稍后重试"))
        if (response.code != 200 || response.body.contentType()?.subtype != "json") null
        else readContributorRanking(response.body.byteStream(), web = true) { context.ensureActive() }
    }
}

private fun ContributionSnapshot.hasWeeklyData() = records.any { row ->
    row.weeks.any { it.start > 0 && it.commits != null && it.commits >= 0 }
}

/** 一次只选一个来源，避免拼接不同时间点的统计。 */
internal suspend fun resolveContributorRanking(
    stats: suspend (attempt: Int) -> ContributionSnapshot?,
    graph: suspend () -> ContributionSnapshot?,
    wait: suspend (Long) -> Unit = { delay(it) },
): ContributionSnapshot {
    var failure: Exception? = null
    // 网页图表通常先到。仅在未命中或请求迟缓时启动 REST，成功后取消另一条请求。
    return firstAvailableRead(650, primary = {
        try {
            graph()?.takeIf { it.hasWeeklyData() }
        } catch (e: CancellationException) {
            throw e
        } catch (e: ApiException) {
            if (e.code in listOf(401, 403, 429)) throw e
            null
        } catch (_: java.io.IOException) {
            null
        } catch (_: SerializationException) {
            null
        }
    }, alternative = {
        repeat(3) { attempt ->
            if (attempt > 0) wait(1500L * attempt)
            try {
                val snapshot = stats(attempt)
                if (snapshot != null && snapshot.hasWeeklyData()) return@firstAvailableRead snapshot
                failure = ApiException(204, tr("GitHub 未返回贡献统计"))
            } catch (e: ApiException) {
                if (e.code == 202 && attempt < 2) return@repeat
                if (e.code in listOf(401, 403, 404, 429)) throw e
                failure = e
            } catch (e: java.io.IOException) {
                failure = e
            } catch (_: SerializationException) {
                failure = ApiException(204, tr("GitHub 未返回贡献统计"))
            }
            return@firstAvailableRead null
        }
        null
    }) ?: throw checkNotNull(failure)
}

internal suspend fun loadContributorRanking(
    owner: String, name: String, force: Boolean,
): ContributionSnapshot {
    val generation = Session.generation
    val base = Api.BASE
    val context = currentCoroutineContext()
    fun checkSession() {
        context.ensureActive()
        if (generation != Session.generation || base != Api.BASE) throw CancellationException("Session changed")
    }
    return resolveContributorRanking(
        stats = { attempt ->
            checkSession()
            Api.streamJson("/repos/$owner/$name/stats/contributors", force || attempt > 0) { input ->
                readContributorRanking(input) { context.ensureActive() }
            }
        },
        graph = {
            checkSession()
            publicContributorGraph(owner, name, force)
        },
    ).also { checkSession() }
}

/** 只记住明确的 too large 响应。鉴权、限流、断网不改变后续请求策略。 */
internal fun oversizedSlot(owner: String, name: String) =
    BrowseCache.slot<Boolean>(repoGroup(owner, name), "contributors-too-large", 6 * 60 * 60_000L)

internal suspend fun oversizedContributors(owner: String, name: String): Boolean {
    val slot = oversizedSlot(owner, name) ?: return false
    val saved = slot.peek() ?: slot.takeIf { it.mayHaveSnapshot() }?.read() ?: return false
    return slot.current() && saved.data && !slot.stale(saved)
}

internal suspend fun contributorRequest(owner: String, name: String, path: String, force: Boolean): Resp {
    val slot = oversizedSlot(owner, name)
    val version = slot?.version()
    val response = Api.call("GET", path, force = force)
    if (version != null) {
        if (response.contributorListTooLarge()) slot.save(true, version)
        else if (response.code == 200 && slot.peek()?.data == true) slot.save(false, version)
    }
    return response
}

/** 仅用于提示去另一栏查找。两种口径的作者集合不同，不影响周榜本身的有效性。 */
internal fun ContributionSnapshot.covers(first: ContributionSnapshot): Boolean {
    val minimum = first.totalAuthors ?: first.records.size + if (first.truncated) 1 else 0
    if (records.size < minimum) return false
    val ids = records.mapNotNullTo(HashSet()) { it.author?.id?.takeIf { id -> id > 0L } }
    val logins = records.mapNotNullTo(HashSet()) { it.author?.login?.lowercase()?.takeIf(String::isNotBlank) }
    return first.records.all { record ->
        val user = record.author
        user != null && if (user.id > 0) user.id in ids else user.login.isNotBlank() && user.login.lowercase() in logins
    }
}
