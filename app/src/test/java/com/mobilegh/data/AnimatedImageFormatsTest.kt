package com.mobilegh.data

import java.io.ByteArrayOutputStream
import java.util.zip.CRC32
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AnimatedImageFormatsTest {
    @Test fun onlyCoverReadsCanStopAtTheFirstCompleteFrame() {
        val frames = List(32) { i ->
            GifFrameData(IntArray(320 * 180) { (it * 31 + i) or 0xff000000.toInt() }, 90)
        }
        val gif = AnimatedImageFormats.encodeGif89a(320, 180, frames)
        val webp = buildSyntheticAnimatedWebp(160, 96, 4)
        for ((full, expected) in listOf(
            gif to AnimatedImageFormats.GifPreview().read(gif, gif.size),
            webp to AnimatedImageFormats.firstWebpFrame(webp),
        )) {
            val input = full.inputStream()
            val probe = CoverPrefix()
            val preview = ImageContent.readLimited(input, full.size, cover = probe)
            assertTrue(probe.partial)
            assertTrue(checkNotNull(expected).contentEquals(preview))
            if (full === gif) {
                println("Animated GIF: read=${full.size - input.available()} full=${full.size}")
                assertTrue(input.available() > full.size * 9 / 10)
            }
            assertTrue(full.contentEquals(ImageContent.readLimited(full.inputStream(), full.size)))
        }
    }

    @Test fun gifPreviewSkipsTheGlobalPaletteAndRejectsEmptyImageData() {
        val gif = "47494638396101000100800000000000ffffff2c00000000010001000002024401003b"
            .chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        assertTrue(gif.contentEquals(AnimatedImageFormats.GifPreview().read(gif, gif.size)))
        val invalid = gif.clone().apply { this[30] = 0 }
        assertNull(AnimatedImageFormats.GifPreview().read(invalid, invalid.size))
    }

    @Test fun gifPreviewHandlesSplitExtensionsAndLocalColorTables() {
        val first = GifFrameData(IntArray(128 * 80) { it or 0xff000000.toInt() }, 100)
        val second = GifFrameData(IntArray(128 * 80) { 0xff000000.toInt() }, 120)
        val single = AnimatedImageFormats.encodeGif89a(128, 80, listOf(first))
        val full = AnimatedImageFormats.encodeGif89a(128, 80, listOf(first, second))
        // The animation adds a 19-byte NETSCAPE loop extension after the logical screen descriptor.
        val expected = full.copyOfRange(0, 13 + 19) + single.copyOfRange(13, single.size)
        val reader = AnimatedImageFormats.GifPreview()
        for (length in 0 until expected.lastIndex) assertNull(reader.read(full, length))
        assertTrue(expected.contentEquals(reader.read(full, expected.lastIndex)))
        assertNull(reader.read(full, full.size))
        val frames = mutableListOf<ByteArray>()
        assertTrue(full.contentEquals(ImageContent.readLimited(full.inputStream(), full.size) { frames.add(it) }))
        assertTrue(expected.contentEquals(frames.single()))
        // An oversized canvas or a frame smaller than the canvas must not become the cover.
        for (width in listOf(129, 65535)) {
            val bad = full.copyOf().apply { this[6] = width.toByte(); this[7] = (width shr 8).toByte() }
            assertNull(AnimatedImageFormats.GifPreview().read(bad, bad.size))
        }
    }

    @Test fun previewIsAFullCanvasFrameAndNeverAPartialPayload() {
        val data = buildSyntheticAnimatedWebp(20, 14, 3)
        val first = AnimatedImageFormats.parseAnimatedWebp(data)!!.frames.first()
        val complete = (30..data.size).first { AnimatedImageFormats.firstWebpFrame(data.copyOf(it)) != null }
        assertTrue(complete < data.size)
        val prefix = data.copyOf(complete)
        assertNull(AnimatedImageFormats.firstWebpFrame(prefix.copyOf(complete - 1)))
        assertTrue(first.standaloneWebp.contentEquals(AnimatedImageFormats.firstWebpFrame(prefix)))
        assertNull(AnimatedImageFormats.firstWebpFrame(prefix.clone().apply { this[52] = 1 }))
        assertNull(AnimatedImageFormats.firstWebpFrame(prefix.clone().apply { this[58] = 1 }))
        assertNull(AnimatedImageFormats.firstWebpFrame(prefix.clone().apply { this[51] = 127 }))
        val frames = mutableListOf<ByteArray>()
        val result = ImageContent.readLimited(data.inputStream(), data.size) { frames += it }
        assertTrue(data.contentEquals(result))
        assertTrue(first.standaloneWebp.contentEquals(frames.single()))
        frames.clear()
        val known = ImageContent.readLimited(data.inputStream(), data.size, contentLength = data.size.toLong()) { frames += it }
        assertTrue(data.contentEquals(known))
        assertTrue(first.standaloneWebp.contentEquals(frames.single()))
    }

    @Test
    fun detectsAnimatedAndStaticWebpAccurately() {
        val animated = buildSyntheticAnimatedWebp(canvasW = 16, canvasH = 12, loopCount = 0)
        assertTrue(ImageContent.isAnimatedWebp(animated))
        assertTrue(ImageContent.isAnimatedImage(animated))

        // Static WebP whose VP8 payload happens to contain the ASCII bytes "ANIM" must NOT false-positive
        val staticWithAnimPayload = buildRiffWebp(
            "VP8 " to byteArrayOf(0, 1, 2, 3, 'A'.code.toByte(), 'N'.code.toByte(), 'I'.code.toByte(), 'M'.code.toByte()),
        )
        assertFalse(ImageContent.isAnimatedWebp(staticWithAnimPayload))
        assertFalse(ImageContent.isAnimatedImage(staticWithAnimPayload))
    }

    @Test
    fun parsesAnimatedWebpFramesAndStandalonePayloads() {
        val webp = buildSyntheticAnimatedWebp(canvasW = 20, canvasH = 14, loopCount = 3)
        val parsed = AnimatedImageFormats.parseAnimatedWebp(webp)
        assertNotNull(parsed)
        parsed!!
        assertEquals(20, parsed.canvasWidth)
        assertEquals(14, parsed.canvasHeight)
        assertEquals(3, parsed.loopCount)
        assertEquals(2, parsed.frames.size)

        val f0 = parsed.frames[0]
        assertEquals(0, f0.x)
        assertEquals(0, f0.y)
        assertEquals(20, f0.width)
        assertEquals(14, f0.height)
        assertEquals(80, f0.durationMs)
        assertFalse(f0.disposeToBackground)
        assertFalse(f0.noBlend)
        assertEquals("image/webp", ImageContent.mimeOf("", f0.standaloneWebp))

        val f1 = parsed.frames[1]
        assertEquals(4, f1.x)
        assertEquals(2, f1.y)
        assertEquals(10, f1.width)
        assertEquals(8, f1.height)
        assertEquals(120, f1.durationMs)
        assertTrue(f1.disposeToBackground)
        assertTrue(f1.noBlend)
        assertEquals("image/webp", ImageContent.mimeOf("", f1.standaloneWebp))
        // Frame 1 had ALPH + VP8, so standalone WebP must wrap with VP8X alpha flag
        assertEquals("VP8X", String(f1.standaloneWebp, 12, 4, Charsets.ISO_8859_1))
    }

    @Test
    fun detectsAndParsesApngFrames() {
        val apng = buildSyntheticApng(width = 12, height = 10, numFrames = 2, numPlays = 0)
        assertTrue(ImageContent.isAnimatedPng(apng))
        assertTrue(ImageContent.isAnimatedImage(apng))

        val singleFramePng = buildSyntheticApng(width = 12, height = 10, numFrames = 1, numPlays = 0)
        assertFalse(ImageContent.isAnimatedPng(singleFramePng))
        assertNull(AnimatedImageFormats.parseAnimatedPng(singleFramePng))

        val parsed = AnimatedImageFormats.parseAnimatedPng(apng)
        assertNotNull(parsed)
        parsed!!
        assertEquals(12, parsed.canvasWidth)
        assertEquals(10, parsed.canvasHeight)
        assertEquals(2, parsed.frames.size)
        assertEquals(100, parsed.frames[0].durationMs)
        assertEquals(250, parsed.frames[1].durationMs)
        assertEquals("image/png", ImageContent.mimeOf("", parsed.frames[0].standalonePng))
        assertEquals("image/png", ImageContent.mimeOf("", parsed.frames[1].standalonePng))
    }

    @Test
    fun encodesMultiFrameGif89aDecodedCleanlyByImageIO() {
        val w = 24
        val h = 16
        val red = IntArray(w * h) { 0xFFFF2020.toInt() }
        val greenWithHole = IntArray(w * h) { idx ->
            if (idx % w < 4) 0x00000000 else 0xFF20E040.toInt()
        }
        val blue = IntArray(w * h) { 0xFF2060FF.toInt() }

        val gif = AnimatedImageFormats.encodeGif89a(
            width = w,
            height = h,
            frames = listOf(
                GifFrameData(red, delayMs = 60),
                GifFrameData(greenWithHole, delayMs = 120),
                GifFrameData(blue, delayMs = 90),
            ),
            loopCount = 0,
        )

        assertEquals("image/gif", ImageContent.mimeOf("", gif))
        assertTrue(String(gif, 0, 6, Charsets.ISO_8859_1) == "GIF89a")
        // NETSCAPE2.0 loop extension must be present so galleries loop the animation
        assertTrue(String(gif, Charsets.ISO_8859_1).contains("NETSCAPE2.0"))

        val decoded = decodeGif89aForTest(gif)
        assertEquals(w, decoded.width)
        assertEquals(h, decoded.height)
        assertEquals(3, decoded.frames.size)
        assertEquals(6, decoded.frames[0].delayCs)
        assertEquals(12, decoded.frames[1].delayCs)
        assertEquals(9, decoded.frames[2].delayCs)

        val rgb0 = decoded.frames[0].argb[8 * w + 12]
        assertTrue("Expected red frame, got #${Integer.toHexString(rgb0)}", ((rgb0 ushr 16) and 0xFF) > 200)

        val transparentPx = decoded.frames[1].argb[8 * w + 1]
        assertEquals("Expected transparent pixel", 0, (transparentPx ushr 24) and 0xFF)
        val rgb1 = decoded.frames[1].argb[8 * w + 12]
        assertTrue("Expected green frame, got #${Integer.toHexString(rgb1)}", ((rgb1 ushr 8) and 0xFF) > 180)

        val rgb2 = decoded.frames[2].argb[8 * w + 12]
        assertTrue("Expected blue frame, got #${Integer.toHexString(rgb2)}", (rgb2 and 0xFF) > 200)
    }

    @Test
    fun encodesLargeNoisyFrameExercisingLzwClearCodeReset() {
        // 120x120 pseudo-random image forces LZW dictionary > 4095 and exercises Clear Code reset
        val w = 120
        val h = 120
        var seed = 0x12345678
        fun nextColor(): Int {
            seed = seed * 1664525 + 1013904223
            return 0xFF000000.toInt() or (seed and 0x00FFFFFF)
        }
        val frameA = IntArray(w * h) { nextColor() }
        val frameB = IntArray(w * h) { nextColor() }

        val gif = AnimatedImageFormats.encodeGif89a(
            width = w,
            height = h,
            frames = listOf(GifFrameData(frameA, 50), GifFrameData(frameB, 50)),
        )

        val decoded = decodeGif89aForTest(gif)
        assertEquals(w, decoded.width)
        assertEquals(h, decoded.height)
        assertEquals(2, decoded.frames.size)
        assertEquals(w * h, decoded.frames[0].argb.size)
        assertEquals(w * h, decoded.frames[1].argb.size)
        assertTrue("Expected LZW Clear Code reset during large noisy frame", decoded.lzwResets > 0)
    }

    private data class DecodedGifFrame(val width: Int, val height: Int, val delayCs: Int, val argb: IntArray)
    private data class DecodedGif(val width: Int, val height: Int, val frames: List<DecodedGifFrame>, val lzwResets: Int)

    /** 独立 GIF89a + LZW 解码器，用于严格校验编码输出的字节流合规性。 */
    private fun decodeGif89aForTest(bytes: ByteArray): DecodedGif {
        assertEquals("GIF89a", String(bytes, 0, 6, Charsets.ISO_8859_1))
        var pos = 6
        fun u8() = bytes[pos++].toInt() and 0xFF
        fun u16() = u8() or (u8() shl 8)
        val screenW = u16()
        val screenH = u16()
        val packed = u8()
        u8(); u8() // bg, aspect
        if ((packed and 0x80) != 0) pos += (1 shl ((packed and 0x07) + 1)) * 3

        var delayCs = 0
        var hasTrans = false
        var transIdx = -1
        var totalResets = 0
        val frames = ArrayList<DecodedGifFrame>()

        while (pos < bytes.size) {
            when (val b = u8()) {
                0x3B -> break
                0x21 -> {
                    val label = u8()
                    if (label == 0xF9) {
                        assertEquals(4, u8())
                        val gcePacked = u8()
                        hasTrans = (gcePacked and 0x01) != 0
                        delayCs = u16()
                        transIdx = u8()
                        assertEquals(0, u8())
                    } else {
                        while (true) {
                            val sub = u8()
                            if (sub == 0) break
                            pos += sub
                        }
                    }
                }
                0x2C -> {
                    u16(); u16() // left, top
                    val fw = u16()
                    val fh = u16()
                    val lp = u8()
                    val lctSize = if ((lp and 0x80) != 0) 1 shl ((lp and 0x07) + 1) else 0
                    val palette = IntArray(lctSize) {
                        val r = u8(); val g = u8(); val bl = u8()
                        (0xFF shl 24) or (r shl 16) or (g shl 8) or bl
                    }
                    val minCodeSize = u8()
                    val lzwBytes = ByteArrayOutputStream()
                    while (true) {
                        val sub = u8()
                        if (sub == 0) break
                        lzwBytes.write(bytes, pos, sub)
                        pos += sub
                    }
                    val (indices, resets) = decodeLzwForTest(lzwBytes.toByteArray(), minCodeSize, fw * fh)
                    totalResets += resets
                    assertEquals(fw * fh, indices.size)
                    val argb = IntArray(fw * fh) { i ->
                        val idx = indices[i].toInt() and 0xFF
                        if (hasTrans && idx == transIdx) 0 else palette[idx]
                    }
                    frames += DecodedGifFrame(fw, fh, delayCs, argb)
                    hasTrans = false
                    transIdx = -1
                }
                else -> error("Unexpected GIF block 0x${b.toString(16)} at ${pos - 1}")
            }
        }
        return DecodedGif(screenW, screenH, frames, totalResets)
    }

    private fun decodeLzwForTest(data: ByteArray, minCodeSize: Int, expectedPixels: Int): Pair<ByteArray, Int> {
        val clear = 1 shl minCodeSize
        val eoi = clear + 1
        var codeSize = minCodeSize + 1
        var nextCode = eoi + 1
        var maxCode = (1 shl codeSize) - 1
        val prefix = IntArray(4096)
        val suffix = ByteArray(4096)
        val stack = ByteArray(4096)
        for (i in 0 until clear) suffix[i] = i.toByte()

        var bitPos = 0
        fun readCode(): Int {
            var code = 0
            for (b in 0 until codeSize) {
                val byteIdx = bitPos ushr 3
                val bitIdx = bitPos and 7
                if (byteIdx < data.size && ((data[byteIdx].toInt() ushr bitIdx) and 1) != 0) {
                    code = code or (1 shl b)
                }
                bitPos++
            }
            return code
        }

        val out = ByteArrayOutputStream(expectedPixels)
        var oldCode = -1
        var firstChar = 0
        var resets = 0
        var seenFirstClear = false

        while (true) {
            val code = readCode()
            if (code == eoi) break
            if (code == clear) {
                if (seenFirstClear) resets++
                seenFirstClear = true
                codeSize = minCodeSize + 1
                nextCode = eoi + 1
                maxCode = (1 shl codeSize) - 1
                oldCode = -1
                continue
            }
            if (oldCode == -1) {
                out.write(suffix[code].toInt() and 0xFF)
                oldCode = code
                firstChar = code
                continue
            }
            var inCode = code
            var top = 0
            if (code >= nextCode) {
                assertEquals("Invalid LZW code $code (next=$nextCode)", nextCode, code)
                stack[top++] = firstChar.toByte()
                inCode = oldCode
            }
            while (inCode >= clear) {
                stack[top++] = suffix[inCode]
                inCode = prefix[inCode]
            }
            firstChar = suffix[inCode].toInt() and 0xFF
            stack[top++] = firstChar.toByte()
            while (top > 0) out.write(stack[--top].toInt() and 0xFF)

            if (nextCode < 4096) {
                prefix[nextCode] = oldCode
                suffix[nextCode] = firstChar.toByte()
                nextCode++
                if (nextCode > maxCode && codeSize < 12) {
                    codeSize++
                    maxCode = (1 shl codeSize) - 1
                }
            }
            oldCode = code
        }
        return out.toByteArray() to resets
    }

    private fun buildSyntheticAnimatedWebp(canvasW: Int, canvasH: Int, loopCount: Int): ByteArray {
        val vp8x = ByteArray(10).apply {
            this[0] = 0x02 // animation flag
            putU24LE(this, 4, canvasW - 1)
            putU24LE(this, 7, canvasH - 1)
        }
        val anim = ByteArray(6).apply {
            this[0] = 0xFF.toByte()
            this[3] = 0xFF.toByte()
            this[4] = (loopCount and 0xFF).toByte()
            this[5] = ((loopCount ushr 8) and 0xFF).toByte()
        }
        val f0 = buildAnmf(0, 0, canvasW, canvasH, 80, 0x00, listOf("VP8L" to byteArrayOf(0x2F, 1, 2, 3, 4, 5)))
        val f1 = buildAnmf(
            4, 2, 10, 8, 120, 0x03,
            listOf(
                "ALPH" to byteArrayOf(0, 1, 2, 3),
                "VP8 " to byteArrayOf(1, 2, 3, 4, 5, 6),
            ),
        )
        return buildRiffWebp("VP8X" to vp8x, "ANIM" to anim, "ANMF" to f0, "ANMF" to f1)
    }

    private fun buildAnmf(
        x: Int,
        y: Int,
        w: Int,
        h: Int,
        durationMs: Int,
        flags: Int,
        subChunks: List<Pair<String, ByteArray>>,
    ): ByteArray {
        val out = ByteArrayOutputStream()
        val header = ByteArray(16)
        putU24LE(header, 0, x / 2)
        putU24LE(header, 3, y / 2)
        putU24LE(header, 6, w - 1)
        putU24LE(header, 9, h - 1)
        putU24LE(header, 12, durationMs)
        header[15] = flags.toByte()
        out.write(header)
        for ((cc, payload) in subChunks) {
            out.write(cc.toByteArray(Charsets.ISO_8859_1))
            writeU32LE(out, payload.size)
            out.write(payload)
            if (payload.size and 1 != 0) out.write(0)
        }
        return out.toByteArray()
    }

    private fun buildRiffWebp(vararg chunks: Pair<String, ByteArray>): ByteArray {
        val body = ByteArrayOutputStream()
        body.write("WEBP".toByteArray(Charsets.ISO_8859_1))
        for ((cc, payload) in chunks) {
            body.write(cc.toByteArray(Charsets.ISO_8859_1))
            writeU32LE(body, payload.size)
            body.write(payload)
            if (payload.size and 1 != 0) body.write(0)
        }
        val payloadBytes = body.toByteArray()
        val out = ByteArrayOutputStream()
        out.write("RIFF".toByteArray(Charsets.ISO_8859_1))
        writeU32LE(out, payloadBytes.size)
        out.write(payloadBytes)
        return out.toByteArray()
    }

    private fun buildSyntheticApng(width: Int, height: Int, numFrames: Int, numPlays: Int): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(byteArrayOf(0x89.toByte(), 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a))
        val ihdr = ByteArray(13).apply {
            putU32BE(this, 0, width)
            putU32BE(this, 4, height)
            this[8] = 8; this[9] = 6 // 8-bit RGBA
        }
        writePngChunk(out, "IHDR", ihdr)
        val actl = ByteArray(8).apply {
            putU32BE(this, 0, numFrames)
            putU32BE(this, 4, numPlays)
        }
        writePngChunk(out, "acTL", actl)
        writePngChunk(out, "fcTL", buildFctl(0, width, height, 0, 0, 100, 1000, 0, 0))
        writePngChunk(out, "IDAT", byteArrayOf(1, 2, 3, 4))
        if (numFrames > 1) {
            writePngChunk(out, "fcTL", buildFctl(1, width, height, 0, 0, 1, 4, 1, 1))
            val fdat = ByteArray(8).apply {
                putU32BE(this, 0, 2)
                this[4] = 5; this[5] = 6; this[6] = 7; this[7] = 8
            }
            writePngChunk(out, "fdAT", fdat)
        }
        writePngChunk(out, "IEND", ByteArray(0))
        return out.toByteArray()
    }

    private fun buildFctl(
        seq: Int,
        w: Int,
        h: Int,
        x: Int,
        y: Int,
        delayNum: Int,
        delayDen: Int,
        disposeOp: Int,
        blendOp: Int,
    ): ByteArray = ByteArray(26).apply {
        putU32BE(this, 0, seq)
        putU32BE(this, 4, w)
        putU32BE(this, 8, h)
        putU32BE(this, 12, x)
        putU32BE(this, 16, y)
        this[20] = ((delayNum ushr 8) and 0xFF).toByte()
        this[21] = (delayNum and 0xFF).toByte()
        this[22] = ((delayDen ushr 8) and 0xFF).toByte()
        this[23] = (delayDen and 0xFF).toByte()
        this[24] = disposeOp.toByte()
        this[25] = blendOp.toByte()
    }

    private fun writePngChunk(out: ByteArrayOutputStream, type: String, data: ByteArray) {
        val tb = type.toByteArray(Charsets.ISO_8859_1)
        val lenBuf = ByteArray(4).also { putU32BE(it, 0, data.size) }
        out.write(lenBuf)
        out.write(tb)
        out.write(data)
        val crc = CRC32().apply { update(tb); update(data) }.value.toInt()
        out.write(ByteArray(4).also { putU32BE(it, 0, crc) })
    }

    private fun putU24LE(buf: ByteArray, o: Int, v: Int) {
        buf[o] = (v and 0xFF).toByte()
        buf[o + 1] = ((v ushr 8) and 0xFF).toByte()
        buf[o + 2] = ((v ushr 16) and 0xFF).toByte()
    }

    private fun writeU32LE(out: ByteArrayOutputStream, v: Int) {
        out.write(v and 0xFF)
        out.write((v ushr 8) and 0xFF)
        out.write((v ushr 16) and 0xFF)
        out.write((v ushr 24) and 0xFF)
    }

    private fun putU32BE(buf: ByteArray, o: Int, v: Int) {
        buf[o] = ((v ushr 24) and 0xFF).toByte()
        buf[o + 1] = ((v ushr 16) and 0xFF).toByte()
        buf[o + 2] = ((v ushr 8) and 0xFF).toByte()
        buf[o + 3] = (v and 0xFF).toByte()
    }
}
