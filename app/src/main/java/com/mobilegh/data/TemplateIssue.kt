package com.mobilegh.data

import com.mobilegh.i18n.tr
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** 让 GitHub 按仓库模板分配标签和负责人。创建后即使详情不完整也不能再次 POST。 */
internal suspend fun createTemplateIssue(
    repositoryId: String,
    templateName: String,
    title: String,
    body: String,
    graphql: suspend (String, Map<String, Any?>) -> JsonObject = { q, vars -> Api.graphqlRoot(q, vars) },
): Issue? {
    val input = buildJsonObject {
        put("repositoryId", repositoryId)
        put("issueTemplate", templateName)
        put("title", title)
        put("body", body)
    }
    val root = graphql(CREATE_TEMPLATE_ISSUE, mapOf("input" to input))
    val payload = root.obj("data").obj("createIssue")
    val issue = payload.obj("issue")
    if (issue == null) {
        val message = root.arr("errors")?.firstOrNull().str("message")
        if (payload == null || message != null) throw ApiException(400, message ?: tr("GraphQL 错误"))
        return null
    }
    val number = issue.int("number")?.takeIf { it > 0 } ?: return null
    fun user(node: JsonObject?) = node.str("login")?.let { User(login = it, avatarUrl = node.str("avatarUrl").orEmpty()) }
    return Issue(
        id = issue.long("databaseId") ?: 0L,
        nodeId = issue.str("id"),
        number = number,
        title = issue.str("title") ?: title,
        body = body,
        user = user(issue.obj("author")),
        htmlUrl = issue.str("url").orEmpty(),
        createdAt = issue.str("createdAt"),
        updatedAt = issue.str("updatedAt"),
        labels = issue.obj("labels").arr("nodes").orEmpty().mapNotNull { node ->
            node.str("name")?.let { Label(name = it, color = node.str("color") ?: "888888") }
        },
        assignees = issue.obj("assignees").arr("nodes").orEmpty().mapNotNull { user(it as? JsonObject) },
    )
}

private const val CREATE_TEMPLATE_ISSUE = """
    mutation CreateTemplateIssue(${'$'}input: CreateIssueInput!) {
      createIssue(input: ${'$'}input) {
        issue {
          id databaseId number title url createdAt updatedAt
          author { login avatarUrl }
          labels(first: 50) { nodes { name color } }
          assignees(first: 50) { nodes { login avatarUrl } }
        }
      }
    }
"""
