package com.mobilegh.ui

import com.mobilegh.ui.screens.parseCsv
import com.mobilegh.ui.screens.parseNotebook
import com.mobilegh.ui.screens.parseNotebookMarkdownBlocks
import com.mobilegh.ui.screens.NotebookMarkdownBlock
import org.junit.Assert.assertEquals
import org.junit.Test

class RichPreviewTest {
    @Test fun csvHandlesQuotesAndNewlines() {
        assertEquals(listOf(listOf("a", "b"), listOf("x,y", "z")), parseCsv("a,b\n\"x,y\",z\n"))
    }
    @Test fun notebookParsesCellsAndOutputs() {
        val cells = parseNotebook("""{"cells":[{"cell_type":"code","source":["print(1)"],"execution_count":1,"outputs":[{"text":["1\n"]}]}]}""")
        assertEquals("code", cells.single().type); assertEquals("1\n", cells.single().outputs.single())
    }
    @Test fun notebookMarkdownParsesHeadingAndParagraphBlocks() {
        val blocks = parseNotebookMarkdownBlocks("# Sample Notebook\n\nHello **world**")
        assertEquals(NotebookMarkdownBlock.Heading(1, "Sample Notebook"), blocks[0])
        assertEquals(NotebookMarkdownBlock.Paragraph("Hello **world**"), blocks[1])
    }
}
