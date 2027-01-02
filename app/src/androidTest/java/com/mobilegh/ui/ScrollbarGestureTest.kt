package com.mobilegh.ui

import androidx.activity.ComponentActivity
import androidx.compose.animation.core.exponentialDecay
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.ScrollScope
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MonotonicFrameClock
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.mobilegh.data.Session
import com.mobilegh.i18n.tr
import com.mobilegh.ui.components.DAMPED_FLING_FRICTION
import com.mobilegh.ui.components.DAMPED_FLING_VELOCITY_THRESHOLD
import com.mobilegh.ui.components.DampedFlingBehavior
import com.mobilegh.ui.components.ScrollToTopButton
import com.mobilegh.ui.components.ScrollTopTarget
import com.mobilegh.ui.components.ScrollbarDragState
import com.mobilegh.ui.components.ScrollbarLazyColumn
import com.mobilegh.ui.components.horizontalScrollWithBar
import com.mobilegh.ui.theme.MobileGhTheme
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ScrollbarGestureTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val state = LazyListState()
    private val changes = mutableListOf<ScrollbarDragState>()
    private var initialScrollCancelled = false

    private fun showThumb(parent: Modifier = Modifier) {
        compose.setContent {
            MobileGhTheme {
                ScrollbarLazyColumn(
                    parent.size(240.dp).testTag("list"),
                    state = state,
                    onDragStateChange = { changes.add(it) },
                ) {
                    items(100) { Box(Modifier.height(48.dp)) }
                    item { Box(Modifier.height(900.dp)) }
                }
                LaunchedEffect(state) {
                    state.scroll {
                        try {
                            awaitCancellation()
                        } finally {
                            initialScrollCancelled = true
                        }
                    }
                }
            }
        }
        compose.runOnIdle {
            assertTrue(state.isScrollInProgress)
            assertFalse(initialScrollCancelled)
            assertTrue(changes.isEmpty())
        }
    }

    @Test fun consumedMoveCancelsDragAndNextGestureCanGrabAgain() {
        showThumb(Modifier.pointerInput(Unit) {
            awaitPointerEventScope {
                awaitFirstDown(pass = PointerEventPass.Initial)
                awaitPointerEvent(PointerEventPass.Initial).changes.first().consume()
            }
        })
        val list = compose.onNodeWithTag("list")
        list.performTouchInput {
            down(Offset(right - 4f, height * 0.08f))
            moveTo(Offset(right - 4f, centerY))
            up()
        }
        compose.runOnIdle {
            assertEquals(listOf(true, false), changes.map { it.dragging })
            assertEquals(0, state.firstVisibleItemIndex)
        }
        list.performTouchInput {
            down(Offset(right - 4f, height * 0.08f))
            moveTo(Offset(right - 4f, centerY))
            up()
        }
        compose.runOnIdle {
            assertTrue(state.firstVisibleItemIndex in 42..56)
            assertFalse(changes.last().dragging)
        }
    }

    @Test fun secondPointerEndsThumbDragWithoutResumingOnTheRemainingFinger() {
        showThumb()
        val list = compose.onNodeWithTag("list")
        list.performTouchInput {
            down(0, Offset(right - 4f, height * 0.08f))
        }
        compose.runOnIdle {
            assertTrue("grabbing the thumb must cancel the initial scroll", initialScrollCancelled)
            assertEquals(listOf(true), changes.map { it.dragging })
        }
        list.performTouchInput { down(1, center) }
        compose.runOnIdle {
            assertEquals(listOf(true, false), changes.map { it.dragging })
            assertEquals(changes.first().fraction, changes.last().fraction, 0f)
            assertEquals(0, state.firstVisibleItemIndex)
            assertEquals(0, state.firstVisibleItemScrollOffset)
        }
        list.performTouchInput {
            up(1)
            moveTo(0, Offset(right - 4f, centerY))
            up(0)
        }
        compose.runOnIdle {
            assertEquals(2, changes.size)
            assertEquals(0, state.firstVisibleItemIndex)
            assertEquals(0, state.firstVisibleItemScrollOffset)
        }
    }

    @Test fun quickReleaseAtEndReachesUnmeasuredTallLastItemWithoutDuplicateTargets() {
        showThumb()
        compose.onNodeWithTag("list").performTouchInput {
            down(Offset(right - 4f, height * 0.08f))
            moveTo(Offset(right - 4f, centerY))
            moveTo(Offset(right - 4f, bottom))
            moveTo(Offset(right - 12f, bottom))
            up()
        }
        compose.runOnIdle {
            assertFalse(state.canScrollForward)
            assertEquals(100, state.firstVisibleItemIndex)
            assertTrue(state.firstVisibleItemScrollOffset > 0)
            assertEquals(1, changes.count { it.dragging && it.fraction == 1f })
            assertEquals(ScrollbarDragState(false, 1f), changes.last())
        }
    }

    @Test fun idlePersistentThumbAllowsRightEdgeClicksAndDragsWhenDraggedVertically() {
        var rightEdgeClicks = 0
        compose.setContent {
            MobileGhTheme {
                ScrollbarLazyColumn(
                    Modifier.size(240.dp).testTag("list"),
                    state = state,
                    onDragStateChange = { changes.add(it) },
                ) {
                    item {
                        Box(Modifier.fillMaxWidth().height(48.dp)) {
                            Box(
                                Modifier
                                    .align(Alignment.CenterEnd)
                                    .size(48.dp)
                                    .testTag("right-edge-action")
                                    .clickable { rightEdgeClicks++ },
                            )
                        }
                    }
                    items(99) { Box(Modifier.fillMaxWidth().height(48.dp)) }
                }
            }
        }
        compose.runOnIdle {
            assertFalse(state.isScrollInProgress)
            assertTrue(state.canScrollForward)
        }
        compose.onNodeWithTag("right-edge-action").performClick()
        compose.runOnIdle {
            assertEquals(1, rightEdgeClicks)
            assertTrue("tapping a right-edge button must not start scrollbar dragging", changes.isEmpty())
        }
        compose.onNodeWithTag("list").performTouchInput {
            down(Offset(right - 4f, height * 0.08f))
            moveTo(Offset(right - 4f, centerY))
            up()
        }
        compose.runOnIdle {
            assertTrue("dragging idle scrollbar vertically must scroll the list", state.firstVisibleItemIndex in 35..60)
            assertTrue(changes.any { it.dragging })
            assertFalse(changes.last().dragging)
        }
    }

    @Test fun rtlHorizontalThumbStartsOnRightAndDragsToEndOnLeft() {
        val horizontal = ScrollState(0)
        compose.setContent {
            MobileGhTheme {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                    Box(Modifier.size(240.dp, 80.dp).testTag("row").horizontalScrollWithBar(horizontal)) {
                        Box(Modifier.size(960.dp, 80.dp))
                    }
                }
            }
        }
        compose.onNodeWithTag("row").performTouchInput {
            down(Offset(width * 0.9f, bottom - 4f))
            moveTo(Offset(width * 0.1f, bottom - 4f))
            up()
        }
        compose.runOnIdle {
            assertTrue(horizontal.maxValue > 0)
            assertEquals(horizontal.maxValue, horizontal.value)
        }
    }

    @Test fun returnToTopWorksInsideASingleTallItem() {
        val previous = Session.scrollToTopButton
        val target = ScrollTopTarget().apply { list = state }
        try {
            compose.runOnUiThread { Session.chooseScrollToTopButton(true) }
            compose.setContent {
                MobileGhTheme {
                    Box {
                        ScrollbarLazyColumn(Modifier.size(240.dp), state = state) {
                            item { Box(Modifier.height(1200.dp)) }
                        }
                        ScrollToTopButton(target)
                    }
                }
            }
            val button = compose.onNodeWithContentDescription(tr("回到顶部"))
            val page = compose.runOnIdle { state.layoutInfo.viewportSize.height }
            compose.runOnIdle { state.requestScrollToItem(0, page - 1) }
            button.assertDoesNotExist()
            compose.runOnIdle { state.requestScrollToItem(0, page) }
            button.assertIsDisplayed().performClick()
            compose.runOnIdle { assertEquals(0, state.firstVisibleItemScrollOffset) }
            button.assertDoesNotExist()
        } finally {
            compose.runOnUiThread { Session.chooseScrollToTopButton(previous) }
        }
    }

    @Test fun dampedFlingReturnsVelocityOnlyWhenAnEdgeInterruptsMotion() {
        val clock = object : MonotonicFrameClock {
            var time = 0L
            override suspend fun <Result> withFrameNanos(onFrame: (Long) -> Result): Result {
                time += 16_000_000L
                return onFrame(time)
            }
        }
        val behavior = DampedFlingBehavior(
            exponentialDecay(DAMPED_FLING_FRICTION, DAMPED_FLING_VELOCITY_THRESHOLD)
        )
        var atEdge = false
        var distance = 0f
        val scroll = object : ScrollScope {
            override fun scrollBy(pixels: Float): Float {
                if (atEdge) return 0f
                distance += pixels
                return pixels
            }
        }
        runBlocking(clock) {
            with(behavior) {
                assertEquals(0f, scroll.performFling(4000f), 0f)
                assertTrue(distance > 1000f)
                atEdge = true
                val remaining = scroll.performFling(-4000f)
                assertTrue(remaining < -3000f && remaining > -4000f)
            }
        }
    }
}
