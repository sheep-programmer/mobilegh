package com.mobilegh.data

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.JsonPrimitive

@Serializable
data class SecurityAdvisory(
    val ghsaId: String = "",
    val cveId: String? = null,
    val url: String? = null,
    val htmlUrl: String? = null,
    val summary: String = "",
    val description: String? = null,
    val severity: String? = null,
    val state: String? = null,
    val publishedAt: String? = null,
    val updatedAt: String? = null,
    val withdrawnAt: String? = null,
    val vulnerabilities: List<AdvisoryVulnerability> = emptyList(),
    val cvss: JsonObject? = null,
)

@Serializable
data class AdvisoryVulnerability(val `package`: AdvisoryPackage? = null, val vulnerableVersionRange: String? = null, val firstPatchedVersion: AdvisoryPatchedVersion? = null)
@Serializable data class AdvisoryPackage(val ecosystem: String = "", val name: String = "")
@Serializable data class AdvisoryPatchedVersion(val identifier: String = "")

fun securityAdvisoryPayload(summary: String, description: String, severity: String? = null, cveId: String? = null, vulnerabilities: List<JsonObject> = emptyList()): JsonObject = buildJsonObject {
    put("summary", summary.trim()); put("description", description)
    severity?.takeIf(String::isNotBlank)?.let { put("severity", it.lowercase()) }
    cveId?.takeIf(String::isNotBlank)?.let { put("cve_id", it.trim()) }
    put("vulnerabilities", kotlinx.serialization.json.JsonArray(vulnerabilities))
}

@Serializable data class AdvisoryReport(val summary: String = "", val description: String = "", val private: Boolean = true)

object RepoSecurity {
    private fun r(o: String, n: String) = "/repos/$o/$n"
    suspend fun advisories(o: String, n: String, page: Int = 1, force: Boolean = false): List<SecurityAdvisory> = Api.get("${r(o, n)}/security-advisories?per_page=50&page=$page", force)
    suspend fun createAdvisory(o: String, n: String, payload: JsonObject) =
        Api.send<SecurityAdvisory>("POST", "${r(o, n)}/security-advisories", payload).also { RepoWrite.changed(o, n) }
    suspend fun reportVulnerability(o: String, n: String, payload: JsonObject) =
        Api.send<SecurityAdvisory>("POST", "${r(o, n)}/security-advisories/reports", payload).also { RepoWrite.changed(o, n) }
    suspend fun setVulnerabilityAlerts(o: String, n: String, on: Boolean) =
        Api.exec(if (on) "PUT" else "DELETE", "${r(o, n)}/vulnerability-alerts").also { RepoWrite.changed(o, n) }
    suspend fun vulnerabilityAlertsEnabled(o: String, n: String, force: Boolean = false): Boolean {
        val response = Api.call("GET", "${r(o, n)}/vulnerability-alerts", force = force)
        return when (response.code) {
            204, 200 -> true
            404 -> false
            else -> Api.ensureOk(response).let { true }
        }
    }
    suspend fun setAutomatedSecurityFixes(o: String, n: String, on: Boolean) =
        Api.exec(if (on) "PUT" else "DELETE", "${r(o, n)}/automated-security-fixes").also { RepoWrite.changed(o, n) }
    suspend fun setPrivateVulnerabilityReporting(o: String, n: String, on: Boolean) =
        Api.exec(if (on) "PUT" else "DELETE", "${r(o, n)}/private-vulnerability-reporting").also { RepoWrite.changed(o, n) }
    suspend fun patchSecurityAnalysis(o: String, n: String, payload: JsonObject) =
        Api.send<Repo>("PATCH", r(o, n), buildJsonObject { put("security_and_analysis", payload) }).also { RepoWrite.changed(o, n) }
    suspend fun patchSecurityAnalysis(o: String, n: String, key: String, enabled: Boolean) =
        patchSecurityAnalysis(o, n, buildJsonObject { put(key, buildJsonObject { put("status", if (enabled) "enabled" else "disabled") }) })
}
