package com.mobilegh.ui

import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.mobilegh.data.Api
import com.mobilegh.data.ForkSort
import com.mobilegh.data.Net
import com.mobilegh.data.ProjectOwnerKind
import com.mobilegh.data.SearchType
import com.mobilegh.data.Session
import com.mobilegh.data.obj
import com.mobilegh.data.str
import com.mobilegh.i18n.tr
import com.mobilegh.i18n.trf
import com.mobilegh.nav.LocalEntry
import com.mobilegh.nav.LocalNav
import com.mobilegh.nav.Navigator
import com.mobilegh.nav.RepoKind
import com.mobilegh.nav.Screen
import com.mobilegh.ui.components.ExternalLinkDialog
import com.mobilegh.ui.components.LinkMenu
import com.mobilegh.ui.components.LinkMenuHost
import com.mobilegh.ui.screens.ForkListScreen
import com.mobilegh.ui.screens.ActionsScreen
import com.mobilegh.ui.screens.BranchRulesScreen
import com.mobilegh.ui.screens.ProjectsScreen
import com.mobilegh.ui.screens.RunDetailScreen
import com.mobilegh.ui.screens.JobLogScreen
import com.mobilegh.ui.screens.PullFilesScreen
import com.mobilegh.ui.screens.SearchScreen
import com.mobilegh.ui.theme.MobileGhTheme
import java.time.Instant
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class WorkflowImprovementsUiTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private var server: LoopbackApi? = null
    private var previousProxy: String? = null
    private var nav: Navigator? = null

    @After fun tearDown() {
        compose.runOnUiThread {
            LinkMenu.close()
            ExternalLinkDialog.dismiss()
            nav?.dispose()
            previousProxy?.let { Net.apiProxy = it }
        }
        server?.close()
    }

    @Test fun applyingAQualifierDoesNotSubmitSearch() {
        val api = serve { _, path, _ ->
            if (path.startsWith("/search/issues")) 200 to """{"items":[],"total_count":0}""" else 404 to "{}"
        }
        show(Screen.Search(SearchType.ISSUE)) { SearchScreen(initialType = SearchType.ISSUE) }
        val field = compose.onNode(hasSetTextAction())
        field.performClick().performTextInput("is:")
        compose.onNodeWithText("is: open").assertIsDisplayed().performClick()
        compose.onNode(hasSetTextAction() and hasText("is:open ")).assertIsDisplayed()
        assertTrue(api.requests.none { "/search/issues" in it })
        field.performImeAction()
        compose.waitUntil(5_000) { api.requests.any { "/search/issues" in it && ("is%3Aopen" in it || "is:open" in it) } }
    }

    @Test fun forkSortSwitchesDataSourcesAndKeepsNamePaginationIndependent() {
        val sorts = listOf(
            tr("最新创建") to "newest",
            tr("最早创建") to "oldest",
            tr("Star 数") to "stargazers",
            tr("订阅人数") to "watchers",
        )
        val api = serve { method, path, body ->
            when {
                method == "GET" && path.startsWith("/repos/fixture/forks/forks?") -> {
                    val order = path.substringAfter("sort=").substringBefore('&')
                    check(path == "/repos/fixture/forks/forks?sort=$order&per_page=30&page=1")
                    check(sorts.any { it.second == order })
                    200 to """[{"name":"$order-fork","full_name":"fixture/$order-fork","owner":{"login":"fixture"}}]"""
                }
                method == "POST" && path == "/graphql" -> {
                    val request = Api.plain.parseToJsonElement(body)
                    check(request.str("query")?.contains("field: NAME, direction: ASC") == true)
                    val variables = request.obj("variables")
                    check(variables.str("owner") == "fixture" && variables.str("name") == "forks")
                    val (name, info) = when (variables.str("cursor")) {
                        null -> "alpha-fork" to """{"hasNextPage":true,"endCursor":"name-next"}"""
                        "name-next" -> "beta-fork" to """{"hasNextPage":false,"endCursor":null}"""
                        else -> error("Unexpected fork cursor")
                    }
                    200 to """{"data":{"repository":{"forks":{"nodes":[{"name":"$name","fullName":"fixture/$name","owner":{"login":"fixture"}}],"pageInfo":$info}}}}"""
                }
                else -> 404 to "{}"
            }
        }
        val previousSort = Session.forkSort
        compose.runOnUiThread { Session.chooseForkSort(ForkSort.Newest) }
        try {
            show(Screen.Repos(RepoKind.Forks, "fixture", "forks")) { ForkListScreen("fixture", "forks") }
            fun awaitFork(name: String) {
                val text = "fixture / $name"
                compose.waitUntil(8_000) { compose.onNodeWithText(text).isDisplayed() }
            }
            var selected = sorts.first().first
            awaitFork("newest-fork")
            for ((label, query) in sorts.drop(1)) {
                compose.onNodeWithText(selected).performClick()
                compose.onNodeWithText(label).performClick()
                awaitFork("$query-fork")
                selected = label
            }
            compose.onNodeWithText(selected).performClick()
            compose.onNodeWithText(tr("名称")).performClick()
            awaitFork("alpha-fork")
            awaitFork("beta-fork")
            compose.onNodeWithText("fixture / watchers-fork").assertDoesNotExist()
            assertEquals(2, api.requests.count { it == "POST /graphql" })
            assertEquals(4, api.requests.count { it.startsWith("GET /repos/fixture/forks/forks?") })
        } finally {
            compose.runOnUiThread { Session.chooseForkSort(previousSort) }
        }
    }

    @Test fun jumpsToFailureInCollapsedGroupAndNavigatesToNextError() {
        serve { _, path, _ ->
            when (path) {
                "/repos/fixture/workflow/actions/jobs/71" -> 200 to """{"id":71,"status":"completed","steps":[{"name":"Build","number":2,"started_at":"2024-01-01T00:00:02Z","completed_at":"2024-01-01T00:00:04Z","conclusion":"failure"}]}"""
                "/repos/fixture/workflow/actions/jobs/71/logs" -> 200 to buildString {
                    appendLine("2024-01-01T00:00:02.000Z ##[group]Build")
                    appendLine("2024-01-01T00:00:03.000Z ##[error]First compiler failure")
                    appendLine("2024-01-01T00:00:04.000Z ##[endgroup]")
                    repeat(55) { appendLine("ordinary line $it") }
                    appendLine("2024-01-01T00:00:05.000Z ##[error]Second compiler failure")
                }
                else -> 404 to "{}"
            }
        }
        show(Screen.JobLog("fixture", "workflow", 71, "Build", stepNumber = 2, focusFailure = true)) {
            JobLogScreen("fixture", "workflow", 71, "Build", stepNumber = 2, focusFailure = true)
        }
        compose.waitUntil(5_000) { compose.onNodeWithText("1/2").isDisplayed() }
        compose.onNodeWithText("First compiler failure").assertIsDisplayed()
        compose.onNodeWithContentDescription("下一处错误").performClick()
        compose.waitUntil(5_000) { compose.onNodeWithText("Second compiler failure").isDisplayed() }
        compose.onNodeWithText("2/2").assertIsDisplayed()
    }

    @Test fun failedStepUsesItsOwnLineNumberEvenWhenArchiveArrivesFirst() {
        val release = CountDownLatch(1)
        val api = serve { _, path, _ ->
            when (path.removePrefix("/repos/fixture/short/actions/jobs/72")) {
                "" -> 200 to """{"id":72,"status":"completed","conclusion":"failure","steps":[
                    {"name":"Report","number":5,"status":"completed","conclusion":"failure","started_at":"2026-12-15T20:08:51Z","completed_at":"2026-12-15T20:08:51Z"},
                    {"name":"Complete job","number":11,"status":"completed","conclusion":"success","started_at":"2026-12-15T20:08:51Z","completed_at":"2026-12-15T20:08:51Z"}]}"""
                "/logs" -> 200 to "2026-12-15T20:08:51.002Z ##[error]Archive estimate"
                "/steps/5/logs" -> {
                    release.await(10, TimeUnit.SECONDS)
                    200 to "##[group]Report\n" + "detail\n".repeat(8) + "##[error]Intentional failure\n##[endgroup]"
                }
                else -> 404 to "{}"
            }
        }
        show(Screen.JobLog("fixture", "short", 72, "Report", stepNumber = 5, focusFailure = true)) {
            JobLogScreen("fixture", "short", 72, "Report", stepNumber = 5, focusFailure = true)
        }
        try {
            compose.waitUntil(8_000) {
                api.requests.any { it.endsWith("/steps/5/logs") } && compose.onNodeWithText("Archive estimate").isDisplayed()
            }
            compose.onNodeWithText("#5:1").assertDoesNotExist()
        } finally {
            release.countDown()
        }
        compose.waitUntil(8_000) { compose.onNodeWithText("#5:10").isDisplayed() }
        compose.onNodeWithText("Intentional failure").assertIsDisplayed()
        compose.onNodeWithText("Archive estimate").assertDoesNotExist()
        compose.onNodeWithText("1/1").assertIsDisplayed()
        assertEquals(1, api.requests.count { it.endsWith("/steps/5/logs") })
    }

    private fun runningBuild(start: Instant) = """{"id":56,"run_id":7,"name":"Build Android","status":"in_progress","labels":["ubuntu-latest"],"started_at":"$start","steps":[
        {"number":1,"name":"Set up job","status":"completed","conclusion":"success","started_at":"$start","completed_at":"${start.plusSeconds(3)}"},
        {"number":2,"name":"Checkout repository","status":"completed","conclusion":"success","started_at":"${start.plusSeconds(3)}","completed_at":"${start.plusSeconds(9)}"},
        {"number":4,"name":"Assemble debug APK","status":"in_progress","started_at":"${start.plusSeconds(9)}"},
        {"number":5,"name":"Upload APK","status":"queued"},
        {"number":6,"name":"Post checkout","status":"queued"}]}"""

    @Test fun queuedRunUpdatesAndRunningJobExpandsBeforeArtifactsArrive() {
        val phase = AtomicInteger(0)
        val start = Instant.now().minusSeconds(96)
        serve { _, path, _ ->
            val current = phase.get()
            val status = listOf("queued", "in_progress", "completed")[current]
            val run = """{"id":7,"run_number":128,"name":"Android CI","status":"$status","head_sha":"a6169fea920","head_branch":"main","created_at":"$start","event":"push","display_title":"Refresh workflow progress"${if (current == 2) ",\"conclusion\":\"success\"" else ""}}"""
            when (path.substringBefore('?').removePrefix("/repos/fixture/ci")) {
                "" -> 200 to "{}"
                "/actions/workflows" -> 200 to """{"workflows":[]}"""
                "/actions/runs" -> 200 to """{"workflow_runs":[$run]}"""
                "/actions/runs/7" -> 200 to run
                "/actions/runs/7/jobs" -> {
                    val build = if (current == 2) """{"id":56,"name":"Build Android","status":"completed","conclusion":"success"}""" else runningBuild(start)
                    200 to """{"jobs":[{"id":55,"name":"Lint","status":"completed","conclusion":"success"},$build]}"""
                }
                "/actions/runs/7/artifacts" -> 200 to if (current == 2) """{"artifacts":[{"id":56,"name":"app-debug.apk"}]}""" else "{}"
                else -> 404 to "{}"
            }
        }
        show(Screen.Actions("fixture", "ci")) {
            when (val screen = LocalEntry.current.screen) {
                is Screen.RunDetail -> RunDetailScreen(screen.owner, screen.name, screen.runId)
                else -> ActionsScreen("fixture", "ci")
            }
        }
        compose.waitUntil(8_000) { compose.onNodeWithText(tr("排队中")).isDisplayed() }
        phase.set(1)
        compose.mainClock.advanceTimeBy(5_100)
        compose.waitUntil(8_000) { compose.onNodeWithText(tr("运行中")).isDisplayed() }
        compose.onNodeWithText(tr("运行中")).performClick()
        compose.waitUntil(8_000) { compose.onNodeWithText("Assemble debug APK").isDisplayed() }
        compose.onNodeWithText("Checkout repository").assertIsDisplayed()
        phase.set(2)
        compose.mainClock.advanceTimeBy(3_100)
        compose.waitUntil(8_000) { compose.onNodeWithText("app-debug.apk").isDisplayed() }
        compose.onNodeWithText("Assemble debug APK").assertDoesNotExist()
    }

    @Test fun tappedStepShowsImmediatelyAndStaysSelectedFromQueueThroughCompletion() {
        val release = CountDownLatch(1)
        val phase = AtomicInteger(0)
        val start = Instant.now().minusSeconds(96)
        val api = serve { _, path, _ ->
            when (path.substringBefore('?').removePrefix("/repos/fixture/steps")) {
                "" -> 200 to "{}"
                "/actions/runs/7" -> 200 to """{"id":7,"name":"Android CI","status":"in_progress","created_at":"$start"}"""
                "/actions/runs/7/artifacts" -> 200 to "{}"
                "/actions/runs/7/jobs" -> 200 to """{"jobs":[${runningBuild(start)}]}"""
                "/actions/jobs/56" -> {
                    release.await(10, TimeUnit.SECONDS)
                    val done = phase.get() == 1
                    val status = if (done) "completed" else "in_progress"
                    val result = if (done) ""","conclusion":"success","completed_at":"${start.plusSeconds(95)}"""" else ""
                    200 to """{"id":56,"run_id":7,"name":"Build Android","status":"$status"$result,"started_at":"$start","steps":[
                        {"number":4,"name":"Assemble debug APK","status":"completed","conclusion":"success"},
                        {"number":5,"name":"Upload APK","status":"$status"$result,"started_at":"${start.plusSeconds(45)}"},
                        {"number":6,"name":"Post checkout","status":"completed","conclusion":"skipped"}]}"""
                }
                "/actions/jobs/56/steps/4/logs" -> 200 to "Assembling APK"
                "/actions/jobs/56/steps/5/logs" -> 200 to if (phase.get() == 1) "Uploaded artifact" else "Uploading app-debug.apk"
                "/actions/jobs/56/logs" -> 200 to "${start.plusSeconds(55)} Archive for upload"
                else -> 404 to "{}"
            }
        }
        show(Screen.RunDetail("fixture", "steps", 7)) {
            when (val screen = LocalEntry.current.screen) {
                is Screen.JobLog -> JobLogScreen(screen.owner, screen.name, screen.jobId, screen.title, screen.runId, screen.stepNumber)
                else -> RunDetailScreen("fixture", "steps", 7)
            }
        }
        try {
            compose.waitUntil(8_000) { compose.onNodeWithText("Upload APK").isDisplayed() }
            compose.onNodeWithText("Upload APK").performClick()
            compose.waitUntil(4_000) { compose.onNodeWithText(tr("等待中")).isDisplayed() }
            compose.waitUntil(4_000) { compose.onNodeWithText("Assembling APK").isDisplayed() }
            compose.onNodeWithText("Upload APK").assertIsDisplayed()
            assertTrue(api.requests.none { "/steps/5/logs" in it })
        } finally {
            release.countDown()
        }
        compose.waitUntil(8_000) { compose.onNodeWithText("Uploading app-debug.apk").isDisplayed() }
        phase.set(1)
        compose.mainClock.advanceTimeBy(3_100)
        compose.waitUntil(8_000) {
            compose.onNodeWithText("Uploaded artifact").isDisplayed() &&
                api.requests.any { it.endsWith("/actions/jobs/56/logs") }
        }
        compose.onNodeWithText("Upload APK").assertIsDisplayed()
        compose.onNodeWithText("Post checkout").performClick()
        compose.onNodeWithText(tr("已跳过")).assertIsDisplayed()
        compose.onNodeWithText("Uploaded artifact").assertIsDisplayed()
        compose.onNodeWithText("Archive for upload").assertDoesNotExist()
        assertTrue(api.requests.none { "/steps/6/logs" in it })
    }

    @Test fun jumpLocatesRunningRowInALongTimelineWhileAnotherStepIsPinned() {
        val steps = (1..24).joinToString(",") { number ->
            """{"number":$number,"name":"Task $number","status":"completed","conclusion":"success"}"""
        }
        serve { _, path, _ ->
            when (path.removePrefix("/repos/fixture/long/actions/jobs/56")) {
                "" -> 200 to """{"id":56,"status":"in_progress","steps":[$steps,{"number":42,"name":"Publish","status":"in_progress"}]}"""
                "/steps/2/logs" -> 200 to "Task 2 output"
                "/steps/42/logs" -> 200 to "Publishing"
                else -> 404 to "{}"
            }
        }
        show(Screen.JobLog("fixture", "long", 56, "Job", stepNumber = 2)) {
            JobLogScreen("fixture", "long", 56, "Job", stepNumber = 2)
        }
        compose.waitUntil(8_000) { compose.onNodeWithText("Task 2 output").isDisplayed() }
        compose.onNodeWithText(tr("跟随实时日志")).performClick()
        compose.waitUntil(5_000) { compose.onNodeWithText("Publishing").isDisplayed() }
        compose.onNodeWithText("Publish").assertIsDisplayed()
        compose.onNodeWithText("Task 2 output").assertDoesNotExist()
    }

    @Test fun missingOrPinnedStepNeverDisplaysAnotherStepsOutput() {
        val start = Instant.now().minusSeconds(96)
        val api = serve { _, path, _ ->
            when (path.removePrefix("/repos/fixture/pinned/actions/jobs/56")) {
                "" -> 200 to runningBuild(start)
                "/steps/4/logs" -> 204 to ""
                "/steps/2/logs" -> 200 to "Previous output"
                else -> 404 to "{}"
            }
        }
        show(Screen.JobLog("fixture", "pinned", 56, "Build Android", stepNumber = 42)) {
            JobLogScreen("fixture", "pinned", 56, "Build Android", stepNumber = 42)
        }
        compose.waitUntil(8_000) { compose.onNodeWithText(trf("GitHub 还没有提供第 {0} 步的详情", 42)).isDisplayed() }
        assertTrue(api.requests.none { "/steps/42/logs" in it })
        compose.onNodeWithText(tr("这一步还在运行，GitHub 可能要等它结束后才会显示日志。你可以先展开已完成的步骤查看输出。")).assertIsDisplayed()
        compose.onNodeWithText("Checkout repository").performClick()
        compose.waitUntil(8_000) { compose.onNodeWithText("Previous output").isDisplayed() }
        compose.onNodeWithText("Checkout repository").performClick()
        compose.onNodeWithText("Previous output").assertDoesNotExist()
        compose.onNodeWithText(tr("这一步还在运行，GitHub 可能要等它结束后才会显示日志。你可以先展开已完成的步骤查看输出。")).assertIsDisplayed()
        assertEquals(1, api.requests.count { it.endsWith("/steps/2/logs") })
    }

    @Test fun liveJobShowsStepOutputAndRetriesUntilTheArchiveIsReady() {
        val phase = AtomicInteger(0)
        val archives = AtomicInteger()
        val start = Instant.now().minusSeconds(96)
        serve { _, path, _ ->
            when (path.removePrefix("/repos/fixture/build/actions/jobs/56")) {
                "" -> 200 to if (phase.get() == 0) runningBuild(start) else """{"id":56,"status":"completed","conclusion":"success"}"""
                "/steps/4/logs" -> 200 to "2026-12-14T08:00:00Z > Task :app:mergeDebugResources\n> Task :app:compileDebugKotlin\n> Task :app:dexBuilderDebug"
                "/steps/2/logs" -> 200 to "Checkout complete"
                "/logs" -> if (archives.incrementAndGet() == 1) 404 to "{}" else 200 to "Build finished"
                else -> 404 to "{}"
            }
        }
        show(Screen.JobLog("fixture", "build", 56, "Build Android")) { JobLogScreen("fixture", "build", 56, "Build Android") }
        val output = compose.onNodeWithText("> Task :app:compileDebugKotlin", substring = true)
        compose.waitUntil(8_000) { output.isDisplayed() }
        compose.onNodeWithText(tr("在 GitHub 网页上查看实时日志")).assertDoesNotExist()
        compose.onNodeWithContentDescription(tr("刷新")).assertIsDisplayed()
        compose.onNodeWithText("Checkout repository").performClick()
        compose.waitUntil(8_000) { compose.onNodeWithText("Checkout complete").isDisplayed() }
        compose.onNodeWithText(tr("跟随实时日志")).performClick()
        compose.waitUntil(8_000) { output.isDisplayed() }
        assertEquals(0, archives.get())
        phase.set(1)
        compose.mainClock.advanceTimeBy(3_100)
        compose.waitUntil(8_000) { compose.onNodeWithText("Build finished").isDisplayed() }
        assertEquals(2, archives.get())
        compose.onNodeWithContentDescription(tr("更多")).performClick()
        compose.onNodeWithText(tr("在浏览器打开")).assertDoesNotExist()
        compose.onNodeWithText(tr("导出作业日志")).assertIsDisplayed()
    }

    @Test fun logAccessErrorKeepsNativeTimelineAndRefreshRecoversInPlace() {
        val allowed = AtomicInteger()
        val start = Instant.now().minusSeconds(96)
        serve { _, path, _ ->
            when (path.removePrefix("/repos/fixture/access/actions/jobs/56")) {
                "" -> 200 to runningBuild(start)
                "/steps/4/logs" -> if (allowed.get() == 0) 403 to "{}" else 200 to (1..14).joinToString("\n") { "Line $it" }
                else -> 404 to "{}"
            }
        }
        show(Screen.JobLog("fixture", "access", 56, "Job #56")) { JobLogScreen("fixture", "access", 56, "Job #56") }
        compose.waitUntil(8_000) { compose.onNodeWithText(tr("GitHub 拒绝了日志请求。请检查 Actions 读取权限和剩余请求额度。")).isDisplayed() }
        compose.onNodeWithText("Checkout repository").assertIsDisplayed()
        compose.onNodeWithText("Build Android").assertIsDisplayed()
        allowed.set(1)
        compose.onNodeWithContentDescription(tr("刷新")).performClick()
        compose.waitUntil(8_000) { compose.onNodeWithText("Line 14", substring = true).isDisplayed() }
        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(0)
        compose.onNodeWithText("Line 1").assertIsDisplayed().performClick()
        compose.onNodeWithText(tr("复制行链接")).assertIsDisplayed()
        compose.onNodeWithContentDescription(tr("更多")).performClick()
        compose.onNodeWithText(tr("在浏览器打开")).assertDoesNotExist()
        compose.onNodeWithText(tr("运行详情")).performClick()
        compose.runOnIdle { assertEquals(Screen.RunDetail("fixture", "access", 7), nav?.top?.screen) }
    }

    @Test fun longPressedActionLinkOpensNativeStepWithoutExternalPrompt() {
        show(Screen.Profile("fixture")) { LinkMenuHost() }
        compose.runOnUiThread { LinkMenu.show("https://github.com/fixture/build/actions/runs/7/job/56#step:4:1") }
        compose.onNodeWithText(tr("在浏览器打开")).assertDoesNotExist()
        compose.onNodeWithText(tr("打开链接")).performClick()
        compose.runOnIdle {
            assertEquals(Screen.JobLog("fixture", "build", 56, "Job #56", 7, 4), nav?.top?.screen)
            assertEquals(null, ExternalLinkDialog.current)
        }
    }

    @Test fun workflowLinkLoadsOnlyTheSelectedWorkflowUntilExplicitlyCleared() {
        val api = serve { _, path, _ ->
            when (path.substringBefore('?').removePrefix("/repos/fixture/workflow-link")) {
                "" -> 200 to "{}"
                "/actions/workflows" -> 200 to """{"workflows":[{"id":42,"name":"Build Android","path":".github/workflows/build.yml","state":"active"}]}"""
                "/actions/workflows/build.yml/runs", "/actions/runs" -> 200 to """{"workflow_runs":[]}"""
                else -> 404 to "{}"
            }
        }
        show(Screen.Actions("fixture", "workflow-link", "build.yml")) { ActionsScreen("fixture", "workflow-link", "build.yml") }
        compose.waitUntil(8_000) { compose.onNodeWithText("Build Android").isDisplayed() && api.requests.any { "/workflows/build.yml/runs?" in it } }
        assertTrue(api.requests.none { "/actions/runs?" in it })
        compose.onNodeWithText("Build Android").performClick()
        compose.onNodeWithText(tr("全部工作流")).performClick()
        compose.waitUntil(8_000) { api.requests.any { "/actions/runs?" in it } }
    }

    @Test fun linkedProjectSelectsTheRequestedNativeView() {
        serve { _, path, _ ->
            if (path == "/graphql") 200 to """{"data":{"organization":{"projectV2":{"id":"P4","number":4,"title":"Roadmap","views":{"nodes":[{"id":"V1","number":1,"name":"All","layout":"TABLE"},{"id":"V3","number":3,"name":"Current sprint","layout":"BOARD"}]},"items":{"nodes":[],"totalCount":0,"pageInfo":{"hasNextPage":false}}}}}}"""
            else 404 to "{}"
        }
        show(Screen.Projects(ProjectOwnerKind.Org, "fixture", number = 4, view = 3)) {
            ProjectsScreen(ProjectOwnerKind.Org, "fixture", "", 4, 3)
        }
        compose.waitUntil(8_000) { compose.onNodeWithText("Current sprint").isDisplayed() }
        compose.onNodeWithText("Roadmap").assertIsDisplayed()
    }

    @Test fun linkedRuleOpensItsReadOnlyNativeDetails() {
        serve { _, path, _ ->
            when (path.substringBefore('?').removePrefix("/repos/fixture/rules")) {
                "" -> 200 to "{}"
                "/rulesets" -> 200 to "[]"
                "/rulesets/12" -> 200 to """{"id":12,"name":"Default protections","enforcement":"active","rules":[{"type":"pull_request"}]}"""
                else -> 404 to "{}"
            }
        }
        show(Screen.BranchRules("fixture", "rules", 12)) { BranchRulesScreen("fixture", "rules", 12) }
        compose.waitUntil(8_000) { compose.onNodeWithText("Default protections").isDisplayed() }
        compose.onNodeWithText("pull request").assertIsDisplayed()
        compose.onNodeWithText(tr("复制链接")).assertIsDisplayed()
        compose.onNodeWithText(tr("在浏览器打开")).assertDoesNotExist()
    }

    @Test fun pendingOutputAllowsReadingCompletedStepsWhileLiveUpdatesContinue() {
        val ready = AtomicInteger(0)
        val start = Instant.now().minusSeconds(96)
        serve { _, path, _ ->
            when (path.removePrefix("/repos/fixture/pending/actions/jobs/56")) {
                "" -> 200 to runningBuild(start)
                "/steps/4/logs" -> if (ready.get() == 0) 404 to "{}" else 200 to "Running tasks"
                "/steps/2/logs" -> 200 to "Checked out main"
                else -> 404 to "{}"
            }
        }
        show(Screen.JobLog("fixture", "pending", 56, "Build Android")) { JobLogScreen("fixture", "pending", 56, "Build Android") }
        compose.waitUntil(8_000) { compose.onNodeWithText(tr("这一步还在运行，GitHub 可能要等它结束后才会显示日志。你可以先展开已完成的步骤查看输出。")).isDisplayed() }
        compose.onNodeWithText(tr("在 GitHub 网页上查看实时日志")).assertIsDisplayed()
        compose.onNodeWithText("Checkout repository").performClick()
        compose.waitUntil(8_000) { compose.onNodeWithText("Checked out main").isDisplayed() }
        ready.set(1)
        compose.mainClock.advanceTimeBy(12_100)
        compose.waitUntil(8_000) { compose.onNodeWithText("Running tasks").isDisplayed() }
        compose.onNodeWithText("Checked out main").assertIsDisplayed()
        compose.onNodeWithText(tr("这一步还在运行，GitHub 可能要等它结束后才会显示日志。你可以先展开已完成的步骤查看输出。")).assertDoesNotExist()
        compose.onNodeWithText(tr("在 GitHub 网页上查看实时日志")).assertDoesNotExist()
    }

    @Test fun filtersStayAppliedWhenAWorkflowIsDisabled() {
        val active = AtomicInteger(1)
        val api = serve { method, path, _ ->
            when (path.substringBefore('?').removePrefix("/repos/fixture/controls")) {
                "" -> 200 to """{"permissions":{"push":true}}"""
                "/actions/workflows" -> {
                    val state = if (active.get() == 1) "active" else "disabled_manually"
                    200 to """{"workflows":[{"id":41,"name":"Ship","state":"$state","path":".github/workflows/ship.yml"}]}"""
                }
                "/actions/workflows/41/runs" -> 200 to "{}"
                "/actions/workflows/41/disable" -> {
                    check(method == "PUT")
                    active.set(0)
                    204 to ""
                }
                else -> 404 to "{}"
            }
        }
        show(Screen.Actions("fixture", "controls", "41")) { ActionsScreen("fixture", "controls", "41") }
        compose.waitUntil(8_000) { compose.onNodeWithText("Ship").isDisplayed() }
        compose.onNodeWithText(tr("全部状态")).performClick()
        compose.onNodeWithText(tr("失败")).performClick()
        compose.onNodeWithText(tr("全部事件")).performClick()
        compose.onNodeWithText(tr("手动")).performClick()
        compose.waitUntil(5_000) { api.requests.any { "status=failure&event=workflow_dispatch" in it } }
        compose.onNodeWithContentDescription(tr("更多")).performClick()
        compose.onNodeWithText(tr("停用工作流")).performClick()
        compose.onNodeWithText(trf("停用工作流「{0}」？", "Ship")).assertIsDisplayed()
        assertEquals(1, active.get())
        compose.onNode(hasText(tr("停用工作流")) and hasClickAction()).performClick()
        compose.waitUntil(8_000) { compose.onNodeWithText("Ship" + tr("（已停用）")).isDisplayed() }
        compose.onNodeWithText(tr("失败")).assertIsDisplayed()
        compose.onNodeWithText(tr("手动")).assertIsDisplayed()
    }

    @Test fun manualScrollPausesLiveTailUntilFollowIsTapped() {
        val count = AtomicInteger(80)
        val start = Instant.now().minusSeconds(96)
        serve { _, path, _ ->
            when (path.removePrefix("/repos/fixture/tail/actions/jobs/56")) {
                "" -> 200 to runningBuild(start)
                "/steps/4/logs" -> 200 to (1..count.get()).joinToString("\n") { "Build line $it" }
                else -> 404 to "{}"
            }
        }
        show(Screen.JobLog("fixture", "tail", 56, "Build Android")) { JobLogScreen("fixture", "tail", 56, "Build Android") }
        compose.waitUntil(8_000) { compose.onNodeWithText("Build line 80").isDisplayed() }
        compose.onNode(hasScrollToIndexAction()).performTouchInput { swipeDown() }
        val follow = compose.onNodeWithText(tr("跟随实时日志"))
        compose.waitUntil(5_000) { follow.isDisplayed() }
        count.set(150)
        compose.mainClock.advanceTimeBy(3_100)
        compose.onNodeWithText("Build line 150").assertDoesNotExist()
        follow.performClick()
        compose.waitUntil(8_000) { compose.onNodeWithText("Build line 150").isDisplayed() }
    }

    @Test fun attemptSelectionSwitchesJobListAndKeepsLatestAvailable() {
        serve { _, path, _ ->
            when (path.substringBefore('?').removePrefix("/repos/fixture/attempt/actions/runs/8")) {
                "" -> 200 to """{"id":8,"name":"Workflow","run_attempt":3,"status":"completed"}"""
                "/jobs" -> 200 to """{"jobs":[{"id":83,"name":"Latest job","status":"completed"}]}"""
                "/attempts/1" -> 200 to """{"id":8,"name":"Workflow","run_attempt":1,"status":"completed"}"""
                "/attempts/1/jobs" -> 200 to """{"jobs":[{"id":81,"name":"First job","status":"completed"}]}"""
                "/artifacts" -> 200 to "{}"
                else -> 404 to "{}"
            }
        }
        show(Screen.RunDetail("fixture", "attempt", 8)) { RunDetailScreen("fixture", "attempt", 8) }
        compose.waitUntil(8_000) { compose.onNodeWithText("Latest job").isDisplayed() }
        compose.onNodeWithText(trf("第 {0} 次运行", 3)).performClick()
        compose.onNodeWithText(trf("第 {0} 次运行", 1)).performClick()
        compose.waitUntil(8_000) { compose.onNodeWithText("First job").isDisplayed() }
        compose.onNodeWithText("Latest job").assertDoesNotExist()
        compose.onNodeWithText(trf("第 {0} 次运行", 1)).performClick()
        compose.onNodeWithText(trf("第 {0} 次运行", 3)).performClick()
        compose.waitUntil(8_000) { compose.onNodeWithText("Latest job").isDisplayed() }
    }

    @Test fun searchRevealsNestedGroupsAndJobSwitchReplacesTheTerminal() {
        serve { _, path, _ ->
            when (path.substringBefore('?').removePrefix("/repos/fixture/terminal")) {
                "/actions/jobs/91" -> 200 to """{"id":91,"run_id":7,"name":"Compile","status":"completed","steps":[{"number":2,"name":"Build","status":"completed"}]}"""
                "/actions/jobs/91/logs" -> 200 to "\uFEFF2026-01-01T12:30:45Z ##[group]Build group\n##[group]Nested\n\u001b[32mResult text\u001b[m"
                "/actions/runs/7/jobs" -> 200 to """{"jobs":[{"id":91,"name":"Compile"},{"id":92,"name":"Unit tests"}]}"""
                "/check-runs/91/annotations" -> 200 to """[{"annotation_level":"warning","path":"src/Build.kt","start_line":7,"message":"Deprecated call"}]"""
                else -> 404 to "{}"
            }
        }
        show(Screen.JobLog("fixture", "terminal", 91, "Compile")) {
            JobLogScreen("fixture", "terminal", 91, "Compile")
        }
        compose.waitUntil(8_000) { compose.onNodeWithText(tr("切换作业")).isDisplayed() }
        val banner = compose.onNodeWithText(trf("{0} 条标注：错误 {1} · 警告 {2} · 提示 {3}", 1, 0, 1, 0))
        compose.waitUntil(5_000) { banner.isDisplayed() }
        banner.performClick()
        compose.onNodeWithText("src/Build.kt:7").assertIsDisplayed()
        banner.performClick()
        compose.onNodeWithText("Result text").assertDoesNotExist()
        compose.onNodeWithContentDescription(tr("搜索日志")).performClick()
        compose.onNode(hasSetTextAction()).performTextInput("result")
        compose.waitUntil(5_000) { compose.onNodeWithContentDescription(tr("下一处匹配")).isDisplayed() }
        compose.onNodeWithContentDescription(tr("下一处匹配")).performClick()
        compose.waitUntil(5_000) { compose.onNodeWithText("Result text").isDisplayed() }
        compose.onNodeWithText("1/1").assertIsDisplayed()
        compose.onNodeWithText(tr("复制行链接")).assertIsDisplayed()
        compose.onNodeWithText(tr("切换作业")).performClick()
        compose.onNodeWithText("Unit tests").performClick()
        compose.runOnIdle {
            assertEquals(Screen.JobLog("fixture", "terminal", 92, "Unit tests", 7), nav?.top?.screen)
            assertEquals(1, nav?.stack?.size)
        }
    }

    @Test fun editingAPullFileUsesTheWritableForkBranchInsteadOfTheBaseRepository() {
        val previous = Session.login
        val api = serve { _, path, _ ->
            when (path.substringBefore('?')) {
                "/repos/fixture/base" -> 200 to """{"name":"base","permissions":{"push":false}}"""
                "/repos/contributor/fork" -> 200 to """{"name":"fork","owner":{"login":"contributor"},"permissions":{"push":true}}"""
                "/repos/fixture/base/pulls/45" -> 200 to """{"id":45,"number":45,"head":{"ref":"fix/demo","sha":"tip","repo":{"name":"fork","full_name":"contributor/fork","owner":{"login":"contributor"}}},"base":{"sha":"base"}}"""
                "/repos/fixture/base/pulls/45/files" -> 200 to """[{"filename":"src/demo.kt","sha":"blob","status":"modified"}]"""
                "/repos/fixture/base/pulls/45/comments", "/repos/fixture/base/pulls/45/reviews" -> 200 to "[]"
                else -> 404 to "{}"
            }
        }
        try {
            compose.runOnUiThread { Session.signIn("local-fixture-token", com.mobilegh.data.User(login = "mobilegh-fork-fixture")) }
            show(Screen.PullFiles("fixture", "base", 45)) { PullFilesScreen("fixture", "base", 45) }
            compose.waitUntil(10_000) {
                api.requests.contains("GET /repos/contributor/fork") && compose.onNodeWithText("src/demo.kt").isDisplayed()
            }
            compose.onNode(hasContentDescription(tr("更多")) and hasAnyAncestor(hasText("src/demo.kt"))).performClick()
            compose.onNodeWithText(tr("查看文件")).assertIsDisplayed()
            compose.waitUntil(5_000) { compose.onNodeWithText(tr("编辑 PR 分支上的文件")).isDisplayed() }
            compose.onNodeWithText(tr("编辑 PR 分支上的文件")).performClick()
            compose.runOnIdle {
                assertEquals(Screen.EditFile("contributor", "fork", "fix/demo", "src/demo.kt"), nav?.top?.screen)
            }
            assertTrue(api.requests.none { it.startsWith("PUT ") })
        } finally {
            compose.runOnUiThread {
                nav?.dispose()
                if (Session.login == "mobilegh-fork-fixture") Session.signOut()
                previous?.let(Session::switchTo)
            }
        }
    }

    @Test fun fileViewedStateLoadsFromGitHubAndUnmarkWritesThrough() {
        val api = serve { _, path, body ->
            when (path.substringBefore('?')) {
                "/repos/fixture/review" -> 200 to "{}"
                "/repos/fixture/review/pulls/42" -> 200 to """{"id":42,"number":42,"head":{"sha":"head"},"base":{"sha":"base"}}"""
                "/repos/fixture/review/pulls/42/files" -> 200 to """[{"filename":"file.kt","sha":"blob","status":"modified"}]"""
                "/repos/fixture/review/pulls/42/comments", "/repos/fixture/review/pulls/42/reviews" -> 200 to "[]"
                "/graphql" -> when {
                    body.contains("query ReviewProgress") -> 200 to """{"data":{"repository":{"pullRequest":{"id":"fixture-id","headRefOid":"head","baseRefOid":"base","files":{"nodes":[{"path":"file.kt","viewerViewedState":"VIEWED"}],"pageInfo":{"hasNextPage":false}}}}}}"""
                    body.contains("unmarkFileAsViewed") -> 200 to """{"data":{"unmarkFileAsViewed":{"pullRequest":{"id":"fixture-id","headRefOid":"head","baseRefOid":"base"}}}}"""
                    else -> 200 to """{"data":{}}"""
                }
                else -> 404 to "{}"
            }
        }
        show(Screen.PullFiles("fixture", "review", 42)) { PullFilesScreen("fixture", "review", 42) }
        compose.waitUntil(5_000) { compose.onNodeWithText("1/1 个文件已查看").isDisplayed() }
        val checkbox = compose.onNode(isToggleable() and hasText("已查看"))
        checkbox.assertIsOn().performClick()
        compose.waitUntil(5_000) { compose.onNodeWithText("0/1 个文件已查看").isDisplayed() }
        checkbox.assertIsOff()
        assertEquals(1, api.requestBodies.count { "unmarkFileAsViewed" in it && "file.kt" in it })
    }

    private fun serve(handler: (String, String, String) -> Pair<Int, String>) = LoopbackApi(handler).also {
        server = it
        previousProxy = Net.apiProxy
        Net.apiProxy = it.base
    }

    private fun show(screen: Screen, content: @Composable () -> Unit) {
        val navigator = Navigator()
        nav = navigator
        compose.runOnUiThread { navigator.push(screen) }
        compose.setContent {
            MobileGhTheme { CompositionLocalProvider(LocalNav provides navigator, LocalEntry provides navigator.top) { content() } }
        }
    }
}
