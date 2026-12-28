package com.mobilegh.ui.screens

import com.mobilegh.data.Api
import com.mobilegh.data.Pull
import com.mobilegh.data.PullReviewer
import com.mobilegh.data.Review
import com.mobilegh.data.User
import com.mobilegh.data.collaboratorInvitePayload
import com.mobilegh.data.parsePullReviewerPage
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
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

    @Test fun fallbackReviewerKeysAreUniqueAndExcludeTheAuthor() {
        val pull = Pull(user = User(login = "author"), requestedReviewers = listOf(User(login = "ALICE"), User(login = "Author")))
        val reviews = listOf(
            Review(user = User(login = "alice"), state = "APPROVED"),
            Review(user = User(login = "bob"), state = "CHANGES_REQUESTED"),
            Review(user = User(login = "Bob"), state = "COMMENTED"),
            Review(user = User(login = "AUTHOR"), state = "COMMENTED"),
            Review(user = User(login = ""), state = "APPROVED"),
        )
        val rows = reviewerStates(pull, reviews)
        assertEquals(listOf("ALICE" to null, "bob" to "CHANGES_REQUESTED"), rows.map { it.first.login to it.second })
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

    @Test fun reviewerListStateUsesKnownTotalBeforeAllPagesLoad() {
        val model = reviewerListState(reviewers, totalCount = 2373)
        assertEquals(3, model.preview.size)
        assertEquals(2373, model.total)
        assertEquals(2370, model.remaining)
    }

    @Test fun pullReviewerPageParsesTotalCountExcludesAuthorAndMergesRequests() {
        val prJson = Api.plain.parseToJsonElement(
            """
            {
              "author": {"login": "pr-owner"},
              "latestReviews": {
                "totalCount": 95,
                "pageInfo": {"hasNextPage": true, "endCursor": "CUR50"},
                "nodes": [
                  {"author": {"login": "pr-owner", "avatarUrl": ""}, "state": "COMMENTED"},
                  {"author": {"login": "alice", "avatarUrl": "https://a"}, "state": "APPROVED"},
                  {"author": {"login": "bob", "avatarUrl": "https://b"}, "state": "PENDING"}
                ]
              },
              "reviewRequests": {
                "totalCount": 2,
                "nodes": [
                  {"requestedReviewer": {"login": "alice", "avatarUrl": "https://a"}},
                  {"requestedReviewer": {"login": "carol", "avatarUrl": "https://c"}}
                ]
              }
            }
            """.trimIndent(),
        ).jsonObject
        val page = parsePullReviewerPage(prJson, includeRequests = true)
        assertTrue(page.hasNextPage)
        assertEquals("CUR50", page.endCursor)
        // 95 latestReviews - 1 pr-owner + 1 unreviewed request (carol; alice was already in latestReviews)
        assertEquals(95, page.totalCount)
        assertEquals(listOf("alice" to null, "carol" to null), page.items.map { it.user.login to it.state })
    }

    @Test fun mergePullReviewersOverlaysRequestedReviewersWithoutDuplicates() {
        val pr = Pull(
            user = User(login = "author"),
            requestedReviewers = listOf(User(login = "Alice"), User(login = "dave")),
        )
        val merged = mergePullReviewers(
            pr,
            listOf(
                PullReviewer(User(login = "alice"), "APPROVED"),
                PullReviewer(User(login = "bob"), "CHANGES_REQUESTED"),
            ),
        )
        assertEquals(listOf("Alice" to null, "bob" to "CHANGES_REQUESTED", "dave" to null), merged.map { it.first.login to it.second })
    }

    @Test fun collaboratorPermissionsAndPayloadMatchOwnerType() {
        assertEquals(emptyList<String>(), collaboratorPermissionsForOwner(isOrganization = false))
        assertEquals(listOf("pull", "triage", "push", "maintain", "admin"), collaboratorPermissionsForOwner(isOrganization = true))
        assertNull(collaboratorInvitePayload(null))
        assertNull(collaboratorInvitePayload("   "))
        assertEquals("pull", collaboratorInvitePayload("pull")?.get("permission")?.jsonPrimitive?.content)
    }
}
