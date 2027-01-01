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
import com.mobilegh.data.ExploreThumbnails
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
import com.mobilegh.ui.components.Images
import com.mobilegh.ui.components.ImageViewer
import com.mobilegh.ui.components.ImageViewerHost
import com.mobilegh.ui.screens.ExploreScreen
import com.mobilegh.ui.screens.ExploreWaterfall
import com.mobilegh.ui.screens.ExploreReads
import com.mobilegh.ui.screens.ExploreRecommendations
import com.mobilegh.ui.screens.ExploreChannel
import com.mobilegh.ui.screens.PrepareExploreCovers
import com.mobilegh.ui.screens.ExplorePreview
import com.mobilegh.ui.screens.explorePreviewSlot
import com.mobilegh.ui.screens.exploreCoverPixels
import com.mobilegh.ui.screens.rememberExploreViewport
import com.mobilegh.ui.screens.loadExplorePreview
import com.mobilegh.ui.screens.readmeSlot
import com.mobilegh.ui.screens.rememberRepoPreview
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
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

    @Test fun scrollingRequestsThreeSlowPagesWithRoomToSpare() {
        val entry = nav.tabEntries.getValue(Tab.Explore)
        val state = LazyStaggeredGridState()
        val requests = ConcurrentLinkedQueue<Int>()
        val remaining = ConcurrentLinkedQueue<Int>()
        fun page(n: Int) = (1..20).map { i ->
            val id = (n - 1) * 20L + i
            Repo(id = id, owner = User(login = "fixture"), name = "row-$id", isPrivate = true)
        }
        val pager = Pager<Repo>(entry.scope, 20, hasMore = { it < 4 }) { n, _ ->
            requests.add(n)
            remaining.add((n - 1) * 20 - state.layoutInfo.visibleItemsInfo.last().index - 1)
            kotlinx.coroutines.delay(450)
            page(n)
        }
        compose.runOnUiThread { pager.restoreFrom(page(1), 1, false) }
        compose.setContent {
            CompositionLocalProvider(LocalNav provides nav, LocalEntry provides entry) {
                MobileGhTheme { ExploreWaterfall(pager, state) {} }
            }
        }
        grid.assertIsDisplayed()
        compose.waitForIdle()
        assertTrue(requests.isEmpty())
        // 从第一次小幅下滑开始，每次只前进一排，避免跳过上一页的提前请求区间。
        compose.runOnUiThread { entry.scope.launch { state.scroll { scrollBy(48f) } } }
        compose.waitUntil(5_000) { requests.isNotEmpty() }
        for (i in 2..62 step 2) {
            grid.performScrollToIndex(i)
            compose.waitForIdle()
            if (pager.loading) compose.waitUntil(5_000) { !pager.loading }
            assertTrue("No more room at $i", state.canScrollForward)
            if (pager.end) break
        }
        grid.performScrollToIndex(79)
        compose.waitForIdle()
        android.util.Log.i("ExploreTiming", "remaining at request=$remaining pages=$requests")
        assertEquals(listOf(2, 3, 4), requests.toList())
        assertTrue("Next page should start more than ten cards before the end: $remaining", remaining.all { it > 10 })
        assertTrue("Later pages need multiple rows in reserve: $remaining", remaining.drop(1).all { it >= 14 })
        assertTrue(pager.end)
    }

    @Test fun olderProjectsContinueInTheSameChannelWithoutRepeatingCardKeys() {
        val searches = ConcurrentLinkedQueue<String>()
        LoopbackApi { _, path, _ ->
            if (!path.startsWith("/search/repositories?")) 404 to "{}"
            else {
                searches.add(java.net.URLDecoder.decode(path, "UTF-8"))
                val rows = when (searches.size) {
                    1 -> results(1..20).replace("\"language\"", "\"created_at\":\"2026-12-25T01:01:00Z\",\"language\"")
                    2 -> results(20..25)
                    else -> results(71..71)
                }
                200 to rows
            }
        }.use { server ->
            val feed = compose.runOnUiThread {
                Net.apiProxy = server.base
                ExploreRecommendations(nav.tabEntries.getValue(Tab.Explore), ExploreChannel.Recommended)
            }
            val pager = feed.pager
            compose.waitUntil(5_000) { !pager.loading }
            assertTrue(pager.canLoadMore)
            compose.runOnUiThread { pager.loadMore() }
            compose.waitUntil(5_000) { !pager.loading }
            assertTrue(pager.end)
            assertEquals(25, pager.items.size)
            assertEquals((1L..25L).toSet(), pager.items.map { it.id }.toSet())
            compose.runOnUiThread { pager.refresh() }
            compose.waitUntil(5_000) { !pager.loading }
            assertEquals(71L, pager.items.single().id)
            val queries = searches.toList()
            assertEquals(3, queries.size)
            assertTrue(queries[0].contains("created:>"))
            assertTrue(queries[1].contains("..") && queries[1].contains("&page=1"))
            assertEquals(queries[0], queries[2])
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

    private fun largePhoto(): ByteArray {
        val photo = android.graphics.Bitmap.createBitmap(1600, 1000, android.graphics.Bitmap.Config.ARGB_8888)
        val noise = java.util.Random(7)
        val line = IntArray(photo.width)
        for (y in 0 until photo.height) {
            for (x in line.indices) line[x] = noise.nextInt() or 0xff000000.toInt()
            photo.setPixels(line, 0, line.size, 0, y, line.size, 1)
        }
        val bytes = java.io.ByteArrayOutputStream().use {
            check(photo.compress(android.graphics.Bitmap.CompressFormat.JPEG, 93, it))
            it.toByteArray()
        }
        photo.recycle()
        return bytes
    }

    @Test fun onlySlowLargeCoversShowTheHintAndSmallVariantsOpenTheOriginal() {
        val bytes = largePhoto()
        assertTrue(bytes.size > 1024 * 1024)
        MockWebServer().use { server ->
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    if (request.target != "/preview.jpg") return MockResponse.Builder().code(404).build()
                    return MockResponse.Builder().setHeader("Content-Type", "image/jpeg")
                        .body(okio.Buffer().write(bytes)).bodyDelay(4, TimeUnit.SECONDS).build()
                }
            }
            server.start(java.net.InetAddress.getByName("127.0.0.1"), 0)
            val base = "http://127.0.0.1:${server.port}"
            val repo = Repo(id = 779, owner = User(login = "fixture"), name = "slow", visibility = "public")
            val entry = nav.tabEntries.getValue(Tab.Explore)
            val pager = Pager<Repo>(entry.scope)
            val state = LazyStaggeredGridState()
            compose.runOnUiThread {
                Net.apiProxy = base
                explorePreviewSlot(repo)!!.save(ExplorePreview(cover = "$base/preview.jpg", originalCover = "$base/full.jpg"))
                pager.restoreFrom(listOf(repo), 1, true)
            }
            try {
                compose.setContent {
                    CompositionLocalProvider(LocalNav provides nav, LocalEntry provides entry) {
                        MobileGhTheme { ExploreWaterfall(pager, state) {} }
                    }
                }
                awaitText("加载图片中…")
                val open = compose.onNodeWithContentDescription("查看大图", useUnmergedTree = true)
                compose.waitUntil(10_000) { open.isDisplayed() }
                assertTrue(compose.onAllNodesWithText("加载图片中…").fetchSemanticsNodes().isEmpty())
                assertEquals(1, server.requestCount)
                open.performClick()
                assertEquals("$base/full.jpg", ImageViewer.url)
            } finally {
                compose.runOnUiThread { ImageViewer.close() }
            }
        }
    }

    @Test fun reopeningAfterOriginalEvictionStillShowsCoverWithoutAnotherDownload() {
        val bytes = largePhoto()
        val downloads = AtomicInteger()
        LoopbackApi.media { path ->
            if (path == "/cover.jpg" && downloads.incrementAndGet() == 1) LoopbackApi.Response(200, "image/jpeg", bytes)
            else LoopbackApi.Response(404, "application/json")
        }.use { server ->
            val repo = Repo(id = 773, name = "offline", owner = User(login = "fixture"), visibility = "public", pushedAt = "revision")
            val url = "${server.base}/cover.jpg"
            val entry = nav.tabEntries.getValue(Tab.Explore)
            val pager = Pager<Repo>(entry.scope)
            val shown = mutableStateOf(true)
            val state = LazyStaggeredGridState()
            compose.runOnUiThread {
                Net.apiProxy = server.base
                explorePreviewSlot(repo)!!.save(ExplorePreview(cover = url, pushedAt = repo.pushedAt))
                pager.restoreFrom(listOf(repo), pages = 1, ended = true)
            }
            compose.setContent {
                CompositionLocalProvider(LocalNav provides nav, LocalEntry provides entry) {
                    MobileGhTheme { if (shown.value) ExploreWaterfall(pager, state) {} }
                }
            }
            val image = compose.onNodeWithContentDescription("查看大图", useUnmergedTree = true)
            compose.waitUntil(6_000) { image.isDisplayed() }
            compose.runOnIdle { shown.value = false }
            compose.waitForIdle()
            val original = compose.activity.cacheDir.resolve("image_cache").resolve(ImageFetch.version(url).entry.fileName)
            val small = compose.activity.cacheDir.resolve("explore-thumbnails").resolve(original.name)
            compose.waitUntil(5_000) { small.isFile }
            assertTrue(small.length() in 1L until original.length())
            assertTrue(original.delete())
            Images.clearCache()
            ImageFetch.clearCache()
            BrowseCache.dropMemory()
            assertTrue(ImageFetch.cached(url) == null)
            val start = android.os.SystemClock.elapsedRealtime()
            compose.runOnUiThread { shown.value = true }
            compose.waitUntil(5_000) { downloads.get() > 1 || image.isDisplayed() }
            android.util.Log.i("ExploreTiming", "reopen ms=${android.os.SystemClock.elapsedRealtime() - start} original=${bytes.size} thumb=${small.length()} requests=${downloads.get()}")
            assertEquals(1, downloads.get())
            image.assertIsDisplayed()
            assertTrue(ImageFetch.cached(url) == null)
        }
    }

    @Test fun thumbnailRejectsStaleKeysAndEvictsCorruptFilesAndReplacedImages() {
        org.junit.Assume.assumeTrue(Session.login == null && Session.token == null)
        val repo = Repo(id = 193, name = "shot", visibility = "public", owner = User(login = "fixture"), pushedAt = "first")
        val art = """<svg xmlns="http://www.w3.org/2000/svg" width="640" height="400">
            <rect width="320" height="400" fill="navy"/><circle cx="400" cy="160" r="80" fill="gold"/></svg>"""
        LoopbackApi.media { LoopbackApi.Response(200, "image/svg+xml", art.toByteArray()) }.use { server ->
            compose.runOnUiThread { Net.apiProxy = server.base }
            val url = "${server.base}/image.svg"
            val version = ImageFetch.version(url)
            val file = compose.activity.cacheDir.resolve("explore-thumbnails").resolve(version.entry.fileName)
            fun key(item: Repo) = ExploreThumbnails.key(item, explorePreviewSlot(item)!!, url, version)
            val current = checkNotNull(key(repo))
            val source = android.graphics.Bitmap.createBitmap(640, 400, android.graphics.Bitmap.Config.ARGB_8888)
            android.graphics.Canvas(source).drawColor(android.graphics.Color.argb(90, 0, 180, 200))
            fun save() {
                ExploreThumbnails.save(current, source)
                compose.waitUntil(5_000) { file.isFile }
            }
            save()
            assertTrue(ExploreThumbnails.peek(current) == null)
            val readers = runBlocking {
                List(8) { async { checkNotNull(ExploreThumbnails.read(current)) } }.awaitAll()
            }
            val decoded = readers.first()
            assertTrue(readers.all { it === decoded })
            assertTrue(ExploreThumbnails.peek(current) === decoded)
            assertTrue(ExploreThumbnails.peek(key(repo.copy(pushedAt = "second"))!!) == null)
            assertEquals(512, decoded.width)
            assertEquals(320, decoded.height)
            assertEquals(90, android.graphics.Color.alpha(decoded.getPixel(160, 160)))
            assertTrue(key(repo.copy(isPrivate = true)) == null)
            assertTrue(key(repo.copy(visibility = "internal")) == null)
            assertTrue(key(repo.copy(visibility = null)) == null)
            runBlocking {
                assertTrue(ExploreThumbnails.read(key(repo.copy(pushedAt = "second"))!!) == null)
                assertTrue(ExploreThumbnails.read(key(repo.copy(defaultBranch = "other"))!!) == null)
            }
            compose.runOnUiThread { Net.apiProxy = "${server.base}/other" }
            assertFalse(current.current())
            assertTrue(ExploreThumbnails.peek(current) == null)
            assertTrue(runBlocking { ExploreThumbnails.read(key(repo)!!) } == null)
            compose.runOnUiThread { Net.apiProxy = server.base }
            ExploreThumbnails.dropMemory()
            assertTrue(ExploreThumbnails.peek(current) == null)
            file.writeBytes(byteArrayOf(1, 2, 3))
            assertTrue(runBlocking { ExploreThumbnails.read(current) } == null)
            assertFalse(file.exists())
            save()
            assertTrue(runBlocking { ExploreThumbnails.read(current) } != null)
            assertTrue(runBlocking { Images.load(url, 512, force = true) } != null)
            assertTrue(ExploreThumbnails.peek(current) == null)
            assertTrue(runBlocking { ExploreThumbnails.read(current) } == null)
            save()
            try {
                compose.runOnUiThread { Session.signIn("local-thumbnails", User(login = "thumb-fixture")) }
                assertFalse(current.current())
                assertTrue(runBlocking { ExploreThumbnails.read(current) } == null)
                compose.waitUntil(4_000) { !file.exists() }
            } finally {
                compose.runOnUiThread { if (Session.login == "thumb-fixture") Session.signOut() }
            }
        }
    }

    @Test fun indexLooksBeyondTheDownloadWindowInOneBatch() {
        org.junit.Assume.assumeTrue(Session.login == null && Session.token == null)
        val fixture = "feed-index-fixture"
        val repos = (1L..12L).map {
            Repo(id = it, nodeId = "id$it", name = "r$it", owner = User(login = fixture), visibility = "public")
        }
        val entry = nav.tabEntries.getValue(Tab.Explore)
        val pager = Pager<Repo>(entry.scope)
        val batches = ConcurrentLinkedQueue<List<String>>()
        LoopbackApi { _, path, body ->
            if (path == "/graphql") {
                val ids = Json.parseToJsonElement(body).jsonObject.getValue("variables").jsonObject.getValue("ids")
                    .jsonArray.map { it.jsonPrimitive.content }
                batches.add(ids)
                val nodes = ids.joinToString { id ->
                    """{"id":"$id","nameWithOwner":"$fixture/r${id.drop(2)}","isPrivate":false,
                        "readme":{"isTruncated":false,"text":"# Introduction"}}"""
                }
                200 to """{"data":{"nodes":[$nodes]}}"""
            } else 404 to "{}"
        }.use { server ->
            try {
                compose.runOnUiThread {
                    Net.apiProxy = server.base
                    Session.signIn("local-index", User(login = fixture))
                    pager.restoreFrom(repos, pages = 1, ended = true)
                }
                val state = LazyStaggeredGridState()
                compose.setContent {
                    CompositionLocalProvider(LocalNav provides nav, LocalEntry provides entry) {
                        rememberExploreViewport(pager, state, columns = 2) { listOf(1L, 2L) }
                    }
                }
                compose.waitUntil(5_000) { explorePreviewSlot(repos[5])!!.peek() != null }
                android.util.Log.i("ExploreTiming", "ahead ids=$batches")
                assertEquals((3..8).map { "id$it" }.toSet(), batches.single().toSet())
                compose.waitUntil(5_000) { repos.subList(2, 8).all { explorePreviewSlot(it)!!.peek() != null } }
                assertTrue(server.requests.none { it.endsWith("/readme") })
            } finally {
                compose.runOnUiThread { if (Session.login == fixture) Session.signOut() }
            }
        }
    }

    @Test fun firstBatchWarmsTheIndexBeforeGridMeasurementAndDefersMissingDistantReadmes() {
        org.junit.Assume.assumeTrue(Session.login == null && Session.token == null)
        val fixture = "feed-startup-fixture"
        val entry = nav.tabEntries.getValue(Tab.Explore)
        val rows = (1..9).joinToString { id ->
            """{"id":$id,"name":"r$id","node_id":"id$id","visibility":"public","owner":{"login":"$fixture"}}"""
        }
        val requested = CompletableDeferred<List<String>>()
        LoopbackApi { _, path, body ->
            when {
                path.startsWith("/search/repositories?") -> 200 to """{"total_count":9,"items":[$rows]}"""
                path == "/graphql" -> {
                    val ids = Json.parseToJsonElement(body).jsonObject.getValue("variables").jsonObject.getValue("ids")
                        .jsonArray.map { it.jsonPrimitive.content }
                    requested.complete(ids)
                    val nodes = ids.joinToString { id ->
                        """{"id":"$id","nameWithOwner":"$fixture/r${id.drop(2)}","isPrivate":false,"readme":null}"""
                    }
                    200 to """{"data":{"nodes":[$nodes]}}"""
                }
                path.endsWith("/readme") -> 200 to "<p>First row</p>"
                else -> 404 to "{}"
            }
        }.use { server ->
            try {
                val feed = compose.runOnUiThread {
                    Net.apiProxy = server.base
                    Session.signIn("local-startup", User(login = fixture))
                    ExploreRecommendations(entry, ExploreChannel.Recommended)
                }
                compose.setContent {
                    CompositionLocalProvider(LocalNav provides nav, LocalEntry provides entry) {
                        PrepareExploreCovers(feed, onScreen = true) { true }
                    }
                }
                compose.waitUntil(6_000) { requested.isCompleted }
                val first = compose.runOnIdle { feed.pager.items.take(6) }
                assertEquals(first.map { it.nodeId }.toSet(), runBlocking { requested.await() }.toSet())
                compose.waitUntil(6_000) { first.take(2).all { explorePreviewSlot(it)!!.peek()?.data?.text == "First row" } }
                assertEquals(1, server.requests.count { it == "POST /graphql" })
                assertEquals(2, server.requests.count { it.endsWith("/readme") })
                assertTrue(first.drop(2).all { explorePreviewSlot(it)!!.peek() == null })
            } finally {
                compose.runOnUiThread { if (Session.login == fixture) Session.signOut() }
            }
        }
    }

    @Test fun projectPosterIsPublishedWhileTheFallbackReadmeIsBlocked() {
        org.junit.Assume.assumeTrue(Session.login == null && Session.token == null)
        val fixture = "feed-poster-fixture"
        val release = CountDownLatch(1)
        val repos = (1L..2L).map { Repo(id = it, name = "r$it", nodeId = "id$it", owner = User(login = fixture), visibility = "public") }
        fun poster(id: Long) = "https://repository-images.githubusercontent.com/$id/1234abcd"
        LoopbackApi { _, path, _ ->
            when {
                path == "/graphql" -> {
                    val nodes = repos.joinToString {
                        """{"id":"${it.nodeId}","nameWithOwner":"$fixture/${it.name}","isPrivate":false,
                            "usesCustomOpenGraphImage":true,"openGraphImageUrl":"${poster(it.id)}","readme":null}"""
                    }
                    200 to """{"data":{"nodes":[$nodes]}}"""
                }
                path.endsWith("/readme") -> {
                    release.await(10, TimeUnit.SECONDS)
                    200 to "<p>Full description</p>"
                }
                else -> 404 to "{}"
            }
        }.use { server ->
            try {
                compose.runOnUiThread {
                    Net.apiProxy = server.base
                    Session.signIn("local-poster", User(login = fixture))
                }
                val slots = repos.map { explorePreviewSlot(it)!! }
                val observed = java.util.concurrent.ConcurrentHashMap<Long, ExplorePreview>()
                compose.setContent {
                    CompositionLocalProvider(LocalNav provides nav, LocalEntry provides nav.tabEntries.getValue(Tab.Explore)) {
                        for (repo in repos) {
                            val preview = rememberRepoPreview(repo, visible = true, showCover = true)
                            SideEffect { if (preview != null) observed[repo.id] = preview }
                        }
                    }
                }
                compose.waitUntil(5_000) { repos.all { observed[it.id]?.cover == poster(it.id) } }
                assertTrue(slots.all { it.peek() == null })
                release.countDown()
                compose.waitUntil(5_000) { repos.all { observed[it.id]?.text == "Full description" } }
                assertEquals(repos.map { poster(it.id) }, slots.map { it.peek()?.data?.cover })
            } finally {
                release.countDown()
                compose.runOnUiThread { if (Session.login == fixture) Session.signOut() }
            }
        }
    }

    @Test fun coldPublicRowsShareDiscoveryWithoutWaitingForIndividualReadmes() {
        org.junit.Assume.assumeTrue(Session.login == null && Session.token == null)
        val fixture = "feed-discovery-fixture"
        val repos = (1L..6L).map {
            Repo(id = it, nodeId = "node-$it", name = "cold-$it", visibility = "public", owner = User(login = fixture))
        }
        LoopbackApi { _, path, body ->
            when {
                path == "/graphql" -> {
                    val ids = Json.parseToJsonElement(body).jsonObject.getValue("variables").jsonObject.getValue("ids").jsonArray
                    val nodes = ids.reversed().joinToString { element ->
                        val id = element.jsonPrimitive.content.substringAfter('-')
                        """{"id":"node-$id","nameWithOwner":"$fixture/cold-$id","isPrivate":false,
                           "readme":{"isTruncated":false,"text":"![demo](shot-$id.png)"}}"""
                    }
                    Thread.sleep(240)
                    200 to """{"data":{"nodes":[$nodes]}}"""
                }
                path.endsWith("/readme") -> {
                    val id = path.substringAfter("cold-").substringBefore('/')
                    Thread.sleep(240)
                    200 to """<img src="shot-$id.png" alt="demo">"""
                }
                else -> 404 to "{}"
            }
        }.use { server ->
            compose.runOnUiThread {
                Net.apiProxy = server.base
                Session.signIn("local-feed-fixture", User(login = fixture))
            }
            try {
                runBlocking {
                    val reads = ExploreReads(this)
                    val slots = repos.map { checkNotNull(explorePreviewSlot(it)) }
                    suspend fun load() = repos.mapIndexed { i, repo ->
                        async { reads.prefetch(repo, slots[i]) { true }?.cover }
                    }.awaitAll()
                    val start = android.os.SystemClock.elapsedRealtime()
                    val urls = withTimeout(8000) { load() }
                    val duration = android.os.SystemClock.elapsedRealtime() - start
                    val requests = server.requests.count { it.endsWith("/readme") || it == "POST /graphql" }
                    android.util.Log.i("ExploreTiming", "cold urls=${urls.size} requests=$requests ms=$duration")
                    assertEquals(repos.map { "https://raw.githubusercontent.com/$fixture/${it.name}/main/shot-${it.id}.png" }, urls)
                    assertEquals(1, requests)
                    assertEquals(urls, load())
                    assertEquals(1, server.requests.count { it.endsWith("/readme") || it == "POST /graphql" })
                    BrowseCache.expire(*repos.map { repoGroup(it.owner.login, it.name) }.toTypedArray())
                    assertEquals(urls, load())
                    assertEquals(2, server.requests.count { it == "POST /graphql" })
                    assertTrue(server.requests.none { it.endsWith("/readme") })
                }
            } finally {
                compose.runOnUiThread { if (Session.login == fixture) Session.signOut() }
            }
        }
    }

    @Test fun incompleteBatchFallsBackOnlyForMissingRowsAndRejectedBatchesBackOff() {
        org.junit.Assume.assumeTrue(Session.login == null && Session.token == null)
        val fixture = "feed-fallback-fixture"
        val calls = AtomicInteger()
        LoopbackApi { _, path, _ ->
            when {
                path == "/graphql" && calls.incrementAndGet() == 1 -> 200 to """
                    {"data":{"nodes":[null,
                    {"id":"id1","nameWithOwner":"$fixture/r1","isPrivate":false,
                     "readme":{"isTruncated":false,"text":"# One"}}]}}
                """
                path == "/graphql" -> 200 to """{"errors":[{"message":"Unavailable"}]}"""
                path.endsWith("/readme") -> 200 to "<p>REST</p>"
                else -> 404 to "{}"
            }
        }.use { server ->
            compose.runOnUiThread {
                Net.apiProxy = server.base
                Session.signIn("local-feed-fixture", User(login = fixture))
            }
            try {
                runBlocking {
                    val reads = ExploreReads(this)
                    suspend fun pair(start: Long) = (start..start + 1).map { id ->
                        val repo = Repo(id = id, nodeId = "id$id", name = "r$id", visibility = "public", owner = User(login = fixture))
                        async { reads.prefetch(repo, checkNotNull(explorePreviewSlot(repo))) { true }?.text }
                    }.awaitAll()
                    assertEquals(listOf("One", "REST"), pair(1))
                    assertEquals(listOf("REST", "REST"), pair(3))
                    assertEquals(listOf("REST", "REST"), pair(5))
                }
                assertEquals(2, calls.get())
                assertEquals(5, server.requests.count { it.endsWith("/readme") })
            } finally {
                compose.runOnUiThread { if (Session.login == fixture) Session.signOut() }
            }
        }
    }

    @Test fun slowDiscoveryKeepsTheCardAndPublishesTheSummaryWithoutLoadingCopy() {
        val release = CountDownLatch(1)
        LoopbackApi { _, path, _ ->
            when {
                path.startsWith("/search/repositories?") -> 200 to results(632..632)
                path.endsWith("/readme") -> {
                    release.await(10, TimeUnit.SECONDS)
                    200 to "<p>No screenshot</p>"
                }
                else -> 404 to "{}"
            }
        }.use { server ->
            try {
                mount(server.base)
                compose.waitUntil(6_000) { server.requests.any { it.endsWith("/readme") } }
                compose.onNodeWithTag("explore-tile-fixture/paper-632").assertIsDisplayed()
                assertTrue(compose.onAllNodesWithText("查找封面…").fetchSemanticsNodes().isEmpty())
            } finally {
                release.countDown()
            }
            val repo = Repo(id = 632, owner = User(login = "fixture"), name = "paper-632")
            compose.waitUntil(6_000) { explorePreviewSlot(repo)?.peek()?.data?.text == "No screenshot" }
            compose.onNodeWithTag("explore-tile-fixture/paper-632").assertIsDisplayed()
            assertEquals(1, server.requests.count { it.endsWith("/readme") })
        }
    }

    @Test fun unusableImageSwitchesToAnotherCoverWithoutFlashingAHint() {
        val release = CountDownLatch(1)
        val art = """<svg xmlns="http://www.w3.org/2000/svg" width="400" height="320">
            <rect width="400" height="320" fill="navy"/><circle cx="200" cy="160" r="80" fill="gold"/></svg>"""
        LoopbackApi.media { path ->
            when {
                path.startsWith("/search/repositories?") -> LoopbackApi.Response(200, "application/json", results(631..631).toByteArray())
                path == "/blank.svg" -> LoopbackApi.Response(200, "image/svg+xml", art.substringBefore("<circle").plus("</svg>").toByteArray())
                path == "/good.svg" -> {
                    release.await(10, TimeUnit.SECONDS)
                    LoopbackApi.Response(200, "image/svg+xml", art.toByteArray())
                }
                else -> LoopbackApi.Response(404, "application/json")
            }
        }.use { server ->
            compose.runOnUiThread {
                Net.apiProxy = server.base
                val repo = Repo(id = 631, owner = User(login = "fixture"), name = "paper-631")
                explorePreviewSlot(repo)!!.save(ExplorePreview(cover = "${server.base}/blank.svg", alternate = "${server.base}/good.svg"))
            }
            try {
                mount(server.base)
                compose.waitUntil(6_000) { server.requests.any { it.endsWith("/good.svg") } }
                assertTrue(compose.onAllNodesWithText("加载图片中…").fetchSemanticsNodes().isEmpty())
            } finally {
                release.countDown()
            }
            compose.waitUntil(6_000) {
                compose.onAllNodesWithContentDescription("查看大图", useUnmergedTree = true).fetchSemanticsNodes().size == 1
            }
            assertTrue(compose.onAllNodesWithText("加载图片中…").fetchSemanticsNodes().isEmpty())
            assertEquals(1, server.requests.count { it.endsWith("/good.svg") })
            assertEquals(1, server.requests.count { it.endsWith("/blank.svg") })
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

    @Test fun aLargeAnimationReleasesItsDownloadAndTheViewerStillGetsAllFrames() {
        val frames = List(16) { i ->
            GifFrameData(IntArray(320 * 180) { (it * 31 + i * 997) or 0xff000000.toInt() }, 90)
        }
        val gif = AnimatedImageFormats.encodeGif89a(320, 180, frames)
        val prefix = checkNotNull(AnimatedImageFormats.GifPreview().read(gif, gif.size)).size + 32
        assertTrue(gif.size > 128 * 1024 && prefix < gif.size / 4)
        val reads = AtomicInteger()
        MockWebServer().use { server ->
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    if (request.target != "/demo.gif") return MockResponse.Builder().code(404).build()
                    val response = MockResponse.Builder().body(okio.Buffer().write(gif)).setHeader("Content-Type", "image/gif")
                    if (reads.incrementAndGet() == 1) response.throttleBody(prefix.toLong(), 6, TimeUnit.SECONDS)
                    return response.build()
                }
            }
            server.start(java.net.InetAddress.getByName("127.0.0.1"), 0)
            val base = "http://127.0.0.1:${server.port}"
            val url = "$base/demo.gif"
            val repo = Repo(id = 874, owner = User(login = "fixture"), name = "demo", visibility = "public")
            val entry = nav.tabEntries.getValue(Tab.Explore)
            val pager = Pager<Repo>(entry.scope)
            val state = LazyStaggeredGridState()
            compose.runOnUiThread {
                Net.apiProxy = base
                explorePreviewSlot(repo)!!.save(ExplorePreview(cover = url))
                pager.restoreFrom(listOf(repo), 1, true)
            }
            val version = ImageFetch.version(url)
            val key = checkNotNull(ExploreThumbnails.key(repo, explorePreviewSlot(repo)!!, url, version))
            try {
                compose.setContent {
                    CompositionLocalProvider(LocalNav provides nav, LocalEntry provides entry) {
                        MobileGhTheme {
                            ExploreWaterfall(pager, state) {}
                            ImageViewerHost()
                        }
                    }
                }
                val open = compose.onNodeWithContentDescription("查看大图", useUnmergedTree = true)
                compose.waitUntil(5_000) { open.isDisplayed() && ExploreThumbnails.peek(key) != null }
                assertTrue(version.ifCurrent { version.flight == null } == true)
                assertEquals(1, reads.get())
                assertTrue(ImageFetch.cached(url) == null && Images.cached(url, 256) == null)
                android.util.Log.i("ExploreTiming", "GIF first burst=$prefix full=${gif.size} active=false")
                open.performClick()
                compose.waitUntil(6_000) { ImageFetch.cached(url) != null }
                assertTrue(gif.contentEquals(ImageFetch.cached(url)?.bytes))
                assertEquals(2, reads.get())
            } finally {
                compose.runOnUiThread { ImageViewer.close() }
            }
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

    @Test fun oneStalledCoverDoesNotBlockTheOtherCardsAhead() {
        val network = compose.activity.getSystemService(android.net.ConnectivityManager::class.java)
        org.junit.Assume.assumeTrue(Session.login == null && Session.token == null &&
            network.activeNetwork != null && !network.isActiveNetworkMetered)
        val fixture = "feed-lookahead-fixture"
        val art = """<svg xmlns="http://www.w3.org/2000/svg" width="420" height="300">
            <rect width="420" height="300" fill="blue"/><circle cx="80" cy="80" r="50" fill="red"/></svg>"""
        val first = CompletableDeferred<String>()
        val release = CountDownLatch(1)
        val entry = nav.tabEntries.getValue(Tab.Explore)
        val pager = Pager<Repo>(entry.scope)
        val repos = (1L..8L).map { Repo(id = it, owner = User(login = fixture), name = "ahead-$it") }
        val visible = mutableStateOf(listOf(1L, 2L))
        val pixels = AtomicInteger()
        LoopbackApi.media { path ->
            if (path.startsWith("/ahead/")) {
                if (first.complete(path)) release.await(12, TimeUnit.SECONDS)
                LoopbackApi.Response(200, "image/svg+xml", art.toByteArray())
            } else LoopbackApi.Response(404, "application/json")
        }.use { server ->
            fun url(id: Long) = "${server.base}/ahead/$id.svg"
            try {
                compose.runOnUiThread {
                    Net.apiProxy = server.base
                    Session.signIn("local-lookahead", User(login = fixture))
                    for (repo in repos) explorePreviewSlot(repo)!!.save(ExplorePreview(cover = url(repo.id)))
                    pager.restoreFrom(repos, pages = 1, ended = true)
                }
                val state = LazyStaggeredGridState()
                compose.setContent {
                    CompositionLocalProvider(LocalNav provides nav, LocalEntry provides entry) {
                        pixels.set(exploreCoverPixels())
                        rememberExploreViewport(pager, state, columns = 2) { visible.value }
                    }
                }
                compose.waitUntil(6_000) { first.isCompleted }
                val started = android.os.SystemClock.elapsedRealtime()
                val blocked = server.base + runBlocking { first.await() }
                val others = (3L..6L).map(::url).filterNot { it == blocked }
                compose.waitUntil(4_000) { others.all { Images.cached(it, pixels.get()) != null } }
                android.util.Log.i("ExploreTiming", "three ahead while blocked=${android.os.SystemClock.elapsedRealtime() - started} ms")
                assertEquals(4, server.requests.count { it.startsWith("GET /ahead/") })
                release.countDown()
                compose.waitUntil(4_000) { Images.cached(blocked, pixels.get()) != null }
            } finally {
                release.countDown()
                compose.runOnIdle {
                    visible.value = emptyList()
                    if (Session.login == fixture) Session.signOut()
                }
            }
        }
    }

    @Test fun knownCoverIsReadyBeforeVisibleReadmeRevalidationCompletes() {
        val network = compose.activity.getSystemService(android.net.ConnectivityManager::class.java)
        org.junit.Assume.assumeTrue(Session.login == null && Session.token == null &&
            network.activeNetwork != null && !network.isActiveNetworkMetered)
        val fixture = "feed-revalidate-fixture"
        val release = CountDownLatch(1)
        val repo = Repo(id = 333L, owner = User(login = fixture), name = "known", pushedAt = "unchanged")
        val art = """<svg xmlns="http://www.w3.org/2000/svg" width="420" height="300">
            <rect width="420" height="300" fill="navy"/><circle cx="90" cy="80" r="40" fill="gold"/></svg>"""
        val entry = nav.tabEntries.getValue(Tab.Explore)
        val pager = Pager<Repo>(entry.scope)
        val show = mutableStateOf(false)
        val pixels = AtomicInteger()
        LoopbackApi.media { path ->
            when {
                path == "/known.svg" -> LoopbackApi.Response(200, "image/svg+xml", art.toByteArray())
                path.endsWith("/readme") -> {
                    release.await(12, TimeUnit.SECONDS)
                    LoopbackApi.Response(200, "text/html", "<p>Updated</p>".toByteArray())
                }
                else -> LoopbackApi.Response(404, "application/json")
            }
        }.use { server ->
            val url = "${server.base}/known.svg"
            try {
                compose.runOnUiThread {
                    Net.apiProxy = server.base
                    Session.signIn("local-revalidate", User(login = fixture))
                    explorePreviewSlot(repo)!!.save(ExplorePreview(cover = url, pushedAt = repo.pushedAt))
                    BrowseCache.expire(repoGroup(fixture, repo.name))
                    pager.restoreFrom(listOf(repo.copy(id = 332L, name = "previous"), repo), pages = 1, ended = true)
                }
                val state = LazyStaggeredGridState()
                compose.setContent {
                    CompositionLocalProvider(LocalNav provides nav, LocalEntry provides entry) {
                        pixels.set(exploreCoverPixels())
                        rememberExploreViewport(pager, state, columns = 2) { if (show.value) listOf(repo.id) else listOf(332L) }
                        if (show.value) rememberRepoPreview(repo, visible = true, showCover = true)
                    }
                }
                compose.waitUntil(4_000) { Images.cached(url, pixels.get()) != null }
                assertTrue(server.requests.none { it.endsWith("/readme") })
                compose.runOnIdle { show.value = true }
                compose.waitUntil(4_000) { server.requests.any { it.endsWith("/readme") } }
                release.countDown()
                compose.waitUntil(4_000) { explorePreviewSlot(repo)?.peek()?.data?.text == "Updated" }
                assertEquals(1, server.requests.count { it == "GET /known.svg" })
            } finally {
                release.countDown()
                compose.runOnIdle { if (Session.login == fixture) Session.signOut() }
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
