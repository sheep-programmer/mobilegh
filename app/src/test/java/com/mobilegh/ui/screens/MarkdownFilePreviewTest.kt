package com.mobilegh.ui.screens

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MarkdownFilePreviewTest {
    @Test fun zoomAppliesToMarkdownFilesAtAnyDepth() {
        for (path in listOf("Guide.md", "README/Intro.MARKDOWN", "docs/v1.2/notes.MDown", "readme-tips.mkd", "README.md", "docs/ReadMe.zh-CN.MD", "docs/readme.markdown")) {
            assertTrue(path, isZoomableMarkdown(path))
        }
    }

    @Test fun otherPreviewFormatsKeepTheirOwnViewer() {
        for (path in listOf("guide.rst", "notes.adoc", "guide.md/source.kt", "file.md.txt")) {
            assertFalse(path, isZoomableMarkdown(path))
        }
    }
}
