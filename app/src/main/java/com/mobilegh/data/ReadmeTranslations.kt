package com.mobilegh.data

import java.io.File
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 仅缓存公开 README 的译文。一个仓库分支一份密文，原文只参与计算索引。 */
internal class ReadmeTranslations(
    document: String,
    target: String,
) {
    companion object {
        private const val TTL = 6 * 60 * 60_000L
        private const val MAX_FILE = 512 * 1024
        private const val MAX_TOTAL = 8 * 1024 * 1024
        private val disk = Dispatchers.IO.limitedParallelism(1)
        private val writer = CoroutineScope(SupervisorJob() + disk)
        private val epoch = AtomicLong()
        private var directory: File? = null

        fun init(cacheDir: File) {
            directory = File(cacheDir, "readme-translations-v1")
        }

        fun clear() {
            epoch.incrementAndGet()
            val root = directory ?: return
            writer.launch { root.deleteRecursively() }
        }
    }

    private val generation = Session.generation
    private val revision = TranslationEngine.configRevision
    private val version = epoch.get()
    private val provider = TranslationEngine.provider
    private val scope = browseKey(
        Net.apiBase, Session.login, document, target, provider,
        if (provider == TranslationProviderKind.CustomAi) browseKey(TranslationEngine.activeChannel?.id, TranslationEngine.aiBaseUrl, TranslationEngine.aiModel, TranslationEngine.aiReasoning) else null,
    )
    private val file by lazy { directory?.let { File(it, scope.snapshotDigest()) } }
    private val entries = LinkedHashMap<String, String>()
    private var pending = false

    private fun current() = version == epoch.get() && generation == Session.generation &&
        revision == TranslationEngine.configRevision

    suspend fun restore() = withContext(disk) {
        val source = file ?: return@withContext
        if (!current() || !source.isFile) return@withContext
        if (System.currentTimeMillis() - source.lastModified() !in 0..TTL || source.length() !in 1L..MAX_FILE.toLong()) {
            source.delete()
            return@withContext
        }
        val saved = runCatching {
            Api.plain.decodeFromString<Map<String, String>>(Crypto.decrypt(source.readText()))
        }.getOrNull() ?: return@withContext
        if (current()) synchronized(entries) { entries.putAll(saved) }
    }

    fun read(source: String, text: String): String? {
        if (!current()) return null
        val key = browseKey(source, text).snapshotDigest()
        return synchronized(entries) { entries[key] }
    }

    fun put(source: String, text: String, value: String) {
        if (!current() || value.isBlank() || value.length > 12_288) return
        val key = browseKey(source, text).snapshotDigest()
        synchronized(entries) {
            if (entries.put(key, value) == value || pending) return
            pending = true
        }
        // 离开页面不取消已经译好的段落。短时间内返回的多批译文合并写入。
        writer.launch {
            delay(300)
            val destination = file ?: return@launch
            if (!current()) return@launch
            val snapshot = synchronized(entries) {
                pending = false
                var size = entries.values.sumOf { it.length * 3 + 80 }
                val iterator = entries.values.iterator()
                while (size > MAX_FILE * 3 / 4 && iterator.hasNext()) {
                    size -= iterator.next().length * 3 + 80
                    iterator.remove()
                }
                entries.toMap()
            }
            runCatching {
                val bytes = Crypto.encrypt(Api.plain.encodeToString(snapshot)).encodeToByteArray()
                if (bytes.size > MAX_FILE) return@runCatching
                destination.replaceSnapshot(bytes, isCurrent = ::current)
                var used = 0L
                val now = System.currentTimeMillis()
                destination.parentFile?.listFiles()?.sortedByDescending { it.lastModified() }?.forEach {
                    used += it.length()
                    if (used > MAX_TOTAL || now - it.lastModified() > TTL) it.delete()
                }
            }
        }
    }
}
