package com.mobilegh.ui.components

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class SelectionTranslationTest {
    @Test fun translationInterceptsOnlyTheSynchronousSelectionAndNeverRestoresTheClipboard() {
        val capture = SelectionCapture()
        var system = "original clipboard"
        fun copy(value: String) { if (!capture.intercept(value)) system = value }
        assertEquals("  first\n第二段  ", capture.extract { copy("  first\n第二段  ") })
        assertNull(capture.extract { copy("   ") })
        assertNull(capture.extract {})
        assertEquals("original clipboard", system)
        assertThrows(IllegalStateException::class.java) { capture.extract { error("cancel") } }
        copy("ordinary copy")
        assertEquals("ordinary copy", system)
    }

    @Test fun targetMatchesTheAppUnlessTheSourceAlreadyUsesIt() {
        assertEquals("en", selectionTarget("zh-Hant", "zh"))
        assertEquals("zh", selectionTarget("en-US", "en"))
        assertEquals("zh", selectionTarget("ja", "zh"))
        assertEquals("en", selectionTarget("zh", "en"))
    }

    @Test fun comparisonHandlesSameLanguageFailureAndRetry() = runBlocking {
        assertEquals(ComparisonState.Ready("abc"), compareSelection("abc", "en", "en") { error("unused") })
        assertEquals(ComparisonState.Failure("config error"), compareSelection("abc", "ja", "zh") { throw IllegalStateException("config error") })
        val failed = compareSelection("abc", "en", "zh") { throw java.io.IOException("network down") }
        assertTrue(failed is ComparisonState.Failure)
        assertEquals(ComparisonState.Ready("译"), compareSelection("abc", "en", "zh") { "译" })
    }

    @Test fun longTextKeepsSurrogatePairsAndCancellation() = runBlocking {
        val original = "a".repeat(4095) + "🌍" + "b".repeat(16000)
        val parts = mutableListOf<String>()
        assertEquals(ComparisonState.Ready(original), compareSelection(original, "en", "zh") { parts += it; it })
        assertTrue(parts.all { it.length <= 4096 && !it.last().isHighSurrogate() })
        try {
            compareSelection("abc", "en", "zh") { throw CancellationException() }
            fail()
        } catch (_: CancellationException) { }
    }

    @Test fun combiningMarksAreBoundedWithoutDamagingNormalAccentsOrEmoji() {
        val safe = "café e\u0301 🌍🛠️"
        assertSame(safe, limitCombiningMarks(safe))
        assertEquals("a" + "\u0301".repeat(3) + "b", limitCombiningMarks("a" + "\u0301".repeat(10000) + "b"))
        val paragraph = HtmlParser.parse("<p>a" + "&#769;".repeat(100) + "</p>", "https://example.org/").blocks.single() as HtmlBlock.Paragraph
        assertEquals("a" + "\u0301".repeat(3), (paragraph.inlines.single() as Inline.Text).text)
    }

    @Test fun equalLengthHashCollisionsCannotSwapCommentBodies() {
        val first = "<p>Aa</p>"
        val second = "<p>BB</p>"
        assertEquals(first.hashCode(), second.hashCode())
        val a = HtmlParser.parseCached(first, "https://example.org/")
        val b = HtmlParser.parseCached(second, "https://example.org/")
        assertNotEquals(a.blocks, b.blocks)
        assertSame(a, HtmlParser.cached(first, "https://example.org/"))
    }
}
