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
    private val anchors = buildMap {
        fun addAnchors(blocks: List<HtmlBlock>, index: Int) {
            for (block in blocks) when (block) {
                is HtmlBlock.Heading -> block.anchors.forEach { putIfAbsent(it, index) }
                is HtmlBlock.ListBlock -> block.items.forEach { addAnchors(it, index) }
                is HtmlBlock.Aligned -> addAnchors(block.blocks, index)
                is HtmlBlock.Quote -> addAnchors(block.blocks, index)
                is HtmlBlock.Details -> if (block.open) addAnchors(block.blocks, index) else Unit
                else -> Unit
            }
        }
        chunks.forEachIndexed { index, blocks -> addAnchors(blocks, index) }
    }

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
        // 长文档即使命中 HTML 缓存，拆分列表和建立锚点索引也可能耗时。返回时仍直接用已排好的文档。
        val instant = current ?: html?.takeIf { it.length <= 48 * 1024 }?.let { raw ->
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
    LaunchedEffect(document, dark, ref, html) {
        if (document == null || document.html != html || document.ref != ref) return@LaunchedEffect
        val urls = withContext(Dispatchers.Default) { HtmlParser.readmeHeaderImages(document.renderedBlocks, dark) }
        for (url in urls) launch { Images.prepareReadmeImage(url) }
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

internal fun renderReadmePreview(markdown: String): String {
    val body = org.jsoup.Jsoup.parseBodyFragment(readmeRenderer.render(readmeParser.parse(markdown))).body()
    body.select("script,style,iframe,object,embed,base,form").remove()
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

private const val READ_ME_EAGER_LIMIT = 12
private const val CHUNK_SIZE = 4

private fun isHeavyReadmeBlock(block: HtmlBlock): Boolean = when (block) {
    is HtmlBlock.Code,
    is HtmlBlock.Table,
    is HtmlBlock.Image,
    is HtmlBlock.ImageRow,
    is HtmlBlock.Web,
    -> true
    is HtmlBlock.ListBlock -> block.items.size >= 3
    is HtmlBlock.Aligned -> block.blocks.size >= CHUNK_SIZE
    else -> false
}

/** Keeps short documents intact; slices large containers finely so bilingual LazyColumn items stay light per frame. */
private fun splitReadme(blocks: List<HtmlBlock>): List<List<HtmlBlock>> {
    fun parts(block: HtmlBlock): List<HtmlBlock> = when (block) {
        is HtmlBlock.ListBlock -> if (block.items.size <= CHUNK_SIZE) listOf(block) else
            block.items.chunked(CHUNK_SIZE).mapIndexed { index, items ->
                val startIdx = index * CHUNK_SIZE
                val endIdx = (startIdx + items.size).coerceAtMost(block.taskItems.size)
                val tasks = if (startIdx < endIdx) block.taskItems.subList(startIdx, endIdx) else emptyList()
                block.copy(start = block.start + startIdx, items = items, taskItems = tasks)
            }
        is HtmlBlock.Aligned -> {
            val children = block.blocks.flatMap(::parts)
            if (children.size <= CHUNK_SIZE) listOf(block) else
                children.chunked(CHUNK_SIZE).map { block.copy(blocks = it) }
        }
        else -> listOf(block)
    }
    val parts = blocks.flatMap(::parts)
    if (parts.size == blocks.size && blocks.size <= READ_ME_EAGER_LIMIT && parts.none(::isHeavyReadmeBlock)) return emptyList()
    return buildList {
        var chunk = mutableListOf<HtmlBlock>()
        for (block in parts) {
            val heavy = isHeavyReadmeBlock(block)
            if (chunk.isNotEmpty() && (chunk.size == CHUNK_SIZE || block is HtmlBlock.Heading || heavy)) {
                add(chunk)
                chunk = mutableListOf()
            }
            chunk.add(block)
            if (heavy) {
                add(chunk)
                chunk = mutableListOf()
            }
        }
        if (chunk.isNotEmpty()) add(chunk)
    }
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
