package com.mobilegh.data

import org.junit.Assert.assertEquals
import org.junit.Test

class IssueTimelineTest {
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
