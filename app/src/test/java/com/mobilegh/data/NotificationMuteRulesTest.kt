package com.mobilegh.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationMuteRulesTest {
    private fun notif(
        title: String,
        fullName: String = "octocat/repo",
        owner: String = "octocat",
        type: String = "PullRequest",
        reason: String = "subscribed",
    ) = Notification(
        id = "1",
        reason = reason,
        subject = Subject(title = title, type = type),
        repository = Repo(name = fullName.substringAfter('/'), fullName = fullName, owner = User(login = owner)),
    )

    @Test fun mutesBotRepoAndKeywordRules() {
        val rules = NotificationMuteConfig(
            muteBots = true,
            mutedRepos = setOf("noisy/monorepo"),
            mutedKeywords = listOf("chore(deps)"),
        )
        assertTrue(rules.hasMuteRules)
        assertTrue(NotificationMuteRules.isMuted(notif("Bump okio from 3.8 to 3.9 by dependabot[bot]"), rules))
        assertTrue(NotificationMuteRules.isMuted(notif("Update lockfile", fullName = "noisy/monorepo"), rules))
        assertTrue(NotificationMuteRules.isMuted(notif("chore(deps): update gradle"), rules))
        assertFalse(NotificationMuteRules.isMuted(notif("Fix SVG rendering crash"), rules))
    }

    @Test fun inactiveRulesNeverMute() {
        val defaults = NotificationMuteConfig()
        assertFalse(defaults.hasMuteRules)
        assertFalse(defaults.isActive)
        assertFalse(NotificationMuteRules.isMuted(notif("dependabot[bot] update"), defaults))
    }

    @Test fun defaultRemindersCoverCommentsIssuesPrsDiscussionsCiAndReleases() {
        val defaults = NotificationMuteConfig()
        val issueComment = notif("Bug report", type = "Issue", reason = "comment")
        val issueMention = notif("Need help", type = "Issue", reason = "mention")
        val issueSubscribed = notif("New issue", type = "Issue", reason = "subscribed")
        val prReview = notif("Add feature", type = "PullRequest", reason = "review_requested")
        val prSubscribed = notif("Add feature", type = "PullRequest", reason = "subscribed")
        val discussion = notif("Q&A", type = "Discussion", reason = "subscribed")
        val ci = notif("Build failed", type = "CheckSuite", reason = "ci_activity")
        val release = notif("v1.0.0", type = "Release", reason = "subscribed")

        assertTrue(NotificationMuteRules.shouldRemind(issueComment, defaults))
        assertTrue(NotificationMuteRules.shouldRemind(issueMention, defaults))
        assertTrue(NotificationMuteRules.shouldRemind(issueSubscribed, defaults))
        assertTrue(NotificationMuteRules.shouldRemind(prReview, defaults))
        assertTrue(NotificationMuteRules.shouldRemind(prSubscribed, defaults))
        assertTrue(NotificationMuteRules.shouldRemind(discussion, defaults))
        assertTrue(NotificationMuteRules.shouldRemind(ci, defaults))
        assertTrue(NotificationMuteRules.shouldRemind(release, defaults))

        // 单独关闭评论提醒只拦截评论/回复/提及，不影响订阅或 CI 开关；静音规则优先级最高
        val noComments = defaults.copy(notifyComments = false, notifyIssues = false, notifyCi = false, mutedRepos = setOf("noisy/repo"))
        assertFalse(NotificationMuteRules.shouldRemind(issueComment, noComments))
        assertFalse(NotificationMuteRules.shouldRemind(issueMention, noComments))
        assertFalse(NotificationMuteRules.shouldRemind(issueSubscribed, noComments))
        assertFalse(NotificationMuteRules.shouldRemind(ci, noComments))
        assertTrue(NotificationMuteRules.shouldRemind(prSubscribed, noComments))
        assertFalse(NotificationMuteRules.shouldRemind(notif("Noisy", fullName = "noisy/repo", reason = "comment"), defaults.copy(mutedRepos = setOf("noisy/repo"))))
    }
}
