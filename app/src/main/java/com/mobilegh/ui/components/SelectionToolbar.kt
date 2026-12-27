package com.mobilegh.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.contextmenu.data.TextContextMenuItem
import androidx.compose.foundation.text.contextmenu.data.TextContextMenuKeys
import androidx.compose.foundation.text.contextmenu.data.TextContextMenuSession
import androidx.compose.foundation.text.contextmenu.provider.LocalTextContextMenuDropdownProvider
import androidx.compose.foundation.text.contextmenu.provider.LocalTextContextMenuToolbarProvider
import androidx.compose.foundation.text.contextmenu.provider.TextContextMenuDataProvider
import androidx.compose.foundation.text.contextmenu.provider.TextContextMenuProvider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import com.mobilegh.R
import com.mobilegh.i18n.tr
import com.mobilegh.i18n.trc
import com.mobilegh.ui.theme.Gh
import kotlinx.coroutines.CompletableDeferred
import kotlin.math.roundToInt

private class SelectionSession(val data: TextContextMenuDataProvider) : TextContextMenuSession {
    val closed = CompletableDeferred<Unit>()
    override fun close() { closed.complete(Unit) }
}

private class SelectionProvider : TextContextMenuProvider {
    var current by mutableStateOf<SelectionSession?>(null)
        private set

    override suspend fun showTextContextMenu(dataProvider: TextContextMenuDataProvider) {
        val session = SelectionSession(dataProvider)
        current?.close()
        current = session
        try {
            session.closed.await()
        } finally {
            if (current === session) current = null
        }
    }
}

@Composable
internal fun SelectionToolbarHost(
    capture: SelectionCapture?,
    translate: ((String) -> Unit)?,
    content: @Composable (Modifier) -> Unit,
) {
    val view = LocalView.current
    val provider = remember(view) { SelectionProvider() }
    var anchor by remember { mutableStateOf<LayoutCoordinates?>(null) }
    val modifier = remember { Modifier.onGloballyPositioned { anchor = it } }
    DisposableEffect(provider) { onDispose { provider.current?.close() } }
    CompositionLocalProvider(
        // A dialog or sheet cannot position its selection relative to another view tree.
        LocalTextContextMenuToolbarProvider providesComputed { provider.takeIf { LocalView.currentValue === view } },
        LocalTextContextMenuDropdownProvider providesComputed { provider.takeIf { LocalView.currentValue === view } },
    ) { content(modifier) }
    val session = provider.current ?: return
    // A long press on a link can also start Foundation's word selection on the same frame.
    val focus = LocalFocusManager.current
    if (LinkMenu.url != null) {
        LaunchedEffect(session) {
            focus.clearFocus()
            session.close()
        }
        return
    }
    BackHandler {
        focus.clearFocus()
        session.close()
    }
    val coordinates = anchor?.takeIf { it.isAttached } ?: return
    val items = session.data.data().components.filterIsInstance<TextContextMenuItem>()
    if (items.isEmpty()) return
    val bounds = session.data.contentBounds(coordinates)
    val windowBounds = bounds.translate(coordinates.localToWindow(bounds.topLeft) - bounds.topLeft)
    val context = LocalContext.current

    // Only use Foundation's editing operations. Classifier suggestions and PROCESS_TEXT
    // entries can both launch other apps, even when their labels match our own actions.
    fun item(key: Any) = items.firstOrNull { it.key == key }
    val copy = item(TextContextMenuKeys.CopyKey)
    fun selected(action: (String) -> Unit) {
        val text = capture?.extract { copy?.onClick?.invoke(session) }
        if (text != null) action(text) else context.toast(tr("请重新选中文字"))
    }
    key(session) {
        SelectionPopup(windowBounds, buildList {
            if (copy != null) {
                add(SelectionAction(tr("复制")) { copy.onClick(session) })
                if (translate != null) add(translateAction { selected(translate) })
            }
            item(TextContextMenuKeys.CutKey)?.let { add(SelectionAction(tr("剪切")) { it.onClick(session) }) }
            item(TextContextMenuKeys.PasteKey)?.let { add(SelectionAction(tr("粘贴")) { it.onClick(session) }) }
            item(TextContextMenuKeys.SelectAllKey)?.let { add(SelectionAction(tr("全选")) { it.onClick(session) }) }
            if (copy != null && capture != null) {
                add(SelectionAction(tr("分享")) { selected { context.shareSelection(it) } })
            }
            item(TextContextMenuKeys.AutofillKey)?.let { add(SelectionAction(it.label) { it.onClick(session) }) }
        })
    }
}

internal fun android.content.Context.shareSelection(text: String) {
    try {
        share(text)
    } catch (_: RuntimeException) {
        toast(tr("分享失败"))
    }
}

internal class SelectionAction(val label: String, val accented: Boolean = false, val click: () -> Unit)

internal fun translateAction(click: () -> Unit) = SelectionAction(trc("翻译", "action"), true, click)

internal class SelectionPosition(private val bounds: Rect, private val gap: Int) : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect,
        windowSize: IntSize,
        layoutDirection: LayoutDirection,
        popupContentSize: IntSize,
    ): IntOffset {
        val maxX = (windowSize.width - popupContentSize.width - gap).coerceAtLeast(gap)
        val maxY = (windowSize.height - popupContentSize.height - gap).coerceAtLeast(gap)
        val x = (bounds.center.x - popupContentSize.width / 2f).roundToInt()
        val above = bounds.top.roundToInt() - popupContentSize.height - gap
        val below = bounds.bottom.roundToInt() + gap
        val y = if (above >= gap || below > maxY) above else below
        return IntOffset(x.coerceIn(gap, maxX), y.coerceIn(gap, maxY))
    }
}

/** Non-focusable so the editor, selection handles and the IME keep receiving input. */
@Composable
internal fun SelectionPopup(bounds: Rect, actions: List<SelectionAction>) {
    if (actions.isEmpty() || !bounds.isFinite) return
    val gap = with(LocalDensity.current) { 8.dp.roundToPx() }
    val g = Gh.c
    Popup(
        popupPositionProvider = remember(bounds, gap) { SelectionPosition(bounds, gap) },
        properties = PopupProperties(focusable = false, dismissOnClickOutside = false),
    ) {
        Surface(
            modifier = Modifier.padding(horizontal = 8.dp).testTag("selection-toolbar"),
            color = if (g.dark) g.canvasSubtle else g.canvas,
            shape = RoundedCornerShape(12.dp),
            border = BorderStroke(1.dp, g.border),
            shadowElevation = 4.dp,
        ) {
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 4.dp)) {
                actions.forEach { action ->
                    val color = if (action.accented) g.accent else g.fg
                    Row(
                        Modifier.clip(RoundedCornerShape(8.dp)).clickable(role = Role.Button, onClick = action.click)
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp).padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally),
                    ) {
                        if (action.accented) Oc(R.drawable.oc_translate, color, 16.dp)
                        Text(action.label, color = color, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1)
                    }
                }
            }
        }
    }
}
