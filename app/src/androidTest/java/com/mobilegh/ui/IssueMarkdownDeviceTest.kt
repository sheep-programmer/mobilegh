package com.mobilegh.ui

import androidx.activity.ComponentActivity
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.test.platform.app.InstrumentationRegistry
import androidx.compose.foundation.background
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Density
import com.mobilegh.i18n.tr
import com.mobilegh.nav.LocalNav
import com.mobilegh.nav.Navigator
import com.mobilegh.ui.components.HtmlView
import com.mobilegh.ui.theme.DarkGh
import com.mobilegh.ui.theme.LightGh
import com.mobilegh.ui.theme.LocalGh
import com.mobilegh.ui.theme.MobileGhTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class IssueMarkdownDeviceTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun issueBody() = checkBody(false, 1f)
    @Test fun largeDarkIssueBody() = checkBody(true, 1.5f)

    private fun checkBody(dark: Boolean, scale: Float) {
        val nav = Navigator()
        val clicks = mutableListOf<Int>()
        val palette = if (dark) DarkGh else LightGh
        val html = """<ul class="contains-task-list">
            <li class="task-list-item"><input type="checkbox" disabled> 这是一个 TODO</li>
            <li class="task-list-item"><input type="checkbox" disabled checked> 这是一个完成的 TODO</li>
            </ul><div class="highlight highlight-text-md notranslate"><pre><span class="pl-mh"># 这是一级标题</span>

<span class="pl-v">-</span> This is an unordered list
iiiiWWWW</pre></div>"""
        compose.setContent {
            MobileGhTheme {
                CompositionLocalProvider(
                    LocalNav provides nav,
                    LocalGh provides palette,
                    LocalDensity provides Density(LocalDensity.current.density, scale),
                ) {
                    HtmlView(html, Modifier.background(palette.canvas), onTasklistToggle = { clicks.add(it) })
                }
            }
        }
        compose.waitUntil(10_000) { compose.onAllNodesWithText("markdown").fetchSemanticsNodes().isNotEmpty() }
        val boxes = compose.onAllNodes(isToggleable(), useUnmergedTree = true)
        boxes.assertCountEquals(2)
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        if (InstrumentationRegistry.getArguments().getString("screenshots") == "true") {
            val bitmap = compose.onRoot().captureToImage().asAndroidBitmap()
            val file = java.io.File(instrumentation.targetContext.cacheDir, "markdown-$dark.png")
            file.outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        }
        boxes[0].assertIsOff().performTouchInput { click() }
        boxes[1].assertIsOn().performTouchInput { click() }
        compose.runOnIdle { assertEquals(listOf(0, 1), clicks) }
        val block = compose.onNodeWithText("iiiiWWWW", substring = true)
        checkCode(block, expectHighlight = true)
        compose.onNodeWithText(tr("全屏")).performClick()
        checkCode(compose.onNodeWithText("iiiiWWWW"), expectHighlight = false)
        val heading = layout(compose.onNodeWithText("# 这是一级标题"))
        assertTrue(heading.layoutInput.text.spanStyles.isNotEmpty())
    }

    private fun layout(node: SemanticsNodeInteraction): TextLayoutResult {
        val results = mutableListOf<TextLayoutResult>()
        node.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
        return results.single()
    }

    private fun checkCode(node: SemanticsNodeInteraction, expectHighlight: Boolean) {
        val result = layout(node)
        val text = result.layoutInput.text
        assertEquals(FontFamily.Monospace, result.layoutInput.style.fontFamily)
        if (expectHighlight) assertTrue(text.spanStyles.size >= 2)
        val start = text.text.indexOf("iiiiWWWW")
        assertEquals(result.getBoundingBox(start).width, result.getBoundingBox(start + 4).width, 1f)
    }
}
