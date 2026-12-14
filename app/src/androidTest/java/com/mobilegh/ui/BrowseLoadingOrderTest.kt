package com.mobilegh.ui

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import java.util.concurrent.atomic.AtomicInteger
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.mobilegh.data.Net
import com.mobilegh.data.BrowseCache
import com.mobilegh.data.browseKey
import com.mobilegh.data.repoGroup
import com.mobilegh.data.ContribDay
import com.mobilegh.data.ContribCalendar
import com.mobilegh.data.ContribWeek
import com.mobilegh.data.Contributions
import com.mobilegh.data.Repo
import com.mobilegh.data.RepoWrite
import com.mobilegh.data.Session
import com.mobilegh.data.User
import com.mobilegh.i18n.AppLanguage
import com.mobilegh.i18n.I18n
import com.mobilegh.nav.LocalEntry
import com.mobilegh.nav.LocalNav
import com.mobilegh.nav.Navigator
import com.mobilegh.nav.Screen
import com.mobilegh.nav.Tab
import com.mobilegh.ui.components.ContributionWeekdayScreen
import com.mobilegh.ui.components.RepoItem
import com.mobilegh.ui.screens.ExploreScreen
import com.mobilegh.ui.screens.FeedScreen
import com.mobilegh.ui.screens.defaultReadmeHtml
import com.mobilegh.ui.screens.ContribState
import com.mobilegh.ui.screens.ContributionBody
import com.mobilegh.ui.screens.CommitsScreen
import com.mobilegh.ui.screens.AddToStarListsDialog
import com.mobilegh.ui.screens.ContributorsScreen
import com.mobilegh.ui.screens.ContributorPreview
import com.mobilegh.ui.screens.rememberContributorPreview
import com.mobilegh.ui.screens.DiscussionDetailScreen
import com.mobilegh.ui.screens.DiscussionsScreen
import com.mobilegh.ui.screens.FilesScreen
import com.mobilegh.ui.screens.FileFinderScreen
import com.mobilegh.ui.screens.FileViewScreen
import com.mobilegh.ui.screens.IssueDetailScreen
import com.mobilegh.ui.screens.HomeScreen
import com.mobilegh.ui.screens.RepoScreen
import com.mobilegh.ui.screens.ReposTab
import com.mobilegh.ui.screens.RepoPrefetch
import com.mobilegh.ui.theme.MobileGhTheme
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BrowseLoadingOrderTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val nav = Navigator()
    private val progress = SemanticsMatcher.expectValue(SemanticsProperties.ProgressBarRangeInfo, ProgressBarRangeInfo.Indeterminate)
    private val fixtureLogin = "mobilegh-browse-fixture"
    private var previousProxy = ""
    private var previousAccount: String? = null
    private var previousLanguage = AppLanguage.Chinese

    @Before fun saveSettings() = compose.runOnUiThread {
        previousProxy = Net.apiProxy
        previousAccount = Session.login
        previousLanguage = I18n.choice
        I18n.select(AppLanguage.Chinese)
    }

    @After fun restoreSettings() = compose.runOnUiThread {
        nav.dispose()
        Net.apiProxy = previousProxy
        if (Session.login == fixtureLogin) {
            Session.signOut()
            previousAccount?.let(Session::switchTo)
        }
        I18n.select(previousLanguage)
    }

    @Test fun annualContributionRowOpensTheMatchingCategoryWithoutLoadingAnotherCalendar() {
        val state = ContribState(nav.root.scope, "octo")
        state.loader.accept(Contributions(totalCommitContributions = 9, totalIssueContributions = 2), persist = false)
        mount { Column(Modifier.verticalScroll(rememberScrollState())) { ContributionBody(state, full = true) } }
        compose.onNodeWithText("议题 Issues").performScrollTo().performClick()
        compose.runOnIdle {
            assertEquals(Screen.ContributionPie("octo", 9, 0, 0, 2, 0, 0, selected = 3), nav.top.screen)
        }
    }

    @Test fun weekdayOpensFromTheChartAndReusesTheProfileCalendar() {
        val day = ContribDay("2026-09-08", 2, "FIRST_QUARTILE", 2)
        val calendar = ContribCalendar(2, listOf(ContribWeek(listOf(day))))
        val data = Contributions(contributionCalendar = calendar)
        val login = "mobilegh-weekday-fixture"
        val state = ContribState(nav.root.scope, login)
        state.loader.accept(data, persist = false)
        BrowseCache.slot<Contributions>(RepoWrite.SOCIAL, "contributions:$login:null")!!.save(data)
        mount {
            val current = nav.top.screen
            if (current is Screen.ContributionWeekday) {
                ContributionWeekdayScreen(current)
            } else {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    ContributionBody(state, full = true)
                }
            }
        }
        compose.onNodeWithTag("chart").performScrollTo().performTouchInput {
            doubleClick(Offset(width * 2.5f / 7f, centerY))
        }
        compose.onNodeWithText("周二活跃分布与构成").assertIsDisplayed()
        compose.onNodeWithText(day.date).performClick()
        compose.runOnIdle { assertEquals(Screen.ContributionDay(login, day, calendar.weeks.single()), nav.top.screen) }
    }

    @Test fun contributionPageScrollsWithoutDismissingOrSelectingAndRestoresWeekOnBack() {
        val day = ContribDay("2026-09-08", 20, "THIRD_QUARTILE", 2)
        val week = ContribWeek(listOf(day, ContribDay("2026-09-09", 10, "FIRST_QUARTILE", 3)))
        val route = Screen.ContributionDay("octo", day, week)
        val requests = AtomicInteger()
        LoopbackApi { _, path, _ ->
            when {
                path == "/graphql" -> {
                    requests.incrementAndGet()
                    200 to """{"data":{"user":{"contributionsCollection":{"totalCommitContributions":18,"totalPullRequestContributions":6,"totalPullRequestReviewContributions":3,"totalIssueContributions":2,"totalRepositoryContributions":1,"restrictedContributionsCount":4}}}}"""
                }
                path == "/user" -> 200 to """{"login":"$fixtureLogin"}"""
                else -> 200 to "[]"
            }
        }.use { server ->
            compose.runOnUiThread {
                Net.apiProxy = server.base
                Session.signIn("browse-loopback-fixture", User(login = fixtureLogin))
                nav.push(route)
            }
            mount { MainNavigation(nav) }
            compose.waitUntil(10_000) { requests.get() > 0 }
            compose.waitForIdle()
            compose.waitUntil(10_000) { compose.onNodeWithText("饼状图").isDisplayed() }
            compose.onNodeWithText("所在周（30 次）").performClick()
            compose.waitUntil(10_000) { requests.get() == 2 && compose.onNodeWithText("饼状图").isDisplayed() }
            compose.onNodeWithText("饼状图").performClick()
            compose.onNodeWithText("贡献构成分析").assertIsDisplayed()
            compose.onNodeWithText("@octo  /  2026-09-08 至 2026-09-09").assertIsDisplayed()
            compose.onNodeWithTag("contribution-ring").performTouchInput {
                swipe(Offset(width * 0.91f, centerY), Offset(width * 0.09f, centerY), 300)
                click(center)
            }
            compose.onNodeWithText("提交 Commits").assertIsNotSelected()
            compose.onNodeWithTag("contribution-ring").performTouchInput { click(Offset(width * 0.91f, centerY)) }
            compose.onNodeWithText("提交 Commits").assertIsSelected()
            compose.onNodeWithTag("contribution-ring").performTouchInput { swipeDown() }
            compose.onNodeWithText("提交 Commits").assertIsSelected()
            compose.onNodeWithTag("contribution-ring").performTouchInput { swipeUp() }
            compose.onNodeWithText("另有 4 次私有仓库贡献", substring = true).performScrollTo().assertIsDisplayed()
            compose.onNodeWithText("提交 Commits").assertIsSelected()
            compose.onNodeWithContentDescription("返回").performClick()
            compose.onNodeWithText("2026-09-08 至 2026-09-09").assertIsDisplayed()
            compose.onNodeWithText("代码审查 Review").performClick()
            compose.onNodeWithText("代码审查 Review").assertIsSelected()
            compose.runOnIdle { nav.pop() }
            compose.onNodeWithText("当天贡献").performClick()
            compose.onNodeWithText("饼状图").performClick()
            compose.onNodeWithText("@octo  /  2026-09-08").assertIsDisplayed()
            val original = compose.runOnIdle { nav.top.screen as Screen.ContributionPie }
            compose.mainClock.autoAdvance = false
            try {
                repeat(3) {
                    compose.runOnUiThread { nav.push(original.copy(selected = it)) }
                    compose.mainClock.advanceTimeBy(48)
                    compose.runOnUiThread { nav.pop() }
                    compose.mainClock.advanceTimeBy(48)
                }
            } finally {
                compose.mainClock.autoAdvance = true
            }
            compose.onNodeWithText("提交 Commits").assertIsNotSelected()
            compose.runOnIdle { assertEquals(2, requests.get()) }
        }
    }

    @Test fun homeDisplaysInvitationsWhileTheOtherRequestIsStillPending() {
        val letRepositoryRespond = CountDownLatch(1)
        val letOrganizationRespond = CountDownLatch(1)
        val repository = "GET /user/repository_invitations?per_page=100"
        val organization = "GET /user/memberships/orgs?state=pending&per_page=100"
        LoopbackApi { _, path, _ ->
            when ("GET $path") {
                repository -> {
                    check(letRepositoryRespond.await(20, TimeUnit.SECONDS))
                    200 to """[{"id":1}]"""
                }
                organization -> {
                    check(letOrganizationRespond.await(20, TimeUnit.SECONDS))
                    200 to """[{"state":"pending"}]"""
                }
                "GET /user" -> 200 to """{"login":"$fixtureLogin"}"""
                else -> 404 to "{}"
            }
        }.use { server ->
            try {
                compose.runOnUiThread {
                    Net.apiProxy = server.base
                    Session.signIn("browse-loopback-fixture", User(login = fixtureLogin))
                }
                mount { HomeScreen() }
                compose.waitUntil(10_000) { repository in server.requests && organization in server.requests }
                letOrganizationRespond.countDown()
                compose.waitUntil(5_000) { compose.onNodeWithText("你有 1 个待处理邀请").isDisplayed() }
                letRepositoryRespond.countDown()
                compose.waitUntil(5_000) { compose.onNodeWithText("你有 2 个待处理邀请").isDisplayed() }
            } finally {
                letRepositoryRespond.countDown()
                letOrganizationRespond.countDown()
            }
        }
    }

    @Test fun repositoryStartsWithMetadataAndReadmeAndOnlyReadsPullCountOnce() {
        val releaseMetadata = CountDownLatch(1)
        val repository = "/repos/loading-fixture/repository"
        val preview = Repo(name = "repository", owner = User(login = "loading-fixture"), description = "Description from the list")
        LoopbackApi { _, path, _ ->
            when (path) {
                repository -> {
                    check(releaseMetadata.await(30, TimeUnit.SECONDS))
                    200 to """{"id":7032,"name":"repository","full_name":"loading-fixture/repository","description":"First screen fixture","owner":{"login":"loading-fixture"}}"""
                }
                "$repository/readme" -> 200 to "<p>README ready before repository metadata</p>"
                "$repository/languages" -> 200 to "{}"
                else -> 200 to if (path.startsWith("$repository/pulls")) "[]" else "{}"
            }
        }.use { server ->
            compose.runOnUiThread { Net.apiProxy = server.base }
            mount {
                when (val page = nav.top.screen) {
                    is Screen.Repo -> RepoScreen(page.owner, page.name)
                    else -> RepoItem(preview)
                }
            }
            try {
                compose.onNodeWithText("repository", substring = true).performClick()
                compose.waitUntil(10_000) { "GET $repository" in server.requests && "GET $repository/readme" in server.requests }
                compose.onNodeWithText("Description from the list").assertIsDisplayed()
                compose.onNodeWithText("浏览代码").assertIsDisplayed()
                compose.waitUntil(5_000) {
                    compose.onAllNodesWithText("README ready before repository metadata").fetchSemanticsNodes().isNotEmpty()
                }
                assertEquals(setOf("GET $repository", "GET $repository/readme"), server.requests.toSet())
            } finally {
                releaseMetadata.countDown()
            }
            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("First screen fixture").fetchSemanticsNodes().isNotEmpty() &&
                    server.requests.any { it.startsWith("GET $repository/pulls?") }
            }
            assertEquals(1, server.requests.count { it.startsWith("GET $repository/pulls?") })
        }
    }

    @Test fun longReadmeLeavesDistantContentUncomposedUntilAnchorJump() {
        val repository = "/repos/loading-fixture/long-readme"
        val html = buildString {
            append("<p><a href='#user-content-final-section'>Jump to final section</a></p>")
            repeat(700) { section ->
                append("<h2 id='section-$section'>Section $section</h2>")
                append("<p>Offline README fixture with native bold text and a list.</p>")
                append("<ul><li><strong>First entry</strong></li><li>Second entry<ul><li>Nested entry</li></ul></li></ul>")
            }
            append("<h2 id='final-section'>Final section heading</h2>")
            repeat(20) { append("<p>Paragraph after the final heading.</p>") }
        }
        LoopbackApi { _, path, _ ->
            when (path.substringBefore('?')) {
                repository -> 200 to """{"id":7033,"name":"long-readme","full_name":"loading-fixture/long-readme","owner":{"login":"loading-fixture"}}"""
                "$repository/readme" -> 200 to html
                "$repository/languages" -> 200 to "{}"
                else -> 200 to "[]"
            }
        }.use { server ->
            compose.runOnUiThread { Net.apiProxy = server.base }
            mount { RepoScreen("loading-fixture", "long-readme") }
            compose.waitUntil(15_000) { "GET $repository/languages" in server.requests }
            val list = compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.ScrollToIndex))
            list.performScrollToIndex(4)
            compose.waitUntil(45_000) {
                compose.onAllNodesWithText("Jump to final section").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("Final section heading").assertDoesNotExist()
            val jump = compose.onNodeWithText("Jump to final section")
            val originalHeight = jump.fetchSemanticsNode().boundsInRoot.height
            jump.performTouchInput {
                pinch(
                    start0 = Offset(centerX - 20f, centerY), end0 = Offset(centerX - 38f, centerY),
                    start1 = Offset(centerX + 20f, centerY), end1 = Offset(centerX + 38f, centerY),
                )
            }
            val resets = compose.onAllNodesWithText("%  还原", substring = true)
            resets.onFirst().assertIsDisplayed()
            assertTrue(jump.fetchSemanticsNode().boundsInRoot.height > originalHeight)
            resets.onFirst().performClick()
            compose.onNodeWithText("%  还原", substring = true).assertDoesNotExist()
            assertEquals(originalHeight, jump.fetchSemanticsNode().boundsInRoot.height, 1f)
            jump.performClick()
            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("Final section heading").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("Final section heading").assertIsDisplayed()
        }
    }

    @Test fun pullingCachedFeedShowsProgressAndRevealsNewEventsAboveTheOldFirstKey() {
        val release = CountDownLatch(1)
        val requests = AtomicInteger()
        fun events(start: Int) = (start..20).joinToString(",", "[", "]") { number ->
            """{"id":"event-$number","type":"WatchEvent","actor":{"login":"reader"},"repo":{"name":"feed/repo-$number-main"}}"""
        }
        LoopbackApi { _, path, _ ->
            if (path.startsWith("/users/$fixtureLogin/received_events?")) {
                if (requests.incrementAndGet() == 1) 200 to events(1) else {
                    check(release.await(20, TimeUnit.SECONDS))
                    200 to events(0)
                }
            } else 404 to "{}"
        }.use { server ->
            compose.runOnUiThread {
                Net.apiProxy = server.base
                Session.signIn("browse-loopback-fixture", User(login = fixtureLogin))
            }
            mount { FeedScreen() }
            val first = compose.onNodeWithText("feed/repo-1-main", substring = true)
            val latest = compose.onNodeWithText("feed/repo-0-main", substring = true)
            try {
                compose.waitUntil(10_000) { first.isDisplayed() }
                compose.onNode(progress).assertDoesNotExist()
                compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.ScrollToIndex)).performTouchInput { swipeDown() }
                compose.waitUntil(5_000) { requests.get() >= 2 }
                compose.onNode(progress).assertIsDisplayed()
                first.assertIsDisplayed()
                latest.assertDoesNotExist()
            } finally {
                release.countDown()
            }
            compose.waitUntil(5_000) { latest.isDisplayed() }
            compose.onNode(progress).assertDoesNotExist()
            assertEquals(2, requests.get())
        }
    }

    @Test fun repositoryPullWaitsForReadmeAndKeepsTheOldDocumentWhileMetadataUpdates() {
        val repository = "/repos/loading-fixture/pull"
        val metadata = AtomicInteger()
        val documents = AtomicInteger()
        val release = CountDownLatch(1)
        LoopbackApi { _, path, _ ->
            when (path.substringBefore('?')) {
                repository -> 200 to """{"id":7028,"name":"pull","owner":{"login":"loading-fixture"},"description":"Revision ${metadata.incrementAndGet()}"}"""
                "$repository/readme" -> {
                    val version = documents.incrementAndGet()
                    if (version > 1) check(release.await(20, TimeUnit.SECONDS))
                    200 to "<p>Document $version</p>"
                }
                "$repository/languages" -> 200 to "{}"
                else -> 200 to "[]"
            }
        }.use { server ->
            compose.runOnUiThread { Net.apiProxy = server.base }
            mount { RepoScreen("loading-fixture", "pull") }
            val list = compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.ScrollToIndex))
            try {
                compose.waitUntil(10_000) { compose.onNodeWithText("Revision 1").isDisplayed() }
                list.performScrollToIndex(4)
                compose.waitUntil(10_000) { compose.onNodeWithText("Document 1").isDisplayed() }
                list.performScrollToIndex(0)
                list.performTouchInput { swipeDown() }
                compose.waitUntil(5_000) { documents.get() >= 2 && compose.onNodeWithText("Revision 2").isDisplayed() }
                compose.onNode(progress).assertIsDisplayed()
                list.performScrollToIndex(4)
                compose.onNodeWithText("Document 1").assertIsDisplayed()
            } finally {
                release.countDown()
            }
            compose.waitUntil(5_000) { compose.onNodeWithText("Document 2").isDisplayed() }
            compose.onNode(progress).assertDoesNotExist()
            assertEquals(2, metadata.get())
            assertEquals(2, documents.get())
        }
    }

    @Test fun pullToRefreshReloadsTheContributorPreviewNotJustTheCount() {
        val repository = "/repos/loading-fixture/contributor-refresh"
        val contributions = AtomicInteger(17)
        LoopbackApi { _, path, _ ->
            when (path.substringBefore('?')) {
                repository -> 200 to """{"id":7034,"name":"contributor-refresh","owner":{"login":"loading-fixture"}}"""
                "$repository/readme" -> 200 to "<p>Small README</p>"
                "$repository/languages" -> 200 to "{}"
                "$repository/contributors" -> 200 to if ("per_page=3&" in path) {
                    """[{"id":21,"login":"preview-author","contributions":${contributions.get()}}]"""
                } else "[]"
                else -> 200 to "[]"
            }
        }.use { server ->
            compose.runOnUiThread { Net.apiProxy = server.base }
            mount { RepoScreen("loading-fixture", "contributor-refresh") }
            compose.waitUntil(15_000) { "GET $repository/languages" in server.requests }
            val list = compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.ScrollToIndex))
            list.performScrollToIndex(5)
            compose.waitUntil(10_000) { compose.onNodeWithText("17 次累计提交").isDisplayed() }
            contributions.set(32)
            list.performScrollToIndex(0)
            list.performTouchInput { swipeDown() }
            compose.waitUntil(10_000) { server.requests.count { it == "GET $repository" } >= 2 }
            list.performScrollToIndex(5)
            compose.waitUntil(10_000) { compose.onNodeWithText("32 次累计提交").isDisplayed() }
            compose.onNodeWithText("17 次累计提交").assertDoesNotExist()
        }
    }

    @Test fun contributorDetailsShareCurrentTotalsWithTheRepositoryOnReturn() {
        val total = AtomicInteger(85)
        val repo = Screen.Repo("loading-fixture", "sync-contributors")
        LoopbackApi { _, path, _ ->
            when {
                path.endsWith("/stats/contributors") -> 200 to """[{"author":{"login":"someone","id":7},"total":72}]"""
                path.contains("/contributors?") -> 200 to """[{"login":"someone","id":7,"contributions":${total.get()}}]"""
                else -> 404 to "{}"
            }
        }.use { server ->
            compose.runOnUiThread { Net.apiProxy = server.base; nav.push(repo) }
            mount {
                if (nav.top.screen == repo) {
                    ContributorPreview(repo.owner, repo.name, rememberContributorPreview(repo.owner, repo.name))
                } else ContributorsScreen(repo.owner, repo.name)
            }
            compose.waitUntil(8_000) { compose.onNodeWithText("85 次累计提交").isDisplayed() }
            total.set(82)
            compose.onNodeWithText("详细统计").performClick()
            compose.waitUntil(8_000) { compose.onAllNodesWithText("82").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("72").assertDoesNotExist()
            compose.runOnIdle { nav.pop() }
            compose.waitUntil(8_000) { compose.onNodeWithText("82 次累计提交").isDisplayed() }
        }
    }

    @Test fun repositoryKeepsTheDarkModeCellUnderThePinchAcrossFrames() {
        val repository = "/repos/loading-fixture/table-zoom"
        val thumbnail = solidPng(android.graphics.Color.BLUE)
        var baseUrl = ""
        fun response(body: String) = LoopbackApi.Response(200, "application/json", body.toByteArray())
        LoopbackApi.media { path ->
            when (path.substringBefore('?')) {
                repository -> response("""{"id":7038,"name":"table-zoom","owner":{"login":"loading-fixture"},"permissions":{"admin":true}}""")
                "$repository/readme" -> response(buildString {
                    append("<h1>Table reader</h1>")
                    repeat(4) { append("<p>Introduction before the screenshots.</p>") }
                    append("<table><thead><tr><th>亮色模式</th><th>暗色模式</th></tr></thead><tbody><tr>")
                    append("""<td>Light</td><td><img src="$baseUrl/dark.png" width="80" height="60" alt="Dark preview"></td>""")
                    append("</tr></tbody></table>")
                    repeat(40) { append("<p>Download and setup</p>") }
                })
                "$repository/languages" -> response("{}")
                "/dark.png" -> LoopbackApi.Response(200, "image/png", thumbnail)
                else -> response("[]")
            }
        }.use { server ->
            baseUrl = server.base
            compose.runOnUiThread { Net.apiProxy = baseUrl }
            mount { RepoScreen("loading-fixture", "table-zoom") }
            compose.waitUntil(15_000) { "GET $repository/languages" in server.requests }
            val list = compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.ScrollToIndex))
            list.performScrollToIndex(4)
            val image = compose.onNodeWithContentDescription("Dark preview")
            compose.waitUntil(15_000) { image.isDisplayed() }
            list.performScrollToIndex(4)
            val original = image.fetchSemanticsNode().boundsInRoot
            val focus = original.center - list.fetchSemanticsNode().boundsInRoot.topLeft
            val span = Offset(0f, original.height * 0.5f)
            list.performTouchInput {
                down(0, focus - span)
                down(1, focus + span)
            }
            for (factor in listOf(1.4f, 2f, 2.5f, 3f, 2.1f, 1.5f, 1f)) {
                list.performTouchInput {
                    updatePointerTo(0, focus - span * factor)
                    updatePointerTo(1, focus + span * factor)
                    move()
                }
                compose.waitForIdle()
                val current = image.fetchSemanticsNode().boundsInRoot
                assertEquals(original.center.x, current.center.x, 2f)
                assertEquals(original.center.y, current.center.y, 2f)
                if (factor == 3f) assertTrue(current.height > original.height * 2)
            }
            list.performTouchInput { up(1); up(0) }
            compose.onNodeWithText("%  还原", substring = true).assertDoesNotExist()
            compose.onNodeWithContentDescription("更多").performClick()
            compose.onNodeWithText("复制链接").assertIsDisplayed()
            compose.onNodeWithText("分享").assertIsDisplayed()
            compose.onNodeWithText("在浏览器打开").assertDoesNotExist()
            compose.onNodeWithText("仓库设置").assertIsDisplayed()
        }
    }

    @Test fun pullToRefreshReplacesReadmeImageWithoutChangingItsUrlOrBlankingIt() {
        val repository = "/repos/loading-fixture/image-refresh"
        val requests = AtomicInteger()
        val releaseImage = CountDownLatch(1)
        val red = solidPng(android.graphics.Color.RED)
        val blue = solidPng(android.graphics.Color.BLUE)
        var baseUrl = ""
        fun response(text: String) = LoopbackApi.Response(200, "application/json", text.toByteArray())
        LoopbackApi.media { path ->
            when (path.substringBefore('?')) {
                repository -> response("""{"id":7035,"name":"image-refresh","owner":{"login":"loading-fixture"}}""")
                "$repository/readme" -> response("""<p><img src="$baseUrl/cover.png" width="80" height="60" alt="Refresh cover"></p>""")
                "$repository/languages" -> response("{}")
                "/cover.png" -> {
                    val bytes = if (requests.incrementAndGet() == 1) red else {
                        check(releaseImage.await(20, TimeUnit.SECONDS))
                        blue
                    }
                    LoopbackApi.Response(200, "image/png", bytes)
                }
                else -> response("[]")
            }
        }.use { server ->
            baseUrl = server.base
            try {
                compose.runOnUiThread { Net.apiProxy = server.base }
                mount { RepoScreen("loading-fixture", "image-refresh") }
                compose.waitUntil(15_000) { "GET $repository/languages" in server.requests }
                val list = compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.ScrollToIndex))
                val image = compose.onNodeWithContentDescription("Refresh cover")
                fun pixel() = image.captureToImage().toPixelMap().let { it[it.width / 2, it.height / 2] }
                list.performScrollToIndex(4)
                compose.waitUntil(10_000) { image.isDisplayed() }
                assertEquals(Color.Red, pixel())

                list.performScrollToIndex(0)
                list.performTouchInput { swipeDown() }
                compose.waitUntil(10_000) { server.requests.count { it == "GET $repository/readme" } >= 2 }
                list.performScrollToIndex(4)
                compose.waitUntil(10_000) { requests.get() >= 2 }
                assertEquals(Color.Red, pixel())
                releaseImage.countDown()
                compose.waitUntil(10_000) { image.isDisplayed() && pixel() == Color.Blue }
            } finally {
                releaseImage.countDown()
            }
        }
    }

    private fun solidPng(color: Int): ByteArray {
        val bitmap = android.graphics.Bitmap.createBitmap(80, 60, android.graphics.Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(color)
        return java.io.ByteArrayOutputStream().use {
            bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
            bitmap.recycle()
            it.toByteArray()
        }
    }

    @Test fun exploreOnlyLoadsTheSelectedFeedAndRefreshesOnce() {
        val feedRequests = AtomicInteger()
        LoopbackApi { _, path, _ ->
            when {
                path.startsWith("/search/repositories?") -> 200 to """{"total_count":1,"items":[{"id":8021,"name":"fixture","full_name":"loopback/fixture","owner":{"login":"loopback"},"description":"Visible recommendation"}]}"""
                path.contains("/received_events?") -> if (feedRequests.incrementAndGet() == 1) 200 to "[]" else {
                    200 to """[{"id":"explore-event","type":"WatchEvent","actor":{"login":"fresh-reader"},"repo":{"name":"loopback/fixture"}}]"""
                }
                else -> 404 to "{}"
            }
        }.use { server ->
            compose.runOnUiThread {
                Net.apiProxy = server.base
                Session.signIn("browse-loopback-fixture", User(login = fixtureLogin))
            }
            mount { ExploreScreen() }
            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("Visible recommendation").fetchSemanticsNodes().isNotEmpty()
            }
            assertFalse(server.requests.any { it.contains("/received_events?") })
            compose.onNodeWithText("换一批").performClick()
            compose.waitUntil(10_000) { server.requests.count { it.startsWith("GET /search/repositories?") } >= 2 }
            compose.onNodeWithText("动态").performClick()
            compose.waitUntil(10_000) { compose.onNodeWithText("关注一些开发者", substring = true).isDisplayed() }
            compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.ScrollToIndex)).performTouchInput { swipeDown() }
            compose.waitUntil(5_000) { compose.onNodeWithText("fresh-reader", substring = true).isDisplayed() }
            assertEquals(2, feedRequests.get())
            assertEquals(2, server.requests.count { it.startsWith("GET /search/repositories?") })
        }
    }

    @Test fun openingARepositoryReusesTheReadmeFetchedForItsPreview() {
        val root = "/repos/overview/project"
        LoopbackApi { _, path, _ ->
            when (path.substringBefore('?')) {
                root -> 200 to """{"name":"project","full_name":"overview/project","owner":{"login":"overview"}}"""
                "$root/readme" -> 200 to "<p>Already fetched</p>"
                "$root/languages" -> 200 to "{}"
                else -> 200 to "[]"
            }
        }.use { server ->
            compose.runOnUiThread { Net.apiProxy = server.base }
            val preview = kotlinx.coroutines.runBlocking { defaultReadmeHtml("overview", "project") }
            assertEquals("<p>Already fetched</p>", preview)
            compose.runOnUiThread { nav.push(Screen.Repo("overview", "project")) }
            mount { RepoScreen("overview", "project") }
            val list = compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.ScrollToIndex))
            compose.waitUntil(8_000) { "GET $root/languages" in server.requests }
            list.performScrollToIndex(4)
            compose.waitUntil(5_000) { compose.onNodeWithText("Already fetched").isDisplayed() }
            assertEquals(1, server.requests.count { it == "GET $root/readme" })
        }
    }

    @Test fun expiredMediaDoesNotBlockTheReadmeWhileItsLinksAreRenewed() {
        val root = "/repos/primed/media"
        val release = CountDownLatch(1)
        val requests = AtomicInteger()
        LoopbackApi { _, path, _ ->
            when {
                path == root -> 200 to """{"name":"media","full_name":"primed/media","owner":{"login":"primed"}}"""
                path == "$root/readme" && requests.incrementAndGet() == 1 ->
                    200 to """<p data-src="https://example.org/video?jwt=a.eyJleHAiOjF9.c">Readable immediately</p>"""
                path == "$root/readme" -> {
                    check(release.await(15, TimeUnit.SECONDS))
                    200 to "<p>Links renewed</p>"
                }
                path.startsWith("$root/pulls") -> 200 to "[]"
                else -> 404 to "{}"
            }
        }.use { server ->
            compose.runOnUiThread {
                Net.apiProxy = server.base
                nav.push(Screen.Repo("primed", "media"))
            }
            mount { RepoScreen("primed", "media") }
            try {
                compose.waitUntil(8_000) { requests.get() >= 2 }
                compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.ScrollToIndex)).performScrollToIndex(4)
                compose.waitUntil(5_000) { compose.onNodeWithText("Readable immediately").isDisplayed() }
                release.countDown()
                compose.waitUntil(5_000) { compose.onNodeWithText("Links renewed").isDisplayed() }
                assertEquals(2, requests.get())
            } finally {
                release.countDown()
            }
        }
    }

    @Test fun verifiedPreviewDisplaysWhileOfficialReadmeIsBlocked() {
        val root = "/repos/primed/manual"
        val response = CountDownLatch(1)
        val sha = "a".repeat(40)
        LoopbackApi { _, path, _ ->
            when {
                path == root -> 200 to """{"name":"manual","full_name":"primed/manual","visibility":"public","owner":{"login":"primed"}}"""
                path == "$root/readme" -> {
                    check(response.await(15, TimeUnit.SECONDS))
                    200 to "<p>Official rendering</p>"
                }
                path == "$root/contents/" -> 200 to """[{"name":"README.md","path":"README.md","size":24,"sha":"$sha"}]"""
                path.startsWith("$root/pulls") -> 200 to "[]"
                else -> 404 to "{}"
            }
        }.use { server ->
            compose.runOnUiThread {
                Net.apiProxy = server.base
                BrowseCache.slot<String>(repoGroup("primed", "manual"), browseKey("readme-preview", "main", sha))!!
                    .save("<p>Cached rendering</p>")
                nav.push(Screen.Repo("primed", "manual"))
            }
            mount { RepoScreen("primed", "manual") }
            try {
                val list = compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.ScrollToIndex))
                compose.waitUntil(8_000) { "GET $root/contents/" in server.requests }
                list.performScrollToIndex(4)
                compose.waitUntil(5_000) { compose.onNodeWithText("Cached rendering").isDisplayed() }
                response.countDown()
                compose.waitUntil(5_000) { compose.onNodeWithText("Official rendering").isDisplayed() }
                assertEquals(1, server.requests.count { it == "GET $root/readme" })
            } finally {
                response.countDown()
            }
        }
    }

    @Test fun idleRepoRowAndDirectoryPrepareContentBeforeNavigation() {
        val connectivity = compose.activity.getSystemService(android.net.ConnectivityManager::class.java)
        org.junit.Assume.assumeTrue(connectivity.activeNetwork != null && !connectivity.isActiveNetworkMetered)
        val root = "/repos/ready/sample"
        val html = "<p>Prepared before tapping</p>"
        val preview = Repo(name = "sample", owner = User(login = "ready"), defaultBranch = "main")
        val batches = AtomicInteger()
        LoopbackApi { _, path, body ->
            when {
                path == root -> 200 to """{"name":"sample","full_name":"ready/sample","owner":{"login":"ready"}}"""
                path == "$root/readme" -> 200 to html
                path == "$root/contents/" -> 200 to """[{"name":"src","path":"src","type":"dir","sha":"dir"}]"""
                path == "$root/contents/src" -> 200 to """[{"name":"App.kt","path":"src/App.kt","sha":"file"}]"""
                path == "/graphql" && "DirectoryCommits" in body -> {
                    batches.incrementAndGet()
                    200 to """{"data":{"repository":{"object":{"oid":"head","message":"Current head","f0":{"nodes":[{"oid":"dir","message":"Updated src"}]},"f1":{"nodes":[{"oid":"file","message":"Prepared commit"}]}}}}}"""
                }
                path.startsWith("$root/pulls") -> 200 to "[]"
                else -> 404 to "{}"
            }
        }.use { server ->
            compose.runOnUiThread {
                Net.apiProxy = server.base
                Session.signIn("previous-session", User(login = fixtureLogin))
                repeat(8) { RepoPrefetch.allowNetwork(compose.activity, directory = true) }
                assertFalse(RepoPrefetch.allowNetwork(compose.activity, directory = true))
                Session.signIn("browse-loopback-fixture", User(login = fixtureLogin))
            }
            mount {
                when (val screen = nav.top.screen) {
                    is Screen.Repo -> RepoScreen(screen.owner, screen.name)
                    is Screen.Files -> FilesScreen(screen.owner, screen.name, screen.path, screen.ref)
                    else -> RepoItem(preview)
                }
            }
            compose.waitUntil(8_000) {
                com.mobilegh.ui.components.HtmlParser.cached(html, "https://github.com/ready/sample/blob/main/README.md") != null
            }
            assertEquals(listOf("GET $root/readme"), server.requests)
            compose.onNodeWithText("sample", substring = true).performClick()
            compose.waitUntil(5_000) { batches.get() == 1 }
            compose.onNodeWithText("浏览代码").performClick()
            compose.waitUntil(8_000) { batches.get() == 2 }
            compose.waitForIdle()
            compose.onNodeWithText("src").performClick()
            compose.onNodeWithText("App.kt").assertIsDisplayed()
            compose.onNodeWithText("Prepared commit").assertIsDisplayed()
            assertEquals(1, server.requests.count { it == "GET $root/readme" })
            assertEquals(1, server.requests.count { it == "GET $root/contents/src" })
            assertEquals(2, batches.get())
        }
    }

    @Test fun coldDirectoryCentersProgressUntilFileAndCommitAreBothReady() {
        val release = CountDownLatch(1)
        val root = "/repos/ready/blocked"
        LoopbackApi { _, path, body ->
            when {
                path == root -> 200 to """{"name":"blocked","owner":{"login":"ready"}}"""
                path == "$root/contents/" -> 200 to """[{"name":"index.kt","path":"index.kt","sha":"a"}]"""
                path == "/graphql" && "DirectoryCommits" in body -> {
                    check(release.await(15, TimeUnit.SECONDS))
                    200 to """{"data":{"repository":{"object":{"oid":"head","message":"Current head","f1":{"nodes":[{"oid":"a","message":"Added index"}]}}}}}"""
                }
                else -> 404 to "{}"
            }
        }.use { server ->
            compose.runOnUiThread {
                Net.apiProxy = server.base
                Session.signIn("browse-loopback-fixture", User(login = fixtureLogin))
                nav.push(Screen.Files("ready", "blocked", "", null))
            }
            mount { FilesScreen("ready", "blocked", "", null) }
            try {
                compose.waitUntil(8_000) { "POST /graphql" in server.requests }
                compose.onNodeWithText("index.kt").assertDoesNotExist()
                val screen = compose.onRoot().fetchSemanticsNode().boundsInRoot
                val header = compose.onNodeWithText("ready/blocked").fetchSemanticsNode().boundsInRoot
                val spinner = compose.onNode(progress).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
                assertEquals(screen.center.x, spinner.center.x, 2f)
                assertEquals((screen.bottom + header.bottom) / 2, spinner.center.y, screen.height * 0.035f)
                release.countDown()
                compose.waitUntil(5_000) { compose.onNodeWithText("index.kt").isDisplayed() }
                compose.onNodeWithText("Current head").assertIsDisplayed()
                compose.onNodeWithText("Added index").assertIsDisplayed()
                compose.onNode(progress).assertDoesNotExist()
            } finally {
                release.countDown()
            }
        }
    }

    @Test fun nextDirectoryBatchWaitsForItsCommitRows() {
        val release = CountDownLatch(1)
        val root = "/repos/ready/paged"
        val batches = AtomicInteger()
        val files = (1..21).joinToString(",", "[", "]") { index ->
            val path = "file-${index.toString().padStart(2, '0')}.kt"
            """{"name":"$path","path":"$path","sha":"$index"}"""
        }
        LoopbackApi { _, path, body ->
            when {
                path == root -> 200 to """{"name":"paged","owner":{"login":"ready"}}"""
                path == "$root/contents/" -> 200 to files
                path == "/graphql" && "DirectoryCommits" in body -> {
                    val firstBatch = batches.incrementAndGet() == 1
                    if (!firstBatch) check(release.await(15, TimeUnit.SECONDS))
                    val fields = (if (firstBatch) 1..20 else 21..21).joinToString(",") { index ->
                        """"f${if (firstBatch) index else 0}":{"nodes":[{"oid":"$index","message":"Change $index"}]}"""
                    }
                    200 to """{"data":{"repository":{"object":{"oid":"head","message":"Current head",$fields}}}}"""
                }
                else -> 404 to "{}"
            }
        }.use { server ->
            compose.runOnUiThread {
                Net.apiProxy = server.base
                Session.signIn("browse-loopback-fixture", User(login = fixtureLogin))
                nav.push(Screen.Files("ready", "paged", "", null))
            }
            mount { FilesScreen("ready", "paged", "", null) }
            try {
                compose.waitUntil(8_000) { compose.onNodeWithText("file-01.kt").isDisplayed() }
                compose.onNodeWithText("Change 1").assertIsDisplayed()
                val list = compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.ScrollToIndex))
                list.performScrollToIndex(20)
                compose.waitUntil(5_000) { batches.get() == 2 }
                compose.onNodeWithText("Change 20").assertIsDisplayed()
                compose.onNodeWithText("file-21.kt").assertDoesNotExist()
                release.countDown()
                compose.waitUntil(5_000) { compose.onNodeWithText("file-21.kt").isDisplayed() }
                compose.onNodeWithText("Change 21").assertIsDisplayed()
                assertEquals(2, batches.get())
            } finally {
                release.countDown()
            }
        }
    }

    @Test fun unavailableCommitHistoryDoesNotLeaveDirectorySpinning() {
        val root = "/repos/ready/limited"
        LoopbackApi { _, path, _ ->
            when (path) {
                root -> 200 to """{"name":"limited","owner":{"login":"ready"}}"""
                "$root/contents/" -> 200 to """[{"name":"limited.kt","path":"limited.kt","sha":"a"}]"""
                else -> 403 to "{}"
            }
        }.use { server ->
            compose.runOnUiThread { Net.apiProxy = server.base; nav.push(Screen.Files("ready", "limited", "", null)) }
            mount { FilesScreen("ready", "limited", "", null) }
            compose.waitUntil(8_000) { compose.onNodeWithText("limited.kt").isDisplayed() }
            compose.onNodeWithText("暂时无法获取提交信息").assertIsDisplayed()
            compose.onNode(progress).assertDoesNotExist()
        }
    }

    @Test fun pulledDirectoryKeepsOnlyMatchingCommitsWhenHistoryFails() {
        val root = "/repos/ready/revisions"
        val revision = AtomicInteger()
        val release = CountDownLatch(1)
        LoopbackApi { _, path, _ ->
            when (path.substringBefore('?')) {
                root -> 200 to """{"name":"revisions","owner":{"login":"ready"}}"""
                "$root/contents/" -> 200 to """[{"name":"a.kt","path":"a.kt","sha":"a"},{"name":"b.kt","path":"b.kt","sha":"${revision.incrementAndGet()}"}]"""
                "$root/commits" -> {
                    if (revision.get() > 1) {
                        check(release.await(15, TimeUnit.SECONDS))
                        403 to "{}"
                    } else {
                        val message = path.substringAfter("path=", "head")
                        200 to """[{"sha":"abc","commit":{"message":"Original $message"}}]"""
                    }
                }
                else -> 404 to "{}"
            }
        }.use { server ->
            compose.runOnUiThread { Net.apiProxy = server.base; nav.push(Screen.Files("ready", "revisions", "", null)) }
            mount { FilesScreen("ready", "revisions", "", null) }
            try {
                compose.waitUntil(8_000) { compose.onNodeWithText("Original b.kt").isDisplayed() }
                compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.ScrollToIndex)).performTouchInput { swipeDown() }
                compose.waitUntil(5_000) { server.requests.count { "path=b.kt" in it } == 2 }
                compose.onNode(progress).assertIsDisplayed()
                compose.onNodeWithText("Original b.kt").assertIsDisplayed()
                release.countDown()
                compose.waitUntil(5_000) { compose.onNodeWithText("暂时无法获取提交信息").isDisplayed() }
                compose.onNodeWithText("Original a.kt").assertIsDisplayed()
                compose.onNodeWithText("Original b.kt").assertDoesNotExist()
                compose.onNode(progress).assertDoesNotExist()
            } finally {
                release.countDown()
            }
        }
    }

    @Test fun repositoryPrimesOneCommitBatchBeforeOpeningFiles() {
        val root = "/repos/primed/directory"
        val metadata = CountDownLatch(1)
        val refresh = CountDownLatch(1)
        val batches = AtomicInteger()
        LoopbackApi { method, path, body ->
            when {
                path == root -> {
                    check(metadata.await(15, TimeUnit.SECONDS))
                    200 to """{"name":"directory","full_name":"primed/directory","owner":{"login":"primed"}}"""
                }
                path == "$root/readme" -> 200 to "<p>Project</p>"
                path == "$root/contents/" -> 200 to """[{"name":"A","path":"A","sha":"a"},{"name":"B","path":"B","sha":"b"}]"""
                method == "POST" && path == "/graphql" && "DirectoryCommits" in body -> {
                    val number = batches.incrementAndGet()
                    if (number > 1) check(refresh.await(15, TimeUnit.SECONDS))
                    if (number == 3) return@LoopbackApi 200 to """{"data":{"repository":{"object":{"oid":"head","message":"Head 3","f1":{"nodes":[{"oid":"a","message":"First 3"}]},"f2":null}}}}"""
                    200 to """{"data":{"repository":{"object":{"oid":"head","message":"Head $number","f1":{"nodes":[{"oid":"a","message":"First $number"}]},"f2":{"nodes":[{"oid":"b","message":"Second $number"}]}}}}}"""
                }
                path.startsWith("$root/commits") -> 500 to "{}"
                path.startsWith("$root/pulls") -> 200 to "[]"
                else -> 404 to "{}"
            }
        }.use { server ->
            compose.runOnUiThread {
                Net.apiProxy = server.base
                Session.signIn("browse-loopback-fixture", User(login = fixtureLogin))
                nav.push(Screen.Repo("primed", "directory"))
            }
            mount {
                when (val screen = nav.top.screen) {
                    is Screen.Files -> FilesScreen("primed", "directory", "", screen.ref)
                    else -> RepoScreen("primed", "directory")
                }
            }
            try {
                compose.waitUntil(10_000) { batches.get() == 1 }
                metadata.countDown()
                compose.waitUntil(5_000) { compose.onNodeWithText("浏览代码").isDisplayed() }
                compose.onNodeWithText("浏览代码").performClick()
                compose.onNodeWithText("Head 1").assertIsDisplayed()
                compose.onNodeWithText("First 1").assertIsDisplayed()
                compose.onNodeWithText("Second 1").assertIsDisplayed()
                assertEquals(1, server.requests.count { it == "GET $root/contents/" })
                assertEquals(1, batches.get())
                compose.onNodeWithContentDescription("更多").performClick()
                compose.onNodeWithText("刷新").performClick()
                compose.waitUntil(5_000) { batches.get() == 2 }
                compose.onNodeWithText("First 1").assertIsDisplayed()
                compose.onNodeWithText("Second 1").assertIsDisplayed()
                refresh.countDown()
                compose.waitUntil(5_000) { compose.onNodeWithText("First 2").isDisplayed() }
                compose.onNodeWithText("Second 2").assertIsDisplayed()
                assertFalse(server.requests.any { it.startsWith("GET $root/commits") })
                compose.onNodeWithContentDescription("更多").performClick()
                compose.onNodeWithText("刷新").performClick()
                compose.waitUntil(5_000) { compose.onNodeWithText("First 3").isDisplayed() }
                compose.onNodeWithText("Second 2").assertIsDisplayed()
                val fallback = server.requests.filter { it.startsWith("GET $root/commits") }
                assertTrue(fallback.single().endsWith("&path=B"))
            } finally {
                metadata.countDown()
                refresh.countDown()
            }
        }
    }

    @Test fun reopenedDirectoryIncludesCommitRowsWhileMenuRefreshIsBlocked() {
        val directory = Screen.Files("cached", "repository", "", "main")
        val release = CountDownLatch(1)
        val commits = CountDownLatch(1)
        val requests = AtomicInteger()
        LoopbackApi { _, path, _ ->
            when (path.substringBefore('?')) {
                "/repos/cached/repository" -> 200 to """{"name":"repository","owner":{"login":"cached"}}"""
                "/repos/cached/repository/contents/" -> {
                    val filename = if (requests.incrementAndGet() == 1) "before.txt" else {
                        check(release.await(15, TimeUnit.SECONDS))
                        "after.txt"
                    }
                    200 to """[{"type":"file","name":"$filename","path":"$filename","sha":"abc"}]"""
                }
                "/repos/cached/repository/commits" -> {
                    val message = when {
                        "path=after.txt" in path -> {
                            check(commits.await(15, TimeUnit.SECONDS))
                            "After commit"
                        }
                        "path=" in path -> "File commit"
                        else -> "Folder commit"
                    }
                    200 to """[{"sha":"abc","commit":{"message":"$message"}}]"""
                }
                else -> 404 to "{}"
            }
        }.use { server ->
            compose.runOnUiThread { Net.apiProxy = server.base; nav.push(directory) }
            mount { if (nav.top.screen == directory) FilesScreen("cached", "repository", "", "main") }
            try {
                compose.waitUntil(10_000) { compose.onNodeWithText("File commit").isDisplayed() && compose.onNodeWithText("Folder commit").isDisplayed() }
                val before = server.requests.toList()
                compose.runOnIdle { nav.pop() }
                compose.waitForIdle()
                compose.runOnIdle { nav.push(directory) }
                compose.onNodeWithText("before.txt").assertIsDisplayed()
                compose.onNodeWithText("Folder commit").assertIsDisplayed()
                compose.onNodeWithText("File commit").assertIsDisplayed()
                assertEquals(before, server.requests)
                compose.onNodeWithContentDescription("更多").performClick()
                compose.onNodeWithText("刷新").performClick()
                compose.waitUntil(5_000) { requests.get() == 2 }
                compose.onNode(progress).assertDoesNotExist()
                compose.onNodeWithText("before.txt").assertIsDisplayed()
                compose.onNodeWithText("File commit").assertIsDisplayed()
                release.countDown()
                compose.waitUntil(5_000) { server.requests.any { "path=after.txt" in it } }
                compose.onNodeWithText("before.txt").assertIsDisplayed()
                compose.onNodeWithText("File commit").assertIsDisplayed()
                compose.onNodeWithText("after.txt").assertDoesNotExist()
                compose.onNode(progress).assertDoesNotExist()
                commits.countDown()
                compose.waitUntil(5_000) { compose.onNodeWithText("after.txt").isDisplayed() }
                compose.onNodeWithText("After commit").assertIsDisplayed()
                compose.onNodeWithText("before.txt").assertDoesNotExist()
            } finally {
                release.countDown()
                commits.countDown()
            }
        }
    }

    @Test fun reopeningSourceAfterDroppingMemoryUsesTheCorrectBranch() {
        val main = Screen.FileView("cached", "source", "Version.kt", "main")
        val dev = main.copy(ref = "dev")
        val file = "/repos/cached/source/contents/Version.kt"
        LoopbackApi { _, path, _ ->
            when (path) {
                "/repos/cached/source" -> 200 to """{"name":"source","private":true,"owner":{"login":"cached"}}"""
                "$file?ref=main" -> 200 to "val version = 123"
                "$file?ref=dev" -> 200 to "val version = 456"
                else -> 404 to "{}"
            }
        }.use { server ->
            compose.runOnUiThread { Net.apiProxy = server.base; nav.push(main) }
            mount {
                val current = nav.top.screen as? Screen.FileView
                if (current != null) FileViewScreen(current.owner, current.name, current.path, current.ref)
            }
            compose.waitUntil(10_000) { compose.onNodeWithText("val version = 123").isDisplayed() }
            for (screen in listOf(dev, main)) {
                compose.runOnIdle { nav.pop() }
                compose.waitForIdle()
                BrowseCache.dropMemory()
                compose.runOnIdle { nav.push(screen) }
                val version = if (screen == main) 123 else 456
                compose.waitUntil(10_000) { compose.onNodeWithText("val version = $version").isDisplayed() }
            }
            assertEquals(1, server.requests.count { it == "GET $file?ref=main" })
            assertEquals(1, server.requests.count { it == "GET $file?ref=dev" })
        }
    }

    @Test fun starPickerAllowsEarlyTapsAndClosingWhileSavingWithoutReloading() {
        val membership = CountDownLatch(1)
        val save = CountDownLatch(1)
        val visible = mutableStateOf(true)
        val repo = Repo(953, "mobilegh", "sheep-programmer/mobilegh", User(login = "sheep-programmer"))
        val names = listOf("Android", "开发工具", "界面设计", "开源项目", "稍后阅读", "Kotlin")
        val nodes = names.mapIndexed { index, title ->
            """{"id":"L$index","name":"$title","slug":"list-$index","isPrivate":${index == 3},"user":{"login":"$fixtureLogin"},"items":{"totalCount":${index * 5 + 2}}}"""
        }
        val viewer = """{"login":"$fixtureLogin"}"""
        LoopbackApi { _, path, body ->
            when {
                path != "/graphql" -> 404 to "{}"
                "MobileGHLists(" in body -> 200 to """{"data":{"viewer":$viewer,"user":{"lists":{"totalCount":${nodes.size},"pageInfo":{"hasNextPage":false},"nodes":[${nodes.joinToString()}]}}}}"""
                "MobileGHRepositoryLists" in body -> {
                    check(membership.await(20, TimeUnit.SECONDS))
                    200 to """{"data":{"viewer":$viewer,"repository":{"id":"R1","viewerHasStarred":true,"lists":{"nodes":[${nodes[2]}]}}}}"""
                }
                "MobileGHSetListMemberships" in body -> {
                    check(save.await(20, TimeUnit.SECONDS))
                    200 to """{"data":{"updateUserListsForItem":{"user":$viewer,"item":{"id":"R1"},"lists":[{"id":"L0"},{"id":"L2"}]}}}"""
                }
                else -> 404 to "{}"
            }
        }.use { server ->
            compose.runOnUiThread {
                Net.apiProxy = server.base
                Session.signIn("browse-loopback-fixture", User(login = fixtureLogin))
                nav.push(Screen.Repo(repo.owner.login, repo.name))
            }
            mount { if (visible.value) AddToStarListsDialog(repo) { visible.value = false } }
            try {
                compose.waitUntil(8_000) { compose.onNodeWithText("界面设计").isDisplayed() }
                val first = compose.onNodeWithText("Android")
                val top = first.getUnclippedBoundsInRoot().top
                first.assertIsOff().performClick().assertIsOn()
                compose.onNodeWithText("正在同步当前仓库归属…").assertDoesNotExist()
                membership.countDown()
                compose.waitUntil(8_000) { server.requestBodies.any { "MobileGHSetListMemberships" in it } }
                compose.onNodeWithText("界面设计").assertIsOn()
                assertEquals(top, first.getUnclippedBoundsInRoot().top)
                compose.onNodeWithContentDescription("关闭").performClick()
                compose.runOnIdle { assertFalse(visible.value) }
                compose.runOnIdle { visible.value = true }
                compose.waitUntil(5_000) { first.isDisplayed() }
                first.assertIsOn()
                compose.onNodeWithContentDescription("保存中…").assertIsDisplayed()
                save.countDown()
                compose.waitUntil(8_000) { !compose.onNodeWithContentDescription("保存中…").isDisplayed() }
                first.assertIsOn()
                compose.onNodeWithText("界面设计").assertIsOn()
                compose.onNodeWithContentDescription("关闭").performClick()
                compose.waitForIdle()
                compose.runOnIdle { visible.value = true }
                compose.waitUntil(5_000) { first.isDisplayed() }
                first.assertIsOn()
                compose.onNodeWithText("界面设计").assertIsOn()
                assertEquals(1, server.requestBodies.count { "MobileGHLists(" in it })
                assertEquals(1, server.requestBodies.count { "MobileGHRepositoryLists" in it })
                assertEquals(1, server.requestBodies.count { "MobileGHSetListMemberships" in it })
            } finally {
                membership.countDown()
                save.countDown()
            }
        }
    }

    @Test fun starPickerChecksForALostWriteResponseBeforeRetrying() {
        val saved = AtomicInteger()
        val repo = Repo(954, "tools", "mona/tools", User(login = "mona"))
        val viewer = """{"login":"$fixtureLogin"}"""
        val node = """{"id":"L0","name":"Android","slug":"android","isPrivate":false,"user":$viewer,"items":{"totalCount":2}}"""
        LoopbackApi { _, path, body ->
            when {
                path != "/graphql" -> 404 to "{}"
                "MobileGHLists(" in body -> 200 to """{"data":{"viewer":$viewer,"user":{"lists":{"totalCount":1,"pageInfo":{"hasNextPage":false},"nodes":[$node]}}}}"""
                "MobileGHRepositoryLists" in body -> {
                    val joined = if (saved.get() == 0) "" else node
                    200 to """{"data":{"viewer":$viewer,"repository":{"id":"R2","viewerHasStarred":true,"lists":{"nodes":[$joined]}}}}"""
                }
                "MobileGHSetListMemberships" in body -> {
                    saved.incrementAndGet()
                    200 to """{"errors":[{"message":"Missing confirmation"}]}"""
                }
                else -> 404 to "{}"
            }
        }.use { server ->
            compose.runOnUiThread {
                Net.apiProxy = server.base
                Session.signIn("browse-loopback-fixture", User(login = fixtureLogin))
                nav.push(Screen.Repo(repo.owner.login, repo.name))
            }
            mount { AddToStarListsDialog(repo) {} }
            val row = compose.onNodeWithText("Android")
            compose.waitUntil(8_000) { row.isDisplayed() }
            row.performClick()
            val retry = compose.onNodeWithText("重试")
            compose.waitUntil(8_000) { retry.isDisplayed() }
            row.assertIsOff()
            retry.performClick()
            compose.waitUntil(8_000) { !compose.onNodeWithContentDescription("保存中…").isDisplayed() }
            row.assertIsOn()
            retry.assertDoesNotExist()
            assertEquals(1, saved.get())
        }
    }

    @Test fun commitHistoryStartsWithGraphAndKeepsItsPageWhenSwitchingViews() {
        val root = "/repos/history/graph"
        val history = Screen.Commits("history", "graph", "main")
        val otherTags = (1..99).joinToString { """{"name":"other-$it","commit":{"sha":"unrelated-$it"}}""" }
        LoopbackApi { _, path, _ ->
            when (path.substringBefore('?')) {
                "$root/branches" -> 200 to """[{"name":"main","commit":{"sha":"abcdef0"}},{"name":"topic","commit":{"sha":"1234567"}}]"""
                "$root/tags" -> 200 to if ("&page=2" in path) {
                    """[{"name":"v1.0","commit":{"sha":"1122334"}}]"""
                } else """[{"name":"v1.1.0-rc.2","commit":{"sha":"abcdef0"}},$otherTags]"""
                "$root/commits" -> 200 to if ("sha=topic" in path) {
                    """[{"sha":"1234567","commit":{"message":"Topic only"}}]"""
                } else """[
                    {"sha":"abcdef0","commit":{"message":"Merge topic","author":{"name":"mona","date":"2026-12-14T01:00:00Z"}},"parents":[{"sha":"ffe1207"},{"sha":"1234567"}]},
                    {"sha":"1234567","commit":{"message":"Sample change","author":{"name":"octocat","date":"2026-12-13T01:00:00Z"}},"parents":[{"sha":"1122334"}]},
                    {"sha":"ffe1207","commit":{"message":"Keep repository details visible while updating the cached README","author":{"name":"mona","date":"2026-12-13T00:00:00Z"}},"parents":[{"sha":"1122334"}]},
                    {"sha":"1122334","commit":{"message":"Initial commit","author":{"name":"mona","date":"2026-12-12T01:00:00Z"}}}
                ]"""
                else -> 404 to "{}"
            }
        }.use { server ->
            compose.runOnUiThread { Net.apiProxy = server.base; nav.push(history) }
            mount { if (nav.top.screen == history) CommitsScreen("history", "graph", "main", null) }
            compose.waitUntil(8_000) { compose.onNodeWithText("v1.0").isDisplayed() }
            compose.onNodeWithText("树图").assertIsSelected()
            compose.onNodeWithText("topic").assertIsDisplayed()
            fun assertTagPlacement() {
                val title = compose.onNodeWithText("Initial commit", useUnmergedTree = true).getUnclippedBoundsInRoot()
                val tag = compose.onNodeWithText("v1.0", useUnmergedTree = true).assertIsDisplayed().getUnclippedBoundsInRoot()
                val sha = compose.onNodeWithText("1122334", useUnmergedTree = true).getUnclippedBoundsInRoot()
                assertTrue(tag.top >= title.bottom && tag.left > sha.right)
                val release = compose.onNodeWithText("v1.1.0-rc.2", useUnmergedTree = true).assertIsDisplayed().getUnclippedBoundsInRoot()
                assertEquals(tag.right, release.right)
            }
            assertTagPlacement()
            compose.onNodeWithText("列表").performClick().assertIsSelected()
            assertTagPlacement()
            compose.onNodeWithText("Sample change").assertIsDisplayed()
            compose.onNodeWithText("树图").performClick()
            compose.onNodeWithText("Sample change").performClick()
            compose.runOnIdle {
                assertEquals(Screen.CommitDetail("history", "graph", "1234567"), nav.top.screen)
                nav.pop()
            }
            assertEquals(1, server.requests.count { it.startsWith("GET $root/commits?") })
            assertEquals(2, server.requests.count { it.startsWith("GET $root/tags?") })
            compose.onAllNodesWithText("main").onFirst().performClick()
            compose.onAllNodesWithText("topic").onLast().performClick()
            compose.waitUntil(5_000) { compose.onNodeWithText("Topic only").isDisplayed() }
            assertEquals(2, server.requests.count { it.startsWith("GET $root/commits?") })
        }
    }

    @Test fun organizationFilterFindsLongLoginsAndResetsWithoutLosingTheTab() {
        val longName = "mobile-development-organization-example"
        LoopbackApi { _, path, _ ->
            when (path.substringBefore('?')) {
                "/user/orgs" -> 200 to """[{"login":"android"},{"login":"kotlin"},{"login":"compose"},{"login":"$longName"}]"""
                "/orgs/$longName/repos" -> 200 to """[{"id":7,"name":"design","full_name":"$longName/design","owner":{"login":"$longName"},"description":"Design tools"}]"""
                "/orgs/compose/repos" -> 200 to """[{"id":8,"name":"samples","full_name":"compose/samples","owner":{"login":"compose"},"description":"Compose samples"}]"""
                else -> 200 to "[]"
            }
        }.use { server ->
            compose.runOnUiThread {
                Net.apiProxy = server.base
                Session.signIn("browse-loopback-fixture", User(login = fixtureLogin))
                nav.select(Tab.Repos)
            }
            mount { ReposTab() }
            compose.onNodeWithText("组织").performClick()
            compose.waitUntil(10_000) { compose.onNodeWithText("Design tools").isDisplayed() }
            compose.onNodeWithContentDescription("筛选").performClick()
            val forkSwitch = compose.onNode(hasText("隐藏 Fork") and SemanticsMatcher.keyIsDefined(SemanticsProperties.ToggleableState))
            forkSwitch.assertIsDisplayed()
            compose.onNodeWithText("全部组织").assertIsDisplayed().performClick()
            compose.onNodeWithContentDescription("搜索组织").performTextInput("DEVELOPMENT")
            compose.onNode(hasText(longName) and SemanticsMatcher.expectValue(SemanticsProperties.Selected, false)).performClick()
            compose.onNodeWithText("最近推送").performClick()
            compose.onNodeWithText("名称").performClick()
            compose.onNodeWithText("正序").assertIsSelected()
            forkSwitch.performClick().assertIsOn()
            compose.onNodeWithText("完成").performClick()
            compose.waitUntil(10_000) { compose.onNodeWithText("Design tools").isDisplayed() }
            compose.onNodeWithText("Compose samples").assertDoesNotExist()
            compose.onNodeWithContentDescription("筛选，已选 3 项").performClick()
            compose.onNodeWithText("重置").performClick()
            forkSwitch.assertIsOff()
            compose.onNodeWithText("全部组织").assertIsDisplayed()
            compose.onNodeWithText("完成").performClick()
            compose.onNode(hasText("组织") and SemanticsMatcher.expectValue(SemanticsProperties.Selected, true)).assertIsDisplayed()
            compose.waitUntil(10_000) { compose.onNodeWithText("Compose samples").isDisplayed() }
        }
    }

    @Test fun unavailableShortcutsStayDisabledAndCodeSearchStaysInTheRepository() {
        val repository = "/repos/mobile/tools"
        LoopbackApi { _, path, _ ->
            when (path.substringBefore('?')) {
                repository -> 200 to """{"id":71,"name":"tools","full_name":"mobile/tools","owner":{"login":"mobile"},"has_wiki":false,"has_issues":false,"has_projects":false,"permissions":{"pull":true,"push":false}}"""
                "$repository/languages" -> 200 to "{}"
                "$repository/readme" -> 200 to "<p>Tools</p>"
                else -> 200 to "[]"
            }
        }.use { server ->
            compose.runOnUiThread { Net.apiProxy = server.base; nav.push(Screen.Repo("mobile", "tools")) }
            mount { RepoScreen("mobile", "tools") }
            compose.waitUntil(10_000) { "GET $repository/languages" in server.requests }
            compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.ScrollToIndex)).performScrollToIndex(2)
            compose.onNodeWithText("Wiki").assertIsNotEnabled()
            compose.onNodeWithText("Issues").assertIsNotEnabled()
            compose.onNodeWithText("安全告警").assertIsNotEnabled()
            compose.onNodeWithText("搜索代码").performClick()
            compose.runOnIdle { assertEquals(Screen.CodeSearch("mobile", "tools"), nav.top.screen) }
        }
    }

    @Test fun fileFinderShowsShortcutsUntilTheUserTypes() {
        val hash = "b".repeat(40)
        LoopbackApi { _, path, _ ->
            when (path.substringBefore('?')) {
                "/repos/mobile/tools/commits/docs" -> 200 to """{"sha":"$hash","commit":{"tree":{"sha":"$hash"}}}"""
                "/repos/mobile/tools/git/trees/$hash" -> 200 to """{"tree":[{"path":"docs/guide.md","type":"blob","sha":"$hash"}]}"""
                else -> 404 to "{}"
            }
        }.use { server ->
            compose.runOnUiThread { Net.apiProxy = server.base }
            mount { FileFinderScreen("mobile", "tools", "docs") }
            compose.onNodeWithText("快速查找").assertIsDisplayed()
            compose.onNodeWithText("guide.md").assertDoesNotExist()
            assertTrue(server.requests.isEmpty())
            compose.onNodeWithContentDescription("输入文件名或路径").performTextInput("guide")
            compose.waitUntil(10_000) { compose.onNodeWithText("guide.md", substring = true).isDisplayed() }
            compose.onNodeWithContentDescription("清除输入").performClick()
            compose.onNodeWithText("快速查找").assertIsDisplayed()
            assertFalse("GET /repos/mobile/tools" in server.requests)
        }
    }

    @Test fun contributionDetailsShowWeeklyTotalsAndAllowCustomDates() {
        val utc = java.time.ZoneOffset.UTC
        val firstWeek = com.mobilegh.data.ContributionStats.weekStart(java.time.LocalDate.now(utc)).minusWeeks(12)
        val weeks = (0L..11).joinToString(",") { offset ->
            val count = (offset * 13 + 8) % 25
            val timestamp = firstWeek.plusWeeks(offset).atStartOfDay(utc).toEpochSecond()
            """{"w":$timestamp,"a":${12 * count},"d":${4 * count},"c":$count}"""
        }
        LoopbackApi { _, path, _ ->
            when {
                path.endsWith("/stats/contributors") -> 200 to """[{"author":{"login":"mona","id":1},"total":154,"weeks":[$weeks]}]"""
                path.contains("/contributors?") -> 200 to """[{"login":"mona","id":1,"contributions":154}]"""
                else -> 404 to "{}"
            }
        }.use { server ->
            compose.runOnUiThread { Net.apiProxy = server.base }
            mount { ContributorsScreen("octocat", "design-tools") }
            compose.waitUntil(15_000) { compose.onNodeWithText("自定义").isDisplayed() }
            compose.onAllNodesWithText("最近 12 周共提交 154 次", substring = true).onFirst().assertIsDisplayed()
            compose.onNodeWithText("自定义").performClick()
            compose.onNodeWithContentDescription("开始日期（UTC）").assertIsDisplayed()
            compose.onNodeWithContentDescription("结束日期（UTC，含当天）").assertIsDisplayed()
            assertEquals(1, server.requests.count { it.endsWith("/stats/contributors") })
        }
    }

    @Test fun exactLookupInAnOversizedRepositorySurvivesPartialLoginMatches() {
        LoopbackApi { _, path, _ ->
            when {
                path.contains("/contributors?") -> 403 to """{"message":"The history or contributor list is too large"}"""
                path.contains("/commits?author=mona&per_page=1") -> 200 to """[{"sha":"older"}]"""
                path.contains("/commits?author=") -> 200 to "[]"
                path.contains("/commits?") -> 200 to """[{"sha":"latest","author":{"id":1,"login":"monalisa"}}]"""
                else -> 404 to "{}"
            }
        }.use { server ->
            compose.runOnUiThread { Net.apiProxy = server.base }
            mount { ContributorsScreen("octocat", "large") }
            compose.waitUntil(10_000) { compose.onNodeWithText("monalisa").isDisplayed() }
            compose.onNodeWithText("搜索登录名或姓名").performTextInput("@Mona")
            compose.onNodeWithText("monalisa").assertExists()
            assertFalse(server.requests.any { it.contains("author=") })
            compose.onNodeWithText("在整个仓库中查找 @mona").performClick()
            compose.waitUntil(10_000) { compose.onNodeWithText("默认分支共 1 次提交").isDisplayed() }
        }
    }

    @Test fun organizationActivityKeepsMissingIdsAndRemembersItsOwnScrollPosition() {
        val rows = (1..24).joinToString(",", "[", "]") { number ->
            """{"type":"WatchEvent","actor":{"login":"reader"},"repo":{"name":"tools/event-$number"}}"""
        }
        LoopbackApi { _, path, _ ->
            when (path.substringBefore('?')) {
                "/user/orgs" -> 200 to """[{"login":"tools"}]"""
                "/users/$fixtureLogin/events/orgs/tools" -> 200 to rows
                "/orgs/tools/repos" -> 200 to """[{"id":7,"name":"project","full_name":"tools/project","owner":{"login":"tools"},"description":"First repository"}]"""
                else -> 200 to "[]"
            }
        }.use { server ->
            compose.runOnUiThread {
                Net.apiProxy = server.base
                Session.signIn("browse-loopback-fixture", User(login = fixtureLogin))
                nav.select(Tab.Repos)
            }
            mount { ReposTab() }
            compose.onNodeWithText("全部").performClick()
            compose.onNodeWithText("组织").performClick()
            val repository = compose.onNodeWithText("First repository")
            compose.waitUntil(10_000) { repository.isDisplayed() }
            compose.onNodeWithText("动态").performClick()
            val first = compose.onNodeWithText("tools/event-1")
            compose.waitUntil(10_000) { first.isDisplayed() }
            compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.ScrollToIndex)).performScrollToIndex(12)
            val twelfth = compose.onNodeWithText("tools/event-12")
            twelfth.assertIsDisplayed()
            compose.onNode(hasText("仓库") and hasClickAction()).performClick().assertIsSelected()
            repository.assertIsDisplayed()
            compose.onNodeWithText("动态").performClick()
            twelfth.assertIsDisplayed()
            compose.runOnIdle { nav.select(Tab.Repos) }
            compose.waitUntil(10_000) { first.isDisplayed() }
        }
    }

    @Test fun tappingRepositoriesAgainRefreshesWithoutClearingTheList() {
        val reads = AtomicInteger()
        val release = CountDownLatch(1)
        LoopbackApi { _, path, _ ->
            if (path.startsWith("/user/repos?") && "direction=desc" in path) {
                val visit = reads.incrementAndGet()
                if (visit == 2) check(release.await(15, TimeUnit.SECONDS))
                200 to """[{"id":86,"name":"widget","full_name":"demo/widget","owner":{"login":"demo"},"description":"Version $visit"}]"""
            } else 200 to "[]"
        }.use { server ->
            compose.runOnUiThread { Net.apiProxy = server.base; nav.select(Tab.Repos) }
            mount { if (nav.tab == Tab.Repos) ReposTab() }
            try {
                compose.waitUntil(15_000) { compose.onNodeWithText("Version 1").isDisplayed() }
                assertEquals(1, reads.get())
                assertFalse(server.requests.any { it.startsWith("GET /user/orgs?") })
                compose.runOnIdle { nav.select(Tab.Repos) }
                compose.waitUntil(8_000) { reads.get() == 2 }
                compose.onNodeWithText("Version 1").assertIsDisplayed()
                compose.onNode(progress).assertDoesNotExist()
                release.countDown()
                compose.waitUntil(5_000) { compose.onNodeWithText("Version 2").isDisplayed() }
                compose.runOnIdle { nav.select(Tab.Home) }
                compose.waitForIdle()
                compose.runOnIdle { nav.select(Tab.Repos) }
                compose.waitUntil(5_000) { compose.onNodeWithText("Version 3").isDisplayed() }
                assertEquals(3, reads.get())
            } finally {
                release.countDown()
            }
        }
    }

    @Test fun reopeningRepositoryShowsCachedReadmeAndMetadataWhileBothRefresh() {
        val repository = Screen.Repo("cached", "docs")
        val metadata = AtomicInteger()
        val documents = AtomicInteger()
        val release = CountDownLatch(1)
        fun revision(counter: AtomicInteger): Int {
            val number = counter.incrementAndGet()
            if (number == 2) check(release.await(15, TimeUnit.SECONDS))
            return number
        }
        LoopbackApi { _, path, _ ->
            when (path.substringBefore('?')) {
                "/repos/cached/docs" -> 200 to """{"id":7243,"name":"docs","description":"Description ${revision(metadata)}","owner":{"login":"cached"}}"""
                "/repos/cached/docs/readme" -> 200 to "<p>Document ${revision(documents)}</p>"
                "/repos/cached/docs/languages" -> 200 to "{}"
                else -> 200 to "[]"
            }
        }.use { server ->
            compose.runOnUiThread { Net.apiProxy = server.base; nav.push(repository) }
            mount { if (nav.top.screen == repository) RepoScreen("cached", "docs") }
            val list = compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.ScrollToIndex))
            fun assertContent(number: Int) {
                list.performScrollToIndex(0)
                compose.waitUntil(5_000) { compose.onNodeWithText("Description $number").isDisplayed() }
                list.performScrollToIndex(4)
                compose.waitUntil(5_000) { compose.onNodeWithText("Document $number").isDisplayed() }
            }
            try {
                compose.waitUntil(10_000) { "GET /repos/cached/docs/languages" in server.requests }
                assertContent(1)
                compose.runOnIdle { nav.pop() }
                compose.waitForIdle()
                compose.runOnIdle { nav.push(repository) }
                compose.waitUntil(5_000) { metadata.get() == 2 && documents.get() == 2 }
                assertContent(1)
                compose.onNode(progress).assertDoesNotExist()
                release.countDown()
                assertContent(2)
                compose.runOnIdle { nav.push(Screen.Commits("cached", "docs", null)) }
                compose.waitForIdle()
                compose.runOnIdle { nav.pop() }
                assertContent(3)
                assertEquals(3, metadata.get())
                assertEquals(3, documents.get())
            } finally {
                release.countDown()
            }
        }
    }

    @Test fun discussionFiltersAndMetadataStaySeparate() {
        val list = Screen.Discussions("fixture", "discussion-metadata")
        val category = """{"id":"cat","name":"Q&A","emoji":"","isAnswerable":true}"""
        fun discussion(number: Int, title: String, author: String, closed: Boolean) = """{
            "id":"thread-$number","number":$number,"title":"$title","category":$category,
            "url":"https://github.com/${list.owner}/${list.name}/discussions/$number",
            "author":{"login":"$author"},"updatedAt":"2026-01-01T00:00:00Z","closed":$closed,"locked":false,
            "isAnswered":true,"upvoteCount":1,"comments":{"totalCount":2}
        }"""
        val nodes = listOf(
            discussion(7, "Usage · examples", "octo", closed = true),
            discussion(8, "Another question", "mona", closed = false),
        )
        fun page(items: List<String>) = """{"nodes":[${items.joinToString()}],"totalCount":${items.size},"pageInfo":{"hasNextPage":false,"endCursor":null}}"""
        LoopbackApi { _, _, body ->
            val fields = when {
                "DiscussionCategories" in body -> """"discussionCategories":${page(listOf(category))}"""
                "RepositoryDiscussionList" in body -> """"discussions":${page(nodes)}"""
                else -> """"id":"repo","hasDiscussionsEnabled":true,"isArchived":false"""
            }
            200 to """{"data":{"repository":{$fields}}}"""
        }.use { server ->
            compose.runOnUiThread { Net.apiProxy = server.base; nav.push(list) }
            mount { DiscussionsScreen(list.owner, list.name) }
            compose.waitUntil(10_000) { compose.onNodeWithText("共 2 条").isDisplayed() }
            compose.onNodeWithContentDescription("搜索已加载讨论").performTextInput("octo #7")
            compose.onNodeWithText("匹配 1/2").assertIsDisplayed()
            compose.onNodeWithText("#8").assertDoesNotExist()
            compose.onNodeWithText("#7").assertIsDisplayed()
            compose.onNodeWithText("octo").assertIsDisplayed()
            compose.onNodeWithText("已关闭").assertIsDisplayed()
            compose.onNodeWithText("Usage · examples").assertIsDisplayed()
            assertEquals(1, compose.onAllNodesWithText(" · ", substring = true, useUnmergedTree = true).fetchSemanticsNodes().size)
        }
    }

    @Test fun discussionListAndThreadCanReopenWithoutAnotherGraphqlRequest() {
        val list = Screen.Discussions("cached", "questions")
        val category = """{"id":"cat","name":"Questions","emoji":"","isAnswerable":true}"""
        val repository = """"id":"repo","hasDiscussionsEnabled":true,"isArchived":false"""
        val comment = """{"id":"comment","url":"https://github.com/cached/questions/discussions/7","bodyHTML":"<p>Stored answer</p>","isAnswer":false,"isMinimized":false}"""
        fun page(node: String) = """{"nodes":[$node],"totalCount":1,"pageInfo":{"hasNextPage":false,"endCursor":null}}"""
        val discussion = """{"id":"thread","number":7,"title":"Cached question","url":"https://github.com/cached/questions/discussions/7","category":$category,"locked":false,"closed":false,"upvoteCount":0,"bodyHTML":"<p>Stored body</p>","comments":${page(comment)}}"""
        LoopbackApi { _, _, body ->
            val fields = when {
                "DiscussionCategories" in body -> """"discussionCategories":${page(category)}"""
                "RepositoryDiscussionList" in body -> """"discussions":${page(discussion)}"""
                "RepositoryDiscussionDetail" in body -> """$repository,"discussion":$discussion"""
                else -> repository
            }
            200 to """{"data":{"repository":{$fields}}}"""
        }.use { server ->
            compose.runOnUiThread { Net.apiProxy = server.base; nav.push(list) }
            mount {
                when (val screen = nav.top.screen) {
                    is Screen.Discussions -> DiscussionsScreen(screen.owner, screen.name)
                    is Screen.DiscussionDetail -> DiscussionDetailScreen(screen.owner, screen.name, screen.number)
                    else -> Unit
                }
            }
            repeat(3) { visit ->
                if (visit > 0) {
                    compose.runOnIdle { nav.pop() }
                    compose.waitForIdle()
                    if (visit == 2) BrowseCache.dropMemory()
                    compose.runOnIdle { nav.push(list) }
                }
                compose.waitUntil(10_000) { compose.onNodeWithText("Cached question").isDisplayed() }
                compose.onNodeWithText("Cached question").performClick()
                compose.waitUntil(10_000) { compose.onNodeWithText("Stored answer").isDisplayed() }
                compose.onNodeWithText("Stored body").assertIsDisplayed()
                compose.runOnIdle { nav.pop() }
                compose.onNodeWithText("Cached question").assertIsDisplayed()
            }
            assertEquals(4, server.requests.count { it == "POST /graphql" })
        }
    }

    @Test fun issueCommentsRestoreAllPagesWithoutFetchingAgain() {
        val page = Screen.IssueDetail("cached", "issues", 3, false)
        val path = "/repos/cached/issues/issues/3"
        fun comments(numbers: IntRange) = numbers.joinToString(",", "[", "]") { number ->
            """{"id":$number,"body":"Comment $number","body_html":"<p>Comment $number</p>"}"""
        }
        LoopbackApi { _, target, _ ->
            when {
                target == path -> 200 to """{"id":23,"number":3,"title":"Stored issue","state":"open","body_html":"<p>Stored description</p>"}"""
                target.startsWith("$path/comments?") -> 200 to if (target.endsWith("&page=1")) comments(1..100) else comments(101..101)
                target == "/repos/cached/issues" -> 200 to """{"name":"issues","owner":{"login":"cached"}}"""
                target.startsWith("$path/") -> 200 to "[]"
                else -> 404 to "{}"
            }
        }.use { server ->
            compose.runOnUiThread { Net.apiProxy = server.base; nav.push(page) }
            mount { if (nav.top.screen == page) IssueDetailScreen("cached", "issues", 3, false) }
            repeat(2) { visit ->
                if (visit > 0) {
                    compose.runOnIdle { nav.pop() }
                    compose.waitForIdle()
                    BrowseCache.dropMemory()
                    compose.runOnIdle { nav.push(page) }
                }
                compose.waitUntil(10_000) { compose.onNodeWithText("Stored issue").isDisplayed() }
                compose.waitUntil(10_000) {
                    compose.runOnIdle { (nav.top.bag["thread:comments"] as? com.mobilegh.nav.Pager<*>)?.items?.size == 101 }
                }
            }
            assertEquals(1, server.requests.count { it == "GET $path" })
            assertEquals(2, server.requests.count { it.startsWith("GET $path/comments?") })
        }
    }

    private fun mount(content: @androidx.compose.runtime.Composable () -> Unit) = compose.setContent {
        CompositionLocalProvider(LocalNav provides nav, LocalEntry provides nav.top) {
            MobileGhTheme { content() }
        }
    }
}
