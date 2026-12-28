package com.mobilegh.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit
import com.mobilegh.i18n.tr
import com.mobilegh.i18n.trf

data class DeviceAuthorization(val deviceCode: String, val userCode: String, val verificationUri: String, val expiresIn: Int, val interval: Int)

sealed interface DevicePoll {
    data class Authorized(val token: String, val refreshToken: String? = null, val expiresIn: Long? = null) : DevicePoll
    data object Pending : DevicePoll
    data class SlowDown(val interval: Int?) : DevicePoll
    data class Failed(val message: String) : DevicePoll
}

/** Public OAuth device flow. Never inherits API tokens, web cookies or mirror settings. */
object DeviceAuth {
    /** 应用全部功能所需的权限范围。参考 gh CLI：repo 含私有库读写，delete_repo 才能删库，project 才能写看板 */
    // Dependabot、代码扫描、密钥泄露告警接口都接受 repo 权限（实测 X-Accepted-OAuth-Scopes），不需要单独的 security_events
    const val SCOPES = "repo read:org notifications user gist workflow project delete_repo"
    val REQUIRED_SCOPES = SCOPES.split(" ")

    internal fun requestedScopes(codespaces: Boolean) = if (codespaces) "$SCOPES codespace" else SCOPES

    /** X-OAuth-Scopes 响应头 → 已授权集合；细粒度 PAT 不返回该头，返回 null 表示无法获知 */
    fun parseScopes(header: String?): Set<String>? =
        header?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }?.toSet()

    /** granted 为 null（无法获知）时不报缺失，避免误伤细粒度 Token 用户；官方移动端 OAuth 客户端无法获批 project，改走应用内网页模式，不列为缺失 */
    fun missingScopes(granted: Set<String>?, clientId: String? = null): List<String> =
        if (granted == null) emptyList()
        else REQUIRED_SCOPES.filter { scope ->
            if (scope == "project" && clientId == ApprovalOAuthProtocol.CLIENT_ID) false
            else scope !in granted
        }

    /** 缺少某权限时受影响的功能，提示用户为什么要补授权 */
    fun scopeFeature(scope: String): String = when (scope) {
        "repo" -> tr("读写私有仓库、Issue 和 PR")
        "read:org" -> tr("查看组织和团队信息")
        "notifications" -> tr("标记通知为已读、管理订阅")
        "user" -> tr("管理关注、列表和个人资料")
        "read:user" -> tr("保存的回复")
        "gist" -> "Gist"
        "workflow" -> tr("手动触发工作流")
        "project" -> tr("读写 Projects 看板")
        "delete_repo" -> tr("删除仓库")
        else -> scope
    }

    /**
     * GitHub 的「权限不足」报错 → 中文指引。GraphQL 的 INSUFFICIENT_SCOPES 会写明缺的
     * scope（列表功能需要 user，而 2026-10 之前的旧授权没有它）；直接告诉用户去哪补，
     * 而不是把一段英文原文甩在对话框里。返回 null 表示这不是权限错误。
     */
    fun insufficientScopes(raw: String?): String? {
        if (raw == null || !raw.contains("required scopes", true) && !raw.contains("INSUFFICIENT_SCOPES", true)) return null
        val scope = Regex("""following scopes: \['"?([A-Za-z_:]+)"?'?\]""").find(raw)?.groupValues?.getOrNull(1)
        return buildString {
            append(tr("当前账号权限不足"))
            if (scope != null) append(trf("：缺少 {0}（{1}）", scope, scopeFeature(scope)))
            append(tr("。请在「设置 → 安全与隐私」中点「重新授权」，重新登录后再试。"))
        }
    }
    private val client = OkHttpClient.Builder().proxySelector(AppNetwork.proxySelector()).connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS).callTimeout(30, TimeUnit.SECONDS).build()

    /** 设备授权码地址，默认 https://github.com/login/device/code */
    internal fun deviceCodeUrl(base: String = Net.loginBase): String = Net.loginEndpoint("/login/device/code", base)

    /** 设备令牌与刷新令牌地址，默认 https://github.com/login/oauth/access_token */
    internal fun accessTokenUrl(base: String = Net.loginBase): String = Net.loginEndpoint("/login/oauth/access_token", base)

    /** 发起授权时使用的登录站点：轮询必须发往同一站点，不能因为设置被改掉而转发到别处 */
    private var pendingBase: String? = null

    suspend fun start(clientId: String, codespaces: Boolean = false): DeviceAuthorization {
        val base = Net.loginBase
        pendingBase = base
        return decodeAuthorization(post(deviceCodeUrl(base), "client_id" to clientId, "scope" to requestedScopes(codespaces)), base)
    }

    /** verification_uri 必须与登录站点同源且路径为 /login/device，默认即 https://github.com/login/device */
    internal fun decodeAuthorization(r: JsonObject, base: String = Net.loginBase): DeviceAuthorization {
        val uri = r.str("verification_uri") ?: error(tr("获取 GitHub 授权地址失败，请重试"))
        require(Net.isLoginUrl(uri, "/login/device", base)) { tr("授权地址与登录站点不符，请检查登录地址") }
        val expires = r.str("expires_in")?.toIntOrNull()?.takeIf { it > 0 }
            ?: error(tr("无法确认授权码的有效期，请重新获取"))
        return DeviceAuthorization(
            r.str("device_code") ?: error(r.str("error_description") ?: tr("无法获取设备码")),
            r.str("user_code") ?: error(tr("无法获取授权码")), uri,
            expires.coerceAtMost(1800),
            r.str("interval")?.toIntOrNull()?.coerceAtLeast(5) ?: 5,
        )
    }

    suspend fun poll(clientId: String, code: String): DevicePoll = decodePoll(post(
        accessTokenUrl(pendingBase ?: Net.loginBase), "client_id" to clientId, "device_code" to code,
        "grant_type" to "urn:ietf:params:oauth:grant-type:device_code",
    ))

    /** GitHub documents the client-secret exception for tokens issued by the device flow. */
    suspend fun refresh(clientId: String, refreshToken: String): DevicePoll = decodePoll(post(
        accessTokenUrl(Net.DEFAULT_LOGIN_BASE), "client_id" to clientId, "refresh_token" to refreshToken,
        "grant_type" to "refresh_token",
    ))

    internal fun decodePoll(r: JsonObject): DevicePoll {
        r.str("access_token")?.takeIf { it.isNotBlank() }?.let {
            return DevicePoll.Authorized(it, r.str("refresh_token"), r.str("expires_in")?.toLongOrNull()?.takeIf { seconds -> seconds > 0 })
        }
        return when (r.str("error")) {
            "authorization_pending" -> DevicePoll.Pending
            "slow_down" -> DevicePoll.SlowDown(r.str("interval")?.toIntOrNull())
            "access_denied" -> DevicePoll.Failed(tr("已取消授权"))
            "expired_token" -> DevicePoll.Failed(tr("授权码已过期，请重新获取"))
            "incorrect_client_credentials" -> DevicePoll.Failed(tr("OAuth 应用配置无效，请使用 Token 登录"))
            "device_flow_disabled" -> DevicePoll.Failed(tr("OAuth 应用尚未启用设备授权"))
            else -> DevicePoll.Failed(r.str("error_description") ?: tr("GitHub 授权失败"))
        }
    }

    private suspend fun post(url: String, vararg fields: Pair<String, String>): JsonObject {
        val body = FormBody.Builder().apply { fields.forEach { add(it.first, it.second) } }.build()
        val request = Request.Builder().url(url).post(body)
            .header("Accept", "application/json").header("User-Agent", "MobileGH").build()
        return withContext(Dispatchers.IO) {
            client.routed().newCall(request).await().use { r ->
                if (!r.isSuccessful) throw ApiException(r.code, trf("授权请求失败 ({0})", r.code))
                val payload = Api.plain.parseToJsonElement(r.body.string()) as? JsonObject
                    ?: error(tr("未能获取有效的 GitHub 授权信息，请重新授权"))
                payload
            }
        }
    }
}
