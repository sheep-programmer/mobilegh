package com.mobilegh.data

import kotlinx.serialization.json.JsonNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class IssueCatalogTest {
    @Test fun editingAMilestonePreservesTheExactDeadlineUnlessChanged() {
        val item = Milestone(42, "Next", dueOn = "2026-12-15T09:30:00Z")
        val unchanged = IssueCatalog.milestoneBody(item, " Release ", "description", "2026-12-15")
        assertEquals("Release", unchanged.str("title"))
        assertFalse("due_on" in unchanged)
        assertEquals(JsonNull, IssueCatalog.milestoneBody(item, "Next", "", "")["due_on"])
        assertEquals("2028-02-29T23:59:59Z", IssueCatalog.milestoneBody(null, "Next", "", "2028-02-29").str("due_on"))
        assertTrue(runCatching { IssueCatalog.milestoneBody(item, "Next", "", "2027-02-29") }.isFailure)
    }

    @Test fun labelNamesRemainOneUrlSegment() {
        assertEquals("docs%2Fhelp%20%2B%20%23%3F", IssueCatalog.labelSegment("docs/help + #?"))
        assertTrue(runCatching { IssueCatalog.labelSegment("..") }.isFailure)
        assertTrue(IssueCatalog.hexColor.matches("1AA9ff"))
        assertFalse(IssueCatalog.hexColor.matches("xyz001"))
    }
}
