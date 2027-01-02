package com.mobilegh.data

import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.put
import com.mobilegh.i18n.tr
import com.mobilegh.i18n.trc
import com.mobilegh.i18n.trf

internal enum class ForkSort(val restQuery: String?) {
    Newest("newest"), Oldest("oldest"), Stars("stargazers"), Watchers("watchers"), Name(null),
}

internal sealed interface StargazerPage {
    data class Visible(val users: List<User>) : StargazerPage
    data class Restricted(val count: Int) : StargazerPage
}

internal data class WatcherPage(val users: List<User>, val nextCursor: String?)

@kotlinx.serialization.Serializable
internal data class ReadmeBody(val html: String, val etag: String? = null)

/**
 * 邀请变更的进程内状态：接受 / 拒绝在应用级作用域执行，返回上一页不会取消请求；
 * 同时共享待处理/已处理的邀请键，通知首页、通知页和邀请页立即同步。
 */
object InvitationChanges {
    val scope by lazy { CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate) }

    private val _version = MutableStateFlow(0)
    val version: StateFlow<Int> get() = _version

    private val _hidden = MutableStateFlow<Set<String>>(emptySet())
    val hidden: StateFlow<Set<String>> get() = _hidden

    fun key(generation: Int, prefix: String, id: String): String = "$generation:$prefix$id"

    fun markHidden(generation: Int, prefix: String, id: String) {
        val k = key(generation, prefix, id)
        _hidden.update { it + k }
    }

    fun unmarkHidden(generation: Int, prefix: String, id: String) {
        val k = key(generation, prefix, id)
        _hidden.update { it - k }
    }

    fun isHidden(hiddenSet: Set<String>, generation: Int, prefix: String, id: String): Boolean =
        key(generation, prefix, id) in hiddenSet

    fun prune(generation: Int, prefix: String, liveIds: Set<String>) {
        val fullPrefix = "$generation:$prefix"
        val liveKeys = liveIds.mapTo(HashSet()) { "$fullPrefix$it" }
        _hidden.update { cur ->
            cur.filterTo(LinkedHashSet()) { !it.startsWith(fullPrefix) || it in liveKeys }
        }
    }

    fun bump() {
        BrowseCache.invalidate("invitations")
        _version.value += 1
    }
}

/** GitHub REST / GraphQL 接口封装 */
object GitHub {
    const val PER = 30

    /** Star 页单独用 100 条一页：Star 数量可以上万，每页越小翻页越多 */
    const val STARRED_PER = 100

    private fun r(o: String, n: String) = "/repos/$o/$n"

    // ---------------- 用户 ----------------
    suspend fun viewer(force: Boolean = false) = Api.get<User>("/user", force)
    private suspend fun keyRequest(category: KeyCategory, level: String, method: String, path: String, body: JsonObject? = null): Resp {
        try {
            return Api.ensureOk(Api.call(method, path, body, force = true))
        } catch (failure: ApiException) {
            if (failure.kind != ApiException.Kind.Unavailable) throw failure
            throw ApiException(failure.code, category.missingScope(level), ApiException.Kind.Failure)
        }
    }

    internal suspend fun developerKeys(category: KeyCategory): DeveloperKeyList {
        val keys = mutableListOf<DeveloperKey>()
        var scopes: Set<String>? = null
        var page = 1
        do {
            val path = "${category.path}?per_page=100&page=$page"
            val response = keyRequest(category, "read", "GET", path)
            if (page == 1) scopes = DeviceAuth.parseScopes(response.headers["X-OAuth-Scopes"])
            val part = Api.decodeJson<List<DeveloperKey>>(path, response.body)
            keys.addAll(part)
            page++
        } while (part.size == 100 && page <= 100)
        val admin = scopes == null || "admin:${category.scope}" in scopes
        return DeveloperKeyList(keys.distinctBy { it.id }, admin || "write:${category.scope}" in scopes.orEmpty(), admin)
    }

    internal suspend fun addDeveloperKey(category: KeyCategory, title: String, key: String) {
        keyRequest(category, "write", "POST", category.path, category.body(title, key))
        Api.invalidate(category.path)
    }

    internal suspend fun removeDeveloperKey(category: KeyCategory, id: Long) {
        keyRequest(category, "admin", "DELETE", "${category.path}/$id")
        Api.invalidate(category.path)
    }

    suspend fun user(login: String, force: Boolean = false) = Api.get<User>("/users/${Api.encodeSegment(login)}", force)
    suspend fun followers(login: String, page: Int, force: Boolean) = Api.get<List<User>>("/users/${Api.encodeSegment(login)}/followers?per_page=$PER&page=$page", force)
    suspend fun following(login: String, page: Int, force: Boolean) = Api.get<List<User>>("/users/${Api.encodeSegment(login)}/following?per_page=$PER&page=$page", force)
    suspend fun isFollowing(login: String) = Api.exists("/user/following/${Api.encodeSegment(login)}")
    suspend fun follow(login: String, on: Boolean) {
        Api.exec(if (on) "PUT" else "DELETE", "/user/following/${Api.encodeSegment(login)}")
        RepoWrite.socialChanged(login)
    }

    // ---------------- 仓库列表 ----------------
    /** affiliation: owner / collaborator / organization_member 的任意组合——官方 App 只显示 owner */
    suspend fun myRepos(
        affiliation: String,
        sort: String,
        visibility: String,
        page: Int,
        force: Boolean,
        direction: String? = null,
    ) =
        Api.get<List<Repo>>(
            buildString {
                append("/user/repos?affiliation=$affiliation")
                // GitHub 对 affiliation 与 visibility 的组合在不同 API 版本行为不一致；
                // 组织成员仓库由下面的组织接口负责，避免筛选后出现空列表。
                if (affiliation == "owner") append("&visibility=$visibility")
                append("&sort=$sort")
                append("&direction=${direction ?: if (sort == "full_name") "asc" else "desc"}")
                append("&per_page=$PER&page=$page")
            },
            force,
        ).track()

    suspend fun userRepos(login: String, sort: String, page: Int, force: Boolean) =
        Api.get<List<Repo>>("/users/$login/repos?type=owner&sort=$sort&per_page=$PER&page=$page", force).track()

    suspend fun orgRepos(org: String, sort: String, page: Int, force: Boolean) =
        Api.get<List<Repo>>("/orgs/$org/repos?type=all&sort=$sort&per_page=$PER&page=$page", force).track()

    private suspend fun organizationRepoPages(path: String, force: Boolean, generation: Int): List<Repo> =
        collectPages(100, 20) { page ->
            if (generation != Session.generation) throw CancellationException("Account changed")
            Api.get<List<Repo>>("$path&per_page=100&page=$page", force).track()
        }

    // 不同组织可独立读取。按输入顺序合并，同名组织只访问一次。
    private suspend fun <T> readOrganizations(
        orgs: List<String>, parallelism: Int, read: suspend (String) -> T,
    ): List<T> = coroutineScope {
        val generation = Session.generation
        val permits = Semaphore(parallelism)
        orgs.distinctBy { it.lowercase() }.map { org ->
            async {
                permits.withPermit {
                    if (Session.generation != generation) throw CancellationException("Account changed")
                    read(org)
                }
            }
        }.awaitAll().also {
            if (Session.generation != generation) throw CancellationException("Account changed")
        }
    }

    /** 成员仓库和各组织的补充列表共用三个并发名额。同一仓库优先采用组织接口返回的详情。 */
    suspend fun organizationRepos(orgs: List<String>, sort: String, force: Boolean): List<Repo> = coroutineScope {
        if (orgs.isEmpty()) return@coroutineScope emptyList()
        val wanted = orgs.map { it.lowercase() }.toSet()
        val generation = Session.generation
        val members = async {
            orgMemberRepos(force, generation).filter { it.owner.login.lowercase() in wanted }
        }
        val additional = readOrganizations(orgs, parallelism = 2) { org ->
            try {
                organizationRepoPages("/orgs/${Api.encodePath(org)}/repos?type=all&sort=$sort", force, generation)
            } catch (e: ApiException) {
                AppLog.warn("network", trf("组织仓库读取失败：{0} ({1})", org, e.code))
                if (wanted.size == 1 && members.await().isEmpty()) throw e
                emptyList()
            }
        }
        val result = LinkedHashMap<Long, Repo>()
        members.await().forEach { result[it.id] = it }
        if (Session.generation != generation) throw CancellationException("Account changed")
        additional.forEach { list -> list.forEach { result[it.id] = it } }
        result.values.sortedWith(
            if (sort == "full_name") compareBy(String.CASE_INSENSITIVE_ORDER) { it.fullName }
            else compareByDescending<Repo> { it.pushedAt ?: it.updatedAt ?: it.createdAt ?: "" },
        )
    }

    /**
     * 已 Star 的仓库。[sort] 只能是 created（Star 时间）、updated（更新时间）或 stars（仓库 star 数）；
     * [direction] 为 asc / desc。REST 对不认识的 sort 会静默回退成默认顺序，不要传别的值。
     *
     * 每页用 100（[STARRED_PER]）：Star 可以达到上万条，30 条一页会有几百页，
     * 100 条一页既少翻页也少占额度。
     */
    suspend fun starred(login: String?, page: Int, force: Boolean, sort: String = "created", direction: String = "desc") =
        Api.get<List<Repo>>(starredUrl(login, page, sort, direction), force).track()

    /** [starred] 的 URL 拼装：单独抽出来便于测试（REST 会静默忽略不认识的 sort，必须确定传对了） */
    internal fun starredUrl(login: String?, page: Int, sort: String, direction: String) =
        (if (login == null) "/user/starred" else "/users/$login/starred") +
            "?sort=$sort&direction=$direction&per_page=$STARRED_PER&page=$page"

    internal suspend fun forks(o: String, n: String, sort: ForkSort, page: Int, force: Boolean) =
        Api.get<List<Repo>>("${r(o, n)}/forks?sort=${requireNotNull(sort.restQuery)}&per_page=$PER&page=$page", force).track()

    internal data class NamedForkPage(val repos: List<Repo>, val nextCursor: String?)

    internal suspend fun forksByName(owner: String, name: String, cursor: String?, force: Boolean): NamedForkPage {
        val data = Api.graphql(
            """
            query(${'$'}owner: String!, ${'$'}name: String!, ${'$'}cursor: String) {
              repository(owner: ${'$'}owner, name: ${'$'}name) {
                forks(first: $PER, after: ${'$'}cursor, orderBy: {field: NAME, direction: ASC}) {
                  nodes {
                    id: databaseId name fullName: nameWithOwner owner { login avatarUrl }
                    private: isPrivate htmlUrl: url description fork: isFork languageInfo: primaryLanguage { name }
                    stargazersCount: stargazerCount forksCount: forkCount createdAt pushedAt updatedAt
                  }
                  pageInfo { hasNextPage endCursor }
                }
              }
            }
            """.trimIndent(),
            mapOf("owner" to owner, "name" to name, "cursor" to cursor),
            force,
        )
        val connection = data.obj("repository").obj("forks") ?: throw ApiException(404, tr("仓库不存在或无权访问"))
        val pageInfo = connection.obj("pageInfo")
        val repos = connection.arr("nodes")?.objects().orEmpty().map { node ->
            Api.plain.decodeFromJsonElement<Repo>(node).copy(language = node.obj("languageInfo").str("name"))
        }
        return NamedForkPage(repos, pageInfo?.str("endCursor")?.takeIf {
            pageInfo["hasNextPage"]?.jsonPrimitive?.booleanOrNull == true
        })
    }

    // ---------------- 组织 ----------------
    suspend fun myOrgs(force: Boolean): List<Org> = orgAccess(force).orgs

    @kotlinx.serialization.Serializable
    data class OrgAccess(
        val orgs: List<Org>,
        val restricted: List<String> = emptyList(),
        val warnings: List<String> = emptyList(),
        val scopes: String? = null,
    )

    suspend fun orgAccess(force: Boolean): OrgAccess = OrganizationAccess.read(force).let {
        OrgAccess(it.orgs, warnings = it.warnings, scopes = it.scopes)
    }

    suspend fun orgMemberRepos(force: Boolean = false, generation: Int = Session.generation): List<Repo> =
        organizationRepoPages("/user/repos?affiliation=organization_member&sort=pushed", force, generation)
            .associateBy { it.id }.values.toList()

    suspend fun userOrgs(login: String, force: Boolean) = Api.get<List<Org>>("/users/$login/orgs?per_page=100", force)
    suspend fun org(login: String, force: Boolean = false) = Api.get<Org>("/orgs/$login", force)
    suspend fun orgMembership(org: String): OrgMembership? = try {
        Api.get<OrgMembership>("/user/memberships/orgs/${Api.encodePath(org)}", true)
    } catch (e: ApiException) {
        if (e.code == 403 || e.code == 404) null else throw e
    }
    suspend fun updateOrg(login: String, body: JsonObject): Org =
        Api.send<Org>("PATCH", "/orgs/${Api.encodePath(login)}", body).also { RepoWrite.orgChanged(login) }
    suspend fun orgMembers(org: String, page: Int, force: Boolean) = Api.get<List<User>>("/orgs/$org/members?per_page=$PER&page=$page", force)

    // ---------------- 邀请 ----------------
    suspend fun repoInvitations(force: Boolean) = Api.get<List<Invitation>>("/user/repository_invitations?per_page=100", force)
    suspend fun acceptInvitation(id: Long) {
        Api.exec("PATCH", "/user/repository_invitations/$id")
        Api.invalidate("/user/repository_invitations")
        RepoWrite.reposChanged()
        InvitationChanges.bump()
    }
    suspend fun declineInvitation(id: Long) {
        Api.exec("DELETE", "/user/repository_invitations/$id")
        Api.invalidate("/user/repository_invitations")
        InvitationChanges.bump()
    }
    suspend fun orgInvitations(force: Boolean) = Api.get<List<OrgMembership>>("/user/memberships/orgs?state=pending&per_page=100", force)
    suspend fun acceptOrg(org: String) {
        Api.exec("PATCH", "/user/memberships/orgs/${Api.encodeSegment(org)}", buildJsonObject { put("state", "active") })
        Api.invalidate("/user/memberships/orgs")
        RepoWrite.reposChanged()
        InvitationChanges.bump()
    }

    // ---------------- 仓库 ----------------
    suspend fun repo(o: String, n: String, force: Boolean = false, headers: Map<String, String> = emptyMap()) =
        Api.get<Repo>(r(o, n), force, headers = headers).also {
            val restricted = it.isPrivate || it.visibility == "internal"
            Net.confirmImageVisibility(o, n, restricted, it.defaultBranch)
            if (restricted) Net.markPrivate(it.fullName)
        }
    suspend fun repoLicense(o: String, n: String) = Api.get<LicenseFile>("${r(o, n)}/license", false)

    private fun List<Repo>.track() = onEach { Net.trackRepoVisibility(it) }

    suspend fun readme(o: String, n: String, ref: String?, force: Boolean = false): String? =
        readmeBody(o, n, ref, force, null)?.html

    internal suspend fun readmeBody(owner: String, name: String, ref: String?, force: Boolean, cached: ReadmeBody?): ReadmeBody? {
        val path = "${r(owner, name)}/readme" + (ref?.let { "?ref=${Api.q(it)}" } ?: "")
        val validator = cached?.etag?.takeUnless { it.isBlank() || MediaProxy.hasExpiredToken(cached.html) }
        val headers = if (validator == null) emptyMap() else mapOf("If-None-Match" to validator)
        val response = Api.call("GET", path, accept = Api.HTML, force = force, headers = headers)
        if (response.code == 404) return null
        if (response.code == 304 && validator != null) return cached
        return ReadmeBody(Api.ensureOk(response).body, response.headers["ETag"])
    }

    suspend fun contents(o: String, n: String, path: String, ref: String?, force: Boolean): List<Content> {
        val url = "${r(o, n)}/contents/${Api.encodePath(path)}" + (ref?.let { "?ref=${Api.q(it)}" } ?: "")
        val body = Api.text(url, force = force)
        return if (body.firstOrNull { !it.isWhitespace() } == '[') Api.decodeJson<List<Content>>(url, body)
        else listOf(Api.decodeJson<Content>(url, body))
    }

    /**
     * 源码原文。公开仓库优先走加速节点（该节点的分支内容有几秒到几分钟的缓存），
     * 刚提交过文件时用 [force] 跳过它直接读 API，保证看到的就是最新内容。
     */
    suspend fun fileRaw(o: String, n: String, path: String, ref: String?, force: Boolean = false): String {
        val encoded = Api.encodePath(path)
        val url = "${r(o, n)}/contents/$encoded" + (ref?.let { "?ref=${Api.q(it)}" } ?: "")
        if (force) return Api.text(url, Api.RAW, true)
        val mirror = Net.freshRawUrl(o, n, ref ?: "HEAD", encoded) ?: return Api.text(url, Api.RAW)
        val allowHtml = path.endsWith(".html") || path.endsWith(".htm")
        return readSource({ Net.readPublicRawMirror(mirror, allowHtml) }, { Api.text(url, Api.RAW) })
    }

    /**
     * Reads a repository file without decoding it as text. The contents endpoint
     * accepts the same raw media type for public and private repositories, and
     * [Api.streamJson] keeps the response body streaming until the byte limit is
     * reached. This is used by PDF, archive and media previews so a malformed or
     * unexpectedly large file cannot exhaust the app process.
     */
    suspend fun fileRawBytes(
        o: String,
        n: String,
        path: String,
        ref: String?,
        maxBytes: Int = 32 * 1024 * 1024,
        allowPrefix: Boolean = false,
        force: Boolean = false,
    ): ByteArray {
        require(maxBytes > 0) { "maxBytes must be positive" }
        val url = "${r(o, n)}/contents/${Api.encodePath(path)}" + (ref?.let { "?ref=${Api.q(it)}" } ?: "")
        return Api.streamJson(url, force, headers = mapOf("Accept" to Api.RAW)) { input ->
            var prefix: ByteArray? = null
            ImageContent.readLimited(input, maxBytes, onOverflow = { bytes, _ ->
                if (allowPrefix) prefix = bytes
            }) ?: prefix ?: throw ApiException(-413,
                trf("文件超过 {0} MiB，无法在应用内预览", (maxBytes / (1024 * 1024)).coerceAtLeast(1)))
        } ?: throw ApiException(204, tr("文件没有内容"))
    }

    /** Reads only the small prefix needed to identify a Git LFS pointer. */
    suspend fun fileRawPrefix(o: String, n: String, path: String, ref: String?, force: Boolean = false, bytes: Int = 1024): String {
        val url = "${r(o, n)}/contents/${Api.encodePath(path)}" + (ref?.let { "?ref=${Api.q(it)}" } ?: "")
        return Api.ensureOk(Api.call("GET", url, accept = Api.RAW, force = force, headers = mapOf("Range" to "bytes=0-${bytes.coerceAtLeast(1) - 1}"))).body
    }

    internal suspend fun readSource(mirror: suspend () -> String?, official: suspend () -> String): String {
        val account = Session.generation
        val base = Api.BASE
        var failure: Exception? = null
        return firstAvailableRead(450, mirror) {
            if (account != Session.generation || base != Api.BASE) throw kotlinx.coroutines.CancellationException("Session changed")
            try {
                official()
            } catch (error: Exception) {
                if (error !is java.io.IOException && !(error is ApiException && (error.code == -1 || error.code >= 500))) throw error
                failure = error
                null
            }
        } ?: throw checkNotNull(failure)
    }

    suspend fun fileHtml(o: String, n: String, path: String, ref: String?, force: Boolean = false) =
        Api.text("${r(o, n)}/contents/${Api.encodePath(path)}" + (ref?.let { "?ref=${Api.q(it)}" } ?: ""), Api.HTML, force)

    // ---------------- 文件写入 ----------------
    /** 单个文件的元数据 + Base64 内容（编辑前读取，拿到当前 blob sha） */
    suspend fun fileContent(o: String, n: String, path: String, ref: String?, force: Boolean = true) =
        Api.get<Content>("${r(o, n)}/contents/${Api.encodePath(path)}" + (ref?.let { "?ref=${Api.q(it)}" } ?: ""), force)

    /** 新建或更新文件：sha 为空表示新建；GitHub 会在该分支上生成一个提交 */
    suspend fun putFile(o: String, n: String, path: String, text: String, message: String, sha: String?, branch: String) =
        Api.send<FileCommit>("PUT", "${r(o, n)}/contents/${Api.encodePath(path)}", buildJsonObject {
            put("message", message)
            put("content", RepoWrite.encode(text))
            if (sha != null) put("sha", sha)
            put("branch", branch)
        })

    suspend fun deleteFile(o: String, n: String, path: String, sha: String, message: String, branch: String) =
        Api.send<FileCommit>("DELETE", "${r(o, n)}/contents/${Api.encodePath(path)}", buildJsonObject {
            put("message", message)
            put("sha", sha)
            put("branch", branch)
        })

    // ---------------- Git 数据接口（配合 GitPack：对象走 git pack 传，树与提交走这里） ----------------
    @kotlinx.serialization.Serializable
    private class UploadTree(val sha: String, val tree: List<RepositoryTreeEntry>, val truncated: Boolean)

    @kotlinx.serialization.Serializable
    private class CreatedCommit(val sha: String, val tree: ShaRef, val parents: List<ShaRef>)

    /** 某个提交对应的文件树 sha */
    suspend fun commitTreeSha(o: String, n: String, sha: String): String =
        Api.get<Commit>("${r(o, n)}/commits/$sha", force = true).takeIf { it.sha == sha }
            ?.commit?.tree?.sha?.takeIf { it.length == 40 }
            ?: throw ApiException(500, tr("无法加载这次提交的文件树，请稍后再试"))

    /**
     * 递归读取一棵树，得到「仓库里已经有哪些文件」。
     * 树太大时 GitHub 会返回 truncated，上传前后的核对都必须拒绝不完整结果。
     */
    suspend fun treeIndex(o: String, n: String, tree: String): TreeIndex {
        fun incomplete(): Nothing = throw ApiException(409, tr("未能加载完整的仓库目录。为保留文件权限，上传已停止，请稍后再试"))
        val t = try {
            Api.get<UploadTree>("${r(o, n)}/git/trees/$tree?recursive=1", force = true)
        } catch (_: kotlinx.serialization.SerializationException) {
            incomplete()
        }
        if (t.sha != tree) incomplete()
        val blobs = HashMap<String, RepoBlob>()
        for (entry in t.tree) {
            if (entry.type == "tree") continue
            when (entry.type) {
                "blob" -> if (entry.mode != "100644" && entry.mode != "100755" && entry.mode != "120000") incomplete()
                "commit" -> if (entry.mode != "160000") incomplete()
                else -> incomplete()
            }
            if (entry.path.isEmpty() || entry.sha.length != 40 ||
                blobs.put(entry.path, RepoBlob(entry.sha, entry.mode)) != null) incomplete()
        }
        return TreeIndex(blobs, t.truncated)
    }

    /** 读取单层目录树（不递归），用于安全地删除整棵子树而不受全仓文件数限制 */
    internal suspend fun gitTreeEntries(o: String, n: String, treeSha: String): Pair<List<RepositoryTreeEntry>, Boolean> {
        val t = Api.get<UploadTree>("${r(o, n)}/git/trees/$treeSha", force = true)
        if (t.sha != treeSha) throw ApiException(409, tr("未能加载完整的目录结构，请稍后再试"))
        return t.tree to t.truncated
    }

    /** 在 [base] 之上叠加 [entries]，返回新树 sha；[base] 为 null 时仅用 [entries] 重建该层目录树 */
    suspend fun createTree(o: String, n: String, base: String?, entries: List<JsonObject>): String {
        val body = buildJsonObject {
            if (base != null) put("base_tree", base)
            put("tree", JsonArray(entries))
        }
        return Api.send<ShaRef>("POST", "${r(o, n)}/git/trees", body).sha.takeIf { it.length == 40 }
            ?: throw ApiException(500, trf("无法确认新{0}是否已创建。请先查看提交列表，再决定是否重试", tr("文件树")))
    }

    /**
     * 删除整个文件夹并在 [branch] 上生成一次原子提交。
     * 逐层读取从根目录到目标文件夹的路径，移除目标子树后自底向上重建父树；空父目录会按 Git 规则一并移除。
     */
    suspend fun deleteDirectory(o: String, n: String, dirPath: String, message: String, branch: String): String {
        val segments = dirPath.trim('/').split('/').filter { it.isNotEmpty() }
        if (segments.isEmpty()) throw ApiException(400, tr("不能删除仓库根目录"))
        val headSha = branchRef(o, n, branch).target.sha.takeIf { it.length == 40 }
            ?: throw ApiException(500, tr("无法读取当前分支的最新提交，请稍后再试"))
        val rootTreeSha = commitTreeSha(o, n, headSha)

        val levels = ArrayList<List<RepositoryTreeEntry>>(segments.size)
        var currentTreeSha = rootTreeSha
        var targetTreeSha = ""
        for ((index, seg) in segments.withIndex()) {
            val (entries, truncated) = gitTreeEntries(o, n, currentTreeSha)
            if (truncated) throw ApiException(409, tr("目录条目过多，无法安全删除整个文件夹"))
            val hit = entries.firstOrNull { it.path == seg && it.type == "tree" && it.sha.length == 40 }
                ?: throw ApiException(404, tr("文件夹不存在或已被他人修改，请刷新后重试"))
            levels.add(entries)
            if (index == segments.lastIndex) targetTreeSha = hit.sha
            else currentTreeSha = hit.sha
        }

        fun RepositoryTreeEntry.toTreeJson(): JsonObject {
            if (path.isEmpty() || mode.isEmpty() || type.isEmpty() || sha.length != 40) {
                throw ApiException(409, tr("目录结构异常，已停止删除，请稍后再试"))
            }
            return buildJsonObject {
                put("path", path)
                put("mode", mode)
                put("type", type)
                put("sha", sha)
            }
        }

        var nextChildSha: String? = null
        for (i in segments.lastIndex downTo 0) {
            val childName = segments[i]
            val rebuilt = levels[i].mapNotNull { entry ->
                when {
                    entry.path != childName -> entry
                    nextChildSha != null -> entry.copy(sha = nextChildSha)
                    else -> null
                }
            }
            nextChildSha = when {
                rebuilt.isNotEmpty() -> createTree(o, n, null, rebuilt.map { it.toTreeJson() })
                i > 0 -> null
                else -> {
                    val sub = treeIndex(o, n, targetTreeSha)
                    if (sub.truncated || sub.blobs.isEmpty()) {
                        throw ApiException(409, tr("无法安全清空整个仓库，请先保留至少一个文件或逐个删除"))
                    }
                    val prefix = segments.joinToString("/")
                    val removals = sub.blobs.entries.map { (relPath, blob) ->
                        buildJsonObject {
                            put("path", "$prefix/$relPath")
                            put("mode", blob.mode)
                            put("type", if (blob.mode == "160000") "commit" else "blob")
                            put("sha", JsonNull)
                        }
                    }
                    createTree(o, n, rootTreeSha, removals)
                }
            }
        }

        val newRootTreeSha = nextChildSha ?: throw ApiException(500, tr("无法生成新的文件树，请稍后再试"))
        val commitSha = createCommit(o, n, message, newRootTreeSha, listOf(headSha))
        updateBranch(o, n, branch, commitSha)
        return commitSha
    }

    /** 用现成的树生成一个提交（作者与提交者由 GitHub 按 Token 归属，和网页提交一致） */
    suspend fun createCommit(o: String, n: String, message: String, tree: String, parents: List<String>): String {
        val body = buildJsonObject {
            put("message", message)
            put("tree", tree)
            put("parents", JsonArray(parents.map { JsonPrimitive(it) }))
        }
        val created = Api.send<CreatedCommit>("POST", "${r(o, n)}/git/commits", body)
        if (created.sha.length != 40 || created.tree.sha != tree || created.parents.map { it.sha } != parents)
            throw ApiException(409, tr("提交与核对过的文件树或基准版本不符，已停止更新分支"))
        return created.sha
    }

    /** 把分支快进到 [sha]，等价于 `git push`；受保护分支或非快进会被 GitHub 拒绝 */
    suspend fun updateBranch(o: String, n: String, branch: String, sha: String) =
        Api.send<GitRef>("PATCH", "${r(o, n)}/git/refs/${Api.encodePath("heads/$branch")}", buildJsonObject { put("sha", sha) })

    suspend fun branchRef(o: String, n: String, branch: String) =
        Api.get<GitRef>("${r(o, n)}/git/ref/${Api.encodePath("heads/$branch")}", force = true)

    // ---------------- 分支 ----------------
    /** 分支、标签或提交 SHA 对应的提交 SHA */
    suspend fun resolveSha(o: String, n: String, ref: String) =
        Api.text("${r(o, n)}/commits/${Api.encodePath(ref)}", "application/vnd.github.sha", force = true).trim()

    suspend fun branch(o: String, n: String, branch: String, force: Boolean = true) = Api.get<Branch>("${r(o, n)}/branches/${Api.encodePath(branch)}", force)

    suspend fun createBranch(o: String, n: String, branch: String, sha: String) =
        Api.send<GitRef>("POST", "${r(o, n)}/git/refs", buildJsonObject {
            put("ref", "refs/heads/$branch")
            put("sha", sha)
        })


    suspend fun createPull(o: String, n: String, title: String, body: String, head: String, base: String, draft: Boolean = false) =
        Api.send<Pull>("POST", "${r(o, n)}/pulls", buildJsonObject {
            put("title", title)
            put("body", body)
            put("head", head)
            put("base", base)
            if (draft) put("draft", true)
        }).also { RepoWrite.changed(o, n, RepoWrite.ISSUES) }

    suspend fun branches(o: String, n: String, page: Int, force: Boolean, headers: Map<String, String> = emptyMap()) =
        Api.get<List<Branch>>("${r(o, n)}/branches?per_page=100&page=$page", force, headers = headers)
    suspend fun createTag(owner: String, name: String, tag: String, sha: String) {
        Api.exec("POST", "${r(owner, name)}/git/refs", tagRefBody(tag, sha))
        RepoWrite.changed(owner, name)
    }

    suspend fun deleteTag(owner: String, name: String, tag: String) {
        Api.exec("DELETE", "${r(owner, name)}/git/refs/${tagRefPath(tag)}")
        RepoWrite.changed(owner, name)
    }

    suspend fun tags(o: String, n: String, page: Int, force: Boolean, headers: Map<String, String> = emptyMap()) =
        Api.get<List<Tag>>("${r(o, n)}/tags?per_page=100&page=$page", force, headers = headers)
    suspend fun languages(o: String, n: String, force: Boolean = false) = Api.get<Map<String, Long>>("${r(o, n)}/languages", force)
    internal suspend fun stargazers(owner: String, name: String, page: Int, force: Boolean): StargazerPage {
        val users = try {
            Api.get<List<User>>("${r(owner, name)}/stargazers?per_page=$PER&page=$page", force)
        } catch (error: ApiException) {
            if (error.code != 404 || page != 1) throw error
            return StargazerPage.Restricted(repo(owner, name, force = true).stargazersCount)
        }
        if (page == 1 && users.isEmpty()) {
            val count = repo(owner, name, force = true).stargazersCount
            if (count > 0) return StargazerPage.Restricted(count)
        }
        return StargazerPage.Visible(users)
    }

    internal suspend fun watchers(owner: String, name: String, after: String?, force: Boolean): WatcherPage {
        val root = Api.graphqlRoot(
            """
            query MobileGHRepoWatchers(${'$'}owner: String!, ${'$'}name: String!, ${'$'}first: Int!, ${'$'}after: String) {
              repository(owner: ${'$'}owner, name: ${'$'}name) {
                watchers(first: ${'$'}first, after: ${'$'}after) {
                  nodes { login name avatarUrl }
                  pageInfo { hasNextPage endCursor }
                }
              }
            }
            """.trimIndent(),
            mapOf("owner" to owner, "name" to name, "first" to PER, "after" to after),
            force = force,
        )
        root.arr("errors")?.firstOrNull()?.let { error ->
            val message = error.str("message")
            throw ApiException(400, DeviceAuth.insufficientScopes(message) ?: message ?: tr("GraphQL 错误"))
        }
        val connection = root.obj("data")?.obj("repository")?.obj("watchers")
        val nodes = connection.arr("nodes") ?: throw ApiException(500, tr("仓库关注者列表不完整，请刷新后再试"))
        val pageInfo = connection.obj("pageInfo")
        val cursor = when (pageInfo.str("hasNextPage")) {
            "false" -> null
            "true" -> pageInfo.str("endCursor")?.takeIf { it.isNotBlank() && it != after }
                ?: throw ApiException(500, tr("无法继续加载仓库关注者，请刷新后再试"))
            else -> throw ApiException(500, tr("无法继续加载仓库关注者，请刷新后再试"))
        }
        val users = nodes.filterNot { it is JsonNull }.map { node ->
            val login = node.str("login")?.takeIf(String::isNotBlank)
                ?: throw ApiException(500, tr("仓库关注者列表不完整，请刷新后再试"))
            User(login = login, name = node.str("name"), avatarUrl = node.str("avatarUrl").orEmpty())
        }
        return WatcherPage(users, cursor)
    }

    suspend fun isStarred(o: String, n: String) = Api.exists("/user/starred/$o/$n")
    suspend fun star(o: String, n: String, on: Boolean) {
        Api.exec(if (on) "PUT" else "DELETE", "/user/starred/$o/$n")
        StarListCache.onStarChanged()
        RepoWrite.starsChanged(o, n)
    }

    /**
     * Fork 仓库。
     *
     * `POST /repos/{o}/{n}/forks` 只接受 organization / name / default_branch_only 三个参数，
     * 没有 description；GitHub 网页端是在 fork 完成后用 PATCH 补写描述的，所以描述拆到
     * [setDescription] 单独调用——描述写失败时已经建好的 fork 不会丢。
     */
    suspend fun fork(
        o: String,
        n: String,
        organization: String? = null,
        newName: String? = null,
        defaultBranchOnly: Boolean = true,
    ): Repo = Api.send<Repo>("POST", "${r(o, n)}/forks", forkBody(organization, newName, defaultBranchOnly))
        .also { RepoWrite.reposChanged() }

    /**
     * fork 请求体。单独抽成纯函数便于测试：GitHub 会静默忽略不认识的字段，
     * 只靠返回结果看不出参数是否发对了。
     */
    internal fun forkBody(organization: String?, newName: String?, defaultBranchOnly: Boolean) = buildJsonObject {
        organization?.takeIf { it.isNotBlank() }?.let { put("organization", JsonPrimitive(it)) }
        newName?.takeIf { it.isNotBlank() }?.let { put("name", JsonPrimitive(it)) }
        // 显式传值：省略时行为依赖服务端默认，写明避免以后默认值变化
        put("default_branch_only", JsonPrimitive(defaultBranchOnly))
    }

    /** fork 之后补写描述（fork 接口本身不接受 description） */
    suspend fun setDescription(o: String, n: String, description: String) =
        Api.send<Repo>("PATCH", r(o, n), buildJsonObject { put("description", JsonPrimitive(description)) }).also {
            RepoWrite.changed(o, n)
            RepoWrite.reposChanged()
        }

    // ---------------- 提交 ----------------
    suspend fun commits(o: String, n: String, sha: String?, path: String?, page: Int, force: Boolean,
        author: String? = null, since: String? = null, until: String? = null) =
        Api.get<List<Commit>>("${r(o, n)}/commits?per_page=$PER&page=$page" +
            (sha?.let { "&sha=${Api.q(it)}" } ?: "") + (path?.let { "&path=${Api.q(it)}" } ?: "") +
            (author?.let { "&author=${Api.q(it)}" } ?: "") + (since?.let { "&since=${Api.q(it)}" } ?: "") +
            (until?.let { "&until=${Api.q(it)}" } ?: ""), force)
    suspend fun lastCommit(o: String, n: String, ref: String?, path: String, force: Boolean) =
        Api.get<List<Commit>>("${r(o, n)}/commits?per_page=1&page=1" +
            (ref?.let { "&sha=${Api.q(it)}" } ?: "") +
            (if (path.isEmpty()) "" else "&path=${Api.q(path)}"), force).firstOrNull()

    /** 大提交只在 Link 标明还有下一页时继续读，后续请求锁定首个响应的提交。 */
    suspend fun commit(o: String, n: String, sha: String, force: Boolean = false): Commit {
        val generation = Session.generation
        suspend fun read(ref: String, page: Int): Pair<Commit, Boolean> {
            if (generation != Session.generation) throw CancellationException()
            val path = "${r(o, n)}/commits/${Api.encodePath(ref)}" + if (page == 1) "" else "?page=$page"
            val resp = Api.ensureOk(Api.call("GET", path, force = force))
            val detail = Api.decodeJson<Commit>(path, resp.body)
            if (generation != Session.generation) throw CancellationException()
            return detail to resp.headers.values("Link").any { it.contains("rel=\"next\"") }
        }
        val (first, more) = read(sha, 1)
        if (!more) return first
        val files = first.files.orEmpty().toMutableList()
        val names = files.mapTo(HashSet()) { it.filename }
        var page = 2
        while (files.size < 3000) {
            val (next, hasMore) = read(first.sha, page++)
            val extra = next.files.orEmpty()
            if (next.sha != first.sha || extra.isEmpty() || extra.any { !names.add(it.filename) })
                throw ApiException(409, tr("未能完整加载提交的文件列表，请刷新重试"))
            files.addAll(extra)
            if (!hasMore) break
        }
        return first.copy(files = files)
    }
    suspend fun commitPulls(o: String, n: String, sha: String, force: Boolean = false) = Api.get<List<Issue>>("${r(o, n)}/commits/$sha/pulls", force)
    suspend fun commitBranches(o: String, n: String, sha: String, force: Boolean = false) = Api.get<List<Branch>>("${r(o, n)}/commits/$sha/branches-where-head", force)
    suspend fun commitPatch(o: String, n: String, sha: String): String = Api.ensureOk(Api.call("GET", "${r(o, n)}/commits/$sha", accept = "application/vnd.github.patch", force = true)).body

    // ---------------- Issue / PR ----------------
    /**
     * sort: created / updated / comments。列表接口会混入 PR；这里不做过滤，
     * 以免一页过滤后不足 PER 条被分页器误判为最后一页，由界面按 pullRequest 过滤。
     */
    suspend fun issues(o: String, n: String, state: String, page: Int, force: Boolean, sort: String = "created", direction: String = "desc") =
        Api.get<List<Issue>>("${r(o, n)}/issues?state=$state&sort=$sort&direction=$direction&per_page=$PER&page=$page", force)

    suspend fun revertPullRequest(pullRequestId: String): String {
        val result = Api.graphql("""mutation RevertPullRequest(${'$'}input: RevertPullRequestInput!) { revertPullRequest(input: ${'$'}input) { revertPullRequest { id url number } } }""", mapOf("input" to buildJsonObject { put("pullRequestId", pullRequestId) }))
        return (result["revertPullRequest"] as? JsonObject)?.get("revertPullRequest")?.let { it as? JsonObject }?.get("url")?.jsonPrimitive?.contentOrNull
            ?: throw ApiException(502, tr("没能获取回滚 PR 的链接，请先查看 PR 列表"))
    }
    suspend fun deleteBranchRef(o: String, n: String, branch: String) =
        Api.exec("DELETE", "${r(o, n)}/git/refs/heads/${Api.encodePath(branch)}").also { RepoWrite.changed(o, n, RepoWrite.CODE) }
    suspend fun restoreBranchRef(o: String, n: String, branch: String, sha: String) =
        Api.send<JsonObject>("POST", "${r(o, n)}/git/refs", buildJsonObject { put("ref", "refs/heads/$branch"); put("sha", sha) })
            .also { RepoWrite.changed(o, n, RepoWrite.CODE) }

    /**
     * 开放中的 PR 数量。GitHub 的 open_issues_count 把 PR 也算在内，真正的 Issue 数要减掉它。
     * per_page=1 时 Link 头里 rel="last" 的页码就是总数；没有 Link 头时只可能是 0 或 1 条。
     */
    suspend fun openPullCount(o: String, n: String, force: Boolean = false): Int =
        countList("${r(o, n)}/pulls?state=open&per_page=1&page=1", force)

    /** 发布数（已发布的 Release）。 */
    suspend fun releaseCount(o: String, n: String, force: Boolean = false): Int =
        countList("${r(o, n)}/releases?per_page=1&page=1", force)

    /** 仅在名单可枚举时返回精确人数，含匿名贡献者。 */
    internal suspend fun contributorHeader(o: String, n: String, force: Boolean = false): ContributionSnapshot? {
        if (oversizedContributors(o, n)) return null
        val response = contributorRequest(o, n, "${r(o, n)}/contributors?anon=1&per_page=1&page=1", force)
        return if (response.contributorListTooLarge()) null else ContributionStats.contributorHeader(response)
    }

    /** 讨论功能是否开启及开放中的讨论数。未开启讨论或未授权时返回 false 与 0。 */
    suspend fun discussionInfo(o: String, n: String, force: Boolean = false): Pair<Boolean, Int> {
        val data = Api.graphql(
            "query(\$o: String!, \$n: String!) { repository(owner: \$o, name: \$n) { hasDiscussionsEnabled discussions(states: [OPEN], first: 1) { totalCount } } }",
            mapOf("o" to o, "n" to n), force,
        )
        val repo = data["repository"] as? JsonObject
        val enabled = repo?.get("hasDiscussionsEnabled")?.jsonPrimitive?.booleanOrNull ?: false
        val count = (repo?.get("discussions") as? JsonObject)?.get("totalCount")?.jsonPrimitive?.intOrNull ?: 0
        return enabled to count
    }

    /** 列表接口发一次 per_page=1 的请求，取总数（见 [listTotal]）。 */
    private suspend fun countList(path: String, force: Boolean): Int {
        val resp = Api.call("GET", path, force = force)
        Api.ensureOk(resp)
        return listTotal(resp.headers["Link"], resp.body)
    }

    /** sort: created / updated / popularity / long-running */
    /** 每页读完后在后台补充这一页 PR 的审查与 CI 状态（一页一个 GraphQL 请求，失败不影响列表） */
    suspend fun pulls(o: String, n: String, state: String, page: Int, force: Boolean, sort: String = "updated", direction: String = "desc") =
        Api.get<List<Pull>>("${r(o, n)}/pulls?state=$state&sort=$sort&direction=$direction&per_page=$PER&page=$page", force)
            .also { PullRequestStatuses.loadPage(o, n, it) }
    suspend fun issue(o: String, n: String, num: Int, force: Boolean) = Api.get<Issue>("${r(o, n)}/issues/$num", force, Api.FULL)
    const val COMMENT_PAGE_SIZE = 100

    /** 按时间先后读取一页评论。 */
    suspend fun issueCommentsPage(o: String, n: String, num: Int, page: Int, force: Boolean): List<Comment> =
        Api.get<List<Comment>>("${r(o, n)}/issues/$num/comments?per_page=$COMMENT_PAGE_SIZE&page=$page", force, Api.FULL)

    /** Timeline events are an optional enhancement. Callers can load pages independently of the issue body. */
    suspend fun issueTimeline(o: String, n: String, num: Int, page: Int = 1, force: Boolean = false): List<IssueTimelineEvent> =
        Api.get<List<IssueTimelineEvent>>("${r(o, n)}/issues/$num/timeline?per_page=100&page=$page", force)

    suspend fun pull(o: String, n: String, num: Int, force: Boolean) = Api.get<Pull>("${r(o, n)}/pulls/$num", force, Api.FULL)

    /**
     * 相关议题（网页版 Issue 侧栏的 Relationships → Relates to）。该接口要求比 2022-11-28 更新的
     * REST 版本，所以只给这三个请求单独指定版本头，其他接口维持原版本。返回的是标准 Issue 列表，
     * 可能包含其他仓库的内容（[Issue.repositoryUrl] 指向来源仓库）。
     */
    private val RELATED_API = mapOf("X-GitHub-Api-Version" to "2026-03-10")

    suspend fun relatedIssues(o: String, n: String, num: Int, force: Boolean) =
        Api.get<List<Issue>>("${r(o, n)}/issues/$num/relates_to?per_page=100", force, headers = RELATED_API)

    /** [issueId] 是议题的内部 id（[Issue.id]），不是 number */
    suspend fun addRelatedIssue(o: String, n: String, num: Int, issueId: Long) =
        Api.exec("POST", "${r(o, n)}/issues/$num/relates_to", buildJsonObject { put("issue_id", issueId) }, RELATED_API)
            .also { RepoWrite.changed(o, n, RepoWrite.ISSUES) }

    suspend fun removeRelatedIssue(o: String, n: String, num: Int, issueId: Long) =
        Api.exec("DELETE", "${r(o, n)}/issues/$num/relates_to/$issueId", headers = RELATED_API)
            .also { RepoWrite.changed(o, n, RepoWrite.ISSUES) }
    suspend fun pullFiles(o: String, n: String, num: Int, page: Int, force: Boolean = false) = Api.get<List<CommitFile>>("${r(o, n)}/pulls/$num/files?per_page=50&page=$page", force)
    suspend fun pullCommits(o: String, n: String, num: Int, force: Boolean = false) =
        collectPages(100, 3) { page ->
            Api.get<List<Commit>>("${r(o, n)}/pulls/$num/commits?per_page=100&page=$page", force)
        }.distinctBy { it.sha }

    suspend fun pullReviews(o: String, n: String, num: Int, force: Boolean, page: Int = 1) =
        Api.get<List<Review>>("${r(o, n)}/pulls/$num/reviews?per_page=100&page=$page", force, Api.FULL)

    private const val PULL_REVIEWERS_FIRST_Q = """
        query(${'$'}o: String!, ${'$'}n: String!, ${'$'}num: Int!) {
          repository(owner: ${'$'}o, name: ${'$'}n) {
            pullRequest(number: ${'$'}num) {
              author { login }
              latestReviews(first: 50) {
                totalCount
                pageInfo { hasNextPage endCursor }
                nodes {
                  author { login avatarUrl }
                  state
                }
              }
              reviewRequests(first: 100) {
                totalCount
                nodes {
                  requestedReviewer {
                    ... on User { login avatarUrl }
                  }
                }
              }
            }
          }
        }"""

    private const val PULL_REVIEWERS_NEXT_Q = """
        query(${'$'}o: String!, ${'$'}n: String!, ${'$'}num: Int!, ${'$'}after: String!) {
          repository(owner: ${'$'}o, name: ${'$'}n) {
            pullRequest(number: ${'$'}num) {
              author { login }
              latestReviews(first: 50, after: ${'$'}after) {
                totalCount
                pageInfo { hasNextPage endCursor }
                nodes {
                  author { login avatarUrl }
                  state
                }
              }
            }
          }
        }"""

    suspend fun pullReviewersPage(
        o: String,
        n: String,
        num: Int,
        after: String? = null,
        force: Boolean = false,
    ): PullReviewerPage {
        val data = if (after == null) {
            Api.graphql(PULL_REVIEWERS_FIRST_Q, mapOf("o" to o, "n" to n, "num" to num), force)
        } else {
            Api.graphql(PULL_REVIEWERS_NEXT_Q, mapOf("o" to o, "n" to n, "num" to num, "after" to after), force)
        }
        val pr = data.obj("repository").obj("pullRequest")
            ?: return PullReviewerPage(emptyList(), 0, false, null)
        return parsePullReviewerPage(pr, includeRequests = after == null)
    }

    suspend fun addComment(o: String, n: String, num: Int, body: String) =
        Api.send<Comment>("POST", "${r(o, n)}/issues/$num/comments", buildJsonObject { put("body", body) }, headers = mapOf("Accept" to Api.FULL))
            .also { RepoWrite.changed(o, n, RepoWrite.ISSUES) }
    suspend fun setIssueState(o: String, n: String, num: Int, open: Boolean, reason: String? = null) =
        Api.send<Issue>("PATCH", "${r(o, n)}/issues/$num", buildJsonObject {
            put("state", if (open) "open" else "closed")
            reason?.let { put("state_reason", it) }
        }).also {
            IssueLocalChanges.recordState(o, n, num, open, reason)
            RepoWrite.changed(o, n, RepoWrite.ISSUES)
        }
    suspend fun setPullState(o: String, n: String, num: Int, open: Boolean) =
        Api.send<Pull>("PATCH", "${r(o, n)}/pulls/$num", buildJsonObject { put("state", if (open) "open" else "closed") })
            .also {
                IssueLocalChanges.recordState(o, n, num, open)
                RepoWrite.changed(o, n, RepoWrite.ISSUES)
            }
    /** title/message 为空时由 GitHub 生成默认提交信息；sha 用于防止合并时头部已被更新 */
    suspend fun merge(o: String, n: String, num: Int, method: String, title: String? = null, message: String? = null, sha: String? = null) {
        Api.exec("PUT", "${r(o, n)}/pulls/$num/merge", buildJsonObject {
            put("merge_method", method)
            title?.takeIf { it.isNotBlank() }?.let { put("commit_title", it) }
            message?.takeIf { it.isNotBlank() }?.let { put("commit_message", it) }
            sha?.takeIf { it.isNotBlank() }?.let { put("sha", it) }
        })
        IssueLocalChanges.recordState(o, n, num, open = false, merged = true)
        RepoWrite.changed(o, n, RepoWrite.ISSUES)
        RepoWrite.changed(o, n, RepoWrite.CODE)
    }
    suspend fun deleteBranch(o: String, n: String, branch: String) {
        Api.exec("DELETE", "${r(o, n)}/git/refs/heads/${Api.encodePath(branch)}")
        RepoWrite.changed(o, n, RepoWrite.CODE)
    }
    /** 将目标分支最新提交合并到当前 PR 分支；expectedHeadSha 防止并发改写 */
    suspend fun updatePullBranch(o: String, n: String, num: Int, expectedHeadSha: String? = null) =
        Api.exec("PUT", "${r(o, n)}/pulls/$num/update-branch", buildJsonObject {
            expectedHeadSha?.takeIf { it.isNotBlank() }?.let { put("expected_head_sha", it) }
        }).also { RepoWrite.changed(o, n, RepoWrite.ISSUES) }
    /**
     * 提交审查：当前用户有待提交审查时提交它（其中的行内评论随之发布）；没有则直接提交一条新审查。
     */
    suspend fun submitReview(o: String, n: String, num: Int, event: String, body: String) {
        val payload = ReviewApi.submitBody(event, body)
        val pending = findPendingReview(o, n, num, currentLogin())
        if (pending != null) Api.exec("POST", "${r(o, n)}/pulls/$num/reviews/${pending.id}/events", payload)
        else Api.exec("POST", "${r(o, n)}/pulls/$num/reviews", payload)
        RepoWrite.changed(o, n, RepoWrite.ISSUES)
    }

    // ---------------- 待提交审查（PENDING） ----------------
    private const val MAX_REVIEW_PAGES = 10

    private suspend fun currentLogin(): String = Session.login ?: viewer(true).login

    /** 当前用户在此 PR 上的 PENDING 审查。GitHub 每人每 PR 只允许一个，所以按登录名找到即可。 */
    private suspend fun findPendingReview(o: String, n: String, num: Int, login: String): Review? {
        for (page in 1..MAX_REVIEW_PAGES) {
            val part = Api.get<List<Review>>("${r(o, n)}/pulls/$num/reviews?per_page=100&page=$page", true, Api.FULL)
            ReviewApi.findPending(part, login)?.let { return it }
            if (part.size < 100) break
        }
        return null
    }

    private suspend fun pendingCommentCount(o: String, n: String, num: Int, reviewId: Long): Int {
        var total = 0
        for (page in 1..MAX_REVIEW_PAGES) {
            val part = Api.get<List<ReviewComment>>("${r(o, n)}/pulls/$num/reviews/$reviewId/comments?per_page=100&page=$page", true, Api.FULL)
            total += part.size
            if (part.size < 100) break
        }
        return total
    }

    /** 当前用户的待提交审查（含行内评论数）；没有则返回 null */
    suspend fun pendingReview(o: String, n: String, num: Int): PendingReview? {
        val review = findPendingReview(o, n, num, currentLogin()) ?: return null
        return PendingReview(review.id, pendingCommentCount(o, n, num, review.id))
    }

    /**
     * 把行内评论加入当前用户的待提交审查；没有待提交审查时先创建一个（不带 event）。
     * commitId 为用户正在查看的 PR head 提交。回复、编辑、删除仍是即时操作。
     */
    suspend fun addPendingReviewComment(
        o: String, n: String, num: Int, body: String, commitId: String, path: String,
        line: Int?, side: String = "RIGHT", startLine: Int? = null, startSide: String? = null,
    ) {
        val review = findPendingReview(o, n, num, currentLogin())
            ?: Api.send<Review>("POST", "${r(o, n)}/pulls/$num/reviews", ReviewApi.createBody(commitId))
        val reviewNodeId = review.nodeId?.takeIf { it.isNotBlank() }
            ?: throw ApiException(502, tr("找不到待提交的审查，请刷新后重试"))
        val input = buildJsonObject {
            put("pullRequestReviewId", reviewNodeId)
            put("body", body)
            put("path", path)
            if (line != null) {
                put("line", line)
                put("side", side)
                if (startLine != null && startLine != line) {
                    put("startLine", startLine)
                    put("startSide", startSide ?: side)
                }
            } else {
                put("subjectType", "FILE")
            }
        }
        Api.graphql(
            """mutation AddPendingReviewComment(${'$'}input: AddPullRequestReviewThreadInput!) {
                addPullRequestReviewThread(input: ${'$'}input) { thread { id } }
            }""",
            mapOf("input" to input),
            force = true,
        )
        RepoWrite.changed(o, n, RepoWrite.ISSUES)
    }

    /** Publishes one inline comment immediately, without creating a pending review. */
    suspend fun addSinglePullComment(
        o: String, n: String, num: Int, commitId: String, path: String, body: String,
        line: Int?, side: String = "RIGHT", startLine: Int? = null, startSide: String? = null,
    ): ReviewComment = Api.send<ReviewComment>(
        "POST", "${r(o, n)}/pulls/$num/comments",
        ReviewApi.commentBody(body, commitId, path, line, side, startLine, startSide),
    ).also { RepoWrite.changed(o, n, RepoWrite.ISSUES) }

    /** 放弃当前用户的待提交审查，连同其中未发布的行内评论一并删除；没有待提交审查时不做任何事 */
    suspend fun discardPendingReview(o: String, n: String, num: Int) {
        val review = findPendingReview(o, n, num, currentLogin()) ?: return
        Api.exec("DELETE", "${r(o, n)}/pulls/$num/reviews/${review.id}")
        RepoWrite.changed(o, n, RepoWrite.ISSUES)
    }

    // ---------------- PR 审查意见（行内评论） ----------------
    suspend fun reviewComments(o: String, n: String, num: Int, page: Int, force: Boolean): List<ReviewComment> =
        Api.get("${r(o, n)}/pulls/$num/comments?per_page=$COMMENT_PAGE_SIZE&page=$page", force, Api.FULL)

    @kotlinx.serialization.Serializable
    internal data class ThreadState(val comment: Long, val id: String, val resolved: Boolean, val outdated: Boolean)

    private const val THREADS_Q = """
        query(${'$'}owner: String!, ${'$'}name: String!, ${'$'}number: Int!, ${'$'}cursor: String) {
          repository(owner: ${'$'}owner, name: ${'$'}name) {
            pullRequest(number: ${'$'}number) {
              reviewThreads(first: 100, after: ${'$'}cursor) {
                pageInfo { hasNextPage endCursor }
                nodes { id isResolved isOutdated comments(first: 100) { nodes { databaseId } } }
              }
            }
          }
        }"""

    /** Cursor pagination is independent of the REST comments page size. */
    internal suspend fun reviewThreads(o: String, n: String, num: Int, cursor: String?, force: Boolean): Pair<List<ThreadState>, String?> {
        val conn = Api.graphql(THREADS_Q, mapOf("owner" to o, "name" to n, "number" to num, "cursor" to cursor), force)
            .obj("repository").obj("pullRequest").obj("reviewThreads") ?: return emptyList<ThreadState>() to null
        val states = buildList {
            conn.arr("nodes")?.objects()?.forEach { thread ->
                val threadId = thread.str("id") ?: return@forEach
                val resolved = thread.str("isResolved") == "true"
                val outdated = thread.str("isOutdated") == "true"
                thread.obj("comments").arr("nodes")?.objects()?.forEach { comment ->
                    comment.str("databaseId")?.toLongOrNull()?.let { add(ThreadState(it, threadId, resolved, outdated)) }
                }
            }
        }
        val page = conn.obj("pageInfo")
        val next = page.str("endCursor")?.takeIf { it != cursor && page.str("hasNextPage") == "true" }
        return states to next
    }

    /** The files screen only needs the viewer's draft count. Keep write-side REST checks independent. */
    internal suspend fun pendingReviewSummary(o: String, n: String, num: Int): PendingReview? {
        val query = """query(${'$'}owner: String!, ${'$'}name: String!, ${'$'}num: Int!) {
            repository(owner: ${'$'}owner, name: ${'$'}name) {
                pullRequest(number: ${'$'}num) {
                    reviews(first: 10, states: [PENDING]) { nodes { databaseId author { login } comments { totalCount } } }
                }
            }
        }"""
        val review = Api.graphql(query, mapOf("owner" to o, "name" to n, "num" to num), force = true)
            .obj("repository").obj("pullRequest").obj("reviews").arr("nodes")?.objects()
            ?.firstOrNull { it.obj("author").str("login")?.equals(Session.login, true) == true } ?: return null
        val id = review.str("databaseId")?.toLongOrNull() ?: return null
        return PendingReview(id, review.obj("comments").str("totalCount")?.toIntOrNull() ?: 0)
    }

    suspend fun replyReviewComment(o: String, n: String, num: Int, commentId: Long, body: String) =
        Api.send<ReviewComment>("POST", "${r(o, n)}/pulls/$num/comments/$commentId/replies", buildJsonObject { put("body", body) })
            .also { RepoWrite.changed(o, n, RepoWrite.ISSUES) }
    suspend fun editReviewComment(o: String, n: String, commentId: Long, body: String) =
        Api.send<ReviewComment>("PATCH", "${r(o, n)}/pulls/comments/$commentId", buildJsonObject { put("body", body) })
            .also { RepoWrite.changed(o, n, RepoWrite.ISSUES) }
    suspend fun deleteReviewComment(o: String, n: String, commentId: Long) =
        Api.exec("DELETE", "${r(o, n)}/pulls/comments/$commentId").also { RepoWrite.changed(o, n, RepoWrite.ISSUES) }

    /** GraphQL 变更：出错时 data 中对应字段为 null，需要单独判断 */
    private suspend fun mutate(field: String, query: String, vars: Map<String, Any?>) {
        val data = Api.graphql(query, vars)
        if (data.obj(field) == null) throw ApiException(403, tr("操作未完成，请检查当前账号的权限"))
    }

    /** 置顶到仓库 Issue 列表顶部的 Issue（网页版的 Pin issue，每个仓库最多 3 个） */
    @kotlinx.serialization.Serializable
    data class PinnedIssue(val number: Int, val title: String, val open: Boolean)

    suspend fun pinnedIssues(o: String, n: String): List<PinnedIssue> {
        val data = Api.graphql(
            "query(${'$'}o: String!, ${'$'}n: String!) { repository(owner: ${'$'}o, name: ${'$'}n) { pinnedIssues(first: 3) { nodes { issue { number title state } } } } }",
            mapOf("o" to o, "n" to n),
        )
        return data.obj("repository").obj("pinnedIssues").arr("nodes").orEmpty().mapNotNull { node ->
            val issue = node.obj("issue") ?: return@mapNotNull null
            val number = issue.int("number") ?: return@mapNotNull null
            PinnedIssue(number, issue.str("title").orEmpty(), issue.str("state") == "OPEN")
        }
    }

    /** 这个 Issue 是否已置顶 */
    suspend fun issuePinned(o: String, n: String, num: Int): Boolean {
        val data = Api.graphql(
            "query(${'$'}o: String!, ${'$'}n: String!, ${'$'}num: Int!) { repository(owner: ${'$'}o, name: ${'$'}n) { issue(number: ${'$'}num) { isPinned } } }",
            mapOf("o" to o, "n" to n, "num" to num),
        )
        return data.obj("repository").obj("issue").str("isPinned") == "true"
    }

    /** 置顶 / 取消置顶 Issue（需要仓库写权限）。REST 没有对应接口，只能走 GraphQL */
    suspend fun setIssuePinned(o: String, n: String, nodeId: String, pinned: Boolean) {
        val m = if (pinned) "pinIssue" else "unpinIssue"
        mutate(m, "mutation(${'$'}id: ID!) { $m(input: { issueId: ${'$'}id }) { issue { isPinned } } }", mapOf("id" to nodeId))
        RepoWrite.changed(o, n, RepoWrite.ISSUES)
    }

    suspend fun issueTypeOptions(o: String, n: String): List<IssueType> = IssueTypes.options(o, n)

    suspend fun savedReplies(after: String? = null): SavedReplyPage = SavedReplies.savedReplies(after)

    suspend fun issueHierarchy(o: String, n: String, number: Int, force: Boolean = false): IssueHierarchy =
        IssueHierarchy.load(o, n, number, force)

    /** PR 合并后会关闭的 Issue；公开 GraphQL 只读字段，不提供通用关联写操作。 */
    suspend fun closingIssues(o: String, n: String, num: Int, force: Boolean = false): List<IssueRef> =
        IssueHierarchy.closingIssues(o, n, num, force)

    suspend fun addSubIssue(issueNodeId: String, subIssueNodeId: String, replaceParent: Boolean = false) =
        IssueHierarchy.addSubIssue(issueNodeId, subIssueNodeId, replaceParent)

    suspend fun removeSubIssue(issueNodeId: String, subIssueNodeId: String) =
        IssueHierarchy.removeSubIssue(issueNodeId, subIssueNodeId)

    suspend fun issueType(o: String, n: String, number: Int): IssueType? = IssueTypes.current(o, n, number)

    /** null 表示清除类型；GraphQL 需要 Issue 与 Issue Type 的 Node ID。 */
    suspend fun setIssueType(issueNodeId: String, issueTypeId: String?): IssueType? = IssueTypes.set(issueNodeId, issueTypeId)

    suspend fun resolveThread(threadId: String, resolve: Boolean) {
        val m = if (resolve) "resolveReviewThread" else "unresolveReviewThread"
        mutate(m, "mutation(${'$'}id: ID!) { $m(input: { threadId: ${'$'}id }) { thread { isResolved } } }", mapOf("id" to threadId))
    }

    /** 草稿 ↔ 可评审：REST 没有对应接口，只能走 GraphQL */
    suspend fun setPullDraft(nodeId: String, draft: Boolean) {
        val m = if (draft) "convertPullRequestToDraft" else "markPullRequestReadyForReview"
        mutate(m, "mutation(${'$'}id: ID!) { $m(input: { pullRequestId: ${'$'}id }) { pullRequest { isDraft } } }", mapOf("id" to nodeId))
    }

    // ---------------- PR 审查者 ----------------
    /** 可请求审查的人：协作者列表需要推送权限，读不到时退回可指派人列表 */
    suspend fun reviewerCandidates(o: String, n: String): List<Assignable> = try {
        collectPages(CANDIDATE_PAGE, CANDIDATE_MAX_PAGES) { p -> Api.get<List<Assignable>>("${r(o, n)}/collaborators?per_page=$CANDIDATE_PAGE&page=$p", true) }
    } catch (e: ApiException) {
        if (e.code == 403 || e.code == 404) repoAssignees(o, n) else throw e
    }
    suspend fun requestReviewers(o: String, n: String, num: Int, logins: List<String>) =
        Api.exec("POST", "${r(o, n)}/pulls/$num/requested_reviewers", buildJsonObject { put("reviewers", JsonArray(logins.map { JsonPrimitive(it) })) })
            .also { RepoWrite.changed(o, n, RepoWrite.ISSUES) }
    suspend fun removeReviewers(o: String, n: String, num: Int, logins: List<String>) =
        Api.exec("DELETE", "${r(o, n)}/pulls/$num/requested_reviewers", buildJsonObject { put("reviewers", JsonArray(logins.map { JsonPrimitive(it) })) })
            .also { RepoWrite.changed(o, n, RepoWrite.ISSUES) }

    // ---------------- 检查（check runs + commit status） ----------------
    suspend fun checkRuns(o: String, n: String, sha: String, force: Boolean) =
        Api.get<CheckRuns>("${r(o, n)}/commits/$sha/check-runs?per_page=100", force).checkRuns
    suspend fun checkRunAnnotations(o: String, n: String, checkRunId: Long, force: Boolean = false): List<CheckAnnotation> =
        Api.get("${r(o, n)}/check-runs/$checkRunId/annotations?per_page=100", force)
    suspend fun combinedStatus(o: String, n: String, sha: String, force: Boolean) =
        Api.get<CombinedStatus>("${r(o, n)}/commits/$sha/status?per_page=100", force)

    /** 两类检查各自读取；只有都失败时才报错（细粒度 Token 可能只授权了其中一种） */
    suspend fun checks(o: String, n: String, sha: String, force: Boolean): Checks = coroutineScope {
        val runs = async { runCatching { checkRuns(o, n, sha, force) } }
        val statuses = async { runCatching { combinedStatus(o, n, sha, force).statuses } }
        val a = runs.await()
        val b = statuses.await()
        if (a.isFailure && b.isFailure) throw a.exceptionOrNull()!!
        Checks(a.getOrDefault(emptyList()), b.getOrDefault(emptyList()))
    }

    /**
     * 没有推送权限时，GitHub 会静默忽略 labels / assignees / milestone。
     * 返回 null 表示 Issue 已创建但响应无法解析，调用方应按「已提交」处理，不要重试（否则会重复创建）。
     */
    suspend fun createIssue(
        o: String, n: String, title: String, body: String,
        labels: List<String> = emptyList(), assignees: List<String> = emptyList(), milestone: Int? = null,
        templateName: String? = null, repositoryNodeId: String? = null,
    ): Issue? {
        val created = if (templateName != null) {
            val id = repositoryNodeId?.takeIf { it.isNotBlank() } ?: repo(o, n).nodeId
            require(!id.isNullOrBlank()) { tr("无法确定所属仓库，请稍后重试") }
            createTemplateIssue(id, templateName, title, body)
        } else {
            Api.sendWrite<Issue>("POST", "${r(o, n)}/issues", buildJsonObject {
                put("title", title)
                put("body", body)
                if (labels.isNotEmpty()) put("labels", JsonArray(labels.map { JsonPrimitive(it) }))
                if (assignees.isNotEmpty()) put("assignees", JsonArray(assignees.map { JsonPrimitive(it) }))
                milestone?.let { put("milestone", it) }
            })
        }
        RepoWrite.changed(o, n, RepoWrite.ISSUES)
        return created
    }

    /**
     * 读取 .github/ISSUE_TEMPLATE/ 下的模板与 config.yml；目录不存在时返回空集合。
     * 单个文件读取失败只跳过该文件。
     */
    suspend fun issueTemplates(o: String, n: String, force: Boolean): IssueTemplateSet {
        val files = try {
            contents(o, n, IssueTemplates.DIR, null, force)
        } catch (e: ApiException) {
            if (e.code == 404) return IssueTemplateSet() else throw e
        }
        val wanted = files.filter { it.type == "file" && (IssueTemplates.isConfig(it.name) || IssueTemplates.isForm(it.name) || IssueTemplates.isMarkdown(it.name)) }
            .take(IssueTemplates.MAX_FILES)
        val texts = coroutineScope {
            wanted.map { f ->
                async {
                    try {
                        f.name to Api.text("${r(o, n)}/contents/${Api.encodePath(f.path)}", Api.RAW, force)
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (e: Throwable) {
                        AppLog.warn("network", trf("Issue 模板读取失败：{0}", f.path))
                        null
                    }
                }
            }.awaitAll().filterNotNull()
        }
        return IssueTemplates.build(texts)
    }

    // ---------------- 评论 / 表情 / 元数据 ----------------
    suspend fun editComment(o: String, n: String, commentId: Long, body: String) =
        Api.send<Comment>("PATCH", "${r(o, n)}/issues/comments/$commentId", buildJsonObject { put("body", body) }, headers = mapOf("Accept" to Api.FULL))
            .also { RepoWrite.changed(o, n, RepoWrite.ISSUES) }
    suspend fun deleteComment(o: String, n: String, commentId: Long) =
        Api.exec("DELETE", "${r(o, n)}/issues/comments/$commentId").also { RepoWrite.changed(o, n, RepoWrite.ISSUES) }
    suspend fun editIssue(o: String, n: String, num: Int, title: String, body: String) =
        Api.send<Issue>("PATCH", "${r(o, n)}/issues/$num", buildJsonObject { put("title", title); put("body", body) })
            .also {
                IssueLocalChanges.recordTitle(o, n, num, title)
                RepoWrite.changed(o, n, RepoWrite.ISSUES)
            }

    /** Updates PR metadata supported by the REST endpoint, such as base branch and maintainer edits. */
    suspend fun updatePull(
        o: String, n: String, num: Int, base: String? = null, maintainerCanModify: Boolean? = null,
        title: String? = null, body: String? = null,
    ): Pull = Api.send<Pull>("PATCH", "${r(o, n)}/pulls/$num", buildJsonObject {
        base?.takeIf { it.isNotBlank() }?.let { put("base", it) }
        maintainerCanModify?.let { put("maintainer_can_modify", it) }
        title?.let { put("title", it) }
        body?.let { put("body", it) }
    }).also { RepoWrite.changed(o, n, RepoWrite.ISSUES) }

    internal suspend fun commentVisibility(ids: List<String>): Map<String, CommentVisibility> {
        val result = mutableMapOf<String, CommentVisibility>()
        for (batch in ids.distinct().chunked(80)) {
            val query = "query(\$ids:[ID!]!) { nodes(ids:\$ids) { id ... on Minimizable { isMinimized minimizedReason viewerCanMinimize viewerCanUnminimize } } }"
            val response = Api.graphql(query, mapOf("ids" to JsonArray(batch.map(::JsonPrimitive))), force = true)
            for (node in response.arr("nodes").orEmpty()) {
                val id = node.str("id") ?: continue
                CommentVisibility.parse(node as? JsonObject ?: continue)?.let { result[id] = it }
            }
        }

        return result
    }

    internal suspend fun setCommentMinimized(node: String, reason: CommentClassifier?): CommentVisibility {
        val action = if (reason == null) "unminimizeComment" else "minimizeComment"
        val type = action.replaceFirstChar { it.uppercase() } + "Input"
        val field = if (reason == null) "unminimizedComment" else "minimizedComment"
        val input = buildJsonObject {
            put("subjectId", node)
            if (reason != null) put("classifier", reason.name)
        }
        val query = "mutation(\$input:$type!) { $action(input:\$input) { $field { isMinimized minimizedReason viewerCanMinimize viewerCanUnminimize } } }"
        return Api.graphql(query, mapOf("input" to input)).obj(action).obj(field)?.let(CommentVisibility::parse)
            ?: throw ApiException(502, tr("无法确认评论是否已隐藏，请刷新查看"))
    }

    suspend fun toggleReviewReaction(owner: String, name: String, comment: Long, content: String): Boolean {
        val path = "${r(owner, name)}/pulls/comments/$comment/reactions"
        return toggleReactionAt(path, content).also { Api.invalidate("${r(owner, name)}/pulls") }
    }

    internal suspend fun threadSubscription(node: String): Boolean? {
        val query = "query(\$id:ID!) { node(id:\$id) { ... on Subscribable { viewerCanSubscribe viewerSubscription } } }"
        val subject = Api.graphql(query, mapOf("id" to node), force = true).obj("node") ?: return null
        if (subject.bool("viewerCanSubscribe") != true) return null
        return subject.str("viewerSubscription") == "SUBSCRIBED"
    }

    internal suspend fun updateSubscription(node: String, subscribe: Boolean): Boolean {
        val query = "mutation(\$id:ID!,\$state:SubscriptionState!) { updateSubscription(input:{subscribableId:\$id,state:\$state}) { subscribable { viewerSubscription } } }"
        val state = if (subscribe) "SUBSCRIBED" else "UNSUBSCRIBED"
        val result = Api.graphql(query, mapOf("id" to node, "state" to state))
        if (result.obj("updateSubscription").obj("subscribable").str("viewerSubscription") != state) {
            throw ApiException(502, tr("无法确认订阅状态，请刷新查看"))
        }
        return subscribe
    }

    internal suspend fun deleteIssue(owner: String, name: String, node: String) {
        val query = "mutation(\$id:ID!) { deleteIssue(input:{issueId:\$id}) { clientMutationId } }"
        if (Api.graphql(query, mapOf("id" to node)).obj("deleteIssue") == null) {
            throw ApiException(502, tr("无法确认 Issue 是否已删除，请刷新列表查看"))
        }
        RepoWrite.changed(owner, name, RepoWrite.ISSUES)
    }

    internal suspend fun linkedBranches(node: String): List<LinkedBranch> {
        val query = "query(\$id:ID!) { node(id:\$id) { ... on Issue { linkedBranches(first:100) { nodes { ref { name repository { name owner { login } } } } } } } }"
        val linked = Api.graphql(query, mapOf("id" to node), force = true).obj("node").obj("linkedBranches")
        return linked.arr("nodes").orEmpty().mapNotNull {
            val ref = it.obj("ref") ?: return@mapNotNull null
            val repo = ref.obj("repository")
            LinkedBranch(repo.obj("owner").str("login") ?: return@mapNotNull null,
                repo.str("name") ?: return@mapNotNull null, ref.str("name") ?: return@mapNotNull null)
        }
    }

    internal suspend fun createLinkedBranch(owner: String, name: String, node: String, branch: String, from: String) {
        require(RepoWrite.validBranch(branch)) { tr("分支名无效") }
        val sha = resolveSha(owner, name, from)
        val query = "mutation(\$id:ID!,\$oid:GitObjectID!,\$name:String!) { createLinkedBranch(input:{issueId:\$id,oid:\$oid,name:\$name}) { clientMutationId } }"
        val response = Api.graphql(query, mapOf("id" to node, "oid" to sha, "name" to branch))
        if (response.obj("createLinkedBranch") == null) throw ApiException(502, tr("无法确认分支是否已创建，请刷新分支列表"))
        RepoWrite.changed(owner, name)
        RepoWrite.changed(owner, name, RepoWrite.ISSUES)
    }

    /**
     * 切换表情：POST 创建，已存在时 GitHub 返回 200（不是 201）并带回已有那条的 id，此时再 DELETE 即取消。
     * commentId 为 null 表示对 Issue/PR 正文本身表态。返回 true=现在已表态，false=已取消。
     */
    suspend fun toggleReaction(o: String, n: String, num: Int, commentId: Long?, content: String): Boolean {
        val base = if (commentId == null) "${r(o, n)}/issues/$num/reactions" else "${r(o, n)}/issues/comments/$commentId/reactions"
        return toggleReactionAt(base, content).also { Api.invalidate("${r(o, n)}/issues") }
    }

    private suspend fun toggleReactionAt(base: String, content: String): Boolean {
        val resp = Api.ensureOk(Api.call("POST", base, buildJsonObject { put("content", content) }))
        val added = resp.code == 201
        if (!added) {
            val id = Api.json.decodeFromString(ReactionResp.serializer(), resp.body).id
            Api.exec("DELETE", "$base/$id")
        }
        return added
    }

    /** 候选项每页 100 条，最多读 [CANDIDATE_MAX_PAGES] 页；超出部分由界面上的筛选框找到 */
    private const val CANDIDATE_PAGE = 100
    private const val CANDIDATE_MAX_PAGES = 10

    /** 按页读取直到最后一页（不满一页）或达到 [maxPages] 页 */
    internal suspend fun <T> collectPages(pageSize: Int, maxPages: Int, load: suspend (page: Int) -> List<T>): List<T> {
        val all = ArrayList<T>()
        for (page in 1..maxPages) {
            val part = load(page)
            all += part
            if (part.size < pageSize) break
        }
        return all
    }

    suspend fun repoLabels(o: String, n: String) = collectPages(CANDIDATE_PAGE, CANDIDATE_MAX_PAGES) { p ->
        Api.get<List<Label>>("${r(o, n)}/labels?per_page=$CANDIDATE_PAGE&page=$p", true)
    }
    suspend fun repoAssignees(o: String, n: String) = collectPages(CANDIDATE_PAGE, CANDIDATE_MAX_PAGES) { p ->
        Api.get<List<Assignable>>("${r(o, n)}/assignees?per_page=$CANDIDATE_PAGE&page=$p", true)
    }
    suspend fun repoMilestones(o: String, n: String) = collectPages(IssueCatalog.PAGE, CANDIDATE_MAX_PAGES) { page ->
        IssueCatalog.milestones(o, n, closed = false, page = page, force = true)
    }
    suspend fun setLabels(o: String, n: String, num: Int, names: List<String>) =
        Api.exec("PUT", "${r(o, n)}/issues/$num/labels", buildJsonObject { put("labels", JsonArray(names.map { JsonPrimitive(it) })) })
            .also { RepoWrite.changed(o, n, RepoWrite.ISSUES) }
    suspend fun setAssignees(o: String, n: String, num: Int, logins: List<String>) =
        Api.exec("PATCH", "${r(o, n)}/issues/$num", buildJsonObject { put("assignees", JsonArray(logins.map { JsonPrimitive(it) })) })
            .also { RepoWrite.changed(o, n, RepoWrite.ISSUES) }
    suspend fun setMilestone(o: String, n: String, num: Int, milestone: Int?) =
        Api.exec("PATCH", "${r(o, n)}/issues/$num", buildJsonObject {
            put("milestone", milestone?.let { JsonPrimitive(it) } ?: kotlinx.serialization.json.JsonNull)
        }).also { RepoWrite.changed(o, n, RepoWrite.ISSUES) }

    /** 用 GitHub 官方接口把 Markdown 渲染成 HTML（GFM，带仓库上下文，可解析 #123、@user、任务列表等）。用于编辑器预览。 */
    suspend fun renderMarkdown(text: String, context: String?): String =
        Api.ensureOk(Api.call("POST", "/markdown", buildJsonObject {
            put("text", text)
            put("mode", "gfm")
            if (context != null) put("context", context)
        }, accept = "text/html")).body

    // ---------------- Releases ----------------
    suspend fun releases(o: String, n: String, page: Int, force: Boolean) = Api.get<List<Release>>("${r(o, n)}/releases?per_page=10&page=$page", force, Api.FULL)

    suspend fun latestReleaseConditional(owner: String, repo: String, etag: String?, force: Boolean): ReleaseResult {
        val path = "${r(owner, repo)}/releases/latest"
        val headers = if (etag.isNullOrBlank()) emptyMap() else mapOf("If-None-Match" to etag)
        val response = Api.call("GET", path, accept = Api.FULL, force = force, headers = headers)
        return when (response.code) {
            304 -> ReleaseResult.NotModified
            404 -> ReleaseResult.NotFound
            else -> ReleaseResult.Modified(Api.decodeJson(path, Api.ensureOk(response).body), response.headers["ETag"])
        }
    }

    suspend fun latestRelease(o: String, n: String, force: Boolean = false): Release? =
        (latestReleaseConditional(o, n, null, force) as? ReleaseResult.Modified)?.release

    suspend fun release(o: String, n: String, id: Long, force: Boolean = true) = Api.get<Release>("${r(o, n)}/releases/$id", force, Api.FULL)

    /** 按标签名取指定版本（不受列表分页影响）；标签不存在或无权查看时返回 null */
    suspend fun releaseByTag(o: String, n: String, tag: String, force: Boolean = false): Release? = try {
        Api.get<Release>("${r(o, n)}/releases/tags/${Api.encodeSegment(tag)}", force, Api.FULL)
    } catch (e: ApiException) {
        if (e.code == 404) null else throw e
    }

    /** 新建 / 编辑 Release；target 只在标签尚不存在时用于创建标签 */
    private fun releaseBody(form: ReleaseEdit) = buildJsonObject {
        put("tag_name", form.tag)
        form.target?.let { put("target_commitish", it) }
        put("name", form.title)
        put("body", form.notes)
        put("draft", form.draft)
        put("prerelease", form.prerelease)
        // 草稿与预发布不能设为最新；GitHub 只接受字符串 "true" / "false" / "legacy"
        if (!form.draft) put("make_latest", if (form.latest && !form.prerelease) "true" else "false")
    }

    // 写入后响应解析失败时返回 null：Release 已生效，调用方不要再次提交（否则会因标签已存在而失败，或产生重复内容）
    suspend fun createRelease(o: String, n: String, form: ReleaseEdit): Release? =
        Api.sendWrite<Release>("POST", "${r(o, n)}/releases", releaseBody(form)).also { RepoWrite.changed(o, n) }
    suspend fun updateRelease(o: String, n: String, id: Long, form: ReleaseEdit): Release? =
        Api.sendWrite<Release>("PATCH", "${r(o, n)}/releases/$id", releaseBody(form)).also { RepoWrite.changed(o, n) }
    suspend fun deleteRelease(o: String, n: String, id: Long) {
        Api.exec("DELETE", "${r(o, n)}/releases/$id")
        RepoWrite.changed(o, n)
    }

    /** 让 GitHub 根据两次发布之间合并的 PR 生成说明 */
    suspend fun generateNotes(o: String, n: String, tag: String, target: String?, previousTag: String?) =
        Api.send<ReleaseNotes>("POST", "${r(o, n)}/releases/generate-notes", buildJsonObject {
            put("tag_name", tag)
            target?.let { put("target_commitish", it) }
            previousTag?.let { put("previous_tag_name", it) }
        })

    // ---------------- Actions ----------------
    suspend fun runs(
        o: String, n: String, workflow: String?, page: Int, force: Boolean,
        branch: String? = null, status: String? = null, event: String? = null,
    ): List<Run> {
        val path = workflow?.let { "/workflows/${Api.encodePath(it)}" }.orEmpty()
        val filters = buildString {
            branch?.let { append("&branch=${Api.q(it)}") }
            status?.let { append("&status=${Api.q(it)}") }
            event?.let { append("&event=${Api.q(it)}") }
        }
        return Api.get<Runs>("${r(o, n)}/actions$path/runs?per_page=$PER&page=$page$filters", force).workflowRuns
    }
    suspend fun run(o: String, n: String, id: Long, force: Boolean) = Api.get<Run>("${r(o, n)}/actions/runs/$id", force)
    suspend fun runAttempt(owner: String, name: String, runId: Long, attempt: Int, force: Boolean) =
        Api.get<Run>("${r(owner, name)}/actions/runs/$runId/attempts/$attempt", force)

    suspend fun runAttemptJobs(owner: String, name: String, runId: Long, attempt: Int, force: Boolean) =
        jobPages("${r(owner, name)}/actions/runs/$runId/attempts/$attempt/jobs?per_page=100", force)

    suspend fun jobs(o: String, n: String, runId: Long, force: Boolean) =
        jobPages("${r(o, n)}/actions/runs/$runId/jobs?per_page=100", force)

    private suspend fun jobPages(path: String, force: Boolean): List<Job> {
        val jobs = mutableListOf<Job>()
        var page = 1
        do {
            val result = Api.get<Jobs>(if (page == 1) path else "$path&page=$page", force)
            jobs.addAll(result.jobs)
            page++
        } while (result.jobs.size == 100 && jobs.size < result.totalCount)
        return jobs.distinctBy(Job::id)
    }
    suspend fun artifacts(o: String, n: String, runId: Long, force: Boolean) = Api.get<Artifacts>("${r(o, n)}/actions/runs/$runId/artifacts", force).artifacts
    suspend fun rerun(o: String, n: String, runId: Long, failedOnly: Boolean, enableDebugLogging: Boolean = false) {
        WorkflowRerun.request(runId, failedOnly, enableDebugLogging).let {
            Api.exec("POST", "${r(o, n)}${it.path}", it.body)
        }
        RepoWrite.changed(o, n, RepoWrite.ACTIONS)
    }
    suspend fun rerunJob(owner: String, name: String, jobId: Long, enableDebugLogging: Boolean = false) {
        val body = if (enableDebugLogging) buildJsonObject { put("enable_debug_logging", true) } else null
        actionWrite(owner, name, ActionRequest("POST", "/actions/jobs/$jobId/rerun", body))
    }

    suspend fun deleteRun(owner: String, name: String, runId: Long) =
        actionWrite(owner, name, ActionRequest("DELETE", "/actions/runs/$runId"))

    suspend fun deleteRunLogs(owner: String, name: String, runId: Long) =
        actionWrite(owner, name, ActionRequest("DELETE", "/actions/runs/$runId/logs"))

    suspend fun cancelRun(o: String, n: String, runId: Long) {
        Api.exec("POST", "${r(o, n)}/actions/runs/$runId/cancel")
        RepoWrite.changed(o, n, RepoWrite.ACTIONS)
    }
    suspend fun forceCancelRun(o: String, n: String, runId: Long) =
        Api.exec("POST", "${r(o, n)}/actions/runs/$runId/force-cancel").also { RepoWrite.changed(o, n, RepoWrite.ACTIONS) }
    suspend fun approveRun(o: String, n: String, runId: Long) =
        Api.exec("POST", "${r(o, n)}/actions/runs/$runId/approve").also { RepoWrite.changed(o, n, RepoWrite.ACTIONS) }
    suspend fun runTiming(o: String, n: String, runId: Long, force: Boolean = false) = Api.get<JsonObject>("${r(o, n)}/actions/runs/$runId/timing", force)
    suspend fun deleteArtifact(o: String, n: String, artifactId: Long) =
        Api.exec("DELETE", "${r(o, n)}/actions/artifacts/$artifactId").also { RepoWrite.changed(o, n, RepoWrite.ACTIONS) }
    suspend fun autolinks(o: String, n: String, force: Boolean = false, page: Int = 1) =
        Api.get<List<JsonObject>>("${r(o, n)}/autolinks?per_page=100&page=$page", force)
    suspend fun createAutolink(o: String, n: String, payload: JsonObject) =
        Api.send<JsonObject>("POST", "${r(o, n)}/autolinks", payload).also { RepoWrite.changed(o, n) }
    suspend fun deleteAutolink(o: String, n: String, id: Long) =
        Api.exec("DELETE", "${r(o, n)}/autolinks/$id").also { RepoWrite.changed(o, n) }
    suspend fun buildPages(o: String, n: String) =
        Api.send<JsonObject>("POST", "${r(o, n)}/pages/builds", buildJsonObject {}).also { RepoWrite.changed(o, n) }
    suspend fun configurePages(o: String, n: String, payload: JsonObject) =
        Api.send<PagesSite>("POST", "${r(o, n)}/pages", payload).also { RepoWrite.changed(o, n) }
    suspend fun updatePages(o: String, n: String, payload: JsonObject) =
        Api.exec("PUT", "${r(o, n)}/pages", payload).also { RepoWrite.changed(o, n) }
    suspend fun disablePages(o: String, n: String) =
        Api.exec("DELETE", "${r(o, n)}/pages").also { RepoWrite.changed(o, n) }
    suspend fun deployments(owner: String, name: String, force: Boolean, page: Int = 1) =
        Api.get<List<Deployment>>("${r(owner, name)}/deployments?per_page=50&page=$page", force)

    suspend fun deploymentStatus(owner: String, name: String, id: Long, force: Boolean) =
        Api.get<List<DeploymentStatus>>("${r(owner, name)}/deployments/$id/statuses?per_page=1", force).firstOrNull()

    suspend fun pagesSite(owner: String, name: String, force: Boolean) =
        Api.get<PagesSite>("${r(owner, name)}/pages", force)

    suspend fun pagesBuilds(owner: String, name: String, force: Boolean) =
        Api.get<List<PagesBuild>>("${r(owner, name)}/pages/builds?per_page=5", force)

    internal suspend fun hasDeployments(owner: String, name: String, pages: Boolean, force: Boolean): Boolean {
        if (pages) {
            try {
                pagesSite(owner, name, force)
                return true
            } catch (failure: ApiException) {
                if (failure.kind != ApiException.Kind.Unavailable) throw failure
            }
        }
        return Api.get<List<Deployment>>("${r(owner, name)}/deployments?per_page=1", force).isNotEmpty()
    }

    suspend fun pendingDeploymentRequests(workflowRunNodeId: String): List<DeploymentReview> =
        DeploymentReviews.pendingDeploymentRequests(workflowRunNodeId)
    suspend fun reviewDeployments(input: DeploymentReviewInput, approve: Boolean) =
        DeploymentReviews.reviewDeployments(input, approve)
    suspend fun job(o: String, n: String, jobId: Long, force: Boolean = false) = Api.get<Job>("${r(o, n)}/actions/jobs/$jobId", force)
    suspend fun jobLog(o: String, n: String, jobId: Long): String {
        val response = Api.ensureOk(Api.call("GET", "${r(o, n)}/actions/jobs/$jobId/logs", force = true))
        if (response.code == 202 || response.code == 204) throw ApiException(response.code, tr("日志正在生成"))
        return response.body
    }

    suspend fun stepLog(owner: String, name: String, jobId: Long, step: Int): String? {
        val path = "${r(owner, name)}/actions/jobs/$jobId/steps/$step/logs"
        return try {
            Api.streamJson(path, force = true) { input ->
                val limit = 2L * 1024 * 1024
                val tail = okio.Buffer()
                val buffer = ByteArray(8192)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    tail.write(buffer, 0, count)
                    if (tail.size > limit) tail.skip(tail.size - limit)
                }
                // A byte limit may split a UTF-8 code point.
                while (!tail.exhausted() && tail[0].toInt() and 0xc0 == 0x80) tail.skip(1)
                tail.readUtf8()
            }
        } catch (failure: ApiException) {
            if (failure.code == 404 || failure.code == 202) null else throw failure
        }
    }

    internal suspend fun actionLogTail(owner: String, name: String, jobId: Long, step: Int?): String? {
        val suffix = if (step == null) "" else "/steps/$step"
        val path = "${r(owner, name)}/actions/jobs/$jobId$suffix/logs"
        suspend fun read(headers: Map<String, String>) = Api.streamJson(path, force = true, headers = headers) { input ->
            val buffer = CharArray(8192)
            val tail = StringBuilder()
            val reader = input.bufferedReader()
            while (true) {
                val length = reader.read(buffer)
                if (length < 0) break
                tail.append(buffer, 0, length)
                if (tail.length > 16384) tail.delete(0, tail.length - 8192)
            }
            tail.toString().trimEnd().takeLast(8192)
        }?.takeIf { it.isNotBlank() }
        return try {
            read(mapOf("Range" to "bytes=-8192"))
        } catch (failure: ApiException) {
            if (failure.code != 416) throw failure
            read(emptyMap())
        }
    }
    suspend fun workflows(o: String, n: String, force: Boolean) = Api.get<Workflows>("${r(o, n)}/actions/workflows?per_page=100", force).workflows
    suspend fun dispatch(o: String, n: String, workflowId: Long, ref: String, inputs: Map<String, String> = emptyMap()) =
        Api.exec("POST", "${r(o, n)}/actions/workflows/$workflowId/dispatches", buildJsonObject {
            put("ref", ref)
            if (inputs.isNotEmpty()) put("inputs", JsonObject(inputs.mapValues { JsonPrimitive(it.value) }))
        })

    /** 工作流 YAML 原文（解析 workflow_dispatch 的输入参数） */
    suspend fun workflowFile(o: String, n: String, path: String, ref: String?) =
        Api.text("${r(o, n)}/contents/${Api.encodePath(path)}" + (ref?.let { "?ref=${Api.q(it)}" } ?: ""), Api.RAW, force = true)

    suspend fun environments(o: String, n: String) = Api.get<Environments>("${r(o, n)}/environments?per_page=100").environments.map { it.name }
    suspend fun setWorkflowEnabled(o: String, n: String, workflowId: Long, on: Boolean) {
        Api.exec("PUT", "${r(o, n)}/actions/workflows/$workflowId/" + if (on) "enable" else "disable")
        RepoWrite.changed(o, n, RepoWrite.ACTIONS)
    }

    private suspend inline fun <reified T> actionGet(o: String, n: String, request: ActionRequest, force: Boolean = false): T =
        Api.get("${r(o, n)}${request.path}", force)

    private suspend fun actionWrite(o: String, n: String, request: ActionRequest) {
        Api.exec(request.method, "${r(o, n)}${request.path}", request.body)
        RepoWrite.changed(o, n, RepoWrite.ACTIONS)
    }

    private suspend inline fun <reified R, E> actionPages(
        o: String,
        n: String,
        pageSize: Int,
        force: Boolean,
        crossinline request: (Int) -> ActionRequest,
        crossinline total: (R) -> Int,
        crossinline items: (R) -> List<E>,
    ): List<E> {
        val result = mutableListOf<E>()
        var page = 1
        do {
            val response: R = actionGet(o, n, request(page), force)
            val batch = items(response)
            result += batch
            val more = batch.size == pageSize && result.size < total(response)
            page++
        } while (more)
        return result
    }

    suspend fun actionPermissions(o: String, n: String, force: Boolean = false) = actionGet<ActionPermissions>(o, n, ActionRequest("GET", "/actions/permissions"), force)
    suspend fun updateActionPermissions(o: String, n: String, enabled: Boolean, allowedActions: String, shaPinningRequired: Boolean) =
        actionWrite(o, n, ActionsRequests.permissions(enabled, allowedActions, shaPinningRequired))
    suspend fun actionAccess(o: String, n: String, force: Boolean = false) = actionGet<ActionAccess>(o, n, ActionRequest("GET", "/actions/permissions/access"), force)
    suspend fun updateActionAccess(o: String, n: String, level: String) = actionWrite(o, n, ActionsRequests.access(level))
    suspend fun actionArtifactRetention(o: String, n: String, force: Boolean = false) = actionGet<ActionArtifactRetention>(o, n, ActionRequest("GET", "/actions/permissions/artifact-and-log-retention"), force)
    suspend fun updateActionArtifactRetention(o: String, n: String, days: Int) = actionWrite(o, n, ActionsRequests.artifactRetention(days))
    suspend fun actionForkApproval(o: String, n: String, force: Boolean = false) = actionGet<ActionForkApproval>(o, n, ActionRequest("GET", "/actions/permissions/fork-pr-contributor-approval"), force)
    suspend fun updateActionForkApproval(o: String, n: String, policy: String) = actionWrite(o, n, ActionsRequests.forkApproval(policy))
    suspend fun actionPrivateForks(o: String, n: String, force: Boolean = false) = actionGet<ActionPrivateForks>(o, n, ActionRequest("GET", "/actions/permissions/fork-pr-workflows-private-repos"), force)
    suspend fun updateActionPrivateForks(o: String, n: String, value: ActionPrivateForks) =
        actionWrite(o, n, ActionsRequests.privateForks(value.run, value.writeTokens, value.secrets, value.approval))
    suspend fun actionSelectedActions(o: String, n: String, force: Boolean = false) = actionGet<ActionSelectedActions>(o, n, ActionRequest("GET", "/actions/permissions/selected-actions"), force)
    suspend fun updateActionSelectedActions(o: String, n: String, githubOwned: Boolean, verified: Boolean, patterns: List<String>?) =
        actionWrite(o, n, ActionsRequests.selected(githubOwned, verified, patterns))
    suspend fun actionWorkflowPermissions(o: String, n: String, force: Boolean = false) = actionGet<ActionWorkflowPermissions>(o, n, ActionRequest("GET", "/actions/permissions/workflow"), force)
    suspend fun updateActionWorkflowPermissions(o: String, n: String, default: String, canApprove: Boolean) =
        actionWrite(o, n, ActionsRequests.workflow(default, canApprove))

    suspend fun actionSecrets(o: String, n: String, force: Boolean = false) = actionPages<ActionSecretList, ActionSecret>(o, n, 100, force, ActionsRequests::secrets, { it.totalCount }, { it.secrets })
    suspend fun actionOrganizationSecrets(o: String, n: String, force: Boolean = false) = actionPages<ActionSecretList, ActionSecret>(o, n, 100, force, ActionsRequests::organizationSecrets, { it.totalCount }, { it.secrets })
    suspend fun actionSecretPublicKey(o: String, n: String) = actionGet<ActionPublicKey>(o, n, ActionsRequests.publicKey(), force = true)
    suspend fun putActionSecret(o: String, n: String, name: String, encrypted: String, keyId: String) =
        actionWrite(o, n, ActionsRequests.putSecret(name, encrypted, keyId))
    suspend fun deleteActionSecret(o: String, n: String, name: String) = actionWrite(o, n, ActionsRequests.secret(name))

    suspend fun actionVariables(o: String, n: String, force: Boolean = false) = actionPages<ActionVariableList, ActionVariable>(o, n, 30, force, ActionsRequests::variables, { it.totalCount }, { it.variables })
    suspend fun createActionVariable(o: String, n: String, name: String, value: String): ActionVariable {
        actionWrite(o, n, ActionsRequests.createVariable(name, value))
        return ActionVariable(name, value)
    }
    suspend fun updateActionVariable(o: String, n: String, originalName: String, name: String?, value: String?) =
        actionWrite(o, n, ActionsRequests.patchVariable(originalName, name, value))
    suspend fun deleteActionVariable(o: String, n: String, name: String) = actionWrite(o, n, ActionsRequests.variable(name))

    suspend fun actionRunners(o: String, n: String, nameFilter: String? = null, force: Boolean = false) =
        actionPages<ActionRunnerList, ActionRunner>(o, n, 100, force, { ActionsRequests.runners(it, nameFilter) }, { it.totalCount }, { it.runners })
    suspend fun deleteActionRunner(o: String, n: String, id: Long) = actionWrite(o, n, ActionsRequests.deleteRunner(id))
    suspend fun actionRunnerRegistrationToken(o: String, n: String) =
        Api.send<ActionRunnerToken>("POST", "${r(o, n)}${ActionsRequests.runnerRegistrationToken().path}")
    suspend fun actionRunnerDownloads(o: String, n: String, force: Boolean = false) =
        actionGet<List<ActionRunnerDownload>>(o, n, ActionsRequests.runnerDownloads(), force)

    suspend fun actionCacheUsage(o: String, n: String, force: Boolean = false) = actionGet<ActionCacheUsage>(o, n, ActionsRequests.cacheUsage(), force)
    suspend fun actionCaches(o: String, n: String, key: String? = null, ref: String? = null, force: Boolean = false) =
        actionPages<ActionCacheList, ActionCache>(o, n, 100, force, { ActionsRequests.caches(it, key, ref) }, { it.totalCount }, { it.caches })
    suspend fun deleteActionCache(o: String, n: String, id: Long) = actionWrite(o, n, ActionsRequests.deleteCache(id))
    suspend fun deleteActionCaches(o: String, n: String, key: String, ref: String?): ActionCacheList? {
        val request = ActionsRequests.deleteCaches(key, ref)
        val result = Api.sendWrite<ActionCacheList>(request.method, "${r(o, n)}${request.path}")
        RepoWrite.changed(o, n, RepoWrite.ACTIONS)
        return result
    }
    suspend fun actionCacheRetentionLimit(o: String, n: String, force: Boolean = false) = actionGet<ActionCacheRetentionLimit>(o, n, ActionRequest("GET", "/actions/cache/retention-limit"), force)
    suspend fun updateActionCacheRetentionLimit(o: String, n: String, days: Int) = actionWrite(o, n, ActionsRequests.cacheRetention(days))
    suspend fun actionCacheStorageLimit(o: String, n: String, force: Boolean = false) = actionGet<ActionCacheStorageLimit>(o, n, ActionRequest("GET", "/actions/cache/storage-limit"), force)
    suspend fun updateActionCacheStorageLimit(o: String, n: String, gb: Int) = actionWrite(o, n, ActionsRequests.cacheStorage(gb))

    // ---------------- 洞察 Insights（官方 App 不提供） ----------------
    suspend fun views(o: String, n: String, force: Boolean) = Api.get<Traffic>("${r(o, n)}/traffic/views", force)
    suspend fun clones(o: String, n: String, force: Boolean) = Api.get<Traffic>("${r(o, n)}/traffic/clones", force)
    suspend fun referrers(o: String, n: String, force: Boolean) = Api.get<List<Referrer>>("${r(o, n)}/traffic/popular/referrers", force)
    suspend fun popularPaths(o: String, n: String, force: Boolean) = Api.get<List<PopularPath>>("${r(o, n)}/traffic/popular/paths", force)

    /** 统计接口在首次计算时返回 202，需要稍后重试 */
    suspend fun commitActivity(o: String, n: String, force: Boolean): List<WeekActivity> {
        repeat(4) { attempt ->
            val resp = Api.call("GET", "${r(o, n)}/stats/commit_activity", force = force || attempt > 0)
            if (resp.code == 200) return Api.json.decodeFromString(ListSerializer(WeekActivity.serializer()), resp.body)
            if (resp.code != 202) Api.ensureOk(resp)
            delay(1500L * (attempt + 1))
        }
        return emptyList()
    }

    // ---------------- 仓库管理 ----------------
    suspend fun collaborators(o: String, n: String, force: Boolean) = Api.get<List<User>>("${r(o, n)}/collaborators?per_page=100", force)
    suspend fun addCollaborator(o: String, n: String, login: String, permission: String? = null) =
        Api.exec(
            "PUT",
            "${r(o, n)}/collaborators/${Api.encodeSegment(login)}",
            collaboratorInvitePayload(permission),
        ).also { RepoWrite.changed(o, n) }
    suspend fun removeCollaborator(o: String, n: String, login: String) =
        Api.exec("DELETE", "${r(o, n)}/collaborators/${Api.encodeSegment(login)}").also { RepoWrite.changed(o, n) }
    suspend fun pendingInvites(o: String, n: String, force: Boolean, page: Int = 1) =
        Api.get<List<Invitation>>("${r(o, n)}/invitations?per_page=100&page=$page", force)
    suspend fun cancelInvite(o: String, n: String, id: Long) =
        Api.exec("DELETE", "${r(o, n)}/invitations/$id").also { RepoWrite.changed(o, n) }
    suspend fun updateRepo(o: String, n: String, patch: JsonObject, headers: Map<String, String> = emptyMap()) =
        Api.send<Repo>("PATCH", r(o, n), patch, headers = headers).also {
            RepoWrite.changed(o, n)
            RepoWrite.reposChanged()
        }
    suspend fun setTopics(o: String, n: String, topics: List<String>) {
        Api.exec("PUT", "${r(o, n)}/topics", JsonObject(mapOf("names" to JsonArray(topics.map { JsonPrimitive(it) }))))
        RepoWrite.changed(o, n)
        RepoWrite.reposChanged()
    }
    suspend fun deleteRepo(o: String, n: String) {
        Api.exec("DELETE", r(o, n))
        RepoWrite.changed(o, n)
        val kinds = listOf(RepoWrite.CODE, RepoWrite.REPOS, RepoWrite.DISCUSSIONS, RepoWrite.ISSUES, RepoWrite.STARS, RepoWrite.ACTIONS)
        BrowseCache.invalidate(*kinds.map { repoGroup(o, n, it) }.toTypedArray())
        RepoWrite.reposChanged()
    }
    /**
     * 新建仓库。[gitignore] 为 .gitignore 模板名（如 Android），[license] 为许可证 key（如 mit）；
     * 选了任一模板时 GitHub 会用它们生成第一个提交。
     */
    suspend fun createRepo(
        org: String?, name: String, desc: String, private: Boolean, autoInit: Boolean,
        gitignore: String? = null, license: String? = null,
        headers: Map<String, String> = emptyMap(),
    ) =
        Api.send<Repo>("POST", if (org == null) "/user/repos" else "/orgs/$org/repos", buildJsonObject {
            put("name", name)
            put("description", desc)
            put("private", private)
            put("auto_init", autoInit)
            gitignore?.takeIf { it.isNotBlank() }?.let { put("gitignore_template", it) }
            license?.takeIf { it.isNotBlank() }?.let { put("license_template", it) }
        }, headers = headers).also { RepoWrite.reposChanged() }

    /** 新建仓库可选的 .gitignore 模板名 */
    suspend fun gitignoreTemplates(force: Boolean = false): List<String> = Api.get("/gitignore/templates", force)

    /** 新建仓库可选的许可证（常用的开源许可证） */
    suspend fun licenses(force: Boolean = false): List<License> = Api.get("/licenses", force)

    // ---------------- 通知 ----------------
    suspend fun notifications(all: Boolean, participating: Boolean, page: Int, force: Boolean) =
        Api.get<List<Notification>>("/notifications?all=$all&participating=$participating&per_page=$PER&page=$page", force)
    suspend fun markRead(id: String) {
        Api.exec("PATCH", "/notifications/threads/$id")
        RepoWrite.invalidateNotifications()
    }
    suspend fun markDone(id: String) {
        Api.exec("DELETE", "/notifications/threads/$id")
        RepoWrite.invalidateNotifications()
    }
    suspend fun markAllRead() {
        Api.exec("PUT", "/notifications", buildJsonObject { put("read", true) })
        RepoWrite.invalidateNotifications()
    }
    /** 取消订阅线程：之后不再收到该会话的通知，直到再次评论或被 @ */
    suspend fun unsubscribeThread(id: String) {
        Api.exec("DELETE", "/notifications/threads/$id/subscription")
        RepoWrite.invalidateNotifications()
    }

    // ---------------- 动态 ----------------
    suspend fun received(login: String, page: Int, force: Boolean) = Api.get<List<Event>>("/users/$login/received_events?per_page=$PER&page=$page", force)

    /**
     * 最近推送（按最近活跃分支 + 提交历史还原）：
     * - 未显式传入 [branches] 时，先结合 `/repos/{o}/{n}/activity` 与默认分支确定真正最近推送过的分支，
     *   避免 `/branches` 按字母序返回导致旧分支（如 `134_0_...`）把 `master` / `pages` 挤掉；
     * - 再并行读取最近活跃分支的提交，按作者与时间窗口合并为推送记录，并补齐 `/activity` 的推送时间。
     */
    suspend fun commitPushes(
        o: String, n: String, force: Boolean,
        branches: List<Branch>? = null,
        perBranch: Int = MAX_COMMITS_PER_BRANCH,
        limit: Int = PUSH_PAGE,
    ): Pair<List<CommitPush>, List<Branch>> {
        val generation = Session.generation
        fun checkAccount() {
            if (generation != Session.generation) throw CancellationException("Account changed")
        }
        val discovered = if (branches == null) discoverRecentBranches(o, n, force, generation) else null
        val list = branches ?: discovered!!.branches
        val activityTimes = discovered?.activityTimes.orEmpty()
        val priorityCount = if (discovered != null) discovered.priorityCount else 1
        val branchPageSize = if (discovered != null) minOf(perBranch, maxOf(limit, PUSH_PAGE)) else perBranch
        val out = mutableListOf<CommitPush>()
        suspend fun history(branch: Branch): List<CommitPush> {
            checkAccount()
            val commits = try {
                Api.get<List<Commit>>("${r(o, n)}/commits?sha=${Api.q(branch.name)}&per_page=$branchPageSize&page=1", force)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                return emptyList()
            }
            return splitPushes("refs/heads/${branch.name}", commits)
        }
        // 自动发现模式下先并行读完最近活跃的几个分支，确保跨分支最新推送都能参与排序；
        // 显式传入分支列表时保留首分支优先、满页即停的行为。
        var index = 0
        while (index < list.size && (index < priorityCount || out.size < limit)) {
            val remainingPriority = (priorityCount - index).coerceAtLeast(0)
            val width = when {
                Api.prefetchLimited() -> 1
                remainingPriority > 1 -> minOf(3, remainingPriority)
                index == 0 -> 1
                else -> minOf(3, (limit - out.size).coerceAtLeast(1))
            }
            val end = minOf(list.size, index + width)
            if (end == index + 1) out += history(list[index])
            else coroutineScope {
                val reads = (index until end).map { async { history(list[it]) } }
                for ((offset, read) in reads.withIndex()) {
                    val mustKeep = index + offset < priorityCount
                    if (!mustKeep && out.size >= limit) read.cancel() else out += read.await()
                }
            }
            index = end
        }
        checkAccount()
        val enriched = applyActivityPushTimes(out, activityTimes)
        return enriched.sortedByDescending { it.at }.take(limit) to list
    }

    private data class DiscoveredBranches(
        val branches: List<Branch>,
        val priorityCount: Int,
        val activityTimes: Map<Pair<String, String>, String>,
    )

    /** 结合 `/activity`、默认分支与 `/branches` 排好真正最近活跃的分支顺序，避免字母序旧分支占满首屏。 */
    private suspend fun discoverRecentBranches(o: String, n: String, force: Boolean, generation: Int): DiscoveredBranches = coroutineScope {
        val activityDeferred = async {
            try {
                RepositoryActivity.page(ActivityFilter().path(o, n, null), null, force).first
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                emptyList()
            }
        }
        val repoDeferred = async {
            try {
                repo(o, n, force)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
        }
        val branchesDeferred = async {
            try {
                branches(o, n, 1, force)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                emptyList()
            }
        }
        val activity = activityDeferred.await()
        val repoInfo = repoDeferred.await()
        val restBranches = branchesDeferred.await()
        if (generation != Session.generation) throw CancellationException("Account changed")
        val ordered = recentBranchOrder(activity, repoInfo?.defaultBranch, restBranches, MAX_BRANCHES)
        val activeOnly = recentBranchOrder(activity, repoInfo?.defaultBranch, emptyList(), maxBranches = 5)
        val priorityCount = activeOnly.size.coerceIn(1, ordered.size.coerceAtLeast(1))
        DiscoveredBranches(ordered, priorityCount, activityPushTimes(activity))
    }

    suspend fun userEvents(login: String, page: Int, force: Boolean) = Api.get<List<Event>>("/users/$login/events?per_page=$PER&page=$page", force)

    /** 组织活动流：比用户 received_events 更准确地覆盖组织仓库的 push、Issue、PR 和 release。 */
    suspend fun orgEvents(login: String, org: String, page: Int, force: Boolean) =
        Api.get<List<Event>>("/users/${Api.encodePath(login)}/events/orgs/${Api.encodePath(org)}?per_page=$PER&page=$page", force)

    suspend fun organizationEvents(login: String, orgs: List<String>, force: Boolean): List<Event> {
        return readOrganizations(orgs, parallelism = 3) { org -> orgEvents(login, org, 1, force) }
            .flatten().sortedByDescending { it.createdAt ?: "" }
    }

    // ---------------- 搜索 ----------------
    suspend fun searchRepos(q: String, sort: String?, page: Int, force: Boolean = false, perPage: Int = PER) = Api.get<SearchResult<Repo>>(
        "/search/repositories?q=${Api.q(q)}&per_page=$perPage&page=$page" + (sort?.let { "&sort=$it" } ?: ""),
        force,
    ).also { it.items.track() }
    private const val USER_NODES_QUERY = """
        query MobileGHUserSearchEnrich(${'$'}ids: [ID!]!) {
          nodes(ids: ${'$'}ids) {
            __typename
            ... on User {
              id login name bio location company createdAt updatedAt
              followers { totalCount }
              following { totalCount }
              repositories(privacy: PUBLIC) { totalCount }
            }
            ... on Organization {
              id login name description location createdAt updatedAt
              repositories(privacy: PUBLIC) { totalCount }
            }
          }
        }
    """

    internal fun mergeEnrichedUsers(base: List<User>, nodes: JsonArray): List<User> {
        val byNodeId = HashMap<String, JsonObject>(nodes.size)
        val byLogin = HashMap<String, JsonObject>(nodes.size)
        for (el in nodes) {
            val obj = el as? JsonObject ?: continue
            obj["id"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }?.let { byNodeId[it] = obj }
            obj["login"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }?.let { byLogin[it.lowercase()] = obj }
        }
        return base.map { u ->
            val obj = u.nodeId?.let { byNodeId[it] } ?: byLogin[u.login.lowercase()] ?: return@map u
            val isOrg = obj["__typename"]?.jsonPrimitive?.contentOrNull == "Organization"
            u.copy(
                nodeId = u.nodeId ?: obj["id"]?.jsonPrimitive?.contentOrNull,
                type = if (isOrg) "Organization" else u.type,
                name = obj["name"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: u.name,
                bio = obj["bio"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: u.bio,
                description = obj["description"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: u.description,
                location = obj["location"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: u.location,
                company = obj["company"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: u.company,
                createdAt = obj["createdAt"]?.jsonPrimitive?.contentOrNull ?: u.createdAt,
                updatedAt = obj["updatedAt"]?.jsonPrimitive?.contentOrNull ?: u.updatedAt,
                followers = (obj["followers"] as? JsonObject)?.get("totalCount")?.jsonPrimitive?.intOrNull ?: u.followers,
                following = (obj["following"] as? JsonObject)?.get("totalCount")?.jsonPrimitive?.intOrNull ?: u.following,
                publicRepos = (obj["repositories"] as? JsonObject)?.get("totalCount")?.jsonPrimitive?.intOrNull ?: u.publicRepos,
            )
        }
    }

    suspend fun searchUsers(q: String, page: Int, force: Boolean = false): SearchResult<User> {
        val result = Api.get<SearchResult<User>>("/search/users?q=${Api.q(q)}&per_page=$PER&page=$page", force)
        if (Session.token == null || result.items.isEmpty()) return result
        val ids = result.items.mapNotNull { it.nodeId?.takeIf(String::isNotBlank) }
        if (ids.isEmpty()) return result
        val enriched = runCatching {
            val data = Api.graphql(USER_NODES_QUERY, mapOf("ids" to JsonArray(ids.map(::JsonPrimitive))), force)
            val nodes = data["nodes"] as? JsonArray ?: return@runCatching result.items
            mergeEnrichedUsers(result.items, nodes)
        }.getOrElse { result.items }
        return result.copy(items = enriched)
    }
    suspend fun searchIssues(q: String, page: Int, sort: String? = null, order: String? = null, force: Boolean = false) =
        Api.get<SearchResult<Issue>>(
            "/search/issues?q=${Api.q(q)}&per_page=$PER&page=$page&advanced_search=true" +
                (sort?.let { "&sort=$it" } ?: "") + (order?.let { "&order=$it" } ?: ""),
            force,
        )

    // ---------------- Gist ----------------
    suspend fun gists(login: String?, page: Int, force: Boolean) = Api.get<List<Gist>>((if (login == null) "/gists" else "/users/$login/gists") + "?per_page=$PER&page=$page", force)
    suspend fun publicGists(page: Int, force: Boolean) = Api.get<List<Gist>>("/gists/public?per_page=$PER&page=$page", force)
    suspend fun starredGists(page: Int, force: Boolean) = Api.get<List<Gist>>("/gists/starred?per_page=$PER&page=$page", force)
    suspend fun gist(id: String, force: Boolean) = Api.get<Gist>("/gists/$id", force)
    suspend fun gistCommits(id: String, force: Boolean, page: Int = 1) = Api.get<List<JsonObject>>("/gists/$id/commits?per_page=$PER&page=$page", force)
    suspend fun gistForks(id: String, force: Boolean, page: Int = 1) = Api.get<List<Gist>>("/gists/$id/forks?per_page=$PER&page=$page", force)

    /** 新建 / 编辑 Gist；请求体由 [gistCreatePayload] / [gistPatchPayload] 构造 */
    suspend fun createGist(payload: JsonObject) = Api.send<Gist>("POST", "/gists", payload).also { RepoWrite.invalidateGists() }
    suspend fun editGist(id: String, payload: JsonObject) = Api.send<Gist>("PATCH", "/gists/$id", payload).also { RepoWrite.invalidateGists() }
    suspend fun deleteGist(id: String) {
        Api.exec("DELETE", "/gists/$id")
        RepoWrite.invalidateGists()
    }

    suspend fun isGistStarred(id: String) = Api.exists("/gists/$id/star")
    suspend fun starGist(id: String, on: Boolean) {
        Api.exec(if (on) "PUT" else "DELETE", "/gists/$id/star")
        RepoWrite.invalidateGists()
    }

    suspend fun forkGist(id: String) = Api.send<Gist>("POST", "/gists/$id/forks").also { RepoWrite.invalidateGists() }

    suspend fun gistComments(id: String, force: Boolean, page: Int = 1): List<Comment> =
        Api.get("/gists/$id/comments?per_page=$COMMENT_PAGE_SIZE&page=$page", force, Api.FULL)

    suspend fun addGistComment(id: String, body: String) =
        Api.send<Comment>("POST", "/gists/$id/comments", buildJsonObject { put("body", body) }, headers = mapOf("Accept" to Api.FULL)).also { RepoWrite.invalidateGists() }

    suspend fun editGistComment(id: String, commentId: Long, body: String) =
        Api.send<Comment>("PATCH", "/gists/$id/comments/$commentId", buildJsonObject { put("body", body) }, headers = mapOf("Accept" to Api.FULL)).also { RepoWrite.invalidateGists() }

    suspend fun deleteGistComment(id: String, commentId: Long) {
        Api.exec("DELETE", "/gists/$id/comments/$commentId")
        RepoWrite.invalidateGists()
    }

    suspend fun rateLimit() = Api.get<RateLimit>("/rate_limit", force = true)

    /** 读取本月详细按日期与仓库拆分的计费条目（Enhanced Billing API）。 */
    suspend fun billingUsageDetail(login: String, force: Boolean = false): List<BillingUsageItem> {
        val enc = Api.encodePath(login)
        val headers = mapOf("X-GitHub-Api-Version" to "2026-03-10")
        return Api.get<BillingUsageReport>("/users/$enc/settings/billing/usage", force, headers = headers).usageItems
    }

    /** 读取当前用户的 Actions 分钟数、共享存储与 Packages 流量配额；优先使用新版计费 API，回退到网页端提取或提示连接网页会话。 */
    suspend fun billingUsage(login: String, force: Boolean = false): BillingUsage = coroutineScope {
        val enc = Api.encodePath(login)
        val generation = Session.generation
        val plan = async { runCatching { viewer(false).plan?.name }.getOrNull() }
        val apiHeaders = mapOf("X-GitHub-Api-Version" to "2026-03-10")

        // 1. 新版 Enhanced Billing REST API（需要 Plan:read 权限）
        val summaryRes = runCatching {
            Api.get<BillingUsageReport>("/users/$enc/settings/billing/usage/summary", force, headers = apiHeaders)
        }
        summaryRes.getOrNull()?.let { report ->
            return@coroutineScope BillingUsage.fromEnhancedReport(report, plan.await())
        }

        // 2. 仅当新版端点返回 404（未迁移账号）时尝试旧版 v3 计费端点
        val summaryErr = summaryRes.exceptionOrNull()
        if (summaryErr is ApiException && summaryErr.code == 404) {
            val a = async { runCatching { Api.get<ActionsBilling>("/users/$enc/settings/billing/actions", force) } }
            val s = async { runCatching { Api.get<SharedStorageBilling>("/users/$enc/settings/billing/shared-storage", force) } }
            val p = async { runCatching { Api.get<PackagesBilling>("/users/$enc/settings/billing/packages", force) } }
            val ar = a.await()
            val sr = s.await()
            val pr = p.await()
            if (ar.isSuccess || sr.isSuccess || pr.isSuccess) {
                return@coroutineScope BillingUsage(ar.getOrNull(), sr.getOrNull(), pr.getOrNull())
            }
        }

        // 3. REST 不可用时（如 410 已迁移或 OAuth 缺少 Plan:read），改用已登录的 GitHub 网页会话读取
        if (summaryErr !is ApiException || summaryErr.code !in listOf(401, 403, 404, 410)) {
            throw checkNotNull(summaryErr)
        }
        if (generation != Session.generation || !login.equals(Session.login, true)) {
            throw kotlinx.coroutines.CancellationException("Account changed")
        }
        try {
            val webUsage = BillingWebReader.fetchFromWeb(plan.await())
            if (webUsage != null) return@coroutineScope webUsage
            if (GitHubSession.header() != null) return@coroutineScope BillingUsage(needsWebExtract = true)
        } catch (_: WebSessionMissing) {
            // The server redirected this session to sign-in.
        }
        BillingUsage(needsWebSession = true)
    }

    // ---------------- GraphQL：贡献热力图 / 置顶仓库 ----------------
    private const val CONTRIB_Q = """
        query(${'$'}login: String!, ${'$'}from: DateTime, ${'$'}to: DateTime) {
          user(login: ${'$'}login) {
            contributionsCollection(from: ${'$'}from, to: ${'$'}to) {
              contributionYears
              totalCommitContributions
              totalIssueContributions
              totalPullRequestContributions
              totalPullRequestReviewContributions
              totalRepositoryContributions
              restrictedContributionsCount
              contributionCalendar {
                totalContributions
                weeks { contributionDays { date contributionCount contributionLevel weekday } }
              }
              commitContributionsByRepository(maxRepositories: 10) {
                repository { nameWithOwner isPrivate }
                contributions { totalCount }
              }
            }
          }
        }"""

    /** year == null 表示最近一年（与 GitHub 个人主页一致） */
    suspend fun contributions(login: String, year: Int?): Contributions {
        if (year != null) return contributionsRange(login, "$year-01-01", "$year-12-31")
        val result = readContributions(mapOf("login" to login))
        // 自己最近一年的数据同步给桌面贡献图小组件
        if (login.equals(Session.login, true)) WidgetStore.saveContributions(login, result.contributionCalendar)
        return result
    }

    /** 查询指定时间范围内的贡献详情（如单日、单周），返回具体的提交、PR、Review、Issue 等分类构成和仓库分布 */
    suspend fun contributionsRange(login: String, fromDate: String, toDate: String): Contributions =
        readContributions(mapOf(
            "login" to login,
            "from" to "${fromDate}T00:00:00Z",
            "to" to "${toDate}T23:59:59Z",
        ))

    private suspend fun readContributions(vars: Map<String, String>): Contributions {
        val data = Api.graphql(CONTRIB_Q, vars)
        val c = data.obj("user")?.get("contributionsCollection") ?: throw ApiException(404, tr("用户不存在"))
        return Api.plain.decodeFromJsonElement(c)
    }

    private const val PINNED_Q = """
        query(${'$'}login: String!) {
          repositoryOwner(login: ${'$'}login) {
            ... on ProfileOwner {
              pinnedItems(first: 6, types: [REPOSITORY]) {
                nodes { __typename ... on Repository { id name owner { login avatarUrl } description stargazerCount forkCount isPrivate primaryLanguage { name color } } }
              }
            }
          }
        }"""

    internal const val SHOWCASE_FIELDS = """
        itemShowcase {
          hasPinnedItems
          items(first: 6) {
            nodes { __typename ... on Repository { id name owner { login avatarUrl } description stargazerCount forkCount isPrivate primaryLanguage { name color } } }
          }
        }"""

    private const val PROFILE_SHOWCASE_Q = """
        query(${'$'}login: String!) {
          repositoryOwner(login: ${'$'}login) {
            ... on ProfileOwner { $SHOWCASE_FIELDS }
          }
        }"""

    internal fun parseShowcase(data: JsonObject): ProfileShowcase =
        parseOwnerShowcase(data.obj("repositoryOwner")) ?: ProfileShowcase()

    internal fun parseOwnerShowcase(owner: JsonObject?): ProfileShowcase? {
        val showcase = owner.obj("itemShowcase") ?: return null
        val hasPinned = showcase.bool("hasPinnedItems") == true
        val nodes = showcase.obj("items")?.arr("nodes") ?: return ProfileShowcase(hasPinnedItems = hasPinned)
        val repos = nodes.objects().mapNotNull { node ->
            val typename = node.str("__typename")
            if (typename != null && typename != "Repository") return@mapNotNull null
            if (node.str("name").isNullOrBlank()) return@mapNotNull null
            runCatching { Api.plain.decodeFromJsonElement<PinnedRepo>(node) }.getOrNull()
        }
        return ProfileShowcase(hasPinnedItems = hasPinned, items = repos)
    }

    suspend fun profileShowcase(login: String, force: Boolean = false): ProfileShowcase =
        parseShowcase(Api.graphql(PROFILE_SHOWCASE_Q, mapOf("login" to login), force = force))

    suspend fun pinned(login: String, force: Boolean = false): List<PinnedRepo> {
        val nodes = Api.graphql(PINNED_Q, mapOf("login" to login), force = force).obj("repositoryOwner").obj("pinnedItems").arr("nodes") ?: return emptyList()
        return nodes.objects().mapNotNull { node ->
            val typename = node.str("__typename")
            if (typename != null && typename != "Repository") return@mapNotNull null
            runCatching { Api.plain.decodeFromJsonElement<PinnedRepo>(node) }.getOrNull()
        }
    }

    /** 与官方 App 不同，这里可以直接看到 Token 所拥有的全部 scope */
    suspend fun tokenScopes(): String? = Api.call("GET", "/user", force = true).headers["x-oauth-scopes"]
}

/** 个人仓库协作者仅支持默认写入权限，不可传 pull/triage/maintain/admin（GitHub 返回 422）；组织仓库支持精细权限。 */
internal fun collaboratorInvitePayload(permission: String?): JsonObject? =
    permission?.trim()?.takeIf { it.isNotEmpty() }?.let { buildJsonObject { put("permission", it) } }

/** 解析 PR 审查者分页响应：首页先返回精确总人数（latestReviews + 未重复的 reviewRequests），后续页按游标增量追加。 */
internal fun parsePullReviewerPage(pr: JsonObject, includeRequests: Boolean): PullReviewerPage {
    val prAuthor = pr.obj("author")?.str("login")
    val latestReviews = pr.obj("latestReviews")
    val latestCount = latestReviews?.int("totalCount") ?: 0
    val pageInfo = latestReviews?.obj("pageInfo")
    val hasNext = pageInfo?.bool("hasNextPage") == true
    val endCursor = pageInfo?.str("endCursor")?.takeIf { hasNext && it.isNotBlank() }
    val byLogin = LinkedHashMap<String, PullReviewer>()
    var excludedAuthorInReviews = false
    latestReviews?.arr("nodes")?.objects().orEmpty().forEach { node ->
        val state = node.str("state")?.takeIf { it.isNotBlank() } ?: return@forEach
        if (state == "PENDING") return@forEach
        val author = node.obj("author") ?: return@forEach
        val login = author.str("login")?.takeIf { it.isNotBlank() } ?: return@forEach
        if (prAuthor != null && login.equals(prAuthor, true)) {
            excludedAuthorInReviews = true
            return@forEach
        }
        byLogin[login.lowercase()] = PullReviewer(User(login = login, avatarUrl = author.str("avatarUrl").orEmpty()), state)
    }
    var unreviewedRequests = 0
    if (includeRequests) {
        val requests = pr.obj("reviewRequests")
        requests?.arr("nodes")?.objects().orEmpty().forEach { node ->
            val req = node.obj("requestedReviewer") ?: return@forEach
            val login = req.str("login")?.takeIf { it.isNotBlank() } ?: return@forEach
            if (prAuthor != null && login.equals(prAuthor, true)) return@forEach
            val key = login.lowercase()
            if (key !in byLogin) unreviewedRequests++
            byLogin[key] = PullReviewer(User(login = login, avatarUrl = req.str("avatarUrl").orEmpty()), null)
        }
    }
    val adjustedLatest = (latestCount - if (excludedAuthorInReviews) 1 else 0).coerceAtLeast(0)
    val total = if (includeRequests && !hasNext) byLogin.size
    else maxOf(adjustedLatest + unreviewedRequests, byLogin.size)
    return PullReviewerPage(byLogin.values.toList(), total, hasNext, endCursor)
}

/** 列表接口的总数（per_page=1 时）：Link 头里 rel="last" 的页码就是总数；没有 Link 头时只可能是 0 或 1 条。纯函数，便于单测。 */
internal fun listTotal(linkHeader: String?, body: String): Int {
    val last = linkHeader?.let { Regex("[?&]page=(\\d+)[^>]*>;\\s*rel=\"last\"").find(it) }
    return last?.groupValues?.get(1)?.toIntOrNull() ?: if (body.isBlank() || body.trim() == "[]") 0 else 1
}
