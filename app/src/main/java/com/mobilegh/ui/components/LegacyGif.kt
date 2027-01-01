@file:Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")

package com.mobilegh.ui.components

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Movie
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.drawable.Animatable
import android.graphics.drawable.Drawable
import android.os.SystemClock
import java.io.File

/** GIF playback on Android 8, which has no ImageDecoder. */
internal class LegacyGif private constructor(private val movie: Movie) : Drawable(), Animatable {
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private var since = 0L
    private var elapsed = 0L
    private var active = false
    private val tick = Runnable { invalidateSelf() }

    override fun getIntrinsicWidth() = movie.width()
    override fun getIntrinsicHeight() = movie.height()
    override fun isRunning() = active
    override fun start() {
        if (active) return
        active = true
        since = SystemClock.uptimeMillis() - elapsed
        invalidateSelf()
    }

    override fun stop() {
        active = false
        unscheduleSelf(tick)
    }

    override fun draw(canvas: Canvas) {
        val now = SystemClock.uptimeMillis()
        if (active) elapsed = (now - since) % movie.duration()
        movie.setTime(elapsed.toInt())
        val saved = canvas.save()
        canvas.translate(bounds.left.toFloat(), bounds.top.toFloat())
        canvas.scale(bounds.width().toFloat() / intrinsicWidth, bounds.height().toFloat() / intrinsicHeight)
        movie.draw(canvas, 0f, 0f, paint)
        canvas.restoreToCount(saved)
        if (active) scheduleSelf(tick, now + 32)
    }

    override fun setAlpha(alpha: Int) { paint.alpha = alpha }
    override fun setColorFilter(filter: ColorFilter?) { paint.colorFilter = filter }
    override fun getOpacity() = PixelFormat.TRANSLUCENT

    companion object {
        fun decode(data: ByteArray): LegacyGif? = decode { Movie.decodeByteArray(data, 0, data.size) }
        fun decode(file: File): LegacyGif? = decode { Movie.decodeFile(file.path) }
        private inline fun decode(loader: () -> Movie?): LegacyGif? = try {
            loader()?.takeIf { it.width() > 0 && it.height() > 0 && it.duration() > 0 }?.let(::LegacyGif)
        } catch (_: OutOfMemoryError) {
            null
        } catch (_: Exception) {
            null
        }
    }
}
