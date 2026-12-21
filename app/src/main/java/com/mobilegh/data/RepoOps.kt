package com.mobilegh.data

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import kotlinx.serialization.json.decodeFromJsonElement

@Serializable
data class RepoWebhook(
    val id: Long = 0,
    val name: String = "web",
    val active: Boolean = true,
    val events: List<String> = emptyList(),
    val config: JsonObject = JsonObject(emptyMap()),
    val updatedAt: String? = null,
    val createdAt: String? = null,
    val lastResponse: WebhookDelivery? = null,
)

@Serializable
data class WebhookDelivery(
    val id: Long = 0,
    val status: String? = null,
    val statusCode: Int? = null,
    val event: String? = null,
    val deliveredAt: String? = null,
    val redelivery: Boolean = false,
)

@Serializable
data class RepoDeployKey(val id: Long = 0, val title: String = "", val key: String = "", @SerialName("read_only") val readOnly: Boolean = true, val createdAt: String? = null, val verified: Boolean = false)

@Serializable
data class RepoEnvironment(
    val id: Long = 0,
    val name: String = "",
    @SerialName("wait_timer") val waitTimer: Int = 0,
    @SerialName("prevent_self_review") val preventSelfReview: Boolean = false,
    @SerialName("deployment_branch_policy") val deploymentBranchPolicy: JsonObject? = null,
)

fun webhookPayload(url: String, contentType: String, secret: String?, events: List<String>, active: Boolean = true): JsonObject = buildJsonObject {
    put("name", "web")
    put("active", active)
    putJsonArray("events") { events.distinct().filter(String::isNotBlank).forEach { add(JsonPrimitive(it)) } }
    putJsonObject("config") {
        put("url", url.trim())
        put("content_type", contentType.ifBlank { "json" })
        secret?.takeIf(String::isNotBlank)?.let { put("secret", it) }
        put("insecure_ssl", "0")
    }
}

fun webhookPatchPayload(active: Boolean? = null, events: List<String>? = null, url: String? = null, secret: String? = null): JsonObject = buildJsonObject {
    active?.let { put("active", it) }
    events?.let { values -> putJsonArray("events") { values.distinct().forEach { add(JsonPrimitive(it)) } } }
    if (url != null || secret != null) putJsonObject("config") {
        url?.let { put("url", it) }
        secret?.let { put("secret", it) }
    }
}

fun deployKeyPayload(title: String, key: String, readOnly: Boolean): JsonObject = buildJsonObject {
    require(title.trim().isNotEmpty() && key.trim().startsWith("ssh-"))
    put("title", title.trim())
    put("key", key.trim())
    put("read_only", readOnly)
}

fun environmentPayload(waitTimer: Int, preventSelfReview: Boolean, protectedBranches: List<String>? = null): JsonObject = buildJsonObject {
    require(waitTimer >= 0)
    put("wait_timer", waitTimer)
    put("prevent_self_review", preventSelfReview)
    if (protectedBranches != null) putJsonObject("deployment_branch_policy") {
        put("protected_branches", protectedBranches.isNotEmpty())
        put("custom_branch_policies", protectedBranches.isNotEmpty())
    }
}

fun branchProtectionPayload(
    approvingReviews: Int = 0,
    dismissStaleReviews: Boolean = false,
    codeOwners: Boolean = false,
    strictStatusChecks: Boolean = false,
    contexts: List<String> = emptyList(),
    enforceAdmins: Boolean = false,
    allowForcePushes: Boolean = false,
    allowDeletions: Boolean = false,
    conversationResolution: Boolean = false,
): JsonObject = buildJsonObject {
    putJsonObject("required_status_checks") { put("strict", strictStatusChecks); putJsonArray("contexts") { contexts.forEach { add(JsonPrimitive(it)) } } }
    putJsonObject("required_pull_request_reviews") {
        put("required_approving_review_count", approvingReviews.coerceIn(0, 6))
        put("dismiss_stale_reviews", dismissStaleReviews)
        put("require_code_owner_reviews", codeOwners)
    }
    putJsonObject("enforce_admins") { put("enabled", enforceAdmins) }
    putJsonObject("restrictions") { putJsonArray("users") {}; putJsonArray("teams") {}; putJsonArray("apps") {} }
    putJsonObject("required_linear_history") { put("enabled", true) }
    putJsonObject("allow_force_pushes") { put("enabled", allowForcePushes) }
    putJsonObject("allow_deletions") { put("enabled", allowDeletions) }
    putJsonObject("required_conversation_resolution") { put("enabled", conversationResolution) }
}

fun rulesetPayload(name: String, target: String = "branch", enforcement: String = "active", conditions: JsonObject? = null, rules: List<JsonObject> = emptyList()): JsonObject = buildJsonObject {
    require(name.trim().isNotEmpty())
    put("name", name.trim())
    put("target", target)
    put("enforcement", enforcement)
    conditions?.let { put("conditions", it) }
    putJsonArray("rules") { rules.forEach { add(it) } }
}

fun transferRepositoryPayload(newOwner: String, newName: String? = null): JsonObject = buildJsonObject {
    require(newOwner.trim().isNotEmpty())
    put("new_owner", newOwner.trim())
    newName?.trim()?.takeIf(String::isNotEmpty)?.let { put("new_name", it) }
}

fun generateFromTemplatePayload(owner: String, name: String, description: String? = null, private: Boolean = false, includeAllBranches: Boolean = false): JsonObject = buildJsonObject {
    require(owner.trim().isNotEmpty() && name.trim().isNotEmpty())
    put("owner", owner.trim()); put("name", name.trim()); put("private", private); put("include_all_branches", includeAllBranches)
    description?.let { put("description", it) }
}

object RepoOps {
    private fun r(o: String, n: String) = "/repos/$o/$n"
    suspend fun webhooks(o: String, n: String, force: Boolean = false) = Api.get<List<RepoWebhook>>("${r(o, n)}/hooks?per_page=100", force)
    suspend fun createWebhook(o: String, n: String, payload: JsonObject) = Api.send<RepoWebhook>("POST", "${r(o, n)}/hooks", payload)
    suspend fun updateWebhook(o: String, n: String, id: Long, payload: JsonObject) = Api.send<RepoWebhook>("PATCH", "${r(o, n)}/hooks/$id", payload)
    suspend fun deleteWebhook(o: String, n: String, id: Long) = Api.exec("DELETE", "${r(o, n)}/hooks/$id")
    suspend fun deliveries(o: String, n: String, id: Long, force: Boolean = false) = Api.get<List<WebhookDelivery>>("${r(o, n)}/hooks/$id/deliveries?per_page=100", force)
    suspend fun redeliver(o: String, n: String, id: Long, delivery: Long) = Api.exec("POST", "${r(o, n)}/hooks/$id/deliveries/$delivery/attempts")
    suspend fun deployKeys(o: String, n: String, force: Boolean = false) = Api.get<List<RepoDeployKey>>("${r(o, n)}/keys?per_page=100", force)
    suspend fun addDeployKey(o: String, n: String, payload: JsonObject) = Api.send<RepoDeployKey>("POST", "${r(o, n)}/keys", payload)
    suspend fun deleteDeployKey(o: String, n: String, id: Long) = Api.exec("DELETE", "${r(o, n)}/keys/$id")
    suspend fun environment(o: String, n: String, env: String, force: Boolean = false) = Api.get<RepoEnvironment>("${r(o, n)}/environments/${Api.encodePath(env)}", force)
    suspend fun environments(o: String, n: String, force: Boolean = false): List<RepoEnvironment> =
        Api.get<JsonObject>("${r(o, n)}/environments", force).get("environments")?.let { Api.json.decodeFromJsonElement(it) } ?: emptyList()
    suspend fun saveEnvironment(o: String, n: String, env: String, payload: JsonObject) = Api.send<RepoEnvironment>("PUT", "${r(o, n)}/environments/${Api.encodePath(env)}", payload)
    suspend fun deleteEnvironment(o: String, n: String, env: String) = Api.exec("DELETE", "${r(o, n)}/environments/${Api.encodePath(env)}")
    suspend fun updateBranchProtection(o: String, n: String, branch: String, payload: JsonObject) = Api.send<JsonObject>("PUT", "${r(o, n)}/branches/${Api.encodePath(branch)}/protection", payload)
    suspend fun deleteBranchProtection(o: String, n: String, branch: String) = Api.exec("DELETE", "${r(o, n)}/branches/${Api.encodePath(branch)}/protection")
    suspend fun createRuleset(o: String, n: String, payload: JsonObject) = Api.send<Ruleset>("POST", "${r(o, n)}/rulesets", payload)
    suspend fun updateRuleset(o: String, n: String, id: Long, payload: JsonObject) = Api.send<Ruleset>("PUT", "${r(o, n)}/rulesets/$id", payload)
    suspend fun deleteRuleset(o: String, n: String, id: Long) = Api.exec("DELETE", "${r(o, n)}/rulesets/$id")
    suspend fun transfer(o: String, n: String, payload: JsonObject) = Api.exec("POST", "${r(o, n)}/transfer", payload)
    suspend fun generateFromTemplate(o: String, n: String, payload: JsonObject) = Api.send<Repo>("POST", "${r(o, n)}/generate", payload)
}
