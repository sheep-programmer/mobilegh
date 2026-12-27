package com.mobilegh.ui

import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.mobilegh.data.Net
import com.mobilegh.data.Session
import com.mobilegh.i18n.AppLanguage
import com.mobilegh.i18n.I18n
import com.mobilegh.nav.LocalEntry
import com.mobilegh.nav.LocalNav
import com.mobilegh.nav.Navigator
import com.mobilegh.nav.Screen
import com.mobilegh.ui.screens.ActionsScreen
import com.mobilegh.ui.screens.ExploreScreen
import com.mobilegh.ui.screens.FilesScreen
import com.mobilegh.ui.screens.InsightsScreen
import com.mobilegh.ui.theme.MobileGhTheme
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant

@RunWith(AndroidJUnit4::class)
class BrowseChartsDeviceTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val nav = Navigator()
    private val oldProxy = Net.apiProxy
    private val oldLanguage = I18n.choice
    private val waterfall = Session.exploreWaterfall

    @Before fun setup() = compose.runOnUiThread {
        I18n.select(AppLanguage.Chinese)
        Session.chooseExploreWaterfall(true)
    }

    @After fun restore() = compose.runOnUiThread {
        nav.dispose()
        Net.apiProxy = oldProxy
        I18n.select(oldLanguage)
        Session.chooseExploreWaterfall(waterfall)
    }

    private fun mount(server: LoopbackApi, screen: Screen?, content: @Composable () -> Unit) {
        compose.runOnUiThread {
            Net.apiProxy = server.base
            if (screen != null) nav.push(screen)
        }
        val entry = nav.top
        compose.setContent {
            CompositionLocalProvider(LocalNav provides nav, LocalEntry provides entry) {
                MobileGhTheme { content() }
            }
        }
    }

    @Test fun languageSheetFiltersLoadedRepositoriesWithoutFetchingAnotherPage() {
        val languages = listOf("Kotlin", "Python", "Rust", "Kotlin", "TypeScript", "Go", "Kotlin", "Python", "Rust", "Python", "Kotlin")
        val projects = listOf("notebook", "sprout", "dawn", "pocket", "tide", "orbital", "android-map", "prism", "granite", "quill", "canvas")
        val repos = languages.mapIndexed { i, language ->
            val project = projects[i]
            """{"id":${i + 1},"name":"$project","owner":{"login":"studio"},"full_name":"studio/$project","language":"$language","stargazers_count":${2012 - 127 * i}}"""
        }.joinToString(",")
        LoopbackApi { _, path, _ ->
            when {
                path.startsWith("/search/repositories?") -> 200 to """{"items":[$repos],"total_count":11}"""
                path.endsWith("/readme") -> 200 to "<p>移动端项目</p>"
                else -> 404 to "{}"
            }
        }.use { server ->
            mount(server, null) { ExploreScreen() }
            val button = compose.onNodeWithContentDescription("项目语言分布")
            compose.waitUntil(8000) { compose.onAllNodes(hasContentDescription("项目语言分布") and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
            button.performClick()
            compose.waitUntil(5000) { compose.onNodeWithText("按 Star 数排序").isDisplayed() }
            compose.onAllNodesWithText("Kotlin").onLast().performClick()
            compose.onNodeWithText("查看全部").assertIsDisplayed()
            compose.onNodeWithText("studio/sprout").assertDoesNotExist()
            compose.onNodeWithText("studio/notebook").performClick()
            compose.runOnIdle { assertEquals(Screen.Repo("studio", "notebook"), nav.top.screen) }
            assertEquals(1, server.requests.count { "/search/repositories?" in it })
        }
    }

    @Test fun sizeSheetIncludesFilesBeyondFirstBatchAndOpensTheSelectedRevision() {
        val files = listOf("app.kt", "build.gradle.kts", "data.json", "demo.png", "icons.png", "logo.svg", "notes.md", "outline.kt", "preview.png", "theme.kt", "trailer.mp4")
        val sizes = listOf(83011, 21170, 271300, 938340, 417220, 12001, 7000, 117100, 1390800, 39000, 3281000)
        val body = files.mapIndexed { i, file ->
            """{"name":"$file","path":"assets/$file","sha":"$i","size":${sizes[i]}}"""
        }.joinToString(",")
        LoopbackApi { _, path, _ ->
            when (path.substringBefore('?')) {
                "/repos/studio/pocket" -> 200 to """{"name":"pocket","owner":{"login":"studio"}}"""
                "/repos/studio/pocket/contents/assets" -> 200 to """[{"name":"raw","path":"assets/raw","type":"dir"},$body]"""
                "/repos/studio/pocket/commits" -> 200 to """[{"sha":"a","commit":{"message":"Update previews"}}]"""
                else -> 404 to "{}"
            }
        }.use { server ->
            mount(server, Screen.Files("studio", "pocket", "assets", "next")) { FilesScreen("studio", "pocket", "assets", "next") }
            compose.waitUntil(8000) { compose.onNodeWithText("app.kt").isDisplayed() }
            compose.onNodeWithContentDescription("目录空间分布").performClick()
            compose.waitUntil(5000) { compose.onNodeWithText("按文件大小排序").isDisplayed() }
            compose.onNodeWithText(".mp4").performClick()
            compose.onNodeWithText("查看全部").assertIsDisplayed()
            compose.onAllNodesWithText("trailer.mp4").onLast().performClick()
            compose.runOnIdle { assertEquals(Screen.FileView("studio", "pocket", "assets/trailer.mp4", "next"), nav.top.screen) }
            assertEquals(1, server.requests.count { "/contents/" in it })
        }
    }

    @Test fun runTrendOpensTheRightRunAndExcludesSkippedOrPendingRuns() {
        val results = listOf(null, "success", "failure", "success", "cancelled", "success", "success", "skipped", "success", "failure")
        val duration = listOf(0L, 96L, 63L, 143L, 42L, 123L, 155L, 0L, 193L, 69L)
        val titles = listOf("Add file previews", "Update translations", "Fix cache invalidation", "Release build", "Check layout", "Test filters", "Sync icons", "Refactor", "Build APK", "Run tests")
        val body = results.mapIndexed { i, result ->
            val start = Instant.now().minusSeconds(1800L * i + 12)
            val status = if (result == null) "in_progress" else "completed"
            val conclusion = result?.let { ""","conclusion":"$it"""" }.orEmpty()
            """{"id":${120-i},"run_number":${120-i},"name":"Android CI","event":"push","head_branch":"main","display_title":"${titles[i]}","status":"$status","run_started_at":"$start","created_at":"$start","updated_at":"${start.plusSeconds(duration[i])}"$conclusion}"""
        }.joinToString(",")
        LoopbackApi { _, path, _ ->
            when (path.substringBefore('?')) {
                "/repos/studio/canvas" -> 200 to """{"name":"canvas","owner":{"login":"studio"}}"""
                "/repos/studio/canvas/actions/workflows" -> 200 to """{"workflows":[{"name":"Android CI","id":4,"state":"active"}]}"""
                "/repos/studio/canvas/actions/runs" -> 200 to """{"workflow_runs":[$body]}"""
                else -> 404 to "{}"
            }
        }.use { server ->
            mount(server, Screen.Actions("studio", "canvas")) { ActionsScreen("studio", "canvas") }
            compose.waitUntil(8000) { compose.onNodeWithText("成功率 71%").isDisplayed() }
            compose.onNodeWithText("5 成功 · 2 失败").assertIsDisplayed()
            compose.onNodeWithContentDescription("Android CI · #118 · 失败", substring = true).performClick()
            compose.runOnIdle { assertEquals(Screen.RunDetail("studio", "canvas", 118L), nav.top.screen) }
        }
    }

    @Test fun offscreenInsightsWaitUntilNeededAndRetainTheirResults() {
        val weeks = (1..52).joinToString(",") { """{"total":$it,"week":${1704067200 + it * 604800}}""" }
        LoopbackApi { _, path, _ ->
            when (path.substringBefore('?').removePrefix("/repos/studio/graphs")) {
                "/stats/commit_activity" -> 200 to "[$weeks]"
                "/languages" -> 200 to """{"Kotlin":13245,"Dart":6332,"Python":5124}"""
                "/stats/code_frequency" -> 200 to "[[1704067200,30,-2]]"
                "/stats/punch_card" -> 200 to "[[0,1,3]]"
                "/stats/participation" -> 200 to """{"all":[4,5],"owner":[2,3]}"""
                "/dependency-graph/sbom" -> 200 to """{"sbom":{"packages":[]}}"""
                "/contributors" -> 200 to "[]"
                else -> 404 to "{}"
            }
        }.use { server ->
            mount(server, Screen.Insights("studio", "graphs")) { InsightsScreen("studio", "graphs") }
            compose.waitUntil(8000) { compose.onNodeWithText("平均每周提交").isDisplayed() }
            compose.waitForIdle()
            assertTrue(server.requests.none { "/contributors?" in it })
            val list = compose.onNode(SemanticsMatcher.keyIsDefined(androidx.compose.ui.semantics.SemanticsActions.ScrollToIndex))
            list.performScrollToIndex(7)
            compose.waitUntil(8000) { server.requests.any { "/contributors?" in it } }
            list.performScrollToIndex(0)
            compose.waitUntil(5000) { compose.onNodeWithText("平均每周提交").isDisplayed() }
            assertEquals(1, server.requests.count { "/stats/commit_activity" in it })
        }
    }
}
