package com.mobilegh.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

/**
 * 视频播放的线路选择与 GitHub 裸附件链接类型探测。
 *
 * 播放器按 Range 流式读取，转发类加速节点同样支持 Range（实测返回 206），所以公开附件与 raw 视频均可走加速。
 * 已确认公开仓库的 `private-user-images` 视频也会映射到不含 JWT 的 `user-attachments/assets/<uuid>` 参与加速兜底，
 * 避免 5 分钟 JWT 过期或直连 S3 超时导致无法播放。
 */
object VideoRoute {
    private const val PROBE_LIMIT = 4
    private const val PROBE_TIMEOUT_SECONDS = 6L
    private const val KIND_CACHE_LIMIT = 256

    enum class AssetKind { Video, Image, Other }

    private val kindCache = object : LinkedHashMap<String, AssetKind>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, AssetKind>?): Boolean = size > KIND_CACHE_LIMIT
    }

    /** 探测用的客户端：不带 Token 拦截器，只走应用的线路设置 */
    private val probeClient by lazy {
        OkHttpClient.Builder().proxySelector(AppNetwork.proxySelector())
            .connectTimeout(PROBE_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .readTimeout(PROBE_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .callTimeout(PROBE_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .retryOnConnectionFailure(false)
            .build()
            .routed()
    }

    /** 给播放器使用的流式客户端：复用应用代理/DNS 与跨协议重定向，避免系统默认 HttpURLConnection 无法播放。 */
    internal val streamClient by lazy {
        OkHttpClient.Builder().proxySelector(AppNetwork.proxySelector())
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .retryOnConnectionFailure(true)
            .build()
            .routed()
    }

    fun cachedAssetKind(url: String): AssetKind? = synchronized(kindCache) { kindCache[url] }

    /** 探测无扩展名的 `github.com/user-attachments/assets/<uuid>` 实际 MIME 类型（视频 / 图片 / 其他）。 */
    suspend fun probeAssetKind(url: String): AssetKind = withContext(Dispatchers.IO) {
        cachedAssetKind(url)?.let { return@withContext it }
        val candidates = Net.imageCandidates(url).map { it.second }.distinct().take(PROBE_LIMIT)
        val targets = if (candidates.isEmpty()) listOf(url) else candidates
        var detected: AssetKind? = null
        coroutineScope {
            val results = Channel<AssetKind?>(targets.size)
            val jobs = targets.map { target -> launch { results.send(probeMimeKind(target)) } }
            try {
                repeat(targets.size) {
                    val kind = results.receive()
                    if (kind != null) {
                        detected = kind
                        return@coroutineScope
                    }
                }
            } finally {
                jobs.forEach { it.cancel() }
                results.cancel()
            }
        }
        val finalKind = detected ?: AssetKind.Other
        if (detected != null) synchronized(kindCache) { kindCache[url] = finalKind }
        finalKind
    }

    private suspend fun probeMimeKind(url: String): AssetKind? = try {
        probeClient.newCall(
            Request.Builder().url(url)
                .header("Range", "bytes=0-0")
                .header("Accept-Encoding", "identity")
                .header("User-Agent", "MobileGH/1.0 (Android)")
                .build(),
        ).await().use { resp ->
            if (resp.code !in setOf(200, 206)) return null
            val contentType = resp.header("Content-Type").orEmpty().lowercase()
            when {
                contentType.startsWith("video/") -> AssetKind.Video
                contentType.startsWith("image/") -> AssetKind.Image
                contentType.isNotBlank() && !contentType.startsWith("text/html") -> AssetKind.Other
                else -> null
            }
        }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }

    /** 返回播放器应当加载的地址：找到可用的加速节点就用它，否则返回 [src] 原样 */
    suspend fun pick(src: String): String = withContext(Dispatchers.IO) {
        if (!src.startsWith("http://", true) && !src.startsWith("https://", true)) return@withContext src
        val publicFallback = ImageFetch.publicAttachmentFallback(src)
        val proxyCandidates = buildList {
            val baseTarget = publicFallback ?: src
            Net.imageCandidates(baseTarget).filter { it.first != Net.DIRECT.id }.take(PROBE_LIMIT).forEach { add(it.second) }
            if (publicFallback != null && MediaProxy.hasExpiredToken(src)) add(publicFallback)
        }.distinct()
        if (proxyCandidates.isEmpty()) return@withContext src
        firstPlayable(proxyCandidates, ::canRange) ?: if (publicFallback != null && MediaProxy.hasExpiredToken(src)) publicFallback else src
    }

    internal suspend fun firstPlayable(urls: List<String>, probe: suspend (String) -> Boolean): String? =
        coroutineScope {
            val results = Channel<String?>(urls.size)
            val jobs = urls.map { url -> launch { results.send(url.takeIf { probe(it) }) } }
            try {
                repeat(urls.size) { results.receive()?.let { return@coroutineScope it } }
                null
            } finally {
                jobs.forEach { it.cancel() }
                results.cancel()
            }
        }

    /** 能否按 Range 取到视频流（206 或 200 视频 MIME）。只取 1 个字节，失败或超时都视为不可用 */
    private suspend fun canRange(url: String): Boolean = try {
        probeClient.newCall(
            Request.Builder().url(url)
                .header("Range", "bytes=0-0")
                .header("Accept-Encoding", "identity")
                .header("User-Agent", "MobileGH/1.0 (Android)")
                .build(),
        ).await().use { resp ->
            val ct = resp.header("Content-Type").orEmpty().lowercase()
            (resp.code == 206 || (resp.code == 200 && ct.startsWith("video/"))) && !ct.startsWith("text/html")
        }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        false
    }
}
