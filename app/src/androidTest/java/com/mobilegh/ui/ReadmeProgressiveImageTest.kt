package com.mobilegh.ui

import android.os.SystemClock
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.mobilegh.data.ImageFetch
import com.mobilegh.nav.LocalNav
import com.mobilegh.nav.Navigator
import com.mobilegh.ui.components.HtmlView
import com.mobilegh.ui.components.Images
import com.mobilegh.ui.theme.MobileGhTheme
import java.io.File
import java.net.InetAddress
import java.util.concurrent.TimeUnit
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ReadmeProgressiveImageTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun firstFrameAndGalleryAreVisibleBeforeTheAnimationFinishes() {
        val samples = InstrumentationRegistry.getArguments().getString("localWebp") == "true"
        val root = File(compose.activity.cacheDir, "readme-fixture")
        val hero = if (samples) File(root, "eye-motion.webp").readBytes()
            else AnimatedImageSaveDeviceTest().buildRealAnimatedWebp()
        val gallery = listOf("iris", "ribbon", "stance", "tiptoe")
        val nav = Navigator()
        MockWebServer().use { server ->
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val response = MockResponse.Builder()
                    if (request.target == "/eye-motion.webp") {
                        response.body(Buffer().write(hero)).setHeader("Content-Type", "image/webp")
                        // The first synthetic frame ends just before the second ANMF chunk.
                        if (samples) response.throttleBody(32 * 1024L, 400, TimeUnit.MILLISECONDS)
                        else response.throttleBody((hero.size - 10).toLong(), 3, TimeUnit.SECONDS)
                    } else if (samples) {
                        val file = gallery.single { request.target == "/$it.webp" }
                        response.body(Buffer().write(File(root, "$file.webp").readBytes())).setHeader("Content-Type", "image/webp")
                    } else {
                        response.body("""<svg xmlns="http://www.w3.org/2000/svg" width="64" height="45"><rect width="64" height="45" fill="green"/></svg>""")
                            .setHeader("Content-Type", "image/svg+xml")
                    }
                    return response.build()
                }
            }
            server.start(InetAddress.getByName("127.0.0.1"), 0)
            val base = "http://127.0.0.1:${server.port}/"
            val source = base + "eye-motion.webp"
            val html = """<p><img src="eye-motion.webp" alt="first-frame"></p><p align="center">""" +
                gallery.zip(listOf("32", "21.6", "24", "17.2")).joinToString("") { (name, percent) ->
                    """<img src="$name.webp" width="$percent%" alt="$name">"""
                } + "</p>"
            try {
                val start = SystemClock.elapsedRealtime()
                compose.setContent {
                    CompositionLocalProvider(LocalNav provides nav) {
                        MobileGhTheme { HtmlView(html, baseUrl = base, allowTranslation = false) }
                    }
                }
                compose.waitUntil(8_000) { compose.onNodeWithContentDescription("first-frame").isDisplayed() }
                val visible = SystemClock.elapsedRealtime() - start
                assertNull("The preview must never enter the full byte cache", ImageFetch.cached(source))
                compose.waitUntil(8_000) { gallery.all { compose.onNodeWithContentDescription(it).isDisplayed() } }
                val all = SystemClock.elapsedRealtime() - start
                assertNull(Images.cached(source, 64, fitWidth = true))
                compose.waitUntil(35_000) { Images.cached(source, 64, fitWidth = true) != null }
                val complete = SystemClock.elapsedRealtime() - start
                val bitmap = requireNotNull(Images.cached(source, 64, fitWidth = true))
                assertEquals(Images.AnimationKind.Raster, Images.animationKind(bitmap))
                assertTrue(hero.contentEquals(ImageFetch.cached(source)?.bytes))
                assertEquals(5, server.requestCount)
                Log.i("ReadmeTiming", "bytes=${hero.size} first=$visible gallery=$all complete=$complete requests=${server.requestCount}")
            } finally {
                compose.runOnUiThread { nav.dispose() }
            }
        }
    }
}
