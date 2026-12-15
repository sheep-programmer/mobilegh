package com.mobilegh.data

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class ProjectRoadmapTest {
    private val start = ProjectField("start", "Start date", "DATE")
    private val end = ProjectField("end", "Target date", "DATE")
    private val extra = ProjectField("extra", "Release", "DATE")
    private val text = ProjectField("text", "Due date", "TEXT")
    private val dates = ProjectRoadmapFields(start, end)

    private fun item(id: String, from: String? = null, until: String? = null) =
        ProjectItem(id, ProjectItemType.DraftIssue, archived = false, title = id)
            .withFieldValue(start, from).withFieldValue(end, until)

    @Test fun resolvesNamedDatesBeforeOtherFieldsAndHonorsManualChoices() {
        val fields = listOf(text, extra, end, start)
        assertEquals(dates, projectRoadmapFields(fields))
        assertEquals(ProjectRoadmapFields(extra, start), projectRoadmapFields(fields, extra.id, start.id))
        assertEquals(dates, projectRoadmapFields(fields, "missing", text.id))
        assertEquals(dates, projectRoadmapFields(fields, start.id, start.id))
        val from = start.copy(name = "开始日期")
        val until = end.copy(name = "截止日期")
        assertEquals(ProjectRoadmapFields(from, until), projectRoadmapFields(listOf(until, extra, from)))
    }

    @Test fun keepsLoneDateOnOneSideAndHandlesProjectsWithoutDates() {
        val onlyEnd = projectRoadmapFields(listOf(text, end))
        assertNull(onlyEnd.start)
        assertEquals(end, onlyEnd.end)
        assertEquals(end, onlyEnd.editField(item("new")))
        assertEquals(ProjectRoadmapFields(start, null), projectRoadmapFields(listOf(start)))
        val none = projectRoadmapFields(listOf(text))
        val roadmap = ProjectRoadmap(listOf(item("empty"), item("old", "2026-02-15")), none)
        assertNull(none.editField(item("empty")))
        assertNull(roadmap.axis)
        assertEquals(listOf("empty", "old"), roadmap.unscheduled.map { it.item.id })
    }

    @Test fun sortsIntervalsAndOneSidedDatesWithoutInventingMissingValues() {
        val range = item("range", "2026-12-30", "2027-01-04")
        val first = item("first", until = "2026-12-28")
        val last = item("last", "2027-01-01")
        val blank = item("empty")
        val hidden = first.copy(id = "archived", archived = true)
        val roadmap = ProjectRoadmap(listOf(last, blank, hidden, range, first), dates)
        assertEquals(listOf(first, range, last), roadmap.scheduled.map { it.item })
        assertEquals(listOf(blank), roadmap.unscheduled.map { it.item })
        assertNull(roadmap.scheduled.first().start)
        assertNull(roadmap.scheduled.last().end)
        assertEquals(start, dates.editField(first))
        assertEquals(end, dates.editField(last))
        val axis = requireNotNull(roadmap.axis)
        assertEquals(LocalDate.parse("2026-12-28"), axis.first)
        assertEquals(LocalDate.parse("2027-01-04"), axis.tick(1))
        assertEquals(1f, axis.position(LocalDate.parse("2027-01-04")), 0.0001f)
    }

    @Test fun rejectsMalformedDatesAndFlagsBackwardsRanges() {
        listOf("2026-02-29", "2026-04-31", "2026-2-3", "0000-01-01", "+12345-01-01").forEach { invalid ->
            assertNull(parseProjectDate(invalid))
            assertThrows(IllegalArgumentException::class.java) { normalizeProjectFieldInput(start, invalid) }
        }
        assertEquals("2028-02-29", normalizeProjectFieldInput(start, " 2028-02-29 "))
        val malformed = item("bad", "2026-02-29", "2026-03-01")
        val backwards = item("reversed", "2027-01-01", "2026-01-01")
        val roadmap = ProjectRoadmap(listOf(malformed, backwards), dates)
        assertNull(roadmap.axis)
        assertTrue(roadmap.unscheduled.first().malformed)
        assertTrue(roadmap.unscheduled.last().reversed)
        assertTrue(dates.entry(backwards.withFieldValue(end, "2027-01-01")).scheduled)
    }

    @Test fun editsAndClearingRepositionItemsAndPreserveOtherFields() {
        val original = item("issue").withFieldValue(text, "Notes")
        val changed = original.withFieldValue(start, "2028-02-29").withFieldValue(end, "2028-03-01")
        val visible = applyProjectEdits(listOf(original), mapOf(original.id to changed), emptyList())
        val entry = ProjectRoadmap(filterProjectItems(visible, "2028-03"), dates).scheduled.single()
        assertEquals(LocalDate.parse("2028-02-29"), entry.first)
        assertEquals(LocalDate.parse("2028-03-01"), entry.last)
        assertEquals("Notes", entry.item.value(text.id)?.text)
        val single = changed.withFieldValue(start, null)
        assertTrue(dates.entry(single).scheduled)
        assertFalse(dates.entry(single.withFieldValue(end, null)).scheduled)
    }

    @Test fun axisCoversVeryLongAndSingleDayRangesWithBoundedTickCount() {
        val first = LocalDate.parse("0001-01-01")
        val last = LocalDate.parse("9999-12-31")
        val axis = ProjectRoadmapAxis.covering(first, last)
        assertTrue(axis.ticks in 4..64)
        assertTrue(axis.tick(axis.ticks) > last)
        assertTrue(axis.position(first) < axis.position(last))
        val single = ProjectRoadmapAxis.covering(last, last)
        assertEquals(7L, single.daysPerTick)
        assertEquals(4, single.ticks)
        assertTrue(single.first <= last && single.tick(1) > last)
    }

    @Test fun readsRoadmapLayoutAndDateFieldsFromProjectDetails() = runBlocking {
        val client = ProjectsClient { query, _ ->
            assertTrue(query.contains("ProjectV2ItemFieldDateValue"))
            Json.parseToJsonElement("""{"data":{"node":{
                "id":"project","title":"Release",
                "views":{"nodes":[{"id":"view","number":2,"layout":"ROADMAP_LAYOUT"}]},
                "fields":{"nodes":[{"id":"end","name":"Target date","dataType":"DATE"}]},
                "items":{"pageInfo":{"hasNextPage":false},"nodes":[{
                    "id":"one","type":"DRAFT_ISSUE","content":{"title":"Ship"},
                    "fieldValues":{"nodes":[{"__typename":"ProjectV2ItemFieldDateValue","date":"2026-12-31",
                        "field":{"id":"end","name":"Target date","dataType":"DATE"}}]}
                }]}
            }}}""").jsonObject
        }
        val detail = client.detail("project")
        assertEquals(ProjectLayout.Roadmap, detail.views.single().layout)
        assertEquals(ProjectLayout.Roadmap, ProjectLayout.of("ROADMAP"))
        val roadmap = ProjectRoadmap(detail.items.items, projectRoadmapFields(detail.fields))
        assertEquals(LocalDate.parse("2026-12-31"), roadmap.scheduled.single().end)
    }

    @Test fun dateWritesRequireMatchingItemAndDoNotRetryOrSendInvalidDates() = runBlocking {
        var requests = 0
        val client = ProjectsClient { query, _ ->
            requests++
            val operation = if (query.contains("clearProjectV2ItemFieldValue")) "clearProjectV2ItemFieldValue" else "updateProjectV2ItemFieldValue"
            Json.parseToJsonElement("""{"data":{"$operation":{"projectV2Item":{"id":"other"}}}}""").jsonObject
        }
        val invalid = runCatching { client.setFieldValue("project", "item", start, "2025-02-29") }
        assertTrue(invalid.exceptionOrNull() is IllegalArgumentException)
        assertEquals(0, requests)
        listOf("2026-12-31", null).forEach { value ->
            val failure = runCatching { client.setFieldValue("project", "item", end, value) }
            assertTrue(failure.exceptionOrNull() is ApiException)
        }
        assertEquals(2, requests)
    }
}
