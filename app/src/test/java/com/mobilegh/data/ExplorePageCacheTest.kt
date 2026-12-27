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
}
