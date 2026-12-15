package com.mobilegh.data

import com.mobilegh.i18n.tr
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

@Serializable
internal data class ProjectWorkflow(val id: String, val name: String, val enabled: Boolean, val updated: String?)

@Serializable
internal data class ProjectWorkflows(
    val rules: List<ProjectWorkflow>, val editable: Boolean, val fields: List<ProjectField>,
)

@Serializable
internal enum class ProjectTrigger {
    CompletedIssue, ClosedIssue, MergedPull, ClosedPull;

    fun matches(item: ProjectItem): Boolean = !item.archived && when (this) {
        CompletedIssue -> item.type == ProjectItemType.Issue && item.state == "CLOSED" && item.stateReason == "COMPLETED"
        ClosedIssue -> item.type == ProjectItemType.Issue && item.state == "CLOSED"
        MergedPull -> item.type == ProjectItemType.PullRequest && item.merged
        ClosedPull -> item.type == ProjectItemType.PullRequest && !item.merged && item.state == "CLOSED"
    }
}

@Serializable
internal data class ProjectRule(val trigger: ProjectTrigger, val field: String, val from: String, val to: String) {
    fun validFor(candidate: ProjectField): Boolean = candidate.id == field && candidate.isSingleSelect && from != to &&
        candidate.options.any { it.id == from } && candidate.options.any { it.id == to }

    fun matches(item: ProjectItem) = trigger.matches(item) && item.value(field)?.optionId == from
}

internal class ProjectWorkflowsClient(
    private val request: suspend (String, Map<String, Any?>) -> JsonObject = { query, variables -> Api.graphql(query, variables, true) },
) {
    suspend fun load(id: String): ProjectWorkflows {
        val rules = mutableListOf<ProjectWorkflow>()
        val cursors = mutableSetOf<String>()
        var cursor: String? = null
        while (true) {
            val project = request(LIST, mapOf("id" to id, "after" to cursor)).obj("node")
            check(project != null && project.str("id") == id) { tr("无法读取项目，请检查访问权限") }
            val connection = project.obj("workflows")
            val nodes = connection.arr("nodes") ?: throw ApiException(403, tr("无法读取项目工作流"))
            rules += nodes.objects().map { node ->
                ProjectWorkflow(requireNotNull(node.str("id")), requireNotNull(node.str("name")),
                    requireNotNull(node.bool("enabled")), node.str("updatedAt"))
            }
            val info = connection.obj("pageInfo")
            if (info?.bool("hasNextPage") != true) {
                val fields = project.obj("fields").arr("nodes")?.objects().orEmpty().mapNotNull { field ->
                    val options = field.arr("options")?.objects().orEmpty().mapNotNull option@{ option ->
                        ProjectOption(option.str("id") ?: return@option null, option.str("name") ?: return@option null, ProjectColor.Gray)
                    }
                    if (options.size < 2 || options.distinctBy { it.id }.size != options.size) return@mapNotNull null
                    ProjectField(field.str("id") ?: return@mapNotNull null, field.str("name") ?: return@mapNotNull null, "SINGLE_SELECT", options)
                }
                return ProjectWorkflows(rules.distinctBy { it.id },
                    project.bool("viewerCanUpdate") == true && project.bool("closed") == false, fields)
            }
            cursor = info.str("endCursor")
            check(!cursor.isNullOrBlank() && cursors.add(cursor)) { tr("GitHub 返回的分页游标无效，请刷新重试") }
        }
    }

    suspend fun delete(id: String, workflow: ProjectWorkflow, current: () -> Boolean) {
        check(current()) { tr("账号已切换或登录已过期，请重新打开页面") }
        val snapshot = load(id)
        check(snapshot.editable && workflow in snapshot.rules && current()) { tr("工作流或权限已变化，请刷新后重试") }
        val result = request(DELETE, mapOf("workflow" to workflow.id)).obj("deleteProjectV2Workflow")
        check(result.str("deletedWorkflowId") == workflow.id && result.obj("projectV2").str("id") == id) {
            tr("GitHub 未确认删除成功，请刷新后查看")
        }
    }

    suspend fun apply(id: String, item: ProjectItem, rule: ProjectRule, current: () -> Boolean): Boolean {
        if (rule.from == rule.to || !rule.matches(item) || !current()) return false
        val live = request(CHECK, mapOf("item" to item.id)).obj("node") ?: return false
        val project = live.obj("project") ?: return false
        if (live.str("id") != item.id || project.str("id") != id || project.bool("viewerCanUpdate") != true ||
            project.bool("closed") != false || live.bool("isArchived") != false) return false
        val content = live.obj("content") ?: return false
        val latest = item.copy(type = ProjectItemType.of(null, content.str("__typename")),
            state = content.str("issueState") ?: content.str("prState"), stateReason = content.str("stateReason"),
            merged = content.bool("merged") == true)
        val value = live.obj("fieldValues").arr("nodes")?.objects()?.firstOrNull { it.obj("field").str("id") == rule.field }
        if (!rule.trigger.matches(latest) || value.str("optionId") != rule.from || !current()) return false
        val changed = request(APPLY, mapOf("project" to id, "item" to item.id, "field" to rule.field, "option" to rule.to))
            .obj("updateProjectV2ItemFieldValue").obj("projectV2Item")
        check(changed.str("id") == item.id && changed.obj("fieldValues").arr("nodes")?.objects()?.any {
            it.obj("field").str("id") == rule.field && it.str("optionId") == rule.to
        } == true) { tr("GitHub 未确认更改，请刷新检查") }
        return true
    }

    private companion object {
        const val LIST = "query ProjectWorkflows(\$id:ID!,\$after:String){node(id:\$id){... on ProjectV2 {id closed viewerCanUpdate " +
            "fields(first:50){nodes{... on ProjectV2SingleSelectField{id name options{id name}}}} " +
            "workflows(first:50,after:\$after){pageInfo{endCursor hasNextPage} nodes{id name enabled updatedAt}} }}}"
        const val DELETE = "mutation RemoveProjectWorkflow(\$workflow:ID!){deleteProjectV2Workflow(input:{workflowId:\$workflow})" +
            "{deletedWorkflowId projectV2{id}}}"
        const val VALUES = "fieldValues(first:50){nodes{... on ProjectV2ItemFieldSingleSelectValue{optionId field{... on ProjectV2FieldCommon{id}}}}}"
        const val CHECK = "query CheckRuleItem(\$item:ID!){node(id:\$item){... on ProjectV2Item {id isArchived project{id closed viewerCanUpdate} " +
            "content{__typename ... on Issue{issueState:state stateReason} ... on PullRequest{prState:state merged}} $VALUES }}}"
        const val APPLY = "mutation ApplyRule(\$project:ID!,\$item:ID!,\$field:ID!,\$option:String!){updateProjectV2ItemFieldValue(" +
            "input:{projectId:\$project,itemId:\$item,fieldId:\$field,value:{singleSelectOptionId:\$option}}){projectV2Item{id $VALUES}}}"
    }
}
