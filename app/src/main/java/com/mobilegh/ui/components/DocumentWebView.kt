package com.mobilegh.ui.components

import android.content.Context
import android.graphics.Rect as AndroidRect
import android.view.ActionMode
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.webkit.WebView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import com.mobilegh.i18n.tr
import kotlinx.serialization.json.Json

/** For document previews only. Login, billing and media views keep their own input handling. */
@Composable
internal fun rememberDocumentWebViewFactory(sandboxedFile: Boolean = false): (Context) -> WebView {
    var active by remember { mutableStateOf<DocumentWebView?>(null) }
    val translate = LocalTranslateSelection.current
    active?.let { web ->
        web.bounds?.let { bounds ->
            SelectionPopup(bounds, buildList {
                add(SelectionAction(tr("复制")) { web.readSelection { web.context.copy(it) } })
                if (translate != null) add(translateAction { web.readSelection(translate) })
                web.selectAll?.let { add(SelectionAction(tr("全选"), click = it)) }
                add(SelectionAction(tr("分享")) { web.readSelection { web.context.shareSelection(it) } })
            })
        }
    }
    return remember(sandboxedFile) {
        { context ->
            DocumentWebView(context, sandboxedFile) { web, showing ->
                if (showing) active = web else if (active === web) active = null
            }
        }
    }
}

internal fun decodeDocumentSelection(raw: String?): String? {
    if (raw == null || !raw.startsWith('"')) return null
    return runCatching { Json.decodeFromString<String>(raw) }.getOrNull()?.takeIf { it.isNotBlank() }
}

private class DocumentWebView(
    context: Context,
    sandboxedFile: Boolean,
    private val onMenu: (DocumentWebView, Boolean) -> Unit,
) : WebView(context) {
    private val documentWindow = if (sandboxedFile) "window.frames[0]" else "window"
    var bounds by mutableStateOf<Rect?>(null)
        private set
    private var selection: ActionMode? = null
    var selectAll by mutableStateOf<(() -> Unit)?>(null)
        private set

    // Leave selection gestures and handles with WebView. Replace only the floating commands,
    // including those added later when Android finishes classifying the selected text.
    override fun startActionMode(callback: ActionMode.Callback, type: Int): ActionMode? {
        if (type != ActionMode.TYPE_FLOATING || hitTestResult.type == HitTestResult.EDIT_TEXT_TYPE) {
            return super.startActionMode(callback, type)
        }
        return super.startActionMode(object : ActionMode.Callback2() {
            private val origin = IntArray(2)

            private fun replaceActions(mode: ActionMode, menu: Menu) {
                // A DOM range change dismisses the handles. Reuse the renderer's Select all
                // command when present, never matching localized titles or sending an intent.
                for (index in 0 until menu.size()) {
                    val item = menu.getItem(index)
                    if (item.intent != null || !item.isVisible || !item.isEnabled) continue
                    val resource = runCatching { resources.getResourceEntryName(item.itemId) }.getOrNull()
                    if (item.itemId == android.R.id.selectAll || resource == "select_action_menu_select_all") {
                        selectAll = {
                            if (mode === selection) {
                                selectAll = null
                                callback.onActionItemClicked(mode, item)
                            }
                        }
                        break
                    }
                }
                menu.clear()
            }

            override fun onCreateActionMode(mode: ActionMode, menu: Menu): Boolean {
                if (!callback.onCreateActionMode(mode, menu)) return false
                selection = mode
                selectAll = null
                replaceActions(mode, menu)
                onMenu(this@DocumentWebView, true)
                return true
            }

            override fun onPrepareActionMode(mode: ActionMode, menu: Menu): Boolean {
                val changed = callback.onPrepareActionMode(mode, menu)
                replaceActions(mode, menu)
                return changed
            }

            override fun onGetContentRect(mode: ActionMode, view: View, outRect: AndroidRect) {
                if (callback is ActionMode.Callback2) callback.onGetContentRect(mode, view, outRect)
                else super.onGetContentRect(mode, view, outRect)
                if (mode !== selection) return
                view.getLocationInWindow(origin)
                bounds = Rect(
                    (origin[0] + outRect.left).toFloat(), (origin[1] + outRect.top).toFloat(),
                    (origin[0] + outRect.right).toFloat(), (origin[1] + outRect.bottom).toFloat(),
                )
            }

            override fun onActionItemClicked(mode: ActionMode, item: MenuItem) = false

            override fun onDestroyActionMode(mode: ActionMode) {
                if (mode === selection) {
                    selection = null
                    selectAll = null
                    bounds = null
                    onMenu(this@DocumentWebView, false)
                }
                callback.onDestroyActionMode(mode)
            }
        }, type)
    }

    fun readSelection(action: (String) -> Unit) {
        val mode = selection ?: return
        // Read only after the user taps an action. No clipboard round trip or JS interface.
        evaluateJavascript("$documentWindow.getSelection().toString()") { raw ->
            if (selection !== mode || !isAttachedToWindow) return@evaluateJavascript
            val text = decodeDocumentSelection(raw)
            mode.finish()
            if (text != null) action(text) else context.toast(tr("请重新选中文字"))
        }
    }

    override fun onDetachedFromWindow() {
        selection?.finish()
        super.onDetachedFromWindow()
    }
}
