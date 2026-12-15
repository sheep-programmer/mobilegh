package com.mobilegh.data

import com.mobilegh.i18n.tr
import kotlinx.serialization.Serializable

@Serializable
internal data class TopicHit(
    val name: String,
    val displayName: String? = null,
    val shortDescription: String? = null,
    val featured: Boolean = false,
)

@Serializable
internal data class DiscussionHit(
    val owner: String, val repo: String, val number: Int, val title: String,
    val author: String?, val category: String?, val answered: Boolean, val updated: String?, val comments: Int,
)

internal object Discovery {
    suspend fun commits(query: String, page: Int, sort: String?, force: Boolean): SearchResult<Commit> =
        Api.get("/search/commits?q=${Api.q(query)}&per_page=${GitHub.PER}&page=$page" +
            (sort?.let { "&sort=$it&order=desc" } ?: ""), force)

    suspend fun topics(query: String, page: Int, force: Boolean): SearchResult<TopicHit> =
        Api.get("/search/topics?q=${Api.q(query)}&per_page=${GitHub.PER}&page=$page", force)

    suspend fun discussions(query: String, after: String?, force: Boolean): DiscussionPage<DiscussionHit> {
        val result = Api.graphql(
            "query FindDiscussions(\$query: String!, \$after: String) { " +
                "search(type:DISCUSSION, query:\$query, first:30, after:\$after) { " +
                "discussionCount pageInfo { hasNextPage endCursor } nodes { ... on Discussion { " +
                "number title updatedAt isAnswered author { login } category { name } comments { totalCount } " +
                "repository { name owner { login } } } } } }",
            mapOf("query" to query, "after" to after), force,
        ).obj("search") ?: throw ApiException(400, tr("GraphQL 错误"))
        val items = result.arr("nodes")?.objects().orEmpty().mapNotNull { node ->
            val repo = node.obj("repository") ?: return@mapNotNull null
            DiscussionHit(
                repo.obj("owner").str("login") ?: return@mapNotNull null, repo.str("name") ?: return@mapNotNull null,
                node.int("number") ?: return@mapNotNull null, node.str("title") ?: return@mapNotNull null,
                node.obj("author").str("login"), node.obj("category").str("name"), node.bool("isAnswered") == true,
                node.str("updatedAt"), node.obj("comments").int("totalCount") ?: 0,
            )
        }
        val info = result.obj("pageInfo")
        val next = info.str("endCursor")?.takeIf { it != after && info?.bool("hasNextPage") == true }
        return DiscussionPage(items = items, endCursor = next, hasNextPage = next != null, totalCount = result.int("discussionCount") ?: 0)
    }
}
