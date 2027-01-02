package com.mobilegh.ui

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import com.mobilegh.data.DraftController
import com.mobilegh.data.Drafts
import com.mobilegh.data.Net
import com.mobilegh.data.Session
import com.mobilegh.i18n.AppLanguage
import com.mobilegh.i18n.I18n
import com.mobilegh.i18n.tr
import com.mobilegh.i18n.trc
import com.mobilegh.ui.components.MarkdownEditor
import com.mobilegh.ui.components.MarkdownFullscreenSheet
import com.mobilegh.ui.components.MarkdownToolbar
import com.mobilegh.ui.components.editorValue
import com.mobilegh.ui.screens.CommentComposerBar
import com.mobilegh.ui.theme.Gh
import com.mobilegh.ui.theme.MobileGhTheme
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class CommentComposerLayoutTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val language = I18n.choice
    private val theme = Session.themeMode
    private val proxy = Net.apiProxy

    @After fun restore() = compose.runOnUiThread {
        I18n.select(language)
        Session.themeMode = theme
        Net.apiProxy = proxy
    }

    private fun shot(name: String) {
        if (InstrumentationRegistry.getArguments().getString("screenshots") != "true") return
        compose.waitForIdle()
        android.os.SystemClock.sleep(420)
        val inst = InstrumentationRegistry.getInstrumentation()
        val bitmap = checkNotNull(inst.uiAutomation.takeScreenshot())
        File(inst.targetContext.cacheDir, "composer-$name.png").outputStream().use {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
    }

    @Test fun narrowEditorWithKeyboard() = exerciseComposer(attach = true)
    @Test fun darkEnglishGistWithoutAttachment() = exerciseComposer(attach = false)

    private fun exerciseComposer(attach: Boolean) {
        val draft = DraftController(Drafts.store(compose.activity), null, "layout-test")
        val text = mutableStateOf(editorValue(""))
        var sent: String? = null
        var attachments = 0
        compose.runOnUiThread {
            I18n.select(if (attach) AppLanguage.Chinese else AppLanguage.English)
            Session.themeMode = if (attach) 1 else 2
        }
        compose.setContent {
            MobileGhTheme {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 1.35f)) {
                    Box(Modifier.fillMaxSize().background(Gh.c.canvas), contentAlignment = Alignment.BottomCenter) {
                        var preview by remember { mutableStateOf(false) }
                        Column(Modifier.widthIn(max = 320.dp)) {
                            CommentComposerBar(
                                text.value, { text.value = it }, preview, { preview = it }, null, false, draft,
                                onSend = { sent = text.value.text },
                                onAttach = if (attach) ({ attachments++ }) else null,
                            )
                        }
                    }
                }
            }
        }
        val prefix = if (attach) "issue" else "gist"
        val send = compose.onNodeWithContentDescription(tr("发表评论"))
        val paperclip = compose.onNodeWithContentDescription(trc("添加附件", "comment"))
        send.assertIsNotEnabled().assertTouchWidthIsEqualTo(48.dp).assertTouchHeightIsEqualTo(48.dp)
        if (attach) paperclip.assertIsDisplayed().performClick() else paperclip.assertDoesNotExist()
        val emoji = compose.onNodeWithContentDescription(tr("在评论中插入表情")).assertIsDisplayed()
        emoji.assertTouchWidthIsEqualTo(48.dp).assertTouchHeightIsEqualTo(48.dp)
        val input = compose.onNodeWithText(tr("写评论…")).assertIsDisplayed()
        val textBounds = input.fetchSemanticsNode().boundsInRoot
        assertTrue(textBounds.right <= emoji.fetchSemanticsNode().boundsInRoot.left)
        assertTrue(emoji.fetchSemanticsNode().boundsInRoot.right <= send.fetchSemanticsNode().boundsInRoot.left)
        if (attach) assertTrue(paperclip.fetchSemanticsNode().boundsInRoot.right <= textBounds.left)
        shot("$prefix-empty")
        compose.runOnIdle { text.value = editorValue("Feedback 🦦") }
        send.assertIsEnabled()
        shot("$prefix-draft")
        compose.onNodeWithText("Feedback 🦦").performClick()
        val field = compose.onNode(hasSetTextAction())
        field.performTextInputSelection(TextRange(0, 8))
        compose.onNodeWithText(tr("格式")).assertIsDisplayed().assertTouchHeightIsEqualTo(48.dp)
        compose.onNodeWithContentDescription(tr("插入表情")).assertTouchWidthIsEqualTo(48.dp)
        compose.onNodeWithContentDescription(tr("加粗")).assertTouchWidthIsEqualTo(48.dp)
        compose.onNodeWithContentDescription(tr("行内代码")).assertTouchWidthIsEqualTo(48.dp)
        compose.onNodeWithContentDescription(tr("任务列表")).assertDoesNotExist()
        shot("$prefix-editor")
        compose.onNodeWithText(tr("格式")).performClick()
        shot("$prefix-panel")
        compose.onNodeWithText(tr("斜体")).performScrollTo().assertIsDisplayed().performClick()
        compose.onNodeWithText(tr("文字样式")).assertDoesNotExist()
        field.assertIsDisplayed()
        shot("$prefix-formatted")
        compose.runOnIdle { assertEquals("_Feedback_ 🦦", text.value.text) }
        compose.onNodeWithContentDescription(tr("关闭")).performClick()
        send.performClick()
        compose.runOnIdle {
            assertEquals("_Feedback_ 🦦", sent)
            assertEquals(if (attach) 1 else 0, attachments)
        }
    }

    @Test fun compactEmbeddedEditorKeepsAllFormatsAndPreviewReachable() {
        val text = mutableStateOf(TextFieldValue("Fix this", TextRange(4, 8)))
        compose.runOnUiThread { I18n.select(AppLanguage.English) }
        compose.setContent {
            MobileGhTheme {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 1.5f)) {
                    Column(Modifier.widthIn(max = 260.dp)) {
                        MarkdownEditor(text.value, { text.value = it }, framed = true, minLines = 2)
                    }
                }
            }
        }
        compose.onNodeWithContentDescription(tr("全屏编辑")).assertIsDisplayed()
        compose.onNodeWithText(tr("格式")).assertIsDisplayed().performClick()
        for (item in listOf("标题", "加粗", "斜体", "删除线", "引用", "无序列表", "有序列表", "任务列表", "行内代码", "链接", "提及用户", "保存的回复")) {
            compose.onNodeWithText(tr(item)).performScrollTo().assertIsDisplayed()
        }
        compose.onNodeWithText(tr("链接")).performScrollTo().performClick()
        compose.runOnIdle { assertEquals("Fix [this](url)", text.value.text) }
        compose.onNodeWithText(tr("格式")).performClick()
        compose.onNodeWithContentDescription(tr("关闭格式菜单")).performClick()
        compose.runOnIdle { assertEquals("Fix [this](url)", text.value.text) }
        compose.onNodeWithContentDescription(tr("插入表情")).assertIsDisplayed()
        compose.runOnIdle { text.value = TextFieldValue() }
        fun mode(label: String) = compose.onNode(hasContentDescription(tr(label)) or hasText(tr(label)))
        mode("预览").performClick()
        compose.onNodeWithText(tr("没有可预览的内容")).assertIsDisplayed()
        compose.onNodeWithText(tr("格式")).assertDoesNotExist()
        mode("编辑").performClick()
        compose.onNodeWithText(tr("格式")).assertIsDisplayed()
    }

    @Test fun quickActionsAndPanelRespectSelectionAndOptionalReplies() {
        val text = mutableStateOf(TextFieldValue("Fix this", TextRange(4, 8)))
        compose.setContent {
            MobileGhTheme {
                MarkdownToolbar(text.value, { text.value = it }, showSavedReplies = false)
            }
        }
        compose.onNodeWithContentDescription(tr("加粗")).performClick()
        compose.runOnIdle { assertEquals("Fix **this**", text.value.text) }
        compose.onNodeWithText(tr("格式")).performClick()
        compose.onNodeWithText(tr("保存的回复")).assertDoesNotExist()
        compose.onNodeWithText(tr("任务列表")).performScrollTo().performClick()
        compose.runOnIdle { assertEquals("- [ ] Fix **this**", text.value.text) }
    }

    @Test fun mentionStripAndSavedRepliesLeaveRoomForTyping() {
        val value = mutableStateOf(editorValue("Thanks "))
        val people = (1..8).joinToString(",", "[", "]") { """{"login":"developer$it"}""" }
        LoopbackApi { _, path, body ->
            when {
                path.startsWith("/repos/test/app/assignees?") -> 200 to people
                path == "/graphql" && "savedReplies" in body ->
                    200 to """{"data":{"viewer":{"savedReplies":{"nodes":[{"id":"r1","title":"Fixed","body":"Resolved!"}]}}}}"""
                else -> 404 to "{}"
            }
        }.use { server ->
            compose.runOnUiThread { Net.apiProxy = server.base }
            compose.setContent {
                MobileGhTheme {
                    MarkdownFullscreenSheet(value.value, { value.value = it }, false, {}, "test/app", {})
                }
            }
            fun choose(label: String) {
                compose.onNodeWithText(tr("格式")).performClick()
                compose.onNodeWithText(tr(label)).performScrollTo().performClick()
            }
            compose.onNode(hasSetTextAction()).performClick().performTextInputSelection(TextRange(7))
            shot("before-mentions")
            choose("提及用户")
            compose.waitUntil(8000) { compose.onNodeWithText("@developer1").isDisplayed() }
            shot("mentions")
            compose.onNode(hasSetTextAction()).assertIsDisplayed().assertHeightIsAtLeast(48.dp)
            compose.onNodeWithText(tr("格式")).assertIsDisplayed()
            compose.onNodeWithText("@developer8").performScrollTo().assertIsDisplayed().performClick()
            compose.runOnIdle { assertEquals("Thanks @developer8 ", value.value.text) }
            choose("保存的回复")
            compose.waitUntil(8000) { compose.onNodeWithText("Fixed").isDisplayed() }
            compose.onNodeWithText("Fixed").performClick()
            compose.runOnIdle { assertEquals("Thanks @developer8 Resolved!", value.value.text) }
        }
    }

    @Test fun replyQuoteBannerRendersAboveComposerWithoutPollutingInput() {
        val draft = DraftController(Drafts.store(compose.activity), null, "quote-banner-test")
        val text = mutableStateOf(editorValue(""))
        val activeQuote = mutableStateOf<com.mobilegh.ui.screens.ReplyQuote?>(
            com.mobilegh.ui.screens.buildReplyQuote(
                author = "ksksmnejs",
                rawBody = "![shot](https://github.com/user-attachments/assets/11111111-1111-1111-1111-111111111111)\n每次都会这样",
                sourceUrl = "https://github.com/sheep-programmer/mobilegh/issues/50#issuecomment-1",
                targetId = 1L,
            ),
        )
        var jumped = 0
        compose.runOnUiThread { I18n.select(AppLanguage.Chinese) }
        compose.setContent {
            MobileGhTheme {
                Box(Modifier.fillMaxSize().background(Gh.c.canvas), contentAlignment = Alignment.BottomCenter) {
                    var preview by remember { mutableStateOf(false) }
                    CommentComposerBar(
                        text.value, { text.value = it }, preview, { preview = it }, null, false, draft,
                        quote = activeQuote.value,
                        onClearQuote = { activeQuote.value = null },
                        onQuoteClick = { jumped++ },
                        onSend = {},
                    )
                }
            }
        }
        compose.onNodeWithText("引用 @ksksmnejs").assertIsDisplayed().performClick()
        compose.onNodeWithText("每次都会这样", substring = true).assertIsDisplayed()
        compose.onNodeWithText("写评论…").assertIsDisplayed()
        compose.runOnIdle {
            assertEquals("", text.value.text)
            assertEquals(1, jumped)
        }
        compose.onNodeWithContentDescription("取消引用").assertIsDisplayed().performClick()
        compose.onNodeWithText("引用 @ksksmnejs").assertDoesNotExist()
    }
}
