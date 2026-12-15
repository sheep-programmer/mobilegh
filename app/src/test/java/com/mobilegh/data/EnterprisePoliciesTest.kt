package com.mobilegh.data

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class EnterprisePoliciesTest {
    private val base = "/enterprises/octo-inc/actions/permissions"
    private val main = json("""{
        "enabled_organizations":"selected","allowed_actions":"selected","sha_pinning_required":true,
        "selected_organizations_url":"https://example.invalid/unsafe","another_option":true
    }""")
    private val selected = json("""{
        "github_owned_allowed":true,"verified_allowed":false,"patterns_allowed":["octo/*","!octo/private@*"]
    }""")
    private val workflow = json("""{"default_workflow_permissions":"read","can_approve_pull_request_reviews":true}""")

    private fun json(text: String) = Json.parseToJsonElement(text).jsonObject

    @Test fun rejectsPathsAndUrlsBeforeAccess() {
        assertTrue(validEnterpriseSlug("octo-42"))
        for (invalid in listOf("", " ", "-org", "foo-", "../bad", "a/b", "a%2Fb", "a?b", "a#c", "a\nb")) {
            assertFalse(validEnterpriseSlug(invalid))
            assertThrows(IllegalArgumentException::class.java) {
                EnterprisePoliciesClient(invalid, active = { true })
            }
        }
    }

    @Test fun distinguishesKnownScopeGapsFromUnknownAccess() {
        assertNotNull(enterpriseAccessError(null, null))
        assertNotNull(enterpriseAccessError("oauth", setOf("read:enterprise", "workflow")))
        assertNotNull(enterpriseAccessError("oauth", emptySet()))
        for (prefix in listOf("github_pat_", "ghu_", "ghs_")) {
            assertNotNull(enterpriseAccessError(prefix, null))
        }
        assertNull(enterpriseAccessError("classic", null))
        assertNull(enterpriseAccessError("oauth", setOf("admin:enterprise")))
    }

    @Test fun mainWritesOnlyTheChoiceAndRequiredOrganizationScope() = runBlocking {
        val writes = mutableListOf<ActionRequest>()
        val client = EnterprisePoliciesClient("octo-inc", { true }, { path ->
            assertEquals(base, path)
            main
        }, { writes += it })
        client.save(EnterprisePolicy.Organizations, main, "none")
        client.save(EnterprisePolicy.Allowed, main, "local_only")
        client.save(EnterprisePolicy.Pinning, main, "false")
        assertEquals(listOf(
            ActionRequest("PUT", base, json("""{"enabled_organizations":"none"}""")),
            ActionRequest("PUT", base, json("""{"enabled_organizations":"selected","allowed_actions":"local_only"}""")),
            ActionRequest("PUT", base, json("""{"enabled_organizations":"selected","sha_pinning_required":false}""")),
        ), writes)
    }

    @Test fun rejectsMissingUnknownOrMistypedValuesAndNoOps() {
        for (unusable in listOf("{}", """{"enabled_organizations":"private"}""", """{"enabled_organizations":null}""")) {
            val client = EnterprisePoliciesClient("octo-inc", { true }, { json(unusable) })
            assertThrows(IllegalStateException::class.java) { runBlocking { client.load(EnterprisePolicyGroup.Actions) } }
        }
        assertNull(EnterprisePolicy.Pinning.value(json("""{"sha_pinning_required":"false"}""")))
        assertNull(EnterprisePolicy.Patterns.value(json("""{"patterns_allowed":[null]}""")))
        assertNull(EnterprisePolicy.Patterns.value(json("""{"patterns_allowed":null}""")))
        assertThrows(IllegalStateException::class.java) {
            EnterprisePolicy.Allowed.body(json("""{"allowed_actions":"all"}"""), "selected")
        }
        assertThrows(IllegalArgumentException::class.java) { EnterprisePolicy.Pinning.body(main, "yes") }
        assertThrows(IllegalArgumentException::class.java) { EnterprisePolicy.Organizations.body(main, "private") }
        assertThrows(IllegalArgumentException::class.java) { EnterprisePolicy.Allowed.body(main, "selected") }
    }

    @Test fun selectedActionsChangeOneFieldAndClearOnlyOnExplicitEmptyInput() = runBlocking {
        val writes = mutableListOf<ActionRequest>()
        val path = "$base/selected-actions"
        val client = EnterprisePoliciesClient("octo-inc", { true }, { url ->
            when (url) {
                base -> main
                path -> selected
                else -> throw AssertionError(url)
            }
        }, { writes += it })
        client.save(EnterprisePolicy.GitHubOwned, selected, "false")
        client.save(EnterprisePolicy.Verified, selected, "true")
        client.save(EnterprisePolicy.Patterns, selected, "team/*\n!team/dev@v1")
        client.save(EnterprisePolicy.Patterns, selected, "")
        assertEquals(listOf(
            ActionRequest("PUT", path, json("""{"github_owned_allowed":false}""")),
            ActionRequest("PUT", path, json("""{"verified_allowed":true}""")),
            ActionRequest("PUT", path, json("""{"patterns_allowed":["team/*","!team/dev@v1"]}""")),
            ActionRequest("PUT", path, json("""{"patterns_allowed":[]}""")),
        ), writes)
        for (invalid in listOf(" ", "\n", "a/*,,b/*", "team/*\n\n!team/dev@*")) {
            assertNotNull(EnterprisePolicy.Patterns.validationError(invalid, selected))
        }
    }

    @Test fun workflowApprovalRetentionAndRunnersUseDistinctPutContracts() = runBlocking {
        val retention = json("""{"days":90,"maximum_allowed_days":180}""")
        val approval = json("""{"approval_policy":"first_time_contributors"}""")
        val runners = json("""{"disable_self_hosted_runners_for_all_orgs":false}""")
        val responses = mapOf(
            "$base/workflow" to workflow,
            "$base/fork-pr-contributor-approval" to approval,
            "$base/artifact-and-log-retention" to retention,
            "$base/self-hosted-runners" to runners,
        )
        val writes = mutableListOf<ActionRequest>()
        val client = EnterprisePoliciesClient("octo-inc", { true }, { responses.getValue(it) }, { writes += it })
        client.save(EnterprisePolicy.Token, workflow, "write")
        client.save(EnterprisePolicy.PullRequests, workflow, "false")
        client.save(EnterprisePolicy.ForkApproval, approval, "all_external_contributors")
        client.save(EnterprisePolicy.Days, retention, "45")
        client.save(EnterprisePolicy.Runners, runners, "true")
        assertEquals(listOf(
            ActionRequest("PUT", "$base/workflow", json("""{"default_workflow_permissions":"write"}""")),
            ActionRequest("PUT", "$base/workflow", json("""{"can_approve_pull_request_reviews":false}""")),
            ActionRequest("PUT", "$base/fork-pr-contributor-approval", json("""{"approval_policy":"all_external_contributors"}""")),
            ActionRequest("PUT", "$base/artifact-and-log-retention", json("""{"days":45}""")),
            ActionRequest("PUT", "$base/self-hosted-runners", json("""{"disable_self_hosted_runners_for_all_orgs":true}""")),
        ), writes)
        for (invalid in listOf("-1", "0", "181", "1.5", "090")) {
            assertThrows(IllegalArgumentException::class.java) { EnterprisePolicy.Days.body(retention, invalid) }
        }
    }

    @Test fun staleScopeFieldOrSelectedModeStopsBeforePut() {
        val changed = listOf(
            EnterprisePolicy.Allowed to """{"enabled_organizations":"all","allowed_actions":"selected"}""",
            EnterprisePolicy.Allowed to """{"enabled_organizations":"selected","allowed_actions":"all"}""",
            EnterprisePolicy.Verified to """{"enabled_organizations":"all","allowed_actions":"all"}""",
        )
        for ((policy, response) in changed) {
            val client = EnterprisePoliciesClient("octo-inc", { true }, { json(response) }, { throw AssertionError(it) })
            assertThrows(IllegalStateException::class.java) {
                runBlocking {
                    if (policy == EnterprisePolicy.Verified) client.save(policy, selected, "true")
                    else client.save(policy, main, "local_only")
                }
            }
        }
    }

    @Test fun usesOnlyResolvedOrganizationIdAndNeverReplacesTheList() = runBlocking {
        val writes = mutableListOf<ActionRequest>()
        val client = EnterprisePoliciesClient("octo-inc", { true }, { path ->
            when (path) {
                "/orgs/team" -> json("""{"id":4500000000,"login":"Team"}""")
                base -> main
                else -> throw AssertionError(path)
            }
        }, { writes += it })
        client.setOrganization("team")
        client.setOrganization("team", 4500000000L)
        assertEquals(listOf(
            ActionRequest("PUT", "$base/organizations/4500000000"),
            ActionRequest("DELETE", "$base/organizations/4500000000"),
        ), writes)
    }

    @Test fun renamedOrganizationMismatchedIdAndChangedModeCannotWrite() {
        val client = EnterprisePoliciesClient("octo-inc", { true }, { path ->
            if (path == base) json("""{"enabled_organizations":"all"}""")
            else json("""{"id":42,"login":"team"}""")
        }, { throw AssertionError(it) })
        assertThrows(IllegalArgumentException::class.java) { runBlocking { client.setOrganization("../bad") } }
        assertThrows(IllegalStateException::class.java) { runBlocking { client.setOrganization("old") } }
        assertThrows(IllegalStateException::class.java) { runBlocking { client.setOrganization("team", 43) } }
        assertThrows(IllegalStateException::class.java) { runBlocking { client.setOrganization("team") } }
    }

    @Test fun organizationPagesRejectDuplicatesAndIncompleteResults() = runBlocking {
        val first = json("""{"total_count":2,"organizations":[{"id":1,"login":"one"}]}""")
        val second = json("""{"total_count":2,"organizations":[{"id":2,"login":"two"}]}""")
        fun pages(next: String) = EnterprisePoliciesClient("octo-inc", { true }, { path ->
            when (path) {
                "$base/organizations?per_page=100&page=1" -> first
                "$base/organizations?per_page=100&page=2" -> json(next)
                else -> throw AssertionError(path)
            }
        })
        assertEquals(listOf("one", "two"), pages(second.toString()).organizations().map { it.login })
        for (invalid in listOf(first.toString(), """{"total_count":2,"organizations":[]}""", "{}")) {
            assertThrows(IllegalStateException::class.java) { runBlocking { pages(invalid).organizations() } }
        }
    }

    @Test fun accountChangesBlockReadsWritesAndPublishing() {
        var active = false
        var reads = 0
        var writes = 0
        val client = EnterprisePoliciesClient("octo-inc", { active }, {
            reads++
            if (reads == 1) active = false
            main
        }, {
            writes++
            active = false
        })
        fun attempt() = runBlocking { client.save(EnterprisePolicy.Organizations, main, "all") }
        assertThrows(IllegalStateException::class.java) { attempt() }
        assertEquals(0, reads)
        active = true
        assertThrows(IllegalStateException::class.java) { attempt() }
        assertEquals(0, writes)
        active = true
        assertThrows(IllegalStateException::class.java) { attempt() }
        assertEquals(1, writes)
    }

    @Test fun permissionErrorPropagatesWithoutRetry() {
        var attempts = 0
        val client = EnterprisePoliciesClient("octo-inc", { true }, { main }, {
            attempts++
            throw ApiException(403, "forbidden")
        })
        val error = assertThrows(ApiException::class.java) {
            runBlocking { client.save(EnterprisePolicy.Organizations, main, "none") }
        }
        assertEquals(403, error.code)
        assertEquals(1, attempts)
    }
}
