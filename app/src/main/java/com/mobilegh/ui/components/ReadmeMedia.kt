package com.mobilegh.ui.components

import com.mobilegh.data.MediaProxy
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

private val timeParts = Regex("""(?:(\d{1,5})h)?(?:(\d{1,6})m)?(?:(\d{1,8})s?)?""")

private fun HttpUrl.videoStart(): Int {
    val text = queryParameter("start") ?: queryParameter("t") ?: fragment?.removePrefix("t=") ?: return 0
    val groups = timeParts.matchEntire(text)?.groupValues ?: return 0
    return (groups[1].toIntOrNull() ?: 0) * 3600 + (groups[2].toIntOrNull() ?: 0) * 60 +
        (groups[3].toIntOrNull() ?: 0)
}

private fun String.mediaUrl(): HttpUrl? = toHttpUrlOrNull()?.takeIf {
    it.toUri().rawUserInfo == null
}

private val playerHosts = setOf(
    "player.vimeo.com", "vimeo.com", "www.loom.com", "player.bilibili.com", "www.bilibili.com",
    "www.dailymotion.com", "www.youtube.com", "www.youtube-nocookie.com", "youtube.com",
)

internal fun isVideoPage(url: String): Boolean = url.mediaUrl()?.host in playerHosts

/** Only actual media sources go to Media3. Preserve encoded paths and signed query strings. */
internal fun readmeVideo(
    url: String,
    poster: String?,
    title: String,
    explicit: Boolean = false,
): HtmlBlock? {
    val target = url.mediaUrl() ?: return null
    HtmlParser.youtubeId(url)?.let { return HtmlBlock.YouTube(it, poster, title, target.videoStart()) }
    if (target.host in playerHosts) return null
    val attachment = target.host == "github.com" && target.encodedPath.startsWith("/user-attachments/assets/") &&
        MediaProxy.isVideoLink(title.trim())
    if (!explicit && !attachment && !MediaProxy.isVideoLink(target.encodedPath)) return null
    val src = if (target.host == "github.com" && target.pathSegments.getOrNull(2) == "blob") {
        target.newBuilder().setPathSegment(2, "raw").build().toString()
    } else url
    return HtmlBlock.Video(src, poster, url)
}

internal fun imageVideo(image: Inline.Image): HtmlBlock? {
    image.link?.let { readmeVideo(it, image.src, image.alt)?.let { video -> return video } }
    if (MediaProxy.isVideoLink(image.src)) return readmeVideo(image.src, null, image.alt)
    return HtmlParser.youtubeId(image.src)?.let { HtmlBlock.YouTube(it, image.src, image.alt) }
}

internal fun standaloneVideo(inlines: List<Inline>): HtmlBlock? {
    val text = inlines.singleOrNull() as? Inline.Text ?: return null
    if (text.style.code) return null
    val label = text.text.trim()
    val url = text.style.link ?: label.takeIf { it.startsWith("http") && it.none(Char::isWhitespace) } ?: return null
    if (label.startsWith("download", ignoreCase = true) || label.startsWith("下载")) return null
    return readmeVideo(url, null, label.takeUnless { it == url }.orEmpty())
}

/** A linked poster and its caption must reference the very same watch page, including its fragment. */
internal fun pairVideoPosters(blocks: MutableList<HtmlBlock>) {
    for (i in 0 until blocks.lastIndex) {
        val (poster, alt, watch) = when (val item = blocks[i]) {
            is HtmlBlock.Image -> Triple(item.src, item.alt, item.link ?: continue)
            is HtmlBlock.ImageRow -> {
                val image = item.images.singleOrNull()?.takeUnless { it.badge || HtmlParser.isInlineImage(it) } ?: continue
                Triple(image.src, image.alt, image.link ?: continue)
            }
            else -> continue
        }
        val caption = blocks[i + 1] as? HtmlBlock.Paragraph ?: continue
        val links = caption.inlines.mapNotNull { (it as? Inline.Text)?.style?.link }.distinct()
        if (watch !in links || watch.mediaUrl() == null || poster.substringBefore('?').endsWith(".gif", true)) continue
        val video = links.asSequence().filter { it != watch }
            .mapNotNull { readmeVideo(it, poster, alt) as? HtmlBlock.Video }.singleOrNull() ?: continue
        blocks[i] = video.copy(watchUrl = watch)
    }
}
