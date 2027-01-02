package com.mobilegh.data

import android.util.LruCache
import android.os.SystemClock
import okhttp3.CacheControl
import okhttp3.Dispatcher
import okhttp3.Request
import okio.ByteString.Companion.encodeUtf8
import java.io.DataInputStream
import java.io.File
import java.io.IOException
import java.lang.ref.WeakReference
import java.util.WeakHashMap
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import com.mobilegh.i18n.tr

/**
 * 统一的图片下载：README 里的图片、头像、文件预览、图片查看器和「保存图片」都走这里。
 *
 * - 依次尝试 [Net.imageCandidates] 给出的所有节点，按「这类图片上成功过的节点」优先
 * - 校验返回内容确实是图片：有些镜像出错时会返回 200 + HTML 页面，直接交给 WebView 会显示裂图
 * - 内存里缓存原始字节，查看器和保存不用重新下载
 * - 下载过的图片和图标在重启后仍可从磁盘缓存读取
 * - 优化首轮竞速：直连 (DIRECT) 总是参与前排并发竞速，网络良好时无需白等镜像队列
 * - 同一张图同时被多处请求时只下载一次；刚失败过的图片短时间内不再重试
 */
object ImageFetch {
    class Result(
        val bytes: ByteArray, val mime: String?, val fetchedAt: Long = SystemClock.elapsedRealtime(),
        internal val coverOnly: Boolean = false,
    )
    /** 放宽到 24 MiB，兼容 GitHub README 里较大的演示 GIF 与高分截图 */
    private const val MAX_BYTES = 24 * 1024 * 1024
    private const val CACHE_TTL_MS = 10 * 60 * 1000L
    /** 用户头像变更极低频，内存字节缓存保留 7 天，避免同会话内反复重下 */
    private const val AVATAR_CACHE_TTL_MS = 7L * 24 * 60 * 60 * 1000L

    /** 失败后短时间内不重试，避免 WebView 重排或列表回滚时对同一张图反复跑完整条节点链 */
    private const val FAIL_TTL_MS = 10 * 1000L

    /**
     * 竞速窗口：同时最多请求几个候选节点。
     * 窗口太小会重新排长队，太大则一张图片就打满镜像的并发额度。
     */
    private const val RACE_WINDOW = 4
    private const val MAX_NODE_MEMO = 1024

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(10))
    /** 磁盘缓存淘汰与重定向副本落盘独立排队，绝不阻塞刚下载完的图片立刻返回给界面解码。 */
    private val diskMaintenanceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))

    @Volatile
    private var explicitDiskDir: File? = null

    private const val MAX_DISK_CACHE_BYTES = 80L * 1024 * 1024 // 80 MB
    private const val MAX_AVATAR_DISK_CACHE_BYTES = 24L * 1024 * 1024 // 24 MB 独立头像磁盘缓存，不被 README 大图淘汰
    private val lastTrimTime = AtomicLong()
    private val lastAvatarTrimTime = AtomicLong()

    fun init(cacheDir: File) {
        explicitDiskDir = File(cacheDir, "image_cache").also { if (!it.exists()) it.mkdirs() }
        val started = System.currentTimeMillis()
        scope.launch {
            File(cacheDir, "motion_cache").listFiles()?.filter { it.lastModified() < started }?.forEach { it.delete() }
        }
    }

    private fun resolveDiskDir(isAvatar: Boolean = false): File? {
        val root = explicitDiskDir ?: runCatching { Api.cacheDir }.getOrNull()?.let { File(it, "image_cache") }
        val base = root?.takeIf { it.isDirectory || it.mkdirs() || it.isDirectory } ?: return null
        if (!isAvatar) return base
        return File(base, "avatars").takeIf { it.isDirectory || it.mkdirs() || it.isDirectory }
    }

    private fun diskKey(url: String): String = url.encodeUtf8().sha256().hex()

    private fun diskTarget(target: String, account: String?): String {
        val host = ImageContent.parseUrl(target)?.first
        return if (account != null && (host == Net.apiHost || host == "api.github.com" ||
                host == "raw.githubusercontent.com" || host == "uploads.github.com" ||
                host == "private-user-images.githubusercontent.com" || host == "objects.githubusercontent.com")) {
            "${account.lowercase()}:$target"
        } else target
    }

    private val diskOperations = ConcurrentHashMap<String, CountDownLatch>()
    // A failed replacement outlives the weak Entry. Only its own writer may clear the marker.
    private val invalidDiskFiles = ConcurrentHashMap<String, Any>()

    private inline fun <T> withDiskFile(name: String, wait: Boolean = true, block: () -> T): T? {
        val done = CountDownLatch(1)
        while (true) {
            val running = diskOperations.putIfAbsent(name, done) ?: break
            if (!wait) return null
            running.await()
        }
        try {
            return block()
        } finally {
            diskOperations.remove(name, done)
            done.countDown()
        }
    }

    private fun readDiskCache(entry: Entry): Result? {
        val dir = resolveDiskDir(entry.isAvatar) ?: return null
        val file = File(dir, entry.fileName)
        if (Thread.currentThread().isInterrupted || !file.isFile) return null
        val result = try {
            DataInputStream(file.inputStream().buffered()).use { input ->
                val size = file.length()
                if (size !in 2L..MAX_BYTES.toLong()) return@use null
                val mimeLength = input.readUnsignedByte()
                val length = size.toInt() - 1 - mimeLength
                if (length <= 0) return@use null
                val mime = if (mimeLength == 0) null else {
                    ByteArray(mimeLength).also(input::readFully).toString(Charsets.UTF_8)
                }
                val bytes = ByteArray(length).also(input::readFully)
                if (Thread.currentThread().isInterrupted) return null
                if (mimeOf(entry.target, bytes) == null) null else Result(bytes, mime)
            }
        } catch (_: IOException) {
            null
        } catch (_: OutOfMemoryError) {
            return null
        }
        if (Thread.currentThread().isInterrupted) return null
        if (result == null) {
            file.delete()
        } else {
            val now = System.currentTimeMillis()
            if (now - file.lastModified() > 60 * 60 * 1000L) file.setLastModified(now)
        }
        return result
    }

    private fun writeDiskCache(version: Version, result: Result, revision: Long, writer: Any) {
        val name = version.entry.fileName
        var published = false
        try {
            val dir = resolveDiskDir(version.entry.isAvatar) ?: return
            val file = File(dir, name)
            val mimeBytes = (result.mime ?: "").toByteArray(Charsets.UTF_8)
            if (mimeBytes.size > 255) return
            if (1 + mimeBytes.size + result.bytes.size > MAX_BYTES) return
            val tmp = File(dir, "${file.name}.${System.nanoTime()}.tmp")
            try {
                tmp.outputStream().buffered().use { output ->
                    output.write(mimeBytes.size)
                    output.write(mimeBytes)
                    output.write(result.bytes)
                }
                withDiskFile(file.name) {
                    if (Thread.currentThread().isInterrupted || invalidDiskFiles[name] !== writer ||
                        version.ifCurrent { version.byteRevision == revision } != true
                    ) return
                    check(tmp.renameTo(file)) { "image cache rename failed" }
                    invalidDiskFiles.remove(name, writer)
                    published = true
                }
            } finally {
                if (tmp.exists()) tmp.delete()
            }
            diskMaintenanceScope.launch { trimDiskCacheIfNeeded(dir, version.entry.isAvatar) }
        } catch (error: InterruptedException) {
            throw error
        } catch (_: Throwable) {
        } finally {
            // Failed or oversized writes must not leave stale bytes for a future cache entry.
            if (!published) runCatching {
                withDiskFile(name, wait = false) {
                    if (invalidDiskFiles[name] !== writer) return@withDiskFile
                    val dir = resolveDiskDir(version.entry.isAvatar) ?: return@withDiskFile
                    val file = File(dir, name)
                    if (file.delete() || (dir.canRead() && !file.exists())) invalidDiskFiles.remove(name, writer)
                }
            }
        }
    }

    private fun trimDiskCacheIfNeeded(dir: File, isAvatar: Boolean = false) {
        val now = SystemClock.elapsedRealtime()
        val timer = if (isAvatar) lastAvatarTrimTime else lastTrimTime
        val previous = timer.get()
        if (now - previous < 60_000L || !timer.compareAndSet(previous, now)) return
        val maxBytes = if (isAvatar) MAX_AVATAR_DISK_CACHE_BYTES else MAX_DISK_CACHE_BYTES
        runCatching {
            val files = dir.listFiles()?.filter { it.isFile && !it.name.endsWith(".tmp") } ?: return
            var total = files.sumOf { it.length() }
            if (total > maxBytes) {
                val sorted = files.map { it to it.lastModified() }.sortedBy { it.second }
                for ((file, modified) in sorted) {
                    withDiskFile(file.name, wait = false) {
                        if (file.lastModified() != modified) return@withDiskFile
                        val length = file.length()
                        if (file.delete()) total -= length
                    }
                    if (total <= maxBytes * 0.75) break
                }
            }
        }
    }

    /**
     * 单个节点不能卡太久，否则一个坏节点会拖住整页图片。
     * 图片都不大，正常节点一两秒内就有响应，超时宁可换下一个节点。
     */
    private val http by lazy {
        Api.http.newBuilder()
            // Keep disk publication in the versioned image cache, not in a second, unversioned HTTP cache.
            .cache(null)
            .connectionPool(okhttp3.ConnectionPool(24, 5, TimeUnit.MINUTES))
            .connectTimeout(4, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .callTimeout(10, TimeUnit.SECONDS)
            // 列表页和长 README 会同时出现十几张图片；提高单主机与全局并发上限避免排长队。
            .dispatcher(Dispatcher().apply { maxRequests = 80; maxRequestsPerHost = 24 })
            .build()
    }

    private val mirrorHttp by lazy {
        okhttp3.OkHttpClient.Builder().proxySelector(AppNetwork.proxySelector())
            .connectionPool(okhttp3.ConnectionPool(24, 5, TimeUnit.MINUTES))
            .connectTimeout(3, TimeUnit.SECONDS)
            .readTimeout(5, TimeUnit.SECONDS)
            .callTimeout(8, TimeUnit.SECONDS)
            .dispatcher(http.dispatcher)
            .build()
    }

    // A standalone badge or external image has no mirror to race. Allow a slow origin more time.
    private val directHttp by lazy {
        http.newBuilder().readTimeout(10, TimeUnit.SECONDS).callTimeout(12, TimeUnit.SECONDS).build()
    }

    // 限制建立连接与两次读之间的空闲时间。持续传输的大图不应每隔十秒就从头下载，但卡死的镜像应尽早切换。
    private val streamingHttp by lazy {
        http.newBuilder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .callTimeout(95, TimeUnit.SECONDS)
            .build()
    }
    private val streamingMirror by lazy {
        mirrorHttp.newBuilder()
            .connectTimeout(3, TimeUnit.SECONDS)
            .readTimeout(6, TimeUnit.SECONDS)
            .callTimeout(95, TimeUnit.SECONDS)
            .build()
    }

    internal fun warmUp() {
        http
        mirrorHttp
        streamingMirror
        avatarHttp
    }

    // 大批 README 图片与评论区预取不能占满头像的网络队列。
    private val avatarDispatcher by lazy { Dispatcher().apply { maxRequests = 12; maxRequestsPerHost = 12 } }
    private val avatarPrefetch = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(3))

    private val avatarHttp by lazy {
        http.newBuilder()
            .dispatcher(avatarDispatcher)
            .connectTimeout(3, TimeUnit.SECONDS)
            .readTimeout(5, TimeUnit.SECONDS)
            .callTimeout(6, TimeUnit.SECONDS)
            .build()
    }

    private val avatarMirrorHttp by lazy {
        mirrorHttp.newBuilder()
            .dispatcher(avatarDispatcher)
            .connectTimeout(3, TimeUnit.SECONDS)
            .readTimeout(5, TimeUnit.SECONDS)
            .callTimeout(6, TimeUnit.SECONDS)
            .build()
    }

    private val cache = object : LruCache<String, Result>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Result) = value.bytes.size.coerceAtLeast(1)
    }

    /** 独立的用户头像字节缓存（6 MB，约 500+ 位作者），彻底隔离 README 大图/动图，永不被大图挤出内存 */
    private val avatarByteCache = object : LruCache<String, Result>(6 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Result) = value.bytes.size.coerceAtLeast(1)
    }

    private fun byteCache(isAvatar: Boolean) = if (isAvatar) avatarByteCache else cache

    /** 地址 → 失败时间；只保留最近一小段时间，网络恢复后自动重试 */
    private data class Failure(val at: Long, val missing: Boolean, val route: Deferred<Unit> = AppNetwork.routeChange)
    private val failed = LruCache<String, Failure>(256)
    private val animations = object : LruCache<String, AnimationFile>(160 * 1024 * 1024) {
        override fun sizeOf(key: String, value: AnimationFile) = value.size
        override fun entryRemoved(evicted: Boolean, key: String, oldValue: AnimationFile, newValue: AnimationFile?) {
            scope.launch { oldValue.file.delete() }
        }
    }

    internal fun animationFile(url: String): AnimationFile? = animations.get(cacheKey(url))

    /** 这张图上次是从哪个节点拿到的。字节缓存被淘汰后重下时直接命中正确的节点 */
    private val nodeMemo = object : LruCache<String, Pair<Long, String>>(MAX_NODE_MEMO) {}

    /** 已确认公开仓库中的 private-user-images 基础路径 → 不含 JWT 的 user-attachments 地址。 */
    private val publicAttachmentFallbacks = object : LinkedHashMap<String, String>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?): Boolean = size > 512
    }
    internal val publicAttachmentVersion = MutableStateFlow(0)
    private val privateImageUrlRegex = Regex("""https://private-user-images\.githubusercontent\.com/[^\s"'<>]+""")

    internal fun rememberPublicAttachment(url: String) {
        val fallback = ImageContent.publicUserAttachmentUrl(url) ?: return
        val base = url.substringBefore('?')
        val previous = synchronized(publicAttachmentFallbacks) { publicAttachmentFallbacks.put(base, fallback) }
        if (previous != fallback) {
            failed.remove(cacheKey(url))
            publicAttachmentVersion.value = publicAttachmentVersion.value + 1
        }
    }

    internal fun rememberPublicAttachments(html: String?) {
        if (html.isNullOrBlank() || "private-user-images.githubusercontent.com" !in html) return
        privateImageUrlRegex.findAll(html).forEach { match ->
            rememberPublicAttachment(match.value)
        }
    }

    internal fun publicAttachmentFallback(url: String): String? =
        synchronized(publicAttachmentFallbacks) { publicAttachmentFallbacks[url.substringBefore('?')] }

    internal fun hasPublicAttachmentFallback(url: String): Boolean =
        Net.rawMode != 2 && publicAttachmentFallback(url) != null

    fun clearCache() {
        cache.evictAll()
        avatarByteCache.evictAll()
        failed.evictAll()
        animations.evictAll()
        nodeMemo.evictAll()
        synchronized(publicAttachmentFallbacks) { publicAttachmentFallbacks.clear() }
        ImageContent.clearAvatarAliases()
    }

    internal class InFlight(val background: Boolean, val force: Boolean = false) {
        private val latch = CountDownLatch(1)
        var result: Result? = null
        var revision = 0L
        var interrupted = false
        fun await() = latch.await()
        fun done() = latch.countDown()
    }

    internal class Entry(
        @Volatile var target: String,
        val key: String,
        val generation: Int,
        val account: String?,
        diskTarget: String,
        val isAvatar: Boolean = false,
        val canonicalAvatar: String? = null,
    ) {
        val fileName by lazy(LazyThreadSafetyMode.PUBLICATION) { diskKey(diskTarget) }
        @Volatile
        var current = Version(this)
    }

    /** Held across both the network request and bitmap decoding so neither can publish an older revision. */
    internal class Version internal constructor(internal val entry: Entry, val refreshId: Long = 0) {
        val key: String get() = entry.key
        internal var flight: InFlight? = null
        internal var refreshPending = refreshId != 0L
        internal var refreshFailed = false
        internal var replaceDecoded = refreshPending
        // Starting a force request invalidates work in progress. Only success changes the cached content.
        internal var byteRevision = 0L
        internal var contentRevision = 0L
        internal val replacingBytes get() = flight?.let { it.force && it.result == null } == true
        internal var decodedRevision: Long? = null
        // 临时预览只跟随当前版本，不进入完整图片缓存或保存路径。
        val preview = MutableStateFlow<ByteArray?>(null)
        val largeCover = MutableStateFlow(false)

        inline fun <T> ifCurrent(block: () -> T): T? = synchronized(entry) {
            if (entry.current === this && sessionMatches(entry.generation, entry.account)) block() else null
        }
    }

    // Active requests and README refresh scopes retain their entries; ordinary, inactive URLs do not.
    private val entries = WeakHashMap<String, WeakReference<Entry>>()

    private fun sessionMatches(generation: Int, account: String?) =
        generation == Session.generation && account == Session.login

    private fun accountKey(target: String, generation: Int, account: String?) =
        "$generation:${account.orEmpty()}:$target"

    private fun entry(url: String, generation: Int, account: String?): Entry {
        val normalized = normalize(url)
        val avatarCanon = ImageContent.resolveAvatarCanonical(normalized)
        val isAvatar = avatarCanon != null
        val signedIdentity = if (isAvatar) null else ImageContent.stableSignedImageKey(normalized)
        val target = if (avatarCanon != null) {
            // 同一作者的所有查询参数/尺寸变体统一按 256px 拉取一次并共享同一份缓存，避免重复下载
            if (ImageContent.isNumericAvatarIdentity(avatarCanon)) "$avatarCanon?v=4&s=256"
            else "$avatarCanon?s=256"
        } else normalized
        val identity = avatarCanon ?: signedIdentity ?: normalized
        val key = accountKey(identity, generation, account)
        val disk = if (isAvatar) identity else diskTarget(identity, account)
        return synchronized(entries) {
            val existing = entries[key]?.get()
            if (existing != null) {
                if (signedIdentity != null && normalized != existing.target && !MediaProxy.hasExpiredToken(normalized)) {
                    existing.target = normalized
                    failed.remove(existing.key)
                }
                existing
            } else Entry(
                target = target,
                key = key,
                generation = generation,
                account = account,
                diskTarget = disk,
                isAvatar = isAvatar,
                canonicalAvatar = avatarCanon,
            ).also {
                // WeakHashMap keeps the original key object on replacement; retain the new entry's key instead.
                entries.remove(key)
                entries[key] = WeakReference(it)
            }
        }
    }

    internal fun version(url: String, generation: Int = Session.generation, account: String? = Session.login): Version =
        entry(url, generation, account).current

    internal fun beginReadmeRefresh(url: String, generation: Int, account: String?, refreshId: Long): Version? {
        if (!sessionMatches(generation, account)) return null
        val entry = entry(url, generation, account)
        return synchronized(entry) {
            if (!sessionMatches(generation, account) || entry.current.refreshId > refreshId) null
            else Version(entry, refreshId).also { entry.current = it }
        }
    }

    /** 仓库内的图片链接（github.com/o/r/blob|raw/ref/path）统一转成 raw 地址，便于走加速节点 */
    fun normalize(url: String): String = ImageContent.normalize(url)

    private fun avatarUrl(url: String, px: Int = 128): String? {
        val parsed = ImageContent.parseUrl(url) ?: return null
        if (parsed.first != "avatars.githubusercontent.com") return null
        val query = parsed.third.orEmpty().split('&').filter { part ->
            val key = part.substringBefore('=').trim().lowercase()
            part.isNotEmpty() && key != "s" && key != "size"
        }.toMutableList()
        query += "s=${if (px <= 128) 128 else 256}"
        val fragment = url.substringAfter('#', "").takeIf { '#' in url }
        val base = url.substringBefore('?').substringBefore('#')
        return base + "?" + query.joinToString("&") + (fragment?.let { "#$it" } ?: "")
    }

    fun cacheKey(url: String): String {
        val normalized = normalize(url)
        val identity = ImageContent.resolveAvatarCanonical(normalized)
            ?: ImageContent.stableSignedImageKey(normalized)
            ?: normalized
        return accountKey(identity, Session.generation, Session.login)
    }

    fun cached(url: String): Result? = cached(version(url))

    /** 在 entry 锁内同时取得字节和版本号。淘汰后从磁盘重读不改变版本号。 */
    internal class Source(val result: Result, val revision: Long)

    private fun memory(version: Version): Source? {
        if (version.replacingBytes) return null
        val memCache = byteCache(version.entry.isAvatar)
        val result = version.flight?.result?.takeUnless { it.coverOnly } ?: memCache.get(version.key) ?: return null
        val ttl = if (version.entry.isAvatar || Net.imageClass(version.entry.target) == "avatar") AVATAR_CACHE_TTL_MS else CACHE_TTL_MS
        if (SystemClock.elapsedRealtime() - result.fetchedAt <= ttl) return Source(result, version.byteRevision)
        memCache.remove(version.key)
        return null
    }

    internal fun cached(version: Version): Result? = cachedSource(version)?.result

    internal fun cachedSource(version: Version): Source? =
        cachedSourceDirect(version) ?: run {
            val canonical = ImageContent.decodeCamoCanonicalUrl(version.entry.target) ?: return@run null
            val fallback = cachedSourceDirect(version(canonical, version.entry.generation, version.entry.account)) ?: return@run null
            version.ifCurrent {
                byteCache(version.entry.isAvatar).put(version.key, fallback.result)
                Source(fallback.result, version.byteRevision)
            }
        }

    private fun cachedSourceDirect(version: Version): Source? {
        if (Thread.currentThread().isInterrupted) return null
        val revision = version.ifCurrent {
            memory(version)?.let { return it }
            if (version.replacingBytes) return null
            version.byteRevision
        } ?: return null
        return withDiskFile(version.entry.fileName) {
            version.ifCurrent {
                memory(version)?.let { return it }
                if (invalidDiskFiles.containsKey(version.entry.fileName) ||
                    version.byteRevision != revision || Thread.currentThread().isInterrupted
                ) return null
            } ?: return null
            val disk = readDiskCache(version.entry)
            version.ifCurrent {
                if (Thread.currentThread().isInterrupted) return null
                memory(version)?.let { return it }
                if (invalidDiskFiles.containsKey(version.entry.fileName) || version.byteRevision != revision) return null
                disk?.let {
                    byteCache(version.entry.isAvatar).put(version.key, it)
                    Source(it, revision)
                }
            }
        }
    }

    /**
     * 阻塞调用，必须在后台线程执行。
     *
     * 同一个地址的调用者共享整次下载和重试。预取失败不写入负缓存，前台可接手重试。
     */
    fun fetchResilient(url: String, force: Boolean = false): Result? = fetchResilient(version(url), force)?.result

    internal fun fetchResilient(
        version: Version,
        force: Boolean = false,
        readme: Boolean = false,
        diskChecked: Boolean = false,
        background: Boolean = false,
        limitedRace: Boolean = false,
        cover: Boolean = false,
    ): Source? = fetch(version, force, background, readme, diskChecked, limitedRace, cover)

    private fun fetch(
        version: Version,
        force: Boolean,
        background: Boolean,
        readme: Boolean = false,
        diskChecked: Boolean = false,
        limitedRace: Boolean = false,
        cover: Boolean = false,
    ): Source? {
        val target = version.entry.target
        val key = version.key
        if (Thread.currentThread().isInterrupted) return null
        val own = InFlight(background, force)
        val running = version.ifCurrent {
            if (readme && version.refreshFailed) return null
            version.flight ?: own.also {
                if (force && !version.refreshPending) {
                    // A bitmap may have survived its weak entry (e.g. a fit-width preview).
                    if (version.decodedRevision == null) version.decodedRevision = version.contentRevision
                    version.byteRevision++
                }
                version.flight = it
            }
        } ?: return null
        if (running !== own) {
            running.await()
            if (version.ifCurrent { true } != true) return null
            val needOriginal = running.result?.coverOnly == true && (!cover || force || readme)
            return if (needOriginal || running.interrupted || (!background && running.background && running.result == null)) {
                fetch(version, force = force && needOriginal, background = background, readme = readme,
                    limitedRace = limitedRace, cover = cover)
            } else running.result?.let { Source(it, running.revision) }
        }
        try {
            val refresh = version.ifCurrent { version.refreshPending } ?: return null
            if (force || refresh) {
                version.ifCurrent { failed.remove(key) }
                Net.clearImageTransientFailures(target)
            } else {
                animations.get(key)?.let {
                    if (System.nanoTime() - it.receivedNanos < TimeUnit.MILLISECONDS.toNanos(CACHE_TTL_MS) && it.file.isFile) return null
                    animations.remove(key)
                }
                val hit = if (diskChecked) version.ifCurrent { memory(version) } else cachedSource(version)
                if (hit != null) {
                    return version.ifCurrent {
                        own.result = hit.result
                        own.revision = hit.revision
                        hit
                    }
                }
                if (Thread.currentThread().isInterrupted) return null
                if (recentFailure(key) != null) return null
            }
            // 大量卡片并排加载时，每张封面不必同时占用四条线路。失败后仍可顺序补位。
            val window = if (limitedRace) 2 else RACE_WINDOW
            var route = AppNetwork.routeChange
            val allowPrefix = cover && !force && !refresh && !readme && !version.entry.isAvatar
            var network = fetchNetwork(version, force || refresh, background && !refresh, limitedRace, route, window, allowPrefix)
            if (route.isCompleted && network.result == null && network.animation == null && !network.missing && (!background || refresh)) {
                runBlocking { AppNetwork.awaitReconnect() }
                route = AppNetwork.routeChange
                network = fetchNetwork(version, force || refresh, background && !refresh, limitedRace, route, window, allowPrefix)
            }
            val r = network.result
            val animation = network.animation
            val writer = Any()
            val accepted = version.ifCurrent {
                if (Thread.currentThread().isInterrupted) return@ifCurrent false
                if (refresh) {
                    version.refreshPending = false
                    version.refreshFailed = r == null && animation == null
                    if (version.refreshFailed) version.replaceDecoded = false
                }
                own.result = r
                if (r?.coverOnly == true) {
                    // 静态帧不改变原图版本，不写原图内存和磁盘，也不能交给保存图片的调用者。
                    own.revision = version.byteRevision
                    failed.remove(key)
                    return@ifCurrent true
                }
                if (animation != null || r != null) {
                    version.preview.value = null
                    version.byteRevision++
                    own.revision = version.byteRevision
                    version.contentRevision = own.revision
                    invalidDiskFiles[version.entry.fileName] = writer
                    if (!version.entry.isAvatar && explicitDiskDir != null) {
                        ExploreThumbnails.invalidate(version.entry.fileName)
                    }
                    failed.remove(key)
                    if (animation != null) {
                        byteCache(version.entry.isAvatar).remove(key)
                        animations.put(key, animation)
                    } else {
                        animations.remove(key)
                        byteCache(version.entry.isAvatar).put(key, checkNotNull(r))
                    }
                } else if (!background || refresh) {
                    failed.put(key, Failure(SystemClock.elapsedRealtime(), network.missing, route))
                }
                true
            }
            if (accepted != true) {
                animation?.file?.delete()
                return null
            }
            if (animation != null) {
                val name = version.entry.fileName
                withDiskFile(name) {
                    if (invalidDiskFiles[name] === writer) {
                        val dir = resolveDiskDir() ?: return@withDiskFile
                        val file = File(dir, name)
                        if (file.delete() || (dir.canRead() && !file.exists())) invalidDiskFiles.remove(name, writer)
                    }
                }
                return null
            }
            if (r?.coverOnly == true) return Source(r, own.revision)
            if (r != null) {
                writeDiskCache(version, r, own.revision, writer)
                // 用户名头像 302 重定向到数字 ID 后，记录别名并双写规范键，让后续按用户名或 ID 都能命中缓存
                val finalUrl = network.finalUrl
                if (version.entry.isAvatar && !finalUrl.isNullOrBlank()) {
                    ImageContent.rememberAvatarRedirect(target, finalUrl)
                    val finalCanon = ImageContent.canonicalAvatarIdentity(finalUrl)
                    if (finalCanon != null && finalCanon != version.entry.canonicalAvatar &&
                        ImageContent.isNumericAvatarIdentity(finalCanon)) {
                        val finalVersion = version(finalCanon, version.entry.generation, version.entry.account)
                        if (finalVersion.key != version.key) {
                            val revision = finalVersion.ifCurrent {
                                invalidDiskFiles[finalVersion.entry.fileName] = writer
                                avatarByteCache.put(finalVersion.key, r)
                                finalVersion.byteRevision++
                                finalVersion.contentRevision = finalVersion.byteRevision
                                finalVersion.byteRevision
                            }
                            if (revision != null) {
                                diskMaintenanceScope.launch { writeDiskCache(finalVersion, r, revision, writer) }
                            }
                        }
                    }
                }
            } else if (!background || refresh) {
                val status = if (network.missing) "missing" else "unavailable"
                AppLog.warn("image", "[$status] " + tr("图片加载失败：") + target.substringBefore('?').take(200),
                    context = network.failure)
            }
            return version.ifCurrent { r?.let { Source(it, own.revision) } }
        } catch (e: InterruptedException) {
            own.interrupted = true
            throw e
        } finally {
            if (Thread.currentThread().isInterrupted) own.interrupted = true
            synchronized(version.entry) {
                version.largeCover.value = false
                version.flight = null
            }
            own.done()
        }
    }

    private fun recentFailure(key: String): Failure? {
        val failure = failed.get(key) ?: return null
        if ((!failure.missing && failure.route.isCompleted) || SystemClock.elapsedRealtime() - failure.at > FAIL_TTL_MS) {
            failed.remove(key)
            return null
        }
        return failure
    }

    internal fun isMissing(url: String): Boolean = recentFailure(cacheKey(url))?.missing == true

    /** 标记地址最近加载失败（测试或外部明确知道不可达时使用） */
    fun markFailed(url: String) {
        val key = cacheKey(normalize(url))
        failed.put(key, Failure(SystemClock.elapsedRealtime(), missing = false))
    }

    internal fun raceCandidatesForTarget(target: String, key: String = cacheKey(target)): List<Pair<String, String>> {
        val host = ImageContent.parseUrl(target)?.first
        if (host == "private-user-images.githubusercontent.com") {
            val expired = MediaProxy.hasExpiredToken(target)
            val fallback = if (Net.rawMode != 2) publicAttachmentFallback(target) else null
            val fallbackCandidates = if (fallback != null) {
                val fallbackPreferred = nodeMemo.get(key)?.takeIf { it.first == Net.mirrorGeneration }?.second
                    ?: Net.lastImageNode(fallback)
                prioritizeRaceCandidates(Net.imageCandidates(fallback), fallbackPreferred)
            } else emptyList()
            if (expired) {
                return fallbackCandidates
            }
            if (fallbackCandidates.isEmpty()) return listOf(Net.DIRECT.id to target)
            val merged = ArrayList<Pair<String, String>>(1 + fallbackCandidates.size)
            val seen = HashSet<String>()
            merged += Net.DIRECT.id to target
            seen += target
            var attachmentDirect: Pair<String, String>? = null
            for ((node, url) in fallbackCandidates) {
                if (node == Net.DIRECT.id) {
                    // JWT 未过期时，槽位 0 已经是直连签名地址；把会 302 回同一地址的 github.com 直连放到镜像之后，
                    // 让首轮 4 个竞速名额留给 1 个签名直连 + 3 个独立加速镜像。
                    attachmentDirect = "attachment-direct" to url
                } else if (seen.add(url)) {
                    merged += node to url
                }
            }
            attachmentDirect?.let { if (seen.add(it.second)) merged += it }
            return merged
        }
        val preferred = nodeMemo.get(key)?.takeIf { it.first == Net.mirrorGeneration }?.second
            ?: Net.lastImageNode(target)?.takeIf { Net.imageClass(target) in setOf("raw", "attachment") }
        val base = prioritizeRaceCandidates(Net.imageCandidates(target), preferred)
        val canonical = ImageContent.decodeCamoCanonicalUrl(target) ?: return base
        val extra = ArrayList<Pair<String, String>>()
        val seenUrls = base.mapTo(HashSet()) { it.second }
        // 若 camo 包裹的是 GitHub 徽章/raw 地址，同步把其可用加速候选纳入首轮竞速
        for ((node, url) in prioritizeRaceCandidates(Net.imageCandidates(canonical), preferred)) {
            val tag = if (node == Net.DIRECT.id && url == canonical) "canonical" else node
            if (seenUrls.add(url)) extra += tag to url
        }
        if (seenUrls.add(canonical)) extra += "canonical" to canonical
        return if (extra.isEmpty()) base else base + extra
    }

    private fun fetchNetwork(
        version: Version, force: Boolean, background: Boolean, limitedRace: Boolean,
        route: Deferred<Unit>, window: Int, cover: Boolean,
    ): Outcome {
        val target = version.entry.target
        val key = version.key
        val token = Session.token
        if (version.ifCurrent { true } != true) return Outcome(null, false)
        val mirrorGeneration = Net.mirrorGeneration
        val routes = raceCandidatesForTarget(target, key)
        if (routes.isEmpty()) {
            return Outcome(null, false, failure = if (MediaProxy.hasExpiredToken(target)) "expired token" else "no routes")
        }
        val raw = Net.imageClass(target) == "raw"
        val restricted = limitedRace || background
        val candidates = if (restricted || window < RACE_WINDOW) exploreCandidates(routes) else routes
        val outcomes = ConcurrentHashMap<String, Outcome>()
        val official = candidates.filter { isOfficialCandidate(it.first) }
        val hasPublicAttachmentFallback = ImageContent.parseUrl(target)?.first == "private-user-images.githubusercontent.com" &&
            candidates.any { it.first != Net.DIRECT.id }
        fun sourceMissing() = official.isNotEmpty() && !hasPublicAttachmentFallback && official.all { outcomes[it.first]?.missing == true }
        val effectiveWindow = if (raw) minOf(window, if (restricted) 2 else 3) else window
        val winner = retryImageLoad(
            maxAttempts = if (raw || background || candidates.size <= 1) 1 else 2,
            retryDelayMs = 300,
            isMissing = { route.isCompleted || sourceMissing() || version.ifCurrent { true } != true },
        ) { attempt ->
            val remaining = if (attempt == 0) candidates else candidates.filter { outcomes[it.first]?.missing != true }
            race(version, remaining, force || attempt != 0, outcomes, mirrorGeneration, route,
                effectiveWindow, cover, background)
        }
        if (token != Session.token || version.ifCurrent { true } != true) {
            winner?.second?.animation?.file?.delete()
            return Outcome(null, false)
        }
        if (winner == null) {
            val detail = (official + candidates.filterNot { isOfficialCandidate(it.first) })
                .take(6).joinToString(", ") { (node, _) ->
                    val outcome = outcomes[node]
                    "$node=${outcome?.code?.let { "HTTP $it" } ?: outcome?.failure ?: "no result"}"
                }
            return Outcome(null, false, if (sourceMissing()) 404 else null, failure = detail)
        }
        val (winningNode, outcome) = winner
        if (winningNode != "canonical" && winningNode != "attachment-direct") {
            val classifyTarget = if (winningNode != Net.DIRECT.id &&
                ImageContent.parseUrl(target)?.first == "private-user-images.githubusercontent.com"
            ) publicAttachmentFallback(target) ?: target else target
            Net.markImageOk(classifyTarget, winningNode, mirrorGeneration)
            nodeMemo.put(key, mirrorGeneration to winningNode)
        }
        return outcome
    }

    // 缩小并发窗口后，首轮仍给官方源和已选的加速线路各留一个位置。
    // 只调整现有候选的次序，私有仓库和直连模式不会增加任何线路。
    internal fun exploreCandidates(routes: List<Pair<String, String>>): List<Pair<String, String>> {
        if (routes.size <= 2) return routes
        val officialFirst = isOfficialCandidate(routes.first().first)
        val alternate = routes.indexOfFirst { isOfficialCandidate(it.first) != officialFirst }
        if (alternate <= 1) return routes
        return routes.toMutableList().apply { add(1, removeAt(alternate)) }
    }

    private fun isOfficialCandidate(node: String): Boolean = node == Net.DIRECT.id || node == Net.GITHUB_API_ID

    /**
     * 直连 (DIRECT) 和官方 API (GITHUB_API) 进入首轮竞速，无需等待前面的代理超时。
     */
    internal fun prioritizeRaceCandidates(
        candidates: List<Pair<String, String>>,
        preferred: String?,
    ): List<Pair<String, String>> {
        if (candidates.size <= 1) return candidates
        val result = candidates.sortedBy { if (preferred != null && it.first == preferred) 0 else 1 }.toMutableList()
        val directIdx = result.indexOfFirst { it.first == Net.DIRECT.id }
        if (directIdx >= RACE_WINDOW) {
            val direct = result.removeAt(directIdx)
            val insertPos = if (preferred != null && result.isNotEmpty() && result[0].first == preferred) 1 else 0
            result.add(insertPos.coerceAtMost(result.size), direct)
        }
        val apiIdx = result.indexOfFirst { it.first == Net.GITHUB_API_ID }
        if (apiIdx >= RACE_WINDOW) {
            val api = result.removeAt(apiIdx)
            val insertPos = if (result.size > 1) 1 else result.size
            result.add(insertPos, api)
        }
        return result
    }

    /** 后台静默预加载图片到磁盘与内存缓存 */
    fun prefetch(url: String) {
        if (url.isBlank()) return
        val generation = Session.generation
        val account = Session.login
        scope.launch {
            if (sessionMatches(generation, account)) {
                runCatching { fetch(version(url, generation, account), force = false, background = true) }
            }
        }
    }

    /** Prefetch a bounded, deduplicated set of avatar URLs in canonical 128px form. */
    fun prefetchAvatars(urls: Iterable<String>, maxCount: Int = 24) {
        if (maxCount <= 0) return
        val generation = Session.generation
        val account = Session.login
        val targets = canonicalAvatarPrefetchUrls(urls, maxCount)
        targets.forEach { target ->
            avatarPrefetch.launch {
                if (!sessionMatches(generation, account)) return@launch
                runCatching {
                    val version = version(target, generation, account)
                    if (cached(version) == null) fetch(version, force = false, background = true)
                }
            }
        }
    }

    internal fun canonicalAvatarPrefetchUrls(urls: Iterable<String>, maxCount: Int = 24): List<String> {
        if (maxCount <= 0) return emptyList()
        val targets = LinkedHashSet<String>()
        for (raw in urls) {
            val target = avatarUrl(raw) ?: continue
            targets += target
            if (targets.size >= maxCount) break
        }
        return targets.toList()
    }

    /**
     * 图片请求的短重试策略。
     *
     * 临时网络失败短暂等待后再试，已确认失效的地址立即结束。
     */
    internal fun <T> retryImageLoad(
        maxAttempts: Int,
        retryDelayMs: Long,
        isMissing: () -> Boolean,
        load: (attempt: Int) -> T?,
    ): T? {
        require(maxAttempts > 0)
        repeat(maxAttempts) { attempt ->
            val value = load(attempt)
            if (value != null) return value
            if (isMissing() || attempt == maxAttempts - 1) return null
            if (retryDelayMs > 0) {
                try {
                    Thread.sleep(retryDelayMs)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    return null
                }
            }
        }
        return null
    }

    private class Outcome(
        val result: Result?,
        val skipNode: Boolean,
        val code: Int? = null,
        val quarantineNode: Boolean = skipNode,
        val failure: String? = null,
        val finalUrl: String? = null,
        val animation: AnimationFile? = null,
    ) {
        val missing: Boolean get() = code == 404 || code == 410
    }

    /**
     * 候选节点并发竞速，谁先返回有效图片就用谁；某个节点失败后立刻补上下一个，
     * 同时最多 [RACE_WINDOW] 个请求。
     *
     * README 图片、头像往往分布在多个镜像上，单个节点动辄 1–2 秒才给出 403/404；
     * 串行尝试会让第一张图等上好几秒。竞速把等待压到「最快那个可用节点」的时间。
     */
    private fun race(
        version: Version,
        candidates: List<Pair<String, String>>,
        force: Boolean,
        outcomes: ConcurrentHashMap<String, Outcome>,
        mirrorGeneration: Long,
        route: Deferred<Unit>,
        window: Int,
        cover: Boolean,
        background: Boolean,
    ): Pair<String, Outcome>? {
        if (candidates.isEmpty()) return null
        val target = version.entry.target
        val host = ImageContent.parseUrl(target)?.first
        val raw = Net.imageClass(target) == "raw"
        val attachmentOrSigned = Net.imageClass(target) == "attachment" ||
            host == "private-user-images.githubusercontent.com" || host == "objects.githubusercontent.com"
        val streaming = raw || attachmentOrSigned || mimeOf(target) in setOf("image/webp", "image/gif")
        val initialSlots = minOf(window, candidates.size)
        val trackProgress = streaming || (!background && candidates.size > initialSlots)
        val lastProgress = AtomicLong(0)
        val winner = java.util.concurrent.atomic.AtomicReference<Pair<String, Outcome>?>(null)
        var next = 0
        val remaining = java.util.concurrent.atomic.AtomicInteger(candidates.size)
        val done = CountDownLatch(1)
        val calls = ArrayList<okhttp3.Call>()
        var stopped = false

        lateinit var settle: (String, Outcome) -> Unit
        val launch = object : Runnable {
            override fun run() {
                val (node, url) = synchronized(calls) {
                    if (stopped || route.isCompleted || winner.get() != null) return
                    var candidate = candidates.getOrNull(next++) ?: return
                    while (!Net.isNodeEnabled(candidate.first)) {
                        if (remaining.decrementAndGet() == 0) done.countDown()
                        candidate = candidates.getOrNull(next++) ?: return
                    }
                    candidate
                }
                val call = try {
                    val client = if (Net.imageClass(target) == "avatar") {
                        if (isOfficialCandidate(node)) avatarHttp else avatarMirrorHttp
                    } else when {
                        streaming -> if (isOfficialCandidate(node)) streamingHttp else streamingMirror
                        !isOfficialCandidate(node) -> mirrorHttp
                        candidates.size == 1 -> directHttp
                        else -> http
                    }
                    newCall(url, force, client)
                } catch (_: IllegalArgumentException) {
                    settle(node, Outcome(null, false, failure = "invalid image URL"))
                    return
                }
                synchronized(calls) {
                    if (stopped || winner.get() != null) return
                    calls.add(call)
                }
                call.enqueue(object : okhttp3.Callback {
                    override fun onFailure(call: okhttp3.Call, e: IOException) {
                        settle(node, Outcome(null, skipNode = true, quarantineNode = false, failure = e.javaClass.simpleName))
                    }

                    override fun onResponse(call: okhttp3.Call, response: okhttp3.Response) {
                        val outcome = runCatching { response.use {
                            if (cover && it.body.contentLength() >= 1024 * 1024) synchronized(calls) {
                                if (!stopped && winner.get() == null) version.largeCover.value = true
                            }
                            parse(call, it, url, if (trackProgress) lastProgress else null, cover) { frame ->
                                synchronized(calls) {
                                    if (!stopped && !route.isCompleted && winner.get() == null) {
                                        version.ifCurrent { version.preview.compareAndSet(null, frame) }
                                    }
                                }
                            }
                        } }
                            .getOrElse { Outcome(null, skipNode = true, quarantineNode = false, failure = it.javaClass.simpleName) }
                        settle(node, outcome)
                    }
                })
            }
        }

        settle = settle@{ node, outcome ->
            synchronized(calls) {
                if (stopped || route.isCompleted || winner.get() != null) {
                    outcome.animation?.file?.delete()
                    return@settle
                }
            }
            outcomes[node] = outcome
            if (Net.imageClass(target) == "avatar" && node == Net.DIRECT.id && outcome.result == null) {
                Net.markAvatarDirectFailed(mirrorGeneration)
            }
            if (outcome.result != null || outcome.animation != null) {
                if (winner.compareAndSet(null, node to outcome)) {
                    done.countDown()
                } else outcome.animation?.file?.delete()
                return@settle
            }
            val classifyTarget = if (node != Net.DIRECT.id && host == "private-user-images.githubusercontent.com") {
                publicAttachmentFallback(target) ?: target
            } else target
            if (shouldQuarantineImageNodeForTarget(classifyTarget, node, outcome.code)) {
                Net.markImageFail(classifyTarget, node, mirrorGeneration)
            } else if (outcome.skipNode && outcome.quarantineNode && node != Net.DIRECT.id && node != "attachment-direct") {
                // 临时 408/429/5xx 或连接中断只影响本次请求，不能把节点冷却两分钟。
                Net.markImageFail(classifyTarget, node, mirrorGeneration)
            } else if (outcome.skipNode && node != Net.DIRECT.id && node != Net.GITHUB_API_ID && node != "attachment-direct") {
                Net.markImageTransientFail(classifyTarget, node, mirrorGeneration)
            }
            // 这个节点没成，立刻补上下一个候选
            if (remaining.decrementAndGet() == 0) done.countDown() else launch.run()
        }

        val registration = route.invokeOnCompletion { done.countDown() }
        try {
            val start = System.nanoTime()
            val lastGoodRaw = if (raw) Net.lastImageNode(target) else null
            val hasGoodMirror = lastGoodRaw != null && !isOfficialCandidate(lastGoodRaw)
            if (raw && initialSlots > 1 && hasGoodMirror) {
                // 已有成功的镜像时先发主线路，100ms 无进展即补足剩余并发窗口（双镜像 + 兜底），新仓库冷图不再干等。
                launch.run()
                val staggerMs = if (background) 220L else 100L
                if (!done.await(staggerMs, TimeUnit.MILLISECONDS) && lastProgress.get() == 0L) {
                    repeat(initialSlots - 1) { launch.run() }
                }
            } else repeat(initialSlots) { launch.run() }
            // 前台仍有候选镜像且首轮线路 1.2s / 2.4s 仍未返回任何字节（常见于镜像 TCP 黑洞或冷回源卡死）时，
            // 提前追加候补节点竞速，把最差等待从 6~10s 压到 1~2s。
            var settled = done.count == 0L
            if (!settled && !background && candidates.size > initialSlots) {
                for (stepMs in longArrayOf(1_200L, 1_200L)) {
                    if (done.await(stepMs, TimeUnit.MILLISECONDS)) {
                        settled = true
                        break
                    }
                    if (lastProgress.get() == 0L) launch.run() else break
                }
            }
            if (!settled) {
                if (!streaming) {
                    val elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start)
                    done.await((25_000L - elapsedMs).coerceAtLeast(0L), TimeUnit.MILLISECONDS)
                } else {
                    val second = TimeUnit.SECONDS.toNanos(1)
                    val deadline = start + 95 * second
                    var until = start + 14 * second
                    while (!done.await((until - System.nanoTime()).coerceAtLeast(0), TimeUnit.NANOSECONDS)) {
                        val progress = lastProgress.get()
                        if (progress == 0L || System.nanoTime() >= deadline) break
                        until = minOf(deadline, progress + 10 * second)
                        if (until <= System.nanoTime()) break
                    }
                }
            }
            return winner.get()
        } finally {
            registration.dispose()
            synchronized(calls) {
                stopped = true
                calls.forEach { it.cancel() }
            }
        }
    }

    private fun isGitHubApiUrl(url: String): Boolean {
        val host = ImageContent.parseUrl(url)?.first ?: return false
        return host == "api.github.com" || host == Net.apiHost
    }

    private fun newCall(url: String, force: Boolean, client: okhttp3.OkHttpClient): okhttp3.Call {
        val b = Request.Builder().url(url)
        if (force) b.cacheControl(CacheControl.FORCE_NETWORK)
        if (isGitHubApiUrl(url)) {
            b.header("Accept", "application/vnd.github.raw")
        }
        return client.routed().newCall(b.build())
    }

    private fun parse(
        call: okhttp3.Call, resp: okhttp3.Response, url: String, progress: AtomicLong?,
        cover: Boolean, preview: (ByteArray) -> Unit,
    ): Outcome {
        if (!resp.isSuccessful) {
            return Outcome(
                result = null,
                skipNode = true,
                code = resp.code,
                quarantineNode = shouldQuarantineImageNode(resp.code, transportFailure = false, invalidBody = false),
            )
        }
        val type = resp.header("Content-Type")?.substringBefore(';')?.trim()?.lowercase()
        if (type != null && (type.startsWith("text/html") || type.startsWith("application/json"))) {
            return Outcome(null, true, failure = "HTML or JSON response")
        }
        val length = resp.body.contentLength()
        fun spool(input: java.io.InputStream, head: ByteArray = byteArrayOf(), next: Int = -1): Outcome {
            val dir = resolveDiskDir()?.parentFile?.let { File(it, "motion_cache") }
            val file = if (cover || dir == null || !(dir.isDirectory || dir.mkdirs() || dir.isDirectory)) null
                else AnimationFile.receive(dir, input, length, progress, head, next, preview)
            return if (file != null) Outcome(null, false, animation = file)
                else Outcome(null, true, quarantineNode = false, failure = "image too large")
        }
        if (length > MAX_BYTES) return spool(resp.body.byteStream())
        val prefix = if (cover && (length < 0 || length >= 128 * 1024)) CoverPrefix() else null
        var overflow: Outcome? = null
        val bytes = resp.body.byteStream().use { input ->
            ImageContent.readLimited(input, MAX_BYTES, progress, length, prefix,
                onOverflow = { head, next -> overflow = spool(input, head, next) },
                onFirstFrame = preview.takeIf { type == "image/webp" || type == "image/gif" ||
                    mimeOf(url)?.let { it == "image/webp" || it == "image/gif" } == true })
                .also {
                    // 不等关闭响应时再尝试排空剩余数据。预览一旦完整就释放这条流和下载名额。
                    if (prefix?.partial == true) call.cancel()
                }
        } ?: return overflow ?: Outcome(null, true, quarantineNode = false, failure = "invalid image length")
        if (bytes.isEmpty() || looksLikeHtml(bytes)) return Outcome(null, true, failure = "empty or HTML response")
        val mime = mimeOf(url, bytes) ?: return Outcome(null, true, failure = "unrecognized image data")
        return Outcome(Result(bytes, mime, coverOnly = prefix?.partial == true), false, finalUrl = resp.request.url.toString())
    }

    private fun looksLikeHtml(b: ByteArray): Boolean {
        val head = String(b, 0, minOf(b.size, 64), Charsets.ISO_8859_1).trimStart().lowercase()
        return head.startsWith("<!doctype html") || head.startsWith("<html")
    }

    /** 由扩展名或文件头判断类型；raw 地址有时返回 text/plain 或 octet-stream */
    fun mimeOf(url: String, bytes: ByteArray? = null): String? = ImageContent.mimeOf(url, bytes)

    fun extOf(mime: String?): String = when (mime) {
        "image/png" -> "png"
        "image/jpeg" -> "jpg"
        "image/gif" -> "gif"
        "image/webp" -> "webp"
        "image/svg+xml" -> "svg"
        "image/avif" -> "avif"
        "image/bmp" -> "bmp"
        else -> "png"
    }
}

/**
 * 只有明确的鉴权/内容不兼容才把镜像加入短暂冷却。
 * 408、429、5xx 和连接中断通常是瞬时状态，必须留给下一张图片继续尝试。
 */
internal fun shouldQuarantineImageNode(code: Int?, transportFailure: Boolean, invalidBody: Boolean): Boolean {
    if (transportFailure) return false
    if (invalidBody) return true
    return code == 401 || code == 403 || code == 451
}

/** Avatar and user-attachment mirrors returning 400/404 are incompatible and disabled for that class. */
internal fun shouldQuarantineImageNodeForTarget(target: String, node: String, code: Int?): Boolean =
    Net.imageClass(target) in setOf("avatar", "attachment") &&
        node != Net.DIRECT.id && node != Net.GITHUB_API_ID && node != "attachment-direct" &&
        code in setOf(400, 404)
