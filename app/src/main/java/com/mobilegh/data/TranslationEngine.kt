package com.mobilegh.data

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.mobilegh.i18n.I18n
import com.mobilegh.i18n.tr
import java.io.IOException
import java.net.InetAddress
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Dispatcher
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response

/** 页面翻译展示样式：关闭（原文）、沉浸式双语对照、仅显示译文 */
enum class TranslationDisplayMode {
    Off,
    Bilingual,
    Translated,
}

/** 原生内置翻译引擎：零额外组件、零模型下载，开箱即用 */
enum class TranslationProviderKind {
    Auto,
    Bing,
    Google,
    CustomAi,
}

data class TranslationLanguageOption(val code: String, val nativeName: String)

data class TranslationOutput(
    val text: String,
    val detectedSource: String?,
    val provider: TranslationProviderKind,
)

data class AiTranslationPreset(
    val name: String,
    val baseUrl: String,
    val model: String,
)

/**
 * 原生内置翻译引擎（高速批量 + 微批合并 + 自适应选路 + 对冲容灾 + 后台预热）。
 *
 * - [TranslationProviderKind.Auto]：优先使用原生多句并发的 Google 批量通道（20 句 ~300ms），
 *   并在网络受限或超时 750ms 时自动对冲/切换至直连友好的必应翻译，按实测 RTT 自适应选优。
 * - [TranslationProviderKind.Bing] / [TranslationProviderKind.Google]：手动锁定单一内置引擎。
 * - [TranslationProviderKind.CustomAi]：支持任意 OpenAI 兼容 `/chat/completions` 接口，密钥经 Keystore AES-GCM 加密存储。
 */
object TranslationEngine {
    private const val PREFS_NAME = "translation_engine"
    private const val USER_AGENT =
        "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
    private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
    private const val BING_TOKEN_TTL_MS = 20L * 60_000L
    private const val PROVIDER_COOLDOWN_MS = 5L * 60_000L

    private const val GOOGLE_BATCH_MAX_ITEMS = 20
    private const val GOOGLE_BATCH_MAX_CHARS = 4_000
    private const val BING_BATCH_MAX_ITEMS = 5
    private const val BING_BATCH_MAX_CHARS = 1_200
    private const val AI_BATCH_MAX_ITEMS = 8
    private const val AI_BATCH_MAX_CHARS = 2_400

    private const val COALESCE_MAX_ITEMS = 16
    private const val COALESCE_MAX_CHARS = 3_000

    val targetLanguageOptions = listOf(
        TranslationLanguageOption("auto", "Auto"),
        TranslationLanguageOption("zh", "简体中文"),
        TranslationLanguageOption("en", "English"),
        TranslationLanguageOption("ja", "日本語"),
        TranslationLanguageOption("ko", "한국어"),
        TranslationLanguageOption("fr", "Français"),
        TranslationLanguageOption("de", "Deutsch"),
        TranslationLanguageOption("es", "Español"),
        TranslationLanguageOption("ru", "Русский"),
    )

    val aiPresets = listOf(
        AiTranslationPreset("DeepSeek", "https://api.deepseek.com/v1", "deepseek-flash"),
        AiTranslationPreset("OpenAI", "https://api.openai.com/v1", "gpt-4o-mini"),
        AiTranslationPreset("SiliconFlow", "https://api.siliconflow.cn/v1", "Qwen/Qwen2.5-7B-Instruct"),
        AiTranslationPreset("Ollama", "http://127.0.0.1:11434/v1", "qwen2.5:7b"),
    )

    private lateinit var prefs: SharedPreferences

    var provider by mutableStateOf(TranslationProviderKind.Auto)
        private set
    var defaultDisplayMode by mutableStateOf(TranslationDisplayMode.Bilingual)
        private set
    var targetLanguage by mutableStateOf("auto")
        private set
    var selectionEnabled by mutableStateOf(true)
        private set
    var floatingBallEnabled by mutableStateOf(false)
        private set
    var floatingBallHiddenForSession by mutableStateOf(false)
        private set
    var floatingBallDockedRight by mutableStateOf(true)
        private set
    var floatingBallYFraction by mutableStateOf(0.72f)
        private set
    var floatingBallAutoFade by mutableStateOf(true)
        private set
    var topBarButtonEnabled by mutableStateOf(true)
        private set
    private val defaultAi = AiCredentials(aiPresets.first().let { AiChannel("", it.name, it.baseUrl, it.model) }, "")
    private var credentials by mutableStateOf(defaultAi)
    private var channelStore: AiChannelStore? = null
    internal var aiChannels by mutableStateOf(emptyList<AiChannel>())
        private set
    internal val activeChannel get() = credentials.channel.takeIf { it.id.isNotEmpty() }
    val aiBaseUrl get() = credentials.channel.baseUrl
    val aiModel get() = credentials.channel.model
    val aiStreaming get() = credentials.channel.streaming
    val aiReasoning get() = credentials.channel.reasoning
    val aiHasKey get() = credentials.key.isNotBlank()

    /** 每次切换引擎 / 模型配置 / 清空缓存自增，通知页面缓存失效并重新翻译 */
    var configRevision by mutableIntStateOf(0)
        private set

    private val client by lazy {
        val dispatcher = Dispatcher().apply {
            maxRequests = 32
            maxRequestsPerHost = 12
        }
        OkHttpClient.Builder()
            .dispatcher(dispatcher)
            .proxySelector(AppNetwork.proxySelector())
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(18, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .callTimeout(25, TimeUnit.SECONDS)
            .build()
    }

    private val aiClient by lazy {
        client.newBuilder()
            .followRedirects(false)
            .followSslRedirects(false)
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(35, TimeUnit.SECONDS)
            .callTimeout(45, TimeUnit.SECONDS)
            .build()
    }

    private val probeClient by lazy {
        client.newBuilder()
            .connectTimeout(2500, TimeUnit.MILLISECONDS)
            .readTimeout(3000, TimeUnit.MILLISECONDS)
            .callTimeout(4000, TimeUnit.MILLISECONDS)
            .build()
    }

    internal var httpOverride: OkHttpClient? = null
    internal var googleEndpointOverride: String? = null
    internal var bingHostOverride: String? = null
    internal var autoHedgeDelayMs: Long = 450L
    internal var coalesceWindowMs: Long = 12L

    private fun activeClient(): OkHttpClient = httpOverride ?: client
    private fun activeAiClient(): OkHttpClient = httpOverride ?: aiClient
    private fun activeProbeClient(): OkHttpClient = httpOverride ?: probeClient

    private data class BingSession(
        val host: String,
        val ig: String,
        val key: String,
        val token: String,
        val iid: String,
        val cookie: String,
        val fetchedAt: Long,
        val seq: AtomicInteger = AtomicInteger(1),
    )

    private val bingLock = Mutex()
    @Volatile private var bingSession: BingSession? = null
    @Volatile private var googleFailedAt: Long = 0L
    @Volatile private var bingFailedAt: Long = 0L
    private val googleEmaMs = AtomicLong(0L)
    private val bingEmaMs = AtomicLong(0L)
    private val warmingUp = AtomicBoolean(false)

    private class InFlightEntry(
        val key: String,
        val deferred: CompletableDeferred<TranslationOutput> = CompletableDeferred(),
        var waiters: Int = 1,
        var batch: InFlightBatch? = null,
    )

    private class InFlightBatch(
        val entries: List<InFlightEntry>,
        var job: Job? = null,
    )

    private val requestSemaphore = Semaphore(10)
    private val inFlightLock = Any()
    private val inFlight = HashMap<String, InFlightEntry>()
    private val backgroundScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private fun releaseInFlightWaiter(entry: InFlightEntry) {
        val jobToCancel = synchronized(inFlightLock) {
            entry.waiters--
            val batch = entry.batch
            if (batch != null && batch.entries.all { it.waiters <= 0 && !it.deferred.isCompleted }) {
                batch.entries.forEach { inFlight.remove(it.key, it) }
                batch.job
            } else null
        }
        jobToCancel?.cancel()
    }

    /** 仅内存会话级 L1 缓存（不落明文磁盘；切号/登出/清缓存即时清空），实现跨页面零延迟命中 */
    private val memoryCache = ByteBudgetLruCache<String, TranslationOutput>(12 * 1024 * 1024) { key, value ->
        128 + 2 * (key.length + value.text.length + (value.detectedSource?.length ?: 0))
    }

    /** 完整覆盖连接建立、响应头与响应体读取的可取消请求：对冲取消时立即中断慢连接。 */
    private suspend fun <T> Call.executeCancellable(block: (Response) -> T): T =
        suspendCancellableCoroutine { cont ->
            cont.invokeOnCancellation { cancel() }
            enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (cont.isActive) cont.resumeWithException(e)
                }

                override fun onResponse(call: Call, response: Response) {
                    try {
                        val value = response.use(block)
                        if (cont.isActive) cont.resume(value)
                    } catch (t: Throwable) {
                        if (cont.isActive) cont.resumeWithException(t)
                    }
                }
            })
        }

    private data class CoalesceKey(
        val provider: TranslationProviderKind,
        val source: String?,
        val target: String,
        val generation: Int = Session.generation,
        val revision: Int = configRevision,
    )

    private class CoalesceEntry(
        val deferred: CompletableDeferred<TranslationOutput> = CompletableDeferred(),
        var waiters: Int = 0,
    )

    private class PendingBatch(
        val items: LinkedHashMap<String, CoalesceEntry> = LinkedHashMap(),
        var totalChars: Int = 0,
        var flushScheduled: Boolean = false,
    )

    private val coalesceLock = Any()
    private val pendingBatches = HashMap<CoalesceKey, PendingBatch>()

    fun init(context: Context) {
        ReadmeTranslations.init(context.cacheDir)
        prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        provider = runCatching {
            TranslationProviderKind.valueOf(prefs.getString("provider", TranslationProviderKind.Auto.name)!!)
        }.getOrDefault(TranslationProviderKind.Auto)
        defaultDisplayMode = runCatching {
            TranslationDisplayMode.valueOf(prefs.getString("default_mode", TranslationDisplayMode.Bilingual.name)!!)
        }.getOrDefault(TranslationDisplayMode.Bilingual).takeUnless { it == TranslationDisplayMode.Off }
            ?: TranslationDisplayMode.Bilingual
        targetLanguage = prefs.getString("target_lang", "auto")
            ?.takeIf { code -> targetLanguageOptions.any { it.code == code } } ?: "auto"
        selectionEnabled = prefs.getBoolean("selection_enabled", true)
        floatingBallEnabled = prefs.getBoolean("floating_ball_enabled", false)
        floatingBallHiddenForSession = false
        floatingBallDockedRight = prefs.getBoolean("floating_ball_dock_right", true)
        floatingBallYFraction = prefs.getFloat("floating_ball_y_fraction", 0.72f).coerceIn(0.14f, 0.86f)
        floatingBallAutoFade = prefs.getBoolean("floating_ball_auto_fade", true)
        topBarButtonEnabled = prefs.getBoolean("top_bar_button_enabled", true)
        val store = AiChannelStore(prefs)
        channelStore = store
        aiChannels = runCatching { store.load() }.getOrDefault(emptyList())
        credentials = store.selected(aiChannels)?.let {
            AiCredentials(it, runCatching { store.readKey(it.id) }.getOrDefault(""))
        } ?: defaultAi
        AppNetwork.addRouteChangeListener { onNetworkChanged() }
    }

    private fun onNetworkChanged() {
        googleFailedAt = 0L
        bingFailedAt = 0L
        googleEmaMs.set(0L)
        bingEmaMs.set(0L)
        runCatching { client.connectionPool.evictAll() }
        warmUpAsync()
    }

    /**
     * 后台静默预热（在首帧之后与网络切换时调用）：
     * - 预建立 Google HTTP/2 TLS 连接并判断当前网络是否直通，若受限立即标记冷却，避免首次点击白等超时；
     * - 预先拉取必应会话令牌，避免首次点击时临时拉取 HTML 导致 350ms+ 冷启动等待。
     */
    fun warmUpAsync() {
        if (httpOverride != null) return
        if (!warmingUp.compareAndSet(false, true)) return
        backgroundScope.launch {
            try {
                val active = provider
                coroutineScope {
                    if (active == TranslationProviderKind.Auto || active == TranslationProviderKind.Google) {
                        launch {
                            val t0 = System.nanoTime()
                            runCatching {
                                val url = "https://translate.googleapis.com/translate_a/t?client=gtx&sl=en&tl=zh-CN"
                                val req = Request.Builder()
                                    .url(url)
                                    .header("User-Agent", USER_AGENT)
                                    .post(FormBody.Builder(Charsets.UTF_8).add("q", "ok").build())
                                    .build()
                                activeProbeClient().newCall(req).await().use { resp ->
                                    if (!resp.isSuccessful) throw IOException("Google warmup HTTP ${resp.code}")
                                    resp.body.string()
                                }
                            }.onSuccess {
                                googleFailedAt = 0L
                                recordLatency(TranslationProviderKind.Google, (System.nanoTime() - t0) / 1_000_000L)
                            }.onFailure {
                                googleFailedAt = System.currentTimeMillis()
                            }
                        }
                    }
                    if (active == TranslationProviderKind.Auto || active == TranslationProviderKind.Bing) {
                        launch {
                            runCatching { ensureBingSession(forceRefresh = false) }
                                .onFailure { bingFailedAt = System.currentTimeMillis() }
                        }
                    }
                }
            } finally {
                warmingUp.set(false)
            }
        }
    }

    fun effectiveTargetLanguage(override: String? = null): String {
        val chosen = override?.takeIf { it.isNotBlank() && it != "auto" }
            ?: targetLanguage.takeIf { it != "auto" }
        return chosen ?: if (I18n.isEnglish) "en" else "zh"
    }

    fun languageLabel(code: String): String = when (code.lowercase(Locale.ROOT)) {
        "auto" -> tr("跟随应用语言")
        "zh", "zh-cn", "zh-hans" -> tr("简体中文")
        "zh-tw", "zh-hant" -> tr("繁体中文")
        "en" -> "English"
        "ja" -> "日本語"
        "ko" -> "한국어"
        "fr" -> "Français"
        "de" -> "Deutsch"
        "es" -> "Español"
        "ru" -> "Русский"
        else -> Locale.forLanguageTag(code).getDisplayLanguage(
            if (I18n.isEnglish) Locale.ENGLISH else Locale.SIMPLIFIED_CHINESE,
        ).ifBlank { code }
    }

    fun providerLabel(kind: TranslationProviderKind): String = when (kind) {
        TranslationProviderKind.Auto -> tr("自动（必应 / Google）")
        TranslationProviderKind.Bing -> tr("必应翻译")
        TranslationProviderKind.Google -> tr("Google 翻译")
        TranslationProviderKind.CustomAi -> tr("自定义 AI 模型")
    }

    fun shortProviderLabel(kind: TranslationProviderKind): String = when (kind) {
        TranslationProviderKind.Auto -> tr("内置翻译")
        TranslationProviderKind.Bing -> tr("必应翻译")
        TranslationProviderKind.Google -> tr("Google 翻译")
        TranslationProviderKind.CustomAi -> aiModel.takeIf { it.isNotBlank() }?.take(20) ?: tr("AI 翻译")
    }

    fun modeLabel(mode: TranslationDisplayMode): String = when (mode) {
        TranslationDisplayMode.Off -> tr("原文")
        TranslationDisplayMode.Bilingual -> tr("双语对照")
        TranslationDisplayMode.Translated -> tr("仅译文")
    }

    fun selectProvider(next: TranslationProviderKind) {
        if (provider == next) return
        provider = next
        if (::prefs.isInitialized) prefs.edit().putString("provider", next.name).apply()
        clearMemoryCache()
        configRevision++
        warmUpAsync()
    }

    /** 全局实时生效的翻译显示模式：所有页面与悬浮翻译球共享同一状态 */
    val activeDisplayMode: TranslationDisplayMode
        get() = if (Session.translateDocuments) defaultDisplayMode else TranslationDisplayMode.Off

    /** 设置全局翻译模式：开启/切换双语或仅译文会同步启用全局翻译；关闭会同步恢复全部页面原文 */
    fun setGlobalDisplayMode(mode: TranslationDisplayMode) {
        if (mode == TranslationDisplayMode.Off) {
            Session.chooseDocumentTranslation(false)
        } else {
            selectDefaultDisplayMode(mode)
            Session.chooseDocumentTranslation(true)
        }
    }

    fun selectDefaultDisplayMode(mode: TranslationDisplayMode) {
        val safe = if (mode == TranslationDisplayMode.Off) TranslationDisplayMode.Bilingual else mode
        if (defaultDisplayMode == safe) return
        defaultDisplayMode = safe
        if (::prefs.isInitialized) prefs.edit().putString("default_mode", safe.name).apply()
    }

    fun selectTargetLanguage(code: String) {
        val clean = if (targetLanguageOptions.any { it.code == code }) code else "auto"
        if (targetLanguage == clean) return
        targetLanguage = clean
        // 缓存键已包含目标语言，切回之前的语言时可复用组装好的段落。
        if (::prefs.isInitialized) prefs.edit().putString("target_lang", clean).apply()
    }

    fun chooseSelectionEnabled(on: Boolean) {
        if (selectionEnabled == on) return
        selectionEnabled = on
        if (::prefs.isInitialized) prefs.edit().putBoolean("selection_enabled", on).apply()
    }

    fun chooseFloatingBallEnabled(on: Boolean) {
        floatingBallEnabled = on
        if (on) floatingBallHiddenForSession = false
        if (::prefs.isInitialized) prefs.edit().putBoolean("floating_ball_enabled", on).apply()
    }

    fun hideFloatingBallForSession() {
        floatingBallHiddenForSession = true
    }

    fun restoreFloatingBallForSession() {
        floatingBallHiddenForSession = false
    }

    fun chooseFloatingBallAutoFade(on: Boolean) {
        if (floatingBallAutoFade == on) return
        floatingBallAutoFade = on
        if (::prefs.isInitialized) prefs.edit().putBoolean("floating_ball_auto_fade", on).apply()
    }

    fun updateFloatingBallDock(dockedRight: Boolean, yFraction: Float) {
        val clamped = yFraction.coerceIn(0.14f, 0.86f)
        floatingBallDockedRight = dockedRight
        floatingBallYFraction = clamped
        if (::prefs.isInitialized) {
            prefs.edit()
                .putBoolean("floating_ball_dock_right", dockedRight)
                .putFloat("floating_ball_y_fraction", clamped)
                .apply()
        }
    }

    fun chooseTopBarButtonEnabled(on: Boolean) {
        if (topBarButtonEnabled == on) return
        topBarButtonEnabled = on
        if (::prefs.isInitialized) prefs.edit().putBoolean("top_bar_button_enabled", on).apply()
    }

    val floatingBallVisible: Boolean
        get() = floatingBallEnabled && !floatingBallHiddenForSession

    private fun useCredentials(next: AiCredentials) {
        credentials = next
        clearMemoryCache()
        configRevision++
    }

    internal fun channelKey(id: String): String =
        channelStore?.readKey(id) ?: credentials.key.takeIf { id == activeChannel?.id }.orEmpty()

    internal fun saveAiChannel(channel: AiChannel, apiKey: String) {
        normalizeAiEndpoint(channel.baseUrl)
        require(channel.id.isNotBlank() && channel.model.isNotBlank() && channel.name.isNotBlank())
        val updated = AiCredentials(channel, apiKey.trim())
        val channels = if (aiChannels.any { it.id == channel.id }) {
            aiChannels.map { if (it.id == channel.id) channel else it }
        } else aiChannels + channel
        channelStore?.persist(channels, channel.id, updated)
        aiChannels = channels
        useCredentials(updated)
    }

    internal fun chooseAiChannel(id: String) {
        if (id == activeChannel?.id && provider == TranslationProviderKind.CustomAi) return
        val channel = aiChannels.first { it.id == id }
        val updated = AiCredentials(channel, channelKey(id))
        channelStore?.persist(aiChannels, id)
        useCredentials(updated)
        selectProvider(TranslationProviderKind.CustomAi)
    }

    internal fun deleteAiChannel(id: String) {
        val remaining = aiChannels.filterNot { it.id == id }
        val selected = activeChannel?.id
        channelStore?.persist(remaining, selected?.takeUnless { it == id }, removed = id)
        aiChannels = remaining
        if (selected == id) {
            if (provider == TranslationProviderKind.CustomAi) selectProvider(TranslationProviderKind.Auto)
            useCredentials(defaultAi)
        }
    }

    fun saveAiConfig(
        baseUrl: String, model: String, apiKey: String? = null,
        streaming: Boolean = aiStreaming, reasoning: AiReasoningEffort = aiReasoning,
    ) {
        val url = baseUrl.trim().ifBlank { defaultAi.channel.baseUrl }
        val channel = AiChannel(
            activeChannel?.id ?: java.util.UUID.randomUUID().toString(),
            activeChannel?.name?.takeIf { url == aiBaseUrl } ?: aiChannelName(url),
            url, model.trim().ifBlank { defaultAi.channel.model }, streaming, reasoning,
        )
        saveAiChannel(channel, apiKey ?: credentials.key.takeIf { url == aiBaseUrl }.orEmpty())
    }

    fun clearAiApiKey() = saveAiConfig(aiBaseUrl, aiModel, apiKey = "")

    fun currentAiApiKeyForEdit(): String = credentials.key

    fun clearMemoryCache() {
        memoryCache.evictAll()
    }

    fun invalidateCaches() {
        ReadmeTranslations.clear()
        bingSession = null
        googleFailedAt = 0L
        bingFailedAt = 0L
        googleEmaMs.set(0L)
        bingEmaMs.set(0L)
        memoryCache.evictAll()
        configRevision++
    }

    /**
     * 快速本地语种识别（零网络、零模型依赖）。
     */
    fun detectLanguageLocally(text: String): String? {
        var han = 0
        var kana = 0
        var hangul = 0
        var cyrillic = 0
        var arabic = 0
        var devanagari = 0
        var thai = 0
        var greek = 0
        var latin = 0
        val limit = minOf(text.length, 1500)
        for (i in 0 until limit) {
            val c = text[i]
            when {
                c in '\u3040'..'\u30ff' || c in '\u31f0'..'\u31ff' -> kana++
                c in '\uac00'..'\ud7af' || c in '\u1100'..'\u11ff' -> hangul++
                c in '\u4e00'..'\u9fff' || c in '\u3400'..'\u4dbf' -> han++
                c in '\u0400'..'\u04ff' -> cyrillic++
                c in '\u0600'..'\u06ff' -> arabic++
                c in '\u0900'..'\u097f' -> devanagari++
                c in '\u0e00'..'\u0e7f' -> thai++
                c in '\u0370'..'\u03ff' -> greek++
                (c in 'A'..'Z') || (c in 'a'..'z') || c in '\u00c0'..'\u024f' -> latin++
            }
        }
        val total = han + kana + hangul + cyrillic + arabic + devanagari + thai + greek + latin
        if (total == 0) return null
        if (kana >= 2 || (kana >= 1 && kana + han >= total / 3)) return "ja"
        if (hangul >= 2 && hangul >= han) return "ko"
        if (han >= 2 && han * 5 >= total) return "zh"
        if (cyrillic >= 3 && cyrillic * 2 >= total) return "ru"
        if (arabic >= 3 && arabic * 2 >= total) return "ar"
        if (devanagari >= 3 && devanagari * 2 >= total) return "hi"
        if (thai >= 3 && thai * 2 >= total) return "th"
        if (greek >= 3 && greek * 2 >= total) return "el"
        if (latin >= 2) {
            val lower = text.take(limit).lowercase(Locale.ROOT)
            if (lower.any { it in "äöüß" } && (lower.contains(" und ") || lower.contains(" die ") || lower.contains(" der "))) return "de"
            if (lower.any { it in "éèêàçù" } && (lower.contains(" le ") || lower.contains(" les ") || lower.contains(" des ") || lower.contains(" pour "))) return "fr"
            if (lower.any { it in "ñ¿¡áéíóú" } && (lower.contains(" para ") || lower.contains(" con ") || lower.contains(" los ") || lower.contains(" una "))) return "es"
            return "en"
        }
        return if (han > 0) "zh" else null
    }

    /** 检查待翻译文本是否已经与目标语言一致（避免中文翻译成中文的无谓请求） */
    fun matchesTargetLanguage(text: String, target: String): Boolean {
        val detected = detectLanguageLocally(text) ?: return false
        val normTarget = normalizeCode(target)
        return detected == normTarget
    }

    private fun normalizeCode(code: String): String {
        val clean = code.trim().lowercase(Locale.ROOT)
        return when {
            clean == "zh" || clean.startsWith("zh-") -> "zh"
            clean == "en" || clean.startsWith("en-") -> "en"
            else -> clean.substringBefore('-')
        }
    }

    private fun cacheKey(
        activeProvider: TranslationProviderKind,
        normSource: String?,
        normTarget: String,
        trimmed: String,
    ): String = "${Session.generation}|$configRevision|${activeProvider.name}|${normSource.orEmpty()}|$normTarget|$trimmed"

    /** 同步读取 L1 内存缓存，供 UI 首帧零闪烁展示。 */
    fun peekCache(
        text: String,
        target: String = effectiveTargetLanguage(),
        source: String? = null,
        providerOverride: TranslationProviderKind? = null,
    ): TranslationOutput? {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return null
        val normTarget = normalizeCode(target)
        val normSource = source?.takeIf { it.isNotBlank() && it != "auto" }?.let(::normalizeCode)
        val activeProvider = providerOverride ?: provider
        return memoryCache.get(cacheKey(activeProvider, normSource, normTarget, trimmed))
            ?: if (normSource != null) memoryCache.get(cacheKey(activeProvider, null, normTarget, trimmed)) else null
    }

    private fun writeMemoryCache(
        activeProvider: TranslationProviderKind,
        normSource: String?,
        normTarget: String,
        trimmed: String,
        output: TranslationOutput,
    ) {
        if (output.text.isBlank() || trimmed.length > 12_288 || output.text.length > 12_288) return
        memoryCache.put(cacheKey(activeProvider, normSource, normTarget, trimmed), output)
        if (normSource != null) {
            memoryCache.put(cacheKey(activeProvider, null, normTarget, trimmed), output)
        }
    }

    suspend fun translate(
        text: String,
        target: String = effectiveTargetLanguage(),
        source: String? = null,
        providerOverride: TranslationProviderKind? = null,
        immediate: Boolean = false,
        onProgress: ((String) -> Unit)? = null,
    ): TranslationOutput {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return TranslationOutput(text, source, providerOverride ?: provider)
        val normTarget = normalizeCode(target)
        val normSource = source?.takeIf { it.isNotBlank() && it != "auto" }?.let(::normalizeCode)
        val activeProvider = providerOverride ?: provider
        val key = cacheKey(activeProvider, normSource, normTarget, trimmed)

        memoryCache.get(key)?.let { return it }
        val existing = synchronized(inFlightLock) {
            inFlight[key]?.takeUnless { it.deferred.isCancelled }?.also { it.waiters++ }
        }
        if (existing != null) {
            try {
                return existing.deferred.await()
            } catch (cancel: CancellationException) {
                if (!currentCoroutineContext().isActive) throw cancel
                // 共享在途任务被另一条路径取消时，当前仍活跃的调用方直接走正常路径重试，避免段落永久卡住。
            } finally {
                releaseInFlightWaiter(existing)
            }
        }

        if (immediate || onProgress != null || coalesceWindowMs <= 0L) {
            return translateBatch(listOf(trimmed), normTarget, normSource, activeProvider, coalesce = false, onProgress = onProgress).first()
        }

        val groupKey = CoalesceKey(activeProvider, normSource, normTarget)
        val (deferred, entry) = enqueueCoalesced(groupKey, key, trimmed)
        return try {
            deferred.await()
        } catch (cancel: CancellationException) {
            if (entry != null) releaseCoalescedWaiter(groupKey, trimmed, entry)
            if (!currentCoroutineContext().isActive) throw cancel
            translateBatch(listOf(trimmed), normTarget, normSource, activeProvider, coalesce = false).first()
        }
    }

    private fun releaseCoalescedWaiter(groupKey: CoalesceKey, trimmed: String, entry: CoalesceEntry) {
        synchronized(coalesceLock) {
            entry.waiters--
            if (entry.waiters <= 0) {
                val batch = pendingBatches[groupKey] ?: return
                if (batch.items[trimmed] === entry) {
                    batch.items.remove(trimmed)
                    batch.totalChars = (batch.totalChars - trimmed.length).coerceAtLeast(0)
                    if (batch.items.isEmpty()) pendingBatches.remove(groupKey)
                }
            }
        }
    }

    private fun enqueueCoalesced(
        groupKey: CoalesceKey,
        flightKey: String,
        trimmed: String,
    ): Pair<CompletableDeferred<TranslationOutput>, CoalesceEntry?> {
        var toFlushNow: Pair<CoalesceKey, Map<String, CompletableDeferred<TranslationOutput>>>? = null
        val entry: CoalesceEntry
        synchronized(coalesceLock) {
            val batch = pendingBatches.getOrPut(groupKey) { PendingBatch() }
            val existing = batch.items[trimmed]
            if (existing != null) {
                existing.waiters++
                return existing.deferred to existing
            }

            entry = CoalesceEntry(waiters = 1)
            batch.items[trimmed] = entry
            batch.totalChars += trimmed.length

            if (batch.items.size >= COALESCE_MAX_ITEMS || batch.totalChars >= COALESCE_MAX_CHARS) {
                pendingBatches.remove(groupKey)
                toFlushNow = groupKey to batch.items.mapValuesTo(LinkedHashMap(batch.items.size)) { it.value.deferred }
            } else if (!batch.flushScheduled) {
                batch.flushScheduled = true
                backgroundScope.launch {
                    delay(coalesceWindowMs)
                    val flushed = synchronized(coalesceLock) {
                        // 旧批次可能已满或被取消，定时器不能提前发出下一批。
                        if (pendingBatches[groupKey] !== batch) return@synchronized null
                        pendingBatches.remove(groupKey)
                        batch.items.mapValuesTo(LinkedHashMap(batch.items.size)) { it.value.deferred }
                    } ?: return@launch
                    flushCoalescedBatch(groupKey, flushed)
                }
            }
        }
        toFlushNow?.let { (k, items) ->
            backgroundScope.launch { flushCoalescedBatch(k, items) }
        }
        return entry.deferred to entry
    }

    private suspend fun flushCoalescedBatch(
        groupKey: CoalesceKey,
        items: Map<String, CompletableDeferred<TranslationOutput>>,
    ) {
        val texts = items.keys.toList()
        if (texts.isEmpty()) return
        try {
            if (groupKey.generation != Session.generation || groupKey.revision != configRevision) {
                throw CancellationException("Translation session changed")
            }
            val outputs = translateBatch(
                texts = texts,
                target = groupKey.target,
                source = groupKey.source,
                providerOverride = groupKey.provider,
                coalesce = false,
            )
            texts.forEachIndexed { idx, text ->
                items[text]?.complete(outputs[idx])
            }
        } catch (cancel: CancellationException) {
            items.values.forEach { it.cancel(cancel) }
            throw cancel
        } catch (error: Throwable) {
            items.values.forEach { it.completeExceptionally(error) }
        }
    }

    /**
     * 批量翻译多段文本（保留原顺序），自动命中 L1 缓存、合并重复项与在途请求，并按引擎最优粒度打包并发请求。
     */
    suspend fun translateBatch(
        texts: List<String>,
        target: String = effectiveTargetLanguage(),
        source: String? = null,
        providerOverride: TranslationProviderKind? = null,
        coalesce: Boolean = false,
        onProgress: ((String) -> Unit)? = null,
    ): List<TranslationOutput> {
        if (texts.isEmpty()) return emptyList()
        val normTarget = normalizeCode(target)
        val normSource = source?.takeIf { it.isNotBlank() && it != "auto" }?.let(::normalizeCode)
        val activeProvider = providerOverride ?: provider

        // 小批量视口并发请求进入 12ms 微批窗口：同屏 6~12 个独立块自动合为 1 次 HTTP 请求，整屏齐出
        if (coalesce && coalesceWindowMs > 0L && texts.size < COALESCE_MAX_ITEMS) {
            val groupKey = CoalesceKey(activeProvider, normSource, normTarget)
            val acquired = ArrayList<Triple<String, CompletableDeferred<TranslationOutput>, CoalesceEntry?>>(texts.size)
            for (raw in texts) {
                val trimmed = raw.trim()
                if (trimmed.isEmpty()) {
                    acquired += Triple(trimmed, CompletableDeferred(TranslationOutput(raw, normSource, activeProvider)), null)
                } else {
                    val key = cacheKey(activeProvider, normSource, normTarget, trimmed)
                    val cached = memoryCache.get(key)
                    if (cached != null) {
                        acquired += Triple(trimmed, CompletableDeferred(cached), null)
                    } else {
                        val (d, e) = enqueueCoalesced(groupKey, key, trimmed)
                        acquired += Triple(trimmed, d, e)
                    }
                }
            }
            return try {
                acquired.map { it.second }.awaitAll()
            } catch (cancel: CancellationException) {
                for ((trimmed, _, entry) in acquired) {
                    if (entry != null) releaseCoalescedWaiter(groupKey, trimmed, entry)
                }
                if (!currentCoroutineContext().isActive) throw cancel
                translateBatch(texts, target, source, providerOverride, coalesce = false, onProgress = onProgress)
            }
        }

        val results = arrayOfNulls<TranslationOutput>(texts.size)
        val generation = Session.generation
        val waitingEntries = ArrayList<Pair<Int, InFlightEntry>>()
        val ownedIndices = LinkedHashMap<String, MutableList<Int>>()
        val ownedEntries = LinkedHashMap<String, InFlightEntry>()

        synchronized(inFlightLock) {
            texts.forEachIndexed { idx, raw ->
                val trimmed = raw.trim()
                if (trimmed.isEmpty()) {
                    results[idx] = TranslationOutput(raw, normSource, activeProvider)
                    return@forEachIndexed
                }
                val key = cacheKey(activeProvider, normSource, normTarget, trimmed)
                memoryCache.get(key)?.let {
                    results[idx] = it
                    return@forEachIndexed
                }
                ownedIndices[trimmed]?.let {
                    it += idx
                    return@forEachIndexed
                }
                val existing = inFlight[key]?.takeUnless { it.deferred.isCancelled }
                if (existing != null) {
                    existing.waiters++
                    waitingEntries += idx to existing
                } else {
                    val fresh = InFlightEntry(key)
                    inFlight[key] = fresh
                    ownedIndices[trimmed] = mutableListOf(idx)
                    ownedEntries[trimmed] = fresh
                }
            }
        }

        val toFetch = ownedIndices.keys.toList()
        val revision = configRevision
        val ai = credentials
        if (toFetch.isNotEmpty()) {
            val batchEntries = ownedEntries.values.toList()
            val batch = InFlightBatch(batchEntries)
            synchronized(inFlightLock) {
                batchEntries.forEach { it.batch = batch }
            }
            val job = backgroundScope.launch {
                try {
                    val outputs = if (activeProvider == TranslationProviderKind.CustomAi && onProgress != null && texts.size == 1) {
                        listOf(requestSemaphore.withPermit {
                            translateWithCustomAi(toFetch.single(), normSource, normTarget, ai, onProgress = onProgress)
                        })
                    } else {
                        executeTranslateBatch(toFetch, normSource, normTarget, activeProvider, ai)
                    }
                    if (generation != Session.generation || revision != configRevision) {
                        throw CancellationException("Translation settings changed")
                    }
                    toFetch.forEachIndexed { pos, trimmed ->
                        val out = outputs[pos]
                        writeMemoryCache(activeProvider, normSource, normTarget, trimmed, out)
                        ownedEntries[trimmed]?.deferred?.complete(out)
                    }
                } catch (cancel: CancellationException) {
                    ownedEntries.values.forEach { it.deferred.cancel(cancel) }
                } catch (error: Throwable) {
                    ownedEntries.values.forEach { it.deferred.completeExceptionally(error) }
                } finally {
                    synchronized(inFlightLock) {
                        ownedEntries.values.forEach { entry -> inFlight.remove(entry.key, entry) }
                    }
                }
            }
            synchronized(inFlightLock) {
                batch.job = job
                if (batchEntries.all { it.waiters <= 0 && !it.deferred.isCompleted }) {
                    batchEntries.forEach { inFlight.remove(it.key, it) }
                    job.cancel()
                }
            }
            for ((trimmed, entry) in ownedEntries) {
                val indices = ownedIndices[trimmed].orEmpty()
                for (idx in indices) waitingEntries += idx to entry
            }
        }

        val retryIndices = ArrayList<Int>()
        try {
            for ((idx, entry) in waitingEntries) {
                try {
                    results[idx] = entry.deferred.await()
                } catch (cancel: CancellationException) {
                    if (!currentCoroutineContext().isActive) throw cancel
                    retryIndices += idx
                }
            }
        } finally {
            // 同一批内每个 owned entry 只登记了 1 个 waiter，按 entry 引用去重释放
            val released = java.util.IdentityHashMap<InFlightEntry, Boolean>()
            for ((_, entry) in waitingEntries) {
                if (released.put(entry, true) == null) releaseInFlightWaiter(entry)
            }
        }

        if (retryIndices.isNotEmpty() && currentCoroutineContext().isActive) {
            val retryTexts = retryIndices.map { texts[it] }
            val retried = translateBatch(retryTexts, target, source, providerOverride, coalesce = false, onProgress = onProgress)
            retryIndices.forEachIndexed { pos, idx -> results[idx] = retried[pos] }
        }

        return results.map { it ?: TranslationOutput("", normSource, activeProvider) }
    }

    private suspend fun executeTranslateBatch(
        texts: List<String>,
        source: String?,
        target: String,
        kind: TranslationProviderKind,
        ai: AiCredentials,
    ): List<TranslationOutput> = when (kind) {
        TranslationProviderKind.Auto -> translateBatchAuto(texts, source, target)
        TranslationProviderKind.Bing -> translateBatchWithBing(texts, source, target)
        TranslationProviderKind.Google -> translateBatchWithGoogle(texts, source, target)
        TranslationProviderKind.CustomAi -> translateBatchWithCustomAi(texts, source, target, ai)
    }

    private fun recordLatency(kind: TranslationProviderKind, elapsedMs: Long) {
        val clamped = elapsedMs.coerceIn(1L, 30_000L)
        val target = when (kind) {
            TranslationProviderKind.Google -> googleEmaMs
            TranslationProviderKind.Bing -> bingEmaMs
            else -> return
        }
        while (true) {
            val prev = target.get()
            val next = if (prev == 0L) clamped else (prev * 3L + clamped) / 4L
            if (target.compareAndSet(prev, next)) break
        }
    }

    private fun chooseAutoOrder(): List<TranslationProviderKind> {
        val now = System.currentTimeMillis()
        val googleCool = now - googleFailedAt < PROVIDER_COOLDOWN_MS
        val bingCool = now - bingFailedAt < PROVIDER_COOLDOWN_MS
        return when {
            googleCool && !bingCool -> listOf(TranslationProviderKind.Bing, TranslationProviderKind.Google)
            !googleCool && bingCool -> listOf(TranslationProviderKind.Google, TranslationProviderKind.Bing)
            else -> {
                val gEma = googleEmaMs.get()
                val bEma = bingEmaMs.get()
                // 两个都健康且已有延迟统计时，谁更快优先谁；Google 原生批量吞吐更高，冷启动或接近时优先 Google
                if (gEma > 0L && bEma > 0L && bEma + 150L < gEma) {
                    listOf(TranslationProviderKind.Bing, TranslationProviderKind.Google)
                } else {
                    listOf(TranslationProviderKind.Google, TranslationProviderKind.Bing)
                }
            }
        }
    }

    private suspend fun runCandidate(
        candidate: TranslationProviderKind,
        texts: List<String>,
        source: String?,
        target: String,
    ): List<TranslationOutput> {
        val t0 = System.nanoTime()
        return try {
            val res = when (candidate) {
                TranslationProviderKind.Google -> translateBatchWithGoogle(texts, source, target)
                TranslationProviderKind.Bing -> translateBatchWithBing(texts, source, target)
                else -> error("Unexpected auto candidate: $candidate")
            }
            if (candidate == TranslationProviderKind.Google) googleFailedAt = 0L else bingFailedAt = 0L
            recordLatency(candidate, (System.nanoTime() - t0) / 1_000_000L)
            res
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (error: Throwable) {
            if (candidate == TranslationProviderKind.Google) googleFailedAt = System.currentTimeMillis()
            else bingFailedAt = System.currentTimeMillis()
            AppLog.warn("translation", "${candidate.name} failed: ${error.javaClass.simpleName}: ${error.message}")
            throw error
        }
    }

    /**
     * 自适应选路 + 对冲容灾：
     * 优先发最快健康通道；若主通道失败或超过 [autoHedgeDelayMs] 仍未返回，立即并发启动备用通道，先到者胜出并取消慢请求。
     */
    private suspend fun translateBatchAuto(
        texts: List<String>,
        source: String?,
        target: String,
    ): List<TranslationOutput> {
        val order = chooseAutoOrder()
        val primary = order[0]
        val secondary = order[1]
        val now = System.currentTimeMillis()
        val secondaryCool = if (secondary == TranslationProviderKind.Google) {
            now - googleFailedAt < PROVIDER_COOLDOWN_MS
        } else {
            now - bingFailedAt < PROVIDER_COOLDOWN_MS
        }

        // 若备用通道已处于冷却期，仅在主通道失败时再尝试备用通道，避免浪费流量
        if (secondaryCool || autoHedgeDelayMs <= 0L) {
            var lastError: Throwable? = null
            for (candidate in order) {
                try {
                    return runCandidate(candidate, texts, source, target)
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (error: Throwable) {
                    lastError = error
                }
            }
            throw lastError ?: IOException(tr("暂时连不上翻译服务，请检查网络"))
        }

        return coroutineScope {
            val winner = CompletableDeferred<List<TranslationOutput>>()
            val primaryFailed = CompletableDeferred<Throwable>()
            val secondaryFailed = CompletableDeferred<Throwable>()

            val primaryJob = launch {
                try {
                    val res = runCandidate(primary, texts, source, target)
                    winner.complete(res)
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (error: Throwable) {
                    primaryFailed.complete(error)
                }
            }

            val secondaryJob = launch {
                // 等待对冲窗口或主通道提前失败
                val hedgeTrigger = launch {
                    delay(autoHedgeDelayMs)
                }
                val failWatcher = launch {
                    primaryFailed.await()
                    hedgeTrigger.cancel()
                }
                hedgeTrigger.join()
                failWatcher.cancel()
                if (winner.isCompleted) return@launch
                try {
                    val res = runCandidate(secondary, texts, source, target)
                    winner.complete(res)
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (error: Throwable) {
                    secondaryFailed.complete(error)
                }
            }

            val failureWatcher = launch {
                val e1 = primaryFailed.await()
                val e2 = secondaryFailed.await()
                winner.completeExceptionally(e2.takeIf { it !is CancellationException } ?: e1)
            }

            try {
                winner.await()
            } finally {
                failureWatcher.cancel()
                primaryJob.cancel()
                secondaryJob.cancel()
                coroutineContext.cancelChildren()
            }
        }
    }

    private fun chunkTexts(
        texts: List<String>,
        maxItems: Int,
        maxChars: Int,
    ): List<List<String>> {
        val chunks = ArrayList<List<String>>()
        var current = ArrayList<String>()
        var chars = 0
        for (t in texts) {
            if (current.isNotEmpty() && (current.size >= maxItems || chars + t.length > maxChars)) {
                chunks += current
                current = ArrayList()
                chars = 0
            }
            current += t
            chars += t.length
        }
        if (current.isNotEmpty()) chunks += current
        return chunks
    }

    // ---------------- Google Translate (Native Multi-q Batch via translate_a/t) ----------------

    internal fun googleLangCode(code: String): String = when (normalizeCode(code)) {
        "zh" -> "zh-CN"
        else -> normalizeCode(code)
    }

    private suspend fun translateBatchWithGoogle(
        texts: List<String>,
        source: String?,
        target: String,
    ): List<TranslationOutput> {
        val chunks = chunkTexts(texts, GOOGLE_BATCH_MAX_ITEMS, GOOGLE_BATCH_MAX_CHARS)
        if (chunks.size == 1) {
            return requestSemaphore.withPermit { translateGoogleChunk(chunks[0], source, target) }
        }
        return coroutineScope {
            chunks.map { chunk ->
                async {
                    requestSemaphore.withPermit { translateGoogleChunk(chunk, source, target) }
                }
            }.awaitAll().flatten()
        }
    }

    private suspend fun translateGoogleChunk(
        chunk: List<String>,
        source: String?,
        target: String,
    ): List<TranslationOutput> {
        val sl = source?.let(::googleLangCode) ?: "auto"
        val tl = googleLangCode(target)
        val base = googleEndpointOverride ?: "https://translate.googleapis.com/translate_a/t"
        val isLegacySingle = base.contains("/translate_a/single")
        if (isLegacySingle && chunk.size > 1) {
            return coroutineScope {
                chunk.map { item -> async { translateGoogleChunk(listOf(item), source, target).first() } }.awaitAll()
            }
        }
        val url = if (isLegacySingle) {
            "$base?client=gtx&sl=$sl&tl=$tl&dt=t"
        } else {
            "$base?client=gtx&sl=$sl&tl=$tl"
        }
        val bodyBuilder = FormBody.Builder(Charsets.UTF_8)
        for (t in chunk) bodyBuilder.add("q", t)
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .post(bodyBuilder.build())
            .build()
        val raw = activeClient().newCall(req).executeCancellable { resp ->
            if (!resp.isSuccessful) throw IOException("Google HTTP ${resp.code}")
            resp.body.string()
        }
        return parseGoogleBatchResponse(raw, chunk.size, source)
    }

    internal fun parseGoogleBatchResponse(
        raw: String,
        expectedCount: Int,
        fallbackSource: String?,
    ): List<TranslationOutput> {
        val root = Api.plain.parseToJsonElement(raw).jsonArray
        // 兼容旧版 translate_a/single 响应：[[["译文","原文",...], ...], null, "en"]
        if (expectedCount == 1 && root.getOrNull(0) is JsonArray) {
            val first = root[0].jsonArray
            if (first.getOrNull(0) is JsonArray) {
                return listOf(parseGoogleResponse(raw))
            }
        }
        if (root.size != expectedCount) {
            throw IOException("Google batch size mismatch: expected $expectedCount, got ${root.size}")
        }
        return root.map { elem ->
            when (elem) {
                is JsonPrimitive -> {
                    val text = elem.contentOrNull.orEmpty()
                    if (text.isBlank()) throw IOException("Empty Google batch translation")
                    TranslationOutput(text, fallbackSource, TranslationProviderKind.Google)
                }
                is JsonArray -> {
                    val text = (elem.getOrNull(0) as? JsonPrimitive)?.contentOrNull.orEmpty()
                    val detected = (elem.getOrNull(1) as? JsonPrimitive)?.contentOrNull?.let(::normalizeCode) ?: fallbackSource
                    if (text.isBlank()) throw IOException("Empty Google batch translation")
                    TranslationOutput(text, detected, TranslationProviderKind.Google)
                }
                else -> throw IOException("Malformed Google batch element")
            }
        }
    }

    internal fun parseGoogleResponse(raw: String): TranslationOutput {
        val root = Api.plain.parseToJsonElement(raw).jsonArray
        val segments = root.getOrNull(0) as? JsonArray ?: throw IOException("Malformed Google translation payload")
        val sb = StringBuilder()
        for (item in segments) {
            val pair = item as? JsonArray ?: continue
            val translated = (pair.getOrNull(0) as? JsonPrimitive)?.contentOrNull ?: continue
            sb.append(translated)
        }
        val detected = (root.getOrNull(2) as? JsonPrimitive)?.contentOrNull?.let(::normalizeCode)
        val result = sb.toString()
        if (result.isBlank()) throw IOException("Empty Google translation")
        return TranslationOutput(result, detected, TranslationProviderKind.Google)
    }

    // ---------------- Sentinel Batch Packing (Bing & Custom AI) ----------------

    private val sentinelRegex = Regex("""(?:<<<|＜＜＜)\s*MGH\s*(\d+)\s*(?:>>>|＞＞＞)""")

    internal fun packSentinelBatch(items: List<String>): String = buildString {
        items.forEachIndexed { idx, text ->
            if (idx > 0) append("\n\n")
            append("<<<MGH").append(idx).append(">>>\n")
            append(text)
        }
    }

    internal fun unpackSentinelBatch(translated: String, expectedCount: Int): List<String>? {
        val matches = sentinelRegex.findAll(translated).toList()
        if (matches.size != expectedCount) return null
        val out = ArrayList<String>(expectedCount)
        for (i in 0 until expectedCount) {
            val m = matches[i]
            val id = m.groupValues[1].toIntOrNull() ?: return null
            if (id != i) return null
            val start = m.range.last + 1
            val end = if (i + 1 < expectedCount) matches[i + 1].range.first else translated.length
            val segment = translated.substring(start, end).trim()
            if (segment.isBlank()) return null
            out += segment
        }
        return out
    }

    // ---------------- Bing Translator (Direct Access + Parallel Small Batches) ----------------

    internal fun bingLangCode(code: String): String = when (normalizeCode(code)) {
        "zh" -> "zh-Hans"
        else -> normalizeCode(code)
    }

    private val bingIgRegex = Regex("""IG\s*:\s*"([A-Za-z0-9]+)"""" )
    private val bingParamsRegex = Regex("""params_AbusePreventionHelper\s*=\s*\[\s*(\d+)\s*,\s*"([^"]+)"\s*""")
    private val bingIidRegex = Regex("""data-iid="([^"]+)"""")

    private suspend fun ensureBingSession(forceRefresh: Boolean = false): BingSession = bingLock.withLock {
        val existing = bingSession
        if (!forceRefresh && existing != null && System.currentTimeMillis() - existing.fetchedAt < BING_TOKEN_TTL_MS) {
            return@withLock existing
        }
        val hosts = bingHostOverride?.let { listOf(it) } ?: listOf("https://cn.bing.com", "https://www.bing.com")
        var lastError: Throwable? = null
        for (host in hosts) {
            try {
                val req = Request.Builder()
                    .url("$host/translator")
                    .header("User-Agent", USER_AGENT)
                    .header("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.8")
                    .get()
                    .build()
                val session = activeClient().newCall(req).executeCancellable { resp ->
                    if (!resp.isSuccessful) throw IOException("Bing bootstrap HTTP ${resp.code}")
                    val html = resp.body.string()
                    val ig = bingIgRegex.find(html)?.groupValues?.get(1) ?: throw IOException("Bing IG missing")
                    val params = bingParamsRegex.find(html) ?: throw IOException("Bing token missing")
                    val iid = bingIidRegex.find(html)?.groupValues?.get(1) ?: "translator.5028"
                    val cookies = resp.headers("Set-Cookie")
                        .map { it.substringBefore(';').trim() }
                        .filter { it.isNotEmpty() }
                        .joinToString("; ")
                    BingSession(host, ig, params.groupValues[1], params.groupValues[2], iid, cookies, System.currentTimeMillis())
                }
                bingSession = session
                return@withLock session
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Throwable) {
                lastError = error
            }
        }
        throw lastError ?: IOException("Bing session bootstrap failed")
    }

    private suspend fun translateBatchWithBing(
        texts: List<String>,
        source: String?,
        target: String,
    ): List<TranslationOutput> {
        val chunks = chunkTexts(texts, BING_BATCH_MAX_ITEMS, BING_BATCH_MAX_CHARS)
        if (chunks.size == 1) {
            return translateBingChunk(chunks[0], source, target)
        }
        // 预先拿到会话避免多个并发 chunk 重复排队
        ensureBingSession(forceRefresh = false)
        return coroutineScope {
            chunks.map { chunk -> async { translateBingChunk(chunk, source, target) } }.awaitAll().flatten()
        }
    }

    private suspend fun translateBingChunk(
        chunk: List<String>,
        source: String?,
        target: String,
    ): List<TranslationOutput> {
        if (chunk.size == 1) {
            return listOf(requestSemaphore.withPermit { translateSingleWithBing(chunk[0], source, target) })
        }
        val canPack = chunk.none { "MGH" in it }
        if (canPack) {
            val packed = packSentinelBatch(chunk)
            val combined = requestSemaphore.withPermit { translateSingleWithBing(packed, source, target) }
            val unpacked = unpackSentinelBatch(combined.text, chunk.size)
            if (unpacked != null) {
                return unpacked.map { TranslationOutput(it, combined.detectedSource, TranslationProviderKind.Bing) }
            }
        }
        // 边界降级：标记被模型改写时退回并发单条，绝不静默错位
        return coroutineScope {
            chunk.map { item ->
                async { requestSemaphore.withPermit { translateSingleWithBing(item, source, target) } }
            }.awaitAll()
        }
    }

    private suspend fun translateSingleWithBing(text: String, source: String?, target: String): TranslationOutput {
        var session = ensureBingSession(forceRefresh = false)
        var attempt = 0
        while (true) {
            attempt++
            val seq = session.seq.getAndIncrement()
            val url = "${session.host}/ttranslatev3?isVertical=1&IG=${session.ig}&IID=${session.iid}.$seq"
            val form = FormBody.Builder(Charsets.UTF_8)
                .add("fromLang", source?.let(::bingLangCode) ?: "auto-detect")
                .add("to", bingLangCode(target))
                .add("text", text)
                .add("token", session.token)
                .add("key", session.key)
                .build()
            val reqBuilder = Request.Builder()
                .url(url)
                .header("User-Agent", USER_AGENT)
                .header("Referer", "${session.host}/translator")
                .post(form)
            if (session.cookie.isNotBlank()) reqBuilder.header("Cookie", session.cookie)
            val raw = activeClient().newCall(reqBuilder.build()).executeCancellable { resp ->
                if (!resp.isSuccessful) {
                    if (attempt == 1) return@executeCancellable null
                    throw IOException("Bing HTTP ${resp.code}")
                }
                resp.body.string()
            }
            if (raw == null) {
                session = ensureBingSession(forceRefresh = true)
                continue
            }
            try {
                return parseBingResponse(raw)
            } catch (error: Throwable) {
                if (attempt == 1) {
                    session = ensureBingSession(forceRefresh = true)
                    continue
                }
                throw error
            }
        }
    }

    internal fun parseBingResponse(raw: String): TranslationOutput {
        val elem = Api.plain.parseToJsonElement(raw)
        if (elem is JsonObject) {
            val code = elem["statusCode"]?.jsonPrimitive?.contentOrNull
            throw IOException("Bing rejected request ($code)")
        }
        val first = elem.jsonArray.firstOrNull()?.jsonObject ?: throw IOException("Empty Bing response")
        val detected = first["detectedLanguage"]?.jsonObject?.get("language")?.jsonPrimitive?.contentOrNull?.let(::normalizeCode)
        val translated = first["translations"]?.jsonArray?.firstOrNull()?.jsonObject?.get("text")?.jsonPrimitive?.contentOrNull
        if (translated.isNullOrBlank()) throw IOException("Empty Bing translation")
        return TranslationOutput(translated, detected, TranslationProviderKind.Bing)
    }

    // ---------------- Custom OpenAI-Compatible AI Model ----------------

    internal fun normalizeAiEndpoint(baseUrl: String): String {
        val trimmed = baseUrl.trim().trimEnd('/')
        val url = trimmed.toHttpUrlOrNull() ?: throw IllegalArgumentException(tr("AI 接口地址格式无效"))
        if (url.username.isNotEmpty() || url.password.isNotEmpty() || url.query != null || url.fragment != null) {
            throw IllegalArgumentException(tr("AI 接口地址格式无效"))
        }
        if (url.scheme != "https" && !isLocalOrPrivateHost(url.host)) {
            throw IllegalArgumentException(tr("远程服务请用 HTTPS。只有本机或局域网地址可以用 HTTP。"))
        }
        return if (trimmed.endsWith("/chat/completions", ignoreCase = true)) trimmed else "$trimmed/chat/completions"
    }

    private fun isLocalOrPrivateHost(host: String): Boolean {
        val lower = host.lowercase(Locale.ROOT)
        if (lower == "localhost" || lower == "127.0.0.1" || lower == "::1" || lower == "10.0.2.2") return true
        // Never do a DNS lookup during editing or allow a DNS alias to bypass HTTPS.
        if (':' !in host && host.any { it !in '0'..'9' && it != '.' }) return false
        val addr = runCatching { InetAddress.getByName(host) }.getOrNull() ?: return false
        return addr.isLoopbackAddress || addr.isSiteLocalAddress
    }

    internal suspend fun discoverAiModels(baseUrl: String, apiKey: String): List<AiModelInfo> =
        withContext(Dispatchers.IO) {
            val endpoint = normalizeAiEndpoint(baseUrl).dropLast("/chat/completions".length) + "/models"
            val client = activeAiClient().newBuilder()
                .followRedirects(false).followSslRedirects(false).callTimeout(10, TimeUnit.SECONDS).build()
            val results = linkedMapOf<String, AiModelInfo>()
            val cursors = mutableSetOf<String>()
            var after: String? = null
            do {
                val url = requireNotNull(endpoint.toHttpUrlOrNull()).newBuilder()
                after?.let { url.addQueryParameter("after", it) }
                val request = Request.Builder().url(url.build()).header("Accept", "application/json")
                if (apiKey.isNotBlank()) request.header("Authorization", "Bearer ${apiKey.trim()}")
                val page = client.newCall(request.build()).executeCancellable { response ->
                    if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
                    val source = response.body.source()
                    if (source.request(4L * 1024 * 1024 + 1)) throw IOException(tr("模型列表过大，请手动填写模型名称。"))
                    parseAiModelPage(source.readUtf8())
                }
                page.models.forEach { results.putIfAbsent(it.id, it) }
                after = page.after
            } while (after != null && cursors.add(after) && cursors.size < 10 && results.size < 10_000)
            if (results.isEmpty()) throw IOException(tr("渠道没有返回模型列表，可手动填写模型名称。"))
            results.values.toList()
        }

    private suspend fun translateBatchWithCustomAi(
        texts: List<String>,
        source: String?,
        target: String,
        ai: AiCredentials,
    ): List<TranslationOutput> {
        val chunks = chunkTexts(texts, AI_BATCH_MAX_ITEMS, AI_BATCH_MAX_CHARS)
        if (chunks.size == 1) {
            return translateAiChunk(chunks[0], source, target, ai)
        }
        return coroutineScope {
            chunks.map { chunk -> async { translateAiChunk(chunk, source, target, ai) } }.awaitAll().flatten()
        }
    }

    private suspend fun translateAiChunk(
        chunk: List<String>,
        source: String?,
        target: String,
        ai: AiCredentials,
    ): List<TranslationOutput> {
        if (chunk.size == 1) {
            return listOf(requestSemaphore.withPermit { translateWithCustomAi(chunk[0], source, target, ai) })
        }
        if (chunk.none { "MGH" in it }) {
            val packed = packSentinelBatch(chunk)
            val combined = requestSemaphore.withPermit {
                translateWithCustomAi(packed, source, target, ai, batchMode = true)
            }
            val unpacked = unpackSentinelBatch(combined.text, chunk.size)
            if (unpacked != null) {
                return unpacked.map { TranslationOutput(it, combined.detectedSource, TranslationProviderKind.CustomAi) }
            }
        }
        return coroutineScope {
            chunk.map { item ->
                async { requestSemaphore.withPermit { translateWithCustomAi(item, source, target, ai) } }
            }.awaitAll()
        }
    }

    private suspend fun translateWithCustomAi(
        text: String,
        source: String?,
        target: String,
        ai: AiCredentials,
        batchMode: Boolean = false,
        onProgress: ((String) -> Unit)? = null,
    ): TranslationOutput {
        val endpoint = normalizeAiEndpoint(ai.channel.baseUrl)
        val model = ai.channel.model.trim()
        if (model.isBlank()) throw IllegalStateException(tr("请在翻译设置中填写模型名称"))
        val key = ai.key
        val streaming = ai.channel.streaming
        val reasoning = ai.channel.reasoning
        val targetName = when (normalizeCode(target)) {
            "zh" -> "Simplified Chinese"
            "en" -> "English"
            "ja" -> "Japanese"
            "ko" -> "Korean"
            "fr" -> "French"
            "de" -> "German"
            "es" -> "Spanish"
            "ru" -> "Russian"
            else -> target
        }
        val systemPrompt = buildString {
            append("You are an expert technical translator for GitHub documentation, issues, pull requests, and developer discussions. ")
            append("Translate the user's text accurately and naturally into ").append(targetName).append(". ")
            append("Preserve all placeholder tags like [XQ0X], [XQ1X] verbatim in their exact format and count. ")
            if (batchMode) {
                append("The input contains multiple numbered blocks separated by <<<MGH0>>>, <<<MGH1>>>, etc. ")
                append("Keep EVERY <<<MGHn>>> marker line verbatim in the exact same order, translating only the text under each marker. ")
            }
            append("Preserve inline code, CLI flags, API identifiers, URLs, file paths, @mentions, and owner/repo names. ")
            if (normalizeCode(target) == "zh") {
                append("Use standard GitHub Simplified Chinese developer terminology. ")
            }
            append("Output ONLY the translated text without explanations, quotes, or extra markdown fences.")
        }
        val payload = buildJsonObject {
            put("model", model)
            if (streaming) put("stream", true)
            if (endpoint.toHttpUrlOrNull()?.host == "api.deepseek.com" && reasoning == AiReasoningEffort.None) {
                put("thinking", buildJsonObject { put("type", "disabled") })
            } else if (reasoning.wire != null) {
                put("reasoning_effort", reasoning.wire)
            }
            put("messages", buildJsonArray {
                add(buildJsonObject { put("role", "system"); put("content", systemPrompt) })
                add(buildJsonObject { put("role", "user"); put("content", text) })
            })
        }.toString()

        val reqBuilder = Request.Builder()
            .url(endpoint)
            .header("User-Agent", "MobileGH")
            .header("Content-Type", "application/json")
            .post(payload.toRequestBody(JSON_MEDIA))
        if (key.isNotBlank()) reqBuilder.header("Authorization", "Bearer $key")

        val detected = source ?: detectLanguageLocally(text)
        return activeAiClient().newCall(reqBuilder.build()).executeCancellable { resp ->
            if (!resp.isSuccessful) {
                val bodyStr = resp.body.string()
                val msg = runCatching {
                    Api.plain.parseToJsonElement(bodyStr).jsonObject["error"]?.jsonObject?.get("message")?.jsonPrimitive?.contentOrNull
                }.getOrNull()
                throw IOException(msg?.take(160) ?: "AI HTTP ${resp.code}")
            }
            if (streaming) readAiStream(resp.body.charStream().buffered(), detected, onProgress)
            else parseAiResponse(resp.body.string(), detected)
        }
    }

    internal fun parseAiResponse(raw: String, detectedSource: String?): TranslationOutput {
        val root = Api.plain.parseToJsonElement(raw).jsonObject
        val choice = root.arr("choices")?.firstOrNull()
        val reason = choice.str("finish_reason")
        if (reason != null && reason != "stop") throw IllegalStateException(tr("译文不完整。请缩短原文，或检查模型设置。"))
        val content = choice.obj("message").str("content")?.trim()
        if (content.isNullOrBlank()) throw IOException("Empty AI translation")
        return TranslationOutput(content, detectedSource, TranslationProviderKind.CustomAi)
    }

    /** 在设置页测试自定义 AI 接口是否连通并返回正常译文 */
    suspend fun testAiConnection(
        baseUrl: String, model: String, apiKey: String,
        streaming: Boolean = aiStreaming, reasoning: AiReasoningEffort = aiReasoning,
    ): TranslationOutput = withContext(Dispatchers.IO) {
        translateWithCustomAi(
            text = "This pull request fixes a cache bug in the repository.",
            source = "en",
            target = effectiveTargetLanguage(),
            ai = AiCredentials(AiChannel("", "", baseUrl, model, streaming, reasoning), apiKey.trim()),
        )
    }
}

/** 纯 Kotlin 线程安全按字节预算淘汰的 LRU 缓存（Android 与 JVM 单测行为完全一致）。 */
internal class ByteBudgetLruCache<K : Any, V : Any>(
    private val maxBytes: Int,
    private val sizeOf: (K, V) -> Int,
) {
    private val map = LinkedHashMap<K, Pair<V, Int>>(64, 0.75f, true)
    private var currentBytes = 0

    @Synchronized
    fun get(key: K): V? = map[key]?.first

    @Synchronized
    fun put(key: K, value: V) {
        val bytes = sizeOf(key, value).coerceAtLeast(1)
        if (bytes > maxBytes) return
        val prev = map.put(key, value to bytes)
        if (prev != null) currentBytes -= prev.second
        currentBytes += bytes
        if (currentBytes > maxBytes) {
            val iter = map.entries.iterator()
            while (currentBytes > maxBytes && iter.hasNext()) {
                val eldest = iter.next()
                currentBytes -= eldest.value.second
                iter.remove()
            }
        }
    }

    @Synchronized
    fun evictAll() {
        map.clear()
        currentBytes = 0
    }
}
