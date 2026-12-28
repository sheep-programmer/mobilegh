package com.mobilegh.nav

import com.mobilegh.data.ApiException
import com.mobilegh.data.BrowseCodec
import com.mobilegh.data.BrowseStore
import com.mobilegh.data.DiscussionPage
import com.mobilegh.data.Session
import com.mobilegh.data.browseKey
import com.mobilegh.data.repoGroup
import com.mobilegh.ui.screens.DiscussionCursorPager
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.serializer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class BrowseCacheTest {
    @get:Rule val folder = TemporaryFolder()
    private val codec = BrowseCodec(serializer<String>())
    private val group = repoGroup("Owner", "Repo")

    private suspend fun waitFor(condition: () -> Boolean) {
        withTimeout(5000) { while (!condition()) delay(1) }
    }

    @Test fun numberedPageRefreshOverlapsReadsAndPublishesInOrder() = runBlocking {
        val slot = BrowseStore(folder.root).slot(group, "numbered", BrowseCodec(serializer<BrowsePages<String>>()))
        slot.save(BrowsePages(List(6) { "old" }, 6, false, null))
        val active = AtomicInteger()
        val peak = AtomicInteger()
        val batchReady = List(2) { CompletableDeferred<Unit>() }
        val pager = Pager(this, 1) { page, force ->
            check(force)
            val n = active.incrementAndGet()
            peak.updateAndGet { maxOf(it, n) }
            val gate = batchReady[(page - 1) / 3]
            try {
                if (n == 3) gate.complete(Unit)
                withTimeout(5000) { gate.await() }
                listOf("new-$page")
            } finally {
                active.decrementAndGet()
            }
        }
        pager.loadCached(slot)
        pager.pullRefresh(keepPages = true)
        waitFor { !pager.refreshing }
        assertEquals((1..6).map { "new-$it" }, pager.items.toList())
        assertEquals(pager.items.toList(), slot.peek()?.data?.items)
        assertEquals(3, peak.get())
    }

    @Test fun shorterWindowIgnoresLaterMissingPagesAndCommitsOnlyTheNewEnd() = runBlocking {
        val slot = BrowseStore(folder.root).slot(group, "short", BrowseCodec(serializer<BrowsePages<String>>()))
        slot.save(BrowsePages(List(4) { "old" }, 4, false, null))
        val lastRequested = CompletableDeferred<Unit>()
        val commits = mutableListOf<Int>()
        val pager = Pager<String>(this, 1, fetchPage = { page, _ ->
            when (page) {
                1 -> {
                    withTimeout(5000) { lastRequested.await() }
                    PagerPage(listOf("only"), hasMore = false, onCommit = { commits += page })
                }
                2 -> PagerPage(listOf("ignored"), onCommit = { commits += page })
                3 -> {
                    lastRequested.complete(Unit)
                    throw ApiException(404, "past end")
                }
                else -> error("No more requests expected")
            }
        })
        pager.loadCached(slot, independentPages = true)
        pager.pullRefresh(keepPages = true)
        waitFor { !pager.refreshing }
        assertNull(pager.error)
        assertTrue(pager.end)
        assertEquals(listOf(1), commits)
        assertEquals(listOf("only"), pager.items.toList())
        assertEquals(1, slot.peek()?.data?.pages)
    }

    @Test fun accountSwitchDiscardsTheWholeBatchAndStopsLaterPages() = runBlocking {
        val generation = Session.generation
        val slot = BrowseStore(folder.root).slot(group, "account", BrowseCodec(serializer<BrowsePages<String>>()))
        val saved = BrowsePages(List(5) { "saved" }, 5, false, null)
        slot.save(saved)
        val reads = AtomicInteger()
        val release = CompletableDeferred<Unit>()
        val pager = Pager(this, 1) { page, _ ->
            reads.incrementAndGet()
            release.await()
            listOf("late-$page")
        }
        try {
            pager.loadCached(slot)
            pager.pullRefresh(keepPages = true)
            waitFor { reads.get() >= 3 }
            Session.generation++
            release.complete(Unit)
            waitFor { !pager.refreshing }
            assertEquals(3, reads.get())
            assertEquals(saved.items, pager.items.toList())
            assertNull(slot.peek())
        } finally {
            release.complete(Unit)
            Session.generation = generation
        }
        assertEquals(saved, slot.peek()?.data)
    }

    @Test fun secondaryRefreshReusesActiveReadsAndRetainsContentOnFailure() = runBlocking {
        val reads = AtomicInteger()
        val release = CompletableDeferred<Unit>()
        val loader = Loader(this) { force ->
            check(force)
            if (reads.incrementAndGet() == 1) {
                release.await()
                throw ApiException(503, "offline")
            }
            "new"
        }
        loader.accept("old")
        loader.refreshIfIdle()
        waitFor { reads.get() == 1 }
        loader.refreshIfIdle()
        assertTrue(loader.silentRefreshing)
        assertFalse(loader.refreshing)
        release.complete(Unit)
        waitFor { !loader.silentRefreshing }
        assertEquals(1, reads.get())
        assertEquals("old", loader.data)
        assertEquals("offline", loader.silentErrorMessage)
        loader.refreshIfIdle()
        waitFor { !loader.silentRefreshing }
        assertEquals("new", loader.data)
        assertNull(loader.silentErrorMessage)
    }

    @Test fun diskHitBypassesUnrelatedEncodingButSameKeyWaitsForReplacement() = runBlocking {
        val store = BrowseStore(folder.root)
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val blocked = BrowseCodec<String>({ value ->
            started.countDown()
            check(release.await(10, TimeUnit.SECONDS))
            codec.encode(value)
        }, codec.decode)
        val readme = store.slot(group, "readme", codec)
        val file = store.slot(group, "file", codec)
        readme.save("document")
        file.save("old")
        store.slot(group, "barrier", codec).read()
        store.slot(group, "file", blocked).save("new")
        try {
            assertTrue(started.await(5, TimeUnit.SECONDS))
            store.dropMemory()
            val sameKey = async(start = CoroutineStart.UNDISPATCHED) { file.read()?.data }
            val restored = withTimeout(5000) { readme.read() }
            assertEquals("document", restored?.data)
            assertFalse(sameKey.isCompleted)
            release.countDown()
            assertEquals("new", withTimeout(5000) { sameKey.await() })
        } finally {
            release.countDown()
        }
    }

    @Test fun queuedExpiryAndDeletionProtectOnlyTheirOwnSnapshots() = runBlocking {
        val store = BrowseStore(folder.root, maxMemoryBytes = 0)
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val blocked = BrowseCodec<String>({ value ->
            started.countDown()
            check(release.await(10, TimeUnit.SECONDS))
            codec.encode(value)
        }, codec.decode)
        val expired = store.slot(group, "expired", codec)
        val deleted = store.slot(group, "deleted", codec)
        val unaffected = store.slot("other", "ready", codec)
        expired.save("cached")
        deleted.save("gone")
        unaffected.save("ready")
        store.slot(group, "barrier", codec).read()
        store.slot("other", "busy", blocked).save("busy")
        try {
            assertTrue(started.await(5, TimeUnit.SECONDS))
            store.invalidate(expired.key.substringBefore('-'), keepData = true)
            store.invalidate(deleted.key)
            val stale = async(start = CoroutineStart.UNDISPATCHED) { expired.read() }
            val removed = async(start = CoroutineStart.UNDISPATCHED) { deleted.read() }
            assertEquals("ready", withTimeout(5000) { unaffected.read()?.data })
            release.countDown()
            val snapshot = checkNotNull(withTimeout(5000) { stale.await() })
            assertTrue(expired.stale(snapshot))
            assertEquals("cached", snapshot.data)
            assertNull(withTimeout(5000) { removed.await() })
        } finally {
            release.countDown()
        }
    }

    @Test fun newPagesSkipTheDiskQueueWhileAnUnrelatedWriteIsBlocked() = runBlocking {
        val store = BrowseStore(folder.root)
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val blocked = BrowseCodec<String>({ value ->
            started.countDown()
            check(release.await(10, TimeUnit.SECONDS))
            codec.encode(value)
        }, codec.decode)
        store.slot(group, "busy", blocked).save("busy")
        try {
            assertTrue(started.await(5, TimeUnit.SECONDS))
            val readme = Loader(this) { "ready" }.cached(store.slot(group, "readme", codec))
            val feed = Pager(this) { _, _ -> listOf("new") }
            val discussions = DiscussionCursorPager<String>(this, 20) { it }
            readme.load()
            feed.loadCached(store.slot(group, "feed", BrowseCodec(serializer<BrowsePages<String>>())))
            discussions.restart(
                { DiscussionPage(listOf("topic"), null, false, 1) },
                slot = store.slot(group, "discussions", BrowseCodec(serializer<List<DiscussionPage<String>>>())),
            )
            waitFor { readme.data == "ready" && feed.loadedOnce && discussions.loaded }
            assertEquals(listOf("new"), feed.items.toList())
            assertEquals(listOf("topic"), discussions.items)
        } finally {
            release.countDown()
        }
        assertNull(store.slot(group, "barrier", codec).read())
    }

    @Test fun slowDecodeDoesNotHoldOtherPagesOrReplaceANewerSave() = runBlocking {
        val store = BrowseStore(folder.root)
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val slow = store.slot(group, "code", BrowseCodec(codec.encode) { value ->
            started.countDown()
            check(release.await(10, TimeUnit.SECONDS))
            codec.decode(value)
        })
        val fast = store.slot(group, "readme", codec)
        slow.save("old")
        fast.save("document")
        store.slot(group, "barrier", codec).read()
        store.dropMemory()
        val pending = async(start = CoroutineStart.UNDISPATCHED) { slow.read() }
        try {
            assertTrue(started.await(5, TimeUnit.SECONDS))
            assertEquals("document", withTimeout(5000) { fast.read()?.data })
            slow.save("edited")
            store.dropMemory()
        } finally {
            release.countDown()
        }
        assertNull(pending.await())
        assertEquals("edited", slow.read()?.data)
    }

    @Test fun diskIndexSurvivesRestartAndTrimmingKeepsTheMemoryHit() = runBlocking {
        val original = BrowseStore(folder.root)
        original.slot(group, "readme", codec).save("cached")
        assertNull(original.slot(group, "barrier", codec).read())
        val store = BrowseStore(folder.root, maxDiskBytes = 1)
        val readme = store.slot(group, "readme", codec)
        val missing = store.slot(group, "missing", codec)
        assertNull(missing.read())
        assertFalse(missing.mayHaveSnapshot())
        assertTrue(readme.mayHaveSnapshot())
        val loader = Loader<String>(this) { error("already cached") }.cached(readme)
        loader.load()
        waitFor { !loader.loading }
        assertEquals("cached", loader.data)
        readme.save("fresh")
        assertNull(missing.read())
        assertTrue(readme.mayHaveSnapshot())
        assertEquals("fresh", readme.peek()?.data)
        store.dropMemory()
        assertFalse(readme.mayHaveSnapshot())
    }

    @Test fun memoryLimitTracksReplacementEvictionAndInvalidation() = runBlocking {
        val store = BrowseStore(folder.root, maxMemoryBytes = 8192)
        val first = store.slot(group, "first", codec)
        val second = store.slot(group, "second", codec)
        val third = store.slot("other", "third", codec)
        val barrier = store.slot(group, "missing", codec)
        first.save("a".repeat(3000))
        second.save("b".repeat(3000))
        barrier.read()
        assertEquals(3000, first.peek()?.data?.length)
        third.save("c".repeat(3000))
        barrier.read()
        assertNull(second.peek())
        assertEquals(3000, first.peek()?.data?.length)
        first.save("smaller")
        barrier.read()
        assertEquals(3000, second.read()?.data?.length)
        assertEquals("smaller", first.peek()?.data)
        store.invalidate(first.key.substringBefore('-'))
        first.save("a".repeat(5000))
        barrier.read()
        assertEquals(3000, third.peek()?.data?.length)
        assertEquals(5000, first.peek()?.data?.length)
    }

    @Test fun immediateExpiryKeepsLastQueuedWriteOnDisk() = runBlocking {
        val store = BrowseStore(folder.root, maxMemoryBytes = 8192)
        val latest = "latest".repeat(2000)
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val blocked = BrowseCodec<String>({ text ->
            started.countDown()
            check(release.await(5, TimeUnit.SECONDS))
            codec.encode(text)
        }, codec.decode)
        val slot = store.slot(group, "readme", codec)
        store.slot("other", "block", blocked).save("busy")
        try {
            assertTrue(started.await(5, TimeUnit.SECONDS))
            slot.save("first")
            slot.save(latest)
            store.invalidate(slot.key.substringBefore('-'), keepData = true)
        } finally {
            release.countDown()
        }
        store.slot(group, "missing", codec).read()
        assertNull(slot.peek())
        val restored = checkNotNull(slot.read())
        assertEquals(latest, restored.data)
        assertTrue(slot.stale(restored))
    }

    @Test fun freshValueIsSynchronousAndMenuRefreshNeverBlanksIt() = runBlocking {
        val slot = BrowseStore(folder.root).slot(group, "readme", codec)
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        slot.save("before")
        var calls = 0
        val loader = Loader(this) { force ->
            check(force)
            calls++
            started.complete(Unit)
            release.await()
            "after"
        }.cached(slot)
        loader.load()
        assertEquals("before", loader.data)
        assertFalse(loader.loading)
        assertEquals(0, calls)
        loader.refresh()
        withTimeout(5000) { started.await() }
        assertEquals("before", loader.data)
        assertFalse(loader.loading || loader.refreshing)
        release.complete(Unit)
        waitFor { !loader.silentRefreshing }
        assertEquals("after", slot.peek()?.data)
        assertEquals(1, calls)
    }

    @Test fun failedLivePollKeepsStepsAndClearsTheStaleSignalOnRecovery() = runBlocking {
        val slot = BrowseStore(folder.root).slot(group, "job", codec)
        var limited = true
        val loader = Loader(this) {
            if (limited) throw ApiException(429, "limited")
            "step 19"
        }.cached(slot, verifyCached = true)
        loader.accept("step 18", persist = false)
        loader.load()
        waitFor { !loader.silentRefreshing }
        assertEquals("step 18", loader.data)
        assertEquals(429, loader.silentErrorCode)
        assertNull(loader.error)
        limited = false
        loader.load(true)
        waitFor { !loader.silentRefreshing }
        assertEquals("step 19", loader.data)
        assertNull(loader.silentErrorCode)
    }

    @Test fun pullRefreshReplacesSilentWorkAndReportsFailureWithoutClearingContent() = runBlocking {
        val slot = BrowseStore(folder.root).slot(group, "readme", codec)
        slot.save("cached")
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        var calls = 0
        val loader = Loader(this) { force ->
            check(force)
            when (++calls) {
                1 -> {
                    started.complete(Unit)
                    release.await()
                    "obsolete"
                }
                2 -> {
                    release.await()
                    throw ApiException(503, "offline")
                }
                else -> "updated"
            }
        }.cached(slot)
        loader.load()
        loader.refreshSilently()
        withTimeout(5000) { started.await() }
        loader.refresh(fromPull = true)
        loader.refresh(fromPull = true)
        loader.refreshSilently()
        assertTrue(loader.refreshing)
        assertFalse(loader.silentRefreshing)
        assertEquals("cached", loader.data)
        release.complete(Unit)
        waitFor { !loader.refreshing }
        assertEquals(2, calls)
        assertEquals("offline", loader.error)
        assertEquals("cached", loader.data)
        assertEquals("cached", slot.peek()?.data)
        loader.refresh(fromPull = true)
        waitFor { !loader.refreshing }
        assertNull(loader.error)
        assertEquals("updated", slot.peek()?.data)
    }

    @Test fun pullOnCachedFeedFetchesOnlyTheNewestPageAndResumesAtItsCursor() = runBlocking {
        val slot = BrowseStore(folder.root).slot(group, "feed", BrowseCodec(serializer<BrowsePages<String>>()))
        val saved = BrowsePages(listOf("one", "two"), 2, true, 2, PageMetadata(nextCursor = "old"))
        slot.save(saved)
        val release = CompletableDeferred<Unit>()
        val pager = Pager<String>(this, 1)
        val requests = mutableListOf<Pair<String?, Boolean>>()
        pager.loadCached(slot, fetchAfter = { cursor, force ->
            requests += cursor to force
            release.await()
            if (cursor == null) PagerPage(listOf("new"), true, metadata = PageMetadata(nextCursor = "next"))
            else PagerPage(listOf("one"), false)
        })
        var commits = 0
        pager.pullRefresh { commits++ }
        pager.pullRefresh { commits++ }
        pager.refreshSilently()
        pager.loadMore()
        assertTrue(pager.refreshing)
        assertFalse(pager.silentRefreshing)
        assertEquals(saved.items, pager.items.toList())
        release.complete(Unit)
        waitFor { !pager.refreshing }
        assertEquals(1, commits)
        assertEquals(listOf(null to true), requests)
        assertEquals(listOf("new"), pager.items.toList())
        assertEquals(1, slot.peek()?.data?.pages)
        pager.loadMore()
        waitFor { !pager.loading }
        assertEquals(listOf(null to true, "next" to false), requests)
        assertEquals(listOf("new", "one"), pager.items.toList())
    }

    @Test fun firstPageCacheDoesNotReplayAnEntirePreviousSearch() = runBlocking {
        val slot = BrowseStore(folder.root).slot(group, "repos", BrowseCodec(serializer<BrowsePages<String>>()))
        slot.save(BrowsePages((1..9).map { "old-$it" }, 9, true, 9))
        val calls = mutableListOf<Pair<Int, Boolean>>()
        val pager = Pager(this, 1) { page, force ->
            calls.add(page to force)
            listOf("new-$page")
        }
        pager.loadCached(slot, verifyCached = true, cacheFirstPageOnly = true)
        assertEquals(listOf("old-1"), pager.items.toList())
        waitFor { !pager.silentRefreshing }
        assertEquals(listOf(1 to true), calls)
        pager.loadMore()
        waitFor { !pager.loading }
        assertEquals(listOf(1 to true, 2 to false), calls)
        assertEquals(2, pager.committedPages)
        assertEquals(listOf("new-1"), slot.peek()?.data?.items)
        assertEquals(1, slot.peek()?.data?.pages)
        assertFalse(slot.peek()!!.data.ended)
    }

    @Test fun livePagesRevalidateEvenFreshSnapshotsWithoutClearingRows() = runBlocking {
        val slot = BrowseStore(folder.root).slot(group, "runs", BrowseCodec(serializer<BrowsePages<String>>()))
        slot.save(BrowsePages(listOf("queued"), 1, true, 1))
        val release = CompletableDeferred<Unit>()
        val pager = Pager(this, 30) { page, force ->
            check(page == 1 && force)
            release.await()
            listOf("in_progress")
        }
        pager.loadCached(slot, verifyCached = true)
        assertEquals(listOf("queued"), pager.items.toList())
        assertTrue(pager.silentRefreshing)
        assertFalse(pager.loading || pager.refreshing)
        release.complete(Unit)
        waitFor { !pager.silentRefreshing }
        assertEquals(listOf("in_progress"), pager.items.toList())
    }

    @Test fun failedPullKeepsCachedPagesAndRetryRemainsVisible() = runBlocking {
        val slot = BrowseStore(folder.root).slot(group, "pages", BrowseCodec(serializer<BrowsePages<String>>()))
        val saved = BrowsePages(listOf("one", "two"), 2, true, 2)
        slot.save(saved)
        var fail = true
        val pager = Pager(this, 1) { page, force ->
            check(force)
            if (fail && page == 2) throw ApiException(503, "offline")
            listOf("new-$page")
        }
        pager.loadCached(slot)
        pager.pullRefresh(keepPages = true)
        waitFor { !pager.refreshing }
        assertEquals("offline", pager.error)
        assertEquals(saved, slot.peek()?.data)
        assertEquals(saved.items, pager.items.toList())
        fail = false
        pager.retry()
        assertTrue(pager.refreshing)
        waitFor { !pager.refreshing }
        assertNull(pager.error)
        assertEquals(listOf("new-1", "new-2"), pager.items.toList())
    }

    @Test fun diskRestoreSurvivesTimeoutAndCorruptSnapshotsFallBackToNetwork() = runBlocking {
        val store = BrowseStore(folder.root, maxMemoryBytes = 0)
        val slot = store.slot(group, "readme", codec, -1)
        slot.save("saved")
        assertNull(slot.peek())
        var calls = 0
        val loader = Loader<String>(this) { calls++; error("timeout") }.cached(slot)
        loader.load()
        waitFor { !loader.loading && !loader.silentRefreshing }
        assertEquals("saved", loader.data)
        assertNull(loader.error)
        assertEquals(1, calls)
        folder.root.listFiles()!!.single().writeText("{")
        val cold = Loader(this) { "new" }.cached(slot)
        cold.load()
        waitFor { !cold.loading }
        assertEquals("new", cold.data)
        assertEquals("new", slot.read()?.data)
    }

    @Test fun keysSeparateAccountsBranchesAndFiltersAndClearBlocksLateWrites() = runBlocking {
        val store = BrowseStore(folder.root)
        val slot = store.slot(group, browseKey("alice", null, "file"), codec)
        assertEquals(group, repoGroup("owner", "repo"))
        assertNotEquals(browseKey("a:b", "c"), browseKey("a", "b:c"))
        slot.save("alice")
        assertNull(store.slot(group, browseKey("bob", null, "file"), codec).read())
        assertNull(store.slot(group, browseKey("alice", "null", "file"), codec).read())
        assertNull(store.slot(group, browseKey("alice", null, "other"), codec).read())
        val before = slot.version()
        store.invalidate("")
        slot.save("old response", before)
        assertNull(slot.read())
        val generation = Session.generation
        try {
            Session.generation++
            slot.save("previous account")
            assertNull(slot.peek())
        } finally {
            Session.generation = generation
        }
        assertNull(slot.read())
    }

    @Test fun silentRefreshKeepsAllPagesAndCursorWhenTheSecondPageFails() = runBlocking {
        val slot = BrowseStore(folder.root).slot(group, "pages", BrowseCodec(serializer<BrowsePages<String>>()))
        val saved = BrowsePages(listOf("one", "two"), 2, false, null, PageMetadata(nextCursor = "old"))
        slot.save(saved)
        var fail = true
        val pager = Pager<String>(this, 1)
        pager.loadCached(slot, fetchAfter = { cursor, _ ->
            when (cursor) {
                null -> PagerPage(listOf("first"), true, metadata = PageMetadata(nextCursor = "new"))
                "new" -> if (fail) error("offline") else PagerPage(listOf("second"), false)
                else -> error("wrong cursor")
            }
        })
        pager.refresh()
        assertFalse(pager.loading || pager.refreshing)
        waitFor { !pager.silentRefreshing }
        assertEquals(saved.items, pager.items.toList())
        assertEquals("old", pager.metadata.nextCursor)
        assertNull(pager.error)
        fail = false
        pager.refresh()
        waitFor { !pager.silentRefreshing }
        assertEquals(listOf("first", "second"), slot.peek()?.data?.items)
        assertTrue(pager.end)
    }

    @Test fun cachedWindowUsesTheSameServerEndConditionAsLoadingOnePage() = runBlocking {
        val slot = BrowseStore(folder.root).slot(group, "pages", BrowseCodec(serializer<BrowsePages<String>>()))
        slot.save(BrowsePages(listOf("one", "two"), 2, false, null))
        val pager = Pager(this, 10, hasMore = { it < 2 }) { number, _ -> listOf("new-$number") }
        pager.loadCached(slot)
        pager.refresh()
        waitFor { !pager.silentRefreshing }
        assertEquals(listOf("new-1", "new-2"), pager.items.toList())
        assertTrue(pager.end)
        assertEquals(2, slot.peek()?.data?.pages)
    }

    @Test fun batchInvalidationStopsAChunkedScanBeforeItCanMixRevisions() = runBlocking {
        val store = BrowseStore(folder.root)
        val slot = store.slot(group, "pages", BrowseCodec(serializer<BrowsePages<String>>()))
        val other = store.slot("related", "readme", codec)
        val unrelated = store.slot("unrelated", "readme", codec)
        other.save("saved")
        unrelated.save("fresh")
        slot.save(BrowsePages(listOf("one"), 1, false, null))
        val requests = mutableListOf<Int>()
        val pager = Pager(this, 1, fetchPage = { number, _ ->
            requests += number
            PagerPage(listOf("two"), hasMore = number < 3) {
                store.invalidate(listOf(slot.key.substringBefore('-'), other.key.substringBefore('-')), keepData = true)
            }
        })
        pager.loadCached(slot)
        pager.loadChunked(pagesPerStep = 1, pauseMs = 0)
        waitFor { !pager.loading }
        assertEquals(listOf(2), requests)
        assertTrue(other.stale(other.read()!!))
        assertFalse(unrelated.stale(unrelated.read()!!))
        assertEquals(listOf("one"), slot.read()?.data?.items)
    }

    @Test fun expiringAGroupDuringFirstLoadDoesNotLeaveAnEmptyScreenOrRenewTheCache() = runBlocking {
        val store = BrowseStore(folder.root)
        val slot = store.slot(group, "initial", BrowseCodec(serializer<BrowsePages<String>>()))
        val pager = Pager(this, 10) { _, _ ->
            store.invalidate(slot.key.substringBefore('-'), keepData = true)
            listOf("first")
        }
        pager.loadCached(slot)
        waitFor { pager.loadedOnce && !pager.loading }
        assertEquals(listOf("first"), pager.items.toList())
        assertNull(slot.read())
    }

    @Test fun discussionReturnAndReopenKeepPaginationAndIsolateFilters() = runBlocking {
        val store = BrowseStore(folder.root)
        val pages = BrowseCodec(serializer<List<DiscussionPage<String>>>())
        val all = store.slot(group, "all", pages)
        val answered = store.slot(group, "answered", pages)
        fun pager() = DiscussionCursorPager<String>(this, 20) { it }
        var calls = 0
        val source: suspend (String?) -> DiscussionPage<String> = { cursor ->
            calls++
            if (cursor == null) DiscussionPage(listOf("one"), "after", true, 2)
            else DiscussionPage(listOf("two"), null, false, 2)
        }
        val list = pager()
        list.restart(source, slot = all)
        waitFor { list.loaded && !list.loading }
        list.loadMore()
        waitFor { list.items.size == 2 }
        list.restart(source, slot = all)
        val reopened = pager()
        reopened.restart(source, slot = all)
        assertEquals(listOf("one", "two"), reopened.items)
        assertFalse(reopened.loading || reopened.hasMore)
        assertEquals(2, calls)
        reopened.restart({ DiscussionPage(emptyList(), null, false, 0) }, slot = answered)
        waitFor { reopened.loaded && !reopened.loading }
        assertTrue(reopened.items.isEmpty())
        reopened.restart(source, slot = all)
        assertEquals(listOf("one", "two"), reopened.items)
    }

    @Test fun discussionPullKeepsCachedRowsAndRetriesFromTheFirstCursor() = runBlocking {
        val slot = BrowseStore(folder.root).slot(group, "topics", BrowseCodec(serializer<List<DiscussionPage<String>>>()))
        slot.save(listOf(DiscussionPage(listOf("cached"), "next", true, 2)))
        val release = CompletableDeferred<Unit>()
        val list = DiscussionCursorPager<String>(this, 20) { it }
        var calls = 0
        list.restart({ cursor ->
            check(cursor == null)
            release.await()
            if (++calls == 1) throw ApiException(503, "offline")
            DiscussionPage(listOf("updated"), null, false, 1)
        }, slot = slot)
        list.refresh(fromPull = true)
        assertTrue(list.refreshing)
        assertFalse(list.loading)
        assertEquals(listOf("cached"), list.items)
        release.complete(Unit)
        waitFor { !list.refreshing }
        assertEquals("offline", list.error)
        assertEquals(listOf("cached"), list.items)
        list.retry()
        assertTrue(list.loading)
        assertFalse(list.refreshing)
        waitFor { !list.loading }
        assertNull(list.error)
        assertEquals(listOf("updated"), list.items)
        assertEquals(2, calls)
    }

    @Test fun writeExpiresOnlyMatchingDataAndRejectsAnOlderResponse() = runBlocking {
        val store = BrowseStore(folder.root)
        val slot = store.slot(group, "dir", codec)
        val other = store.slot(repoGroup("owner", "elsewhere"), "dir", codec)
        slot.save("saved")
        other.save("other")
        store.dropMemory()
        assertEquals("saved", slot.read()?.data)
        val version = slot.version()
        store.invalidate(slot.key.substringBefore('-'), keepData = true)
        slot.save("late", version)
        assertTrue(slot.stale(slot.peek()!!))
        assertFalse(other.stale(other.read()!!))
        store.dropMemory()
        val restored = slot.read()!!
        assertEquals("saved", restored.data)
        assertTrue(slot.stale(restored))
        val loader = Loader(this) { force -> check(force); "refreshed" }.cached(slot)
        loader.load()
        assertEquals("saved", loader.data)
        assertFalse(loader.loading || loader.refreshing)
        waitFor { !loader.silentRefreshing }
        assertEquals("refreshed", slot.peek()?.data)
    }

    @Test fun loadingMoreDuringDiskRestoreContinuesAfterTheLastSavedCursor() = runBlocking {
        val store = BrowseStore(folder.root, maxMemoryBytes = 0)
        val slot = store.slot(group, "comments", BrowseCodec(serializer<List<DiscussionPage<String>>>()))
        val first = DiscussionPage(listOf("one"), "first", true, 3)
        val second = DiscussionPage(listOf("two"), "second", true, 3)
        slot.save(listOf(first, second))
        val pager = DiscussionCursorPager<String>(this, 20) { it }
        val cursors = mutableListOf<String?>()
        pager.restart({ cursor ->
            cursors += cursor
            DiscussionPage(listOf("three"), null, false, 3)
        }, first, slot)
        pager.loadMore()
        waitFor { !pager.hasMore }
        assertEquals(listOf("second"), cursors)
        assertEquals(listOf("one", "two", "three"), pager.items)
        assertEquals(3, slot.read()?.data?.size)
    }

    @Test fun staleRefreshCannotReplaceNewerContentAfterLocalMutation() = runBlocking {
        val store = BrowseStore(folder.root)
        val slot = store.slot(group, "thread", codec)
        val release = CompletableDeferred<Unit>()
        slot.save("saved")
        val loader = Loader(this) { release.await(); "late" }.cached(slot)
        loader.load()
        loader.refresh()
        store.invalidate(slot.key.substringBefore('-'), keepData = true)
        slot.save("edited")
        release.complete(Unit)
        waitFor { !loader.silentRefreshing }
        assertEquals("edited", slot.peek()?.data)
        assertEquals("saved", loader.data)
        assertEquals(0, loader.successVersion)
    }

    @Test fun deletedListIsEvictedAndRetryRestartsAtPageOne() = runBlocking {
        val slot = BrowseStore(folder.root).slot(group, "pages", BrowseCodec(serializer<BrowsePages<String>>()))
        slot.save(BrowsePages(listOf("one", "two"), 2, true, 2))
        var deleted = true
        val pager = Pager(this, 5) { page, _ ->
            check(page == 1)
            if (deleted) throw ApiException(410, "gone")
            listOf("new")
        }
        pager.loadCached(slot)
        pager.refresh()
        waitFor { !pager.silentRefreshing }
        assertEquals("gone", pager.error)
        assertTrue(pager.items.isEmpty())
        assertNull(slot.read())
        deleted = false
        pager.retry()
        waitFor { !pager.loading }
        assertEquals(listOf("new"), pager.items.toList())
    }
}
