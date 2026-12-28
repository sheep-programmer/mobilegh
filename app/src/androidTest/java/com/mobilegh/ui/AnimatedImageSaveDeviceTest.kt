package com.mobilegh.ui

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.drawable.AnimatedImageDrawable
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.mobilegh.data.AnimatedImageFormats
import com.mobilegh.data.ImageContent
import com.mobilegh.ui.components.AnimatedGifExporter
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.CRC32
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 真机运行时验证：动图 WebP / APNG 经 Android BitmapFactory 解帧 + GIF89a 编码后，
 * 产出能被 Android 原生 ImageDecoder 识别为 AnimatedImageDrawable 的合法动图 GIF。
 */
@RunWith(AndroidJUnit4::class)
class AnimatedImageSaveDeviceTest {

    private fun solidBitmap(w: Int, h: Int, color: Int): Bitmap =
        Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }

    @Suppress("DEPRECATION")
    private fun encodeSingleWebpPayload(color: Int, w: Int = 16, h: Int = 16): Pair<String, ByteArray> {
        val bmp = solidBitmap(w, h, color)
        val out = ByteArrayOutputStream()
        val format = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
            Bitmap.CompressFormat.WEBP_LOSSLESS
        } else {
            Bitmap.CompressFormat.WEBP
        }
        assertTrue(bmp.compress(format, 100, out))
        bmp.recycle()
        val full = out.toByteArray()
        // 扫描 RIFF WEBP 内的实际图像块（VP8L / VP8 ），跳过可能前置的 VP8X/ICCP
        var pos = 12
        while (pos + 8 <= full.size) {
            val tag = String(full, pos, 4, Charsets.US_ASCII)
            val size = ByteBuffer.wrap(full, pos + 4, 4).order(ByteOrder.LITTLE_ENDIAN).int
            val dataStart = pos + 8
            val dataEnd = dataStart + size
            if (tag == "VP8L" || tag == "VP8 ") {
                return tag to full.copyOfRange(dataStart, dataEnd)
            }
            pos = dataEnd + (size and 1)
        }
        error("No VP8/VP8L chunk found in encoded WebP")
    }

    private fun webpChunk(tag: String, payload: ByteArray): ByteArray {
        val pad = payload.size and 1
        val buf = ByteBuffer.allocate(8 + payload.size + pad).order(ByteOrder.LITTLE_ENDIAN)
        buf.put(tag.toByteArray(Charsets.US_ASCII))
        buf.putInt(payload.size)
        buf.put(payload)
        if (pad == 1) buf.put(0)
        return buf.array()
    }

    private fun le24(value: Int): ByteArray = byteArrayOf(
        (value and 0xFF).toByte(),
        ((value ushr 8) and 0xFF).toByte(),
        ((value ushr 16) and 0xFF).toByte(),
    )

    internal fun buildRealAnimatedWebp(w: Int = 16, h: Int = 16): ByteArray {
        val (tag1, data1) = encodeSingleWebpPayload(Color.RED, w, h)
        val (tag2, data2) = encodeSingleWebpPayload(Color.BLUE, w, h)

        val vp8xPayload = ByteArray(10).apply {
            this[0] = 0x02 // ANIM bit
            System.arraycopy(le24(w - 1), 0, this, 4, 3)
            System.arraycopy(le24(h - 1), 0, this, 7, 3)
        }
        val animPayload = ByteArray(6) // bg=0, loops=0

        fun anmf(tag: String, data: ByteArray, delayMs: Int): ByteArray {
            val frameChunk = webpChunk(tag, data)
            val payload = ByteArrayOutputStream().apply {
                write(le24(0)) // x
                write(le24(0)) // y
                write(le24(w - 1))
                write(le24(h - 1))
                write(le24(delayMs))
                write(0) // blend + dispose
                write(frameChunk)
            }.toByteArray()
            return webpChunk("ANMF", payload)
        }

        val body = ByteArrayOutputStream().apply {
            write("WEBP".toByteArray(Charsets.US_ASCII))
            write(webpChunk("VP8X", vp8xPayload))
            write(webpChunk("ANIM", animPayload))
            write(anmf(tag1, data1, 120))
            write(anmf(tag2, data2, 160))
        }.toByteArray()

        return ByteBuffer.allocate(8 + body.size).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray(Charsets.US_ASCII))
            putInt(body.size)
            put(body)
        }.array()
    }

    private fun pngChunk(type: String, data: ByteArray): ByteArray {
        val typeBytes = type.toByteArray(Charsets.US_ASCII)
        val crc = CRC32().apply {
            update(typeBytes)
            update(data)
        }.value.toInt()
        return ByteBuffer.allocate(12 + data.size).order(ByteOrder.BIG_ENDIAN).apply {
            putInt(data.size)
            put(typeBytes)
            put(data)
            putInt(crc)
        }.array()
    }

    private fun extractPngChunks(png: ByteArray): List<Pair<String, ByteArray>> {
        val chunks = mutableListOf<Pair<String, ByteArray>>()
        var pos = 8
        while (pos + 12 <= png.size) {
            val len = ByteBuffer.wrap(png, pos, 4).order(ByteOrder.BIG_ENDIAN).int
            val type = String(png, pos + 4, 4, Charsets.US_ASCII)
            val data = png.copyOfRange(pos + 8, pos + 8 + len)
            chunks += type to data
            pos += 12 + len
        }
        return chunks
    }

    private fun encodePng(color: Int, w: Int = 16, h: Int = 16): ByteArray {
        val bmp = solidBitmap(w, h, color)
        val out = ByteArrayOutputStream()
        assertTrue(bmp.compress(Bitmap.CompressFormat.PNG, 100, out))
        bmp.recycle()
        return out.toByteArray()
    }

    private fun buildRealApng(w: Int = 16, h: Int = 16): ByteArray {
        val png1 = extractPngChunks(encodePng(Color.GREEN, w, h))
        val png2 = extractPngChunks(encodePng(Color.MAGENTA, w, h))
        val ihdr = png1.first { it.first == "IHDR" }.second
        val idat1 = png1.filter { it.first == "IDAT" }.map { it.second }
        val idat2 = png2.filter { it.first == "IDAT" }.map { it.second }

        fun fctl(seq: Int, delayNum: Short, delayDen: Short): ByteArray =
            ByteBuffer.allocate(26).order(ByteOrder.BIG_ENDIAN).apply {
                putInt(seq)
                putInt(w)
                putInt(h)
                putInt(0)
                putInt(0)
                putShort(delayNum)
                putShort(delayDen)
                put(0) // dispose
                put(0) // blend
            }.array()

        val actl = ByteBuffer.allocate(8).order(ByteOrder.BIG_ENDIAN).apply {
            putInt(2) // num_frames
            putInt(0) // infinite loop
        }.array()

        val out = ByteArrayOutputStream()
        out.write(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A))
        out.write(pngChunk("IHDR", ihdr))
        out.write(pngChunk("acTL", actl))
        out.write(pngChunk("fcTL", fctl(0, 12, 100)))
        idat1.forEach { out.write(pngChunk("IDAT", it)) }
        out.write(pngChunk("fcTL", fctl(1, 15, 100)))
        var seq = 2
        idat2.forEach { d ->
            val fdat = ByteBuffer.allocate(4 + d.size).order(ByteOrder.BIG_ENDIAN).apply {
                putInt(seq++)
                put(d)
            }.array()
            out.write(pngChunk("fdAT", fdat))
        }
        out.write(pngChunk("IEND", ByteArray(0)))
        return out.toByteArray()
    }

    @Test
    fun animatedWebpExportsToValidAnimatedGifOnAndroidRuntime() {
        val webp = buildRealAnimatedWebp()
        assertTrue("Expected animated WebP detection", ImageContent.isAnimatedWebp(webp))
        val exported = AnimatedGifExporter.prepareForGallery(webp, "image/webp")
        assertTrue("Expected WebP -> GIF conversion", exported.convertedToGif)
        assertEquals("image/gif", exported.mime)
        assertEquals("image/gif", ImageContent.mimeOf("", exported.bytes))

        val drawable = ImageDecoder.decodeDrawable(ImageDecoder.createSource(ByteBuffer.wrap(exported.bytes)))
        assertTrue("Android ImageDecoder must recognize exported bytes as AnimatedImageDrawable", drawable is AnimatedImageDrawable)
        assertEquals(16, drawable.intrinsicWidth)
        assertEquals(16, drawable.intrinsicHeight)
    }

    @Test
    fun apngExportsToValidAnimatedGifOnAndroidRuntime() {
        val apng = buildRealApng()
        assertTrue("Expected APNG detection", ImageContent.isAnimatedPng(apng))
        val exported = AnimatedGifExporter.prepareForGallery(apng, "image/png")
        assertTrue("Expected APNG -> GIF conversion", exported.convertedToGif)
        assertEquals("image/gif", exported.mime)
        assertEquals("image/gif", ImageContent.mimeOf("", exported.bytes))

        val drawable = ImageDecoder.decodeDrawable(ImageDecoder.createSource(ByteBuffer.wrap(exported.bytes)))
        assertTrue("Android ImageDecoder must recognize exported APNG->GIF as AnimatedImageDrawable", drawable is AnimatedImageDrawable)
        assertEquals(16, drawable.intrinsicWidth)
        assertEquals(16, drawable.intrinsicHeight)
    }

    @Test
    fun nativeGifPassesThroughUnmodified() {
        val apng = buildRealApng()
        val gifBytes = AnimatedGifExporter.prepareForGallery(apng, "image/png").bytes
        val passthrough = AnimatedGifExporter.prepareForGallery(gifBytes, "image/gif")
        assertEquals(false, passthrough.convertedToGif)
        assertEquals("image/gif", passthrough.mime)
        assertTrue(gifBytes.contentEquals(passthrough.bytes))
    }
}
