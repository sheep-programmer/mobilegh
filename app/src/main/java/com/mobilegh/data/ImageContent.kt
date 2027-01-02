package com.mobilegh.data

import java.io.InputStream
import java.util.concurrent.ConcurrentHashMap

/** 不依赖 Android 的图片地址、格式及限读校验。 */
internal object ImageContent {
    private val SVG_PREFIX = Regex(
        "(?is)^(?:\\uFEFF|\\s|<\\?xml.*?\\?>|<!--.*?-->|<!DOCTYPE[^>]*>)*<svg(?:\\s|>)",
    )

    /** 用户名头像 URL（如 avatars.githubusercontent.com/login）→ 规范数字 ID 头像地址映射 */
    private val avatarAliases = ConcurrentHashMap<String, String>()

    /**
     * 将同一 GitHub 作者的不同头像 URL 变体统一归一化为一个规范身份键：
     * - `avatars.githubusercontent.com/u/123?` / `?v=4` / `?v=4&s=128` / `?u=hash&v=4&s=256`
     *   全部归一为 `https://avatars.githubusercontent.com/u/123`；
     * - `avatars.githubusercontent.com/Login` 与 `github.com/Login.png` 统一归一为小写用户名地址。
     */
    fun canonicalAvatarIdentity(url: String): String? {
        val (host, path, _) = parseUrl(url) ?: return null
        if (host != "avatars.githubusercontent.com" && host != "github.com") return null
        val segs = path.split('/').filter { it.isNotEmpty() }
        return when (host) {
            "avatars.githubusercontent.com" -> when {
                segs.size == 2 &&
                    (segs[0].equals("u", ignoreCase = true) ||
                        segs[0].equals("t", ignoreCase = true) ||
                        segs[0].equals("in", ignoreCase = true)) &&
                    segs[1].isNotEmpty() && segs[1].all(Char::isDigit) ->
                    "https://avatars.githubusercontent.com/${segs[0].lowercase()}/${segs[1]}"
                segs.size == 1 && segs[0].isNotBlank() ->
                    "https://avatars.githubusercontent.com/${segs[0].lowercase()}"
                else -> null
            }
            "github.com" -> if (segs.size == 1 && segs[0].endsWith(".png", ignoreCase = true) && segs[0].length > 4) {
                "https://avatars.githubusercontent.com/${segs[0].dropLast(4).lowercase()}"
            } else null
            else -> null
        }
    }

    fun isNumericAvatarIdentity(canonical: String): Boolean {
        val rest = canonical.removePrefix("https://avatars.githubusercontent.com/")
        return rest.startsWith("u/") || rest.startsWith("t/") || rest.startsWith("in/")
    }

    fun rememberAvatarAlias(login: String?, avatarUrl: String?) {
        if (login.isNullOrBlank() || avatarUrl.isNullOrBlank()) return
        val canon = canonicalAvatarIdentity(avatarUrl) ?: return
        if (!isNumericAvatarIdentity(canon)) return
        val loginKey = "https://avatars.githubusercontent.com/${login.trim().lowercase()}"
        avatarAliases[loginKey] = canon
    }

    fun rememberAvatarRedirect(originUrl: String, finalUrl: String) {
        val orig = canonicalAvatarIdentity(originUrl) ?: return
        val dest = canonicalAvatarIdentity(finalUrl) ?: return
        if (orig != dest && isNumericAvatarIdentity(dest)) {
            avatarAliases[orig] = dest
        }
    }

    fun resolveAvatarCanonical(url: String): String? {
        val canon = canonicalAvatarIdentity(url) ?: return null
        return avatarAliases[canon] ?: canon
    }

    fun clearAvatarAliases() {
        avatarAliases.clear()
    }
    private val PRIVATE_ATTACHMENT_PATH = Regex(
        """^/\d+/\d+-([0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12})\.[a-z0-9]+$""",
        RegexOption.IGNORE_CASE,
    )

    /**
     * 公开仓库的 body_html 会把 `github.com/user-attachments/assets/<uuid>` 改写成带 5 分钟 JWT 的
     * `private-user-images.githubusercontent.com/<uid>/<id>-<uuid>.<ext>?jwt=...`。
     * 仅在已确认公开仓库的前提下提取不含任何令牌的原始附件地址，用于走加速镜像兜底。
     */
    fun publicUserAttachmentUrl(url: String): String? {
        val (host, path, _) = parseUrl(url) ?: return null
        if (host != "private-user-images.githubusercontent.com") return null
        val uuid = PRIVATE_ATTACHMENT_PATH.matchEntire(path)?.groupValues?.get(1)?.lowercase() ?: return null
        return "https://github.com/user-attachments/assets/$uuid"
    }

    /**
     * 去掉 GitHub 短期签名图片（private-user-images）的 `?jwt=...` 查询串，生成稳定的缓存身份键。
     * 这样 5 分钟 JWT 轮换后，已下载过的截图仍能直接命中本账号的内存与磁盘缓存，无需重复下载。
     */
    fun stableSignedImageKey(url: String): String? {
        val (host, path, query) = parseUrl(url) ?: return null
        if (host != "private-user-images.githubusercontent.com" || query.isNullOrBlank()) return null
        if ("jwt=" !in query) return null
        return "https://$host$path"
    }

    /** 安全解析 URL 中的 host、path、query，避免 URI 遇空格/特殊字符时抛异常导致解析直接失败 */
    fun parseUrl(url: String): Triple<String, String, String?>? {
        val scheme = url.indexOf("://")
        if (scheme <= 0) return null
        val start = scheme + 3
        var end = start
        while (end < url.length && url[end] != '/' && url[end] != '?' && url[end] != '#') end++
        val host = url.substring(start, end).substringBefore(':').trim().lowercase()
        if (end == url.length) return Triple(host, "/", null)
        val fragment = url.indexOf('#', end).let { if (it < 0) url.length else it }
        val query = url.indexOf('?', end)
        if (query !in end until fragment) return Triple(host, url.substring(end, fragment), null)
        return Triple(host, url.substring(end, query), url.substring(query + 1, fragment))
    }

    fun normalize(url: String): String {
        val (host, path, query) = parseUrl(url) ?: return url
        if (host != "github.com") return url
        val segs = path.split('/').filter { it.isNotEmpty() }
        return if (segs.size >= 5 && (segs[2] == "blob" || segs[2] == "raw")) {
            val q = if (!query.isNullOrEmpty()) "?$query" else ""
            "https://raw.githubusercontent.com/${segs[0]}/${segs[1]}/${segs.drop(3).joinToString("/")}$q"
        } else url
    }

    /** GitHub camo 地址末段为十六进制编码的原始 URL；只接受安全的 https:// 地址作为并发兜底。 */
    fun decodeCamoCanonicalUrl(url: String): String? {
        val (host, path) = parseUrl(url) ?: return null
        if (host != "camo.githubusercontent.com") return null
        val hex = path.split('/').lastOrNull { it.isNotEmpty() } ?: return null
        if (hex.length < 16 || hex.length % 2 != 0) return null
        val bytes = ByteArray(hex.length / 2)
        for (i in bytes.indices) {
            val hi = Character.digit(hex[i * 2], 16)
            val lo = Character.digit(hex[i * 2 + 1], 16)
            if (hi < 0 || lo < 0) return null
            bytes[i] = ((hi shl 4) or lo).toByte()
        }
        val decoded = String(bytes, Charsets.UTF_8).trim()
        return decoded.takeIf { it.startsWith("https://", ignoreCase = true) && parseUrl(it) != null }
    }

    fun mimeOf(url: String, bytes: ByteArray? = null): String? {
        val b = bytes
        if (b != null && b.size >= 12) {
            if (b[0] == 0x89.toByte() && b[1] == 0x50.toByte() && b[2] == 0x4e.toByte() &&
                b[3] == 0x47.toByte() && b[4] == 0x0d.toByte() && b[5] == 0x0a.toByte() &&
                b[6] == 0x1a.toByte() && b[7] == 0x0a.toByte()
            ) return "image/png"
            if (b[0] == 0xFF.toByte() && b[1] == 0xD8.toByte() && b[2] == 0xFF.toByte()) return "image/jpeg"
            if (String(b, 0, 6, Charsets.ISO_8859_1) in setOf("GIF87a", "GIF89a")) return "image/gif"
            if (String(b, 0, 4, Charsets.ISO_8859_1) == "RIFF" && String(b, 8, 4, Charsets.ISO_8859_1) == "WEBP") return "image/webp"
            if (b[0] == 'B'.code.toByte() && b[1] == 'M'.code.toByte()) return "image/bmp"
            if (b[0] == 0.toByte() && b[1] == 0.toByte() && b[2] == 1.toByte() && b[3] == 0.toByte()) return "image/x-icon"
            if (String(b, 4, 4, Charsets.ISO_8859_1) == "ftyp") {
                val brand = String(b, 8, minOf(b.size - 8, 48), Charsets.ISO_8859_1)
                if (brand.contains("avif") || brand.contains("avis")) return "image/avif"
                if (brand.contains("isom") || brand.contains("mp4")) return "video/mp4"
            }
        }
        if (b != null) {
            val head = String(b, 0, minOf(b.size, 4096), Charsets.UTF_8)
            return if (SVG_PREFIX.containsMatchIn(head)) "image/svg+xml" else null
        }
        return when (url.substringBefore('?').substringBefore('#').substringAfterLast('.').lowercase()) {
            "png" -> "image/png"
            "jpg", "jpeg" -> "image/jpeg"
            "gif" -> "image/gif"
            "svg" -> "image/svg+xml"
            "webp" -> "image/webp"
            "avif" -> "image/avif"
            "bmp" -> "image/bmp"
            "ico" -> "image/x-icon"
            "mp4" -> "video/mp4"
            else -> null
        }
    }

    /** 是否属于含 ANIM 块的动图 WebP。 */
    fun isAnimatedWebp(bytes: ByteArray): Boolean {
        if (bytes.size < 20 || mimeOf("", bytes) != "image/webp") return false
        var pos = 12
        while (pos + 8 <= bytes.size) {
            val a = bytes[pos].toInt() and 0xFF
            val b = bytes[pos + 1].toInt() and 0xFF
            val c = bytes[pos + 2].toInt() and 0xFF
            val d = bytes[pos + 3].toInt() and 0xFF
            if (a == 'A'.code && b == 'N'.code && c == 'I'.code && d == 'M'.code) return true
            if (a == 'V'.code && b == 'P'.code && c == '8'.code && d == 'X'.code &&
                pos + 9 <= bytes.size && (bytes[pos + 8].toInt() and 0x02) != 0
            ) return true
            val size = (bytes[pos + 4].toInt() and 0xFF) or
                ((bytes[pos + 5].toInt() and 0xFF) shl 8) or
                ((bytes[pos + 6].toInt() and 0xFF) shl 16) or
                ((bytes[pos + 7].toInt() and 0xFF) shl 24)
            if (size < 0) break
            val padded = size.toLong() + (size and 1)
            val next = pos.toLong() + 8L + padded
            if (next <= pos || next > bytes.size) break
            pos = next.toInt()
        }
        return false
    }

    /** 是否属于含 acTL 块（且帧数 > 1）的动图 PNG（APNG）。按 APNG 规范，acTL 必须位于首个 IDAT 之前。 */
    fun isAnimatedPng(bytes: ByteArray): Boolean {
        if (bytes.size < 33 || mimeOf("", bytes) != "image/png") return false
        var pos = 8
        while (pos + 12 <= bytes.size) {
            val length = ((bytes[pos].toInt() and 0xFF) shl 24) or
                ((bytes[pos + 1].toInt() and 0xFF) shl 16) or
                ((bytes[pos + 2].toInt() and 0xFF) shl 8) or
                (bytes[pos + 3].toInt() and 0xFF)
            if (length < 0) break
            val type = String(bytes, pos + 4, 4, Charsets.ISO_8859_1)
            if (type == "IDAT" || type == "IEND") return false
            if (type == "acTL" && length >= 8 && pos + 16 <= bytes.size) {
                val frames = ((bytes[pos + 8].toInt() and 0xFF) shl 24) or
                    ((bytes[pos + 9].toInt() and 0xFF) shl 16) or
                    ((bytes[pos + 10].toInt() and 0xFF) shl 8) or
                    (bytes[pos + 11].toInt() and 0xFF)
                return frames > 1
            }
            val next = pos.toLong() + 12L + length.toLong()
            if (next <= pos || next > bytes.size) break
            pos = next.toInt()
        }
        return false
    }

    /** 是否属于可能包含多帧动画的图像（GIF87a/89a、动图 WebP 或 APNG）。 */
    fun isAnimatedImage(bytes: ByteArray): Boolean {
        val mime = mimeOf("", bytes) ?: return false
        return when (mime) {
            "image/gif" -> true
            "image/webp" -> isAnimatedWebp(bytes)
            "image/png" -> isAnimatedPng(bytes)
            else -> false
        }
    }

    private val SVG_ANIM_MARKERS = Regex(
        """<animate(?:Transform|Motion)?\b|<set\b|@keyframes\b|animation(?:-name)?\s*:|var\s*\(\s*--""",
        RegexOption.IGNORE_CASE,
    )
    private val SVG_OPEN_TAG = Regex("""<svg\b[^>]*>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val SVG_VIEWBOX = Regex("""\bviewBox\s*=\s*["']\s*([+-]?\d*\.?\d+)[\s,]+([+-]?\d*\.?\d+)[\s,]+([+-]?\d*\.?\d+)[\s,]+([+-]?\d*\.?\d+)\s*["']""", RegexOption.IGNORE_CASE)
    private val SVG_WIDTH = Regex("""\bwidth\s*=\s*["']\s*(\d+(?:\.\d+)?)\s*(?:px)?\s*["']""", RegexOption.IGNORE_CASE)
    private val SVG_HEIGHT = Regex("""\bheight\s*=\s*["']\s*(\d+(?:\.\d+)?)\s*(?:px)?\s*["']""", RegexOption.IGNORE_CASE)

    // CSS-dependent images use the same isolated renderer as animations, but static
    // thumbnails must still open their linked high-resolution image.
    private val SVG_LAYOUT_CSS = Regex("""@media\b|:target\b|\btransform\s*:\s*(?:translate|scale|rotate)""", RegexOption.IGNORE_CASE)
    internal enum class SvgRendering { Static, Responsive, Animated }

    internal fun svgRendering(bytes: ByteArray): SvgRendering {
        if (bytes.isEmpty() || bytes.size > 4 * 1024 * 1024 || mimeOf("", bytes) != "image/svg+xml") {
            return SvgRendering.Static
        }
        val svg = bytes.toString(Charsets.UTF_8)
        return when {
            SVG_ANIM_MARKERS.containsMatchIn(svg) -> SvgRendering.Animated
            SVG_LAYOUT_CSS.containsMatchIn(svg) -> SvgRendering.Responsive
            else -> SvgRendering.Static
        }
    }

    fun isAnimatedSvg(bytes: ByteArray) = svgRendering(bytes) == SvgRendering.Animated

    internal fun requiresSvgWebView(bytes: ByteArray) = svgRendering(bytes) != SvgRendering.Static

    /** 从 `<svg>` 的 `viewBox` 或 `width`/`height` 提取宽高比，供动图 SVG 精确占位。 */
    fun svgAspectRatio(bytes: ByteArray): Float? {
        val head = String(bytes, 0, minOf(bytes.size, 4096), Charsets.UTF_8)
        val tag = SVG_OPEN_TAG.find(head)?.value ?: return null
        SVG_VIEWBOX.find(tag)?.let { m ->
            val w = m.groupValues[3].toFloatOrNull()
            val h = m.groupValues[4].toFloatOrNull()
            if (w != null && h != null && w > 0f && h > 0f) return (w / h).coerceIn(0.15f, 12f)
        }
        val w = SVG_WIDTH.find(tag)?.groupValues?.get(1)?.toFloatOrNull()
        val h = SVG_HEIGHT.find(tag)?.groupValues?.get(1)?.toFloatOrNull()
        if (w != null && h != null && w > 0f && h > 0f) return (w / h).coerceIn(0.15f, 12f)
        return null
    }

    fun readLimited(
        input: InputStream,
        limit: Int,
        progress: java.util.concurrent.atomic.AtomicLong? = null,
        contentLength: Long = -1,
        cover: CoverPrefix? = null,
        onOverflow: ((ByteArray, Int) -> Unit)? = null,
        onFirstFrame: ((ByteArray) -> Unit)? = null,
    ): ByteArray? {
        if (limit < 0 || contentLength > limit) return null
        val expected = if (contentLength < 0) limit else contentLength.toInt()
        // 小图直接读到目标数组。大图收到至少四分之一后才按声明长度分配，慢线路只占已读部分。
        var bytes = ByteArray(minOf(expected, 8192))
        var count = 0
        var probe = onFirstFrame != null || cover != null
        var gif: AnimatedImageFormats.GifPreview? = null
        while (true) {
            if (count == bytes.size) {
                // 先确认还有数据，刚好填满时省去扩容，也能拒绝超过上限的流。
                val next = input.read()
                if (next < 0) break
                if (count == expected) {
                    if (contentLength < 0) onOverflow?.invoke(bytes, next)
                    return null
                }
                val growTo = if (contentLength >= 0 && count >= expected / 4) expected
                    else count + minOf(count, expected - count)
                bytes = bytes.copyOf(growTo)
                bytes[count++] = next.toByte()
            } else {
                val n = input.read(bytes, count, minOf(bytes.size - count, 8192))
                if (n < 0) break
                if (n == 0) continue
                count += n
            }
            progress?.set(System.nanoTime())
            if (probe && count >= 30) {
                val frame = when {
                    count > (if (cover == null) 256 else 512) * 1024 -> { probe = false; null }
                    cover != null && bytes[0] == (-1).toByte() -> cover.jpeg(bytes, count)
                    bytes[0] == 'G'.code.toByte() -> {
                        val reader = gif ?: AnimatedImageFormats.GifPreview().also { gif = it }
                        reader.read(bytes, count)
                    }
                    isAnimatedWebp(bytes) -> AnimatedImageFormats.firstWebpFrame(bytes, count)
                    else -> { probe = false; null }
                }
                if (frame != null) {
                    if (cover != null && (contentLength < 0 || contentLength - count >= 32 * 1024)) {
                        return cover.finish(frame)
                    }
                    probe = false
                    onFirstFrame?.invoke(frame)
                }
            }
        }
        if (contentLength >= 0 && count != expected) return null
        return if (count == bytes.size) bytes else bytes.copyOf(count)
    }

    data class DataUri(
        val mime: String?,
        val isSvg: Boolean,
        val bytes: ByteArray,
    ) {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is DataUri) return false
            return mime == other.mime && isSvg == other.isSvg && bytes.contentEquals(other.bytes)
        }
        override fun hashCode(): Int = (mime?.hashCode() ?: 0) * 31 + bytes.contentHashCode()
    }

    /**
     * 解析 data: 协议的内联资源（如 Shields.io 徽章内的 SVG/PNG logo）。
     * 支持 base64 与 URL 编码两种形式，并判断是否为矢量 SVG。
     */
    fun parseDataUri(uri: String): DataUri? {
        if (!uri.startsWith("data:", ignoreCase = true)) return null
        val comma = uri.indexOf(',')
        if (comma < 0) return null
        val header = uri.substring(5, comma).trim().lowercase()
        val dataPart = uri.substring(comma + 1)
        val isBase64 = header.contains(";base64") || header.endsWith("base64")
        val rawBytes = if (isBase64) {
            val clean = dataPart.filterNot { it.isWhitespace() }
            runCatching { java.util.Base64.getDecoder().decode(clean) }
                .recoverCatching { java.util.Base64.getMimeDecoder().decode(clean) }
                .getOrNull()
        } else {
            runCatching {
                java.net.URLDecoder.decode(dataPart, "UTF-8").toByteArray(Charsets.UTF_8)
            }.recoverCatching {
                dataPart.toByteArray(Charsets.UTF_8)
            }.getOrNull()
        } ?: return null

        if (rawBytes.isEmpty()) return null
        val declaredMime = header.substringBefore(';').trim().ifEmpty { null }
        val isSvg = declaredMime == "image/svg+xml" ||
            header.contains("image/svg") ||
            mimeOf("", rawBytes) == "image/svg+xml" ||
            rawBytes.toString(Charsets.UTF_8).trimStart().startsWith("<svg", ignoreCase = true)

        val resolvedMime = declaredMime ?: (if (isSvg) "image/svg+xml" else mimeOf("", rawBytes))
        return DataUri(mime = resolvedMime, isSvg = isSvg, bytes = rawBytes)
    }
}
