package com.mobilegh.ui

import android.graphics.Bitmap
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import com.mobilegh.R
import com.mobilegh.i18n.tr
import com.mobilegh.nav.LocalEntry
import com.mobilegh.nav.LocalNav
import com.mobilegh.nav.Navigator
import com.mobilegh.ui.components.openWebCodeFont
import com.mobilegh.ui.screens.SettingsScreen
import com.mobilegh.ui.theme.AppFonts
import com.mobilegh.ui.theme.FontSlot
import com.mobilegh.ui.theme.MobileGhTheme
import com.mobilegh.ui.theme.ReaderFonts
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class ReaderFontsDeviceTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun importSurvivesReloadAndBadReplacementLeavesBothFontsIntact() = runBlocking {
        val folder = File(compose.activity.cacheDir, "test-reader-fonts")
        val fonts = ReaderFonts(folder)
        val resources = compose.activity.resources
        try {
            fonts.install(FontSlot.Interface, "Interface.ttf") { resources.openRawResource(R.font.jetbrains_mono_nl_bold) }
            fonts.install(FontSlot.Code, "Editor.ttf") { compose.activity.openWebCodeFont() }
            assertEquals("Editor", fonts.codeFont?.name)
            assertTrue(runCatching { fonts.install(FontSlot.Code, "bogus.ttf") { "invalid".byteInputStream() } }.isFailure)
            val proportional = File("/system/fonts/Roboto-Regular.ttf")
            if (proportional.isFile) {
                assertTrue(runCatching { fonts.install(FontSlot.Code, "body.ttf") { proportional.inputStream() } }.isFailure)
            }
            val restored = ReaderFonts(folder)
            restored.restore()
            assertEquals("Interface", restored.interfaceFont?.name)
            assertEquals("Editor", restored.codeFont?.name)
            restored.reset(FontSlot.Code)
            assertNull(restored.codeFont)
            assertNotNull(restored.interfaceFont)
            restored.reset(FontSlot.Interface)
            assertNull(restored.interfaceFont)
        } finally {
            folder.deleteRecursively()
        }
    }

    @Test fun appearanceHasSeparateFontControlsAndCodePreview() {
        val nav = Navigator()
        try {
            compose.setContent {
                CompositionLocalProvider(LocalNav provides nav, LocalEntry provides nav.root) {
                    MobileGhTheme { SettingsScreen() }
                }
            }
            compose.onNodeWithText(tr("外观与语言")).performScrollTo().performClick()
            compose.onNodeWithText(tr("代码字体")).performScrollTo().assertIsDisplayed()
            compose.onNodeWithText(tr("界面字体")).assertIsDisplayed()
            if (AppFonts.current?.codeFont == null) compose.onNodeWithText("JetBrains Mono").assertIsDisplayed()
            shot("appearance")
            compose.onNodeWithText(tr("代码字体")).performClick()
            compose.onNodeWithText("iiii WWWW", substring = true).assertIsDisplayed()
            compose.onNodeWithText(tr("选择字体文件")).assertIsEnabled()
            shot("code-font")
        } finally {
            compose.runOnUiThread { nav.dispose() }
        }
    }

    private fun shot(name: String) {
        if (InstrumentationRegistry.getArguments().getString("renderShots") != "true") return
        compose.waitForIdle()
        SystemClock.sleep(400)
        val image = checkNotNull(InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot())
        File(compose.activity.cacheDir, "$name.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
        image.recycle()
    }
}
