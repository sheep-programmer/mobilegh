package com.mobilegh.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.jsoup.Jsoup

class NativeHtmlAlertTest {
    @Test fun parsesAlertAndSuperscript() {
        val parsed = HtmlParser.parse("<div class='markdown-alert markdown-alert-warning'><p class='markdown-alert-title'>Warning</p><p>x<sup>2</sup></p></div>", "https://github.com/")
        val alert = parsed.blocks.filterIsInstance<com.mobilegh.ui.components.HtmlBlock.Alert>().single()
        assertTrue(alert.children.none { it is com.mobilegh.ui.components.HtmlBlock.Paragraph && it.inlines.filterIsInstance<com.mobilegh.ui.components.Inline.Text>().joinToString { text -> text.text }.contains("Warning") })
    }

    @Test fun taskListItemsAreMarkedWithoutBullet() {
        val root = Jsoup.parse("<ul><li class='task-list-item'><input type='checkbox'>done</li><li>plain</li></ul>")
        assertTrue(HtmlParser.isTaskListItem(root.selectFirst("li")!!))
        assertTrue(!HtmlParser.isTaskListItem(root.select("li")[1]))
    }
}
