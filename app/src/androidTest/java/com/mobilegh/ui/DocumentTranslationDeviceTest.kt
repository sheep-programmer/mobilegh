package com.mobilegh.ui

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.mobilegh.data.Session
import com.mobilegh.data.TranslationDisplayMode
import com.mobilegh.data.TranslationEngine
import com.mobilegh.i18n.AppLanguage
import com.mobilegh.i18n.I18n
import com.mobilegh.nav.LocalEntry
import com.mobilegh.nav.LocalNav
import com.mobilegh.nav.Navigator
import com.mobilegh.ui.components.Page
import com.mobilegh.ui.screens.SettingsScreen
import com.mobilegh.ui.theme.MobileGhTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DocumentTranslationDeviceTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val prefs get() = InstrumentationRegistry.getInstrumentation().targetContext
        .getSharedPreferences("session", android.content.Context.MODE_PRIVATE)
    private var oldAuto = false

    @org.junit.Before fun rememberSetting() { oldAuto = prefs.getBoolean("translate_documents", false) }

    @org.junit.After fun restoreSetting() {
        compose.runOnUiThread { Session.chooseDocumentTranslation(oldAuto) }
    }

    @Test fun nativeTranslationSettingsToggleWorksImmediatelyWithoutInstallingPlugin() {
        val previousLanguage = I18n.choice
        val nav = Navigator()
        try {
            compose.runOnUiThread {
                I18n.select(AppLanguage.Chinese)
                Session.disableDocumentTranslation()
            }
            compose.setContent {
                CompositionLocalProvider(LocalNav provides nav, LocalEntry provides nav.root) {
                    MobileGhTheme { SettingsScreen() }
                }
            }
            compose.onNodeWithText("翻译").performScrollTo().performClick()
            compose.onNodeWithText("开启全局翻译").performScrollTo().performClick()
            compose.runOnIdle {
                assertTrue("Native global translation should enable immediately", Session.translateDocuments)
            }
        } finally {
            compose.runOnUiThread {
                nav.dispose()
                Session.chooseDocumentTranslation(oldAuto)
                I18n.select(previousLanguage)
            }
        }
    }

    @Test fun repoTopRightTranslateButtonTogglesGlobalBilingualAndOpensQuickMenu() {
        val previousLanguage = I18n.choice
        val nav = Navigator()
        val repoEntry = com.mobilegh.nav.Entry(com.mobilegh.nav.Screen.Repo("o", "r"))
        try {
            compose.runOnUiThread {
                I18n.select(AppLanguage.Chinese)
                Session.disableDocumentTranslation()
                TranslationEngine.selectDefaultDisplayMode(TranslationDisplayMode.Bilingual)
            }
            compose.setContent {
                CompositionLocalProvider(LocalNav provides nav, LocalEntry provides repoEntry) {
                    MobileGhTheme {
                        Page("README") { pad -> Text("Original content", Modifier.padding(pad)) }
                    }
                }
            }
            // 关闭态单击一次立即按默认样式开启全局翻译并同步展开菜单
            compose.onNodeWithContentDescription("双语翻译").performClick()
            compose.runOnIdle { assertTrue("Clicking translate from Off should auto-enable global translation", Session.translateDocuments) }
            // 菜单已同步展开，可直接切到「仅显示译文」
            compose.onNodeWithText("仅显示译文").performClick()
            compose.onNodeWithContentDescription("仅译文中").performClick()
            compose.onNodeWithText("显示原文").performClick()
            compose.onNodeWithContentDescription("双语翻译").assertExists()
            compose.runOnIdle { assertTrue("Turning off should disable global translation", !Session.translateDocuments) }
        } finally {
            compose.runOnUiThread {
                repoEntry.dispose()
                nav.dispose()
                Session.chooseDocumentTranslation(oldAuto)
                I18n.select(previousLanguage)
            }
        }
    }

    @Test fun nonRepoTopRightTranslateButtonOpensGlobalSettingsAndSyncs() {
        val previousLanguage = I18n.choice
        val nav = Navigator()
        try {
            compose.runOnUiThread {
                I18n.select(AppLanguage.Chinese)
                Session.disableDocumentTranslation()
                TranslationEngine.selectDefaultDisplayMode(TranslationDisplayMode.Bilingual)
            }
            compose.setContent {
                CompositionLocalProvider(LocalNav provides nav, LocalEntry provides nav.root) {
                    MobileGhTheme {
                        Page("首页", back = false) { pad -> Text("Home content", Modifier.padding(pad)) }
                    }
                }
            }
            compose.onNodeWithContentDescription("翻译设置").performClick()
            compose.onNodeWithText("开启全局翻译").performClick()
            compose.onNodeWithText("完成").performClick()
            compose.runOnIdle { assertTrue("Enabling from Home settings should sync globally", Session.translateDocuments) }
            compose.onNodeWithContentDescription("双语对照中 · 翻译设置").assertExists()
        } finally {
            compose.runOnUiThread {
                nav.dispose()
                Session.chooseDocumentTranslation(oldAuto)
                I18n.select(previousLanguage)
            }
        }
    }
}
