package com.mobilegh.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class IssueBatchTest {
    @Test fun selectionRejectsOtherRepositoriesKindsAndUnknownIdentities() {
        val issue = Issue(number = 9, repositoryUrl = "https://api.github.com/repos/octo/test")
        assertEquals(9, BatchTarget.fromSearch(issue, "Octo/Test", false)?.number)
        assertNull(BatchTarget.fromSearch(issue, "octo/other", false))
        assertNull(BatchTarget.fromSearch(issue, "octo/test", true))
        assertNull(BatchTarget.fromSearch(issue.copy(repositoryUrl = null), "octo/test", false))
        assertNull(BatchTarget.fromSearch(issue.copy(number = 0), "octo/test", false))
    }

    @Test fun mergedPullsCanReceiveMetadataButCannotBeReopened() {
        val merged = BatchTarget(12, "closed", merged = true)
        assertTrue(BatchAction.AddLabels.supports(merged))
        assertFalse(BatchAction.Reopen.supports(merged))
        assertFalse(BatchAction.Close.supports(merged))
        val edit = IssueBatchEdit(BatchAction.Reopen, emptyList())
        assertEquals("/pulls/12", edit.path(12, true))
        assertEquals("/issues/12", edit.path(12, false))
        assertFalse(edit.confirmed(12, Json.parseToJsonElement("""{"number":12,"state":"closed"}""")))
        assertFalse(edit.confirmed(12, Json.parseToJsonElement("""{"number":11,"state":"open"}""")))
        assertTrue(edit.confirmed(12, Json.parseToJsonElement("""{"number":12,"state":"open"}""")))
    }

    @Test fun metadataIsAddedWithoutReplacingUnrelatedLabelsOrAssignees() {
        val labels = IssueBatchEdit(BatchAction.AddLabels, listOf("bug", "docs"))
        assertEquals("POST", labels.method)
        assertEquals("/issues/7/labels", labels.path(7, true))
        assertFalse(labels.confirmed(7, Json.parseToJsonElement("""[{"name":"bug"}]""")))
        assertTrue(labels.confirmed(7, Json.parseToJsonElement("""[{"name":"other"},{"name":"Bug"},{"name":"docs"}]""")))
        val assign = IssueBatchEdit(BatchAction.Assign, listOf("octo"))
        assertEquals("POST", assign.method)
        assertEquals("/issues/7/assignees", assign.path(7, true))
        assertFalse(assign.confirmed(7, Json.parseToJsonElement("""{"number":7,"assignees":[]}""")))
        assertTrue(assign.confirmed(7, Json.parseToJsonElement("""{"number":7,"assignees":[{"login":"Octo"}]}""")))
        assertTrue(runCatching { IssueBatchEdit(BatchAction.Assign, List(11) { "user$it" }) }.isFailure)
    }

    @Test fun removalTargetsSpecificValuesAndRequiresCompleteConfirmation() {
        val remove = IssueBatchEdit(BatchAction.RemoveLabel, listOf("docs/help #1"))
        assertEquals("DELETE", remove.method)
        assertEquals("/issues/7/labels/docs%2Fhelp%20%231", remove.path(7, true))
        assertNull(remove.body)
        assertFalse(remove.confirmed(7, Json.parseToJsonElement("""[{"name":"docs/help #1"}]""")))
        assertFalse(remove.confirmed(7, Json.parseToJsonElement("""[{}]""")))
        assertTrue(remove.confirmed(7, Json.parseToJsonElement("""[{"name":"keep"}]""")))
        val unassign = IssueBatchEdit(BatchAction.Unassign, listOf("octo"))
        assertEquals("DELETE", unassign.method)
        assertEquals("/issues/7/assignees", unassign.path(7, false))
        assertFalse(unassign.confirmed(7, Json.parseToJsonElement("""{"number":7}""")))
        assertFalse(unassign.confirmed(7, Json.parseToJsonElement("""{"number":7,"assignees":[{"login":"Octo"}]}""")))
        assertTrue(unassign.confirmed(7, Json.parseToJsonElement("""{"number":7,"assignees":[]}""")))
    }

    @Test fun clearingMilestoneRequiresExplicitActionAndServerConfirmation() {
        assertTrue(runCatching { IssueBatchEdit(BatchAction.SetMilestone, emptyList()) }.isFailure)
        val milestone = IssueBatchEdit(BatchAction.SetMilestone, listOf("21"))
        assertEquals(21, milestone.body.int("milestone"))
        assertEquals("/issues/8", milestone.path(8, true))
        val remove = IssueBatchEdit(BatchAction.ClearMilestone, emptyList())
        assertEquals(JsonNull, remove.body?.get("milestone"))
        assertFalse(remove.confirmed(8, Json.parseToJsonElement("""{"number":8}""")))
        assertTrue(remove.confirmed(8, Json.parseToJsonElement("""{"number":8,"milestone":null}""")))
    }
}
