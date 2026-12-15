package com.mobilegh.data

import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import org.junit.Assert.*
import org.junit.Test

internal class MemoryRecords : LocalRecordStorage {
    val values = java.util.concurrent.ConcurrentHashMap<String, String>()
    override fun read(key: String) = values[key]
    override fun write(key: String, value: String) { values[key] = value }
    override fun remove(key: String) { values.remove(key) }
    override fun keys(): Collection<String> = values.keys
}
class HistoryStoreTest {
    private val storage = MemoryRecords()
    private val store = HistoryStore(storage)

    @Test fun navigationDefersStorageAndRepeatedVisitsDoNotReadWriteOrSignalAgain() {
        store.search("alice", "kotlin", 0)
        store.repository("alice", "mona", "older")
        var reads = 0
        var writes = 0
        val counted = object : LocalRecordStorage by storage {
            override fun read(key: String): String? {
                reads++
                return storage.read(key)
            }
            override fun write(key: String, value: String) {
                writes++
                storage.write(key, value)
            }
        }
        val queue = ArrayDeque<Runnable>()
        val history = HistoryStore(counted) { queue.addLast(it) }
        assertTrue(history.visit("alice", "mona", "first"))
        assertFalse(history.visit("ALICE", "mona", "first"))
        assertTrue(history.visit("alice", "mona", "second"))
        assertEquals(0, reads)
        assertEquals(0, writes)
        assertEquals(1, queue.size)
        queue.removeFirst().run()
        val merged = history.read("ALICE")
        assertEquals(listOf("second", "first", "older"), merged.repositories.map { it.name })
        assertEquals("kotlin", merged.searches.single().query)
        assertEquals(0, writes)
        queue.removeFirst().run()
        repeat(50) { assertFalse(history.visit("alice", "mona", "second")) }
        assertFalse(history.visit("alice", "mona", ".."))
        assertSame(merged, history.read("alice"))
        assertTrue(queue.isEmpty())
        assertEquals(1, reads)
        assertEquals(1, writes)
        assertEquals(merged, HistoryStore(storage).read("alice"))
    }

    @Test fun queuedVisitsAreImmediatelyVisibleAndUndoStaysOrderedAcrossAccounts() {
        store.repository("alice", "old", "repo")
        val queue = ArrayDeque<Runnable>()
        val history = HistoryStore(storage) { queue.addLast(it) }
        history.visit("Alice", "private", "repo")
        history.visit("bob", "public", "repo")
        val before = history.read("alice").repositories
        assertEquals(listOf("private/repo", "old/repo"), before.map { it.fullName })
        history.clearRepositories("alice")
        history.search("bob", "public", 0)
        history.restoreRepositories("alice", before)
        history.visit("alice", "OLD", "REPO")
        history.removeRepository("ALICE", RecentRepository("private", "repo"))
        assertEquals("OLD/REPO", history.read("alice").repositories.single().fullName)
        assertEquals("public/repo", history.read("bob").repositories.single().fullName)
        while (queue.isNotEmpty()) queue.removeFirst().run()
        val reopened = HistoryStore(storage)
        assertEquals(history.read("alice"), reopened.read("alice"))
        assertEquals(history.read("bob"), reopened.read("bob"))
        assertTrue(reopened.read("alice").searches.isEmpty())
        assertEquals("public", reopened.read("bob").searches.single().query)
    }

    @Test fun delayedInitialReadCannotResurrectClearedRepositories() {
        store.repository("alice", "old", "repo")
        store.search("alice", "keep", 0)
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val first = AtomicBoolean(true)
        val delayed = object : LocalRecordStorage by storage {
            override fun read(key: String): String? {
                val value = storage.read(key)
                if (first.getAndSet(false)) {
                    started.countDown()
                    check(release.await(10, TimeUnit.SECONDS))
                }
                return value
            }
        }
        val queue = ArrayDeque<Runnable>()
        val history = HistoryStore(delayed) { queue.addLast(it) }
        history.visit("alice", "mona", "one")
        val loading = CompletableFuture.runAsync(queue.removeFirst())
        try {
            assertTrue(started.await(5, TimeUnit.SECONDS))
            history.visit("alice", "mona", "two")
            assertEquals(listOf("two", "one", "repo"), history.read("alice").repositories.map { it.name })
            history.clearRepositories("alice")
        } finally {
            release.countDown()
        }
        loading.get(5, TimeUnit.SECONDS)
        while (queue.isNotEmpty()) queue.removeFirst().run()
        val saved = HistoryStore(storage).read("alice")
        assertTrue(saved.repositories.isEmpty())
        assertEquals("keep", saved.searches.single().query)
        assertEquals(saved, history.read("alice"))
    }

    @Test fun searchesRememberTheirTypeDeduplicateAndMoveToTheFront() {
        store.search("alice", " kotlin ", 0)
        store.search("alice", "other", 1)
        store.search("alice", "kotlin", 0)
        assertEquals(listOf(SearchHistoryEntry("kotlin", 0), SearchHistoryEntry("other", 1)), store.read("ALICE").searches)
        store.search("alice", "kotlin", 4)
        assertEquals(3, store.read("alice").searches.size)
    }
    @Test fun discoverySearchesRememberTheirOwnTypes() {
        val types = listOf(SearchType.COMMIT, SearchType.DISCUSSION, SearchType.TOPIC)
        types.forEach { store.search("alice", "kotlin", it) }
        assertEquals(types.reversed(), store.read("alice").searches.map { it.type })
    }
    @Test fun historiesAreBoundedAndInvalidInputsDoNotReplaceThem() {
        repeat(25) { store.search("alice", "query $it", 0) }
        assertEquals(20, store.read("alice").searches.size)
        store.search("alice", "invalid", SearchType.TOPIC + 1)
        store.search("alice", "invalid", -1)
        store.search("alice", "x".repeat(513), 0)
        store.search("alice", "", 0)
        assertEquals("query 24", store.read("alice").searches.first().query)
    }
    @Test fun repositoriesIgnoreCaseForIdentityAndKeepMostRecentlyUsedOrder() {
        store.repository("alice", "mona", "repo")
        store.repository("alice", "mona", "other")
        store.repository("alice", "MONA", "REPO")
        assertEquals(listOf("MONA/REPO", "mona/other"), store.read("alice").repositories.map { it.fullName })
        repeat(60) { store.repository("alice", "mona", "repo$it") }
        assertEquals(50, store.read("alice").repositories.size)
    }
    @Test fun accountsAndHistoryKindsStayIndependentWhenCleared() {
        store.search("alice", "secret-repo", 0)
        store.repository("alice", "mona", "repo")
        store.search("bob", "public", 0)
        store.clearSearches("alice")
        assertEquals(1, store.read("alice").repositories.size)
        assertEquals("public", store.read("bob").searches.single().query)
        store.clearRepositories("alice")
        assertTrue(store.read("alice").repositories.isEmpty())
    }
    @Test fun corruptHistoryDoesNotBreakOpeningTheApp() {
        storage.values["history:alice"] = "{invalid"
        assertEquals(HistoryData(), store.read("alice"))
        assertEquals("{invalid", storage.values["history:alice"])
    }
    @Test fun removingAndRestoringHistoryReturnsUpdatedSnapshot() {
        store.search("alice", "compose", 0)
        store.search("alice", "kotlin", 0)
        val beforeSearches = store.read("alice").searches
        val afterRemove = store.removeSearch("alice", SearchHistoryEntry("compose", 0))
        assertEquals(listOf(SearchHistoryEntry("kotlin", 0)), afterRemove.searches)
        assertEquals(beforeSearches, store.restoreSearches("alice", beforeSearches).searches)

        store.repository("alice", "mona", "first")
        store.repository("alice", "mona", "second")
        val beforeRepos = store.read("alice").repositories
        val afterRepoRemove = store.removeRepository("alice", RecentRepository("mona", "first"))
        assertEquals(listOf("mona/second"), afterRepoRemove.repositories.map { it.fullName })
        assertEquals(beforeRepos, store.restoreRepositories("alice", beforeRepos).repositories)
    }
}
