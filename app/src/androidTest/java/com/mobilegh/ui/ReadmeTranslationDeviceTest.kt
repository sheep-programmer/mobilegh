package com.mobilegh.ui

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.mobilegh.data.Api
import com.mobilegh.data.ReadmeTranslations
import com.mobilegh.data.TranslationDisplayMode
import com.mobilegh.data.TranslationEngine
import com.mobilegh.data.TranslationProviderKind
import com.mobilegh.ui.components.DocumentTranslationContent
import com.mobilegh.ui.components.HtmlBlock
import com.mobilegh.ui.components.HtmlParser
import com.mobilegh.ui.components.Inline
import com.mobilegh.ui.components.LocalPageTranslation
import com.mobilegh.ui.components.PageTranslation
import com.mobilegh.ui.components.RepoReadmeDocument
import com.mobilegh.ui.components.ScrollbarLazyColumn
import com.mobilegh.ui.components.ScrollbarOutlineOverlay
import com.mobilegh.ui.components.buildReadmeScrollbarNodes
import com.mobilegh.ui.components.readmeHeadings
import com.mobilegh.ui.components.rememberReadmeTitles
import com.mobilegh.ui.theme.MobileGhTheme
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONArray
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ReadmeTranslationDeviceTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val previous = TranslationEngine.provider
    private val http = TranslationEngine.httpOverride
    private val page = PageTranslation(TranslationDisplayMode.Bilingual, syncedToGlobal = false)
    private val calls = AtomicInteger()
    private val requested = ConcurrentLinkedQueue<String>()
    private val release = CountDownLatch(1)
    private val cacheDir get() = File(Api.cacheDir, "readme-translations-v1")

    @Before fun setUp() {
        page.targetOverride = "zh"
        TranslationEngine.httpOverride = OkHttpClient.Builder().addInterceptor { chain ->
            val form = chain.request().body as FormBody
            repeat(form.size) { requested.add(form.value(it)) }
            calls.incrementAndGet()
            release.await(10, TimeUnit.SECONDS)
            val results = JSONArray()
            repeat(form.size) {
                results.put(when (form.value(it)) {
                    "Misc commands" -> "杂项命令"
                    "Key Management" -> "密钥管理"
                    else -> "上方的译文"
                })
            }
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(200).message("OK").body(results.toString().toResponseBody()).build()
        }.build()
        TranslationEngine.selectProvider(TranslationProviderKind.Google)
        TranslationEngine.invalidateCaches()
    }

    @After fun restore() {
        release.countDown()
        TranslationEngine.selectProvider(previous)
        TranslationEngine.invalidateCaches()
        TranslationEngine.httpOverride = http
    }

    private fun document(html: String) = RepoReadmeDocument(html, "main", "", HtmlParser.parseCached(html, ""))

    @Test fun nextParagraphsStartWhileTheFirstRequestIsStillPending() {
        val doc = document((1..20).joinToString("") { "<p>Paragraph number $it</p>" })
        compose.setContent {
            MobileGhTheme {
                CompositionLocalProvider(LocalPageTranslation provides page) {
                    DocumentTranslationContent(doc.parsed, true, chunked = true) { _, translate ->
                        translate(doc.renderedBlocks.first()) { block ->
                            Text(((block as HtmlBlock.Paragraph).inlines.first() as Inline.Text).text)
                        }
                    }
                }
            }
        }
        try {
            compose.waitUntil(5_000) { requested.contains("Paragraph number 9") }
            assertEquals((1..9).map { "Paragraph number $it" }.toSet(), requested.toSet())
            assertEquals(9, requested.size)
            assertTrue(calls.get() <= 2)
        } finally {
            release.countDown()
        }
    }

    @Test fun diskEntriesRespectLanguageBranchContentExpirationAndCacheClear() {
        val cache = ReadmeTranslations("org/repo/main", "zh")
        cache.put("en", "Install", "安装")
        fun restore(document: String = "org/repo/main", target: String = "zh") =
            ReadmeTranslations(document, target).also { runBlocking { it.restore() } }
        compose.waitUntil(5_000) { cacheDir.listFiles()?.any { !it.name.endsWith(".tmp") } == true }
        assertEquals("安装", restore().read("en", "Install"))
        assertNull(restore().read("en", "Installation"))
        assertNull(restore().read("fr", "Install"))
        assertNull(restore(target = "ja").read("en", "Install"))
        assertNull(restore("org/repo/other").read("en", "Install"))
        val file = cacheDir.listFiles()!!.single { !it.name.endsWith(".tmp") }
        assertTrue(file.setLastModified(System.currentTimeMillis() - TimeUnit.HOURS.toMillis(7)))
        assertNull(restore().read("en", "Install"))
        cache.put("en", "Upgrade", "升级")
        TranslationEngine.invalidateCaches()
        assertNull(cache.read("en", "Upgrade"))
        assertNull(restore().read("en", "Upgrade"))
    }

    @Test fun outlineUsesTranslatedTitlesAndRestoresAfterDroppingBothMemoryCaches() {
        val html = """<h2 id="misc">Misc commands</h2><h3 id="keys">Key Management</h3>"""
        val headings = readmeHeadings(html)
        val open = mutableStateOf(true)
        val doc = document(html)
        release.countDown()
        compose.setContent {
            MobileGhTheme {
                if (open.value) CompositionLocalProvider(LocalPageTranslation provides page) {
                    DocumentTranslationContent(doc.parsed, true, publicReadmeKey = "demo/main") { _, translate ->
                        val titles = rememberReadmeTitles(doc, headings)
                        val nodes = buildReadmeScrollbarNodes(titles, 4, 10, doc::chunkFor)
                        ScrollbarOutlineOverlay(true, nodes, 1)
                        translate(doc.renderedBlocks.first()) { block ->
                            Text("Body " + ((block as HtmlBlock.Heading).inlines.first() as Inline.Text).text)
                        }
                    }
                }
            }
        }
        fun waitForTranslation() {
            compose.waitUntil(8_000) {
                compose.onAllNodesWithText("密钥管理").fetchSemanticsNodes().isNotEmpty() &&
                    compose.onAllNodesWithText("Body 杂项命令").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("杂项命令").assertIsDisplayed()
        }
        waitForTranslation()
        compose.waitUntil(8_000) { cacheDir.listFiles()?.any { !it.name.endsWith(".tmp") } == true }
        val cached = cacheDir.listFiles()!!.first { !it.name.endsWith(".tmp") }.readText()
        assertFalse(cached.contains("杂项命令") || cached.contains("Misc commands"))
        val initial = calls.get()
        compose.runOnIdle { page.mode = TranslationDisplayMode.Off }
        compose.onNodeWithText("Misc commands").assertIsDisplayed()
        compose.onNodeWithText("密钥管理").assertDoesNotExist()
        compose.runOnIdle { open.value = false }
        compose.runOnIdle {
            TranslationEngine.clearMemoryCache()
            page.mode = TranslationDisplayMode.Translated
            open.value = true
        }
        waitForTranslation()
        assertEquals(initial, calls.get())
        compose.runOnIdle { open.value = false }
        compose.runOnIdle { TranslationEngine.invalidateCaches() }
        compose.waitUntil(5_000) { cacheDir.listFiles().isNullOrEmpty() }
    }

    @Test fun lateBilingualInsertionKeepsTheReadingParagraphInPlace() {
        val doc = document((0..32).joinToString("") {
            if (it == 8) "<p>Delayed paragraph above the reading position</p>" else "<p>中文内容第${it}段</p>"
        })
        val state = LazyListState(8, 10)
        compose.setContent {
            MobileGhTheme {
                CompositionLocalProvider(LocalPageTranslation provides page) {
                    DocumentTranslationContent(doc.parsed, true, chunked = true, readmeList = state) { _, translate ->
                        ScrollbarLazyColumn(Modifier.height(300.dp), state) {
                            items(doc.chunks.size, key = { "section-$it" }) { i ->
                                translate(doc.chunks[i].single()) { block ->
                                    Box(Modifier.height(48.dp)) {
                                        Text(((block as HtmlBlock.Paragraph).inlines.first() as Inline.Text).text)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        compose.waitUntil(8_000) { calls.get() >= 1 }
        fun top() = compose.onNodeWithText("中文内容第10段").fetchSemanticsNode().boundsInRoot.top
        val before = top()
        release.countDown()
        compose.waitUntil(8_000) { compose.onAllNodesWithText("上方的译文").fetchSemanticsNodes().isNotEmpty() }
        val after = top()
        android.util.Log.i("ReadmeTranslation", "paragraph before=$before after=$after")
        assertEquals(before, after, 1f)
        compose.runOnIdle { page.mode = TranslationDisplayMode.Off }
        compose.onNodeWithText("上方的译文").assertDoesNotExist()
        assertEquals("return to original", before, top(), 1f)
        compose.runOnIdle { page.mode = TranslationDisplayMode.Bilingual }
        compose.onNodeWithText("上方的译文").assertExists()
        assertEquals("restore cached translation", before, top(), 1f)
        assertEquals(1, calls.get())
    }
}
