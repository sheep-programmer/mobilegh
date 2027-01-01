package com.mobilegh.ui.screens

import com.mobilegh.data.ImageContent
import com.mobilegh.data.Repo
import com.mobilegh.data.bool
import com.mobilegh.data.obj
import com.mobilegh.data.str
import com.mobilegh.i18n.tr
import com.mobilegh.ui.components.HtmlParser
import com.mobilegh.ui.components.readmePreviewBody
import kotlinx.serialization.json.JsonObject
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

    fun query(monday: LocalDate, window: Int = 0): String {
        val days = if (topic == null) 45L else 90L
        val end = monday.minusDays(window * days)
        val after = end.minusDays(days)
        val dates = if (window == 0) ">$after" else "${after.plusDays(1)}..$end"
        return if (topic == null) "is:public created:$dates stars:>30"
        else "is:public topic:$topic archived:false pushed:$dates stars:>30"
    }
}

@Serializable
internal data class ExplorePreview(
    val text: String? = null,
    val cover: String? = null,
    val pushedAt: String? = null,
    val alternate: String? = null,
    val originalCover: String? = null,
)

private val previewHint = Regex("screenshot|screen[-_ ]?shot|preview|showcase|demo|overview|banner|hero|截图|预览|演示", RegexOption.IGNORE_CASE)
private val smallArt = Regex("(^|[^a-z])(logo|icon|avatar|emoji|badge|shields?|sponsor|qr[-_ ]?code|star[-_ ]?history|counter|tracking|pixel)([^a-z]|$)", RegexOption.IGNORE_CASE)
private val excludedDirectories = setOf("sponsor", "sponsors", "badge", "badges", "ads")
private const val SUMMARY_LENGTH = 1500

/** 列表摘要和瀑布流封面共用一次 README 下载和 HTML 解析。 */
internal fun explorePreview(repo: Repo, html: String): ExplorePreview {
    // 摘要和封面只看文档开头，避免给超长 README 构建整棵 DOM。
    val head = html.take(96 * 1024)
    val body = Jsoup.parseBodyFragment(head).body()
    return explorePreview(repo, body, readmeBaseUrl(repo.owner.login, repo.name, repo.defaultBranch, head))
}

private fun matchesPublicRepo(repo: Repo, node: JsonObject) =
    !repo.isPrivate && repo.visibility == "public" && node.bool("isPrivate") == false &&
        !repo.nodeId.isNullOrBlank() && node.str("id") == repo.nodeId &&
        node.str("nameWithOwner").equals("${repo.owner.login}/${repo.name}", true)

internal fun customExploreCover(repo: Repo, node: JsonObject): String? {
    if (node.bool("usesCustomOpenGraphImage") != true || !matchesPublicRepo(repo, node)) return null
    val prefix = "https://repository-images.githubusercontent.com/${repo.id}/"
    return node.str("openGraphImageUrl")?.takeIf {
        it.startsWith(prefix) && it.removePrefix(prefix).matches(customCoverName)
    }
}

internal fun exploreNodePreview(repo: Repo, node: JsonObject): ExplorePreview? {
    if (!matchesPublicRepo(repo, node)) return null
    val readme = node.obj("readme") ?: return null
    if (readme.bool("isTruncated") != false) return null
    val markdown = readme.str("text") ?: return null
    val custom = customExploreCover(repo, node)
    val base = readmeBaseUrl(repo.owner.login, repo.name, repo.defaultBranch, "", path = "README.md")
    val head = markdown.take(96 * 1024)
    val end = previewEnd(head)
    val body = readmePreviewBody(head.take(end))
    val summary = previewSummary(body)
    // 开头可能全是徽章或表格。按去掉首尾空白前的长度判断摘要是否已经取够。
    if (end < head.length && summary.length < SUMMARY_LENGTH) {
        return explorePreview(repo, readmePreviewBody(head), base, custom)
    }
    return explorePreview(repo, body, base, custom, summary)
}

// 先定位最后一处图片或引用定义，再在段落边界截断。仍用 Markdown 解析器区分真正的图、注释与代码示例。
private fun previewEnd(markdown: String): Int {
    if (markdown.length <= 8 * 1024) return markdown.length
    var last = maxOf(markdown.lastIndexOf("!["), markdown.lastIndexOf("]:"), 5 * 1024)
    var tag = markdown.lastIndexOf('<')
    while (tag > last) {
        if (markdown.startsWith("<img", tag, ignoreCase = true)) {
            last = tag
            break
        }
        tag = markdown.lastIndexOf('<', tag - 1)
    }
    val boundary = markdown.indexOf("\n\n", last + 1024)
    return if (boundary < 0 || markdown.length - boundary < 2048) markdown.length else boundary
}

private val customCoverName = Regex("[a-zA-Z0-9_-]{8,128}")

private fun previewSummary(body: Element) = buildString {
    for (element in body.select("h1, h2, h3, h4, h5, h6, p, li, blockquote, pre")) {
        if (length >= SUMMARY_LENGTH) break
        if (element.parents().any { it.tagName() == "li" }) continue
        val line = element.text().trim()
        if (line.isEmpty()) continue
        if (element.tagName().startsWith("h")) append('\n')
        appendLine(line.take((SUMMARY_LENGTH - length).coerceAtLeast(0)))
    }
}

private fun explorePreview(
    repo: Repo, body: Element, base: String, custom: String? = null, summary: String = previewSummary(body),
): ExplorePreview {
    val covers = if (repo.isPrivate || repo.visibility == "internal") emptyList() else {
        body.select("img[src]").asSequence().take(64)
            .mapNotNull { img -> coverCandidate(img, base)?.let { (url, score) -> Candidate(url, score, img) } }
            .sortedByDescending { it.score }.distinctBy { it.url }.take(2).toList()
    }
    val text = summary.trim().takeIf { it.isNotEmpty() }
    val first = covers.firstOrNull()
    val cover = if (first != null && !isExploreGif(first.url)) first.url else custom ?: first?.url
    val alternate = custom?.takeUnless { it == cover } ?: covers.firstOrNull { it.url != cover }?.url
    val small = first?.takeIf { it.url == cover }?.let { responsiveCover(it.image, base) }?.takeUnless { it == cover }
    return ExplorePreview(text, small ?: cover, repo.pushedAt, alternate, cover?.takeIf { small != null })
}

private class Candidate(val url: String, val score: Int, val image: Element)
private val widthVariant = Regex("""([^\s,]+)\s+([0-9]{3,4})w""")

// 只选作者明确提供的宽度版本。不猜文件名，也不把地址发到第三方缩图服务。
private fun responsiveCover(img: Element, base: String): String? {
    val variants = img.attr("srcset").ifBlank {
        img.parent()?.takeIf { it.normalName() == "picture" }
            ?.selectFirst("source[srcset]:not([media])")?.attr("srcset").orEmpty()
    }
    if (variants.isBlank() || variants.length > 8192 || "data:" in variants.lowercase()) return null
    return variants.splitToSequence(',').take(16).mapNotNull { part ->
        val match = widthVariant.matchEntire(part.trim()) ?: return@mapNotNull null
        val width = match.groupValues[2].toInt()
        if (width !in 320..768) return@mapNotNull null
        val url = coverCandidate(img, base, match.groupValues[1])?.first ?: return@mapNotNull null
        url to kotlin.math.abs(width - 448)
    }.minByOrNull { it.second }?.first
}

internal fun isExploreGif(url: String) = url.substringBefore('?').substringBefore('#').endsWith(".gif", ignoreCase = true)

private fun coverCandidate(img: Element, base: String, src: String = img.attr("src").trim()): Pair<String, Int>? {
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
    if (url.pathSegments.drop(3).any { it.lowercase() in excludedDirectories } ||
        smallArt.containsMatchIn(hint)) return null
    val featured = previewHint.containsMatchIn(hint)
    val wide = width != null && width >= 480 || img.attr("width") == "100%"
    // README 正文把 SVG 视为行内徽章，明确标注为大幅预览的项目图可以单独作封面。
    val largeSvg = featured && wide && url.encodedPath.endsWith(".svg", true)
    if (!largeSvg && HtmlParser.isBadgeUrl(source)) return null
    val score = (if (featured) 4 else 0) + (if (wide) 2 else 0)
    // 同样适合作封面时先用静态图，避免为了单帧预览下载整段 GIF。
    val cover = url.toString()
    return cover to (score * 2 - if (isExploreGif(cover)) 1 else 0)
}
