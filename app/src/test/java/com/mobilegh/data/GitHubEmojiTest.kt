package com.mobilegh.data

import org.junit.Assert.*
import org.junit.Test

class GitHubEmojiTest {
    @Test fun bundledAliasesAreUniqueAndRoundTrip() {
        val aliases = mutableSetOf<String>()
        val entries = GitHubEmoji.entries
        assertTrue(entries.size >= 1893)
        for (entry in entries) {
            for (alias in entry.aliases) {
                assertTrue(alias, aliases.add(alias))
                assertSame(alias, entry, GitHubEmoji.find(":$alias:"))
                if (entry.unicode != null) {
                    assertEquals(entry.unicode, GitHubEmoji.decode(alias))
                    assertEquals(entry.unicode, GitHubEmoji.decode(entry.unicode))
                } else {
                    assertEquals("https://github.githubassets.com/images/icons/emoji/$alias.png?v8", entry.imageUrl)
                }
            }
        }
        assertTrue(aliases.size >= 1936)
    }

    @Test fun preservesSequencesAndAcceptsAliases() {
        assertEquals("🦦", GitHubEmoji.decode(" :OTTER: "))
        assertEquals("👩\u200D💻", GitHubEmoji.decode("woman_technologist"))
        assertEquals("🏳️\u200D🌈", GitHubEmoji.decode(":rainbow_flag:"))
        assertEquals("❤️", GitHubEmoji.decode("heart"))
        assertEquals("🇯🇵", GitHubEmoji.decode(":jp:"))
        assertEquals("👍", GitHubEmoji.decode(":+1:"))
        assertEquals("👎", GitHubEmoji.decode(":-1:"))
        assertEquals("💻", GitHubEmoji.decode(":laptop:"))
        assertEquals("👍🏽", GitHubEmoji.decode("👍🏽"))
        assertEquals(":unknown:", GitHubEmoji.decode(":unknown:"))
        assertEquals(":cat", GitHubEmoji.decode(":cat"))
        assertEquals("", GitHubEmoji.decode(null))
        assertNull(GitHubEmoji.find(":../octocat:"))
    }

    @Test fun pickerFindsAliasesAndGlyphsWithoutDuplicatingEntries() {
        assertEquals(":otter:", GitHubEmoji.search(" :OtTeR: ").first().shortcode)
        assertEquals(":woman_technologist:", GitHubEmoji.search("woman technologist").first().shortcode)
        assertEquals("👍", GitHubEmoji.search("thumbsup").single().unicode)
        assertEquals("👍", GitHubEmoji.search("👍").single().unicode)
        assertTrue(GitHubEmoji.search("does_not_exist_zzz").isEmpty())
        assertNotNull(GitHubEmoji.search("octocat").single().imageUrl)
    }
}
