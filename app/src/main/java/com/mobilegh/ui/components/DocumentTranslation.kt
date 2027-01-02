package com.mobilegh.ui.components

import com.mobilegh.data.ByteBudgetLruCache
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onVisibilityChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mobilegh.R
import com.mobilegh.data.AppLog
import com.mobilegh.data.Net
import com.mobilegh.data.ReadmeTranslations
import com.mobilegh.data.Session
import com.mobilegh.data.TranslationDisplayMode
import com.mobilegh.data.TranslationEngine
import com.mobilegh.data.TranslationProviderKind
import com.mobilegh.i18n.tr
import com.mobilegh.ui.theme.Gh
import java.util.IdentityHashMap
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal suspend fun translateDocumentBlocks(
    blocks: List<HtmlBlock>,
    translate: suspend (String) -> String,
): List<HtmlBlock> {
    return mapDocumentInlines(blocks) { translateInlineRuns(it, translate) }
}

private suspend fun mapDocumentInlines(
    blocks: List<HtmlBlock>,
    inlines: suspend (List<Inline>) -> List<Inline>,
): List<HtmlBlock> = blocks.map { block ->
    when (block) {
        is HtmlBlock.Heading -> block.copy(inlines = inlines(block.inlines))
        is HtmlBlock.Paragraph -> block.copy(inlines = inlines(block.inlines))
        is HtmlBlock.Quote -> block.copy(blocks = mapDocumentInlines(block.blocks, inlines))
        is HtmlBlock.Aligned -> block.copy(blocks = mapDocumentInlines(block.blocks, inlines))
        is HtmlBlock.Alert -> block.copy(children = mapDocumentInlines(block.children, inlines))
        is HtmlBlock.ListBlock -> block.copy(items = block.items.map { mapDocumentInlines(it, inlines) })
        is HtmlBlock.Details -> block.copy(summary = inlines(block.summary), blocks = mapDocumentInlines(block.blocks, inlines))
        is HtmlBlock.Table -> block.copy(header = block.header.map { inlines(it) }, rows = block.rows.map { row -> row.map { inlines(it) } })
        else -> block
    }
}

internal fun translationLanguageSample(parts: Sequence<String>): String = buildString {
    for (part in parts) {
        val remaining = 1200 - length
        if (remaining <= 1) break
        val text = preservedTokens.replace(part.take(1200), " ").trim()
        if (text.none(Char::isLetter)) continue
        if (isNotEmpty()) append(' ')
        append(text.take(1200 - length))
    }
}

internal fun normalizeTranslationLanguageTag(tag: String): String? {
    val clean = tag.trim().lowercase(java.util.Locale.ROOT)
    if (clean.isEmpty() || clean == "und" || clean.endsWith("-latn") || "-latn-" in clean) return null
    return when {
        clean == "zh" || clean.startsWith("zh-") -> "zh"
        clean == "en" || clean.startsWith("en-") -> "en"
        else -> clean.substringBefore('-')
    }
}

internal suspend fun resolveTranslationLanguage(
    sample: String,
    identify: suspend (String) -> String,
    documentLanguage: suspend () -> String?,
): String? {
    if (sample.isBlank()) return null
    val normalized = normalizeTranslationLanguageTag(identify(sample))
    return normalized ?: documentLanguage()
}

private val preservedTokens = Regex("""(?i)https?://[^\s<>]+|(?<![\p{L}\p{N}])@[a-z\d_-]+|[a-z\d_.-]+/[a-z\d_.-]+|\bv?\d+(?:\.\d+)+\b""")

private fun documentText(blocks: List<HtmlBlock>): Sequence<String> = sequence {
    suspend fun SequenceScope<String>.prose(parts: List<Inline>) {
        for (part in parts) if (part is Inline.Text && !part.style.code) {
            yield(part.text)
        }
    }
    for (block in blocks) when (block) {
        is HtmlBlock.Heading -> prose(block.inlines)
        is HtmlBlock.Paragraph -> prose(block.inlines)
        is HtmlBlock.Quote -> yieldAll(documentText(block.blocks))
        is HtmlBlock.Aligned -> yieldAll(documentText(block.blocks))
        is HtmlBlock.Alert -> yieldAll(documentText(block.children))
        is HtmlBlock.ListBlock -> for (item in block.items) yieldAll(documentText(item))
        is HtmlBlock.Details -> {
            prose(block.summary)
            yieldAll(documentText(block.blocks))
        }
        is HtmlBlock.Table -> {
            for (cell in block.header) prose(cell)
            for (row in block.rows) for (cell in row) prose(cell)
        }
        else -> Unit
    }
}

// Treat styles as boundaries within a run, rather than translating each styled fragment separately.
private val translationMarker = Regex("""(?i)[\[［]\s*X\s*Q\s*([0-9]+)\s*X\s*[\]］]""")
private val plainStyle = InlineStyle()

private sealed interface TranslationMarker {
    data class Open(val style: InlineStyle) : TranslationMarker
    data object Close : TranslationMarker
    data class Literal(val text: Inline.Text) : TranslationMarker
}

private suspend fun translateInlineRuns(parts: List<Inline>, translate: suspend (String) -> String): List<Inline> {
    val output = mutableListOf<Inline>()
    val run = mutableListOf<Inline.Text>()
    suspend fun flush() {
        if (run.isEmpty()) return
        output += translateRun(run, translate)
        run.clear()
    }
    for (part in parts) {
        if (part is Inline.Text) run.add(part) else {
            // Images and explicit newlines stay in their original position.
            flush()
            output.add(part)
        }
    }
    flush()
    return output
}

private suspend fun translateRun(parts: List<Inline.Text>, translate: suspend (String) -> String): List<Inline.Text> {
    suspend fun fallback() = parts.map { part ->
        if (part.style.code) part else part.copy(text = translateProse(part.text, translate))
    }
    if (parts.any { translationMarker.containsMatchIn(it.text) } ||
        parts.sumOf { it.text.length.toLong() } > 12_000) return fallback()

    val markers = mutableListOf<TranslationMarker>()
    var hasProse = false
    val input = buildString {
        fun mark(marker: TranslationMarker) {
            append("[XQ").append(markers.size).append("X]")
            markers.add(marker)
        }
        for (part in parts) {
            if (part.text.isEmpty()) continue
            if (part.style.code) {
                mark(TranslationMarker.Literal(part))
                continue
            }
            if (part.style != plainStyle) mark(TranslationMarker.Open(part.style))
            var offset = 0
            fun prose(end: Int) {
                val text = part.text.substring(offset, end)
                hasProse = hasProse || text.any(Char::isLetter)
                append(text)
            }
            for (token in preservedTokens.findAll(part.text)) {
                prose(token.range.first)
                mark(TranslationMarker.Literal(part.copy(text = token.value)))
                offset = token.range.last + 1
            }
            prose(part.text.length)
            if (part.style != plainStyle) mark(TranslationMarker.Close)
        }
    }
    if (!hasProse) return parts
    val request = input.trim()
    if (request.length > 12_288) return fallback()
    val translated = translate(request)
    if (translated.isBlank() || translated == request) {
        return if (markers.isNotEmpty()) fallback() else parts
    }

    val output = mutableListOf<Inline.Text>()
    fun add(text: String, style: InlineStyle) {
        if (text.isEmpty()) return
        val last = output.lastOrNull()
        if (last != null && last.style == style && !style.code) {
            output[output.lastIndex] = last.copy(text = last.text + text)
        } else output.add(Inline.Text(text, style))
    }

    val seen = mutableSetOf<Int>()
    var current: TranslationMarker.Open? = null
    var expectedClose = -1
    var offset = 0
    val text = input.takeWhile(Char::isWhitespace) + translated.trim() + input.takeLastWhile(Char::isWhitespace)
    for (match in translationMarker.findAll(text)) {
        val id = match.groupValues[1].toIntOrNull() ?: return fallback()
        val marker = markers.getOrNull(id) ?: return fallback()
        if (!seen.add(id)) return fallback()
        add(text.substring(offset, match.range.first), current?.style ?: plainStyle)
        when (marker) {
            is TranslationMarker.Open -> {
                if (current != null) return fallback()
                current = marker
                expectedClose = (id + 1 until markers.size).first { markers[it] == TranslationMarker.Close }
            }
            TranslationMarker.Close -> {
                if (id != expectedClose) return fallback()
                current = null
                expectedClose = -1
            }
            is TranslationMarker.Literal -> {
                if (marker.text.style != (current?.style ?: plainStyle) && !marker.text.style.code) return fallback()
                if (marker.text.style.code && current != null) return fallback()
                add(marker.text.text, marker.text.style)
            }
        }
        offset = match.range.last + 1
    }
    if (current != null || seen.size != markers.size) return fallback()
    add(text.substring(offset), plainStyle)
    return output
}

private suspend fun translateProse(text: String, translate: suspend (String) -> String): String = buildString {
    suspend fun appendProse(segment: String) {
        val content = segment.trim()
        if (content.none(Char::isLetter)) {
            append(segment)
            return
        }
        val start = segment.indexOf(content)
        append(segment.substring(0, start))
        append(translate(content).ifBlank { content })
        append(segment.substring(start + content.length))
    }
    var offset = 0
    for (token in preservedTokens.findAll(text)) {
        appendProse(text.substring(offset, token.range.first))
        append(token.value)
        offset = token.range.last + 1
    }
    appendProse(text.substring(offset))
}

// 同屏短文本可一起进入引擎的 16 条合并窗口。预取并发另计，留出网络连接给前台。
private val translationJobs = Semaphore(16)
private val translationPrefetchJobs = Semaphore(2)

// 引擎可能只调整了空格、标点或大小写，这时保留原来的文字和样式。
internal fun hasTranslationChange(original: String, result: String): Boolean {
    if (result == original || result.none(Char::isLetter)) return false
    return !original.filter(Char::isLetterOrDigit).equals(result.filter(Char::isLetterOrDigit), ignoreCase = true)
}

private fun List<Inline>.asTranslationOf(original: List<Inline>): List<Inline> {
    if (this == original) return original
    fun prose(parts: List<Inline>) = buildString {
        for (part in parts) if (part is Inline.Text && !part.style.code) append(part.text)
    }
    if (!hasTranslationChange(prose(original), prose(this))) return original
    return map { part ->
        if (part is Inline.Text && !part.style.code && part.text.any(Char::isLetter)) {
            part.copy(translated = true)
        } else part
    }
}

internal fun isTranslatableHtmlBlock(block: HtmlBlock): Boolean = when (block) {
    is HtmlBlock.Code,
    is HtmlBlock.Image,
    is HtmlBlock.ImageRow,
    is HtmlBlock.Video,
    is HtmlBlock.AttachmentLink,
    is HtmlBlock.YouTube,
    is HtmlBlock.Web,
    HtmlBlock.Rule,
    -> false
    else -> true
}

/** 同步检查单个 inline 片段列表能否全部命中缓存（用于首帧零闪烁直接展示译文）。 */
private fun collectInlineRequests(
    parts: List<Inline>,
    out: MutableList<String>,
) {
    val run = mutableListOf<Inline.Text>()
    fun flush() {
        if (run.isEmpty()) return
        if (run.any { translationMarker.containsMatchIn(it.text) } ||
            run.sumOf { it.text.length.toLong() } > 12_000) {
            for (part in run) {
                if (part.style.code) continue
                collectProseSegments(part.text, out)
            }
            run.clear()
            return
        }
        var markerCount = 0
        var hasProse = false
        val input = buildString {
            fun mark() {
                append("[XQ").append(markerCount++).append("X]")
            }
            for (part in run) {
                if (part.text.isEmpty()) continue
                if (part.style.code) {
                    mark()
                    continue
                }
                if (part.style != plainStyle) mark()
                var offset = 0
                fun prose(end: Int) {
                    val text = part.text.substring(offset, end)
                    hasProse = hasProse || text.any(Char::isLetter)
                    append(text)
                }
                for (token in preservedTokens.findAll(part.text)) {
                    prose(token.range.first)
                    mark()
                    offset = token.range.last + 1
                }
                prose(part.text.length)
                if (part.style != plainStyle) mark()
            }
        }
        if (hasProse) {
            val req = input.trim()
            if (req.length <= 12_288) {
                out += req
            } else {
                for (part in run) {
                    if (!part.style.code) collectProseSegments(part.text, out)
                }
            }
        }
        run.clear()
    }
    for (part in parts) {
        if (part is Inline.Text) run.add(part) else flush()
    }
    flush()
}

private fun collectProseSegments(text: String, out: MutableList<String>) {
    var offset = 0
    fun addSegment(segment: String) {
        val content = segment.trim()
        if (content.any(Char::isLetter)) out += content
    }
    for (token in preservedTokens.findAll(text)) {
        addSegment(text.substring(offset, token.range.first))
        offset = token.range.last + 1
    }
    addSegment(text.substring(offset))
}

private fun visitBlockInlines(block: HtmlBlock, visitor: (List<Inline>) -> Unit) {
    when (block) {
        is HtmlBlock.Heading -> visitor(block.inlines)
        is HtmlBlock.Paragraph -> visitor(block.inlines)
        is HtmlBlock.Quote -> block.blocks.forEach { visitBlockInlines(it, visitor) }
        is HtmlBlock.Aligned -> block.blocks.forEach { visitBlockInlines(it, visitor) }
        is HtmlBlock.Alert -> block.children.forEach { visitBlockInlines(it, visitor) }
        is HtmlBlock.ListBlock -> block.items.forEach { item -> item.forEach { visitBlockInlines(it, visitor) } }
        is HtmlBlock.Details -> {
            visitor(block.summary)
            block.blocks.forEach { visitBlockInlines(it, visitor) }
        }
        is HtmlBlock.Table -> {
            block.header.forEach(visitor)
            block.rows.forEach { row -> row.forEach(visitor) }
        }
        else -> Unit
    }
}

/** 纯同步、无协程开销的缓存块组装工具：仅在后台线程（Dispatchers.Default）调用，绝不阻塞主线程。 */
private fun mapBlockInlinesSync(
    block: HtmlBlock,
    inlines: (List<Inline>) -> List<Inline>?,
): HtmlBlock? = when (block) {
    is HtmlBlock.Heading -> inlines(block.inlines)?.let { block.copy(inlines = it) }
    is HtmlBlock.Paragraph -> inlines(block.inlines)?.let { block.copy(inlines = it) }
    is HtmlBlock.Quote -> mapBlocksInlinesSync(block.blocks, inlines)?.let { block.copy(blocks = it) }
    is HtmlBlock.Aligned -> mapBlocksInlinesSync(block.blocks, inlines)?.let { block.copy(blocks = it) }
    is HtmlBlock.Alert -> mapBlocksInlinesSync(block.children, inlines)?.let { block.copy(children = it) }
    is HtmlBlock.ListBlock -> {
        val mapped = ArrayList<List<HtmlBlock>>(block.items.size)
        for (item in block.items) {
            val m = mapBlocksInlinesSync(item, inlines) ?: return null
            mapped.add(m)
        }
        block.copy(items = mapped)
    }
    is HtmlBlock.Details -> {
        val s = inlines(block.summary) ?: return null
        val b = mapBlocksInlinesSync(block.blocks, inlines) ?: return null
        block.copy(summary = s, blocks = b)
    }
    is HtmlBlock.Table -> {
        val h = ArrayList<List<Inline>>(block.header.size)
        for (cell in block.header) {
            h.add(inlines(cell) ?: return null)
        }
        val rows = ArrayList<List<List<Inline>>>(block.rows.size)
        for (row in block.rows) {
            val mappedRow = ArrayList<List<Inline>>(row.size)
            for (cell in row) {
                mappedRow.add(inlines(cell) ?: return null)
            }
            rows.add(mappedRow)
        }
        block.copy(header = h, rows = rows)
    }
    else -> block
}

private fun mapBlocksInlinesSync(
    blocks: List<HtmlBlock>,
    inlines: (List<Inline>) -> List<Inline>?,
): List<HtmlBlock>? {
    val out = ArrayList<HtmlBlock>(blocks.size)
    for (block in blocks) {
        out.add(mapBlockInlinesSync(block, inlines) ?: return null)
    }
    return out
}

private fun translateInlineRunsSync(parts: List<Inline>, lookup: (String) -> String?): List<Inline>? {
    val output = ArrayList<Inline>(parts.size)
    val run = ArrayList<Inline.Text>()
    fun flush(): Boolean {
        if (run.isEmpty()) return true
        val translated = translateRunSync(run, lookup) ?: return false
        output.addAll(translated)
        run.clear()
        return true
    }
    for (part in parts) {
        if (part is Inline.Text) run.add(part) else {
            if (!flush()) return null
            output.add(part)
        }
    }
    return if (flush()) output else null
}

private fun translateProseSync(text: String, lookup: (String) -> String?): String? {
    val sb = StringBuilder(text.length)
    fun appendProse(segment: String): Boolean {
        val content = segment.trim()
        if (content.none(Char::isLetter)) {
            sb.append(segment)
            return true
        }
        val translated = lookup(content) ?: return false
        val start = segment.indexOf(content)
        sb.append(segment, 0, start)
        sb.append(translated.ifBlank { content })
        sb.append(segment, start + content.length, segment.length)
        return true
    }
    var offset = 0
    for (token in preservedTokens.findAll(text)) {
        if (!appendProse(text.substring(offset, token.range.first))) return null
        sb.append(token.value)
        offset = token.range.last + 1
    }
    if (!appendProse(text.substring(offset))) return null
    return sb.toString()
}

private fun translateRunSync(parts: List<Inline.Text>, lookup: (String) -> String?): List<Inline.Text>? {
    fun fallback(): List<Inline.Text>? {
        val out = ArrayList<Inline.Text>(parts.size)
        for (part in parts) {
            if (part.style.code) {
                out.add(part)
            } else {
                val t = translateProseSync(part.text, lookup) ?: return null
                out.add(part.copy(text = t))
            }
        }
        return out
    }
    if (parts.any { translationMarker.containsMatchIn(it.text) } ||
        parts.sumOf { it.text.length.toLong() } > 12_000) return fallback()

    val markers = ArrayList<TranslationMarker>()
    var hasProse = false
    val input = buildString {
        fun mark(marker: TranslationMarker) {
            append("[XQ").append(markers.size).append("X]")
            markers.add(marker)
        }
        for (part in parts) {
            if (part.text.isEmpty()) continue
            if (part.style.code) {
                mark(TranslationMarker.Literal(part))
                continue
            }
            if (part.style != plainStyle) mark(TranslationMarker.Open(part.style))
            var offset = 0
            fun prose(end: Int) {
                val text = part.text.substring(offset, end)
                hasProse = hasProse || text.any(Char::isLetter)
                append(text)
            }
            for (token in preservedTokens.findAll(part.text)) {
                prose(token.range.first)
                mark(TranslationMarker.Literal(part.copy(text = token.value)))
                offset = token.range.last + 1
            }
            prose(part.text.length)
            if (part.style != plainStyle) mark(TranslationMarker.Close)
        }
    }
    if (!hasProse) return parts
    val request = input.trim()
    if (request.length > 12_288) return fallback()
    val translated = lookup(request) ?: return null
    if (translated.isBlank() || translated == request) {
        return if (markers.isNotEmpty()) fallback() else parts
    }

    val output = ArrayList<Inline.Text>(parts.size)
    fun add(text: String, style: InlineStyle) {
        if (text.isEmpty()) return
        val last = output.lastOrNull()
        if (last != null && last.style == style && !style.code) {
            output[output.lastIndex] = last.copy(text = last.text + text)
        } else output.add(Inline.Text(text, style))
    }

    val seen = HashSet<Int>(markers.size * 2 + 1)
    var current: TranslationMarker.Open? = null
    var expectedClose = -1
    var offset = 0
    val text = input.takeWhile(Char::isWhitespace) + translated.trim() + input.takeLastWhile(Char::isWhitespace)
    for (match in translationMarker.findAll(text)) {
        val id = match.groupValues[1].toIntOrNull() ?: return fallback()
        val marker = markers.getOrNull(id) ?: return fallback()
        if (!seen.add(id)) return fallback()
        add(text.substring(offset, match.range.first), current?.style ?: plainStyle)
        when (marker) {
            is TranslationMarker.Open -> {
                if (current != null) return fallback()
                current = marker
                expectedClose = (id + 1 until markers.size).first { markers[it] == TranslationMarker.Close }
            }
            TranslationMarker.Close -> {
                if (id != expectedClose) return fallback()
                current = null
                expectedClose = -1
            }
            is TranslationMarker.Literal -> {
                if (marker.text.style != (current?.style ?: plainStyle) && !marker.text.style.code) return fallback()
                if (marker.text.style.code && current != null) return fallback()
                add(marker.text.text, marker.text.style)
            }
        }
        offset = match.range.last + 1
    }
    if (current != null || seen.size != markers.size) return fallback()
    add(text.substring(offset), plainStyle)
    return output
}

private class IdentityBlockKey(val block: HtmlBlock) {
    override fun equals(other: Any?): Boolean = other is IdentityBlockKey && block === other.block
    override fun hashCode(): Int = System.identityHashCode(block)
}

@Stable
internal class DocumentTranslation(
    private val parsed: ParsedHtml,
    private val target: String,
    private val cache: TranslationParagraphCache,
    private val scope: String,
    private val renderedBlocks: List<HtmlBlock> = parsed.blocks,
    private val snapshot: ReadmeTranslations? = null,
) {
    private val languageLock = Mutex()
    @Volatile private var detected = false
    @Volatile private var source: String? = null
    @Volatile var lastProvider: TranslationProviderKind? = null
        private set

    // 状态内聚在 DocumentTranslation 上，避免 DocumentTranslationContent 顶层重组波及整条 LazyColumn
    var hasTranslated by mutableStateOf(false)
        private set
    var failed by mutableStateOf(false)
        private set
    var failedMessage by mutableStateOf<String?>(null)
        private set
    var attempt by mutableIntStateOf(0)
        private set

    private val blockIndices = IdentityHashMap<HtmlBlock, Int>().apply {
        renderedBlocks.forEachIndexed { idx, block -> put(block, idx) }
    }

    /** 已在后台完成拼装的块级结果缓存（O(1) 无锁读，主线程零正则、零 runBlocking、零拷贝）。 */
    private val translatedBlocks = ConcurrentHashMap<IdentityBlockKey, HtmlBlock>()
    private val prefetchScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    fun markTranslated() {
        if (!hasTranslated) hasTranslated = true
    }

    fun markFailed(message: String) {
        failedMessage = message
        failed = true
    }

    fun retry() {
        failed = false
        failedMessage = null
        attempt++
    }

    fun close() {
        prefetchScope.cancel()
    }

    private fun computeDocumentLanguageSync(): String? {
        if (!detected) {
            val filtered = documentText(parsed.blocks).filter { line ->
                // 跳过顶部的多语言切换栏（如 "English | Español | 简体中文 | ..."），避免整篇语言被误判
                line.count { it == '|' } < 3
            }
            val sample = translationLanguageSample(filtered).ifBlank {
                translationLanguageSample(documentText(parsed.blocks))
            }
            if (sample.isNotBlank()) source = TranslationEngine.detectLanguageLocally(sample)
            detected = true
        }
        return source
    }

    private suspend fun documentLanguage(): String? {
        if (detected) return source
        return languageLock.withLock {
            if (!detected) snapshot?.restore()
            computeDocumentLanguageSync()
        }
    }

    private fun resolveLanguageForParts(parts: List<Inline>, docLang: String?): String? {
        val sample = translationLanguageSample(
            parts.asSequence().filterIsInstance<Inline.Text>().filterNot { it.style.code }.map { it.text },
        )
        if (sample.isBlank()) return target // 无可译文本，跳过
        val localLang = TranslationEngine.detectLanguageLocally(sample)
        val fallback = if (localLang == null || (localLang != target && sample.length < 20)) docLang else null
        return localLang ?: fallback
    }

    private fun hintSource(language: String?): String? =
        if (language == "en" || language == "zh" || language == "ja" || language == "ko" || language == "ru") language else null

    private fun readCachedPolished(language: String?, text: String): String? {
        val key = TranslationParagraphCache.Key(scope, language ?: "auto", target, text)
        cache.read(key)?.let { return it }
        snapshot?.read(key.source, text)?.let { cached ->
            cache.write(key, cached)
            return cached
        }
        val mem = TranslationEngine.peekCache(text, target = target, source = hintSource(language)) ?: return null
        lastProvider = mem.provider
        val src = mem.detectedSource ?: language ?: "en"
        return polishTranslation(text, mem.text, src, target).also { cache.write(key, it) }
    }

    private fun saveTranslation(language: String?, text: String, value: String) {
        val key = TranslationParagraphCache.Key(scope, language ?: "auto", target, text)
        cache.write(key, value)
        snapshot?.put(key.source, text, value)
    }

    private fun storeTranslatedBlock(block: HtmlBlock, translated: HtmlBlock): HtmlBlock {
        translatedBlocks[IdentityBlockKey(block)] = translated
        cache.writeBlock(scope, target, block, translated)
        return translated
    }

    /** 在后台线程用已命中的字符串缓存纯同步拼装整块译文，不调用 runBlocking。 */
    private fun assembleFromCache(block: HtmlBlock, docLang: String?): HtmlBlock? {
        if (!isTranslatableHtmlBlock(block)) return block
        val assembled = mapBlockInlinesSync(block) { parts ->
            val language = resolveLanguageForParts(parts, docLang)
            if (language == target) parts
            else translateInlineRunsSync(parts) { req -> readCachedPolished(language, req) }?.asTranslationOf(parts)
        } ?: return null
        return storeTranslatedBlock(block, assembled)
    }

    /** 组合时只查已排好的块，语种检测、拼装和磁盘读取留在后台。 */
    fun tryTranslateCached(block: HtmlBlock): HtmlBlock? {
        if (!isTranslatableHtmlBlock(block)) return block
        val key = IdentityBlockKey(block)
        translatedBlocks[key]?.let { return it }
        return cache.readBlock(scope, target, block)?.also { translatedBlocks[key] = it }
    }

    /**
     * 批量预取多个块的所有未命中文本（按源语言分组一次发出 `translateBatch`），
     * 让整屏内容或表格/列表所有条目在单次往返内完成翻译。
     */
    suspend fun prefetchBlocks(blocks: List<HtmlBlock>, coalesce: Boolean = false) = withContext(Dispatchers.Default) {
        if (blocks.isEmpty()) return@withContext
        val docLang = documentLanguage()
        val grouped = LinkedHashMap<String?, LinkedHashSet<String>>()
        val buf = ArrayList<String>()
        for (block in blocks) {
            if (!isTranslatableHtmlBlock(block)) continue
            if (tryTranslateCached(block) != null) continue
            visitBlockInlines(block) { parts ->
                val language = resolveLanguageForParts(parts, docLang)
                if (language == target) return@visitBlockInlines
                buf.clear()
                collectInlineRequests(parts, buf)
                for (req in buf) {
                    if (readCachedPolished(language, req) == null) {
                        grouped.getOrPut(language) { LinkedHashSet() }.add(req)
                    }
                }
            }
        }
        if (grouped.isEmpty()) return@withContext
        coroutineScope {
            grouped.entries.map { (lang, textsSet) ->
                async {
                    val list = textsSet.toList()
                    val outputs = TranslationEngine.translateBatch(
                        texts = list,
                        target = target,
                        source = hintSource(lang),
                        coalesce = coalesce,
                    )
                    list.forEachIndexed { idx, req ->
                        val out = outputs[idx]
                        lastProvider = out.provider
                        val src = out.detectedSource ?: lang ?: "en"
                        val polished = polishTranslation(req, out.text, src, target)
                        saveTranslation(lang, req, polished)
                    }
                }
            }.awaitAll()
        }
    }

    private data class Window(val index: Int, val ahead: Int, val behind: Int)

    // 快速滚动或一屏同时完成多个块时只保留最新位置，每篇文档最多一批后台任务。
    private val windows by lazy {
        val queue = Channel<Window>(Channel.CONFLATED)
        prefetchScope.launch {
            for (first in queue) {
                delay(40)
                translationPrefetchJobs.withPermit {
                    val window = queue.tryReceive().getOrNull() ?: first
                    val from = (window.index - window.behind).coerceAtLeast(0)
                    val to = (window.index + window.ahead).coerceAtMost(renderedBlocks.lastIndex)
                    val batch = (from..to).mapNotNull { index ->
                        renderedBlocks[index].takeIf {
                            index != window.index && isTranslatableHtmlBlock(it) && tryTranslateCached(it) == null
                        }
                    }
                    if (batch.isEmpty()) return@withPermit
                    try {
                        prefetchBlocks(batch, coalesce = true)
                        val docLang = documentLanguage()
                        for (block in batch) {
                            if (tryTranslateCached(block) == null) assembleFromCache(block, docLang)
                        }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        // 预取失败不影响当前正文，进入视口时按正常路径重试。
                    }
                }
            }
        }
        queue
    }

    fun launchPrefetchAhead(anchorBlock: HtmlBlock, ahead: Int = 8, behind: Int = 2) {
        if (renderedBlocks.size <= 1) return
        val index = blockIndices[anchorBlock] ?: return
        windows.trySend(Window(index, ahead, behind))
    }

    fun blockIndex(block: HtmlBlock): Int? = blockIndices[block]

    /** 大纲与正文直接使用同一个标题块，避免再次翻译已处理的行内代码和链接。 */
    suspend fun translatedHeadings(
        document: RepoReadmeDocument,
        headings: List<ReadmeHeading>,
    ): List<ReadmeHeading> = withContext(Dispatchers.Default) {
        val blocks = headings.map { document.headingFor(it.anchor) }
        prefetchBlocks(blocks.filterNotNull(), coalesce = true)
        headings.mapIndexed { index, heading ->
            val original = blocks[index] ?: return@mapIndexed heading
            val result = translate(original) as HtmlBlock.Heading
            if (result == original) return@mapIndexed heading
            val title = buildString {
                result.inlines.forEach {
                    when (it) {
                        is Inline.Text -> append(it.text)
                        is Inline.Break -> append(' ')
                        else -> Unit
                    }
                }
            }.trim()
            if (title.isEmpty()) heading else heading.copy(text = title)
        }
    }

    suspend fun translate(block: HtmlBlock): HtmlBlock {
        tryTranslateCached(block)?.let { return it }
        return withContext(Dispatchers.Default) {
            val docLang = documentLanguage()
            // 若字符串已在 L1 缓存或刚被后台预取落盘，免进信号量直接后台组装
            assembleFromCache(block, docLang) ?: translationJobs.withPermit {
                // 第一阶段：收集整个块未命中文本并走 12ms 微批合并，让同屏所有可见块合为 1 次 HTTP 往返同时呈现
                prefetchBlocks(listOf(block), coalesce = true)
                // 第二阶段：优先纯内存同步组装；若含大量行内标记导致译文标记损坏或回原文，把所有分段正文一次打包批量翻译再组装。
                assembleFromCache(block, docLang) ?: run {
                    val fallbackGrouped = LinkedHashMap<String?, LinkedHashSet<String>>()
                    val segs = ArrayList<String>()
                    visitBlockInlines(block) { parts ->
                        val language = resolveLanguageForParts(parts, docLang)
                        if (language == target) return@visitBlockInlines
                        for (part in parts) {
                            if (part is Inline.Text && !part.style.code) {
                                segs.clear()
                                collectProseSegments(part.text, segs)
                                for (seg in segs) {
                                    if (readCachedPolished(language, seg) == null) {
                                        fallbackGrouped.getOrPut(language) { LinkedHashSet() }.add(seg)
                                    }
                                }
                            }
                        }
                    }
                    if (fallbackGrouped.isNotEmpty()) {
                        coroutineScope {
                            fallbackGrouped.entries.map { (lang, textsSet) ->
                                async {
                                    val list = textsSet.toList()
                                    val outputs = TranslationEngine.translateBatch(
                                        texts = list,
                                        target = target,
                                        source = hintSource(lang),
                                        coalesce = true,
                                    )
                                    list.forEachIndexed { idx, req ->
                                        val out = outputs[idx]
                                        lastProvider = out.provider
                                        val src = out.detectedSource ?: lang ?: "en"
                                        val polished = polishTranslation(req, out.text, src, target)
                                        saveTranslation(lang, req, polished)
                                    }
                                }
                            }.awaitAll()
                        }
                    }
                    assembleFromCache(block, docLang) ?: mapDocumentInlines(listOf(block)) { parts ->
                        val language = resolveLanguageForParts(parts, docLang)
                        if (language == target) return@mapDocumentInlines parts
                        translateInlineRuns(parts) { text ->
                            readCachedPolished(language, text) ?: run {
                                val output = TranslationEngine.translate(
                                    text = text,
                                    target = target,
                                    source = hintSource(language),
                                )
                                lastProvider = output.provider
                                val src = output.detectedSource ?: language ?: "en"
                                polishTranslation(text, output.text, src, target).also {
                                    saveTranslation(language, text, it)
                                }
                            }
                        }.asTranslationOf(parts)
                    }.single().also { storeTranslatedBlock(block, it) }
                }
            }
        }
    }
}

/** 会话级内存缓存。重新解析时复用相同的段落和标题，包括链接、样式和锚点。 */
internal class TranslationParagraphCache {
    data class Key(val scope: String, val source: String, val target: String, val text: String)

    private class BlockKey(val scope: String, val target: String, val block: HtmlBlock) {
        // 不在 UI 线程遍历长列表或整张表格。
        private val byValue = block is HtmlBlock.Paragraph && block.inlines.size <= 64 ||
            block is HtmlBlock.Heading && block.inlines.size <= 64

        override fun equals(other: Any?): Boolean =
            other is BlockKey && target == other.target && scope == other.scope &&
                (block === other.block || byValue && block == other.block)

        override fun hashCode(): Int {
            var h = if (byValue) block.hashCode() else System.identityHashCode(block)
            h = 31 * h + target.hashCode()
            h = 31 * h + scope.hashCode()
            return h
        }
    }

    private val entries = ByteBudgetLruCache<Key, String>(8 * 1024 * 1024) { key, value ->
        128 + 2 * (key.scope.length + key.source.length + key.target.length + key.text.length + value.length)
    }

    private val blockEntries = ByteBudgetLruCache<BlockKey, HtmlBlock>(512) { _, _ -> 1 }

    fun read(key: Key): String? = entries.get(key)

    fun write(key: Key, value: String) {
        if (value.isNotBlank() && key.text.length <= 12_288 && value.length <= 12_288) {
            entries.put(key, value)
        }
    }

    fun readBlock(scope: String, target: String, block: HtmlBlock): HtmlBlock? =
        blockEntries.get(BlockKey(scope, target, block))

    fun writeBlock(scope: String, target: String, block: HtmlBlock, translated: HtmlBlock) {
        blockEntries.put(BlockKey(scope, target, block), translated)
    }

    fun clear() {
        entries.evictAll()
        blockEntries.evictAll()
    }
}

internal val LocalTranslationCache = staticCompositionLocalOf<TranslationParagraphCache?> { null }
private val LocalDocumentTranslation = staticCompositionLocalOf<DocumentTranslation?> { null }

@Composable
internal fun rememberTranslationScope(provider: TranslationProviderKind): String {
    val revision = TranslationEngine.configRevision
    return remember(Net.apiBase, Session.login, Session.generation, provider, revision) {
        "${Net.apiBase}:${Session.login.orEmpty()}:${Session.generation}:${provider.name}:$revision"
    }
}

private const val TITLE_BATCH = 12

internal fun readmeTitleBatches(size: Int, focus: Int): List<Int> {
    if (size == 0) return emptyList()
    val current = focus.coerceIn(0, size - 1) / TITLE_BATCH * TITLE_BATCH
    return listOf(current, current + TITLE_BATCH, current - TITLE_BATCH).filter { it in 0 until size }
}

@Composable
internal fun rememberReadmeTitles(
    document: RepoReadmeDocument,
    headings: List<ReadmeHeading>,
    focus: () -> Int = { 0 },
): List<ReadmeHeading> {
    val engine = LocalDocumentTranslation.current ?: return headings
    if (headings.isEmpty()) return headings
    var result by remember(engine, headings) { mutableStateOf(headings) }
    val batches by remember(headings, focus) { derivedStateOf { readmeTitleBatches(headings.size, focus()) } }
    // 只准备当前目录附近的标题，滑到其他章节时保留重叠批次。
    for (start in batches) key(start) {
        LaunchedEffect(engine, headings, engine.attempt) {
            val end = minOf(start + TITLE_BATCH, headings.size)
            val batch = try {
                engine.translatedHeadings(document, headings.subList(start, end))
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                // 大纲失败仍保留原文及导航，正文可独立完成。
                return@LaunchedEffect
            }
            result = result.toMutableList().apply { batch.forEachIndexed { i, title -> set(start + i, title) } }
        }
    }
    return result
}

/**
 * 页面翻译控制器：默认（[syncedToGlobal] = true）直接绑定全局翻译状态
 * （[Session.translateDocuments] + [TranslationEngine.defaultDisplayMode] + [TranslationEngine.targetLanguage]），
 * 在任意页面或悬浮球开启/关闭、切换双语或仅译文、调整目标语言时，所有页面同步生效。
 */
internal class PageTranslation(
    initialMode: TranslationDisplayMode = TranslationEngine.activeDisplayMode,
    private val syncedToGlobal: Boolean = true,
) {
    private var localMode by mutableStateOf(initialMode)
    private var localTargetOverride by mutableStateOf<String?>(null)

    var mode: TranslationDisplayMode
        get() = if (syncedToGlobal) TranslationEngine.activeDisplayMode else localMode
        set(value) {
            if (syncedToGlobal) TranslationEngine.setGlobalDisplayMode(value)
            else localMode = value
        }

    var targetOverride: String?
        get() = if (syncedToGlobal) TranslationEngine.targetLanguage.takeUnless { it == "auto" } else localTargetOverride
        set(value) {
            if (syncedToGlobal) TranslationEngine.selectTargetLanguage(value ?: "auto")
            else localTargetOverride = value
        }

    val selectedTargetCode: String
        get() = if (syncedToGlobal) TranslationEngine.targetLanguage else (localTargetOverride ?: "auto")

    val active: Boolean get() = mode != TranslationDisplayMode.Off

    // 顶栏和悬浮球读取 active。菜单里的当前屏幕提示才需要跟踪译文可见性。
    private val visibleTranslations = mutableSetOf<Any>()
    private var hasVisibleTranslation by mutableStateOf(false)
    val displayedMode: TranslationDisplayMode
        get() = if (hasVisibleTranslation) mode else TranslationDisplayMode.Off

    fun setTranslationVisible(token: Any, visible: Boolean) {
        if (visible) visibleTranslations.add(token) else visibleTranslations.remove(token)
        hasVisibleTranslation = visibleTranslations.isNotEmpty()
    }

    fun setEnabled(enabled: Boolean) {
        if (syncedToGlobal) Session.chooseDocumentTranslation(enabled)
        else localMode = if (enabled) TranslationEngine.defaultDisplayMode else TranslationDisplayMode.Off
    }

    fun toggleQuick() = setEnabled(!active)

    fun selectTarget(code: String) {
        targetOverride = code.takeUnless { it == "auto" }
    }

    fun effectiveTarget(): String = TranslationEngine.effectiveTargetLanguage(targetOverride)
}

internal class PageTranslationRegistry {
    private val map = androidx.compose.runtime.mutableStateMapOf<String, PageTranslation>()

    fun register(entryId: String, translation: PageTranslation) {
        map[entryId] = translation
    }

    fun unregister(entryId: String, translation: PageTranslation) {
        if (map[entryId] === translation) map.remove(entryId)
    }

    fun activeFor(entryId: String): PageTranslation? = map[entryId]
}

internal val LocalPageTranslation = staticCompositionLocalOf<PageTranslation?> { null }
internal val LocalPageTranslationRegistry = staticCompositionLocalOf<PageTranslationRegistry?> { null }
internal val LocalQuickTranslate = staticCompositionLocalOf<((String) -> Unit)?> { null }
internal val LocalInBilingualTranslation = staticCompositionLocalOf { false }

/** 每个实际渲染的译文独立登记。预取结果、折叠内容和已回收的列表项不参与计数。 */
@Composable
internal fun Modifier.trackTranslationVisibility(): Modifier {
    val page = LocalPageTranslation.current ?: return this
    val token = remember(page) { Any() }
    DisposableEffect(page, token) {
        onDispose { page.setTranslationVisible(token, false) }
    }
    return onVisibilityChanged(minDurationMs = 0, minFractionVisible = 0f) { visible ->
        page.setTranslationVisible(token, visible)
    }
}

@Composable
internal fun BilingualBlockFrame(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val g = Gh.c
    val bg = g.accent.copy(alpha = if (g.dark) 0.09f else 0.045f)
    val bar = g.accent.copy(alpha = if (g.dark) 0.65f else 0.55f)
    // 单次 drawBehind 绘制圆角底色与左侧强调竖条，既无 Skia clipRRect 裁剪开销，
    // 也避免包裹含 BoxWithConstraints 的表格/图片/引用块时触发 intrinsic measurement 崩溃。
    CompositionLocalProvider(LocalInBilingualTranslation provides true) {
        Column(
            modifier
                .fillMaxWidth()
                .drawBehind {
                    val r = 6.dp.toPx()
                    drawRoundRect(bg, cornerRadius = CornerRadius(r, r))
                    val barW = 3.dp.toPx()
                    val barR = 1.5.dp.toPx()
                    drawRoundRect(bar, topLeft = Offset.Zero, size = Size(barW, size.height), cornerRadius = CornerRadius(barR, barR))
                }
                .padding(start = 11.dp, end = 8.dp, top = 5.dp, bottom = 5.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            content()
        }
    }
}

/** 列表处于拖拽或惯性滑行时暂缓提交会改变行高的译文状态，待停稳（或最多等待 [maxWaitMs]）再一次性合帧落地，消除滑行掉帧与跳动。 */
internal suspend fun awaitScrollSettle(isScrolling: () -> Boolean, maxWaitMs: Long = 320L) {
    if (!isScrolling()) return
    withTimeoutOrNull(maxWaitMs) {
        snapshotFlow { !isScrolling() }.first { it }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TranslationDocumentHeader(
    engine: DocumentTranslation,
    mode: TranslationDisplayMode,
    provider: TranslationProviderKind,
    showInlineControls: Boolean,
) {
    if (!engine.failed && (!showInlineControls || !engine.hasTranslated)) return
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        if (showInlineControls && engine.hasTranslated) {
            val engineLabel = TranslationEngine.shortProviderLabel(engine.lastProvider ?: provider)
            val badge = "${TranslationEngine.modeLabel(mode)} · $engineLabel"
            Row(
                Modifier
                    .clip(RoundedCornerShape(50))
                    .background(Gh.c.accentSubtle.copy(alpha = if (Gh.c.dark) 0.55f else 0.7f))
                    .border(1.dp, Gh.c.accent.copy(alpha = 0.28f), RoundedCornerShape(50))
                    .padding(horizontal = 8.dp, vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Oc(R.drawable.oc_translate, Gh.c.accent, 12.dp)
                Text(badge, color = Gh.c.accent, fontSize = 11.sp, fontWeight = FontWeight.Medium)
            }
            SectionActionChip(tr(if (mode == TranslationDisplayMode.Bilingual) "仅译文" else "双语对照")) {
                TranslationEngine.setGlobalDisplayMode(
                    if (mode == TranslationDisplayMode.Bilingual) TranslationDisplayMode.Translated else TranslationDisplayMode.Bilingual,
                )
            }
            SectionActionChip(tr("原文")) { TranslationEngine.setGlobalDisplayMode(TranslationDisplayMode.Off) }
        }
        if (engine.failed) {
            Text(
                engine.failedMessage?.takeIf { it.isNotBlank() } ?: tr("翻译失败，正在显示原文"),
                color = Gh.c.fgMuted,
                fontSize = 12.sp,
            )
            SectionActionChip(tr("重试")) { engine.retry() }
        }
    }
}

/** 在测量新高度之前固定阅读段落。同一帧内上方多段译文同时到达也只需要一个锚点。 */
private class ReadingAnchor(private val list: LazyListState, private val firstBlock: Int) {
    private var pendingLayout: androidx.compose.foundation.lazy.LazyListLayoutInfo? = null
    private var displayed: TranslationDisplayMode? = null

    fun displayMode(mode: TranslationDisplayMode) {
        val previous = displayed
        displayed = mode
        if (previous != null && previous != mode) beforeResize(null)
    }

    fun beforeResize(blockIndex: Int?) {
        val layout = list.layoutInfo
        if (pendingLayout === layout || list.isScrollInProgress || !list.canScrollBackward) return
        val visible = layout.visibleItemsInfo
        val changed = if (blockIndex == null) maxOf(firstBlock, list.firstVisibleItemIndex) else firstBlock + blockIndex
        if (visible.none { it.index == changed }) return
        val focus = layout.viewportStartOffset + (layout.viewportEndOffset - layout.viewportStartOffset) / 3
        val anchor = visible.lastOrNull { it.offset <= focus } ?: return
        if (anchor.index <= changed) return
        pendingLayout = layout
        list.requestScrollToItem(anchor.index, -anchor.offset)
    }
}

@Composable
private fun TranslatedDocumentBlock(
    engine: DocumentTranslation,
    block: HtmlBlock,
    mode: TranslationDisplayMode,
    chunked: Boolean,
    anchor: ReadingAnchor?,
    render: @Composable (HtmlBlock) -> Unit,
) {
    if (!isTranslatableHtmlBlock(block)) {
        render(block)
        return
    }
    var result by remember(engine, block) { mutableStateOf(engine.tryTranslateCached(block)) }
    val isScrolling = LocalListScrolling.current
    val currentAnchor by rememberUpdatedState(anchor)
    // LazyColumn 负责分块文档的可见性。普通 HTML 只让在屏幕内的段落触发翻译和预取。
    var visible by remember(chunked) { mutableStateOf(chunked) }
    val failed = engine.failed
    val attempt = engine.attempt
    // 不把 mode 和 anchor 放入 LaunchedEffect 键：切双语/仅译文或语言条异步到达改变 firstBlockIndex 时，
    // 绝不中途打断正在翻译中的段落，避免出现下方已译完而上方段落永远卡住的情况。
    LaunchedEffect(engine, block, visible, failed, attempt) {
        if (!visible) return@LaunchedEffect
        if (chunked && !failed && result != null) engine.launchPrefetchAhead(block)
        if (result == null && !failed) {
            val updated = try {
                if (isScrolling()) delay(32L)
                if (chunked) engine.launchPrefetchAhead(block)
                engine.tryTranslateCached(block) ?: engine.translate(block)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                AppLog.warn("translation", error.javaClass.simpleName + ": " + error.message.orEmpty())
                engine.markFailed(friendlyTranslationError(error))
                return@LaunchedEffect
            }
            if (updated != block) {
                val activeAnchor = currentAnchor
                if (activeAnchor != null) {
                    if (isScrolling()) snapshotFlow { isScrolling() }.first { !it }
                    engine.blockIndex(block)?.let(activeAnchor::beforeResize)
                } else awaitScrollSettle(isScrolling)
            }
            result = updated
        }
        if (result != null && result != block) engine.markTranslated()
        if (!failed && result != null && !chunked) engine.launchPrefetchAhead(block)
    }

    if (chunked) {
        RenderTranslatedHtmlBlock(block, result, mode, render)
    } else {
        Box(Modifier.onVisibilityChanged(minDurationMs = 0, minFractionVisible = 0f) { visible = it }) {
            RenderTranslatedHtmlBlock(block, result, mode, render)
        }
    }
}

// 双语模式下居中容器经常把标题、徽章和插图包在一起。译文只画变化的文字。
internal fun bilingualAlignedText(block: HtmlBlock.Aligned): HtmlBlock.Aligned {
    fun textOnly(parts: List<Inline>) = parts.filterNot { it is Inline.Image }
    return block.copy(blocks = block.blocks.mapNotNull { child ->
        when (child) {
            is HtmlBlock.Image, is HtmlBlock.ImageRow, is HtmlBlock.Video, is HtmlBlock.AttachmentLink, is HtmlBlock.YouTube -> null
            is HtmlBlock.Paragraph -> child.copy(inlines = textOnly(child.inlines))
                .takeIf { p -> p.inlines.any { it is Inline.Text && it.text.isNotBlank() } }
            is HtmlBlock.Aligned -> bilingualAlignedText(child).takeIf { it.blocks.isNotEmpty() }
            else -> child
        }
    })
}

@Composable
private fun RenderTranslatedHtmlBlock(
    block: HtmlBlock,
    translatedBlock: HtmlBlock?,
    mode: TranslationDisplayMode,
    render: @Composable (HtmlBlock) -> Unit,
) {
    when {
        mode == TranslationDisplayMode.Bilingual && translatedBlock != null && translatedBlock != block -> {
            if (block is HtmlBlock.ListBlock && translatedBlock is HtmlBlock.ListBlock &&
                block.items.size == translatedBlock.items.size) {
                // 列表按条沉浸式双语对照：每一条原文下方紧跟该条译文
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    block.items.forEachIndexed { idx, origItem ->
                        val transItem = translatedBlock.items[idx]
                        val task = block.taskItems.getOrNull(idx) == true
                        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            render(HtmlBlock.ListBlock(block.ordered, block.start + idx, listOf(origItem), listOf(task)))
                            if (transItem != origItem) {
                                BilingualBlockFrame(Modifier.padding(start = if (task) 0.dp else 22.dp)) {
                                    transItem.forEach { render(it) }
                                }
                            }
                        }
                    }
                }
            } else if (block is HtmlBlock.Table && translatedBlock is HtmlBlock.Table &&
                block.header.size == translatedBlock.header.size &&
                block.rows.size == translatedBlock.rows.size) {
                // 表格按单元格就地双语对照：保持单张完整表格，不再整表重复叠加双层边框
                BilingualTableBlock(block, translatedBlock)
            } else {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    render(block)
                    val translation = remember(translatedBlock) {
                        if (translatedBlock is HtmlBlock.Aligned) bilingualAlignedText(translatedBlock) else translatedBlock
                    }
                    BilingualBlockFrame { render(translation) }
                }
            }
        }
        mode == TranslationDisplayMode.Translated && translatedBlock != null -> render(translatedBlock)
        else -> render(block)
    }
}

@Composable
internal fun DocumentTranslationContent(
    parsed: ParsedHtml,
    allowed: Boolean,
    renderedBlocks: List<HtmlBlock> = parsed.blocks,
    chunked: Boolean = false,
    publicReadmeKey: String? = null,
    readmeList: LazyListState? = null,
    firstBlockIndex: Int = 0,
    content: @Composable ((@Composable () -> Unit)?, @Composable (HtmlBlock, @Composable (HtmlBlock) -> Unit) -> Unit) -> Unit,
) {
    val page = LocalPageTranslation.current
    val mode = page?.mode ?: TranslationEngine.activeDisplayMode
    val enabled = allowed && mode != TranslationDisplayMode.Off
    val target = page?.effectiveTarget() ?: TranslationEngine.effectiveTargetLanguage()
    val provider = TranslationEngine.provider
    val accountScope = rememberTranslationScope(provider)
    val cache = LocalTranslationCache.current ?: remember(accountScope) { TranslationParagraphCache() }
    val engine = remember(parsed, renderedBlocks, target, accountScope, cache, publicReadmeKey, enabled) {
        if (!enabled) null else DocumentTranslation(
            parsed, target, cache, accountScope, renderedBlocks,
            publicReadmeKey?.let { ReadmeTranslations(it, target) },
        )
    }
    DisposableEffect(engine) {
        onDispose { engine?.close() }
    }
    val showInlineControls = page == null
    val header = if (engine == null) null else remember(engine, mode, provider, showInlineControls) {
        @Composable { TranslationDocumentHeader(engine, mode, provider, showInlineControls) }
    }
    val anchor = remember(readmeList, firstBlockIndex, chunked) {
        if (chunked && readmeList != null) ReadingAnchor(readmeList, firstBlockIndex) else null
    }
    if (anchor != null) SideEffect { anchor.displayMode(mode) }
    val translate = remember(engine, mode, chunked, anchor) {
        @Composable { block: HtmlBlock, render: @Composable (HtmlBlock) -> Unit ->
            if (engine == null) render(block) else TranslatedDocumentBlock(engine, block, mode, chunked, anchor, render)
        }
    }
    CompositionLocalProvider(LocalDocumentTranslation provides engine) { content(header, translate) }
}

internal fun friendlyTranslationError(error: Throwable): String {
    val msg = error.message.orEmpty()
    return when {
        error is IllegalArgumentException || error is IllegalStateException -> msg.ifBlank { tr("翻译设置有误，请检查后重试") }
        msg.contains("401") || msg.contains("403") -> tr("翻译服务拒绝了请求，请检查 API Key")
        msg.contains("429") -> tr("翻译请求过于频繁，请稍后重试")
        else -> tr("翻译失败，请检查网络或换个翻译引擎")
    }
}

/**
 * 供普通文本（仓库描述、Issue/PR/讨论标题、Commit 说明、通知标题、个人简介等）使用的轻量级内联翻译状态。
 * 页面未开启翻译时零开销、不发请求；开启后按可见性懒加载并复用会话 LRU 缓存。
 */
@Composable
internal fun rememberInlineTranslation(text: String, enabled: Boolean = true): Pair<TranslationDisplayMode, String?> {
    val page = LocalPageTranslation.current
    val mode = page?.mode ?: TranslationDisplayMode.Off
    if (!enabled || mode == TranslationDisplayMode.Off || text.isBlank() || text.none(Char::isLetter)) {
        return TranslationDisplayMode.Off to null
    }
    val target = page?.effectiveTarget() ?: TranslationEngine.effectiveTargetLanguage()
    val provider = TranslationEngine.provider
    val cache = LocalTranslationCache.current ?: remember { TranslationParagraphCache() }
    val scope = rememberTranslationScope(provider)
    val trimmed = remember(text) { text.trim() }

    val cacheKey = remember(scope, target, trimmed) {
        TranslationParagraphCache.Key(scope, "auto", target, trimmed)
    }
    // 组合阶段只做 O(1) 已润色缓存查找，绝不在主线程跑正则或译后润色
    var translated by remember(cacheKey) { mutableStateOf(cache.read(cacheKey)?.takeIf { hasTranslationChange(trimmed, it) }) }
    val isScrolling = LocalListScrolling.current
    LaunchedEffect(cacheKey) {
        if (translated != null) return@LaunchedEffect
        try {
            val out = withContext(Dispatchers.Default) {
                val language = TranslationEngine.detectLanguageLocally(trimmed)
                if (language == target) return@withContext null
                val result = TranslationEngine.peekCache(trimmed, target = target) ?: run {
                    if (isScrolling()) delay(80L)
                    translationJobs.withPermit { TranslationEngine.translate(trimmed, target = target) }
                }
                polishTranslation(trimmed, result.text, result.detectedSource ?: language ?: "en", target)
                    .takeIf { hasTranslationChange(trimmed, it) }
            } ?: return@LaunchedEffect
            cache.write(cacheKey, out)
            awaitScrollSettle(isScrolling)
            translated = out
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Throwable) {
            // 单行列表条目翻译失败静默保留原文，不刷屏报错
        }
    }
    return mode to translated
}

/**
 * 可随页面右上角「双语翻译」按钮自动进入双语对照或仅译文模式的纯文本组件。
 * 页面未开启翻译时退化为普通 [Text]，零布局变动与性能开销。
 */
@Composable
fun TranslatableText(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = Gh.c.fg,
    fontSize: TextUnit = TextUnit.Unspecified,
    fontWeight: FontWeight? = null,
    maxLines: Int = Int.MAX_VALUE,
    minLines: Int = 1,
    overflow: TextOverflow = TextOverflow.Clip,
    lineHeight: TextUnit = TextUnit.Unspecified,
    fontFamily: androidx.compose.ui.text.font.FontFamily? = null,
    translatable: Boolean = true,
) {
    val (mode, translated) = rememberInlineTranslation(text, enabled = translatable)
    when {
        mode == TranslationDisplayMode.Translated && !translated.isNullOrBlank() -> {
            Text(
                translated, modifier.trackTranslationVisibility(), color = color, fontSize = fontSize, fontWeight = fontWeight,
                maxLines = maxLines, minLines = minLines, overflow = overflow, lineHeight = lineHeight, fontFamily = fontFamily,
            )
        }
        mode == TranslationDisplayMode.Bilingual && !translated.isNullOrBlank() -> {
            Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text, color = color, fontSize = fontSize, fontWeight = fontWeight,
                    maxLines = maxLines, overflow = overflow, lineHeight = lineHeight, fontFamily = fontFamily,
                )
                BilingualInlineLine(translated, fontSize, lineHeight, maxLines)
            }
        }
        else -> {
            Text(
                text, modifier, color = color, fontSize = fontSize, fontWeight = fontWeight,
                maxLines = maxLines, minLines = minLines, overflow = overflow, lineHeight = lineHeight, fontFamily = fontFamily,
            )
        }
    }
}

@Composable
internal fun BilingualInlineLine(
    translated: String,
    baseFontSize: TextUnit = TextUnit.Unspecified,
    baseLineHeight: TextUnit = TextUnit.Unspecified,
    maxLines: Int = Int.MAX_VALUE,
) {
    val g = Gh.c
    val textSize = if (baseFontSize != TextUnit.Unspecified) (baseFontSize.value * 0.92f).coerceAtLeast(12f).sp else 13.sp
    val lh = if (baseLineHeight != TextUnit.Unspecified) (baseLineHeight.value * 0.94f).coerceAtLeast(18f).sp else TextUnit.Unspecified
    val bar = g.accent.copy(alpha = 0.55f)
    val bg = g.accent.copy(alpha = if (g.dark) 0.09f else 0.045f)
    Box(
        Modifier
            .trackTranslationVisibility()
            .fillMaxWidth()
            .drawBehind {
                val r = 4.dp.toPx()
                drawRoundRect(bg, cornerRadius = CornerRadius(r, r))
                val barW = 2.5.dp.toPx()
                val barR = 1.25.dp.toPx()
                drawRoundRect(bar, topLeft = Offset.Zero, size = Size(barW, size.height), cornerRadius = CornerRadius(barR, barR))
            }
            .padding(start = 8.5.dp, end = 6.dp, top = 2.dp, bottom = 2.dp),
    ) {
        Text(
            translated,
            color = g.fg.copy(alpha = 0.86f),
            fontSize = textSize,
            lineHeight = lh,
            maxLines = maxLines,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
