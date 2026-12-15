package com.mobilegh.ui.screens

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RepoRefSelectionTest {
    @Test fun defaultTracksRepositoryWhileExplicitBranchesFollowRenames() {
        val selection = RepoRefSelection()
        selection.pick("main", false, "main")
        selection.renamed("main", "stable")
        assertNull(selection.value)
        selection.pick("topic", false, "stable")
        selection.renamed("other", "another")
        assertEquals("topic", selection.value)
        selection.renamed("topic", "updated")
        assertEquals("updated", selection.value)
        assertFalse(selection.isTag)
    }

    @Test fun sameNamedTagDoesNotFollowBranchRenames() {
        val selection = RepoRefSelection()
        selection.pick("main", true, "main")
        selection.renamed("main", "stable")
        assertEquals("main", selection.value)
        assertTrue(selection.isTag)
        selection.pick("stable", false, "stable")
        assertNull(selection.value)
        assertFalse(selection.isTag)
    }
}
