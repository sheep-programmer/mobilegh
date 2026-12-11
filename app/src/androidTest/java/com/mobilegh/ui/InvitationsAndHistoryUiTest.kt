package com.mobilegh.ui

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.mobilegh.data.History
import com.mobilegh.data.Net
import com.mobilegh.data.Session
import com.mobilegh.data.User
import com.mobilegh.i18n.AppLanguage
import com.mobilegh.i18n.I18n
import com.mobilegh.nav.LocalEntry
import com.mobilegh.nav.LocalNav
import com.mobilegh.nav.Navigator
import com.mobilegh.nav.Screen
import com.mobilegh.ui.screens.InvitationsScreen
import com.mobilegh.ui.screens.RecentRepositoriesScreen
import com.mobilegh.ui.theme.MobileGhTheme
import java.util.concurrent.atomic.AtomicBoolean
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class InvitationsAndHistoryUiTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val nav = Navigator()
    private val fixtureLogin = "mobilegh-invite-history-fixture"
    private var previousProxy = ""
    private var previousAccount: String? = null
    private var previousLanguage = AppLanguage.Chinese

    @Before fun setUp() = compose.runOnUiThread {
        previousProxy = Net.apiProxy
        previousAccount = Session.login
        previousLanguage = I18n.choice
        I18n.select(AppLanguage.Chinese)
    }

    @After fun tearDown() = compose.runOnUiThread {
        nav.dispose()
        Net.apiProxy = previousProxy
        if (Session.login == fixtureLogin) {
            History.clearRepositories()
            History.clearSearches()
            Session.signOut()
            previousAccount?.let(Session::switchTo)
        }
        I18n.select(previousLanguage)
    }

    @Test fun deletingRecentRepositoryRefreshesImmediately() {
        compose.runOnUiThread {
            Session.signIn("history-ui-fixture", User(login = fixtureLogin))
            History.clearRepositories()
            History.navigation(Screen.Repo("octocat", "hello-world"))
            History.navigation(Screen.Repo("octocat", "spoon-knife"))
        }
        compose.setContent {
            MobileGhTheme {
                CompositionLocalProvider(LocalNav provides nav, LocalEntry provides nav.top) {
                    RecentRepositoriesScreen()
                }
            }
        }
        compose.onNodeWithText("octocat/hello-world").assertIsDisplayed()
        compose.onNodeWithText("octocat/spoon-knife").assertIsDisplayed()
        compose.onNodeWithContentDescription("移除最近浏览：octocat/hello-world").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("octocat/hello-world").assertDoesNotExist()
        compose.onNodeWithText("octocat/spoon-knife").assertIsDisplayed()
    }

    @Test fun invitationInviterOpensProfileAndDeclineStaysGoneOnReentry() {
        val declined = AtomicBoolean(false)
        val mounted = mutableStateOf(0)
        LoopbackApi { method, path, _ ->
            when {
                method == "GET" && path.startsWith("/user/repository_invitations") -> {
                    val body = if (declined.get()) "[]" else """
                        [{
                          "id": 42,
                          "permissions": "write",
                          "created_at": "2026-12-09T10:00:00Z",
                          "expired": false,
                          "inviter": {"login": "alice", "type": "User", "avatar_url": ""},
                          "repository": {"name": "demo", "full_name": "alice/demo", "owner": {"login": "alice", "type": "User"}}
                        }]
                    """.trimIndent()
                    200 to body
                }
                method == "DELETE" && path == "/user/repository_invitations/42" -> {
                    declined.set(true)
                    204 to ""
                }
                method == "GET" && path.startsWith("/user/memberships/orgs") -> 200 to "[]"
                else -> 404 to "{}"
            }
        }.use { server ->
            compose.runOnUiThread {
                Net.apiProxy = server.base
                Session.signIn("invite-ui-fixture", User(login = fixtureLogin))
            }
            compose.setContent {
                MobileGhTheme {
                    val key = mounted.value
                    androidx.compose.runtime.key(key) {
                        CompositionLocalProvider(LocalNav provides nav, LocalEntry provides nav.top) {
                            InvitationsScreen()
                        }
                    }
                }
            }
            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("alice/demo").fetchSemanticsNodes().isNotEmpty()
            }
            // Tapping inviter's login navigates to their profile.
            compose.onNodeWithText("alice").performClick()
            compose.runOnIdle {
                assertEquals(Screen.Profile("alice"), nav.top.screen)
                nav.pop()
            }
            // Declining sends DELETE and remains absent even after remounting the screen.
            compose.onNodeWithText("拒绝").performClick()
            compose.waitUntil(5_000) {
                compose.onAllNodesWithText("拒绝仓库邀请？").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onAllNodesWithText("拒绝")[1].performClick()
            compose.waitUntil(10_000) { declined.get() }
            assertTrue(server.requests.any { it == "DELETE /user/repository_invitations/42" })
            compose.runOnUiThread {
                nav.push(Screen.Invitations)
                mounted.value += 1
            }
            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("没有待处理的仓库邀请").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("alice/demo").assertDoesNotExist()
        }
    }
}
