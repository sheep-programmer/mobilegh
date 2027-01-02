package com.mobilegh.ui

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.mobilegh.i18n.AppLanguage
import com.mobilegh.i18n.I18n
import com.mobilegh.ui.components.EmojiPicker
import com.mobilegh.ui.theme.MobileGhTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class EmojiPickerUiTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private var previousLanguage = AppLanguage.Chinese

    @Before fun setup() = compose.runOnUiThread {
        previousLanguage = I18n.choice
        I18n.select(AppLanguage.Chinese)
    }

    @After fun tearDown() = compose.runOnUiThread {
        I18n.select(previousLanguage)
    }

    @Test fun categoryTabsSwitchGroupsAndChineseSearchFindsAndRecordsRecentEmoji() {
        var open by mutableStateOf(true)
        var picked by mutableStateOf("")
        compose.setContent {
            MobileGhTheme {
                if (open) {
                    EmojiPicker(
                        onSelect = {
                            picked = it.unicode ?: it.shortcode
                            open = false
                        },
                        onDismiss = { open = false },
                    )
                }
            }
        }
        compose.onNodeWithContentDescription("表情").assertIsDisplayed().assertIsSelected()
        compose.onNodeWithText("表情与情绪").assertIsDisplayed()

        // 切换分类 Tab：直接浏览「旅行」分组里的火箭，无需搜索
        compose.onNodeWithContentDescription("旅行").performClick()
        compose.waitUntil(5_000) {
            runCatching { compose.onNodeWithText("旅行与地点").assertIsDisplayed(); true }.getOrDefault(false)
        }
        compose.onNodeWithContentDescription("旅行").assertIsSelected()

        // 中文搜索：搜索「点赞」找到 👍 并选中，记录到「最近」
        compose.onNodeWithContentDescription("搜索表情").performTextReplacement("点赞")
        compose.waitUntil(5_000) {
            runCatching { compose.onNodeWithContentDescription(":+1:").assertIsDisplayed(); true }.getOrDefault(false)
        }
        compose.onNodeWithContentDescription(":+1:").performClick()
        compose.runOnIdle { assertEquals("👍", picked) }

        // 重新打开后「最近」Tab 出现，且包含刚才选中的 👍；搜索「章鱼猫」可命中 GitHub 自定义表情
        compose.runOnUiThread { open = true }
        compose.waitUntil(5_000) {
            runCatching { compose.onNodeWithContentDescription("最近").assertIsDisplayed(); true }.getOrDefault(false)
        }
        compose.onNodeWithContentDescription("最近").performClick()
        compose.waitUntil(5_000) {
            runCatching { compose.onNodeWithContentDescription(":+1:").assertIsDisplayed(); true }.getOrDefault(false)
        }
        compose.onNodeWithContentDescription("搜索表情").performTextReplacement("章鱼猫")
        compose.waitUntil(5_000) {
            runCatching { compose.onNodeWithContentDescription(":octocat:").assertIsDisplayed(); true }.getOrDefault(false)
        }
    }
}
