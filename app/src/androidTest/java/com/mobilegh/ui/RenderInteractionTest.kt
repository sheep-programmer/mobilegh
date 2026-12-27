package com.mobilegh.ui

import android.content.ClipboardManager
import android.graphics.Bitmap
import android.os.SystemClock
import android.webkit.WebView
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import com.mobilegh.i18n.tr
import com.mobilegh.nav.LocalEntry
import com.mobilegh.nav.LocalNav
import com.mobilegh.nav.Navigator
import com.mobilegh.ui.components.HtmlView
import com.mobilegh.ui.components.ImageViewer
import com.mobilegh.ui.components.ImageViewerHost
import com.mobilegh.ui.components.Page
import com.mobilegh.ui.screens.RichFileFormat
import com.mobilegh.ui.screens.RichFilePreview
import com.mobilegh.ui.theme.Gh
import com.mobilegh.ui.theme.MobileGhTheme
import java.io.File
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class RenderInteractionTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val nav = Navigator()
    private val device = InstrumentationRegistry.getInstrumentation()
    private val root get() = compose.activity.window.decorView

    @After fun cleanup() = compose.runOnUiThread {
        ImageViewer.close()
        nav.dispose()
    }

    private fun show(name: String, content: @Composable () -> Unit) {
        compose.setContent {
            CompositionLocalProvider(LocalNav provides nav, LocalEntry provides nav.top) {
                MobileGhTheme {
                    Page(name) { padding ->
                        Column(Modifier.fillMaxSize().background(Gh.c.canvas).padding(padding)) { content() }
                    }
                    ImageViewerHost()
                }
            }
        }
    }

    private fun screenshot(name: String) {
        if (InstrumentationRegistry.getArguments().getString("renderShots") != "true") return
        compose.waitForIdle()
        SystemClock.sleep(380)
        val shot = checkNotNull(device.uiAutomation.takeScreenshot())
        File(compose.activity.cacheDir, "$name.png").outputStream().use { shot.compress(Bitmap.CompressFormat.PNG, 100, it) }
        shot.recycle()
    }

    private fun js(web: WebView, expression: String): String {
        val result = CompletableFuture<String>()
        compose.runOnUiThread { web.evaluateJavascript(expression) { result.complete(it) } }
        return result.get(5, TimeUnit.SECONDS)
    }

    private fun checkCopy(text: String) {
        val clipboard = compose.activity.getSystemService(ClipboardManager::class.java)
        compose.waitUntil(5000) { clipboard.primaryClip?.getItemAt(0)?.text?.toString() == text }
    }

    private fun openDiagram(selector: String, source: String, kind: String) {
        compose.waitUntil(12000) { compose.runOnUiThread { findView<WebView>(root) != null } }
        val web = compose.runOnUiThread { checkNotNull(findView<WebView>(root)) }
        // The renderer inserts the SVG first. ResizeObserver then reports its height to Compose.
        compose.waitUntil(18000) {
            js(web, """(function(){
                var el=document.querySelector('$selector');
                if(!el) return false;
                var r=el.getBoundingClientRect();
                return r.width>0 && r.height>0 && r.bottom<=innerHeight+1;
            })()""") == "true" && compose.runOnUiThread { web.alpha == 1f && web.height > 0 }
        }
        screenshot("$kind-inline")
        val point = js(web, """(function(){
            var r=document.querySelector('$selector').getBoundingClientRect();
            return [(r.x+r.width/2)/innerWidth,(r.y+r.height/2)/innerHeight];
        })()""").trim('[',']').split(',').map { it.toFloat() }
        val bounds = compose.runOnUiThread { web.screenBounds() }
        val x = (bounds.left + point[0] * bounds.width()).toInt()
        val y = (bounds.top + point[1] * bounds.height()).toInt()
        assertTrue("target $point inside $bounds", bounds.contains(x, y))
        tap(android.graphics.Rect(x-1,y-1,x+1,y+1))
        compose.waitUntil(10000) { compose.onAllNodesWithContentDescription(tr("查看源码")).fetchSemanticsNodes().isNotEmpty() }
        compose.waitUntil(18000) { compose.onAllNodes(hasText("+") and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("+").performClick()
        compose.onNodeWithText(tr("重置")).performClick()
        screenshot("$kind-full")
        compose.onNodeWithContentDescription(tr("查看源码")).performClick()
        compose.onNodeWithText(source).assertIsDisplayed()
        screenshot("$kind-code")
        compose.onNodeWithContentDescription(tr("复制源码")).performClick()
        checkCopy(source)
        compose.onNodeWithContentDescription(tr("查看图表")).performClick()
        compose.onNodeWithContentDescription(tr("关闭")).performClick()
        compose.onNodeWithContentDescription(tr("复制源码")).assertDoesNotExist()
    }

    @Test fun mermaidTapOpensSourceAndCopiesTheUnescapedText() {
        val code = "graph LR\n    A[Build] --> B[Test]\n    B --> C[Publish]"
        show("README.md") {
            HtmlView("<h2>Pipeline</h2><section data-type=\"mermaid\"><pre lang=\"mermaid\">${code.replace(">", "&gt;")}</pre></section>")
        }
        openDiagram(".mm-canvas svg", code, "mermaid")
    }

    @Test fun geoFileSupportsTheSameTapAndCopyActions() {
        val code = """{"type":"LineString","coordinates":[[80,30],[115,10],[120,40]]}"""
        show("route.geojson") { RichFilePreview(RichFileFormat.GeoJson, code) }
        openDiagram(".mm-canvas svg", code, "geo")
    }

    @Test fun topoJsonFencedCodeUsesTheMapViewer() {
        val code = """{"type":"Topology","objects":{"map":{"type":"LineString","arcs":[0]}},"arcs":[[[40,20],[75,50],[85,10]]]}"""
        show("README.md") { HtmlView("""<pre><code class="language-topojson">$code</code></pre>""") }
        openDiagram(".mm-canvas svg", code, "topo")
    }

    @Test fun largeSourceCanOpenAndCopyWithoutComposingAllRows() {
        val source = (0..1200).joinToString("\n") { "val line$it = $it" }
        show("README.md") { com.mobilegh.ui.components.CodeZoomDialog(source, "kotlin") {} }
        compose.waitUntil(8000) { compose.onAllNodesWithText("val line0 = 0").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("val line1200 = 1200").assertDoesNotExist()
        compose.onNodeWithContentDescription(tr("复制")).performClick()
        checkCopy(source)
    }

    @Test fun inlineFormulaCanOpenAndCopyItsTex() {
        val code = "a^2+b^2=c^2"
        show("README.md") { HtmlView("<p><math-renderer class=\"js-display-math\">$code</math-renderer></p>") }
        openDiagram("math-renderer .katex", code, "formula")
    }

    @Test fun tappingCodeKeepsCopyAvailableInFullScreen() {
        val code = "val answer = 42"
        show("README.md") { HtmlView("""<pre lang="kotlin">$code</pre>""") }
        compose.waitUntil(8000) { compose.onAllNodesWithText(code).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText(code).performTouchInput { click() }
        compose.onNodeWithContentDescription(tr("复制")).performClick()
        checkCopy(code)
    }

    @Test fun svgCanBeViewedAsSourceAndCopied() {
        val svg = """<svg xmlns="http://www.w3.org/2000/svg" width="90" height="90"><circle cx="45" cy="45" r="40" fill="red"/></svg>"""
        LoopbackApi.media { LoopbackApi.Response(200, "image/svg+xml", svg.toByteArray()) }.use { api ->
            show("README.md") { HtmlView("""<img src="${api.base}/icon.svg" alt="Icon" width="90">""") }
            compose.waitUntil(8000) { compose.onAllNodesWithContentDescription("Icon").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithContentDescription("Icon").performTouchInput { click() }
            compose.waitUntil(8000) { compose.onAllNodesWithContentDescription(tr("查看源码")).fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithContentDescription(tr("查看源码")).performClick()
            compose.onNodeWithContentDescription(tr("复制")).performClick()
            checkCopy(svg)
        }
    }
}
