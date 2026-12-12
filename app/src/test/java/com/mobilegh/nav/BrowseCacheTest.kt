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
import kotlinx.coroutines.CompletableDeferred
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
