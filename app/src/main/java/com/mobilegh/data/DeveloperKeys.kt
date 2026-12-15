package com.mobilegh.data

import com.mobilegh.i18n.tr
import com.mobilegh.i18n.trf
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.nio.ByteBuffer
import java.util.Base64

internal enum class KeyCategory(val path: String, val scope: String) {
    Authentication("/user/keys", "public_key"),
    Signing("/user/ssh_signing_keys", "ssh_signing_key"),
    Gpg("/user/gpg_keys", "gpg_key");

    fun title() = when (this) {
        Authentication -> tr("SSH 认证密钥")
        Signing -> tr("SSH 签名密钥")
        Gpg -> tr("GPG 密钥")
    }

    fun valid(key: String) = if (this == Gpg) validGpgPublicKey(key.trim()) else validSshPublicKey(key.trim())

    fun body(title: String, key: String) = buildJsonObject {
        require(title.isNotBlank() && valid(key)) { tr("请输入标题和有效的公钥") }
        if (this@KeyCategory == Gpg) {
            put("name", title.trim())
            put("armored_public_key", key.trim())
        } else {
            put("title", title.trim())
            put("key", key.trim())
        }
    }

    fun missingScope(level: String) = trf("当前令牌无法执行此操作，请授予 {0} 权限或使用具有相应账户权限的令牌。", "$level:$scope")
}

@Serializable
internal data class DeveloperKey(
    val id: Long, val title: String? = null, val name: String? = null, val keyId: String? = null,
    val key: String? = null, val createdAt: String? = null, val revoked: Boolean = false,
) {
    val label get() = title ?: name ?: keyId ?: "#$id"
}

internal data class DeveloperKeyList(val keys: List<DeveloperKey>, val canAdd: Boolean, val canDelete: Boolean)

internal fun validSshPublicKey(key: String): Boolean {
    if ('\n' in key || '\r' in key || "PRIVATE KEY" in key) return false
    val parts = key.split(Regex("[ \\t]+"), limit = 3)
    if (parts.size < 2) return false
    val bytes = runCatching { Base64.getDecoder().decode(parts[1]) }.getOrNull() ?: return false
    val data = ByteBuffer.wrap(bytes)
    fun field(): ByteArray? {
        if (data.remaining() < 4) return null
        val length = data.int
        if (length !in 1..data.remaining()) return null
        return ByteArray(length).also { data.get(it) }
    }
    val algorithm = field()?.toString(Charsets.US_ASCII) ?: return false
    if (algorithm != parts[0]) return false
    val valid = when (algorithm) {
        "ssh-ed25519" -> field()?.size == 32
        "ssh-rsa" -> field() != null && (field()?.size ?: 0) >= 128
        "sk-ssh-ed25519@openssh.com" -> field()?.size == 32 && field() != null
        "ecdsa-sha2-nistp256", "ecdsa-sha2-nistp384", "ecdsa-sha2-nistp521", "sk-ecdsa-sha2-nistp256@openssh.com" -> {
            val curve = field()?.toString(Charsets.US_ASCII) ?: return false
            val length = when (curve) {
                "nistp256" -> 65
                "nistp384" -> 97
                "nistp521" -> 133
                else -> return false
            }
            algorithm.substringBefore('@').endsWith("-$curve") && field()?.size == length &&
                (!algorithm.startsWith("sk-") || field() != null)
        }
        else -> false
    }
    return valid && !data.hasRemaining()
}

internal fun validGpgPublicKey(key: String): Boolean {
    val lines = key.lines()
    if (lines.first() != "-----BEGIN PGP PUBLIC KEY BLOCK-----" ||
        lines.last() != "-----END PGP PUBLIC KEY BLOCK-----" || "PRIVATE KEY" in key) return false
    val body = lines.drop(1).dropLast(1).dropWhile { it.isBlank() || ": " in it }
        .dropLastWhile { it.isBlank() || it.matches(Regex("=[A-Za-z0-9+/]{4}")) }.joinToString("")
    val bytes = runCatching { Base64.getDecoder().decode(body) }.getOrNull() ?: return false
    // Walk packet boundaries so truncated armor and private key packets cannot
    // pass validation just by changing the BEGIN/END labels.
    val packets = ByteBuffer.wrap(bytes)
    var first = true
    while (packets.hasRemaining()) {
        val header = packets.get().toInt() and 255
        if (header < 128 || !packets.hasRemaining()) return false
        val modern = header and 64 != 0
        val tag = if (modern) header and 63 else (header shr 2) and 15
        if (first && tag != 6 || tag == 5 || tag == 7) return false
        val length = if (modern) {
            val size = packets.get().toInt() and 255
            when {
                size < 192 -> size
                size < 224 && packets.hasRemaining() -> ((size - 192) shl 8) + (packets.get().toInt() and 255) + 192
                size == 255 && packets.remaining() >= 4 -> packets.int
                else -> return false
            }
        } else {
            val width = 1 shl (header and 3)
            if (packets.remaining() < width) return false
            when (width) {
                1 -> packets.get().toInt() and 255
                2 -> packets.short.toInt() and 65535
                4 -> packets.int
                else -> return false
            }
        }
        if (length !in 1..packets.remaining()) return false
        if (first && (length < 8 || packets.get(packets.position()).toInt() !in 3..6)) return false
        packets.position(packets.position() + length)
        first = false
    }
    return !first
}
