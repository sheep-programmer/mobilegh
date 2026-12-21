package com.mobilegh.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class CodeSelectionChunkTest {

    @Test
    fun chunkingCoversEveryLineContiguouslyWithoutGapsOrOverlap() {
        for (lineCount in listOf(0, 1, 39, 40, 41, 120, 255, 513)) {
            val count = codeSelectionChunkCount(lineCount)
            val covered = mutableListOf<Int>()
            for (chunkIdx in 0 until count) {
                val range = codeSelectionChunkRange(chunkIdx, lineCount)
                assertTrue("chunk $chunkIdx for $lineCount lines should be non-empty", !range.isEmpty())
                assertTrue("chunk size should not exceed limit", range.count() <= CODE_SELECTION_CHUNK_LINES)
                covered.addAll(range)
            }
            assertEquals("all lines covered for $lineCount", (0 until lineCount).toList(), covered)
        }
    }

    @Test
    fun scrollTargetMapsOneBasedLinesToChunkAndOffset() {
        assertEquals(0 to 0, codeSelectionScrollTarget(1, 0))
        assertEquals(0 to 0, codeSelectionScrollTarget(0, 100))
        assertEquals(0 to 0, codeSelectionScrollTarget(1, 100))
        assertEquals(0 to 39, codeSelectionScrollTarget(40, 100))
        assertEquals(1 to 0, codeSelectionScrollTarget(41, 100))
        assertEquals(6 to 14, codeSelectionScrollTarget(255, 300))
        assertEquals(2 to 19, codeSelectionScrollTarget(999, 100))
    }

    @Test
    fun noSelectionContainerDirectlyWrapsLazyListInMainSources() {
        val roots = listOf(File("src/main/java"), File("app/src/main/java"))
        val srcRoot = roots.firstOrNull { it.isDirectory }
            ?: error("Could not locate main java source root")
        val offenders = mutableListOf<String>()
        val lazyRegex = Regex("""\b(LazyColumn|ScrollbarLazyColumn|LazyRow|LazyVerticalGrid)\s*\(""")
        srcRoot.walkTopDown().filter { it.isFile && it.extension == "kt" }.forEach { file ->
            val lines = file.readLines()
            lines.forEachIndexed { idx, line ->
                if ("SelectionContainer" in line && !line.trimStart().startsWith("import ") && !line.trimStart().startsWith("//")) {
                    val window = lines.subList(idx, minOf(lines.size, idx + 6)).joinToString("\n")
                    if (lazyRegex.containsMatchIn(window)) {
                        offenders.add("${file.path}:${idx + 1}")
                    }
                }
            }
        }
        assertTrue(
            "SelectionContainer must not wrap Lazy lists (causes SelectionManager NoSuchElementException on drag): $offenders",
            offenders.isEmpty(),
        )
    }
}
