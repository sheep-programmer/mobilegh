package com.mobilegh.data

import java.io.ByteArrayOutputStream
import java.util.zip.CRC32

internal data class WebpFrameChunk(
    val x: Int,
    val y: Int,
    val width: Int,
    val height: Int,
    val durationMs: Int,
    val disposeToBackground: Boolean,
    val noBlend: Boolean,
    val standaloneWebp: ByteArray,
)

internal data class ParsedWebpAnimation(
    val canvasWidth: Int,
    val canvasHeight: Int,
    val bgArgb: Int,
    val loopCount: Int,
    val frames: List<WebpFrameChunk>,
)

internal data class ApngFrameChunk(
    val x: Int,
    val y: Int,
    val width: Int,
    val height: Int,
    val durationMs: Int,
    /** 0 = NONE, 1 = BACKGROUND, 2 = PREVIOUS */
    val disposeOp: Int,
    /** 0 = SOURCE (overwrite), 1 = OVER (alpha blend) */
    val blendOp: Int,
    val standalonePng: ByteArray,
)

internal data class ParsedApngAnimation(
    val canvasWidth: Int,
    val canvasHeight: Int,
    val loopCount: Int,
    val frames: List<ApngFrameChunk>,
)

internal data class GifFrameData(
    val argb: IntArray,
    val delayMs: Int,
)

/**
 * 纯 Kotlin 动图容器解复用（Animated WebP / APNG）与 GIF89a 编码器。
 *
 * 用于把手机系统相册/聊天软件无法直接播放动画的动图格式（如动图 WebP、APNG）
 * 保留全部帧与帧间隔转码为通用 GIF89a，让保存到相册后的动图继续流畅播放。
 */
internal object AnimatedImageFormats {
    private val PNG_SIG = byteArrayOf(
        0x89.toByte(), 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a,
    )

    /** 顺序跳过色表、扩展块和图像子块，只在第一帧完整时复制一次。 */
    class GifPreview {
        private var offset = 0
        private var inBlocks = false
        private var image = false
        private var hasData = false

        private fun paletteSize(flags: Int) = if (flags and 0x80 == 0) 0 else 6 shl (flags and 7)

        fun read(bytes: ByteArray, length: Int): ByteArray? {
            if (length !in 13..bytes.size || offset < 0) return null
            if (offset == 0) {
                val header = String(bytes, 0, 6, Charsets.US_ASCII)
                if (header != "GIF89a" && header != "GIF87a") return null
                val area = readU16LE(bytes, 6).toLong() * readU16LE(bytes, 8)
                if (area !in 1..16L * 1024 * 1024) return null
                offset = 13 + paletteSize(bytes[10].toInt())
            }
            while (offset < length) {
                val tag = bytes[offset].toInt() and 255
                if (inBlocks) {
                    offset += tag + 1
                    if (image && tag > 0) hasData = true
                    if (tag == 0) {
                        if (image) {
                            if (!hasData) {
                                offset = -1
                                return null
                            }
                            val frame = bytes.copyOf(offset + 1)
                            frame[offset] = 0x3b
                            offset = -1
                            return frame
                        }
                        inBlocks = false
                    }
                    continue
                }
                when (tag) {
                    0x21 -> offset += 2 // 扩展标识和类型
                    0x2c -> {
                        if (length - offset < 10) return null
                        if (readU16LE(bytes, offset + 1) != 0 || readU16LE(bytes, offset + 3) != 0 ||
                            readU16LE(bytes, offset + 5) != readU16LE(bytes, 6) ||
                            readU16LE(bytes, offset + 7) != readU16LE(bytes, 8)) return null
                        offset += 11 + paletteSize(bytes[offset + 9].toInt())
                        image = true
                    }
                    else -> return null
                }
                inBlocks = true
            }
            return null
        }
    }

    /** 只在首帧覆盖整个画布时预览，避免把局部增量帧拉伸成整图。 */
    fun firstWebpFrame(prefix: ByteArray, length: Int = prefix.size): ByteArray? {
        if (length !in 30..prefix.size || !ImageContent.isAnimatedWebp(prefix)) return null
        if (String(prefix, 12, 4, Charsets.US_ASCII) != "VP8X" || readU32LE(prefix, 16) != 10) return null
        val w = readU24LE(prefix, 24) + 1
        val h = readU24LE(prefix, 27) + 1
        if (w.toLong() * h > 16L * 1024 * 1024) return null
        var pos = 30
        while (pos <= length - 8) {
            val size = readU32LE(prefix, pos + 4)
            val start = pos + 8
            if (size < 0 || size > length - start) return null
            if (String(prefix, pos, 4, Charsets.US_ASCII) == "ANMF") {
                if (size < 24 || readU24LE(prefix, start) != 0 || readU24LE(prefix, start + 3) != 0 ||
                    readU24LE(prefix, start + 6) + 1 != w || readU24LE(prefix, start + 9) + 1 != h) return null
                return buildStandaloneWebpFrame(prefix, start + 16, start + size, w, h)
            }
            pos = start + size + (size and 1)
        }
        return null
    }

    fun parseAnimatedWebp(bytes: ByteArray): ParsedWebpAnimation? {
        if (bytes.size < 20 || ImageContent.mimeOf("", bytes) != "image/webp") return null
        var canvasW = 0
        var canvasH = 0
        var bgArgb = 0
        var loopCount = 0
        var hasAnim = false
        val frames = ArrayList<WebpFrameChunk>()

        var pos = 12
        while (pos + 8 <= bytes.size) {
            val fourCc = String(bytes, pos, 4, Charsets.ISO_8859_1)
            val size = readU32LE(bytes, pos + 4)
            if (size < 0) break
            val dataStart = pos + 8
            if (size > bytes.size - dataStart) break
            val dataEnd = dataStart + size

            when (fourCc) {
                "VP8X" -> if (size >= 10) {
                    canvasW = readU24LE(bytes, dataStart + 4) + 1
                    canvasH = readU24LE(bytes, dataStart + 7) + 1
                }
                "ANIM" -> if (size >= 6) {
                    hasAnim = true
                    val b = bytes[dataStart].toInt() and 0xFF
                    val g = bytes[dataStart + 1].toInt() and 0xFF
                    val r = bytes[dataStart + 2].toInt() and 0xFF
                    val a = bytes[dataStart + 3].toInt() and 0xFF
                    bgArgb = (a shl 24) or (r shl 16) or (g shl 8) or b
                    loopCount = readU16LE(bytes, dataStart + 4)
                }
                "ANMF" -> if (size > 16) {
                    val x = readU24LE(bytes, dataStart) * 2
                    val y = readU24LE(bytes, dataStart + 3) * 2
                    val w = readU24LE(bytes, dataStart + 6) + 1
                    val h = readU24LE(bytes, dataStart + 9) + 1
                    val rawDuration = readU24LE(bytes, dataStart + 12)
                    val duration = normalizeFrameDelayMs(rawDuration)
                    val flags = bytes[dataStart + 15].toInt() and 0xFF
                    val dispose = (flags and 0x01) != 0
                    val noBlend = (flags and 0x02) != 0
                    val standalone = buildStandaloneWebpFrame(bytes, dataStart + 16, dataEnd, w, h)
                    if (standalone != null) {
                        frames += WebpFrameChunk(x, y, w, h, duration, dispose, noBlend, standalone)
                    }
                }
            }
            val padded = size.toLong() + (size and 1)
            val next = dataStart.toLong() + padded
            if (next <= pos || next > bytes.size) break
            pos = next.toInt()
        }

        if (!hasAnim || frames.size < 2) return null
        if (canvasW <= 0) canvasW = frames.maxOf { it.x + it.width }
        if (canvasH <= 0) canvasH = frames.maxOf { it.y + it.height }
        if (canvasW <= 0 || canvasH <= 0) return null
        return ParsedWebpAnimation(canvasW, canvasH, bgArgb, loopCount, frames)
    }

    private fun buildStandaloneWebpFrame(
        src: ByteArray,
        start: Int,
        end: Int,
        width: Int,
        height: Int,
    ): ByteArray? {
        var alphStart = -1
        var alphTotalLen = 0
        var imageStart = -1
        var imageTotalLen = 0
        var isLossless = false

        var pos = start
        while (pos + 8 <= end) {
            val fourCc = String(src, pos, 4, Charsets.ISO_8859_1)
            val size = readU32LE(src, pos + 4)
            if (size < 0) break
            if (size > end - pos - 8) return null
            val chunkEnd = pos + 8 + size + (size and 1)
            val totalLen = minOf(chunkEnd, end) - pos
            when (fourCc) {
                "ALPH" -> {
                    alphStart = pos
                    alphTotalLen = totalLen
                }
                "VP8 " -> {
                    imageStart = pos
                    imageTotalLen = totalLen
                    isLossless = false
                }
                "VP8L" -> {
                    imageStart = pos
                    imageTotalLen = totalLen
                    isLossless = true
                }
            }
            if (chunkEnd <= pos) break
            pos = chunkEnd
        }

        if (imageStart < 0 || imageTotalLen <= 8) return null
        val out = ByteArrayOutputStream(imageTotalLen + alphTotalLen + 32)
        val needVp8x = alphStart >= 0 && !isLossless
        val vp8xLen = if (needVp8x) 18 else 0
        val riffPayloadSize = 4 + vp8xLen + (if (needVp8x) alphTotalLen else 0) + imageTotalLen

        out.write("RIFF".toByteArray(Charsets.ISO_8859_1))
        writeU32LE(out, riffPayloadSize)
        out.write("WEBP".toByteArray(Charsets.ISO_8859_1))

        if (needVp8x) {
            out.write("VP8X".toByteArray(Charsets.ISO_8859_1))
            writeU32LE(out, 10)
            out.write(0x10) // Alpha flag
            out.write(0); out.write(0); out.write(0)
            writeU24LE(out, (width - 1).coerceAtLeast(0))
            writeU24LE(out, (height - 1).coerceAtLeast(0))
            out.write(src, alphStart, alphTotalLen)
            if (alphTotalLen and 1 != 0) out.write(0)
        }
        out.write(src, imageStart, imageTotalLen)
        if (imageTotalLen and 1 != 0) out.write(0)

        val result = out.toByteArray()
        // 回填准确的 RIFF 长度（总长 - 8）
        val riffSize = result.size - 8
        result[4] = (riffSize and 0xFF).toByte()
        result[5] = ((riffSize ushr 8) and 0xFF).toByte()
        result[6] = ((riffSize ushr 16) and 0xFF).toByte()
        result[7] = ((riffSize ushr 24) and 0xFF).toByte()
        return result
    }

    fun parseAnimatedPng(bytes: ByteArray): ParsedApngAnimation? {
        if (bytes.size < 33 || ImageContent.mimeOf("", bytes) != "image/png") return null

        var canvasW = 0
        var canvasH = 0
        var ihdrTail: ByteArray? = null // 5 bytes: bitDepth, colorType, compression, filter, interlace
        val sharedChunks = ArrayList<Pair<String, ByteArray>>()
        var loopCount = 0
        var hasActl = false

        data class PendingFrame(
            val x: Int,
            val y: Int,
            val w: Int,
            val h: Int,
            val durationMs: Int,
            val disposeOp: Int,
            val blendOp: Int,
            val idats: MutableList<ByteArray> = ArrayList(),
        )

        val pending = ArrayList<PendingFrame>()
        var current: PendingFrame? = null
        var seenIdat = false

        var pos = 8
        while (pos + 12 <= bytes.size) {
            val length = readU32BE(bytes, pos)
            if (length < 0) break
            val type = String(bytes, pos + 4, 4, Charsets.ISO_8859_1)
            val dataStart = pos + 8
            val dataEnd = dataStart + length
            if (dataEnd + 4 > bytes.size) break

            when (type) {
                "IHDR" -> if (length >= 13) {
                    canvasW = readU32BE(bytes, dataStart)
                    canvasH = readU32BE(bytes, dataStart + 4)
                    ihdrTail = bytes.copyOfRange(dataStart + 8, dataStart + 13)
                }
                "PLTE", "tRNS" -> {
                    sharedChunks += type to bytes.copyOfRange(dataStart, dataEnd)
                }
                "acTL" -> if (length >= 8) {
                    val numFrames = readU32BE(bytes, dataStart)
                    loopCount = readU32BE(bytes, dataStart + 4)
                    hasActl = numFrames > 1
                }
                "fcTL" -> if (length >= 26) {
                    val w = readU32BE(bytes, dataStart + 4)
                    val h = readU32BE(bytes, dataStart + 8)
                    val x = readU32BE(bytes, dataStart + 12)
                    val y = readU32BE(bytes, dataStart + 16)
                    val delayNum = readU16BE(bytes, dataStart + 20)
                    val delayDen = readU16BE(bytes, dataStart + 22).let { if (it == 0) 100 else it }
                    val disposeOp = bytes[dataStart + 24].toInt() and 0xFF
                    val blendOp = bytes[dataStart + 25].toInt() and 0xFF
                    val ms = normalizeFrameDelayMs((delayNum * 1000) / delayDen)
                    val frame = PendingFrame(x, y, w, h, ms, disposeOp, blendOp)
                    pending += frame
                    current = frame
                }
                "IDAT" -> {
                    seenIdat = true
                    // 仅当首个 fcTL 出现在 IDAT 之前时，IDAT 才是第 0 帧的动画数据
                    current?.idats?.add(bytes.copyOfRange(dataStart, dataEnd))
                }
                "fdAT" -> if (length > 4) {
                    // 去掉前 4 字节 sequence_number，其余即标准 IDAT 载荷
                    current?.idats?.add(bytes.copyOfRange(dataStart + 4, dataEnd))
                }
                "IEND" -> break
            }
            pos = dataEnd + 4
        }

        val tail = ihdrTail ?: return null
        if (!hasActl || !seenIdat || canvasW <= 0 || canvasH <= 0) return null
        val frames = pending.mapNotNull { f ->
            if (f.idats.isEmpty() || f.w <= 0 || f.h <= 0) return@mapNotNull null
            val png = buildStandalonePngFrame(f.w, f.h, tail, sharedChunks, f.idats)
            ApngFrameChunk(f.x, f.y, f.w, f.h, f.durationMs, f.disposeOp, f.blendOp, png)
        }
        if (frames.size < 2) return null
        return ParsedApngAnimation(canvasW, canvasH, loopCount, frames)
    }

    private fun buildStandalonePngFrame(
        width: Int,
        height: Int,
        ihdrTail: ByteArray,
        sharedChunks: List<Pair<String, ByteArray>>,
        idats: List<ByteArray>,
    ): ByteArray {
        val out = ByteArrayOutputStream(idats.sumOf { it.size + 12 } + 128)
        out.write(PNG_SIG)
        val ihdr = ByteArray(13)
        putU32BE(ihdr, 0, width)
        putU32BE(ihdr, 4, height)
        System.arraycopy(ihdrTail, 0, ihdr, 8, 5)
        writePngChunk(out, "IHDR", ihdr)
        for ((type, data) in sharedChunks) {
            writePngChunk(out, type, data)
        }
        for (idat in idats) {
            writePngChunk(out, "IDAT", idat)
        }
        writePngChunk(out, "IEND", ByteArray(0))
        return out.toByteArray()
    }

    private fun writePngChunk(out: ByteArrayOutputStream, type: String, data: ByteArray) {
        val typeBytes = type.toByteArray(Charsets.ISO_8859_1)
        writeU32BE(out, data.size)
        out.write(typeBytes)
        if (data.isNotEmpty()) out.write(data)
        val crc = CRC32()
        crc.update(typeBytes)
        if (data.isNotEmpty()) crc.update(data)
        writeU32BE(out, crc.value.toInt())
    }

    private fun normalizeFrameDelayMs(rawMs: Int): Int =
        if (rawMs < 20) 100 else rawMs.coerceAtMost(60_000)

    /**
     * 将多帧 ARGB 图像序列编码为标准 GIF89a（带 NETSCAPE2.0 循环扩展与自适应中位切分 256 色调色板）。
     */
    fun encodeGif89a(
        width: Int,
        height: Int,
        frames: List<GifFrameData>,
        loopCount: Int = 0,
    ): ByteArray {
        require(width in 1..65535 && height in 1..65535) { "Invalid GIF dimensions: ${width}x$height" }
        require(frames.isNotEmpty()) { "GIF requires at least one frame" }

        val out = ByteArrayOutputStream(width * height * minOf(frames.size, 8) / 2 + 1024)
        // 1. Header: GIF89a
        out.write("GIF89a".toByteArray(Charsets.ISO_8859_1))

        // 2. Logical Screen Descriptor (no global color table; each frame carries a tailored 256-color local table)
        writeU16LE(out, width)
        writeU16LE(out, height)
        out.write(0x70) // 8-bit color resolution, no global color table
        out.write(0) // background color index
        out.write(0) // pixel aspect ratio

        // 3. NETSCAPE2.0 Application Extension (enables looping in every Android gallery & chat app)
        if (frames.size > 1) {
            out.write(0x21)
            out.write(0xFF)
            out.write(11)
            out.write("NETSCAPE2.0".toByteArray(Charsets.ISO_8859_1))
            out.write(3)
            out.write(1)
            writeU16LE(out, loopCount.coerceIn(0, 65535))
            out.write(0)
        }

        // Reusable 5-bit RGB lookup table (32 * 32 * 32 = 32768)
        val lut = IntArray(32768)
        val indices = ByteArray(width * height)

        for (frame in frames) {
            val quantized = quantizeFrame(frame.argb, lut, indices)
            val delayCs = (frame.delayMs / 10).coerceIn(2, 65535)

            // Graphic Control Extension
            out.write(0x21)
            out.write(0xF9)
            out.write(4)
            // disposal = 2 (restore to background) when frame has transparency, else 1 (do not dispose)
            val packed = if (quantized.hasTransparency) 0x09 else 0x04
            out.write(packed)
            writeU16LE(out, delayCs)
            out.write(if (quantized.hasTransparency) TRANSPARENT_INDEX else 0)
            out.write(0)

            // Image Descriptor
            out.write(0x2C)
            writeU16LE(out, 0)
            writeU16LE(out, 0)
            writeU16LE(out, width)
            writeU16LE(out, height)
            out.write(0x87) // Local Color Table present, size = 2^(7+1) = 256 entries

            // Local Color Table (256 * 3 bytes)
            out.write(quantized.palette)

            // LZW-compressed pixel indices (minCodeSize = 8)
            encodeLzw(out, indices, minCodeSize = 8)
        }

        // Trailer
        out.write(0x3B)
        return out.toByteArray()
    }

    private const val TRANSPARENT_INDEX = 255

    private class QuantizedFrame(
        val palette: ByteArray,
        val hasTransparency: Boolean,
    )

    /**
     * 基于 5-bit RGB 直方图的中位切分调色板量化：
     * - 最多生成 255 种自适应颜色（索引 255 预留给透明像素）
     * - 通过 32768 项查表实现 O(1) 像素映射，兼顾画质与移动端编码速度
     */
    private fun quantizeFrame(argb: IntArray, lut: IntArray, outIndices: ByteArray): QuantizedFrame {
        val hist = IntArray(32768)
        var hasTransparency = false
        for (px in argb) {
            if ((px ushr 24) < 128) {
                hasTransparency = true
            } else {
                val r = (px ushr 19) and 0x1F
                val g = (px ushr 11) and 0x1F
                val b = (px ushr 3) and 0x1F
                hist[(r shl 10) or (g shl 5) or b]++
            }
        }

        val activeBins = IntArray(32768)
        var binCount = 0
        for (i in hist.indices) {
            if (hist[i] > 0) activeBins[binCount++] = i
        }

        val maxColors = if (hasTransparency) 255 else 256
        val palette = ByteArray(256 * 3)

        if (binCount == 0) {
            // 全透明帧
            outIndices.fill(TRANSPARENT_INDEX.toByte())
            return QuantizedFrame(palette, true)
        }

        class ColorBox(val start: Int, val end: Int) {
            var rMin = 31; var rMax = 0
            var gMin = 31; var gMax = 0
            var bMin = 31; var bMax = 0
            var totalCount = 0

            init {
                for (i in start until end) {
                    val key = activeBins[i]
                    val r = (key ushr 10) and 0x1F
                    val g = (key ushr 5) and 0x1F
                    val b = key and 0x1F
                    if (r < rMin) rMin = r; if (r > rMax) rMax = r
                    if (g < gMin) gMin = g; if (g > gMax) gMax = g
                    if (b < bMin) bMin = b; if (b > bMax) bMax = b
                    totalCount += hist[key]
                }
            }

            fun longestAxis(): Int {
                val dr = rMax - rMin
                val dg = gMax - gMin
                val db = bMax - bMin
                return when {
                    dg >= dr && dg >= db -> 1
                    dr >= db -> 0
                    else -> 2
                }
            }

            fun volumeScore(): Int = maxOf(rMax - rMin, gMax - gMin, bMax - bMin) * (if (end - start > 1) 1 else 0)
        }

        val boxes = ArrayList<ColorBox>(maxColors)
        boxes += ColorBox(0, binCount)

        while (boxes.size < maxColors) {
            var bestIdx = -1
            var bestScore = 0
            for (i in boxes.indices) {
                val box = boxes[i]
                if (box.end - box.start <= 1) continue
                val score = box.volumeScore()
                if (score > bestScore) {
                    bestScore = score
                    bestIdx = i
                }
            }
            if (bestIdx < 0) break
            val box = boxes.removeAt(bestIdx)
            val axis = box.longestAxis()
            // 按主轴计数排序（桶范围 0..31，线性计数排序极快）
            val axisCounts = IntArray(32)
            for (i in box.start until box.end) {
                val key = activeBins[i]
                val v = when (axis) {
                    0 -> (key ushr 10) and 0x1F
                    1 -> (key ushr 5) and 0x1F
                    else -> key and 0x1F
                }
                axisCounts[v]++
            }
            val offsets = IntArray(32)
            var run = box.start
            for (v in 0 until 32) {
                offsets[v] = run
                run += axisCounts[v]
            }
            val temp = IntArray(box.end - box.start)
            val cursor = offsets.copyOf()
            for (i in box.start until box.end) {
                val key = activeBins[i]
                val v = when (axis) {
                    0 -> (key ushr 10) and 0x1F
                    1 -> (key ushr 5) and 0x1F
                    else -> key and 0x1F
                }
                temp[cursor[v]++ - box.start] = key
            }
            System.arraycopy(temp, 0, activeBins, box.start, temp.size)

            val half = box.totalCount / 2
            var acc = 0
            var split = box.start + 1
            for (i in box.start until box.end - 1) {
                acc += hist[activeBins[i]]
                split = i + 1
                if (acc >= half) break
            }
            boxes += ColorBox(box.start, split)
            boxes += ColorBox(split, box.end)
        }

        for (paletteIdx in boxes.indices) {
            val box = boxes[paletteIdx]
            var rSum = 0L; var gSum = 0L; var bSum = 0L; var wSum = 0L
            for (i in box.start until box.end) {
                val key = activeBins[i]
                val w = hist[key].toLong()
                rSum += (((key ushr 10) and 0x1F) * 255 / 31) * w
                gSum += (((key ushr 5) and 0x1F) * 255 / 31) * w
                bSum += ((key and 0x1F) * 255 / 31) * w
                wSum += w
                lut[key] = paletteIdx
            }
            val denom = wSum.coerceAtLeast(1L)
            palette[paletteIdx * 3] = (rSum / denom).toInt().coerceIn(0, 255).toByte()
            palette[paletteIdx * 3 + 1] = (gSum / denom).toInt().coerceIn(0, 255).toByte()
            palette[paletteIdx * 3 + 2] = (bSum / denom).toInt().coerceIn(0, 255).toByte()
        }

        for (i in argb.indices) {
            val px = argb[i]
            if ((px ushr 24) < 128) {
                outIndices[i] = TRANSPARENT_INDEX.toByte()
            } else {
                val r = (px ushr 19) and 0x1F
                val g = (px ushr 11) and 0x1F
                val b = (px ushr 3) and 0x1F
                outIndices[i] = lut[(r shl 10) or (g shl 5) or b].toByte()
            }
        }
        return QuantizedFrame(palette, hasTransparency)
    }

    /** 标准 GIF89a 可变长 LZW 压缩（9..12 bit，表满自动发 Clear Code 重置）。 */
    private fun encodeLzw(out: ByteArrayOutputStream, pixels: ByteArray, minCodeSize: Int) {
        out.write(minCodeSize)
        val clearCode = 1 shl minCodeSize
        val eoiCode = clearCode + 1

        // 开放寻址哈希表（5003 槽），零对象分配
        val tableSize = 5003
        val keys = IntArray(tableSize) { -1 }
        val values = IntArray(tableSize)

        var codeSize = minCodeSize + 1
        var nextCode = eoiCode + 1
        var maxCode = (1 shl codeSize) - 1

        val subBlock = ByteArray(255)
        var subLen = 0
        var bitBuf = 0
        var bitCount = 0

        fun flushSubBlock() {
            if (subLen > 0) {
                out.write(subLen)
                out.write(subBlock, 0, subLen)
                subLen = 0
            }
        }

        fun writeCode(code: Int) {
            bitBuf = bitBuf or (code shl bitCount)
            bitCount += codeSize
            while (bitCount >= 8) {
                subBlock[subLen++] = (bitBuf and 0xFF).toByte()
                if (subLen == 255) flushSubBlock()
                bitBuf = bitBuf ushr 8
                bitCount -= 8
            }
        }

        fun resetTable() {
            keys.fill(-1)
            nextCode = eoiCode + 1
            codeSize = minCodeSize + 1
            maxCode = (1 shl codeSize) - 1
        }

        writeCode(clearCode)
        if (pixels.isEmpty()) {
            writeCode(eoiCode)
        } else {
            var prefix = pixels[0].toInt() and 0xFF
            for (i in 1 until pixels.size) {
                val c = pixels[i].toInt() and 0xFF
                val composite = (prefix shl 8) or c
                var slot = (composite * 2654435761L).toInt().ushr(1) % tableSize
                var found = -1
                while (keys[slot] != -1) {
                    if (keys[slot] == composite) {
                        found = values[slot]
                        break
                    }
                    slot++
                    if (slot == tableSize) slot = 0
                }
                if (found != -1) {
                    prefix = found
                } else {
                    writeCode(prefix)
                    if (nextCode <= 4095) {
                        keys[slot] = composite
                        values[slot] = nextCode++
                        if (nextCode - 1 > maxCode && codeSize < 12) {
                            codeSize++
                            maxCode = (1 shl codeSize) - 1
                        }
                    } else {
                        writeCode(clearCode)
                        resetTable()
                    }
                    prefix = c
                }
            }
            writeCode(prefix)
            writeCode(eoiCode)
        }

        if (bitCount > 0) {
            subBlock[subLen++] = (bitBuf and 0xFF).toByte()
        }
        flushSubBlock()
        out.write(0) // Block Terminator
    }

    private fun readU16LE(b: ByteArray, o: Int): Int =
        (b[o].toInt() and 0xFF) or ((b[o + 1].toInt() and 0xFF) shl 8)

    private fun readU24LE(b: ByteArray, o: Int): Int =
        (b[o].toInt() and 0xFF) or
            ((b[o + 1].toInt() and 0xFF) shl 8) or
            ((b[o + 2].toInt() and 0xFF) shl 16)

    private fun readU32LE(b: ByteArray, o: Int): Int =
        (b[o].toInt() and 0xFF) or
            ((b[o + 1].toInt() and 0xFF) shl 8) or
            ((b[o + 2].toInt() and 0xFF) shl 16) or
            ((b[o + 3].toInt() and 0xFF) shl 24)

    private fun readU16BE(b: ByteArray, o: Int): Int =
        ((b[o].toInt() and 0xFF) shl 8) or (b[o + 1].toInt() and 0xFF)

    private fun readU32BE(b: ByteArray, o: Int): Int =
        ((b[o].toInt() and 0xFF) shl 24) or
            ((b[o + 1].toInt() and 0xFF) shl 16) or
            ((b[o + 2].toInt() and 0xFF) shl 8) or
            (b[o + 3].toInt() and 0xFF)

    private fun writeU16LE(out: ByteArrayOutputStream, v: Int) {
        out.write(v and 0xFF)
        out.write((v ushr 8) and 0xFF)
    }

    private fun writeU24LE(out: ByteArrayOutputStream, v: Int) {
        out.write(v and 0xFF)
        out.write((v ushr 8) and 0xFF)
        out.write((v ushr 16) and 0xFF)
    }

    private fun writeU32LE(out: ByteArrayOutputStream, v: Int) {
        out.write(v and 0xFF)
        out.write((v ushr 8) and 0xFF)
        out.write((v ushr 16) and 0xFF)
        out.write((v ushr 24) and 0xFF)
    }

    private fun writeU32BE(out: ByteArrayOutputStream, v: Int) {
        out.write((v ushr 24) and 0xFF)
        out.write((v ushr 16) and 0xFF)
        out.write((v ushr 8) and 0xFF)
        out.write(v and 0xFF)
    }

    private fun putU32BE(buf: ByteArray, o: Int, v: Int) {
        buf[o] = ((v ushr 24) and 0xFF).toByte()
        buf[o + 1] = ((v ushr 16) and 0xFF).toByte()
        buf[o + 2] = ((v ushr 8) and 0xFF).toByte()
        buf[o + 3] = (v and 0xFF).toByte()
    }
}
