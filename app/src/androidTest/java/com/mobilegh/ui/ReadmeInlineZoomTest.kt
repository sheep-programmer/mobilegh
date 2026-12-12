package com.mobilegh.ui

import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.mobilegh.ui.components.ReadmeInlineZoomBox
import com.mobilegh.ui.components.ReadmeChunkZoomBox
import com.mobilegh.ui.components.ReadmeZoomState
import com.mobilegh.ui.components.ReadmeZoomResetPill
import com.mobilegh.ui.components.readmeZoomViewport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ReadmeInlineZoomTest {
    @get:Rule
    val composeTestRule = createAndroidComposeRule<ComponentActivity>()

    @Test fun pinchKeepsTheParagraphUnderTheFingersAndLeavesTheBottomReachable() {
        val state = LazyListState()
        val zoom = ReadmeZoomState(state)
        composeTestRule.setContent {
            LazyColumn(Modifier.size(250.dp, 200.dp).testTag("viewport").readmeZoomViewport(zoom), state = state) {
                item(key = "document") {
                    ReadmeChunkZoomBox(zoom, "document") {
                        Column {
                            Box(Modifier.fillMaxWidth().height(80.dp).background(Color.White))
                            Box(Modifier.fillMaxWidth().height(40.dp).background(Color.Red))
                            Box(Modifier.fillMaxWidth().height(240.dp).background(Color.White))
                            Box(Modifier.fillMaxWidth().height(40.dp).background(Color.Blue))
                        }
                    }
                }
            }
        }
        val viewport = composeTestRule.onNodeWithTag("viewport")
        viewport.performTouchInput {
            val distance = Offset(width * 0.1f, 0f)
            pinch(
                start0 = center - distance, start1 = center + distance,
                end0 = center - distance * 3f, end1 = center + distance * 3f,
            )
        }
        composeTestRule.waitForIdle()
        assertTrue(zoom.scale > 2f)
        val focused = viewport.captureToImage().toPixelMap()
        assertEquals(Color.Red, focused[focused.width / 2, focused.height / 2])
        composeTestRule.runOnIdle { state.requestScrollToItem(0, 10_000) }
        composeTestRule.waitForIdle()
        val bottom = viewport.captureToImage().toPixelMap()
        assertEquals(Color.Blue, bottom[bottom.width / 2, bottom.height - 10])
    }

    @Test fun pinchAcrossSectionsTracksTheRightHandThumbnailAndReturnsToIt() {
        val state = LazyListState()
        val zoom = ReadmeZoomState(state)
        var clicks = 0
        composeTestRule.setContent {
            LazyColumn(Modifier.size(300.dp).testTag("viewport").readmeZoomViewport(zoom), state = state) {
                item(key = "intro") {
                    ReadmeChunkZoomBox(zoom, "intro") {
                        Box(Modifier.fillMaxWidth().height(130.dp).background(Color.White))
                    }
                }
                item(key = "table") {
                    ReadmeChunkZoomBox(zoom, "table", Modifier.padding(horizontal = 16.dp)) {
                        Box(Modifier.fillMaxWidth().height(480.dp).background(Color.Black)) {
                            Box(Modifier.offset(188.dp, 14.dp).size(12.dp).background(Color.Green).clickable { clicks++ })
                        }
                    }
                }
            }
        }
        val viewport = composeTestRule.onNodeWithTag("viewport")
        fun checkFocus(horizontal: Float, vertical: Float) {
            val pixels = viewport.captureToImage().toPixelMap()
            assertEquals(Color.Green, pixels[(pixels.width * horizontal).toInt(), (pixels.height * vertical).toInt()])
        }
        checkFocus(0.7f, 0.5f)
        viewport.performTouchInput {
            val start = Offset(width * 0.7f, centerY)
            val end = Offset(width * 0.65f, height * 0.55f)
            val span = Offset(0f, height * 0.11f)
            pinch(start0 = start - span, start1 = start + span, end0 = end - span * 3.5f, end1 = end + span * 3.5f)
        }
        composeTestRule.waitForIdle()
        assertTrue(zoom.scale in 2f..3f)
        checkFocus(0.65f, 0.55f)
        viewport.performTouchInput {
            val start = Offset(width * 0.65f, height * 0.55f)
            val span = Offset(0f, height * 0.11f)
            pinch(start0 = start - span * 3.5f, start1 = start + span * 3.5f, end0 = start - span, end1 = start + span)
        }
        composeTestRule.waitForIdle()
        assertEquals(1f, zoom.scale, 0.01f)
        checkFocus(0.7f, 0.5f)
        assertEquals(0, clicks)
        viewport.performTouchInput { click(Offset(width * 0.7f, centerY)) }
        composeTestRule.runOnIdle { assertEquals(1, clicks) }
    }

    @Test fun tinyPinchDoesNotZoomAndResetPreservesTheScrolledParagraph() {
        val state = LazyListState(0, 0)
        val zoom = ReadmeZoomState(state)
        composeTestRule.setContent {
            LazyColumn(Modifier.size(260.dp, 200.dp).testTag("viewport").readmeZoomViewport(zoom), state = state) {
                item(key = "profile") {
                    Column {
                        Box(Modifier.height(64.dp))
                        ReadmeChunkZoomBox(zoom, "profile", Modifier.padding(14.dp)) {
                            Column {
                                Box(Modifier.fillMaxWidth().height(400.dp).background(Color.White))
                                Box(Modifier.fillMaxWidth().height(8.dp).background(Color.Red))
                                Box(Modifier.fillMaxWidth().height(400.dp).background(Color.White))
                            }
                        }
                    }
                }
            }
        }
        val viewport = composeTestRule.onNodeWithTag("viewport")
        val scroll = with(composeTestRule.density) { 382.dp.roundToPx() }
        composeTestRule.runOnIdle { state.requestScrollToItem(0, scroll) }
        fun checkCenter() {
            val pixels = viewport.captureToImage().toPixelMap()
            assertEquals(Color.Red, pixels[pixels.width / 2, pixels.height / 2])
        }
        checkCenter()
        viewport.performTouchInput {
            val span = Offset(width * 0.15f, 0f)
            pinch(start0 = center - span, start1 = center + span, end0 = center - span * 1.03f, end1 = center + span * 1.03f)
        }
        composeTestRule.runOnIdle { assertEquals(1f, zoom.scale, 0f) }
        repeat(2) {
            viewport.performTouchInput {
                val span = Offset(width * 0.1f, 0f)
                pinch(start0 = center - span, start1 = center + span, end0 = center - span * 3f, end1 = center + span * 3f)
            }
            checkCenter()
        }
        composeTestRule.runOnIdle {
            assertTrue(zoom.scale > 3f)
            zoom.reset()
        }
        checkCenter()
        composeTestRule.runOnIdle { assertEquals(scroll.toFloat(), state.firstVisibleItemScrollOffset.toFloat(), 2f) }
    }

    @Test
    fun testPinchToZoomAndReset() {
        var scale by mutableFloatStateOf(1.0f)
        var offset by mutableStateOf(Offset.Zero)

        composeTestRule.setContent {
            Box(Modifier.fillMaxSize()) {
                ReadmeInlineZoomBox(
                    scale = scale,
                    offset = offset,
                    onTransform = { s, o ->
                        scale = s
                        offset = o
                    },
                    modifier = Modifier.size(300.dp).testTag("zoom_box"),
                ) {
                    Text("Sample Readme Content")
                }
                ReadmeZoomResetPill(
                    scale = scale,
                    onReset = {
                        scale = 1.0f
                        offset = Offset.Zero
                    },
                    modifier = Modifier.testTag("reset_pill"),
                )
            }
        }

        // Initially at scale 1.0, reset pill should NOT be displayed
        composeTestRule.onNodeWithTag("reset_pill").assertDoesNotExist()

        // Perform pinch zoom
        composeTestRule.onNodeWithTag("zoom_box").performTouchInput {
            pinch(
                start0 = Offset(centerX - 20f, centerY),
                end0 = Offset(centerX - 100f, centerY),
                start1 = Offset(centerX + 20f, centerY),
                end1 = Offset(centerX + 100f, centerY),
            )
        }

        composeTestRule.waitForIdle()

        // Scale should now be > 1.05f
        assertTrue("Expected scale > 1.05f, got $scale", scale > 1.05f)

        // Reset pill should now be visible
        composeTestRule.onNodeWithTag("reset_pill").assertIsDisplayed()

        // Clicking reset pill should reset scale back to 1.0f
        composeTestRule.onNodeWithTag("reset_pill").performClick()
        composeTestRule.waitForIdle()

        assertEquals(1.0f, scale, 0.001f)
        assertEquals(Offset.Zero, offset)

        // Reset pill should disappear after reset
        composeTestRule.onNodeWithTag("reset_pill").assertDoesNotExist()
    }
}
