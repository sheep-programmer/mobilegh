package com.mobilegh.data

import com.mobilegh.nav.Pager
import java.time.Instant
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.Assert.*
import org.junit.Test

class LargeConversationTest {
    private fun comment(i: Int) = Comment(id = i.toLong(), createdAt = Instant.ofEpochSecond(i.toLong()).toString(),
        bodyHtml = "<p>$i</p>", nodeId = "c$i")

    @Test fun firstPageIsEnoughUntilDeepLinkNeedsMoreAndStopsAtTheHit() = runBlocking {
        val calls = CopyOnWriteArrayList<Int>()
        val pager = Pager(this, pageSize = 100) { page, _ ->
            calls += page
            ((page - 1) * 100 + 1..minOf(page * 100, 1429)).map(::comment)
        }
        suspend fun next() {
            pager.loadMore()
            withTimeout(5000) { while (pager.loading) yield() }
        }
        next()
        assertFalse(shouldSeekComment(null, pager.items, emptyList()))
        assertFalse(shouldSeekComment(27L, pager.items, emptyList()))
        assertFalse(shouldSeekComment(333L, pager.items, listOf(Review(id = 333))))
        assertEquals(listOf(1), calls)
        while (!pager.end && shouldSeekComment(1234, pager.items, emptyList())) next()
        assertEquals((1..13).toList(), calls)
        assertEquals(1300, pager.items.size)
        assertEquals((1201..1224).map { "<p>$it</p>" }, commentWarmupWindow(pager.items, 1200))
        assertTrue(commentWarmupWindow(pager.items, 1300).isEmpty())
        next()
        next()
        assertTrue(pager.end)
        assertEquals(1429, pager.items.size)
    }

    @Test(timeout = 5000) fun mergeHandlesLargePagesOverlapsMissingIdsAndDates() {
        val comments = (1..1429).map(::comment).reversed()
        val reviews = (1..101).map { Review(id = it.toLong(), submittedAt = comments[it].createdAt, state = "APPROVED") }
        val events = (1..1429).map { IssueTimelineEvent(id = it.toLong(), event = "commented") } +
            listOf(IssueTimelineEvent(event = "committed"), IssueTimelineEvent(event = "committed"))
        val merged = mergeIssueTimeline(comments + comments.take(25), reviews + reviews, events)
        assertEquals(1429 + 101 + 2, merged.size)
        assertEquals(2, merged.filterIsInstance<IssueTimelineEntry.Event>().distinct().size)
        assertEquals((1L..1429L).toList(), merged.filterIsInstance<IssueTimelineEntry.Comment>().map { it.value.id })
        assertTrue(merged.zipWithNext().all { (a, b) -> a.createdAt.orEmpty() <= b.createdAt.orEmpty() })
    }

    @Test fun confirmedWritesSurviveAStalePageAndNeverDuplicateTheTail() {
        val changes = CommentWrites()
        val first = (1..100).map(::comment)
        val posted = comment(1430)
        changes.record(posted.id, posted, added = true)
        val visible = changes.merge(first, true)
        assertEquals(posted, visible.last())
        assertEquals(101, visible.size)
        assertEquals(1, changes.merge(visible, true).count { it.id == posted.id })
        assertTrue(changes.merge(listOf(posted), false).isEmpty())
        val edited = comment(27).copy(body = "updated", bodyHtml = "<p>updated</p>")
        changes.record(27, edited)
        assertEquals(edited, changes.merge(first, true)[26])
        changes.record(27, null)
        assertFalse(changes.merge(first, true).any { it.id == 27L })
        changes.record(posted.id, null)
        assertFalse(changes.merge(visible, true).any { it.id == posted.id })
    }

    @Test fun newIssueAndCommentCountsAreAvailableBeforeSearchCatchesUp() {
        val issue = Issue(number = 277, id = 37, title = "new", body = "large")
        IssueLocalChanges.recordCreated("fixture", "demo", issue)
        assertNull(IssueLocalChanges.recentIssues("FIXTURE", "demo").single().body)
        assertTrue(IssueLocalChanges.recentIssues("fixture", "unrelated").isEmpty())
        IssueLocalChanges.recordComments("fixture", "demo", 277, 1429)
        assertEquals(1429, IssueLocalChanges.apply(issue, "fixture", "demo").comments)
        assertEquals(1429, IssueLocalChanges.apply(Pull(number = 277), "fixture", "demo").comments)
        assertEquals(0, IssueLocalChanges.apply(issue, "fixture", "elsewhere").comments)
    }

    @Test fun writesBypassAffectedCacheUntilBatchedRemovalCompletes() = runTest {
        val batches = mutableListOf<Set<String>>()
        lateinit var queue: PendingInvalidations
        queue = PendingInvalidations(this) { paths ->
            batches += paths
            assertTrue(queue.matches("/REPOS/org/demo/issues/27"))
            if (batches.size == 1) queue.enqueue("/repos/org/demo")
        }
        queue.enqueue("/repos/org/demo", "/search/issues")
        queue.enqueue("/search/issues")
        assertTrue(queue.matches("/search/issues?q=test"))
        assertFalse(queue.matches("/user/repos"))
        testScheduler.runCurrent()
        assertEquals(listOf(setOf("/repos/org/demo", "/search/issues"), setOf("/repos/org/demo")), batches)
        assertFalse(queue.matches("/repos/org/demo/issues"))
    }

    @Test fun forcedReadsAndIdenticalGraphqlQueriesCoalesceButVariablesAndWritesStaySeparate() = runTest {
        val reads = SharedApiReads(this)
        val forced = Api.buildApiRequest("GET", "/user/repos", force = true)
        fun query(n: Int) = Api.buildApiRequest("POST", "/graphql", "{}".toRequestBody())
            .newBuilder().tag(Api.GraphqlQuery::class.java, Api.GraphqlQuery(buildJsonObject {
                put("query", "query { viewer { login } }")
                put("variables", buildJsonObject { put("n", n) })
            })).build()
        for (request in listOf(forced, query(1))) {
            val signal = CompletableDeferred<Unit>()
            val response = Resp(200, "shared", request.headers)
            val one = async(start = CoroutineStart.UNDISPATCHED) { reads.read(request) { signal.await(); response } }
            val two = async(start = CoroutineStart.UNDISPATCHED) { reads.read(request) { error("duplicate") } }
            assertEquals("different", reads.read(query(2)) { Resp(200, "different", request.headers) }.body)
            val write = Api.buildApiRequest("POST", "/graphql", "{}".toRequestBody())
            assertEquals("write", reads.read(write) { Resp(200, "write", request.headers) }.body)
            assertEquals("new", reads.read(request) { Resp(200, "new", request.headers) }.body)
            signal.complete(Unit)
            assertSame(response, one.await())
            assertSame(response, two.await())
        }
    }
}
