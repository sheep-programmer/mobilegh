package com.mobilegh.data

import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable

/** A single page of public recommendations, stored in the app's disposable cache directory. */
internal class ExplorePageCache(private val file: File) {
    private companion object {
        const val FRESH_MS = 10 * 60_000L
        const val MAX_AGE_MS = 7 * 24 * 60 * 60_000L
        const val MAX_CACHE_BYTES = 512 * 1024L
        val writerScope by lazy { CoroutineScope(SupervisorJob() + Dispatchers.Main) }
        val writeLock = Mutex()
    }

    @Serializable
    private data class Stored(
        val query: String, val at: Long, val result: SearchResult<Repo>, val seed: Int? = null,
        // 旧缓存每页 30 条，继续翻页时需要沿用原来的页长。
        val perPage: Int = 30,
    )

    data class Page(val result: SearchResult<Repo>, val stale: Boolean, val seed: Int?, val query: String, val perPage: Int)

    fun read(query: String, now: Long = System.currentTimeMillis(), previousQuery: String? = null): Page? {
        val stored = file.readSnapshot<Stored>(MAX_CACHE_BYTES) ?: return null
        val age = now - stored.at
        if (stored.perPage !in 1..100 || age !in 0..MAX_AGE_MS) return null
        if (stored.query != query && stored.query != previousQuery) return null
        return Page(stored.result, stored.query != query || age > FRESH_MS, stored.seed, stored.query, stored.perPage)
    }

    fun writeAfterCommit(query: String, result: SearchResult<Repo>, seed: Int, perPage: Int, isCurrent: () -> Boolean) {
        val now = System.currentTimeMillis()
        // Post back to Main so the pager can finish publishing this page before the write starts.
        writerScope.launch {
            writeLock.withLock {
                withContext(Dispatchers.IO) { write(query, result, now, seed, perPage, isCurrent) }
            }
        }
    }

    fun write(
        query: String,
        result: SearchResult<Repo>,
        now: Long = System.currentTimeMillis(),
        seed: Int? = null,
        perPage: Int = GitHub.PER,
        isCurrent: () -> Boolean = { true },
    ) {
        if (result.incompleteResults || !isCurrent()) return
        val publicRepos = result.items.filterNot { it.isPrivate }.map { it.copy(permissions = null, parent = null) }
        if (publicRepos.isEmpty()) return
        file.writeSnapshot(Stored(query, now, result.copy(items = publicRepos), seed, perPage), MAX_CACHE_BYTES, isCurrent)
    }
}
