package com.mobilegh.ui

import android.content.ContextWrapper
import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.mobilegh.nav.LocalNav
import com.mobilegh.nav.Navigator
import com.mobilegh.ui.components.ExternalLinkDialog
import com.mobilegh.ui.components.HtmlView
import com.mobilegh.ui.components.ImageViewer
import com.mobilegh.ui.components.LinkMenu
import com.mobilegh.ui.theme.MobileGhTheme
import java.util.concurrent.atomic.AtomicInteger
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ReadmeLinkGestureTest {
    @get:Rule
    val composeTestRule = createAndroidComposeRule<ComponentActivity>()

    @Before
    fun setup() {
        LinkMenu.close()
    }

    @After
    fun closeOverlays() {
        composeTestRule.runOnIdle {
            ImageViewer.close()
            ExternalLinkDialog.dismiss()
        }
    }

    @Test
    fun tappingContactLinksOpensTheMailAppAndDialerWithoutNavigating() {
        val nav = Navigator()
        val started = mutableListOf<Intent>()
        val context = object : ContextWrapper(composeTestRule.activity) {
            override fun startActivity(intent: Intent) {
                started += intent
            }
        }
        val mailbox = "help+docs@example.com"
        val mailData = "mailto:$mailbox?subject=README%20feedback"
        val phone = "123"
        composeTestRule.setContent {
            CompositionLocalProvider(LocalNav provides nav, LocalContext provides context) {
                MobileGhTheme {
                    HtmlView(
                        html = """<p><a href="$mailData">$mailbox</a></p><p><a href="TEL:$phone">Call</a></p>""",
                        baseUrl = "https://github.com/example/project/blob/main/README.md",
                    )
                }
            }
        }
        for (label in listOf(mailbox, "Call")) {
            val link = composeTestRule.onNodeWithText(label)
            composeTestRule.waitUntil(8_000) { link.isDisplayed() }
            link.performTouchInput { click(Offset(8.dp.toPx(), centerY)) }
        }
        composeTestRule.runOnIdle {
            assertTrue("Contact links should leave the current document open", nav.stack.isEmpty())
            assertNull(ExternalLinkDialog.current)
            assertEquals(listOf(Intent.ACTION_SENDTO to mailData, Intent.ACTION_DIAL to "tel:$phone"),
                started.map { it.action to it.dataString })
        }
    }

    @Test
    fun readmeLinkedImageOpensItsTargetAndLongPressPreviewsTheImage() {
        val target = "https://example.org/project"
        withImageFixture { source ->
            showReadme("""<p><a href="$target"><img src="$source" width="80" height="60" alt="Project cover"></a></p>""")
            val image = composeTestRule.onNodeWithContentDescription("Project cover")
            composeTestRule.waitUntil(8_000) { image.isDisplayed() }
            image.performTouchInput { click() }
            composeTestRule.runOnIdle {
                assertEquals(target, ExternalLinkDialog.current?.url)
                assertNull(ImageViewer.url)
                ExternalLinkDialog.dismiss()
            }
            image.performTouchInput { longClick() }
            composeTestRule.runOnIdle {
                assertEquals(source, ImageViewer.url)
                assertNull(ExternalLinkDialog.current)
            }
        }
    }

    @Test
    fun unlinkedReadmeImageStillPreviewsOnTap() = withImageFixture { source ->
        showReadme("""<p><img src="$source" width="80" height="60" alt="Plain screenshot"></p>""")
        val image = composeTestRule.onNodeWithContentDescription("Plain screenshot")
        composeTestRule.waitUntil(8_000) { image.isDisplayed() }
        image.performTouchInput { click() }
        composeTestRule.runOnIdle {
            assertEquals(source, ImageViewer.url)
            assertNull(ExternalLinkDialog.current)
        }
    }

    @Test
    fun imageInTableRecoversFromTemporaryServerErrorWithoutATap() {
        val attempts = AtomicInteger()
        val png = samplePng()
        LoopbackApi.media {
            if (attempts.incrementAndGet() == 1) LoopbackApi.Response(503, "text/plain")
            else LoopbackApi.Response(200, "image/png", png)
        }.use { server ->
            showReadme("""<table><tr><td><img src="${server.base}/cover.png" height="80" alt="Icon preview"></td></tr></table>""")
            val image = composeTestRule.onNodeWithContentDescription("Icon preview")
            composeTestRule.waitUntil(10_000) { image.isDisplayed() }
            assertEquals(2, attempts.get())
        }
    }

    @Test
    fun removedImageInTableShowsUnavailableInsteadOfRetrying() {
        LoopbackApi.media { LoopbackApi.Response(404, "text/plain") }.use { server ->
            showReadme("""<table><tr><td><img src="${server.base}/removed.png" height="80" alt="Removed preview"></td></tr></table>""")
            val unavailable = composeTestRule.onNodeWithText("图片已失效")
            composeTestRule.waitUntil(10_000) { unavailable.isDisplayed() }
            unavailable.assertIsNotEnabled()
            assertEquals(listOf("GET /removed.png"), server.requests)
        }
    }

    private fun showReadme(html: String) {
        composeTestRule.setContent {
            CompositionLocalProvider(LocalNav provides Navigator()) {
                MobileGhTheme { HtmlView(html, linkedImagesOpenLink = true) }
            }
        }
    }

    private fun samplePng(): ByteArray {
        val bitmap = android.graphics.Bitmap.createBitmap(80, 60, android.graphics.Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(android.graphics.Color.GREEN)
        val png = java.io.ByteArrayOutputStream().apply {
            bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, this)
        }.toByteArray()
        bitmap.recycle()
        return png
    }

    private fun withImageFixture(block: (String) -> Unit) {
        val png = samplePng()
        LoopbackApi.media { LoopbackApi.Response(200, "image/png", png) }.use { server ->
            block("${server.base}/cover.png")
        }
    }

    private fun onLoadedLink(label: String, gesture: TouchInjectionScope.(Offset) -> Unit) {
        val node = composeTestRule.onNodeWithText(label, substring = true)
        composeTestRule.waitUntil(8_000) { node.isDisplayed() }
        val results = mutableListOf<TextLayoutResult>()
        node.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
        val layout = results.single()
        val index = layout.layoutInput.text.text.indexOf(label)
        check(index >= 0)
        val point = layout.getBoundingBox(index + label.length / 2).center
        node.performTouchInput { gesture(point) }
    }

    @Test
    fun testSwipeAcrossLinkDoesNotTriggerPopup() {
        val sampleHtml = """
            <p>Welcome to project. Check out the <a href="https://github.com/example/repo">Documentation Link</a> for details.</p>
        """.trimIndent()

        composeTestRule.setContent {
            CompositionLocalProvider(LocalNav provides Navigator()) {
                Box(Modifier.fillMaxSize().padding(16.dp)) {
                    HtmlView(
                        html = sampleHtml,
                        modifier = Modifier.testTag("html_view"),
                    )
                }
            }
        }

        composeTestRule.waitForIdle()
        assertNull("LinkMenu should initially be closed", LinkMenu.url)

        onLoadedLink("Documentation Link") { point ->
            swipe(
                start = point,
                end = point + Offset(200f, 300f),
                durationMillis = 150,
            )
        }

        composeTestRule.waitForIdle()

        // LinkMenu MUST NOT be shown after swiping/sliding!
        assertNull("LinkMenu must NOT pop up during sliding/swiping", LinkMenu.url)
    }

    @Test
    fun testLongPressOnLinkTriggersPopup() {
        val sampleHtml = """
            <p><a href="https://github.com/example/repo">Clickable Link</a></p>
        """.trimIndent()

        composeTestRule.setContent {
            CompositionLocalProvider(LocalNav provides Navigator()) {
                Box(Modifier.fillMaxSize().padding(16.dp)) {
                    HtmlView(
                        html = sampleHtml,
                        modifier = Modifier.testTag("html_view"),
                    )
                }
            }
        }

        composeTestRule.waitForIdle()
        assertNull("LinkMenu should initially be closed", LinkMenu.url)

        onLoadedLink("Clickable Link") { point -> longClick(point) }

        composeTestRule.waitForIdle()

        // LinkMenu MUST be shown after long press!
        assertEquals("https://github.com/example/repo", LinkMenu.url)

        // Close menu
        LinkMenu.close()
        assertNull(LinkMenu.url)
    }
}
