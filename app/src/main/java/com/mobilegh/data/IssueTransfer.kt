package com.mobilegh.data

import com.mobilegh.i18n.tr
import kotlinx.serialization.json.JsonObject

internal data class IssueDestination(val owner: String, val name: String, val number: Int)

internal object IssueTransfer {
    private val repoPattern = Regex("[A-Za-z0-9_.-]{1,100}")
    private val available = setOf("TRIAGE", "WRITE", "MAINTAIN", "ADMIN")
    private const val fields = "id nameWithOwner visibility isArchived isDisabled hasIssuesEnabled viewerPermission"
    private const val lookup = "query TransferTargets(\$owner:String!,\$source:String!,\$target:String!,\$number:Int!) { " +
        "source:repository(owner:\$owner,name:\$source) { $fields issue(number:\$number) { id state } } " +
        "target:repository(owner:\$owner,name:\$target) { $fields } }"
    private const val move = "mutation MoveIssue(\$issue:ID!,\$target:ID!) { " +
        "transferIssue(input:{issueId:\$issue,repositoryId:\$target}) { issue { number repository { id nameWithOwner } } } }"

    fun targetName(owner: String, source: String, raw: String): String? {
        val target = raw.trim()
        if ('/' in target && !target.substringBefore('/').equals(owner, true)) return null
        return target.substringAfter('/').takeIf {
            repoPattern.matches(it) && it !in setOf(".", "..") && !it.equals(source, true)
        }
    }

    private fun repository(result: JsonObject, field: String, fullName: String): JsonObject {
        val repo = result.obj(field)
        check(repo != null && repo.str("nameWithOwner").equals(fullName, true) && !repo.str("id").isNullOrBlank()) {
            tr("仓库已变化，请刷新后重试")
        }
        check(repo.bool("hasIssuesEnabled") == true && repo.bool("isArchived") == false &&
            repo.bool("isDisabled") == false && repo.str("viewerPermission") in available) {
            tr("请检查两个仓库是否都启用了 Issues，且没有归档或停用。你在两个仓库都需要分流（Triage）或更高权限。")
        }
        return repo
    }

    suspend fun transfer(
        owner: String, name: String, number: Int, nodeId: String, destination: String,
        current: () -> Boolean,
        request: suspend (String, Map<String, Any?>) -> JsonObject = { query, vars -> Api.graphql(query, vars, true) },
    ): IssueDestination {
        require(number > 0 && nodeId.isNotBlank())
        val target = requireNotNull(targetName(owner, name, destination))
        check(current()) { tr("账号已切换或登录已过期，请重新打开页面") }
        val result = request(lookup, mapOf("owner" to owner, "source" to name, "target" to target, "number" to number))
        val source = repository(result, "source", "$owner/$name")
        val recipient = repository(result, "target", "$owner/$target")
        val issue = source.obj("issue")
        check(issue.str("id") == nodeId && issue.str("state") == "OPEN" && source.str("id") != recipient.str("id")) {
            tr("Issue 已变更或关闭，请刷新后再试")
        }
        val visibility = listOf("PRIVATE", "INTERNAL", "PUBLIC")
        val from = visibility.indexOf(source.str("visibility"))
        val to = visibility.indexOf(recipient.str("visibility"))
        check(from >= 0 && to in 0..from) { tr("不能把 Issue 转到可见范围更大的仓库") }
        check(current()) { tr("账号已切换或登录已过期，请重新打开页面") }
        val moved = request(move, mapOf("issue" to nodeId, "target" to recipient.str("id"))).obj("transferIssue").obj("issue")
        val actual = moved.obj("repository")
        val newNumber = moved.int("number")
        check(actual.str("id") == recipient.str("id") && actual.str("nameWithOwner").equals("$owner/$target", true) &&
            newNumber != null && newNumber > 0) { tr("还不能确认 Issue 是否已转移，请先刷新原 Issue") }
        return IssueDestination(owner, actual.str("nameWithOwner")!!.substringAfter('/'), newNumber)
    }
}
