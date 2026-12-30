package com.mobilegh.ui

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.mobilegh.data.BrowseCache
import com.mobilegh.data.AnimatedImageFormats
import com.mobilegh.data.GifFrameData
import com.mobilegh.data.ImageFetch
import com.mobilegh.data.Net
import com.mobilegh.data.Repo
import com.mobilegh.data.User
import com.mobilegh.data.repoGroup
import com.mobilegh.data.SavedItems
import com.mobilegh.data.Session
import com.mobilegh.i18n.AppLanguage
import com.mobilegh.i18n.I18n
import com.mobilegh.nav.LocalEntry
import com.mobilegh.nav.LocalNav
import com.mobilegh.nav.Navigator
import com.mobilegh.nav.Pager
import com.mobilegh.nav.Screen
import com.mobilegh.nav.Tab
import com.mobilegh.ui.components.LocalListScrolling
import com.mobilegh.ui.screens.ExploreScreen
import com.mobilegh.ui.screens.ExploreWaterfall
import com.mobilegh.ui.screens.ExploreReads
import com.mobilegh.ui.screens.ExploreRecommendations
import com.mobilegh.ui.screens.ExplorePreview
import com.mobilegh.ui.screens.explorePreviewSlot
import com.mobilegh.ui.screens.loadExplorePreview
import com.mobilegh.ui.screens.readmeSlot
import com.mobilegh.ui.screens.rememberRepoPreview
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.launch
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import com.mobilegh.ui.theme.MobileGhTheme
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

@RunWith(AndroidJUnit4::class)
class ExploreWaterfallDeviceTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val nav = Navigator()
    private val oldProxy = Net.apiProxy
    private val oldLanguage = I18n.choice
    private val prefs by lazy { compose.activity.getSharedPreferences("session", Context.MODE_PRIVATE) }
    private var oldWaterfall: Boolean? = null
    private val oldTranslation = Session.translateDocuments
    private val grid get() = compose.onNodeWithTag("explore-waterfall")
    private val toGrid get() = compose.onNodeWithContentDescription("切换到瀑布流视图")
    private val toList get() = compose.onNodeWithContentDescription("切换到列表")

    @Before fun setUp() = compose.runOnUiThread {
        nav.tab = Tab.Explore
        I18n.select(AppLanguage.Chinese)
        oldWaterfall = Session.exploreWaterfall.takeIf { prefs.contains("explore_waterfall") }
        prefs.edit().remove("explore_waterfall").apply()
        Session.init(compose.activity.applicationContext)
        Session.disableDocumentTranslation()
    }

    @After fun restore() = compose.runOnUiThread {
        nav.dispose()
        Net.apiProxy = oldProxy
        Session.chooseExploreWaterfall(oldWaterfall ?: true)
        if (oldWaterfall == null) prefs.edit().remove("explore_waterfall").apply()
        Session.chooseDocumentTranslation(oldTranslation)
        I18n.select(oldLanguage)
    }

    private fun mount(base: String) {
        compose.runOnUiThread { Net.apiProxy = base }
        compose.setContent {
            CompositionLocalProvider(LocalNav provides nav, LocalEntry provides nav.tabEntries.getValue(Tab.Explore)) {
                MobileGhTheme {
                    Column {
                        Box(Modifier.weight(1f)) { ExploreScreen() }
                        RootNavigationBar(nav)
                    }
                }
            }
        }
    }

    private fun results(ids: IntRange, total: Int = ids.count()): String {
        val rows = ids.joinToString(",") { id ->
            """{"id":$id,"name":"paper-$id","full_name":"fixture/paper-$id","owner":{"login":"fixture"},
                "description":"项目说明 $id","language":"Kotlin","topics":["android"],"stargazers_count":1234}"""
        }
        return """{"total_count":$total,"items":[$rows]}"""
    }

    private fun awaitText(text: String) {
        compose.waitUntil(15_000) { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test fun layoutSwitchSharesResultsAndKeepsSaveAndNavigationIndependent() {
        LoopbackApi { _, path, _ ->
            if (path.startsWith("/search/repositories?")) 200 to results(912..912) else 404 to "{}"
        }.use { server ->
            mount(server.base)
            awaitText("项目说明 912")
            grid.assertIsDisplayed()
            toList.performClick()
            compose.runOnIdle {
                Session.init(compose.activity.applicationContext)
                assertFalse(Session.exploreWaterfall)
            }
            compose.onNodeWithText("热门仓库").assertIsDisplayed()
            compose.onNodeWithText("精选列表").assertIsDisplayed()
            toGrid.performClick()
            grid.assertIsDisplayed()
            compose.onNodeWithText("paper-912").assertIsDisplayed()
            val id = "repo:fixture/paper-912"
            val prior = SavedItems.all().find { it.id == id }
            try {
                compose.onNodeWithContentDescription(if (prior == null) "保存到稍后阅读" else "移出稍后阅读").performClick()
                compose.runOnIdle {
                    assertEquals(prior == null, SavedItems.isSaved(id))
                    assertTrue(nav.stack.isEmpty())
                }
                compose.onNodeWithContentDescription(if (prior == null) "移出稍后阅读" else "保存到稍后阅读").performClick()
                compose.onNodeWithText("#android").performClick()
                compose.runOnIdle {
                    assertEquals(Screen.Search(query = "topic:android"), nav.top.screen)
                    nav.pop()
                }
                compose.onNodeWithText("fixture").performClick()
                compose.runOnIdle {
                    assertEquals(Screen.Profile("fixture"), nav.top.screen)
                    nav.pop()
                }
                compose.onNodeWithText("paper-912").performClick()
                compose.runOnIdle {
                    assertEquals(Screen.Repo("fixture", "paper-912"), nav.top.screen)
                    nav.pop()
                }
                compose.onNodeWithText("关注动态").performClick()
                toList.assertDoesNotExist()
                compose.onNodeWithText("发现项目").performClick()
                grid.assertIsDisplayed()
                toList.performClick()
                compose.onNodeWithText("热门仓库").assertIsDisplayed()
                assertEquals(1, server.requests.count { it.startsWith("GET /search/repositories?") })
            } finally {
                compose.runOnUiThread {
                    if (prior != null) SavedItems.save(prior) else if (SavedItems.isSaved(id)) SavedItems.remove(id)
                }
            }
        }
    }

    @Test fun paginationAndChannelSwitchRetainTheVisibleCard() {
        // 快速滚动会取消尚未返回的 README 请求，测试服务需允许客户端提早断开。
        val requests = ConcurrentLinkedQueue<String>()
        MockWebServer().use { server ->
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val path = request.target
                    requests.add(path)
                    val body = when {
                        !path.startsWith("/search/repositories?") -> return MockResponse.Builder().code(404).build()
                        "android" in path -> results(110..110)
                        "&page=2" in path -> results(20..21, 21)
                        else -> results(1..20, 21)
                    }
                    return MockResponse.Builder().body(body).build()
                }
            }
            server.start(java.net.InetAddress.getByName("127.0.0.1"), 0)
            mount("http://127.0.0.1:${server.port}")
            compose.waitUntil(15_000) { compose.onAllNodesWithText("项目说明", substring = true).fetchSemanticsNodes().isNotEmpty() }
            compose.waitForIdle()
            assertEquals(1, requests.count { it.startsWith("/search/repositories?") })
            grid.performScrollToIndex(19)
            compose.waitUntil(15_000) { compose.onNodeWithText("paper-21").isDisplayed() }
            compose.onNodeWithText("安卓").performClick()
            awaitText("paper-110")
            compose.onNodeWithText("安卓").assertIsSelected()
            compose.onNodeWithText("推荐").performClick()
            compose.onNodeWithText("paper-21").assertIsDisplayed()
            toList.performClick()
            toGrid.performClick()
            compose.onNodeWithText("paper-21").assertIsDisplayed()
            assertEquals(3, requests.count { it.startsWith("/search/repositories?") })
            assertTrue(requests.filter { it.startsWith("/search/repositories?") }.all { "&per_page=20&" in it })
            assertFalse(requests.any { it.contains("/received_events") })
        }
    }

    @Test fun leavingWhileRecommendationsArePendingResumesOnReturn() {
        val gate = CountDownLatch(1)
        val requests = AtomicInteger()
        MockWebServer().use { server ->
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    if (!request.target.startsWith("/search/repositories?")) return MockResponse.Builder().code(404).build()
                    if (requests.incrementAndGet() == 1) gate.await(15, TimeUnit.SECONDS)
                    return MockResponse.Builder().body(results(700..700)).build()
                }
            }
            server.start(java.net.InetAddress.getByName("127.0.0.1"), 0)
            compose.runOnUiThread { Net.apiProxy = "http://127.0.0.1:${server.port}" }
            val entry = nav.tabEntries.getValue(Tab.Explore)
            try {
                compose.setContent {
                    CompositionLocalProvider(LocalNav provides nav, LocalEntry provides entry) {
                        MobileGhTheme { if (nav.tab == Tab.Explore) ExploreScreen() }
                    }
                }
                compose.waitUntil(10_000) { requests.get() == 1 }
                val pager = compose.runOnIdle {
                    nav.tab = Tab.Star
                    entry.bag.values.filterIsInstance<ExploreRecommendations>().single().pager
                }
                compose.waitUntil(5_000) { !pager.loading }
                assertFalse(pager.loadedOnce)
                compose.runOnIdle { nav.tab = Tab.Explore }
                awaitText("paper-700")
                assertEquals(2, requests.get())
            } finally {
                gate.countDown()
            }
        }
    }

    @Test fun newlyVisibleCoverIsFetchedAndDrawnBeforeScrollEnds() {
        val art = """<svg xmlns="http://www.w3.org/2000/svg" width="400" height="320">
            <rect width="400" height="320" fill="navy"/><circle cx="200" cy="160" r="80" fill="gold"/></svg>"""
        val requests = ConcurrentLinkedQueue<String>()
        LoopbackApi.media { path ->
            if (path.startsWith("/scroll/")) {
                requests.add(path)
                LoopbackApi.Response(200, "image/svg+xml", art.toByteArray())
            } else LoopbackApi.Response(404, "application/json")
        }.use { server ->
            val state = LazyStaggeredGridState()
            val entry = nav.tabEntries.getValue(Tab.Explore)
            val pager = Pager<Repo>(entry.scope)
            val repos = (1L..60L).map { Repo(id = it, owner = User(login = "fixture"), name = "scroll-$it") }
            compose.runOnUiThread {
                Net.apiProxy = server.base
                repos.forEach { repo ->
                    explorePreviewSlot(repo)!!.save(ExplorePreview(cover = "${server.base}/scroll/${repo.id}.svg"))
                }
                pager.restoreFrom(repos, pages = 2, ended = true)
            }
            compose.setContent {
                CompositionLocalProvider(LocalNav provides nav, LocalEntry provides entry) {
                    MobileGhTheme { ExploreWaterfall(pager, state) {} }
                }
            }
            fun cover(id: Long) = compose.onNode(
                hasContentDescription("查看大图") and hasAnyAncestor(hasTestTag("explore-tile-fixture/scroll-$id")),
                useUnmergedTree = true,
            )
            compose.waitUntil(8_000) { cover(1).isDisplayed() }
            val moves = kotlinx.coroutines.channels.Channel<Pair<Float, CompletableDeferred<Long>>>(capacity = 1)
            try {
                // 连续换屏再反向滑回，全程不结束这次拖动。
                compose.runOnUiThread {
                    entry.scope.launch {
                        state.scroll {
                            for ((distance, result) in moves) {
                                scrollBy(state.layoutInfo.viewportSize.height * distance)
                                val items = state.layoutInfo.visibleItemsInfo.filter { it.key is Long }
                                result.complete(items[items.size / 2].key as Long)
                            }
                        }
                    }
                }
                fun move(distance: Float): Long {
                    val result = CompletableDeferred<Long>()
                    val started = android.os.SystemClock.elapsedRealtime()
                    check(moves.trySend(distance to result).isSuccess)
                    compose.waitUntil(5_000) { result.isCompleted }
                    val target = runBlocking { result.await() }
                    compose.waitUntil(4_000) { cover(target).isDisplayed() }
                    assertTrue(state.isScrollInProgress)
                    assertEquals(1, requests.count { it == "/scroll/$target.svg" })
                    android.util.Log.i("ExploreTiming", "move=$distance cover=${android.os.SystemClock.elapsedRealtime() - started} ms")
                    return target
                }
                val first = move(2.5f)
                assertTrue(move(1.25f) > first)
                assertEquals(first, move(-1.25f))
            } finally {
                moves.close()
            }
        }
    }

    @Test fun coldReadmePublishesTheCoverBeforeChangingTileHeight() {
        val repo = Repo(id = 808, name = "cold", defaultBranch = "main", owner = User(login = "fixture"))
        val scrolling = mutableStateOf(true)
        val updates = ConcurrentLinkedQueue<ExplorePreview>()
        LoopbackApi { _, path, _ ->
            if (path == "/repos/fixture/cold/readme") {
                200 to """<p>New description</p><img src="preview.png">"""
            } else 404 to "{}"
        }.use { server ->
            compose.runOnUiThread { Net.apiProxy = server.base }
            compose.setContent {
                CompositionLocalProvider(
                    LocalNav provides nav,
                    LocalEntry provides nav.tabEntries.getValue(Tab.Explore),
                    LocalListScrolling provides { scrolling.value },
                ) {
                    val preview = rememberRepoPreview(repo, visible = true, showCover = true)
                    SideEffect { if (preview?.cover != null) updates.add(preview) }
                }
            }
            compose.waitUntil(8_000) { updates.isNotEmpty() }
            assertEquals("https://raw.githubusercontent.com/fixture/cold/main/preview.png", updates.first().cover)
            assertEquals(null, updates.first().text)
            compose.runOnUiThread { scrolling.value = false }
            compose.waitUntil(5_000) { updates.any { it.text == "New description" } }
            assertEquals(1, server.requests.count { it.endsWith("/readme") })
        }
    }

    @Test fun animatedCoverAppearsBeforeTheFinalBytesWithoutStartingAnotherDownload() {
        val frames = (0..1).map { n ->
            GifFrameData(IntArray(240 * 160) { if ((it % 240 < 120) == (n == 0)) 0xff225577.toInt() else -1 }, 100)
        }
        val gif = AnimatedImageFormats.encodeGif89a(240, 160, frames)
        MockWebServer().use { server ->
            val reads = AtomicInteger()
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    if (request.target.startsWith("/search/repositories?")) {
                        return MockResponse.Builder().body(results(801..801)).build()
                    }
                    if (request.target != "/hero.gif") return MockResponse.Builder().code(404).build()
                    reads.incrementAndGet()
                    return MockResponse.Builder().body(okio.Buffer().write(gif)).setHeader("Content-Type", "image/gif")
                        .throttleBody((gif.size - 10).toLong(), 4, TimeUnit.SECONDS).build()
                }
            }
            server.start(java.net.InetAddress.getByName("127.0.0.1"), 0)
            val base = "http://127.0.0.1:${server.port}"
            val url = "$base/hero.gif"
            compose.runOnUiThread {
                Net.apiProxy = base
                val repo = Repo(id = 801, owner = User(login = "fixture"), name = "paper-801")
                explorePreviewSlot(repo)!!.save(ExplorePreview(cover = url))
            }
            mount(base)
            compose.waitUntil(8_000) {
                compose.onNodeWithContentDescription("查看大图", useUnmergedTree = true).isDisplayed()
            }
            assertTrue("Cover must be visible before the full GIF arrives", ImageFetch.cached(url) == null)
            compose.waitUntil(10_000) { ImageFetch.cached(url) != null }
            assertTrue(gif.contentEquals(ImageFetch.cached(url)?.bytes))
            assertEquals(1, reads.get())
        }
    }

    @Test fun jumpingDownTheGridDropsTheOldCoversEvenWhileTheyAreStalled() {
        val gate = CountDownLatch(1)
        val downloads = ConcurrentLinkedQueue<String>()
        MockWebServer().use { server ->
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val path = request.target
                    if (path.startsWith("/search/repositories?")) return MockResponse.Builder().body(results(1..20)).build()
                    if (path.startsWith("/slow/")) {
                        downloads.add(path)
                        gate.await(15, TimeUnit.SECONDS)
                    }
                    return MockResponse.Builder().code(404).build()
                }
            }
            server.start(java.net.InetAddress.getByName("127.0.0.1"), 0)
            val base = "http://127.0.0.1:${server.port}"
            try {
                compose.runOnUiThread {
                    Net.apiProxy = base
                    for (id in 1..20) {
                        val repo = Repo(id = id.toLong(), owner = User(login = "fixture"), name = "paper-$id")
                        explorePreviewSlot(repo)!!.save(ExplorePreview(cover = "$base/slow/$id.png"))
                    }
                }
                mount(base)
                compose.waitUntil(10_000) { downloads.size >= 2 }
                val old = downloads.toList()
                grid.performScrollToIndex(17)
                compose.waitUntil(5_000) {
                    downloads.any { it !in old } && old.none { path ->
                        val version = ImageFetch.version(base + path)
                        synchronized(version.entry) { version.flight != null }
                    }
                }
                assertTrue(old.size <= 4)
            } finally {
                gate.countDown()
            }
        }
    }

    @Test fun visibleTileTakesOverAnInFlightPrefetch() {
        val release = CountDownLatch(1)
        val requests = AtomicInteger()
        LoopbackApi { _, path, _ ->
            if (path.endsWith("/readme")) {
                requests.incrementAndGet()
                check(release.await(12, TimeUnit.SECONDS))
                200 to "<p>Handed over</p>"
            } else 404 to "{}"
        }.use { server ->
            compose.runOnUiThread { Net.apiProxy = server.base }
            val repo = Repo(id = 219, name = "handover", owner = User(login = "fixture"))
            val slot = checkNotNull(explorePreviewSlot(repo))
            runBlocking {
                val reads = ExploreReads(this)
                val preview = CompletableDeferred<String>()
                val prefetch = launch { reads.prefetch(repo, slot) { true } }
                try {
                    withTimeout(5000) { while (requests.get() == 0) yield() }
                    prefetch.cancelAndJoin()
                    val visible = launch { reads.observe(repo, slot) { it?.text?.let(preview::complete) } }
                    try {
                        yield()
                        release.countDown()
                        assertEquals("Handed over", withTimeout(5000) { preview.await() })
                    } finally {
                        visible.cancelAndJoin()
                    }
                } finally {
                    release.countDown()
                }
            }
            assertEquals(1, requests.get())
        }
    }

    @Test fun layoutChangeKeepsInFlightReadmeRequest() {
        val release = CountDownLatch(1)
        val requests = AtomicInteger()
        MockWebServer().use { server ->
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    if (request.target.startsWith("/search/repositories?")) return MockResponse.Builder().body(results(614..614)).build()
                    if (request.target.endsWith("/readme")) {
                        requests.incrementAndGet()
                        check(release.await(20, TimeUnit.SECONDS))
                        return MockResponse.Builder().body("<p>Shared preview</p>").build()
                    }
                    return MockResponse.Builder().code(404).build()
                }
            }
            server.start(java.net.InetAddress.getByName("127.0.0.1"), 0)
            mount("http://127.0.0.1:${server.port}")
            try {
                compose.waitUntil(10_000) { requests.get() > 0 }
                toList.performClick()
                compose.onNodeWithText("热门仓库").assertIsDisplayed()
            } finally {
                release.countDown()
            }
            awaitText("Shared preview")
            assertEquals(1, requests.get())
        }
    }

    @Test fun listShowsDiskPreviewWhileRevalidatingAndThenUsesUpdatedReadme() {
        val release = CountDownLatch(1)
        LoopbackApi { _, path, _ ->
            when {
                path.startsWith("/search/repositories?") -> 200 to results(611..611)
                path == "/repos/fixture/paper-611/readme" -> {
                    check(release.await(20, TimeUnit.SECONDS))
                    200 to "<p>Updated guide</p>"
                }
                else -> 404 to "{}"
            }
        }.use { server ->
            val repo = Repo(id = 611, owner = User(login = "fixture"), name = "paper-611")
            compose.runOnUiThread {
                Net.apiProxy = server.base
                Session.chooseExploreWaterfall(false)
                explorePreviewSlot(repo)!!.save(ExplorePreview("Previous guide"))
                BrowseCache.expire(repoGroup("fixture", repo.name))
                BrowseCache.dropMemory()
            }
            mount(server.base)
            try {
                awaitText("Previous guide")
                compose.waitUntil(8_000) { server.requests.any { it.endsWith("/readme") } }
                compose.onNodeWithText("Previous guide").assertIsDisplayed()
            } finally {
                release.countDown()
            }
            awaitText("Updated guide")
            toGrid.performClick()
            toList.performClick()
            compose.onNodeWithText("Updated guide").assertIsDisplayed()
            assertEquals(1, server.requests.count { it.endsWith("/readme") })
        }
    }

    @Test fun previewIsScopedToAccountAndSourceAndSurvivesTemporaryFailures() {
        val repo = Repo(id = 612, owner = User(login = "fixture"), name = "paper-612")
        LoopbackApi { _, _, _ -> 500 to "{}" }.use { server ->
            compose.runOnUiThread { Net.apiProxy = server.base }
            val slot = checkNotNull(explorePreviewSlot(repo))
            slot.save(ExplorePreview("Cached text"))
            val shown = mutableListOf<String?>()
            runBlocking {
                loadExplorePreview(repo.copy(pushedAt = "new"), slot) { shown += it?.text }
                loadExplorePreview(repo.copy(isPrivate = true), slot) { error("private preview") }
            }
            assertEquals(listOf("Cached text"), shown)
            assertEquals(1, server.requests.size)
            val oldLogin = Session.login
            try {
                compose.runOnUiThread { Session.login = "different-fixture" }
                assertTrue(slot.key != explorePreviewSlot(repo)!!.key)
                assertEquals(null, explorePreviewSlot(repo)!!.peek())
            } finally {
                compose.runOnUiThread {
                    Session.login = oldLogin
                    Net.apiProxy = oldProxy
                }
            }
            assertFalse(slot.current())
            runBlocking { loadExplorePreview(repo, slot) { error("stale endpoint") } }
            assertEquals(1, server.requests.size)
        }
    }

    @Test fun previewKeepsFullReadmeAndAvoidsNetworkOnDiskHit() {
        val repo = Repo(id = 613, owner = User(login = "fixture"), name = "paper-613")
        val html = "<p>Start reading</p><p>" + "x".repeat(120_000) + "</p><p>Last line</p>"
        LoopbackApi { _, _, _ -> 200 to html }.use { server ->
            compose.runOnUiThread { Net.apiProxy = server.base }
            val slot = checkNotNull(explorePreviewSlot(repo))
            runBlocking {
                loadExplorePreview(repo, slot) { assertTrue(it!!.text!!.startsWith("Start reading")) }
                BrowseCache.dropMemory()
                var restored = false
                loadExplorePreview(repo, slot) { restored = it?.text?.startsWith("Start reading") == true }
                assertTrue(restored)
                assertEquals(html, readmeSlot("fixture", repo.name, null)!!.read()!!.data!!.html)
            }
            assertEquals(1, server.requests.size)
        }
    }

    @Test fun visibleCoverRecoversFromATemporaryFailureAndSurvivesLayoutChanges() {
        val downloads = AtomicInteger()
        val svg = """<svg xmlns="http://www.w3.org/2000/svg" width="400" height="320">
            <rect width="400" height="320" fill="navy"/><circle cx="200" cy="160" r="80" fill="gold"/></svg>"""
        LoopbackApi.media { path ->
            when {
                path.startsWith("/search/repositories?") -> LoopbackApi.Response(200, "application/json", results(618..618).toByteArray())
                path == "/sample.svg" && downloads.incrementAndGet() == 1 -> LoopbackApi.Response(503, "text/plain")
                path == "/sample.svg" -> LoopbackApi.Response(200, "image/svg+xml", svg.toByteArray())
                else -> LoopbackApi.Response(404, "application/json")
            }
        }.use { server ->
            compose.runOnUiThread {
                Net.apiProxy = server.base
                val repo = Repo(id = 618, owner = User(login = "fixture"), name = "paper-618")
                explorePreviewSlot(repo)!!.save(ExplorePreview(cover = "${server.base}/sample.svg"))
            }
            mount(server.base)
            fun awaitCover() = compose.waitUntil(12_000) {
                compose.onAllNodesWithContentDescription("查看大图", useUnmergedTree = true).fetchSemanticsNodes().size == 1
            }
            awaitCover()
            toList.performClick()
            toGrid.performClick()
            awaitCover()
            assertEquals(2, downloads.get())
        }
    }

    @Test fun emptyChannelAndRetryAfterFailure() {
        val requests = AtomicInteger()
        LoopbackApi { _, path, _ ->
            when {
                !path.startsWith("/search/repositories?") -> 404 to "{}"
                requests.incrementAndGet() == 1 -> 422 to """{"message":"Invalid query"}"""
                requests.get() == 2 -> 200 to results(1..0)
                else -> 200 to results(401..401)
            }
        }.use { server ->
            mount(server.base)
            awaitText("重试")
            compose.onNodeWithText("重试").performClick()
            awaitText("暂无内容")
            compose.onNodeWithText("刷新").performClick()
            awaitText("paper-401")
            compose.onNodeWithText("换一批").performClick()
            compose.waitUntil(10_000) { requests.get() == 4 }
        }
    }
}
