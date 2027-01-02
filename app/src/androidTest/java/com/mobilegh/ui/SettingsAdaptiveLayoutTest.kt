package com.mobilegh.ui

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.mobilegh.R
import com.mobilegh.data.AccentStyle
import com.mobilegh.data.AppLog
import com.mobilegh.data.Session
import com.mobilegh.data.User
import com.mobilegh.data.Net
import androidx.compose.ui.test.onNodeWithContentDescription
import com.mobilegh.nav.LocalEntry
import com.mobilegh.nav.LocalNav
import com.mobilegh.nav.Navigator
import com.mobilegh.nav.Screen
import com.mobilegh.nav.Tab
import com.mobilegh.ui.components.MenuRow
import com.mobilegh.ui.screens.LogsScreen
import com.mobilegh.ui.screens.SettingsScreen
import com.mobilegh.ui.theme.MobileGhTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class SettingsAdaptiveLayoutTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun longSummaryWrapsBelowTitleAtLargeFontSize() {
        val summary = "文件 自动（推荐）  下载 自动（推荐）  自定义镜像 example.org"
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, 1.5f)) {
                MobileGhTheme {
                    Box(Modifier.width(300.dp).testTag("settings-row")) {
                        MenuRow(R.drawable.oc_globe, "网络与加速", value = summary) {}
                    }
                }
            }
        }
        val titleLayouts = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText("网络与加速", useUnmergedTree = true)
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(titleLayouts) }
        assertEquals(1, titleLayouts.single().lineCount)
        val summaryLayouts = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText(summary, useUnmergedTree = true)
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(summaryLayouts) }
        assertTrue(summaryLayouts.single().lineCount > 1)
        assertTrue(!summaryLayouts.single().hasVisualOverflow)
        val title = compose.onNodeWithText("网络与加速", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val value = compose.onNodeWithText(summary, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        assertTrue("Summary must be entirely below the title", value.top >= title.bottom)
        screenshot("settings-row", "settings-large-font.png")
    }

    @Test fun settingsHomeKeepsLongSummariesReadableAndClickable() {
        val nav = Navigator()
        compose.setContent {
            CompositionLocalProvider(LocalNav provides nav, LocalEntry provides nav.root) {
                MobileGhTheme {
                    Box(Modifier.width(320.dp).testTag("settings-home")) { SettingsScreen() }
                }
            }
        }
        compose.onNodeWithText("网络与加速").performScrollTo().assertIsDisplayed()
        screenshot("settings-home", "settings-home-narrow.png")
        compose.onNodeWithText("网络与加速").performClick()
        compose.onNodeWithText("文件与图片").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("下载与克隆").performScrollTo().assertIsDisplayed()
    }

    @Test fun oneAccountMenuAndSingleLogoutConfirmation() {
        org.junit.Assume.assumeTrue(Session.accounts.isEmpty())
        val proxy = Net.apiProxy
        val login = "settings-session-fixture"
        val nav = Navigator()
        LoopbackApi { _, _, _ -> 200 to """{"login":"$login"}""" }.use { server ->
            try {
                compose.runOnUiThread {
                    Net.apiProxy = server.base
                    Session.signIn("fixture", User(login = login))
                }
                compose.setContent {
                    CompositionLocalProvider(LocalNav provides nav, LocalEntry provides nav.root) {
                        MobileGhTheme { SettingsScreen() }
                    }
                }
                compose.onNodeWithContentDescription("更多").performClick()
                compose.onNodeWithText("登录网页版").assertDoesNotExist()
                compose.onNodeWithText("退出此账号").performClick()
                compose.onNodeWithText("退出").performClick()
                compose.waitForIdle()
                assertTrue(Session.accounts.isEmpty() && Session.token == null)
                compose.onNodeWithText("退出登录").assertDoesNotExist()
            } finally {
                compose.runOnUiThread {
                    if (Session.login == login) Session.signOut()
                    Net.apiProxy = proxy
                    nav.dispose()
                }
            }
        }
    }

    @Test fun developerSettingsTogglePersistsAndOpensDiagnostics() {
        val nav = Navigator()
        val original = AppLog.autoCleanup
        val prefs = compose.activity.getSharedPreferences("diagnostics", android.content.Context.MODE_PRIVATE)
        try {
            compose.runOnUiThread { AppLog.changeAutoCleanup(true) }
            compose.setContent {
                CompositionLocalProvider(LocalNav provides nav, LocalEntry provides nav.root) {
                    MobileGhTheme { SettingsScreen() }
                }
            }
            compose.onNodeWithText("开发者设置").performScrollTo().performClick()
            val toggle = compose.onNodeWithText("自动清理日志")
            toggle.assertIsOn().performClick()
            toggle.assertIsOff()
            assertTrue(!prefs.getBoolean("auto_cleanup", true))
            compose.onNodeWithText("重新开启后", substring = true).assertIsDisplayed()
            toggle.performClick().assertIsOn()
            assertTrue(prefs.getBoolean("auto_cleanup", false))
            compose.onNodeWithText("保留最近 ${AppLog.RETAINED_ENTRIES} 条日志", substring = true).assertIsDisplayed()
            compose.onNodeWithText("查看日志").performClick()
            compose.runOnIdle { assertEquals(Screen.Logs, nav.stack.last().screen) }
        } finally {
            compose.runOnUiThread { AppLog.changeAutoCleanup(original) }
        }
    }

    @Test fun logSearchFindsEntriesOutsideTheInMemoryPreview() {
        val marker = "archived-${System.nanoTime()}"
        AppLog.info("test", "old $marker")
        repeat(AppLog.PAGE_SIZE) { index -> AppLog.info("test", "newer $index") }
        AppLog.info("test", "preview ready $marker")
        compose.waitUntil(15_000) { AppLog.entries.any { it.message == "preview ready $marker" } }
        assertTrue(AppLog.entries.none { it.message == "old $marker" })
        val nav = Navigator()
        compose.setContent {
            CompositionLocalProvider(LocalNav provides nav, LocalEntry provides nav.root) {
                MobileGhTheme { LogsScreen() }
            }
        }
        compose.onNodeWithText("筛选日志").performTextInput(marker)
        compose.waitUntil(5_000) { compose.onAllNodesWithText("old $marker").fetchSemanticsNodes().isNotEmpty() }
    }

    @Test fun wideLayoutUsesFullWidthAndReturnsToBottomNavigationInNarrowWindow() {
        val nav = Navigator()
        val wide = mutableStateOf(true)
        var compositions = 0
        compose.setContent {
            MobileGhTheme {
                Box(Modifier.requiredSize(if (wide.value) 1100.dp else 360.dp, 650.dp).testTag("adaptive-frame")) {
                    RootAdaptiveLayout(nav) { rail ->
                        remember { compositions++ }
                        Box(Modifier.fillMaxSize().testTag("content")) {
                            CompositionLocalProvider(LocalNav provides nav, LocalEntry provides nav.root) {
                                SettingsScreen()
                            }
                        }
                        if (!rail) Box(Modifier.align(Alignment.BottomCenter)) { RootNavigationBar(nav) }
                    }
                }
            }
        }
        val density = compose.density
        val wideContent = compose.onNodeWithTag("content").fetchSemanticsNode().boundsInRoot
        assertTrue("The content must extend beyond the old 900dp limit", wideContent.width / density.density > 900f)
        compose.runOnIdle { nav.push(Screen.Repo("octocat", "layout-fixture")) }
        compose.onNodeWithText(Tab.Star.title).performClick()
        compose.runOnIdle {
            assertEquals(Tab.Star, nav.tab)
            assertTrue(nav.stack.isEmpty())
        }
        screenshot("adaptive-frame", "tablet-full-width.png")
        compose.runOnIdle { wide.value = false }
        val narrowContent = compose.onNodeWithTag("content").fetchSemanticsNode().boundsInRoot
        assertEquals(360f, narrowContent.width / density.density, 1f)
        compose.onNodeWithText(Tab.Repos.title).performClick()
        compose.runOnIdle {
            assertEquals(Tab.Repos, nav.tab)
            assertEquals("Changing window size must preserve content state", 1, compositions)
        }
    }

    @Test fun appearanceThemePickerPreviewsLightDarkAndAccent() {
        val theme = Session.themeMode
        val accent = Session.accentStyle
        val nav = Navigator()
        try {
            compose.runOnUiThread {
                Session.setTheme(1)
                Session.chooseAccentStyle(AccentStyle.Default)
            }
            compose.setContent {
                CompositionLocalProvider(LocalNav provides nav, LocalEntry provides nav.root) {
                    MobileGhTheme {
                        Box(Modifier.requiredSize(400.dp, 860.dp).testTag("appearance-frame")) {
                            SettingsScreen()
                        }
                    }
                }
            }
            compose.onNodeWithText("外观与语言").performScrollTo().performClick()
            compose.onNodeWithText("浅色").assertIsSelected()
            compose.onNodeWithContentDescription("默认蓝").assertIsSelected()
            compose.waitForIdle()
            screenshot("appearance-frame", "appearance-light.png")
            compose.onNodeWithText("深色").performClick()
            compose.waitForIdle()
            screenshot("appearance-frame", "appearance-dark.png")
            compose.onNodeWithContentDescription("雾蓝").performClick()
            compose.waitForIdle()
            screenshot("appearance-frame", "appearance-slate.png")
        } finally {
            compose.runOnUiThread {
                Session.setTheme(theme)
                Session.chooseAccentStyle(accent)
                nav.dispose()
            }
        }
    }

    private fun screenshot(tag: String, name: String) {
        val image = compose.onNodeWithTag(tag).captureToImage().asAndroidBitmap()
        val extra = InstrumentationRegistry.getArguments().getString("additionalTestOutputDir")
        val dir = extra?.let { File(it) } ?: compose.activity.getExternalFilesDir(null)
        dir?.mkdirs()
        File(dir, name).outputStream().use {
            image.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
    }
}
