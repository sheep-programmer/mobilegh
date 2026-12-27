package com.mobilegh.ui

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.mobilegh.data.ImageFetch
import com.mobilegh.nav.LocalEntry
import com.mobilegh.nav.LocalNav
import com.mobilegh.nav.Navigator
import com.mobilegh.ui.components.HtmlParser
import com.mobilegh.ui.components.rememberRepoReadme
import com.mobilegh.ui.theme.MobileGhTheme
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RepoHeaderMediaTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun badgeAfterHeadingDoesNotWaitForHeroOrScroll() = checkHeader(cached = false)

    @Test fun parsedDocumentStillPreparesTheHeaderAndCancelsOnExit() = checkHeader(cached = true)

    private fun checkHeader(cached: Boolean) {
        val nav = Navigator()
        val mounted = mutableStateOf(true)
        val release = CountDownLatch(1)
        val badges = AtomicInteger()
        val hero = AtomicInteger()
        MockWebServer().use { server ->
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    when (request.target) {
                        "/badge.svg" -> badges.incrementAndGet()
                        "/hero.png" -> {
                            hero.incrementAndGet()
                            release.await(15, TimeUnit.SECONDS)
                        }
                        else -> return MockResponse.Builder().code(404).build()
                    }
                    return MockResponse.Builder().setHeader("Content-Type", "image/svg+xml")
                        .body("""<svg xmlns="http://www.w3.org/2000/svg" width="96" height="20"><rect width="96" height="20" fill="green"/></svg>""").build()
                }
            }
            server.start(java.net.InetAddress.getByName("127.0.0.1"), 0)
            val base = "http://127.0.0.1:${server.port}"
            val html = """<h1>Suite</h1><p><img src="$base/hero.png" width="180"></p>
                <p><img src="$base/badge.svg"><img src="$base/badge.svg"></p>"""
            if (cached) HtmlParser.parseCached(html, base)
            val version = ImageFetch.version("$base/hero.png")
            try {
                compose.setContent {
                    CompositionLocalProvider(LocalNav provides nav, LocalEntry provides nav.root) {
                        MobileGhTheme { if (mounted.value) rememberRepoReadme(html, "main", "test") { base } }
                    }
                }
                compose.waitUntil(5_000) { badges.get() > 0 && hero.get() > 0 }
                assertTrue(synchronized(version.entry) { version.flight != null })
                compose.runOnIdle { mounted.value = false }
                compose.waitUntil(2_000) { synchronized(version.entry) { version.flight == null } }
                assertEquals(1, badges.get())
                assertEquals(1, hero.get())
            } finally {
                release.countDown()
                compose.runOnUiThread { nav.dispose() }
            }
        }
    }
}
