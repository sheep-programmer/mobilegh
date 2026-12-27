package com.mobilegh.ui

import androidx.activity.ComponentActivity
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.mobilegh.data.Net
import com.mobilegh.i18n.tr
import com.mobilegh.nav.LocalEntry
import com.mobilegh.nav.LocalNav
import com.mobilegh.nav.Navigator
import com.mobilegh.nav.Screen
import com.mobilegh.ui.components.ReadmeChunkZoomBox
import com.mobilegh.ui.components.ReadmeZoomState
import com.mobilegh.ui.components.RefreshBox
import com.mobilegh.ui.components.ScrollbarLazyColumn
import com.mobilegh.ui.components.horizontalScrollWithBar
import com.mobilegh.ui.components.markdownPan
import com.mobilegh.ui.components.readmeZoomViewport
import com.mobilegh.ui.screens.FileViewScreen
import com.mobilegh.ui.theme.MobileGhTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MarkdownFileZoomTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private fun SemanticsNodeInteraction.zoomIn() = performTouchInput {
        val span = Offset(width * 0.1f, 0f)
        pinch(
            start0 = center - span, start1 = center + span,
            end0 = center - span * 3.5f, end1 = center + span * 3.5f,
        )
    }

    @Test fun pinchAndResetKeepTheParagraphWhileHorizontalAndVerticalDragsStaySeparate() {
        val initial = with(compose.density) { 322.dp.roundToPx() }
        val list = LazyListState(0, initial)
        val zoom = ReadmeZoomState(list)
        var refreshes = 0
        compose.setContent {
            MobileGhTheme {
                RefreshBox(false, { refreshes++ }, Modifier.size(300.dp, 200.dp), null) {
                    ScrollbarLazyColumn(Modifier.fillMaxSize().testTag("preview").readmeZoomViewport(zoom, panOnDown = false), state = list) {
                        item(key = "page") {
                            ReadmeChunkZoomBox(zoom, "page", Modifier.padding(top = 12.dp)) {
                                Column(Modifier.markdownPan(zoom)) {
                                    Box(Modifier.fillMaxWidth().height(400.dp))
                                    Box(Modifier.fillMaxWidth().height(20.dp).background(Color.Red))
                                    Box(Modifier.fillMaxWidth().height(800.dp))
                                }
                            }
                        }
                    }
                }
            }
        }
        val preview = compose.onNodeWithTag("preview")
        fun checkCenter() {
            val pixels = preview.captureToImage().toPixelMap()
            assertEquals(Color.Red, pixels[pixels.width / 2, pixels.height / 2])
        }
        checkCenter()
        preview.zoomIn()
        checkCenter()
        val shift = compose.runOnIdle { zoom.shift }
        val offset = compose.runOnIdle { list.firstVisibleItemScrollOffset }
        assertTrue(zoom.scale > 2f && shift < 0f)
        preview.performTouchInput {
            swipe(Offset(width * 0.75f, centerY), Offset(width * 0.2f, centerY + height * 0.08f), 400)
        }
        compose.runOnIdle {
            assertTrue(zoom.shift < shift && zoom.shift >= 1f - zoom.scale)
            assertEquals(offset, list.firstVisibleItemScrollOffset)
            zoom.reset()
        }
        checkCenter()
        compose.runOnIdle {
            assertEquals(0f, zoom.shift, 0f)
            assertEquals(initial.toFloat(), list.firstVisibleItemScrollOffset.toFloat(), 2f)
        }
        preview.zoomIn()
        val beforeScroll = compose.runOnIdle { zoom.shift }
        preview.performTouchInput { swipeUp() }
        compose.runOnIdle {
            assertTrue(list.firstVisibleItemScrollOffset > offset)
            assertEquals(beforeScroll, zoom.shift, 0f)
            assertEquals(0, refreshes)
        }
    }

    @Test fun wideTableCanScrollInsideTheZoomedPage() {
        val zoom = ReadmeZoomState(LazyListState(), scale = 2f, shift = -0.5f)
        val table = ScrollState(0)
        compose.setContent {
            MobileGhTheme {
                ScrollbarLazyColumn(Modifier.size(300.dp, 200.dp).testTag("preview").readmeZoomViewport(zoom, panOnDown = false), state = zoom.list) {
                    item(key = "table") {
                        ReadmeChunkZoomBox(zoom, "table") {
                            Box(Modifier.fillMaxWidth().markdownPan(zoom).horizontalScrollWithBar(table)) {
                                Box(Modifier.size(1200.dp, 200.dp))
                            }
                        }
                    }
                }
            }
        }
        compose.onNodeWithTag("preview").performTouchInput {
            swipe(Offset(width * 0.75f, centerY), Offset(width * 0.25f, centerY), 500)
        }
        compose.runOnIdle {
            assertTrue(table.value > 0)
            assertEquals(-0.5f, zoom.shift, 0.001f)
        }
    }

    @Test fun sourceSearchAndOtherFilesDoNotInheritThePreviewTransform() {
        val nav = Navigator()
        val originalProxy = Net.apiProxy
        val guide = Screen.FileView("octo", "zoom", "Guide.md", "main")
        var current by mutableStateOf(guide)
        val root = "/repos/octo/zoom"
        LoopbackApi { _, path, _ ->
            when {
                path == root -> 200 to """{"name":"zoom","private":true,"owner":{"login":"octo"}}"""
                path.startsWith("$root/contents/") -> 200 to buildString {
                    append("<p>${path.substringAfterLast('/')}</p>")
                    append("<p><a href='#destination'>Go to section</a></p>")
                    repeat(96) { append("<p>Paragraph $it</p>") }
                    append("<blockquote><p>Before title</p><h2 id='destination'>Destination title</h2></blockquote>")
                    repeat(48) { append("<p>More text $it</p>") }
                }
                else -> 404 to "{}"
            }
        }.use { server ->
            try {
                compose.runOnUiThread {
                    Net.apiProxy = server.base
                    nav.push(guide)
                }
                compose.setContent {
                    CompositionLocalProvider(LocalNav provides nav, LocalEntry provides nav.top) {
                        MobileGhTheme { FileViewScreen(current.owner, current.name, current.path, current.ref) }
                    }
                }
                fun awaitPreview() {
                    val label = "${current.path}?ref=${current.ref}"
                    compose.waitUntil(10_000) { compose.onNodeWithText(label).isDisplayed() }
                }
                awaitPreview()
                val reset = compose.onNodeWithText(tr("还原"), substring = true)
                val link = compose.onNodeWithText("Go to section")
                link.zoomIn()
                reset.assertIsDisplayed()
                link.performTouchInput { click() }
                val title = compose.onNodeWithText("Destination title")
                compose.waitUntil(10_000) { title.isDisplayed() }
                val originalBounds = title.fetchSemanticsNode().boundsInRoot
                fun checkRestored() {
                    reset.assertIsDisplayed()
                    val restored = title.fetchSemanticsNode().boundsInRoot
                    assertEquals(originalBounds.top, restored.top, 1f)
                    assertEquals(originalBounds.left, restored.left, 1f)
                    assertEquals(originalBounds.height, restored.height, 1f)
                }
                for (action in listOf(tr("查看 Markdown 源码"), tr("在文件内搜索"))) {
                    compose.onNodeWithContentDescription(action).performClick()
                    reset.assertDoesNotExist()
                    compose.onNodeWithContentDescription(tr("查看 Markdown 预览")).performClick()
                    checkRestored()
                }
                for (next in listOf(guide.copy(path = "Notes.markdown"), guide.copy(ref = "dev"))) {
                    compose.runOnIdle { current = next }
                    awaitPreview()
                    reset.assertDoesNotExist()
                }
                compose.runOnIdle { current = guide }
                checkRestored()
                reset.performClick()
                reset.assertDoesNotExist()
            } finally {
                compose.runOnUiThread {
                    nav.dispose()
                    Net.apiProxy = originalProxy
                }
            }
        }
    }
}
