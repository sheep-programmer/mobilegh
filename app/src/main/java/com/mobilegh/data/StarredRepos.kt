package com.mobilegh.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import com.mobilegh.i18n.tr
import com.mobilegh.i18n.trf

/** 星标页的一页结果。[truncated] 对应 GitHub 的 isOverLimit：Star 太多时服务端只返回一部分。 */
data class StarredPage(val repos: List<Repo>, val nextCursor: String?, val truncated: Boolean)

internal class StarConnection(val data: JsonObject?, val nextCursor: String?, val truncated: Boolean)

/** 服务端不接受 `starredRepositories(query:)` 时抛出；界面随即改为只过滤已加载的 Star。 */
class StarSearchUnavailable : Exception(tr("这个账号无法在 GitHub 上搜索已加星标的仓库"))

/**
 * 官方客户端的星标查询：`starredRepositories(query:, orderBy: {field: STARRED_AT, direction:})`，游标分页。
 * 公开 schema 里这个连接只有 STARRED_AT 一种字段，方向可选 ASC/DESC；按更新时间排则由 REST 承担。
 */
class StarredReposClient internal constructor(
    private val activeAccount: () -> StarListAccount?,
    private val request: suspend (StarListAccount, String, JsonObject) -> JsonObject,
) {
    companion object {
        const val PAGE_SIZE = 100
        const val MAX_QUERY = 256
        internal const val NODE_FIELDS = "id databaseId name nameWithOwner isPrivate isFork isArchived description " +
            "stargazerCount forkCount primaryLanguage { name } pushedAt updatedAt owner { __typename login avatarUrl }"
        private const val SEARCH = "query MobileGHStarredRepositories(\$login:String!,\$query:String,\$first:Int!,\$after:String,\$order:StarOrder) {" +
            " viewer { login }" +
            " repositoryOwner(login:\$login) { __typename ... on User {" +
            " starredRepositories(first:\$first, after:\$after, query:\$query, orderBy:\$order) {" +
            " isOverLimit pageInfo { hasNextPage endCursor } nodes { $NODE_FIELDS } } } } }"
        private val LOGIN = Regex("[A-Za-z0-9-]{1,39}")
        private val QUERY_ARG = Regex("""(unknown argument|doesn't accept argument|does not accept argument)[^\n]*query""", RegexOption.IGNORE_CASE)

        /** GraphQL 的校验错误长这样：Field 'starredRepositories' doesn't accept argument 'query'. */
        internal fun queryRejected(message: String?): Boolean {
            val text = message ?: return false
            if (!text.contains("starredRepositories", true)) return false
            return QUERY_ARG.containsMatchIn(text) || (text.contains("query", true) && text.contains("argument", true))
        }
    }

    private fun checkAccount(account: StarListAccount) {
        check(account.matches(activeAccount())) {
            tr("账号已切换或退出，请重新打开 Star 页")
        }
    }

    /**
     * 一页星标仓库；[query] 为空表示浏览全部 Star，否则交给 GitHub 做服务端搜索。
     * [direction] 是 Star 时间的排序方向（ASC 最早在前 / DESC 最近在前），只影响顺序不影响过滤。
     */
    suspend fun page(
        account: StarListAccount,
        login: String,
        query: String = "",
        cursor: String? = null,
        direction: String = "DESC",
    ): StarredPage {
        val keyword = query.trim()
        require(keyword.length <= MAX_QUERY) { trf("搜索关键词最多 {0} 个字符", MAX_QUERY) }
        val connection = try {
            connection(account, login, cursor, direction, SEARCH, keyword)
        } catch (failure: ApiException) {
            if (keyword.isNotEmpty() && queryRejected(failure.message)) throw StarSearchUnavailable() else throw failure
        }
        val repos = connection.data.arr("nodes").orEmpty().mapNotNull { (it as? JsonObject)?.let(::parseRepo) }
        return StarredPage(repos, connection.nextCursor, connection.truncated)
    }

    internal suspend fun connection(
        account: StarListAccount,
        login: String,
        cursor: String?,
        direction: String,
        query: String,
        keyword: String? = null,
        first: Int = PAGE_SIZE,
    ): StarConnection {
        require(first in 1..PAGE_SIZE)
        require(LOGIN.matches(login)) { tr("无效的 GitHub 用户名") }
        require(direction == "ASC" || direction == "DESC") { tr("无效的排序方向") }
        checkAccount(account)
        val data = request(account, query, buildJsonObject {
            put("login", login)
            if (keyword != null) put("query", if (keyword.isEmpty()) JsonNull else JsonPrimitive(keyword))
            put("first", first)
            put("after", cursor?.let(::JsonPrimitive) ?: JsonNull)
            put("order", buildJsonObject { put("field", "STARRED_AT"); put("direction", direction) })
        })
        checkAccount(account)
        val viewer = data.obj("viewer") ?: error(tr("无法确认当前登录的 GitHub 账号，请重新登录"))
        require(viewer.str("login").equals(account.login, true)) { tr("Star 列表属于其他账号，请检查所选账号") }
        val owner = data.obj("repositoryOwner") ?: error(trf("无法获取 GitHub 账号 {0} 的信息", login))
        // 组织不能 Star；返回空页而不是报错，页面仍能显示“没有 Star 任何仓库”
        if (owner.str("__typename") != "User") return StarConnection(null, null, false)
        if (keyword == null || "login" in owner) {
            require(owner.str("login").equals(login, true)) { tr("Star 列表属于其他账号，请检查所选账号") }
        }
        val connection = owner.obj("starredRepositories") ?: error(tr("暂时无法加载 Star 列表，请稍后再试"))
        val info = connection.requiredObject("pageInfo")
        val next = if (info.requiredBoolean("hasNextPage")) info.requiredString("endCursor") else null
        return StarConnection(connection, next, connection.bool("isOverLimit") == true)
    }

    internal fun parseRepo(node: JsonObject): Repo {
        val owner = node.requiredObject("owner")
        return Repo(
            id = (node["databaseId"] as? JsonPrimitive)?.longOrNull ?: 0L,
            name = node.requiredString("name"),
            fullName = node.requiredString("nameWithOwner"),
            owner = User(
                login = owner.requiredString("login"),
                avatarUrl = owner.stringOrEmpty("avatarUrl"),
                type = owner.stringOrEmpty("__typename"),
            ),
            isPrivate = node.requiredBoolean("isPrivate"),
            description = node.stringOrEmpty("description").takeIf { it.isNotEmpty() },
            fork = node.bool("isFork") == true,
            archived = node.bool("isArchived") == true,
            language = (node["primaryLanguage"] as? JsonObject)?.stringOrEmpty("name")?.takeIf { it.isNotEmpty() },
            stargazersCount = (node["stargazerCount"] as? JsonPrimitive)?.intOrNull ?: 0,
            forksCount = (node["forkCount"] as? JsonPrimitive)?.intOrNull ?: 0,
            pushedAt = node.stringOrEmpty("pushedAt").takeIf { it.isNotEmpty() },
            updatedAt = node.stringOrEmpty("updatedAt").takeIf { it.isNotEmpty() },
        )
    }
}

private fun JsonObject.requiredObject(name: String) = this[name] as? JsonObject ?: error(trf("Star 列表信息不完整（{0}），请刷新", name))
private fun JsonObject.requiredString(name: String) = (this[name] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
    ?: error(trf("Star 列表信息不完整（{0}），请刷新", name))
private fun JsonObject.stringOrEmpty(name: String) = (this[name] as? JsonPrimitive)?.contentOrNull.orEmpty()
private fun JsonObject.requiredBoolean(name: String) = bool(name)
    ?: error(trf("Star 列表信息不完整（{0}），请刷新", name))

/** 本地过滤：名称、坐标或描述命中即可；空白关键词视为全部命中。 */
internal fun starMatches(repo: Repo, query: String): Boolean {
    val keyword = query.trim()
    if (keyword.isEmpty()) return true
    return repo.fullName.contains(keyword, true) || repo.name.contains(keyword, true) ||
        repo.description?.contains(keyword, true) == true ||
        repo.owner.login.contains(keyword, true)
}

object StarredRepos {
    private val _searchSupported = MutableStateFlow(true)
    private var supportGeneration = -1

    /** 服务端拒绝 query 参数后为 false；Star 页改用本地过滤并提示。 */
    val searchSupported: StateFlow<Boolean> = _searchSupported

    internal var client = StarredReposClient(StarListAccount::current) { _, query, variables -> Api.graphql(query, variables) }

    suspend fun page(login: String, query: String = "", cursor: String? = null, direction: String = "DESC"): StarredPage {
        val account = StarListAccount.current() ?: throw ApiException(401, tr("请先登录 GitHub，再搜索所有已加星标的仓库"))
        return try {
            client.page(account, login, query, cursor, direction)
        } catch (unavailable: StarSearchUnavailable) {
            markSearchUnsupported(account.generation)
            throw unavailable
        }
    }

    @Synchronized
    private fun markSearchUnsupported(generation: Int) {
        if (Session.generation == generation) _searchSupported.value = false
    }

    /** 每个账号只重置一次；页面保留后返回不能抹掉已确认的回退状态。 */
    @Synchronized
    fun resetSupport() {
        if (supportGeneration == Session.generation) return
        supportGeneration = Session.generation
        _searchSupported.value = true
    }
}
