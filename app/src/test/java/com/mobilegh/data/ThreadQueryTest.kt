package com.mobilegh.data

import org.junit.Assert.*
import org.junit.Test

class ThreadQueryTest {
    @Test fun exactNumbersArePositiveAndContainNoQualifiers() {
        for (value in listOf("27", " #27 ", "#027")) assertEquals(27, IssueQuery(text = value).exactNumber())
        assertEquals(1051, IssueQuery(text = "#1051").exactNumber())
        for (value in listOf("#", "", "#0", "0", "-1", "+1", "##27", "a#27", "27 is:pr", "2147483648")) {
            assertNull(value, IssueQuery(text = value).exactNumber())
        }
    }

    @Test fun languageQualifierIsScopedAndRemovable() {
        val all = IssueQuery(pulls = true, language = "Kotlin")
        assertTrue("language:Kotlin" in all.searchQuery())
        assertTrue("language:\"Jupyter Notebook\"" in all.copy(language = "Jupyter Notebook").searchQuery())
        assertNull(all.copy(language = "Kotlin repo:x/y").normalized().language)
        assertNull(all.copy(pulls = false).normalized().language)
        val local = all.copy(repo = "a/b", language = "zh")
        assertFalse(local.needsSearch)
        assertFalse("language:" in local.copy(text = "test").searchQuery())
        assertTrue(local.copy(text = "test").needsSearch)
        assertEquals(FilterKind.Language, local.activeFilters().single().kind)
        assertEquals(local.cleared(), local.without(local.activeFilters().single()))
    }

    @Test fun scriptDetectionDistinguishesKanaHangulAndMixedText() {
        for ((lang, body) in mapOf("ja" to "変更しました", "ko" to "한국어", "zh" to "修复 PR", "en" to "Fix", "ru" to "Правка", "other" to "مرحبا")) {
            assertEquals(listOf(lang), CONTENT_LANGUAGES.filter { matchesContentLanguage("", body, it) })
        }
        assertTrue(matchesContentLanguage("文档", "docs", "zh"))
        assertTrue(matchesContentLanguage("123", null, null))
        assertTrue(matchesContentLanguage("hello", "a".repeat(600) + "中文", "en"))
    }
}
