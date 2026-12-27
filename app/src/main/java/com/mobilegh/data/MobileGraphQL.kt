package com.mobilegh.data

import android.content.Context
import com.mobilegh.i18n.tr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

enum class MobileCloudSupport { Unknown, Supported, Unavailable }

internal class MobileGraphQLUnavailableException(message: String) : IllegalStateException(message)

/**
 * GitHub 官方移动端一方私域 GraphQL 统一传输层：
 * - 自动优先使用当前账号对应的 GitHub Mobile OAuth 令牌（会话本身为一方 OAuth，或本机 2FA 授权留存的同账号一方令牌）；
 * - 若当前令牌无一方私域 Schema 权限（例如普通 PAT 且未启用本机 2FA），抛出 [MobileGraphQLUnavailableException]，
 *   让各业务模块无感降级为本机模式或公开 REST，绝不打断用户操作；
 * - 每次请求前后均校验 [StarListAccount]，杜绝切换账号后的跨账号串写。
 */
object MobileGraphQL {
    private val json = Json { ignoreUnknownKeys = true }
    private val http by lazy { Api.http.newBuilder().retryOnConnectionFailure(false).build() }
    @Volatile private var appContext: Context? = null

    fun init(context: Context) {
        appContext = context.applicationContext
    }

    internal fun isFirstPartySessionToken(login: String): Boolean {
        val activeClientId = Session.oauth?.clientId
            ?: Session.accounts.firstOrNull { it.login.equals(login, ignoreCase = true) }?.clientId
        return activeClientId == ApprovalOAuthProtocol.CLIENT_ID
    }

    internal fun mobileFallbackToken(login: String): String? {
        val ctx = appContext ?: return null
        return MobileApproval.mobileTokenFor(ctx, login)
    }

    fun hasFirstPartyAccess(login: String?): Boolean {
        val clean = login?.takeIf { it.isNotBlank() } ?: return false
        return isFirstPartySessionToken(clean) || mobileFallbackToken(clean) != null
    }

    internal fun isSchemaUnavailable(message: String, fieldHints: Collection<String>): Boolean {
        val low = message.lowercase()
        val unavailableReason = low.contains("doesn't exist") ||
            low.contains("does not exist") ||
            low.contains("undefined") ||
            low.contains("unknown") ||
            low.contains("not accessible") ||
            low.contains("forbidden")
        if (!unavailableReason) return false
        if (fieldHints.isEmpty()) return true
        return fieldHints.any { low.contains(it.lowercase()) }
    }

    private suspend fun executeWithToken(
        account: StarListAccount,
        token: String,
        query: String,
        variables: JsonObject,
        schemaHints: Collection<String>,
        fallbackError: String,
    ): JsonObject {
        val body = buildJsonObject {
            put("query", query)
            put("variables", variables)
        }
        val request = Api.buildApiRequest("POST", "/graphql", Api.jsonBody(body), force = true, callToken = token)
        return withContext(Dispatchers.IO) {
            currentCoroutineContext().ensureActive()
            check(account.matches(StarListAccount.current())) { tr("账号已切换或退出") }
            val resp = http.routed().newCall(request).await().use { response ->
                Resp(response.code, response.body.string(), response.headers)
            }
            val raw = Api.ensureOk(resp).body
            val root = json.parseToJsonElement(raw) as? JsonObject ?: error(tr("无法读取 GitHub 的同步结果，请稍后再试"))
            val errors = root["errors"] as? JsonArray
            if (!errors.isNullOrEmpty()) {
                val msg = (errors.firstOrNull() as? JsonObject)?.get("message")
                    ?.let { (it as? JsonPrimitive)?.contentOrNull }
                    .orEmpty()
                if (isSchemaUnavailable(msg, schemaHints)) {
                    throw MobileGraphQLUnavailableException(msg)
                }
                throw ApiException(400, DeviceAuth.insufficientScopes(msg) ?: msg.take(240).ifBlank { fallbackError })
            }
            root["data"] as? JsonObject ?: error(tr("GitHub 同步数据不完整"))
        }
    }

    suspend fun execute(
        account: StarListAccount,
        query: String,
        variables: JsonObject = JsonObject(emptyMap()),
        schemaHints: Collection<String> = emptyList(),
        fallbackError: String = tr("与 GitHub 同步失败，请稍后重试"),
    ): JsonObject {
        check(account.matches(StarListAccount.current())) { tr("账号已切换或退出") }
        val sessionToken = Session.token ?: error(tr("请先登录 GitHub"))
        val fallback = mobileFallbackToken(account.login)
        val primary = if (isFirstPartySessionToken(account.login) || fallback == null) sessionToken else fallback
        return try {
            executeWithToken(account, primary, query, variables, schemaHints, fallbackError)
        } catch (unavailable: MobileGraphQLUnavailableException) {
            if (primary != fallback && fallback != null) {
                executeWithToken(account, fallback, query, variables, schemaHints, fallbackError)
            } else {
                throw unavailable
            }
        }
    }
}
