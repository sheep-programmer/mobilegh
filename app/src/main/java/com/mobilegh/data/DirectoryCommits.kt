package com.mobilegh.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import java.util.concurrent.atomic.AtomicBoolean

internal object DirectoryCommits {
    const val BATCH_SIZE = 20
    const val GUEST_BATCH_SIZE = 7
    private val restRequests = Semaphore(4)
    private val queries = Semaphore(2)
    private const val fields = "oid message authoredDate committedDate author { name user { login avatarUrl } }"

    internal fun unchanged(
        previous: List<Content>,
        rows: List<Content>,
        commits: Map<String, Commit>,
    ): Map<String, Commit> {
        val revisions = previous.associate { it.path to it.sha }
        return buildMap {
            rows.forEach { row ->
                if (row.sha.isNotBlank() && row.sha == revisions[row.path]) {
                    commits[row.path]?.let { put(row.path, it) }
                }
            }
        }
    }

    internal fun query(paths: List<String>): String = buildString {
        append("query DirectoryCommits(\$owner:String!,\$name:String!,\$ref:String!")
        paths.forEachIndexed { index, path -> if (path.isNotEmpty()) append(",\$p$index:String!") }
        append("){repository(owner:\$owner,name:\$name){object(expression:\$ref){... on Commit {")
        paths.forEachIndexed { index, path ->
            if (path.isEmpty()) append(" $fields ")
            else append(" f$index:history(first:1,path:\$p$index){nodes{$fields}}")
        }
        append("}}}}")
    }

    internal fun parse(paths: List<String>, head: JsonObject): Map<String, Commit> = buildMap {
        paths.forEachIndexed { index, path ->
            val node = if (path.isEmpty()) head else
                head.obj("f$index")?.arr("nodes")?.firstOrNull() as? JsonObject ?: return@forEachIndexed
            val sha = node.str("oid")?.takeIf(String::isNotBlank) ?: return@forEachIndexed
            val message = node.str("message") ?: return@forEachIndexed
            val actor = node.obj("author")
            val user = actor?.obj("user")
            put(path, Commit(
                sha = sha,
                commit = CommitInfo(
                    message = message,
                    author = GitActor(name = actor?.str("name"), date = node.str("authoredDate")),
                    committer = GitActor(date = node.str("committedDate")),
                ),
                author = user?.str("login")?.let { User(login = it, avatarUrl = user.str("avatarUrl").orEmpty()) },
            ))
        }
    }

    suspend fun load(
        owner: String,
        name: String,
        ref: String?,
        paths: List<String>,
        force: Boolean,
        opened: Deferred<Unit>,
        previous: Map<String, Commit>,
    ): Map<String, Commit> {
        val generation = Session.generation
        val base = Api.BASE
        fun checkSession() {
            if (generation != Session.generation || base != Api.BASE) throw CancellationException("Session changed")
        }
        val commits = if (Session.token == null) emptyMap() else try {
            queries.withPermit {
                checkSession()
                val variables = buildMap<String, String> {
                    put("owner", owner)
                    put("name", name)
                    put("ref", ref ?: "HEAD")
                    paths.forEachIndexed { index, path -> if (path.isNotEmpty()) put("p$index", path) }
                }
                withTimeoutOrNull(4_000) {
                    Api.graphql(query(paths), variables, force).obj("repository")?.obj("object")?.let { parse(paths, it) }
                }.orEmpty()
            }
        } catch (failure: CancellationException) {
            throw failure
        } catch (failure: ApiException) {
            if (failure.code == 401 || failure.code == 429) throw failure
            emptyMap()
        } catch (_: Exception) {
            emptyMap()
        }
        checkSession()
        if (commits.size == paths.size) return commits
        val missing = paths.filterNot(commits::containsKey)
        if (commits.isEmpty() || missing.size > 2) opened.await()
        val blocked = AtomicBoolean(false)
        val extra = coroutineScope {
            missing.map { path ->
                async {
                    restRequests.withPermit {
                        if (blocked.get()) return@withPermit null
                        checkSession()
                        try {
                            withTimeoutOrNull(3_000) {
                                GitHub.lastCommit(owner, name, ref, path, force)
                            }?.let { path to it }
                        } catch (failure: CancellationException) {
                            throw failure
                        } catch (failure: Exception) {
                            if (failure is ApiException && failure.code in setOf(401, 403, 429)) blocked.set(true)
                            null
                        }
                    }
                }
            }.awaitAll().filterNotNull()
        }
        checkSession()
        if (commits.isEmpty() && extra.isEmpty()) throw java.io.IOException("No directory commits available")
        return previous + commits + extra
    }
}
