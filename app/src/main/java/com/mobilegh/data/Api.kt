package com.mobilegh.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNamingStrategy
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Cache
import okhttp3.CacheControl
import okhttp3.Call
import okhttp3.Callback
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.Headers
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okio.BufferedSink
import okio.source
import java.io.File
import java.io.InputStream
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import com.mobilegh.i18n.tr
import com.mobilegh.i18n.trf

class ApiException(
    val code: Int,
    override val message: String,
    val kind: Kind = if (code == 403 || code == 404) Kind.Unavailable else Kind.Failure,
) : Exception(message) {
    // Optional panels need to distinguish access loss from throttling and known feature states.
    enum class Kind { Unavailable, Failure, Notice }
}

class Resp(val code: Int, val body: String, val headers: Headers)

internal class SharedApiReads(private val scope: CoroutineScope) {
    private data class Key(
        val url: HttpUrl, val headers: Headers, val account: Int, val route: Long, val query: JsonElement?,
    )
    private class Pending(val result: Deferred<Resp>, var readers: Int = 0)
    private val pending = mutableMapOf<Key, Pending>()

    @Synchronized
    fun forget(matches: (HttpUrl) -> Boolean = { true }) {
        pending.keys.removeAll { matches(it.url) }
    }

    suspend fun read(request: Request, fetch: suspend () -> Resp): Resp {
        val query = request.tag(Api.GraphqlQuery::class.java)?.body
        if (request.method != "GET" && query == null) {
            val response = fetch()
            // A completed mutation is a barrier. Subsequent reads must not join pre-write requests.
            if (response.code in 200..299) forget()
            return response
        }
        val key = Key(request.url, request.headers, Session.generation, Net.mirrorGeneration, query)
        val shared = synchronized(this) {
            // Forced readers can join one another but never a previously cached read.
            if (request.cacheControl.noCache) pending.keys.removeAll {
                it.url == key.url && it.query == query && it.headers != key.headers && it.headers["Cache-Control"] == null
            }
            val current = pending[key]?.takeUnless { it.result.isCompleted }
            val read = current ?: Pending(scope.async(start = CoroutineStart.LAZY) { fetch() }).also { pending[key] = it }
            read.readers++
            read
        }
        try {
            return shared.result.await()
        } finally {
            val last = synchronized(this) {
                shared.readers--
                if (shared.readers == 0 && pending[key] === shared) pending.remove(key)
                shared.readers == 0
            }
            if (last) shared.result.cancel()
        }
    }
}

/** Keep matching GETs off the HTTP cache while its disk index is swept off the write path.
 * Merge bursts of edits, repeating a fragment if a write arrives during its current sweep. */
internal class PendingInvalidations(
    private val scope: CoroutineScope,
    private val remove: (Set<String>) -> Unit,
) {
    private val pending = mutableSetOf<String>()
    private var active = emptySet<String>()

    @Synchronized
    fun matches(url: String): Boolean =
        pending.any { url.contains(it, true) } || active.any { url.contains(it, true) }

    @Synchronized
    fun enqueue(vararg fragments: String) {
        val start = pending.isEmpty() && active.isEmpty()
        pending.addAll(fragments)
        if (start) scope.launch {
            while (true) {
                val batch = synchronized(this@PendingInvalidations) {
                    active = pending.toSet()
                    pending.clear()
                    active
                }
                if (batch.isEmpty()) break
                remove(batch)
            }
        }
    }
}

internal suspend fun <T : Any> firstAvailableRead(
    delayMs: Long,
    primary: suspend () -> T?,
    alternative: suspend () -> T?,
): T? = coroutineScope {
    val first = async { primary() }
    withTimeoutOrNull(delayMs) { first.await() }?.let { return@coroutineScope it }
    if (first.isCompleted) return@coroutineScope first.await() ?: alternative()
    val second = async { alternative() }
    try {
        select {
            first.onAwait { it ?: second.await() }
            second.onAwait { it ?: first.await() }
        }
    } finally {
        first.cancel()
        second.cancel()
    }
}

internal suspend fun <T> Call.readResponse(read: (Response) -> T): T = suspendCancellableCoroutine { continuation ->
    continuation.invokeOnCancellation { cancel() }
    enqueue(object : Callback {
        override fun onFailure(call: Call, failure: IOException) = continuation.resumeWithException(failure)
        override fun onResponse(call: Call, response: Response) {
            continuation.resumeWith(runCatching { response.use(read) })
        }
    })
}

object Api {
    /** 官方地址或用户自建的 API 反向代理 */
    val BASE: String get() = Net.apiBase
    const val HTML = "application/vnd.github.html"
    const val RAW = "application/vnd.github.raw"
    const val FULL = "application/vnd.github.full+json"

    private val JSON_TYPE = "application/json; charset=utf-8".toMediaType()
    private val AUTH_HOSTS = setOf("api.github.com", "raw.githubusercontent.com", "uploads.github.com")

    lateinit var cacheDir: File

    private const val JSON_ACCEPT = "application/vnd.github+json"
    private object BoundAccount
    internal class GraphqlQuery(val body: JsonElement)
    private val queryStart = Regex("""^\s*(?:query\b|\{)""")

    /** GraphQL：camelCase */
    val plain = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
        coerceInputValues = true
        isLenient = true
    }

    /** REST：GitHub 使用 snake_case */
    val json = Json(plain) { namingStrategy = JsonNamingStrategy.SnakeCase }

    private val cache by lazy { Cache(File(cacheDir, "http"), 64L * 1024 * 1024) }
    private const val OFFICIAL_API_BASE = "https://api.github.com"
    private const val API_PROXY_BYPASS_MS = 2 * 60 * 1000L

    /** 当用户配置的自定义 API 代理超时/5xx 不可用且直连官方成功时，短时自动绕过坏代理，网络切换或改设置立即清零。 */
    @Volatile private var apiProxyBypassUntil = 0L
    private data class PrefetchLimit(val account: Int, val base: String, val until: Long)
    @Volatile private var prefetchLimit: PrefetchLimit? = null

    internal fun prefetchLimited(now: Long = System.currentTimeMillis()): Boolean {
        val limit = prefetchLimit ?: return false
        return limit.account == Session.generation && limit.base == BASE && now < limit.until
    }

    fun clearProxyBypass() {
        apiProxyBypassUntil = 0L
    }

    internal fun isApiProxyBypassed(now: Long = System.currentTimeMillis()): Boolean =
        Net.apiProxy.isNotBlank() && now < apiProxyBypassUntil

    internal fun effectiveBase(now: Long = System.currentTimeMillis()): String =
        if (isApiProxyBypassed(now)) OFFICIAL_API_BASE else BASE

    val http: OkHttpClient by lazy {
        OkHttpClient.Builder().proxySelector(AppNetwork.proxySelector())
            .cache(cache)
            .dispatcher(Dispatcher().apply { maxRequests = 64; maxRequestsPerHost = 24 })
            .connectionPool(ConnectionPool(16, 5, TimeUnit.MINUTES))
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .pingInterval(20, TimeUnit.SECONDS)
            .authenticator { _, response ->
                val expected = response.request.header("Authorization")?.removePrefix("Bearer ")
                val host = response.request.url.host
                if (response.priorResponse?.code == 401 || expected == null ||
                    (expected != Session.oauth?.token && expected != Session.oauth?.previousToken) ||
                    (host !in AUTH_HOSTS && host != Net.apiHost)) null
                else OAuthRefresh.renew(expected)?.let { renewed -> response.request.newBuilder().header("Authorization", "Bearer $renewed").build() }
            }
            .addInterceptor { chain ->
                val req = chain.request()
                AppLog.breadcrumb("network", "${req.method} ${req.url.encodedPath}")
                val b = req.newBuilder().header("User-Agent", "MobileGH/1.0 (Android)")
                val token = Session.token
                val generation = Session.generation
                // 只向 GitHub 自己的域名发送 Token，避免泄露给第三方图片/CDN
                val apiHost = Net.apiHost
                val trusted = req.url.host in AUTH_HOSTS || req.url.host == apiHost
                if (trusted && token != null && req.tag(BoundAccount::class.java) == null && req.header("Authorization") == null) {
                    b.header("Authorization", "Bearer $token")
                }
                if (req.url.host == apiHost || req.url.host == "api.github.com") {
                    // 个别新接口（如相关议题）需要更新的版本，请求自己指定时以它为准
                    if (req.header("X-GitHub-Api-Version") == null) b.header("X-GitHub-Api-Version", "2022-11-28")
                    if (req.header("Accept") == null) b.header("Accept", JSON_ACCEPT)
                }
                val authenticatedReq = b.build()
                val resp = chain.proceed(authenticatedReq)
                // 验证其他 Token、或切换账号前发出的旧请求，不应使当前账号失效。
                if (resp.code == 401 && trusted && token != null && Session.token == token &&
                    Session.generation == generation && authenticatedReq.header("Authorization") == "Bearer $token"
                ) {
                    AppLog.warn("auth", tr("GitHub 返回 401：") + req.url.encodedPath)
                    Session.authExpired = true
                }
                if (token != null && generation == Session.generation && Session.token == token &&
                    resp.request.header("Authorization") == "Bearer $token" && resp.cacheResponse == null &&
                    (resp.request.url.host == "api.github.com" || resp.request.url.host == Net.apiHost) &&
                    resp.header("x-ratelimit-resource") == "core"
                ) {
                    resp.header("x-ratelimit-remaining")?.toIntOrNull()?.let { remaining ->
                        val now = System.currentTimeMillis()
                        val reset = resp.header("x-ratelimit-reset")?.toLongOrNull()?.times(1000L) ?: (now + 60_000)
                        prefetchLimit = if (remaining < 50) PrefetchLimit(generation, BASE, reset) else null
                    }
                }
                // 旧会话可能没记录授权范围（grantedScopes 为 null 时启动提示不会弹）。
                // 任意一次 API 响应的 X-OAuth-Scopes 头都能补齐；细粒度 PAT 无此头，保持「未知」不误报。
                if (Session.grantedScopes == null && Session.generation == generation &&
                    Session.token != null && resp.request.header("Authorization") == "Bearer ${Session.token}" &&
                    resp.request.url.host in AUTH_HOSTS
                ) {
                    runCatching { Session.applyScopes(DeviceAuth.parseScopes(resp.header("X-OAuth-Scopes"))) }
                }
                resp
            }
            .build()
    }

    private val networkScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val reads = SharedApiReads(networkScope)
    private val invalidations = PendingInvalidations(networkScope, ::removeCachedUrls)
    private val firstInteractiveRead by lazy {
        http.newBuilder()
            .connectTimeout(4, TimeUnit.SECONDS)
            .readTimeout(4, TimeUnit.SECONDS)
            .callTimeout(7, TimeUnit.SECONDS)
            .build()
    }

    fun clearCache() = runCatching {
        reads.forget()
        cache.evictAll()
    }

    internal fun invalidateAfterWrite(vararg fragments: String) {
        invalidations.enqueue(*fragments)
        reads.forget { url -> fragments.any { url.toString().contains(it, ignoreCase = true) } }
    }

    internal suspend fun invalidate(vararg fragments: String) = withContext(Dispatchers.IO) {
        reads.forget { url -> fragments.any { url.toString().contains(it, ignoreCase = true) } }
        removeCachedUrls(fragments.toSet())
    }

    private fun removeCachedUrls(fragments: Set<String>) {
        runCatching {
            val urls = cache.urls()
            while (urls.hasNext()) {
                val url = urls.next()
                if (fragments.any { url.contains(it, ignoreCase = true) }) urls.remove()
            }
        }
    }

    fun url(path: String) = if (path.startsWith("http")) path else effectiveBase() + path

    internal fun isRetryableNetworkFailure(e: IOException): Boolean = when (e) {
        is javax.net.ssl.SSLPeerUnverifiedException -> false
        is javax.net.ssl.SSLHandshakeException -> e.cause !is java.security.cert.CertificateException
        is java.net.UnknownHostException,
        is java.net.SocketTimeoutException,
        is java.net.ConnectException,
        is java.net.SocketException,
        is java.io.EOFException,
        is java.net.ProtocolException,
        is javax.net.ssl.SSLException,
        is okhttp3.internal.http2.StreamResetException,
        -> true
        else -> e is java.io.InterruptedIOException
    }

    internal fun isProxyGatewayFailure(code: Int): Boolean =
        code == 502 || code == 503 || code == 504 || code in 520..526

    internal fun buildApiRequest(
        method: String,
        path: String,
        reqBody: RequestBody? = null,
        accept: String? = null,
        force: Boolean = false,
        headers: Map<String, String> = emptyMap(),
        callToken: String? = Session.token,
    ): Request {
        val target = url(path).toHttpUrl()
        val builder = Request.Builder().url(target).method(method, reqBody).tag(BoundAccount::class.java, BoundAccount)
        if (callToken != null && (target.host in AUTH_HOSTS || target.host == Net.apiHost)) {
            builder.header("Authorization", "Bearer $callToken")
        }
        headers.forEach { (name, value) -> builder.header(name, value) }
        accept?.let { builder.header("Accept", it) }
        if (force || (method == "GET" && invalidations.matches(target.toString()))) {
            builder.cacheControl(CacheControl.Builder().noCache().build())
        }
        return builder.build()
    }

    private fun Request.readOnly() = method == "GET" || method == "HEAD" || tag(GraphqlQuery::class.java) != null

    private suspend fun <T> sendRequest(request: Request, client: OkHttpClient = http, read: (Response) -> T): T {
        val call = client.routed().newCall(request)
        val route = if (request.readOnly()) AppNetwork.routeChange else null
        val registration = route?.invokeOnCompletion { call.cancel() }
        try {
            return call.readResponse(read)
        } catch (failure: IOException) {
            currentCoroutineContext().ensureActive()
            if (route?.isCompleted == true && call.isCanceled()) throw java.net.SocketException("Route changed").apply { initCause(failure) }
            throw failure
        } finally {
            registration?.dispose()
        }
    }

    internal suspend fun <T> connect(
        path: String,
        request: Request,
        send: suspend (Request) -> Pair<Int, T>,
    ): T {
        if (!request.readOnly()) return send(request).second
        val base = BASE
        val generation = Session.generation
        val route = Net.mirrorGeneration
        val routeChange = AppNetwork.routeChange
        val proxy = request.method != "POST" && request.url.isHttps && !path.startsWith("http") &&
            base != OFFICIAL_API_BASE && request.url.toString().startsWith("$base/")
        suspend fun retry(reason: String): T {
            AppNetwork.awaitReconnect()
            currentCoroutineContext().ensureActive()
            if (generation != Session.generation || base != BASE) throw IOException("Session changed")
            val fallback = proxy && !routeChange.isCompleted
            val next = if (fallback) request.newBuilder().url(OFFICIAL_API_BASE + path).build() else request
            val (code, result) = send(next)
            if (fallback && code in 200..299 && base == BASE && route == Net.mirrorGeneration && !routeChange.isCompleted) {
                apiProxyBypassUntil = System.currentTimeMillis() + API_PROXY_BYPASS_MS
                AppLog.info("network", reason)
            }
            return result
        }
        val (code, result) = try {
            send(request)
        } catch (failure: IOException) {
            if (!isRetryableNetworkFailure(failure)) throw failure
            if (!proxy && failure is java.net.UnknownHostException) delay(150)
            AppLog.info("network", trf("连接中断，正在自动重试：{0}", path.substringBefore('?').take(140)))
            return retry(tr("自定义 API 代理异常，已临时自动切换至官方 API"))
        } catch (failure: ApiException) {
            if (!proxy || !isProxyGatewayFailure(failure.code)) throw failure
            return retry(tr("自定义 API 代理返回网关错误，已临时自动切换至官方 API"))
        }
        if (!proxy || !isProxyGatewayFailure(code)) return result
        return try {
            retry(tr("自定义 API 代理返回网关错误，已临时自动切换至官方 API"))
        } catch (_: IOException) {
            result
        }
    }

    private suspend fun <T> execute(path: String, request: Request, upload: Boolean = false, read: (Response) -> T): T {
        // 常用页面遇到空闲连接卡住时尽早重连。第二次读取仍使用完整超时，写入和大文件不受影响。
        var initial = request.method == "GET" && (repositoryRead.matches(path) || pageRead.matches(path.substringBefore('?')))
        return try {
            connect(path, request) { target ->
                val client = if (initial) firstInteractiveRead else http
                initial = false
                sendRequest(target, client) { response -> response.code to read(response) }
            }
        } catch (failure: IOException) {
            val message = if (upload) tr("附件上传失败：") + path.take(120) else tr("请求连接失败：") + path.take(180)
            AppLog.warn("network", message, failure)
            throw ApiException(-1, failure.networkHint() ?: tr("网络连接失败，请稍后重试"))
        }
    }

    private fun Response.asText(): Resp {
        val text = try {
            body.string()
        } catch (failure: IOException) {
            if (isSuccessful) throw failure
            ""
        }
        return Resp(code, text, headers)
    }

    private val pageRead = Regex(
        "/user(?:/repos|/repository_invitations|/orgs|/memberships/orgs)?|/notifications|" +
            "/users/[^/]+(?:/repos|/received_events|/events(?:/orgs/[^/]+)?)?|/orgs/[^/]+/repos|" +
            "/repos/[^/]+/[^/]+/(?:issues|pulls)(?:/[0-9]+(?:/comments)?)?",
    )
    private val repositoryRead = Regex("""/repos/[^/?]+/[^/?]+(?:/readme|/contents/[^?]*|/commits(?:/[^?]*)?)?(?:\?.*)?""")

    internal suspend fun proxyRepositoryRead(
        path: String,
        request: Request,
        send: suspend (Request) -> Resp = { target -> sendRequest(target) { it.asText() } },
    ): Resp {
        val base = BASE
        val route = Net.mirrorGeneration
        val routeChange = AppNetwork.routeChange
        val account = Session.generation
        fun current() = base == BASE && account == Session.generation
        var gateway: Resp? = null
        var directError: Resp? = null
        var failure: IOException? = null
        val result = firstAvailableRead(if (request.header("Accept") == HTML) 400 else 850, {
            try {
                val response = send(request)
                if (isProxyGatewayFailure(response.code)) {
                    gateway = response
                    null
                } else response
            } catch (error: IOException) {
                if (!isRetryableNetworkFailure(error)) throw error
                failure = error
                null
            }
        }, {
            try {
                if (routeChange.isCompleted || !current()) return@firstAvailableRead null
                val direct = send(request.newBuilder().url(OFFICIAL_API_BASE + path).build())
                if (direct.code in 200..299 || (direct.code == 304 && request.header("If-None-Match") != null)) {
                    if (current() && route == Net.mirrorGeneration && !routeChange.isCompleted)
                        apiProxyBypassUntil = System.currentTimeMillis() + API_PROXY_BYPASS_MS
                    direct
                } else {
                    directError = direct
                    null
                }
            } catch (_: IOException) {
                null
            }
        })
        if (result == null && directError == null && routeChange.isCompleted && current()) {
            AppNetwork.awaitReconnect()
            if (current()) try {
                return send(request)
            } catch (error: IOException) {
                failure = error
            }
        }
        return result ?: directError ?: gateway ?: throw ApiException(-1, failure?.networkHint() ?: tr("网络连接失败，请稍后重试"))
    }

    internal fun jsonBody(value: JsonElement) = value.toString().toRequestBody(JSON_TYPE)

    suspend fun call(
        method: String,
        path: String,
        body: JsonElement? = null,
        accept: String? = null,
        force: Boolean = false,
        headers: Map<String, String> = emptyMap(),
    ): Resp {
        val callToken = Session.token
        val reqBody = when {
            body != null -> jsonBody(body)
            method == "POST" || method == "PUT" || method == "PATCH" -> ByteArray(0).toRequestBody(null)
            else -> null
        }
        val original = buildApiRequest(method, path, reqBody, accept, force, headers, callToken)
        val request = if (method == "POST" && path == "/graphql" && queryStart.containsMatchIn(body?.str("query").orEmpty())) {
            original.newBuilder().tag(GraphqlQuery::class.java, GraphqlQuery(requireNotNull(body))).build()
        } else original
        return reads.read(request) { requestText(path, request) }
    }

    private suspend fun requestText(path: String, request: Request): Resp {
        if (request.method == "GET" && BASE != OFFICIAL_API_BASE && request.url.isHttps &&
            request.url.toString().startsWith(BASE) && repositoryRead.matches(path)
        ) return proxyRepositoryRead(path, request)
        return execute(path, request) { response ->
            val result = response.asText()
            if (result.code >= 400) {
                val capabilityProbe = result.code == 404 && listOf(
                    "/pages", "/dependency-graph/sbom", "/vulnerability-alerts", "/notifications/threads/",
                ).any { path.contains(it) }
                val message = trf("请求失败：{0} {1} → HTTP {2}", request.method, path.take(160), result.code)
                if (capabilityProbe) AppLog.info("network", message) else AppLog.warn("network", message, null, result.body.take(600))
            }
            result
        }
    }

    /**
     * 大体积 JSON（如统计接口，约 28 MB）：不把 body 整个读成字符串，而是把输入流交给 [parse] 逐段解析。
     * 204 返回 null；202（GitHub 仍在计算）和其他非 2xx 抛出 [ApiException]。
     */
    suspend fun <T : Any> streamJson(path: String, force: Boolean = false, headers: Map<String, String> = emptyMap(), parse: (InputStream) -> T): T? {
        return execute(path, buildApiRequest("GET", path, force = force, headers = headers)) { response ->
            when (response.code) {
                204 -> null
                202 -> throw ApiException(202, tr("GitHub 仍在计算，请稍后重试"))
                in 200..299 -> parse(response.body.byteStream())
                else -> {
                    ensureOk(response.asText())
                    null
                }
            }
        }
    }

    /**
     * 上传二进制内容（如 Release 附件）：[open] 每次调用返回一个新的输入流，内容边读边发，不整个读进内存。
     * 鉴权规则与 [call] 相同：只把 Token 发给 GitHub 自己的域名。
     */
    /** [customBody] 非空时直接使用（如 multipart），否则按 [open] 流式发送 */
    suspend fun uploadRaw(target: String, mediaType: String, size: Long, open: () -> InputStream, customBody: RequestBody? = null): Resp {
        val body = customBody ?: object : RequestBody() {
            override fun contentType() = mediaType.toMediaTypeOrNull()
            override fun contentLength() = size
            override fun writeTo(sink: BufferedSink) {
                open().use { sink.writeAll(it.source()) }
            }
        }
        val request = buildApiRequest("POST", target, body, JSON_ACCEPT)
        return execute(target, request, upload = true) { it.asText() }
    }

    fun ensureOk(r: Resp): Resp {
        if (r.code in 200..299) return r
        val msg = runCatching { errorMessage(r.body) }.getOrNull()
        val retryAfter = r.headers["retry-after"]?.trim()?.toIntOrNull()?.takeIf { it > 0 }
        if (r.code == 403 && (rateLimited(msg) || r.headers["Retry-After"] != null || r.headers["X-RateLimit-Remaining"] == "0")) {
            throw ApiException(403, rateLimitMessage(403, retryAfter), ApiException.Kind.Failure)
        }
        throw ApiException(r.code, friendly(r.code, msg, retryAfter))
    }

    /**
     * 错误响应里的说明。422 等校验错误的具体原因在 errors[].message 里（message 只是笼统的 "Validation Failed"），
     * 有具体原因时一并带上，提示里就能看到到底哪个字段不对。
     */
    internal fun errorMessage(body: String): String? {
        val root = json.parseToJsonElement(body).jsonObject
        val top = root["message"]?.jsonPrimitive?.content
        val details = (root["errors"] as? JsonArray).orEmpty().mapNotNull { e ->
            (e as? JsonObject)?.get("message")?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }
                ?: (e as? JsonPrimitive)?.content
        }
        return when {
            details.isEmpty() -> top
            top.isNullOrBlank() -> details.joinToString("；")
            else -> top + "：" + details.joinToString("；")
        }
    }

    private fun rateLimited(msg: String?) = msg?.contains("rate limit", true) == true ||
        msg?.contains("wait a few minutes", true) == true

    private fun rateLimitMessage(code: Int, retryAfterSeconds: Int?) = when {
        retryAfterSeconds != null -> trf("请求太频繁，请等约 {0} 秒再试", retryAfterSeconds)
        code == 429 -> tr("请求过于频繁，请稍后再试")
        else -> tr("API 调用次数已达上限，请稍后再试")
    }

    internal fun friendly(code: Int, msg: String?, retryAfterSeconds: Int? = null): String = when {
        code == 401 -> tr("Token 无效或已过期，请重新登录")
        code == 429 || (code == 403 && rateLimited(msg)) -> rateLimitMessage(code, retryAfterSeconds)
        code == 403 && msg?.contains("SAML", true) == true -> tr("这个组织启用了 SAML SSO。请在 GitHub 网页上为当前 Token 授权 SSO")
        (code == 403 || code == 422) && msg?.contains("workflow", true) == true &&
            (msg.contains("workflow scope", true) || (msg.contains("refusing to allow", true) && msg.contains("create or update workflow", true)) ||
                msg.contains("workflows permission", true)) ->
            tr("当前授权无法写入 .github/workflows/，请检查工作流写入权限后重试")
        code == 403 && msg?.contains("personal access token", true) == true -> tr("当前个人访问令牌（PAT）缺少该操作所需权限")
        code == 403 && msg?.contains("admin rights", true) == true -> tr("需要仓库管理员权限才能执行此操作")
        // 安全功能未开启（如 Dependabot 告警被关闭）时 GitHub 返回英文原文，这里给出可理解的中文原因
        code == 403 && msg?.contains("disabled", true) == true -> tr("该仓库未启用此功能，或当前 Token 没有查看权限")
        code == 403 && msg?.contains("not authorized", true) == true -> tr("你无权查看这项内容，请检查 Token 的权限")
        // 仓库没有代码扫描分析时 GitHub 返回 404 "no analysis found"：这不是权限问题，要先在仓库里配置 CodeQL 工作流
        code == 404 && msg?.contains("no analysis found", true) == true -> tr("仓库还没有代码扫描结果，请先配置 CodeQL 工作流")
        code == 404 -> tr("内容不存在，或当前 Token 无权访问")
        code == 409 && msg != null -> msg
        code == 422 -> trf("请求无效：{0}", msg ?: "")
        code == 500 -> tr("GitHub 服务器出错（500），请稍后再试")
        code in setOf(502, 503, 504) -> trf("GitHub 或当前代理暂时不可用（HTTP {0}）。请换个节点或稍后再试", code)
        msg != null -> "$msg ($code)"
        else -> trf("请求失败 ({0})", code)
    }

    suspend inline fun <reified T> get(
        path: String,
        force: Boolean = false,
        accept: String? = null,
        headers: Map<String, String> = emptyMap(),
    ): T {
        val body = ensureOk(call("GET", path, accept = accept, force = force, headers = headers)).body
        return decodeJson(path, body)
    }

    suspend fun text(path: String, accept: String? = null, force: Boolean = false): String =
        ensureOk(call("GET", path, accept = accept, force = force)).body

    suspend inline fun <reified T> send(
        method: String,
        path: String,
        body: JsonElement? = null,
        headers: Map<String, String> = emptyMap(),
    ): T {
        val text = ensureOk(call(method, path, body, headers = headers)).body
        return decodeJson(path, text)
    }

    @PublishedApi
    internal suspend inline fun <reified T> decodeJson(path: String, body: String): T {
        if (body.trimStart().startsWith("<")) {
            AppLog.warn("network", "Unexpected HTML response for ${path.take(120)}", null, body.take(240))
            throw ApiException(-2, tr("服务器返回了网页，无法读取数据。请检查网络登录状态和代理设置"))
        }
        return withContext(Dispatchers.Default) { json.decodeFromString(body) }
    }

    /**
     * 创建 / 修改类请求（新建 Issue、保存 Release 等）。
     * 服务端按 2xx 接受后，即使响应体解析失败，操作也已经生效：此时若抛错，用户会以为没成功而重复提交
     * （例如重复创建 Issue）。所以这里只在解析失败时记日志并返回 null，由调用方按「已提交」处理；HTTP 错误照常抛出。
     */
    suspend inline fun <reified T> sendWrite(
        method: String,
        path: String,
        body: JsonElement? = null,
        headers: Map<String, String> = emptyMap(),
    ): T? {
        val text = ensureOk(call(method, path, body, headers = headers)).body
        return try {
            withContext(Dispatchers.Default) { json.decodeFromString<T>(text) }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.warn("network", trf("写入已生效，但响应解析失败：{0} {1}", method, path.substringBefore('?').take(120)), e)
            null
        }
    }

    suspend fun exec(method: String, path: String, body: JsonElement? = null, headers: Map<String, String> = emptyMap()) {
        ensureOk(call(method, path, body, headers = headers))
    }

    /** 204 = true, 404 = false（用于 star/follow 状态检查） */
    suspend fun exists(path: String): Boolean {
        val r = call("GET", path, force = true)
        return when (r.code) {
            204, 200 -> true
            404 -> false
            else -> ensureOk(r).let { true }
        }
    }

    suspend fun graphql(query: String, vars: Map<String, Any?> = emptyMap(), force: Boolean = false): JsonObject {
        val root = graphqlRoot(query, vars, force)
        val data = root["data"]
        val errors = root["errors"] as? JsonArray
        if ((data == null || data is JsonNull) && errors != null) {
            val msg = errors.firstOrNull()?.jsonObject?.get("message")?.jsonPrimitive?.content
            throw ApiException(400, DeviceAuth.insufficientScopes(msg) ?: msg ?: tr("GraphQL 错误"))
        }
        return data!!.jsonObject
    }

    /** 完整的 GraphQL 响应（data 与 errors），供需要识别错误类型（如 INSUFFICIENT_SCOPES）的调用方使用 */
    suspend fun graphqlRoot(query: String, vars: Map<String, Any?> = emptyMap(), force: Boolean = false): JsonObject {
        val body = buildJsonObject {
            put("query", JsonPrimitive(query))
            put("variables", JsonObject(vars.mapValues { (_, v) ->
                when (v) {
                    null -> JsonNull
                    is Number -> JsonPrimitive(v)
                    is Boolean -> JsonPrimitive(v)
                    is JsonElement -> v
                    else -> JsonPrimitive(v.toString())
                }
            }))
        }
        val r = ensureOk(call("POST", "/graphql", body, force = force))
        return withContext(Dispatchers.Default) { plain.parseToJsonElement(r.body).jsonObject }
    }

    fun encodePath(path: String) = path.split('/').joinToString("/") { java.net.URLEncoder.encode(it, "UTF-8").replace("+", "%20") }

    fun encodeSegment(value: String) = java.net.URLEncoder.encode(value, "UTF-8").replace("+", "%20")

    fun q(s: String) = java.net.URLEncoder.encode(s, "UTF-8")
}

/** 把底层网络异常换成中文提示，不向界面暴露 IP、端口等原始信息；非网络异常返回 null */
fun Throwable.networkHint(): String? = when (this) {
    is java.net.UnknownHostException -> tr("无法解析 GitHub 地址，请检查网络或 DNS 设置")
    is java.net.SocketTimeoutException, is java.io.InterruptedIOException -> tr("连接或读取超时，请检查网络或更换加速节点")
    is java.net.ConnectException -> tr("连不上 GitHub，请检查网络连接和代理端口")
    is java.net.SocketException -> tr("无法连接 GitHub，请检查网络或代理后重试")
    is javax.net.ssl.SSLException -> tr("安全连接失败，请检查系统时间或代理证书")
    is java.net.ProtocolException, is java.io.EOFException -> tr("网络连接中断，请稍后重试")
    else -> null
}

suspend fun Call.await(): Response = suspendCancellableCoroutine { cont ->
    cont.invokeOnCancellation { runCatching { cancel() } }
    enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) {
            if (!cont.isCancelled) cont.resumeWithException(e)
        }

        override fun onResponse(call: Call, response: Response) {
            cont.resume(response) { _, _, _ -> response.close() }
        }
    })
}

fun JsonElement?.str(key: String): String? =
    (this as? JsonObject)?.get(key)?.let { (it as? JsonPrimitive)?.takeIf { p -> p !is JsonNull }?.content }

fun JsonElement?.obj(key: String): JsonObject? = (this as? JsonObject)?.get(key) as? JsonObject

fun JsonElement?.arr(key: String): JsonArray? = ((this as? JsonObject)?.get(key) as? JsonArray)

fun JsonElement?.int(key: String): Int? = str(key)?.toIntOrNull()

fun JsonElement?.long(key: String): Long? = str(key)?.toLongOrNull()


internal fun JsonObject.bool(key: String): Boolean? = (this[key] as? JsonPrimitive)?.booleanOrNull

fun JsonArray.objects(): List<JsonObject> = mapNotNull { it as? JsonObject }
