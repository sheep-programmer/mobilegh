package com.mobilegh.ui

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.mobilegh.data.BrowseCache
import com.mobilegh.data.ContributionRecord
import com.mobilegh.data.ContributionSnapshot
import com.mobilegh.data.ContributionSource
import com.mobilegh.data.Net
import com.mobilegh.data.User
import com.mobilegh.i18n.AppLanguage
import com.mobilegh.i18n.I18n
import com.mobilegh.nav.LocalEntry
import com.mobilegh.nav.LocalNav
import com.mobilegh.nav.Navigator
import com.mobilegh.nav.Screen
import com.mobilegh.ui.screens.ContributorPreview
import com.mobilegh.ui.screens.ContributorsScreen
import com.mobilegh.ui.screens.rememberContributorPreview
import com.mobilegh.ui.theme.MobileGhTheme
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ContributorLoadingDeviceTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val nav = Navigator()
    private val oldProxy = Net.apiProxy
    private val oldLanguage = I18n.choice
    private val route = Screen.Contributors("sample", "large")

    @After fun restore() = compose.runOnUiThread {
        nav.dispose()
        Net.apiProxy = oldProxy
        I18n.select(oldLanguage)
    }

    private fun mount(server: LoopbackApi) {
        compose.runOnUiThread {
            Net.apiProxy = server.base
            I18n.select(AppLanguage.Chinese)
            nav.push(route)
        }
        compose.setContent {
            val entry = nav.top
            androidx.compose.runtime.key(entry.id) {
                CompositionLocalProvider(LocalNav provides nav, LocalEntry provides entry) {
                    MobileGhTheme { if (entry.screen == route) ContributorsScreen(route.owner, route.name) }
                }
            }
        }
    }

    @Test fun largeRepoShowsFirstPageWhileRankingIsBlockedThenReusesBothFromDisk() {
        val release = CountDownLatch(1)
        val recent = (1..100).joinToString(",", "[", "]") {
            """{"sha":"s$it","author":{"login":"recent","id":1}}"""
        }
        LoopbackApi { _, path, _ ->
            when {
                path.contains("/contributors?") -> 403 to """{"message":"The history or contributor list is too large"}"""
                path.endsWith("/stats/contributors") -> {
                    check(release.await(20, TimeUnit.SECONDS))
                    200 to """[{"author":{"login":"ranked","id":2},"total":54321,"weeks":[{"w":1736035200,"c":31,"a":0,"d":0}]}]"""
                }
                path.endsWith("/commits?per_page=100&page=1") -> 200 to recent
                path.contains("/commits?per_page=1&") -> 200 to """[{"sha":"s1"}]"""
                else -> 404 to "{}"
            }
        }.use { server ->
            try {
                mount(server)
                compose.waitUntil(12_000) { compose.onNodeWithText("recent").isDisplayed() }
                if (compose.onAllNodesWithText("加载贡献排名和周趋势").fetchSemanticsNodes().isNotEmpty()) {
                    compose.onNodeWithText("加载贡献排名和周趋势").performClick()
                }
                compose.onNodeWithText("正在加载贡献排名…").assertIsDisplayed()
                compose.onNodeWithText("近期提交（已加载）").assertIsDisplayed()
                assertEquals(1, server.requests.count { "/contributors?" in it })
                assertEquals(1, server.requests.count { "/commits?per_page=100" in it })
                compose.onNodeWithText("搜索用户名或姓名").performTextInput("rec")
                release.countDown()
                compose.waitUntil(8_000) { compose.onNodeWithText("贡献排名").isDisplayed() }
                compose.onNodeWithText("recent").assertIsDisplayed()
                compose.onNodeWithText("搜索用户名或姓名").performTextClearance()
                compose.onNodeWithText("贡献排名").performClick()
                compose.waitUntil(5_000) { compose.onNodeWithText("上榜作者").isDisplayed() }
                compose.onNodeWithText("最近活跃").performClick()
                compose.waitUntil(5_000) { compose.onNodeWithText("recent").isDisplayed() }
                compose.runOnIdle { nav.pop() }
                compose.waitForIdle()
                val requests = server.requests.size
                compose.runOnIdle { BrowseCache.dropMemory(); nav.push(route) }
                compose.waitUntil(8_000) { compose.onNodeWithText("贡献排名").isDisplayed() }
                compose.onNodeWithText("recent").assertIsDisplayed()
                assertEquals(requests, server.requests.size)
            } finally { release.countDown() }
        }
    }

    @Test fun unavailableStatisticsDoNotReplaceAUsableContributorList() {
        LoopbackApi { _, path, _ ->
            when {
                path.contains("/contributors?") -> 200 to """[{"id":1,"login":"alice","contributions":74}]"""
                path.endsWith("/stats/contributors") -> 504 to "{}"
                else -> 404 to "{}"
            }
        }.use { server ->
            mount(server)
            compose.waitUntil(8_000) { compose.onNodeWithText("刷新统计").isDisplayed() }
            compose.onNodeWithText("alice").assertIsDisplayed()
            compose.onNodeWithText("74").assertIsDisplayed()
            assertEquals(1, server.requests.count { "/contributors?" in it })
            assertFalse(server.requests.any { "/commits?" in it })
        }
    }

    @Test fun ordinaryForbiddenResponseDoesNotStartOtherRequests() {
        LoopbackApi { _, _, _ -> 403 to """{"message":"Forbidden"}""" }.use { server ->
            mount(server)
            compose.waitUntil(8000) { compose.onNodeWithText("重试").isDisplayed() }
            assertEquals(1, server.requests.size)
        }
    }

    @Test fun aCompleteCountResponseShowsTheAuthorWithoutRequestingThePreview() {
        LoopbackApi { _, _, _ -> 500 to "{}" }.use { server ->
            val first = ContributionSnapshot(
                listOf(ContributionRecord(User(login = "solo", id = 18), 27)),
                ContributionSource.ContributorList, totalAuthors = 1,
            )
            compose.runOnUiThread {
                Net.apiProxy = server.base
                I18n.select(AppLanguage.Chinese)
                nav.push(Screen.Repo("sample", "solo"))
            }
            compose.setContent {
                CompositionLocalProvider(LocalNav provides nav, LocalEntry provides nav.top) {
                    MobileGhTheme {
                        ContributorPreview("sample", "solo", rememberContributorPreview("sample", "solo"), first)
                    }
                }
            }
            compose.onNodeWithText("solo").assertIsDisplayed()
            compose.onNodeWithText("累计提交 27 次").assertIsDisplayed()
            compose.onNodeWithText("正在加载贡献者…").assertDoesNotExist()
            compose.runOnIdle { assertTrue(server.requests.isEmpty()) }
        }
    }
}
