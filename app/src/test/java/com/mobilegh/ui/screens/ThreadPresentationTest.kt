package com.mobilegh.ui.screens

import com.mobilegh.data.User
import org.junit.Assert.*
import org.junit.Test

class ThreadPresentationTest {
    private val reviewers = listOf("COMMENTED", "DISMISSED", null, "APPROVED", "CHANGES_REQUESTED", "APPROVED")
        .mapIndexed { i, state -> User(login = "dev$i") to state }

    @Test fun previewIsStableAndCountsOnlyHiddenPeople() {
        val model = reviewerListState(reviewers)
        assertEquals(listOf("dev4", "dev3", "dev5"), model.preview.map { it.first.login })
        assertEquals(listOf("dev2", "dev0", "dev1"), model.sorted.drop(3).map { it.first.login })
        assertEquals(6, model.total)
        assertEquals(3, model.remaining)
        for (n in 0..3) {
            val small = reviewerListState(reviewers.take(n))
            assertEquals(n, small.preview.size)
            assertEquals(0, small.remaining)
        }
    }

    @Test fun searchMatchesLoginAndEveryStatus() {
        assertEquals("dev3", filterReviewers(reviewers, " DEV3 ").single().first.login)
        assertEquals(2, filterReviewers(reviewers, "已批准").size)
        assertEquals("dev2", filterReviewers(reviewers, "等待审查").single().first.login)
        assertEquals("dev4", filterReviewers(reviewers, "请求修改").single().first.login)
        assertEquals("dev0", filterReviewers(reviewers, "已评论").single().first.login)
        assertEquals("dev1", filterReviewers(reviewers, "已驳回").single().first.login)
        assertSame(reviewers, filterReviewers(reviewers, " "))
    }

    @Test fun filesStopAtTheApiLimitOrTheActualEnd() {
        assertTrue(morePullFiles(1, 50, 59151))
        assertTrue(morePullFiles(59, 50, 59151))
        assertFalse(morePullFiles(60, 50, 59151))
        assertFalse(morePullFiles(1, 50, 50))
        assertFalse(morePullFiles(2, 3, 100))
    }

    @Test fun onlyAnExpiredActiveAccountNeedsReauthorization() {
        assertFalse(showExpiredAuthorization(true, false))
        assertFalse(showExpiredAuthorization(false, true))
        assertFalse(showExpiredAuthorization(false, false))
        assertTrue(showExpiredAuthorization(true, true))
    }
}
