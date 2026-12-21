package com.mobilegh.data

import com.mobilegh.i18n.tr
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.InputStream

/*
 * 仓库治理：安全告警（Dependabot / Code scanning / Secret scanning）、分支保护与规则集的只读查看，
 * 以及 PR 的自动合并开关。接口都是 GitHub REST / GraphQL 的公开接口，权限不足时由 Api 给出中文错误。
 */

internal const val GOVERNANCE_PAGE = 50
internal const val RULESETS_PAGE = 100

/** Release 单个附件的上限（GitHub 限制为 2 GiB） */
internal const val RELEASE_ASSET_MAX = 2L * 1024 * 1024 * 1024

@Serializable
data class AutoMergeInfo(val mergeMethod: String = "")

@Serializable
data class AdvisoryInfo(val summary: String? = null, val severity: String? = null, val cveId: String? = null)

@Serializable
data class AlertPackage(val ecosystem: String = "", val name: String = "")

@Serializable
data class AlertDependency(@SerialName("package") val pkg: AlertPackage? = null, val manifestPath: String? = null)

@Serializable
data class DependabotAlert(
    val number: Int = 0,
    val state: String = "",
    val htmlUrl: String = "",
    val createdAt: String? = null,
    val dependency: AlertDependency? = null,
    val securityAdvisory: AdvisoryInfo? = null,
    val securityVulnerability: AdvisoryInfo? = null,
)

@Serializable
data class ScanRule(val description: String? = null, val severity: String? = null, val securitySeverityLevel: String? = null)

@Serializable
data class ScanTool(val name: String = "")

@Serializable
data class ScanLocation(val path: String = "", val startLine: Int? = null)

@Serializable
data class ScanInstance(val location: ScanLocation? = null)

@Serializable
data class CodeScanningAlert(
    val number: Int = 0,
    val state: String = "",
    val htmlUrl: String = "",
    val createdAt: String? = null,
    val rule: ScanRule? = null,
    val tool: ScanTool? = null,
    val mostRecentInstance: ScanInstance? = null,
)

@Serializable
data class SecretAlert(
    val number: Int = 0,
    val state: String = "",
    val secretTypeDisplayName: String? = null,
    val htmlUrl: String = "",
    val createdAt: String? = null,
    val resolution: String? = null,
)

@Serializable
data class RuleToggle(val enabled: Boolean? = null)

@Serializable
data class StatusCheckRule(val strict: Boolean = false, val contexts: List<String> = emptyList())

@Serializable
data class ReviewRule(
    val requiredApprovingReviewCount: Int? = null,
    val dismissStaleReviews: Boolean = false,
    val requireCodeOwnerReviews: Boolean = false,
)

/** 经典分支保护（GET /branches/{branch}/protection）；只保留界面用到的字段 */
@Serializable
data class BranchProtection(
    val requiredStatusChecks: StatusCheckRule? = null,
    val requiredPullRequestReviews: ReviewRule? = null,
    val enforceAdmins: RuleToggle? = null,
    val requiredLinearHistory: RuleToggle? = null,
    val allowForcePushes: RuleToggle? = null,
    val allowDeletions: RuleToggle? = null,
    val requiredConversationResolution: RuleToggle? = null,
)

@Serializable
data class Ruleset(
    val id: Long = 0,
    val name: String = "",
    val target: String? = null,
    val enforcement: String = "",
    val sourceType: String? = null,
    val source: String? = null,
    val updatedAt: String? = null,
    val rules: List<RulesetRule>? = null,
)

@Serializable
data class RulesetRule(val type: String = "")

/** 告警严重程度，统一了 Dependabot、Code scanning 的不同写法 */
enum class AlertLevel { Critical, High, Medium, Low, Unknown }

fun alertLevel(raw: String?): AlertLevel = when (raw?.trim()?.lowercase()) {
    "critical" -> AlertLevel.Critical
    "high" -> AlertLevel.High
    "medium", "moderate" -> AlertLevel.Medium
    "low" -> AlertLevel.Low
    else -> AlertLevel.Unknown
}

fun dependabotLevel(a: DependabotAlert): AlertLevel =
    alertLevel(a.securityVulnerability?.severity ?: a.securityAdvisory?.severity)

fun codeScanLevel(a: CodeScanningAlert): AlertLevel =
    alertLevel(a.rule?.securitySeverityLevel ?: a.rule?.severity)

enum class RulesetEnforcement { Active, Evaluate, Disabled, Unknown }

fun rulesetEnforcement(raw: String): RulesetEnforcement = when (raw.lowercase()) {
    "active" -> RulesetEnforcement.Active
    "evaluate" -> RulesetEnforcement.Evaluate
    "disabled" -> RulesetEnforcement.Disabled
    else -> RulesetEnforcement.Unknown
}

/** 自动合并的合并方式（GraphQL 枚举值） */
val AUTO_MERGE_METHODS = listOf("MERGE", "SQUASH", "REBASE")

internal fun Repo?.mergeMethods(): List<String> = buildList {
    if (this@mergeMethods?.allowMergeCommit != false) add("MERGE")
    if (this@mergeMethods?.allowSquashMerge != false) add("SQUASH")
    if (this@mergeMethods?.allowRebaseMerge != false) add("REBASE")
}

internal const val ENABLE_AUTO_MERGE =
    "mutation(\$id: ID!, \$method: PullRequestMergeMethod!) { enablePullRequestAutoMerge(input: { pullRequestId: \$id, mergeMethod: \$method }) { clientMutationId } }"

internal const val DISABLE_AUTO_MERGE =
    "mutation(\$id: ID!) { disablePullRequestAutoMerge(input: { pullRequestId: \$id }) { clientMutationId } }"

/** Release 附件的上传地址：资产上传走 uploads.github.com，文件名需要编码 */
fun releaseAssetUploadUrl(owner: String, name: String, releaseId: Long, fileName: String): String =
    "https://uploads.github.com/repos/$owner/$name/releases/$releaseId/assets?name=${Api.q(fileName)}"

internal fun releaseAssetPath(owner: String, name: String, assetId: Long): String =
    "/repos/${Api.encodePath(owner)}/${Api.encodePath(name)}/releases/assets/$assetId"

internal fun releaseAssetUpdateBody(name: String, label: String?): JsonObject = buildJsonObject {
    put("name", name)
    put("label", label?.let(::JsonPrimitive) ?: JsonNull)
}

/** Returns selected names that already exist on the release, ignoring case for a safe upload preflight. */
internal fun releaseAssetNameConflicts(
    assets: List<Asset>,
    selectedNames: List<String>,
    replacingAssetId: Long? = null,
): List<String> {
    val existing = assets
        .filter { it.id != replacingAssetId }
        .map { it.name.lowercase() }
        .toSet()
    return selectedNames
        .filter { it.lowercase() in existing }
        .distinct()
}

internal fun protectionPath(owner: String, name: String, branch: String): String =
    "/repos/$owner/$name/branches/${Api.encodePath(branch).replace("/", "%2F")}/protection"

private fun Resp.governanceMessage(): String? =
    runCatching { Api.errorMessage(body) }.getOrNull()?.trim()?.trimEnd('.')?.lowercase()

internal fun Resp.unprotectedBranch(): Boolean = code == 404 && governanceMessage() == "branch not protected"

internal fun Resp.checkAlertResponse(): Resp {
    if (code == 403 || code == 404) {
        val message = governanceMessage().orEmpty()
        if (message.startsWith("no analysis found")) throw ApiException(code, tr("该仓库还没有代码扫描分析"), ApiException.Kind.Notice)
        if (disabledAlertFeature.matches(message)) throw ApiException(code, tr("此仓库未启用该功能"), ApiException.Kind.Notice)
    }
    return Api.ensureOk(this)
}

private val disabledAlertFeature = Regex(
    """(dependabot alerts|vulnerability alerts|code scanning|secret scanning) (is|are) (disabled|not enabled)( (on|for|in) this repository)?""",
)

internal enum class AlertCategory(val path: String, val reasons: List<String>) {
    Dependabot("dependabot", listOf("fix_started", "inaccurate", "no_bandwidth", "not_used", "tolerable_risk")),
    Code("code-scanning", listOf("false positive", "won't fix", "used in tests")),
    Secret("secret-scanning", listOf("false_positive", "wont_fix", "revoked", "used_in_tests"));

    fun dismissBody(reason: String, comment: String) = buildJsonObject {
        require(reason in reasons)
        val secret = this@AlertCategory == Secret
        put("state", if (secret) "resolved" else "dismissed")
        put(if (secret) "resolution" else "dismissed_reason", reason)
        if (comment.isNotBlank()) put(if (secret) "resolution_comment" else "dismissed_comment", comment.trim())
    }
}

object RepoGovernance {
    private fun r(o: String, n: String) = "/repos/$o/$n"

    private suspend inline fun <reified Alert> alerts(path: String, force: Boolean, page: Int = 1, state: String = "open", severity: String? = null): List<Alert> {
        val query = buildString {
            append("state=").append(Api.q(state.ifBlank { "open" }))
            severity?.takeIf { it.isNotBlank() }?.let { append("&severity=").append(Api.q(it)) }
            append("&per_page=").append(GOVERNANCE_PAGE).append("&page=").append(page.coerceAtLeast(1))
        }
        val request = "$path/alerts?$query"
        val response = Api.call("GET", request, force = force).checkAlertResponse()
        return Api.decodeJson(request, response.body)
    }

    internal suspend fun dismissAlert(
        owner: String, name: String, category: AlertCategory, number: Int, reason: String, comment: String,
    ) {
        val path = "${r(owner, name)}/${category.path}/alerts/$number"
        Api.exec("PATCH", path, category.dismissBody(reason, comment))
        Api.invalidate("${r(owner, name)}/${category.path}/alerts")
    }

    suspend fun dependabotAlerts(owner: String, name: String, force: Boolean, page: Int = 1, state: String = "open", severity: String? = null) =
        alerts<DependabotAlert>("${r(owner, name)}/dependabot", force, page, state, severity)

    suspend fun codeScanningAlerts(owner: String, name: String, force: Boolean, page: Int = 1, state: String = "open", severity: String? = null) =
        alerts<CodeScanningAlert>("${r(owner, name)}/code-scanning", force, page, state, severity)

    suspend fun secretScanningAlerts(owner: String, name: String, force: Boolean, page: Int = 1, state: String = "open", severity: String? = null) =
        alerts<SecretAlert>("${r(owner, name)}/secret-scanning", force, page, state, severity)

    suspend fun branchProtection(owner: String, name: String, branch: String, force: Boolean): BranchProtection? {
        val path = protectionPath(owner, name, branch)
        val response = Api.call("GET", path, force = force)
        if (response.unprotectedBranch()) return null
        return Api.decodeJson<BranchProtection>(path, Api.ensureOk(response).body)
    }

    internal suspend fun adminDefaultBranch(owner: String, name: String, force: Boolean): String? {
        val repo = Api.get<JsonObject>(r(owner, name), force)
        if (repo.obj("permissions")?.bool("admin") != true) return null
        val branch = repo["default_branch"] as? JsonPrimitive
        return checkNotNull(branch?.takeIf { it.isString && it.content.isNotBlank() }?.content) { tr("未获取到默认分支") }
    }

    suspend fun rulesets(owner: String, name: String, force: Boolean) =
        Api.get<List<Ruleset>>("${r(owner, name)}/rulesets?per_page=$RULESETS_PAGE", force)

    suspend fun ruleset(owner: String, name: String, id: Long, force: Boolean) =
        Api.get<Ruleset>("${r(owner, name)}/rulesets/$id", force)

    /** 开启自动合并（[method] 为 [AUTO_MERGE_METHODS] 之一），或取消（[method] 为 null） */
    suspend fun setAutoMerge(pullNodeId: String, method: String?) {
        if (method == null) {
            Api.graphql(DISABLE_AUTO_MERGE, mapOf("id" to pullNodeId))
        } else {
            require(method in AUTO_MERGE_METHODS) { tr("不支持的合并方式") }
            Api.graphql(ENABLE_AUTO_MERGE, mapOf("id" to pullNodeId, "method" to method))
        }
    }

    /** 上传一个 Release 附件，内容从 [open] 流式读取。返回 GitHub 创建好的附件信息。 */
    suspend fun uploadReleaseAsset(
        o: String,
        n: String,
        releaseId: Long,
        fileName: String,
        mediaType: String,
        size: Long,
        open: () -> InputStream,
    ): Asset {
        require(size <= RELEASE_ASSET_MAX) { tr("单个附件不能超过 2 GB") }
        val resp = Api.uploadRaw(releaseAssetUploadUrl(o, n, releaseId, fileName), mediaType, size, open)
        Api.ensureOk(resp)
        return Api.json.decodeFromString<Asset>(resp.body).also { RepoWrite.changed(o, n) }
    }

    suspend fun updateReleaseAsset(
        o: String,
        n: String,
        assetId: Long,
        fileName: String,
        label: String?,
    ): Asset = Api.send<Asset>("PATCH", releaseAssetPath(o, n, assetId), releaseAssetUpdateBody(fileName, label))
        .also { RepoWrite.changed(o, n) }

    suspend fun deleteReleaseAsset(o: String, n: String, assetId: Long) {
        Api.exec("DELETE", releaseAssetPath(o, n, assetId))
        RepoWrite.changed(o, n)
    }
}
