package com.mobilegh.ui.screens

import android.graphics.Typeface
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mobilegh.R
import com.mobilegh.data.BINARY_PREVIEW_LIMIT
import com.mobilegh.data.BinaryPreview
import com.mobilegh.data.GitLfs
import com.mobilegh.data.LfsPointer
import com.mobilegh.data.hexRow
import com.mobilegh.data.inspectBinary
import com.mobilegh.i18n.tr
import com.mobilegh.i18n.trf
import com.mobilegh.ui.components.HDivider
import com.mobilegh.ui.components.fmtSize
import com.mobilegh.ui.theme.Gh
import com.mobilegh.ui.theme.Mono
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private fun sampleFont(bytes: ByteArray, cache: File): FontFamily? = runCatching {
    val file = File.createTempFile("font_", ".font", cache)
    try {
        file.writeBytes(bytes)
        Typeface.Builder(file).build()?.let { FontFamily(it) }
    } finally {
        file.delete()
    }
}.getOrNull()

@Composable
internal fun BinaryFilePreview(
    modifier: Modifier,
    onDownload: (() -> Unit)?,
    loadBytes: (suspend (Int) -> ByteArray)?,
    lfs: (@Composable (LfsPointer, String) -> Unit)?,
) {
    val cache = LocalContext.current.cacheDir
    var report by remember(loadBytes) { mutableStateOf<BinaryPreview?>(null) }
    var pointer by remember(loadBytes) { mutableStateOf<Pair<LfsPointer, String>?>(null) }
    var font by remember(loadBytes) { mutableStateOf<FontFamily?>(null) }
    var failed by remember(loadBytes) { mutableStateOf(false) }
    LaunchedEffect(loadBytes) {
        try {
            val bytes = requireNotNull(loadBytes)(BINARY_PREVIEW_LIMIT + 1)
            if (lfs != null && bytes.size <= 4096) {
                val text = bytes.decodeToString()
                GitLfs.parsePointer(text)?.let {
                    pointer = it to text
                    return@LaunchedEffect
                }
            }
            val parsed = withContext(Dispatchers.Default) { inspectBinary(bytes) }
            if (!parsed.partial && parsed.title in setOf("TrueType", "TrueType Collection", "OpenType")) {
                font = withContext(Dispatchers.IO) { sampleFont(bytes, cache) }
            }
            report = parsed
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            failed = true
        }
    }
    val shown = report
    val large = pointer
    when {
        large != null && lfs != null -> lfs(large.first, large.second)
        failed -> ErrorFallback(tr("文件读取失败"), modifier, onDownload)
        shown == null -> LoadingFallback(modifier)
        else -> BinaryDetails(shown, font, modifier, onDownload)
    }
}

@Composable
private fun BinaryDetails(doc: BinaryPreview, font: FontFamily?, modifier: Modifier, onDownload: (() -> Unit)?) {
    val g = Gh.c
    var query by remember(doc) { mutableStateOf("") }
    val sections = remember(doc, query) { doc.sections.filter { it.name.contains(query.trim(), true) } }
    val segments = remember(doc, query) { doc.segments.filter { it.name.contains(query.trim(), true) } }
    val libraries = remember(doc, query) { doc.libraries.filter { it.contains(query.trim(), true) } }
    val scroll = androidx.compose.foundation.lazy.rememberLazyListState()
    LaunchedEffect(query) { scroll.requestScrollToItem(0) }
    Column(modifier.fillMaxSize().background(g.canvas)) {
        val size = fmtSize(doc.size.toLong())
        PreviewToolbar(R.drawable.oc_file_code, doc.title, if (doc.partial) trf("仅分析前 {0}", size) else size, onDownload)
        if (doc.sections.size + doc.libraries.size + doc.segments.size > 8) {
            PreviewSearch(query, tr("搜索依赖库、节区或程序段")) { query = it }
        }
        LazyColumn(Modifier.fillMaxWidth().weight(1f), state = scroll,
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp)) {
            if (query.isBlank()) {
                items(doc.details) { (name, value) ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                        Text(name, Modifier.weight(1f), color = g.fgMuted, fontSize = 14.sp)
                        Text(value, color = g.fg, fontFamily = Mono, fontSize = 14.sp)
                    }
                }
                if (font != null) item {
                    StructureTitle(tr("字体样张"))
                    Text(tr("Aa Bb Cc   0123\nQuick brown fox\n中文字体预览"), fontFamily = font,
                        fontSize = 28.sp, lineHeight = 40.sp, color = g.fg)
                }
            }
            if (libraries.isNotEmpty()) {
                item { StructureTitle(trf("依赖库 · {0}", libraries.size)) }
                items(libraries) { name ->
                    SelectionContainer { Text(name, Modifier.padding(vertical = 5.dp), color = g.fg, fontFamily = Mono, fontSize = 14.sp) }
                }
            }
            for ((title, group) in listOf(trf("节区 · {0}", sections.size) to sections, trf("程序段 · {0}", segments.size) to segments)) {
                if (group.isEmpty()) continue
                item { StructureTitle(title) }
                items(group) { section ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                        Column(Modifier.weight(1f)) {
                            Text(section.name, color = g.fg, fontFamily = Mono, fontSize = 14.sp)
                            Text("0x" + section.offset.toString(16), color = g.fgMuted, fontSize = 12.sp, fontFamily = Mono)
                        }
                        Text(fmtSize(section.size), color = g.fgMuted, fontSize = 13.sp)
                    }
                    HDivider()
                }
            }
            if (query.isNotBlank() && libraries.isEmpty() && sections.isEmpty() && segments.isEmpty()) item {
                Text(tr("无匹配结果"), color = g.fgMuted)
            }
            if (query.isBlank()) {
                item {
                    StructureTitle(tr("十六进制与 ASCII"))
                    if (doc.size > doc.prefix.size) Text(trf("显示前 {0}", fmtSize(doc.prefix.size.toLong())), color = g.fgMuted, fontSize = 12.sp)
                }
                items((doc.prefix.size + 7) / 8, contentType = { "hex" }) { index ->
                    Text(remember(doc, index) { hexRow(doc.prefix, index * 8) },
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 2.dp),
                        fontSize = 11.sp, fontFamily = Mono, softWrap = false, color = g.fg)
                }
            }
        }
    }
}

@Composable
private fun StructureTitle(title: String) {
    Text(title, Modifier.padding(top = 16.dp, bottom = 8.dp), fontSize = 15.sp,
        fontWeight = FontWeight.SemiBold, color = Gh.c.fg)
}
