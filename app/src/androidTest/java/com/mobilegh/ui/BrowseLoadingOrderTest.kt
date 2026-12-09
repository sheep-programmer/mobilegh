package com.mobilegh.ui

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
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
import com.mobilegh.data.Repo
import com.mobilegh.data.Session
import com.mobilegh.data.User
import com.mobilegh.i18n.AppLanguage
import com.mobilegh.i18n.I18n
import com.mobilegh.nav.LocalEntry
import com.mobilegh.nav.LocalNav
import com.mobilegh.nav.Navigator
import com.mobilegh.nav.Screen
import com.mobilegh.ui.components.RepoItem
import com.mobilegh.ui.screens.ExploreScreen
import com.mobilegh.ui.screens.HomeScreen
import com.mobilegh.ui.screens.RepoScreen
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
            val resets = compose.onAllNodesWithText("% · 还原", substring = true)
            resets.onFirst().assertIsDisplayed()
            assertTrue(jump.fetchSemanticsNode().boundsInRoot.height > originalHeight)
            resets.onFirst().performClick()
            compose.onNodeWithText("% · 还原", substring = true).assertDoesNotExist()
            assertEquals(originalHeight, jump.fetchSemanticsNode().boundsInRoot.height, 1f)
            jump.performClick()
            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("Final section heading").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("Final section heading").assertIsDisplayed()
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
        LoopbackApi { _, path, _ ->
            when {
                path.startsWith("/search/repositories?") -> 200 to """{"total_count":1,"items":[{"id":8021,"name":"fixture","full_name":"loopback/fixture","owner":{"login":"loopback"},"description":"Visible recommendation"}]}"""
                path.contains("/received_events?") -> 200 to "[]"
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
            compose.waitUntil(10_000) { server.requests.any { it.contains("/received_events?") } }
            assertEquals(2, server.requests.count { it.startsWith("GET /search/repositories?") })
        }
    }

    private fun mount(content: @androidx.compose.runtime.Composable () -> Unit) = compose.setContent {
        CompositionLocalProvider(LocalNav provides nav, LocalEntry provides nav.top) {
            MobileGhTheme { content() }
        }
    }
}
