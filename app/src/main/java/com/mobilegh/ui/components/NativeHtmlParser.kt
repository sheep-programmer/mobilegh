package com.mobilegh.ui.components

import com.mobilegh.data.AppLog
import com.mobilegh.data.ImageContent
import com.mobilegh.data.GitHubEmoji
import com.mobilegh.i18n.trf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import org.jsoup.select.Selector
import java.net.URI

/** 原生渲染的块级内容。 */
internal sealed interface HtmlBlock {
    data class Heading(val level: Int, val anchors: List<String>, val inlines: List<Inline>) : HtmlBlock
    data class Paragraph(val inlines: List<Inline>) : HtmlBlock
    data class ListBlock(val ordered: Boolean, val start: Int, val items: List<List<HtmlBlock>>, val taskItems: List<Boolean> = emptyList()) : HtmlBlock
    data class Code(val language: String?, val text: String) : HtmlBlock
    data class Quote(val blocks: List<HtmlBlock>) : HtmlBlock
    data class Table(val aligns: List<TableAlign>, val header: List<List<Inline>>, val rows: List<List<List<Inline>>>) : HtmlBlock
    data class Image(val src: String, val alt: String, val width: Int?, val height: Int?, val link: String? = null, val viewSrc: String? = null, val darkSrc: String? = null) : HtmlBlock
    /** 一排并排的图片：徽章行、并排的截图。按图片自身大小流式排列，放不下自动换行 */
    data class ImageRow(val images: List<Inline.Image>) : HtmlBlock
    data class Video(val src: String, val poster: String? = null, val watchUrl: String = src) : HtmlBlock
    /** 无扩展名的裸 `github.com/user-attachments/assets/<uuid>` 链接（视频/图片在紧贴文字时可能未被 GitHub 展开） */
    data class AttachmentLink(val url: String) : HtmlBlock
    /** YouTube 视频（链接封面或 iframe）：显示封面，点播放键后在应用内播放。thumb 为封面地址，没有时用 YouTube 标准封面 */
    data class YouTube(val id: String, val thumb: String?, val title: String, val startSeconds: Int = 0) : HtmlBlock
    data class Details(val open: Boolean, val summary: List<Inline>, val blocks: List<HtmlBlock>) : HtmlBlock
    data class Alert(val kind: String, val title: String, val children: List<HtmlBlock>) : HtmlBlock
    /** 必须在浏览器里运行脚本才能显示的片段（Mermaid 等图表、数学公式）：只有这一块交给 WebView */
    data class Web(val html: String, val baseUrl: String) : HtmlBlock
    /** 居中 / 靠右的容器：`<div align="center">`、`<center>`、`style="text-align:center"`，里面的文字和图片都按它对齐 */
    data class Aligned(val align: BlockAlign, val blocks: List<HtmlBlock>) : HtmlBlock
    data object Rule : HtmlBlock
}

internal enum class BlockAlign { Center, End }

/** 行内内容：带样式的文字、行内图片（徽章等）、换行。 */
internal sealed interface Inline {
    data class Text(
        val text: String,
        val style: InlineStyle = InlineStyle(),
        val taskIndex: Int? = null,
        val taskChecked: Boolean = false,
        val translated: Boolean = false,
    ) : Inline
    data class TaskCheckbox(val index: Int, val checked: Boolean) : Inline
    data class Image(val src: String, val alt: String, val width: Int?, val height: Int?, val link: String?, val badge: Boolean = false, val viewSrc: String? = null, val darkSrc: String? = null, val widthPercent: Float? = null) : Inline
    data object Break : Inline
}

internal data class InlineStyle(
    val bold: Boolean = false,
    val italic: Boolean = false,
    val strike: Boolean = false,
    val code: Boolean = false,
    val sub: Boolean = false,
    val superScript: Boolean = false,
    val link: String? = null,
)

internal enum class TableAlign { None, Left, Center, Right }

/** 解析结果：块级内容。图表与公式在其中以 [HtmlBlock.Web] 出现，其余都原生渲染。 */
internal class ParsedHtml(val blocks: List<HtmlBlock>)

/** GitHub 渲染的 HTML 解析成块级模型，供原生 Compose 渲染使用。不依赖 Android，可在单元测试中直接运行。 */
internal object HtmlParser {
    private const val WEB_ONLY =
        "math-renderer, section[data-type], [class*=mermaid], [lang=mermaid], " +
            "[lang=geojson], [lang=topojson], [lang=stl], [class~=\\b(?:language|highlight-source)-(?:geojson|topojson|stl)\\b], " +
            "[data-type=geojson], [data-type=topojson], [data-type=stl]"
    /** 含有图表或公式时整块交给 WebView 的元素：拆开会破坏排版（段落里的行内公式、表格、标题） */
    private val WEB_WHOLE = setOf("p", "pre", "table", "h1", "h2", "h3", "h4", "h5", "h6", "dl")
    private val SKIP = setOf("script", "style", "svg", "head", "template", "noscript", "button", "meta", "link")
    private val INLINE = setOf(
        "a", "abbr", "b", "bdi", "bdo", "br", "cite", "code", "data", "del", "dfn", "em", "font", "g-emoji", "i", "img",
        "input", "ins", "kbd", "label", "mark", "picture", "q", "s", "samp", "small", "span", "strike", "strong", "sub", "sup",
        "themed-picture", "time", "tt", "u", "var",
    )
    private val LANG = Regex("language-([\\w+#.-]+)")
    private val SOURCE_LANG = Regex("(?:^|\\s)highlight-(?:source|text)-([\\w+#.-]+)")

    fun parse(html: String, baseUrl: String): ParsedHtml {
        val body = Jsoup.parseBodyFragment(html).body()
        return ParsedHtml(blocks(body, Ctx(baseUrl), emptySet()))
    }

    /** 解析结果缓存：同一段 HTML 只解析一次。列表滑动时直接取结果，不在主线程上重复解析。 */
    // Keep exact keys (different HTML strings can have identical lengths and hash codes).
    // A character budget also bounds retained long comments and large README documents.
    private data class CacheKey(val html: String, val base: String)
    private val cache = LinkedHashMap<CacheKey, ParsedHtml>(64, 0.75f, true)
    private const val CACHE_ENTRIES = 600
    private const val MAX_CHARS = 2 * 1024 * 1024
    private var cachedChars = 0
    private val parseLocks = Array(32) { Any() }

    fun cached(html: String, baseUrl: String): ParsedHtml? =
        synchronized(cache) { cache[CacheKey(html, baseUrl)] }

    fun parseCached(html: String, baseUrl: String): ParsedHtml {
        val key = CacheKey(html, baseUrl)
        synchronized(cache) { cache[key] }?.let { return it }
        // Prewarming and an on-screen request may ask for the same document concurrently.
        // Never hold the lookup lock during Jsoup work.
        return synchronized(parseLocks[key.hashCode() and 31]) {
            synchronized(cache) { cache[key] }?.let { return it }
            val parsed = try {
                parse(html, baseUrl)
            } catch (e: Throwable) {
                AppLog.error("render", trf("HTML 解析失败，已退回纯文本：{0}", e.javaClass.simpleName), e)
                plainFallback(html)
            }
            if (html.length <= MAX_CHARS) synchronized(cache) {
                cache[key] = parsed
                cachedChars += html.length
                val iterator = cache.keys.iterator()
                while (cache.size > CACHE_ENTRIES || cachedChars > MAX_CHARS) {
                    cachedChars -= iterator.next().html.length
                    iterator.remove()
                }
            }
            parsed
        }
    }

    /** 解析失败时的兜底：只保留文字，不做任何结构解析，长度也有上限 */
    private fun plainFallback(html: String): ParsedHtml {
        val text = runCatching { Jsoup.parse(html).text() }
            .getOrElse { html.replace(Regex("<[^>]*>"), " ") }
            .take(20_000)
        return ParsedHtml(if (text.isBlank()) emptyList() else listOf(HtmlBlock.Paragraph(listOf(Inline.Text(limitCombiningMarks(text))))))
    }

    /** 预解析只用一个后台线程：滑动时不和界面线程抢 CPU */
    private val prewarmDispatcher = kotlinx.coroutines.Dispatchers.Default.limitedParallelism(1)

    /** 提取前排关键图片地址，供后台预先拉取到本地缓存 */
    fun extractImageUrls(blocks: List<HtmlBlock>, limit: Int = 16, dark: Boolean? = null, skipQuotes: Boolean = false): List<String> {
        val urls = LinkedHashSet<String>()
        fun add(src: String, darkSrc: String?) {
            val url = if (dark == true && !darkSrc.isNullOrBlank()) darkSrc else src
            if (urls.size < limit && url.isNotBlank() && !url.startsWith("data:")) urls.add(url)
        }
        fun scanInlines(inlines: List<Inline>) {
            for (i in inlines) {
                if (urls.size >= limit) return
                if (i is Inline.Image) add(i.src, i.darkSrc)
            }
        }
        fun scanBlocks(list: List<HtmlBlock>) {
            for (b in list) {
                if (urls.size >= limit) return
                when (b) {
                    is HtmlBlock.Image -> add(b.src, b.darkSrc)
                    is HtmlBlock.Video -> b.poster?.let { add(it, null) }
                    is HtmlBlock.YouTube -> b.thumb?.let { add(it, null) }
                    is HtmlBlock.ImageRow -> scanInlines(b.images)
                    is HtmlBlock.Paragraph -> scanInlines(b.inlines)
                    is HtmlBlock.Heading -> scanInlines(b.inlines)
                    is HtmlBlock.Table -> {
                        b.header.forEach { scanInlines(it) }
                        b.rows.forEach { row -> row.forEach { scanInlines(it) } }
                    }
                    is HtmlBlock.Aligned -> scanBlocks(b.blocks)
                    is HtmlBlock.Details -> if (dark == null || b.open) scanBlocks(b.blocks)
                    is HtmlBlock.Alert -> scanBlocks(b.children)
                    is HtmlBlock.ListBlock -> b.items.forEach { scanBlocks(it) }
                    is HtmlBlock.Quote -> if (!skipQuotes) scanBlocks(b.blocks)
                    else -> Unit
                }
            }
        }
        scanBlocks(blocks)
        return urls.toList()
    }

    /** 标题、Logo、首屏截图与徽章通常被拆成不同的滚动单元。提前预热前 32 块里的核心图片，不跨入折叠区。 */
    internal fun readmeHeaderImages(blocks: List<HtmlBlock>, dark: Boolean): List<String> {
        val candidates = extractImageUrls(blocks.take(32), limit = 36, dark = dark)
        val (badges, others) = candidates.filterNot {
            (ImageContent.decodeCamoCanonicalUrl(it) ?: it).substringBefore('?').substringBefore('#').endsWith(".gif", true)
        }.partition {
            val path = (ImageContent.decodeCamoCanonicalUrl(it) ?: it).lowercase()
            "shields.io/" in path || "badge" in path
        }
        // 保持徽章与首图穿插启动，兼顾首屏状态标识与主图速度。
        return (badges.take(1) + others.take(1) + badges.drop(1).take(7) + others.drop(1).take(5))
    }

    /** 滚动浏览长 README 时预取视口下方紧邻的若干分段图片（跳过动图 GIF），滑到即出图。 */
    internal fun readmeChunkImages(
        chunks: List<List<HtmlBlock>>,
        range: IntRange,
        dark: Boolean,
        limit: Int = 8,
    ): List<String> {
        if (chunks.isEmpty() || limit <= 0) return emptyList()
        val start = range.first.coerceAtLeast(0)
        val end = range.last.coerceAtMost(chunks.lastIndex)
        if (start > end) return emptyList()
        val blocks = ArrayList<HtmlBlock>(end - start + 1)
        for (i in start..end) blocks.addAll(chunks[i])
        return extractImageUrls(blocks, limit = limit * 2, dark = dark)
            .filterNot {
                (ImageContent.decodeCamoCanonicalUrl(it) ?: it).substringBefore('?').substringBefore('#').endsWith(".gif", true)
            }
            .take(limit)
    }

    /** 只预取开头第一排按百分比拼接的仓库小图，不进入折叠区或表格。 */
    internal fun firstGallery(blocks: List<HtmlBlock>, dark: Boolean): List<String> {
        fun find(block: HtmlBlock): HtmlBlock.ImageRow? = when (block) {
            is HtmlBlock.Aligned -> block.blocks.take(8).firstNotNullOfOrNull(::find)
            is HtmlBlock.ImageRow -> block.takeIf {
                it.images.size in 2..4 && it.images.all { image ->
                    image.widthPercent?.let { width -> width <= 50f } == true
                }
            }
            else -> null
        }
        val row = blocks.take(16).firstNotNullOfOrNull(::find) ?: return emptyList()
        return extractImageUrls(listOf(row), dark = dark).filter { url ->
            val raw = ImageContent.normalize(url)
            ImageContent.parseUrl(raw)?.first == "raw.githubusercontent.com" &&
                ImageContent.mimeOf(raw) in setOf("image/webp", "image/png", "image/jpeg")
        }
    }

    /**
     * 预先解析：文档/评论加载完成后先在单线程快速完成 HTML 解析并收集前排图片，
     * 随即退出解析队列并发拉取与解码图片，不让慢图阻塞后续评论的解析与首屏图片启动。
     */
    suspend fun prewarm(
        htmls: List<String>,
        baseUrl: String,
        imageBudget: Int = 8,
        decodeImages: Boolean = false,
        skipQuotes: Boolean = false,
        imageMaxDim: Int = 1024,
    ) {
        val urlsToWarm = kotlinx.coroutines.withContext(prewarmDispatcher) {
            val prefetched = LinkedHashSet<String>()
            for (html in htmls.take(24)) {
                kotlinx.coroutines.yield()
                if (html.isNotBlank()) {
                    val parsed = parseCached(html, baseUrl)
                    if (prefetched.size < imageBudget) {
                        extractImageUrls(parsed.blocks, limit = imageBudget - prefetched.size, skipQuotes = skipQuotes)
                            .filter {
                                !(com.mobilegh.data.MediaProxy.hasExpiredToken(it) &&
                                    !com.mobilegh.data.ImageFetch.hasPublicAttachmentFallback(it))
                            }
                            .forEach { prefetched.add(it) }
                    }
                }
            }
            prefetched.toList()
        }
        if (urlsToWarm.isEmpty()) return
        if (decodeImages) {
            coroutineScope {
                for (imgUrl in urlsToWarm) {
                    launch(Dispatchers.IO) {
                        Images.prepareReadmeImage(imgUrl, imageMaxDim)
                    }
                }
            }
        } else {
            urlsToWarm.forEach(com.mobilegh.data.ImageFetch::prefetch)
        }
    }

    /** 相对地址按页面地址解析；页内锚点原样保留，交给渲染层跳转。 */
    private class Ctx(val baseUrl: String) {
        // 同一文档的块和行内元素共用选择器，不跨并发解析共享匹配状态。
        val webOnly by lazy(LazyThreadSafetyMode.NONE) { Selector.evaluatorOf(WEB_ONLY) }
        val allowPublicAttachmentFallback by lazy(LazyThreadSafetyMode.NONE) {
            com.mobilegh.data.Net.isConfirmedPublicRepoUrl(baseUrl)
        }
        var taskIndex: Int = 0
        fun url(raw: String): String = safeResolve(baseUrl, raw)
        fun imageUrl(raw: String): String = resolveImageUrl(baseUrl, raw).also { resolved ->
            if (allowPublicAttachmentFallback) com.mobilegh.data.ImageFetch.rememberPublicAttachment(resolved)
        }
    }

    internal fun resolveImageUrl(baseUrl: String, raw: String): String {
        val path = raw.trim()
        val base = runCatching { URI(baseUrl) }.getOrNull()
        // GitHub README /images/foo.png means the repository root, not github.com/images.
        // Keep this image-only: /owner/repo/issues links are still website-relative.
        if (path.startsWith("/") && !path.startsWith("//") && base?.host in setOf("github.com", "raw.githubusercontent.com")) {
            val parts = base!!.rawPath.split('/').filter { it.isNotEmpty() }
            val websitePath = path.removePrefix("/")
            if (base.host == "github.com" && (websitePath.startsWith("user-attachments/") ||
                    websitePath.startsWith("assets/") ||
                    (parts.size >= 2 && websitePath.startsWith("${parts[0]}/${parts[1]}/")))) return safeResolve(baseUrl, raw)
            val count = if (base.host == "github.com" && parts.getOrNull(2) in setOf("blob", "raw")) 4
                else if (base.host == "raw.githubusercontent.com") 3 else 0
            if (count > 0 && parts.size >= count) {
                return safeResolve("${base.scheme}://${base.host}/${parts.take(count).joinToString("/")}/", path.removePrefix("/"))
            }
        }
        return safeResolve(baseUrl, raw)
    }

    /** 安全解析相对 URL，对空格、特殊字符及非 ASCII/CJK 字符做分段编码，避免 URI.create 抛 IllegalArgumentException */
    internal fun safeResolve(baseUrl: String, rel: String): String {
        val trimmed = rel.trim()
        if (trimmed.isEmpty() || trimmed.startsWith("#") || trimmed.startsWith("data:")) return trimmed
        if (trimmed.contains("://")) return trimmed
        when (externalLinkKind(trimmed)) {
            ExternalLinkKind.Mail, ExternalLinkKind.Phone -> return trimmed
            else -> Unit
        }
        val baseUri = runCatching { URI(baseUrl) }.getOrNull()
        val beforeAnchor = trimmed.substringBefore('#')
        val queryPart = if ('?' in beforeAnchor) "?" + beforeAnchor.substringAfter('?') else ""
        val anchorPart = if ('#' in trimmed) "#" + trimmed.substringAfter('#').replace(" ", "%20") else ""
        val pathPart = beforeAnchor.substringBefore('?')
        val encodedPath = pathPart.split('/').joinToString("/") { seg ->
            runCatching {
                val decoded = java.net.URLDecoder.decode(seg, "UTF-8")
                java.net.URLEncoder.encode(decoded, "UTF-8")
                    .replace("+", "%20")
                    .replace("%2F", "/")
            }.getOrDefault(seg)
        }
        val encodedRel = encodedPath + queryPart + anchorPart
        val resolved = runCatching { baseUri?.resolve(encodedRel)?.toString() }.getOrNull()
        if (resolved != null) return resolved

        return if (trimmed.startsWith("/")) {
            if (baseUrl.contains("://")) {
                val scheme = baseUrl.substringBefore("://")
                val host = baseUrl.substringAfter("://").substringBefore('/')
                "$scheme://$host$trimmed"
            } else trimmed
        } else {
            val dir = if (baseUrl.endsWith("/")) baseUrl else baseUrl.substringBeforeLast('/') + "/"
            dir + trimmed
        }
    }

    /** 收集 [parent] 下的块级内容；连续的行内内容合并成段落。 */
    private fun blocks(parent: Node, ctx: Ctx, skip: Set<String>): MutableList<HtmlBlock> {
        val out = mutableListOf<HtmlBlock>()
        val run = mutableListOf<Inline>()
        fun flush() {
            val inl = trimInlines(run)
            run.clear()
            if (inl.isNotEmpty()) out += flow(inl)
        }
        for (child in parent.childNodes()) {
            when (child) {
                is TextNode -> run += Inline.Text(collapse(limitCombiningMarks(child.wholeText)))
                is Element -> {
                    val tag = child.normalName()
                    val skipByClass = skip.any { selector ->
                        selector.contains("markdown-alert-title", ignoreCase = true) && child.classNames().any { it.contains("markdown-alert-title", ignoreCase = true) }
                    }
                    when {
                        tag in SKIP || tag in skip || skipByClass -> Unit
                        tag == "a" && child.selectFirst("video, iframe") != null -> {
                            flush()
                            out += blocks(child, ctx, emptySet())
                        }
                        tag in INLINE && child.selectFirst(ctx.webOnly) == null -> inlineElement(child, InlineStyle(), ctx, run)
                        webWhole(child, ctx) -> {
                            flush()
                            out += HtmlBlock.Web(child.outerHtml(), ctx.baseUrl)
                        }
                        else -> {
                            flush()
                            blockElement(child, ctx, out)
                        }
                    }
                }
            }
        }
        flush()
        pairVideoPosters(out)
        return out
    }

    /**
     * 是否把 [el] 整块交给 WebView：它本身就是图表 / 公式，或者里面有图表 / 公式而又不能拆开
     * （段落、表格、标题，或者只含行内内容的容器）。含有其他块级内容的容器继续往下拆，只把图表那一块交出去。
     */
    private fun webWhole(el: Element, ctx: Ctx): Boolean {
        if (el.`is`(ctx.webOnly)) return true
        if (el.selectFirst(ctx.webOnly) == null) return false
        val tag = el.normalName()
        if (tag in WEB_WHOLE || tag in INLINE) return true
        return el.children().none { c -> c.normalName() !in INLINE && c.normalName() !in SKIP }
    }

    private val TEXT_ALIGN = Regex("""text-align\s*:\s*(center|right)""", RegexOption.IGNORE_CASE)

    /** 元素自身声明的对齐：align 属性、style 里的 text-align，或 `<center>` 标签 */
    internal fun blockAlignOf(el: Element): BlockAlign? {
        if (el.normalName() == "center") return BlockAlign.Center
        val v = el.attr("align").trim().lowercase().ifEmpty { TEXT_ALIGN.find(el.attr("style"))?.groupValues?.get(1)?.lowercase().orEmpty() }
        return when (v) {
            "center" -> BlockAlign.Center
            "right" -> BlockAlign.End
            else -> null
        }
    }

    private fun blockElement(el: Element, ctx: Ctx, out: MutableList<HtmlBlock>) {
        val align = blockAlignOf(el)
        if (align == null || el.normalName() in setOf("td", "th", "table")) return blockElementPlain(el, ctx, out)
        val inner = mutableListOf<HtmlBlock>()
        blockElementPlain(el, ctx, inner)
        if (inner.isNotEmpty()) out += HtmlBlock.Aligned(align, inner)
    }

    private fun blockElementPlain(el: Element, ctx: Ctx, out: MutableList<HtmlBlock>) {
        val tag = el.normalName()
        when {
            tag.length == 2 && tag[0] == 'h' && tag[1] in '1'..'6' -> {
                // 同时登记两种写法：网页里的目录链接可能指向 "user-content-特性"，也可能只写 "特性"。
                // GitHub 现在的标题结构是 <div class="markdown-heading"><h2>…</h2><a id="user-content-…">，
                // 锚点是 h2 的兄弟节点而不是子节点，所以要把父级和紧随其后的 anchor 一起算进来。
                val rawText = el.text().trim()
                val ids = buildList {
                    add(el.id())
                    addAll(el.select("[id]").map { it.id() })
                    el.parent()?.takeIf { it.className().contains("markdown-heading") }?.let { p ->
                        add(p.id())
                        addAll(p.select("a[id]").map { it.id() })
                    }
                    el.nextElementSibling()?.takeIf { it.normalName() == "a" }?.let { add(it.id()) }
                    if (rawText.isNotBlank()) {
                        add(rawText)
                        add(headingSlug(rawText))
                    }
                }
                val anchors = ids.flatMap { listOf(it, anchorName(it)) }.filter { it.isNotBlank() }.distinct()
                val inl = trimInlines(collect(el, InlineStyle(), ctx))
                if (inl.isNotEmpty()) out += HtmlBlock.Heading(tag[1] - '0', anchors, inl)
            }
            tag == "pre" -> out += HtmlBlock.Code(languageOf(el), el.wholeText().trimEnd('\n'))
            tag == "div" && el.className().contains("highlight") && el.selectFirst("pre") != null -> {
                val pre = el.selectFirst("pre")!!
                val lang = languageOf(pre) ?: classLanguage(el)
                out += HtmlBlock.Code(lang, pre.wholeText().trimEnd('\n'))
            }
            tag == "ul" || tag == "ol" -> {
                val elements = el.children().filter { it.normalName() == "li" }
                val items = elements.map { blocks(it, ctx, emptySet()) }
                val taskItems = elements.map(::isTaskListItem)
                out += HtmlBlock.ListBlock(tag == "ol", el.attr("start").toIntOrNull() ?: 1, items, taskItems)
            }
            tag == "blockquote" -> out += HtmlBlock.Quote(blocks(el, ctx, emptySet()))
            tag == "table" -> out += table(el, ctx)
            tag == "details" -> {
                val summary = el.children().firstOrNull { it.normalName() == "summary" }
                val title = summary?.let { trimInlines(collect(it, InlineStyle(), ctx)) }.orEmpty()
                out += HtmlBlock.Details(el.hasAttr("open"), title, blocks(el, ctx, setOf("summary")))
            }
            tag == "div" && el.classNames().any { it.startsWith("markdown-alert-") } -> {
                val kind = el.classNames().first { it.startsWith("markdown-alert-") }.removePrefix("markdown-alert-")
                val title = el.selectFirst("[class*=markdown-alert-title]")?.text().orEmpty().ifBlank {
                    kind.replaceFirstChar { it.uppercase() }
                }
                out += HtmlBlock.Alert(kind, title, blocks(el, ctx, setOf("[class*=markdown-alert-title]")))
            }
            // GitHub 把标题包在 <div class="markdown-heading"><h2>…</h2><a class="anchor">…</a></div> 里，
            // 只渲染里面的标题，不把锚点链接（svg 图标）当成内容
            tag == "div" && el.className().contains("markdown-heading") -> {
                el.children().firstOrNull { it.normalName().length == 2 && it.normalName()[0] == 'h' }
                    ?.let { blockElementPlain(it, ctx, out) }
            }
            tag == "hr" -> out += HtmlBlock.Rule
            tag == "video" -> {
                val poster = el.attr("poster").takeIf { it.isNotBlank() }?.let(ctx::imageUrl)
                val sources = sequenceOf(el.attr("src")) + el.select("source[src]").asSequence().map { it.attr("src") } +
                    sequenceOf(el.attr("data-canonical-src"))
                sources.filter { it.isNotBlank() }.map(ctx::url).firstNotNullOfOrNull {
                    readmeVideo(it, poster, el.attr("title"), explicit = true)
                }?.let { out += it }
            }
            tag == "iframe" -> {
                val src = ctx.url(el.attr("src"))
                val video = readmeVideo(src, null, el.attr("title"))
                if (video != null) out += video
                else if (isVideoPage(src)) out += HtmlBlock.Paragraph(
                    listOf(Inline.Text(el.attr("title").ifBlank { src }, InlineStyle(link = src))),
                )
            }
            else -> out += blocks(el, ctx, emptySet())
        }
    }

    internal fun isTaskListItem(el: Element): Boolean =
        el.classNames().any { it.equals("task-list-item", true) } || el.selectFirst("input[type=checkbox]") != null

    private fun Element.widthPercent(): Float? {
        val raw = attr("width").trim()
        if (!raw.endsWith('%')) return null
        return raw.dropLast(1).trim().toFloatOrNull()?.takeIf { it.isFinite() && it > 0f }?.coerceAtMost(100f)
    }

    private fun flow(inl: List<Inline>): List<HtmlBlock> {
        val images = inl.filterIsInstance<Inline.Image>()
        if (images.isEmpty()) return splitStandaloneMediaLines(inl)
        if (images.size == 1 && !isInlineImage(images.single())) {
            val image = images.single()
            if (inl.all { it === image || it is Inline.Break || (it is Inline.Text && it.text.isBlank()) }) {
                imageVideo(image)?.let { return listOf(it) }
            }
        }
        // 整段只有图片（徽章行、赞助商 logo、并排截图）：一排图片并排流式显示。
        // 这一步必须先于「行内图片」判断：带 height=36 的 logo 若塞进文字行，行高固定，会上下重叠
        val onlyImages = inl.all { it is Inline.Image || it is Inline.Break || (it is Inline.Text && it.text.isBlank()) }
        if (onlyImages && images.none { it.widthPercent == 100f } &&
            (images.size > 1 || images.single().widthPercent != null || images.single().badge || isInlineImage(images.single()))
        ) {
            return listOf(HtmlBlock.ImageRow(images))
        }
        if (images.all { isInlineImage(it) }) return listOf(HtmlBlock.Paragraph(inl))
        val out = mutableListOf<HtmlBlock>()
        var seg = mutableListOf<Inline>()
        fun emit() {
            val t = trimInlines(seg)
            seg = mutableListOf()
            if (t.isNotEmpty()) out += HtmlBlock.Paragraph(t)
        }
        for (item in inl) {
            if (item is Inline.Image && !isInlineImage(item)) {
                emit()
                // 链接到 YouTube 的封面（或封面本身来自 YouTube）是视频，不当成普通图片：显示封面并可在应用内播放
                out += imageVideo(item) ?: HtmlBlock.Image(item.src, item.alt, item.width, item.height, item.link, item.viewSrc, item.darkSrc)
            } else {
                seg += item
            }
        }
        emit()
        return out
    }

    private val IMAGE_EXT = Regex("""\.(png|jpe?g|gif|webp|bmp|avif|svg)$""", RegexOption.IGNORE_CASE)

    internal fun isImageFileUrl(url: String): Boolean =
        url.startsWith("http", true) && IMAGE_EXT.containsMatchIn(url.substringBefore('#').substringBefore('?'))

    /** 仓库文件页地址（/blob/）换成能直接取图片的 /raw/ 地址；其他地址不变 */
    internal fun rawImageUrl(url: String): String =
        if (url.contains("github.com/") && url.contains("/blob/")) url.replaceFirst("/blob/", "/raw/") else url

    /** 徽章：shields.io、各类 badge.svg、状态图标。通常是 SVG，高约 20px，没有写宽高属性 */
    internal fun isBadgeUrl(url: String): Boolean {
        val u = url.lowercase().substringBefore('#')
        return "shields.io" in u || "badge" in u || "/badges/" in u || u.substringBefore('?').endsWith(".svg")
    }

    /** 高度不超过一行字（24px）的图片当作文字中的徽章 / 图标（行内），更大的图片单独成块显示。 */
    internal fun isInlineImage(i: Inline.Image) = (i.height ?: 0) in 1..24

    private val YOUTUBE_ID = Regex("""[A-Za-z0-9_-]{11}""")

    /**
     * 从 YouTube 相关地址取出视频编号：youtu.be/ID、youtube.com/watch?v=ID、/shorts/ID、/embed/ID，
     * 以及封面图 img.youtube.com/vi/ID/...。不是视频的地址（频道、搜索等）返回 null。
     */
    internal fun youtubeId(url: String?): String? {
        if (url.isNullOrBlank()) return null
        val (rawHost, path, query) = ImageContent.parseUrl(url.trim()) ?: return null
        val host = rawHost.removePrefix("www.").removePrefix("m.")
        val segs = path.split('/').filter { it.isNotEmpty() }
        val id = when (host) {
            "youtu.be" -> segs.firstOrNull()
            "img.youtube.com", "i.ytimg.com" -> if (segs.firstOrNull() in setOf("vi", "vi_webp")) segs.getOrNull(1) else null
            "youtube.com", "youtube-nocookie.com" -> when (segs.firstOrNull()) {
                "shorts", "embed", "live", "v" -> segs.getOrNull(1)
                "watch" -> query?.split('&')?.map { it.substringBefore('#') }?.firstOrNull { it.startsWith("v=") }?.removePrefix("v=")
                else -> null
            }
            else -> null
        }
        return id?.takeIf { YOUTUBE_ID.matches(it) }
    }

    internal fun youtubeThumb(id: String) = "https://img.youtube.com/vi/$id/hqdefault.jpg"

    private fun collect(el: Element, style: InlineStyle, ctx: Ctx): MutableList<Inline> =
        mutableListOf<Inline>().also { inlineChildren(el, style, ctx, it) }

    private fun inlineChildren(el: Element, style: InlineStyle, ctx: Ctx, out: MutableList<Inline>) {
        for (child in el.childNodes()) {
            when (child) {
                is TextNode -> out += Inline.Text(if (style.code) limitCombiningMarks(child.wholeText) else collapse(limitCombiningMarks(child.wholeText)), style)
                is Element -> inlineElement(child, style, ctx, out)
            }
        }
    }

    private fun inlineElement(el: Element, style: InlineStyle, ctx: Ctx, out: MutableList<Inline>) {
        when (val tag = el.normalName()) {
            in SKIP -> Unit
            "br" -> out += Inline.Break
            "picture" -> {
                var darkSource: String? = null
                var lightSource: String? = null
                el.children().filter { it.normalName() == "source" }.forEach { source ->
                    val media = source.attr("media").lowercase()
                    val srcset = source.attr("srcset").trim().substringBefore(',').trim().substringBefore(' ')
                    if (srcset.isNotBlank()) {
                        val resolved = ctx.imageUrl(srcset)
                        if (media.contains("prefers-color-scheme") && media.contains("dark")) darkSource = resolved
                        else if (media.contains("prefers-color-scheme") && media.contains("light")) lightSource = resolved
                    }
                }
                val img = el.selectFirst("img")
                if (img != null) {
                    val imgSrc = ctx.imageUrl(img.attr("src").ifBlank { img.attr("data-canonical-src") })
                    val src = lightSource?.takeIf { it.isNotBlank() } ?: imgSrc
                    if (src.isNotBlank()) {
                        val original = img.attr("data-canonical-src").ifBlank { src }
                        val imageLink = style.link?.takeIf { isImageFileUrl(it) }
                        val percent = img.widthPercent()
                        out += Inline.Image(
                            src = src,
                            alt = img.attr("alt"),
                            width = img.attr("width").toIntOrNull(),
                            height = img.attr("height").toIntOrNull(),
                            link = if (imageLink != null) null else style.link,
                            badge = percent == null && isBadgeUrl(original),
                            viewSrc = imageLink?.let { rawImageUrl(it) }?.takeIf { it != rawImageUrl(src) },
                            darkSrc = darkSource?.takeIf { it.isNotBlank() && it != src },
                            widthPercent = percent,
                        )
                    }
                }
            }
            "img" -> {
                val src = ctx.imageUrl(el.attr("src").ifBlank { el.attr("data-canonical-src") })
                if (src.isNotBlank()) {
                    // camo 代理地址把原始地址编码进了路径；原始地址在 data-canonical-src 里，判断是不是徽章用它
                    val original = el.attr("data-canonical-src").ifBlank { src }
                    // 外层链接指向的就是图片文件（点缩略图看大图）：直接进看图器，不再先跳到仓库的文件页
                    val imageLink = style.link?.takeIf { isImageFileUrl(it) }
                    // width="100%" 这类全宽横幅 SVG（如个人主页头图、贪吃蛇贡献图）不应被归类成小徽标
                    val percent = el.widthPercent()
                    out += Inline.Image(
                        src, el.attr("alt"), el.attr("width").toIntOrNull(), el.attr("height").toIntOrNull(),
                        if (imageLink != null) null else style.link, percent == null && isBadgeUrl(original),
                        viewSrc = imageLink?.let { rawImageUrl(it) }?.takeIf { it != rawImageUrl(src) },
                        widthPercent = percent,
                    )
                }
            }
            "a" -> {
                val href = el.attr("href").trim()
                val visible = el.text()
                // 标题旁的锚点图标：没有文字的页内锚点不显示
                if (href.startsWith("#") && visible.isBlank()) return
                val link = if (href.isBlank()) style.link else ctx.url(href)
                // GitHub 自动链接会把紧跟网址的全角标点也算进网址：链接只包到标点之前
                val cut = if (visible.startsWith("http")) CJK_LINK_CUT.find(visible)?.range?.first else null
                if (cut != null && el.childNodeSize() == 1 && el.childNode(0) is TextNode) {
                    val url = visible.substring(0, cut)
                    out += Inline.Text(url, style.copy(link = url))
                    out += Inline.Text(visible.substring(cut), style)
                } else {
                    inlineChildren(el, style.copy(link = link), ctx, out)
                }
            }
            "strong", "b" -> inlineChildren(el, style.copy(bold = true), ctx, out)
            "em", "i" -> inlineChildren(el, style.copy(italic = true), ctx, out)
            "del", "s", "strike" -> inlineChildren(el, style.copy(strike = true), ctx, out)
            "code", "tt", "kbd", "samp" -> inlineChildren(el, style.copy(code = true), ctx, out)
            "sub" -> inlineChildren(el, style.copy(sub = true), ctx, out)
            "sup" -> inlineChildren(el, style.copy(superScript = true), ctx, out)
            "input" -> if (el.attr("type").equals("checkbox", ignoreCase = true)) {
                val checked = el.hasAttr("checked")
                out += Inline.Text(if (checked) "☑ " else "☐ ", style, taskIndex = ctx.taskIndex++, taskChecked = checked)
            }
            "g-emoji" -> {
                val text = el.text()
                val alias = el.attr("alias")
                val value = text.ifBlank { if (alias.isBlank()) "" else ":$alias:" }
                out += Inline.Text(if (!style.code && value.startsWith(':')) GitHubEmoji.decode(value) else value, style)
            }
            else -> {
                if (tag.isEmpty()) return
                inlineChildren(el, style, ctx, out)
            }
        }
    }

    private fun table(el: Element, ctx: Ctx): HtmlBlock.Table {
        val all = el.select("tr")
        val headRow = el.select("thead tr").firstOrNull()
            ?: all.firstOrNull()?.takeIf { r -> r.children().any { it.normalName() == "th" } }
        val body = all.filter { it != headRow }
        val aligns = (headRow ?: body.firstOrNull())?.let { cells(it).map(::alignOf) }.orEmpty()
        val header = headRow?.let { cells(it).map { c -> trimInlines(collect(c, InlineStyle(), ctx)) } }.orEmpty()
        val rows = body.map { row -> cells(row).map { c -> trimInlines(collect(c, InlineStyle(), ctx)) } }
        return HtmlBlock.Table(aligns, header, rows)
    }

    private fun cells(row: Element): List<Element> =
        row.children().filter { it.normalName() == "th" || it.normalName() == "td" }

    private fun alignOf(cell: Element): TableAlign {
        val a = cell.attr("align").lowercase()
        val s = cell.attr("style").lowercase()
        return when {
            a == "center" || s.contains("center") -> TableAlign.Center
            a == "right" || s.contains("right") -> TableAlign.Right
            a == "left" || s.contains("left") -> TableAlign.Left
            else -> TableAlign.None
        }
    }

    private fun classLanguage(el: Element): String? {
        val classes = el.className()
        val language = (LANG.find(classes) ?: SOURCE_LANG.find(classes))?.groupValues?.get(1)
        return when (language) {
            "html-basic" -> "html"
            "md", "gfm" -> "markdown"
            else -> language
        }
    }

    private fun languageOf(pre: Element): String? =
        pre.attr("lang").trim().takeIf { it.isNotEmpty() }
            ?: pre.selectFirst("code")?.let(::classLanguage)
            ?: classLanguage(pre)

    private fun anchorName(id: String) = id.removePrefix("user-content-")

    private fun collapse(s: String) = s.replace(whitespaceRun, " ")
}

private val whitespaceRun = Regex("""\s+""")
private val hyphenRun = Regex("-+")

/** 把标题文字转换为 GitHub 锚点 slug（全小写、去除非字母数字标点、空格转连字符） */
internal fun headingSlug(text: String): String {
    val lower = text.lowercase(java.util.Locale.ROOT)
    val clean = StringBuilder()
    for (i in 0 until lower.length) {
        val c = lower[i]
        if (c.isLetterOrDigit() || c.isWhitespace() || c == '-') {
            clean.append(c)
        }
    }
    return clean.toString().trim().replace(whitespaceRun, "-").replace(hyphenRun, "-")
}

/** 去掉首尾空白（含换行产生的空格和多余的换行符），空文字段一并去掉。 */
internal fun trimInlines(src: List<Inline>): List<Inline> {
    val list = src.toMutableList()
    fun trimEdge(first: Boolean) {
        while (list.isNotEmpty()) {
            val i = if (first) 0 else list.lastIndex
            when (val item = list[i]) {
                is Inline.Break -> list.removeAt(i)
                is Inline.Text -> {
                    val t = if (first) item.text.trimStart() else item.text.trimEnd()
                    if (t.isEmpty()) {
                        list.removeAt(i)
                    } else {
                        list[i] = item.copy(text = t)
                        return
                    }
                }
                else -> return
            }
        }
    }
    trimEdge(first = true)
    trimEdge(first = false)
    return list.filterNot { it is Inline.Text && it.text.isEmpty() }
}
