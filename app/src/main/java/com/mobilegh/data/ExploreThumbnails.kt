package com.mobilegh.data

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** 只保存已通过封面检查的静态小图。原图、动画和保存图片仍使用 ImageFetch。 */
internal object ExploreThumbnails {
    private const val EDGE = 512
    private const val MAX_FILE = 256 * 1024
    private const val HEADER = 64 // snapshotDigest 的十六进制文本
    private const val MAX_BYTES = 24 * 1024 * 1024
    private const val MAX_AGE = 7 * 24 * 60 * 60_000L
    private val disk = Dispatchers.IO.limitedParallelism(1)
    private val decoder = Dispatchers.Default.limitedParallelism(2)
    private val encoder = Dispatchers.Default.limitedParallelism(1)
    private val scope = CoroutineScope(SupervisorJob() + disk)
    private val writing = ConcurrentHashMap.newKeySet<String>()
    private val capacity = Semaphore(6)
    private class Cached(val stamp: String, val bitmap: Bitmap)
    private val memory = object : LruCache<String, Cached>(4 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Cached) = value.bitmap.allocationByteCount
    }

    // 文件名单独按原图寻址，刷新同一 URL 时无须扫描整个目录。文件头校验账号、来源、分支和推送版本。
    internal class Key(
        val version: ImageFetch.Version,
        private val repo: Repo,
        private val slot: BrowseSlot<*>,
        private val url: String,
    ) {
        private val revision = slot.version()
        val name get() = version.entry.fileName
        val stamp by lazy { browseKey(slot.key, repo.pushedAt, url).snapshotDigest() }

        fun current() = slot.current() && slot.version() == revision && !Net.isPrivate(repo.owner.login, repo.name) &&
            !MediaProxy.hasExpiredToken(url) &&
            version.ifCurrent { !version.refreshPending && !version.replacingBytes } == true
    }

    fun key(repo: Repo, slot: BrowseSlot<*>, url: String, version: ImageFetch.Version): Key? {
        if (repo.visibility != "public" || repo.isPrivate || version.entry.isAvatar || !slot.current()) return null
        return Key(version, repo, slot, url)
    }

    // 文件索引和发布、删除都在同一磁盘队列中执行。冷启动只列一次目录。
    private val directory get() = File(Api.cacheDir, "explore-thumbnails")
    private class ThumbnailFile(val size: Long) {
        val reader = Mutex()
    }
    private var files: LinkedHashMap<String, ThumbnailFile>? = null
    private fun index() = files ?: LinkedHashMap<String, ThumbnailFile>(64, 0.75f, true).also { map ->
        directory.listFiles()?.filter { it.name.length == HEADER && it.isFile }
            ?.map { it to it.lastModified() }?.sortedBy { it.second }
            ?.forEach { (file, _) -> map[file.name] = ThumbnailFile(file.length()) }
        files = map
    }

    fun dropMemory() = memory.evictAll()

    fun clear() {
        dropMemory()
        scope.launch {
            files = null
            directory.deleteRecursively()
        }
    }

    fun invalidate(name: String) {
        memory.remove(name)
        scope.launch {
            if (files?.remove(name) != null || files == null) File(directory, name).delete()
            memory.remove(name)
        }
    }

    fun peek(key: Key): Bitmap? {
        if (memory.size() == 0) return null
        val cached = memory.get(key.name) ?: return null
        return cached.bitmap.takeIf { cached.stamp == key.stamp && key.current() }
    }

    suspend fun read(key: Key): Bitmap? {
        peek(key)?.let { return it }
        return withContext(disk) {
            if (!key.current()) return@withContext null
            val sizes = index()
            val entry = sizes[key.name] ?: return@withContext null
            // 同一文件的预取和展示共用解码结果。不同文件可并行解码，索引仍只在磁盘队列修改。
            entry.reader.withLock {
                val version = key.version
                val revision = version.ifCurrent { version.contentRevision } ?: return@withLock null
                fun current() = files === sizes && sizes[key.name] === entry && key.current() &&
                    version.ifCurrent { version.contentRevision == revision } == true
                if (!current()) return@withLock null
                peek(key)?.let { return@withLock it }
                val file = File(directory, key.name)
                val bitmap = try {
                    val size = entry.size
                    if (size <= HEADER || size > MAX_FILE || file.length() != size ||
                        System.currentTimeMillis() - file.lastModified() !in 0..MAX_AGE) null
                    else {
                        val bytes = file.readBytes()
                        if (bytes.size != size.toInt() || bytes.decodeToString(0, HEADER) != key.stamp) return@withLock null
                        withContext(decoder) { decode(bytes) }
                    }
                } catch (_: IOException) {
                    null
                }
                // 解码期间可能发生同 URL 替换、清缓存或切换账号。
                if (!current()) return@withLock null
                if (bitmap == null) {
                    sizes.remove(key.name)
                    file.delete()
                } else memory.put(key.name, Cached(key.stamp, bitmap))
                bitmap
            }
        }
    }

    private fun decode(bytes: ByteArray): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, HEADER, bytes.size - HEADER, bounds)
        if (bounds.outWidth !in 1..EDGE || bounds.outHeight !in 1..EDGE) return null
        return BitmapFactory.decodeByteArray(bytes, HEADER, bytes.size - HEADER)?.also { it.prepareToDraw() }
    }

    // 不阻塞第一帧，也不让快速滑过的卡片把大量原始位图留在编码队列中。
    fun save(key: Key, source: Bitmap) {
        val version = key.version
        val revision = version.ifCurrent { version.contentRevision } ?: return
        // 封面专用的首帧不会进入原图缓存，卡片进入视口时应能直接接手，不等压缩写盘。
        if (maxOf(source.width, source.height) <= EDGE && key.current()) {
            version.ifCurrent {
                if (version.contentRevision == revision) memory.put(key.name, Cached(key.stamp, source))
            }
        }
        if (source.allocationByteCount > 4 * 1024 * 1024 || !capacity.tryAcquire()) return
        if (!writing.add(key.stamp)) {
            capacity.release()
            return
        }
        scope.launch(encoder) {
            fun current() = key.current() && version.ifCurrent { version.contentRevision == revision } == true
            try {
                if (!current()) return@launch
                val bytes = encode(key, source) ?: return@launch
                withContext(disk) {
                    if (!current()) return@withContext
                    val sizes = index()
                    File(directory, key.name).replaceSnapshot(bytes, isCurrent = ::current)
                    if (!current()) return@withContext
                    sizes[key.name] = ThumbnailFile(bytes.size.toLong())
                    var total = sizes.values.sumOf { it.size }
                    while (total > MAX_BYTES || sizes.size > 512) {
                        val name = sizes.keys.first()
                        total -= sizes.remove(name)?.size ?: 0L
                        File(directory, name).delete()
                    }
                }
            } catch (_: IOException) {
                // 缓存空间不足不影响正常显示。
            } finally {
                writing.remove(key.stamp)
                capacity.release()
            }
        }
    }

    @Suppress("DEPRECATION") // 兼容 Android 8 到 10，WebP 保留透明通道。
    private fun encode(key: Key, source: Bitmap): ByteArray? {
        val edge = maxOf(source.width, source.height)
        val bitmap = if (edge <= EDGE) source else Bitmap.createScaledBitmap(
            source, source.width * EDGE / edge, source.height * EDGE / edge, true,
        )
        try {
            val output = ByteArrayOutputStream()
            output.write(key.stamp.encodeToByteArray())
            if (!bitmap.compress(Bitmap.CompressFormat.WEBP, 86, output) || output.size() > MAX_FILE) return null
            return output.toByteArray()
        } finally {
            if (bitmap !== source) bitmap.recycle()
        }
    }
}
