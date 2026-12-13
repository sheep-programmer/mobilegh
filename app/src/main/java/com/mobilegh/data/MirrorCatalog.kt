package com.mobilegh.data

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.nio.ByteBuffer

internal object MirrorCatalog {
    private const val FILE_NAME = "nodes.txt"
    private const val HEADER = "# MobileGH mirror list v1"
    private const val MAX_BYTES = 32 * 1024L
    private const val MAX_NODES = 64
    private val validId = Regex("[a-z0-9][a-z0-9-]{0,39}")
    private val customId = Regex("c[0-9]+")

    val url = "https://raw.githubusercontent.com/${Update.REPOSITORY_URL.removePrefix("https://github.com/")}/main/Mirror/$FILE_NAME"

    val bundled by lazy {
        MirrorCatalog::class.java.getResourceAsStream("/$FILE_NAME")?.bufferedReader()?.use {
            parse(it.readText())
        }.orEmpty()
    }

    fun parse(text: String): List<CdnNode>? {
        if (text.length > MAX_BYTES) return null
        val lines = text.lineSequence().map(String::trim).filter(String::isNotEmpty).iterator()
        if (!lines.hasNext() || lines.next() != HEADER) return null
        val nodes = mutableListOf<CdnNode>()
        val ids = hashSetOf(Net.DIRECT.id, Net.GITHUB_API_ID, "canonical")
        val addresses = hashSetOf<String>()
        for (line in lines) {
            if (line.startsWith('#')) continue
            val fields = line.split('|', limit = 5).map(String::trim)
            if (fields.size != 4 || nodes.size == MAX_NODES) return null
            val (id, kind, name, address) = fields
            if (!validId.matches(id) || customId.matches(id) || !ids.add(id)) return null
            if (name.isEmpty() || name.length > 100 || name.any { it.isISOControl() }) return null
            val type = when (kind) {
                "Prefix" -> NodeType.Prefix
                "JsDelivr" -> NodeType.JsDelivr
                else -> return null
            }
            if (!address.startsWith("https://") || address.any { it.isWhitespace() || it.isISOControl() || it == '\\' }) return null
            val url = address.toHttpUrlOrNull() ?: return null
            if (url.username.isNotEmpty() || url.password.isNotEmpty() || url.query != null || url.fragment != null) return null
            if ('@' in address.removePrefix("https://").substringBefore('/')) return null
            val base = url.toString().trimEnd('/')
            if (!addresses.add(base)) return null
            nodes.add(CdnNode(id, name.replace(" · ", " "), type, if (type == NodeType.Prefix) "$base/" else base))
        }
        return nodes.toList()
    }

    data class Download(val text: String, val nodes: List<CdnNode>)

    suspend fun fetch(client: OkHttpClient, url: String): Download? {
        val request = Request.Builder().url(url).header("Cache-Control", "no-cache").build()
        return try {
            client.routed().newCall(request).await().use { response ->
                if (!response.isSuccessful || response.body.contentLength() > MAX_BYTES) return null
                val bytes = response.peekBody(MAX_BYTES + 1).bytes()
                if (bytes.size > MAX_BYTES) return null
                val text = Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString()
                parse(text)?.let { Download(text, it) }
            }
        } catch (_: IOException) {
            null
        }
    }
}
