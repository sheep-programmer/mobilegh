package com.mobilegh.data

import com.mobilegh.nav.Links
import com.mobilegh.nav.Screen
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.util.Base64
import com.mobilegh.i18n.tr
import com.mobilegh.i18n.trf

@Serializable
data class CodeMatch(val fragment: String = "")
@Serializable
data class CodeSearchHit(val name: String = "", val path: String = "", val htmlUrl: String = "", val repository: Repo = Repo(), val textMatches: List<CodeMatch> = emptyList())
@Serializable
data class CodeSearchPage(val totalCount: Int = 0, val incompleteResults: Boolean = false, val items: List<CodeSearchHit> = emptyList())
@Serializable
data class RepositoryTreeEntry(val path: String, val type: String, val sha: String = "", val size: Long = 0, val mode: String = "")
@Serializable
data class RepositoryTree(val tree: List<RepositoryTreeEntry> = emptyList(), val truncated: Boolean = false)
@Serializable
data class RepositoryFileIndex(val commit: String, val entries: List<RepositoryTreeEntry>, val truncated: Boolean)
data class FileMatches(val entries: List<RepositoryTreeEntry>, val count: Int)
@Serializable
data class BlameRange(val start: Int, val end: Int, val commit: String, val message: String, val author: String, val avatar: String?, val date: String)
@Serializable
data class BlameSnapshot(val commit: String, val ranges: List<BlameRange>, val lines: List<String> = emptyList(), val sourceNote: String? = null) {
    fun rangeFor(line: Int): BlameRange? = ranges.firstOrNull { line in it.start..it.end }
}

object CodeReading {
    private val oid = Regex("[0-9a-fA-F]{40,64}")

    /** 零正则分词：按空白拆分关键词，避免在每次按键过滤数万条数据时重复构造 Regex。 */
    internal fun splitQueryTokens(query: String): List<String> {
        val len = query.length
        var i = 0
        var out: ArrayList<String>? = null
        while (i < len) {
            while (i < len && query[i].isWhitespace()) i++
            if (i >= len) break
            val start = i
            while (i < len && !query[i].isWhitespace()) i++
            if (out == null) out = ArrayList(4)
            out.add(query.substring(start, i))
        }
        return out ?: emptyList()
    }

    /** 零拷贝多关键词匹配：每个关键词只要命中任意一个非空字段（忽略大小写）即通过。 */
    internal fun matchesAllTokens(tokens: List<String>, vararg fields: String?): Boolean {
        if (tokens.isEmpty()) return true
        for (tIdx in tokens.indices) {
            val token = tokens[tIdx]
            var matched = false
            for (fIdx in fields.indices) {
                val f = fields[fIdx]
                if (!f.isNullOrEmpty() && f.indexOf(token, ignoreCase = true) >= 0) {
                    matched = true
                    break
                }
            }
            if (!matched) return false
        }
        return true
    }
    fun repoPath(owner: String, name: String): String {
        require(Links.fromInput("$owner/$name") is Screen.Repo) { tr("无效的仓库地址") }
        return "/repos/$owner/$name"
    }
    fun searchQuery(query: String, owner: String? = null, name: String? = null): String {
        require(query.trim().isNotEmpty()) { tr("请输入要搜索的代码") }
        return if (owner != null && name != null) {
            repoPath(owner, name)
            "${query.trim()} repo:$owner/$name"
        } else query.trim()
    }
    suspend fun search(query: String, page: Int, force: Boolean): CodeSearchPage {
        if (page > 34) return CodeSearchPage()
        val result = Api.get<CodeSearchPage>("/search/code?q=${Api.q(query)}&per_page=30&page=$page", force, "application/vnd.github.text-match+json")
        result.items.filter { it.repository.isPrivate }.forEach { Net.markPrivate(it.repository.fullName.ifBlank { "${it.repository.owner.login}/${it.repository.name}" }) }
        return result.copy(items = result.items.take((1000 - (page - 1) * 30).coerceAtMost(30)))
    }
    suspend fun files(owner: String, name: String, ref: String?, force: Boolean): RepositoryFileIndex {
        val root = repoPath(owner, name)
        val branch = ref ?: GitHub.repo(owner, name, force).defaultBranch
        val commit = Api.get<JsonObject>("$root/commits/${Api.q(branch)}", force)
        val sha = (commit["sha"] as? JsonPrimitive)?.contentOrNull ?: throw ApiException(400, tr("提交信息不完整"))
        val tree = ((commit["commit"] as? JsonObject)?.get("tree") as? JsonObject)?.get("sha")?.jsonPrimitive?.contentOrNull
        require(oid.matches(sha) && tree != null && oid.matches(tree)) { tr("提交未返回有效的文件树") }
        val result = Api.get<RepositoryTree>("$root/git/trees/$tree?recursive=1", force)
        return RepositoryFileIndex(sha, result.tree.filter { validPath(it.path) && it.type in setOf("blob", "tree") }.take(100_000), result.truncated || result.tree.size > 100_000)
    }
    fun validPath(path: String): Boolean = path.length in 1..4096 && path.none(Char::isISOControl) && path.split('/').none { it.isEmpty() || it == "." || it == ".." }
    fun filterFiles(entries: List<RepositoryTreeEntry>, query: String, limit: Int = 200): FileMatches {
        val q = query.trim()
        val tokens = splitQueryTokens(q)
        if (limit <= 0) return FileMatches(emptyList(), 0)
        // 无关键词：直接按路径字典序取前 limit 条（使用有界最大堆 O(N log K)，避免对 10 万条全量排序）
        if (tokens.isEmpty()) {
            val total = entries.size
            if (total <= limit) {
                return FileMatches(entries.sortedWith(compareBy { it.path.lowercase() }), total)
            }
            val top = java.util.PriorityQueue<RepositoryTreeEntry>(limit + 1) { a, b ->
                b.path.compareTo(a.path, ignoreCase = true)
            }
            for (i in entries.indices) {
                val e = entries[i]
                if (top.size < limit) {
                    top.offer(e)
                } else if (e.path.compareTo(top.peek()!!.path, ignoreCase = true) < 0) {
                    top.poll()
                    top.offer(e)
                }
            }
            val out = ArrayList<RepositoryTreeEntry>(top.size)
            while (top.isNotEmpty()) out.add(top.poll()!!)
            out.reverse()
            return FileMatches(out, total)
        }
        // 4 级分桶单趟扫描 + 零子串/零 lowercase 分配 + 边界桶有界 Top-K，避免对全部匹配全量排序
        val buckets = Array(4) { ArrayList<RepositoryTreeEntry>() }
        var totalMatches = 0
        val qLen = q.length
        for (idx in entries.indices) {
            val e = entries[idx]
            val path = e.path
            var allHit = true
            for (t in tokens.indices) {
                if (path.indexOf(tokens[t], ignoreCase = true) < 0) {
                    allHit = false
                    break
                }
            }
            if (!allHit) continue
            totalMatches++
            val slash = path.lastIndexOf('/')
            val nameStart = slash + 1
            val nameLen = path.length - nameStart
            val rank = when {
                nameLen == qLen && path.regionMatches(nameStart, q, 0, qLen, ignoreCase = true) -> 0
                nameLen >= qLen && path.regionMatches(nameStart, q, 0, qLen, ignoreCase = true) -> 1
                path.indexOf(q, startIndex = nameStart, ignoreCase = true) >= 0 -> 2
                else -> 3
            }
            buckets[rank].add(e)
        }
        if (totalMatches == 0) return FileMatches(emptyList(), 0)
        val result = ArrayList<RepositoryTreeEntry>(minOf(limit, totalMatches))
        val pathCmp = Comparator<RepositoryTreeEntry> { a, b -> a.path.compareTo(b.path, ignoreCase = true) }
        for (b in 0..3) {
            val bucket = buckets[b]
            if (bucket.isEmpty()) continue
            val need = limit - result.size
            if (need <= 0) break
            if (bucket.size <= need) {
                bucket.sortWith(pathCmp)
                result.addAll(bucket)
            } else {
                // 仅用 O(M log need) 的最大堆选出当前桶最小的前 need 条，跳过对剩余数万条的排序
                val heap = java.util.PriorityQueue<RepositoryTreeEntry>(need + 1) { a, c ->
                    c.path.compareTo(a.path, ignoreCase = true)
                }
                for (i in bucket.indices) {
                    val item = bucket[i]
                    if (heap.size < need) {
                        heap.offer(item)
                    } else if (item.path.compareTo(heap.peek()!!.path, ignoreCase = true) < 0) {
                        heap.poll()
                        heap.offer(item)
                    }
                }
                val part = ArrayList<RepositoryTreeEntry>(heap.size)
                while (heap.isNotEmpty()) part.add(heap.poll()!!)
                part.reverse()
                result.addAll(part)
                break
            }
        }
        return FileMatches(result, totalMatches)
    }
    internal const val BLAME_QUERY = "query MobileGHBlame(\$owner:String!,\$name:String!,\$ref:String!,\$path:String!){repository(owner:\$owner,name:\$name){object(expression:\$ref){... on Commit{oid blame(path:\$path){ranges{startingLine endingLine commit{oid messageHeadline committedDate author{name user{login avatarUrl}}}}}}}}}"
    fun parseBlame(data: JsonObject): BlameSnapshot {
        val commit = ((data["repository"] as? JsonObject)?.get("object") as? JsonObject) ?: throw ApiException(404, tr("无法查看每行代码的提交记录，请检查文件路径、分支和仓库权限"))
        val sha = (commit["oid"] as? JsonPrimitive)?.contentOrNull.orEmpty()
        require(oid.matches(sha)) { tr("无法确定这些代码对应的提交，请刷新后重试") }
        val raw = ((commit["blame"] as? JsonObject)?.get("ranges") as? JsonArray) ?: throw ApiException(400, tr("无法查看这个文件每一行的作者和提交记录"))
        val ranges = raw.map { element ->
            val r = element.jsonObject
            val start = r["startingLine"]?.jsonPrimitive?.intOrNull ?: 0
            val end = r["endingLine"]?.jsonPrimitive?.intOrNull ?: 0
            val c = r["commit"]?.jsonObject ?: throw ApiException(400, tr("找不到这段代码对应的提交，请刷新后重试"))
            val author = c["author"] as? JsonObject
            val user = author?.get("user") as? JsonObject
            val id = c["oid"]?.jsonPrimitive?.contentOrNull.orEmpty()
            require(start >= 1 && end >= start && oid.matches(id)) { tr("代码行号或对应的提交无效，请刷新后重试") }
            BlameRange(start, end, id, c["messageHeadline"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                user?.get("login")?.jsonPrimitive?.contentOrNull ?: (author?.get("name") as? JsonPrimitive)?.contentOrNull ?: tr("未知作者"),
                (user?.get("avatarUrl") as? JsonPrimitive)?.contentOrNull, c["committedDate"]?.jsonPrimitive?.contentOrNull.orEmpty())
        }.sortedBy { it.start }
        require(ranges.zipWithNext().all { (a, b) -> a.end < b.start }) { tr("提交记录中的行号有重叠，请刷新后重试") }
        return BlameSnapshot(sha, ranges)
    }
    suspend fun blame(owner: String, name: String, path: String, ref: String?): BlameSnapshot {
        require(validPath(path)) { tr("无效的文件路径") }
        GitHub.repo(owner, name)
        val data = Api.graphql(BLAME_QUERY, mapOf("owner" to owner, "name" to name, "ref" to (ref ?: "HEAD"), "path" to path))
        val result = parseBlame(data)
        return try {
            val content = Api.get<Content>("${repoPath(owner, name)}/contents/${Api.encodePath(path)}?ref=${Api.q(result.commit)}")
            if (content.size > 1_000_000 || content.encoding != "base64" || content.content == null) result.copy(sourceNote = tr("无法预览完整源码，仍可查看每段代码的作者和提交记录"))
            else {
                val bytes = Base64.getMimeDecoder().decode(content.content)
                val text = Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString()
                if ('\u0000' in text) result.copy(sourceNote = tr("二进制文件无法预览源码"))
                else {
                    val lines = text.lineSequence().take(5001).toList()
                    result.copy(lines = lines.take(5000), sourceNote = if (lines.size > 5000) tr("这里只显示前 5,000 行源码。打开文件可查看全部内容") else null)
                }
            }
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { result.copy(sourceNote = trf("仍可查看作者和提交记录，源码暂时无法预览。{0}", e.message?.take(100).orEmpty())) }
    }
}
