package com.mobilegh.ui

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.click
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.mobilegh.data.ApiException
import com.mobilegh.data.Event
import com.mobilegh.data.EventActor
import com.mobilegh.data.EventRepo
import com.mobilegh.i18n.AppLanguage
import com.mobilegh.i18n.I18n
import com.mobilegh.nav.LocalEntry
import com.mobilegh.nav.LocalNav
import com.mobilegh.nav.Navigator
import com.mobilegh.nav.Pager
import com.mobilegh.nav.Screen
import com.mobilegh.nav.Tab
import com.mobilegh.ui.components.LinkMenu
import com.mobilegh.ui.screens.FeedContent
import com.mobilegh.ui.theme.MobileGhTheme
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class FeedScreenTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val nav = Navigator()
    private var language = AppLanguage.Chinese

    @Before fun setUp() = compose.runOnUiThread {
        language = I18n.choice
        I18n.select(AppLanguage.Chinese)
        nav.push(Screen.Feed)
    }

    @After fun tearDown() = compose.runOnUiThread {
        LinkMenu.close()
        nav.dispose()
        I18n.select(language)
    }

    private fun event(number: Int) = Event(
        id = number.toString(), type = "WatchEvent", actor = EventActor("reader"), repo = EventRepo("feed/repo-$number"),
    )

    private fun mount(
        events: List<Event>,
        ended: Boolean = true,
        fetch: suspend (Int, Boolean) -> List<Event> = { _, _ -> error("Unexpected request") },
    ) {
        val entry = nav.top
        val pager = Pager(entry.scope, fetch = fetch).apply { restoreFrom(events, pages = 1, ended = ended) }
        compose.setContent {
            CompositionLocalProvider(LocalNav provides nav, LocalEntry provides entry) {
                MobileGhTheme { FeedContent("reader", pager) }
            }
        }
        if (events.isNotEmpty()) {
            compose.waitUntil(5_000) { compose.onNodeWithText(events.first().repo.name).isDisplayed() }
        }
    }

    @Test fun noMatchOffersClearAndExplicitPagingAndRestoresAllPosition() {
        val requests = AtomicInteger()
        mount((1..30).map(::event), ended = false) { page, force ->
            requests.incrementAndGet()
            check(!force)
            when (page) {
                2 -> listOf(event(31).copy(type = "ReleaseEvent")) + (32..60).map(::event)
                3 -> listOf(event(61).copy(type = "ReleaseEvent"))
                else -> error("Unexpected page $page")
            }
        }
        compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.ScrollToIndex)).performScrollToIndex(9)
        compose.onNodeWithText("全部").performClick()
        compose.onNodeWithText("发布").performClick()
        compose.onNodeWithText("清除筛选").assertIsDisplayed()
        compose.onNodeWithText("去探索").assertDoesNotExist()
        assertEquals(0, requests.get())
        compose.onNodeWithText("加载更多").performClick()
        compose.waitUntil(5_000) { compose.onNodeWithText("feed/repo-31").isDisplayed() }
        assertEquals(1, requests.get())
        compose.onNodeWithText("加载更多").performClick()
        compose.waitUntil(5_000) { compose.onNodeWithText("feed/repo-61").isDisplayed() }
        compose.onNodeWithText("加载更多").assertDoesNotExist()
        compose.onNodeWithText("发布").performClick()
        compose.onNodeWithText("PR").performClick()
        compose.onNodeWithText("去探索").assertDoesNotExist()
        compose.onNodeWithText("清除筛选").performClick()
        compose.onNodeWithText("feed/repo-10").assertIsDisplayed()
        assertEquals(2, requests.get())
        compose.runOnIdle { assertEquals(Screen.Feed, nav.top.screen) }
    }

    @Test fun emptyFeedReturnsToTheRootAndOpensExplore() {
        mount(emptyList())
        compose.onNodeWithText("清除筛选").assertDoesNotExist()
        compose.onNodeWithText("去探索").performClick()
        compose.runOnIdle {
            assertTrue(nav.stack.isEmpty())
            assertEquals(Tab.Explore, nav.tab)
        }
    }

    @Test fun toolbarRefreshKeepsOldRowsUntilTheNewFirstEventIsReady() {
        val release = CompletableDeferred<Unit>()
        val requests = AtomicInteger()
        val old = (1..20).map(::event)
        mount(old) { page, force ->
            requests.incrementAndGet()
            check(page == 1 && force)
            release.await()
            listOf(event(0)) + old
        }
        val refresh = compose.onNodeWithContentDescription("刷新")
        try {
            refresh.performClick()
            refresh.assertIsNotEnabled()
            compose.onNodeWithText("feed/repo-1").assertIsDisplayed()
            compose.onNodeWithText("feed/repo-0").assertDoesNotExist()
        } finally {
            release.complete(Unit)
        }
        compose.waitUntil(5_000) { compose.onNodeWithText("feed/repo-0").isDisplayed() }
        assertEquals(1, requests.get())
    }

    @Test fun toolbarRefreshKeepsTheReadingPositionWhenEventsAreInsertedAboveIt() {
        val old = (1..30).map(::event)
        mount(old) { _, _ ->
            listOf(event(0)) + old.map { if (it.id == "11") it.copy(repo = EventRepo("feed/updated")) else it }
        }
        compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.ScrollToIndex)).performScrollToIndex(10)
        val originalTop = compose.onNodeWithText("feed/repo-11").fetchSemanticsNode().boundsInRoot.top
        compose.onNodeWithContentDescription("刷新").performClick()
        val updated = compose.onNodeWithText("feed/updated")
        compose.waitUntil(5_000) { updated.isDisplayed() }
        assertEquals(originalTop, updated.fetchSemanticsNode().boundsInRoot.top, 1f)
        compose.onNodeWithText("feed/repo-0").assertDoesNotExist()
    }

    @Test fun failedRefreshKeepsTheOldEventAndRetriesPageOne() {
        val requests = AtomicInteger()
        mount(listOf(event(1))) { page, force ->
            check(page == 1 && force)
            if (requests.incrementAndGet() == 1) throw ApiException(503, "offline")
            listOf(event(2))
        }
        compose.onNodeWithContentDescription("刷新").performClick()
        val retry = compose.onNodeWithText("加载失败，点击重试")
        compose.waitUntil(5_000) { retry.isDisplayed() }
        compose.onNodeWithText("feed/repo-1").assertIsDisplayed()
        retry.performClick()
        compose.waitUntil(5_000) { compose.onNodeWithText("feed/repo-2").isDisplayed() }
        retry.assertDoesNotExist()
        assertEquals(2, requests.get())
    }

    private fun opened(screen: Screen) = compose.runOnIdle {
        assertEquals(screen, nav.top.screen)
        nav.pop()
        assertEquals(Screen.Feed, nav.top.screen)
    }

    private fun assertLongPressLink(node: SemanticsNodeInteraction, url: String) {
        node.performTouchInput { longClick() }
        compose.runOnIdle {
            assertEquals(url, LinkMenu.url)
            assertEquals(Screen.Feed, nav.top.screen)
            LinkMenu.close()
        }
    }

    @Test fun pushLinksKeepTheComparisonCommitRepositoryAndProfileSeparate() {
        val payload = Json.parseToJsonElement(
            """{"ref":"refs/heads/dev","before":"abcdef0","head":"7654321fed","commits":[{"sha":"7654321fed","message":"Fix login\nbody"}]}""",
        ).jsonObject
        mount(listOf(event(1).copy(type = "PushEvent", payload = payload)))
        val comparison = Screen.Compare("feed", "repo-1", "abcdef0", "7654321fed")
        compose.onNodeWithText("Fix login").performClick()
        opened(comparison)
        compose.onNodeWithText("Fix login", useUnmergedTree = true).assertHasClickAction()
            .performTouchInput { click(Offset(8.dp.toPx(), centerY)) }
        opened(comparison)
        compose.onNodeWithText("dev", substring = true).performClick()
        opened(comparison)
        val commit = compose.onNodeWithText("7654321")
        commit.performClick()
        opened(Screen.CommitDetail("feed", "repo-1", "7654321fed"))
        assertLongPressLink(commit, "https://github.com/feed/repo-1/commit/7654321fed")
        val avatar = compose.onNodeWithContentDescription("reader")
        avatar.performClick()
        opened(Screen.Profile("reader"))
        assertLongPressLink(avatar, "https://github.com/reader")
        val repo = compose.onNodeWithText("feed/repo-1")
        repo.performClick()
        opened(Screen.Repo("feed", "repo-1"))
        assertLongPressLink(repo, "https://github.com/feed/repo-1")
    }

    @Test fun forkAndSourceRepositoryOpenIndependently() {
        val payload = Json.parseToJsonElement("""{"forkee":{"full_name":"reader/project"}}""").jsonObject
        mount(listOf(event(1).copy(type = "ForkEvent", payload = payload)))
        val fork = compose.onNodeWithText("reader/project")
        fork.performClick()
        opened(Screen.Repo("reader", "project"))
        assertLongPressLink(fork, "https://github.com/reader/project")
        compose.onNodeWithText("feed/repo-1").performClick()
        opened(Screen.Repo("feed", "repo-1"))
    }

    @Test fun newBranchMessageWithoutShaOpensBranchCommits() {
        val payload = Json.parseToJsonElement(
            """{"ref":"refs/heads/topic","before":"0000000","head":"7654321fed","commits":[{"message":"Initial work"}]}""",
        ).jsonObject
        mount(listOf(event(1).copy(type = "PushEvent", payload = payload)))
        compose.onNodeWithText("Initial work").performClick()
        opened(Screen.Commits("feed", "repo-1", "topic"))
    }

    @Test fun issueActionAndTitleOpenTheIssueIndependentlyOfTheRepository() {
        val payload = Json.parseToJsonElement(
            """{"action":"opened","issue":{"number":42,"title":"Login fails"}}""",
        ).jsonObject
        mount(listOf(event(1).copy(type = "IssuesEvent", payload = payload)))
        val issue = Screen.IssueDetail("feed", "repo-1", 42, false)
        compose.onNodeWithText("Issue #42", substring = true).performClick()
        opened(issue)
        compose.onNodeWithText("Login fails").performClick()
        opened(issue)
        compose.onNodeWithText("feed/repo-1").performClick()
        opened(Screen.Repo("feed", "repo-1"))
    }
}
