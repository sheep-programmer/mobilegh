package com.mobilegh.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RepoOpsTest {
    @Test fun webhookPayloadIncludesConfigAndEvents() {
        val p = webhookPayload("https://example.test/hook", "json", "secret", listOf("push", "push"))
        assertEquals("web", p["name"]?.toString()?.trim('"'))
        assertEquals(1, p["events"]?.toString()?.count { it == '"' }?.div(2))
    }

    @Test fun writePayloadsValidateAndEncode() {
        val key = deployKeyPayload("deploy", "ssh-ed25519 AAAA", true)
        assertEquals(true, key["read_only"]?.toString()?.toBoolean())
        assertEquals("new-owner", transferRepositoryPayload("new-owner")["new_owner"]?.toString()?.trim('"'))
        assertEquals(true, generateFromTemplatePayload("acme", "new", private = true)["private"]?.toString()?.toBoolean())
        assertTrue(environmentPayload(30, true)["prevent_self_review"].toString().toBoolean())
    }

    @Test fun branchProtectionAndRulesetPayloadsHaveRequiredKeys() {
        val protection = branchProtectionPayload(2, codeOwners = true, conversationResolution = true)
        assertEquals(2, protection["required_pull_request_reviews"]?.toString()?.contains("required_approving_review_count")?.let { if (it) 2 else 0 })
        val rules = rulesetPayload("main", rules = listOf(Api.json.parseToJsonElement("{\"type\":\"required_linear_history\"}") as kotlinx.serialization.json.JsonObject))
        assertTrue(rules.containsKey("rules"))
    }

    @Test fun advisoryPayloadUsesGithubFieldNames() {
        val p = securityAdvisoryPayload("summary", "details", "HIGH", "CVE-1")
        assertEquals("high", p["severity"]?.toString()?.trim('"'))
        assertEquals("CVE-1", p["cve_id"]?.toString()?.trim('"'))
    }
    @Test fun advisoryResponseParsesIdentifiersAndVersions() {
        val advisory = Api.json.decodeFromString<SecurityAdvisory>("""{"ghsa_id":"GHSA-1","cve_id":"CVE-1","summary":"Bug","severity":"high","vulnerabilities":[{"package":{"ecosystem":"npm","name":"demo"},"vulnerable_version_range":"<1.2"}]}""")
        assertEquals("GHSA-1", advisory.ghsaId)
        assertEquals("npm", advisory.vulnerabilities.single().`package`?.ecosystem)
    }
}
