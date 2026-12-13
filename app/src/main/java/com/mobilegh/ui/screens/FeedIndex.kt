package com.mobilegh.ui.screens

import com.mobilegh.data.Event
import com.mobilegh.ui.components.EventCat
import com.mobilegh.ui.components.eventCat
import com.mobilegh.ui.components.parseInstant

internal class FeedRow(val event: Event, position: Int) {
    val key = if (event.id.isNotBlank()) "event:${event.id}" else "missing:$position"
    val time = parseInstant(event.createdAt)
    val category = eventCat(event)
}

internal class FeedIndex(val source: List<Event>, previous: FeedIndex? = null) {
    private val rows: List<FeedRow> = source.mapIndexed { position, event ->
        previous?.rows?.getOrNull(position)?.takeIf { it.event === event } ?: FeedRow(event, position)
    }
    private val ordered = rows.sortedByDescending { it.time }.distinctBy { it.key }
    private val categories = ordered.groupBy { it.category }

    operator fun get(category: EventCat): List<FeedRow> =
        if (category == EventCat.All) ordered else categories[category].orEmpty()
}
