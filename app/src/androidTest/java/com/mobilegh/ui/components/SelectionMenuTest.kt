package com.mobilegh.ui.components

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.text.contextmenu.builder.item
import androidx.compose.foundation.text.contextmenu.modifier.appendTextContextMenuComponents
import androidx.compose.ui.Modifier
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import com.mobilegh.i18n.tr
import com.mobilegh.i18n.trc
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class SelectionMenuTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun translateReadsTheSelectedWordWithoutWritingTheClipboard() = exercise(enabled = true)
    @Test fun disabledMenuLeavesNormalCopyIntact() = exercise(enabled = false)

    private fun exercise(enabled: Boolean) {
        var selected: String? = null
        var writes = 0
        var foreignClicks = 0
        val show: ((String) -> Unit)? = if (enabled) ({ selected = it }) else null
        compose.setContent {
            val system = LocalClipboard.current
            val fake = remember(system) {
                object : Clipboard by system {
                    override suspend fun setClipEntry(clipEntry: ClipEntry?) { writes++ }
                }
            }
            CompositionLocalProvider(LocalClipboard provides fake) {
                SelectionMenuWindow(show) { menuModifier ->
                    Box(menuModifier.appendTextContextMenuComponents {
                        item("foreign", trc("翻译", "action")) { foreignClicks++ }
                    }) {
                        androidx.compose.foundation.text.selection.SelectionContainer { Text("one sample two") }
                    }
                }
            }
        }
        compose.onNodeWithText("one sample two").performTouchInput { longClick(center) }
        compose.waitUntil(5000) { compose.onAllNodesWithTag("selection-toolbar").fetchSemanticsNodes().isNotEmpty() }
        val translate = compose.onNodeWithText(trc("翻译", "action"))
        if (enabled) {
            translate.performClick()
        } else {
            translate.assertDoesNotExist()
            compose.onNodeWithText(tr("复制")).performClick()
        }
        compose.onNodeWithTag("selection-toolbar").assertDoesNotExist()
        compose.runOnIdle {
            assertEquals(if (enabled) "sample" else null, selected)
            assertEquals(if (enabled) 0 else 1, writes)
            assertEquals(0, foreignClicks)
        }
    }
}
