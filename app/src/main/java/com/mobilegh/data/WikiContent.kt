package com.mobilegh.data

import com.mobilegh.i18n.tr
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.IOException

// has_wiki 表示允许使用 Wiki。仓库可能从未创建过首页。
internal suspend fun hasWikiHome(owner: String, name: String, force: Boolean): Boolean {
    if (!force) {
        Net.freshWikiRawUrl(owner, name)?.let { mirror ->
            Net.probePublicWikiHome(mirror)?.let { return it }
        }
    }
    val response = Api.call(
        "GET", Wiki.rawUrl(owner, name), accept = "text/plain", force = force,
        headers = mapOf("Range" to "bytes=0-1023"),
    )
    return wikiHomeExists(response)
}

internal fun wikiHomeExists(response: Resp): Boolean = when (response.code) {
    404, 410 -> false
    416 -> if (response.headers["Content-Range"] == "bytes */0") false else throw ApiException(416, tr("无法读取 Wiki 首页"))
    else -> Api.ensureOk(response).body.isNotBlank()
}

internal suspend fun wikiContent(owner: String, name: String, page: String?, force: Boolean): String =
    loadWikiContent(
        readPage = { Wiki.page(owner, name, page, force) },
        repository = { Api.get<JsonObject>("/repos/$owner/$name", force) },
        render = { GitHub.renderMarkdown(Wiki.resolveLinks(it, owner, name), "$owner/$name") },
        home = Wiki.pageName(page) == "Home",
    )

internal suspend fun loadWikiContent(
    readPage: suspend () -> String,
    repository: suspend () -> JsonObject,
    render: suspend (String) -> String,
    home: Boolean = false,
): String {
    val markdown = try {
        readPage()
    } catch (failure: ApiException) {
        if (failure.code != 404) throw failure
        val disabled = try {
            repository()["has_wiki"] == JsonPrimitive(false)
        } catch (_: ApiException) {
            false
        } catch (_: IOException) {
            false
        } catch (_: SerializationException) {
            false
        }
        val reason = when {
            disabled -> tr("此仓库未启用 Wiki")
            home -> tr("此仓库暂无 Wiki 首页")
            else -> tr("找不到这个 Wiki 页面")
        }
        throw ApiException(failure.code, reason)
    }
    if (markdown.isBlank()) return ""
    return render(markdown)
}
