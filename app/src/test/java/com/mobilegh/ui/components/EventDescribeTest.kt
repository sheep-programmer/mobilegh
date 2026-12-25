package com.mobilegh.ui.components

import com.mobilegh.data.Event
import com.mobilegh.data.EventRepo
import com.mobilegh.i18n.AppLanguage
import com.mobilegh.i18n.I18n
import com.mobilegh.nav.Screen
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class EventDescribeTest {
    private var prevLang: AppLanguage = AppLanguage.Chinese

    @Before
    fun setUp() {
        prevLang = I18n.choice
        I18n.select(AppLanguage.Chinese)
    }

    @After
    fun tearDown() {
        I18n.select(prevLang)
    }

    private fun event(type: String, repo: String = "Crosery/herdr-pocket", payloadJson: String): Event =
        Event(
            id = "ev-1",
            type = type,
            repo = EventRepo(repo),
            payload = Json.parseToJsonElement(payloadJson).jsonObject,
        )

    @Test
    fun issueCommentOnPrShowsTitleBodyAndJumpsToExactComment() {
        val ev = event(
            "IssueCommentEvent",
            payloadJson = """{
                "action": "created",
                "issue": {
                    "number": 122,
                    "title": "fix(hostd): auto-recovery race",
                    "html_url": "https://github.com/Crosery/herdr-pocket/pull/122",
                    "pull_request": {"url": "https://api.github.com/repos/Crosery/herdr-pocket/pulls/122"}
                },
                "comment": {
                    "id": 7251533130,
                    "body": "<!-- bot -->\nLooks good after fixing the lock!"
                }
            }""",
        )
        val desc = describeEvent(ev, Screen.Repo("Crosery", "herdr-pocket"))
        assertEquals(EventCat.Pr, eventCat(ev))
        assertEquals("评论了 PR #122", desc.action)
        assertEquals("#122 fix(hostd): auto-recovery race", desc.title)
        assertEquals("Looks good after fixing the lock!", desc.detail)
        assertFalse(desc.allowRepoDescFallback)
        assertTrue(desc.translatableTitle)
        assertTrue(desc.translatableDetail)
        assertEquals(Screen.IssueDetail("Crosery", "herdr-pocket", 122, isPull = true, commentId = 7251533130L), desc.target)
    }

    @Test
    fun deletedIssueCommentShowsDeletedStateAndOmitsDeadCommentAnchor() {
        val ev = event(
            "IssueCommentEvent",
            payloadJson = """{
                "action": "deleted",
                "issue": {"number": 55, "title": "Crash on startup"},
                "comment": {"id": 999, "body": ""}
            }""",
        )
        val desc = describeEvent(ev, Screen.Repo("o", "r"))
        assertEquals(EventTone.Danger, desc.tone)
        assertTrue(desc.action.contains("删除"))
        assertEquals("#55 Crash on startup", desc.title)
        assertNotNull(desc.detail)
        assertEquals(Screen.IssueDetail("o", "r", 55, isPull = false, commentId = null), desc.target)
    }

    @Test
    fun deleteBranchAndTagShowExactRefNameAndNavigateClearly() {
        val branchEv = event(
            "DeleteEvent",
            repo = "better-effect/effect",
            payloadJson = """{"ref":"claim/plan-review-1634","ref_type":"branch"}""",
        )
        val branchDesc = describeEvent(branchEv, Screen.Repo("better-effect", "effect"))
        assertEquals(EventTone.Danger, branchDesc.tone)
        assertEquals("删除了分支 claim/plan-review-1634", branchDesc.action)
        assertEquals("分支 claim/plan-review-1634", branchDesc.title)
        assertEquals("已删除分支 claim/plan-review-1634", branchDesc.detail)
        assertFalse(branchDesc.allowRepoDescFallback)
        assertEquals(Screen.Branches("better-effect", "effect"), branchDesc.target)

        val tagEv = event(
            "DeleteEvent",
            repo = "o/r",
            payloadJson = """{"ref":"v0.9.0-rc1","ref_type":"tag"}""",
        )
        val tagDesc = describeEvent(tagEv, Screen.Repo("o", "r"))
        assertEquals("删除了标签 v0.9.0-rc1", tagDesc.action)
        assertEquals("标签 v0.9.0-rc1", tagDesc.title)
        assertEquals(Screen.Releases("o", "r"), tagDesc.target)
    }

    @Test
    fun slimmed2026PullRequestMergedShowsMergedActionAndBranchFlowWithoutRepoDescFallback() {
        val ev = event(
            "PullRequestEvent",
            payloadJson = """{
                "action": "merged",
                "number": 121,
                "pull_request": {
                    "number": 121,
                    "head": {"ref": "release/v0.3.46-beta.16"},
                    "base": {"ref": "main"}
                }
            }""",
        )
        val desc = describeEvent(ev, Screen.Repo("Crosery", "herdr-pocket"))
        assertEquals("合并了 PR #121", desc.action)
        assertEquals(EventTone.Done, desc.tone)
        assertEquals("PR #121", desc.title)
        assertEquals("release/v0.3.46-beta.16 → main", desc.detail)
        assertFalse(desc.allowRepoDescFallback)
        assertFalse(desc.translatableTitle)
        assertFalse(desc.translatableDetail)
        assertEquals(Screen.IssueDetail("Crosery", "herdr-pocket", 121, isPull = true), desc.target)
    }

    @Test
    fun pullRequestReviewAndReviewCommentNavigateToExactAnchor() {
        val reviewEv = event(
            "PullRequestReviewEvent",
            payloadJson = """{
                "action": "created",
                "pull_request": {"number": 42, "title": "Add dark theme"},
                "review": {"id": 8888, "state": "approved", "body": "LGTM!"}
            }""",
        )
        val reviewDesc = describeEvent(reviewEv, Screen.Repo("o", "r"))
        assertEquals("批准了 PR #42", reviewDesc.action)
        assertEquals(EventTone.Success, reviewDesc.tone)
        assertEquals("#42 Add dark theme", reviewDesc.title)
        assertEquals("LGTM!", reviewDesc.detail)
        assertEquals(Screen.IssueDetail("o", "r", 42, isPull = true, commentId = 8888L), reviewDesc.target)

        val codeCommentEv = event(
            "PullRequestReviewCommentEvent",
            payloadJson = """{
                "action": "created",
                "pull_request": {"number": 33},
                "comment": {
                    "id": 5048897096,
                    "path": "collector-codex/src/lib.rs",
                    "body": "<!-- coderabbit-ai-generated:v1 -->\n\n<picture><img src=\"x\"></picture>Check overflow here"
                }
            }""",
        )
        val codeDesc = describeEvent(codeCommentEv, Screen.Repo("o", "r"))
        assertEquals("评论了 PR #33 的代码", codeDesc.action)
        assertEquals("collector-codex/src/lib.rs · PR #33", codeDesc.title)
        assertEquals("Check overflow here", codeDesc.detail)
        assertEquals(Screen.IssueDetail("o", "r", 33, isPull = true, commentId = 5048897096L), codeDesc.target)
    }

    @Test
    fun slimmedPushEventShowsCompareRangeAndDoesNotLieAboutCommitCount() {
        val ev = event(
            "PushEvent",
            payloadJson = """{
                "ref": "refs/heads/main",
                "before": "1239a6804626fdf8f4c08ec3b3f5acb05c99c021",
                "head": "e898c602ae15b955591f066b5901180d28f09b07"
            }""",
        )
        val desc = describeEvent(ev, Screen.Repo("o", "r"))
        assertEquals("推送代码到分支 main", desc.action)
        assertEquals("分支 main", desc.title)
        assertEquals("变更范围：1239a68 → e898c60", desc.detail)
        assertFalse(desc.allowRepoDescFallback)
        assertEquals(
            Screen.Compare("o", "r", "1239a6804626fdf8f4c08ec3b3f5acb05c99c021", "e898c602ae15b955591f066b5901180d28f09b07"),
            desc.target,
        )
    }

    @Test
    fun commitCommentWikiDiscussionAndDeletedIssueNavigateToCorrectScreens() {
        val commitEv = event(
            "CommitCommentEvent",
            payloadJson = """{"comment":{"commit_id":"abcdef123456","path":"src/app.kt","body":"Nice fix"}}""",
        )
        val commitDesc = describeEvent(commitEv, Screen.Repo("o", "r"))
        assertEquals("src/app.kt (abcdef1)", commitDesc.title)
        assertEquals(Screen.CommitConversation("o", "r", "abcdef123456"), commitDesc.target)

        val wikiEv = event(
            "GollumEvent",
            payloadJson = """{"pages":[{"page_name":"Install-Guide","title":"Install Guide","action":"edited"}]}""",
        )
        val wikiDesc = describeEvent(wikiEv, Screen.Repo("o", "r"))
        assertEquals("Install Guide", wikiDesc.title)
        assertEquals(Screen.Wiki("o", "r", page = "Install-Guide"), wikiDesc.target)

        val discEv = event(
            "DiscussionEvent",
            payloadJson = """{"action":"created","discussion":{"number":9,"title":"RFC: plugin API","body":"Proposal text"}}""",
        )
        val discDesc = describeEvent(discEv, Screen.Repo("o", "r"))
        assertEquals(EventCat.Issue, eventCat(discEv))
        assertEquals("#9 RFC: plugin API", discDesc.title)
        assertEquals(Screen.DiscussionDetail("o", "r", 9), discDesc.target)

        val deletedIssueEv = event(
            "IssuesEvent",
            payloadJson = """{"action":"deleted","issue":{"number":7,"title":"Old bug"}}""",
        )
        val deletedIssueDesc = describeEvent(deletedIssueEv, Screen.Repo("o", "r"))
        assertEquals(EventTone.Danger, deletedIssueDesc.tone)
        assertEquals(Screen.Issues("o", "r", pulls = false), deletedIssueDesc.target)
    }
}
