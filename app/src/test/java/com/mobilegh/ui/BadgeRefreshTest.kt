package com.mobilegh.ui

import com.mobilegh.data.LocalNotifications
import com.mobilegh.data.Notification
import com.mobilegh.data.NotificationStore
import com.mobilegh.data.Repo
import com.mobilegh.data.Subject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 未读数角标：回到前台时刷新，但 60 秒内只拉取一次，并与本机已读/已完成状态一致 */
class BadgeRefreshTest {
    @Test fun unreadCountSurvivesRecompositionAndResetsOnAccountSwitch() {
        Badges.bind(12)
        Badges.unread = 9
        Badges.bind(12)
        assertEquals(9, Badges.unread)
        Badges.bind(13)
        assertEquals(0, Badges.unread)
    }

    @Test fun firstFetchIsAlwaysDue() {
        assertTrue(badgeRefreshDue(null, 0L))
    }

    @Test fun fetchIsThrottledToOncePerMinute() {
        val last = 1_000L
        assertFalse(badgeRefreshDue(last, last + BADGE_REFRESH_MIN_INTERVAL_MS - 1))
        assertTrue(badgeRefreshDue(last, last + BADGE_REFRESH_MIN_INTERVAL_MS))
        assertTrue(badgeRefreshDue(last, last + 5 * 60_000L))
    }

    @Test fun effectiveUnreadBadgeExcludesLocalReadAndDoneThreadsAndDeduplicates() {
        val prev = NotificationStore.storage
        val isolated = NotificationStore.Storage(null)
        val login = "alice"
        val readOnDevice = Notification(
            id = "rest-1",
            unread = true,
            subject = Subject(type = "Issue", title = "Read item", url = "https://api.github.com/repos/octo/app/issues/51"),
            repository = Repo(fullName = "octo/app"),
        )
        val doneByGraphQl = Notification(
            id = "gql-2",
            unread = false,
            subject = Subject(type = "Issue", title = "Done item", url = "https://github.com/octo/app/issues/50"),
            repository = Repo(fullName = "octo/app"),
        )
        val doneReturnedByRest = Notification(
            id = "rest-2",
            unread = true,
            subject = Subject(type = "Issue", title = "Done item", url = "https://api.github.com/repos/octo/app/issues/50"),
            repository = Repo(fullName = "octo/app"),
        )
        val activeRest = Notification(
            id = "rest-3",
            unread = true,
            subject = Subject(type = "Issue", title = "Still unread", url = "https://api.github.com/repos/octo/app/issues/52"),
            repository = Repo(fullName = "octo/app"),
        )
        val activeDuplicate = activeRest.copy(
            id = "gql-3",
            subject = activeRest.subject.copy(url = "https://github.com/octo/app/issues/52#issuecomment-1"),
        )
        val markedUnreadLocally = Notification(
            id = "rest-4",
            unread = false,
            subject = Subject(type = "Issue", title = "Marked unread", url = "https://api.github.com/repos/octo/app/issues/53"),
            repository = Repo(fullName = "octo/app"),
        )
        isolated.cache[login] = LocalNotifications(
            read = listOf(readOnDevice.id),
            done = listOf(doneByGraphQl),
        )
        try {
            NotificationStore.storage = isolated
            // Only read/done items returned by server -> Home badge must be 0 (no false badge!)
            assertEquals(0, effectiveUnreadBadgeCount(login, listOf(readOnDevice, doneReturnedByRest)))
            // Active duplicated thread + locally marked unread -> 2 (deduped)
            isolated.cache[login] = LocalNotifications(
                read = listOf(readOnDevice.id),
                unread = listOf(markedUnreadLocally.id),
                done = listOf(doneByGraphQl),
                known = listOf(markedUnreadLocally),
            )
            assertEquals(
                2,
                effectiveUnreadBadgeCount(login, listOf(readOnDevice, doneReturnedByRest, activeRest, activeDuplicate)),
            )
            // Null login still deduplicates raw unread server threads
            assertEquals(1, effectiveUnreadBadgeCount(null, listOf(activeRest, activeDuplicate)))
        } finally {
            NotificationStore.storage = prev
        }
    }
}
