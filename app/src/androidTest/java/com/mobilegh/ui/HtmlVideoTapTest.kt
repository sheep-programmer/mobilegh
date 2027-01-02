package com.mobilegh.ui

import android.graphics.Rect
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import android.widget.TextView
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.media3.common.Player
import androidx.media3.ui.PlayerView
import androidx.media3.ui.R as Media3R
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.mobilegh.R
import com.mobilegh.i18n.tr
import com.mobilegh.nav.LocalNav
import com.mobilegh.nav.Navigator
import com.mobilegh.ui.components.HtmlView
import com.mobilegh.ui.theme.MobileGhTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HtmlVideoTapTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun captionedPosterLoadsOnlyItsImageUntilTappedAndPlaysTheDirectSource() {
        val assets = InstrumentationRegistry.getInstrumentation().context.assets
        val mp4 = assets.open("inline-video.mp4.base64").bufferedReader().use {
            android.util.Base64.decode(it.readText(), android.util.Base64.DEFAULT)
        }
        LoopbackApi.media { path ->
            if (path.startsWith("/demo.mp4")) LoopbackApi.Response(200, "video/mp4", mp4)
            else LoopbackApi.Response(200, "image/svg+xml", """<svg xmlns="http://www.w3.org/2000/svg" width="80" height="45"><rect width="80" height="45" fill="red"/></svg>""".toByteArray())
        }.use { server ->
            val root = server.base
            showHtml("""
                <p><a href="$root/#demo"><img src="$root/poster.svg" width="100%" alt="demo"></a></p>
                <p><a href="$root/#demo"><strong>Watch with captions</strong></a> ·
                <a href="$root/demo.mp4?t=1">Download MP4</a> · <a href="#tests">Latency</a></p>
            """)
            compose.waitUntil(8_000) { server.requests.any { "/poster.svg" in it } }
            compose.waitForIdle()
            assertTrue(server.requests.all { "/poster.svg" in it })
            compose.runOnIdle { assertTrue(findView<PlayerView>(compose.activity.window.decorView) == null) }
            playInline()
            val player = compose.runOnIdle { findView<PlayerView>(compose.activity.window.decorView)!!.player!! }
            compose.waitUntil(10_000) { compose.runOnIdle { player.isPlaying && player.currentPosition > 0 } }
            assertTrue(server.requests.any { "/demo.mp4?t=1" in it })
            assertTrue(server.requests.all { "/poster.svg" in it || "/demo.mp4" in it })
            compose.onNodeWithText(tr("关闭")).assertDoesNotExist()
        }
    }

    @Test fun youtubeErrorReleasesTheEmbedAndOffersAnExternalWatchAction() {
        showHtml("""<a href="https://youtu.be/M7lc1UVf-VE?t=75">Clip</a>""")
        playInline()
        compose.runOnIdle {
            val web = checkNotNull(findView<WebView>(compose.activity.window.decorView))
            assertFalse(web.settings.allowContentAccess)
            assertFalse(web.settings.allowFileAccess)
            web.webChromeClient!!.onReceivedTitle(web, "player-error")
        }
        compose.onNodeWithText(tr("前往 YouTube 观看")).assertIsDisplayed()
        compose.runOnIdle { assertTrue(findView<WebView>(compose.activity.window.decorView) == null) }
    }

    @Test fun failedNativePlaybackOffersTheOriginalWatchPageAndRetry() {
        LoopbackApi.media { LoopbackApi.Response(403, "text/plain") }.use { server ->
            showHtml("""<video poster="${server.base}/poster.jpg" src="${server.base}/clip.mp4"></video>""")
            playInline()
            compose.waitUntil(10_000) {
                compose.onAllNodesWithText(tr("打开原视频")).fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText(tr("打开原视频")).assertIsDisplayed()
            compose.onNodeWithText(tr("重试")).assertIsDisplayed()
        }
    }

    @Test fun inlineControlsOpenOnTapAndKeepPausedSeekWhenReturningFromFullscreen() = withVideoFixture { src ->
        showHtml("<p>demo</p><video controls src=\"$src\"></video>")
        val close = compose.onNodeWithContentDescription(tr("关闭"))
        playInline()
        close.assertDoesNotExist()
        val view = inlinePlayerView()
        val player = compose.runOnIdle { view.player!! }
        compose.waitUntil(10_000) { compose.runOnIdle { player.playbackState == Player.STATE_READY && player.currentPosition > 0 } }
        compose.onNodeWithText(tr("放大播放")).assertDoesNotExist()
        compose.runOnIdle {
            assertFalse(view.isControllerFullyVisible)
            assertTrue("The inline timeline should be visible before tapping the video",
                view.findViewById<View>(Media3R.id.exo_progress)?.visibleScreenBounds() != null)
            val duration = checkNotNull(view.findViewById<TextView>(Media3R.id.exo_duration))
            duration.screenBounds()
            assertEquals("00:08", duration.text.toString())
            checkNotNull(view.findViewById<TextView>(Media3R.id.exo_position)).screenBounds()
        }
        compose.waitUntil(5_000) {
            compose.runOnIdle {
                view.findViewById<TextView>(Media3R.id.exo_position).text.toString() != "00:00"
            }
        }
        val videoBounds = compose.runOnIdle { view.screenBounds() }
        tap(videoBounds)
        compose.waitUntil(3_000) { compose.runOnIdle { view.isControllerFullyVisible } }
        val pause = compose.runOnIdle { view.findViewById<View>(Media3R.id.exo_play_pause).screenBounds() }
        tap(pause)
        compose.runOnIdle { assertFalse(player.playWhenReady) }

        val progress = compose.runOnIdle { view.findViewById<View>(Media3R.id.exo_progress).screenBounds() }
        val fullscreen = compose.runOnIdle {
            listOf(R.id.inline_video_fullscreen, Media3R.id.exo_fullscreen, Media3R.id.exo_minimal_fullscreen)
                .firstNotNullOfOrNull { view.findViewById<View>(it)?.visibleScreenBounds() }
        } ?: error("No visible fullscreen button")
        val durationBounds = compose.runOnIdle { view.findViewById<View>(Media3R.id.exo_duration).screenBounds() }
        assertTrue("Fullscreen should sit to the right of duration in the bottom bar: $fullscreen vs $durationBounds",
            fullscreen.left >= durationBounds.right && fullscreen.centerY() > videoBounds.centerY())
        assertTrue("Timeline $progress should not overlap the fullscreen button $fullscreen",
            !Rect.intersects(progress, fullscreen))
        touch(progress, listOf(
            MotionEvent.ACTION_DOWN to 0.2f,
            MotionEvent.ACTION_MOVE to 0.45f,
            MotionEvent.ACTION_MOVE to 0.75f,
            // Hold the final point before releasing so input resampling cannot extrapolate past it.
            MotionEvent.ACTION_MOVE to 0.75f,
            MotionEvent.ACTION_UP to 0.75f,
        ), sampleIntervalMs = 32L)
        try {
            compose.waitUntil(5_000) {
                compose.runOnIdle { player.playbackState == Player.STATE_READY && player.currentPosition in 5_000L..7_000L }
            }
        } catch (timeout: androidx.compose.ui.test.ComposeTimeoutException) {
            val state = compose.runOnIdle {
                "position=${player.currentPosition}, duration=${player.duration}, state=${player.playbackState}, error=${player.playerError}"
            }
            throw AssertionError("Dragging the inline timeline at $progress did not seek ($state; frame=$videoBounds)", timeout)
        }
        val pausedPosition = compose.runOnIdle { player.currentPosition }
        val pausedTime = compose.runOnIdle { view.findViewById<TextView>(Media3R.id.exo_position).text.toString() }
        tap(fullscreen)
        close.assertIsDisplayed().performClick()
        close.assertDoesNotExist()
        val returned = inlinePlayerView()
        compose.runOnIdle {
            assertSame(player, returned.player)
            assertFalse(player.playWhenReady)
            assertEquals(pausedPosition, player.currentPosition)
            assertFalse(returned.isControllerFullyVisible)
            val time = returned.findViewById<TextView>(Media3R.id.exo_position)
            time.screenBounds()
            assertEquals(pausedTime, time.text.toString())
        }
        val returnedProgress = compose.runOnIdle { returned.findViewById<View>(Media3R.id.exo_progress).screenBounds() }
        touch(returnedProgress, listOf(MotionEvent.ACTION_DOWN to 0.25f, MotionEvent.ACTION_UP to 0.25f))
        compose.waitUntil(5_000) { compose.runOnIdle { player.currentPosition in 1_000L..3_000L } }
        compose.runOnIdle { assertFalse(returned.isControllerFullyVisible) }
    }

    @Test fun youtubePlayStaysInlineAndClosingFullscreenReturnsTheSameEmbed() {
        showHtml("""<iframe src="https://www.youtube.com/embed/M7lc1UVf-VE" title="YouTube test"></iframe>""")
        playInline()
        val close = compose.onNodeWithContentDescription(tr("关闭"))
        close.assertDoesNotExist()
        val web = compose.runOnIdle { findView<WebView>(compose.activity.window.decorView)!! }
        compose.onNodeWithText(tr("放大播放")).performClick()
        close.assertIsDisplayed().performClick()
        close.assertDoesNotExist()
        compose.runOnIdle { assertSame(web, findView<WebView>(compose.activity.window.decorView)) }
    }

    private fun playInline() {
        val play = tr("播放")
        // HTML 异步解析，等封面按钮实际进入语义树后再点击。
        compose.waitUntil(10_000) {
            compose.onAllNodesWithContentDescription(play, useUnmergedTree = true)
                .fetchSemanticsNodes().size == 1
        }
        compose.onNodeWithContentDescription(play, useUnmergedTree = true).performClick()
    }

    private fun inlinePlayerView(): PlayerView = compose.runOnIdle {
        checkNotNull(findView<PlayerView>(compose.activity.window.decorView))
    }

    private fun showHtml(html: String) {
        val nav = Navigator()
        compose.setContent {
            MobileGhTheme {
                CompositionLocalProvider(LocalNav provides nav) {
                    HtmlView(html)
                }
            }
        }
    }
}

internal fun View.screenBounds(): Rect = checkNotNull(visibleScreenBounds())

internal fun View.visibleScreenBounds(): Rect? {
    val bounds = Rect()
    if (!isShown || !getLocalVisibleRect(bounds)) return null
    val location = IntArray(2)
    getLocationOnScreen(location)
    bounds.offset(location[0], location[1])
    return bounds
}

internal fun tap(bounds: Rect) = touch(bounds, listOf(
    MotionEvent.ACTION_DOWN to 0.5f,
    MotionEvent.ACTION_UP to 0.5f,
))

private fun touch(bounds: Rect, steps: List<Pair<Int, Float>>, sampleIntervalMs: Long = 0L) {
    val instrumentation = InstrumentationRegistry.getInstrumentation()
    val time = SystemClock.uptimeMillis()
    val y = bounds.exactCenterY()
    for ((index, step) in steps.withIndex()) {
        if (index > 0 && sampleIntervalMs > 0) SystemClock.sleep(sampleIntervalMs)
        val (action, xFraction) = step
        val x = bounds.left + bounds.width() * xFraction
        val event = MotionEvent.obtain(time, SystemClock.uptimeMillis(), action, x, y, 0)
        try {
            instrumentation.sendPointerSync(event)
        } finally {
            event.recycle()
        }
    }
    instrumentation.waitForIdleSync()
}

internal inline fun <reified T : View> findView(root: View): T? = findView(root, T::class.java)

private fun <T : View> findView(root: View, type: Class<T>): T? {
    if (type.isInstance(root)) return type.cast(root)
    if (root is ViewGroup) for (index in 0 until root.childCount) {
        findView(root.getChildAt(index), type)?.let { return it }
    }
    return null
}
