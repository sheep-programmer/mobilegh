package com.mobilegh.ui.screens

import com.mobilegh.data.LocalNotifications
import com.mobilegh.data.Notification
import com.mobilegh.data.Repo
import com.mobilegh.data.Subject
import com.mobilegh.data.User
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationFiltersTest {
    @Test fun unreadIndexesTrackBulkChangesAndKeepLocalOrder() {
        val state = NotifState(LocalNotifications(read = List(5000) { "id$it" }))
        val batch = List(1000) { Notification(id = "id${it + 4200}", unread = true) }
        assertEquals(200, batch.count(state::unread))
        state.markMany(batch + batch.first(), asRead = false)
        assertEquals(1000, batch.count(state::unread))
        assertEquals(batch.map { it.id }, state.snapshot().unread)
        state.markMany(batch, asRead = true)
        assertEquals(0, batch.count(state::unread))
        assertEquals(List(5000) { "id${it + 200}" }, state.snapshot().read)
        assertEquals(emptyList<String>(), state.snapshot().unread)
    }

    @Test fun pendingCompletionPersistsOnlyAfterCommitAndCanBeUndone() {
        val item = Notification(id = "local")
        val saved = LocalNotifications(unread = listOf(item.id), known = listOf(item))
        val state = NotifState(saved)
        repeat(2) { attempt ->
            state.pending[item.id] = NotifState.Pending(wasRead = false, wasUnread = true)
            state.complete(item)
            state.markRead(item.id)
            assertEquals(false, state.unread(item))
            assertEquals(saved, state.snapshot())
            if (attempt == 0) {
                state.restore(item.id)
                assertEquals(true, state.unread(item))
            } else {
                state.pending.remove(item.id)
                assertEquals(listOf(item), state.snapshot().done)
            }
        }
    }

    @Test fun restAndGraphQlCopiesOfOneThreadHaveTheSameIdentity() {
        val rest = thread("rest-id").copy(
            subject = Subject(type = "Issue", url = "https://api.github.com/repos/Octo/Repo/issues/7"),
        )
        val cloud = thread("cloud-id").copy(
            subject = Subject(type = "Issue", url = "https://github.com/Octo/Repo/issues/7#issuecomment-9"),
        )
        assertEquals(notificationThreadKey(rest), notificationThreadKey(cloud))
    }

    @Test fun openingAnUnreadThreadRemovesItFromTheUnreadFilterImmediately() {
        val item = thread("thread-1").copy(unread = true)
        assertTrue(isNotificationVisibleInFilter(item, filter = 0, readIds = emptySet(), markedUnreadIds = emptySet()))
        assertFalse(isNotificationVisibleInFilter(item, filter = 0, readIds = setOf(item.id), markedUnreadIds = emptySet()))
        assertTrue(isNotificationVisibleInFilter(item, filter = 1, readIds = setOf(item.id), markedUnreadIds = emptySet()))
    }

    @Test fun restAndGraphQlUndoDoneRemovesBothCopiesWithoutLeavingGhostEntries() {
        val rest = thread("rest-51", repo = "mobilegh").copy(
            unread = true,
            updatedAt = "2027-01-02T08:00:00Z",
            subject = Subject(title = "Bug 51", type = "Issue", url = "https://api.github.com/repos/example/mobilegh/issues/51"),
        )
        val cloud = thread("graphql-51", repo = "mobilegh").copy(
            unread = false,
            updatedAt = "2027-01-02T08:00:00Z",
            subject = Subject(title = "Bug 51", type = "Issue", url = "https://github.com/example/mobilegh/issues/51"),
        )
        val state = NotifState(LocalNotifications())
        state.complete(rest)
        state.markRead(rest)
        assertTrue(state.isDone(rest))
        assertTrue(state.isDone(cloud))

        // 云端撤销传入的是 GraphQL 副本，必须把本地的 REST 副本与 threadKey 一并清干净
        state.restore(cloud)
        assertFalse(state.isDone(rest))
        assertFalse(state.isDone(cloud))
        assertTrue(state.doneItems.isEmpty())
        assertTrue(state.done.isEmpty())
    }

    @Test fun newerReplyOrWorkflowRerunReopensPreviouslyReadAndDoneThread() {
        val t1 = "2027-01-02T05:00:00Z"
        val t2 = "2027-01-02T08:53:00Z"
        val attempt3 = thread("ci-88", repo = "adblocker", type = "CheckSuite", reason = "ci_activity").copy(
            unread = true,
            updatedAt = t1,
            subject = Subject(title = "Fork signed build workflow run, Attempt #3 failed for main branch", type = "CheckSuite", url = null),
        )
        val attempt8 = attempt3.copy(
            updatedAt = t2,
            subject = attempt3.subject.copy(title = "Fork signed build workflow run, Attempt #8 failed for main branch"),
        )
        val state = NotifState(LocalNotifications())
        state.complete(attempt3)
        state.markRead(attempt3)
        assertTrue(state.isDone(attempt3))
        assertFalse(state.unread(attempt3))

        // 同一线程在更晚时间重新触发（Attempt #8 / 新评论）必须立刻恢复为未读，不再被旧完成/已读记录吞掉
        assertFalse(state.isDone(attempt8))
        assertTrue(state.unread(attempt8))
        state.reconcileWithServer(listOf(attempt8))
        assertTrue(state.doneItems.isEmpty())
        assertFalse("ci-88" in state.read)
    }

    @Test fun genericActionsUrlDoesNotCollideDistinctWorkflowThreads() {
        val ciA = thread("1", repo = "app", type = "CheckSuite").copy(
            subject = Subject(title = "CI workflow run failed", type = "CheckSuite", url = "https://github.com/example/app/actions"),
        )
        val ciB = thread("2", repo = "app", type = "CheckSuite").copy(
            subject = Subject(title = "Release workflow run failed", type = "CheckSuite", url = "https://github.com/example/app/actions"),
        )
        assertTrue(notificationThreadKey(ciA) != notificationThreadKey(ciB))
    }

    @Test fun viewingIssueDirectlyMarksMatchingInboxThreadReadAndMergesIntoState() {
        val prev = com.mobilegh.data.NotificationStore.storage
        try {
            com.mobilegh.data.NotificationStore.storage = com.mobilegh.data.NotificationStore.Storage(null)
            val login = "tester"
            val issueNotif = thread("t-50", login = "sheep", repo = "mobilegh", reason = "comment").copy(
                unread = true,
                updatedAt = "2027-01-02T08:00:00Z",
                subject = Subject(title = "Bug 50", type = "Issue", url = "https://api.github.com/repos/sheep/mobilegh/issues/50"),
            )
            com.mobilegh.data.NotificationStore.rememberServerInbox(login, listOf(issueNotif))
            val state = NotifState(com.mobilegh.data.NotificationStore.read(login))
            assertTrue(state.unread(issueNotif))

            val key = com.mobilegh.data.threadKeyForWebUrl("sheep", "mobilegh", "issues", 50)
            val matched = com.mobilegh.data.NotificationStore.markViewedThreadsRead(login, setOf(key), "2027-01-02T08:00:00Z")
            assertEquals(listOf("t-50"), matched.map { it.id })

            state.mergeExternal(com.mobilegh.data.NotificationStore.read(login))
            assertFalse(state.unread(issueNotif))
            assertTrue(com.mobilegh.data.NotificationStore.unread(login, listOf(issueNotif)).isEmpty())

            // 若之后该 Issue 收到更晚的新回复，应立刻再次变为未读
            val newerReply = issueNotif.copy(updatedAt = "2027-01-02T08:10:00Z")
            assertTrue(state.unread(newerReply))
            assertEquals(listOf("t-50"), com.mobilegh.data.NotificationStore.unread(login, listOf(newerReply)).map { it.id })
        } finally {
            com.mobilegh.data.NotificationStore.storage = prev
        }
    }

    @Test fun systemNotificationFormattingIncludesNumberReasonAndCommentPreview() {
        val n = thread("n1", login = "sheep", repo = "mobilegh", reason = "comment", type = "Issue").copy(
            subject = Subject(title = "[Bug] 一个小bug", type = "Issue", url = "https://api.github.com/repos/sheep/mobilegh/issues/50"),
        )
        assertEquals("#50 [Bug] 一个小bug", com.mobilegh.service.GitHubNotificationDelivery.formatNotificationTitle(n))
        val preview = com.mobilegh.data.GitLinks.CommentPreview(
            author = "ksksmnejs",
            snippet = com.mobilegh.data.GitLinks.summarizeCommentBody("> quoted\n又有一个问题 ![img](https://example.com/a.jpg)"),
            htmlUrl = "https://github.com/sheep/mobilegh/issues/50#issuecomment-1",
        )
        val (line, expanded) = com.mobilegh.service.GitHubNotificationDelivery.formatNotificationText(n, "sheep/mobilegh", preview)
        assertTrue(line.startsWith("@ksksmnejs: 又有一个问题"))
        assertTrue(expanded.contains("sheep/mobilegh"))
        assertTrue(expanded.contains("Issue"))
    }

    @Test fun documentedReasonsAreSelectableWithoutLoadingAMatchingThread() {
        val missingReasons = setOf(
            "manual", "approval_requested", "agent_session_finished", "member_feature_requested", "security_advisory_credit",
        )

        val options = notificationReasonOptions(emptyList(), emptySet())

        assertEquals(emptySet<String>(), missingReasons - options.map { it.id }.toSet())
    }

    @Test fun reasonOptionsIncludeObservedAndSelectedReasonsWithoutDuplicates() {
        val options = notificationReasonOptions(
            listOf(thread("1", reason = "manual"), thread("2", reason = "future_reason"), thread("3", reason = "")),
            selected = setOf("future_reason", "no_longer_loaded"),
        )

        assertEquals(1, options.count { it.id == "manual" })
        assertEquals(listOf("future_reason", "no_longer_loaded"), options.takeLast(2).map { it.label })
    }

    @Test fun organizationOptionsUseTypedOwnersAndKeepSelectedOrganizationsAvailable() {
        val options = notificationOrganizationOptions(
            listOf(
                thread("1", login = "Octo", ownerType = "Organization"),
                thread("2", login = "octo", ownerType = "Organization"),
                thread("3", login = "Personal", ownerType = "User"),
                thread("4", login = "", ownerType = "Organization"),
            ),
            selected = setOf("previous-org"),
        )

        assertEquals(listOf("octo" to "Octo", "previous-org" to "previous-org"), options.map { it.id to it.label })
    }

    @Test fun organizationsMatchAcrossRepositoriesAndCombineWithExistingFilters() {
        val notifications = listOf(
            thread("1", "Octo", "Organization", repo = "one"),
            thread("2", "octo", "Organization", repo = "two"),
            thread("3", "Partner", "Organization", repo = "two"),
            thread("4", "Octo", "User", repo = "one"),
            thread("5", "Octo", "Organization", repo = "one", reason = "subscribed"),
            thread("6", "Octo", "Organization", repo = "one", type = "PullRequest"),
        )
        val orgs = setOf("octo", "partner")

        assertEquals(listOf("1", "2", "3", "5", "6"), notifications.filter {
            matchNotifFilters(it, emptySet(), emptySet(), emptySet(), orgs)
        }.map { it.id })
        assertEquals(listOf("1"), notifications.filter {
            matchNotifFilters(it, setOf("Issue"), setOf("manual"), setOf("Octo/one"), orgs)
        }.map { it.id })
    }

    private fun thread(
        id: String,
        login: String = "example",
        ownerType: String = "User",
        repo: String = "repo",
        reason: String = "manual",
        type: String = "Issue",
    ) = Notification(
        id = id,
        reason = reason,
        subject = Subject(type = type),
        repository = Repo(fullName = "$login/$repo", owner = User(login = login, type = ownerType)),
    )
}
