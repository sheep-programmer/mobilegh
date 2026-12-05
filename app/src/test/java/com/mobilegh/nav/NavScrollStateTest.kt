package com.mobilegh.nav

import com.mobilegh.MainDispatcherRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Rule
import org.junit.Test

class NavScrollStateTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @Test fun sameEntryAndKeyReuseTheExistingScrollState() {
        val entry = Entry(Screen.Repo("octo", "hello"))
        val first = entryScrollState(entry, "readme")

        val restored = entryScrollState(entry, "readme")

        assertSame(first, restored)
        entry.dispose()
    }

    @Test fun differentKeysAndEntriesAreIsolated() {
        val entry = Entry(Screen.Repo("octo", "hello"))
        val readme = entryScrollState(entry, "readme")
        val wiki = entryScrollState(entry, "wiki:home")

        val otherEntry = Entry(Screen.Repo("octo", "hello"))
        val otherReadme = entryScrollState(otherEntry, "readme")

        assertNotSame(readme, wiki)
        assertNotSame(readme, otherReadme)
        entry.dispose()
        otherEntry.dispose()
    }

    @Test fun lazyListStatesReuseByKeyAndStartAtRequestedPosition() {
        val entry = Entry(Screen.Repo("octo", "hello"))
        val first = entryLazyListState(entry, "readme", initialIndex = 3, initialOffset = 24)
        val restored = entryLazyListState(entry, "readme", initialIndex = 0, initialOffset = 0)
        val other = entryLazyListState(entry, "wiki", initialIndex = 0, initialOffset = 0)

        assertSame(first, restored)
        assertEquals(3, first.firstVisibleItemIndex)
        assertEquals(24, first.firstVisibleItemScrollOffset)
        assertNotSame(first, other)
        entry.dispose()
    }
}
