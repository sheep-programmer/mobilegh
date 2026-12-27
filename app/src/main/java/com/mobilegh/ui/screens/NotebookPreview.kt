package com.mobilegh.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mobilegh.ui.components.Card
import com.mobilegh.ui.components.MdText
import com.mobilegh.ui.theme.CodeStyle
import com.mobilegh.ui.theme.Gh
import com.mobilegh.i18n.tr
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.intOrNull

data class NotebookCell(val type: String, val source: String, val executionCount: Int? = null, val outputs: List<String> = emptyList())

/** Block-level Markdown used by notebook markdown cells. Inline Markdown stays intact for [MdText]. */
sealed interface NotebookMarkdownBlock {
    data class Heading(val level: Int, val text: String) : NotebookMarkdownBlock
    data class Paragraph(val text: String) : NotebookMarkdownBlock
    data class ListBlock(val ordered: Boolean, val items: List<String>) : NotebookMarkdownBlock
    data class Blockquote(val text: String) : NotebookMarkdownBlock
    data class FencedCode(val language: String? = null, val text: String) : NotebookMarkdownBlock
}

private val notebookAtxHeading = Regex("^\\s{0,3}(#{1,6})\\s+(.+?)\\s*#*\\s*$")
private val notebookBullet = Regex("^\\s{0,3}([-*+])\\s+(.+)$")
private val notebookOrdered = Regex("^\\s{0,3}\\d+[.)]\\s+(.+)$")

/** Parses the block syntax commonly found in Jupyter Markdown cells without requiring a WebView. */
fun parseNotebookMarkdownBlocks(source: String): List<NotebookMarkdownBlock> {
    val lines = source.replace("\r\n", "\n").replace('\r', '\n').split('\n')
    val result = mutableListOf<NotebookMarkdownBlock>()
    val paragraph = mutableListOf<String>()
    var i = 0
    fun flushParagraph() {
        if (paragraph.isNotEmpty()) {
            result += NotebookMarkdownBlock.Paragraph(paragraph.joinToString("\n"))
            paragraph.clear()
        }
    }
    while (i < lines.size) {
        val line = lines[i]
        val trimmed = line.trimStart()
        val fence = Regex("^(`{3,}|~{3,})(.*)$").find(trimmed)
        if (fence != null) {
            flushParagraph()
            val marker = fence.groupValues[1][0]
            val language = fence.groupValues[2].trim().ifBlank { null }
            val code = mutableListOf<String>()
            i++
            while (i < lines.size && !lines[i].trimStart().startsWith(marker.toString().repeat(fence.groupValues[1].length))) {
                code += lines[i]
                i++
            }
            if (i < lines.size) i++
            result += NotebookMarkdownBlock.FencedCode(language, code.joinToString("\n"))
            continue
        }
        if (line.isBlank()) {
            flushParagraph(); i++; continue
        }
        notebookAtxHeading.matchEntire(line)?.let { match ->
            flushParagraph()
            result += NotebookMarkdownBlock.Heading(match.groupValues[1].length, match.groupValues[2].trim().trimEnd('#').trim())
            i++; continue
        }
        val bullet = notebookBullet.matchEntire(line)
        val ordered = notebookOrdered.matchEntire(line)
        if (bullet != null || ordered != null) {
            flushParagraph()
            val isOrdered = ordered != null
            val items = mutableListOf<String>()
            while (i < lines.size) {
                val next = if (isOrdered) notebookOrdered.matchEntire(lines[i]) else notebookBullet.matchEntire(lines[i])
                if (next == null) break
                items += next.groupValues.last().trim()
                i++
            }
            result += NotebookMarkdownBlock.ListBlock(isOrdered, items)
            continue
        }
        if (Regex("^\\s{0,3}>\\s?.*").matches(line)) {
            flushParagraph()
            val quotes = mutableListOf<String>()
            while (i < lines.size) {
                val match = Regex("^\\s{0,3}>\\s?(.*)$").matchEntire(lines[i]) ?: break
                quotes += match.groupValues[1]
                i++
            }
            result += NotebookMarkdownBlock.Blockquote(quotes.joinToString("\n"))
            continue
        }
        paragraph += line
        i++
    }
    flushParagraph()
    return result
}

fun parseNotebook(source: String): List<NotebookCell> {
    val root = runCatching { kotlinx.serialization.json.Json.parseToJsonElement(source).jsonObject }.getOrNull() ?: return emptyList()
    return root["cells"]?.jsonArray?.mapNotNull { el ->
        val cell = el.jsonObject
        val type = cell["cell_type"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
        val text = textArray(cell["source"])
        val count = cell["execution_count"]?.let { (it as? JsonPrimitive)?.intOrNull }
        val outputs = cell["outputs"]?.jsonArray.orEmpty().flatMap { output ->
            val obj = output.jsonObject
            listOfNotNull(textArray(obj["text"]), textArray(obj["data"]?.jsonObject?.get("text/plain")), textArray(obj["traceback"])).filter(String::isNotBlank)
        }
        NotebookCell(type, text, count, outputs)
    }.orEmpty()
}

private fun textArray(value: kotlinx.serialization.json.JsonElement?): String = when (value) {
    is JsonPrimitive -> value.contentOrNull.orEmpty()
    is JsonArray -> value.joinToString("") { (it as? JsonPrimitive)?.contentOrNull.orEmpty() }
    else -> ""
}

@Composable
fun TablePreview(rows: List<List<String>>) {
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).horizontalScroll(rememberScrollState()).padding(12.dp)) {
        rows.forEachIndexed { rowIndex, row ->
            Row(Modifier.fillMaxWidth().background(if (rowIndex == 0) Gh.c.canvasSubtle else Gh.c.canvas).padding(vertical = 8.dp)) {
                row.forEach { cell -> Text(cell, color = Gh.c.fg, fontSize = 13.sp, modifier = Modifier.width(160.dp).padding(horizontal = 8.dp)) }
            }
        }
    }
}

@Composable
fun NotebookPreview(cells: List<NotebookCell>) {
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(12.dp)) {
        cells.forEach { cell ->
            Card(Modifier.fillMaxWidth().padding(bottom = 10.dp)) {
                Column(Modifier.padding(12.dp)) {
                    val title = when (cell.type) {
                        "code" -> cell.executionCount?.let { "In [$it]" } ?: "In [ ]"
                        "markdown" -> tr("Markdown")
                        else -> tr("原始文本单元")
                    }
                    Text(title, color = Gh.c.accent, fontSize = 12.sp)
                    if (cell.type == "markdown") {
                        NotebookMarkdownPreview(cell.source)
                    } else {
                        NotebookCodeBlock(cell.source)
                    }
                    cell.outputs.forEach { output ->
                        Text(output, color = Gh.c.fgMuted, fontSize = 12.sp, style = CodeStyle, modifier = Modifier.fillMaxWidth().background(Gh.c.canvasSubtle).padding(8.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun NotebookMarkdownPreview(source: String) {
    Column(Modifier.fillMaxWidth().padding(top = 6.dp)) {
        parseNotebookMarkdownBlocks(source).forEach { block ->
            when (block) {
                is NotebookMarkdownBlock.Heading -> MdText(
                    block.text,
                    Modifier.padding(top = if (block.level == 1) 2.dp else 6.dp),
                    fontSize = when (block.level) { 1 -> 20.sp; 2 -> 18.sp; 3 -> 16.sp; else -> 15.sp },
                )
                is NotebookMarkdownBlock.Paragraph -> MdText(block.text, fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp))
                is NotebookMarkdownBlock.ListBlock -> Column(Modifier.padding(top = 4.dp)) {
                    block.items.forEachIndexed { index, item ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                            Text(if (block.ordered) "${index + 1}." else "•", color = Gh.c.fgMuted, modifier = Modifier.width(22.dp))
                            MdText(item, fontSize = 13.sp)
                        }
                    }
                }
                is NotebookMarkdownBlock.Blockquote -> Text(
                    block.text,
                    color = Gh.c.fgMuted,
                    fontSize = 13.sp,
                    modifier = Modifier.fillMaxWidth().background(Gh.c.canvasSubtle).padding(8.dp),
                )
                is NotebookMarkdownBlock.FencedCode -> NotebookCodeBlock(block.text, block.language)
            }
        }
    }
}

@Composable
private fun NotebookCodeBlock(source: String, language: String? = null) {
    Column(Modifier.fillMaxWidth().padding(top = 6.dp)) {
        language?.takeIf { it.isNotBlank() }?.let { Text(it, color = Gh.c.fgMuted, fontSize = 11.sp) }
        Text(source, color = Gh.c.fg, style = CodeStyle, modifier = Modifier.fillMaxWidth().background(Gh.c.canvasSubtle).padding(8.dp))
    }
}
