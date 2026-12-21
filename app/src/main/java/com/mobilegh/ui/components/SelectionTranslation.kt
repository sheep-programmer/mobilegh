package com.mobilegh.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.contextmenu.builder.item
import androidx.compose.foundation.text.contextmenu.data.TextContextMenuItem
import androidx.compose.foundation.text.contextmenu.data.TextContextMenuKeys
import androidx.compose.foundation.text.contextmenu.modifier.appendTextContextMenuComponents
import androidx.compose.foundation.text.contextmenu.modifier.filterTextContextMenuComponents
import androidx.compose.foundation.text.selection.SelectionContainer as FoundationSelectionContainer
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mobilegh.R
import com.mobilegh.data.Net
import com.mobilegh.data.OfflineTranslation
import com.mobilegh.data.Session
import com.mobilegh.i18n.I18n
import com.mobilegh.i18n.tr
import com.mobilegh.i18n.trf
import com.mobilegh.ui.theme.Gh
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Foundation 1.11 invokes Copy via CoroutineStart.UNDISPATCHED for both static and editable
 * text. Intercept exactly that call on the UI thread. No clipboard read, restore or pending flag. */
internal class SelectionCapture {
    private var capturing = false
    private var text: String? = null

    fun intercept(value: CharSequence?): Boolean {
        if (!capturing) return false
        text = value?.toString()?.takeIf { it.isNotBlank() }
        return true
    }

    fun extract(copy: () -> Unit): String? {
        capturing = true
        return try {
            copy()
            text
        } finally {
            capturing = false
            text = null
        }
    }
}

private class SelectionClipboard(private val delegate: Clipboard) : Clipboard by delegate {
    val capture = SelectionCapture()

    override suspend fun setClipEntry(clipEntry: ClipEntry?) {
        val data = clipEntry?.clipData
        if (!capture.intercept(data?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text)) {
            delegate.setClipEntry(clipEntry)
        }
    }
}

private val LocalTranslateSelection = staticCompositionLocalOf<((String) -> Unit)?> { null }
private val LocalMenuView = staticCompositionLocalOf<android.view.View?> { null }
private object TranslateKey

private fun Modifier.selectionMenu(clipboard: SelectionClipboard, show: (String) -> Unit): Modifier {
    // Builders run bottom up, then filters visit components in order. Bind only this menu's
    // Copy callback and release it with the menu. Passwords and empty selections have no Copy.
    var bindCopy: ((TextContextMenuItem) -> Unit)? = null
    var hasCopy = false
    return appendTextContextMenuComponents {
        hasCopy = false
        var copy: TextContextMenuItem? = null
        bindCopy = { copy = it }
        item(TranslateKey, tr("翻译")) {
            val selected = clipboard.capture.extract { copy?.onClick?.invoke(this) }
            // Foundation's Copy action closes its context menu before returning.
            selected?.let(show)
        }
    }.filterTextContextMenuComponents { component ->
        when (component.key) {
            TextContextMenuKeys.CopyKey -> if (component is TextContextMenuItem) {
                hasCopy = true
                bindCopy?.invoke(component)
            }
            TranslateKey -> {
                bindCopy = null
                return@filterTextContextMenuComponents hasCopy
            }
        }
        true
    }
}

@Composable
internal fun SelectionTranslationHost(content: @Composable () -> Unit) {
    var selection by remember(Session.generation) { mutableStateOf<String?>(null) }
    val enabled = Session.translateDocuments
    val show = remember(Session.generation) { { text: String -> selection = text } }
    CompositionLocalProvider(LocalTranslateSelection provides if (enabled) show else null) {
        SelectionMenuWindow { modifier ->
            Box(modifier, propagateMinConstraints = true) { content() }
        }
        if (enabled) selection?.let { text ->
            key(text) { TranslationComparison(text) { selection = null } }
        }
    }
    LaunchedEffect(enabled) { if (!enabled) selection = null }
}

/** Dialogs have a separate view tree, so their menu traversal cannot reach AppRoot. */
@Composable
internal fun SelectionMenuWindow(
    show: ((String) -> Unit)? = LocalTranslateSelection.current,
    content: @Composable (Modifier) -> Unit,
) {
    val view = LocalView.current
    val system = LocalClipboard.current
    val clipboard = remember(system) { SelectionClipboard(system) }
    val install = show != null && LocalMenuView.current !== view
    val menu = remember(clipboard, show, install) {
        if (install) Modifier.selectionMenu(clipboard, show) else Modifier
    }
    CompositionLocalProvider(
        LocalMenuView provides view,
        LocalClipboard provides if (install) clipboard else system,
    ) { content(menu) }
}

@Composable
internal fun SelectionContainer(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    if (LocalMenuView.current === LocalView.current || LocalTranslateSelection.current == null) {
        FoundationSelectionContainer(modifier, content)
    } else {
        SelectionMenuWindow { menu -> FoundationSelectionContainer(modifier.then(menu), content) }
    }
}

internal fun selectionTarget(source: String, preferred: String): String =
    if (normalizeTranslationLanguageTag(source) != preferred) preferred else if (preferred == "zh") "en" else "zh"

internal sealed interface ComparisonState {
    data object Loading : ComparisonState
    data class Ready(val translation: String) : ComparisonState
    data class Failure(val missingModel: String? = null) : ComparisonState
}

internal suspend fun compareSelection(
    original: String, source: String, target: String,
    translate: suspend (String) -> String,
): ComparisonState {
    if (source == target) return ComparisonState.Ready(original)
    return try {
        val result = StringBuilder()
        var start = 0
        while (start < original.length) {
            // The offline provider caps each IPC argument at 32,768 UTF-16 units.
            var end = minOf(start + 8192, original.length)
            if (end < original.length) {
                val newline = original.lastIndexOf('\n', end - 1)
                if (newline >= start + 4096) end = newline + 1
                if (original[end - 1].isHighSurrogate()) end--
            }
            result.append(translate(original.substring(start, end)))
            start = end
        }
        if (result.isBlank()) ComparisonState.Failure() else ComparisonState.Ready(result.toString())
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (missing: OfflineTranslation.ModelMissing) {
        ComparisonState.Failure(missing.language)
    } catch (_: Exception) {
        ComparisonState.Failure()
    }
}

@Composable
private fun TranslationComparison(text: String, dismiss: () -> Unit) {
    val preferred = if (I18n.isEnglish) "en" else "zh"
    val ctx = rememberCtx()
    val scope = remember { "${Net.apiHost}:${Session.login.orEmpty()}" }
    val cache = LocalTranslationCache.current ?: remember { TranslationParagraphCache() }
    var requested by remember { mutableStateOf<String?>(null) }
    var attempt by remember { mutableIntStateOf(0) }
    var source by remember { mutableStateOf<String?>(null) }
    val target = requested ?: source?.let { selectionTarget(it, preferred) } ?: preferred
    var state by remember(requested, attempt, preferred) { mutableStateOf<ComparisonState>(ComparisonState.Loading) }
    LaunchedEffect(requested, attempt, preferred) {
        try {
            val sample = text.take(1200)
            val from = source ?: normalizeTranslationLanguageTag(OfflineTranslation.identify(sample))
                ?: if (sample.any { it in '\u3400'..'\u9fff' }) "zh" else "en"
            source = from
            val to = requested ?: selectionTarget(from, preferred)
            state = withContext(Dispatchers.Default) {
                compareSelection(text, from, to) { part ->
                    val cacheKey = TranslationParagraphCache.Key(scope, from, to, part)
                    cache.read(cacheKey) ?: polishTranslation(part, OfflineTranslation.translate(from, to, part), from, to)
                        .also { cache.write(cacheKey, it) }
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (missing: OfflineTranslation.ModelMissing) {
            state = ComparisonState.Failure(missing.language)
        } catch (_: Exception) {
            state = ComparisonState.Failure()
        }
    }
    val ready = state as? ComparisonState.Ready
    GhDialog(tr("翻译对照"), dismiss, confirm = tr("复制译文"), confirmEnabled = ready != null,
        dismissText = tr("关闭"), onConfirm = { ready?.let { ctx.copy(it.translation) } }) {
        Column(Modifier.verticalScrollWithBar(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Segmented(listOf(tr("译为中文"), tr("译为英文")), if (target == "zh") 0 else 1, Modifier.fillMaxWidth()) {
                requested = if (it == 0) "zh" else "en"
            }
            Text(tr("原文"), color = Gh.c.fgMuted, fontSize = 13.sp)
            SelectionContainer { Text(text, color = Gh.c.fg) }
            HDivider()
            Text(tr("译文"), color = Gh.c.fgMuted, fontSize = 13.sp)
            when (val result = state) {
                ComparisonState.Loading -> Text(tr("正在翻译…"), color = Gh.c.fgMuted)
                is ComparisonState.Ready -> {
                    SelectionContainer { Text(result.translation, color = Gh.c.fg) }
                    Image(painterResource(if (Gh.c.dark) R.drawable.google_translation_attribution_dark else R.drawable.google_translation_attribution),
                        contentDescription = tr("由 Google 自动翻译"))
                }
                is ComparisonState.Failure -> {
                    Text(result.missingModel?.let {
                        trf("请在离线翻译设置下载{0}模型，当前显示原文", OfflineTranslation.languageName(it))
                    } ?: tr("翻译失败，正在显示原文"), color = Gh.c.fgMuted)
                    SectionActionChip(tr("重试")) { attempt++ }
                }
            }
        }
    }
}
