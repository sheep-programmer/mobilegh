package com.mobilegh.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNamingStrategy
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Cache
import okhttp3.CacheControl
import okhttp3.Call
import okhttp3.Callback
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.Headers
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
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

class ApiException(val code: Int, override val message: String) : Exception(message)

class Resp(val code: Int, val body: String, val headers: Headers)

object Api {
    /** 官方地址或用户自建的 API 反向代理 */
    val BASE: String get() = Net.apiBase
    const val HTML = "application/vnd.github.html"
    const val RAW = "application/vnd.github.raw"
    const val FULL = "application/vnd.github.full+json"

    private val JSON_TYPE = "application/json; charset=utf-8".toMediaType()
    private val AUTH_HOSTS = setOf("api.github.com", "raw.githubusercontent.com", "uploads.github.com")

    lateinit var cacheDir: File

    /** REST：GitHub 使用 snake_case */
    val json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
        coerceInputValues = true
        isLenient = true
        namingStrategy = JsonNamingStrategy.SnakeCase
    }

    /** GraphQL：camelCase */
    val plain = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
        coerceInputValues = true
        isLenient = true
    }

    private val cache by lazy { Cache(File(cacheDir, "http"), 64L * 1024 * 1024) }
    private const val OFFICIAL_API_BASE = "https://api.github.com"
    private const val API_PROXY_BYPASS_MS = 2 * 60 * 1000L

    /** 当用户配置的自定义 API 代理超时/5xx 不可用且直连官方成功时，短时自动绕过坏代理，网络切换或改设置立即清零。 */
    @Volatile private var apiProxyBypassUntil = 0L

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
            .pingInterval(30, TimeUnit.SECONDS)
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
                if (token != null && req.header("Authorization") == null && (req.url.host in AUTH_HOSTS || req.url.host == apiHost)) {
                    b.header("Authorization", "Bearer $token")
                }
                if (req.url.host == apiHost || req.url.host == "api.github.com") {
                    // 个别新接口（如相关议题）需要更新的版本，请求自己指定时以它为准
                    if (req.header("X-GitHub-Api-Version") == null) b.header("X-GitHub-Api-Version", "2022-11-28")
                    if (req.header("Accept") == null) b.header("Accept", "application/vnd.github+json")
                }
                val authenticatedReq = b.build()
                val resp = chain.proceed(authenticatedReq)
                // 验证其他 Token、或切换账号前发出的旧请求，不应使当前账号失效。
                if (resp.code == 401 && token != null && Session.token == token &&
                    authenticatedReq.header("Authorization") == "Bearer $token" &&
                    (req.url.host in AUTH_HOSTS || req.url.host == apiHost)
                ) {
                    AppLog.warn("auth", tr("GitHub 返回 401：") + req.url.encodedPath)
                    Session.authExpired = true
                }
                resp.header("x-ratelimit-remaining")?.let { rem ->
                    Session.rateRemaining = "$rem/${resp.header("x-ratelimit-limit") ?: "?"}"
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

    fun clearCache() = runCatching { cache.evictAll() }

    /** 只丢弃路径中包含 [fragment] 的缓存条目（写入仓库后使用，需在 IO 线程调用） */
    fun invalidate(fragment: String) = runCatching {
        val it = cache.urls()
        while (it.hasNext()) if (it.next().contains(fragment, ignoreCase = true)) it.remove()
    }

    fun url(path: String) = if (path.startsWith("http")) path else effectiveBase() + path

    internal fun isRetryableNetworkFailure(e: IOException): Boolean = when (e) {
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

    private fun buildApiRequest(
        method: String,
        resolvedUrl: String,
        reqBody: okhttp3.RequestBody?,
        accept: String?,
        force: Boolean,
        headers: Map<String, String>,
        callToken: String?,
    ): Request {
        val rb = Request.Builder().url(resolvedUrl)
        headers.forEach { (k, v) -> rb.header(k, v) }
        val requestHost = resolvedUrl.toHttpUrlOrNull()?.host
        val hasAuthHeader = headers.keys.any { it.equals("Authorization", ignoreCase = true) }
        if (callToken != null && !hasAuthHeader &&
            (requestHost in AUTH_HOSTS || requestHost == Net.apiHost)
        ) {
            rb.header("Authorization", "Bearer $callToken")
        }
        accept?.let { rb.header("Accept", it) }
        if (force) rb.cacheControl(CacheControl.Builder().noCache().build())
        rb.method(method, reqBody)
        return rb.build()
    }

    suspend fun call(
        method: String,
        path: String,
        body: JsonElement? = null,
        accept: String? = null,
        force: Boolean = false,
        headers: Map<String, String> = emptyMap(),
    ): Resp {
        val isRelative = !path.startsWith("http")
        val idempotent = method == "GET" || method == "HEAD"
        val resolvedUrl = url(path)
        val usingCustomProxy = isRelative && Net.apiProxy.isNotBlank() && resolvedUrl.startsWith(BASE) && BASE != OFFICIAL_API_BASE
        // Bind this operation to its initiating account, before OkHttp queues the request.
        // A long-running import supplies its captured account explicitly; never overwrite it.
        val callToken = Session.token
        val reqBody = when {
            body != null -> body.toString().toRequestBody(JSON_TYPE)
            method == "POST" || method == "PUT" || method == "PATCH" -> ByteArray(0).toRequestBody(null)
            else -> null
        }
        val firstReq = buildApiRequest(method, resolvedUrl, reqBody, accept, force, headers, callToken)
        var response = try {
            http.routed().newCall(firstReq).await()
        } catch (e: IOException) {
            if (idempotent && isRetryableNetworkFailure(e)) {
                // 切 VPN 或网络抖动常留下半开僵尸 HTTP/2 连接：立刻清池并用新连接自动重试一次；
                // 若当前配置了自定义 API 代理，则安全回退到官方 api.github.com。
                AppNetwork.evictAllConnections()
                val retryUrl = if (usingCustomProxy) OFFICIAL_API_BASE + path else resolvedUrl
                AppLog.info("network", trf("检测到连接异常，已重置连接池并自动重试：{0}", path.take(140)))
                val retryReq = buildApiRequest(method, retryUrl, reqBody, accept, force, headers, callToken)
                try {
                    http.routed().newCall(retryReq).await().also {
                        if (usingCustomProxy && it.isSuccessful) {
                            apiProxyBypassUntil = System.currentTimeMillis() + API_PROXY_BYPASS_MS
                            AppLog.info("network", tr("自定义 API 代理异常，已临时自动切换至官方 API"))
                        }
                    }
                } catch (retryErr: IOException) {
                    AppLog.warn("network", tr("请求连接失败：") + path.take(180), retryErr)
                    throw ApiException(-1, retryErr.networkHint() ?: tr("网络连接失败，请稍后重试"))
                }
            } else {
                AppLog.warn("network", tr("请求连接失败：") + path.take(180), e)
                throw ApiException(-1, e.networkHint() ?: tr("网络连接失败，请稍后重试"))
            }
        }
        if (idempotent && usingCustomProxy && isProxyGatewayFailure(response.code)) {
            val officialUrl = OFFICIAL_API_BASE + path
            val fallbackReq = buildApiRequest(method, officialUrl, reqBody, accept, force, headers, callToken)
            val fallback = runCatching { http.routed().newCall(fallbackReq).await() }.getOrNull()
            if (fallback != null) {
                response.close()
                response = fallback
                if (fallback.isSuccessful) {
                    apiProxyBypassUntil = System.currentTimeMillis() + API_PROXY_BYPASS_MS
                    AppLog.info("network", tr("自定义 API 代理返回网关错误，已临时自动切换至官方 API"))
                }
            }
        }
        try {
            return withContext(Dispatchers.IO) {
                val body = response.body.string()
                // 非 2xx 记录路径、状态码与响应摘要：崩溃报告里常看到「解析失败」，需要知道服务器到底返回了什么
                if (response.code >= 400) {
                    AppLog.warn(
                        "network",
                        trf("请求失败：{0} {1} → HTTP {2}", method, path.take(160), response.code),
                        null,
                        body.take(600),
                    )
                }
                Resp(response.code, body, response.headers)
            }
        } finally {
            response.close()
        }
    }

    /**
     * 大体积 JSON（如统计接口，约 28 MB）：不把 body 整个读成字符串，而是把输入流交给 [parse] 逐段解析。
     * 204 返回 null；202（GitHub 仍在计算）和其他非 2xx 抛出 [ApiException]。
     */
    suspend fun <T : Any> streamJson(path: String, force: Boolean = false, parse: (InputStream) -> T): T? {
        val rb = Request.Builder().url(url(path)).get()
        val callToken = Session.token
        val requestHost = rb.build().url.host
        if (callToken != null && (requestHost in AUTH_HOSTS || requestHost == Net.apiHost)) {
            rb.header("Authorization", "Bearer $callToken")
        }
        if (force) rb.cacheControl(CacheControl.Builder().noCache().build())
        val response = try {
            http.routed().newCall(rb.build()).await()
        } catch (e: IOException) {
            AppLog.warn("network", tr("请求连接失败：") + path.take(180), e)
            throw ApiException(-1, e.networkHint() ?: tr("网络连接失败，请稍后重试"))
        }
        return withContext(Dispatchers.IO) {
            response.use { r ->
                when (r.code) {
                    204 -> null
                    202 -> throw ApiException(202, tr("GitHub 仍在计算，请稍后重试"))
                    in 200..299 -> parse(r.body.byteStream())
                    else -> {
                        ensureOk(Resp(r.code, r.body.string(), r.headers))
                        null
                    }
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
        val rb = Request.Builder().url(url(target)).post(body)
        val callToken = Session.token
        val requestHost = rb.build().url.host
        if (callToken != null && (requestHost in AUTH_HOSTS || requestHost == Net.apiHost)) {
            rb.header("Authorization", "Bearer $callToken")
        }
        rb.header("Accept", "application/vnd.github+json")
        val response = try {
            http.routed().newCall(rb.build()).await()
        } catch (e: IOException) {
            AppLog.warn("network", tr("附件上传失败：") + target.take(120), e)
            throw ApiException(-1, e.networkHint() ?: tr("网络连接失败，请稍后重试"))
        }
        return withContext(Dispatchers.IO) {
            response.use { Resp(it.code, it.body.string(), it.headers) }
        }
    }

    fun ensureOk(r: Resp): Resp {
        if (r.code in 200..299) return r
        val msg = runCatching { errorMessage(r.body) }.getOrNull()
        val retryAfter = r.headers["retry-after"]?.trim()?.toIntOrNull()?.takeIf { it > 0 }
        throw ApiException(r.code, friendly(r.code, msg, retryAfter))
    }

    /**
     * 错误响应里的说明。422 等校验错误的具体原因在 errors[].message 里（message 只是笼统的 "Validation Failed"），
     * 有具体原因时一并带上，提示里就能看到到底哪个字段不对。
     */
    internal fun errorMessage(body: String): String? {
        val root = json.parseToJsonElement(body).jsonObject
        val top = root["message"]?.jsonPrimitive?.content
        val details = (root["errors"] as? kotlinx.serialization.json.JsonArray).orEmpty().mapNotNull { e ->
            (e as? JsonObject)?.get("message")?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }
                ?: (e as? kotlinx.serialization.json.JsonPrimitive)?.content
        }
        return when {
            details.isEmpty() -> top
            top.isNullOrBlank() -> details.joinToString("；")
            else -> top + "：" + details.joinToString("；")
        }
    }

    internal fun friendly(code: Int, msg: String?, retryAfterSeconds: Int? = null): String = when {
        code == 401 -> tr("认证失败：Token 无效或已过期")
        code == 429 || (code == 403 && (msg?.contains("rate limit", true) == true || msg?.contains("wait a few minutes", true) == true)) ->
            if (retryAfterSeconds != null) trf("请求过于频繁，请约 {0} 秒后再试", retryAfterSeconds)
            else if (code == 429) tr("请求过于频繁，请稍后再试")
            else tr("API 调用次数已达上限，请稍后再试")
        code == 403 && msg?.contains("SAML", true) == true -> tr("该组织启用了 SAML SSO，请在 GitHub 网页上为 Token 授权 SSO")
        code == 403 && msg?.contains("personal access token", true) == true -> tr("当前个人访问令牌（PAT）缺少该操作所需权限")
        code == 403 && msg?.contains("admin rights", true) == true -> tr("需要仓库管理员权限才能执行此操作")
        // 安全功能未开启（如 Dependabot 告警被关闭）时 GitHub 返回英文原文，这里给出可理解的中文原因
        code == 403 && msg?.contains("disabled", true) == true -> tr("该仓库未启用此功能，或当前 Token 没有查看权限")
        code == 403 && msg?.contains("not authorized", true) == true -> tr("没有查看此内容的权限，请确认 Token 包含所需的权限")
        // 仓库没有代码扫描分析时 GitHub 返回 404 "no analysis found"：这不是权限问题，要先在仓库里配置 CodeQL 工作流
        code == 404 && msg?.contains("no analysis found", true) == true -> tr("该仓库还没有代码扫描分析，需要先在仓库里配置 CodeQL 工作流")
        code == 404 -> tr("未找到内容（可能不存在或 Token 没有权限）")
        code == 409 && msg != null -> msg
        code == 422 -> trf("请求无效：{0}", msg ?: "")
        code == 500 -> tr("GitHub 服务器内部异常 (500)，请稍后重试")
        code in setOf(502, 503, 504) -> trf("GitHub 服务或当前代理节点暂时不可用 (HTTP {0})，请稍后重试或切换网络节点", code)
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
            throw ApiException(-2, tr("服务器返回了网页而非 API 数据，请检查网络认证或代理设置"))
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
        return plain.parseToJsonElement(r.body).jsonObject
    }

    fun encodePath(path: String) = path.split('/').joinToString("/") { java.net.URLEncoder.encode(it, "UTF-8").replace("+", "%20") }

    fun q(s: String) = java.net.URLEncoder.encode(s, "UTF-8")
}

/** 把底层网络异常换成中文提示，不向界面暴露 IP、端口等原始信息；非网络异常返回 null */
fun Throwable.networkHint(): String? = when (this) {
    is java.net.UnknownHostException -> tr("无法解析 GitHub 地址，请检查网络或 DNS 设置")
    is java.net.SocketTimeoutException, is java.io.InterruptedIOException -> tr("连接或读取超时，请检查网络质量或切换加速节点")
    is java.net.ConnectException -> tr("无法连接到 GitHub 服务器，请检查网络或代理端口是否可用")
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

fun JsonArray.objects(): List<JsonObject> = mapNotNull { it as? JsonObject }

@Suppress("unused")
private fun JsonElement.asArr() = jsonArray
