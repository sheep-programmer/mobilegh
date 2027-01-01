package com.mobilegh.ui

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Text
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.mobilegh.data.Session
import com.mobilegh.nav.LocalEntry
import com.mobilegh.nav.LocalNav
import com.mobilegh.nav.Navigator
import com.mobilegh.nav.Tab
import com.mobilegh.ui.components.Page
import com.mobilegh.ui.theme.MobileGhTheme
import kotlinx.coroutines.launch
import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class FloatingNavigationTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun undoRemainsClickableAboveTheFloatingBar() {
        val nav = Navigator()
        val snack = SnackbarHostState()
        try {
            compose.setContent {
                CompositionLocalProvider(LocalNav provides nav, LocalEntry provides nav.root) {
                    MobileGhTheme {
                        FloatingTabLayout(nav) {
                            Page("Test", snackbar = snack, back = false, showTranslateButton = false) { padding ->
                                Box(Modifier.fillMaxSize().padding(padding))
                            }
                        }
                    }
                }
            }
            compose.runOnIdle { nav.root.scope.launch { snack.showSnackbar("Saved", "Undo") } }
            compose.waitUntil(5_000) { compose.onNodeWithText("Undo").isDisplayed() }
            val action = compose.onNodeWithText("Undo")
            val bar = compose.onNodeWithTag("floating-navigation")
            assertTrue(action.fetchSemanticsNode().boundsInRoot.bottom < bar.fetchSemanticsNode().boundsInRoot.top)
            action.performTouchInput { click() }
            compose.runOnIdle { assertNull(snack.currentSnackbarData) }
        } finally {
            compose.runOnIdle { nav.dispose() }
        }
    }

    @Test fun scrollingRevealsContentBelowGlassAndLastItemCanClearTheBar() {
        val nav = Navigator()
        val old = Session.themeMode
        var clicked = -1
        try {
            compose.setContent {
                CompositionLocalProvider(LocalNav provides nav, LocalEntry provides nav.root) {
                    MobileGhTheme {
                        FloatingTabLayout(nav) {
                            LazyColumn(Modifier.fillMaxSize().testTag("feed"), contentPadding = PaddingValues(8.dp).aboveNavigation()) {
                                items(48) { index ->
                                    Box(Modifier.fillMaxWidth().height(180.dp).padding(vertical = 4.dp)
                                        .background(if (index % 2 == 0) Color(0xffe54855) else Color(0xff126ac4))
                                        .testTag("row-$index").clickable { clicked = index }.padding(12.dp)) {
                                        Text("Item $index", color = Color.White)
                                    }
                                }
                            }
                        }
                    }
                }
            }
            val bar = compose.onNodeWithTag("floating-navigation")
            val feed = compose.onNodeWithTag("feed")
            fun shade(): Int {
                val pixels = bar.captureToImage().asAndroidBitmap()
                val pixel = pixels.getPixel(pixels.width / 2, pixels.height / 2)
                return android.graphics.Color.red(pixel) - android.graphics.Color.blue(pixel)
            }
            for (mode in listOf(1, 2)) {
                compose.runOnIdle { Session.setTheme(mode) }
                feed.performScrollToIndex(0)
                compose.waitForIdle()
                val first = shade()
                feed.performScrollToIndex(1)
                compose.waitForIdle()
                val second = shade()
                assertTrue("Glass did not follow scrolling: $first / $second", kotlin.math.abs(first - second) > 10)
                val screen = compose.onRoot().captureToImage().asAndroidBitmap()
                val bounds = bar.fetchSemanticsNode().boundsInRoot
                assertTrue(bounds.left > 0 && bounds.right < screen.width && bounds.bottom + 4 < screen.height)
                val below = screen.getPixel(screen.width / 2, bounds.bottom.toInt() + 4)
                assertTrue(kotlin.math.abs(android.graphics.Color.red(below) - android.graphics.Color.blue(below)) > 60)
                if (InstrumentationRegistry.getArguments().getString("screenshots") == "true") {
                    File(compose.activity.cacheDir, "floating-$mode.png").outputStream().use {
                        screen.compress(Bitmap.CompressFormat.PNG, 100, it)
                    }
                }
            }
            compose.onNodeWithText(Tab.Star.title).performTouchInput { click() }
            compose.runOnIdle { assertEquals(Tab.Star, nav.tab); assertEquals(-1, clicked) }
            feed.performScrollToIndex(47)
            val last = compose.onNodeWithTag("row-47")
            assertTrue(last.fetchSemanticsNode().boundsInRoot.bottom <= bar.fetchSemanticsNode().boundsInRoot.top)
            last.performTouchInput { click() }
            compose.runOnIdle { assertEquals(47, clicked) }
        } finally {
            compose.runOnIdle { Session.setTheme(old); nav.dispose() }
        }
    }
}
