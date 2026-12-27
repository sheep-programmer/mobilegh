package com.mobilegh.data

import com.mobilegh.i18n.tr
import kotlinx.serialization.json.JsonObject

/** 一页 Star 记录。[nextCursor] 为空表示已经到底。 */
data class StarFeedPage(val items: List<StarFeedItem>, val nextCursor: String?, val truncated: Boolean)

/** 仓库和它被 Star 的时间：官方星标边自带 starredAt，不需要自己推算。 */
data class StarFeedItem(val repo: Repo, val starredAt: String)

class StarFeedClient internal constructor(
    activeAccount: () -> StarListAccount?,
    request: suspend (StarListAccount, String, JsonObject) -> JsonObject,
) {
    private val client = StarredReposClient(activeAccount, request)

    companion object {
        const val PAGE_SIZE = StarredReposClient.PAGE_SIZE
        private const val FIRST_PAGE_SIZE = 20

        internal fun query(): String = "query MobileGHStarFeed(\$login:String!,\$first:Int!,\$after:String,\$order:StarOrder) {" +
            " viewer { login }" +
            " repositoryOwner(login:\$login) { __typename ... on User { login starredRepositories(first:\$first, after:\$after, orderBy:\$order) {" +
            " isOverLimit pageInfo { hasNextPage endCursor } edges { starredAt node { ${StarredReposClient.NODE_FIELDS} } } } } } }"
    }

    suspend fun page(
        account: StarListAccount,
        login: String,
        cursor: String? = null,
        direction: String = "DESC",
    ): StarFeedPage {
        // 首屏只请求几屏内容，后续用服务端游标继续，不按固定偏移量跳过仓库。
        val connection = client.connection(account, login, cursor, direction, query(),
            first = if (cursor == null) FIRST_PAGE_SIZE else PAGE_SIZE)
        val items = connection.data.arr("edges").orEmpty().mapNotNull { edge ->
            val repo = edge.obj("node") ?: return@mapNotNull null
            StarFeedItem(client.parseRepo(repo), edge.str("starredAt").orEmpty())
        }
        return StarFeedPage(items, connection.nextCursor, connection.truncated)
    }
}

object StarFeed {
    private val client = StarFeedClient(StarListAccount::current) { _, query, variables -> Api.graphql(query, variables) }

    suspend fun page(login: String, cursor: String? = null, direction: String = "DESC"): StarFeedPage {
        val account = StarListAccount.current() ?: throw ApiException(401, tr("请先登录 GitHub，再按 Star 时间排序"))
        return client.page(account, login, cursor, direction)
    }
}
