package com.mobilegh.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class IssueTimelineTest {
    @Test fun onlyMatchingCloseCanInheritTheCurrentIssueReason() {
        val closed = Issue(state = "closed", stateReason = "completed", closedAt = "2026-12-28T08:29:19Z")
        val event = IssueTimelineEvent(event = "closed", createdAt = closed.closedAt)
        assertEquals("completed", event.closeReason(closed))
        assertNull(event.copy(createdAt = "2026-12-27T16:50:20Z").closeReason(closed))
        assertNull(event.copy(event = "reopened").closeReason(closed))
        assertNull(event.closeReason(closed.copy(state = "open")))
        assertNull(event.copy(createdAt = null).closeReason(closed.copy(closedAt = null)))
        assertEquals("not_planned", event.copy(stateReason = "not_planned").closeReason(closed))
    }

    @Test fun mergesChronologicallyAndDropsRichConversationDuplicates() {
        val comment = Comment(id = 1, createdAt = "2026-01-01T00:00:00Z")
        val review = Review(id = 2, state = "APPROVED", submittedAt = "2026-01-03T00:00:00Z")
        val events = listOf(
            IssueTimelineEvent(id = 4, event = "commented", createdAt = "2026-01-02T00:00:00Z"),
            IssueTimelineEvent(id = 3, event = "labeled", createdAt = "2026-01-02T00:00:00Z"),
        )
        val rows = mergeIssueTimeline(listOf(comment), listOf(review), events)
        assertEquals(listOf("Comment", "Event", "Review"), rows.map { it::class.simpleName })
    }
}
