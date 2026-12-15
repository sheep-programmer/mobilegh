package com.mobilegh.ui.screens

import com.mobilegh.data.Issue
import com.mobilegh.data.IssueDependency
import com.mobilegh.data.IssueHierarchy
import com.mobilegh.data.IssueRef
import com.mobilegh.data.SubIssuesSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class IssueTimelineAnchorTest {
    private val child = IssueRef("I_2", 2, "Child", "open", "octo", "app")

    @Test fun allThreeCardsRespectContentAndTriageAccess() {
        for (canEdit in listOf(false, true)) {
            for (hasContent in listOf(false, true)) {
                val cards = IssueCardVisibility(
                    hierarchy = IssueHierarchy(subIssues = if (hasContent) listOf(child) else emptyList()),
                    related = if (hasContent) listOf(Issue(number = 3)) else emptyList(),
                    blockedBy = if (hasContent) listOf(IssueDependency(number = 4)) else emptyList(),
                    blocking = emptyList(), canEdit = canEdit,
                )
                val expected = hasContent || canEdit
                assertEquals(expected, cards.showHierarchy)
                assertEquals(expected, cards.showRelated)
                assertEquals(expected, cards.showDependencies)
                val offset = threadTimelineOffset(false, cards.showHierarchy, cards.showRelated, cards.showDependencies)
                assertEquals(if (expected) 7 else 4, offset)
            }
        }
    }

    @Test fun emptyEditableCardsStartCollapsedAndExpandIndependently() {
        val cards = IssueCardVisibility(IssueHierarchy(), emptyList(), emptyList(), emptyList(), canEdit = true)
        val states = listOf(cards.showHierarchy, cards.showRelated, cards.showDependencies).map { visible ->
            assertTrue(visible)
            newIssueCardExpansion()
        }
        assertTrue(states.none { it.value })
        states.first().value = true
        assertTrue(states.drop(1).none { it.value })
    }

    @Test fun parentOrPositiveSummaryCountsAsContentAndEitherDependencyDirectionSuffices() {
        fun visible(hierarchy: IssueHierarchy) = IssueCardVisibility(hierarchy, emptyList(), null,
            listOf(IssueDependency(number = 4)), canEdit = false)
        assertTrue(visible(IssueHierarchy(parent = child)).showHierarchy)
        assertTrue(visible(IssueHierarchy(summary = SubIssuesSummary(2, 1, 50))).showHierarchy)
        val summaryOnly = visible(IssueHierarchy(summary = SubIssuesSummary(0, 0, 0)))
        assertFalse(summaryOnly.showHierarchy)
        assertFalse(summaryOnly.showRelated)
        assertTrue(summaryOnly.showDependencies)
    }

    @Test fun missingResponsesDoNotCreateEmptyEditors() {
        val pending = IssueCardVisibility(null, null, null, null, canEdit = true)
        assertFalse(pending.showHierarchy)
        assertFalse(pending.showRelated)
        assertFalse(pending.showDependencies)
        assertTrue(IssueCardVisibility(null, null, emptyList(), null, canEdit = true).showDependencies)
    }

    @Test fun issueTimelineOffsetIncludesOnlyVisibleEnhancementCards() {
        assertEquals(4, threadTimelineOffset(isPull = false, hasHierarchy = false, hasRelated = false, hasClosingIssues = false))
        assertEquals(6, threadTimelineOffset(isPull = false, hasHierarchy = true, hasRelated = true, hasClosingIssues = false))
        assertEquals(7, threadTimelineOffset(isPull = false, hasHierarchy = true, hasRelated = true, hasDependencies = true, hasClosingIssues = false))
    }

    @Test fun pullRequestTimelineOffsetIncludesClosingCardOnlyWhenShown() {
        assertEquals(4, threadTimelineOffset(isPull = true, hasHierarchy = false, hasRelated = false, hasClosingIssues = false))
        assertEquals(5, threadTimelineOffset(isPull = true, hasHierarchy = false, hasRelated = false, hasClosingIssues = true))
        assertEquals(4, threadTimelineOffset(isPull = true, hasHierarchy = true, hasRelated = true, hasClosingIssues = false))
    }
}
