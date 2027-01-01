package com.mobilegh.ui

import android.graphics.Bitmap
import android.os.SystemClock
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.webkit.WebView
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.click
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.performTouchInput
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
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.mobilegh.data.AiReasoningEffort
import com.mobilegh.data.AiChannel
import com.mobilegh.data.Session
import com.mobilegh.ui.components.LocalQuickTranslate
import com.mobilegh.ui.components.LocalPageTranslationRegistry
import com.mobilegh.ui.components.PageTranslationRegistry
import com.mobilegh.ui.components.TranslationBallHost
import com.mobilegh.ui.components.SelectionTranslationHost
import mockwebserver3.MockResponse
import mockwebserver3.MockResponseBody
import mockwebserver3.MockWebServer
import okio.BufferedSink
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
import com.mobilegh.ui.components.GhDialog
import com.mobilegh.ui.components.GhField
import com.mobilegh.ui.components.HtmlView
import com.mobilegh.ui.components.LinkMenu
import com.mobilegh.ui.components.LinkMenuHost
import com.mobilegh.ui.components.WebHtmlView
import com.mobilegh.ui.components.MdText
import com.mobilegh.ui.components.OcButton
import com.mobilegh.ui.components.Page
import com.mobilegh.ui.components.TranslatableText
import com.mobilegh.ui.screens.RichFileFormat
import com.mobilegh.ui.screens.RichFilePreview
import com.mobilegh.ui.screens.TimelineCard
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
    private val oldSelection = TranslationEngine.selectionEnabled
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
            TranslationEngine.chooseSelectionEnabled(true)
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
            TranslationEngine.chooseSelectionEnabled(oldSelection)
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

    private fun captureDialog(name: String) {
        if (InstrumentationRegistry.getArguments().getString("screenshots") != "true") return
        val image = compose.onNode(androidx.compose.ui.test.isDialog()).captureToImage().asAndroidBitmap()
        File(compose.activity.cacheDir, "$name.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun quickTranslationShowsFirstDeltaBeforeTheServerFinishes() {
        val ids = TranslationEngine.aiChannels.map { it.id }.toSet()
        val active = TranslationEngine.activeChannel?.id
        val release = CountDownLatch(1)
        MockWebServer().use { server ->
            val first = ("data: {\"choices\":[{\"delta\":{\"content\":\"正在读取\"}}]}\n\n").toByteArray()
            val last = ("data: {\"choices\":[{\"delta\":{\"content\":\"文件。\"},\"finish_reason\":\"stop\"}]}\n\ndata: [DONE]\n\n").toByteArray()
            server.enqueue(MockResponse.Builder().addHeader("Content-Type", "text/event-stream")
                .body(object : MockResponseBody {
                    override val contentLength = (first.size + last.size).toLong()
                    override fun writeTo(sink: BufferedSink) {
                        sink.write(first)
                        sink.flush()
                        release.await(25, TimeUnit.SECONDS)
                        sink.write(last)
                        sink.flush()
                    }
                }).build())
            server.start()
            try {
                compose.runOnUiThread {
                    TranslationEngine.httpOverride = OkHttpClient()
                    val demo = AiChannel(java.util.UUID.randomUUID().toString(), "Fixture",
                        "http://127.0.0.1:" + server.port + "/v1", "demo", true, AiReasoningEffort.Low)
                    TranslationEngine.saveAiChannel(demo, "")
                    TranslationEngine.selectProvider(TranslationProviderKind.CustomAi)
                    TranslationEngine.selectTargetLanguage("zh")
                }
                compose.setContent {
                    MobileGhTheme {
                        CompositionLocalProvider(LocalNav provides nav, LocalEntry provides repo) {
                            SelectionTranslationHost {
                                val open = LocalQuickTranslate.current
                                androidx.compose.runtime.LaunchedEffect(Unit) { open?.invoke("Reading a file.") }
                            }
                        }
                    }
                }
                awaitText("正在读取")
                compose.onNodeWithText("复制译文").assertDoesNotExist()
                captureDialog("stream-partial")
                release.countDown()
                awaitText("正在读取文件。")
                captureDialog("stream-complete")
                compose.onNodeWithText("复制译文").assertIsDisplayed()
                assertEquals(1, server.requestCount)
                compose.onNodeWithText("关闭").performClick()
            } finally {
                release.countDown()
                restoreChannels(ids, active)
                compose.runOnUiThread {
                    TranslationEngine.httpOverride = oldHttp
                    TranslationEngine.selectProvider(oldProvider)
                }
            }
        }
    }

    private fun newService() {
        val hasChannels = TranslationEngine.aiChannels.isNotEmpty()
        compose.setContent {
            CompositionLocalProvider(LocalNav provides nav, LocalEntry provides repo) {
                MobileGhTheme { TranslationSettingsScreen() }
            }
        }
        compose.onNodeWithText("配置自定义 AI 模型").performScrollTo().performClick()
        if (hasChannels) compose.onNodeWithContentDescription("添加渠道").performClick()
    }

    private fun restoreChannels(ids: Set<String>, selected: String?) {
        compose.runOnUiThread {
            TranslationEngine.aiChannels.filter { it.id !in ids }.forEach { TranslationEngine.deleteAiChannel(it.id) }
            if (selected != null) TranslationEngine.chooseAiChannel(selected)
        }
    }

    @Test fun streamAndReasoningControlsSaveTheirSelections() {
        val ids = TranslationEngine.aiChannels.map { it.id }.toSet()
        val active = TranslationEngine.activeChannel?.id
        try {
            newService()
            compose.onNode(hasText("DeepSeek") and hasAnyAncestor(isDialog())).performClick()
            compose.onNodeWithContentDescription("模型名称").performScrollTo().performTextReplacement("manual-model")
            compose.onNodeWithText("流式输出").performScrollTo().performClick()
            compose.onNodeWithText("低").performScrollTo().performClick()
            compose.onNodeWithText("渠道未提供档位，手动选择前请确认模型支持。").performScrollTo()
            captureDialog("settings-ai")
            compose.onNodeWithText("保存并使用").performClick()
            compose.runOnIdle {
                assertTrue(TranslationEngine.aiStreaming)
                assertEquals(AiReasoningEffort.Low, TranslationEngine.aiReasoning)
                assertEquals("manual-model", TranslationEngine.aiModel)
            }
        } finally {
            restoreChannels(ids, active)
        }
    }

    @Test fun autoDiscoverySearchSwitchEditAndDeleteKeepKeysSeparate() {
        val ids = TranslationEngine.aiChannels.map { it.id }.toSet()
        val active = TranslationEngine.activeChannel?.id
        val calls = java.util.concurrent.CopyOnWriteArrayList<String>()
        TranslationEngine.httpOverride = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            calls.add(request.method + " " + request.url.host + request.url.encodedPath)
            val body = if (request.url.host == "blue.example") {
                check(request.header("Authorization") == "Bearer blue-fixture")
                """{"data":[{"id":"alpha"},{"id":"beta","reasoning_efforts":["medium","high"]}]}"""
            } else {
                check(request.url.host == "green.example" && request.header("Authorization") == "Bearer green-fixture")
                """{"data":[{"id":"gamma"}]}"""
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .code(200).message("OK").body(body.toResponseBody()).build()
        }.build()
        fun fill(url: String, key: String) {
            compose.onNodeWithContentDescription("API 地址").performScrollTo().performTextReplacement(url)
            compose.onNodeWithContentDescription("API Key").performScrollTo().performTextReplacement(key)
        }
        try {
            newService()
            fill("https://blue.example", "blue-fixture")
            awaitText("选择模型（2）")
            compose.onNodeWithContentDescription("模型名称").assertTextEquals("alpha")
            compose.onNodeWithText("选择模型（2）").performScrollTo().performClick()
            compose.onNodeWithText("搜索模型").performTextInput("bet")
            compose.onNodeWithText("beta").performClick()
            compose.onNodeWithText("低").assertDoesNotExist()
            compose.onNodeWithText("高").performScrollTo().performClick()
            captureDialog("channel-limits")
            compose.onNodeWithText("保存并使用").performClick()
            compose.onNodeWithContentDescription("添加渠道").performClick()
            fill("https://green.example/v1/chat/completions", "green-fixture")
            awaitText("选择模型（1）")
            compose.onNodeWithText("保存并使用").performClick()
            compose.runOnIdle {
                assertEquals(listOf("GET blue.example/v1/models", "GET green.example/v1/models"), calls.toList())
                assertEquals("gamma", TranslationEngine.aiModel)
                assertEquals("green-fixture", TranslationEngine.currentAiApiKeyForEdit())
            }
            captureDialog("channels")
            compose.onNodeWithText("beta").performClick()
            compose.runOnIdle {
                assertEquals("beta", TranslationEngine.aiModel)
                assertEquals("blue-fixture", TranslationEngine.currentAiApiKeyForEdit())
                assertEquals(AiReasoningEffort.High, TranslationEngine.aiReasoning)
            }
            compose.onNodeWithContentDescription("编辑渠道 green.example").performClick()
            compose.onNodeWithContentDescription("API 地址").performTextReplacement("https://another.example/v1")
            compose.onNodeWithContentDescription("清空 Key").assertDoesNotExist()
            compose.onNodeWithText("地址已更改，请填写新渠道的密钥。").assertExists()
            compose.onNodeWithContentDescription("删除渠道").performClick()
            compose.onNodeWithText("删除").performClick()
            compose.runOnIdle {
                assertEquals(ids.size + 1, TranslationEngine.aiChannels.size)
                assertEquals("beta", TranslationEngine.aiModel)
            }
        } finally {
            restoreChannels(ids, active)
        }
    }

    @Test fun lateDiscoveryCannotOverwriteDifferentAddressOrManualModel() {
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val finished = CountDownLatch(1)
        TranslationEngine.httpOverride = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val slow = request.url.host == "slow.example"
            if (slow) {
                started.countDown()
                release.await(10, TimeUnit.SECONDS)
                finished.countDown()
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .code(if (slow) 200 else 401).message("fixture")
                .body("""{"data":[{"id":"obsolete"}]}""".toResponseBody()).build()
        }.build()
        try {
            newService()
            val address = compose.onNodeWithContentDescription("API 地址")
            val apiKey = compose.onNodeWithContentDescription("API Key")
            address.performTextReplacement("https://slow.example/v1")
            apiKey.performTextReplacement("slow-fixture")
            compose.waitUntil(5_000) { started.count == 0L }
            address.performTextReplacement("https://other.example/v1")
            compose.onNodeWithContentDescription("清空 Key").assertDoesNotExist()
            apiKey.performTextReplacement("other-fixture")
            val model = compose.onNodeWithContentDescription("模型名称")
            model.performScrollTo().performTextReplacement("manual")
            val warning = "认证失败，请检查 API Key 和渠道权限。"
            compose.waitUntil(5_000) { compose.onAllNodesWithText(warning).fetchSemanticsNodes().isNotEmpty() }
            release.countDown()
            assertTrue(finished.await(5, TimeUnit.SECONDS))
            compose.waitForIdle()
            compose.onNodeWithText(warning).assertExists()
            compose.onNodeWithText("选择模型（1）").assertDoesNotExist()
            model.assertTextEquals("manual")
        } finally {
            release.countDown()
        }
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

    private val master get() = compose.onNodeWithTag("translation-master-switch")
    private val menu get() = compose.onNodeWithTag("translation-topbar-menu")

    private fun captureMenu(name: String) {
        if (InstrumentationRegistry.getArguments().getString("translationShots") != "true") return
        compose.waitForIdle()
        val screen = InstrumentationRegistry.getInstrumentation().uiAutomation
        var shot: Bitmap? = null
        repeat(4) {
            if (shot == null) shot = screen.takeScreenshot()
            if (shot == null) Thread.sleep(200)
        }
        File(compose.activity.cacheDir, "$name.png").outputStream().use {
            checkNotNull(shot).compress(Bitmap.CompressFormat.PNG, 100, it)
        }
    }

    private fun showSelectionPage(title: String = "README.md", content: @Composable () -> Unit) {
        compose.setContent {
            CompositionLocalProvider(LocalNav provides nav, LocalEntry provides repo) {
                MobileGhTheme {
                    SelectionTranslationHost {
                        Page(title, subtitle = "octocat/demo") { pad ->
                            Column(Modifier.padding(pad)) { content() }
                        }
                    }
                }
            }
        }
    }

    private fun selectWord(line: String, word: String) {
        awaitText(line)
        val node = compose.onNodeWithText(line)
        val layouts = mutableListOf<TextLayoutResult>()
        node.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        val point = layouts.single().getBoundingBox(line.indexOf(word) + word.length / 2).center
        node.performTouchInput { longClick(point) }
    }

    private fun checkSelectionTranslation(word: String, shot: String) {
        awaitText("翻译")
        compose.onNodeWithTag("selection-toolbar").assertIsDisplayed()
        compose.onNodeWithText("复制").assertIsDisplayed()
        assertEquals(0, requests.get())
        captureMenu("$shot-menu")
        compose.onNodeWithText("翻译").performTouchInput { click() }
        awaitText("翻译对照")
        awaitText(if (word == "settings") "设置" else "打开项目设置。")
        val comparison = hasAnyAncestor(isDialog() and hasAnyDescendant(hasText("翻译对照")))
        compose.onNode(hasText(word) and comparison).assertIsDisplayed()
        compose.onNodeWithText("复制译文").assertIsDisplayed()
        compose.onNodeWithTag("selection-toolbar").assertDoesNotExist()
        assertEquals(1, requests.get())
        assertFalse(Session.translateDocuments)
        assertEquals("auto", TranslationEngine.targetLanguage)
        assertEquals(TranslationDisplayMode.Bilingual, TranslationEngine.defaultDisplayMode)
        captureMenu("$shot-panel")
        compose.onNode(hasText("关闭") and comparison).performClick()
    }

    @Test fun longPressInCodeSelectsTextWithoutOpeningFullScreen() {
        val line = "val project = settings"
        showSelectionPage { HtmlView("""<pre lang="kotlin">$line</pre>""") }
        selectWord(line, "project")
        awaitText("翻译")
        compose.onNodeWithTag("selection-toolbar").assertIsDisplayed()
        compose.onNode(isDialog()).assertDoesNotExist()
        assertEquals(0, requests.get())
    }

    @Test fun readmeSelectionOpensTheInAppComparisonAndLeavesThePageOriginal() {
        reply = { """["设置"]""" }
        val line = "Open the project settings to change the default branch."
        showSelectionPage {
            HtmlView("<h2>Getting started</h2><p>$line</p><p>Changes apply to new pull requests.</p>")
        }
        selectWord(line, "settings")
        checkSelectionTranslation("settings", "readme")
        awaitText(line)
    }

    @Test fun commentSelectionUsesTheLatestRangeAfterSelectAll() {
        val line = "Open project settings."
        showSelectionPage("Issue #42") {
            TimelineCard(com.mobilegh.data.User(login = "octocat"), null, null, "<p>$line</p>",
                baseUrl = "https://github.com/octocat/demo/", menu = emptyList())
        }
        selectWord(line, "settings")
        awaitText("全选")
        compose.onNodeWithText("全选").performTouchInput { click() }
        checkSelectionTranslation(line, "comment")
    }

    @Test fun documentHtmlUsesTheInAppMenuWithPageScriptsDisabled() {
        val html = """<meta name="viewport" content="width=device-width,initial-scale=1">
            <body style="margin:0;display:grid;place-items:center;height:100vh;font:24px sans-serif">
            <p>Open project settings.</p><script>document.body.innerText="Script ran"</script></body>"""
        showSelectionPage("index.html") { RichFilePreview(RichFileFormat.Html, html) }
        longPressWebDocument()
        awaitText("全选")
        compose.onNodeWithText("全选").performTouchInput { click() }
        checkSelectionTranslation("Open project settings.", "html")
    }

    @Test fun embeddedDocumentTranslatesOnlyTheSelectedWord() {
        reply = { """["设置"]""" }
        showSelectionPage {
            WebHtmlView("""<div style="text-align:center;padding:68px 0;line-height:24px">Open settings now</div>""")
        }
        longPressWebDocument()
        checkSelectionTranslation("settings", "embedded")
    }

    private fun longPressWebDocument() {
        compose.waitUntil(12_000) {
            compose.runOnIdle {
                val web = findView<WebView>(compose.activity.window.decorView)
                web != null && web.contentHeight > 0 && web.progress == 100 && web.isShown && web.alpha == 1f
            }
        }
        val rect = compose.runOnIdle {
            val web = checkNotNull(findView<WebView>(compose.activity.window.decorView))
            assertFalse(web.settings.allowFileAccess)
            assertFalse(web.settings.allowContentAccess)
            web.screenBounds()
        }
        val device = InstrumentationRegistry.getInstrumentation()
        val time = SystemClock.uptimeMillis()
        fun touch(action: Int) {
            val event = MotionEvent.obtain(time, SystemClock.uptimeMillis(), action, rect.exactCenterX(), rect.exactCenterY(), 0)
            try { device.sendPointerSync(event) } finally { event.recycle() }
        }
        touch(MotionEvent.ACTION_DOWN)
        SystemClock.sleep(ViewConfiguration.getLongPressTimeout() + 200L)
        touch(MotionEvent.ACTION_UP)
    }

    @Test fun linkLongPressStillOpensLinkActions() {
        val url = "https://github.com/octocat/demo"
        try {
            showSelectionPage {
                HtmlView("""<p><a href="$url">Project settings</a></p>""")
                LinkMenuHost()
            }
            selectWord("Project settings", "settings")
            awaitText("复制链接")
            assertEquals(url, LinkMenu.url)
            compose.onNodeWithTag("selection-toolbar").assertDoesNotExist()
            assertEquals(0, requests.get())
            captureMenu("link-menu")
            reply = { """["项目设置"]""" }
            compose.onNodeWithText("翻译链接文字").performClick()
            awaitText("项目设置")
            compose.onNode(hasText("Project settings") and hasAnyAncestor(isDialog())).assertIsDisplayed()
            compose.onNodeWithTag("selection-toolbar").assertDoesNotExist()
            assertEquals(1, requests.get())
            assertFalse(Session.translateDocuments)
            captureMenu("link-panel")
        } finally {
            compose.runOnIdle { LinkMenu.close() }
        }
    }

    @Test fun backDismissesSelectionBeforeLeavingTheDocument() {
        val line = "Open project settings."
        showSelectionPage { HtmlView("<p>$line</p>") }
        selectWord(line, "project")
        awaitText("复制")
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.onNodeWithTag("selection-toolbar").assertDoesNotExist()
        awaitText(line)
        assertEquals(0, requests.get())
    }

    @Test fun turningOffSelectionTranslationRemovesItWithoutDisablingCopy() {
        compose.runOnUiThread { TranslationEngine.chooseSelectionEnabled(false) }
        val line = "Open project settings."
        showSelectionPage { HtmlView("<p>$line</p>") }
        selectWord(line, "project")
        awaitText("复制")
        compose.onNodeWithText("翻译").assertDoesNotExist()
        compose.onNodeWithText("全选").assertIsDisplayed()
        assertEquals(0, requests.get())
    }

    @Test fun editorDialogUsesItsOwnWindowAndRetainsCut() {
        reply = { """["设置"]""" }
        showSelectionPage("Issue #42") {
            GhDialog("编辑评论", {}) { GhField("settings", {}, "评论", Modifier.testTag("comment-field")) }
        }
        longPressField("comment-field")
        awaitText("剪切")
        checkSelectionTranslation("settings", "editor")
    }

    @Test fun revealedPasswordDoesNotOfferSharingOrTranslation() {
        showSelectionPage {
            GhField(
                "samplevalue", {}, "Token", Modifier.testTag("token-field"),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            )
        }
        longPressField("token-field")
        awaitText("复制")
        compose.onNodeWithText("翻译").assertDoesNotExist()
        compose.onNodeWithText("分享").assertDoesNotExist()
        assertEquals(0, requests.get())
    }

    private fun longPressField(tag: String) {
        compose.onNodeWithTag(tag).performTouchInput { longClick(Offset(36.dp.toPx(), center.y)) }
    }

    @Test fun menuOpensWithoutTranslatingAndTheMasterSwitchLightsUpBeforeTheReply() {
        val release = CountDownLatch(1)
        reply = {
            release.await(60, TimeUnit.SECONDS)
            """["打开项目设置。"]"""
        }
        showPage { HtmlView("<p>Open the project settings.</p><p>这里已经是中文。</p>") }
        awaitText("Open the project settings.")
        button.assertIsNotSelected().performClick()
        menu.assertIsDisplayed()
        master.assertIsOff()
        compose.onNodeWithText("仅显示译文").assertDoesNotExist()
        compose.runOnIdle { assertFalse(Session.translateDocuments) }
        assertEquals(0, requests.get())
        captureMenu("menu-off")
        try {
            master.performClick().assertIsOn()
            compose.waitUntil(20_000) { requests.get() == 1 }
            button.assertIsSelected()
            compose.onNodeWithText("当前显示原文").assertExists()
            compose.onNodeWithText("Open the project settings.").assertExists()
            compose.onNodeWithText("仅显示译文").performClick()
            menu.assertDoesNotExist()
            button.assertIsSelected()
            screenshot("waiting")
        } finally {
            release.countDown()
        }
        awaitText("打开项目设置。")
        compose.onNodeWithText("Open the project settings.").assertDoesNotExist()
        compose.onNodeWithText("这里已经是中文。").assertIsDisplayed()
        compose.onNodeWithText("译").assertDoesNotExist()
        button.assertIsSelected()
        screenshot("translated")
        button.performClick()
        master.assertIsOn()
        compose.onNodeWithText("已显示译文").assertIsDisplayed()
        captureMenu("menu-on")
        compose.onNodeWithText("双语对照").performClick()
        awaitText("打开项目设置。")
        compose.onNodeWithText("Open the project settings.").assertIsDisplayed()
        compose.onNodeWithText("双").assertDoesNotExist()
        button.assertIsSelected()
        screenshot("bilingual")
        button.performClick()
        master.performClick().assertIsOff()
        button.assertIsNotSelected()
        compose.onNodeWithText("打开项目设置。").assertDoesNotExist()
        compose.onNodeWithText("所有页面显示原文").assertIsDisplayed()
        compose.runOnIdle { assertFalse(Session.translateDocuments) }
        assertEquals(1, requests.get())
    }

    @Test fun sameLanguageAndCodeStayOriginalWithoutTurningOffTheSwitch() {
        val text = mutableStateOf("原文就是中文")
        compose.runOnUiThread { TranslationEngine.setGlobalDisplayMode(TranslationDisplayMode.Translated) }
        showPage {
            TranslatableText(text.value)
            HtmlView("<pre><code>git status</code></pre>")
        }
        awaitText("原文就是中文")
        button.assertIsSelected()
        assertEquals(0, requests.get())
        compose.runOnUiThread { text.value = "Open the project settings." }
        awaitText("打开项目设置。")
        button.assertIsSelected().performClick()
        compose.onNodeWithText("EN").performClick()
        awaitText("Open the project settings.")
        button.assertIsSelected().performClick()
        master.assertIsOn()
        compose.onNodeWithText("当前显示原文").assertExists()
        compose.onNodeWithText("打开项目设置。").assertDoesNotExist()
        assertEquals(1, requests.get())
    }

    @Test fun failedRequestKeepsTranslationOnAndRetryCanSucceed() {
        reply = { if (requests.get() == 1) "[]" else """["打开项目设置。"]""" }
        compose.runOnUiThread { Session.enableDocumentTranslation() }
        showPage { HtmlView("<p>Open the project settings.</p>") }
        awaitText("重试")
        button.assertIsSelected()
        compose.onNodeWithText("Open the project settings.").assertIsDisplayed()
        compose.onNodeWithText("重试").performClick()
        awaitText("打开项目设置。")
        button.assertIsSelected()
    }

    @Test fun bilingualReadmeKeepsOnePlayableVideoBetweenOriginalAndTranslatedText() = withVideoFixture { src ->
        compose.runOnUiThread { TranslationEngine.setGlobalDisplayMode(TranslationDisplayMode.Bilingual) }
        showPage { HtmlView("""<p>Open the project settings.</p><video src="$src"></video>""", linkedImagesOpenLink = true) }
        awaitText("打开项目设置。")
        compose.onNodeWithText("Open the project settings.").assertIsDisplayed()
        compose.onNodeWithContentDescription("播放", useUnmergedTree = true).assertIsDisplayed().performClick()
        compose.waitUntil(12_000) {
            compose.runOnIdle {
                findView<androidx.media3.ui.PlayerView>(compose.activity.window.decorView)?.player?.isPlaying == true
            }
        }
        compose.onNodeWithContentDescription("播放", useUnmergedTree = true).assertDoesNotExist()
        assertEquals(1, requests.get())
    }

    @Test fun replacingTheDocumentRetainsTheSwitchAndReusesTheTranslation() {
        val html = mutableStateOf("<p>Open the project settings.</p>")
        compose.runOnUiThread { TranslationEngine.setGlobalDisplayMode(TranslationDisplayMode.Translated) }
        showPage { HtmlView(html.value) }
        awaitText("打开项目设置。")
        button.assertIsSelected()
        compose.runOnIdle { html.value = "<p>这里已经是中文。</p>" }
        awaitText("这里已经是中文。")
        button.assertIsSelected()
        compose.onNodeWithText("打开项目设置。").assertDoesNotExist()
        compose.runOnIdle { html.value = "<p>Open the project settings.</p>" }
        awaitText("打开项目设置。")
        button.assertIsSelected()
        assertEquals(1, requests.get())
    }

    @Test fun scrollingOffTheTranslationKeepsTheSwitchOnAndUpdatesThePageStatus() {
        compose.runOnUiThread { Session.enableDocumentTranslation() }
        showPage {
            MdText("Open the project settings.")
            Spacer(Modifier.height(1600.dp))
            Text("页面底部")
        }
        awaitText("打开项目设置。")
        button.assertIsSelected()
        compose.onNodeWithText("页面底部").performScrollTo()
        button.assertIsSelected().performClick()
        compose.onNodeWithText("当前显示原文").assertExists()
        compose.onNodeWithText("双语对照").performClick()
        compose.onNodeWithText("打开项目设置。").performScrollTo()
        button.assertIsSelected().performClick()
        compose.onNodeWithText("已显示译文").assertExists()
    }

    @Test fun aNonRepoPageUsesTheSameMenuAndSettingsCanSwitchItOff() {
        showPage(nav.root) { TranslatableText("Open the project settings.") }
        button.performClick()
        master.assertIsOff().performClick()
        compose.onNodeWithText("仅显示译文").performClick()
        awaitText("打开项目设置。")
        button.assertIsSelected().performClick()
        compose.onNodeWithText("翻译设置").performClick()
        compose.onNodeWithText("开启全局翻译").assertIsOn().performClick()
        compose.runOnIdle {
            assertFalse(Session.translateDocuments)
            nav.pop()
        }
        awaitText("Open the project settings.")
        button.assertIsNotSelected()
        button.performTouchInput { longClick() }
        menu.assertDoesNotExist()
        button.assertIsSelected()
        awaitText("打开项目设置。")
        compose.onNodeWithText("Open the project settings.").assertDoesNotExist()
    }

    @Test fun masterSwitchAppliesToNewAndRestoredPagesAndRemembersTheTarget() {
        compose.setContent {
            val page = nav.top
            CompositionLocalProvider(LocalNav provides nav, LocalEntry provides page) {
                MobileGhTheme {
                    Page(if (page === nav.root) "首页" else "仓库") { padding ->
                        Column(Modifier.padding(padding)) { TranslatableText("Open the project settings.") }
                    }
                }
            }
        }
        button.performClick()
        master.performClick()
        compose.onNodeWithText("目标语言").performClick()
        compose.onNodeWithText("简体中文").performClick()
        awaitText("打开项目设置。")
        compose.runOnIdle { nav.push(Screen.Repo("octocat", "demo")) }
        button.assertIsSelected()
        awaitText("打开项目设置。")
        button.performClick()
        master.assertIsOn().performClick()
        compose.onNodeWithText("翻译设置").performClick()
        compose.runOnIdle { nav.pop(); nav.pop() }
        awaitText("首页")
        button.assertIsNotSelected()
        compose.onNodeWithText("打开项目设置。").assertDoesNotExist()
        compose.runOnIdle {
            assertEquals("zh", TranslationEngine.targetLanguage)
            assertFalse(Session.translateDocuments)
        }
    }

    @Test fun turningOffDuringAnInflightRequestKeepsTheOriginal() {
        val release = CountDownLatch(1)
        val replied = CountDownLatch(1)
        reply = {
            release.await(45, TimeUnit.SECONDS)
            replied.countDown()
            """["打开项目设置。"]"""
        }
        showPage { HtmlView("<p>Open the project settings.</p>") }
        try {
            button.performClick()
            master.performClick()
            compose.waitUntil(20_000) { requests.get() == 1 }
            master.performClick().assertIsOff()
            button.assertIsNotSelected()
        } finally { release.countDown() }
        assertTrue(replied.await(15, TimeUnit.SECONDS))
        compose.waitForIdle()
        compose.onNodeWithText("打开项目设置。").assertDoesNotExist()
        compose.onNodeWithText("Open the project settings.").assertExists()
        button.assertIsNotSelected()
    }

    @Test fun floatingButtonAndToolbarShareTheSwitchEvenWhenTheBallIsHidden() {
        val enabled = TranslationEngine.floatingBallEnabled
        val hidden = TranslationEngine.floatingBallHiddenForSession
        val registry = PageTranslationRegistry()
        try {
            compose.runOnUiThread { TranslationEngine.chooseFloatingBallEnabled(true) }
            compose.setContent {
                CompositionLocalProvider(LocalNav provides nav, LocalEntry provides repo,
                    LocalPageTranslationRegistry provides registry) {
                    MobileGhTheme {
                        Box {
                            Page("README.md") { pad ->
                                TranslatableText("Open the project settings.", Modifier.padding(pad))
                            }
                            TranslationBallHost(registry.activeFor(repo.id), bottomBarVisible = false)
                        }
                    }
                }
            }
            val ball = compose.onNodeWithTag("translation-floating-ball")
            ball.assertIsNotSelected().performTouchInput { click() }
            master.assertIsOff()
            assertEquals(0, requests.get())
            master.performClick()
            awaitText("打开项目设置。")
            ball.assertIsSelected()
            button.assertIsSelected()
            captureMenu("ball-on")
            compose.onNodeWithText("本次隐藏").performClick()
            ball.assertDoesNotExist()
            button.assertIsSelected().performClick()
            master.assertIsOn().performClick()
            compose.onNodeWithText("恢复悬浮翻译球").performClick()
            ball.assertIsNotSelected()
            button.assertIsNotSelected()
            compose.onNodeWithText("打开项目设置。").assertDoesNotExist()
            assertEquals(1, requests.get())
        } finally {
            compose.runOnUiThread {
                TranslationEngine.chooseFloatingBallEnabled(enabled)
                if (hidden) TranslationEngine.hideFloatingBallForSession()
                else TranslationEngine.restoreFloatingBallForSession()
            }
        }
    }
}
