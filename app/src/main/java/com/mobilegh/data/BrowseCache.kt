package com.mobilegh.data

import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.serializer

internal fun browseKey(vararg parts: Any?): String = buildString {
    for (part in parts) {
        val text = part?.toString()
        append(text?.length ?: -1).append(':').append(text.orEmpty())
    }
}

internal fun repoGroup(owner: String, name: String, kind: String = RepoWrite.CODE) =
    browseKey(owner.lowercase(), name.lowercase(), kind)

internal class BrowseCodec<T>(val encode: (T) -> String, val decode: (String) -> T) {
    constructor(serializer: KSerializer<T>) : this(
        { Api.plain.encodeToString(serializer, it) },
        { Api.plain.decodeFromString(serializer, it) },
    )
}

internal class BrowseValue<T>(val data: T, val savedAt: Long)

internal class BrowseSlot<T>(
    private val store: BrowseStore,
    val key: String,
    val codec: BrowseCodec<T>,
    private val freshMs: Long,
    private val generation: Int = Session.generation,
    private val base: String = Api.BASE,
) {
    fun current() = generation == Session.generation && base == Api.BASE
    fun stale(value: BrowseValue<T>) = System.currentTimeMillis() - value.savedAt !in 0..freshMs
    fun peek() = store.peek(this)
    fun mayHaveSnapshot() = store.mayHaveSnapshot(key)
    suspend fun read() = store.read(this)
    fun version() = store.version(key)
    fun save(value: T, version: Long = version()) = store.save(this, value, version)
    fun discardIfGone(failure: Throwable): Boolean {
        val code = (failure as? ApiException)?.code ?: return false
        if (code != 404 && code != 410 && !(code == 401 && Session.authExpired)) return false
        store.invalidate(key)
        return true
    }
}

internal object BrowseCache {
    const val FRESH_MS = 120_000L
    private var store: BrowseStore? = null

    fun init(root: File) {
        store = BrowseStore(File(root, "browse-v1"))
    }

    fun <T> slot(group: String, key: String, codec: BrowseCodec<T>, freshMs: Long = FRESH_MS) =
        store?.slot(group, browseKey(Session.login?.lowercase(), Api.BASE, key), codec, freshMs)

    inline fun <reified T> slot(group: String, key: String, freshMs: Long = FRESH_MS) =
        slot(group, key, BrowseCodec(serializer<T>()), freshMs)

    fun invalidate(vararg groups: String) = store?.invalidate(groups.map(String::snapshotDigest), keepData = false)
    fun expire(vararg groups: String) = store?.invalidate(groups.map(String::snapshotDigest), keepData = true)
    fun dropMemory() = store?.dropMemory()
    fun clear() = store?.let {
        it.invalidate("")
        ExploreThumbnails.clear()
        ReadmeTranslations.clear()
    }
}

internal class BrowseStore(
    private val directory: File,
    private val maxMemoryBytes: Int = 6 * 1024 * 1024,
    private val maxDiskBytes: Long = 64L * 1024 * 1024,
) {
    private val disk = Dispatchers.IO.limitedParallelism(1)
    private val readers = Dispatchers.IO.limitedParallelism(2)
    private val writer = CoroutineScope(SupervisorJob() + disk)
    private class Decode(val key: String)
    private val decoding = mutableSetOf<Decode>()
    private var snapshotKeys: MutableSet<String>? = null
    private class MemoryEntry(var snapshot: BrowseValue<*>, val bytes: Int)
    private val memory = LinkedHashMap<String, MemoryEntry>(64, 0.75f, true)
    private var memoryBytes = 0
    private val pending = mutableMapOf<String, MemoryEntry>()
    private val invalidating = mutableSetOf<Long>()
    private val revisions = mutableMapOf<String, Long>()
    private var revision = 0L
    private var cleared = 0L
    private var bytesUntilTrim = 0

    init {
        writer.launch {
            val keys = runCatching {
                if (directory.exists()) directory.list()?.toMutableSet() else mutableSetOf()
            }.getOrNull() ?: return@launch
            synchronized(this@BrowseStore) {
                keys.addAll(pending.keys)
                snapshotKeys = keys
            }
        }
    }

    @Synchronized
    fun mayHaveSnapshot(key: String) = snapshotKeys?.contains(key) != false || memory.containsKey(key)

    fun <T> slot(group: String, key: String, codec: BrowseCodec<T>, freshMs: Long = BrowseCache.FRESH_MS) =
        BrowseSlot(this, group.snapshotDigest() + "-" + key.snapshotDigest(), codec, freshMs)

    @Synchronized
    fun version(key: String) = maxOf(cleared, revisions[key.substringBefore('-')] ?: 0L, revisions[key] ?: 0L)

    @Synchronized
    fun dropMemory() {
        memory.clear()
        memoryBytes = 0
    }

    @Synchronized
    @Suppress("UNCHECKED_CAST")
    fun <T> peek(slot: BrowseSlot<T>): BrowseValue<T>? =
        if (slot.current()) memory[slot.key]?.snapshot as BrowseValue<T>? else null

    private fun remember(key: String, value: MemoryEntry) {
        memoryBytes -= memory.remove(key)?.bytes ?: 0
        if (value.bytes > maxMemoryBytes || value.bytes > MAX_ENTRY_BYTES) return
        memory[key] = value
        memoryBytes += value.bytes
        while (memory.size > 384 || memoryBytes > maxMemoryBytes) {
            memoryBytes -= memory.remove(memory.keys.first())!!.bytes
        }
    }

    suspend fun <T> read(slot: BrowseSlot<T>): BrowseValue<T>? {
        val ticket = Decode(slot.key)
        val version: Long
        val dispatcher = synchronized(this) {
            version = slot.version()
            decoding.add(ticket)
            val ready = snapshotKeys?.contains(slot.key) == true && slot.key !in pending && version !in invalidating
            if (ready) readers else disk
        }
        val file = File(directory, slot.key)
        try {
            return withContext(dispatcher) {
                synchronized(this@BrowseStore) {
                    if (!slot.current() || slot.version() != version) return@withContext null
                    peek(slot)?.let { return@withContext it }
                    if (ticket !in decoding) return@withContext null
                }
                val size = file.length()
                if (size !in 1..MAX_ENTRY_BYTES || !file.isFile) return@withContext null
                val savedAt = file.lastModified()
                val value = withContext(readers) { BrowseValue(slot.codec.decode(file.readText()), savedAt) }
                synchronized(this@BrowseStore) {
                    if (!slot.current() || slot.version() != version) null
                    else peek(slot) ?: value.takeIf { ticket in decoding }?.also {
                        remember(slot.key, MemoryEntry(it, size.toInt()))
                    }
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return withContext(disk) {
                val canDelete = synchronized(this@BrowseStore) {
                    ticket in decoding && slot.current() && slot.version() == version
                }
                if (canDelete) runCatching { file.delete() }
                peek(slot)
            }
        } finally {
            synchronized(this) { decoding.remove(ticket) }
        }
    }

    @Synchronized
    fun <T> save(slot: BrowseSlot<T>, data: T, version: Long) {
        if (!slot.current() || slot.version() != version) return
        val key = slot.key
        snapshotKeys?.add(key)
        decoding.removeAll { it.key == key }
        val savedAt = System.currentTimeMillis()
        val entry = MemoryEntry(BrowseValue(data, savedAt), memory[key]?.bytes ?: 4096)
        remember(key, entry)
        pending[key] = entry
        writer.launch {
            runCatching {
                try {
                    if (synchronized(this@BrowseStore) { pending[key] !== entry }) return@launch
                    val bytes = slot.codec.encode(data).encodeToByteArray()
                    synchronized(this@BrowseStore) {
                        if (memory[key] === entry) remember(key, MemoryEntry(entry.snapshot, bytes.size))
                    }
                    val target = File(directory, key)
                    if (bytes.size > MAX_ENTRY_BYTES) {
                        target.delete()
                        return@launch
                    }
                    target.replaceSnapshot(bytes, savedAt)
                    bytesUntilTrim -= bytes.size
                } finally {
                    synchronized(this@BrowseStore) {
                        if (pending[key] === entry) pending.remove(key)
                    }
                }
                if (bytesUntilTrim <= 0) trim()
            }
        }
    }

    fun invalidate(prefix: String, keepData: Boolean = false) = invalidate(listOf(prefix), keepData)

    @Synchronized
    fun invalidate(prefixes: List<String>, keepData: Boolean) {
        fun matches(key: String) = prefixes.any { key.startsWith(it) }
        val invalidation = ++revision
        invalidating.add(invalidation)
        if ("" in prefixes) {
            cleared = revision
            revisions.clear()
        } else prefixes.forEach { revisions[it] = revision }
        if (!keepData) {
            pending.keys.removeAll(::matches)
            snapshotKeys?.removeAll(::matches)
        }
        val entries = memory.entries.iterator()
        while (entries.hasNext()) {
            val entry = entries.next()
            if (!matches(entry.key)) continue
            val value = entry.value
            if (keepData) value.snapshot = BrowseValue(value.snapshot.data, 0)
            else {
                memoryBytes -= value.bytes
                entries.remove()
            }
        }
        writer.launch {
            runCatching {
                directory.listFiles()?.forEach {
                    if (matches(it.name)) {
                        if (keepData) it.setLastModified(1L) else it.delete()
                    }
                }
            }
            synchronized(this@BrowseStore) { invalidating.remove(invalidation) }
        }
    }

    private fun trim() {
        val files = directory.listFiles() ?: return
        var size = files.sumOf { it.length() }
        if (size > maxDiskBytes || files.size > 2048) {
            var count = files.size
            val oldest = files.map { it to it.lastModified() }.sortedBy { it.second }
            for ((file, _) in oldest) {
                if (size <= maxDiskBytes * 9 / 10 && count <= 1900) break
                val bytes = file.length()
                if (file.delete()) {
                    synchronized(this) { if (file.name !in pending) snapshotKeys?.remove(file.name) }
                    size -= bytes
                    count--
                }
            }
        }
        bytesUntilTrim = minOf(1024 * 1024L, maxDiskBytes - size).coerceAtLeast(0).toInt()
    }

    private companion object {
        const val MAX_ENTRY_BYTES = 4L * 1024 * 1024
    }
}
