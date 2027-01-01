package com.mobilegh.ui

import android.graphics.Color
import android.util.LruCache
import android.webkit.WebView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import com.mobilegh.data.ImageFetch
import com.mobilegh.nav.LocalNav
import com.mobilegh.nav.Navigator
import com.mobilegh.ui.components.AnimatedImageBox
import com.mobilegh.ui.components.HtmlView
import com.mobilegh.ui.components.Images
import com.mobilegh.ui.components.NetImage
import com.mobilegh.ui.theme.MobileGhTheme
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BusyImageLoadingTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val badge = """<svg xmlns="http://www.w3.org/2000/svg" width="64" height="20"><rect width="64" height="20" fill="green"/></svg>"""

    @Test fun exploreCanPrepareDiskCoversWithoutUsingNetworkBudget() = runBlocking {
        LoopbackApi.media { LoopbackApi.Response(200, "image/svg+xml", badge.toByteArray()) }.use { server ->
            val url = "${server.base}/${UUID.randomUUID()}.svg"
            assertNotNull(Images.load(url, 256))
            Images.clearCache()
            ImageFetch.clearCache()
            val checks = AtomicInteger()
            fun offline(): Boolean {
                checks.incrementAndGet()
                return false
            }
            val prepared = Images.prepareExploreCover(url, 256, firstRow = false, allowNetwork = ::offline)
            assertNotNull(prepared)
            assertEquals(0, checks.get())
            assertSame(prepared, Images.cached(url, 256))
            val missing = "${server.base}/${UUID.randomUUID()}.svg"
            assertEquals(null, Images.prepareExploreCover(missing, 256, firstRow = true, allowNetwork = ::offline))
            assertEquals(1, checks.get())
            assertEquals(1, server.requests.size)
            assertNotNull(Images.load(missing, 256))
            assertEquals(2, server.requests.size)
        }
    }

    @Test fun exploreSvgRendersWithoutFetchingNestedLinks() = runBlocking {
        LoopbackApi.media { LoopbackApi.Response(200, "image/svg+xml", badge.toByteArray()) }.use { nested ->
            val art = """<svg xmlns="http://www.w3.org/2000/svg" xmlns:xlink="http://www.w3.org/1999/xlink" width="600" height="300">
                <rect width="600" height="300" fill="navy"/><image width="64" height="20" xlink:href="${nested.base}/external.svg"/>
                <circle cx="300" cy="150" r="80" fill="gold"/></svg>"""
            LoopbackApi.media { LoopbackApi.Response(200, "image/svg+xml", art.toByteArray()) }.use { local ->
                val url = "${local.base}/${UUID.randomUUID()}.svg"
                assertNotNull(Images.prepareExploreCover(url, 512, firstRow = true))
                assertEquals(1, local.requests.size)
                assertTrue(nested.requests.isEmpty())
            }
        }
    }

    @Test fun bitmapHitDoesNotWaitForTheSameUrlEntry() = runBlocking {
        LoopbackApi.media { LoopbackApi.Response(200, "image/svg+xml", badge.toByteArray()) }.use { server ->
            val url = "${server.base}/${UUID.randomUUID()}.svg"
            val version = ImageFetch.version(url)
            val bitmap = requireNotNull(Images.load(url, 128))
            synchronized(version.entry) {
                val lookup = CompletableFuture.supplyAsync { Images.cached(url, 128) }
                assertSame(bitmap, lookup.get(3, TimeUnit.SECONDS))
            }
        }
    }

    @Test fun netImageLooksUpTheInitialBitmapOnlyOnceAcrossRecompositions() = runBlocking {
        LoopbackApi.media { LoopbackApi.Response(200, "image/svg+xml", badge.toByteArray()) }.use { server ->
            val url = "${server.base}/${UUID.randomUUID()}.svg"
            assertNotNull(Images.load(url, 128))
            val cache = Images::class.java.getDeclaredField("mem").apply { isAccessible = true }
                .get(Images) as LruCache<*, *>
            val hits = cache.hitCount()
            val description = mutableStateOf("first")
            compose.setContent {
                NetImage(url, Modifier.size(64.dp), targetDim = 128, contentDescription = description.value, startLoading = false)
            }
            compose.runOnIdle { description.value = "second" }
            compose.onNodeWithContentDescription("second").assertExists()
            assertEquals(hits + 1, cache.hitCount())
            assertEquals(1, server.requests.size)
        }
    }

    @Test fun cachedGifPausesOffscreenAndResumesWithoutRefetching() = runBlocking {
        org.junit.Assume.assumeTrue(android.os.Build.VERSION.SDK_INT >= 28)
        val gif = android.util.Base64.decode(
            "R0lGODlhAwACAIEAAACAAAAAAAAAAAAAACH/C05FVFNDQVBFMi4wAwEAAAAh+QQAFAAAACwAAAAAAwACAAAIBgABCBwYEAAh+QQBFAABACwAAAAAAwACAIH/AAAAAAAAAAAAAAAIBgABCBwYEAA7",
            android.util.Base64.DEFAULT,
        )
        LoopbackApi.media { LoopbackApi.Response(200, "image/gif", gif) }.use { server ->
            val url = "${server.base}/${UUID.randomUUID()}.gif"
            val bitmap = requireNotNull(Images.load(url, 1024))
            assertEquals(Images.AnimationKind.Raster, Images.animationKind(bitmap))
            val drawable = requireNotNull(Images.loadAnimatedDrawable(url))
            val animation = drawable as android.graphics.drawable.Animatable
            val visible = mutableStateOf(true)
            val present = mutableStateOf(true)
            compose.setContent {
                if (present.value) AnimatedImageBox(drawable, visible.value, "gif", Modifier.size(120.dp))
            }
            compose.runOnIdle {
                assertTrue(animation.isRunning)
                visible.value = false
            }
            compose.runOnIdle {
                assertFalse(animation.isRunning)
                visible.value = true
            }
            compose.runOnIdle {
                assertTrue(animation.isRunning)
                present.value = false
            }
            compose.runOnIdle { assertFalse(animation.isRunning) }
            assertEquals(1, server.requests.size)
        }
    }

    @Test fun wideSmilSvgMovesAfterReopening() = checkAnimatedSvg(
        """<svg xmlns="http://www.w3.org/2000/svg" width="2048" height="512" viewBox="0 0 2048 512">
            <rect width="128" height="512" fill="#ff00ff">
                <animate attributeName="x" values="0;1500;0" dur="2s" repeatCount="indefinite"/>
            </rect>
        </svg>""",
    )

    @Test fun themedProfileSvgWithCssKeyframesMovesAfterReopening() = checkAnimatedSvg(
        """<svg xmlns="http://www.w3.org/2000/svg" viewBox="-16 -32 880 192" width="880" height="192">
            <style>
                :root{--marker:#ff00ff}
                .cell{width:64px;height:128px;fill:var(--marker);animation:slide 1s linear infinite alternate}
                @keyframes slide{from{transform:translateX(0px)}to{transform:translateX(760px)}}
            </style>
            <rect class="cell"/>
        </svg>""",
    )

    private fun checkAnimatedSvg(animated: String) {
        val nav = Navigator()
        val visible = mutableStateOf(true)
        LoopbackApi.media { LoopbackApi.Response(200, "image/svg+xml", animated.toByteArray()) }.use { server ->
            val url = "${server.base}/${UUID.randomUUID()}.svg"
            val html = """<themed-picture><picture>
                <source media="(prefers-color-scheme: dark)" srcset="$url">
                <source media="(prefers-color-scheme: light)" srcset="$url">
                <img src="$url" alt="contribution graph" width="100%">
            </picture></themed-picture>"""
            val root = compose.activity.window.decorView
            val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
            fun assertMarkerMoves() {
                var initial: Int? = null
                compose.waitUntil(10_000) {
                    compose.mainClock.advanceTimeBy(100)
                    val bounds = compose.runOnUiThread { findView<WebView>(root)?.visibleScreenBounds() }
                        ?: return@waitUntil false
                    val frame = automation.takeScreenshot() ?: return@waitUntil false
                    val row = IntArray(bounds.width())
                    try {
                        frame.getPixels(row, 0, row.size, bounds.left, bounds.centerY(), row.size, 1)
                    } finally {
                        frame.recycle()
                    }
                    val position = row.indexOfFirst { Color.red(it) > 230 && Color.blue(it) > 230 && Color.green(it) < 25 }
                    if (position < 0) return@waitUntil false
                    val start = initial ?: position.also { initial = it }
                    kotlin.math.abs(position - start) > row.size / 10
                }
            }
            try {
                compose.setContent {
                    CompositionLocalProvider(LocalNav provides nav) {
                        MobileGhTheme { if (visible.value) HtmlView(html) }
                    }
                }
                assertMarkerMoves()
                val cached = Images.cached(url, 64, fitWidth = true)
                assertNotNull(cached)
                assertEquals(Images.AnimationKind.Svg, Images.animationKind(cached!!))
                compose.runOnUiThread { visible.value = false }
                compose.waitUntil(5_000) { compose.runOnUiThread { findView<WebView>(root) == null } }
                compose.runOnUiThread { visible.value = true }
                assertMarkerMoves()
                assertEquals(1, server.requests.size)
            } finally {
                compose.runOnUiThread {
                    visible.value = false
                    nav.dispose()
                }
                compose.mainClock.advanceTimeByFrame()
            }
        }
    }

    @Test fun aReaderOutsideExploreKeepsTheSharedImageAlive() = runBlocking {
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        LoopbackApi.media {
            started.countDown()
            check(release.await(10, TimeUnit.SECONDS))
            LoopbackApi.Response(200, "image/svg+xml", badge.toByteArray())
        }.use { server ->
            val url = "${server.base}/${UUID.randomUUID()}.svg"
            val preview = async(Dispatchers.IO) { Images.prepareExploreCover(url, 256, firstRow = true) }
            try {
                assertTrue(started.await(5, TimeUnit.SECONDS))
                val detail = async(start = CoroutineStart.UNDISPATCHED) { Images.load(url, 1024) }
                preview.cancelAndJoin()
                kotlinx.coroutines.delay(350)
                release.countDown()
                assertNotNull(withTimeout(5_000) { detail.await() })
                assertEquals(1, server.requests.size)
            } finally {
                release.countDown()
            }
        }
    }

    @Test fun aForegroundImageCanUseTheSameHostWhileExploreIsBusy() = runBlocking {
        val slow = CountDownLatch(3)
        val release = CountDownLatch(1)
        val batch = UUID.randomUUID()
        LoopbackApi.media { path ->
            if (path.contains("/slow/")) {
                slow.countDown()
                check(release.await(15, TimeUnit.SECONDS))
            }
            LoopbackApi.Response(200, "image/svg+xml", badge.toByteArray())
        }.use { server ->
            val covers = (1..9).map { index ->
                async(Dispatchers.IO) {
                    Images.loadWithRecovery("${server.base}/slow/$batch/$index.svg", 256, request = Images.ImageRequest.Cover)
                }
            }
            try {
                assertTrue(slow.await(5, TimeUnit.SECONDS))
                val foreground = withTimeout(5_000) { Images.load("${server.base}/detail/$batch.svg", 256) }
                assertNotNull(foreground)
                assertEquals(3, server.requests.count { "/slow/" in it })
            } finally {
                release.countDown()
            }
            assertTrue(covers.awaitAll().all { it != null })
        }
    }

    @Test fun badgeBurstDoesNotOverwhelmTheOrigin() = runBlocking {
        val active = AtomicInteger()
        val throttled = AtomicInteger()
        LoopbackApi.media {
            val concurrent = active.incrementAndGet()
            try {
                Thread.sleep(300)
                if (concurrent > 6) {
                    throttled.incrementAndGet()
                    LoopbackApi.Response(503, "text/plain")
                } else LoopbackApi.Response(200, "image/svg+xml", badge.toByteArray())
            } finally {
                active.decrementAndGet()
            }
        }.use { server ->
            val batch = UUID.randomUUID()
            val imageCount = 60
            val images = withTimeout(30_000) {
                (1..imageCount).map { id -> async { Images.load("${server.base}/$batch/$id.svg", 256) } }.awaitAll()
            }
            assertEquals("A burst should not trigger origin throttling", 0, throttled.get())
            assertEquals(imageCount, images.count { it != null })
        }
    }

    @Test fun anUndecodableBadgeResponseIsRefetchedWithoutUserInput() = runBlocking {
        val requests = AtomicInteger()
        LoopbackApi.media {
            val bytes = if (requests.incrementAndGet() == 1) {
                """<svg xmlns="http://www.w3.org/2000/svg" width="64" height="20">"""
            } else badge
            LoopbackApi.Response(200, "image/svg+xml", bytes.toByteArray())
        }.use { server ->
            val url = "${server.base}/${UUID.randomUUID()}.svg"
            assertNotNull(Images.load(url, 256))
            assertEquals(2, requests.get())
        }
    }

    @Test fun visibleDocumentImagesRecoverBeforeOffscreenImagesEnterTheQueue() {
        val first = AtomicInteger()
        val nav = Navigator()
        LoopbackApi.media { path ->
            if (path.endsWith("top.svg") && first.incrementAndGet() <= 2) {
                LoopbackApi.Response(503, "text/plain")
            } else LoopbackApi.Response(200, "image/svg+xml", badge.toByteArray())
        }.use { server ->
            try {
                val batch = UUID.randomUUID()
                compose.setContent {
                    CompositionLocalProvider(LocalNav provides nav) {
                        MobileGhTheme {
                            Column(Modifier.height(180.dp).verticalScroll(rememberScrollState()).testTag("document-scroll")) {
                                HtmlView("""<img src="${server.base}/$batch/top.svg" width="120" height="80" alt="Recovered image">""")
                                Spacer(Modifier.height(360.dp))
                                HtmlView("""<img src="${server.base}/$batch/bottom.svg" width="64" height="20" alt="Later badge">""")
                            }
                        }
                    }
                }
                compose.waitUntil(5_000) { first.get() >= 1 }
                assertFalse(server.requests.any { it.endsWith("bottom.svg") })
                compose.waitUntil(12_000) {
                    // Advance the effect clock while the actual network runs on the IO dispatcher.
                    compose.mainClock.advanceTimeBy(1_000)
                    first.get() >= 3
                }
                compose.waitUntil(12_000) {
                    compose.onAllNodesWithContentDescription("Recovered image").fetchSemanticsNodes().isNotEmpty()
                }
                assertEquals(3, first.get())
                assertFalse(server.requests.any { it.endsWith("bottom.svg") })
                repeat(4) { compose.onNodeWithTag("document-scroll").performTouchInput { swipeUp() } }
                compose.waitUntil(10_000) {
                    compose.onAllNodesWithContentDescription("Later badge").fetchSemanticsNodes().isNotEmpty()
                }
            } finally {
                compose.runOnUiThread { nav.dispose() }
            }
        }
    }
}
