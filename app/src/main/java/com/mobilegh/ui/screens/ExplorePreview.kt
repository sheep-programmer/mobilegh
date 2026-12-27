package com.mobilegh.ui.screens

import com.mobilegh.data.ImageContent
import com.mobilegh.data.Repo
import com.mobilegh.i18n.tr
import com.mobilegh.ui.components.HtmlParser
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import java.time.LocalDate
import kotlinx.serialization.Serializable

internal enum class ExploreChannel(private val topic: String?) {
    Recommended(null), AI("artificial-intelligence"), Android("android"),
    Productivity("productivity"), Design("design"), Games("game");

    val label: String
        get() = when (this) {
            Recommended -> tr("推荐")
            AI -> "AI"
            Android -> tr("安卓")
            Productivity -> tr("效率")
            Design -> tr("设计")
            Games -> tr("游戏")
        }

    val cacheFile: String
        get() = if (topic == null) "explore-recommendations.json" else "explore-topic-$topic.json"

    fun query(monday: LocalDate): String = if (topic == null) {
        "is:public created:>${monday.minusDays(45)} stars:>30"
    } else {
        "is:public topic:$topic archived:false pushed:>${monday.minusDays(90)} stars:>30"
    }
}

@Serializable
internal data class ExplorePreview(
    val text: String? = null,
    val cover: String? = null,
    val pushedAt: String? = null,
)

private val previewHint = Regex("screenshot|screen[-_ ]?shot|preview|showcase|demo|overview|banner|hero|截图|预览|演示", RegexOption.IGNORE_CASE)
private val smallArt = Regex("(^|[^a-z])(logo|icon|avatar|emoji|badge|shields?|sponsor|qr[-_ ]?code|star[-_ ]?history|counter|tracking|pixel)([^a-z]|$)", RegexOption.IGNORE_CASE)

/** 列表摘要和瀑布流封面共用一次 README 下载和 HTML 解析。 */
internal fun explorePreview(repo: Repo, html: String): ExplorePreview {
    // 摘要和封面只看文档开头，避免给超长 README 构建整棵 DOM。
    val head = html.take(96 * 1024)
    val body = Jsoup.parseBodyFragment(head).body()
    val cover = if (repo.isPrivate) null else {
        val base = readmeBaseUrl(repo.owner.login, repo.name, repo.defaultBranch, head)
        body.select("img[src]").asSequence().take(64)
            .mapNotNull { coverCandidate(it, base) }
            .maxByOrNull { it.second }?.first
    }
    val text = buildString {
        for (element in body.select("h1, h2, h3, h4, h5, h6, p, li, blockquote, pre")) {
            if (length >= 1500) break
            if (element.parents().any { it.tagName() == "li" }) continue
            val line = element.text().trim()
            if (line.isEmpty()) continue
            if (element.tagName().startsWith("h")) append('\n')
            appendLine(line.take((1500 - length).coerceAtLeast(0)))
        }
    }.trim().takeIf { it.isNotEmpty() }
    return ExplorePreview(text, cover, repo.pushedAt)
}

internal fun isExploreGif(url: String) = url.substringBefore('?').substringBefore('#').endsWith(".gif", ignoreCase = true)

private fun coverCandidate(img: Element, base: String): Pair<String, Int>? {
    val src = img.attr("src").trim()
    if (src.isEmpty() || src.length > 4096 || src.startsWith('#')) return null
    val width = img.attr("width").removeSuffix("px").toIntOrNull()
    val height = img.attr("height").removeSuffix("px").toIntOrNull()
    if ((width != null && width < 128) || (height != null && height < 72)) return null

    // 发现页自动加载的封面只用 GitHub 托管的资源，不直连 README 指向的任意站点。
    val resolved = HtmlParser.resolveImageUrl(base, src)
    // 图片加载器会并发请求 camo 的原始网址，因此只接受解析后仍在允许范围内的地址。
    val direct = ImageContent.decodeCamoCanonicalUrl(resolved) ?: resolved
    val url = ImageContent.normalize(direct).toHttpUrlOrNull() ?: return null
    if (!url.isHttps || url.port != 443 || url.username.isNotEmpty() || url.password.isNotEmpty()) return null
    val host = url.host
    if (host != "raw.githubusercontent.com" && host != "user-images.githubusercontent.com" &&
        host != "private-user-images.githubusercontent.com" &&
        !(host == "github.com" && url.encodedPath.startsWith("/user-attachments/assets/"))) return null
    val source = img.attr("data-canonical-src").ifBlank { direct }
    val hint = source.substringBefore('?').substringAfterLast('/') + " " + img.attr("alt")
    if (HtmlParser.isBadgeUrl(source) || smallArt.containsMatchIn(hint)) return null
    val score = (if (previewHint.containsMatchIn(hint)) 4 else 0) +
        (if (width != null && width >= 480 || img.attr("width") == "100%") 2 else 0)
    // 同样适合作封面时先用静态图，避免为了单帧预览下载整段 GIF。
    val cover = url.toString()
    return cover to (score * 2 - if (isExploreGif(cover)) 1 else 0)
}
