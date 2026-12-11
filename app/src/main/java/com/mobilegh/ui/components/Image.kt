package com.mobilegh.ui.components

import android.graphics.BitmapFactory
import android.graphics.Bitmap
import android.util.LruCache
import android.util.Xml
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.mobilegh.data.ImageFetch
import com.mobilegh.data.ImageContent
import com.mobilegh.data.Session
import com.mobilegh.ui.theme.Gh
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.xmlpull.v1.XmlPullParser

/** One successful, explicit README refresh. Images are refreshed only as they become visible. */
internal class ReadmeImageRefresh {
    private val generation = Session.generation
    private val account = Session.login
    private val id = nextId.incrementAndGet()
    private val versions = HashMap<String, ImageFetch.Version>()

    fun version(url: String): ImageFetch.Version? {
        if (generation != Session.generation || account != Session.login) return null
        val target = ImageFetch.normalize(url)
        return synchronized(versions) {
            versions[target] ?: ImageFetch.beginReadmeRefresh(target, generation, account, id)?.also { versions[target] = it }
        }
    }

    private companion object {
        val nextId = AtomicLong()
    }
}

internal val LocalReadmeImageRefresh = staticCompositionLocalOf<ReadmeImageRefresh?> { null }

/** 极简图片加载器：内存 LRU + 磁盘缓存 + 按显示尺寸采样解码。替代 Coil/Glide 以保持轻量。 */
object Images {
    private val mem = object : LruCache<String, ImageBitmap>((Runtime.getRuntime().maxMemory() / 1024 / 8).toInt()) {
        override fun sizeOf(key: String, value: ImageBitmap) = value.width * value.height * 4 / 1024
    }

    /** 解码尺寸以 [MEM_KEY] 区分；同一地址的小图和大图各留一份，各自命中 */
    private const val MEM_KEY = "%s#%d"

    private val ladder = intArrayOf(64, 128, 256, 512, 1024, 2048)

    private data class DecodeKey(val version: ImageFetch.Version, val maxDim: Int)
    private data class Decoded(val bitmap: ImageBitmap?)

    /** Different refreshes must never wait for an older decode at the same URL and size. */
    private val decoding = HashMap<DecodeKey, CompletableDeferred<Decoded?>>()
    private val visibleLoads = Semaphore(6)

    /** Includes the last good bitmap while a same-URL refresh is still being downloaded or decoded. */
    fun cached(url: String, maxDim: Int = 2048): ImageBitmap? {
        val version = ImageFetch.version(url)
        return version.ifCurrent { cachedByKey(version.key, maxDim) }
    }

    private fun cachedByKey(raw: String, maxDim: Int): ImageBitmap? {
        // 精确尺寸的条目直接可用，即使原图本身就比 maxDim 小
        mem.get(MEM_KEY.format(raw, maxDim))?.let { return it }
        for (dim in ladder) {
            if (dim <= maxDim) continue
            val bmp = mem.get(MEM_KEY.format(raw, dim)) ?: continue
            if (bmp.width.coerceAtLeast(bmp.height) >= maxDim) return bmp
        }
        return null
    }

    suspend fun load(url: String, maxDim: Int = 2048, force: Boolean = false): ImageBitmap? =
        load(ImageFetch.version(url), maxDim, force)

    internal suspend fun refreshReadme(url: String, maxDim: Int, refresh: ReadmeImageRefresh): ImageBitmap? {
        val version = refresh.version(url) ?: return null
        return load(version, maxDim, readme = true)
    }

    private suspend fun load(
        version: ImageFetch.Version,
        maxDim: Int,
        force: Boolean = false,
        readme: Boolean = false,
    ): ImageBitmap? {
        val memKey = MEM_KEY.format(version.key, maxDim)
        val decodeKey = DecodeKey(version, maxDim)
        while (true) {
            val mine = CompletableDeferred<Decoded?>()
            val running = version.ifCurrent {
                if (readme && version.refreshFailed) return null
                if (!force && !version.replaceDecoded) cachedByKey(version.key, maxDim)?.let { return it }
                if (force && !version.replaceDecoded) {
                    ladder.forEach { dim -> mem.remove(MEM_KEY.format(version.key, dim)) }
                    mem.remove(memKey)
                }
                if (force) mine else synchronized(decoding) { decoding.getOrPut(decodeKey) { mine } }
            } ?: return null
            if (running !== mine) {
                val shared = running.await() ?: continue // The loader left composition; another occurrence can take over.
                return version.ifCurrent { shared.bitmap }
            }
            var result: Decoded? = null
            try {
                val bmp = visibleLoads.withPermit {
                    runInterruptible(Dispatchers.IO) {
                        val first = ImageFetch.fetchResilient(version, force, readme) ?: return@runInterruptible null
                        val decoded = decode(first.bytes, maxDim) ?: run {
                            // A valid image signature does not guarantee the whole response can be decoded.
                            if (version.ifCurrent { !version.replaceDecoded } != true) return@runInterruptible null
                            val fresh = ImageFetch.fetchResilient(version, force = true)
                            fresh?.let { decode(it.bytes, maxDim) }.also {
                                if (it == null && fresh != null) {
                                    com.mobilegh.data.AppLog.warn("image", "Image decode failed (${fresh.mime ?: "unknown"})")
                                }
                            }
                        }
                        decoded?.let { bitmap ->
                            version.ifCurrent {
                                if (version.replaceDecoded) {
                                    // Replace all old sizes only after the new bytes have produced a bitmap.
                                    mem.snapshot().keys.filter { it.substringBeforeLast('#') == version.key }
                                        .forEach { mem.remove(it) }
                                    version.replaceDecoded = false
                                }
                                mem.put(memKey, bitmap)
                                bitmap
                            }
                        }
                    }
                }
                result = Decoded(bmp)
                return version.ifCurrent { bmp }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Throwable) {
                result = Decoded(null)
                return null
            } finally {
                if (!force) synchronized(decoding) { decoding.remove(decodeKey) }
                mine.complete(result)
            }
        }
    }

    /** The caller owns the lifetime, so leaving the viewport cancels any scheduled retry. */
    internal suspend fun loadWithRecovery(url: String, maxDim: Int, force: Boolean = false): ImageBitmap? {
        val version = ImageFetch.version(url)
        load(version, maxDim, force)?.let { return it }
        for (backoff in listOf(900L, 3_200L)) {
            if (ImageFetch.isMissing(url) || version.ifCurrent { true } != true) return null
            delay(backoff + url.hashCode().mod(250))
            version.ifCurrent { if (version.replaceDecoded) null else cachedByKey(version.key, maxDim) }?.let { return it }
            if (version.ifCurrent { true } != true) return null
            load(version, maxDim, force = true)?.let { return it }
        }
        return null
    }

    /** SVG 渲染的放大倍数：徽章等矢量图按 3 倍像素栅格化，在高密度屏上保持清晰；逻辑尺寸 = 位图尺寸 / 倍数 */
    internal const val SVG_SCALE = 3f

    /** 由 SVG 栅格化得到的位图 → 它的放大倍数；普通位图不在表里（视为 1 倍）。弱引用，位图被回收后自动清除 */
    private val svgScales = java.util.WeakHashMap<ImageBitmap, Float>()

    /** 位图相对「逻辑像素（dp）」的倍数：SVG 位图是 [SVG_SCALE]，普通图片按原始像素显示时为 1 */
    fun scaleOf(bitmap: ImageBitmap): Float = synchronized(svgScales) { svgScales[bitmap] } ?: 1f

    /** 把 SVG 画成位图；解析失败返回 null。文档没有声明尺寸时用 viewBox，再不行取 300×150（浏览器的默认值） */
    internal fun decodeSvg(bytes: ByteArray, maxDim: Int): ImageBitmap? = try {
        com.caverock.androidsvg.SVG.registerExternalFileResolver(SvgFileResolver)
        val svg = parseSvg(bytes)
        var w = svg.documentWidth
        var h = svg.documentHeight
        if (w <= 0f || w.isNaN() || h <= 0f || h.isNaN()) {
            val box = svg.documentViewBox
            if (box != null && box.width() > 0f && box.height() > 0f) { w = box.width(); h = box.height() } else { w = 300f; h = 150f }
        }
        val scale = minOf(SVG_SCALE, maxDim / maxOf(w, h)).coerceAtLeast(0.1f)
        val bmp = Bitmap.createBitmap((w * scale).toInt().coerceAtLeast(1), (h * scale).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        // 很多徽章 SVG 没有写 viewBox：不补上的话，放大文档尺寸时内容不会跟着放大，只会缩在左上角
        if (svg.documentViewBox == null) svg.setDocumentViewBox(0f, 0f, w, h)
        svg.setDocumentWidth(w * scale)
        svg.setDocumentHeight(h * scale)
        svg.renderToCanvas(android.graphics.Canvas(bmp))
        bmp.asImageBitmap().also { synchronized(svgScales) { svgScales[it] = scale } }
    } catch (e: Exception) {
        null
    } catch (e: OutOfMemoryError) {
        null
    }

    /** 处理 SVG 内部 <image> 元素（如 Shields.io 徽章内嵌的 base64 矢量 logo） */
    private object SvgFileResolver : com.caverock.androidsvg.SVGExternalFileResolver() {
        private val depth = ThreadLocal.withInitial { 0 }

        override fun resolveImage(filename: String?): Bitmap? {
            if (filename.isNullOrBlank()) return null
            val currentDepth = depth.get() ?: 0
            if (currentDepth >= 3) return null
            depth.set(currentDepth + 1)
            return try {
                resolveInternal(filename)
            } catch (_: Throwable) {
                null
            } finally {
                depth.set(currentDepth)
            }
        }

        private fun resolveInternal(filename: String): Bitmap? {
            // 1. Data URI (徽章内嵌 SVG/PNG 矢量/位图图标)
            if (filename.startsWith("data:", ignoreCase = true)) {
                val parsed = ImageContent.parseDataUri(filename) ?: return null
                return if (parsed.isSvg) {
                    renderEmbeddedSvg(parsed.bytes)
                } else {
                    BitmapFactory.decodeByteArray(parsed.bytes, 0, parsed.bytes.size)
                }
            }
            // 2. 外部 HTTP/HTTPS 图片引用
            if (filename.startsWith("http://", ignoreCase = true) || filename.startsWith("https://", ignoreCase = true)) {
                cached(filename, 512)?.let { return it.asAndroidBitmap() }
                val fetched = ImageFetch.cached(filename) ?: ImageFetch.fetchResilient(filename)
                val bytes = fetched?.bytes ?: return null
                return if (ImageContent.mimeOf(filename, bytes) == "image/svg+xml") {
                    renderEmbeddedSvg(bytes)
                } else {
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                }
            }
            return null
        }

        private fun renderEmbeddedSvg(bytes: ByteArray): Bitmap? = try {
            val svg = parseSvg(bytes)
            var w = svg.documentWidth
            var h = svg.documentHeight
            if (w <= 0f || w.isNaN() || h <= 0f || h.isNaN()) {
                val box = svg.documentViewBox
                if (box != null && box.width() > 0f && box.height() > 0f) {
                    w = box.width()
                    h = box.height()
                } else {
                    w = 48f
                    h = 48f
                }
            }
            val maxSide = maxOf(w, h).coerceAtLeast(1f)
            val scale = (72f / maxSide).coerceIn(1f, 4f)
            val bw = (w * scale).toInt().coerceAtLeast(1)
            val bh = (h * scale).toInt().coerceAtLeast(1)
            val bmp = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)
            if (svg.documentViewBox == null) svg.setDocumentViewBox(0f, 0f, w, h)
            svg.setDocumentWidth(bw.toFloat())
            svg.setDocumentHeight(bh.toFloat())
            svg.renderToCanvas(android.graphics.Canvas(bmp))
            bmp
        } catch (_: Throwable) {
            null
        }
    }

    private fun parseSvg(bytes: ByteArray): com.caverock.androidsvg.SVG {
        val compat = SvgCompat.normalize(bytes)
        // AndroidSVG can return an empty document when a response ends before the SVG root closes.
        val xml = Xml.newPullParser().apply { setInput(compat.inputStream(), null) }
        var event = xml.nextToken()
        while (event != XmlPullParser.END_DOCUMENT &&
            !(event == XmlPullParser.END_TAG && xml.depth == 1 && xml.name == "svg")) {
            event = xml.nextToken()
        }
        require(event == XmlPullParser.END_TAG) { "Incomplete SVG document" }
        val normalized = SvgForeignText.normalize(compat)
        return try {
            com.caverock.androidsvg.SVG.getFromInputStream(normalized.inputStream())
        } catch (error: com.caverock.androidsvg.SVGParseException) {
            if (normalized === compat) throw error
            com.caverock.androidsvg.SVG.getFromInputStream(compat.inputStream())
        }
    }

    /** 采样解码，避免大图直接撑爆内存 */
    fun decode(bytes: ByteArray, maxDim: Int): ImageBitmap? {
        if (ImageContent.mimeOf("", bytes) == "image/svg+xml") return decodeSvg(bytes, maxDim)
        return decodeRaster(bytes, maxDim)
    }

    private fun decodeRaster(bytes: ByteArray, maxDim: Int): ImageBitmap? = try {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        var sample = 1
        while (bounds.outWidth / sample > maxDim || bounds.outHeight / sample > maxDim) sample *= 2
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
            ?.asImageBitmap()
    } catch (e: OutOfMemoryError) {
        // 大图解码失败时清理图片缓存，避免一次 OOM 直接杀掉整个客户端。
        mem.evictAll()
        null
    }
}

fun sizedAvatar(url: String, px: Int): String =
    if (url.contains("avatars.githubusercontent.com")) url + (if (url.contains('?')) "&" else "?") + "s=$px" else url

/**
 * 小图按显示尺寸解码。
 *
 * 以前一律按 2048px 解码：一张 40dp 的头像也要解出几千像素的位图，列表滚动时既慢又费内存。
 * 等布局尺寸确定后再加载，避免先以 2048px 解码头像，再为实际尺寸重复解码。
 */
@Composable
fun NetImage(
    url: String?,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Crop,
    placeholder: Boolean = true,
    /** 读屏描述。为空时不挂语义，和原来一样；挂在外层容器上，加载完成前也能读到 */
    contentDescription: String? = null,
    /** 已知目标采样边长；传入时首帧直接触发加载，不用等待 onSizeChanged 布局回调，消除首帧空白延迟 */
    targetDim: Int? = null,
    startLoading: Boolean = true,
) {
    var size by remember { mutableStateOf(IntSize.Zero) }
    val initialDim = targetDim?.coerceIn(64, 2048)
    val maxDim = initialDim ?: maxOf(size.width, size.height).takeIf { it > 0 }?.coerceIn(64, 2048)
    val requestUrl = url?.takeIf { it.isNotBlank() }
    val requestKey = requestUrl?.let { ImageFetch.cacheKey(it) }
    val refresh = LocalReadmeImageRefresh.current
    // produceState keeps the last value across same-URL refreshes; an account/URL change starts new state.
    val cachedAtStart = remember(requestKey, maxDim) {
        requestUrl != null && maxDim != null && Images.cached(requestUrl, maxDim) != null
    }
    val bmp by key(requestKey, maxDim) {
        produceState<ImageBitmap?>(
            if (requestUrl != null && maxDim != null) Images.cached(requestUrl, maxDim) else null,
            startLoading,
            refresh,
        ) {
            if (startLoading && requestUrl != null && maxDim != null) {
                val loaded = if (refresh != null) Images.refreshReadme(requestUrl, maxDim, refresh)
                else if (value == null) Images.loadWithRecovery(requestUrl, maxDim) else null
                if (loaded != null && requestKey == ImageFetch.cacheKey(requestUrl)) value = loaded
            }
        }
    }
    val imageAlpha by androidx.compose.animation.core.animateFloatAsState(
        targetValue = if (bmp != null) 1f else 0f,
        animationSpec = if (cachedAtStart) androidx.compose.animation.core.snap() else androidx.compose.animation.core.tween(160),
        label = "net-image-alpha",
    )
    val desc = contentDescription
    val semanticsModifier = if (desc != null) Modifier.semantics { this.contentDescription = desc } else Modifier
    Box(modifier.onSizeChanged { if (targetDim == null) size = it }.then(semanticsModifier)) {
        Box(if (placeholder && bmp == null) Modifier.matchParentSize().background(Gh.c.neutralMuted) else Modifier.matchParentSize()) {
            bmp?.let { Image(it, null, Modifier.matchParentSize().graphicsLayer { alpha = imageAlpha }, contentScale = contentScale) }
        }
    }
}

@Composable
fun Avatar(url: String?, size: Dp, modifier: Modifier = Modifier, square: Boolean = false, contentDescription: String? = null) {
    val px = with(LocalDensity.current) { size.roundToPx() }.coerceAtLeast(40)
    val shape = if (square) RoundedCornerShape(size / 5) else CircleShape
    NetImage(
        url?.takeIf { it.isNotBlank() }?.let { sizedAvatar(it, px) },
        modifier.size(size).clip(shape).border(1.dp, Gh.c.borderMuted, shape),
        contentDescription = contentDescription,
        targetDim = px,
    )
}

/** 支持双指缩放、双击放大的图片查看 */
@Composable
fun ZoomImage(url: String, modifier: Modifier = Modifier) {
    var scale by remember(url) { mutableFloatStateOf(1f) }
    var offset by remember(url) { mutableStateOf(Offset.Zero) }
    var box by remember { mutableStateOf(IntSize.Zero) }
    fun clamp(o: Offset, s: Float): Offset {
        if (s <= 1f || box.width <= 0 || box.height <= 0) return Offset.Zero
        val mx = box.width * (s - 1f) / 2f
        val my = box.height * (s - 1f) / 2f
        return Offset(o.x.coerceIn(-mx, mx), o.y.coerceIn(-my, my))
    }
    val state = rememberTransformableState { zoom, pan, _ ->
        val ns = (scale * zoom).coerceIn(1f, 8f)
        scale = ns
        offset = clamp(offset + pan, ns)
    }
    Box(
        modifier
            .onSizeChanged { box = it; offset = clamp(offset, scale) }
            .pointerInput(url) {
                detectTapGestures(
                    // 单击进入全屏查看器（可保存、分享）
                    onTap = { ImageViewer.open(url) },
                    onDoubleTap = {
                        if (scale > 1f) { scale = 1f; offset = Offset.Zero } else scale = 2.5f
                    },
                )
            }
            .transformable(state),
    ) {
        NetImage(
            url,
            Modifier.matchParentSize().graphicsLayer {
                scaleX = scale; scaleY = scale
                translationX = offset.x; translationY = offset.y
            },
            contentScale = ContentScale.Fit,
            placeholder = false,
        )
    }
}
