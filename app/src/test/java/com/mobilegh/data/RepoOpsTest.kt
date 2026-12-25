package com.mobilegh.data

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.util.Base64
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RepoOpsTest {
    @Test fun webhookPayloadIncludesConfigAndEvents() {
        val p = webhookPayload("https://example.test/hook", "json", "secret", listOf("push", "push"))
        assertEquals("web", p["name"]?.toString()?.trim('"'))
        assertEquals(1, p["events"]?.toString()?.count { it == '"' }?.div(2))
    }

    private fun syntheticEd25519Key(): String {
        val out = ByteArrayOutputStream()
        DataOutputStream(out).use { d ->
            val alg = "ssh-ed25519".toByteArray()
            d.writeInt(alg.size); d.write(alg)
            val keyBytes = ByteArray(32) { it.toByte() }
            d.writeInt(keyBytes.size); d.write(keyBytes)
        }
        return "ssh-ed25519 ${Base64.getEncoder().encodeToString(out.toByteArray())} test@host"
    }

    @Test fun writePayloadsValidateAndEncode() {
        val key = deployKeyPayload("deploy", syntheticEd25519Key(), true)
        assertEquals(true, key["read_only"]?.jsonPrimitive?.boolean)
        assertEquals("new-owner", transferRepositoryPayload("new-owner")["new_owner"]?.jsonPrimitive?.content)
        assertEquals(true, generateFromTemplatePayload("acme", "new", private = true)["private"]?.jsonPrimitive?.boolean)
        val envProtected = environmentPayload(30, true, protectedBranches = listOf("main"))
        assertTrue(envProtected["prevent_self_review"]!!.jsonPrimitive.boolean)
        val policy = envProtected["deployment_branch_policy"]!!.jsonObject
        assertTrue(policy["protected_branches"]!!.jsonPrimitive.boolean)
        assertFalse(policy["custom_branch_policies"]!!.jsonPrimitive.boolean)
        assertEquals(JsonNull, environmentPayload(0, false, protectedBranches = emptyList())["deployment_branch_policy"])
    }

    @Test fun branchProtectionAndRulesetPayloadsHaveRequiredKeys() {
        val protection = branchProtectionPayload(2, codeOwners = true, enforceAdmins = true, conversationResolution = true)
        assertEquals(2, protection["required_pull_request_reviews"]?.jsonObject?.get("required_approving_review_count")?.jsonPrimitive?.content?.toInt())
        // GitHub PUT /branches/{branch}/protection expects bare booleans and null restrictions (not {enabled: ...})
        assertEquals(true, protection["enforce_admins"]?.jsonPrimitive?.boolean)
        assertEquals(false, protection["required_linear_history"]?.jsonPrimitive?.boolean)
        assertEquals(false, protection["allow_force_pushes"]?.jsonPrimitive?.boolean)
        assertEquals(false, protection["allow_deletions"]?.jsonPrimitive?.boolean)
        assertEquals(true, protection["required_conversation_resolution"]?.jsonPrimitive?.boolean)
        assertEquals(JsonNull, protection["restrictions"])
        val rules = rulesetPayload("main", rules = listOf(Api.json.parseToJsonElement("{\"type\":\"required_linear_history\"}") as kotlinx.serialization.json.JsonObject))
        assertTrue(rules.containsKey("rules"))
    }

    @Test fun advisoryPayloadUsesGithubFieldNames() {
        val p = securityAdvisoryPayload("summary", "details", "HIGH", "CVE-1")
        assertEquals("high", p["severity"]?.jsonPrimitive?.content)
        assertEquals("CVE-1", p["cve_id"]?.jsonPrimitive?.content)
        assertTrue(p["vulnerabilities"] is JsonArray)
    }

    @Test fun accountExtrasPayloadsMatchGithubRestSchemas() {
        assertEquals(listOf("a@example.com"), emailsBatchPayload(" a@example.com ")["emails"]!!.jsonArray.map { it.jsonPrimitive.content })
        val vis = emailVisibilityPayload("PRIVATE")
        assertEquals("private", vis["visibility"]!!.jsonPrimitive.content)
        assertFalse(vis.containsKey("email"))
        assertEquals(listOf("https://example.com/@me"), socialAccountUrlsPayload(" https://example.com/@me ")["account_urls"]!!.jsonArray.map { it.jsonPrimitive.content })
        val invite = orgInvitationPayload(inviteeId = 42L, email = null, role = "direct_member")
        assertEquals(42L, invite["invitee_id"]!!.jsonPrimitive.long)
        assertEquals("direct_member", invite["role"]!!.jsonPrimitive.content)
        assertFalse(invite.containsKey("email"))
    }
    @Test fun advisoryResponseParsesIdentifiersAndVersions() {
        val advisory = Api.json.decodeFromString<SecurityAdvisory>("""{"ghsa_id":"GHSA-1","cve_id":"CVE-1","summary":"Bug","severity":"high","vulnerabilities":[{"package":{"ecosystem":"npm","name":"demo"},"vulnerable_version_range":"<1.2"}]}""")
        assertEquals("GHSA-1", advisory.ghsaId)
        assertEquals("npm", advisory.vulnerabilities.single().`package`?.ecosystem)
    }
}
