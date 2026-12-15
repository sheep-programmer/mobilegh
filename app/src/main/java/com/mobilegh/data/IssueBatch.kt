package com.mobilegh.data

import com.mobilegh.i18n.tr
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

internal data class BatchTarget(val number: Int, val state: String, val merged: Boolean) {
    companion object {
        fun fromSearch(issue: Issue, repo: String?, pulls: Boolean): BatchTarget? {
            if (repo == null || issue.repositoryUrl?.substringAfter("/repos/", "")?.equals(repo, true) != true ||
                (issue.pullRequest != null) != pulls || issue.number <= 0) return null
            return BatchTarget(issue.number, issue.state, issue.pullRequest?.mergedAt != null)
        }
    }
}

internal enum class BatchAction(val picker: String? = null) {
    AddLabels("labels"), RemoveLabel("labels"), Assign("assignees"), Unassign("assignees"),
    SetMilestone("milestone"), ClearMilestone, Close, Reopen;

    fun supports(target: BatchTarget): Boolean = target.number > 0 && when (this) {
        Close -> target.state == "open" && !target.merged
        Reopen -> target.state == "closed" && !target.merged
        else -> true
    }
}

internal class IssueBatchEdit(val action: BatchAction, val keys: List<String>) {
    init {
        require(keys.none { it.isBlank() })
        require(when (action) {
            BatchAction.AddLabels -> keys.isNotEmpty()
            BatchAction.RemoveLabel -> keys.size == 1 && keys.single() !in setOf(".", "..")
            BatchAction.Assign, BatchAction.Unassign -> keys.size in 1..10
            BatchAction.SetMilestone -> (keys.singleOrNull()?.toIntOrNull() ?: 0) > 0
            else -> keys.isEmpty()
        })
    }

    private val state = when (action) {
        BatchAction.Close -> "closed"
        BatchAction.Reopen -> "open"
        else -> null
    }

    val method = when (action) {
        BatchAction.AddLabels, BatchAction.Assign -> "POST"
        BatchAction.RemoveLabel, BatchAction.Unassign -> "DELETE"
        else -> "PATCH"
    }
    val body = if (action == BatchAction.RemoveLabel) null else buildJsonObject {
        when {
            method != "PATCH" -> put(requireNotNull(action.picker), JsonArray(keys.map { JsonPrimitive(it) }))
            state != null -> put("state", state)
            else -> put("milestone", keys.singleOrNull()?.toInt()?.let { JsonPrimitive(it) } ?: JsonNull)
        }
    }

    fun path(number: Int, pulls: Boolean): String {
        require(number > 0)
        val section = if (pulls && state != null) "pulls" else "issues"
        return "/$section/$number" + when {
            action == BatchAction.RemoveLabel -> "/labels/${IssueCatalog.labelSegment(keys.single())}"
            method != "PATCH" -> "/${action.picker}"
            else -> ""
        }
    }

    private fun matches(values: JsonArray?, field: String): Boolean {
        val names = values?.map { it.str(field) ?: return false } ?: return false
        return keys.all { key -> names.any { it.equals(key, true) } == (method == "POST") }
    }

    fun confirmed(number: Int, response: JsonElement): Boolean {
        if (action.picker == "labels") return matches(response as? JsonArray, "name")
        if (response !is JsonObject || response.int("number") != number) return false
        return when (action) {
            BatchAction.Assign, BatchAction.Unassign -> matches(response.arr("assignees"), "login")
            BatchAction.SetMilestone -> response.obj("milestone").int("number") == keys.single().toInt()
            BatchAction.ClearMilestone -> response["milestone"] == JsonNull
            else -> response.str("state") == state && response.str("merged_at") == null && response.bool("merged") != true
        }
    }

    suspend fun apply(owner: String, name: String, pulls: Boolean, target: BatchTarget) {
        require(action.supports(target))
        val repo = CodeReading.repoPath(owner, name)
        val generation = Session.generation
        val response = try {
            Api.send<JsonElement>(method, repo + path(target.number, pulls), body)
        } catch (failure: ApiException) {
            if (action != BatchAction.RemoveLabel || failure.code != 404 || generation != Session.generation) throw failure
            val issue = Api.get<JsonObject>("$repo/issues/${target.number}", true)
            if (issue.int("number") != target.number || !matches(issue.arr("labels"), "name")) throw failure
            return
        }
        check(confirmed(target.number, response)) { tr("GitHub 未确认更改，请刷新检查") }
        if (state != null) IssueLocalChanges.recordState(owner, name, target.number, state == "open", response.str("state_reason"))
    }
}
