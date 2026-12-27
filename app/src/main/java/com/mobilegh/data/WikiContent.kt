package com.mobilegh.data

import com.mobilegh.i18n.tr
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.IOException

internal suspend fun wikiContent(owner: String, name: String, page: String?, force: Boolean): String =
    loadWikiContent(
        readPage = { Wiki.page(owner, name, page, force) },
        repository = { Api.get<JsonObject>("/repos/$owner/$name", force) },
        render = { GitHub.renderMarkdown(Wiki.resolveLinks(it, owner, name), "$owner/$name") },
    )

internal suspend fun loadWikiContent(
    readPage: suspend () -> String,
    repository: suspend () -> JsonObject,
    render: suspend (String) -> String,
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
        val reason = if (disabled) tr("此仓库未启用 Wiki") else tr("找不到这个 Wiki 页面。页面可能不存在，或你没有查看权限")
        throw ApiException(failure.code, reason)
    }
    if (markdown.isBlank()) return ""
    return render(markdown)
}
