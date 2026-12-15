package com.mobilegh.data

import java.time.LocalDate
import java.time.format.DateTimeParseException

internal fun parseProjectDate(value: String?): LocalDate? {
    if (value == null || value.length != 10) return null
    return try {
        LocalDate.parse(value).takeIf { it.year in 1..9999 }
    } catch (_: DateTimeParseException) {
        null
    }
}

private val startNames = setOf("start", "start date", "starts on", "planned start", "开始", "开始日期", "开始时间", "起始日期")
private val endNames = setOf("end", "end date", "target date", "due", "due date", "finish date", "deadline", "结束", "结束日期", "结束时间", "目标日期", "截止日期")

internal data class ProjectRoadmapFields(val start: ProjectField?, val end: ProjectField?) {
    fun entry(item: ProjectItem): ProjectRoadmapEntry {
        fun dateValue(field: ProjectField?) = field?.let { item.value(it.id) }
            ?.takeIf { it.kind == ProjectValueKind.Date }?.text?.takeIf { it.isNotBlank() }
        val rawStart = dateValue(start)
        val rawEnd = dateValue(end)
        val from = parseProjectDate(rawStart)
        val until = parseProjectDate(rawEnd)
        val malformed = (rawStart != null && from == null) || (rawEnd != null && until == null)
        return ProjectRoadmapEntry(item, from, until, malformed)
    }

    fun editField(item: ProjectItem): ProjectField? = when {
        start == null -> end
        end == null -> start
        item.value(start.id) != null && item.value(end.id) == null -> end
        else -> start
    }
}

internal fun projectRoadmapFields(fields: List<ProjectField>, startId: String? = null, endId: String? = null): ProjectRoadmapFields {
    val dates = fields.filter { it.editableValueKind() == ProjectValueKind.Date }
    val namedEnd = dates.firstOrNull { it.name.trim().lowercase() in endNames }
    val start = dates.firstOrNull { it.id == startId }
        ?: dates.firstOrNull { it.id != endId && it.name.trim().lowercase() in startNames }
        ?: dates.firstOrNull { it.id != endId && it != namedEnd }
    val end = dates.firstOrNull { it.id == endId && it != start }
        ?: namedEnd?.takeUnless { it == start }
        ?: dates.firstOrNull { it != start }
    return ProjectRoadmapFields(start, end)
}

internal data class ProjectRoadmapEntry(
    val item: ProjectItem,
    val start: LocalDate?,
    val end: LocalDate?,
    val malformed: Boolean,
) {
    val reversed = start != null && end != null && start > end
    val first = start ?: end
    val last = end ?: start
    val scheduled = first != null && !malformed && !reversed
}

internal data class ProjectRoadmapAxis(val first: LocalDate, val daysPerTick: Long, val ticks: Int) {
    fun tick(index: Int): LocalDate = first.plusDays(index * daysPerTick)

    fun position(date: LocalDate): Float = (date.toEpochDay() - first.toEpochDay()).toFloat() / daysPerTick

    companion object {
        fun covering(start: LocalDate, end: LocalDate): ProjectRoadmapAxis {
            val first = start.minusDays(start.dayOfWeek.value - 1L)
            val weeks = (end.toEpochDay() - first.toEpochDay()) / 7 + 1
            val step = (weeks + 63) / 64
            val count = ((weeks + step - 1) / step).toInt().coerceAtLeast(4)
            return ProjectRoadmapAxis(first, step * 7, count)
        }
    }
}

internal class ProjectRoadmap(items: List<ProjectItem>, fields: ProjectRoadmapFields) {
    private val entries = items.filterNot { it.archived }.map(fields::entry)
    val scheduled = entries.filter { it.scheduled }.sortedBy { it.first }
    val unscheduled = entries.filterNot { it.scheduled }
    val axis = scheduled.firstOrNull()?.first?.let { first ->
        ProjectRoadmapAxis.covering(first, scheduled.maxOf { requireNotNull(it.last) })
    }
}
