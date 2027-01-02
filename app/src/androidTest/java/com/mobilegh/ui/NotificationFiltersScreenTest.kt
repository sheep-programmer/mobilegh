package com.mobilegh.ui

import android.content.ContextWrapper
import androidx.activity.ComponentActivity
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.SnackbarHostState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.onNodeWithTag
import com.mobilegh.ui.components.Page
import kotlinx.coroutines.launch
import androidx.activity.enableEdgeToEdge
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.onRoot
import com.mobilegh.nav.Screen
import org.junit.Assert.assertTrue
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.mobilegh.data.Invitation
import com.mobilegh.data.LocalNotifications
import com.mobilegh.data.Notification
import com.mobilegh.data.NotificationMuteConfig
import com.mobilegh.data.NotificationMuteRules
import com.mobilegh.data.NotificationStore
import com.mobilegh.data.OrgMembership
import com.mobilegh.data.Repo
import com.mobilegh.data.Session
import com.mobilegh.data.Subject
import com.mobilegh.data.User
import com.mobilegh.data.WidgetStore
import com.mobilegh.i18n.AppLanguage
import com.mobilegh.i18n.I18n
import com.mobilegh.nav.Loader
import com.mobilegh.nav.Entry
import com.mobilegh.nav.LocalEntry
import com.mobilegh.nav.LocalNav
import com.mobilegh.nav.Navigator
import com.mobilegh.nav.Pager
import com.mobilegh.nav.PagerPage
import com.mobilegh.ui.screens.NotifState
import com.mobilegh.ui.screens.NotificationsScreen
import com.mobilegh.ui.theme.MobileGhTheme
import java.util.UUID
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class NotificationFiltersScreenTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val nav = Navigator()
    private var previousLanguage = AppLanguage.Chinese
    private var previousUnread = 0

    @Before fun forceChinese() = compose.runOnUiThread {
        previousLanguage = I18n.choice
        previousUnread = Badges.unread
        // 只让测试页面看到未登录状态，快照不提交到全局会话。
        val snapshot = Snapshot.takeMutableSnapshot()
        val entry = try {
            snapshot.enter {
                Session.login = null
                Entry(Screen.Notifications)
            }
        } finally {
            snapshot.dispose()
        }
        assertNull(entry.login)
        nav.stack.add(entry)
        entry.bag["notif:state"] = NotifState(LocalNotifications())
        I18n.select(AppLanguage.Chinese)
    }

    @After fun restoreLanguage() = compose.runOnUiThread {
        nav.dispose()
        Badges.unread = previousUnread
        I18n.select(previousLanguage)
    }

    @Test fun undoStaysAboveSystemNavigationAndWorksAcrossFilters() {
        val item = thread(1707, "Backend workflow run fai", "Acme", "Organization", "manual")
        compose.runOnUiThread {
            compose.activity.enableEdgeToEdge()
        }
        val entry = nav.top
        for (mode in 0..1) entry.bag["notif:$mode"] = Pager<Notification>(entry.scope).apply {
            restoreFrom(listOf(item), pages = 1, ended = true)
        }
        entry.bag["rinv"] = Loader<List<Invitation>>(entry.scope) { emptyList() }.apply { accept(emptyList()) }
        entry.bag["oinv"] = Loader<List<OrgMembership>>(entry.scope) { emptyList() }.apply { accept(emptyList()) }
        compose.setContent {
            CompositionLocalProvider(LocalNav provides nav, LocalEntry provides entry) {
                MobileGhTheme { NotificationsScreen() }
            }
        }
        compose.onNodeWithContentDescription("更多").performClick()
        compose.onNodeWithText("标为已完成").performClick()
        compose.waitUntil(3000) { compose.onNodeWithText("撤销").isDisplayed() }
        val view = compose.activity.window.decorView
        val bottom = compose.runOnIdle {
            requireNotNull(ViewCompat.getRootWindowInsets(view)).getInsets(WindowInsetsCompat.Type.navigationBars()).bottom
        }
        val safeEdge = view.height.toFloat() - bottom
        val message = compose.onNodeWithText("已将「", substring = true, useUnmergedTree = true)
        val undo = compose.onNodeWithText("撤销")
        for (node in listOf(message, undo)) {
            val bounds = node.assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            assertTrue("Content $bounds should be above system navigation at $safeEdge", bounds.bottom < safeEdge)
        }
        captureLayoutIfRequested(compose.onRoot(), "undo")
        compose.onNodeWithText("全部").performClick()
        undo.assertIsDisplayed().performClick()
        compose.onNodeWithText(item.subject.title).assertIsDisplayed()
    }

    @Test fun coldInboxMergesRestoredOverridesWithAlreadyLoadedRows() {
        val loaded = thread(11, "Read locally", "Acme", "Organization", "manual")
        val local = thread(12, "Unread locally", "Acme", "Organization", "mention").copy(unread = false)
        val entry = nav.top
        val previous = NotificationStore.storage
        val isolated = NotificationStore.Storage(null)
        isolated.cache[""] = LocalNotifications(read = listOf(loaded.id), unread = listOf(local.id), known = listOf(local))
        try {
            NotificationStore.storage = isolated
            entry.bag.remove("notif:state")
            entry.bag["notif:0"] = Pager<Notification>(entry.scope).apply {
                restoreFrom(listOf(loaded), pages = 1, ended = true)
            }
            entry.bag["rinv"] = Loader<List<Invitation>>(entry.scope) { emptyList() }.apply { accept(emptyList()) }
            entry.bag["oinv"] = Loader<List<OrgMembership>>(entry.scope) { emptyList() }.apply { accept(emptyList()) }
            compose.setContent {
                CompositionLocalProvider(LocalNav provides nav, LocalEntry provides entry) {
                    MobileGhTheme { NotificationsScreen() }
                }
            }
            compose.waitUntil(5000) { compose.onNodeWithText("1 条未读").isDisplayed() }
            compose.onNodeWithText(local.subject.title).assertIsDisplayed()
            compose.onNodeWithText(loaded.subject.title).assertDoesNotExist()
            compose.runOnIdle { assertEquals(1, Badges.unread) }
        } finally {
            NotificationStore.storage = previous
        }
    }

    @Test fun restoredInboxTracksLocalUnreadAndMuteChangesWithoutReloading() {
        val loaded = thread(11, "Loaded issue", "Acme", "Organization", "manual")
        val local = thread(12, "Local issue", "Acme", "Organization", "mention").copy(unread = false)
        val state = NotifState(LocalNotifications(known = listOf(local, loaded)))
        val entry = nav.top
        entry.bag["notif:state"] = state
        entry.bag["notif:0"] = Pager<Notification>(entry.scope).apply {
            restoreFrom(listOf(loaded), pages = 1, ended = true)
        }
        entry.bag["rinv"] = Loader<List<Invitation>>(entry.scope) { emptyList() }.apply { accept(emptyList()) }
        entry.bag["oinv"] = Loader<List<OrgMembership>>(entry.scope) { emptyList() }.apply { accept(emptyList()) }
        val app = compose.activity.applicationContext
        val account = "test-${UUID.randomUUID()}"
        val isolated = object : ContextWrapper(app) {
            override fun getApplicationContext() = this
            override fun getSharedPreferences(name: String, mode: Int) = app.getSharedPreferences("$account-$name", mode)
        }
        val listener = WidgetStore.listener
        val hidden = WidgetStore.hideInboxDetails
        val widgetPrefs = isolated.getSharedPreferences("widgets", 0)
        val previousStore = NotificationStore.storage
        val saved = LocalNotifications(read = listOf("7"), ignored = listOf("8"), known = listOf(loaded))
        val list = compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.ScrollToIndex))
        fun show(item: Notification) {
            assertEquals(hidden, WidgetStore.hideInboxDetails)
            list.performScrollToNode(hasText(item.subject.title))
            compose.onNodeWithText(item.subject.title).assertIsDisplayed()
        }
        fun onlyLoaded() {
            compose.onNodeWithText("1 条未读").assertIsDisplayed()
            show(loaded)
            val index = list.fetchSemanticsNode().config[SemanticsProperties.IndexForKey]
            assertTrue(index(loaded.id) >= 0)
            assertEquals(-1, index(local.id))
            compose.onNodeWithText(local.subject.title).assertDoesNotExist()
        }
        try {
            // init reads this flag immediately, even while other widgets are on screen.
            check(widgetPrefs.edit().putBoolean("hide_inbox_details", hidden).commit())
            compose.runOnUiThread {
                WidgetStore.listener = null
                WidgetStore.init(isolated)
                assertEquals(hidden, WidgetStore.hideInboxDetails)
                NotificationStore.init(isolated)
                NotificationMuteRules.init(isolated)
            }
            NotificationStore.save(account, saved)
            NotificationStore.save("$account-other", LocalNotifications(unread = listOf("9")))
            val notificationPrefs = isolated.getSharedPreferences("local_notifications", 0)
            val records = notificationPrefs.all.toMap()
            assertEquals(setOf(account, "$account-other"), records.keys)
            WidgetStore.saveInbox(account, listOf(local.copy(unread = true)), more = true)
            val inbox = requireNotNull(WidgetStore.cachedInbox(account))
            val initial = widgetPrefs.all.toMap()
            compose.setContent {
                CompositionLocalProvider(LocalNav provides nav, LocalEntry provides entry) {
                    MobileGhTheme { NotificationsScreen() }
                }
            }
            onlyLoaded()
            compose.runOnIdle { state.markUnread(local.id) }
            compose.onNodeWithText("2 条未读").assertIsDisplayed()
            show(local)
            compose.runOnIdle { NotificationMuteRules.update(NotificationMuteConfig(mutedKeywords = listOf("Local"))) }
            onlyLoaded()
            compose.runOnIdle { NotificationMuteRules.update(NotificationMuteConfig()) }
            compose.onNodeWithText("2 条未读").assertIsDisplayed()
            show(local)
            compose.runOnIdle { state.markRead(local.id) }
            onlyLoaded()
            assertEquals(records, notificationPrefs.all)
            NotificationStore.init(isolated)
            assertEquals(saved, NotificationStore.read(account))
            assertEquals(inbox, WidgetStore.cachedInbox(account))
            assertEquals(initial, widgetPrefs.all)
            assertEquals(hidden, WidgetStore.hideInboxDetails)
        } finally {
            compose.runOnUiThread {
                entry.dispose()
                NotificationStore.storage = previousStore
                WidgetStore.init(app)
                WidgetStore.listener = listener
                NotificationMuteRules.init(app)
            }
            for (name in listOf("widgets", "local_notifications", "mobilegh_notify_mute")) {
                app.deleteSharedPreferences("$account-$name")
            }
        }
        assertTrue(account !in previousStore.cache.keys && "$account-other" !in previousStore.cache.keys)
        assertEquals(hidden, WidgetStore.hideInboxDetails)
    }

    @Test fun pageSnackbarFollowsTheKeyboard() {
        val host = SnackbarHostState()
        compose.runOnUiThread { compose.activity.enableEdgeToEdge() }
        compose.setContent {
            CompositionLocalProvider(LocalNav provides nav, LocalEntry provides nav.root) {
                MobileGhTheme {
                    Page("Keyboard", snackbar = host) { pad ->
                        BasicTextField("Focus", {}, Modifier.padding(pad).testTag("keyboard"))
                    }
                }
            }
        }
        val view = compose.activity.window.decorView
        fun keyboard() = ViewCompat.getRootWindowInsets(view)?.getInsets(WindowInsetsCompat.Type.ime())?.bottom ?: 0
        compose.onNodeWithTag("keyboard").performClick()
        compose.waitUntil(5000) { keyboard() > 0 }
        compose.runOnUiThread { nav.root.scope.launch { host.showSnackbar("Change saved", "Undo") } }
        compose.waitUntil(3000) { compose.onNodeWithText("Undo").isDisplayed() }
        val edge = view.height.toFloat() - keyboard()
        val bounds = compose.onNodeWithText("Undo").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        assertTrue("Action $bounds must clear the keyboard at $edge", bounds.bottom < edge)
        val page = isRoot() and hasAnyDescendant(hasTestTag("keyboard"))
        captureLayoutIfRequested(compose.onNode(page, useUnmergedTree = true), "keyboard")
    }

    @Test fun combinedFiltersCanFindLaterPagesAndClearFromAnEmptyTab() {
        val orgManual = thread(1, "Organization manual thread", "Acme", "Organization", "manual")
        val orgSubscribed = thread(2, "Organization subscribed thread", "Acme", "Organization", "subscribed")
        val personal = thread(3, "Personal thread", "alice", "User", "manual")
        val later = thread(4, "Later matching thread", "ACME", "Organization", "manual")
        val entry = nav.top
        entry.bag["notif:0"] = Pager<Notification>(entry.scope).apply {
            restoreFrom(listOf(orgManual, orgSubscribed, personal), pages = 1, ended = true)
        }
        // Open All after applying both filters so the first page can be checked before loading page two.
        entry.bag["notif:1"] = Pager<Notification>(entry.scope, fetchPage = { page, _ ->
            check(page == 2) { "Expected to load page 2, requested page $page" }
            PagerPage(listOf(later), hasMore = false)
        }).apply {
            restoreFrom(listOf(orgSubscribed, personal), pages = 1, ended = false)
        }
        entry.bag["notif:2"] = Pager<Notification>(entry.scope).apply {
            restoreFrom(emptyList(), pages = 1, ended = true)
        }
        entry.bag["rinv"] = Loader<List<Invitation>>(entry.scope) { emptyList() }.apply { accept(emptyList()) }
        entry.bag["oinv"] = Loader<List<OrgMembership>>(entry.scope) { emptyList() }.apply { accept(emptyList()) }

        compose.setContent {
            CompositionLocalProvider(LocalNav provides nav, LocalEntry provides entry) {
                MobileGhTheme { NotificationsScreen() }
            }
        }

        // A zero-width Text still exposes its full semantics and its parent remains clickable.
        for (label in listOf("类型", "原因", "组织", "仓库")) {
            val layouts = mutableListOf<TextLayoutResult>()
            compose.onNodeWithText(label, useUnmergedTree = true).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
            val layout = layouts.single()
            org.junit.Assert.assertTrue(label, layout.size.width > 0 && !layout.isLineEllipsized(0))
        }
        compose.onNodeWithText("组织").performScrollTo().performClick()
        val inDialog = hasAnyAncestor(isDialog()) and hasClickAction()
        compose.onNode(inDialog and hasText("Acme")).performClick()
        compose.onNode(inDialog and hasText("完成")).performClick()
        compose.onNodeWithText("已加载 3 条，筛选后剩 2 条").assertIsDisplayed()

        compose.onNodeWithText("原因").performClick()
        val inPopup = hasAnyAncestor(isPopup()) and hasClickAction()
        compose.onNode(inPopup and hasText("手动订阅")).performScrollTo().performClick()
        compose.onNode(inPopup and hasText("完成")).performScrollTo().performClick()
        compose.onNodeWithText("Organization manual thread").assertIsDisplayed()
        compose.onNodeWithText("已加载 3 条，筛选后剩 1 条").assertIsDisplayed()

        compose.onNodeWithText("全部").performClick()
        compose.onNodeWithText("已加载的通知里没有匹配的结果").assertIsDisplayed()
        compose.onNodeWithText("Later matching thread").assertDoesNotExist()
        compose.onNodeWithText("加载更多").performClick()
        compose.waitUntil(5_000) {
            compose.onAllNodesWithText("Later matching thread").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("Later matching thread").assertIsDisplayed()
        compose.onNodeWithText("已加载 3 条，筛选后剩 1 条").assertIsDisplayed()
        compose.onNodeWithText("加载更多").assertDoesNotExist()

        compose.onNodeWithText("参与的").performScrollTo().performClick()
        compose.onNodeWithText("没有匹配的通知").assertIsDisplayed()
        compose.onNodeWithText("清除筛选").performClick()
        compose.onNodeWithText("暂无通知").assertIsDisplayed()
        compose.onNodeWithText("未读").performClick()
        compose.onNodeWithText("3 条未读").assertIsDisplayed()
    }

    private fun thread(id: Long, title: String, login: String, ownerType: String, reason: String) = Notification(
        id = id.toString(),
        unread = true,
        reason = reason,
        subject = Subject(title = title, type = "Issue"),
        repository = Repo(id = id, name = "repo-$id", fullName = "$login/repo-$id", owner = User(login = login, type = ownerType)),
    )
}
