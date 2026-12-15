package com.mobilegh.data

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.*
import org.junit.Test

class ProjectWorkflowsTest {
    private val rule = ProjectRule(ProjectTrigger.CompletedIssue, "status", "waiting", "done")
    private val options = listOf(ProjectOption("waiting", "Waiting", ProjectColor.Gray), ProjectOption("done", "Done", ProjectColor.Green))
    private val field = ProjectField("status", "Status", "SINGLE_SELECT", options)
    private val item = ProjectItem("item", ProjectItemType.Issue, false, "Task", state = "CLOSED", stateReason = "COMPLETED")
        .withSingleSelect(field, options.first())
    private val workflow = ProjectWorkflow("rule1", "Built-in", true, "2026-01-01")
    private val live = """{"node":{"id":"item","isArchived":false,"project":{"id":"proj","viewerCanUpdate":true,"closed":false},
        "content":{"__typename":"Issue","issueState":"CLOSED","stateReason":"COMPLETED"},
        "fieldValues":{"nodes":[{"optionId":"waiting","field":{"id":"status"}}]}}}"""
    private fun parse(raw: String) = Json.parseToJsonElement(raw).jsonObject
    private fun page(id: String = "rule1", more: Boolean = false) = parse("""{
        "node":{"id":"proj","viewerCanUpdate":true,"closed":false,
            "fields":{"nodes":[{"name":"Status","id":"status","options":[{"id":"waiting","name":"Waiting"},{"id":"done","name":"Done"}]}]},
            "workflows":{"nodes":[{"id":"$id","name":"Built-in","enabled":true,"updatedAt":"2026-01-01"}],
                "pageInfo":{"hasNextPage":$more,"endCursor":"cursor"}}}}
    """)

    @Test fun readsPagesOnceAndDetectsRepeatedCursors() = runBlocking {
        val cursors = mutableListOf<Any?>()
        val client = ProjectWorkflowsClient { _, variables ->
            cursors.add(variables["after"])
            if (variables["after"] == null) page(more = true) else page("rule2")
        }
        val result = client.load("proj")
        assertEquals(listOf(null, "cursor"), cursors)
        assertEquals(listOf("rule1", "rule2"), result.rules.map { it.id })
        assertTrue(rule.validFor(result.fields.single()))
        assertTrue(result.editable)
        val repeated = ProjectWorkflowsClient { _, _ -> page(more = true) }
        assertTrue(runCatching { repeated.load("proj") }.isFailure)
    }

    @Test fun deletionNeedsCurrentAccountSameRevisionAndVerifiedReceipt() = runBlocking {
        var writes = 0
        val client = ProjectWorkflowsClient { query, variables ->
            if (query.startsWith("query")) page() else {
                assertEquals("rule1", variables["workflow"])
                writes++
                val returned = if (writes == 1) "wrong" else "rule1"
                parse("""{"deleteProjectV2Workflow":{"deletedWorkflowId":"$returned","projectV2":{"id":"proj"}}}""")
            }
        }
        assertTrue(runCatching { client.delete("proj", workflow) { false } }.isFailure)
        assertTrue(runCatching { client.delete("proj", workflow.copy(updated = "older")) { true } }.isFailure)
        assertEquals(0, writes)
        assertTrue(runCatching { client.delete("proj", workflow) { true } }.isFailure)
        client.delete("proj", workflow) { true }
        assertEquals(2, writes)
    }

    @Test fun previewSeparatesIssueReasonsMergedPullsAndArchivedItems() {
        assertTrue(rule.matches(item))
        assertFalse(rule.matches(item.copy(archived = true)))
        assertFalse(rule.matches(item.copy(stateReason = "NOT_PLANNED")))
        assertTrue(rule.copy(trigger = ProjectTrigger.ClosedIssue).matches(item.copy(stateReason = "NOT_PLANNED")))
        assertFalse(rule.copy(to = rule.from).validFor(field))
        assertFalse(rule.matches(item.withSingleSelect(field, options.last())))
        val merged = item.copy(type = ProjectItemType.PullRequest, merged = true)
        assertTrue(ProjectTrigger.MergedPull.matches(merged))
        assertFalse(ProjectTrigger.ClosedPull.matches(merged))
        assertFalse(ProjectTrigger.CompletedIssue.matches(merged))
    }

    @Test fun changedSourceOrAuthorizationSkipsAllWrites() = runBlocking {
        for (raw in listOf(live.replace("waiting", "other"), live.replace("COMPLETED", "NOT_PLANNED"),
            live.replace("proj\"", "other\""), live.replace("true", "false"), live.replace("false", "true"))) {
            val client = ProjectWorkflowsClient { query, _ ->
                assertTrue(query.startsWith("query"))
                parse(raw)
            }
            assertFalse(client.apply("proj", item, rule) { true })
        }
        var active = true
        val client = ProjectWorkflowsClient { _, _ -> active = false; parse(live) }
        assertFalse(client.apply("proj", item, rule) { active })
    }

    @Test fun requiresNewValueInServerResponse() = runBlocking {
        var option = "wrong"
        val client = ProjectWorkflowsClient { query, variables ->
            if (query.startsWith("query")) parse(live) else {
                assertEquals(mapOf("project" to "proj", "item" to "item", "field" to "status", "option" to "done"), variables)
                parse("""{"updateProjectV2ItemFieldValue":{"projectV2Item":{"id":"item",
                    "fieldValues":{"nodes":[{"optionId":"$option","field":{"id":"status"}}]}}}}""")
            }
        }
        assertTrue(runCatching { client.apply("proj", item, rule) { true } }.isFailure)
        option = "done"
        assertTrue(client.apply("proj", item, rule) { true })
    }
}
