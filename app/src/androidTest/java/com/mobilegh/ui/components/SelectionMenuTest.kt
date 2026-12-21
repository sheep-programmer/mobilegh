package com.mobilegh.ui.components

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.text.contextmenu.data.TextContextMenuItem
import androidx.compose.foundation.text.contextmenu.data.TextContextMenuKeys
import androidx.compose.foundation.text.contextmenu.data.TextContextMenuSession
import androidx.compose.foundation.text.contextmenu.provider.LocalTextContextMenuToolbarProvider
import androidx.compose.foundation.text.contextmenu.provider.TextContextMenuDataProvider
import androidx.compose.foundation.text.contextmenu.provider.TextContextMenuProvider
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import com.mobilegh.i18n.tr
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.awaitCancellation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class SelectionMenuTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun translateReadsTheSelectedWordWithoutWritingTheClipboard() = exercise(enabled = true)
    @Test fun disabledMenuLeavesNormalCopyIntact() = exercise(enabled = false)

    private fun exercise(enabled: Boolean) {
        val menu = AtomicReference<TextContextMenuDataProvider>()
        val provider = object : TextContextMenuProvider {
            override suspend fun showTextContextMenu(dataProvider: TextContextMenuDataProvider) {
                menu.set(dataProvider)
                awaitCancellation()
            }
        }
        var selected: String? = null
        var writes = 0
        val show: ((String) -> Unit)? = if (enabled) ({ selected = it }) else null
        compose.setContent {
            val system = LocalClipboard.current
            val fake = remember(system) {
                object : Clipboard by system {
                    override suspend fun setClipEntry(clipEntry: ClipEntry?) { writes++ }
                }
            }
            CompositionLocalProvider(LocalTextContextMenuToolbarProvider provides provider, LocalClipboard provides fake) {
                SelectionMenuWindow(show) { menuModifier ->
                    Box(menuModifier) {
                        androidx.compose.foundation.text.selection.SelectionContainer { Text("one sample two") }
                    }
                }
            }
        }
        compose.onNodeWithText("one sample two").performTouchInput { longClick(center) }
        compose.waitUntil(5000) { menu.get() != null }
        compose.runOnIdle {
            val items = menu.get().data().components.filterIsInstance<TextContextMenuItem>()
            val copy = items.single { it.key == TextContextMenuKeys.CopyKey }
            val translate = items.singleOrNull { it.label == tr("翻译") }
            assertEquals(enabled, translate != null)
            var closed = false
            (translate ?: copy).onClick.invoke(object : TextContextMenuSession {
                override fun close() { closed = true }
            })
            assertTrue(closed)
            assertEquals(if (enabled) "sample" else null, selected)
            assertEquals(if (enabled) 0 else 1, writes)
        }
    }
}
