package com.mobilegh.ui.components

import com.mobilegh.ui.theme.LightGh
import org.junit.Assert.assertEquals
import org.junit.Test

class EmojiMarkdownTest {
    @Test fun markdownUsesTheStatusCatalogInNestedStylesAndLabels() {
        val result = mdInline("**:otter:** [:+1::hedgehog:](https://example.org/:otter:) :woman_technologist:", LightGh)
        assertEquals("🦦 👍🦔 👩\u200D💻", result.text)
        assertEquals("https://example.org/:otter:", result.getStringAnnotations(MD_LINK_TAG, 0, result.length).single().item)
    }

    @Test fun literalShortcodesArePreserved() {
        val text = mdInline("`:otter:` \\:otter: :no_such_emoji: :smile:", LightGh).text
        assertEquals(":otter: :otter: :no_such_emoji: 😄", text.replace("\u2009", ""))
        assertEquals("12:34:56", mdInline("12:34:56", LightGh).text)
        assertEquals("https://example.org/:otter: 🦦", mdInline("https://example.org/:otter: :otter:", LightGh).text)
    }

    @Test fun statusTextLeavesFormattingAndLinksIntact() {
        val text = "**Hello** :otter::+1: https://example.org/:otter: \\:otter: :unknown:"
        assertEquals("**Hello** 🦦👍 https://example.org/:otter: \\:otter: :unknown:", statusMessage(text).text)
    }

    @Test fun htmlUsesAliasOnlyWhenGlyphIsMissing() {
        val html = "<p><g-emoji alias='otter'></g-emoji> <g-emoji alias='otter'>🦔</g-emoji> <code>:otter:</code></p>"
        val paragraph = HtmlParser.parse(html, "https://github.com/").blocks.single() as HtmlBlock.Paragraph
        assertEquals("🦦 🦔 :otter:", paragraph.inlines.filterIsInstance<Inline.Text>().joinToString("") { it.text })
    }
}
