package com.mobilegh.ui.screens

import android.util.Xml
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mobilegh.R
import com.mobilegh.data.ImageContent
import com.mobilegh.i18n.tr
import com.mobilegh.i18n.trf
import com.mobilegh.ui.theme.Gh
import java.io.File
import java.util.zip.ZipFile
import org.xmlpull.v1.XmlPullParser

internal class DocumentText(val lines: List<String>, val partial: Boolean)

private val part = Regex("""(?:ppt/slides/slide|xl/worksheets/sheet)([0-9]{1,6})[.]xml""")

/** Read text and cached cell values only. Never evaluate formulas, follow relationships or run macros. */
internal fun readOfficeText(file: File): DocumentText? = ZipFile(file).use { zip ->
    val lines = ArrayList<String>()
    val strings = ArrayList<String>()
    var remaining = 4 * 1024 * 1024
    var characters = 0
    var partial = false
    fun read(name: String) {
        val entry = zip.getEntry(name) ?: return
        if (entry.size !in 1L..remaining.toLong()) {
            partial = true
            return
        }
        val bytes = zip.getInputStream(entry).use { ImageContent.readLimited(it, entry.size.toInt()) } ?: error("XML size")
        remaining -= bytes.size
        val xml = Xml.newPullParser()
        xml.setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL, false)
        xml.setInput(bytes.inputStream(), null)
        val shared = name == "xl/sharedStrings.xml"
        val sheet = name.startsWith("xl/worksheets/")
        val openDocument = name == "content.xml"
        val rowTag = when {
            shared -> "si"
            sheet -> "row"
            else -> "p"
        }
        val row = StringBuilder()
        val cell = StringBuilder()
        var inside = false
        var text = false
        var sharedValue = false
        var address = ""
        while (true) {
            when (xml.nextToken()) {
                XmlPullParser.END_DOCUMENT -> break
                XmlPullParser.DOCDECL -> error("DOCTYPE")
                XmlPullParser.START_TAG -> {
                    require(xml.depth <= 96)
                    when (xml.name) {
                        rowTag -> { inside = true; row.clear() }
                        "c" -> if (sheet) {
                            cell.clear()
                            sharedValue = xml.getAttributeValue(null, "t") == "s"
                            address = xml.getAttributeValue(null, "r").orEmpty().take(16)
                        }
                        "t", "v" -> text = true
                        "br", "tab", "s", "line-break" -> if (inside) row.append(' ')
                    }
                }
                XmlPullParser.TEXT, XmlPullParser.CDSECT, XmlPullParser.ENTITY_REF -> {
                    if (inside && (text || openDocument)) {
                        val value = xml.text.orEmpty()
                        if (sheet) cell.append(value) else row.append(value)
                    }
                }
                XmlPullParser.END_TAG -> when (xml.name) {
                    "t", "v" -> text = false
                    "c" -> if (sheet) {
                        val value = if (sharedValue) strings.getOrNull(cell.toString().toIntOrNull() ?: -1)
                            else cell.toString()
                        if (value == null) partial = true
                        if (!value.isNullOrBlank()) {
                            if (row.isNotEmpty()) row.append("     ")
                            if (address.isNotEmpty()) row.append(address).append("  ")
                            row.append(value.take(4096))
                            if (value.length > 4096) partial = true
                        }
                    }
                    rowTag -> {
                        inside = false
                        val value = row.take(8192).toString()
                        if (row.length > 8192) partial = true
                        if (shared) strings.add(value)
                        else if (value.isNotBlank()) {
                            lines += value.trim()
                            characters += value.length
                        }
                    }
                }
            }
            if (row.length > 16384 || cell.length > 16384 || characters >= 240_000 ||
                lines.size >= 5000 || strings.size >= 50000) {
                partial = true
                break
            }
        }
    }
    when {
        zip.getEntry("word/document.xml") != null -> read("word/document.xml")
        zip.getEntry("content.xml") != null -> read("content.xml")
        else -> {
            read("xl/sharedStrings.xml")
            val parts = zip.entries().asSequence().mapNotNull { e ->
                part.matchEntire(e.name)?.let { e.name to it.groupValues[1].toInt() }
            }.sortedBy { it.second }.toList()
            if (parts.size > 120) partial = true
            for ((name, number) in parts.take(120)) {
                if (characters >= 240_000 || lines.size >= 5000 || remaining == 0) { partial = true; break }
                val start = lines.size
                read(name)
                if (lines.size > start) lines.add(start, if (name.startsWith("ppt/")) trf("幻灯片 {0}", number) else trf("工作表 {0}", number))
            }
        }
    }
    if (lines.isEmpty()) null else DocumentText(lines, partial)
}

@Composable
internal fun DocumentBody(doc: DocumentText, modifier: Modifier, onDownload: (() -> Unit)?, directory: () -> Unit) {
    var query by remember(doc) { mutableStateOf("") }
    val lines = remember(doc, query) { if (query.isBlank()) doc.lines else doc.lines.filter { it.contains(query.trim(), true) } }
    Column(modifier.fillMaxSize()) {
        PreviewToolbar(R.drawable.oc_book, tr("正文预览"),
            if (doc.partial) tr("只显示部分内容") else tr("仅显示文字和表格值"), onDownload) {
            PreviewAction(R.drawable.oc_file_directory, tr("文件目录"), iconOnly = true, onClick = directory)
        }
        PreviewSearch(query, tr("搜索正文")) { query = it }
        if (lines.isEmpty()) Text(tr("无匹配结果"), Modifier.padding(16.dp), color = Gh.c.fgMuted)
        key(query) {
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                items(lines) { line ->
                    SelectionContainer {
                        Text(line, color = Gh.c.fg, fontSize = 15.sp, lineHeight = 23.sp,
                            fontWeight = FontWeight.Normal)
                    }
                }
            }
        }
    }
}
