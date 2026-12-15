package com.mobilegh.data

import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.LocalDate

internal object IssueCatalog {
    const val PAGE = 100
    val reasons = listOf("", "off-topic", "too heated", "resolved", "spam")
    val hexColor = Regex("[0-9a-fA-F]{6}")

    fun labelSegment(label: String): String {
        require(label.isNotBlank() && label !in setOf(".", ".."))
        return Api.q(label).replace("+", "%20")
    }

    suspend fun labels(owner: String, name: String, page: Int, force: Boolean): List<Label> =
        Api.get("${CodeReading.repoPath(owner, name)}/labels?per_page=$PAGE&page=$page", force)

    suspend fun milestones(owner: String, name: String, closed: Boolean, page: Int, force: Boolean): List<Milestone> {
        val state = if (closed) "closed" else "open"
        return Api.get("${CodeReading.repoPath(owner, name)}/milestones?state=$state&per_page=$PAGE&page=$page", force)
    }

    suspend fun saveLabel(owner: String, name: String, existing: Label?, title: String, color: String, description: String) {
        require(title.isNotBlank() && hexColor.matches(color))
        val path = "${CodeReading.repoPath(owner, name)}/labels" + (existing?.let { "/${labelSegment(it.name)}" } ?: "")
        Api.exec(if (existing == null) "POST" else "PATCH", path, buildJsonObject {
            put(if (existing == null) "name" else "new_name", title.trim())
            put("description", description.trim())
            put("color", color)
        })
        RepoWrite.changed(owner, name, RepoWrite.ISSUES)
    }

    fun milestoneBody(existing: Milestone?, title: String, description: String, date: String) = buildJsonObject {
        require(title.isNotBlank())
        put("title", title.trim())
        put("description", description)
        if (date != existing?.dueOn?.take(10).orEmpty()) {
            if (date.isBlank()) put("due_on", JsonNull) else put("due_on", "${LocalDate.parse(date)}T23:59:59Z")
        }
    }

    suspend fun saveMilestone(owner: String, name: String, existing: Milestone?, title: String, description: String, date: String) {
        val path = "${CodeReading.repoPath(owner, name)}/milestones" + (existing?.let { "/${it.number}" } ?: "")
        Api.exec(if (existing == null) "POST" else "PATCH", path, milestoneBody(existing, title, description, date))
        RepoWrite.changed(owner, name, RepoWrite.ISSUES)
    }

    suspend fun setClosed(owner: String, name: String, milestone: Milestone, closed: Boolean) {
        Api.exec("PATCH", "${CodeReading.repoPath(owner, name)}/milestones/${milestone.number}", buildJsonObject {
            put("state", if (closed) "closed" else "open")
        })
        RepoWrite.changed(owner, name, RepoWrite.ISSUES)
    }

    suspend fun delete(owner: String, name: String, label: Label?, milestone: Milestone?) {
        val path = if (label != null) "labels/${labelSegment(label.name)}" else "milestones/${requireNotNull(milestone).number}"
        Api.exec("DELETE", "${CodeReading.repoPath(owner, name)}/$path")
        RepoWrite.changed(owner, name, RepoWrite.ISSUES)
    }

    suspend fun setLocked(owner: String, name: String, number: Int, locked: Boolean, reason: String) {
        require(number > 0 && reason in reasons)
        val body = if (locked && reason.isNotEmpty()) buildJsonObject { put("lock_reason", reason) } else null
        Api.exec(if (locked) "PUT" else "DELETE", "${CodeReading.repoPath(owner, name)}/issues/$number/lock", body)
        RepoWrite.changed(owner, name, RepoWrite.ISSUES)
    }
}
