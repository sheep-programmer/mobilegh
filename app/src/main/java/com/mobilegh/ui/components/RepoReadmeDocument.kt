package com.mobilegh.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalContext
import com.mobilegh.data.Api
import com.mobilegh.nav.retain
import kotlinx.coroutines.launch
import com.mobilegh.ui.theme.Gh
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal class RepoReadmeDocument(val html: String, val ref: String, val baseUrl: String, val parsed: ParsedHtml) {
    val chunks: List<List<HtmlBlock>> = splitReadme(parsed.blocks)
    val isChunked: Boolean get() = chunks.isNotEmpty()
    val renderedBlocks: List<HtmlBlock> = if (isChunked) chunks.flatten() else parsed.blocks
    private val titles = HashMap<String, HtmlBlock.Heading>()
    private val anchors = buildMap {
        fun addAnchors(blocks: List<HtmlBlock>, index: Int) {
            for (block in blocks) when (block) {
                is HtmlBlock.Heading -> block.anchors.forEach {
                    titles.putIfAbsent(it, block)
                    if (isChunked) putIfAbsent(it, index)
                }
                is HtmlBlock.ListBlock -> block.items.forEach { addAnchors(it, index) }
                is HtmlBlock.Aligned -> addAnchors(block.blocks, index)
                is HtmlBlock.Quote -> addAnchors(block.blocks, index)
                is HtmlBlock.Details -> if (block.open) addAnchors(block.blocks, index) else Unit
                else -> Unit
            }
        }
        if (isChunked) chunks.forEachIndexed { index, blocks -> addAnchors(blocks, index) }
        else addAnchors(parsed.blocks, 0)
    }

    fun headingFor(anchor: String): HtmlBlock.Heading? = titles[anchor] ?: findHtmlAnchor(titles, anchor)
    fun chunkFor(anchor: String): Int? = findHtmlAnchor(anchors, anchor)
}

@Composable
internal fun rememberRepoReadme(
    html: String?,
    ref: String,
    positionKey: String,
    resolveBaseUrl: (String) -> String,
): RepoReadmeDocument? {
    val retained = retain("repo-rendered:$positionKey") { mutableStateOf<RepoReadmeDocument?>(null) }
    // Returning to the page needs the real item sizes on the first layout. A refresh also keeps
    // the previous document laid out until the replacement is ready.
    var rendered by remember(retained, html, ref) {
        val current = retained.value?.takeIf { it.html == html && it.ref == ref }
        // 长文档即使命中 HTML 缓存，拆分列表和建立锚点索引也可能耗时。96KB 以内直接同步命中首帧渲染，避免闪一帧骨架。
        val instant = current ?: html?.takeIf { it.length <= 96 * 1024 }?.let { raw ->
            val baseUrl = resolveBaseUrl(raw)
            HtmlParser.cached(raw, baseUrl)?.let { RepoReadmeDocument(raw, ref, baseUrl, it) }
        }
        mutableStateOf(instant ?: retained.value)
    }
    LaunchedEffect(retained, html, ref) {
        if (html == null) {
            retained.value = null
            rendered = null
        } else if (rendered?.html != html || rendered?.ref != ref) {
            val result = withContext(Dispatchers.Default) {
                val baseUrl = resolveBaseUrl(html)
                val parsed = HtmlParser.parseCached(html, baseUrl)
                RepoReadmeDocument(html, ref, baseUrl, parsed)
            }
            retained.value = result
            rendered = result
        } else {
            retained.value = rendered
        }
    }
    val document = rendered.takeIf { html != null }
    val dark = Gh.c.dark
    val context = LocalContext.current
    val prewarmWidth = remember(context) {
        val dm = context.resources.displayMetrics
        Images.readmePrewarmWidth(dm.widthPixels, dm.density)
    }
    LaunchedEffect(document, dark, ref, html, prewarmWidth) {
        if (document == null || document.html != html || document.ref != ref) return@LaunchedEffect
        val urls = withContext(Dispatchers.Default) { HtmlParser.readmeHeaderImages(document.renderedBlocks, dark) }
        for (url in urls) launch { Images.prepareReadmeImage(url, prewarmWidth) }
        if (Api.prefetchLimited()) return@LaunchedEffect
        val gallery = withContext(Dispatchers.IO) {
            val network = context.getSystemService(android.net.ConnectivityManager::class.java)
            if (network?.isActiveNetworkMetered == false) HtmlParser.firstGallery(document.renderedBlocks, dark) - urls.toSet()
            else emptyList()
        }
        for (url in gallery) launch { Images.prepareGalleryImage(url) }
    }
    return document
}

private val markdownExtensions = listOf(
    org.commonmark.ext.gfm.tables.TablesExtension.create(),
    org.commonmark.ext.gfm.strikethrough.StrikethroughExtension.create(),
)
private val readmeParser by lazy { org.commonmark.parser.Parser.builder().extensions(markdownExtensions).build() }
private val readmeRenderer by lazy {
    org.commonmark.renderer.html.HtmlRenderer.builder().extensions(markdownExtensions).sanitizeUrls(true).build()
}

internal fun readmePreviewBody(markdown: String): org.jsoup.nodes.Element {
    val body = org.jsoup.Jsoup.parseBodyFragment(readmeRenderer.render(readmeParser.parse(markdown))).body()
    body.select("script,style,iframe,object,embed,base,form").remove()
    return body
}

internal fun renderReadmePreview(markdown: String): String {
    val body = readmePreviewBody(markdown)
    val anchors = mutableSetOf<String>()
    body.select("h1,h2,h3,h4,h5,h6").forEach { heading ->
        val slug = headingSlug(heading.text())
        var anchor = slug
        var index = 0
        while (!anchors.add(anchor)) anchor = "$slug-${++index}"
        heading.attr("id", "user-content-$anchor")
    }
    return body.html()
}

/**
 * 每个段落和列表项独立定位。上方的段落增加译文时，LazyColumn 仍能按阅读中的段落和偏移量布局。
 * 原文与译文使用相同的切分，切换模式不会改变锚点编号。
 */
private fun splitReadme(blocks: List<HtmlBlock>): List<List<HtmlBlock>> {
    fun parts(block: HtmlBlock): List<HtmlBlock> = when {
        block is HtmlBlock.ListBlock && block.items.size > 1 -> block.items.mapIndexed { index, item ->
            block.copy(
                start = block.start + index,
                items = listOf(item),
                taskItems = block.taskItems.getOrNull(index)?.let { listOf(it) }.orEmpty(),
            )
        }
        block is HtmlBlock.Aligned && block.blocks.size > 1 ->
            block.blocks.flatMap(::parts).map { block.copy(blocks = listOf(it)) }
        else -> listOf(block)
    }
    val sections = blocks.flatMap(::parts)
    return if (sections.size < 2) emptyList() else sections.map { listOf(it) }
}

/** Card edges continue across lazy items, with rounding only at the top and bottom. */
@Composable
internal fun ReadmeCardSection(first: Boolean = false, last: Boolean = false, content: @Composable () -> Unit) {
    val g = Gh.c
    if (!first && !last) {
        val borderColor = g.border
        val canvasColor = g.canvas
        Box(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .background(canvasColor)
                .drawBehind {
                    val stroke = 1.dp.toPx()
                    drawRect(borderColor, topLeft = Offset.Zero, size = Size(stroke, size.height))
                    drawRect(borderColor, topLeft = Offset(size.width - stroke, 0f), size = Size(stroke, size.height))
                }
                .padding(horizontal = 1.dp),
        ) { content() }
        return
    }
    val top = if (first) 8.dp else 0.dp
    val bottom = if (last) 8.dp else 0.dp
    val shape = RoundedCornerShape(topStart = top, topEnd = top, bottomStart = bottom, bottomEnd = bottom)
    Box(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = if (first) 16.dp else 0.dp)
            .clip(shape).background(g.border)
            .padding(start = 1.dp, end = 1.dp, top = if (first) 1.dp else 0.dp, bottom = if (last) 1.dp else 0.dp)
            .background(g.canvas),
    ) { content() }
}
