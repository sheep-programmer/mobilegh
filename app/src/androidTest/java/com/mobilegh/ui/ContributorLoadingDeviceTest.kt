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
import com.mobilegh.data.ContributionWeek
import com.mobilegh.data.rankingSlot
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

    @Test fun freshWebGraphIsVisibleBeforeTheAuthorListAndNeedsNoStatsRequest() {
        val release = CountDownLatch(1)
        val received = CountDownLatch(1)
        LoopbackApi { _, path, _ ->
            if (path.contains("/contributors?")) {
                received.countDown()
                check(release.await(15, TimeUnit.SECONDS))
                200 to """[{"id":17,"login":"demo","contributions":48}]"""
            } else 404 to "{}"
        }.use { server ->
            compose.runOnUiThread {
                Net.apiProxy = server.base
                requireNotNull(rankingSlot(route.owner, route.name)).save(ContributionSnapshot(
                    records = listOf(ContributionRecord(User(login = "demo", id = 17), 41,
                        listOf(ContributionWeek(1736035200, 41, 12, 5)))),
                    fromWebGraph = true,
                ))
            }
            try {
                mount(server)
                assertTrue(received.await(5, TimeUnit.SECONDS))
                compose.waitUntil(4000) { compose.onNodeWithText("累计提交（不含合并）").isDisplayed() }
                compose.onNodeWithText("贡献者列表").assertDoesNotExist()
                release.countDown()
                compose.waitUntil(5000) { compose.onNodeWithText("贡献排名").isDisplayed() }
                compose.onNodeWithText("贡献排名").assertIsSelected()
                assertEquals(1, server.requests.size)
            } finally { release.countDown() }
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

    @Test fun anonymousListEntryKeepsTheWholeWeeklyRankingAndTheTwoCommitCountsSeparate() {
        val first = java.time.LocalDate.now(java.time.ZoneOffset.UTC).with(
            java.time.temporal.TemporalAdjusters.previousOrSame(java.time.DayOfWeek.SUNDAY)
        ).minusWeeks(6)
        val weeks = listOf(47, 300, 97, 185, 212, 210, 78).mapIndexed { index, commits ->
            val start = first.plusWeeks(index.toLong()).atStartOfDay(java.time.ZoneOffset.UTC).toEpochSecond()
            """{"w":$start,"c":$commits,"a":1,"d":1}"""
        }.joinToString(",")
        val stats = """[{"author":{"id":1,"login":"dev"},"total":1129,"weeks":[$weeks]}]"""
        val number = java.text.NumberFormat.getIntegerInstance()
        val weekly = number.format(1129)
        val cumulative = number.format(1180)
        val fail = java.util.concurrent.atomic.AtomicBoolean()
        LoopbackApi { _, path, _ ->
            when {
                path.contains("/contributors?") -> 200 to """[{"id":1,"login":"dev","contributions":1180},{"type":"Anonymous","name":"Unlinked","contributions":7}]"""
                path.endsWith("/stats/contributors") -> if (fail.get()) 503 to "{}" else 200 to stats
                else -> 404 to "{}"
            }
        }.use { server ->
            mount(server)
            compose.waitUntil(12_000) { compose.onNodeWithText("共 7 周，提交 $weekly 次", substring = true).isDisplayed() }
            compose.onNodeWithText("贡献排名").assertIsSelected()
            compose.onNodeWithText(cumulative).assertDoesNotExist()
            compose.onNodeWithContentDescription("查看 dev 的每周趋势").performScrollTo().performClick()
            compose.waitUntil(5_000) { compose.onAllNodesWithText("共 7 周，提交 $weekly 次", substring = true).fetchSemanticsNodes().size == 2 }
            compose.onNodeWithText("贡献者列表").performClick()
            compose.waitUntil(5_000) { compose.onNodeWithText(cumulative).isDisplayed() }
            compose.onNodeWithText("Unlinked").assertIsDisplayed()
            compose.onNodeWithContentDescription("查看 dev 的每周趋势").performClick()
            compose.onNodeWithText("共 7 周，提交 $weekly 次", substring = true).performScrollTo().assertIsDisplayed()
            assertFalse(server.requests.any { "/commits?" in it })
            compose.onNodeWithText("贡献排名").performClick()
            fail.set(true)
            compose.onNodeWithContentDescription("刷新贡献统计").performClick()
            compose.waitUntil(8_000) { compose.onNodeWithText("暂时显示上次的周榜").isDisplayed() }
            compose.onNodeWithText("贡献排名").assertIsSelected()
            compose.onAllNodesWithText("共 7 周，提交 $weekly 次", substring = true).onFirst().assertIsDisplayed()
        }
    }

    @Test fun searchCanFindUnlinkedContributorWithoutLosingTheQueryOrRefetching() {
        LoopbackApi { _, path, _ ->
            when {
                path.contains("/contributors?") -> 200 to """[{"type":"Anonymous","name":"Writer","contributions":7}]"""
                path.endsWith("/stats/contributors") -> 200 to """[{"author":{"id":1,"login":"dev"},"total":5,"weeks":[{"w":1736035200,"c":5}]}]"""
                else -> 404 to "{}"
            }
        }.use { server ->
            mount(server)
            compose.waitUntil(8_000) { compose.onNode(hasText("贡献排名") and isSelected()).isDisplayed() }
            compose.onNodeWithText("搜索用户名或姓名").performTextInput("writ")
            compose.onNodeWithText("在贡献者列表中查找").performScrollTo().performClick()
            compose.waitUntil(5_000) { compose.onNodeWithText("Writer").isDisplayed() }
            compose.onNodeWithText("writ").assertIsDisplayed()
            compose.onNodeWithText("贡献者列表").assertIsSelected()
            assertEquals(1, server.requests.count { "/contributors?" in it })
            assertEquals(1, server.requests.count { "/stats/contributors" in it })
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
