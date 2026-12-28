package com.mobilegh.ui

import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.mobilegh.data.GistDraftFile
import com.mobilegh.ui.screens.LargeGistFile
import com.mobilegh.ui.theme.MobileGhTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class GistSourceDeviceTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun loadsOnceAndKeepsUneditedSectionsWhenApplying() {
        val draft = mutableStateOf(GistDraftFile("sample.txt", "sample.txt", truncated = true))
        val source = "first\n".repeat(2600) + "end".repeat(600)
        var loads = 0
        compose.setContent {
            MobileGhTheme {
                LargeGistFile(draft.value, true, { loads++; source }) { draft.value = it }
            }
        }
        compose.onNodeWithText("加载完整文件并编辑").performClick()
        compose.waitUntil(8_000) { compose.onNodeWithText("下一段").isDisplayed() }
        compose.onNodeWithText("下一段").performClick()
        compose.onNode(hasSetTextAction()).performTextReplacement("last")
        assertTrue(draft.value.truncated)
        compose.onNodeWithText("应用修改").performClick()
        compose.waitForIdle()
        assertEquals(source, draft.value.originalContent)
        assertEquals("first\n".repeat(2600) + "last", draft.value.content)
        assertFalse(draft.value.truncated)
        compose.onNodeWithText("分段编辑").performClick()
        compose.waitUntil(8_000) { compose.onNodeWithText("应用修改").isDisplayed() }
        compose.onNodeWithText("取消").performClick()
        assertEquals(1, loads)
    }
}
