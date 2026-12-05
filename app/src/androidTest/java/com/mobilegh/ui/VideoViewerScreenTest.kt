package com.mobilegh.ui

import android.graphics.Rect
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import androidx.media3.ui.R as Media3R
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.mobilegh.ui.components.VideoViewerContent
import com.mobilegh.ui.theme.MobileGhTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class VideoViewerScreenTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun viewerPlaysOverHttpAndChangesSpeedFromTheSettingsMenu() = withVideoFixture { src ->
        var player: ExoPlayer? = null
        compose.setContent {
            MobileGhTheme {
                VideoViewerContent(
                    src,
                    onPlayer = { player = it },
                )
            }
        }
        // ExoPlayer 只能在主线程访问，所有读取都放到主线程上
        compose.waitUntil(20_000) { onMain { player?.playbackState } == Player.STATE_READY }
        val p = player!!
        assertNull("player error: ${onMain { p.playerError }}", onMain { p.playerError })
        val start = onMain { p.currentPosition }
        compose.waitUntil(5_000) { onMain { p.currentPosition } > start }
        compose.onNodeWithText("2x").assertDoesNotExist()
        val view = onMain { checkNotNull(findView<PlayerView>(compose.activity.window.decorView)) }
        val settings = onMain { view.findViewById<View>(Media3R.id.exo_settings) }
        if (!onMain { view.isControllerFullyVisible }) tap(onMain { view.screenBounds() })
        var settingsBounds: Rect? = null
        compose.waitUntil(3_000) {
            settingsBounds = onMain { settings.visibleScreenBounds() }
            settingsBounds != null
        }
        tap(checkNotNull(settingsBounds))
        tap(popupItemBounds(compose.activity.getString(Media3R.string.exo_controls_playback_speed)))
        tap(popupItemBounds("2x"))
        assertEquals(2f, onMain { p.playbackParameters.speed }, 0.001f)
    }

    private fun popupItemBounds(label: String): Rect {
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        var bounds: Rect? = null
        compose.waitUntil(3_000) {
            val item = automation.rootInActiveWindow?.findAccessibilityNodeInfosByText(label)
                ?.firstOrNull { it.isVisibleToUser && it.text?.toString() == label }
            bounds = item?.let { Rect().also(it::getBoundsInScreen) }
            bounds != null
        }
        return checkNotNull(bounds)
    }

    private fun <T> onMain(block: () -> T): T {
        var result: T? = null
        compose.runOnUiThread { result = block() }
        return result as T
    }
}

internal fun withVideoFixture(block: (String) -> Unit) {
    val assets = InstrumentationRegistry.getInstrumentation().context.assets
    val bytes = assets.open("inline-video.mp4.base64").bufferedReader().use { reader ->
        android.util.Base64.decode(reader.readText(), android.util.Base64.DEFAULT)
    }
    LoopbackApi.media { LoopbackApi.Response(200, "video/mp4", bytes) }.use { server -> block("${server.base}/clip.mp4") }
}
