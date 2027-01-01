package com.mobilegh.data

import com.mobilegh.i18n.tr
import java.io.BufferedReader
import java.io.IOException

enum class AiReasoningEffort(val wire: String?) {
    Default(null), None("none"), Minimal("minimal"), Low("low"), Medium("medium"), High("high"), XHigh("xhigh"), Max("max"),
}

/** 只把首选答案的正文发给 UI。推理、角色、用量以及批量分隔符均不作为进度显示。 */
internal fun readAiStream(
    reader: BufferedReader,
    source: String?,
    onProgress: ((String) -> Unit)?,
): TranslationOutput {
    val text = StringBuilder()
    val event = StringBuilder()
    var stopped = false
    var done = false
    var lastUpdate = 0L

    fun dispatch() {
        if (event.isEmpty()) return
        val raw = event.toString().trim()
        event.clear()
        if (raw == "[DONE]") {
            done = true
            return
        }
        if (raw.isEmpty()) return
        val root = Api.plain.parseToJsonElement(raw)
        if (root.obj("error") != null) throw IOException("AI stream error")
        val choice = root.arr("choices")?.firstOrNull { (it.int("index") ?: 0) == 0 } ?: return
        val reason = choice.str("finish_reason")
        if (reason != null && reason != "stop") throw IllegalStateException(tr("译文不完整，请缩短原文或检查模型设置"))
        val delta = choice.obj("delta").str("content")
        if (!delta.isNullOrEmpty()) {
            text.append(delta)
            val now = System.nanoTime()
            if (onProgress != null && (lastUpdate == 0L || now - lastUpdate >= 50_000_000L)) {
                onProgress(text.toString())
                lastUpdate = now
            }
        }
        if (reason == "stop") stopped = true
    }

    while (!done) {
        val line = reader.readLine() ?: break
        when {
            line.isEmpty() -> dispatch()
            line.startsWith("data:") -> {
                if (event.isNotEmpty()) event.append('\n')
                event.append(line.removePrefix("data:").removePrefix(" "))
            }
            // 部分兼容服务接受 stream 参数但仍返回普通 JSON。
            text.isEmpty() && event.isEmpty() && line.trimStart().startsWith("{") ->
                return TranslationEngine.parseAiResponse(line + "\n" + reader.readText(), source)
        }
    }
    dispatch()
    if (!done && !stopped) throw IllegalStateException(tr("译文不完整，请缩短原文或检查模型设置"))
    if (text.isBlank()) throw IOException("Empty AI translation")
    return TranslationOutput(text.toString().trim(), source, TranslationProviderKind.CustomAi)
}
