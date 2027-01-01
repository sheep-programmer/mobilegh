package com.mobilegh.ui.screens

import com.mobilegh.data.Api
import com.mobilegh.data.Repo
import com.mobilegh.data.Session
import com.mobilegh.data.arr
import com.mobilegh.data.objects
import com.mobilegh.data.str
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

internal const val EXPLORE_COVER_BATCH = 6

private const val QUERY = """
    query ExploreCovers(${'$'}ids: [ID!]!) {
      nodes(ids: ${'$'}ids) {
        ... on Repository {
          id nameWithOwner isPrivate usesCustomOpenGraphImage openGraphImageUrl
          readme: object(expression: "HEAD:README.md") { ... on Blob { isTruncated text } }
        }
      }
    }
"""

/** 只合并同一探索页上接连出现的冷请求。由页面协程调度，最后一个观察者离开时撤销请求。 */
internal class ExploreCoverBatches(private val scope: CoroutineScope, private val permits: Semaphore) {
    private class Batch {
        val readers = mutableMapOf<String, () -> Boolean>()
        val full = CompletableDeferred<Unit>()
        lateinit var result: Deferred<Map<String, JsonObject>>
    }

    private var collecting: Batch? = null
    private var retryAfter = 0L

    fun eligible(repo: Repo) = repo.visibility == "public" && !repo.isPrivate && !repo.nodeId.isNullOrBlank() &&
        Session.token != null && !Session.authExpired && !Api.prefetchLimited() &&
        android.os.SystemClock.elapsedRealtime() >= retryAfter

    suspend fun node(repo: Repo, allowed: () -> Boolean): JsonObject? {
        val id = repo.nodeId ?: return null
        val batch = collecting?.takeIf { id !in it.readers && it.readers.size < EXPLORE_COVER_BATCH } ?: Batch().also {
            collecting = it
            it.result = scope.async { fetch(it) }
        }
        batch.readers[id] = allowed
        if (batch.readers.size == EXPLORE_COVER_BATCH) batch.full.complete(Unit)
        try {
            return batch.result.await()[id]
        } finally {
            batch.readers.remove(id)
            if (batch.readers.isEmpty()) {
                if (collecting === batch) collecting = null
                batch.result.cancel()
            }
        }
    }

    private suspend fun fetch(batch: Batch): Map<String, JsonObject> {
        // 已经凑齐一批就立即发出，不再占用剩余的合并时间。
        withTimeoutOrNull(24) { batch.full.await() }
        if (collecting === batch) collecting = null
        return permits.withPermit {
            val ids = batch.readers.filterValues { it() }.keys
            if (ids.size < 2 || Api.prefetchLimited() || android.os.SystemClock.elapsedRealtime() < retryAfter) {
                return@withPermit emptyMap()
            }
            val variables = mapOf("ids" to JsonArray(ids.map(::JsonPrimitive)))
            val nodes = try {
                withTimeoutOrNull(6_500) { Api.graphql(QUERY, variables).arr("nodes")?.objects() }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
            // 当前网络不支持批量读取时，本页后续卡片直接走原来的 README 接口。
            if (nodes.isNullOrEmpty()) retryAfter = android.os.SystemClock.elapsedRealtime() + 60_000
            nodes.orEmpty().associateBy { it.str("id").orEmpty() }
        }
    }
}
