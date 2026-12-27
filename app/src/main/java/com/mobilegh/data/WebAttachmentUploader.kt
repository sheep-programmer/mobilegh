package com.mobilegh.data

import android.webkit.CookieManager
import com.mobilegh.i18n.tr
import com.mobilegh.i18n.trf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.jsoup.Jsoup
import java.io.IOException

/** 当前没有可用的 GitHub 账号会话，调用方可以引导用户使用 OAuth 或 Token 登录。 */
class WebSessionMissing : IllegalStateException(tr("请先登录 GitHub 账号再继续"))

/** 网页附件按返回策略上传。外部存储不带会话，确认请求只能发往 GitHub 同源地址。 */
class WebAttachmentUploader(
    client: OkHttpClient,
    private val baseUrl: String = "https://github.com",
    /** 返回 github.com 的 Cookie 请求头（没有则为 null）。只用于 github.com 的请求。 */
    private val cookieHeader: () -> String?,
) {
    private val client = client.newBuilder().followRedirects(false).cookieJar(CookieJar.NO_COOKIES).build()
    private val origin = baseUrl.toHttpUrl()

    private fun sameOrigin(url: HttpUrl) =
        url.scheme == origin.scheme && url.host == origin.host && url.port == origin.port

    suspend fun upload(repoId: Long, fileName: String, mime: String, bytes: ByteArray): String = withContext(Dispatchers.IO) {
        val session = UploadSession(cookieHeader())
        val page = fetchPage(session)

        val policy = client.newCall(
            Request.Builder().url("$baseUrl/upload/policies/assets")
                .post(
                    MultipartBody.Builder().setType(MultipartBody.FORM)
                        .addFormDataPart("repository_id", repoId.toString())
                        .addFormDataPart("name", fileName)
                        .addFormDataPart("size", bytes.size.toString())
                        .addFormDataPart("content_type", mime)
                        .build(),
                )
                .githubHeaders(session.header(), page)
                .header("GitHub-Verified-Fetch", "true")
                .build(),
        ).await().use { resp ->
            if (resp.isSuccessful) session.update(resp)
            resp.code to resp.body.string()
        }
        if (policy.first == 401 || policy.first == 403 || policy.first == 404) throw WebSessionMissing()
        if (policy.first !in 200..299) throw IOException(trf("无法开始上传附件（HTTP {0}）", policy.first))

        val json = Api.plain.parseToJsonElement(policy.second).jsonObject
        val storage = json.str("upload_url")?.let { origin.resolve(it) }
            ?: throw IllegalStateException(tr("未能获取上传地址，请重试"))
        val local = json.bool("same_origin") == true
        require((storage.isHttps || sameOrigin(storage)) && (!local || sameOrigin(storage))) {
            tr("上传地址无效，已停止上传")
        }
        val form = (json["form"] as? JsonObject)?.mapValues { (_, v) -> (v as? JsonPrimitive)?.content ?: "" }
            ?: throw IllegalStateException(tr("上传表单不完整，请重试"))
        val confirmUrl = json.str("asset_upload_url")?.let { path ->
            origin.resolve(path)?.takeIf(::sameOrigin) ?: error(tr("未能获取有效的上传确认地址，请重试"))
        }
        val token = json.str("asset_upload_authenticity_token")
        if (confirmUrl != null && token.isNullOrBlank()) error(tr("未能获取上传所需的授权，请重试"))
        if (confirmUrl == null && token != null) error(tr("未能获取有效的上传确认地址，请重试"))

        // 外部存储只接收策略字段和文件。只有明确的同源策略才可带网页会话。
        val multipart = MultipartBody.Builder().setType(MultipartBody.FORM).apply {
            if (local) {
                val auth = json.str("upload_authenticity_token") ?: error(tr("未能获取上传所需的授权，请重试"))
                addFormDataPart("authenticity_token", auth)
            }
            form.forEach { (k, v) -> addFormDataPart(k, v) }
            addFormDataPart("file", fileName, bytes.toRequestBody(mime.toMediaTypeOrNull()))
        }.build()
        val send = Request.Builder().url(storage).post(multipart).apply {
            json.obj("header")?.forEach { (name, value) ->
                if (name.startsWith("x-amz-", true) && value is JsonPrimitive) header(name, value.content)
            }
            if (local) githubHeaders(session.header(), page)
        }.build()
        val result = client.newCall(send).await().use { resp ->
            if (!resp.isSuccessful) throw IOException(trf("附件传输失败（HTTP {0}）", resp.code))
            if (local && confirmUrl != null) session.update(resp)
            if (confirmUrl == null) resp.body.string() else null
        }
        val raw = result ?: run {
            val confirm = Request.Builder().url(checkNotNull(confirmUrl))
                .githubHeaders(session.header(), page)
                .put(MultipartBody.Builder().setType(MultipartBody.FORM)
                    .addFormDataPart("authenticity_token", checkNotNull(token)).build())
                .build()
            client.newCall(confirm).await().use { resp ->
                if (!resp.isSuccessful) throw IOException(trf("无法确认附件是否上传成功（HTTP {0}）", resp.code))
                resp.body.string()
            }
        }
        val href = Api.plain.parseToJsonElement(raw).str("href") ?: error(tr("附件已上传，但未能获取链接"))
        href.takeIf { ASSET_URL.matches(it) } ?: error(tr("附件已上传，但链接无效"))
    }

    private data class Page(val nonce: String, val release: String)

    /** 页面、上传策略和确认需要同一会话。仅在本次上传中接收同源响应更新的 Cookie。 */
    private inner class UploadSession(initial: String?) {
        private val cookies = WebCookieVault.parseCookiePairs(initial).toMap().toMutableMap()
        private val generation = Session.generation

        fun header(): String {
            val value = cookies.entries.joinToString("; ") { (name, value) -> "$name=$value" }
            if (generation != Session.generation) throw kotlinx.coroutines.CancellationException("Account changed")
            if (!hasSession(value)) throw WebSessionMissing()
            return value
        }

        fun update(response: Response) {
            val url = response.request.url
            if (!sameOrigin(url)) return
            for (cookie in Cookie.parseAll(url, response.headers)) {
                if (!cookie.matches(origin)) continue
                if (cookie.expiresAt <= System.currentTimeMillis()) cookies.remove(cookie.name)
                else cookies[cookie.name] = cookie.value
            }
        }
    }

    private suspend fun fetchPage(session: UploadSession): Page {
        var url = origin
        repeat(3) {
            val req = Request.Builder().url(url).header("Accept", "text/html")
                .header("Cookie", session.header()).build()
            client.newCall(req).await().use { resp ->
                session.update(resp)
                if (resp.isRedirect) {
                    url = resp.header("Location")?.let { url.resolve(it) }?.takeIf(::sameOrigin)
                        ?: throw WebSessionMissing()
                    return@repeat
                }
                if (!resp.isSuccessful) throw WebSessionMissing()
                val head = Jsoup.parse(resp.body.string().substringBefore("</head>")).head()
                val nonce = head.selectFirst("meta[name=fetch-nonce]")?.attr("content")
                if (nonce.isNullOrBlank()) throw WebSessionMissing()
                return Page(nonce, head.selectFirst("meta[name=release]")?.attr("content").orEmpty())
            }
        }
        throw WebSessionMissing()
    }

    private fun Request.Builder.githubHeaders(cookie: String, page: Page): Request.Builder = apply {
        header("Accept", "application/json")
        header("Origin", baseUrl)
        header("Referer", "$baseUrl/")
        header("X-Requested-With", "XMLHttpRequest")
        header("X-Fetch-Nonce", page.nonce)
        if (page.release.isNotBlank()) header("X-GitHub-Client-Version", page.release)
        header("Cookie", cookie)
    }

    companion object {
        private val ASSET_URL = Regex("""https://github\.com/user-attachments/assets/[A-Za-z0-9-]+""")

        private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        private var lastRenewTime = 0L

        /** GitHub 登录后写入的会话 cookie（支持校验当前登录账号隔离） */
        fun hasSession(cookie: String?, expectedLogin: String? = Session.login): Boolean =
            WebCookieVault.belongsTo(cookie, expectedLogin)

        private var lastRenewGeneration = -1

        /**
         * 自动保活 / 静默续期 Web Session：
         * 每个账号每 24 小时最多触发一次轻量心跳请求，更新 GitHub 服务端会话的活跃时间戳（Sliding Expiration），
         * 将返回的最新 Set-Cookie 写回 CookieManager 并同步至当前账号的加密 Cookie 仓库。
         */
        suspend fun renewSession(force: Boolean = false): Boolean = withContext(Dispatchers.IO) {
            val now = System.currentTimeMillis()
            val curLogin = Session.login
            val curGen = Session.generation
            if (!force && lastRenewGeneration == curGen && now - lastRenewTime < 24 * 3600 * 1000L) return@withContext true
            val cookieManager = runCatching { CookieManager.getInstance() }.getOrNull() ?: return@withContext false
            val cookie = runCatching { cookieManager.getCookie("https://github.com") }.getOrNull() ?: return@withContext false
            if (!WebCookieVault.belongsTo(cookie, curLogin)) return@withContext false

            val req = Request.Builder()
                .url("https://github.com/")
                .header("Cookie", cookie)
                .header("User-Agent", "Mozilla/5.0 (Android; Mobile) AppleWebKit/537.36")
                .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                .build()

            try {
                productionClient.routed().newCall(req).await().use { resp ->
                    if (resp.isSuccessful) {
                        lastRenewTime = now
                        lastRenewGeneration = curGen
                        val setCookies = resp.headers("Set-Cookie")
                        for (header in setCookies) {
                            cookieManager.setCookie("https://github.com", header)
                        }
                        cookieManager.flush()
                        Session.snapshotWebCookies(curLogin)
                        true
                    } else false
                }
            } catch (_: Exception) {
                false
            }
        }

        fun renewSessionAsync(force: Boolean = false) {
            scope.launch { renewSession(force) }
        }

        private val productionClient: OkHttpClient by lazy {
            OkHttpClient.Builder().proxySelector(AppNetwork.proxySelector()).followRedirects(false)
                .connectTimeout(20, java.util.concurrent.TimeUnit.SECONDS)
                .readTimeout(60, java.util.concurrent.TimeUnit.SECONDS)
                .build()
        }

        /** 应用里使用的实例：cookie 取自 WebView 的 Cookie 存储（应用内网页登录写入的） */
        fun forSession(cookie: String?): WebAttachmentUploader = WebAttachmentUploader(productionClient) { cookie }
    }
}
