package com.mobilegh.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer as FoundationSelectionContainer
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mobilegh.R
import com.mobilegh.data.Net
import com.mobilegh.data.Session
import com.mobilegh.data.TranslationEngine
import com.mobilegh.data.TranslationProviderKind
import com.mobilegh.i18n.I18n
import com.mobilegh.i18n.tr
import com.mobilegh.i18n.trc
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

internal val LocalTranslateSelection = staticCompositionLocalOf<((String) -> Unit)?> { null }
private val LocalMenuView = staticCompositionLocalOf<android.view.View?> { null }

@Composable
internal fun SelectionTranslationHost(content: @Composable () -> Unit) {
    var selection by remember(Session.generation) { mutableStateOf<String?>(null) }
    var quickInput by remember(Session.generation) { mutableStateOf<String?>(null) }
    val enabled = TranslationEngine.selectionEnabled
    val show = remember(Session.generation) { { text: String -> selection = text } }
    val openQuick = remember(Session.generation) { { initial: String -> quickInput = initial } }
    CompositionLocalProvider(
        LocalTranslateSelection provides if (enabled) show else null,
        LocalQuickTranslate provides openQuick,
    ) {
        SelectionMenuWindow { modifier ->
            Box(modifier, propagateMinConstraints = true) { content() }
        }
        if (enabled) selection?.let { text ->
            key(text) { TranslationComparison(text) { selection = null } }
        }
        quickInput?.let { initial ->
            QuickTranslateDialog(initial) { quickInput = null }
        }
    }
    LaunchedEffect(enabled) { if (!enabled) selection = null }
}

/** Dialogs have a separate view tree, so their menu traversal cannot reach AppRoot. */
@Composable
internal fun SelectionMenuWindow(
    show: ((String) -> Unit)? = LocalTranslateSelection.current,
    sensitive: Boolean = false,
    content: @Composable (Modifier) -> Unit,
) {
    // Keep normal editing commands even when a user reveals a password or token.
    if (sensitive) {
        SelectionToolbarHost(capture = null, translate = null, content)
        return
    }
    val view = LocalView.current
    if (LocalMenuView.current === view) {
        content(Modifier)
        return
    }
    val system = LocalClipboard.current
    val clipboard = remember(system) { SelectionClipboard(system) }
    CompositionLocalProvider(LocalMenuView provides view, LocalClipboard provides clipboard) {
        SelectionToolbarHost(clipboard.capture, show, content)
    }
}

@Composable
internal fun SelectionContainer(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    SelectionMenuWindow { menu -> FoundationSelectionContainer(modifier.then(menu), content) }
}

internal fun selectionTarget(source: String, preferred: String): String =
    if (normalizeTranslationLanguageTag(source) != preferred) preferred else if (preferred == "zh") "en" else "zh"

internal sealed interface ComparisonState {
    data object Loading : ComparisonState
    data class Ready(val translation: String, val provider: TranslationProviderKind? = null, val detectedSource: String? = null) : ComparisonState
    data class Failure(val message: String? = null) : ComparisonState
}

internal suspend fun compareSelection(
    original: String,
    source: String,
    target: String,
    translate: suspend (String) -> String,
): ComparisonState {
    if (source == target) return ComparisonState.Ready(original)
    return try {
        val result = StringBuilder()
        var start = 0
        while (start < original.length) {
            var end = minOf(start + 4096, original.length)
            if (end < original.length) {
                val newline = original.lastIndexOf('\n', end - 1)
                if (newline >= start + 2048) end = newline + 1
                if (original[end - 1].isHighSurrogate()) end--
            }
            result.append(translate(original.substring(start, end)))
            start = end
        }
        if (result.isBlank()) ComparisonState.Failure() else ComparisonState.Ready(result.toString())
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        ComparisonState.Failure(friendlyTranslationError(error))
    }
}

private val selectionTargetLanguages = TranslationEngine.targetLanguageOptions.filter { it.code != "auto" }

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TranslationComparison(text: String, dismiss: () -> Unit) {
    val preferred = TranslationEngine.effectiveTargetLanguage()
    val ctx = rememberCtx()
    val cache = LocalTranslationCache.current ?: remember { TranslationParagraphCache() }
    var requested by remember { mutableStateOf<String?>(null) }
    var providerOverride by remember { mutableStateOf<TranslationProviderKind?>(null) }
    var attempt by remember { mutableIntStateOf(0) }
    val localSource = remember(text) {
        TranslationEngine.detectLanguageLocally(text.take(1200))
            ?: if (text.any { it in '\u3400'..'\u9fff' }) "zh" else "en"
    }
    var detectedSource by remember(text) { mutableStateOf(localSource) }
    val target = requested ?: selectionTarget(localSource, preferred)
    val activeProvider = providerOverride ?: TranslationEngine.provider
    val scope = remember(activeProvider, TranslationEngine.configRevision) {
        "${Net.apiHost}:${Session.login.orEmpty()}:${activeProvider.name}:${TranslationEngine.configRevision}"
    }
    var progress by remember(text, requested, scope, attempt, preferred) { mutableStateOf("") }
    var state by remember(text, requested, scope, attempt, preferred) {
        mutableStateOf<ComparisonState>(ComparisonState.Loading)
    }

    LaunchedEffect(text, requested, scope, attempt, preferred) {
        try {
            val from = detectedSource
            val to = requested ?: selectionTarget(from, preferred)
            var usedProvider: TranslationProviderKind? = activeProvider
            var remoteDetected: String? = null
            val res = withContext(Dispatchers.Default) {
                val prefix = StringBuilder()
                compareSelection(text, if (requested != null) "" else from, to) { part ->
                    val cacheKey = TranslationParagraphCache.Key(scope, "auto", to, part)
                    val translated = cache.read(cacheKey) ?: run {
                        val out = TranslationEngine.translate(part, target = to, providerOverride = providerOverride, immediate = true) {
                            progress = prefix.toString() + it
                        }
                        usedProvider = out.provider
                        remoteDetected = out.detectedSource ?: remoteDetected
                        val src = out.detectedSource ?: from
                        polishTranslation(part, out.text, src, to).also { cache.write(cacheKey, it) }
                    }
                    prefix.append(translated)
                    translated
                }
            }
            if (remoteDetected != null) detectedSource = remoteDetected!!
            state = when (res) {
                is ComparisonState.Ready -> res.copy(provider = usedProvider, detectedSource = detectedSource)
                else -> res
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            state = ComparisonState.Failure(friendlyTranslationError(error))
        }
    }

    val ready = state as? ComparisonState.Ready
    val g = Gh.c
    GhDialog(
        tr("翻译对照"),
        dismiss,
        confirm = tr("复制译文"),
        confirmEnabled = ready != null,
        dismissText = tr("关闭"),
        onConfirm = { ready?.let { ctx.copy(it.translation, tr("已复制译文")) } },
    ) {
        Column(Modifier.verticalScrollWithBar(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (target == "zh" || target == "en") {
                    Segmented(
                        listOf(tr("译为中文"), tr("译为英文")),
                        if (target == "zh") 0 else 1,
                        Modifier.weight(1f),
                    ) { requested = if (it == 0) "zh" else "en" }
                } else {
                    Text(
                        tr("目标语言"),
                        Modifier.weight(1f),
                        color = g.fgMuted,
                        fontSize = 13.sp,
                    )
                }
                val langLabels = remember { selectionTargetLanguages.map { it.nativeName } }
                Dropdown(
                    TranslationEngine.languageLabel(target),
                    langLabels,
                    { idx -> requested = selectionTargetLanguages[idx].code },
                )
            }

            // 快捷切换引擎（遇到术语不满意时一键换引擎重译）
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                val quickProviders = buildList {
                    add(TranslationProviderKind.Auto to tr("自动"))
                    add(TranslationProviderKind.Bing to tr("必应"))
                    add(TranslationProviderKind.Google to "Google")
                    if (TranslationEngine.aiModel.isNotBlank() && (TranslationEngine.aiHasKey || TranslationEngine.aiBaseUrl.contains("127.0.0.1") || TranslationEngine.aiBaseUrl.contains("localhost"))) {
                        add(TranslationProviderKind.CustomAi to "AI")
                    }
                }
                quickProviders.forEach { (kind, label) ->
                    val selected = activeProvider == kind
                    FilterChipItem(label, selected) {
                        providerOverride = kind
                    }
                }
            }

            Text(
                "${tr("原文")} · ${TranslationEngine.languageLabel(detectedSource)}",
                color = g.fgMuted,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
            )
            SelectionContainer { Text(text, color = g.fg, fontSize = 14.sp, lineHeight = 20.sp) }
            HDivider()
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "${tr("译文")} · ${TranslationEngine.languageLabel(target)}",
                    Modifier.weight(1f),
                    color = g.fgMuted,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                )
                ready?.provider?.let { used ->
                    Text(TranslationEngine.shortProviderLabel(used), color = g.accent, fontSize = 11.sp)
                }
            }
            when (val result = state) {
                ComparisonState.Loading -> TranslationProgress(progress)
                is ComparisonState.Ready -> {
                    BilingualBlockFrame {
                        SelectionContainer { Text(result.translation, color = g.fg, fontSize = 14.sp, lineHeight = 21.sp) }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SectionActionChip(tr("复制双语")) {
                            ctx.copy("$text\n\n${result.translation}", tr("已复制双语对照"))
                        }
                    }
                }
                is ComparisonState.Failure -> {
                    Text(result.message ?: tr("翻译失败，请检查网络或换个翻译引擎"), color = g.danger, fontSize = 13.sp)
                    SectionActionChip(tr("重试")) { attempt++ }
                }
            }
        }
    }
}

/** 任意页面右上角菜单可呼出的自由文本快捷翻译弹窗 */
@Composable
private fun QuickTranslateDialog(initialText: String, dismiss: () -> Unit) {
    val g = Gh.c
    val ctx = rememberCtx()
    val preferred = TranslationEngine.effectiveTargetLanguage()
    var input by remember { mutableStateOf(initialText) }
    var target by remember { mutableStateOf(preferred) }
    var providerOverride by remember { mutableStateOf<TranslationProviderKind?>(null) }
    var submitSeq by remember { mutableIntStateOf(if (initialText.isNotBlank()) 1 else 0) }
    val revision = TranslationEngine.configRevision
    var progress by remember(submitSeq, target, providerOverride, revision) { mutableStateOf("") }
    var state by remember(submitSeq, target, providerOverride, revision) { mutableStateOf<ComparisonState?>(null) }

    LaunchedEffect(submitSeq, target, providerOverride, revision) {
        val text = input.trim()
        if (submitSeq == 0 || text.isEmpty()) return@LaunchedEffect
        state = ComparisonState.Loading
        try {
            val out = withContext(Dispatchers.Default) {
                TranslationEngine.translate(text, target = target, providerOverride = providerOverride, immediate = true) { progress = it }
            }
            val src = out.detectedSource ?: TranslationEngine.detectLanguageLocally(text) ?: "en"
            state = ComparisonState.Ready(polishTranslation(text, out.text, src, target), out.provider, src)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (error: Exception) {
            state = ComparisonState.Failure(friendlyTranslationError(error))
        }
    }

    val ready = state as? ComparisonState.Ready
    GhDialog(
        tr("快捷翻译"),
        dismiss,
        confirm = trc("翻译", "action"),
        confirmEnabled = input.isNotBlank() && state != ComparisonState.Loading,
        dismissText = tr("关闭"),
        onConfirm = { submitSeq++ },
    ) {
        Column(Modifier.verticalScrollWithBar(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(tr("目标语言"), color = g.fgMuted, fontSize = 13.sp, modifier = Modifier.weight(1f))
                val langLabels = remember { selectionTargetLanguages.map { it.nativeName } }
                Dropdown(
                    TranslationEngine.languageLabel(target),
                    langLabels,
                    { idx ->
                        target = selectionTargetLanguages[idx].code
                        if (input.isNotBlank()) submitSeq++
                    },
                )
            }
            GhField(
                value = input,
                onValueChange = { input = it; submitSeq = 0 },
                label = tr("输入或粘贴要翻译的文本"),
                singleLine = false,
                minLines = 3,
                labelAbove = true,
            )
            when (val res = state) {
                null -> Unit
                ComparisonState.Loading -> TranslationProgress(progress)
                is ComparisonState.Ready -> {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(tr("译文"), Modifier.weight(1f), color = g.fgMuted, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                        res.provider?.let { Text(TranslationEngine.shortProviderLabel(it), color = g.accent, fontSize = 11.sp) }
                    }
                    BilingualBlockFrame {
                        SelectionContainer { Text(res.translation, color = g.fg, fontSize = 14.sp, lineHeight = 21.sp) }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SectionActionChip(tr("复制译文")) { ctx.copy(res.translation, tr("已复制译文")) }
                        SectionActionChip(tr("复制双语")) { ctx.copy("${input.trim()}\n\n${res.translation}", tr("已复制双语对照")) }
                    }
                }
                is ComparisonState.Failure -> {
                    Text(res.message ?: tr("翻译失败，请检查网络或换个翻译引擎"), color = g.danger, fontSize = 13.sp)
                    SectionActionChip(tr("重试")) { submitSeq++ }
                }
            }
        }
    }
}

@Composable
private fun TranslationProgress(text: String) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (text.isBlank()) Text(tr("正在翻译…"), color = Gh.c.fgMuted, fontSize = 13.sp)
        else BilingualBlockFrame { Text(text, color = Gh.c.fg, fontSize = 14.sp, lineHeight = 21.sp) }
        LinearProgressIndicator(Modifier.fillMaxWidth())
    }
}

@Composable
private fun FilterChipItem(label: String, selected: Boolean, onClick: () -> Unit) {
    val g = Gh.c
    val shape = RoundedCornerShape(50)
    Box(
        Modifier
            .clip(shape)
            .background(if (selected) g.accentSubtle else g.canvasSubtle)
            .border(1.dp, if (selected) g.accent.copy(alpha = 0.6f) else g.borderMuted, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 5.dp),
    ) {
        Text(
            label,
            color = if (selected) g.accent else g.fgMuted,
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
        )
    }
}
