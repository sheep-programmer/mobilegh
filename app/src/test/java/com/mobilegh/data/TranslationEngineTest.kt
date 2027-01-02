package com.mobilegh.data

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class TranslationEngineTest {
    private val oldBase = TranslationEngine.aiBaseUrl
    private val oldModel = TranslationEngine.aiModel
    private val oldStreaming = TranslationEngine.aiStreaming
    private val oldReasoning = TranslationEngine.aiReasoning
    private val oldHedgeDelay = TranslationEngine.autoHedgeDelayMs
    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        TranslationEngine.httpOverride = OkHttpClient.Builder().build()
        TranslationEngine.coalesceWindowMs = 12L
        TranslationEngine.invalidateCaches()
    }

    @After
    fun tearDown() {
        TranslationEngine.saveAiConfig(oldBase, oldModel, streaming = oldStreaming, reasoning = oldReasoning)
        TranslationEngine.httpOverride = null
        TranslationEngine.googleEndpointOverride = null
        TranslationEngine.bingHostOverride = null
        TranslationEngine.autoHedgeDelayMs = oldHedgeDelay
        TranslationEngine.coalesceWindowMs = 12L
        TranslationEngine.invalidateCaches()
        server.close()
    }

    @Test
    fun localLanguageDetectionIdentifiesCommonScriptsAndTargetMatch() {
        assertEquals("zh", TranslationEngine.detectLanguageLocally("这个仓库支持原生双语对照翻译。"))
        assertEquals("en", TranslationEngine.detectLanguageLocally("This pull request fixes a memory leak."))
        assertEquals("ja", TranslationEngine.detectLanguageLocally("このリポジトリはネイティブ翻訳をサポートします。"))
        assertEquals("ko", TranslationEngine.detectLanguageLocally("이 저장소는 기본 번역을 지원합니다."))
        assertEquals("ru", TranslationEngine.detectLanguageLocally("Этот репозиторий поддерживает перевод."))
        assertEquals("de", TranslationEngine.detectLanguageLocally("Dies ist eine Änderung für die Dokumentation und Tests."))
        assertEquals("fr", TranslationEngine.detectLanguageLocally("Ceci est une mise à jour pour les tests et le cache."))
        assertEquals("es", TranslationEngine.detectLanguageLocally("Esta actualización es para los usuarios con caché."))
        assertNull(TranslationEngine.detectLanguageLocally("1234567890 !@#"))
        assertTrue(TranslationEngine.matchesTargetLanguage("已经支持的双语对照", "zh"))
        assertFalse(TranslationEngine.matchesTargetLanguage("Hello world from GitHub", "zh"))
    }

    @Test
    fun googleProviderSendsPostAndJoinsTranslatedSegments() = runBlocking {
        TranslationEngine.googleEndpointOverride = server.url("/translate_a/single").toString()
        server.enqueue(
            MockResponse.Builder()
                .code(200)
                .body("""[[["第一段译文。\n","First paragraph.\n",null,null,3],["第二段译文。","Second paragraph.",null,null,3]],null,"en"]""")
                .build(),
        )

        val out = TranslationEngine.translate(
            text = "First paragraph.\nSecond paragraph.",
            target = "zh",
            providerOverride = TranslationProviderKind.Google,
        )

        val req = server.takeRequest()
        assertEquals("POST", req.method)
        assertTrue(req.target.contains("sl=auto"))
        assertTrue(req.target.contains("tl=zh-CN"))
        assertTrue(req.body?.utf8().orEmpty().contains("q=First+paragraph"))
        assertEquals("第一段译文。\n第二段译文。", out.text)
        assertEquals("en", out.detectedSource)
        assertEquals(TranslationProviderKind.Google, out.provider)
    }

    @Test
    fun bingProviderBootstrapsSessionTranslatesAndRefreshesExpiredToken() = runBlocking {
        TranslationEngine.bingHostOverride = server.url("").toString().trimEnd('/')
        val bootstrapHtml = """
            <html><script>
            IG:"ABC123IG";
            var params_AbusePreventionHelper = [1797876430584,"tok-one",3600000];
            </script><div data-iid="translator.5023"></div></html>
        """.trimIndent()
        val bootstrapHtml2 = """
            <html><script>
            IG:"DEF456IG";
            var params_AbusePreventionHelper = [1797876999999,"tok-two",3600000];
            </script><div data-iid="translator.5024"></div></html>
        """.trimIndent()

        // First bootstrap succeeds, first translate returns Bing statusCode error (expired token),
        // engine automatically refreshes token and retries once.
        server.enqueue(MockResponse.Builder().code(200).addHeader("Set-Cookie", "MUID=abc; Path=/").body(bootstrapHtml).build())
        server.enqueue(MockResponse.Builder().code(200).body("""{"statusCode":205}""").build())
        server.enqueue(MockResponse.Builder().code(200).addHeader("Set-Cookie", "MUID=def; Path=/").body(bootstrapHtml2).build())
        server.enqueue(
            MockResponse.Builder()
                .code(200)
                .body("""[{"translations":[{"text":"修复缓存泄漏","to":"zh-Hans"}],"detectedLanguage":{"language":"en"}}]""")
                .build(),
        )

        val out = TranslationEngine.translate(
            text = "Fix cache leak",
            target = "zh",
            providerOverride = TranslationProviderKind.Bing,
        )

        assertEquals("修复缓存泄漏", out.text)
        assertEquals("en", out.detectedSource)
        assertEquals(TranslationProviderKind.Bing, out.provider)
        assertEquals(4, server.requestCount)
        val req1 = server.takeRequest()
        val req2 = server.takeRequest()
        val req3 = server.takeRequest()
        val req4 = server.takeRequest()
        assertEquals("/translator", req1.target)
        assertTrue(req2.target.contains("IG=ABC123IG"))
        assertEquals("/translator", req3.target)
        assertTrue(req4.target.contains("IG=DEF456IG"))
        assertTrue(req4.body?.utf8().orEmpty().contains("token=tok-two"))
    }

    @Test
    fun autoProviderFailsOverFromGoogleToBing() = runBlocking {
        TranslationEngine.autoHedgeDelayMs = 0L // 关闭时间对冲，严格验证失败切换顺序
        TranslationEngine.googleEndpointOverride = server.url("/translate_a/t").toString()
        TranslationEngine.bingHostOverride = server.url("/bing").toString()

        val bootstrapHtml = """
            <html><script>
            IG:"AUTOIG1";
            var params_AbusePreventionHelper = [1797876430584,"tok-auto",3600000];
            </script><div data-iid="translator.5028"></div></html>
        """.trimIndent()
        // Google returns 503
        server.enqueue(MockResponse.Builder().code(503).body("Service Unavailable").build())
        // Bing bootstrap + translate succeeds
        server.enqueue(MockResponse.Builder().code(200).body(bootstrapHtml).build())
        server.enqueue(
            MockResponse.Builder()
                .code(200)
                .body("""[{"translations":[{"text":"自动切换成功","to":"zh-Hans"}],"detectedLanguage":{"language":"en"}}]""")
                .build(),
        )

        val out = TranslationEngine.translate(
            text = "Auto failover works",
            target = "zh",
            providerOverride = TranslationProviderKind.Auto,
            immediate = true,
        )

        assertEquals("自动切换成功", out.text)
        assertEquals(TranslationProviderKind.Bing, out.provider)
    }

    @Test
    fun googleBatchUsesNativeTranslateAtAndCachesEntries() = runBlocking {
        TranslationEngine.googleEndpointOverride = server.url("/translate_a/t").toString()
        server.enqueue(
            MockResponse.Builder()
                .code(200)
                .body("""[["功能","en"],["说明","en"],["课表","en"]]""")
                .build(),
        )

        val out = TranslationEngine.translateBatch(
            texts = listOf("Feature", "Description", "Timetable"),
            target = "zh",
            providerOverride = TranslationProviderKind.Google,
        )

        assertEquals(1, server.requestCount)
        val req = server.takeRequest()
        assertEquals("POST", req.method)
        assertTrue(req.target.startsWith("/translate_a/t?"))
        val body = req.body?.utf8().orEmpty()
        assertTrue(body.contains("q=Feature") && body.contains("q=Description") && body.contains("q=Timetable"))
        assertEquals(listOf("功能", "说明", "课表"), out.map { it.text })
        assertEquals("课表", TranslationEngine.peekCache("Timetable", "zh", providerOverride = TranslationProviderKind.Google)?.text)

        // Second call hits L1 memory cache with zero HTTP calls
        val cached = TranslationEngine.translateBatch(
            texts = listOf("Feature", "Timetable"),
            target = "zh",
            providerOverride = TranslationProviderKind.Google,
        )
        assertEquals(listOf("功能", "课表"), cached.map { it.text })
        assertEquals(1, server.requestCount)
    }

    @Test
    fun googleBatchParsesExplicitSourceStringArrayFormat() {
        val parsed = TranslationEngine.parseGoogleBatchResponse(
            raw = """["你好","世界"]""",
            expectedCount = 2,
            fallbackSource = "en",
        )
        assertEquals(listOf("你好", "世界"), parsed.map { it.text })
        assertEquals(listOf("en", "en"), parsed.map { it.detectedSource })
    }

    @Test
    fun bingBatchPacksSentinelAndFallsBackIfMarkerDropped() = runBlocking {
        TranslationEngine.bingHostOverride = server.url("").toString().trimEnd('/')
        val bootstrapHtml = """
            <html><script>
            IG:"BINGBATCH";
            var params_AbusePreventionHelper = [1797876430584,"tok-b",3600000];
            </script><div data-iid="translator.5028"></div></html>
        """.trimIndent()
        server.enqueue(MockResponse.Builder().code(200).body(bootstrapHtml).build())
        server.enqueue(
            MockResponse.Builder()
                .code(200)
                .body("""[{"translations":[{"text":"<<<MGH0>>>\n第一句\n\n<<<MGH1>>>\n第二句","to":"zh-Hans"}],"detectedLanguage":{"language":"en"}}]""")
                .build(),
        )

        val out = TranslationEngine.translateBatch(
            texts = listOf("First sentence", "Second sentence"),
            target = "zh",
            providerOverride = TranslationProviderKind.Bing,
        )
        assertEquals(listOf("第一句", "第二句"), out.map { it.text })
        assertEquals(2, server.requestCount) // 1 bootstrap + 1 batched translate

        // Now simulate dropped marker -> falls back cleanly to per-item calls
        server.enqueue(
            MockResponse.Builder()
                .code(200)
                .body("""[{"translations":[{"text":"marker missing output","to":"zh-Hans"}],"detectedLanguage":{"language":"en"}}]""")
                .build(),
        )
        server.enqueue(
            MockResponse.Builder()
                .code(200)
                .body("""[{"translations":[{"text":"甲","to":"zh-Hans"}],"detectedLanguage":{"language":"en"}}]""")
                .build(),
        )
        server.enqueue(
            MockResponse.Builder()
                .code(200)
                .body("""[{"translations":[{"text":"乙","to":"zh-Hans"}],"detectedLanguage":{"language":"en"}}]""")
                .build(),
        )
        val fallback = TranslationEngine.translateBatch(
            texts = listOf("Alpha", "Beta"),
            target = "zh",
            providerOverride = TranslationProviderKind.Bing,
        )
        assertEquals(setOf("甲", "乙"), fallback.map { it.text }.toSet())
    }

    @Test
    fun microBatchCoalescerMergesConcurrentDistinctCallsIntoSingleRequest() = runBlocking {
        TranslationEngine.googleEndpointOverride = server.url("/translate_a/t").toString()
        TranslationEngine.coalesceWindowMs = 30L
        server.enqueue(
            MockResponse.Builder()
                .code(200)
                .body("""[["一","en"],["二","en"],["三","en"],["四","en"]]""")
                .build(),
        )

        val inputs = listOf("One", "Two", "Three", "Four")
        val results = inputs.map { t ->
            async {
                TranslationEngine.translate(
                    text = t,
                    target = "zh",
                    providerOverride = TranslationProviderKind.Google,
                )
            }
        }.awaitAll()

        assertEquals(1, server.requestCount)
        assertEquals(setOf("一", "二", "三", "四"), results.map { it.text }.toSet())
    }

    @Test
    fun autoProviderHedgesSlowPrimaryAndReturnsFastBackup() = runBlocking {
        TranslationEngine.autoHedgeDelayMs = 80L
        TranslationEngine.googleEndpointOverride = server.url("/translate_a/t").toString()
        TranslationEngine.bingHostOverride = server.url("/bing").toString()

        val bootstrapHtml = """
            <html><script>
            IG:"HEDGEIG";
            var params_AbusePreventionHelper = [1797876430584,"tok-h",3600000];
            </script><div data-iid="translator.5028"></div></html>
        """.trimIndent()
        server.dispatcher = object : mockwebserver3.Dispatcher() {
            override fun dispatch(request: mockwebserver3.RecordedRequest): MockResponse = when {
                request.target.startsWith("/translate_a/t") -> MockResponse.Builder()
                    .code(200)
                    .bodyDelay(1_500, java.util.concurrent.TimeUnit.MILLISECONDS)
                    .body("""[["来自慢 Google","en"]]""")
                    .build()
                request.target.startsWith("/bing/translator") -> MockResponse.Builder()
                    .code(200)
                    .body(bootstrapHtml)
                    .build()
                request.target.startsWith("/bing/ttranslatev3") -> MockResponse.Builder()
                    .code(200)
                    .body("""[{"translations":[{"text":"对冲必应秒回","to":"zh-Hans"}],"detectedLanguage":{"language":"en"}}]""")
                    .build()
                else -> MockResponse.Builder().code(404).build()
            }
        }

        val t0 = System.nanoTime()
        val out = TranslationEngine.translate(
            text = "Hedged fast path",
            target = "zh",
            providerOverride = TranslationProviderKind.Auto,
            immediate = true,
        )
        val elapsedMs = (System.nanoTime() - t0) / 1_000_000L

        assertEquals("对冲必应秒回", out.text)
        assertEquals(TranslationProviderKind.Bing, out.provider)
        assertTrue("Expected hedge win well before slow 1500ms primary, took ${elapsedMs}ms", elapsedMs < 1_000L)
    }

    @Test
    fun customAiNormalizesEndpointEnforcesHttpsAndParsesChatCompletion() = runBlocking {
        assertEquals(
            "https://api.deepseek.com/v1/chat/completions",
            TranslationEngine.normalizeAiEndpoint("https://api.deepseek.com/v1/"),
        )
        assertEquals(
            "https://api.openai.com/v1/chat/completions",
            TranslationEngine.normalizeAiEndpoint("https://api.openai.com/v1/chat/completions"),
        )
        assertEquals(
            "http://127.0.0.1:11434/v1/chat/completions",
            TranslationEngine.normalizeAiEndpoint("http://127.0.0.1:11434/v1"),
        )
        assertThrows(IllegalArgumentException::class.java) {
            TranslationEngine.normalizeAiEndpoint("http://api.example.com/v1")
        }

        server.enqueue(
            MockResponse.Builder()
                .code(200)
                .body("""{"choices":[{"message":{"role":"assistant","content":"此拉取请求修复了缓存缺陷。"}}]}""")
                .build(),
        )

        val localBase = server.url("/v1").toString()
        val out = TranslationEngine.testAiConnection(localBase, "deepseek-chat", "sk-test-123")
        val req = server.takeRequest()
        assertEquals("/v1/chat/completions", req.target)
        assertEquals("Bearer sk-test-123", req.headers["Authorization"])
        assertNotNull(req.body?.utf8())
        assertTrue(req.body!!.utf8().contains("deepseek-chat"))
        assertFalse(req.body!!.utf8().contains("reasoning_effort"))
        assertFalse(req.body!!.utf8().contains("\"stream\""))
        assertEquals("此拉取请求修复了缓存缺陷。", out.text)
        assertEquals(TranslationProviderKind.CustomAi, out.provider)
    }

    @Test fun discoversModelsAcrossPagesAndUsesOnlyReportedEfforts() = runBlocking {
        server.enqueue(MockResponse.Builder().body("""
            {"data":[{"id":"basic"},{"id":"fast","reasoning_efforts":["low","high","unknown"]}],
             "has_more":true,"last_id":"fast"}
        """.trimIndent()).build())
        server.enqueue(MockResponse.Builder().body("""
            {"data":[{"id":"fast"},{"id":"custom","capabilities":{"reasoning":{"efforts":["medium"]}}},
                     {"id":"fixed","capabilities":{"reasoning":false}}]}
        """.trimIndent()).build())
        val list = TranslationEngine.discoverAiModels(server.url("/prefix/v1/chat/completions/").toString(), "fixture")
        assertEquals(listOf("basic", "fast", "custom", "fixed"), list.map { it.id })
        assertNull(list.first().efforts)
        assertEquals(listOf(AiReasoningEffort.Low, AiReasoningEffort.High), list[1].efforts)
        assertEquals(listOf(AiReasoningEffort.Medium), list[2].efforts)
        assertEquals(emptyList<AiReasoningEffort>(), list[3].efforts)
        val first = server.takeRequest()
        assertEquals("/prefix/v1/models", first.target)
        assertEquals("GET", first.method)
        assertEquals("Bearer fixture", first.headers["Authorization"])
        assertEquals("/prefix/v1/models?after=fast", server.takeRequest().target)
        assertEquals(2, server.requestCount)
    }

    @Test fun modelDiscoveryAcceptsLocalListsWithoutKeysAndRejectsRedirects() = runBlocking {
        server.enqueue(MockResponse.Builder().body("""{"models":[{"name":"m:7b"},"local",{},null]}""").build())
        val base = server.url("/v1").toString()
        assertEquals(listOf("m:7b", "local"), TranslationEngine.discoverAiModels(base, "").map { it.id })
        assertNull(server.takeRequest().headers["Authorization"])
        server.enqueue(MockResponse.Builder().code(302).addHeader("Location", server.url("/other")).build())
        server.enqueue(MockResponse.Builder().body("""["redirected"]""").build())
        val failure = runCatching { TranslationEngine.discoverAiModels(base, "fixture") }.exceptionOrNull()
        assertEquals("HTTP 302", failure?.message)
        assertEquals(2, server.requestCount)
    }

    @Test fun malformedOrCredentialBearingEndpointsAreRejectedBeforeDiscovery() {
        for (url in listOf("https://user@example.com/v1", "https://example.com/v1?key=test",
            "https://example.com/v1#models", "http://example.com")) {
            assertThrows(IllegalArgumentException::class.java) { TranslationEngine.normalizeAiEndpoint(url) }
        }
    }

    @Test fun modelListKeepsTextCapabilitiesAndNeverInventsGatewayLevels() {
        val info = parseAiModelPage("""
            {"data":[
              {"id":"embed","output_modalities":["embedding"]},
              {"id":"deepseek-flash","name":"Flash","context_window":1048576,"output_modalities":["text"],
               "effort":{"supported_levels":["high","max"],"default_level":"high"}},
              {"id":"gpt-5.2"},{"id":"gpt-5.4","reasoning_efforts":["low"]}]}
        """.trimIndent()).models
        assertEquals(3, info.size)
        val flash = info.first()
        assertEquals(1048576L, flash.contextWindow)
        assertEquals("Flash", flash.displayName)
        assertEquals(AiReasoningEffort.High, flash.defaultEffort)
        assertEquals(listOf(AiReasoningEffort.High, AiReasoningEffort.Max), flash.levelsFor("gateway.example"))
        assertEquals(AiReasoningEffort.None, flash.levelsFor("api.deepseek.com")?.first())
        assertNull(info[1].levelsFor("gateway.example"))
        assertEquals(AiReasoningEffort.XHigh, info[1].levelsFor("api.openai.com")?.last())
        assertEquals(listOf(AiReasoningEffort.Low), info[2].levelsFor("api.openai.com"))
    }

    @Test fun deepSeekDisablesThinkingWithItsOwnSwitch() = runBlocking {
        var payload = ""
        TranslationEngine.httpOverride = OkHttpClient.Builder().addInterceptor { chain ->
            val buffer = okio.Buffer()
            chain.request().body!!.writeTo(buffer)
            payload = buffer.readUtf8()
            okhttp3.Response.Builder().request(chain.request()).code(200).message("OK")
                .protocol(okhttp3.Protocol.HTTP_1_1)
                .body("""{"choices":[{"message":{"content":"ok"}}]}""".toResponseBody())
                .build()
        }.build()
        TranslationEngine.testAiConnection("https://api.deepseek.com/v1", "deepseek-flash", "", false, AiReasoningEffort.None)
        assertTrue(payload.contains(""""thinking":{"type":"disabled"}"""))
        assertFalse(payload.contains("reasoning_effort"))
    }

    private val ai = TranslationProviderKind.CustomAi
    private fun enableStreaming() {
        TranslationEngine.saveAiConfig(server.url("/v1").toString(), "model", streaming = true, reasoning = AiReasoningEffort.Low)
    }

    @Test fun streamShowsOnlyAnswerDeltasAndCachesTheCompleteResult() = runBlocking {
        enableStreaming()
        val stream = """
            : ping

            data: {"choices":[{"delta":{"role":"assistant","reasoning_content":"private"}}]}

            data: {"choices":[{"delta":{"content":"第一段"}}]}

            data: {"choices":[
            data: {"delta":{"content":"第二段"},"finish_reason":"stop"}]}

            data: {"choices":[],"usage":{}}

            data: [DONE]
        """.trimIndent()
        server.enqueue(MockResponse.Builder().body(stream).build())
        val progress = mutableListOf<String>()
        val result = TranslationEngine.translate("source", "zh", providerOverride = ai, immediate = true) {
            assertNull(TranslationEngine.peekCache("source", "zh", providerOverride = ai))
            progress.add(it)
        }
        assertEquals("第一段", progress.first())
        assertEquals("第一段第二段", result.text)
        assertEquals(result, TranslationEngine.peekCache("source", "zh", providerOverride = ai))
        val body = Api.plain.parseToJsonElement(server.takeRequest().body!!.utf8())
        assertEquals("true", body.str("stream"))
        assertEquals("low", body.str("reasoning_effort"))
        assertNull(body.str("temperature"))
    }

    @Test fun nonStreamingServerAndEffortNoneAreSupportedByConnectionTest() = runBlocking {
        server.enqueue(MockResponse.Builder().body("""{"choices":[{"message":{"content":"完成"}}]}""").build())
        val out = TranslationEngine.testAiConnection(server.url("/v1").toString(), "model", "", true, AiReasoningEffort.None)
        assertEquals("完成", out.text)
        assertEquals("none", Api.plain.parseToJsonElement(server.takeRequest().body!!.utf8()).str("reasoning_effort"))
    }

    @Test fun streamRejectsTruncationErrorsAndReasoningOnlyWithoutCaching() = runBlocking {
        enableStreaming()
        val partial = """data: {"choices":[{"delta":{"content":"半句"}}]}""" + "\n\n"
        val done = "\n\ndata: [DONE]\n\n"
        for (body in listOf(
            partial, partial + """data: {"error":{"message":"failure"}}""" + done,
            partial + """data: {"choices":[{"finish_reason":"length"}]}""" + done,
            """data: {"choices":[{"delta":{"reasoning_content":"private"}}]}""" + done,
        )) {
            server.enqueue(MockResponse.Builder().body(body).build())
            assertTrue(runCatching {
                TranslationEngine.translate("retry", "zh", providerOverride = ai, immediate = true)
            }.isFailure)
            assertNull(TranslationEngine.peekCache("retry", "zh", providerOverride = ai))
        }
        assertEquals(4, server.requestCount)
    }

    @Test fun streamedDocumentBatchNeverExposesMarkersAsProgress() = runBlocking {
        enableStreaming()
        val stream = """data: {"choices":[{"delta":{"content":"<<<MGH0>>>\n甲\n\n<<<MGH1>>>\n乙"},"finish_reason":"stop"}]}"""
        server.enqueue(MockResponse.Builder().body(stream).build())
        val outputs = TranslationEngine.translateBatch(listOf("one", "two"), "zh", providerOverride = ai) { error("raw marker") }
        assertEquals(listOf("甲", "乙"), outputs.map { it.text })
        assertEquals(1, server.requestCount)
    }

    @Test fun cancellingStreamReleasesPendingRequestWithoutCaching() = runBlocking {
        enableStreaming()
        server.enqueue(MockResponse.Builder().bodyDelay(1, java.util.concurrent.TimeUnit.SECONDS)
            .body("data: [DONE]\n\n").build())
        val pending = async { TranslationEngine.translate("cancel", "zh", providerOverride = ai, immediate = true) }
        kotlinx.coroutines.withTimeout(5000) {
            while (server.requestCount == 0) kotlinx.coroutines.delay(5)
        }
        pending.cancel()
        pending.join()
        assertNull(TranslationEngine.peekCache("cancel", "zh", providerOverride = ai))
        server.enqueue(MockResponse.Builder().body("""{"choices":[{"message":{"content":"重试"}}]}""").build())
        assertEquals("重试", TranslationEngine.translate("cancel", "zh", providerOverride = ai, immediate = true).text)
    }

    @Test
    fun concurrentIdenticalRequestsAreDeduplicated() = runBlocking {
        TranslationEngine.googleEndpointOverride = server.url("/translate_a/single").toString()
        server.enqueue(
            MockResponse.Builder()
                .code(200)
                .body("""[[["并发合并","Concurrent dedup",null,null,3]],null,"en"]""")
                .build(),
        )

        val results = listOf(
            async { TranslationEngine.translate("Concurrent dedup", "zh", providerOverride = TranslationProviderKind.Google) },
            async { TranslationEngine.translate("Concurrent dedup", "zh", providerOverride = TranslationProviderKind.Google) },
            async { TranslationEngine.translate("Concurrent dedup", "zh", providerOverride = TranslationProviderKind.Google) },
        ).awaitAll()

        assertEquals(listOf("并发合并", "并发合并", "并发合并"), results.map { it.text })
        assertEquals(1, server.requestCount)
    }

    @Test
    fun cancelledCoalescedCallersAreDroppedBeforeFlush() = runBlocking {
        TranslationEngine.googleEndpointOverride = server.url("/translate_a/t").toString()
        val prevWindow = TranslationEngine.coalesceWindowMs
        TranslationEngine.coalesceWindowMs = 60L
        try {
            server.enqueue(
                MockResponse.Builder()
                    .code(200)
                    .body("""[["保留项","en"]]""")
                    .build(),
            )
            val cancelledJob = async {
                TranslationEngine.translate("Dropped row", "zh", providerOverride = TranslationProviderKind.Google)
            }
            val keptJob = async {
                TranslationEngine.translate("Kept row", "zh", providerOverride = TranslationProviderKind.Google)
            }
            kotlinx.coroutines.delay(10L)
            cancelledJob.cancel()
            val out = keptJob.await()
            assertEquals("保留项", out.text)
            assertEquals(1, server.requestCount)
            val body = server.takeRequest().body?.utf8().orEmpty()
            assertTrue(body.contains("Kept"))
            assertTrue(!body.contains("Dropped"))
        } finally {
            TranslationEngine.coalesceWindowMs = prevWindow
        }
    }

    @Test
    fun cancellingOneWaiterDoesNotAbortSharedInFlightTranslation() = runBlocking {
        TranslationEngine.googleEndpointOverride = server.url("/translate_a/t").toString()
        val prevWindow = TranslationEngine.coalesceWindowMs
        TranslationEngine.coalesceWindowMs = 0L
        try {
            server.enqueue(
                MockResponse.Builder()
                    .code(200)
                    .headersDelay(220, java.util.concurrent.TimeUnit.MILLISECONDS)
                    .body("""[["共享在途译文","en"]]""")
                    .build(),
            )
            val first = async {
                TranslationEngine.translate("Shared paragraph", "zh", providerOverride = TranslationProviderKind.Google, immediate = true)
            }
            kotlinx.coroutines.delay(30L)
            val second = async {
                TranslationEngine.translate("Shared paragraph", "zh", providerOverride = TranslationProviderKind.Google, immediate = true)
            }
            kotlinx.coroutines.delay(30L)
            first.cancel()
            assertEquals("共享在途译文", second.await().text)
            assertEquals(1, server.requestCount)
        } finally {
            TranslationEngine.coalesceWindowMs = prevWindow
        }
    }
}
