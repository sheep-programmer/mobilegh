package com.mobilegh.data

import com.mobilegh.i18n.tr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request

/** The raw URL of a secret gist is itself sensitive. Keep it out of API logs, caches and mirrors. */
internal object GistSource {
    const val LIMIT = 10 * 1024 * 1024
    private val client by lazy {
        OkHttpClient.Builder().proxySelector(AppNetwork.proxySelector()).followRedirects(false).build().routed()
    }

    suspend fun read(gist: Gist, file: GistFile, http: OkHttpClient = client): String = withContext(Dispatchers.IO) {
        val url = file.rawUrl.toHttpUrlOrNull()
        val path = url?.pathSegments.orEmpty()
        require(url != null && url.isHttps && url.host == "gist.githubusercontent.com" &&
            url.port == 443 && url.toUri().rawUserInfo == null && path.size == 5 &&
            path[0].equals(gist.owner?.login, true) && path[1] == gist.id && path[2] == "raw" &&
            path[3].matches(Regex("[0-9a-f]{40}")) && path[4] == file.filename &&
            file.size in 1L..LIMIT.toLong()) { tr("无法核对 Gist 原文件，请重新打开后再试。") }
        val result = http.newCall(Request.Builder().url(url).build()).await().use { response ->
            if (response.code != 200) null
            else ImageContent.readLimited(response.body.byteStream(), file.size.toInt())
        }
        require(result != null && result.size.toLong() == file.size && 0.toByte() !in result) {
            tr("文件不完整或不是文本，未载入编辑器。")
        }
        result.decodeToString(throwOnInvalidSequence = true)
    }

    /** Prefer line boundaries. No lost newline, CRLF pair or split surrogate on long lines. */
    fun parts(text: String, length: Int = 16_384): List<String> = buildList {
        require(length >= 4)
        var start = 0
        while (start < text.length) {
            var end = minOf(start + length, text.length)
            if (end < text.length) {
                val cut = text.substring(start, end).lastIndexOf('\n')
                if (cut >= length / 2) end = start + cut + 1
                if (text[end - 1].isHighSurrogate() || (text[end - 1] == '\r' && text[end] == '\n')) end--
            }
            add(text.substring(start, end))
            start = end
        }
    }
}
