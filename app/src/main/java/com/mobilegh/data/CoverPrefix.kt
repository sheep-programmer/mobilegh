package com.mobilegh.data

/** 只给瀑布流取静态预览。任何无法识别的文件都继续走普通图片读取。 */
internal class CoverPrefix {
    var partial = false
        private set

    fun finish(bytes: ByteArray): ByteArray {
        partial = true
        return bytes
    }

    private var offset = 2
    private var scans = 0
    private var progressive = false
    private var entropy = false

    // 渐进 JPEG 的前几次扫描已经包含整张图的低频信息。只在完整扫描边界补 EOI，
    // 逐段跳过 EXIF/ICC 等数据，避免把元数据里的缩略图或转义的 FF 当成边界。
    fun jpeg(bytes: ByteArray, count: Int): ByteArray? {
        if (offset < 0 || count !in 2..bytes.size || bytes[0] != (-1).toByte() || bytes[1] != 0xd8.toByte()) return null
        fun u(i: Int) = bytes[i].toInt() and 255
        fun stop(): ByteArray? { offset = -1; return null }
        while (offset + 1 < count) {
            if (u(offset) != 0xff) {
                if (!entropy) return stop()
                offset++
                continue
            }
            val marker = u(offset + 1)
            if (marker == 0xff) { offset++; continue }
            if (entropy && (marker == 0 || marker in 0xd0..0xd7)) { offset += 2; continue }
            if (marker == 0xd9 || marker == 0xc0 || marker == 0xc1) return stop()
            if (offset + 4 > count) return null
            val size = u(offset + 2) * 256 + u(offset + 3)
            if (size < 2) return stop()
            if (offset + 2 + size > count) return null
            entropy = false
            if (marker == 0xc2) {
                if (size < 11 || scans != 0) return stop()
                val height = u(offset + 5) * 256 + u(offset + 6)
                val width = u(offset + 7) * 256 + u(offset + 8)
                if (width.toLong() * height !in 1..32L * 1024 * 1024) return stop()
                progressive = true
            } else if (marker == 0xda) {
                if (!progressive || size < 8) return stop()
                if (++scans == 5) return bytes.copyOf(offset + 2).also { it[offset + 1] = 0xd9.toByte() }
                entropy = true
            }
            offset += size + 2
        }
        return null
    }
}
