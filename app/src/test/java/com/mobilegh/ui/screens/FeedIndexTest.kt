package com.mobilegh.ui.screens

import com.mobilegh.data.Event
import com.mobilegh.ui.components.EventCat
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class FeedIndexTest {
    @Test fun sortsByInstantKeepsTiesStableAndPutsBadDatesLast() {
        val older = Event("same", createdAt = "2026-01-01T00:30:00+01:00")
        val latest = Event("same", createdAt = "2026-01-01T00:00:00Z")
        val tied = Event("next", createdAt = latest.createdAt)
        val invalid = Event("bad", createdAt = "invalid")
        val missing = Event("missing")
        val source = listOf(invalid, older, latest, missing, tied)
        val rows = FeedIndex(source)[EventCat.All]
        assertEquals(listOf(latest, tied, invalid, missing), rows.map { it.event })
        assertSame(invalid, source.first())
    }

    @Test fun missingIdsKeepDistinctKeysAcrossFiltersAndPageAppends() {
        val push = Event(type = "PushEvent")
        val release = Event(type = "ReleaseEvent")
        val first = FeedIndex(listOf(push, release))
        val next = FeedIndex(first.source + Event("missing:0", type = "WatchEvent"), first)
        assertEquals(3, next[EventCat.All].map { it.key }.distinct().size)
        assertSame(first[EventCat.Push].single(), next[EventCat.All].first())
        assertSame(first[EventCat.Release].single(), next[EventCat.Release].single())
        assertSame(next[EventCat.Release], next[EventCat.Release])
    }

    @Test fun refreshReclassifiesChangedPayloadWithoutChangingTheRowKey() {
        val comment = Event("1", type = "IssueCommentEvent")
        val issue = FeedIndex(listOf(comment))
        val pull = comment.copy(payload = Json.parseToJsonElement("""{"issue":{"pull_request":{}}}""").jsonObject)
        val updated = FeedIndex(listOf(pull), issue)
        assertTrue(updated[EventCat.Issue].isEmpty())
        assertEquals(issue[EventCat.Issue].single().key, updated[EventCat.Pr].single().key)
        assertSame(pull, updated[EventCat.Pr].single().event)
    }
}
