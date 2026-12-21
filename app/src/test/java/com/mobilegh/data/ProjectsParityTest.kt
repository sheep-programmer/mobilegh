package com.mobilegh.data

import org.junit.Assert.assertEquals
import org.junit.Test

class ProjectsParityTest {
    private fun item(title: String, state: String, updated: String) = ProjectItem(
        id = title, type = ProjectItemType.Issue, archived = false, title = title, state = state,
        values = listOf(ProjectFieldValue("updated", "updated", "DATE", ProjectValueKind.Date, updated)),
    )

    @Test fun filterAndSortSupportsTitleAndStatus() {
        val rows = listOf(item("Zed", "OPEN", "2024-01-01"), item("Alpha", "CLOSED", "2024-02-01"))
        assertEquals("Alpha", filterAndSortProjectItems(rows, "alpha", ProjectSort.Title).single().title)
        assertEquals("Alpha", sortProjectItems(rows, ProjectSort.Status).first().title)
    }

    @Test fun projectFieldKindsIncludeIteration() {
        assertEquals(ProjectValueKind.Date, ProjectField("1", "Due", "DATE").editableValueKind())
        assertEquals(true, ProjectField("2", "Sprint", "ITERATION").iterations.isEmpty())
    }
}
