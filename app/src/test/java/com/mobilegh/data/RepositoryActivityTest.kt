package com.mobilegh.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RepositoryActivityTest {
    @Test fun paginationOnlyUsesTheNextCursorAndKeepsTheOriginalFilters() {
        val link = """<https://api.github.com/repositories/1/activity?before=start>; rel="prev", <https://api.github.com/repositories/1/activity?after=c%2B%2F%3D>; rel="next""""
        val next = RepositoryActivity.nextCursor(link, null)
        assertEquals("c+/=", next)
        assertNull(RepositoryActivity.nextCursor(link, next))
        assertNull(RepositoryActivity.nextCursor(null, next))
        val filter = ActivityFilter("fix/branch&key", "@octo", 2, 2)
        assertEquals("/repos/org/lib/activity?per_page=30&direction=desc&ref=fix%2Fbranch%26key&actor=octo&time_period=week&activity_type=force_push&after=c%2B%2F%3D",
            filter.path("org", "lib", next))
    }

    @Test fun branchCreationAndDeletionNeverLinkToTheNullObject() {
        val sha = "a".repeat(40)
        val none = "0".repeat(40)
        val event = RepositoryEvent(1, "branch_creation", "refs/heads/topic/release", "", before = none, after = sha)
        assertEquals("topic/release", event.branch)
        assertNull(event.previous)
        assertEquals(sha, event.current)
        val deleted = event.copy(activityType = "branch_deletion", before = sha, after = none)
        assertEquals(sha, deleted.previous)
        assertNull(deleted.current)
    }
}
