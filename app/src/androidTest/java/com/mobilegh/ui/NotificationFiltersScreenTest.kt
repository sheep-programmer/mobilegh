package com.mobilegh.ui

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.mobilegh.data.Invitation
import com.mobilegh.data.Notification
import com.mobilegh.data.OrgMembership
import com.mobilegh.data.Repo
import com.mobilegh.data.Subject
import com.mobilegh.data.User
import com.mobilegh.i18n.AppLanguage
import com.mobilegh.i18n.I18n
import com.mobilegh.nav.Loader
import com.mobilegh.nav.LocalEntry
import com.mobilegh.nav.LocalNav
import com.mobilegh.nav.Navigator
import com.mobilegh.nav.Pager
import com.mobilegh.nav.PagerPage
import com.mobilegh.ui.screens.NotificationsScreen
import com.mobilegh.ui.theme.MobileGhTheme
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class NotificationFiltersScreenTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val nav = Navigator()
    private var previousLanguage = AppLanguage.Chinese

    @Before fun forceChinese() = compose.runOnUiThread {
        previousLanguage = I18n.choice
        I18n.select(AppLanguage.Chinese)
    }

    @After fun restoreLanguage() = compose.runOnUiThread {
        nav.dispose()
        I18n.select(previousLanguage)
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
