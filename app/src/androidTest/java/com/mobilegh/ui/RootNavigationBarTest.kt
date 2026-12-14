package com.mobilegh.ui

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.mobilegh.nav.Navigator
import com.mobilegh.nav.Tab
import com.mobilegh.ui.theme.MobileGhTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RootNavigationBarTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun attachedNavigationShowsAllTabs() = verifyAllTabs(floating = false)

    @Test fun floatingNavigationShowsAllTabsOnNarrowScreen() = verifyAllTabs(floating = true)

    @Test fun rapidTabChangesSlideOnlyTheSelectedPageInBothLayoutDirections() {
        val nav = Navigator()
        val direction = mutableStateOf(LayoutDirection.Ltr)
        val activeTabs = mutableSetOf<Tab>()
        compose.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides direction.value) {
                val tab = nav.tab
                TabPageMotion(tab) {
                    DisposableEffect(tab) {
                        activeTabs.add(tab)
                        onDispose { activeTabs.remove(tab) }
                    }
                    Box(Modifier.width(250.dp), contentAlignment = Alignment.Center) {
                        Text("page-${tab.name}")
                    }
                }
            }
        }
        fun pageLeft(tab: Tab) = compose.onNodeWithText("page-${tab.name}")
            .getUnclippedBoundsInRoot().left.value

        compose.mainClock.autoAdvance = false
        for (layout in LayoutDirection.entries) {
            compose.runOnIdle { direction.value = layout }
            compose.mainClock.advanceTimeByFrame()
            val settled = pageLeft(Tab.Home)
            val sign = if (layout == LayoutDirection.Ltr) 1 else -1

            compose.runOnIdle { nav.select(Tab.Star) }
            compose.mainClock.advanceTimeBy(48)
            assertTrue((pageLeft(Tab.Star) - settled) * sign > 1f)
            compose.runOnIdle { assertEquals(setOf(Tab.Star), activeTabs) }

            compose.runOnIdle { nav.select(Tab.Home) }
            compose.mainClock.advanceTimeBy(48)
            assertTrue((pageLeft(Tab.Home) - settled) * sign < -1f)
            compose.runOnIdle { assertEquals(setOf(Tab.Home), activeTabs) }

            compose.mainClock.advanceTimeBy(300)
            assertEquals(settled, pageLeft(Tab.Home), 0.5f)
            compose.runOnIdle { nav.select(Tab.Home) }
            compose.mainClock.advanceTimeBy(48)
            assertEquals(settled, pageLeft(Tab.Home), 0.5f)
        }
    }

    private fun verifyAllTabs(floating: Boolean) {
        val nav = Navigator()
        compose.setContent {
            MobileGhTheme { Box(Modifier.width(300.dp)) { RootNavigationBar(nav, floating) } }
        }
        for (tab in listOf(Tab.Repos, Tab.Star, Tab.Explore, Tab.Home)) {
            compose.onNodeWithText(tab.title).performClick().assertIsSelected()
            compose.runOnIdle { assertEquals(tab, nav.tab) }
        }
    }
}
