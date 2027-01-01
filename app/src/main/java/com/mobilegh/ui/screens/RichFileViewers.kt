package com.mobilegh.ui.screens

import com.mobilegh.ui.theme.Mono
import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import com.mobilegh.ui.components.ReadmeChunkZoomBox
import com.mobilegh.ui.components.ReadmeZoomState
import com.mobilegh.ui.components.markdownPan
import com.mobilegh.ui.components.readmeZoomViewport
import com.mobilegh.ui.components.rememberReadmeZoom
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.referentialEqualityPolicy
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.AudioAttributes
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerControlView
import com.mobilegh.R
import com.mobilegh.data.VideoRoute
import com.mobilegh.i18n.tr
import com.mobilegh.i18n.trf
import com.mobilegh.nav.LocalNav
import com.mobilegh.ui.components.CodeView
import com.mobilegh.ui.components.CompactSearchField
import com.mobilegh.ui.components.FieldAction
import com.mobilegh.ui.components.GhDialog
import com.mobilegh.ui.components.GhTooltip
import com.mobilegh.ui.components.HDivider
import com.mobilegh.ui.components.InlineVideo
import com.mobilegh.ui.components.Oc
import com.mobilegh.ui.components.WEB_ASSET_HOST
import com.mobilegh.ui.components.copy
import com.mobilegh.ui.components.highlightLines
import com.mobilegh.ui.components.limitCombiningMarks
import com.mobilegh.ui.components.rememberCtx
import com.mobilegh.ui.components.syntaxColors
import com.mobilegh.ui.components.toast
import com.mobilegh.ui.components.escapeHtml
import com.mobilegh.ui.components.openHtmlLink
import com.mobilegh.ui.components.rememberDocumentWebViewFactory
import com.mobilegh.ui.components.wrapHtml
import com.mobilegh.ui.components.WebHtmlView
import com.mobilegh.ui.theme.Gh
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

enum class RichFileFormat { Pdf, Video, Audio, GeoJson, TopoJson, Stl, Mermaid, Html, Json, Diff, Archive, Document, Binary, Markdown, Plain }

private val libraries = Regex("""[.]so(?:[.][0-9]+)+$""")
private val binaryExtensions = setOf(
    "so", "elf", "o", "ko", "a", "dylib", "dll", "exe", "sys", "bin", "class", "dex", "wasm",
    "sqlite", "sqlite3", "db", "db3", "psd", "woff", "woff2", "ttf", "ttc", "otf", "gz", "xz", "bz2", "zst",
    "7z", "rar", "keystore", "jks", "doc", "xls", "ppt", "lib", "pyc", "rmeta", "rlib", "pak",
)
private val archiveExtensions = setOf("zip", "jar", "apk", "aab", "aar", "apks", "xapk", "war", "ear",
    "ipa", "whl", "nupkg", "vsix", "epub", "cbz", "kmz", "tar", "tgz")
private val documentExtensions = setOf("docx", "xlsx", "pptx", "docm", "xlsm", "pptm", "odt", "ods", "odp")
internal val RichFileFormat.needsBytes get() = when (this) {
    RichFileFormat.Pdf, RichFileFormat.Video, RichFileFormat.Audio, RichFileFormat.Stl,
    RichFileFormat.Archive, RichFileFormat.Document, RichFileFormat.Binary -> true
    else -> false
}

fun classifyFileFormat(path: String): RichFileFormat {
    val name = path.substringAfterLast('/').lowercase()
    val extension = name.substringAfterLast('.', "")
    return when {
        extension == "pdf" -> RichFileFormat.Pdf
        extension in setOf("mp4", "webm", "mov", "m4v", "mkv", "3gp") -> RichFileFormat.Video
        extension in setOf("mp3", "wav", "m4a", "ogg", "flac", "aac", "opus", "oga", "m4b") -> RichFileFormat.Audio
        extension == "geojson" -> RichFileFormat.GeoJson
        extension == "topojson" -> RichFileFormat.TopoJson
        extension == "stl" -> RichFileFormat.Stl
        extension in setOf("mmd", "mermaid") -> RichFileFormat.Mermaid
        extension in setOf("html", "htm") -> RichFileFormat.Html
        extension in setOf("md", "markdown", "mdown", "mkd", "mdx", "mediawiki", "rdoc", "pod", "creole", "rst", "adoc", "asciidoc", "org", "textile") -> RichFileFormat.Markdown
        extension in setOf("json", "jsonc") -> RichFileFormat.Json
        extension in setOf("diff", "patch") -> RichFileFormat.Diff
        extension in archiveExtensions || name.endsWith(".tar.gz") -> RichFileFormat.Archive
        extension in documentExtensions -> RichFileFormat.Document
        extension in binaryExtensions || libraries.containsMatchIn(name) -> RichFileFormat.Binary
        else -> RichFileFormat.Plain
    }
}

fun filePreviewFormat(path: String): RichFileFormat = classifyFileFormat(path)

private val prettyJson = Json { prettyPrint = true }

fun prettyPrintJson(source: String): String = runCatching {
    prettyJson.encodeToString(JsonElement.serializer(), Json.parseToJsonElement(source))
}.getOrElse { source }

enum class DiffLineKind { Add, Remove, Hunk, Header, Context }

fun classifyDiffLine(line: String): DiffLineKind = when {
    line.startsWith("@@") -> DiffLineKind.Hunk
    line.startsWith("diff --git") || line.startsWith("index ") || line.startsWith("---") || line.startsWith("+++") -> DiffLineKind.Header
    line.startsWith("+") -> DiffLineKind.Add
    line.startsWith("-") -> DiffLineKind.Remove
    else -> DiffLineKind.Context
}

@Composable
fun RichFilePreview(
    format: RichFileFormat,
    source: String,
    modifier: Modifier = Modifier,
    onDownload: (() -> Unit)? = null,
    loadBytes: (suspend (Int) -> ByteArray)? = null,
    rawUrl: String? = null,
    isPrivate: Boolean = false,
    lfs: (@Composable (com.mobilegh.data.LfsPointer, String) -> Unit)? = null,
) {
    when (format) {
        RichFileFormat.Json -> JsonTreePreview(source, modifier)
        RichFileFormat.Diff -> DiffPreview(source, modifier)
        RichFileFormat.Archive, RichFileFormat.Document ->
            ArchiveFilePreview(modifier, onDownload, loadBytes, format == RichFileFormat.Document)
        RichFileFormat.Binary -> BinaryFilePreview(modifier, onDownload, loadBytes, lfs)
        RichFileFormat.Html -> SafeHtmlPreview(source, modifier)
        RichFileFormat.Pdf -> PdfFilePreview(source, modifier, onDownload, loadBytes)
        RichFileFormat.Video -> MediaFilePreview(format, source, rawUrl, modifier, onDownload, loadBytes, isPrivate)
        RichFileFormat.Audio -> MediaFilePreview(format, source, rawUrl, modifier, onDownload, loadBytes, isPrivate)
        RichFileFormat.GeoJson, RichFileFormat.TopoJson, RichFileFormat.Stl, RichFileFormat.Mermaid ->
            DiagramFilePreview(format, source, modifier, loadBytes)
        else -> FallbackPreview(format, modifier, onDownload)
    }
}

@Composable
fun PdfFilePreview(
    source: String,
    modifier: Modifier = Modifier,
    onDownload: (() -> Unit)? = null,
    loadBytes: (suspend (Int) -> ByteArray)? = null,
) {
    val context = LocalContext.current
    var error by remember(loadBytes) { mutableStateOf<String?>(null) }
    var renderer by remember(loadBytes) { mutableStateOf<PdfHolder?>(null) }
    LaunchedEffect(loadBytes) {
        if (loadBytes == null) {
            error = tr("暂时无法加载 PDF 文件")
            return@LaunchedEffect
        }
        var temp: File? = null
        var descriptor: ParcelFileDescriptor? = null
        var opened: PdfHolder? = null
        try {
            val bytes = loadBytes(32 * 1024 * 1024)
            renderer = withContext(Dispatchers.IO) {
                val file = File.createTempFile("mgh_pdf_", ".pdf", context.cacheDir)
                temp = file
                file.writeBytes(bytes)
                val pfd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
                descriptor = pfd
                PdfHolder(file, pfd, PdfRenderer(pfd)).also {
                    opened = it
                    require(it.pageCount > 0)
                }
            }
            kotlinx.coroutines.awaitCancellation()
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            error = tr("PDF 文件无法预览")
        } finally {
            // Close only the resources opened by this load, even on cancellation during open.
            withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) {
                closeCapturedSnapshot(opened) { it.close() }
                if (opened == null) {
                    runCatching { descriptor?.close() }
                    temp?.delete()
                }
            }
        }
    }
    when {
        renderer != null -> PdfPages(renderer!!, modifier, onDownload)
        error != null -> ErrorFallback(error!!, modifier, onDownload)
        else -> LoadingFallback(modifier)
    }
}

/** Applies a lifecycle cleanup to the value captured by an effect snapshot. */
internal fun <T> closeCapturedSnapshot(snapshot: T?, close: (T) -> Unit) {
    snapshot?.let(close)
}

private class PdfHolder(
    val file: File,
    val descriptor: ParcelFileDescriptor,
    val renderer: PdfRenderer,
) {
    private val lock = Any()
    @Volatile private var closed = false
    /** PdfRenderer.pageCount is read once, before any lifecycle callback can close it. */
    val pageCount: Int = renderer.pageCount

    // A page may still be drawn after eviction. Only release our reference to it.
    private val cache = object : android.util.LruCache<Pair<Int, Int>, Bitmap>(20 * 1024 * 1024) {
        override fun sizeOf(key: Pair<Int, Int>, value: Bitmap) = value.allocationByteCount
    }

    fun renderPage(index: Int, widthPx: Int): Bitmap? = synchronized(lock) {
        if (closed || index !in 0 until pageCount) return@synchronized null
        renderer.openPage(index).use { page ->
            val aspect = page.height.toDouble() / page.width.coerceAtLeast(1)
            require(aspect in 0.01..100.0)
            val width = minOf(widthPx.coerceIn(1, 3200), kotlin.math.sqrt(4_000_000 / aspect).toInt(),
                (8192 / aspect).toInt()).coerceAtLeast(1)
            val key = index to width
            cache.get(key)?.let { return@synchronized it }
            val height = (width * aspect).roundToInt().coerceAtLeast(1)
            val out = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            out.eraseColor(android.graphics.Color.WHITE)
            page.render(out, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            cache.put(key, out)
            out
        }
    }

    fun close() {
        synchronized(lock) {
            if (closed) return
            closed = true
            cache.evictAll()
            runCatching { renderer.close() }
            runCatching { descriptor.close() }
            runCatching { file.delete() }
        }
    }
}

@Composable
private fun PdfPages(holder: PdfHolder, modifier: Modifier, onDownload: (() -> Unit)?) {
    val list = rememberLazyListState()
    val zoom = rememberReadmeZoom(list)
    Column(modifier.fillMaxSize().background(Gh.c.canvas)) {
        PreviewToolbar(R.drawable.oc_file, tr("PDF 预览"), trf("共 {0} 页", holder.pageCount), onDownload) {
            val percent = (zoom.scale * 100).roundToInt()
            Text("$percent%", color = Gh.c.accent, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            val reset = zoom.scale > 1f
            PreviewAction(if (reset) R.drawable.oc_sync else R.drawable.oc_plus,
                if (reset) tr("适应宽度") else tr("放大"), iconOnly = true) {
                if (reset) zoom.reset() else {
                    val size = zoom.viewport?.size ?: return@PreviewAction
                    val center = Offset(size.width / 2f, size.height / 2f)
                    val anchor = zoom.focus(center) ?: zoom.focus(center.copy(y = size.height * 0.2f))
                    anchor?.move(anchor.start, 2f)
                }
            }
        }
        BoxWithConstraints(Modifier.fillMaxWidth().weight(1f).padding(horizontal = 12.dp)) {
            val widthPx = constraints.maxWidth
            LazyColumn(
                Modifier.fillMaxSize().testTag("pdf-pages").readmeZoomViewport(zoom, panOnDown = false)
                    .pointerInput(zoom) {
                        detectTapGestures(onDoubleTap = { point ->
                            zoom.focus(point)?.move(point, if (zoom.scale > 1f) 1f else 2f)
                        })
                    },
                state = list,
            ) {
                items(holder.pageCount, key = { "page-$it" }, contentType = { "pdf" }) { index ->
                    PdfPage(holder, index, widthPx, zoom)
                }
            }
        }
    }
}

@Composable
private fun PdfPage(holder: PdfHolder, index: Int, widthPx: Int, zoom: ReadmeZoomState) {
    var bitmap by remember(holder, index) { mutableStateOf<Bitmap?>(null) }
    var failed by remember(holder, index) { mutableStateOf(false) }
    LaunchedEffect(holder, index, widthPx) {
        // Keep drawing the current bitmap while fingers move. Only rasterize the settled scale.
        snapshotFlow { (widthPx * zoom.scale).roundToInt().coerceAtMost(3200) }.collectLatest { target ->
            if (bitmap != null) delay(160)
            val next = withContext(Dispatchers.IO) {
                try { holder.renderPage(index, target) } catch (_: Exception) { null }
            }
            if (next != null) bitmap = next
            failed = next == null && bitmap == null
        }
    }
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        val label = trf("第 {0} / {1} 页", index + 1, holder.pageCount)
        Text(label, color = Gh.c.fgMuted, fontSize = 11.sp)
        ReadmeChunkZoomBox(zoom, "page-$index") {
            val page = bitmap
            val content = Modifier.fillMaxWidth().markdownPan(zoom).background(Color.White)
            when {
                page != null -> Image(page.asImageBitmap(), null, content.testTag("pdf-page-$index"),
                    contentScale = ContentScale.FillWidth)
                failed -> Text(tr("此页无法渲染"), Modifier.padding(24.dp), color = Gh.c.fgMuted)
                else -> Box(content.aspectRatio(0.707f))
            }
        }
    }
}

@Composable
internal fun PreviewAction(
    icon: Int, label: String, iconOnly: Boolean = false, selected: Boolean = false,
    onClick: () -> Unit,
) {
    val g = Gh.c
    val shape = RoundedCornerShape(50)
    val tint = if (selected) g.accent else g.fg
    GhTooltip(label.takeIf { iconOnly }) {
        Row(
            Modifier.clip(shape).background(if (selected) g.accentSubtle else g.btnBg)
                .border(1.dp, if (selected) g.accent else g.border, shape)
                .clickable(role = Role.Button, onClick = onClick)
                .heightIn(min = 34.dp).padding(horizontal = if (iconOnly) 10.dp else 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Oc(icon, tint, 15.dp, contentDescription = label.takeIf { iconOnly })
            if (!iconOnly) Text(label, color = tint, fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1)
        }
    }
}

@Composable
internal fun PreviewToolbar(
    icon: Int, title: String, detail: String? = null, onDownload: (() -> Unit)? = null,
    actions: @Composable (compact: Boolean) -> Unit = {},
) {
    val g = Gh.c
    BoxWithConstraints(Modifier.fillMaxWidth().background(g.canvasSubtle)) {
        val compact = maxWidth < 440.dp * LocalDensity.current.fontScale
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            Oc(icon, g.fgMuted, 18.dp)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, color = g.fg, fontWeight = FontWeight.SemiBold, fontSize = 14.sp,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (detail != null) Text(detail, color = g.fgMuted, fontSize = 12.sp, lineHeight = 16.sp)
            }
            actions(compact)
            if (onDownload != null) PreviewAction(R.drawable.oc_download, tr("下载"), onClick = onDownload)
        }
    }
    HDivider()
}

@Composable
internal fun PreviewSearch(query: String, label: String, change: (String) -> Unit) {
    CompactSearchField(query, change, label, Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 9.dp),
        trailing = if (query.isEmpty()) null else ({ FieldAction(R.drawable.oc_x, tr("清空关键词")) { change("") } }))
}

@Composable
private fun Modifier.withTreeGuides(depth: Int): Modifier {
    val color = Gh.c.borderMuted.copy(alpha = 0.55f)
    // Leave room for a name and a value even for deeply nested documents on narrow screens.
    val levels = depth.coerceAtMost(((LocalConfiguration.current.screenWidthDp - 236) / 15).coerceIn(2, 14))
    return drawBehind {
        val step = 15.dp.toPx()
        repeat(levels) { level ->
            val x = 18.dp.toPx() + level * step
            drawLine(color, Offset(x, 0f), Offset(x, size.height), strokeWidth = 1.dp.toPx())
        }
    }.padding(start = (8 + 15 * levels).dp, end = 10.dp)
}

@Composable
private fun TreeArrow(expandable: Boolean, expanded: Boolean) {
    Box(Modifier.size(20.dp), contentAlignment = Alignment.Center) {
        if (expandable) Oc(if (expanded) R.drawable.oc_chevron_down else R.drawable.oc_chevron_right, Gh.c.fgMuted, 15.dp,
            contentDescription = if (expanded) tr("折叠") else tr("展开"))
    }
}

@Composable
private fun TreeBadge(label: String) {
    val g = Gh.c
    Text(label, Modifier.background(g.canvasSubtle, RoundedCornerShape(6.dp))
        .border(1.dp, g.borderMuted, RoundedCornerShape(6.dp)).padding(horizontal = 6.dp, vertical = 1.dp),
        fontSize = 11.sp, lineHeight = 16.sp, color = g.fgMuted, fontFamily = Mono, maxLines = 1)
}

@Composable
private fun highlighted(text: String, query: String): AnnotatedString {
    val color = Gh.c.attentionSubtle
    val fg = Gh.c.fg
    return remember(text, query, color, fg) {
        val safe = limitCombiningMarks(text)
        val term = query.trim()
        if (term.isEmpty()) AnnotatedString(safe) else buildAnnotatedString {
            append(safe)
            var start = safe.indexOf(term, ignoreCase = true)
            while (start >= 0) {
                addStyle(SpanStyle(background = color, color = fg, fontWeight = FontWeight.Bold), start, start + term.length)
                start = safe.indexOf(term, start + term.length, ignoreCase = true)
            }
        }
    }
}

@Composable
fun JsonTreePreview(source: String, modifier: Modifier = Modifier) {
    val g = Gh.c
    val context = rememberCtx()
    var query by remember(source) { mutableStateOf("") }
    var searching by remember(source) { mutableStateOf(false) }
    var expandAll by remember(source) { mutableStateOf(false) }
    var toggles by remember(source) { mutableStateOf(setOf("root")) }
    var root by remember(source) { mutableStateOf<JsonElement?>(null, referentialEqualityPolicy()) }
    var rows by remember(source) { mutableStateOf<List<JsonTreeNode>?>(null, referentialEqualityPolicy()) }
    var selected by remember(source) { mutableStateOf<JsonTreeNode?>(null) }
    var invalid by remember(source) { mutableStateOf(false) }
    val scroll = rememberLazyListState()
    LaunchedEffect(source) {
        root = withContext(Dispatchers.Default) {
            runCatching { Json.parseToJsonElement(source) }.getOrNull()
        }
        invalid = root == null
    }
    val document = root
    if (document != null) LaunchedEffect(document, query, toggles, expandAll) {
        val term = query
        val changed = toggles
        val all = expandAll
        rows = withContext(Dispatchers.Default) {
            runCatching { jsonRows(document, term) { all != (it in changed) } }.getOrNull()
        }
        invalid = rows == null
    }
    LaunchedEffect(query) { scroll.requestScrollToItem(0) }
    fun showAll(open: Boolean) {
        query = ""
        toggles = emptySet()
        expandAll = open
        scroll.requestScrollToItem(0)
    }
    val summary = when (document) {
        is JsonObject -> trf("对象 · {0} 个键", document.size)
        is JsonArray -> trf("数组 · {0} 项", document.size)
        else -> null
    }
    Column(modifier.fillMaxSize().background(g.canvas)) {
        PreviewToolbar(R.drawable.oc_code, "JSON", summary) { compact ->
            PreviewAction(R.drawable.oc_search, tr("搜索"), iconOnly = true, selected = searching) {
                searching = !searching
                if (!searching) query = ""
            }
            PreviewAction(R.drawable.oc_unfold, tr("展开全部"), iconOnly = compact) { showAll(true) }
            PreviewAction(R.drawable.oc_fold, tr("折叠全部"), iconOnly = compact) { showAll(false) }
        }
        if (searching) PreviewSearch(query, tr("搜索键名或值")) { query = it }
        val visible = rows
        when {
            invalid -> {
                Text(tr("无法解析 JSON，显示原文"), color = g.fgMuted, modifier = Modifier.padding(12.dp))
                CodeView(remember(source) { source.lines().map { AnnotatedString(it) } }, true, Modifier.weight(1f))
            }
            visible == null -> LoadingFallback(Modifier.weight(1f))
            visible.isEmpty() -> Text(tr("无匹配结果"), Modifier.padding(16.dp), color = g.fgMuted)
            else -> LazyColumn(Modifier.fillMaxWidth().weight(1f), state = scroll, contentPadding = PaddingValues(vertical = 6.dp)) {
                items(visible, key = { it.path }, contentType = { it.kind }) { node ->
                    val valueColor = when (node.kind) {
                        JsonNodeKind.String -> g.success
                        JsonNodeKind.Number -> g.done
                        JsonNodeKind.Boolean -> g.severe
                        else -> g.fgMuted
                    }
                    Row(
                        Modifier.fillMaxWidth().clipToBounds()
                            .background(if (query.isNotBlank() && node.expanded) g.accentSubtle else Color.Transparent)
                            .combinedClickable(
                                onLongClickLabel = tr("JSON 节点"), onLongClick = { selected = node },
                                onClick = {
                                    if (!node.expandable || query.isNotBlank()) selected = node
                                    else toggles = if (node.path in toggles) toggles - node.path else toggles + node.path
                                },
                            )
                            .withTreeGuides(node.depth).padding(vertical = 7.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        TreeArrow(node.expandable, node.expanded)
                        val keyText = if (node.depth == 0) "$" else node.key.ifEmpty { "\"\"" }
                        val keyColor = if (node.expanded && query.isNotBlank()) g.fg else g.accent
                        if (node.kind == JsonNodeKind.Object || node.kind == JsonNodeKind.Array) {
                            Text(
                                highlighted(keyText, query),
                                Modifier.weight(1f, fill = false),
                                fontFamily = Mono,
                                fontWeight = FontWeight.Medium,
                                fontSize = 13.sp,
                                lineHeight = 20.sp,
                                color = keyColor,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(": ", color = g.fgMuted, fontFamily = Mono, fontSize = 13.sp, lineHeight = 20.sp)
                            TreeBadge(node.valueSummary)
                        } else {
                            val keyAnnotated = highlighted(keyText, query)
                            val valueAnnotated = highlighted(node.valueSummary, query)
                            val combined = remember(keyAnnotated, valueAnnotated, keyColor, valueColor, g.fgMuted, node.kind) {
                                buildAnnotatedString {
                                    pushStyle(SpanStyle(color = keyColor, fontWeight = FontWeight.Medium))
                                    append(keyAnnotated)
                                    pop()
                                    pushStyle(SpanStyle(color = g.fgMuted))
                                    append(": ")
                                    pop()
                                    pushStyle(
                                        SpanStyle(
                                            color = valueColor,
                                            fontStyle = if (node.kind == JsonNodeKind.Null) FontStyle.Italic else FontStyle.Normal,
                                        ),
                                    )
                                    append(valueAnnotated)
                                    pop()
                                }
                            }
                            Text(
                                combined,
                                Modifier.weight(1f),
                                fontSize = 13.sp,
                                lineHeight = 20.sp,
                                fontFamily = Mono,
                            )
                        }
                    }
                }
            }
        }
    }
    selected?.let { node ->
        GhDialog(tr("JSON 节点"), { selected = null }) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(node.jsonPath, fontFamily = Mono, color = g.fg, maxLines = 3, overflow = TextOverflow.Ellipsis)
                PreviewAction(R.drawable.oc_link, tr("复制 JSONPath")) {
                    context.copy(node.jsonPath, tr("已复制 JSONPath"))
                    selected = null
                }
                PreviewAction(R.drawable.oc_copy, tr("复制值")) {
                    context.copy(node.copyValue(), tr("已复制值"))
                    selected = null
                }
            }
        }
    }
}

@Composable
fun DiffPreview(source: String, modifier: Modifier = Modifier) {
    LazyColumn(modifier.fillMaxSize()) {
        items(source.lines()) { line ->
            val kind = classifyDiffLine(line)
            val color = when (kind) {
                DiffLineKind.Add -> Gh.c.successSubtle
                DiffLineKind.Remove -> Gh.c.dangerSubtle
                DiffLineKind.Hunk -> Gh.c.accentSubtle
                else -> Color.Transparent
            }
            Text(line, Modifier.fillMaxWidth().background(color).padding(horizontal = 10.dp, vertical = 2.dp), fontFamily = Mono, fontSize = 12.sp, color = Gh.c.fg)
        }
    }
}

private fun archiveIcon(name: String) = when (name.substringAfterLast('.', "").lowercase()) {
    "zip", "jar", "apk", "aab", "rar", "tar", "gz", "7z" -> R.drawable.oc_package
    "png", "jpg", "jpeg", "webp", "gif", "svg", "mp3", "mp4", "wav", "webm" -> R.drawable.oc_file_media
    "kt", "kts", "java", "py", "js", "ts", "css", "html", "xml", "json", "yaml", "yml", "rs", "go",
    "c", "cpp", "h", "sh", "rb", "swift", "toml", "properties", "gradle" -> R.drawable.oc_file_code
    "md", "mdx", "rst" -> R.drawable.oc_book
    "diff", "patch" -> R.drawable.oc_file_diff
    "csv", "tsv" -> R.drawable.oc_table
    else -> R.drawable.oc_file
}

@Composable
fun ArchivePreview(entries: List<ArchiveEntryInfo>, modifier: Modifier = Modifier, onDownload: (() -> Unit)? = null) {
    var tree by remember(entries) { mutableStateOf<ArchiveTree?>(null) }
    var failed by remember(entries) { mutableStateOf(false) }
    LaunchedEffect(entries) {
        tree = withContext(Dispatchers.Default) { runCatching { buildArchiveTree(entries) }.getOrNull() }
        failed = tree == null
    }
    if (failed) ErrorFallback(tr("压缩包无法预览"), modifier, onDownload)
    else tree?.let { ArchiveBrowser(it, modifier, onDownload, null) } ?: LoadingFallback(modifier)
}

@Composable
private fun ArchiveBrowser(tree: ArchiveTree, modifier: Modifier, onDownload: (() -> Unit)?, archive: File?, text: (() -> Unit)? = null) {
    val g = Gh.c
    val context = rememberCtx()
    var query by remember(tree) { mutableStateOf("") }
    var opened by remember(tree) {
        mutableStateOf(if (tree.fileCount <= 8) tree.roots.filter { it.directory }.map { it.path }.toSet() else emptySet())
    }
    var selected by remember(tree) { mutableStateOf<ArchiveEntryInfo?>(null) }
    var rows by remember(tree) { mutableStateOf<List<ArchiveNode>?>(null, referentialEqualityPolicy()) }
    val scroll = rememberLazyListState()
    LaunchedEffect(tree, query, opened) {
        val search = query
        val folders = opened
        rows = withContext(Dispatchers.Default) { tree.rows(search, folders) }
    }
    LaunchedEffect(query) { scroll.requestScrollToItem(0) }
    Column(modifier.fillMaxSize().background(g.canvas)) {
        PreviewToolbar(R.drawable.oc_package, trf("{0} 个文件 · {1} 个文件夹", tree.fileCount, tree.folderCount),
            trf("解压后 {0}", fmtArchiveSize(tree.bytes)), onDownload) {
            if (text != null) PreviewAction(R.drawable.oc_book, tr("正文预览"), iconOnly = true, onClick = text)
        }
        if (tree.fileCount > 8) PreviewSearch(query, tr("搜索文件")) { query = it }
        val visible = rows
        val shape = RoundedCornerShape(12.dp)
        when {
            visible == null -> LoadingFallback(Modifier.weight(1f))
            visible.isEmpty() -> Text(if (tree.roots.isEmpty()) tr("压缩包为空") else tr("无匹配结果"),
                Modifier.padding(16.dp), color = g.fgMuted)
            else -> LazyColumn(
                Modifier.fillMaxWidth().weight(1f, fill = false)
                    .padding(horizontal = 12.dp, vertical = if (tree.fileCount > 8) 0.dp else 12.dp)
                    .clip(shape).border(1.dp, g.border, shape), state = scroll,
            ) {
                itemsIndexed(visible, key = { _, node -> node.path }, contentType = { _, node -> node.directory }) { index, node ->
                    val file = node.entry
                    val open = node.directory && (query.isNotBlank() || node.path in opened)
                    val enabled = if (file == null) node.children.isNotEmpty() && query.isBlank() else archive != null
                    Row(
                        Modifier.fillMaxWidth().clipToBounds().background(if (node.directory) g.canvasSubtle else g.canvas)
                            .clickable(enabled = enabled) {
                                if (file == null) opened = if (open) opened - node.path else opened + node.path
                                else if (file.uncompressedSize > ARCHIVE_TEXT_LIMIT) context.toast(tr("仅支持预览不超过 128 KiB 的文本文件"))
                                else selected = file
                            }
                            .withTreeGuides(node.depth).padding(vertical = 11.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TreeArrow(node.directory && node.children.isNotEmpty(), open)
                        Oc(if (node.directory) R.drawable.oc_file_directory_fill else archiveIcon(node.name),
                            if (node.directory) g.folder else g.fgMuted, 17.dp)
                        Text(highlighted(node.name, query), Modifier.weight(1f).padding(horizontal = 7.dp),
                            color = g.fg, fontFamily = Mono, fontSize = 13.sp, lineHeight = 18.sp,
                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                        if (file == null) TreeBadge(trf("{0} 项", node.children.size))
                        else {
                            val ext = node.name.substringAfterLast('.', "").takeIf { it.length in 1..5 && it.all(Char::isLetterOrDigit) }
                            if (ext != null) {
                                TreeBadge(ext.uppercase())
                                Spacer(Modifier.size(7.dp))
                            }
                            Text(fmtArchiveSize(file.uncompressedSize), color = g.fgMuted, fontSize = 11.sp,
                                fontFamily = Mono, maxLines = 1)
                        }
                    }
                    if (index < visible.lastIndex) HDivider()
                }
            }
        }
    }
    if (archive != null) selected?.let { ArchiveTextDialog(archive, it) { selected = null } }
}

@Composable
private fun ArchiveTextDialog(archive: File, entry: ArchiveEntryInfo, dismiss: () -> Unit) {
    val context = rememberCtx()
    val g = Gh.c
    var result by remember(archive, entry) { mutableStateOf<Pair<String, List<AnnotatedString>>?>(null) }
    var failed by remember(archive, entry) { mutableStateOf(false) }
    LaunchedEffect(archive, entry, g.dark) {
        result = withContext(Dispatchers.IO) {
            runCatching { readArchiveText(archive, entry.path) }.getOrNull()
        }?.let { text ->
            withContext(Dispatchers.Default) { text to highlightLines(text, entry.path, syntaxColors(g)) }
        }
        failed = result == null
    }
    GhDialog(entry.path.substringAfterLast('/'), dismiss, confirm = tr("复制内容"), confirmEnabled = result != null,
        onConfirm = { result?.let { context.copy(it.first) } }, dismissText = tr("关闭")) {
        val content = result
        when {
            failed -> Text(tr("无法预览。文件可能已损坏，或不是 UTF-8 文本。"), color = g.fgMuted)
            content == null -> LoadingFallback(Modifier.height(96.dp))
            content.first.isEmpty() -> Text(tr("空文件"), color = g.fgMuted)
            else -> CodeView(content.second, true, Modifier.fillMaxWidth().heightIn(max = 380.dp), showLineNumbers = false)
        }
    }
}

private fun fmtArchiveSize(bytes: Long): String = when {
    bytes < 0 -> "—"
    bytes < 1024 -> "$bytes B"
    bytes < 1024 * 1024 -> "%.1f KiB".format(bytes / 1024.0)
    bytes < 1024L * 1024 * 1024 -> "%.1f MiB".format(bytes / (1024.0 * 1024.0))
    else -> "%.1f GiB".format(bytes / (1024.0 * 1024.0 * 1024.0))
}

private class ArchiveDocument(val file: File?, val tree: ArchiveTree, val text: DocumentText? = null)

@Composable
private fun ArchiveFilePreview(
    modifier: Modifier,
    onDownload: (() -> Unit)?,
    loadBytes: (suspend (Int) -> ByteArray)?,
    office: Boolean,
) {
    val cacheDir = LocalContext.current.cacheDir
    var document by remember(loadBytes, office) { mutableStateOf<ArchiveDocument?>(null) }
    var showText by remember(loadBytes, office) { mutableStateOf(true) }
    var failed by remember(loadBytes) { mutableStateOf(false) }
    LaunchedEffect(loadBytes, office) {
        if (loadBytes == null) {
            failed = true
            return@LaunchedEffect
        }
        var temp: File? = null
        try {
            val bytes = loadBytes(ARCHIVE_SIZE_LIMIT)
            document = withContext(Dispatchers.IO) {
                require(bytes.size <= ARCHIVE_SIZE_LIMIT)
                if (bytes.size >= 2 && (bytes[0] != 80.toByte() || bytes[1] != 75.toByte())) {
                    return@withContext ArchiveDocument(null, buildArchiveTree(readTarDirectory(bytes)))
                }
                val file = File.createTempFile("mgh_archive_", ".zip", cacheDir)
                temp = file
                file.writeBytes(bytes)
                val tree = buildArchiveTree(readZipDirectory(file))
                val text = if (office) try { readOfficeText(file) } catch (_: Exception) { null } else null
                ArchiveDocument(file, tree, text)
            }
            kotlinx.coroutines.awaitCancellation()
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            failed = true
        } finally {
            withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) { temp?.delete() }
        }
    }
    val current = document
    when {
        current?.text != null && showText -> DocumentBody(current.text, modifier, onDownload) { showText = false }
        current != null -> ArchiveBrowser(current.tree, modifier, onDownload, current.file,
            if (current.text == null) null else ({ showText = true }))
        failed -> ErrorFallback(tr("压缩包无法预览"), modifier, onDownload)
        else -> LoadingFallback(modifier)
    }
}

@Composable
internal fun LoadingFallback(modifier: Modifier) {
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text(tr("正在加载预览…"), color = Gh.c.fgMuted)
    }
}

@Composable
internal fun ErrorFallback(message: String, modifier: Modifier, onDownload: (() -> Unit)?) {
    Column(modifier.fillMaxSize().padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(message, color = Gh.c.fgMuted)
        onDownload?.let { PreviewAction(R.drawable.oc_download, tr("下载"), onClick = it) }
    }
}

@Composable
private fun FallbackPreview(format: RichFileFormat, modifier: Modifier, onDownload: (() -> Unit)?) {
    ErrorFallback(
        when (format) {
            RichFileFormat.Pdf -> tr("PDF 文件无法预览")
            RichFileFormat.Video -> tr("视频文件无法播放")
            RichFileFormat.Audio -> tr("音频文件无法播放")
            RichFileFormat.GeoJson -> tr("GeoJSON 无法渲染")
            RichFileFormat.TopoJson -> tr("TopoJSON 无法渲染")
            RichFileFormat.Stl -> tr("STL 模型无法渲染")
            RichFileFormat.Mermaid -> tr("Mermaid 图表无法渲染")
            else -> tr("暂无预览")
        }, modifier, onDownload,
    )
}

/** Builds the same local-asset-backed document used by README diagrams. */
private fun diagramSection(kind: String, source: String): String =
    "<section data-type=\"${escapeHtml(kind.lowercase())}\" data-source-file><pre>${escapeHtml(source)}</pre></section>"

fun diagramHtmlWrapper(kind: String, source: String, dark: Boolean = false): String =
    wrapHtml(diagramSection(kind, source), dark)

fun buildDiagramHtmlPreview(kind: String, source: String, dark: Boolean = false): String =
    diagramHtmlWrapper(kind, source, dark)

@Composable
private fun DiagramFilePreview(
    format: RichFileFormat,
    source: String,
    modifier: Modifier,
    loadBytes: (suspend (Int) -> ByteArray)?,
) {
    val kind = when (format) {
        RichFileFormat.TopoJson -> "topojson"
        RichFileFormat.GeoJson -> "geojson"
        RichFileFormat.Stl -> "stl"
        RichFileFormat.Mermaid -> "mermaid"
        else -> "mermaid"
    }
    var binarySource by remember(kind, source) { mutableStateOf(source) }
    LaunchedEffect(kind, source, loadBytes) {
        if (format == RichFileFormat.Stl && source.isBlank() && loadBytes != null) {
            runCatching { loadBytes(32 * 1024 * 1024).toString(Charsets.ISO_8859_1) }
                .onSuccess { binarySource = it }
        }
    }
    val section = remember(kind, binarySource) { diagramSection(kind, binarySource) }
    WebHtmlView(section, modifier.fillMaxSize(), baseUrl = "https://$WEB_ASSET_HOST/", standalone = true)
}

@Composable
private fun MediaFilePreview(
    format: RichFileFormat,
    source: String,
    rawUrl: String?,
    modifier: Modifier,
    onDownload: (() -> Unit)?,
    loadBytes: (suspend (Int) -> ByteArray)?,
    isPrivate: Boolean,
) {
    val context = LocalContext.current
    var localFile by remember(rawUrl, isPrivate, loadBytes) { mutableStateOf<File?>(null) }
    var loadError by remember(rawUrl, isPrivate, loadBytes) { mutableStateOf<String?>(null) }
    LaunchedEffect(rawUrl, isPrivate, loadBytes) {
        if (!isPrivate || loadBytes == null) return@LaunchedEffect
        var temp: File? = null
        try {
            val bytes = loadBytes(64 * 1024 * 1024)
            localFile = withContext(Dispatchers.IO) {
                File.createTempFile("mgh_media_", ".bin", context.cacheDir).also {
                    temp = it
                    it.writeBytes(bytes)
                }
            }
            kotlinx.coroutines.awaitCancellation()
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            loadError = tr("媒体文件无法加载")
        } finally {
            withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) { temp?.delete() }
        }
    }
    val uri = if (isPrivate) localFile?.let { "file://${it.absolutePath}" } else rawUrl
        ?.takeIf { it.isNotBlank() }
    if (loadError != null && localFile == null) {
        ErrorFallback(loadError!!, modifier, onDownload)
        return
    }
    if (isPrivate && loadBytes != null && localFile == null) {
        LoadingFallback(modifier)
    } else if (format == RichFileFormat.Video && uri != null) {
        Column(modifier) {
            PreviewToolbar(R.drawable.oc_file_media, tr("视频预览"), onDownload = onDownload)
            InlineVideo(uri, Modifier.fillMaxWidth().height(260.dp)) {
                Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
                    Text(tr("点击播放"), color = Color.White)
                }
            }
        }
    } else if (format == RichFileFormat.Audio && uri != null) {
        InlineAudioPlayer(uri, modifier, onDownload)
    } else {
        ErrorFallback(if (isPrivate) tr("请先下载私有媒体文件，再播放") else tr("媒体地址不可用"), modifier, onDownload)
    }
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
private fun InlineAudioPlayer(src: String, modifier: Modifier, onDownload: (() -> Unit)?) {
    val context = LocalContext.current
    val player = remember(src, context) {
        ExoPlayer.Builder(context).setAudioAttributes(AudioAttributes.DEFAULT, true).build()
    }
    DisposableEffect(player) { onDispose { player.release() } }
    LaunchedEffect(player, src) {
        runCatching {
            val playable = withContext(Dispatchers.IO) { VideoRoute.pick(src) }
            player.setMediaItem(MediaItem.fromUri(playable))
            player.prepare()
        }
    }
    Column(modifier.fillMaxWidth()) {
        PreviewToolbar(R.drawable.oc_file_media, tr("音频预览"),
            src.takeIf { it.startsWith("https://") }?.substringBefore('?')?.substringAfterLast('/'), onDownload)
        AndroidView(
            modifier = Modifier.fillMaxWidth(),
            factory = { PlayerControlView(it).apply { this.player = player; showTimeoutMs = 0 } },
            update = { it.player = player },
            onRelease = { it.player = null },
        )
    }
}

// Only the app-owned outer document can read the selection. srcdoc inherits the parent's
// origin, but the sandbox never permits scripts, forms, popups or top navigation in the file.
internal fun sandboxedHtmlFile(source: String): String = """
    <!doctype html><meta name="viewport" content="width=device-width,initial-scale=1">
    <meta http-equiv="Content-Security-Policy" content="script-src 'none'; object-src 'none'; base-uri 'none'; form-action 'none'">
    <style>body{margin:0}iframe{position:fixed;inset:0;width:100%;height:100%;border:0}</style>
    <iframe sandbox="allow-same-origin" srcdoc="${escapeHtml(source)}"></iframe>
""".trimIndent()

@android.annotation.SuppressLint("SetJavaScriptEnabled")
@Composable
private fun SafeHtmlPreview(source: String, modifier: Modifier = Modifier) {
    val nav = LocalNav.current
    val createWebView = rememberDocumentWebViewFactory(sandboxedFile = true)
    val document = remember(source) { sandboxedHtmlFile(source) }
    AndroidView(
        modifier = modifier.fillMaxSize(),
        factory = { context ->
            createWebView(context).apply {
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                settings.javaScriptEnabled = true
                webViewClient = object : android.webkit.WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: android.webkit.WebView, request: android.webkit.WebResourceRequest): Boolean {
                        val url = request.url
                        if (!request.isForMainFrame && url.toString() == "about:srcdoc") return false
                        if (request.hasGesture() && url.scheme in listOf("https", "http")) {
                            openHtmlLink(context, nav, url.toString())
                        }
                        return true
                    }
                }
            }
        },
        update = { view ->
            if (view.tag != document) {
                view.tag = document
                view.loadDataWithBaseURL(null, document, "text/html", "utf-8", null)
            }
        },
        onRelease = { it.destroy() },
    )
}
