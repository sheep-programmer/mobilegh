package com.mobilegh.ui.screens

import com.mobilegh.data.InvitationChanges
import com.mobilegh.data.Issue
import com.mobilegh.data.IssueLocalChanges
import com.mobilegh.data.IssueStateFilter
import com.mobilegh.data.RepoChanges
import com.mobilegh.data.RepoWrite
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenStateHelpersTest {
    // 星标列表选择器：只有写入成功才收起弹层，失败保留弹层与错误
    @Test fun pickerClosesOnlyAfterSuccessfulWriteThatWasRequested() {
        assertTrue(pickerDismissesAfterWrite(closeRequested = true, failed = false))
        assertFalse(pickerDismissesAfterWrite(closeRequested = true, failed = true))
        assertFalse(pickerDismissesAfterWrite(closeRequested = false, failed = false))
        assertFalse(pickerDismissesAfterWrite(closeRequested = false, failed = true))
    }

    // 邀请：已处理的 key 只在服务端不再列出时才清理，其它前缀保持不变
    @Test fun hiddenInvitesStayHiddenWhileServerStillListsThem() {
        assertEquals(
            setOf("r2", "o9"),
            pruneHiddenInvites(setOf("r1", "r2", "o9"), "r", setOf("r2")),
        )
        assertEquals(
            setOf("r1"),
            pruneHiddenInvites(setOf("r1"), "o", emptySet()),
        )
        assertEquals(
            setOf("o7"),
            pruneHiddenInvites(setOf("o7"), "r", setOf("r3")),
        )
    }

    @Test fun invitationChangesTrackHiddenKeysPerGenerationAndPruneAfterServerSync() {
        val gen = 9991
        InvitationChanges.markHidden(gen, "r", "42")
        InvitationChanges.markHidden(gen, "o", "acme")
        assertTrue(InvitationChanges.isHidden(InvitationChanges.hidden.value, gen, "r", "42"))
        assertFalse(InvitationChanges.isHidden(InvitationChanges.hidden.value, gen + 1, "r", "42"))
        InvitationChanges.prune(gen, "r", setOf("42"))
        assertTrue(InvitationChanges.isHidden(InvitationChanges.hidden.value, gen, "r", "42"))
        InvitationChanges.prune(gen, "r", emptySet())
        assertFalse(InvitationChanges.isHidden(InvitationChanges.hidden.value, gen, "r", "42"))
        assertTrue(InvitationChanges.isHidden(InvitationChanges.hidden.value, gen, "o", "acme"))
        InvitationChanges.unmarkHidden(gen, "o", "acme")
        assertFalse(InvitationChanges.isHidden(InvitationChanges.hidden.value, gen, "o", "acme"))
    }

    @Test fun repoWriteHelpersBumpStarSocialAndOrgChangeVersions() = runBlocking {
        val starBefore = RepoChanges.version("alice", "demo", RepoWrite.STARS)
        val starAnyBefore = RepoChanges.version(RepoWrite.ANY, RepoWrite.ANY, RepoWrite.STARS)
        RepoWrite.starsChanged("alice", "demo")
        assertEquals(starBefore + 1, RepoChanges.version("alice", "demo", RepoWrite.STARS))
        assertEquals(starAnyBefore + 1, RepoChanges.version(RepoWrite.ANY, RepoWrite.ANY, RepoWrite.STARS))

        val socialBefore = RepoChanges.version(RepoWrite.ANY, RepoWrite.ANY, RepoWrite.SOCIAL)
        RepoWrite.socialChanged("bob")
        assertEquals(socialBefore + 1, RepoChanges.version(RepoWrite.ANY, RepoWrite.ANY, RepoWrite.SOCIAL))

        val orgBefore = RepoChanges.version("acme", RepoWrite.ANY, RepoWrite.REPOS)
        RepoWrite.orgChanged("acme")
        assertEquals(orgBefore + 1, RepoChanges.version("acme", RepoWrite.ANY, RepoWrite.REPOS))
    }

    @Test fun closedIssueIsFilteredOutOfOpenSearchResultsImmediatelyDespiteSearchIndexLag() {
        val staleSearchResult = Issue(
            number = 1,
            title = "issue-refresh-test-1",
            state = "open",
            repositoryUrl = "https://api.github.com/repos/sheep-programmer/mgh-settings-test",
        )
        IssueLocalChanges.recordState("sheep-programmer", "mgh-settings-test", 1, open = false, reason = "completed")
        val effective = IssueLocalChanges.apply(staleSearchResult)
        assertEquals("closed", effective.state)
        assertEquals("completed", effective.stateReason)
        assertFalse(issueMatchesStateFilter(effective.state, IssueStateFilter.Open))
        assertTrue(issueMatchesStateFilter(effective.state, IssueStateFilter.Closed))
        assertTrue(issueMatchesStateFilter(effective.state, IssueStateFilter.All))
    }
}
