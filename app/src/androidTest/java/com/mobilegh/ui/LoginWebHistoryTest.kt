package com.mobilegh.ui

import android.graphics.Bitmap
import android.graphics.Rect
import android.os.SystemClock
import android.view.KeyEvent
import android.view.inspector.WindowInspector
import android.webkit.WebView
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.mobilegh.data.ApprovalOAuthPurpose
import com.mobilegh.data.MobileApprovalOAuth
import com.mobilegh.nav.LocalEntry
import com.mobilegh.nav.LocalNav
import com.mobilegh.nav.Navigator
import com.mobilegh.ui.components.GitHubWebLogin
import com.mobilegh.ui.components.GitHubWebLoginHost
import com.mobilegh.ui.screens.LoginScreen
import com.mobilegh.ui.theme.MobileGhTheme
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

@RunWith(AndroidJUnit4::class)
class LoginWebHistoryTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val nav = Navigator()
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val dismissed = AtomicInteger()

    @After fun cleanup() = compose.runOnUiThread {
        GitHubWebLogin.close()
        MobileApprovalOAuth.cancel(compose.activity)
        nav.dispose()
    }

    private fun page(path: String): LoopbackApi.Response {
        val content = when (path) {
            "/login" -> """<h2>Sign in</h2><a href="/reset">Forgot password?</a>"""
            "/reset" -> """<h2>Reset password</h2><a href="/help">Get help</a>"""
            "/help" -> """<h2>Account recovery</h2>"""
            else -> return LoopbackApi.Response(404, "text/plain")
        }
        val html = """<!doctype html><meta name="viewport" content="width=device-width,initial-scale=1">
            <style>body{font:18px sans-serif;padding:24px;color:#1f2328}a{position:fixed;inset:40% 0;display:grid;place-items:center;color:#0969da}</style>$content"""
        return LoopbackApi.Response(200, "text/html", html.toByteArray())
    }

    private fun show() {
        org.junit.Assume.assumeTrue(android.os.Build.VERSION.SDK_INT >= 29)
        compose.setContent {
            CompositionLocalProvider(LocalNav provides nav, LocalEntry provides nav.root) {
                MobileGhTheme {
                    LoginScreen()
                    GitHubWebLoginHost()
                }
            }
        }
        compose.waitForIdle()
    }

    private fun open(url: String) = compose.runOnUiThread {
        val context = compose.activity
        MobileApprovalOAuth.begin(context, ApprovalOAuthPurpose.SignIn)
        GitHubWebLogin.request("GitHub 授权登录", url, onDismiss = {
            dismissed.incrementAndGet()
            MobileApprovalOAuth.cancel(context)
        })
    }

    private fun find(path: String): WebView? = compose.runOnUiThread {
        WindowInspector.getGlobalWindowViews().firstNotNullOfOrNull { root ->
            findView<WebView>(root)?.takeIf {
                it.url?.endsWith(path) == true && it.progress == 100 && it.visibleScreenBounds() != null
            }
        }
    }

    private fun await(path: String): Rect {
        compose.waitUntil(12_000) { find(path) != null }
        val web = checkNotNull(find(path))
        // Navigation progress can reach 100 before the new link is drawn and accepts taps.
        val drawn = CountDownLatch(1)
        compose.runOnUiThread {
            web.postVisualStateCallback(0L, object : WebView.VisualStateCallback() {
                override fun onComplete(requestId: Long) {
                    web.postOnAnimation { web.postOnAnimation { drawn.countDown() } }
                }
            })
        }
        assertTrue("WebView did not draw $path", drawn.await(5, TimeUnit.SECONDS))
        return compose.runOnUiThread { web.screenBounds() }
    }

    private fun shot(name: String) {
        if (InstrumentationRegistry.getArguments().getString("screenshots") != "true") return
        compose.waitForIdle()
        SystemClock.sleep(300)
        val bmp = checkNotNull(inst.uiAutomation.takeScreenshot())
        File(compose.activity.cacheDir, "login-$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bmp.recycle()
    }

    @Test fun systemBackFromForgotPasswordKeepsAuthorizationOpen() {
        LoopbackApi.media(::page).use { server ->
            show()
            open(server.base + "/login")
            val bounds = await("/login")
            shot("form")
            tap(bounds)
            await("/reset")
            shot("reset")
            inst.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
            compose.waitUntil(8_000) { GitHubWebLogin.url == null || find("/login") != null }
            shot("back")
            assertEquals(0, dismissed.get())
            assertTrue(MobileApprovalOAuth.state.value.waitingForBrowser)
            await("/login")
            inst.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
            compose.waitUntil(5_000) { GitHubWebLogin.url == null }
            assertEquals(1, dismissed.get())
            assertFalse(MobileApprovalOAuth.state.value.busy)
            compose.onNodeWithText("前往 GitHub 授权").assertIsEnabled()
        }
    }

    @Test fun backDuringSlowResetNavigationLeavesLoginAvailable() {
        val arrived = CountDownLatch(1)
        val release = CountDownLatch(1)
        MockWebServer().use { server ->
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    if (request.target == "/reset") {
                        arrived.countDown()
                        check(release.await(20, TimeUnit.SECONDS))
                    }
                    val response = page(request.target)
                    return MockResponse.Builder().code(response.code).addHeader("Content-Type", response.mime)
                        .body(response.bytes.decodeToString()).build()
                }
            }
            server.start(java.net.InetAddress.getByName("127.0.0.1"), 0)
            show()
            open("http://127.0.0.1:${server.port}/login")
            try {
                tap(await("/login"))
                assertTrue(arrived.await(8, TimeUnit.SECONDS))
                inst.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
                compose.waitForIdle()
            } finally {
                release.countDown()
            }
            assertEquals(0, dismissed.get())
            assertTrue(MobileApprovalOAuth.state.value.waitingForBrowser)
            await("/login")
        }
    }

    @Test fun toolbarBackMovesOnePageAtATimeAndCloseCancelsExplicitly() {
        LoopbackApi.media(::page).use { server ->
            show()
            open(server.base + "/login")
            tap(await("/login"))
            tap(await("/reset"))
            await("/help")
            compose.onNodeWithContentDescription("返回").performClick()
            await("/reset")
            compose.onNodeWithContentDescription("返回").performClick()
            tap(await("/login"))
            await("/reset")
            assertEquals(0, dismissed.get())
            compose.onNodeWithContentDescription("关闭").performClick()
            assertEquals(1, dismissed.get())
            assertFalse(MobileApprovalOAuth.state.value.busy)
            open(server.base + "/login")
            await("/login")
            inst.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
            compose.waitUntil(5_000) { GitHubWebLogin.url == null }
            assertEquals(2, dismissed.get())
        }
    }
}
