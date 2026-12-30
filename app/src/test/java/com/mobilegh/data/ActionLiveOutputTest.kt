package com.mobilegh.data

import com.mobilegh.ui.screens.TerminalLogs
import org.junit.Assert.*
import org.junit.Test

class ActionLiveOutputTest {
    @Test fun visibleOutputReusesThePreviewUntilPublishedStepsChange() {
        val logs = TerminalLogs()
        logs.unpublished = 2
        logs.acceptLive(requireNotNull(decodeLiveOutput("""{"step":2,"rows":[["preview","",""]]}""", 2)))
        val preview = logs.visibleOutputs()
        assertSame(preview, logs.visibleOutputs())
        logs.publishStep(1, parseStepLog("first", 1))
        val combined = logs.visibleOutputs()
        assertEquals(setOf(1, 2), combined.keys)
        assertSame(combined, logs.visibleOutputs())
        assertEquals(setOf(2), preview.keys)
        logs.clearPreview()
        assertEquals(setOf(1), logs.visibleOutputs().keys)
        assertEquals(setOf(1, 2), combined.keys)
    }

    @Test fun openingSearchDoesNotReadAnyRowsUntilThereIsAQuery() {
        val archive = object : AbstractList<ActionLine>() {
            override val size = 100000
            override fun get(index: Int): ActionLine = error("Unexpected row read")
        }
        assertTrue(archive.targets("").isEmpty())
    }

    @Test fun onlyBuildsUrlsForTheSelectedJob() {
        assertEquals("https://github.com/acme/widgets/actions/runs/4/job/8", liveJobUrl("acme", "widgets", 4, 8))
        listOf("", "..", ".", "org/other", "repo?next=", "x%23", "x#end").forEach {
            assertNull(liveJobUrl("org", it, 4, 8))
        }
        assertEquals(liveJobUrl("org", "repo", 4, 8),
            liveJobUrl("org", "repo", 4, 8, "https://github.com/org/repo/runs/4/jobs/8#step:1:3"))
        assertNull(liveJobUrl("org", "repo", 4, 8, "https://github.com/org/repo/actions/runs/4/job/9"))
        assertNull(liveJobUrl("org", "repo", 4, 8, "https://enterprise.example.org/org/repo/actions/runs/4/job/8"))
        assertNull(liveJobUrl("org@example.org", "repo", 4, 8))
        assertNull(liveJobUrl("org", "repo", 0, 8))
        assertNull(liveJobUrl("org", "repo", 5, -1))
    }

    @Test fun newSnapshotReplacesPreviewAndNeverMasksTheArchive() {
        val logs = TerminalLogs()
        val first = requireNotNull(decodeLiveOutput("""{"step":4,"rows":[["hello","",""]]}""", 4))
        logs.unpublished = 4
        logs.acceptLive(first)
        assertEquals("hello", logs.visibleOutputs()[4]?.single()?.text)
        val next = decodeLiveOutput("""{"step":4,"rows":[["hello","",""],["hello","",""],["错误 🦦","2026-10-04T18:05:23Z","error"]],"truncated":true}""", 4)!!
        logs.acceptLive(next)
        assertEquals(listOf("hello", "hello", "错误 🦦"), logs.visibleOutputs()[4]?.map { it.text })
        assertEquals(LogPosition(4, 3), next.lines.last().position)
        assertTrue(next.lines.last().issue && next.truncated)
        assertTrue(logs.outputs.isEmpty())
        logs.unpublished = 5
        logs.acceptLive(first)
        assertEquals(next, logs.live)
        logs.archive = parseStepLog("complete", 4)
        assertTrue(logs.visibleOutputs().isEmpty())
        logs.publishStep(4, parseStepLog("final", 4))
        assertEquals("final", logs.visibleOutputs()[4]?.single()?.text)
        assertEquals(5, logs.unpublished)
    }

    @Test fun rollingViewportKeepsRowsAndOriginalNumbers() {
        fun window(vararg lines: Int): LiveOutput {
            val rows = lines.joinToString { """["same","","",$it]""" }
            return decodeLiveOutput("""{"step":1,"rows":[$rows]}""", 1)!!
        }
        val merged = window(15, 16).extend(window(13, 14, 15))
        assertEquals(listOf(13, 14, 15, 16), merged.numbers)
        assertEquals(listOf(1, 2, 3, 4), merged.lines.map { it.lineInStep })
        assertTrue(window(99).extend(merged).truncated)
    }

    @Test fun previewDropsOldRowsWhenAtEitherMemoryLimit() {
        fun batch(start: Int, count: Int, width: Int): LiveOutput {
            val rows = (start until start + count).joinToString { """["${"x".repeat(width)}","","",$it]""" }
            return requireNotNull(decodeLiveOutput("""{"step":4,"rows":[$rows]}""", 4))
        }
        val lines = batch(451, 300, 2).extend(batch(1, 450, 2))
        assertEquals((251..750).toList(), lines.numbers)
        assertTrue(lines.truncated)
        val chars = batch(17, 4, 8192).extend(batch(1, 16, 8192))
        assertTrue(chars.truncated)
        assertEquals((5..20).toList(), chars.numbers)
        assertEquals(131072, chars.lines.sumOf { it.text.length })
    }

    @Test fun rejectsMalformedCrossStepAndOversizeSnapshots() {
        for (raw in listOf("", "null", "{}", """{"step":3,"rows":[["stale","",""]]}""",
            """{"step":4,"rows":[null]}""", """{"step":4,"rows":[["${"x".repeat(8193)}","",""]]}""")) {
            assertNull(decodeLiveOutput(raw, 4))
        }
    }

    @Test fun pendingGetsSlowerButNewOutputResetsTheDelay() {
        assertEquals(listOf(2500L, 2500L, 5000L, 10000L, 20000L, 20000L), (0..5).map(::stepPollDelay))
        assertEquals(2500L, stepPollDelay(0))
    }
}
