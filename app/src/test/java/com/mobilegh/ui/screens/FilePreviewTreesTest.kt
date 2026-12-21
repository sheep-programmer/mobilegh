package com.mobilegh.ui.screens

import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class FilePreviewTreesTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun searchRevealsOnlyTheMatchingPathAndPreservesManualExpansion() {
        val root = Json.parseToJsonElement("""{"name":"home","list":[{"login":"Sheep","id":12},{"login":"else"}]}""")
        val before = jsonRows(root) { it == "root" }
        val hits = jsonRows(root, "sheeP") { false }
        assertEquals(listOf("root", "root.list", "root.list[0]", "root.list[0].login"), hits.map { it.path })
        assertTrue(hits.dropLast(1).all { it.expanded })
        assertEquals("Sheep", hits.last().copyValue())
        assertEquals("$.list[0].login", hits.last().jsonPath)
        assertEquals(2, jsonRows(root, "LOGIN") { false }.count { it.key == "login" })
        assertTrue(jsonRows(root, "missing") { true }.isEmpty())
        assertEquals(before, jsonRows(root) { it == "root" })
    }

    @Test fun specialObjectKeysNeverCollideWithPathsOrArrayIndices() {
        val root = Json.parseToJsonElement("""{"a.b":1,"a":{"b":2},"[0]":false,"a\"b":null,"":[]}""")
        val rows = jsonRows(root) { true }
        assertEquals(rows.size, rows.distinctBy { it.path }.size)
        assertEquals(listOf("$", """$["a.b"]""", "$.a", "$.a.b", """$["[0]"]""", """$["a\"b"]""", """$[""]"""),
            rows.map { it.jsonPath })
        assertEquals("""{"b":2}""", rows[2].copyValue())
        assertEquals("false", rows[4].copyValue())
        assertEquals("null", rows[5].copyValue())
        assertEquals("[]", rows.last().copyValue())
        assertFalse(rows.last().expandable)
    }

    @Test fun archiveBuildsMissingFoldersAndCountsExplicitFoldersOnlyOnce() {
        fun entry(name: String, size: Long = 0) = ArchiveEntryInfo(name, size, 0, name.endsWith('/'))
        val tree = buildArchiveTree(listOf(entry("hello.txt", 5), entry("nested/data/info.json", 22),
            entry("nested/"), entry("empty/"), entry("nested/second.kt", 30)))
        assertEquals(3, tree.fileCount)
        assertEquals(3, tree.folderCount)
        assertEquals(57L, tree.bytes)
        assertEquals(listOf("empty/", "nested/", "hello.txt"), tree.rows("", emptySet()).map { it.path })
        val opened = tree.rows("", setOf("nested/"))
        assertEquals(listOf("empty", "nested", "data", "second.kt", "hello.txt"), opened.map { it.name })
        assertEquals(2, opened[1].children.size)
        val hits = tree.rows("INFO", emptySet())
        assertEquals(listOf("nested", "data", "info.json"), hits.map { it.name })
        assertEquals(listOf(0, 1, 2), hits.map { it.depth })
        assertTrue(tree.rows("unknown", emptySet()).isEmpty())
    }

    @Test fun archiveTextPreviewIsStrictAndLimitsUncompressedSize() {
        val archive = temp.newFile("demo.jar")
        ZipOutputStream(archive.outputStream()).use { zip ->
            fun add(name: String, bytes: ByteArray) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(bytes)
                zip.closeEntry()
            }
            add("hello.txt", "你好\nworld".toByteArray())
            add("nested/info.json", """{"name":"test"}""".toByteArray())
            add("empty/", byteArrayOf())
            add("invalid.txt", byteArrayOf(0xc3.toByte(), 0x28))
            add("binary.dat", byteArrayOf(65, 0, 66))
            add("exact", ByteArray(128 * 1024) { 65 })
            add("large", ByteArray(128 * 1024 + 1) { 65 })
        }
        assertEquals(7, readZipDirectory(archive).size)
        assertEquals("你好\nworld", readArchiveText(archive, "hello.txt"))
        assertEquals("""{"name":"test"}""", readArchiveText(archive, "nested/info.json"))
        assertEquals(128 * 1024, readArchiveText(archive, "exact")?.length)
        for (path in listOf("empty/", "absent", "invalid.txt", "binary.dat", "large")) {
            assertNull(path, readArchiveText(archive, path))
        }
        assertEquals(listOf("demo.jar"), temp.root.list()?.toList())
    }
}
