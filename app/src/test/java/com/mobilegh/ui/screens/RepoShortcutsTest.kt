package com.mobilegh.ui.screens

import com.mobilegh.data.Permissions
import com.mobilegh.data.Repo
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RepoShortcutsTest {
    private val reader = Repo(hasWiki = true, hasProjects = true, permissions = Permissions(pull = true))

    @Test fun disabledFeaturesAndReadOnlySecurityAreOmitted() {
        val repo = reader.copy(hasWiki = false, hasIssues = false, hasProjects = false)
        val visible = RepoShortcutVisibility(repo, signedIn = true, discussionInfo = false to 0)
        assertFalse(visible.issues)
        assertFalse(visible.wiki)
        assertFalse(visible.projects)
        assertFalse(visible.discussions)
        assertFalse(visible.securityAlerts)
    }

    @Test fun signedOutUsersKeepPublicIssuesAndWiki() {
        val repo = reader.copy(hasDiscussions = true, permissions = Permissions(admin = true))
        val visible = RepoShortcutVisibility(repo, signedIn = false, discussionInfo = true to 3, wikiHasHome = true)
        assertTrue(visible.issues)
        assertTrue(visible.wiki)
        assertFalse(visible.discussions)
        assertFalse(visible.projects)
        assertFalse(visible.securityAlerts)
    }

    @Test fun adminOnlySeesWikiAfterTheHomePageHasBeenConfirmed() {
        val repo = reader.copy(permissions = Permissions(admin = true))
        assertFalse(RepoShortcutVisibility(repo, true, null).wiki)
        assertTrue(RepoShortcutVisibility(repo, true, null, wikiHasHome = true).wiki)
        assertFalse(RepoShortcutVisibility(repo.copy(hasWiki = false), true, null, wikiHasHome = true).wiki)
    }

    @Test fun signedInUsersSeeEnabledProjectsAndDiscussionsFromEitherSource() {
        assertTrue(RepoShortcutVisibility(reader, true, null).projects)
        assertTrue(RepoShortcutVisibility(reader.copy(hasDiscussions = true), true, null).discussions)
        assertTrue(RepoShortcutVisibility(reader, true, true to 0).discussions)
        assertTrue(RepoShortcutVisibility(reader, true, false to 5).discussions)
        assertFalse(RepoShortcutVisibility(reader, true, null).discussions)
    }

    @Test fun knownScopesHideProjectsAndPackagesUntilTheirReadScopesAreGranted() {
        val missing = setOf("repo")
        val hidden = RepoShortcutVisibility(reader, true, null, missing)
        assertFalse(hidden.projects)
        assertFalse(hidden.packages)
        assertTrue(RepoShortcutVisibility(reader, true, null, setOf("read:project")).projects)
        assertTrue(RepoShortcutVisibility(reader, true, null, setOf("project")).projects)
        assertTrue(RepoShortcutVisibility(reader, true, null, setOf("read:packages")).packages)
        assertTrue(RepoShortcutVisibility(reader, true, null, setOf("write:packages")).packages)
        assertTrue(RepoShortcutVisibility(reader, true, null, null).projects)
        assertTrue(RepoShortcutVisibility(reader, true, null, null).packages)
    }

    @Test fun securityAccessIncludesMaintainersWritersAndSecurityManagers() {
        listOf(Permissions(admin = true), Permissions(maintain = true), Permissions(push = true)).forEach {
            assertTrue(RepoShortcutVisibility(reader.copy(permissions = it), true, null).securityAlerts)
        }
        val securityManager = reader.copy(securityAndAnalysis = JsonObject(emptyMap()))
        assertTrue(RepoShortcutVisibility(securityManager, true, null).securityAlerts)
        assertFalse(RepoShortcutVisibility(securityManager, false, null).securityAlerts)
    }
}
