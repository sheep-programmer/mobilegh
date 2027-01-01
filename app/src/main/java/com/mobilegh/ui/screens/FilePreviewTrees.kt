package com.mobilegh.ui.screens

import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.util.zip.ZipFile
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

enum class JsonNodeKind { Object, Array, String, Number, Boolean, Null }

data class JsonTreeNode(
    val path: String,
    val depth: Int,
    val key: String,
    val valueSummary: String,
    val kind: JsonNodeKind,
    val expandable: Boolean,
    val childCount: Int,
    val expanded: Boolean = false,
    val value: JsonElement? = null,
) {
    val jsonPath: String get() = "$" + path.removePrefix("root")
    fun copyValue(): String = (value as? JsonPrimitive)?.content ?: value?.toString() ?: valueSummary
}

private fun jsonNodeKind(value: JsonElement): JsonNodeKind = when (value) {
    is JsonObject -> JsonNodeKind.Object
    is JsonArray -> JsonNodeKind.Array
    JsonNull -> JsonNodeKind.Null
    is JsonPrimitive -> when {
        value.isString -> JsonNodeKind.String
        value.booleanOrNull != null -> JsonNodeKind.Boolean
        else -> JsonNodeKind.Number
    }
}

private val simpleJsonKey = Regex("[A-Za-z_][A-Za-z0-9_]*")
private fun memberPath(path: String, key: String) =
    if (simpleJsonKey.matches(key)) "$path.$key" else "$path[${JsonPrimitive(key)}]"

/** Parse once per document. A search walks even collapsed branches and keeps the matching
 * ancestors in preorder. Browsing without a query never walks a collapsed subtree. */
internal fun jsonRows(root: JsonElement, query: String = "", isOpen: (String) -> Boolean): List<JsonTreeNode> {
    val term = query.trim()
    val rows = ArrayList<JsonTreeNode>()
    var pathChars = 0L
    fun visit(value: JsonElement, path: String, depth: Int, key: String, include: Boolean = false) {
        pathChars += path.length
        require(depth <= 256 && pathChars <= 16L * 1024 * 1024 && rows.size < 100_000)
        val count = when (value) {
            is JsonObject -> value.size
            is JsonArray -> value.size
            else -> 0
        }
        val summary = when (value) {
            is JsonObject -> "{$count}"
            is JsonArray -> "[$count]"
            is JsonPrimitive -> if (value.isString) "\"${value.content}\"" else value.content
        }
        val searching = term.isNotEmpty()
        val matched = searching && ((depth > 0 && key.contains(term, true)) ||
            (value is JsonPrimitive && value.content.contains(term, true)))
        val open = count > 0 && (searching || isOpen(path))
        val position = rows.size
        val row = JsonTreeNode(path, depth, key, summary, jsonNodeKind(value), count > 0, count, open, value)
        rows += row
        if (open) when (value) {
            is JsonObject -> value.forEach { (k, v) -> visit(v, memberPath(path, k), depth + 1, k, matched) }
            is JsonArray -> value.forEachIndexed { i, v -> visit(v, "$path[$i]", depth + 1, "[$i]", matched) }
            else -> Unit
        }
        if (searching && rows.size == position + 1) {
            if (!matched && !include) rows.removeAt(position)
            else if (open) rows[position] = row.copy(expanded = false)
        }
    }
    visit(root, "root", 0, "root")
    return rows
}

fun flattenJsonTree(source: String, expandedPaths: Set<String> = setOf("root")): List<JsonTreeNode> =
    runCatching { jsonRows(Json.parseToJsonElement(source)) { it in expandedPaths } }.getOrDefault(emptyList())

fun jsonTreeNodes(source: String, expandedPaths: Set<String> = setOf("root")): List<JsonTreeNode> =
    flattenJsonTree(source, expandedPaths)

fun jsonTreeLines(source: String): List<String> = runCatching {
    jsonRows(Json.parseToJsonElement(source)) { true }.map { "  ".repeat(it.depth) + it.key + ": " + it.valueSummary }
}.getOrElse { source.lineSequence().toList() }

data class ArchiveEntryInfo(val path: String, val uncompressedSize: Long, val compressedSize: Long, val directory: Boolean)

internal const val ARCHIVE_TEXT_LIMIT = 128 * 1024
internal const val ARCHIVE_SIZE_LIMIT = 25 * 1024 * 1024
private const val ARCHIVE_NODE_LIMIT = 100_000

/** Read the central directory only. Never inflate every entry to find its size. */
internal fun readZipDirectory(file: File): List<ArchiveEntryInfo> = ZipFile(file).use { zip ->
    require(zip.size() <= ARCHIVE_NODE_LIMIT)
    zip.entries().asSequence().map {
        ArchiveEntryInfo(it.name, it.size, it.compressedSize, it.isDirectory)
    }.toList()
}

fun readZipEntries(bytes: ByteArray, maxBytes: Int = ARCHIVE_SIZE_LIMIT): List<ArchiveEntryInfo> {
    require(bytes.size <= maxBytes) { "archive exceeds limit" }
    val file = File.createTempFile("mgh_directory_", ".zip")
    return try {
        file.writeBytes(bytes)
        readZipDirectory(file)
    } finally {
        file.delete()
    }
}

/** Never extract a member to disk. Bound the stream independently of the declared size. */
internal fun readArchiveText(file: File, path: String): String? = ZipFile(file).use { zip ->
    val entry = zip.getEntry(path) ?: return null
    if (entry.isDirectory || entry.size !in 0L..ARCHIVE_TEXT_LIMIT.toLong()) return null
    val output = ByteArrayOutputStream()
    zip.getInputStream(entry).use { stream ->
        val buffer = ByteArray(8192)
        while (true) {
            val n = stream.read(buffer, 0, minOf(buffer.size, ARCHIVE_TEXT_LIMIT + 1 - output.size()))
            if (n < 0) break
            if (output.size() + n > ARCHIVE_TEXT_LIMIT) return null
            output.write(buffer, 0, n)
        }
    }
    if (output.size().toLong() != entry.size) return null
    val text = try {
        Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(output.toByteArray())).toString()
    } catch (_: java.nio.charset.CharacterCodingException) {
        return null
    }
    text.removePrefix("\uFEFF").takeUnless { s -> s.any { it.isISOControl() && it != '\n' && it != '\r' && it != '\t' } }
}

internal class ArchiveNode(val name: String, val path: String, val entry: ArchiveEntryInfo?, val depth: Int) {
    val directory get() = entry == null
    val children = mutableListOf<ArchiveNode>()
}

internal class ArchiveTree(
    val roots: List<ArchiveNode>, val fileCount: Int, val folderCount: Int, val bytes: Long,
) {
    fun rows(query: String, expanded: Set<String>): List<ArchiveNode> {
        val term = query.trim()
        val result = ArrayList<ArchiveNode>()
        fun visit(node: ArchiveNode) {
            val index = result.size
            result += node
            if (term.isNotEmpty() || node.path in expanded) node.children.forEach(::visit)
            if (term.isNotEmpty() && result.size == index + 1 && !node.path.contains(term, true)) {
                result.removeAt(index)
            }
        }
        roots.forEach(::visit)
        return result
    }
}

/** Explicit directory records and synthesized ancestors share one node. A trailing slash
 * keeps a folder distinct from a file with the same name. No archive path is a local path. */
internal fun buildArchiveTree(entries: List<ArchiveEntryInfo>): ArchiveTree {
    val nodes = HashMap<String, ArchiveNode>()
    val roots = mutableListOf<ArchiveNode>()
    var files = 0
    var bytes = 0L
    var pathChars = 0L
    for (entry in entries) {
        val parts = entry.path.split('/').filter { it.isNotEmpty() && it != "." }
        require(parts.size <= 128 && entry.path.length <= 4096)
        var prefix = ""
        var siblings = roots
        for ((depth, name) in parts.withIndex()) {
            val directory = depth != parts.lastIndex || entry.directory
            val path = prefix + name + if (directory) "/" else ""
            val node = nodes.getOrPut(path) {
                pathChars += path.length
                require(nodes.size < ARCHIVE_NODE_LIMIT && pathChars <= 16L * 1024 * 1024)
                if (!directory) {
                    files++
                    bytes = Math.addExact(bytes, entry.uncompressedSize.coerceAtLeast(0))
                }
                ArchiveNode(name, path, entry.takeUnless { directory }, depth).also(siblings::add)
            }
            siblings = node.children
            prefix = path
        }
    }
    val order = compareByDescending<ArchiveNode> { it.directory }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.name }
    roots.sortWith(order)
    nodes.values.forEach { if (it.children.size > 1) it.children.sortWith(order) }
    return ArchiveTree(roots, files, nodes.size - files, bytes)
}

/** TAR has no central directory. Scan headers with a hard limit on inflated bytes, without extracting files. */
internal fun readTarDirectory(bytes: ByteArray): List<ArchiveEntryInfo> {
    require(bytes.size <= ARCHIVE_SIZE_LIMIT)
    val raw = bytes.inputStream()
    val stream = if (bytes.size >= 2 && bytes[0] == 31.toByte() && bytes[1] == (-117).toByte())
        java.util.zip.GZIPInputStream(raw) else raw
    val entries = mutableListOf<ArchiveEntryInfo>()
    java.io.DataInputStream(stream.buffered()).use { input ->
        var remaining = 64L * 1024 * 1024
        val header = ByteArray(512)
        fun field(start: Int, length: Int) = String(header, start, length, Charsets.UTF_8).substringBefore('\u0000')
        while (true) {
            require(remaining >= 512)
            input.readFully(header)
            remaining -= 512
            if (header.all { it == 0.toByte() }) break
            val sum = header.indices.sumOf { if (it in 148..155) 32 else header[it].toInt() and 255 }
            require(field(148, 8).trim().toIntOrNull(8) == sum)
            val size = field(124, 12).trim().toLong(8)
            require(size in 0..remaining)
            val type = header[156].toInt().toChar()
            if (type in listOf('\u0000', '0', '5')) {
                val prefix = if (field(257, 6) == "ustar") field(345, 155) else ""
                val path = (if (prefix.isBlank()) "" else "$prefix/") + field(0, 100)
                require(entries.size < ARCHIVE_NODE_LIMIT)
                entries += ArchiveEntryInfo(path, size, -1, type == '5')
            }
            var skip = ((size + 511) / 512) * 512
            remaining -= skip
            while (skip > 0) {
                val skipped = input.skip(skip)
                require(skipped > 0)
                skip -= skipped
            }
        }
    }
    return entries
}
