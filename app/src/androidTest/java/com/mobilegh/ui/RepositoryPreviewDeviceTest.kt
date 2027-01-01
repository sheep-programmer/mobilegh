package com.mobilegh.ui

import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.mobilegh.data.ApiException
import com.mobilegh.data.GitHub
import com.mobilegh.data.Net
import com.mobilegh.data.inspectBinary
import com.mobilegh.i18n.tr
import com.mobilegh.nav.LocalEntry
import com.mobilegh.nav.LocalNav
import com.mobilegh.nav.Navigator
import com.mobilegh.nav.Screen
import com.mobilegh.ui.screens.FileViewScreen
import com.mobilegh.ui.screens.readOfficeText
import com.mobilegh.ui.theme.MobileGhTheme
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RepositoryPreviewDeviceTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private fun open(path: String, bytes: ByteArray, verify: () -> Unit) {
        val repo = "/repos/octo/samples"
        val nav = Navigator()
        val previous = Net.apiProxy
        LoopbackApi.media { url ->
            when {
                url == repo -> LoopbackApi.Response(200, "application/json",
                    """{"name":"samples","private":true,"owner":{"login":"octo"}}""".toByteArray())
                url == "$repo/contents/$path?ref=demo" -> LoopbackApi.Response(200, "application/octet-stream", bytes)
                else -> LoopbackApi.Response(404, "application/json")
            }
        }.use { server ->
            try {
                compose.runOnUiThread {
                    Net.apiProxy = server.base
                    nav.push(Screen.FileView("octo", "samples", path, "demo"))
                }
                compose.setContent {
                    CompositionLocalProvider(LocalNav provides nav, LocalEntry provides nav.top) {
                        MobileGhTheme { FileViewScreen("octo", "samples", path, "demo") }
                    }
                }
                verify()
                assertEquals(1, server.requests.count { "/contents/" in it })
            } finally {
                compose.runOnUiThread { nav.dispose(); Net.apiProxy = previous }
            }
        }
    }

    private fun pdf() = ByteArrayOutputStream().also { out ->
        val pdf = PdfDocument()
        try {
            repeat(3) { index ->
                val page = pdf.startPage(PdfDocument.PageInfo.Builder(400, 680, index + 1).create())
                page.canvas.drawColor(android.graphics.Color.RED)
                page.canvas.drawRect(240f, 0f, 400f, 680f, Paint().apply { color = android.graphics.Color.BLUE })
                pdf.finishPage(page)
            }
            pdf.writeTo(out)
        } finally { pdf.close() }
    }.toByteArray()

    @Test fun pdfPinchesAndPansThenResetsAndTurnsPagesWithoutDownloadingAgain() {
        open("reader.pdf", pdf()) {
            val list = compose.onNodeWithTag("pdf-pages")
            compose.waitUntil(8000) { compose.onNodeWithTag("pdf-page-0").isDisplayed() }
            fun centerColor(): Color {
                val pixels = list.captureToImage().toPixelMap()
                return pixels[pixels.width / 2, pixels.height / 2]
            }
            assertEquals(Color.Red, centerColor())
            list.performTouchInput { doubleClick(center) }
            compose.onNodeWithText("200%").assertIsDisplayed()
            list.performTouchInput {
                swipe(Offset(width * .85f, centerY), Offset(width * .15f, centerY), 450)
            }
            assertEquals(Color.Blue, centerColor())
            list.performTouchInput { doubleClick(center) }
            compose.onNodeWithText("100%").assertIsDisplayed()
            list.performTouchInput {
                val delta = Offset(width * .12f, 0f)
                pinch(center - delta, center + delta, center - delta * 3f, center + delta * 3f)
            }
            compose.onNodeWithContentDescription(tr("适应宽度")).performClick()
            compose.onNodeWithText("100%").assertIsDisplayed()
            assertEquals(Color.Red, centerColor())
            list.performTouchInput { swipeUp() }
            compose.waitUntil(8000) {
                compose.onNodeWithTag("pdf-page-1").isDisplayed() || compose.onNodeWithTag("pdf-page-2").isDisplayed()
            }
        }
    }

    @Test fun nativeLibraryOpensAsStructureUsingActualApkSample() {
        val bytes = ZipFile(compose.activity.applicationInfo.sourceDir).use { zip ->
            val entry = zip.entries().asSequence().first { it.name.endsWith("/libandroidx.graphics.path.so") }
            zip.getInputStream(entry).use { it.readBytes() }
        }
        val info = inspectBinary(bytes)
        assertTrue("No sections", info.sections.any { it.name == ".text" })
        assertTrue("No dependencies", info.libraries.contains("libc.so"))
        open("libexample.so.2", bytes) {
            compose.waitUntil(8000) { compose.onNodeWithText("ELF").isDisplayed() }
            compose.onNodeWithText("ET_DYN").assertIsDisplayed()
            compose.onNode(hasSetTextAction()).performTextInput(".text")
            compose.onNode(hasText(".text") and !hasSetTextAction()).assertIsDisplayed()
        }
    }

    @Test fun unrecognizedBinaryShowsTheOriginalBytes() {
        open("sample.bin", byteArrayOf(0, 1, 2, 65, 66, -1)) {
            compose.waitUntil(8000) { compose.onNodeWithText("00 01 02 41 42 FF", substring = true).isDisplayed() }
            compose.onNodeWithText("...AB.", substring = true).assertIsDisplayed()
        }
    }

    @Test fun aPrefixIsOnlyReturnedWhenExplicitlyRequested() {
        val previous = Net.apiProxy
        val bytes = ByteArray(9000) { it.toByte() }
        LoopbackApi.media { LoopbackApi.Response(200, "application/octet-stream", bytes) }.use { server ->
            try {
                compose.runOnUiThread { Net.apiProxy = server.base }
                kotlinx.coroutines.runBlocking {
                    suspend fun load(limit: Int, prefix: Boolean) =
                        GitHub.fileRawBytes("octo", "test", "a.bin", null, limit, allowPrefix = prefix)
                    assertArrayEquals(bytes.copyOf(8192), load(8192, true))
                    assertEquals(-413, (runCatching { load(8192, false) }.exceptionOrNull() as ApiException).code)
                    assertArrayEquals(bytes, load(bytes.size, false))
                }
            } finally { compose.runOnUiThread { Net.apiProxy = previous } }
        }
    }

    private fun archive(vararg entries: Pair<String, String>) = ByteArrayOutputStream().also { out ->
        ZipOutputStream(out).use { zip ->
            for ((name, content) in entries) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(content.toByteArray())
                zip.closeEntry()
            }
        }
    }.toByteArray()

    @Test fun documentOffersTextAndArchiveViewsWithoutRefetching() {
        val bytes = archive("word/document.xml" to """<w:document xmlns:w="urn:word"><w:p><w:r><w:t>Hello</w:t></w:r><w:r><w:t> world</w:t></w:r></w:p></w:document>""")
        open("notes.docx", bytes) {
            compose.waitUntil(8000) { compose.onNodeWithText("Hello world").isDisplayed() }
            compose.onNodeWithContentDescription(tr("文件目录")).performClick()
            compose.waitUntil(8000) { compose.onNodeWithText("document.xml").isDisplayed() }
            compose.onNodeWithContentDescription(tr("正文预览")).performClick()
            compose.onNodeWithText("Hello world").assertIsDisplayed()
        }
    }

    @Test fun slideTextIsReadInNumericalOrderWithoutNotes() {
        val file = File.createTempFile("slides", ".pptx", compose.activity.cacheDir)
        try {
            file.writeBytes(archive(
                "ppt/slides/slide10.xml" to "<sld><p><t>Tenth</t></p></sld>",
                "ppt/notesSlides/notesSlide2.xml" to "<notes><p><t>Note</t></p></notes>",
                "ppt/slides/slide2.xml" to "<sld><p><t>Second</t></p></sld>",
            ))
            val text = requireNotNull(readOfficeText(file))
            assertEquals(listOf("Second", "Tenth"), text.lines.filterIndexed { i, _ -> i % 2 == 1 })
            assertFalse(text.partial)
        } finally { file.delete() }
    }

    @Test fun spreadsheetUsesSharedStringsWithoutEvaluatingFormulasAndRejectsDoctypes() {
        val file = File.createTempFile("sheet", ".zip", compose.activity.cacheDir)
        try {
            file.writeBytes(archive(
                "xl/sharedStrings.xml" to "<sst><si><t>Mobile</t></si></sst>",
                "xl/worksheets/sheet1.xml" to """<worksheet><row><c r="A1" t="s"><v>0</v></c><c r="B1"><f>1+1</f><v>2</v></c></row></worksheet>""",
            ))
            assertEquals("A1  Mobile     B1  2", readOfficeText(file)?.lines?.last())
            file.writeBytes(archive("content.xml" to """<!DOCTYPE p [<!ENTITY a "text">]><p>&a;</p>"""))
            assertTrue(runCatching { readOfficeText(file) }.isFailure)
        } finally { file.delete() }
    }
}
