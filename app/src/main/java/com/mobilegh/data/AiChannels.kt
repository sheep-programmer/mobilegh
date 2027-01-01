package com.mobilegh.data

import android.content.SharedPreferences
import com.mobilegh.i18n.tr
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.IOException

/** Only non-secret settings go into the channel list. */
@Serializable
internal data class AiChannel(
    val id: String,
    val name: String,
    val baseUrl: String,
    val model: String,
    val streaming: Boolean = false,
    val reasoning: AiReasoningEffort = AiReasoningEffort.Default,
)

internal class AiCredentials(val channel: AiChannel, val key: String)

internal class AiChannelStore(private val prefs: SharedPreferences) {
    private val format = Json { ignoreUnknownKeys = true; coerceInputValues = true }

    private fun key(id: String) = "ai_channel_key_$id"

    fun load(): List<AiChannel> {
        val raw = prefs.getString("ai_channels", null)
        if (raw != null) return format.decodeFromString<List<AiChannel>>(raw)
        if (!prefs.contains("ai_base_url") && !prefs.contains("ai_api_key_enc") &&
            prefs.getString("provider", null) != TranslationProviderKind.CustomAi.name
        ) return emptyList()

        val preset = TranslationEngine.aiPresets.first()
        val url = prefs.getString("ai_base_url", null).orEmpty().ifBlank { preset.baseUrl }
        val legacy = AiChannel(
            "legacy", aiChannelName(url), url,
            prefs.getString("ai_model", null).orEmpty().ifBlank { preset.model },
            prefs.getBoolean("ai_streaming", false),
            AiReasoningEffort.entries.find { it.name == prefs.getString("ai_reasoning", null) }
                ?: AiReasoningEffort.Default,
        )
        val channels = listOf(legacy)
        // Move the ciphertext unchanged in the same edit. The Keystore may be locked at startup.
        prefs.edit().putString("ai_channels", format.encodeToString(channels))
            .putString("ai_active", legacy.id)
            .putString(key(legacy.id), prefs.getString("ai_api_key_enc", null))
            .remove("ai_api_key_enc").remove("ai_base_url").remove("ai_model")
            .remove("ai_streaming").remove("ai_reasoning").apply()
        return channels
    }

    fun selected(channels: List<AiChannel>) = channels.find { it.id == prefs.getString("ai_active", null) }

    fun readKey(id: String) = prefs.getString(key(id), null)?.let(Crypto::decrypt).orEmpty()

    fun persist(
        channels: List<AiChannel>, active: String?, updated: AiCredentials? = null, removed: String? = null,
    ) {
        val editor = prefs.edit().putString("ai_channels", format.encodeToString(channels))
            .putString("ai_active", active)
        if (updated != null) {
            val encrypted = updated.key.takeIf(String::isNotBlank)?.let(Crypto::encrypt)
            editor.putString(key(updated.channel.id), encrypted)
        }
        if (removed != null) editor.remove(key(removed))
        editor.apply()
    }
}

internal fun aiChannelName(url: String): String {
    val host = url.toHttpUrlOrNull()?.host ?: return "API"
    return TranslationEngine.aiPresets.firstOrNull { it.baseUrl.toHttpUrlOrNull()?.host == host }?.name ?: host
}

internal data class AiModelInfo(
    val id: String,
    val efforts: List<AiReasoningEffort>?,
    val defaultEffort: AiReasoningEffort? = null,
    val contextWindow: Long? = null,
    val displayName: String? = null,
) {
    fun levelsFor(host: String?): List<AiReasoningEffort>? {
        if (efforts != null) {
            if (host == "api.deepseek.com" && efforts.isNotEmpty() && AiReasoningEffort.None !in efforts) {
                return listOf(AiReasoningEffort.None) + efforts
            }
            return efforts
        }
        // Exact first-party models only. Compatible gateways can expose different parameters.
        if (host == "api.openai.com" && id in setOf("gpt-5.2", "gpt-5.2-2025-12-11", "gpt-5.4", "gpt-5.4-2026-03-05")) {
            return listOf(AiReasoningEffort.None, AiReasoningEffort.Low, AiReasoningEffort.Medium,
                AiReasoningEffort.High, AiReasoningEffort.XHigh)
        }
        return null
    }
}
internal data class AiModelPage(val models: List<AiModelInfo>, val after: String?)

private fun JsonObject.efforts(): List<AiReasoningEffort>? {
    val capabilities = this["capabilities"] as? JsonObject
    val reasoning = (this["reasoning"] ?: capabilities?.get("reasoning")) as? JsonObject
    val effort = this["effort"] as? JsonObject
    val explicit = listOfNotNull(this, capabilities, reasoning, effort).firstNotNullOfOrNull { source ->
        listOf("supported_reasoning_efforts", "reasoning_efforts", "reasoning_effort", "efforts", "supported_levels")
            .firstNotNullOfOrNull { name ->
                when (val value = source[name]) {
                    is JsonArray -> value
                    is JsonObject -> value["enum"] as? JsonArray
                    else -> null
                }
            }
    } ?: return if (capabilities?.get("reasoning") == JsonPrimitive(false)) emptyList() else null
    val names = explicit.mapNotNull { item ->
        val value = if (item is JsonObject) item["effort"] ?: item["value"] else item
        (value as? JsonPrimitive)?.contentOrNull?.lowercase()
    }
    return names.mapNotNull { wire -> AiReasoningEffort.entries.find { it.wire == wire } }.distinct()
}

internal fun parseAiModelPage(raw: String): AiModelPage {
    val root = Api.plain.parseToJsonElement(raw)
    val obj = root as? JsonObject
    val items = (obj?.get("data") ?: obj?.get("models") ?: root) as? JsonArray
        ?: throw IOException(tr("渠道没有返回模型列表，可手动填写模型名称。"))
    val models = items.mapNotNull { entry ->
        val info = entry as? JsonObject
        val id = ((info?.get("id") ?: info?.get("model") ?: info?.get("name") ?: entry) as? JsonPrimitive)
            ?.takeIf { it.isString }?.content?.trim()?.takeIf { it.isNotBlank() && it.length <= 512 }
            ?: return@mapNotNull null
        val input = info?.get("input_modalities") as? JsonArray
        val output = info?.get("output_modalities") as? JsonArray
        if (listOfNotNull(input, output).any { it.isNotEmpty() && JsonPrimitive("text") !in it }) return@mapNotNull null
        val name = (info?.get("name") as? JsonPrimitive)?.contentOrNull?.takeIf { it != id && it.length in 1..128 }
        val context = ((info?.get("context_window") ?: info?.get("context_length")) as? JsonPrimitive)?.longOrNull
        val default = ((info?.get("effort") as? JsonObject)?.get("default_level") as? JsonPrimitive)?.contentOrNull
        val efforts = info?.efforts()
        AiModelInfo(id, efforts, efforts?.find { it.wire == default }, context?.takeIf { it > 0 }, name)
    }.distinctBy { it.id }
    val after = if (obj?.get("has_more") == JsonPrimitive(true)) {
        (obj["last_id"] as? JsonPrimitive)?.contentOrNull ?: models.lastOrNull()?.id
    } else null
    return AiModelPage(models, after)
}
