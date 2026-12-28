package com.mobilegh.data

import android.content.Context
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.*
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.TimeUnit
import com.mobilegh.i18n.tr
import com.mobilegh.i18n.trf

internal object ApprovalOAuthProtocol {
    const val CLIENT_ID = "3f8b8834a91f0caad392"
    /** 网页授权固定走 github.com：授权码只能在发起它的站点兑换，且兑换时携带应用密钥，不能发给可配置的站点 */
    const val GITHUB_BASE = "https://github.com"
    const val REDIRECT = "github://com.github.android/oauth"
    private val random = SecureRandom()
    fun randomString() = Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(32).also(random::nextBytes))
    fun challenge(verifier: String) = Base64.getUrlEncoder().withoutPadding()
        .encodeToString(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII)))
    /** 网页授权地址，默认 https://github.com/login/oauth/authorize */
    fun authorizeUrl(base: String = ApprovalOAuthProtocol.GITHUB_BASE): String = Net.loginEndpoint("/login/oauth/authorize", base)

    /** 兑换授权码的地址，默认 https://github.com/login/oauth/access_token */
    fun tokenUrl(base: String = ApprovalOAuthProtocol.GITHUB_BASE): String = Net.loginEndpoint("/login/oauth/access_token", base)

    fun callback(url: String, expectedState: String, base: String = ApprovalOAuthProtocol.GITHUB_BASE): String {
        val uri = URI(url)
        require(uri.scheme == "github" && uri.rawAuthority == "com.github.android" && uri.path == "/oauth" && uri.fragment == null) { tr("返回的授权地址无效，请重新授权") }
        val pairs = uri.rawQuery.orEmpty().split('&').filter { it.isNotEmpty() }.map {
            val split = it.split('=', limit = 2)
            URLDecoder.decode(split[0], "UTF-8") to URLDecoder.decode(split.getOrElse(1) { "" }, "UTF-8")
        }
        require(pairs.map { it.first }.distinct().size == pairs.size) { tr("返回的授权信息无效，请重新授权") }
        val params = pairs.toMap()
        // iss 必须是登录站点同源的 /login/oauth，例如 https://github.com/login/oauth
        val issuer = params["iss"]
        require(issuer == null || Net.isLoginUrl(issuer, "/login/oauth", base)) { tr("授权站点与登录站点不匹配，请检查登录地址") }
        require(MessageDigest.isEqual(params["state"].orEmpty().toByteArray(), expectedState.toByteArray())) { tr("授权请求不匹配，请重新发起授权") }
        check(params["error"] == null) { tr("GitHub 授权已取消") }
        return params["code"]?.takeIf { it.isNotBlank() } ?: error(tr("没能获取 GitHub 授权码，请重新授权"))
    }
}

data class ApprovalSetupState(
    val busy: Boolean = false, val error: String? = null, val waitingForBrowser: Boolean = false,
    val notice: String? = null, val canRetry: Boolean = false,
    val registration: Boolean = false,
)

enum class ApprovalOAuthPurpose { SignIn, Reauthorize, ApprovalOnly }

internal typealias ApprovalActivator = suspend (Context, String, String?, () -> Unit) -> MobileApprovalDevice

internal fun Exception.canRetryApproval(): Boolean =
    this is java.io.IOException || this is ApiException && (code == -1 || code == 408 || code == 429 || code in 500..599)

/** 浏览器授权完成后先保存登录状态。数字审批只在用户选择启用时单独注册。 */
object MobileApprovalOAuth {
    private const val PREFS = "mobile_approval_oauth"
    private const val EXCHANGE_ATTEMPTS = 3
    // Public native-client credential distributed in the provider's APK, never a user credential.
    private const val CLIENT_SECRET = "00e76fc8358899d7795a46cd04ace865fcdc0165"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mutableState = MutableStateFlow(ApprovalSetupState())
    val state = mutableState.asStateFlow()
    private var job: kotlinx.coroutines.Job? = null
    // 网络失败后保留回调与已换得的 Token：重试时不必重开浏览器，也不重复兑换一次性的授权码
    private var lastCallback: String? = null
    private var issued: Triple<String, DevicePoll.Authorized, Set<String>?>? = null
    private var initiatingGeneration: Int? = null
    @Volatile private var operation = 0
    private var retryRegistration: (() -> Unit)? = null
    // 登录页只观察授权状态。兑换授权码时再在 IO 线程创建客户端。
    private val client by lazy {
        OkHttpClient.Builder().proxySelector(AppNetwork.proxySelector()).connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS).callTimeout(30, TimeUnit.SECONDS).followRedirects(false).build()
    }

    fun begin(
        context: Context,
        purpose: ApprovalOAuthPurpose = ApprovalOAuthPurpose.ApprovalOnly,
        codespaces: Boolean = false,
        enableApproval: Boolean = false,
    ): String {
        if (state.value.busy) {
            cancel(context)
        }
        lastCallback = null
        issued = null
        retryRegistration = null
        operation++
        initiatingGeneration = Session.generation
        val verifier = ApprovalOAuthProtocol.randomString()
        val state = ApprovalOAuthProtocol.randomString()
        // 登录站点随本次授权一起保存：中途切换登录地址，兑换授权码时仍用发起授权的站点
        val base = ApprovalOAuthProtocol.GITHUB_BASE
        val pending = buildJsonObject { put("state", state); put("verifier", verifier)
            put("createdAt", System.currentTimeMillis()); put("login", Session.login.orEmpty()); put("purpose", purpose.name)
            put("enableApproval", enableApproval)
            put("loginBase", base) }
        check(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("pending", Crypto.encrypt(pending.toString())).commit()) { tr("无法保存授权请求") }
        mutableState.value = ApprovalSetupState(busy = true, waitingForBrowser = true)
        val values = listOf("client_id" to ApprovalOAuthProtocol.CLIENT_ID, "redirect_uri" to ApprovalOAuthProtocol.REDIRECT,
            "scope" to DeviceAuth.requestedScopes(codespaces), "state" to state,
            "code_challenge" to ApprovalOAuthProtocol.challenge(verifier), "code_challenge_method" to "S256")
        return ApprovalOAuthProtocol.authorizeUrl(base) + "?" + values.joinToString("&") { (k, v) -> "$k=${URLEncoder.encode(v, "UTF-8")}" }
    }

    fun handles(url: String): Boolean = runCatching {
        URI(url).let { it.scheme == "github" && it.host == "com.github.android" && it.path == "/oauth" }
    }.getOrDefault(false)

    fun complete(context: Context, url: String) {
        if (job?.isActive == true) return
        val app = context.applicationContext
        lastCallback = url
        val authorization = operation
        job = scope.launch {
            mutableState.value = ApprovalSetupState(busy = true)
            var stage = "callback"
            val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            try {
                val encrypted = prefs.getString("pending", null)
                if (encrypted == null) {
                    Session.restoreActiveWebCookies()
                    mutableState.value = ApprovalSetupState(error = tr("授权请求已结束，请重新开始"))
                    return@launch
                }
                val pending = Api.plain.parseToJsonElement(Crypto.decrypt(encrypted)).jsonObject
                check(System.currentTimeMillis() - pending.getValue("createdAt").jsonPrimitive.long in 0..900_000) { tr("授权请求已过期，请重新授权") }
                // 旧版本保存的请求没有 loginBase，回退为 github.com
                val base = pending["loginBase"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() } ?: ApprovalOAuthProtocol.GITHUB_BASE
                val code = ApprovalOAuthProtocol.callback(url, pending.getValue("state").jsonPrimitive.content, base)
                val purpose = pending["purpose"]?.jsonPrimitive?.content?.let { value -> ApprovalOAuthPurpose.entries.firstOrNull { it.name == value } }
                    ?: error(tr("授权请求已结束，请重新开始"))
                val startingLogin = pending.getValue("login").jsonPrimitive.content.takeIf { it.isNotBlank() }
                val generation = initiatingGeneration ?: Session.generation.also { initiatingGeneration = it }
                fun checkSession() {
                    check(operation == authorization && Session.generation == generation && startingLogin.equals(Session.login, true)) { tr("账号已切换，请重新授权") }
                }
                checkSession()
                stage = "token"
                AppLog.info("2fa_setup", tr("开始完成 GitHub 授权"))
                val (grant, grantedScopes) = issued?.takeIf { it.first == url }?.let { it.second to it.third }
                    ?: exchange(code, pending.getValue("verifier").jsonPrimitive.content, base).also { issued = Triple(url, it.first, it.second) }
                checkSession()
                val user = MobileApproval.user(grant.token)
                checkSession()
                finishVerified(
                    app, purpose, pending["enableApproval"]?.jsonPrimitive?.booleanOrNull == true,
                    startingLogin, grant.token, user, grantedScopes,
                )
            } catch (e: CancellationException) { throw e
            } catch (e: Exception) {
                val hint = e.networkHint() ?: (e as? ApiException)?.takeIf { it.canRetryApproval() }?.message
                AppLog.warn("auth", trf("GitHub 授权失败：{0}，{1}", stage, e.javaClass.simpleName))
                if (hint == null) {
                    Session.restoreActiveWebCookies()
                    prefs.edit().remove("pending").apply()
                    lastCallback = null
                    issued = null
                }
                mutableState.value = ApprovalSetupState(error = hint ?: e.message ?: tr("无法完成 GitHub 授权"), canRetry = hint != null)
            }
        }
    }

    /** 只接收已通过回调校验、兑换并向 GitHub 核实过账号的结果。 */
    internal fun finishVerified(
        context: Context, purpose: ApprovalOAuthPurpose, enableApproval: Boolean,
        startingLogin: String?, token: String, user: User, grantedScopes: Set<String>?,
        activate: ApprovalActivator = MobileApproval::activate,
    ) {
        val app = context.applicationContext
        check(startingLogin.equals(Session.login, true)) { tr("账号已切换，请重新授权") }
        if (purpose != ApprovalOAuthPurpose.SignIn && startingLogin != null) {
            check(startingLogin.equals(user.login, true)) { trf("请用当前账号 @{0} 完成授权", startingLogin) }
        }
        if (purpose != ApprovalOAuthPurpose.ApprovalOnly || Session.token == null) {
            val grant = issued?.second?.takeIf { it.token == token }
            Session.signIn(token, user, grant?.refreshToken, grant?.expiresIn, ApprovalOAuthProtocol.CLIENT_ID, grantedScopes)
        } else {
            GitHubSession.activate()
        }
        // 授权码已消费。后续的设备注册失败不能要求用户重新登录或再次兑换授权码。
        app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove("pending").apply()
        lastCallback = null
        issued = null
        initiatingGeneration = null
        mutableState.value = ApprovalSetupState()
        if (purpose == ApprovalOAuthPurpose.ApprovalOnly || enableApproval) {
            register(app, user.login, token, activate)
        }
    }

    /** 已用 GitHub 移动端授权登录的当前账号可直接启用。其他登录方式仍走单独授权。 */
    internal fun enableForCurrentSession(context: Context, activate: ApprovalActivator = MobileApproval::activate): Boolean {
        val login = Session.login ?: return false
        val token = Session.token ?: return false
        if (!MobileGraphQL.isFirstPartySessionToken(login) || Session.authExpired || state.value.busy) return false
        register(context.applicationContext, login, token, activate)
        return true
    }

    private fun register(
        app: Context, login: String, token: String,
        activate: ApprovalActivator,
    ) {
        val generation = Session.generation
        val id = ++operation
        fun current() = operation == id && Session.generation == generation && login.equals(Session.login, true)
        retryRegistration = null
        mutableState.value = ApprovalSetupState(busy = true, registration = true)
        job = scope.launch {
            try {
                fun checkSession() {
                    if (!current()) throw CancellationException("Registration cancelled")
                }
                checkSession()
                activate(app, token, login, ::checkSession)
                checkSession()
                MobileApprovalMonitor.ensureStarted(app)
                mutableState.value = ApprovalSetupState()
                AppLog.info("2fa_setup", tr("数字审批已启用"))
            } catch (e: CancellationException) {
                if (current()) mutableState.value = ApprovalSetupState()
                throw e
            } catch (e: Exception) {
                if (!current()) return@launch
                val retryable = e.canRetryApproval()
                if (retryable) retryRegistration = {
                    if (current()) register(app, login, token, activate)
                }
                val message = if (e is java.io.IOException) tr("无法连接验证服务，请检查网络或代理后重试。")
                    else e.message ?: tr("数字审批启用失败")
                mutableState.value = ApprovalSetupState(error = message, canRetry = retryable, registration = true)
                AppLog.warn("2fa_setup", tr("数字审批启用失败"), context = e.javaClass.simpleName)
            }
        }
    }

    /** 切换账号、退出或重新登录后，旧账号的注册与重试均失效。 */
    internal fun onSessionChanged() {
        if (!state.value.registration) return
        operation++
        job?.cancel()
        retryRegistration = null
        mutableState.value = ApprovalSetupState()
    }

    /** 网络失败后用同一次浏览器授权重新完成登录 */
    fun retry(context: Context) {
        retryRegistration?.let { it(); return }
        val url = lastCallback ?: return
        complete(context, url)
    }

    internal suspend fun refresh(refreshToken: String): DevicePoll {
        val form = FormBody.Builder()
            .add("client_id", ApprovalOAuthProtocol.CLIENT_ID).add("client_secret", CLIENT_SECRET)
            .add("grant_type", "refresh_token").add("refresh_token", refreshToken).build()
        val request = Request.Builder().url(ApprovalOAuthProtocol.tokenUrl())
            .header("Accept", "application/json").post(form).build()
        return client.routed().newCall(request).await().use {
            if (!it.isSuccessful) throw java.io.IOException("OAuth HTTP ${it.code}")
            DeviceAuth.decodePoll(Api.plain.parseToJsonElement(it.body.string()).jsonObject)
        }
    }

    private suspend fun exchange(code: String, verifier: String, base: String): Pair<DevicePoll.Authorized, Set<String>?> {
        val form = FormBody.Builder().add("client_id", ApprovalOAuthProtocol.CLIENT_ID).add("client_secret", CLIENT_SECRET)
            .add("code", code).add("code_verifier", verifier)
            .add("redirect_uri", ApprovalOAuthProtocol.REDIRECT).build()
        val request = Request.Builder().url(ApprovalOAuthProtocol.tokenUrl(base))
            .header("Accept", "application/json").header("User-Agent", "MobileGH").post(form).build()
        var attempt = 1
        while (true) {
            try {
                val response = withContext(Dispatchers.IO) { client.routed().newCall(request).await().use {
                    check(it.isSuccessful) { trf("无法完成 GitHub 授权 ({0})", it.code) }
                    Api.plain.parseToJsonElement(it.body.string()).jsonObject
                } }
                val token = DeviceAuth.decodePoll(response) as? DevicePoll.Authorized
                    ?: error(tr("GitHub 未完成授权，请重新开始"))
                return token to DeviceAuth.parseScopes(response["scope"]?.jsonPrimitive?.content)
            } catch (e: java.io.IOException) {
                if (attempt == EXCHANGE_ATTEMPTS) throw e
                AppLog.warn("2fa_setup", trf("兑换授权码连接失败，第 {0} 次：{1}", attempt, e.javaClass.simpleName))
                mutableState.value = ApprovalSetupState(busy = true, notice = trf("连接 GitHub 较慢，正在重试（{0}/{1}）", attempt + 1, EXCHANGE_ATTEMPTS))
                delay(2_000L * attempt++)
            }
        }
    }

    fun cancel(context: Context) {
        Session.restoreActiveWebCookies()
        operation++
        job?.cancel()
        retryRegistration = null
        lastCallback = null
        issued = null
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove("pending").apply()
        mutableState.value = ApprovalSetupState()
    }
}
