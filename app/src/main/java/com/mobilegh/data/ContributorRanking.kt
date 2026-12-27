package com.mobilegh.data

import com.mobilegh.i18n.tr
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.DecodeSequenceMode
import kotlinx.serialization.json.decodeToSequence
import java.io.InputStream

/** 大仓库可能返回数十 MB 的历史。每次只解析一个作者，全期总数由服务端提供。 */
@OptIn(ExperimentalSerializationApi::class)
internal fun readContributorRanking(
    input: InputStream,
    compact: Boolean,
    checkActive: () -> Unit = {},
): ContributionSnapshot {
    val rows = ArrayList<ContributionRecord>()
    val ids = HashSet<Long>()
    val logins = HashSet<String>()
    for (record in Api.json.decodeToSequence<ContributionRecord>(input, DecodeSequenceMode.ARRAY_WRAPPED)) {
        checkActive()
        val user = record.author
        if (user != null && user.id > 0 && !ids.add(user.id)) continue
        if (!user?.login.isNullOrBlank() && !logins.add(user.login.lowercase())) continue
        rows.add(if (compact) record.copy(weeks = record.weeks.takeLast(52)) else record)
    }
    if (rows.isEmpty()) throw ApiException(204, tr("GitHub 未返回贡献统计"))
    return ContributionSnapshot(
        records = rows.sortedByDescending { it.total },
        source = ContributionSource.Statistics,
        partialRanking = compact,
        rankedAuthors = if (compact) rows.count { !it.author?.login.isNullOrBlank() } else null,
    )
}

internal fun rankingSlot(owner: String, name: String, compact: Boolean) =
    BrowseCache.slot<ContributionSnapshot>(repoGroup(owner, name), "contributor-ranking-v1:$compact", 30 * 60_000L)

internal suspend fun loadContributorRanking(
    owner: String, name: String, compact: Boolean, force: Boolean,
): ContributionSnapshot {
    val generation = Session.generation
    val base = Api.BASE
    val context = currentCoroutineContext()
    repeat(3) { attempt ->
        if (attempt > 0) delay(1500L * attempt)
        if (generation != Session.generation || base != Api.BASE) throw kotlinx.coroutines.CancellationException("Session changed")
        try {
            return Api.streamJson("/repos/$owner/$name/stats/contributors", force || attempt > 0) { input ->
                readContributorRanking(input, compact) { context.ensureActive() }
            } ?: throw ApiException(204, tr("GitHub 未返回贡献统计"))
        } catch (e: ApiException) {
            if (e.code != 202 || attempt == 2) throw e
        }
    }
    error("Unreachable")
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

/** 周统计经常只返回部分贡献者，不能用它覆盖名单中缺失的人。 */
internal fun ContributionSnapshot.covers(first: ContributionSnapshot): Boolean {
    val minimum = first.totalAuthors ?: first.records.size + if (first.truncated) 1 else 0
    if (records.size < minimum) return false
    val ids = records.mapNotNullTo(HashSet()) { it.author?.id?.takeIf { id -> id > 0L } }
    val logins = records.mapNotNullTo(HashSet()) { it.author?.login?.lowercase()?.takeIf(String::isNotBlank) }
    return first.records.all { record ->
        val user = record.author
        user != null && (user.id in ids || (user.login.isNotBlank() && user.login.lowercase() in logins))
    }
}
