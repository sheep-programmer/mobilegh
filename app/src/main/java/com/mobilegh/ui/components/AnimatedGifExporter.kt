package com.mobilegh.ui.components

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import com.mobilegh.data.AnimatedImageFormats
import com.mobilegh.data.AppLog
import com.mobilegh.data.GifFrameData
import com.mobilegh.data.ImageContent

internal data class ExportedImage(
    val bytes: ByteArray,
    val mime: String,
    val convertedToGif: Boolean = false,
)

/**
 * 将相册兼容性不佳的动图格式（动图 WebP、APNG）无损解帧并转码为通用 GIF89a，
 * 避免在 ColorOS / MIUI / 微信 / QQ 等系统相册与社交应用中变成静态首帧图。
 * 原生 GIF 直接原样保存，不做二次压缩。
 */
internal object AnimatedGifExporter {
    private const val MAX_OUTPUT_EDGE = 720
    private const val MAX_FRAMES = 240

    fun prepareForGallery(bytes: ByteArray, mime: String?): ExportedImage {
        val actualMime = ImageContent.mimeOf("", bytes) ?: mime ?: "image/png"
        if (actualMime == "image/gif") {
            return ExportedImage(bytes, "image/gif", convertedToGif = false)
        }
        val gifBytes = try {
            when {
                actualMime == "image/webp" && ImageContent.isAnimatedWebp(bytes) -> convertWebpToGif(bytes)
                actualMime == "image/png" && ImageContent.isAnimatedPng(bytes) -> convertApngToGif(bytes)
                else -> null
            }
        } catch (e: OutOfMemoryError) {
            AppLog.warn("image", "Animated image GIF conversion OOM", e)
            null
        } catch (e: Exception) {
            AppLog.warn("image", "Animated image GIF conversion failed", e)
            null
        }
        return if (gifBytes != null) {
            ExportedImage(gifBytes, "image/gif", convertedToGif = true)
        } else {
            ExportedImage(bytes, actualMime, convertedToGif = false)
        }
    }

    private fun outputDimensions(width: Int, height: Int): Pair<Int, Int> {
        val longest = maxOf(width, height)
        if (longest <= MAX_OUTPUT_EDGE) return width to height
        val scale = MAX_OUTPUT_EDGE.toFloat() / longest.toFloat()
        return (width * scale).toInt().coerceAtLeast(1) to (height * scale).toInt().coerceAtLeast(1)
    }

    private fun frameStride(totalFrames: Int): Int =
        if (totalFrames <= MAX_FRAMES) 1 else (totalFrames + MAX_FRAMES - 1) / MAX_FRAMES

    private fun convertWebpToGif(bytes: ByteArray): ByteArray? {
        val anim = AnimatedImageFormats.parseAnimatedWebp(bytes) ?: return null
        val (outW, outH) = outputDimensions(anim.canvasWidth, anim.canvasHeight)
        val stride = frameStride(anim.frames.size)

        val canvasBitmap = Bitmap.createBitmap(anim.canvasWidth, anim.canvasHeight, Bitmap.Config.ARGB_8888)
        val scaledBitmap = if (outW != anim.canvasWidth || outH != anim.canvasHeight) {
            Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
        } else null
        try {
            val canvas = Canvas(canvasBitmap)
            val scaledCanvas = scaledBitmap?.let(::Canvas)
            val clearPaint = Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR) }
            val replacePaint = Paint().apply {
                xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC)
                color = anim.bgArgb
            }
            val drawPaint = Paint(Paint.FILTER_BITMAP_FLAG)
            val srcRect = Rect(0, 0, anim.canvasWidth, anim.canvasHeight)
            val dstRect = Rect(0, 0, outW, outH)

            val gifFrames = ArrayList<GifFrameData>(minOf(anim.frames.size, MAX_FRAMES))
            var pendingDelay = 0

            anim.frames.forEachIndexed { idx, frame ->
                val frameBmp = BitmapFactory.decodeByteArray(
                    frame.standaloneWebp,
                    0,
                    frame.standaloneWebp.size,
                ) ?: return null
                try {
                    if (frame.noBlend) {
                        canvas.drawRect(
                            frame.x.toFloat(),
                            frame.y.toFloat(),
                            (frame.x + frame.width).toFloat(),
                            (frame.y + frame.height).toFloat(),
                            clearPaint,
                        )
                    }
                    canvas.drawBitmap(frameBmp, frame.x.toFloat(), frame.y.toFloat(), null)
                } finally {
                    frameBmp.recycle()
                }

                pendingDelay += frame.durationMs
                val keep = idx % stride == 0 || idx == anim.frames.lastIndex
                if (keep) {
                    val pixels = IntArray(outW * outH)
                    if (scaledBitmap != null && scaledCanvas != null) {
                        scaledCanvas.drawColor(0, PorterDuff.Mode.CLEAR)
                        scaledCanvas.drawBitmap(canvasBitmap, srcRect, dstRect, drawPaint)
                        scaledBitmap.getPixels(pixels, 0, outW, 0, 0, outW, outH)
                    } else {
                        canvasBitmap.getPixels(pixels, 0, outW, 0, 0, outW, outH)
                    }
                    gifFrames += GifFrameData(pixels, pendingDelay)
                    pendingDelay = 0
                }

                if (frame.disposeToBackground) {
                    canvas.drawRect(
                        frame.x.toFloat(),
                        frame.y.toFloat(),
                        (frame.x + frame.width).toFloat(),
                        (frame.y + frame.height).toFloat(),
                        replacePaint,
                    )
                }
            }

            if (gifFrames.size < 2) return null
            return AnimatedImageFormats.encodeGif89a(outW, outH, gifFrames, loopCount = anim.loopCount)
        } finally {
            scaledBitmap?.recycle()
            canvasBitmap.recycle()
        }
    }

    private fun convertApngToGif(bytes: ByteArray): ByteArray? {
        val anim = AnimatedImageFormats.parseAnimatedPng(bytes) ?: return null
        val (outW, outH) = outputDimensions(anim.canvasWidth, anim.canvasHeight)
        val stride = frameStride(anim.frames.size)

        val canvasBitmap = Bitmap.createBitmap(anim.canvasWidth, anim.canvasHeight, Bitmap.Config.ARGB_8888)
        val scaledBitmap = if (outW != anim.canvasWidth || outH != anim.canvasHeight) {
            Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
        } else null
        var previousBitmap: Bitmap? = null
        try {
            val canvas = Canvas(canvasBitmap)
            val scaledCanvas = scaledBitmap?.let(::Canvas)
            val clearPaint = Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR) }
            val drawPaint = Paint(Paint.FILTER_BITMAP_FLAG)
            val srcRect = Rect(0, 0, anim.canvasWidth, anim.canvasHeight)
            val dstRect = Rect(0, 0, outW, outH)

            val gifFrames = ArrayList<GifFrameData>(minOf(anim.frames.size, MAX_FRAMES))
            var pendingDelay = 0

            anim.frames.forEachIndexed { idx, frame ->
                if (frame.disposeOp == 2) {
                    val prev = previousBitmap ?: Bitmap.createBitmap(
                        anim.canvasWidth,
                        anim.canvasHeight,
                        Bitmap.Config.ARGB_8888,
                    ).also { previousBitmap = it }
                    val prevCanvas = Canvas(prev)
                    prevCanvas.drawColor(0, PorterDuff.Mode.CLEAR)
                    prevCanvas.drawBitmap(canvasBitmap, 0f, 0f, null)
                }

                val frameBmp = BitmapFactory.decodeByteArray(
                    frame.standalonePng,
                    0,
                    frame.standalonePng.size,
                ) ?: return null
                try {
                    if (frame.blendOp == 0) {
                        canvas.drawRect(
                            frame.x.toFloat(),
                            frame.y.toFloat(),
                            (frame.x + frame.width).toFloat(),
                            (frame.y + frame.height).toFloat(),
                            clearPaint,
                        )
                    }
                    canvas.drawBitmap(frameBmp, frame.x.toFloat(), frame.y.toFloat(), null)
                } finally {
                    frameBmp.recycle()
                }

                pendingDelay += frame.durationMs
                val keep = idx % stride == 0 || idx == anim.frames.lastIndex
                if (keep) {
                    val pixels = IntArray(outW * outH)
                    if (scaledBitmap != null && scaledCanvas != null) {
                        scaledCanvas.drawColor(0, PorterDuff.Mode.CLEAR)
                        scaledCanvas.drawBitmap(canvasBitmap, srcRect, dstRect, drawPaint)
                        scaledBitmap.getPixels(pixels, 0, outW, 0, 0, outW, outH)
                    } else {
                        canvasBitmap.getPixels(pixels, 0, outW, 0, 0, outW, outH)
                    }
                    gifFrames += GifFrameData(pixels, pendingDelay)
                    pendingDelay = 0
                }

                when (frame.disposeOp) {
                    1 -> canvas.drawRect(
                        frame.x.toFloat(),
                        frame.y.toFloat(),
                        (frame.x + frame.width).toFloat(),
                        (frame.y + frame.height).toFloat(),
                        clearPaint,
                    )
                    2 -> previousBitmap?.let { prev ->
                        canvas.drawColor(0, PorterDuff.Mode.CLEAR)
                        canvas.drawBitmap(prev, 0f, 0f, null)
                    }
                }
            }

            if (gifFrames.size < 2) return null
            return AnimatedImageFormats.encodeGif89a(outW, outH, gifFrames, loopCount = anim.loopCount)
        } finally {
            previousBitmap?.recycle()
            scaledBitmap?.recycle()
            canvasBitmap.recycle()
        }
    }
}
