package com.mobilegh.ui

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.mobilegh.data.Api
import com.mobilegh.data.ImageFetch
import com.mobilegh.data.Net
import com.mobilegh.data.ProcessRefreshClaims
import com.mobilegh.data.Repo
import com.mobilegh.data.Session
import com.mobilegh.data.StarListCache
import com.mobilegh.data.User
import com.mobilegh.i18n.AppLanguage
import com.mobilegh.i18n.I18n
import com.mobilegh.nav.LocalEntry
import com.mobilegh.nav.LocalNav
import com.mobilegh.nav.Navigator
import com.mobilegh.nav.Screen
import com.mobilegh.nav.Tab
import com.mobilegh.ui.screens.ExplorePreview
import com.mobilegh.ui.screens.ExploreScreen
import com.mobilegh.ui.screens.RepoScreen
import com.mobilegh.ui.screens.StarTab
import com.mobilegh.ui.screens.WarmBrowseTabs
import com.mobilegh.ui.screens.explorePreviewSlot
import com.mobilegh.ui.theme.MobileGhTheme
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class StarredRepoCacheDeviceTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private var nav = Navigator()
    private val fixtureLogin = "mobilegh-star-cache-fixture"
    private var previousProxy = ""
    private var previousAccount: String? = null
    private var previousLanguage = AppLanguage.Chinese

    @Before fun saveSettings() = compose.runOnUiThread {
        previousProxy = Net.apiProxy
        previousAccount = Session.login
        previousLanguage = I18n.choice
        I18n.select(AppLanguage.Chinese)
        File(Api.cacheDir, "repo-feeds").deleteRecursively()
        StarListCache.clearForTest()
        ProcessRefreshClaims.clearForTest()
    }

    @After fun restoreSettings() = compose.runOnUiThread {
        nav.dispose()
        Net.apiProxy = previousProxy
        File(Api.cacheDir, "repo-feeds").deleteRecursively()
        StarListCache.clearForTest()
        ProcessRefreshClaims.clearForTest()
        if (Session.login == fixtureLogin) {
            Session.signOut()
            previousAccount?.let(Session::switchTo)
        }
        I18n.select(previousLanguage)
    }

    private fun starFeedGraphqlResponse(repoName: String, id: Long, next: Boolean = false): String = """
        {
          "data": {
            "viewer": { "login": "$fixtureLogin" },
            "repositoryOwner": {
              "__typename": "User",
              "login": "$fixtureLogin",
              "starredRepositories": {
                "isOverLimit": false,
                "pageInfo": { "hasNextPage": $next, "endCursor": ${if (next) "\"second-page\"" else "null"} },
                "edges": [
                  {
                    "starredAt": "2026-11-26T00:00:00Z",
                    "node": {
                      "databaseId": $id,
                      "name": "$repoName",
                      "nameWithOwner": "octo/$repoName",
                      "description": "Cached star repository fixture",
                      "isPrivate": false,
                      "stargazerCount": 42,
                      "forkCount": 3,
                      "updatedAt": "2026-11-26T00:00:00Z",
                      "primaryLanguage": { "name": "Kotlin", "color": "#A97BFF" },
                      "owner": { "login": "octo", "avatarUrl": "", "__typename": "User" }
                    }
                  }
                ]
              }
            }
          }
        }
    """.trimIndent()

    @Test fun firstWindowDoesNotScanAllStarsAndResumesFromTheCursorOnScroll() {
        val calls = AtomicInteger()
        val data = (1..20).joinToString(",") { id ->
            """{"starredAt":"2026-09-01","node":{"databaseId":$id,"name":"repo-$id","nameWithOwner":"octo/repo-$id","isPrivate":false,"owner":{"login":"octo"}}}"""
        }
        LoopbackApi { _, _, body ->
            when {
                "MobileGHStarFeed" !in body -> 404 to "{}"
                "second-page" in body -> {
                    calls.incrementAndGet()
                    200 to starFeedGraphqlResponse("last-repo", 21L)
                }
                else -> {
                    calls.incrementAndGet()
                    200 to """{"data":{"viewer":{"login":"$fixtureLogin"},"repositoryOwner":{"__typename":"User",
                        "login":"$fixtureLogin","starredRepositories":{"pageInfo":{"hasNextPage":true,"endCursor":"second-page"},"edges":[$data]}}}}"""
                }
            }
        }.use { server ->
            compose.runOnUiThread {
                Net.apiProxy = server.base
                Session.signIn("loopback-star", User(login = fixtureLogin))
            }
            compose.setContent {
                MobileGhTheme { CompositionLocalProvider(LocalNav provides nav, LocalEntry provides nav.root) { StarTab() } }
            }
            compose.waitUntil(12_000) { compose.onAllNodesWithText("octo / repo-1").fetchSemanticsNodes().isNotEmpty() }
            compose.waitForIdle()
            assertEquals(1, calls.get())
            val list = compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.ScrollToIndex))
            val bounds = list.getUnclippedBoundsInRoot()
            val row = compose.onNodeWithText("octo / repo-1").getUnclippedBoundsInRoot()
            assertEquals(16f, (row.left - bounds.left).value, 0.5f)
            assertEquals(16f, (bounds.right - row.right).value, 0.5f)
            list.performScrollToIndex(19)
            compose.waitUntil(10_000) { calls.get() == 2 }
            compose.waitUntil(10_000) { compose.onAllNodesWithText("octo / last-repo").fetchSemanticsNodes().isNotEmpty() }
            val pages = server.requestBodies.filter { "MobileGHStarFeed" in it }
            assertEquals(2, pages.size)
            assertTrue(pages[0].contains("\"first\":20"))
            assertTrue(pages[1].contains("\"first\":100"))
            assertTrue(pages[1].contains("\"after\":\"second-page\""))
        }
    }

    @Test fun selectingExploreStartsOneRequestBeforeThePageIsMounted() {
        val mounted = mutableStateOf(false)
        val gate = CountDownLatch(1)
        val searches = AtomicInteger()
        LoopbackApi { _, path, _ ->
            if (path.startsWith("/search/repositories?")) {
                searches.incrementAndGet()
                check(gate.await(20, TimeUnit.SECONDS))
                200 to """{"total_count":1,"items":[{"id":94,"name":"early-card","owner":{"login":"octo"}}]}"""
            } else 404 to "{}"
        }.use { server ->
            compose.runOnUiThread {
                Net.apiProxy = server.base
                Session.signIn("loopback-star", User(login = fixtureLogin))
                nav.dispose()
                nav = Navigator()
            }
            compose.setContent {
                MobileGhTheme {
                    CompositionLocalProvider(LocalNav provides nav, LocalEntry provides nav.tabEntries.getValue(nav.tab)) {
                        if (mounted.value && nav.tab == Tab.Explore) ExploreScreen() else RootNavigationBar(nav)
                    }
                }
            }
            try {
                compose.onNodeWithText(Tab.Explore.title).performClick()
                compose.waitUntil(8_000) { searches.get() > 0 }
                compose.runOnIdle { mounted.value = true }
                compose.waitForIdle()
            } finally {
                gate.countDown()
            }
            compose.waitUntil(10_000) { compose.onAllNodesWithText("early-card").fetchSemanticsNodes().isNotEmpty() }
            assertEquals(1, searches.get())
        }
    }

    @Test fun warmTabsShareTheirFirstRequestsWithTheVisiblePages() {
        val cm = compose.activity.getSystemService(android.net.ConnectivityManager::class.java)
        org.junit.Assume.assumeTrue(cm.activeNetwork != null && !cm.isActiveNetworkMetered)
        val stars = AtomicInteger()
        val searches = AtomicInteger()
        val gate = CountDownLatch(1)
        LoopbackApi { _, path, body ->
            when {
                "MobileGHStarFeed" in body -> {
                    stars.incrementAndGet()
                    gate.await(20, TimeUnit.SECONDS)
                    200 to starFeedGraphqlResponse("prepared", 109L)
                }
                path.startsWith("/search/repositories?") -> {
                    searches.incrementAndGet()
                    200 to """{"total_count":1,"items":[{"id":12,"name":"project","description":"Prepared card","owner":{"login":"octo"}}]}"""
                }
                else -> 404 to "{}"
            }
        }.use { server ->
            compose.runOnUiThread {
                Net.apiProxy = server.base
                Session.signIn("loopback-star", User(login = fixtureLogin))
                nav.dispose()
                nav = Navigator()
            }
            compose.setContent {
                MobileGhTheme {
                    CompositionLocalProvider(LocalNav provides nav, LocalEntry provides nav.tabEntries.getValue(nav.tab)) {
                        when (nav.tab) {
                            Tab.Star -> StarTab()
                            Tab.Explore -> ExploreScreen()
                            else -> WarmBrowseTabs(nav)
                        }
                    }
                }
            }
            try {
                compose.waitUntil(12_000) { stars.get() > 0 && searches.get() > 0 }
                compose.runOnIdle { nav.tab = Tab.Star }
                compose.waitForIdle()
            } finally {
                gate.countDown()
            }
            compose.waitUntil(10_000) { compose.onAllNodesWithText("octo / prepared").fetchSemanticsNodes().isNotEmpty() }
            compose.runOnIdle { nav.tab = Tab.Explore }
            compose.waitUntil(10_000) { compose.onAllNodesWithText("Prepared card").fetchSemanticsNodes().isNotEmpty() }
            assertEquals(1, stars.get())
            assertEquals(1, searches.get())
        }
    }

    @Test fun homePreparesTheFirstTwoCoversAndExploreSharesTheirDownloads() {
        val cm = compose.activity.getSystemService(android.net.ConnectivityManager::class.java)
        org.junit.Assume.assumeTrue(cm.activeNetwork != null && !cm.isActiveNetworkMetered)
        val waterfall = Session.exploreWaterfall
        val gate = CountDownLatch(1)
        val art = """<svg xmlns="http://www.w3.org/2000/svg" width="400" height="320">
            <rect width="400" height="320" fill="navy"/><circle cx="200" cy="160" r="80" fill="gold"/></svg>"""
        val repos = (1L..3L).map { Repo(id = it, owner = User(login = "octo"), name = "sample-$it") }
        val rows = repos.joinToString { """{"id":${it.id},"name":"${it.name}","owner":{"login":"octo"}}""" }
        LoopbackApi.media { path ->
            when {
                path.startsWith("/covers/") -> {
                    check(gate.await(20, TimeUnit.SECONDS))
                    LoopbackApi.Response(200, "image/svg+xml", art.toByteArray())
                }
                path.startsWith("/search/repositories?") -> LoopbackApi.Response(
                    200, "application/json", """{"total_count":3,"items":[$rows]}""".toByteArray(),
                )
                path == "/graphql" -> LoopbackApi.Response(200, "application/json", starFeedGraphqlResponse("prepared", 109L).toByteArray())
                else -> LoopbackApi.Response(404, "application/json")
            }
        }.use { server ->
            fun downloads() = server.requests.filter { it.startsWith("GET /covers/") }
            try {
                compose.runOnUiThread {
                    Net.apiProxy = server.base
                    Session.signIn("loopback-star", User(login = fixtureLogin))
                    Session.chooseExploreWaterfall(true)
                    nav.dispose()
                    nav = Navigator()
                    for (repo in repos) {
                        explorePreviewSlot(repo)!!.save(ExplorePreview(cover = "${server.base}/covers/${repo.id}.svg"))
                    }
                }
                compose.setContent {
                    MobileGhTheme {
                        CompositionLocalProvider(LocalNav provides nav, LocalEntry provides nav.tabEntries.getValue(nav.tab)) {
                            if (nav.tab == Tab.Explore) ExploreScreen() else WarmBrowseTabs(nav)
                        }
                    }
                }
                compose.waitUntil(12_000) { downloads().size >= 2 }
                assertEquals(2, downloads().distinct().size)
                compose.runOnIdle { nav.tab = Tab.Explore }
                compose.waitUntil(10_000) { downloads().distinct().size == 3 }
                gate.countDown()
                compose.waitUntil(10_000) {
                    compose.onAllNodesWithContentDescription("查看大图", useUnmergedTree = true).fetchSemanticsNodes().size == 3
                }
                assertEquals(3, downloads().size)
            } finally {
                gate.countDown()
                compose.runOnUiThread { Session.chooseExploreWaterfall(waterfall) }
            }
        }
    }

    private fun captureExplore(name: String) {
        if (InstrumentationRegistry.getArguments().getString("screenshots") != "true") return
        compose.mainClock.advanceTimeBy(400)
        compose.waitForIdle()
        val image = compose.onRoot().captureToImage().asAndroidBitmap()
        File(compose.activity.cacheDir, "explore-$name.png").outputStream().use {
            image.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
        image.recycle()
    }

    @Test fun leavingSlowExploreForStarReleasesCoverDownloads() = leaveSlowExplore(openRepo = false)

    @Test fun leavingSlowExploreForRepositoryReleasesCoverDownloads() = leaveSlowExplore(openRepo = true)

    private fun leaveSlowExplore(openRepo: Boolean) {
        val gate = CountDownLatch(1)
        val waterfall = Session.exploreWaterfall
        val repos = (1L..20L).map { Repo(id = it, owner = User(login = "octo"), name = "sample-$it") }
        val rows = repos.joinToString { """{"id":${it.id},"name":"${it.name}","owner":{"login":"octo"}}""" }
        val downloads = AtomicInteger()
        val searches = AtomicInteger()
        val svg = """<svg xmlns="http://www.w3.org/2000/svg" width="400" height="320">
            <rect width="400" height="320" fill="navy"/><circle cx="200" cy="160" r="80" fill="gold"/></svg>"""
        MockWebServer().use { server ->
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val path = request.target
                    val response = MockResponse.Builder()
                    val body = when {
                        path.startsWith("/covers/") -> {
                            downloads.incrementAndGet()
                            gate.await(20, TimeUnit.SECONDS)
                            response.setHeader("Content-Type", "image/svg+xml")
                            svg
                        }
                        path.startsWith("/search/repositories?") -> {
                            searches.incrementAndGet()
                            """{"total_count":20,"items":[$rows]}"""
                        }
                        path == "/graphql" -> starFeedGraphqlResponse("fresh-stars", 109L)
                        path.endsWith("/readme") -> "<p>Repository documentation</p>"
                        path.endsWith("/languages") -> "{}"
                        path.contains("/pulls") -> "[]"
                        path.startsWith("/repos/octo/sample-") -> {
                            val name = path.substringAfterLast('/')
                            val id = name.substringAfterLast('-').toLongOrNull() ?: return response.code(404).build()
                            """{"id":$id,"name":"$name","full_name":"octo/$name","owner":{"login":"octo"},"description":"Ready to read"}"""
                        }
                        else -> return response.code(404).build()
                    }
                    return response.body(body).build()
                }
            }
            server.start(java.net.InetAddress.getByName("127.0.0.1"), 0)
            val base = "http://127.0.0.1:${server.port}"
            val covers = repos.map { "$base/covers/${it.id}.svg" }
            try {
                compose.runOnUiThread {
                    Net.apiProxy = base
                    Session.signIn("loopback-star", User(login = fixtureLogin))
                    Session.chooseExploreWaterfall(true)
                    nav.dispose()
                    nav = Navigator().apply { tab = Tab.Explore }
                    repos.zip(covers).forEach { (repo, url) ->
                        explorePreviewSlot(repo)!!.save(ExplorePreview(cover = url))
                    }
                }
                val versions = covers.map { ImageFetch.version(it) }
                fun active() = versions.count { synchronized(it.entry) { it.flight != null } }
                compose.setContent {
                    MobileGhTheme {
                        val entry = if (nav.top === nav.root) nav.tabEntries.getValue(nav.tab) else nav.top
                        CompositionLocalProvider(LocalNav provides nav, LocalEntry provides entry) {
                            when (val screen = entry.screen) {
                                is Screen.Repo -> RepoScreen(screen.owner, screen.name)
                                else -> if (nav.tab == Tab.Explore) ExploreScreen() else StarTab()
                            }
                        }
                    }
                }
                compose.waitUntil(12_000) { downloads.get() >= 2 }
                compose.waitForIdle()
                // 下一排也有机会进入预取，所有封面都保持挂起。
                compose.mainClock.advanceTimeBy(500)
                compose.waitForIdle()
                val before = active()
                if (!openRepo) captureExplore("pending")
                val first = compose.onAllNodesWithText("sample-", substring = true, useUnmergedTree = true)[0]
                if (openRepo) first.performClick() else compose.runOnIdle { nav.tab = Tab.Star }
                val title = if (openRepo) "Ready to read" else "octo / fresh-stars"
                compose.waitUntil(10_000) { compose.onAllNodesWithText(title).fetchSemanticsNodes().isNotEmpty() }
                compose.waitUntil(2_000) { active() == 0 }
                captureExplore(if (openRepo) "repo" else "star")
                assertTrue("Visible and speculative covers must leave capacity for other pages", before in 2..4)
                gate.countDown()
                compose.runOnIdle { if (openRepo) nav.pop() else nav.tab = Tab.Explore }
                compose.waitUntil(10_000) {
                    compose.onAllNodesWithContentDescription("查看大图", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
                }
                assertEquals(1, searches.get())
                if (!openRepo) captureExplore("returned")
            } finally {
                gate.countDown()
                compose.runOnUiThread { Session.chooseExploreWaterfall(waterfall) }
            }
        }
    }

    @Test fun localSearchReusesLoadedStarPagesAfterServerRejectsSearch() {
        val browseCalls = AtomicInteger()
        val searchCalls = AtomicInteger()
        LoopbackApi { _, path, body ->
            when {
                path != "/graphql" -> 200 to "{}"
                "MobileGHStarredRepositories" in body -> {
                    searchCalls.incrementAndGet()
                    200 to """{"errors":[{"message":"Field 'starredRepositories' doesn't accept argument 'query'"}]}"""
                }
                else -> {
                    browseCalls.incrementAndGet()
                    if ("second-page" in body) 200 to starFeedGraphqlResponse("second-star", 202L)
                    else 200 to starFeedGraphqlResponse("first-star", 101L, next = true)
                }
            }
        }.use { server ->
            compose.runOnUiThread {
                Net.apiProxy = server.base
                Session.signIn("token-star-cache", User(login = fixtureLogin))
            }
            compose.setContent {
                MobileGhTheme {
                    CompositionLocalProvider(LocalNav provides nav, LocalEntry provides nav.top) { StarTab() }
                }
            }

            fun awaitRow(name: String) {
                compose.waitUntil(8_000) { compose.onAllNodesWithText(name).fetchSemanticsNodes().isNotEmpty() }
                compose.onNodeWithText(name).assertIsDisplayed()
            }
            val search = compose.onNodeWithContentDescription("搜索已 Star 的仓库")
            fun filter(keyword: String) {
                search.performTextReplacement(keyword)
                search.performImeAction()
            }

            awaitRow("octo / second-star")
            assertEquals(2, browseCalls.get())

            filter("second-star")
            compose.waitUntil(8_000) {
                compose.onAllNodesWithText("只搜索已加载的 2 个仓库").fetchSemanticsNodes().isNotEmpty()
            }
            awaitRow("octo / second-star")
            compose.onNodeWithText("octo / first-star").assertDoesNotExist()
            filter("first-star")
            awaitRow("octo / first-star")
            compose.onNodeWithText("octo / second-star").assertDoesNotExist()
            // Wait for the second keyword's fallback feed to settle, not just its first row.
            compose.waitUntil(8_000) {
                compose.onAllNodesWithText("只搜索已加载的 2 个仓库").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithContentDescription("清空搜索").performClick()
            awaitRow("octo / second-star")

            assertEquals(1, searchCalls.get())
            assertEquals("Changing local filters should not refetch either Star page", 2, browseCalls.get())
        }
    }

    @Test fun returningToStarAfterAnOffscreenRefreshFinishesReloadsAfterAStarChange() {
        val refreshStarted = CountDownLatch(1)
        val releaseRefresh = CountDownLatch(1)
        val calls = AtomicInteger()
        LoopbackApi { _, path, _ ->
            if (path != "/graphql") 200 to "{}"
            else when (calls.incrementAndGet()) {
                1 -> 200 to starFeedGraphqlResponse("first-star", 101L)
                2 -> {
                    refreshStarted.countDown()
                    releaseRefresh.await(12, TimeUnit.SECONDS)
                    200 to starFeedGraphqlResponse("old-star", 202L)
                }
                else -> 200 to starFeedGraphqlResponse("updated-star", 303L)
            }
        }.use { server ->
            var visible by androidx.compose.runtime.mutableStateOf(true)
            compose.runOnUiThread {
                Net.apiProxy = server.base
                Session.signIn("token-star-cache", User(login = fixtureLogin))
            }
            compose.setContent {
                MobileGhTheme {
                    if (visible) {
                        CompositionLocalProvider(LocalNav provides nav, LocalEntry provides nav.top) { StarTab() }
                    }
                }
            }
            try {
                compose.waitUntil(8_000) {
                    compose.onAllNodesWithText("octo / first-star").fetchSemanticsNodes().isNotEmpty()
                }
                val pager = compose.runOnIdle {
                    nav.top.bag.values.filterIsInstance<com.mobilegh.nav.Pager<*>>().single().also { it.refresh() }
                }
                assertTrue("Expected refresh to start", refreshStarted.await(8, TimeUnit.SECONDS))
                compose.runOnIdle { visible = false }
                compose.waitForIdle()
                releaseRefresh.countDown()
                compose.waitUntil(5_000) { !pager.loading }
                compose.runOnIdle {
                    assertEquals(2, pager.successVersion)
                    StarListCache.onStarChanged()
                    visible = true
                }
                compose.waitUntil(5_000) {
                    compose.onAllNodesWithText("octo / updated-star").fetchSemanticsNodes().isNotEmpty()
                }
                assertEquals(3, calls.get())
            } finally {
                releaseRefresh.countDown()
            }
        }
    }

    @Test fun coldStartShowsDiskCachedStarListImmediatelyWithSilentRefreshStatus() {
        val calls = AtomicInteger(0)
        val releaseSecondLaunch = CountDownLatch(1)
        val secondLaunchStarted = CountDownLatch(1)

        LoopbackApi { _, path, _ ->
            if (path == "/graphql") {
                val n = calls.incrementAndGet()
                if (n == 1) {
                    200 to starFeedGraphqlResponse("first-star", 101L)
                } else {
                    secondLaunchStarted.countDown()
                    releaseSecondLaunch.await(15, TimeUnit.SECONDS)
                    200 to starFeedGraphqlResponse("updated-star", 202L)
                }
            } else {
                200 to "{}"
            }
        }.use { server ->
            var generation by mutableIntStateOf(0)
            compose.runOnUiThread {
                Net.apiProxy = server.base
                Session.signIn("token-star-cache", User(login = fixtureLogin))
            }
            compose.setContent {
                MobileGhTheme {
                    androidx.compose.runtime.key(generation) {
                        CompositionLocalProvider(LocalNav provides nav, LocalEntry provides nav.top) {
                            StarTab()
                        }
                    }
                }
            }

            // 1. 首次冷加载：从网络取回并写入磁盘缓存
            compose.waitUntil(8_000) {
                compose.onAllNodesWithText("first-star", substring = true).fetchSemanticsNodes().isNotEmpty()
            }
            val initialRow = compose.onNodeWithText("first-star", substring = true).assertIsDisplayed()
                .fetchSemanticsNode().boundsInRoot

            // 等待磁盘写入落盘
            val feedDir = File(Api.cacheDir, "repo-feeds")
            compose.waitUntil(5_000) {
                feedDir.listFiles()?.any { it.isFile && it.name.startsWith("repo-feed-") } == true
            }

            // 2. 模拟冷重启：清空内存快照和进程刷新标记、重建 Navigator，并阻塞第 2 次网络请求
            compose.runOnUiThread {
                nav.dispose()
                nav = Navigator()
                StarListCache.clearForTest()
                ProcessRefreshClaims.clearForTest()
                generation++
            }

            // 无需等待网络返回，磁盘缓存的 first-star 必须立即可见，且同时显示静默刷新状态
            compose.waitUntil(5_000) {
                compose.onAllNodesWithText("first-star", substring = true).fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("first-star", substring = true).assertIsDisplayed()
            assertTrue("Expected silent refresh to hit /graphql (calls=${calls.get()})", secondLaunchStarted.await(8, TimeUnit.SECONDS))
            compose.waitUntil(5_000) {
                compose.onAllNodesWithTag("paged-list-silent-refresh").fetchSemanticsNodes().isNotEmpty()
            }

            val refreshingRow = compose.onNodeWithText("first-star", substring = true)
                .fetchSemanticsNode().boundsInRoot
            releaseSecondLaunch.countDown()
            assertEquals("Background refresh must not move the visible row", initialRow, refreshingRow)

            // 3. 列表更新为最新数据，静默刷新状态条消失
            compose.waitUntil(8_000) {
                compose.onAllNodesWithText("updated-star", substring = true).fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("updated-star", substring = true).assertIsDisplayed()
            compose.waitUntil(5_000) {
                compose.onAllNodesWithTag("paged-list-silent-refresh").fetchSemanticsNodes().isEmpty()
            }
        }
    }
}
