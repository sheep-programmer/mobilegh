package com.mobilegh.data

import com.mobilegh.i18n.tr
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import org.jsoup.Jsoup

@Serializable
data class UserStatus(
    val emoji: String? = null,
    val message: String? = null,
    val indicatesLimitedAvailability: Boolean = false,
    val expiresAt: String? = null,
    val organizationId: String? = null,
    val organizationLogin: String? = null,
    private val renderedEmoji: String? = null,
) {
    val isEmpty: Boolean get() = !indicatesLimitedAvailability && displayEmoji.isBlank() && message.isNullOrBlank()
    val displayEmoji: String get() = renderedEmoji ?: GitHubEmoji.decode(emoji)
}

object UserStatusApi {
    private const val STATUS_FIELDS = "emoji emojiHTML message indicatesLimitedAvailability expiresAt"

    private const val OWN_FIELDS = "$STATUS_FIELDS organization { id login }"

    private const val VIEWER_STATUS_Q = """
        query ViewerStatus {
            viewer {
                status { $OWN_FIELDS }
            }
        }
    """

    private const val USER_STATUS_Q = """
        query UserStatus(${'$'}login: String!) {
            user(login: ${'$'}login) {
                status { $STATUS_FIELDS }
            }
        }
    """

    private const val CHANGE_STATUS_M = """
        mutation ChangeUserStatus(${'$'}input: ChangeUserStatusInput!) {
            changeUserStatus(input: ${'$'}input) {
                status { $OWN_FIELDS }
            }
        }
    """

    suspend fun getStatus(login: String, isViewer: Boolean = false, force: Boolean = false): UserStatus? {
        val root = if (isViewer) Api.graphqlRoot(VIEWER_STATUS_Q, force = force)
        else Api.graphqlRoot(USER_STATUS_Q, mapOf("login" to login), force = force)
        val fallback = tr("读取状态失败")
        val target = data(root, fallback).obj(if (isViewer) "viewer" else "user")
        return when (val status = target?.get("status")) {
            is JsonNull -> null
            is JsonObject -> parse(status)
            else -> throw ApiException(502, fallback)
        }
    }

    suspend fun setStatus(
        emoji: String?,
        message: String?,
        limitedAvailability: Boolean,
        expiresAt: String?,
        organizationId: String? = null,
    ): UserStatus? {
        val input = buildJsonObject {
            put("emoji", emoji?.trim()?.takeIf { it.isNotEmpty() })
            put("message", message?.trim()?.takeIf { it.isNotEmpty() })
            put("limitedAvailability", limitedAvailability)
            if (organizationId != null) put("organizationId", organizationId)
            put("expiresAt", expiresAt?.takeIf { it.isNotBlank() })
        }
        val root = Api.graphqlRoot(CHANGE_STATUS_M, mapOf("input" to input))
        val clearing = emoji.isNullOrBlank() && message.isNullOrBlank() && !limitedAvailability
        return parseChange(root, clearing)
    }

    private fun data(root: JsonObject, fallback: String): JsonObject {
        val errors = root.arr("errors")
        if (!errors.isNullOrEmpty()) {
            val message = errors.first().str("message")?.take(240)
            throw ApiException(400, DeviceAuth.insufficientScopes(message) ?: message ?: fallback)
        }
        return root.obj("data") ?: throw ApiException(502, fallback)
    }

    internal fun parseChange(root: JsonObject, clearing: Boolean): UserStatus? {
        val fallback = if (clearing) tr("清除状态失败") else tr("保存状态失败")
        val result = data(root, fallback).obj("changeUserStatus")?.get("status")
        if (clearing && result is JsonNull) return null
        val status = parse(result as? JsonObject ?: throw ApiException(502, fallback))
        if (status.isEmpty != clearing) throw ApiException(502, fallback)
        return status.takeUnless { it.isEmpty }
    }

    internal fun parse(obj: JsonObject): UserStatus {
        // GitHub 会把短码渲染成 <div>🦦</div>。缓存纯文本，保留原始 emoji 供编辑。
        val raw = obj.str("emoji")?.trim()?.takeIf { it.isNotEmpty() }
        val rendered = obj.str("emojiHTML")?.let { Jsoup.parseBodyFragment(it).text() }
            ?.takeIf { it.isNotBlank() && !it.startsWith(':') }
        val organization = obj.obj("organization")
        val organizationId = organization?.str("id")
        if (organization != null && organizationId.isNullOrBlank()) throw ApiException(502, tr("读取状态失败"))
        return UserStatus(
            emoji = raw ?: rendered,
            organizationId = organizationId,
            organizationLogin = organization?.str("login"),
            renderedEmoji = rendered?.takeUnless { it == raw },
            message = obj.str("message"),
            indicatesLimitedAvailability = obj["indicatesLimitedAvailability"]?.jsonPrimitive?.booleanOrNull ?: false,
            expiresAt = obj.str("expiresAt"),
        )
    }
}
