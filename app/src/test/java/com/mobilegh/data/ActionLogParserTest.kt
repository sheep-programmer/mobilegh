package com.mobilegh.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ActionLogParserTest {
    private val esc = "\u001b"
    private fun one(raw: String) = parseStepLog(raw, 7).single()

    @Test fun bomTimestampsCommandsAndControlSequences() {
        val line = one("\uFEFF2026-01-01T11:22:33.1234567Z [command]$esc]0;title\u0007$esc[2Kgit " +
            "$esc]8;;https://example.com$esc\\status$esc]8;;$esc\\$esc[?25h\r\n")
        assertEquals("2026-01-01T11:22:33.1234567Z", line.timestamp)
        assertEquals("git status", line.text)
        assertEquals(LogKind.Command, line.kind)
        assertTrue(line.spans.isEmpty())
    }

    @Test fun allStandardAndBrightColorsAreThemeAware() {
        for (index in 0..15) {
            val fg = if (index < 8) 30 + index else 90 + index - 8
            val style = one("$esc[$fg;${fg + 10}mcolor").spans.single().style
            assertEquals(AnsiColor(index), style.fg)
            assertEquals(style.fg, style.bg)
            assertTrue(style.fg!!.resolve(true) != style.fg.resolve(false))
        }
    }

    @Test fun indexedAndTrueColorRunsAlignWithPlainTextAfterRemovingMarkers() {
        val line = one("$esc[38;5;208;48;2;120;200;255m##[warning]warn$esc[38;2;1;2;3;48;5;244m!$esc[m.")
        assertEquals(LogKind.Warning, line.kind)
        assertEquals("warn!.", line.text)
        assertEquals(2, line.spans.size)
        val (first, second) = line.spans
        assertEquals(0 to 4, first.start to first.end)
        assertEquals(4 to 5, second.start to second.end)
        assertEquals(0xff8700, first.style.fg!!.resolve(true))
        assertEquals(0x78c8ff, first.style.bg!!.resolve(false))
        assertEquals(0x010203, second.style.fg!!.resolve(false))
        assertEquals(0x808080, second.style.bg!!.resolve(true))
        assertTrue(one("$esc[38;5;999;48;2;1;2mtext").spans.isEmpty())
    }

    @Test fun attributesCarryAcrossLinesAndResetIndependently() {
        val lines = parseStepLog("$esc[1;2;3;4;7;9;31;42ma\nb$esc[22;23;24mc$esc[27;29;39md$esc[49me$esc[1mf$esc[0mg", 1)
        val all = AnsiStyle(AnsiColor(1), AnsiColor(2), bold = true, dim = true, italic = true,
            underline = true, reverse = true, strike = true)
        assertEquals(all, lines.first().spans.single().style)
        assertEquals(listOf(all, all.copy(bold = false, dim = false, italic = false, underline = false),
            AnsiStyle(bg = AnsiColor(2)), AnsiStyle(bold = true)), lines.last().spans.map { it.style })
        assertEquals("bcdefg", lines.last().text)
    }

    private fun at(second: Int) = "2024-01-01T00:00:0${second}Z"
    private val steps = listOf(
        Step(number = 1, startedAt = at(1), completedAt = at(3)),
        Step(number = 2, startedAt = at(3), conclusion = "skipped"),
        Step(number = 5, startedAt = at(3), completedAt = at(6)),
    )

    @Test fun archiveAssignsEveryLineMonotonicallyAndRestartsStepNumbers() {
        val raw = "\uFEFF${at(0)} pre\n${at(1)} first\nuntimed\n${at(3)} next\n${at(2)} delayed\n${at(8)} post\n"
        val lines = parseJobLog(raw, steps)
        assertEquals(listOf(0, 1, 1, 5, 5, 5), lines.map { it.position.step })
        assertEquals(listOf(1, 1, 2, 1, 2, 3), lines.map { it.lineInStep })
        assertEquals("https://github.com/o/n/actions/runs/2/job/4#step:5:2",
            lines[4].position.permalink("https://github.com/o/n/actions/runs/2/job/4#old"))
        assertEquals(6, parseJobLog(raw, emptyList()).last().lineInStep)
        assertEquals(listOf(0), parseJobLog(raw, emptyList()).map { it.position.step }.distinct())
        assertTrue(parseJobLog("", steps).isEmpty())
        assertEquals(5, parseJobLog("${at(4)} next", listOf(steps.first(), Step(number = 5))).single().position.step)
    }

    @Test fun searchAndErrorJumpsRevealNestedParentsAcrossCollapsedSteps() {
        val raw = listOf("${at(1)} ##[group]outer", "##[group]inner", "##[error]Compiler $esc[31mFAILED",
            "##[endgroup]", "##[debug]dbg", "${at(3)} ##[notice]note", "##[group]again",
            "##[warning]compile", "##[error]failed", "##[endgroup]", "done").joinToString("\n")
        val lines = parseJobLog(raw, steps)
        assertEquals(listOf(2, 7), lines.targets("failed"))
        assertEquals(listOf(2, 7), lines.targets())
        assertEquals(listOf(2, 6, 7), lines.indices.filter { lines[it].visible(emptySet(), emptySet(), true) })
        assertEquals(LogKind.Debug, lines[3].kind)
        assertEquals(LogKind.Notice, lines[4].kind)
        assertEquals(1, lines[3].parents.size)
        assertTrue(lines[4].parents.isEmpty())
        assertTrue(lines[4].spans.isEmpty())
        assertEquals(listOf(LogPosition(1, 1), LogPosition(1, 2)), lines[2].parents)
        val next = lines[nextLogTarget(lines.targets(), 2, true)!!]
        assertEquals(listOf(LogPosition(5, 2)), next.parents)
        assertFalse(next.visible(emptySet(), emptySet(), false))
        assertTrue(next.visible(setOf(5), next.parents.toSet(), false))
        assertTrue(lines.last().parents.isEmpty())
    }

    private fun step(number: Int, name: String, start: Int, end: Int) = Step(
        name = name, number = number, status = "completed",
        startedAt = "2026-12-15T20:08:${start}Z", completedAt = "2026-12-15T20:08:${end}Z",
    )

    @Test fun sameSecondRunBannersSplitShortAndStreamingStepsOnlyOnce() {
        val steps = listOf(step(3, "ANSI colors", 31, 31), step(4, "Stream live output", 31, 51))
        val raw = listOf(
            "\uFEFF2026-12-15T20:08:31.001Z ##[group]Run echo colors",
            "2026-12-15T20:08:31.003Z ##[endgroup]",
            "2026-12-15T20:08:31.004Z $esc[32mgreen$esc[m",
            "2026-12-15T20:08:31.005Z ##[notice]color notice",
            "2026-12-15T20:08:31.200Z ##[group]Run stream.sh",
            "2026-12-15T20:08:31.201Z ##[endgroup]",
            "2026-12-15T20:08:31.202Z streaming",
            "2026-12-15T20:08:51.030Z done",
        ).joinToString("\n")
        val lines = parseJobLog(raw, steps)
        assertEquals(listOf(3, 3, 3, 4, 4, 4), lines.map { it.position.step })
        assertEquals(listOf(1, 2, 3, 1, 2, 3), lines.map { it.lineInStep })
        assertEquals(AnsiColor(2), lines[1].spans.single().style.fg)
        assertEquals("green", lines[1].text)
    }

    @Test fun failureInFinalSecondStaysWithTheRunUntilPostAndCompleteBanners() {
        val steps = listOf(step(4, "Stream", 31, 51), step(5, "Write job summary", 51, 51),
            step(10, "Post checkout", 51, 51), step(11, "Complete job", 51, 51))
        val raw = listOf(
            "2026-12-15T20:08:31.005Z ##[group]Run stream.sh",
            "2026-12-15T20:08:31.006Z ##[endgroup]",
            "2026-12-15T20:08:51.001Z final chunk",
            "2026-12-15T20:08:51.021Z ##[group]Run report.sh",
            "2026-12-15T20:08:51.022Z ##[endgroup]",
            "2026-12-15T20:08:51.100Z ##[error]FATAL: intentional failure triggered",
            "2026-12-15T20:08:51.130Z ##[error]Process completed with exit code 1.",
            "2026-12-15T20:08:51.350Z Post job cleanup.",
            "2026-12-15T20:08:51.360Z [command]git version",
            "2026-12-15T20:08:51.510Z Cleaning up orphan processes",
        ).joinToString("\n")
        val lines = parseJobLog(raw, steps)
        assertEquals(listOf(4, 4, 5, 5, 5, 10, 10, 11), lines.map { it.position.step })
        assertEquals(listOf(LogPosition(5, 2), LogPosition(5, 3)), lines.targets().map { lines[it].position })
        assertEquals(LogPosition(11, 1), lines.last().position)
    }

    @Test fun ambiguousSharedSecondsWaitForTheNextSecondWithoutABanner() {
        val steps = listOf(step(3, "Fast", 31, 31), step(4, "Long", 31, 51))
        val raw = "2026-12-15T20:08:31.001Z first\n2026-12-15T20:08:31.999Z still first\n" +
            "2026-12-15T20:08:32.000Z second\n2026-12-15T20:08:31.002Z delayed"
        assertEquals(listOf(3, 3, 4, 4), parseJobLog(raw, steps).map { it.position.step })
    }

    @Test fun exactStepOverridesArchiveAndDrivesSearchErrorAndPermalinkPositions() {
        val steps = listOf(step(5, "Report", 51, 51), step(11, "Complete job", 51, 51))
        val failure = "2026-12-15T20:08:51.200Z ##[error]FATAL: report"
        val archive = parseStepLog("##[error]obsolete", 5) +
            parseStepLog("$failure\n##[group]Cleanup\nstatus\n##[endgroup]", 11)
        val exact = parseStepLog("##[group]Report\n$failure\n##[endgroup]", 5)
        val lines = mergeJobLog(steps, archive, mapOf(5 to exact))
        assertEquals(listOf("Report", "FATAL: report", "Cleanup", "status"), lines.map { it.text })
        assertTrue(lines.targets("obsolete").isEmpty())
        assertEquals(lines.targets(), lines.targets("FATAL"))
        val error = lines[lines.targets().single()]
        assertEquals("job#step:5:2", error.position.permalink("job"))
        assertEquals(listOf(LogPosition(5, 1)), error.parents)
        assertEquals(LogPosition(11, 2), lines.last().position)
        assertEquals(listOf(LogPosition(11, 1)), lines.last().parents)
        assertEquals(exact, mergeJobLog(steps, null, mapOf(5 to exact)))
        assertEquals(archive, mergeJobLog(steps, archive, emptyMap()))
    }

    @Test fun mergedLogsKeepPreambleAndCollapsedStepsInJobOrder() {
        val steps = listOf(step(3, "Colors", 31, 31), step(4, "Stream", 31, 51), step(5, "Report", 51, 51))
        val archive = parseStepLog("before", 0) + parseStepLog("stream", 4)
        val outputs = mapOf(5 to parseStepLog("last", 5), 3 to parseStepLog("first", 3))
        val lines = mergeJobLog(steps, archive, outputs)
        assertEquals(listOf("before", "first", "stream", "last"), lines.map { it.text })
        assertEquals(LogPosition(4, 1), lines[lines.targets("stream").single()].position)
        assertEquals(archive, mergeJobLog(emptyList(), archive, outputs))
    }

    @Test fun sharedRecordsAreRemovedOnlyWhenAnExactLineIsMissingFromItsOriginalSlice() {
        val steps = listOf(step(3, "Colors", 31, 31), step(4, "Stream", 31, 51))
        val repeated = "2026-12-15T20:08:31.003Z status"
        val archive = parseStepLog(repeated, 3) + parseStepLog(repeated, 4)
        val exact = parseStepLog("header\n$repeated", 3)
        val lines = mergeJobLog(steps, archive, mapOf(3 to exact))
        assertEquals(listOf("header", "status", "status"), lines.map { it.text })
        assertEquals(LogPosition(4, 1), lines.last().position)
    }
}
