package com.mobilegh.data

import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.*
import org.junit.Test

class BinaryPreviewTest {
    private fun sample(): ByteArray {
        val buf = ByteBuffer.allocate(512).order(ByteOrder.LITTLE_ENDIAN)
        buf.put(byteArrayOf(0x7f, 69, 76, 70, 2, 1, 1))
        buf.putShort(16, 3).putShort(18, 183).putLong(40, 64)
        buf.putShort(58, 64).putShort(60, 3).putShort(62, 1)
        buf.putInt(128, 1).putInt(132, 3).putLong(152, 256).putLong(160, 64)
        buf.putInt(192, 9).putInt(196, 6).putLong(216, 320).putLong(224, 32).putInt(232, 1)
        buf.position(256)
        buf.put("\u0000.dynstr\u0000.dynamic\u0000libc.so\u0000".toByteArray())
        buf.putLong(320, 1).putLong(328, 18)
        return buf.array()
    }

    @Test fun dynamicEntriesUseTheirLinkedStringTable() {
        val result = inspectBinary(sample())
        assertEquals("ELF", result.title)
        assertEquals(listOf(".dynstr", ".dynamic"), result.sections.map { it.name })
        assertEquals(listOf("libc.so"), result.libraries)
        assertTrue(result.details.any { it.second == "ARM64" })
        assertTrue(result.details.any { it.second == "ET_DYN" })
    }

    @Test fun truncatedHeadersAndInvalidOffsetsRemainReadable() {
        val bytes = sample()
        for (length in 0..bytes.size) {
            val partial = bytes.copyOf(length)
            assertArrayEquals(partial, inspectBinary(partial).prefix)
        }
        for (offset in listOf(40, 152, 160, 216, 224, 328)) {
            val raw = sample()
            ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN).putLong(offset, Long.MAX_VALUE)
            assertTrue(inspectBinary(raw).libraries.isEmpty())
        }
    }

    @Test fun bigEndian32AndOtherSignaturesAreDetectedFromBytes() {
        val bytes = sample()
        bytes[4] = 1
        bytes[5] = 2
        ByteBuffer.wrap(bytes).putShort(18, 40)
        assertTrue(inspectBinary(bytes).details.any { it.second == "ARM" })
        assertEquals("Java Class", inspectBinary(ByteBuffer.allocate(12).putInt(0xcafebabe.toInt()).putShort(6, 61).array()).title)
        assertEquals("WebAssembly", inspectBinary(byteArrayOf(0,97,115,109,1,0,0,0)).title)
        assertEquals("SQLite", inspectBinary("SQLite format 3\u0000".toByteArray().copyOf(100)).title)
    }

    @Test fun programHeadersRemainVisibleWhenTheSectionTableIsStripped() {
        val buf = ByteBuffer.wrap(sample()).order(ByteOrder.LITTLE_ENDIAN)
        buf.putLong(40, 0).putShort(60, 0)
        buf.putLong(32, 64).putShort(54, 56).putShort(56, 1)
        buf.putInt(64, 1).putInt(68, 5).putLong(72, 100).putLong(96, 128)
        val report = inspectBinary(buf.array())
        assertTrue(report.sections.isEmpty())
        assertEquals(BinarySection("LOAD  R-X", 100, 128), report.segments.single())
    }

    @Test fun hexIsBoundedAndShowsOffsetsAndPrintableAscii() {
        val sample = ByteArray(200_000)
        sample[8] = -1
        sample[9] = 65
        val prefix = inspectBinary(sample).prefix
        assertEquals(65536, prefix.size)
        val line = hexRow(prefix, 8)
        assertTrue(line.startsWith("000008  FF 41"))
        assertTrue(line.endsWith(".A......"))
    }
}
