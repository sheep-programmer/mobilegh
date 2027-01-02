package com.mobilegh.ui.components

import com.mobilegh.ui.theme.Mono
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToUp
import com.mobilegh.R
import com.mobilegh.i18n.trf
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.runtime.mutableIntStateOf
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.animation.core.tween
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import com.mobilegh.data.ImageFetch
import com.mobilegh.data.MediaProxy
import com.mobilegh.data.Session
import com.mobilegh.data.VideoRoute
import com.mobilegh.data.routed
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.BaselineShift
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mobilegh.i18n.tr
import com.mobilegh.nav.LocalNav
import com.mobilegh.nav.Navigator
import com.mobilegh.nav.retain
import com.mobilegh.ui.theme.Gh
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.roundToInt
import kotlinx.coroutines.withTimeoutOrNull

/**
 * GitHub 渲染的 HTML（README、Issue / PR 正文与评论、Wiki、文件预览、编辑器预览）。
 *
 * 全部用原生 Compose 渲染：没有网页排版，也就没有 WebView 滚动时的空白、闪烁与重影。
 * 只有数学公式、Mermaid 与地理 / 三维图表需要浏览器里的脚本，这几块各自嵌一个小的 [WebHtmlView]，
 * 其余正文不受影响。
 */
@Composable
fun HtmlView(
    html: String,
    modifier: Modifier = Modifier,
    baseUrl: String = "https://github.com/",
    onAnchor: ((Int) -> Unit)? = null,
    /** 非空时滚动到该标题（目录点击）；结果经 onAnchor 交给外层列表定位 */
    anchorRequest: HtmlAnchorRequest? = null,
    /** 原生渲染时内容按自身高度排列，参数保留给 WebView 路径使用 */
    fullHeight: Boolean = false,
    linkedImagesOpenLink: Boolean = false,
    allowTranslation: Boolean = true,
    readingPositionKey: String? = null,
    onTasklistToggle: ((Int) -> Unit)? = null,
    compactQuotes: Boolean = false,
    resolveQuoteJump: ((QuoteInfo) -> (() -> Unit)?)? = null,
) {
    // 返回时正文必须在首帧参与布局，否则加载占位会把保留的滚动偏移截短。
    val retained = readingPositionKey?.let { key ->
        retain("parsed-html:$key") { mutableStateOf<RenderedDocument?>(null) }
    }
    var parsed by remember(html, baseUrl, retained) {
        mutableStateOf(
            retained?.value?.takeIf { it.html == html && it.baseUrl == baseUrl }?.parsed
                ?: HtmlParser.cached(html, baseUrl),
        )
    }
    LaunchedEffect(html, baseUrl, retained) {
        if (parsed == null) {
            val result = withContext(Dispatchers.Default) { HtmlParser.parseCached(html, baseUrl) }
            retained?.value = RenderedDocument(html, baseUrl, result)
            parsed = result
        }
    }
    val parsedValue = parsed
    if (parsedValue == null) {
        Loading(modifier.fillMaxWidth().heightIn(min = 48.dp))
        return
    }
    val quoteContext = remember(compactQuotes, resolveQuoteJump) {
        if (compactQuotes || resolveQuoteJump != null) ThreadQuoteContext(compactQuotes, resolveQuoteJump) else null
    }
    DocumentTranslationContent(parsedValue, allowTranslation) { header, translate ->
        NativeHtml(parsedValue.blocks, modifier, onAnchor, anchorRequest, baseUrl, header,
            linkedImagesOpenLink = linkedImagesOpenLink, onTasklistToggle = onTasklistToggle,
            quoteContext = quoteContext, translate = translate)
    }
}

private class RenderedDocument(val html: String, val baseUrl: String, val parsed: ParsedHtml)

/**
 * 原生渲染时各块共用的锚点信息：标题与根节点在窗口中的位置，以及跳转时交给列表的回调。
 * 位置在布局时写入，跳转时读取，不参与重组。
 */
internal class HtmlScroll(private val density: Float) {
    var rootCoordinates: LayoutCoordinates? = null
    val headingCoordinates = HashMap<String, LayoutCoordinates>()
    var rootY: Float = 0f
    val headingY = HashMap<String, Float>()
    var onAnchor: ((Int) -> Unit)? = null

    /**
     * 跳到标题：优先使用 Compose 布局坐标系 localPositionOf 计算精确相对位移（不受已滚动距离影响），
     * 位置换算成 dp，与列表滚动 offset 对齐。
     * 链接里的锚点可能被百分号编码（中文标题写作 `#%E7%89%B9%E6%80%A7`），先解码再匹配。
     */
    fun jumpTo(anchor: String): Boolean {
        val targetCoords = findHtmlAnchor(headingCoordinates, anchor)

        val root = rootCoordinates
        val dpOffset = if (targetCoords != null && targetCoords.isAttached && root != null && root.isAttached) {
            val localY = root.localPositionOf(targetCoords, Offset.Zero).y
            (localY / density).roundToInt()
        } else {
            val y = findHtmlAnchor(headingY, anchor) ?: return false
            ((y - rootY) / density).roundToInt()
        }
        com.mobilegh.data.AppLog.info("anchor", "jumpTo hit dpOffset=$dpOffset callback=${onAnchor != null}")
        if (onAnchor != null) {
            onAnchor?.invoke(dpOffset)
            return true
        }
        return false
    }
}

/**
 * 只解码 %XX（UTF-8 多字节连续解码），不把 '+' 当空格——锚点里的加号是标题的一部分。
 */
internal fun percentDecode(s: String): String {
    if ('%' !in s) return s
    val bytes = java.io.ByteArrayOutputStream()
    var i = 0
    while (i < s.length) {
        val c = s[i]
        if (c == '%' && i + 2 < s.length) {
            val v = s.substring(i + 1, i + 3).toIntOrNull(16)
            if (v != null) { bytes.write(v); i += 3; continue }
        }
        bytes.write(c.toString().toByteArray(Charsets.UTF_8)); i++
    }
    return runCatching { String(bytes.toByteArray(), Charsets.UTF_8) }.getOrDefault(s)
}

internal fun <T : Any> findHtmlAnchor(anchors: Map<String, T>, anchor: String): T? {
    val raw = anchor.trim().removePrefix("#")
    if (raw.isNotBlank()) anchors[raw]?.let { return it }
    val decoded = percentDecode(raw)
    val clean = raw.removePrefix("user-content-")
    val decodedClean = decoded.removePrefix("user-content-")
    val slug = headingSlug(decodedClean)
    val candidates = listOf(raw, decoded, clean, decodedClean, slug, if (clean == decodedClean) slug else headingSlug(clean),
        "user-content-$clean", "user-content-$slug").filter { it.isNotBlank() }.distinct()
    return candidates.firstNotNullOfOrNull(anchors::get) ?: anchors.entries.firstOrNull { (key) ->
        val cleanKey = key.removePrefix("user-content-")
        candidates.any { key.equals(it, ignoreCase = true) || cleanKey.equals(it, ignoreCase = true) }
    }?.value
}

/** 引用块摘要，供外层线程匹配并定位原文卡片，不暴露内部解析块结构。 */
data class QuoteInfo(
    val text: String,
    val links: List<String>,
    val hasMedia: Boolean,
)

internal fun HtmlBlock.Quote.toQuoteInfo(): QuoteInfo = QuoteInfo(
    text = extractQuotePlainText(this),
    links = extractQuoteLinks(this),
    hasMedia = quoteHasMedia(this),
)

internal class ThreadQuoteContext(
    val suppressImages: Boolean = true,
    val resolveJump: ((QuoteInfo) -> (() -> Unit)?)? = null,
)

internal fun extractQuotePlainText(block: HtmlBlock.Quote): String {
    val sb = StringBuilder()
    fun walkInlines(inlines: List<Inline>) {
        for (item in inlines) when (item) {
            is Inline.Text -> sb.append(item.text)
            is Inline.Break -> sb.append('\n')
            is Inline.Image -> sb.append(' ')
            is Inline.TaskCheckbox -> sb.append(' ')
        }
    }
    fun walkBlocks(blocks: List<HtmlBlock>) {
        for (child in blocks) {
            when (child) {
                is HtmlBlock.Heading -> { walkInlines(child.inlines); sb.append('\n') }
                is HtmlBlock.Paragraph -> { walkInlines(child.inlines); sb.append('\n') }
                is HtmlBlock.ListBlock -> child.items.forEach { walkBlocks(it) }
                is HtmlBlock.Quote -> walkBlocks(child.blocks)
                is HtmlBlock.Aligned -> walkBlocks(child.blocks)
                is HtmlBlock.Details -> walkBlocks(child.blocks)
                is HtmlBlock.Alert -> walkBlocks(child.children)
                is HtmlBlock.Code -> { sb.append(child.text); sb.append('\n') }
                else -> Unit
            }
        }
    }
    walkBlocks(block.blocks)
    return sb.toString().trim()
}

internal fun extractQuoteLinks(block: HtmlBlock.Quote): List<String> {
    val out = LinkedHashSet<String>()
    fun walkInlines(inlines: List<Inline>) {
        for (item in inlines) when (item) {
            is Inline.Text -> item.style.link?.takeIf { it.isNotBlank() }?.let { out.add(it) }
            is Inline.Image -> item.link?.takeIf { it.isNotBlank() }?.let { out.add(it) }
            else -> Unit
        }
    }
    fun walkBlocks(blocks: List<HtmlBlock>) {
        for (child in blocks) when (child) {
            is HtmlBlock.Heading -> walkInlines(child.inlines)
            is HtmlBlock.Paragraph -> walkInlines(child.inlines)
            is HtmlBlock.ListBlock -> child.items.forEach { walkBlocks(it) }
            is HtmlBlock.Quote -> walkBlocks(child.blocks)
            is HtmlBlock.Aligned -> walkBlocks(child.blocks)
            is HtmlBlock.Details -> walkBlocks(child.blocks)
            is HtmlBlock.Alert -> walkBlocks(child.children)
            else -> Unit
        }
    }
    walkBlocks(block.blocks)
    return out.toList()
}

internal fun quoteHasMedia(block: HtmlBlock.Quote): Boolean {
    fun scanInlines(inlines: List<Inline>) = inlines.any { it is Inline.Image }
    fun scanBlocks(blocks: List<HtmlBlock>): Boolean = blocks.any { child ->
        when (child) {
            is HtmlBlock.Image, is HtmlBlock.ImageRow, is HtmlBlock.Video, is HtmlBlock.YouTube, is HtmlBlock.AttachmentLink -> true
            is HtmlBlock.Paragraph -> scanInlines(child.inlines)
            is HtmlBlock.Heading -> scanInlines(child.inlines)
            is HtmlBlock.ListBlock -> child.items.any(::scanBlocks)
            is HtmlBlock.Quote -> scanBlocks(child.blocks)
            is HtmlBlock.Aligned -> scanBlocks(child.blocks)
            is HtmlBlock.Details -> scanBlocks(child.blocks)
            is HtmlBlock.Alert -> scanBlocks(child.children)
            else -> false
        }
    }
    return scanBlocks(block.blocks)
}

private val LocalHtmlScroll = staticCompositionLocalOf<HtmlScroll?> { null }
private val LocalBaseUrl = staticCompositionLocalOf<String?> { null }
private val LocalLinkedImagesOpenLink = staticCompositionLocalOf { false }
private val LocalTasklistToggle = staticCompositionLocalOf<((Int) -> Unit)?> { null }
private val LocalHtmlAnchorNavigation = staticCompositionLocalOf<((String) -> Boolean)?> { null }
private val LocalThreadQuoteContext = staticCompositionLocalOf<ThreadQuoteContext?> { null }
private val LocalInsideCompactQuote = staticCompositionLocalOf { false }
private val LocalActiveQuoteJump = staticCompositionLocalOf<(() -> Unit)?> { null }

@Composable
internal fun NativeHtml(
    blocks: List<HtmlBlock>,
    modifier: Modifier,
    onAnchor: ((Int) -> Unit)?,
    anchorRequest: HtmlAnchorRequest?,
    baseUrl: String? = null,
    header: (@Composable () -> Unit)? = null,
    anchorNavigation: ((String) -> Boolean)? = null,
    imageRefresh: ReadmeImageRefresh? = null,
    linkedImagesOpenLink: Boolean = false,
    onTasklistToggle: ((Int) -> Unit)? = null,
    chunked: Boolean = false,
    quoteContext: ThreadQuoteContext? = null,
    translate: @Composable (HtmlBlock, @Composable (HtmlBlock) -> Unit) -> Unit,
) {
    val density = LocalDensity.current.density
    val scroll = remember(density, blocks) { HtmlScroll(density) }
    scroll.onAnchor = onAnchor
    LaunchedEffect(anchorRequest, scroll) {
        if (anchorRequest != null && !scroll.jumpTo(anchorRequest.anchor)) {
            // A just-composed lazy item may not have reported its heading coordinates yet.
            androidx.compose.runtime.withFrameNanos { }
            scroll.jumpTo(anchorRequest.anchor)
        }
    }
    CompositionLocalProvider(
        LocalHtmlScroll provides scroll,
        LocalBaseUrl provides baseUrl,
        LocalHtmlAnchorNavigation provides anchorNavigation,
        LocalReadmeImageRefresh provides imageRefresh,
        LocalLinkedImagesOpenLink provides linkedImagesOpenLink,
        LocalTasklistToggle provides onTasklistToggle,
        LocalThreadQuoteContext provides quoteContext,
    ) {
        SelectionContainer(Modifier.clipToBounds()) {
            Column(
                // Each chunk includes the gap after its last block, not another full set of padding.
                modifier.fillMaxWidth()
                    .padding(start = 16.dp, end = 16.dp, top = if (chunked) 0.dp else 10.dp, bottom = 10.dp)
                    .onGloballyPositioned {
                        scroll.rootCoordinates = it
                        scroll.rootY = it.positionInRoot().y
                    },
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                header?.invoke()
                blocks.forEach { block -> translate(block) { RenderBlock(it, muted = false) } }
            }
        }
    }
}

@Composable
private fun RenderBlock(block: HtmlBlock, muted: Boolean) {
    val g = Gh.c
    val color = if (muted) g.fgMuted else g.fg
    val inCompactQuote = LocalInsideCompactQuote.current
    when (block) {
        is HtmlBlock.Heading -> HeadingBlock(block)
        is HtmlBlock.Paragraph -> HtmlText(
            block.inlines, color = color,
            fontSize = if (inCompactQuote) 13.5.sp else 15.sp,
            lineHeight = if (inCompactQuote) 19.sp else 22.sp,
        )
        is HtmlBlock.ListBlock -> ListView(block, muted)
        is HtmlBlock.Code -> CodeBlock(block.text, block.language)
        is HtmlBlock.Quote -> QuoteBlock(block)
        is HtmlBlock.Table -> TableBlock(block)
        is HtmlBlock.Image -> if (inCompactQuote) QuotedMediaPill(count = 1, isVideo = false) else BoxWithConstraints { BlockImage(block, maxWidth) }
        is HtmlBlock.ImageRow -> if (inCompactQuote) QuotedMediaPill(count = block.images.size, isVideo = false) else ImageRowBlock(block)
        is HtmlBlock.Video -> if (inCompactQuote) QuotedMediaPill(count = 1, isVideo = true) else VideoTile(block)
        is HtmlBlock.AttachmentLink -> if (inCompactQuote) QuotedMediaPill(count = 1, isVideo = false) else AttachmentLinkBlock(block, muted)
        is HtmlBlock.YouTube -> if (inCompactQuote) QuotedMediaPill(count = 1, isVideo = true) else YouTubeTile(block)
        is HtmlBlock.Details -> DetailsBlock(block)
        is HtmlBlock.Alert -> AlertBlock(block)
        is HtmlBlock.Web -> WebHtmlView(block.html, Modifier.fillMaxWidth(), block.baseUrl)
        is HtmlBlock.Aligned -> Column(
            Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp),
            horizontalAlignment = if (block.align == BlockAlign.Center) Alignment.CenterHorizontally else Alignment.End,
        ) {
            androidx.compose.runtime.CompositionLocalProvider(LocalBlockAlign provides block.align) {
                block.blocks.forEach { RenderBlock(it, muted) }
            }
        }
        HtmlBlock.Rule -> Box(Modifier.fillMaxWidth().height(1.dp).background(g.border))
    }
}

@Composable
private fun AlertBlock(block: HtmlBlock.Alert) {
    val g = Gh.c
    val color = when (block.kind.lowercase()) {
        "tip" -> g.success
        "important" -> g.done
        "warning" -> g.attention
        "caution" -> g.danger
        else -> g.accent
    }
    val icon = when (block.kind.lowercase()) {
        "tip" -> R.drawable.oc_light_bulb
        "important" -> R.drawable.oc_alert
        "warning" -> R.drawable.oc_alert
        "caution" -> R.drawable.oc_stop
        else -> R.drawable.oc_info
    }
    Row(Modifier.fillMaxWidth().background(color.copy(alpha = if (g.dark) 0.16f else 0.08f), RoundedCornerShape(6.dp)).padding(10.dp), verticalAlignment = Alignment.Top) {
        Box(Modifier.width(3.dp).heightIn(min = 26.dp).background(color, RoundedCornerShape(2.dp)))
        Column(Modifier.padding(start = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Oc(icon, color, 16.dp)
                Text(block.title, color = color, fontWeight = FontWeight.Bold, fontSize = 14.sp)
            }
            block.children.forEach { RenderBlock(it, false) }
        }
    }
}

/** 当前所在的居中 / 靠右容器；文字据此对齐，图片行据此排布 */
private val LocalBlockAlign = androidx.compose.runtime.compositionLocalOf<BlockAlign?> { null }

private fun BlockAlign?.textAlign(): TextAlign? = when (this) {
    BlockAlign.Center -> TextAlign.Center
    BlockAlign.End -> TextAlign.End
    null -> null
}

@Composable
private fun HeadingBlock(block: HtmlBlock.Heading) {
    val g = Gh.c
    val inBilingual = LocalInBilingualTranslation.current
    val inCompactQuote = LocalInsideCompactQuote.current
    if (inCompactQuote) {
        HtmlText(block.inlines, color = g.fgMuted, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, lineHeight = 19.sp)
        return
    }
    if (inBilingual) {
        // 双语译文框内的标题紧凑排布：不重复 16~20dp 顶距、不画第二条底部分隔线，也不覆盖目录锚点坐标
        val (size, lineHeight) = when (block.level) {
            1 -> 20.sp to 27.sp
            2 -> 17.sp to 24.sp
            3 -> 15.sp to 21.sp
            else -> 14.sp to 20.sp
        }
        HtmlText(block.inlines, color = g.fg, fontSize = size, fontWeight = FontWeight.SemiBold, lineHeight = lineHeight)
        return
    }
    val scroll = LocalHtmlScroll.current
    val (size, lineHeight) = when (block.level) {
        1 -> 24.sp to 32.sp
        2 -> 20.sp to 28.sp
        3 -> 17.sp to 24.sp
        else -> 15.sp to 22.sp
    }
    val anchors = block.anchors
    Column(
        Modifier.padding(top = if (block.level == 1) 20.dp else 16.dp, bottom = 4.dp).onGloballyPositioned { c ->
            if (scroll != null) {
                anchors.forEach {
                    scroll.headingCoordinates[it] = c
                    scroll.headingY[it] = c.positionInRoot().y
                }
            }
        },
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        HtmlText(block.inlines, color = g.fg, fontSize = size, fontWeight = FontWeight.SemiBold, lineHeight = lineHeight)
        if (block.level <= 2) Box(Modifier.fillMaxWidth().height(1.dp).background(g.borderMuted))
    }
}

@Composable
private fun ListView(block: HtmlBlock.ListBlock, muted: Boolean) {
    val g = Gh.c
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        block.items.forEachIndexed { i, item ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                val taskItem = !block.ordered && block.taskItems.getOrNull(i) == true
                Text(
                    if (taskItem) "" else if (block.ordered) "${block.start + i}." else "•",
                    Modifier.width(if (taskItem) 0.dp else 22.dp).padding(top = 1.dp),
                    color = if (muted) g.fgMuted else g.fg,
                    fontSize = 15.sp,
                    lineHeight = 22.sp,
                )
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    item.forEach { RenderBlock(it, muted) }
                }
            }
        }
    }
}

@Composable
private fun QuotedMediaPill(count: Int, isVideo: Boolean) {
    val g = Gh.c
    val label = when {
        isVideo && count > 1 -> trf("视频 ×{0}", count)
        isVideo -> tr("视频")
        count > 1 -> trf("图片 ×{0}", count)
        else -> tr("图片")
    }
    Row(
        Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(g.canvas)
            .border(1.dp, g.borderMuted, RoundedCornerShape(6.dp))
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Oc(if (isVideo) R.drawable.oc_play else R.drawable.oc_file_media, g.fgMuted, 13.dp)
        Text(label, fontSize = 12.sp, color = g.fgMuted, maxLines = 1)
    }
}

@Composable
private fun QuoteBlock(block: HtmlBlock.Quote) {
    val g = Gh.c
    val quoteCtx = LocalThreadQuoteContext.current
    val nested = LocalInsideCompactQuote.current
    if (quoteCtx == null || nested) {
        val barColor = g.border
        // 用 drawBehind 绘制左侧引用竖线，避免 Row.height(IntrinsicSize.Min) 在引用内含图片/表格
        // (BoxWithConstraints / SubcomposeLayout) 时触发 Intrinsic 测量崩溃。
        Column(
            Modifier
                .fillMaxWidth()
                .drawBehind {
                    drawRect(barColor, topLeft = Offset.Zero, size = Size(4.dp.toPx(), size.height))
                }
                .padding(start = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            block.blocks.forEach { RenderBlock(it, muted = true) }
        }
        return
    }
    val info = remember(block) { block.toQuoteInfo() }
    val jump = remember(info, quoteCtx) { quoteCtx.resolveJump?.invoke(info) }
    val shape = RoundedCornerShape(8.dp)
    val barColor = if (jump != null) g.accent.copy(alpha = 0.78f) else g.border
    val containerModifier = Modifier
        .fillMaxWidth()
        .clip(shape)
        .background(g.canvasSubtle)
        .border(1.dp, g.borderMuted, shape)
        .then(
            if (jump != null) Modifier.clickable(onClickLabel = tr("跳转到引用原文"), onClick = jump) else Modifier,
        )
        .drawBehind {
            drawRect(barColor, topLeft = Offset.Zero, size = Size(3.dp.toPx(), size.height))
        }
        .padding(start = 12.dp, end = 10.dp, top = 8.dp, bottom = 8.dp)
    CompositionLocalProvider(
        LocalInsideCompactQuote provides quoteCtx.suppressImages,
        LocalActiveQuoteJump provides jump,
    ) {
        Column(containerModifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (jump != null) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Oc(R.drawable.oc_quote, g.accent, 12.dp)
                    Spacer(Modifier.weight(1f))
                    Text(tr("查看原文"), fontSize = 11.sp, color = g.accent, fontWeight = FontWeight.Medium)
                    Oc(R.drawable.oc_arrow_up, g.accent, 11.dp)
                }
            }
            block.blocks.forEach { RenderBlock(it, muted = true) }
        }
    }
}

@Composable
private fun CodeActionBtn(
    icon: Int,
    text: String,
    onClick: () -> Unit,
) {
    val g = Gh.c
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(g.canvas)
            .border(1.dp, g.borderMuted, RoundedCornerShape(6.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Oc(icon, g.fgMuted, 12.dp)
        Spacer(Modifier.width(4.dp))
        Text(text, color = g.fg, fontSize = 11.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun CodeBlock(code: String, language: String?) {
    val g = Gh.c
    val ctx = rememberCtx()
    var zoom by remember { mutableStateOf<String?>(null) }
    val shape = RoundedCornerShape(6.dp)
    val codeScroll = rememberScrollState()
    val blockBg = codeBlockSurface(g)
    val headerBg = codeBlockHeaderSurface(g)
    val labelFg = codeLineNumberFg(g)

    val displayLang = remember(code, language) {
        val raw = language?.trim()?.lowercase().orEmpty()
        if (raw.isNotEmpty() && raw !in setOf("plaintext", "txt")) {
            raw
        } else {
            detectCodeLanguage(code)
        }
    }

    val sc = syntaxColors(g)
    val highlighted = remember(code, displayLang, g.dark) {
        if (displayLang == "text") {
            AnnotatedString(code)
        } else {
            val lines = highlightLines(code, displayLang, sc)
            val b = AnnotatedString.Builder()
            lines.forEachIndexed { i, line ->
                if (i > 0) b.append("\n")
                b.append(line)
            }
            b.toAnnotatedString()
        }
    }

    Column(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .border(1.dp, g.borderMuted, shape)
            .background(blockBg),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .background(headerBg)
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(displayLang, Modifier.weight(1f), color = labelFg, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
            CodeActionBtn(R.drawable.oc_copy, tr("复制")) { ctx.copySource(code) }
            Spacer(Modifier.width(6.dp))
            CodeActionBtn(R.drawable.oc_screen_full, tr("全屏")) { zoom = code }
        }
        HDivider()
        Text(
            highlighted,
            Modifier
                .fillMaxWidth()
                .clickable(onClickLabel = tr("全屏")) { zoom = code }
                .horizontalScrollWithBar(codeScroll)
                .padding(horizontal = 12.dp, vertical = 10.dp),
            color = g.fg,
            fontFamily = Mono,
            fontSize = 12.sp,
            lineHeight = 18.sp,
            softWrap = false,
        )
    }
    zoom?.let { text -> CodeZoomDialog(text, displayLang) { zoom = null } }
}

@Composable
private fun TableBlock(block: HtmlBlock.Table) {
    BilingualTableBlock(block, translated = null)
}

@Composable
internal fun BilingualTableBlock(original: HtmlBlock.Table, translated: HtmlBlock.Table?) {
    val g = Gh.c
    val columns = maxOf(original.header.size, original.rows.maxOfOrNull { it.size } ?: 0, original.aligns.size)
    if (columns == 0) return
    val shape = RoundedCornerShape(6.dp)
    val tableScroll = rememberScrollState()
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        // 2~3 列表格（常见截图画廊）优先适应可用宽度，避免最右侧图片被截断；更多列再按 120dp 横向滚动
        val minCol = if (columns <= 3) 80.dp else 120.dp
        val colWidth = (maxWidth / columns).coerceAtLeast(minCol)
        Box(
            Modifier
                .fillMaxWidth()
                .clip(shape)
                .border(1.dp, g.borderMuted, shape)
                .horizontalScrollWithBar(tableScroll),
        ) {
            Column(Modifier.padding(bottom = 6.dp)) {
                if (original.header.isNotEmpty()) {
                    TableRow(
                        original.header,
                        translated?.header,
                        columns,
                        colWidth,
                        original.aligns,
                        header = true,
                    )
                }
                original.rows.forEachIndexed { idx, row ->
                    TableRow(
                        row,
                        translated?.rows?.getOrNull(idx),
                        columns,
                        colWidth,
                        original.aligns,
                        header = false,
                    )
                }
            }
        }
    }
}

@Composable
private fun TableRow(
    cells: List<List<Inline>>,
    translatedCells: List<List<Inline>>?,
    columns: Int,
    colWidth: Dp,
    aligns: List<TableAlign>,
    header: Boolean,
) {
    val g = Gh.c
    val transBg = g.accent.copy(alpha = if (g.dark) 0.11f else 0.055f)
    val transBar = g.accent.copy(alpha = if (g.dark) 0.65f else 0.5f)
    Row(Modifier.height(IntrinsicSize.Min).background(if (header) g.canvasSubtle else Color.Transparent)) {
        for (c in 0 until columns) {
            val align = aligns.getOrElse(c) { TableAlign.None }
            val textAlign = when (align) {
                TableAlign.Left -> TextAlign.Start
                TableAlign.Center -> TextAlign.Center
                TableAlign.Right -> TextAlign.End
                TableAlign.None -> null
            }
            val orig = cells.getOrElse(c) { emptyList() }
            val trans = translatedCells?.getOrNull(c)?.takeIf { it.isNotEmpty() && it != orig }
            // fillMaxHeight：同一行的格子拉到同样高，边框连成完整的表格线，不会出现矮一截的格子
            Box(Modifier.width(colWidth).fillMaxHeight().border(0.5.dp, g.borderMuted).padding(horizontal = 8.dp, vertical = 6.dp)) {
                if (trans == null) {
                    CellContent(
                        orig,
                        colWidth - 16.dp - 1.dp,
                        fontWeight = if (header) FontWeight.SemiBold else null,
                        textAlign = textAlign,
                    )
                } else {
                    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        CellContent(
                            orig,
                            colWidth - 16.dp - 1.dp,
                            fontWeight = if (header) FontWeight.SemiBold else null,
                            textAlign = textAlign,
                        )
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .drawBehind {
                                    val r = 4.dp.toPx()
                                    drawRoundRect(transBg, cornerRadius = androidx.compose.ui.geometry.CornerRadius(r, r))
                                    val barW = 2.dp.toPx()
                                    drawRoundRect(transBar, topLeft = Offset.Zero, size = Size(barW, size.height), cornerRadius = androidx.compose.ui.geometry.CornerRadius(1.dp.toPx(), 1.dp.toPx()))
                                }
                                .padding(start = 6.dp, end = 4.dp, top = 3.dp, bottom = 3.dp),
                        ) {
                            CompositionLocalProvider(LocalInBilingualTranslation provides true) {
                                CellContent(
                                    trans,
                                    (colWidth - 26.dp - 1.dp).coerceAtLeast(32.dp),
                                    fontWeight = if (header) FontWeight.Medium else null,
                                    textAlign = textAlign,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * 表格单元格：只有文字和小徽章时按行内排版；含截图等大图时，文字和图片上下排开，
 * 图片按自身大小显示、最宽不超过单元格（以前一律按 20×20 的行内占位，截图缩成一个小点）。
 */
@Composable
private fun CellContent(cell: List<Inline>, maxWidth: Dp, fontWeight: FontWeight?, textAlign: TextAlign?) {
    val g = Gh.c
    if (cell.none { it is Inline.Image && !HtmlParser.isInlineImage(it) }) {
        HtmlText(cell, color = g.fg, fontSize = 14.sp, fontWeight = fontWeight, textAlign = textAlign)
        return
    }
    val parts = mutableListOf<Any>()
    var seg = mutableListOf<Inline>()
    fun emit() { trimInlines(seg).takeIf { it.isNotEmpty() }?.let { parts.add(it) }; seg = mutableListOf() }
    for (item in cell) {
        if (item is Inline.Image && !HtmlParser.isInlineImage(item)) { emit(); parts.add(item) } else seg += item
    }
    emit()
    Column(
        Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp),
        horizontalAlignment = when (textAlign) {
            TextAlign.Center -> Alignment.CenterHorizontally
            TextAlign.End -> Alignment.End
            else -> Alignment.Start
        },
    ) {
        parts.forEach { part ->
            if (part is Inline.Image) RowImage(part, maxWidth)
            else {
                @Suppress("UNCHECKED_CAST")
                HtmlText(part as List<Inline>, color = g.fg, fontSize = 14.sp, fontWeight = fontWeight, textAlign = textAlign)
            }
        }
    }
}

@Composable
private fun DetailsBlock(block: HtmlBlock.Details) {
    val g = Gh.c
    var open by remember(block) { mutableStateOf(block.open) }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            Modifier.fillMaxWidth().clickable { open = !open }.padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(if (open) "▾ " else "▸ ", color = g.fgMuted, fontSize = 14.sp)
            val title = block.summary.ifEmpty { listOf(Inline.Text(tr("详情"))) }
            HtmlText(title, Modifier.weight(1f), color = g.fg, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        }
        if (open) {
            Column(Modifier.fillMaxWidth().padding(start = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                block.blocks.forEach { RenderBlock(it, muted = false) }
            }
        }
    }
}

// Use the clipped bounds so a long document inside a scroll container only loads visible images.
internal fun Modifier.onImageVisibilityChanged(onChanged: (Boolean) -> Unit): Modifier =
    onGloballyPositioned { coordinates ->
        val bounds = coordinates.boundsInWindow()
        onChanged(bounds.width > 0f && bounds.height > 0f)
    }

private data class ReadmeImage(
    val bitmap: ImageBitmap? = null,
    val drawable: android.graphics.drawable.Drawable? = null,
    val svg: Images.AnimatedSvgData? = null,
    val failed: Boolean = false,
    val missing: Boolean = false,
    val provisional: Boolean = false,
) {
    fun openPreview(src: String, viewSrc: String?, alt: String, link: String?) {
        if (viewSrc != null && (drawable != null || provisional || svg?.animated == true)) {
            ImageViewer.open(src, alt, viewSrc)
        } else {
            ImageViewer.open(viewSrc ?: src, alt, link)
        }
    }
}

@Composable
private fun rememberReadmeImage(src: String, requestKey: String, visible: Boolean, attempt: Int, width: Dp): ReadmeImage {
    val refresh = LocalReadmeImageRefresh.current
    val pixels = Images.previewWidth(with(LocalDensity.current) { width.roundToPx() })
    var image by remember(requestKey, pixels) {
        val cached = Images.cachedByKey(requestKey, pixels, fitWidth = true)
        // A rasterized fallback cannot position responsive SVG labels correctly.
        mutableStateOf(ReadmeImage(cached?.takeUnless { Images.animationKind(it) == Images.AnimationKind.Svg }))
    }
    var everVisible by remember(requestKey) { mutableStateOf(false) }
    if (visible) everVisible = true
    var fallbackRevision by remember(requestKey) { mutableIntStateOf(0) }
    if ("private-user-images.githubusercontent.com" in src && image.bitmap == null && image.drawable == null && image.svg == null) {
        LaunchedEffect(src, requestKey) {
            if (ImageFetch.hasPublicAttachmentFallback(src)) return@LaunchedEffect
            ImageFetch.publicAttachmentVersion.first { ImageFetch.hasPublicAttachmentFallback(src) }
            fallbackRevision++
        }
    }
    LaunchedEffect(src, requestKey, pixels, attempt, fallbackRevision, everVisible, refresh) {
        if (!everVisible) return@LaunchedEffect
        val revalidate = refresh != null && attempt == 0
        if (image.failed) image = ReadmeImage()
        val version = if (revalidate) refresh.version(src) else ImageFetch.version(src)
        val preview = if (version != null && image.bitmap == null && image.svg == null &&
            ImageFetch.mimeOf(src)?.let { it == "image/webp" || it == "image/gif" } != false
        ) launch {
            val frame = version.preview.filterNotNull().first()
            val still = withContext(Dispatchers.Default) { Images.decode(frame, pixels, fitWidth = true) }
            if (still != null && version.ifCurrent { true } == true && image.bitmap == null) {
                image = ReadmeImage(still, provisional = true)
            }
        } else null
        val bitmap = try {
            when {
                revalidate -> Images.refreshReadme(src, pixels, refresh, fitWidth = true)
                image.bitmap != null && !image.provisional -> image.bitmap
                else -> Images.loadWithRecovery(src, pixels, force = attempt > 0, fitWidth = true)
            }
        } finally {
            preview?.cancel()
        }
        if (bitmap == null) {
            val file = ImageFetch.animationFile(src)
            if (file != null) {
                val motion = Images.decodeAnimationFile(file, pixels, fitWidth = true)
                if (motion != null) {
                    image = ReadmeImage(drawable = motion)
                    return@LaunchedEffect
                }
            }
            if (attempt == 0 && MediaProxy.hasExpiredToken(src) && !ImageFetch.hasPublicAttachmentFallback(src)) {
                return@LaunchedEffect
            }
            val missing = ImageFetch.isMissing(src)
            val svg = if (missing || ImageFetch.mimeOf(src)?.let { it != "image/svg+xml" } == true) null
                else Images.loadAnimatedSvg(src)
            if (svg != null) image = ReadmeImage(svg = svg)
            else if (image.provisional || (image.bitmap == null && image.drawable == null && image.svg == null)) {
                image = ReadmeImage(failed = true, missing = missing)
            }
            return@LaunchedEffect
        }
        image = when (Images.animationKind(bitmap)) {
            Images.AnimationKind.Svg -> ReadmeImage(bitmap, svg = Images.loadAnimatedSvg(src))
            Images.AnimationKind.Raster -> {
                image = ReadmeImage(bitmap)
                ReadmeImage(bitmap, drawable = Images.loadAnimatedDrawable(src, pixels, fitWidth = true))
            }
            null -> ReadmeImage(bitmap)
        }
    }
    return image
}

@Composable
private fun BlockImage(block: HtmlBlock.Image, maxWidth: Dp) {
    val g = Gh.c
    val src = if (g.dark && !block.darkSrc.isNullOrBlank()) block.darkSrc else block.src
    val requestKey = remember(src, Session.generation, Session.login) { ImageFetch.cacheKey(src) }
    var visible by remember { mutableStateOf(false) }
    var attempt by remember(requestKey, LocalReadmeImageRefresh.current) { mutableIntStateOf(0) }
    val width = block.width?.takeIf { it > 0 }?.dp?.coerceAtMost(maxWidth) ?: maxWidth
    val image = rememberReadmeImage(src, requestKey, visible, attempt, width)
    val (loaded, animDrawable, svgData, failed, missing) = image
    val w = block.width
    val h = block.height
    val ratio = if (w != null && h != null && w > 0 && h > 0) w.toFloat() / h else null
    val alt = block.alt
    val link = block.link
    val openLink = htmlLinkOpener()
    val openOnTap = imageLinkOnTap(link, LocalLinkedImagesOpenLink.current, badge = false)
        ?.takeUnless { animDrawable != null || image.provisional }
    val preview = { image.openPreview(src, block.viewSrc, alt, link) }
    // 按 HTML 的 width 属性显示（如 logo 写了 width="104"），没写才铺满；超过可用宽度时自动收窄
    val viewport = (if (w != null && w > 0) Modifier.width(w.dp) else Modifier.fillMaxWidth())
        .onImageVisibilityChanged { visible = it }
    val base = Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp))
        .combinedClickable(
            onClick = { if (openOnTap != null) openLink(openOnTap, alt) else preview() },
            onLongClick = if (link == null) null else if (openOnTap != null) preview else ({ openLink(link, alt) }),
        )
    val hasVisual = loaded != null || animDrawable != null || svgData != null
    val initiallyCached = remember(requestKey) { hasVisual }
    val imageAlpha by androidx.compose.animation.core.animateFloatAsState(
        targetValue = if (hasVisual) 1f else 0f,
        animationSpec = if (initiallyCached) androidx.compose.animation.core.snap() else tween(160),
        label = "block-image-alpha",
    )
    val shape = RoundedCornerShape(6.dp)
    Box(viewport) {
        if (svgData != null) {
            AnimatedSvgBox(
                data = svgData,
                playing = visible,
                contentDescription = alt.ifBlank { null },
                modifier = base.aspectRatio(ratio ?: svgData.aspectRatio).graphicsLayer { alpha = imageAlpha },
            )
        } else if (animDrawable != null) {
            val animAspect = animDrawable.intrinsicWidth.toFloat() / animDrawable.intrinsicHeight.coerceAtLeast(1)
            AnimatedImageBox(
                drawable = animDrawable,
                playing = visible && ImageViewer.url == null,
                contentDescription = alt.ifBlank { null },
                modifier = base.aspectRatio(animAspect.coerceAtLeast(0.1f)).graphicsLayer { alpha = imageAlpha },
            )
        } else if (loaded != null) {
            Image(loaded, alt.ifBlank { null }, base.graphicsLayer { alpha = imageAlpha }, contentScale = ContentScale.FillWidth)
        } else if (failed) {
            Box(
                Modifier.fillMaxWidth()
                    .heightIn(min = 76.dp, max = 130.dp)
                    .clip(shape)
                    .background(g.canvasSubtle)
                    .border(1.dp, g.borderMuted, shape)
                    .clickable(enabled = !missing) { attempt++ }
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Oc(R.drawable.oc_file_media, g.fgMuted, 16.dp)
                        Text(
                            if (missing) tr("图片已失效") else alt.ifBlank { tr("无法加载图片") },
                            color = g.fg,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (!missing) {
                        Spacer(Modifier.height(8.dp))
                        Row(
                            Modifier
                                .clip(RoundedCornerShape(12.dp))
                                .background(g.canvas)
                                .border(1.dp, g.border, RoundedCornerShape(12.dp))
                                .padding(horizontal = 10.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Oc(R.drawable.oc_sync, g.accent, 12.dp)
                            Text(tr("重新加载"), color = g.accent, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        } else {
            val retrying = attempt > 0
            val sized = if (ratio != null) base.aspectRatio(ratio) else if (w != null && w > 0) base.aspectRatio(1f) else base.height(120.dp)
            Box(
                sized
                    .clip(shape)
                    .background(g.canvasSubtle)
                    .border(1.dp, if (retrying) g.accent.copy(alpha = 0.55f) else g.borderMuted, shape),
                contentAlignment = Alignment.Center,
            ) {
                if (visible) Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    GhSpinner(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = if (retrying) g.accent else g.fgMuted,
                    )
                    Text(
                        if (retrying) tr("正在重试…") else tr("加载图片中…"),
                        fontSize = 12.sp,
                        fontWeight = if (retrying) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (retrying) g.accent else g.fgMuted,
                    )
                }
            }
        }
    }
}

/**
 * 一排并排的图片（徽章行、并排的截图）：按图片自身大小流式排列，放不下自动换行。
 * 尺寸优先用 HTML 的 width / height 属性，没有就用图片的逻辑尺寸（SVG 徽章约 20dp 高）。
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun ImageRowBlock(block: HtmlBlock.ImageRow) {
    val blockAlign = LocalBlockAlign.current
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val rowMaxW = maxWidth
        // Percentage strips can use exactly 100% of a line. Extra spacing would wrap the last tile.
        val gap = if (block.images.all { it.widthPercent != null }) 0.dp else 6.dp
        androidx.compose.foundation.layout.FlowRow(
            Modifier.fillMaxWidth(),
            horizontalArrangement = when (blockAlign) {
                BlockAlign.Center -> Arrangement.spacedBy(gap, Alignment.CenterHorizontally)
                BlockAlign.End -> Arrangement.spacedBy(gap, Alignment.End)
                null -> Arrangement.spacedBy(gap)
            },
            verticalArrangement = Arrangement.spacedBy(6.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            block.images.forEach { RowImage(it, rowMaxW) }
        }
    }
}

@Composable
private fun RowImage(img: Inline.Image, maxWidth: Dp) {
    val g = Gh.c
    val effectiveSrc = if (g.dark && !img.darkSrc.isNullOrBlank()) img.darkSrc else img.src
    val requestKey = remember(effectiveSrc, Session.generation, Session.login) { ImageFetch.cacheKey(effectiveSrc) }
    var visible by remember { mutableStateOf(false) }
    val relativeWidth = img.widthPercent?.let { percent ->
        with(LocalDensity.current) { (maxWidth.roundToPx() * percent / 100f).toInt().coerceAtLeast(1).toDp() }
    }
    val viewport = (relativeWidth?.let { Modifier.width(it) } ?: Modifier.widthIn(max = maxWidth))
        .onImageVisibilityChanged { visible = it }
    var retry by remember(requestKey, LocalReadmeImageRefresh.current) { mutableIntStateOf(0) }
    val width = relativeWidth ?: img.width?.takeIf { it > 0 }?.dp?.coerceAtMost(maxWidth) ?: maxWidth
    val image = rememberReadmeImage(effectiveSrc, requestKey, visible, retry, width)
    val (loaded, animDrawable, svgData, failed, missing) = image
    val link = img.link
    val isBadge = HtmlParser.isInlineImage(img)
    val openLink = htmlLinkOpener()
    val openOnTap = imageLinkOnTap(link, LocalLinkedImagesOpenLink.current, isBadge)
        ?.takeUnless { animDrawable != null || image.provisional }
    val preview = { image.openPreview(effectiveSrc, img.viewSrc, img.alt, link) }
    val click = (if (relativeWidth == null) Modifier.clip(RoundedCornerShape(3.dp)) else Modifier)
        .combinedClickable(
            onClick = { if (openOnTap != null) openLink(openOnTap, img.alt) else preview() },
            onLongClick = if (link == null) null else if (openOnTap != null) preview else ({ openLink(link, img.alt) }),
        )
    val hasVisual = loaded != null || animDrawable != null || svgData != null
    val rowInitiallyCached = remember(requestKey) { hasVisual }
    val rowAlpha by androidx.compose.animation.core.animateFloatAsState(
        targetValue = if (hasVisual) 1f else 0f,
        animationSpec = if (rowInitiallyCached) androidx.compose.animation.core.snap() else tween(150),
        label = "row-image-alpha",
    )
    Box(viewport) {
        if (svgData != null) {
            val targetMod = when {
                relativeWidth != null && img.height != null -> click.size(relativeWidth, img.height.dp)
                relativeWidth != null -> click.width(relativeWidth).aspectRatio(svgData.aspectRatio)
                img.width != null && img.height != null -> click.size(img.width.dp, img.height.dp)
                img.width != null -> click.width(img.width.dp).aspectRatio(svgData.aspectRatio)
                img.height != null -> click.height(img.height.dp).aspectRatio(svgData.aspectRatio)
                else -> click.fillMaxWidth().aspectRatio(svgData.aspectRatio)
            }
            AnimatedSvgBox(
                data = svgData,
                playing = visible,
                contentDescription = img.alt.ifBlank { null },
                modifier = targetMod.graphicsLayer { alpha = rowAlpha },
            )
        } else if (animDrawable != null) {
            val ratio = animDrawable.intrinsicWidth.toFloat() / animDrawable.intrinsicHeight.coerceAtLeast(1)
            AnimatedImageBox(
                drawable = animDrawable,
                playing = visible && ImageViewer.url == null,
                contentDescription = img.alt.ifBlank { null },
                modifier = click.width(width).aspectRatio(ratio.coerceAtLeast(0.1f)).graphicsLayer { alpha = rowAlpha },
            )
        } else if (loaded == null) {
            val placeholderH = when {
                img.height != null -> img.height.dp
                relativeWidth != null -> relativeWidth.coerceIn(32.dp, 120.dp)
                (img.width ?: 0) > 120 -> 120.dp
                else -> 24.dp
            }
            val shape = RoundedCornerShape(4.dp)
            if (failed) {
                Box(
                    Modifier
                        .then(if (img.width != null) Modifier.width(img.width.dp) else Modifier)
                        .height(placeholderH)
                        .clip(shape)
                        .background(g.canvasSubtle)
                        .border(1.dp, g.borderMuted, shape)
                        .clickable(enabled = !missing, onClickLabel = tr("重试加载")) {
                            retry++
                        }
                        .padding(horizontal = 8.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        if (!missing) Oc(R.drawable.oc_sync, g.accent, 12.dp)
                        Text(
                            if (missing) tr("图片已失效") else img.alt.ifBlank { tr("重试") },
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            color = g.fgMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            } else {
                val retrying = retry > 0
                Box(
                    Modifier
                        .size(relativeWidth ?: (img.width ?: 72).dp, placeholderH)
                        .clip(shape)
                        .background(g.canvasSubtle)
                        .border(1.dp, if (retrying) g.accent.copy(alpha = 0.55f) else g.borderMuted, shape),
                    contentAlignment = Alignment.Center,
                ) placeholder@{
                    if (!visible) return@placeholder
                    if (placeholderH >= 48.dp) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            GhSpinner(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = if (retrying) g.accent else g.fgMuted,
                            )
                            if (retrying) {
                                Text(tr("重试中…"), fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = g.accent)
                            }
                        }
                    } else {
                        GhSpinner(
                            modifier = Modifier.size(12.dp),
                            strokeWidth = 1.6.dp,
                            color = if (retrying) g.accent else g.fgMuted,
                        )
                    }
                }
            }
        } else {
            val scale = Images.scaleOf(loaded)
            val naturalW = loaded.width / scale
            val aspect = loaded.width.toFloat() / loaded.height.coerceAtLeast(1)
            val w = when {
                relativeWidth != null -> relativeWidth.value
                img.width != null -> img.width.toFloat()
                img.height != null -> img.height * aspect
                else -> naturalW
            }
            Image(
                loaded, img.alt.ifBlank { null },
                click.width(w.dp).aspectRatio(aspect).graphicsLayer { alpha = rowAlpha },
                contentScale = ContentScale.FillWidth,
            )
        }
    }
}

/** 视频首帧与宽高比缓存：列表滚动、重组时同一个视频不重复请求 */
private data class VideoPreview(val frame: ImageBitmap?, val aspectRatio: Float?)

private object VideoFrameCache {
    private val cache = android.util.LruCache<String, VideoPreview>(16)
    fun get(src: String): VideoPreview? = cache.get(src)
    fun put(src: String, preview: VideoPreview) { cache.put(src, preview) }
}

/** 视频的实际宽高比。竖屏视频不能沿用横屏播放器的固定 16:9 外框。 */
internal fun videoAspectRatio(width: Int?, height: Int?, rotation: Int = 0): Float? {
    if (width == null || height == null || width <= 0 || height <= 0) return null
    val rotated = rotation % 180 != 0
    val w = if (rotated) height else width
    val h = if (rotated) width else height
    return (w.toFloat() / h.toFloat()).takeIf { it.isFinite() && it > 0f }?.coerceIn(0.25f, 4f)
}

private val videoPreviewClient by lazy {
    okhttp3.OkHttpClient.Builder()
        .proxySelector(com.mobilegh.data.AppNetwork.proxySelector())
        .connectTimeout(5, java.util.concurrent.TimeUnit.SECONDS)
        .readTimeout(6, java.util.concurrent.TimeUnit.SECONDS)
        .callTimeout(10, java.util.concurrent.TimeUnit.SECONDS)
        .retryOnConnectionFailure(false)
        .build()
        .routed()
}

/**
 * 基于 OkHttp 的按需 Range 数据源，替代 MediaMetadataRetriever.setDataSource(url, headers)。
 * 原生 MediaHTTPConnection 不走应用代理且缺少严格超时，离开页面后会长期卡住 Binder 与 IO 线程；
 * 这里支持协程取消时立即 cancel 当前请求，让底层迅速安全退出再释放 retriever。
 */
private class OkHttpVideoDataSource(
    private val url: String,
    private val client: okhttp3.OkHttpClient,
) : android.media.MediaDataSource() {
    private val closed = java.util.concurrent.atomic.AtomicBoolean(false)
    private val activeCall = java.util.concurrent.atomic.AtomicReference<okhttp3.Call?>(null)
    @Volatile private var totalLength: Long = -1L
    @Volatile private var cachedStart: Long = -1L
    @Volatile private var cachedBytes: ByteArray? = null

    private fun ensureProbed(): Long {
        val known = totalLength
        if (known >= 0L || closed.get()) return known
        val chunk = fetchRange(0L, 65_535L) ?: return -1L
        return totalLength.takeIf { it >= 0L } ?: chunk.size.toLong().also { totalLength = it }
    }

    private fun fetchRange(start: Long, endInclusive: Long): ByteArray? {
        if (closed.get() || start < 0L || endInclusive < start) return null
        val req = okhttp3.Request.Builder()
            .url(url)
            .header("Range", "bytes=$start-$endInclusive")
            .header("Accept-Encoding", "identity")
            .header("User-Agent", "MobileGH/1.0 (Android)")
            .build()
        val call = client.newCall(req)
        activeCall.set(call)
        if (closed.get()) {
            call.cancel()
            activeCall.compareAndSet(call, null)
            return null
        }
        return try {
            call.execute().use { resp ->
                if (!resp.isSuccessful && resp.code != 206) return null
                val contentRange = resp.header("Content-Range")
                if (contentRange != null) {
                    val total = contentRange.substringAfter('/', "").trim().toLongOrNull()
                    if (total != null && total > 0L) totalLength = total
                } else if (resp.code == 200) {
                    val len = resp.body.contentLength()
                    if (len > 0L) totalLength = len
                }
                val limit = ((endInclusive - start + 1L).coerceAtMost(512L * 1024L)).toInt()
                val bytes = com.mobilegh.data.ImageContent.readLimited(resp.body.byteStream(), limit) ?: return null
                cachedStart = start
                cachedBytes = bytes
                bytes
            }
        } catch (_: Exception) {
            null
        } finally {
            activeCall.compareAndSet(call, null)
        }
    }

    override fun getSize(): Long = ensureProbed()

    override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
        if (closed.get() || position < 0L || size <= 0) return -1
        val total = ensureProbed()
        if (total >= 0L && position >= total) return -1
        val cStart = cachedStart
        val cBytes = cachedBytes
        if (cStart >= 0L && cBytes != null && position >= cStart && position < cStart + cBytes.size) {
            val from = (position - cStart).toInt()
            val copy = minOf(size, cBytes.size - from)
            System.arraycopy(cBytes, from, buffer, offset, copy)
            return copy
        }
        val want = maxOf(size, 65_536).coerceAtMost(262_144)
        val end = if (total > 0L) minOf(total - 1L, position + want - 1L) else position + want - 1L
        val fetched = fetchRange(position, end) ?: return -1
        if (fetched.isEmpty()) return -1
        val copy = minOf(size, fetched.size)
        System.arraycopy(fetched, 0, buffer, offset, copy)
        return copy
    }

    override fun close() {
        closed.set(true)
        activeCall.getAndSet(null)?.cancel()
        cachedBytes = null
    }
}

/** 单次抽帧同时读取视频真实宽高比与封面帧，避免重复建立连接。 */
private suspend fun extractVideoPreview(src: String, needFrame: Boolean): VideoPreview = withContext(Dispatchers.IO) {
    val playable = VideoRoute.pick(src)
    val parsedUrl = runCatching { android.net.Uri.parse(playable) }.getOrNull()
    val isRemote = parsedUrl?.scheme.equals("http", ignoreCase = true) || parsedUrl?.scheme.equals("https", ignoreCase = true)
    val dataSource = if (isRemote) OkHttpVideoDataSource(playable, videoPreviewClient) else null
    val job = kotlin.coroutines.coroutineContext[kotlinx.coroutines.Job]
    val cancelHook = job?.invokeOnCompletion { dataSource?.close() }
    val retriever = android.media.MediaMetadataRetriever()
    try {
        if (dataSource != null) {
            if (dataSource.size <= 0L) return@withContext VideoPreview(null, null)
            retriever.setDataSource(dataSource)
        } else {
            retriever.setDataSource(playable, HashMap())
        }
        val metaRatio = videoAspectRatio(
            retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull(),
            retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull(),
            retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0,
        )
        val bitmap = if (!needFrame) null else {
            val option = android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC
            fun frame(at: Long) = if (android.os.Build.VERSION.SDK_INT >= 27) {
                retriever.getScaledFrameAtTime(at, option, 960, 960)
            } else retriever.getFrameAtTime(at, option)
            frame(1_000_000L) ?: frame(0L)
        }
        val ratio = metaRatio ?: bitmap?.let { videoAspectRatio(it.width, it.height) }
        VideoPreview(bitmap?.asImageBitmap(), ratio)
    } catch (cancelled: kotlinx.coroutines.CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        VideoPreview(null, null)
    } finally {
        cancelHook?.dispose()
        runCatching { dataSource?.close() }
        runCatching { retriever.release() }
    }
}

@Composable
private fun AttachmentLinkBlock(block: HtmlBlock.AttachmentLink, muted: Boolean) {
    val g = Gh.c
    var visible by remember(block.url) { mutableStateOf(false) }
    var kind by remember(block.url) { mutableStateOf(com.mobilegh.data.VideoRoute.cachedAssetKind(block.url)) }
    LaunchedEffect(block.url, visible) {
        if (visible && kind == null) {
            kind = com.mobilegh.data.VideoRoute.probeAssetKind(block.url)
        }
    }
    Box(Modifier.fillMaxWidth().onImageVisibilityChanged { visible = it }) {
        when (kind) {
            com.mobilegh.data.VideoRoute.AssetKind.Video -> VideoTile(HtmlBlock.Video(block.url, poster = null, watchUrl = block.url))
            com.mobilegh.data.VideoRoute.AssetKind.Image -> BoxWithConstraints {
                BlockImage(HtmlBlock.Image(block.url, "", null, null), maxWidth)
            }
            else -> HtmlText(
                listOf(Inline.Text(block.url, InlineStyle(link = block.url))),
                color = if (muted) g.fgMuted else g.fg,
                fontSize = 15.sp,
                lineHeight = 22.sp,
            )
        }
    }
}

@Composable
private fun VideoTile(block: HtmlBlock.Video) {
    val g = Gh.c
    val src = block.src
    val frameKey = remember(src, Session.generation) { ImageFetch.cacheKey(src) }
    val shape = RoundedCornerShape(6.dp)
    var visible by remember(src) { mutableStateOf(false) }
    var preview by remember(frameKey) { mutableStateOf(VideoFrameCache.get(frameKey)) }
    var playerRatio by remember(src) { mutableStateOf<Float?>(null) }
    LaunchedEffect(frameKey, visible, block.poster) {
        // 已有封面图时先只加载图片，不提前请求视频流；开播后由 ExoPlayer onVideoSizeChanged 同步真实比例
        if (block.poster == null && visible && preview == null) {
            val loaded = extractVideoPreview(src, needFrame = true)
            if (loaded.frame != null || loaded.aspectRatio != null) {
                VideoFrameCache.put(frameKey, loaded)
                preview = loaded
            }
        }
    }
    val ratio = playerRatio ?: preview?.aspectRatio
    val effectiveRatio = ratio ?: (16f / 9f)
    // 竖屏视频优先按最大高度等比收窄宽度，像竖图一样贴合画面，不再撑满宽度留出两侧黑边
    val frame = Modifier
        .heightIn(max = 560.dp)
        .aspectRatio(effectiveRatio, matchHeightConstraintsFirst = effectiveRatio < 1f)
        .clip(shape)
        .background(Color.Black)
        .border(1.dp, g.borderMuted, shape)
    Box(Modifier.fillMaxWidth().onImageVisibilityChanged { visible = it }) {
        InlineVideo(
            src,
            frame,
            watchUrl = block.watchUrl,
            onAspectRatio = { detected -> playerRatio = detected },
        ) {
            if (block.poster != null) {
                NetImage(block.poster, Modifier.fillMaxSize(), contentScale = ContentScale.Fit, placeholder = false, targetDim = 1024)
            } else {
                Box(Modifier.fillMaxSize()) {
                    preview?.frame?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit) }
                        ?: Text(tr("视频"), Modifier.padding(10.dp), color = Color.White.copy(alpha = 0.85f), fontSize = 12.sp)
                }
            }
        }
    }
}

@Composable
private fun YouTubeTile(block: HtmlBlock.YouTube) {
    val g = Gh.c
    val shape = RoundedCornerShape(6.dp)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        InlineYouTube(
            block.id, block.title,
            Modifier.fillMaxWidth().heightIn(min = 200.dp).aspectRatio(16f / 9f)
                .clip(shape).background(Color.Black).border(1.dp, g.borderMuted, shape),
            startSeconds = block.startSeconds,
        ) {
            NetImage(
                block.thumb ?: HtmlParser.youtubeThumb(block.id),
                Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
                placeholder = false,
                targetDim = 1024,
            )
        }
        Text(
            block.title.ifBlank { "YouTube" },
            color = g.fgMuted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
}

/** 行内图片（徽章等）：尺寸来自 HTML 属性，不额外占位。 */
@Composable
private fun InlineImage(src: String, alt: String, width: Int, height: Int) {
    var visible by remember { mutableStateOf(false) }
    NetImage(
        src,
        Modifier.size(width.dp, height.dp).onImageVisibilityChanged { visible = it },
        contentScale = ContentScale.Fit,
        placeholder = false,
        contentDescription = alt.ifBlank { null },
        targetDim = maxOf(width, height) * 3,
        startLoading = visible,
    )
}

private class BuiltText(
    val text: AnnotatedString,
    val inline: Map<String, InlineTextContent>,
    /** 每段链接在文字里的字符范围，长按时把它整段选中 */
    val links: List<LinkSpan> = emptyList(),
)

internal data class LinkSpan(val url: String, val start: Int, val end: Int, val label: String, val image: Inline.Image? = null)

internal fun imageLinkOnTap(link: String?, linkedImagesOpenLink: Boolean, badge: Boolean): String? =
    link?.takeIf { it.isNotBlank() && (linkedImagesOpenLink || badge) }

private fun buildInlineText(
    inlines: List<Inline>,
    accent: Color,
    codeBg: Color,
    onTasklistToggle: ((Int) -> Unit)?,
    suppressImages: Boolean = false,
): BuiltText {
    val content = HashMap<String, InlineTextContent>()
    val links = mutableListOf<LinkSpan>()
    // 连续的带链接文字合并成一段：一个链接里的多段文字（粗体、代码等）算作同一个范围
    var open: LinkSpan? = null
    fun AnnotatedString.Builder.task(index: Int, checked: Boolean) {
        val id = "task$index"
        content[id] = InlineTextContent(Placeholder(20.sp, 20.sp, PlaceholderVerticalAlign.TextCenter)) {
            Box(
                Modifier.fillMaxSize()
                    .toggleable(checked, enabled = onTasklistToggle != null, role = Role.Checkbox) {
                        onTasklistToggle?.invoke(index)
                    }
                    .drawBehind {
                        val side = size.minDimension * 0.76f
                        val inset = (size.minDimension - side) / 2
                        drawRoundRect(
                            accent, Offset(inset, inset), Size(side, side), CornerRadius(side * 0.2f),
                            style = Stroke(side * 0.1f),
                        )
                    },
                contentAlignment = Alignment.Center,
            ) {
                if (checked) Oc(R.drawable.oc_check, tint = accent, modifier = Modifier.fillMaxSize(0.65f))
            }
        }
        appendInlineContent(id, if (checked) "[x]" else "[ ]")
        append(" ")
    }
    val text = buildAnnotatedString {
        inlines.forEachIndexed { index, item ->
            when (item) {
                is Inline.Text -> {
                    if (item.taskIndex != null) {
                        task(item.taskIndex, item.taskChecked)
                        return@forEachIndexed
                    }
                    val s = item.style
                    val link = s.link
                    if (link != null) pushStringAnnotation(MD_LINK_TAG, link)
                    pushStyle(
                        SpanStyle(
                            fontWeight = if (s.bold) FontWeight.Bold else null,
                            fontStyle = if (s.italic) FontStyle.Italic else null,
                            textDecoration = if (s.strike) TextDecoration.LineThrough else null,
                            fontFamily = if (s.code) Mono else null,
                            background = if (s.code) codeBg else Color.Unspecified,
                            color = if (link != null) accent else Color.Unspecified,
                            fontSize = if (s.sub || s.superScript) 11.sp else TextUnit.Unspecified,
                            baselineShift = when { s.sub -> BaselineShift.Subscript; s.superScript -> BaselineShift.Superscript; else -> null },
                        ),
                    )
                    val start = length
                    append(item.text)
                    pop()
                    if (link != null) pop()
                    if (link != null) {
                        val label = item.text
                        open = if (open?.image == null && open?.url == link && open?.end == start) {
                            open!!.copy(end = length, label = open!!.label + label)
                        } else {
                            open?.let { links.add(it) }
                            LinkSpan(link, start, length, label)
                        }
                    } else {
                        open?.let { links.add(it) }
                        open = null
                    }
                }
                is Inline.Image -> {
                    if (suppressImages) {
                        append("[")
                        append(tr("图片"))
                        append("]")
                        return@forEachIndexed
                    }
                    val id = "img$index"
                    val h = item.height ?: 20
                    val w = item.width ?: h
                    content[id] = InlineTextContent(Placeholder(w.sp, h.sp, PlaceholderVerticalAlign.TextCenter)) { _ ->
                        InlineImage(item.src, item.alt, w, h)
                    }
                    val link = item.link
                    if (link != null) pushStringAnnotation(MD_LINK_TAG, link)
                    val start = length
                    appendInlineContent(id, item.alt.ifBlank { "image" })
                    if (link != null) pop()
                    if (link != null) {
                        open?.let { links.add(it) }
                        open = LinkSpan(link, start, length, item.alt, item)
                    } else {
                        open?.let { links.add(it) }
                        open = null
                    }
                }
                is Inline.TaskCheckbox -> task(item.index, item.checked)
                Inline.Break -> append("\n")
            }
        }
    }
    open?.let { links.add(it) }
    return BuiltText(text, content, links)
}

/**
 * 带链接的文字：短按打开链接，长按弹出链接菜单（复制 / 分享 / 浏览器打开）。
 * 长按的其余位置交给外层的文字选择。页内锚点（#标题）滚动到对应标题。
 */
@Composable
private fun HtmlText(
    inlines: List<Inline>,
    modifier: Modifier = Modifier,
    color: Color,
    fontSize: TextUnit = 15.sp,
    fontWeight: FontWeight? = null,
    lineHeight: TextUnit = TextUnit.Unspecified,
    textAlign: TextAlign? = null,
) {
    val g = Gh.c
    val linkedImagesOpenLink = LocalLinkedImagesOpenLink.current
    val onTasklistToggle = LocalTasklistToggle.current
    val inCompactQuote = LocalInsideCompactQuote.current
    val quoteJump by rememberUpdatedState(LocalActiveQuoteJump.current)
    val onLink by rememberUpdatedState(htmlLinkOpener())
    val blockAlign = LocalBlockAlign.current
    val built = remember(inlines, g.accent, g.dark, onTasklistToggle, Mono, inCompactQuote) {
        buildInlineText(
            inlines, g.accent, if (g.dark) Color(0x33656C76) else Color(0x1F818B98),
            onTasklistToggle, suppressImages = inCompactQuote,
        )
    }
    val text = built.text
    val layoutRef = remember { AtomicReference<TextLayoutResult?>(null) }
    // 长按链接时把整段链接选中：选区由这里控制，交给外层 SelectionContainer
    var forced by remember(text) { mutableStateOf<IntRange?>(null) }
    val longPressMs = LocalViewConfiguration.current.longPressTimeoutMillis
    val highlight = if (g.dark) Color(0x4D388BFD) else Color(0x4D0969DA)
    // 菜单关掉后撤掉高亮
    if (LinkMenu.url == null && forced != null) forced = null
    // 长按链接时整段链接高亮：自己画，避免 Compose 的选词只选中一个词、还弹出「全选 / 朗读」工具栏
    val tracked = if (inlines.any { it is Inline.Text && it.translated }) modifier.trackTranslationVisibility() else modifier
    val body = (if (blockAlign != null && textAlign == null) tracked.fillMaxWidth() else tracked)
        .drawWithContent {
            val range = forced
            val l = layoutRef.get()
            if (range != null && l != null) {
                runCatching { drawPath(l.getPathForRange(range.first, range.last + 1), highlight) }
            }
            drawContent()
        }
    val clickable = if (built.links.isEmpty()) body else body.pointerInput(text, linkedImagesOpenLink) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                val layout = layoutRef.get() ?: return@awaitEachGesture
                if (text.isEmpty()) return@awaitEachGesture

                // 检查触控点是否落在文本布局的有效范围（行高与左右文字边界）
                if (down.position.y < 0f || down.position.y > layout.size.height) {
                    return@awaitEachGesture
                }
                val line = layout.getLineForVerticalPosition(down.position.y)
                if (down.position.y < layout.getLineTop(line) || down.position.y > layout.getLineBottom(line)) {
                    return@awaitEachGesture
                }
                val lineLeft = layout.getLineLeft(line)
                val lineRight = layout.getLineRight(line)
                if (down.position.x < lineLeft || down.position.x > lineRight) {
                    return@awaitEachGesture
                }
                val offset = layout.getOffsetForPosition(down.position)
                if (offset !in 0 until text.length) {
                    return@awaitEachGesture
                }

                // 严格命中链接范围：start until end
                val linkSpan = built.links.firstOrNull { offset in it.start until it.end }
                val link = linkSpan?.url
                    ?: text.getStringAnnotations(MD_LINK_TAG, offset, (offset + 1).coerceAtMost(text.length))
                        .firstOrNull()?.item
                    ?: return@awaitEachGesture

                val startPos = down.position
                val touchSlop = viewConfiguration.touchSlop
                // 至少 500ms 的长按阈值，避免滑动或者快速轻按误判为长按
                val longPressThreshold = maxOf(500L, longPressMs)
                var isTap = false
                var isCanceled = false

                val timedOut = withTimeoutOrNull(longPressThreshold) {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Main)
                        val change = event.changes.firstOrNull { it.id == down.id }
                        if (change == null || change.isConsumed) {
                            isCanceled = true
                            return@withTimeoutOrNull false
                        }
                        if (change.changedToUp()) {
                            change.consume()
                            isTap = true
                            return@withTimeoutOrNull false
                        }
                        if ((change.position - startPos).getDistance() > touchSlop) {
                            isCanceled = true
                            return@withTimeoutOrNull false
                        }
                    }
                    false
                } == null

                if (isCanceled) {
                    // 滑动位移超出 touchSlop，或者被外层滚动容器消费：立刻退出，不消费事件，不做选择或弹窗
                    return@awaitEachGesture
                }

                if (isTap) {
                    // 在可跳转引用块内点按链接时优先跳回线程内原文，避免重复压入同一个 Issue 页面
                    val jump = quoteJump
                    if (jump != null) {
                        jump()
                    } else {
                        onLink(link, linkSpan?.label)
                    }
                    return@awaitEachGesture
                }

                if (timedOut) {
                    // 按住不动且位移严格在 touchSlop 阈值内超过 500ms：触发长按选择与弹窗
                    val span = linkSpan ?: built.links.firstOrNull { it.url == link }
                    val image = span?.image
                    if (linkedImagesOpenLink && image != null) {
                        val openSrc = if (ImageFetch.mimeOf(image.src) == "image/gif" && image.viewSrc != null && ImageFetch.mimeOf(image.viewSrc) != "image/gif") {
                            image.src
                        } else {
                            image.viewSrc ?: image.src
                        }
                        ImageViewer.open(openSrc, image.alt, image.link)
                    } else if (link.startsWith("https://") || link.startsWith("http://")) {
                        forced = span?.let { it.start until it.end }
                        LinkMenu.show(link, span?.label)
                    } else if (link.startsWith("#") || "#" in link) {
                        forced = span?.let { it.start until it.end }
                        val target = if (link.startsWith("#")) link.removePrefix("#") else link.substringAfter("#")
                        LinkMenu.show(link, span?.label?.takeIf { it.isNotBlank() } ?: percentDecode(target))
                    }
                    down.consume()
                    do {
                        val event = awaitPointerEvent()
                        event.changes.forEach { it.consume() }
                    } while (event.changes.any { it.pressed })
                }
            }
    }
    Text(
        text = text,
        modifier = clickable,
        color = color,
        fontSize = fontSize,
        fontWeight = fontWeight,
        lineHeight = lineHeight,
        textAlign = textAlign ?: blockAlign.textAlign(),
        // 行高不裁掉首行上方与末行下方的留白：字形较高的字体（部分系统字体、放大字号）最后一行不会被下方内容盖住
        style = LocalTextStyle.current.merge(
            TextStyle(lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None)),
        ),
        inlineContent = built.inline,
        onTextLayout = { layoutRef.set(it) },
    )
}

/** 打开 HTML 里的链接：应用内页面、浏览器，或系统应用（邮件、拨号）。 */
@Composable
private fun htmlLinkOpener(): (String, String?) -> Unit {
    val ctx = rememberCtx()
    val nav = LocalNav.current
    val scroll = LocalHtmlScroll.current
    val baseUrl = LocalBaseUrl.current
    val navigateAnchor = LocalHtmlAnchorNavigation.current
    return { url, label ->
        val cleanUrl = url.trim()
        val currentBase = baseUrl?.trim()?.removeSuffix("/").orEmpty()
        val before = cleanUrl.substringBefore('#').trim().removeSuffix("/")
        val localAnchor = '#' in cleanUrl && (before.isEmpty() || before == currentBase)
        val anchor = cleanUrl.substringAfter('#').trim()
        if (!localAnchor || (navigateAnchor?.invoke(anchor) ?: scroll?.jumpTo(anchor)) != true) {
            openHtmlLink(ctx, nav, cleanUrl, label)
        }
    }
}

internal fun openHtmlLink(ctx: Context, nav: Navigator, url: String, label: String? = null) {
    val clean = url.trim()
    val video = readmeVideo(clean, null, label.orEmpty())
    if (video is HtmlBlock.Video && label?.contains("download", true) != true && label?.contains("下载") != true) {
        VideoViewer.open(video.src)
        return
    }
    val ext = runCatching { java.net.URI(clean).path.trimEnd('/').substringAfterLast('.').lowercase() }.getOrNull()
    if (ext in setOf("png", "jpg", "jpeg", "gif", "webp", "bmp", "svg", "ico")) {
        ImageViewer.open(HtmlParser.rawImageUrl(clean), label.orEmpty())
        return
    }
    if (com.mobilegh.data.Downloads.isDownloadableUrl(clean)) {
        com.mobilegh.data.Downloads.inspectUrl(clean, label)
        return
    }
    when (val action = webLinkAction(clean, com.mobilegh.data.Net.apiHost)) {
        is WebLinkAction.Native -> nav.pushLink(action.screen)
        WebLinkAction.Browser -> ExternalLinkDialog.show(clean, label)
        WebLinkAction.System -> openSystemIntent(ctx, clean)
        WebLinkAction.Unsupported -> ctx.toast(tr("无法打开此链接"))
    }
}

/** mailto 交给邮件应用（ACTION_SENDTO），tel 交给拨号盘（ACTION_DIAL，不需要通话权限）；没有可处理的应用时提示。 */
private fun openSystemIntent(ctx: Context, url: String) {
    val action = if (externalLinkKind(url) == ExternalLinkKind.Phone) Intent.ACTION_DIAL else Intent.ACTION_SENDTO
    val intent = Intent(action, Uri.parse(url).normalizeScheme())
    if (ctx !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    try {
        ctx.startActivity(intent)
    } catch (e: ActivityNotFoundException) {
        ctx.toast(tr("无法打开此链接"))
    }
}
