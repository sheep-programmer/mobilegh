package com.mobilegh.data

import java.io.File
import java.io.InputStream
import java.util.concurrent.atomic.AtomicLong

/** An original too large for the in-memory image cache. Never represents a preview frame. */
internal class AnimationFile(val file: File, val mime: String, val size: Int) {
    val receivedNanos: Long = System.nanoTime()

    companion object {
        const val LIMIT = 128 * 1024 * 1024

        fun receive(
            dir: File,
            input: InputStream,
            length: Long,
            progress: AtomicLong?,
            prefix: ByteArray = byteArrayOf(),
            next: Int = -1,
            preview: ((ByteArray) -> Unit)? = null,
        ): AnimationFile? {
            if (length > LIMIT) return null
            val header = if (prefix.isNotEmpty()) prefix else ByteArray(32).also {
                java.io.DataInputStream(input).readFully(it)
            }
            val type = ImageContent.mimeOf("", header)
            if (type != "image/gif" && (type != "image/webp" || !ImageContent.isAnimatedWebp(header))) return null
            var sample = if (preview != null && prefix.isEmpty()) header.copyOf(256 * 1024) else null
            val gif = if (type == "image/gif") AnimatedImageFormats.GifPreview() else null
            val file = File.createTempFile("motion-", ".tmp", dir)
            var complete = false
            try {
                var count = header.size
                var lastByte = header.last()
                file.outputStream().buffered().use { output ->
                    output.write(header)
                    if (next >= 0) {
                        output.write(next)
                        lastByte = next.toByte()
                        count++
                    }
                    val buffer = ByteArray(32 * 1024)
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        if (n == 0) continue
                        count += n
                        if (count > LIMIT) return null
                        output.write(buffer, 0, n)
                        lastByte = buffer[n - 1]
                        progress?.set(System.nanoTime())
                        sample?.let { bytes ->
                            val offset = count - n
                            val end = minOf(count, bytes.size)
                            buffer.copyInto(bytes, offset, 0, end - offset)
                            val frame = if (gif != null) gif.read(bytes, end) else AnimatedImageFormats.firstWebpFrame(bytes, end)
                            if (frame != null) preview?.invoke(frame)
                            if (frame != null || end == bytes.size) sample = null
                        }
                    }
                }
                if (length >= 0 && count.toLong() != length) return null
                if (type == "image/gif" && lastByte != 0x3b.toByte()) return null
                if (type == "image/webp") {
                    val declared = java.nio.ByteBuffer.wrap(header, 4, 4).order(java.nio.ByteOrder.LITTLE_ENDIAN).int
                    if (declared != count - 8) return null
                }
                complete = true
                return AnimationFile(file, type, count)
            } finally {
                if (!complete) file.delete()
            }
        }
    }
}
