package com.mobilegh.ui.components

import android.graphics.BitmapFactory
import android.graphics.Bitmap
import android.graphics.drawable.Animatable
import android.graphics.drawable.Drawable
import android.util.Base64
import android.util.LruCache
import android.util.Xml
import android.view.MotionEvent
import android.view.ViewGroup.LayoutParams
import android.webkit.WebView
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import com.mobilegh.data.ImageFetch
import com.mobilegh.data.ImageContent
import com.mobilegh.data.Session
import com.mobilegh.ui.theme.Gh
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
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
        override fun sizeOf(key: String, value: ImageBitmap) = (value.width * value.height * 4 / 1024).coerceAtLeast(1)

        override fun entryRemoved(evicted: Boolean, key: String, oldValue: ImageBitmap, newValue: ImageBitmap?) {
            synchronized(this) {
                val raw = key.substringBeforeLast('#')
                val entries = jpegByUrl[raw] ?: return
                entries.removeAll { it.primary == key }
                if (entries.isEmpty()) jpegByUrl.remove(raw)
            }
        }
    }

    /** 独立用户头像位图内存缓存（8 MB，常驻约 100~250 位作者），不会被 README 大图挤出内存 */
    private val avatarMem = object : LruCache<String, ImageBitmap>(8 * 1024) {
        override fun sizeOf(key: String, value: ImageBitmap) = (value.width * value.height * 4 / 1024).coerceAtLeast(1)
    }

    private val sharedLoadScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val previewDecoder = Dispatchers.Default.limitedParallelism(
        Runtime.getRuntime().availableProcessors().coerceIn(2, 4),
    )

    fun clearCache() {
        synchronized(mem) { mem.evictAll() }
        com.mobilegh.data.ExploreThumbnails.dropMemory()
        avatarMem.evictAll()
        synchronized(jpegSources) { jpegSources.clear() }
    }

    private val ladder = intArrayOf(64, 128, 256, 512, 1024, 1536, 2048)
    private const val PREVIEW_MAX_EDGE = 8192
    private const val PREVIEW_MAX_PIXELS = 4 * 1024 * 1024
    private const val ANIMATED_MAX_PIXELS = 1024 * 1024

    internal fun previewWidth(pixels: Int) = ladder.firstOrNull { it >= pixels } ?: ladder.last()

    private data class DecodeKey(val version: ImageFetch.Version, val maxDim: Int, val fitWidth: Boolean)
    internal class Decoded(val bitmap: ImageBitmap?, val revision: Long? = null, val coverOnly: Boolean = false)

    /** Different refreshes must never wait for an older decode at the same URL and size. */
    private class PendingDecode(val speculative: Boolean, val preview: Boolean) {
        val result = CompletableDeferred<Decoded?>()
        var readers = 0
        var worker: Job? = null
        // 由 pendingSamples 的锁保护。不同尺寸的解码任务可能在等待同一份 JPEG。
        var sample: PendingSample? = null
    }
    private val decoding = HashMap<DecodeKey, PendingDecode>()

    // 先等各自的名额，避免预览图占着正文和头像的下载队列。
    internal enum class ImageRequest(val permits: Semaphore, val speculative: Boolean = false) {
        Cover(Semaphore(3)),
        FirstRow(Cover.permits, true),
        NextRow(Semaphore(3), true),
        Avatar(Semaphore(4)),
        ReadmeHeader(Semaphore(10), true),
        Gallery(Semaphore(4), true),
        RepoOwner(Semaphore(2)),
    }

    private suspend fun awaitDecode(key: DecodeKey, pending: PendingDecode): Decoded? {
        try {
            return pending.result.await()
        } finally {
            val last = synchronized(decoding) { --pending.readers == 0 && pending.worker != null }
            if (last && !pending.result.isCompleted) {
                // 首页切到探索时同一张图会换观察者。只有仍无人使用的任务才中断。
                fun cancelUnused() {
                    val cancel = synchronized(decoding) {
                        if (pending.readers == 0 && decoding[key] === pending) {
                            decoding.remove(key)
                            pending.worker
                        } else null
                    }
                    if (cancel != null) {
                        cancel.cancel()
                        releaseSample(pending)
                    }
                }
                if (pending.speculative) sharedLoadScope.launch { delay(180); cancelUnused() }
                else cancelUnused()
            }
        }
    }

    /** 按目标源主机限流：GitHub 与多镜像源放宽到 12 并发，第三方源保持 6 并发防止打爆单一源站。 */
    // 总共四个名额，预取最多占三个，当前视口始终可以启动新任务。
    private val exploreLoads = Semaphore(4)
    private val globalLoads = Semaphore(40)
    private val avatarLoads = Semaphore(12)
    private val hostLoads = java.util.concurrent.ConcurrentHashMap<String, Semaphore>()
    private val mirroredHosts = setOf(
        "raw.githubusercontent.com",
        "private-user-images.githubusercontent.com",
        "user-images.githubusercontent.com",
        "github.com",
        "camo.githubusercontent.com",
    )

    private fun hostPermit(target: String): Semaphore {
        val host = com.mobilegh.data.ImageContent.decodeCamoCanonicalUrl(target)
            ?.let { com.mobilegh.data.ImageContent.parseUrl(it)?.first }
            ?: com.mobilegh.data.ImageContent.parseUrl(target)?.first
            ?: "default"
        return hostLoads.computeIfAbsent(host) {
            Semaphore(
                when (host) {
                    "avatars.githubusercontent.com" -> 16
                    in mirroredHosts -> 12
                    else -> 6
                },
            )
        }
    }

    /** Includes the last good bitmap while a same-URL refresh is still being downloaded or decoded. */
    fun cached(url: String, maxDim: Int = 2048, fitWidth: Boolean = false): ImageBitmap? {
        val generation = Session.generation
        val account = Session.login
        val bitmap = cachedByKey(ImageFetch.cacheKey(url), maxDim, fitWidth)
        return bitmap?.takeIf { generation == Session.generation && account == Session.login }
    }

    private fun bitmapKey(raw: String, pixels: Int, fitWidth: Boolean) =
        if (fitWidth) "$raw#width$pixels" else "$raw#$pixels"

    // One URL index, one LRU charge per bitmap. Only remember requested sizes in the UI range.
    private data class JpegKey(val version: ImageFetch.Version, val revision: Long, val sample: Int)
    private class JpegEntry(val owner: JpegKey, val primary: String) {
        val sizes = java.util.BitSet()
    }
    private val jpegByUrl = HashMap<String, MutableList<JpegEntry>>()

    private fun bitmap(raw: String, pixels: Int, fitWidth: Boolean): ImageBitmap? {
        mem.get(bitmapKey(raw, pixels, fitWidth))?.let { return it }
        if (fitWidth || pixels !in 1..PREVIEW_MAX_EDGE) return null
        return synchronized(mem) {
            jpegByUrl[raw]?.firstOrNull { it.sizes[pixels] }?.let { mem.get(it.primary) }
        }
    }

    // The caller holds the entry lock and has already checked the byte revision.
    private fun shareSample(owner: JpegKey, pixels: Int): ImageBitmap? = synchronized(mem) {
        val entry = jpegByUrl[owner.version.key]?.firstOrNull { it.owner == owner } ?: return null
        val bitmap = mem.get(entry.primary) ?: return null
        if (pixels in 1..PREVIEW_MAX_EDGE) entry.sizes.set(pixels)
        bitmap
    }

    private fun putBitmap(key: String, bitmap: ImageBitmap, owner: JpegKey?) = synchronized(mem) {
        mem.put(key, bitmap)
        if (owner != null && mem.get(key) === bitmap) {
            jpegByUrl.getOrPut(owner.version.key) { mutableListOf() }.add(JpegEntry(owner, key))
        }
    }

    // The decoder belongs to the sample, not to the first caller or the particular disk read.
    private class PendingSample(val key: JpegKey, val result: Deferred<ImageBitmap?>) {
        var readers = 0
    }
    private val pendingSamples = HashMap<JpegKey, PendingSample>()

    internal fun pendingJpegReaders(version: ImageFetch.Version): Int = synchronized(pendingSamples) {
        pendingSamples.entries.sumOf { (key, pending) -> if (key.version === version) pending.readers else 0 }
    }

    private fun releaseSample(decode: PendingDecode) {
        val last = synchronized(pendingSamples) {
            // 最后一个观察者取消和后台任务退出都可能到达这里，只归还一次。
            val sample = decode.sample ?: return
            decode.sample = null
            if (--sample.readers == 0) pendingSamples.remove(sample.key) else null
        }
        last?.result?.cancel()
    }

    private class JpegSource(val bounds: BitmapFactory.Options) {
        val edge = maxOf(bounds.outWidth, bounds.outHeight)
    }
    private val jpegSources = java.util.WeakHashMap<ByteArray, JpegSource>()

    private fun sampleSize(edge: Int, maxDim: Int): Int {
        var sample = 1
        while (edge / sample > maxDim) sample *= 2
        return sample
    }

    private fun jpegSource(bytes: ByteArray): JpegSource? {
        synchronized(jpegSources) { jpegSources[bytes] }?.let { return it }
        val bounds = try {
            BitmapFactory.Options().apply {
                inJustDecodeBounds = true
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, this)
            }
        } catch (_: OutOfMemoryError) {
            synchronized(mem) { mem.evictAll() }
            return null
        }
        if (bounds.outMimeType != "image/jpeg" || bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        return synchronized(jpegSources) {
            jpegSources.getOrPut(bytes) { JpegSource(bounds) }
        }
    }

    internal fun cachedByKey(raw: String, maxDim: Int, fitWidth: Boolean = false): ImageBitmap? {
        avatarMem.get(raw)?.let { return it }
        bitmap(raw, maxDim, fitWidth)?.let { return it }
        // 兼容历史带尺寸参数的头像键，复用已有解码位图
        avatarCacheVariantKeys(raw).forEach { variant ->
            avatarMem.get(variant)?.let { return it }
            bitmap(variant, maxDim, fitWidth)?.let { return it }
            for (dim in ladder) {
                if (dim <= maxDim) continue
                val bmp = bitmap(variant, dim, fitWidth) ?: continue
                if (fitWidth || maxOf(bmp.width, bmp.height) >= maxDim) return bmp
            }
        }
        for (dim in ladder) {
            if (dim <= maxDim) continue
            val bmp = bitmap(raw, dim, fitWidth) ?: continue
            if (fitWidth || maxOf(bmp.width, bmp.height) >= maxDim) return bmp
        }
        return null
    }

    suspend fun load(url: String, maxDim: Int = 2048, force: Boolean = false): ImageBitmap? =
        load(ImageFetch.version(url), maxDim, force)?.bitmap

    internal suspend fun refreshReadme(
        url: String, maxDim: Int, refresh: ReadmeImageRefresh, fitWidth: Boolean = false,
        decoder: (ByteArray, Int, Boolean) -> ImageBitmap? = ::decode,
    ): ImageBitmap? {
        val version = refresh.version(url) ?: return null
        return loadCurrent(version, maxDim, readme = true, fitWidth = fitWidth, decoder = decoder)?.bitmap
    }

    internal suspend fun prepareExploreCover(
        url: String, pixels: Int, firstRow: Boolean, allowNetwork: (() -> Boolean)? = null,
    ): ImageBitmap? {
        val kind = if (firstRow) ImageRequest.FirstRow else ImageRequest.NextRow
        return load(ImageFetch.version(url), pixels, request = kind, allowNetwork = allowNetwork)?.bitmap
    }

    internal fun readmePrewarmWidth(screenWidthPx: Int, density: Float): Int {
        val contentPx = (screenWidthPx - (60f * density).toInt()).coerceIn(512, 1536)
        return previewWidth(contentPx)
    }

    internal suspend fun prepareGalleryImage(url: String) {
        load(ImageFetch.version(url), 512, fitWidth = true, request = ImageRequest.Gallery)
    }

    internal suspend fun prepareReadmeImage(url: String, maxDim: Int = 1024) {
        load(ImageFetch.version(url), maxDim, fitWidth = true, request = ImageRequest.ReadmeHeader)
    }

    internal suspend fun load(
        version: ImageFetch.Version,
        maxDim: Int,
        force: Boolean = false,
        readme: Boolean = false,
        fitWidth: Boolean = false,
        request: ImageRequest? = null,
        onSource: ((ImageFetch.Source) -> Unit)? = null,
        allowNetwork: (() -> Boolean)? = null,
        decoder: (ByteArray, Int, Boolean) -> ImageBitmap? = ::decode,
    ): Decoded? {
        val isAvatar = version.entry.isAvatar
        // 头像统一解码 256px 并按规范作者键去重，任意显示尺寸（18dp~84dp）共享同一份位图，零重复解码
        val effectiveDim = if (isAvatar) 256 else maxDim
        val decodeKey = if (isAvatar) DecodeKey(version, 0, false) else DecodeKey(version, maxDim, fitWidth)
        val speculative = request?.speculative == true
        val cover = request == ImageRequest.Cover || request == ImageRequest.FirstRow || request == ImageRequest.NextRow
        while (true) {
            var ownsDecode = force
            var sharedKey = decodeKey
            val running = version.ifCurrent {
                if (readme && version.refreshFailed) return null
                val sameRevision = version.decodedRevision == null || version.decodedRevision == version.contentRevision
                if (!force && !version.replacingBytes && !version.replaceDecoded && sameRevision) {
                    cachedByKey(version.key, maxDim, fitWidth)?.let { return Decoded(it) }
                }
                if (force) PendingDecode(speculative, request != null) else synchronized(decoding) {
                    // 详情页需要更大尺寸时先接手同一版本正在下载的字节，稍后再按自己的尺寸解码。
                    if (!speculative && version.flight != null && decodeKey !in decoding) {
                        sharedKey = decoding.entries.firstOrNull {
                            it.key.version === version && it.value.preview && it.value.worker != null
                        }?.key ?: decodeKey
                    }
                    decoding.getOrPut(sharedKey) {
                        ownsDecode = true
                        PendingDecode(speculative, request != null)
                    }.also { it.readers++ }
                }
            } ?: return null
            fun current(result: Decoded): Decoded? = version.ifCurrent {
                result.takeIf { it.revision == null || it.revision == version.byteRevision }
            }
            if (!ownsDecode) {
                val shared = awaitDecode(sharedKey, running) ?: continue
                if (sharedKey != decodeKey || current(shared) == null || (shared.coverOnly && !cover)) continue
                // 低优先级只试一轮。正在看的卡片可以立即接手，不沿用预取失败。
                if (shared.bitmap == null && running.speculative && !speculative) continue
                return shared
            }
            val mine = running
            val memKey = bitmapKey(version.key, maxDim, fitWidth)
            fun publishDecoded(bitmap: ImageBitmap, owner: JpegKey?) {
                if (version.replaceDecoded || version.decodedRevision?.let { it != version.contentRevision } == true) {
                    // Replace all old sizes only after the new bytes have produced a bitmap.
                    clearSizes(version.key)
                    version.replaceDecoded = false
                }
                version.decodedRevision = version.contentRevision
                if (isAvatar) {
                    avatarMem.put(version.key, bitmap)
                    // 用户名头像 302 重定向到数字 ID 后，同步写入规范 ID 键，避免同作者另一处入口再次解码
                    val resolved = ImageContent.resolveAvatarCanonical(version.entry.target)
                    if (resolved != null && resolved != version.entry.canonicalAvatar) {
                        avatarMem.put(ImageFetch.cacheKey(resolved), bitmap)
                    }
                } else {
                    putBitmap(memKey, bitmap, owner)
                }
            }
            // null 表示解码失败。已换源的请求带原版本号返回，由 current 丢弃，不能触发坏图重试。
            suspend fun decodeSource(source: ImageFetch.Source): Decoded? {
                onSource?.invoke(source)
                val revision = source.revision
                val bytes = source.result.bytes
                if (source.result.coverOnly) {
                    // 只交给封面自己的缩略图缓存。不能共享到原图的 JPEG 采样表或同尺寸查看器。
                    val bitmap = runInterruptible(previewDecoder) { decoder(bytes, effectiveDim, false) }
                    return bitmap?.let { Decoded(it, revision, coverOnly = true) }
                }
                val jpeg = if (!isAvatar && !fitWidth && effectiveDim > 0 && source.result.mime == "image/jpeg") {
                    jpegSource(bytes)
                } else null
                val context = currentCoroutineContext()
                fun publish(bitmap: ImageBitmap?, owner: JpegKey?): Decoded? =
                    version.ifCurrent {
                        context.ensureActive()
                        if (version.byteRevision != revision) return@ifCurrent Decoded(null, revision)
                        if (bitmap == null) return null
                        owner?.let { shareSample(it, maxDim) }?.let { return@ifCurrent Decoded(it, revision) }
                        publishDecoded(bitmap, owner)
                        Decoded(bitmap, revision)
                    } ?: Decoded(null, revision)

                if (jpeg == null) return publish(runInterruptible {
                    when (request) {
                        ImageRequest.Cover, ImageRequest.FirstRow, ImageRequest.NextRow ->
                            SvgFileResolver.withoutNetwork { decoder(bytes, effectiveDim, fitWidth) }
                        else -> decoder(bytes, effectiveDim, fitWidth)
                    }
                }, null)
                val pending = version.ifCurrent {
                    context.ensureActive()
                    if (version.byteRevision != revision) return Decoded(null, revision)
                    val owner = JpegKey(version, version.contentRevision, sampleSize(jpeg.edge, effectiveDim))
                    shareSample(owner, maxDim)?.let { return Decoded(it, revision) }
                    synchronized(pendingSamples) {
                        context.ensureActive()
                        pendingSamples.getOrPut(owner) {
                            val dispatcher = if (request == null) Dispatchers.Default else previewDecoder
                            PendingSample(owner, sharedLoadScope.async(dispatcher, start = CoroutineStart.LAZY) {
                                runInterruptible { decoder(bytes, effectiveDim, false) }
                            })
                        }.also {
                            it.readers++
                            mine.sample = it
                        }
                    }
                } ?: return Decoded(null, revision)
                return try {
                    publish(pending.result.await(), pending.key)
                } finally {
                    releaseSample(mine)
                }
            }
            suspend fun executeFetchAndDecode(): Decoded? {
                // 已命中内存/磁盘字节缓存的图片（含预取完成的徽章与磁盘头像）直接本地解码，不与慢速网络大图抢信号量
                val checkCache = !force && version.ifCurrent { !version.refreshPending } == true
                val cached = if (checkCache) {
                    runInterruptible(Dispatchers.IO) { ImageFetch.cachedSource(version) }
                } else null
                val fastCached = cached?.let {
                    kotlinx.coroutines.withContext(if (request == null) Dispatchers.Default else previewDecoder) {
                        decodeSource(it)
                    }
                }
                if (fastCached != null) return fastCached
                // 已保存的封面可在离线时提前解码。只有确实需要下载才检查可见性和预取配额。
                if (allowNetwork != null && !kotlinx.coroutines.withContext(Dispatchers.Main.immediate) { allowNetwork() }) {
                    return null
                }
                // 作者头像不在普通 README 大图后排队。官方头像仍受单独的主机限额约束。
                val budget = when {
                    !isAvatar -> globalLoads
                    request == ImageRequest.RepoOwner -> request.permits
                    else -> avatarLoads
                }
                suspend fun download() = hostPermit(version.entry.target).withPermit {
                    budget.withPermit {
                        kotlinx.coroutines.withContext(Dispatchers.IO) {
                            if (mine.speculative && synchronized(decoding) { mine.readers == 0 }) return@withContext null
                            val limitedRace = request != null && request != ImageRequest.ReadmeHeader
                            val first = runInterruptible {
                                ImageFetch.fetchResilient(
                                    version, force, readme, diskChecked = checkCache,
                                    background = mine.speculative && limitedRace, limitedRace = limitedRace, cover = cover,
                                )
                            } ?: run {
                                if (ImageFetch.animationFile(version.entry.target) != null) {
                                    version.ifCurrent { clearSizes(version.key) }
                                }
                                return@withContext null
                            }
                            if (first.result !== cached?.result) {
                                decodeSource(first)?.let { return@withContext it }
                            }
                            // Only a failed decode of the current source warrants another download.
                            val retry = version.ifCurrent { version.byteRevision == first.revision && !version.replaceDecoded }
                            if (mine.speculative || retry != true) return@withContext null
                            val fresh = runInterruptible {
                                ImageFetch.fetchResilient(version, force = true, limitedRace = limitedRace)
                            } ?: return@withContext null
                            decodeSource(fresh).also {
                                if (it == null) {
                                    com.mobilegh.data.AppLog.warn("image", "Image decode failed (${fresh.result.mime ?: "unknown"})")
                                }
                            }
                        }
                    }
                }
                return if (request == null || request.permits === budget) download()
                else request.permits.withPermit {
                    if (cover) exploreLoads.withPermit { download() } else download()
                }
            }
            // 同一尺寸的首位读者也只负责等待，最后一位离开时才取消共享工作。
            if (!force) {
                val worker = sharedLoadScope.launch {
                    var result: Decoded? = null
                    try {
                        result = executeFetchAndDecode() ?: Decoded(null)
                    } catch (_: Throwable) {
                        result = Decoded(null)
                    } finally {
                        synchronized(decoding) {
                            if (decoding[decodeKey] === mine) decoding.remove(decodeKey)
                        }
                        mine.result.complete(result)
                    }
                }
                synchronized(decoding) { mine.worker = worker }
                val shared = awaitDecode(decodeKey, mine) ?: continue
                return current(shared)
            }
            return try {
                current(executeFetchAndDecode() ?: Decoded(null))
            } catch (error: CancellationException) {
                throw error
            } catch (_: Throwable) {
                Decoded(null)
            }
        }
    }

    private fun clearSizes(raw: String) {
        avatarMem.remove(raw)
        synchronized(mem) {
            mem.snapshot().keys.filter { it.substringBeforeLast('#') == raw }.forEach { mem.remove(it) }
        }
    }

    private fun cachedOrFetch(version: ImageFetch.Version) =
        ImageFetch.cached(version) ?: ImageFetch.fetchResilient(version, diskChecked = true)?.result

    // Only retry a superseded read within this version. A failed README scope or a new session is terminal.
    private suspend fun loadCurrent(
        version: ImageFetch.Version, maxDim: Int, force: Boolean = false, readme: Boolean = false,
        fitWidth: Boolean, request: ImageRequest? = null, decoder: (ByteArray, Int, Boolean) -> ImageBitmap?,
    ): Decoded? {
        var reload = force
        while (true) {
            currentCoroutineContext().ensureActive()
            val started = version.ifCurrent {
                if (readme && version.refreshFailed) return null
                version.byteRevision
            } ?: return null
            load(version, maxDim, reload, readme, fitWidth, request, decoder = decoder)?.let { return it }
            if (version.ifCurrent { version.byteRevision != started && !(readme && version.refreshFailed) } != true) return null
            reload = false
        }
    }

    /** The caller owns the lifetime, so leaving the viewport cancels any scheduled retry. */
    internal suspend fun loadWithRecovery(
        url: String, maxDim: Int, force: Boolean = false, fitWidth: Boolean = false, request: ImageRequest? = null,
        decoder: (ByteArray, Int, Boolean) -> ImageBitmap? = ::decode,
    ): ImageBitmap? {
        val version = ImageFetch.version(url)
        val initial = loadCurrent(version, maxDim, force, fitWidth = fitWidth, request = request, decoder = decoder) ?: return null
        initial.bitmap?.let { return it }
        for (backoff in listOf(900L, 3_200L)) {
            if (ImageFetch.isMissing(url) || ImageFetch.animationFile(url) != null) return null
            val revision = version.ifCurrent { version.byteRevision } ?: return null
            delay(backoff + url.hashCode().mod(250))
            val forceRetry = version.ifCurrent {
                if (version.byteRevision != revision || version.flight != null) return@ifCurrent false
                if (!version.replaceDecoded && version.decodedRevision == version.contentRevision) {
                    cachedByKey(version.key, maxDim, fitWidth)?.let { return it }
                }
                true
            } ?: return null
            val retry = loadCurrent(version, maxDim, forceRetry, fitWidth = fitWidth, request = request, decoder = decoder) ?: return null
            retry.bitmap?.let { return it }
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
    internal fun decodeSvg(bytes: ByteArray, maxDim: Int, fitWidth: Boolean = false): ImageBitmap? = try {
        com.caverock.androidsvg.SVG.registerExternalFileResolver(SvgFileResolver)
        val svg = parseSvg(bytes)
        var w = svg.documentWidth
        var h = svg.documentHeight
        if (w <= 0f || w.isNaN() || h <= 0f || h.isNaN()) {
            val box = svg.documentViewBox
            if (box != null && box.width() > 0f && box.height() > 0f) { w = box.width(); h = box.height() } else { w = 300f; h = 150f }
        }
        val scale = if (fitWidth) minOf(SVG_SCALE, previewScale(w, h, maxDim))
            else minOf(SVG_SCALE, maxDim / maxOf(w, h))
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
        private val localOnly = ThreadLocal<Boolean>()

        // AndroidSVG 在绘制线程同步解析嵌入图。瀑布流封面不能借此访问 README 指向的第三方网址。
        fun <T> withoutNetwork(draw: () -> T): T {
            localOnly.set(true)
            return try { draw() } finally { localOnly.remove() }
        }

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
            if (localOnly.get() == true) return null
            if (filename.startsWith("http://", ignoreCase = true) || filename.startsWith("https://", ignoreCase = true)) {
                cached(filename, 512)?.let { return it.asAndroidBitmap() }
                val bytes = cachedOrFetch(ImageFetch.version(filename))?.bytes ?: return null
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

    internal enum class AnimationKind { Svg, Raster }
    private val animatedBitmaps = java.util.WeakHashMap<ImageBitmap, AnimationKind>()

    internal fun animationKind(bitmap: ImageBitmap) = synchronized(animatedBitmaps) { animatedBitmaps[bitmap] }

    private suspend fun animationBytes(version: ImageFetch.Version) = runInterruptible(Dispatchers.IO) {
        cachedOrFetch(version)?.bytes
    }

    fun decode(bytes: ByteArray, maxDim: Int, fitWidth: Boolean = false): ImageBitmap? {
        val mime = ImageContent.mimeOf("", bytes)
        val bitmap = (if (mime == "image/svg+xml") decodeSvg(bytes, maxDim, fitWidth) else decodeRaster(bytes, maxDim, fitWidth)) ?: return null
        val kind = when {
            mime == "image/svg+xml" && ImageContent.requiresSvgWebView(bytes) -> AnimationKind.Svg
            (mime == "image/gif" || mime == "image/webp") && ImageContent.isAnimatedImage(bytes) -> AnimationKind.Raster
            else -> return bitmap
        }
        synchronized(animatedBitmaps) { animatedBitmaps[bitmap] = kind }
        return bitmap
    }

    /**
     * 在 Android 9+（API 28+）原生解码动图（GIF / 动图 WebP）为 AnimatedImageDrawable；
     * 静态图（含单帧 GIF）返回 null，继续走轻量 ImageBitmap 路径。
     */
    suspend fun loadAnimatedDrawable(
        url: String,
        maxDim: Int = 1024,
        fitWidth: Boolean = false,
    ): Drawable? {
        val version = ImageFetch.version(url)
        val bytes = animationBytes(version) ?: return null
        return kotlinx.coroutines.withContext(Dispatchers.Default) {
            if (!ImageContent.isAnimatedImage(bytes)) return@withContext null
            val drawable = decodeAnimatedDrawable(bytes, maxDim, fitWidth)
            version.ifCurrent { drawable }
        }
    }

    internal fun decodeAnimatedDrawable(bytes: ByteArray, maxDim: Int, fitWidth: Boolean = false): Drawable? =
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
            decodeMotion(android.graphics.ImageDecoder.createSource(java.nio.ByteBuffer.wrap(bytes)), maxDim, fitWidth)
        } else LegacyGif.decode(bytes)

    internal suspend fun decodeAnimationFile(
        file: com.mobilegh.data.AnimationFile, maxDim: Int, fitWidth: Boolean = false,
    ): Drawable? = kotlinx.coroutines.withContext(Dispatchers.IO) {
        if (!file.file.isFile) return@withContext null
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
            decodeMotion(android.graphics.ImageDecoder.createSource(file.file), maxDim, fitWidth)
        } else LegacyGif.decode(file.file)
    }

    @androidx.annotation.RequiresApi(android.os.Build.VERSION_CODES.P)
    private fun decodeMotion(source: android.graphics.ImageDecoder.Source, maxDim: Int, fitWidth: Boolean): Drawable? = try {
        val drawable = android.graphics.ImageDecoder.decodeDrawable(source) { decoder, info, _ ->
            val w = info.size.width
            val h = info.size.height
            val ratio = if (fitWidth) previewScale(w.toFloat(), h.toFloat(), maxDim, ANIMATED_MAX_PIXELS)
                else maxDim.toFloat() / maxOf(w, h)
            if (ratio < 1f) {
                decoder.setTargetSize((w * ratio).toInt().coerceAtLeast(1), (h * ratio).toInt().coerceAtLeast(1))
            }
            decoder.allocator = android.graphics.ImageDecoder.ALLOCATOR_SOFTWARE
        }
        drawable as? android.graphics.drawable.AnimatedImageDrawable
    } catch (_: Throwable) {
        null
    }

    /** 动图 SVG（SMIL `<animate>` / CSS `@keyframes` / `var(--...)`）数据。 */
    data class AnimatedSvgData(val html: String, val aspectRatio: Float, val animated: Boolean)

    internal fun animatedSvg(bytes: ByteArray, url: String = ""): AnimatedSvgData? {
        val rendering = ImageContent.svgRendering(bytes)
        if (rendering == ImageContent.SvgRendering.Static) return null
        val encoded = Base64.encodeToString(bytes, Base64.NO_WRAP)
        val target = url.substringAfter('#', "").takeIf { it.matches(Regex("[a-zA-Z0-9_-]{1,96}")) }
            ?.let { "#$it" }.orEmpty()
        // A responsive SVG without a viewBox must use the actual CSS viewport. Contain
        // would render it at the browser's default width and squeeze its fixed-height text.
        val aspect = ImageContent.svgAspectRatio(bytes)
        val fit = if (aspect == null) "fill" else "contain"
        val html = """<!doctype html><html><head>
            <meta name="viewport" content="width=device-width,initial-scale=1,maximum-scale=1">
            <style>html,body,img{margin:0;width:100%;height:100%;overflow:hidden}img{display:block;object-fit:$fit}</style>
            </head><body><img src="data:image/svg+xml;base64,$encoded$target"></body></html>"""
        return AnimatedSvgData(html, aspect ?: 2.4f, rendering == ImageContent.SvgRendering.Animated)
    }

    /** 若该图片字节是动图/现代 CSS 变量 SVG，直接复用已缓存字节返回供沙盒 WebView 流畅播放。 */
    suspend fun loadAnimatedSvg(url: String): AnimatedSvgData? {
        val version = ImageFetch.version(url)
        val bytes = animationBytes(version) ?: return null
        return kotlinx.coroutines.withContext(Dispatchers.Default) {
            val data = animatedSvg(bytes, url)
            version.ifCurrent { data }
        }
    }

    private fun previewScale(width: Float, height: Float, pixels: Int, budget: Int = PREVIEW_MAX_PIXELS) =
        minOf(pixels / width, PREVIEW_MAX_EDGE / maxOf(width, height), kotlin.math.sqrt(budget / width / height))

    private fun decodeRaster(bytes: ByteArray, maxDim: Int, fitWidth: Boolean): ImageBitmap? = try {
        val known = if (!fitWidth) synchronized(jpegSources) { jpegSources[bytes]?.bounds } else null
        val bounds = known ?: BitmapFactory.Options().apply {
            inJustDecodeBounds = true
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, this)
        }
        val width = bounds.outWidth
        val height = bounds.outHeight
        if (width <= 0 || height <= 0 || maxDim <= 0) null
        else if (fitWidth && android.os.Build.VERSION.SDK_INT >= 28 &&
            previewScale(width.toFloat(), height.toFloat(), maxDim) < 1f
        ) {
            val source = android.graphics.ImageDecoder.createSource(java.nio.ByteBuffer.wrap(bytes))
            android.graphics.ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                val sourceWidth = info.size.width.toFloat()
                val sourceHeight = info.size.height.toFloat()
                val scale = previewScale(sourceWidth, sourceHeight, maxDim).coerceAtMost(1f)
                decoder.allocator = android.graphics.ImageDecoder.ALLOCATOR_SOFTWARE
                decoder.setTargetSize((sourceWidth * scale).toInt().coerceAtLeast(1), (sourceHeight * scale).toInt().coerceAtLeast(1))
            }.asImageBitmap()
        } else {
            var sample = 1
            if (fitWidth) {
                while (width / sample / 2 >= maxDim) sample *= 2
                while (maxOf(width, height) / sample > PREVIEW_MAX_EDGE ||
                    width.toLong() / sample * (height / sample) > PREVIEW_MAX_PIXELS
                ) sample *= 2
            } else {
                sample = sampleSize(maxOf(width, height), maxDim)
            }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })?.asImageBitmap()
        }
    } catch (_: java.io.IOException) {
        null
    } catch (e: OutOfMemoryError) {
        // 大图解码失败时清理图片缓存，避免一次 OOM 直接杀掉整个客户端。
        synchronized(mem) { mem.evictAll() }
        null
    }
}

@Composable
internal fun AnimatedSvgBox(
    data: Images.AnimatedSvgData,
    playing: Boolean,
    modifier: Modifier = Modifier,
    contentDescription: String? = null,
) {
    androidx.compose.ui.viewinterop.AndroidView(
        modifier = if (contentDescription == null) modifier else modifier.semantics {
            this.contentDescription = contentDescription
        },
        factory = { context ->
            object : WebView(context) {
                override fun onTouchEvent(event: MotionEvent) = false
            }.apply {
                layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
                setBackgroundColor(android.graphics.Color.TRANSPARENT)
                isVerticalScrollBarEnabled = false
                isHorizontalScrollBarEnabled = false
                overScrollMode = android.view.View.OVER_SCROLL_NEVER
                isFocusable = false
                importantForAccessibility = android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                settings.apply {
                    javaScriptEnabled = false
                    allowFileAccess = false
                    allowContentAccess = false
                    blockNetworkLoads = true
                    displayZoomControls = false
                    builtInZoomControls = false
                    cacheMode = android.webkit.WebSettings.LOAD_NO_CACHE
                }
            }
        },
        update = { wv ->
            if (wv.tag != data.html) {
                wv.tag = data.html
                wv.loadDataWithBaseURL(null, data.html, "text/html", "utf-8", null)
            }
            if (playing) wv.onResume() else wv.onPause()
        },
        onRelease = { view ->
            view.webViewClient = android.webkit.WebViewClient()
            view.stopLoading()
            view.destroy()
        },
    )
}

@Composable
internal fun AnimatedImageBox(
    drawable: Drawable,
    playing: Boolean,
    contentDescription: String?,
    modifier: Modifier = Modifier,
) {
    if (drawable !is Animatable) return
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    androidx.compose.ui.viewinterop.AndroidView(
        modifier = modifier,
        factory = { ctx ->
            android.widget.ImageView(ctx).apply {
                scaleType = android.widget.ImageView.ScaleType.FIT_XY
                isClickable = false
                isFocusable = false
                this.contentDescription = contentDescription
            }
        },
        update = { view ->
            view.contentDescription = contentDescription
            if (view.drawable !== drawable) {
                (view.drawable as? Animatable)?.stop()
                view.setImageDrawable(drawable)
            }
            if (playing && lifecycle.isAtLeast(Lifecycle.State.RESUMED)) {
                if (!drawable.isRunning) drawable.start()
            } else if (drawable.isRunning) {
                drawable.stop()
            }
        },
        onRelease = { view ->
            (view.drawable as? Animatable)?.stop()
            view.setImageDrawable(null)
        },
    )
}

internal fun avatarBucket(px: Int): Int = if (px <= 128) 128 else 256

private fun rewriteAvatarSize(url: String, bucket: Int): String {
    val parsed = com.mobilegh.data.ImageContent.parseUrl(url) ?: return url
    if (parsed.first != "avatars.githubusercontent.com") return url
    val query = parsed.third.orEmpty().split('&').filter { part ->
        val key = part.substringBefore('=').trim().lowercase()
        key != "s" && key != "size"
    }.filter { it.isNotEmpty() }.toMutableList()
    query += "s=$bucket"
    val fragment = url.substringAfter('#', "").takeIf { '#' in url }
    val base = url.substringBefore('?').substringBefore('#')
    return base + "?" + query.joinToString("&") + (fragment?.let { "#$it" } ?: "")
}

fun sizedAvatar(url: String, px: Int): String = rewriteAvatarSize(url, avatarBucket(px))

private fun avatarCacheVariantKeys(raw: String): List<String> {
    val https = raw.indexOf("https://avatars.githubusercontent.com")
    val http = raw.indexOf("http://avatars.githubusercontent.com")
    val start = when {
        http < 0 && https < 0 -> return emptyList()
        http < 0 -> https
        https < 0 -> http
        else -> minOf(http, https)
    }
    val prefix = raw.substring(0, start)
    val source = raw.substring(start)
    val current = com.mobilegh.data.ImageContent.parseUrl(source) ?: return emptyList()
    if (current.first != "avatars.githubusercontent.com") return emptyList()
    return listOf(128, 256).map { prefix + rewriteAvatarSize(source, it) }.filter { it != raw }
}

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
    deferWhileScrolling: Boolean = false,
    exploreAvatar: Boolean = false,
) {
    var size by remember { mutableStateOf(IntSize.Zero) }
    val initialDim = targetDim?.coerceIn(64, 2048)
    val maxDim = initialDim ?: maxOf(size.width, size.height).takeIf { it > 0 }?.coerceIn(64, 2048)
    val requestUrl = url?.takeIf { it.isNotBlank() }
    val sessionGen = Session.generation
    val sessionLogin = Session.login
    val requestKey = remember(requestUrl, sessionGen, sessionLogin) { requestUrl?.let { ImageFetch.cacheKey(it) } }
    val refresh = LocalReadmeImageRefresh.current
    val (bitmap, cachedAtStart) = remember(requestKey, maxDim) {
        val initial = if (requestKey != null && maxDim != null) Images.cachedByKey(requestKey, maxDim) else null
        mutableStateOf(initial) to (initial != null)
    }
    var bmp by bitmap
    val scrolling = LocalListScrolling.current
    LaunchedEffect(requestKey, maxDim, startLoading, refresh, deferWhileScrolling, exploreAvatar) {
        if (startLoading && requestUrl != null && maxDim != null) {
            if (deferWhileScrolling && bmp == null) awaitScrollSettle(scrolling)
            val loaded = if (refresh != null) Images.refreshReadme(requestUrl, maxDim, refresh)
            else if (bmp == null) {
                val kind = if (exploreAvatar) Images.ImageRequest.Avatar else null
                Images.loadWithRecovery(requestUrl, maxDim, request = kind)
            } else null
            if (loaded != null && sessionGen == Session.generation && sessionLogin == Session.login) bmp = loaded
        }
    }
    val imageAlpha by androidx.compose.animation.core.animateFloatAsState(
        targetValue = if (bmp != null) 1f else 0f,
        animationSpec = if (cachedAtStart) androidx.compose.animation.core.snap() else androidx.compose.animation.core.tween(80),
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
fun Avatar(
    url: String?, size: Dp, modifier: Modifier = Modifier, square: Boolean = false,
    contentDescription: String? = null, exploreVisible: Boolean? = null,
) {
    val bucket = avatarBucket(with(LocalDensity.current) { size.roundToPx() })
    val source = url?.takeIf { it.isNotBlank() }
    val shape = if (square) RoundedCornerShape(size / 5) else CircleShape
    val frame = modifier.size(size).clip(shape).border(1.dp, Gh.c.borderMuted, shape)
    if (source == null && contentDescription == null) {
        Box(frame.background(Gh.c.neutralMuted))
        return
    }
    NetImage(
        remember(source, bucket) { source?.let { sizedAvatar(it, bucket) } },
        frame,
        contentDescription = contentDescription,
        targetDim = bucket,
        deferWhileScrolling = exploreVisible == null,
        startLoading = exploreVisible != false,
        exploreAvatar = exploreVisible != null,
    )
}

/** 支持双指缩放、双击放大的图片查看 */
@Composable
fun ZoomImage(url: String, modifier: Modifier = Modifier) {
    val source = remember(url, Session.generation, Session.login) { ImageFetch.cacheKey(url) }
    key(source) {
        val cached = remember { Images.cachedByKey(source, 2048) }
        val content by produceState<Pair<ImageBitmap?, Drawable?>>(cached to null, source) {
            val still = cached ?: Images.loadWithRecovery(url, 2048)
            if (source != ImageFetch.cacheKey(url)) return@produceState
            value = still to null
            val motion = when {
                still == null -> ImageFetch.animationFile(url)?.let { Images.decodeAnimationFile(it, 2048) }
                Images.animationKind(still) == Images.AnimationKind.Raster -> Images.loadAnimatedDrawable(url, 2048)
                else -> null
            }
            if (motion != null && source == ImageFetch.cacheKey(url)) value = still to motion
        }
        val (bitmap, animation) = content
        val ratio = bitmap?.let { it.width.toFloat() / it.height }
            ?: animation?.let { it.intrinsicWidth.toFloat() / it.intrinsicHeight.coerceAtLeast(1) }
        ImageZoomFrame(source, ratio, modifier, onTap = { ImageViewer.open(url) }) {
            val drawable = animation
            if (drawable != null) {
                AnimatedImageBox(drawable, ImageViewer.url == null, null, Modifier.fillMaxSize())
            } else {
                bitmap?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit) }
            }
        }
    }
}
