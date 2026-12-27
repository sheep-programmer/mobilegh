package com.mobilegh.ui

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.mobilegh.data.Session
import com.mobilegh.data.TranslationDisplayMode
import com.mobilegh.data.TranslationEngine
import com.mobilegh.data.TranslationProviderKind
import com.mobilegh.i18n.AppLanguage
import com.mobilegh.i18n.I18n
import com.mobilegh.nav.Entry
import com.mobilegh.nav.LocalEntry
import com.mobilegh.nav.LocalNav
import com.mobilegh.nav.Navigator
import com.mobilegh.nav.Screen
import com.mobilegh.ui.components.HtmlView
import com.mobilegh.ui.components.MdText
import com.mobilegh.ui.components.OcButton
import com.mobilegh.ui.components.Page
import com.mobilegh.ui.components.TranslatableText
import com.mobilegh.ui.screens.SettingsScreen
import com.mobilegh.ui.screens.TranslationSettingsScreen
import com.mobilegh.ui.theme.MobileGhTheme
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

@RunWith(AndroidJUnit4::class)
class DocumentTranslationDeviceTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val nav = Navigator()
    private val repo = Entry(Screen.Repo("octocat", "demo"))
    private val button get() = compose.onNodeWithTag("translation-topbar-button")
    private val requests = AtomicInteger()
    private val oldLanguage = I18n.choice
    private val oldAuto = Session.translateDocuments
    private val oldTarget = TranslationEngine.targetLanguage
    private val oldMode = TranslationEngine.defaultDisplayMode
    private val oldProvider = TranslationEngine.provider
    private val oldTopBar = TranslationEngine.topBarButtonEnabled
    private val oldHttp = TranslationEngine.httpOverride
    private var reply: () -> String = { """["打开项目设置。"]""" }

    @Before fun setUp() {
        TranslationEngine.httpOverride = OkHttpClient.Builder().addInterceptor { chain ->
            requests.incrementAndGet()
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(200).message("OK").body(reply().toResponseBody()).build()
        }.build()
        compose.runOnUiThread {
            I18n.select(AppLanguage.Chinese)
            Session.disableDocumentTranslation()
            TranslationEngine.chooseTopBarButtonEnabled(true)
            TranslationEngine.selectProvider(TranslationProviderKind.Google)
            TranslationEngine.selectDefaultDisplayMode(TranslationDisplayMode.Bilingual)
            TranslationEngine.selectTargetLanguage("auto")
            TranslationEngine.invalidateCaches()
        }
    }

    @After fun restoreSetting() {
        compose.runOnUiThread {
            repo.dispose()
            nav.dispose()
            Session.chooseDocumentTranslation(oldAuto)
            TranslationEngine.selectTargetLanguage(oldTarget)
            TranslationEngine.selectDefaultDisplayMode(oldMode)
            TranslationEngine.selectProvider(oldProvider)
            TranslationEngine.chooseTopBarButtonEnabled(oldTopBar)
            TranslationEngine.invalidateCaches()
            I18n.select(oldLanguage)
            TranslationEngine.httpOverride = oldHttp
        }
    }

    private fun showPage(entry: Entry = repo, content: @Composable () -> Unit) {
        compose.setContent {
            CompositionLocalProvider(LocalNav provides nav, LocalEntry provides entry) {
                MobileGhTheme {
                    if (nav.top.screen is Screen.TranslationSettings) {
                        TranslationSettingsScreen()
                    } else {
                        Page("README.md", subtitle = "octocat/demo", actions = {
                            OcButton(com.mobilegh.R.drawable.oc_kebab_horizontal, {})
                        }) { pad ->
                            Column(Modifier.padding(pad).verticalScroll(rememberScrollState())) { content() }
                        }
                    }
                }
            }
        }
    }

    private fun awaitText(text: String) {
        compose.waitUntil(20_000) { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText(text).assertIsDisplayed()
    }

    private fun screenshot(name: String) {
        if (InstrumentationRegistry.getArguments().getString("translationShots") != "true") return
        val image = compose.onRoot().captureToImage().asAndroidBitmap()
        File(compose.activity.cacheDir, "$name.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun nativeTranslationSettingsToggleWorksImmediatelyWithoutInstallingPlugin() {
        compose.setContent {
            CompositionLocalProvider(LocalNav provides nav, LocalEntry provides nav.root) {
                MobileGhTheme { SettingsScreen() }
            }
        }
        compose.onNodeWithText("翻译").performScrollTo().performClick()
        compose.onNodeWithText("开启全局翻译").performScrollTo().performClick()
        compose.runOnIdle { assertTrue(Session.translateDocuments) }
    }

    @Test fun repoButtonOnlyHighlightsRealTranslationsAndReturnsToOriginal() {
        val release = CountDownLatch(1)
        reply = {
            release.await(30, TimeUnit.SECONDS)
            """["打开项目设置。"]"""
        }
        showPage { HtmlView("<p>Open the project settings.</p><p>这里已经是中文。</p>") }
        awaitText("Open the project settings.")
        button.assertIsNotSelected().performClick()
        compose.onNodeWithText("仅显示译文").performClick()
        try {
            compose.waitUntil(20_000) { requests.get() == 1 }
            button.assertIsNotSelected()
            compose.onNodeWithText("Open the project settings.").assertIsDisplayed()
            screenshot("original")
        } finally {
            release.countDown()
        }
        awaitText("打开项目设置。")
        compose.onNodeWithText("Open the project settings.").assertDoesNotExist()
        compose.onNodeWithText("这里已经是中文。").assertIsDisplayed()
        compose.onNodeWithText("译").assertDoesNotExist()
        button.assertIsSelected()
        screenshot("translated")
        compose.onNodeWithContentDescription("仅译文中").performClick()
        compose.onNodeWithText("双语对照").performClick()
        awaitText("打开项目设置。")
        compose.onNodeWithText("Open the project settings.").assertIsDisplayed()
        compose.onNodeWithText("双").assertDoesNotExist()
        button.assertIsSelected()
        screenshot("bilingual")
        compose.onNodeWithContentDescription("双语对照中").performClick()
        compose.onNodeWithText("显示原文").performClick()
        button.assertIsNotSelected()
        compose.onNodeWithText("打开项目设置。").assertDoesNotExist()
        compose.runOnIdle { assertFalse(Session.translateDocuments) }
        assertEquals(1, requests.get())
    }

    @Test fun sameLanguageAndCodeDoNotTranslateAndChangingTargetClearsHighlight() {
        val text = mutableStateOf("原文就是中文")
        compose.runOnUiThread { TranslationEngine.setGlobalDisplayMode(TranslationDisplayMode.Translated) }
        showPage {
            TranslatableText(text.value)
            HtmlView("<pre><code>git status</code></pre>")
        }
        awaitText("原文就是中文")
        button.assertIsNotSelected()
        compose.runOnIdle { text.value = "Open the project settings." }
        awaitText("打开项目设置。")
        button.assertIsSelected().performClick()
        compose.onNodeWithText("EN").performClick()
        awaitText("Open the project settings.")
        button.assertIsNotSelected()
        compose.onNodeWithText("打开项目设置。").assertDoesNotExist()
        assertEquals(1, requests.get())
    }

    @Test fun failedRequestDoesNotHighlightAndRetryCanSucceed() {
        reply = { if (requests.get() == 1) "[]" else """["打开项目设置。"]""" }
        compose.runOnUiThread { Session.enableDocumentTranslation() }
        showPage { HtmlView("<p>Open the project settings.</p>") }
        awaitText("重试")
        button.assertIsNotSelected()
        compose.onNodeWithText("重试").performClick()
        awaitText("打开项目设置。")
        button.assertIsSelected()
    }

    @Test fun replacingDocumentDropsHighlightUntilCachedTranslationIsShownAgain() {
        val html = mutableStateOf("<p>Open the project settings.</p>")
        compose.runOnUiThread { TranslationEngine.setGlobalDisplayMode(TranslationDisplayMode.Translated) }
        showPage { HtmlView(html.value) }
        awaitText("打开项目设置。")
        button.assertIsSelected()
        compose.runOnIdle { html.value = "<p>这里已经是中文。</p>" }
        awaitText("这里已经是中文。")
        button.assertIsNotSelected()
        compose.runOnIdle { html.value = "<p>Open the project settings.</p>" }
        awaitText("打开项目设置。")
        button.assertIsSelected()
        assertEquals(1, requests.get())
    }

    @Test fun onlyVisibleInlineTranslationsCountIncludingAfterScrolling() {
        compose.runOnUiThread { Session.enableDocumentTranslation() }
        showPage {
            MdText("Open the project settings.")
            Spacer(Modifier.height(1600.dp))
            Text("页面底部")
        }
        awaitText("打开项目设置。")
        button.assertIsSelected()
        compose.onNodeWithText("页面底部").performScrollTo()
        button.assertIsNotSelected()
        compose.onNodeWithText("打开项目设置。").performScrollTo()
        button.assertIsSelected()
    }

    @Test fun nonRepoSettingsOnlyHighlightWhenTranslatedContentAppears() {
        val text = mutableStateOf("原文就是中文")
        showPage(nav.root) { TranslatableText(text.value) }
        compose.onNodeWithContentDescription("翻译设置").performClick()
        compose.onNodeWithText("开启全局翻译").performClick()
        compose.runOnIdle {
            assertTrue(Session.translateDocuments)
            nav.pop()
        }
        button.assertIsNotSelected()
        compose.runOnIdle { text.value = "Open the project settings." }
        awaitText("打开项目设置。")
        compose.onNodeWithContentDescription("双语对照中 · 翻译设置").assertIsSelected()
        compose.runOnIdle { text.value = "原文就是中文" }
        button.assertIsNotSelected()
        assertEquals(1, requests.get())
    }
}
