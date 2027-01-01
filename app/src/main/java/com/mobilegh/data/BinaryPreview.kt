package com.mobilegh.data

import com.mobilegh.i18n.tr
import java.nio.ByteBuffer
import java.nio.ByteOrder

internal const val BINARY_PREVIEW_LIMIT = 16 * 1024 * 1024
private const val HEX_BYTES = 64 * 1024

internal data class BinarySection(val name: String, val offset: Long, val size: Long)
internal class BinaryPreview(
    val title: String,
    val details: List<Pair<String, String>>,
    val libraries: List<String>,
    val sections: List<BinarySection>,
    val segments: List<BinarySection>,
    val size: Int,
    val partial: Boolean,
    val prefix: ByteArray,
)

private class ElfFile(val data: ByteArray) {
    private val wide = data[4].toInt() == 2
    private val order = if (data[5].toInt() == 1) ByteOrder.LITTLE_ENDIAN else ByteOrder.BIG_ENDIAN
    private val buffer = ByteBuffer.wrap(data).order(order)
    private fun short(i: Int) = buffer.getShort(i).toInt() and 0xffff
    private fun word(i: Int) = buffer.getInt(i).toLong() and 0xffffffffL
    private fun address(i: Int) = if (wide) buffer.getLong(i) else word(i)
    private fun fits(offset: Long, length: Long) =
        offset in 0L..data.size.toLong() && length in 0L..(data.size - offset)

    val sections = mutableListOf<BinarySection>()
    val segments = mutableListOf<BinarySection>()
    val needed = linkedSetOf<String>()
    val details = mutableListOf<Pair<String, String>>()

    private data class Entry(val name: Long, val type: Long, val offset: Long, val size: Long, val link: Long)
    private fun entry(i: Int) = Entry(word(i), word(i + 4), address(i + if (wide) 24 else 16),
        address(i + if (wide) 32 else 20), word(i + if (wide) 40 else 24))

    private fun string(table: Entry?, index: Long): String? {
        if (table == null || table.type != 3L || !fits(table.offset, table.size) || index !in 1L until table.size) return null
        val start = (table.offset + index).toInt()
        val end = minOf((table.offset + table.size).toInt(), start + 256)
        for (i in start until end) {
            when (data[i].toInt()) {
                0 -> return if (i == start) null else String(data, start, i - start, Charsets.US_ASCII)
                !in 32..126 -> return null
            }
        }
        return null
    }

    // Stripped libraries can omit the section table. Program headers also fit in a bounded prefix.
    private fun readSegments(header: Int) {
        val start = address(if (wide) 32 else 28)
        val stride = short(header)
        val count = short(header + 2)
        if (start <= 0 || stride < (if (wide) 56 else 32) || count > 1024 || !fits(start, stride.toLong() * count)) return
        for (index in 0 until count) {
            val pos = start.toInt() + index * stride
            val type = when (val kind = word(pos)) {
                0L -> continue
                1L -> "LOAD"
                2L -> "DYNAMIC"
                3L -> "INTERP"
                4L -> "NOTE"
                6L -> "PHDR"
                7L -> "TLS"
                0x6474e550L -> "GNU_EH_FRAME"
                0x6474e551L -> "GNU_STACK"
                0x6474e552L -> "GNU_RELRO"
                else -> "0x" + kind.toString(16)
            }
            val flags = word(pos + if (wide) 4 else 24).toInt()
            val offset = address(pos + if (wide) 8 else 4)
            val size = address(pos + if (wide) 32 else 16)
            if (offset < 0 || size < 0 || size > Long.MAX_VALUE - offset) continue
            val mode = (if (flags and 4 != 0) "R" else "-") + (if (flags and 2 != 0) "W" else "-") +
                (if (flags and 1 != 0) "X" else "-")
            segments += BinarySection("$type  $mode", offset, size)
        }
    }

    fun read() {
        if (data.size < (if (wide) 64 else 52) || data[4].toInt() !in 1..2 || data[5].toInt() !in 1..2 ||
            data[6].toInt() != 1) return
        details += tr("架构") to when (val machine = short(18)) {
            3 -> "x86"
            8 -> "MIPS"
            20 -> "PowerPC"
            21 -> "PowerPC64"
            40 -> "ARM"
            62 -> "x86-64"
            183 -> "ARM64"
            243 -> "RISC-V"
            258 -> "LoongArch"
            else -> "ELF #$machine"
        }
        details += tr("文件类型") to when (val kind = short(16)) {
            1 -> "ET_REL"
            2 -> "ET_EXEC"
            3 -> "ET_DYN"
            4 -> "ET_CORE"
            else -> "#$kind"
        }
        details += tr("字节序") to ((if (wide) "64-bit · " else "32-bit · ") +
            if (order == ByteOrder.LITTLE_ENDIAN) tr("小端") else tr("大端"))
        val table = address(if (wide) 40 else 32)
        val header = if (wide) 54 else 42
        val stride = short(header + 4)
        val count = short(header + 6)
        val names = short(header + 8)
        details += tr("程序头数量") to short(header + 2).toString()
        readSegments(header)
        if (count == 0 || table <= 0) return
        details += tr("节区数量") to count.toString()
        if (stride < (if (wide) 64 else 40) || count > 4096 || !fits(table, count.toLong() * stride)) return
        val entries = List(count) { entry(table.toInt() + it * stride) }
        val strings = entries.getOrNull(names)
        var dynamicBudget = 4096
        for ((index, item) in entries.withIndex()) {
            if (item.type == 0L || item.size < 0 || item.offset < 0) continue
            if (item.type != 8L && !fits(item.offset, item.size)) continue
            val name = string(strings, item.name) ?: "#$index"
            sections += BinarySection(name, item.offset, item.size)
            if (item.type != 6L || item.link !in 0L until count.toLong()) continue
            val linked = entries[item.link.toInt()]
            val step = if (wide) 16 else 8
            var pos = item.offset.toInt()
            while (pos + step <= item.offset + item.size && dynamicBudget > 0) {
                dynamicBudget--
                when (address(pos)) {
                    0L -> break
                    1L -> string(linked, address(pos + step / 2))?.let(needed::add)
                }
                pos += step
            }
        }
    }
}

/** Decode bounded metadata only. Never link or execute repository binaries. */
internal fun inspectBinary(data: ByteArray): BinaryPreview {
    val signature = String(data, 0, minOf(data.size, 16), Charsets.ISO_8859_1)
    val buffer = ByteBuffer.wrap(data)
    val magic = if (data.size >= 4) buffer.getInt(0) else 0
    val fields = mutableListOf<Pair<String, String>>()
    var elf: ElfFile? = null
    val title = when {
        magic == 0x7f454c46 -> {
            if (data.size >= 16) elf = ElfFile(data).apply { read() }
            fields += elf?.details.orEmpty()
            "ELF"
        }
        signature.startsWith("SQLite format 3\u0000") && data.size >= 100 -> {
            val size = buffer.getShort(16).toInt() and 0xffff
            fields += tr("页大小") to (if (size == 1) "65536" else size.toString())
            fields += tr("页数") to (buffer.getInt(28).toLong() and 0xffffffffL).toString()
            fields += tr("用户版本") to buffer.getInt(60).toString()
            "SQLite"
        }
        signature.startsWith("dex\n") && data.size >= 112 -> {
            buffer.order(ByteOrder.LITTLE_ENDIAN)
            fields += tr("类定义") to (buffer.getInt(96).toLong() and 0xffffffffL).toString()
            fields += tr("方法引用") to (buffer.getInt(88).toLong() and 0xffffffffL).toString()
            "Android DEX"
        }
        magic == 0xcafebabe.toInt() && data.size >= 10 && buffer.getShort(6).toInt() >= 45 -> {
            fields += tr("主版本号") to buffer.getShort(6).toString()
            fields += tr("常量池槽位") to ((buffer.getShort(8).toInt() and 0xffff) - 1).coerceAtLeast(0).toString()
            "Java Class"
        }
        magic == 0x0061736d && data.size >= 8 -> {
            fields += tr("版本") to buffer.order(ByteOrder.LITTLE_ENDIAN).getInt(4).toString()
            "WebAssembly"
        }
        signature.startsWith("MZ") && data.size >= 64 -> {
            buffer.order(ByteOrder.LITTLE_ENDIAN)
            val pos = buffer.getInt(60)
            if (pos in 64..data.size - 24 && buffer.getInt(pos) == 0x4550) {
                fields += tr("架构") to when (val machine = buffer.getShort(pos + 4).toInt() and 0xffff) {
                    0x14c -> "x86"
                    0x8664 -> "x86-64"
                    0xaa64 -> "ARM64"
                    else -> "0x" + machine.toString(16)
                }
                fields += tr("节区数量") to (buffer.getShort(pos + 6).toInt() and 0xffff).toString()
                "Windows PE"
            } else "MZ"
        }
        magic == 0xfeedfacf.toInt() || magic == 0xcffaedfe.toInt() -> "Mach-O 64-bit"
        magic == 0xfeedface.toInt() || magic == 0xcefaedfe.toInt() -> "Mach-O 32-bit"
        signature.startsWith("8BPS") && data.size >= 26 -> {
            fields += tr("尺寸") to "${buffer.getInt(18)} × ${buffer.getInt(14)}"
            fields += tr("通道数") to buffer.getShort(12).toString()
            "Photoshop"
        }
        signature.startsWith("wOF2") -> "WOFF2"
        signature.startsWith("wOFF") -> "WOFF"
        signature.startsWith("OTTO") -> "OpenType"
        signature.startsWith("ttcf") -> "TrueType Collection"
        magic == 0x00010000 && data.size >= 12 -> "TrueType"
        signature.startsWith("!<arch>\n") -> "ar"
        signature.startsWith("Rar!") -> "RAR"
        signature.startsWith("7z\u00bc\u00af") -> "7-Zip"
        signature.startsWith("\u001f\u008b") -> "GZIP"
        else -> tr("二进制文件")
    }
    return BinaryPreview(title, fields, elf?.needed?.toList().orEmpty(), elf?.sections.orEmpty(), elf?.segments.orEmpty(),
        minOf(data.size, BINARY_PREVIEW_LIMIT), data.size > BINARY_PREVIEW_LIMIT,
        data.copyOf(minOf(data.size, HEX_BYTES)))
}

internal fun hexRow(bytes: ByteArray, offset: Int): String {
    val hex = "0123456789ABCDEF"
    return buildString {
        append(offset.toString(16).padStart(6, '0'))
        append("  ")
        for (i in offset until offset + 8) {
            if (i >= bytes.size) append("   ") else {
                val value = bytes[i].toInt() and 255
                append(hex[value shr 4]).append(hex[value and 15]).append(' ')
            }
        }
        append(' ')
        for (i in offset until minOf(offset + 8, bytes.size)) {
            val value = bytes[i].toInt()
            append(if (value in 32..126) value.toChar() else '.')
        }
    }
}
