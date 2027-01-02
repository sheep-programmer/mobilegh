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

    @Test fun everyEntryHasACategoryAndChineseSearchKeywords() {
        for (category in GitHubEmoji.Category.entries) {
            assertTrue("category ${category.id} should not be empty", GitHubEmoji.entriesFor(category).isNotEmpty())
        }
        assertEquals(GitHubEmoji.entries.size, GitHubEmoji.Category.entries.sumOf { GitHubEmoji.entriesFor(it).size })
        assertTrue(GitHubEmoji.entries.all { it.keywords.isNotEmpty() })

        assertEquals(GitHubEmoji.Category.Smileys, GitHubEmoji.find("grinning")?.category)
        assertEquals(GitHubEmoji.Category.People, GitHubEmoji.find("+1")?.category)
        assertEquals(GitHubEmoji.Category.Travel, GitHubEmoji.find("rocket")?.category)
        assertEquals(GitHubEmoji.Category.GitHub, GitHubEmoji.find("octocat")?.category)
    }

    @Test fun searchSupportsChineseKeywordsSlangMultiTokenAndEnglishTags() {
        assertTrue(GitHubEmoji.search("点赞").any { it.unicode == "👍" })
        assertEquals("👍", GitHubEmoji.search("点赞").first().unicode)
        assertEquals("🚀", GitHubEmoji.search("火箭").first().unicode)
        assertTrue(GitHubEmoji.search("笑哭").any { it.unicode == "😂" })
        assertTrue(GitHubEmoji.search("爱心").any { it.unicode == "❤️" })
        assertTrue(GitHubEmoji.search("吃瓜").any { it.unicode == "🍉" })
        assertTrue(GitHubEmoji.search("狗头").any { it.unicode == "🐶" })
        assertTrue(GitHubEmoji.search("对勾").any { it.unicode == "✅" })
        assertEquals(":octocat:", GitHubEmoji.search("章鱼猫").first().shortcode)
        assertTrue(GitHubEmoji.search("松鼠").any { it.shortcode == ":shipit:" })
        assertTrue(GitHubEmoji.search("微笑 天使").any { it.unicode == "😇" })
        assertTrue(GitHubEmoji.search("happy").any { it.unicode == "😀" })
    }
}
