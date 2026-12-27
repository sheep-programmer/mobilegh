package com.mobilegh.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ExplorePageCacheTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun restoresAnOlderPublicPageAfterReopeningTheCache() {
        val file = folder.newFile("explore.json")
        val result = SearchResult(totalCount = 124, items = listOf(
            Repo(fullName = "org/public", permissions = Permissions(admin = true)),
            Repo(fullName = "org/private", isPrivate = true),
        ))
        ExplorePageCache(file).write("scope", result, now = 1_000, seed = 12345)

        val cached = checkNotNull(ExplorePageCache(file).read("scope", now = 901_000))
        assertEquals(listOf(Repo(fullName = "org/public")), cached.result.items)
        assertEquals(124, cached.result.totalCount)
        assertEquals(12345, cached.seed)
        assertTrue(cached.stale)
        assertNull(ExplorePageCache(file).read("different-scope", now = 901_000))
        val week = 7 * 24 * 60 * 60_000L
        assertTrue(checkNotNull(ExplorePageCache(file).read("scope", now = 1_000 + week)).stale)
        assertNull(ExplorePageCache(file).read("scope", now = 1_000 + week + 1))
    }

    @Test fun invalidatedWriteLeavesThePreviousPageIntact() {
        val file = folder.newFile("explore.json")
        val cache = ExplorePageCache(file)
        val previous = SearchResult(totalCount = 1, items = listOf(Repo(fullName = "org/previous")))
        val replacement = SearchResult(totalCount = 1, items = listOf(Repo(fullName = "org/replacement")))
        cache.write("scope", previous, now = 1_000)

        var checks = 0
        cache.write("scope", replacement, now = 2_000, isCurrent = { ++checks == 1 })

        assertEquals(2, checks)
        assertEquals(previous, cache.read("scope", now = 2_000)?.result)
        assertEquals(listOf(file.name), folder.root.list()?.toList())
    }

    @Test fun weekRolloverOnlyReusesThePreviousQueryAndAlwaysRevalidatesIt() {
        val cache = ExplorePageCache(folder.newFile("explore.json"))
        val previous = "is:public created:>2026-11-06 stars:>30"
        val current = "is:public created:>2026-11-13 stars:>30"
        val result = SearchResult(totalCount = 90, items = listOf(Repo(fullName = "org/project")))
        cache.write(previous, result, now = 1_000, seed = 42)
        val page = checkNotNull(cache.read(current, now = 2_000, previousQuery = previous))
        assertTrue(page.stale)
        assertEquals(previous, page.query)
        assertEquals(42, page.seed)
        assertEquals(result.items, page.result.items)
        assertNull(cache.read(current, now = 2_000, previousQuery = "topic:android"))
        assertNull(cache.read(current, now = 1_001 + 7 * 86_400_000L, previousQuery = previous))
    }

    @Test fun paginationKeepsTheOriginalPageSizeAcrossAppUpdates() {
        val file = folder.newFile("page.json")
        val cache = ExplorePageCache(file)
        file.writeText("""{"query":"q","at":1000,"result":{"totalCount":45,"items":[{"name":"old"}]}}""")
        val old = checkNotNull(cache.read("q", now = 1_001))
        assertEquals(30, old.perPage)
        cache.write("q", old.result, now = 2_000, perPage = 20)
        assertEquals(20, cache.read("q", now = 2_001)?.perPage)
    }
}
