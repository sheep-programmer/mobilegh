package com.mobilegh.ui.screens

import java.io.ByteArrayOutputStream
import java.util.zip.GZIPOutputStream
import org.junit.Assert.*
import org.junit.Test

class MoreFileFormatsTest {
    @Test fun bytePreviewsSkipTheTextRequest() {
        for (filename in listOf("lib/Example.SO.1.0", "libFoo.so", "test.dll", "test.elf", "data.wasm", "test.ttc", "classes.dex")) {
            assertEquals(RichFileFormat.Binary, filePreviewFormat(filename))
        }
        for (ext in listOf("docx", "xlsx", "pptx", "ods", "odt", "odp")) {
            assertEquals(RichFileFormat.Document, filePreviewFormat("demo.$ext"))
        }
        for (ext in listOf("aar", "ipa", "whl", "apks", "xapk", "vsix", "epub", "tar", "tar.GZ", "tgz")) {
            assertEquals(RichFileFormat.Archive, filePreviewFormat("demo.$ext"))
        }
        for (ext in listOf("pdf", "zip", "so", "ttf", "xlsx", "mov", "opus", "stl")) {
            assertTrue(filePreviewFormat("demo.$ext").needsBytes)
        }
        for (ext in listOf("md", "js", "json", "html", "mmd", "tsv", "ipynb", "geojson")) {
            assertFalse(filePreviewFormat("demo.$ext").needsBytes)
        }
    }

    @Test fun scansTarAndGzipWithoutExtractingAndRejectsTruncatedOrOversizedEntries() {
        fun tar(size: Long): ByteArray {
            val raw = ByteArray(1536)
            "folder/data.txt".toByteArray().copyInto(raw)
            size.toString(8).padStart(11, '0').toByteArray().copyInto(raw, 124)
            raw[156] = '0'.code.toByte()
            raw.fill(32, 148, 156)
            val sum = raw.sumOf { it.toInt() and 255 }
            sum.toString(8).padStart(6, '0').toByteArray().copyInto(raw, 148)
            return raw
        }
        val raw = tar(5)
        val compressed = ByteArrayOutputStream().also { stream -> GZIPOutputStream(stream).use { it.write(raw) } }.toByteArray()
        for (data in listOf(raw, compressed)) {
            val item = readTarDirectory(data).single()
            assertEquals("folder/data.txt", item.path)
            assertEquals(5L, item.uncompressedSize)
        }
        for (data in listOf(raw.copyOf(100), tar(90L * 1024 * 1024), raw.apply { this[1] = 0 })) {
            assertTrue(runCatching { readTarDirectory(data) }.isFailure)
        }
    }
}
