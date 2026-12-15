package com.mobilegh.data

import kotlinx.serialization.Serializable
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

@Serializable
internal data class RepositoryEvent(
    val id: Long, val activityType: String, val ref: String, val timestamp: String,
    val actor: User? = null, val before: String = "", val after: String = "",
) {
    val branch get() = ref.removePrefix("refs/heads/")
    val previous get() = before.takeIf { revision.matches(it) && it.any { char -> char != '0' } }
    val current get() = after.takeIf { revision.matches(it) && it.any { char -> char != '0' } }

    companion object {
        private val revision = Regex("[a-fA-F0-9]{40}")
    }
}

internal data class ActivityFilter(val branch: String = "", val actor: String = "", val period: Int = 0, val type: Int = 0) {
    fun path(owner: String, name: String, cursor: String?): String = buildString {
        append(CodeReading.repoPath(owner, name)).append("/activity?per_page=30&direction=desc")
        if (branch.isNotBlank()) append("&ref=").append(Api.q(branch.trim()))
        if (actor.isNotBlank()) append("&actor=").append(Api.q(actor.trim().removePrefix("@")))
        if (period != 0) append("&time_period=").append(periods[period])
        if (type != 0) append("&activity_type=").append(types[type])
        if (cursor != null) append("&after=").append(Api.q(cursor))
    }

    companion object {
        val periods = listOf("", "day", "week", "month", "quarter", "year")
        val types = listOf("", "push", "force_push", "branch_creation", "branch_deletion", "pr_merge", "merge_queue_merge")
    }
}

internal object RepositoryActivity {
    private val nextLink = Regex("""<([^>]+)>;\s*rel="next"\s*""")

    fun nextCursor(link: String?, previous: String?): String? = nextLink.find(link.orEmpty())?.groupValues?.get(1)
        ?.toHttpUrlOrNull()?.queryParameter("after")?.takeIf { it.isNotBlank() && it != previous }

    suspend fun page(path: String, cursor: String?, force: Boolean): Pair<List<RepositoryEvent>, String?> {
        val response = Api.ensureOk(Api.call("GET", path, force = force))
        val items = Api.decodeJson<List<RepositoryEvent>>(path, response.body)
        val next = if (items.isEmpty()) null else nextCursor(response.headers["Link"], cursor)
        return items to next
    }
}

@Serializable
internal data class CommunityProfile(
    val healthPercentage: Int? = null, val updatedAt: String? = null,
    val files: Map<String, CommunityFile?> = emptyMap(),
)

@Serializable
internal data class CommunityFile(val htmlUrl: String? = null, val name: String? = null)
