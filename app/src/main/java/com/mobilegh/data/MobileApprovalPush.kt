package com.mobilegh.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import java.io.ByteArrayInputStream
import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.security.MessageDigest
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import com.mobilegh.i18n.tr

internal object MobilePushCodec {
    fun number(input: InputStream): Long {
        var value = 0L
        for (shift in 0..63 step 7) {
            val b = input.read()
            if (b < 0) throw EOFException(tr("推送数据被截断"))
            require(shift != 63 || b and 254 == 0) { tr("推送整数溢出") }
            value = value or ((b and 127).toLong() shl shift)
            if (b and 128 == 0) return value
        }
        error(tr("推送数据格式无效"))
    }

    fun exact(input: InputStream, length: Int): ByteArray {
        require(length in 0..1_048_576) { tr("推送数据长度无效") }
        val bytes = ByteArray(length)
        var offset = 0
        while (offset < length) {
            val n = input.read(bytes, offset, length - offset)
            if (n < 0) throw EOFException(tr("推送数据被截断"))
            if (n == 0) throw EOFException(tr("推送连接没有返回数据"))
            offset += n
        }
        return bytes
    }

    fun fields(data: ByteArray): Map<Int, List<ByteArray>> {
        val input = ByteArrayInputStream(data)
        val fields = mutableMapOf<Int, MutableList<ByteArray>>()
        while (input.available() > 0) {
            val tag = number(input)
            require(tag in 1..Int.MAX_VALUE && tag ushr 3 > 0)
            val value = when ((tag and 7).toInt()) {
                0 -> RegistrationProto.varint(number(input))
                1 -> exact(input, 8)
                2 -> { val length = number(input); require(length in 0..1_048_576); exact(input, length.toInt()) }
                5 -> exact(input, 4)
                else -> error(tr("推送数据类型无效"))
            }
            fields.getOrPut((tag ushr 3).toInt()) { mutableListOf() }.add(value)
        }
        return fields
    }

    fun decrypt(encoded: String, credentials: JsonObject): JsonObject {
        val data = Base64.getDecoder().decode(encoded)
        require(data.size >= 65 && data[0] == 0x80.toByte() && (data.size - 49) % 16 == 0) { tr("认证推送格式无效") }
        val encryption = Base64.getDecoder().decode(credentials.getValue("encryptionKey").jsonPrimitive.content)
        val auth = Base64.getDecoder().decode(credentials.getValue("hmacKey").jsonPrimitive.content)
        require(encryption.size == 32 && auth.size == 32)
        val mac = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(auth, "HmacSHA256")); update(data, 0, data.size - 32) }.doFinal()
        require(MessageDigest.isEqual(mac, data.copyOfRange(data.size - 32, data.size))) { tr("认证推送校验失败") }
        val plain = Cipher.getInstance("AES/CBC/PKCS5Padding").run {
            init(Cipher.DECRYPT_MODE, SecretKeySpec(encryption, "AES"), IvParameterSpec(data, 1, 16))
            doFinal(data, 17, data.size - 49)
        }
        return Json.parseToJsonElement(plain.toString(Charsets.UTF_8)).jsonObject
    }

    private val ipv4Regex = Regex("""(?<!\d)(?:(?:25[0-5]|2[0-4]\d|1?\d?\d)\.){3}(?:25[0-5]|2[0-4]\d|1?\d?\d)(?!\d)""")
    private val ipv6Regex = Regex("""(?<![0-9A-Fa-f:])(?:[0-9A-Fa-f]{1,4}:){2,7}[0-9A-Fa-f]{1,4}(?![0-9A-Fa-f:])""")
    private val deviceInTextRegex = Regex("""(?i)(?<!-)\b(?:from|using|on)\s+((?:Chrome|Safari|Firefox|Edge|Opera|Brave|Arc|GitHub\s+CLI|macOS|Windows|Linux|Ubuntu|Android|iOS|iPadOS|iPhone)(?:(?!\s+(?:near|in)\s+[A-Z])[^.,;()\n]){0,60})""")
    private val nearLocationRegex = Regex("""(?i)(?<!-)\bnear[ \t]+([\p{Lu}][\p{L}\p{N} \t,'-]{1,60})""")
    private val inLocationRegex = Regex("""(?<!-)\bin[ \t]+([\p{Lu}][\p{L}\p{N} \t,'-]{1,60})""")

    internal fun decodeVarint(bytes: ByteArray?): Long? {
        if (bytes == null || bytes.isEmpty()) return null
        return runCatching { number(ByteArrayInputStream(bytes)) }.getOrNull()
    }

    private fun parseTimestampMs(element: JsonElement?): Long? {
        val prim = element as? JsonPrimitive ?: return null
        val raw = prim.contentOrNull?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        raw.toLongOrNull()?.let { n ->
            return when {
                n in 1_000_000_000L..9_999_999_999L -> n * 1_000L
                n in 1_000_000_000_000L..9_999_999_999_999L -> n
                else -> null
            }
        }
        return runCatching { java.time.Instant.parse(raw).toEpochMilli() }.getOrNull()
    }

    private fun collectObjects(root: JsonObject): List<JsonObject> {
        val result = ArrayList<JsonObject>(4)
        result += root
        for (nested in listOf("data", "metadata", "context", "request", "device_info", "device", "location", "aps", "alert")) {
            val child = root[nested] as? JsonObject ?: continue
            result += child
            if (nested == "aps") (child["alert"] as? JsonObject)?.let { result += it }
        }
        return result
    }

    private fun findString(objects: List<JsonObject>, vararg keys: String): String? {
        for (obj in objects) {
            for (k in keys) {
                val prim = obj[k] as? JsonPrimitive ?: continue
                if (!prim.isString && prim.contentOrNull.isNullOrBlank()) continue
                val text = prim.contentOrNull?.trim()
                if (!text.isNullOrEmpty()) return text
            }
        }
        return null
    }

    private fun findTimestampMs(objects: List<JsonObject>, vararg keys: String): Long? {
        for (obj in objects) {
            for (k in keys) {
                parseTimestampMs(obj[k])?.let { return it }
            }
        }
        return null
    }

    /**
     * 从解密后的 GitHub `mobile_device_auth` 推送 JSON 与 MCS 发送时间中提取认证上下文。
     * 只提取真实存在于推送载荷中的字段，不猜测、不伪造缺失项。
     */
    fun parseAuthContext(
        notification: JsonObject,
        sentAtMs: Long? = null,
        fallbackNowMs: Long = System.currentTimeMillis(),
    ): MobileApprovalRequestContext {
        val objs = collectObjects(notification)
        val title = findString(objs, "title", "heading")
        val subtitle = findString(objs, "subtitle")
        val rawBody = findString(objs, "body", "message", "text")
        // 对齐官方 PushNotificationsService.c：subtitle 与 body 同时存在时合并保留，避免丢失副标题信息
        val body = listOfNotNull(subtitle, rawBody)
            .distinct()
            .joinToString("\n")
            .takeIf { it.isNotBlank() }
        val combinedText = listOfNotNull(title, body).joinToString("\n")

        val browser = findString(objs, "browser", "browser_name", "browserName", "client", "client_name")
        val os = findString(objs, "os", "os_name", "osName", "operating_system", "operatingSystem", "platform")
        val deviceRaw = findString(objs, "device_name", "deviceName", "device_model", "deviceModel", "device", "user_agent", "userAgent")
        val structuredDevice = listOfNotNull(browser, os).distinct().joinToString(" · ").ifBlank { deviceRaw }
        val device = structuredDevice?.takeIf { it.isNotBlank() }
            ?: deviceInTextRegex.find(combinedText)?.groupValues?.getOrNull(1)?.trim()?.takeIf { it.isNotEmpty() }

        val structuredIp = findString(objs, "ip", "ip_address", "ipAddress", "client_ip", "clientIp", "actor_ip", "actorIp", "remote_ip", "remoteIp")
        val ip = structuredIp
            ?: ipv4Regex.find(combinedText)?.value
            ?: ipv6Regex.find(combinedText)?.value

        val directLoc = findString(objs, "approximate_location", "approximateLocation", "geo_location", "geoLocation", "location")
        val city = findString(objs, "city")
        val region = findString(objs, "region", "state", "province")
        val country = findString(objs, "country", "country_name", "countryName")
        val partsLoc = listOfNotNull(city, region, country).distinct().joinToString(", ").ifBlank { null }
        val location = directLoc ?: partsLoc
            ?: (nearLocationRegex.find(combinedText) ?: inLocationRegex.find(combinedText))
                ?.groupValues?.getOrNull(1)?.trim()?.trimEnd('.', ',', ';')?.takeIf { it.isNotEmpty() }

        val timeMs = findTimestampMs(objs, "created_at", "createdAt", "requested_at", "requestedAt", "sent_at", "sentAt", "timestamp")
            ?: sentAtMs?.takeIf { it in 1_000_000_000_000L..9_999_999_999_999L }
            ?: fallbackNowMs

        return MobileApprovalRequestContext(
            receivedAtMs = timeMs,
            pushReceived = true,
            pushTitle = title,
            pushBody = body,
            device = device,
            ip = ip,
            location = location,
            payloadKeys = notification.keys.sorted(),
        )
    }
}

/** Authenticated FCM MCS connection, independent of Google Play services and the official APK. */
internal class MobileApprovalPush(private val credentials: JsonObject, private val receivedIds: List<String>) {
    @Volatile private var socket: Socket? = null
    fun close() { runCatching { socket?.close() } }

    suspend fun listen(
        onConnected: suspend (Boolean) -> Unit,
        onAuthRequest: suspend (Int, String?, MobileApprovalRequestContext) -> Unit,
    ) = withContext(Dispatchers.IO) {
        // 配置了代理时让推送长连接也走代理，否则 SOCKS/HTTP 模式下此 Socket 会绕过代理直连失败
        val proxy = AppNetwork.config.takeIf { it.mode != ProxyMode.System }?.proxy()
        val raw = proxy?.let { Socket(it) } ?: Socket()
        socket = raw
        try {
            raw.connect(InetSocketAddress("mtalk.google.com", 5228), 15_000)
            raw.soTimeout = 60_000
            val factory = SSLSocketFactory.getDefault() as SSLSocketFactory
            (factory.createSocket(raw, "mtalk.google.com", 5228, true) as SSLSocket).use { tls ->
                socket = tls
                tls.sslParameters = tls.sslParameters.apply { endpointIdentificationAlgorithm = "HTTPS" }
                tls.soTimeout = 60_000
                tls.startHandshake()
                val input = tls.inputStream
                val output = tls.outputStream
                val p = RegistrationProto
                val id = credentials.getValue("androidId").jsonPrimitive.content
                val login = p.string(1, "com.github.android-1.275.0") + p.string(2, "mcs.android.com") +
                    p.string(3, id) + p.string(4, id) + p.string(5, credentials.getValue("securityToken").jsonPrimitive.content) +
                    p.string(6, "android-${java.lang.Long.toHexString(java.lang.Long.parseUnsignedLong(id))}") +
                    p.bytes(8, p.string(1, "new_vc") + p.string(2, "1")) +
                    receivedIds.fold(byteArrayOf()) { bytes, value -> bytes + p.string(10, value) } +
                    p.number(12, 0) + p.number(14, 1) + p.number(16, 2) + p.number(17, 1)
                output.write(41)
                send(output, 2, login)
                val version = input.read()
                check(version == 41 || version == 38) { tr("推送协议版本不支持") }
                check(input.read() == 3) { tr("认证推送登录失败") }
                val loginResponse = MobilePushCodec.fields(packet(input))
                check(loginResponse[3] == null) { tr("认证推送登录被拒绝") }
                onConnected(true)
                var lastInbound = System.currentTimeMillis()
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val tag = try { input.read() } catch (_: SocketTimeoutException) {
                        check(System.currentTimeMillis() - lastInbound < 180_000) { tr("认证推送连接已超时") }
                        send(output, 0, byteArrayOf())
                        continue
                    }
                    if (tag < 0) throw EOFException(tr("认证推送连接已关闭"))
                    val data = packet(input)
                    lastInbound = System.currentTimeMillis()
                    if (tag == 0) { send(output, 1, byteArrayOf()); continue }
                    check(tag != 4 && tag != 10) { tr("认证推送连接已断开") }
                    if (tag != 8) continue
                    val fields = MobilePushCodec.fields(data)
                    fun text(field: Int) = fields[field]?.firstOrNull()?.toString(Charsets.UTF_8)
                    if (text(5) != "com.github.android" || text(3) != "890224420307") continue
                    val values = fields[7].orEmpty().associate { entry ->
                        val kv = MobilePushCodec.fields(entry)
                        kv[1]?.firstOrNull()?.toString(Charsets.UTF_8).orEmpty() to kv[2]?.firstOrNull()?.toString(Charsets.UTF_8).orEmpty()
                    }
                    val encoded = values["encrypted"] ?: continue
                    val notification = runCatching { MobilePushCodec.decrypt(encoded, credentials) }.getOrNull() ?: continue
                    if (notification["type"]?.jsonPrimitive?.content != "mobile_device_auth") continue
                    val requestId = notification["thread_id"]?.jsonPrimitive?.content?.toIntOrNull() ?: continue
                    val sentAtMs = MobilePushCodec.decodeVarint(fields[23]?.firstOrNull())
                    val authContext = MobilePushCodec.parseAuthContext(notification, sentAtMs = sentAtMs)
                    onAuthRequest(requestId, text(9), authContext)
                }
            }
        } finally {
            close(); raw.close(); socket = null
            onConnected(false)
        }
    }

    private fun packet(input: InputStream): ByteArray {
        val length = MobilePushCodec.number(input)
        require(length in 0..1_048_576)
        return MobilePushCodec.exact(input, length.toInt())
    }

    private fun send(output: OutputStream, tag: Int, data: ByteArray) {
        output.write(tag); output.write(RegistrationProto.varint(data.size.toLong())); output.write(data); output.flush()
    }
}
