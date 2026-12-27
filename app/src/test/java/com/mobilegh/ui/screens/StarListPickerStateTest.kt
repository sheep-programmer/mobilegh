package com.mobilegh.ui.screens

import com.mobilegh.data.RepositoryListMemberships
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StarListPickerStateTest {
    private fun memberships(vararg ids: String) = RepositoryListMemberships("R_1", true, emptyList(), ids.toSet())

    @Test fun pendingSaveSurvivesBrowsingMoreRepositoriesThanTheCacheHolds() {
        val account = com.mobilegh.data.StarListAccount("reader", 77)
        val repo = com.mobilegh.data.Repo(id = 97, name = "sample")
        val state = StarPickerState.forRepo(account, repo)
        state.toggle("A")
        for (id in 1L..24L) StarPickerState.forRepo(account, repo.copy(id = id))
        assertTrue(StarPickerState.forRepo(account, repo).checked("A"))
        assertFalse(StarPickerState.forRepo(account.copy(generation = 78), repo).checked("A"))
    }

    @Test fun tappingBeforeMembershipsLoadShowsTheSelectionAndPreservesOtherLists() {
        val state = StarPickerState()
        state.toggle("A")
        assertTrue(state.checked("A"))
        state.accept(memberships("B"), 1, 1)
        assertTrue(state.pending)
        assertTrue(state.checked("A"))
        assertTrue(state.checked("B"))
        state.accept(memberships("A", "B"), 2, 1)
        assertFalse(state.pending)
        assertEquals(setOf("A", "B"), state.applied)
    }

    @Test fun aNewerUserEditIsNotOverwrittenByTheWriteResponse() {
        val state = StarPickerState()
        state.accept(memberships("A"), 1, 1)
        state.toggle("B")
        state.toggle("A")
        state.toggle("D")
        state.accept(memberships("A", "B", "C"), 2, 1)
        assertFalse(state.checked("A"))
        assertTrue(state.checked("B"))
        assertTrue(state.checked("C"))
        assertTrue(state.checked("D"))
        assertTrue(state.pending)
        state.accept(memberships("B", "C", "D"), 3, 1)
        assertFalse(state.pending)
    }

    @Test fun creatingAListWithARepositoryRequiresConfirmedAddableMembership() {
        val starred = RepositoryListMemberships("R_1", true, emptyList(), emptySet())
        val unstarred = starred.copy(starred = false)
        assertFalse(canCreateListWithRepository(null, mine = false))
        assertTrue(canCreateListWithRepository(starred, mine = false))
        assertFalse(canCreateListWithRepository(unstarred, mine = false))
        assertTrue(canCreateListWithRepository(unstarred, mine = true))
    }

    @Test fun listChangeFeedbackNamesTheListsThatWereAddedOrRemoved() {
        val lists = listOf(
            com.mobilegh.data.GitHubStarList(id = "a", name = "前端", description = "", isPrivate = false, slug = "a", owner = "me", count = 1),
            com.mobilegh.data.GitHubStarList(id = "b", name = "工具", description = "", isPrivate = false, slug = "b", owner = "me", count = 1),
        )
        assertEquals(null, starListChangeMessage(setOf("a"), setOf("a"), lists))
        assertTrue(starListChangeMessage(emptySet(), setOf("a"), lists)!!.contains("前端"))
        assertTrue(starListChangeMessage(setOf("a"), emptySet(), lists)!!.contains("前端"))
        val both = starListChangeMessage(setOf("a"), setOf("b"), lists)!!
        assertTrue(both.contains("工具") && both.contains("前端"))
    }

    @Test fun applyStarListCountDeltaUpdatesCountsWithoutNegativeValues() {
        val lists = listOf(
            com.mobilegh.data.GitHubStarList(id = "a", name = "SelfProject", description = "", isPrivate = false, slug = "a", owner = "me", count = 4),
            com.mobilegh.data.GitHubStarList(id = "b", name = "Empty", description = "", isPrivate = false, slug = "b", owner = "me", count = 0),
        )
        val updated = applyStarListCountDelta(lists, before = setOf("b"), after = setOf("a"))
        assertEquals(5, updated[0].count)
        assertEquals(0, updated[1].count)
    }

    @Test fun compactStarListMetaKeepsRowsSingleLineAndIncludesPrivacy() {
        assertEquals("12 个仓库", compactStarListMeta(12, isPrivate = false))
        assertEquals("私有（3 个仓库）", compactStarListMeta(3, isPrivate = true))
    }

    @Test fun compactPickerMetaKeepsPrivateListsDistinct() {
        assertEquals("私有（3 个仓库）", compactStarListPickerMeta("3 个仓库", isPrivate = true))
        assertEquals("3 个仓库", compactStarListPickerMeta("3 个仓库", isPrivate = false))
    }

    @Test fun starFeedLongPressActionRequiresSignedInOwnFeed() {
        assertTrue(canAddStarListFromLongPress(isMe = true, signedIn = true))
        assertFalse(canAddStarListFromLongPress(isMe = true, signedIn = false))
        assertFalse(canAddStarListFromLongPress(isMe = false, signedIn = true))
    }
}
