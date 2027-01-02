package com.mobilegh.ui

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.mobilegh.i18n.AppLanguage
import com.mobilegh.i18n.I18n
import com.mobilegh.nav.LocalNav
import com.mobilegh.nav.Navigator
import com.mobilegh.ui.components.BilingualBlockFrame
import com.mobilegh.ui.components.BilingualTableBlock
import com.mobilegh.ui.components.HtmlBlock
import com.mobilegh.ui.components.HtmlView
import com.mobilegh.ui.components.Inline
import com.mobilegh.ui.components.TableAlign
import com.mobilegh.ui.theme.MobileGhTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 回归测试：引用块 (QuoteBlock) 内嵌图片/表格，或双语译文框 (BilingualBlockFrame) 包裹
 * BoxWithConstraints (SubcomposeLayout) 时，不得触发 IntrinsicSize 测量崩溃。
 */
@RunWith(AndroidJUnit4::class)
class QuoteSubcomposeCrashTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun quoteContainingImageAndTableRendersWithoutSubcomposeIntrinsicCrash() {
        val html = """
            <blockquote>
              <p><img src="https://raw.githubusercontent.com/saileaxh/cpueaxh/main/assets/logo.jpg" alt="cpueaxh logo" /></p>
              <table>
                <thead><tr><th>Mode</th><th>Support</th></tr></thead>
                <tbody><tr><td>Guest</td><td>Yes</td></tr></tbody>
              </table>
              <p>Quoted caption</p>
            </blockquote>
        """.trimIndent()
        rule.setContent {
            MobileGhTheme {
                CompositionLocalProvider(LocalNav provides Navigator()) {
                    HtmlView(
                        html = html,
                        baseUrl = "https://github.com/saileaxh/cpueaxh/blob/main/README.md",
                    )
                }
            }
        }
        rule.waitUntil(5_000) {
            rule.onAllNodesWithText("Quoted caption", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithText("Quoted caption", substring = true).assertIsDisplayed()
        rule.onNodeWithText("Guest", substring = true).assertIsDisplayed()
    }

    @Test
    fun bilingualBlockFrameWrappingBoxWithConstraintsDoesNotCrash() {
        rule.setContent {
            MobileGhTheme {
                BilingualBlockFrame {
                    BoxWithConstraints {
                        Text("Bilingual width=${maxWidth.value.toInt()}")
                    }
                }
            }
        }
        rule.onNodeWithText("Bilingual width=", substring = true).assertIsDisplayed()
    }

    @Test
    fun bilingualTableRendersCellByCellWithoutCrashing() {
        val original = HtmlBlock.Table(
            header = listOf(listOf(Inline.Text("Feature")), listOf(Inline.Text("Description"))),
            rows = listOf(listOf(listOf(Inline.Text("Timetable")), listOf(Inline.Text("Save by semester")))),
            aligns = listOf(TableAlign.Left, TableAlign.Left),
        )
        val translated = HtmlBlock.Table(
            header = listOf(listOf(Inline.Text("功能")), listOf(Inline.Text("说明"))),
            rows = listOf(listOf(listOf(Inline.Text("课表")), listOf(Inline.Text("按学期保存")))),
            aligns = listOf(TableAlign.Left, TableAlign.Left),
        )
        rule.setContent {
            MobileGhTheme {
                CompositionLocalProvider(LocalNav provides Navigator()) {
                    BilingualTableBlock(original = original, translated = translated)
                }
            }
        }
        rule.onNodeWithText("Timetable", substring = true).assertIsDisplayed()
        rule.onNodeWithText("课表", substring = true).assertIsDisplayed()
        rule.onNodeWithText("Save by semester", substring = true).assertIsDisplayed()
        rule.onNodeWithText("按学期保存", substring = true).assertIsDisplayed()
    }

    @Test
    fun compactThreadQuoteSuppressesImageReloadAndTriggersJumpOnTap() {
        val previousLang = I18n.choice
        var jumped = 0
        try {
            rule.runOnUiThread { I18n.select(AppLanguage.Chinese) }
            val html = """
                <blockquote>
                  <p><strong><a href="https://github.com/o/r/issues/50#issuecomment-7">@alice</a></strong></p>
                  <p><img src="https://example.invalid/should-not-load.jpg" alt="shot" /></p>
                  <p>每次都会一直转圈</p>
                </blockquote>
                <p>已修复，请更新测试</p>
            """.trimIndent()
            rule.setContent {
                MobileGhTheme {
                    CompositionLocalProvider(LocalNav provides Navigator()) {
                        HtmlView(
                            html = html,
                            baseUrl = "https://github.com/o/r/issues/50",
                            compactQuotes = true,
                            resolveQuoteJump = { info ->
                                if (info.links.any { "#issuecomment-7" in it }) ({ jumped++ }) else null
                            },
                        )
                    }
                }
            }
            rule.waitUntil(5_000) {
                rule.onAllNodesWithText("查看原文", substring = true).fetchSemanticsNodes().isNotEmpty()
            }
            rule.onNodeWithText("查看原文", substring = true).assertIsDisplayed()
            rule.onNodeWithText("图片", substring = true).assertIsDisplayed()
            rule.onNodeWithText("每次都会一直转圈", substring = true).assertIsDisplayed().performClick()
            rule.runOnIdle { assertEquals(1, jumped) }
        } finally {
            rule.runOnUiThread { I18n.select(previousLang) }
        }
    }
}
