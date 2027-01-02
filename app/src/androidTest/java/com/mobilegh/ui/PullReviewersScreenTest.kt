package com.mobilegh.ui

import androidx.activity.ComponentActivity
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.mobilegh.data.Pull
import com.mobilegh.data.PullReviewer
import com.mobilegh.data.Repo
import com.mobilegh.data.Net
import com.mobilegh.nav.Loader
import com.mobilegh.ui.screens.PullReviewData
import com.mobilegh.data.BrowseCache
import com.mobilegh.data.repoGroup
import com.mobilegh.data.RepoWrite
import com.mobilegh.data.Review
import com.mobilegh.data.User
import com.mobilegh.i18n.AppLanguage
import com.mobilegh.i18n.I18n
import com.mobilegh.nav.LocalEntry
import com.mobilegh.nav.LocalNav
import com.mobilegh.nav.Navigator
import com.mobilegh.nav.Pager
import com.mobilegh.nav.PagerPage
import com.mobilegh.nav.Screen
import com.mobilegh.ui.screens.ReviewerDirectory
import com.mobilegh.ui.screens.reviewerListState
import com.mobilegh.ui.theme.MobileGhTheme
import java.util.concurrent.atomic.AtomicInteger
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PullReviewersScreenTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val nav = Navigator()
    private val previousProxy = Net.apiProxy
    private val language = I18n.choice
    private val reviews = (1..31).map { number ->
        val status = if (number == 31) "COMMENTED" else "APPROVED"
        Review(id = number.toLong(), user = User(login = "reviewer-$number"), state = status)
    }
    private val search get() = compose.onNodeWithContentDescription("搜索用户名或审查状态")

    @Before fun setup() = compose.runOnUiThread {
        I18n.select(AppLanguage.Chinese)
        compose.activity.enableEdgeToEdge()
    }

    @After fun finish() = compose.runOnUiThread {
        nav.dispose()
        Net.apiProxy = previousProxy
        I18n.select(language)
    }

    @Test fun opensFullPageReusesPRAndRestoresSearchAfterProfile() {
        val prefix = "/repos/fixture/review-demo"
        val reads = AtomicInteger()
        LoopbackApi { _, path, _ ->
            when (path.substringBefore('?')) {
                "$prefix/issues/1707" -> 200 to """{"number":1707,"title":"Review layout","user":{"login":"owner"}}"""
                "$prefix/pulls/1707" -> 200 to """{"number":1707,"user":{"login":"owner"}}"""
                "$prefix/pulls/1707/reviews" -> {
                    reads.incrementAndGet()
                    200 to reviews.joinToString(",", "[", "]") {
                        """{"id":${it.id},"user":{"login":"${it.user!!.login}"},"state":"${it.state}"}"""
                    }
                }
                prefix -> 200 to """{"name":"review-demo","owner":{"login":"fixture"}}"""
                "/users/reviewer-31" -> 200 to """{"login":"reviewer-31"}"""
                "/graphql" -> 200 to """{"data":{}}"""
                else -> 200 to "[]"
            }
        }.use { server ->
            val pr = Screen.IssueDetail("fixture", "review-demo", 1707, true)
            val directory = Screen.PullReviewers("fixture", "review-demo", 1707)
            compose.runOnUiThread {
                Net.apiProxy = server.base
                BrowseCache.invalidate(repoGroup("fixture", "review-demo", RepoWrite.ISSUES))
                nav.push(pr)
            }
            compose.setContent {
                CompositionLocalProvider(LocalNav provides nav, LocalEntry provides nav.top) {
                    MobileGhTheme { MainNavigation(nav) }
                }
            }
            val label = "还有 28 位，查看全部 31 位"
            compose.waitUntil(10_000) { reads.get() > 0 && compose.onAllNodesWithText("审查者").fetchSemanticsNodes().isNotEmpty() }
            compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText(label))
            compose.onNodeWithText(label).assertIsDisplayed().performClick()
            compose.waitUntil(5_000) { search.isDisplayed() }
            compose.waitForIdle()
            assertEquals(directory, nav.top.screen)
            compose.onNode(isDialog()).assertDoesNotExist()
            compose.onNodeWithText("审查者（31）").assertIsDisplayed()
            compose.onNodeWithText("fixture/review-demo #1707").assertIsDisplayed()
            compose.onNodeWithText("reviewer-1").assertIsDisplayed()
            compose.onNodeWithContentDescription("重新请求审查").assertDoesNotExist()
            assertEquals(1, reads.get())
            captureLayoutIfRequested(compose.onRoot(), "reviewers")
            search.performClick().performTextInput("已评论")
            search.performImeAction()
            search.assertTextContains("已评论")
            compose.onNodeWithText("reviewer-31").assertIsDisplayed().performClick()
            compose.waitForIdle()
            assertEquals(Screen.Profile("reviewer-31"), nav.top.screen)
            compose.runOnIdle { nav.pop() }
            compose.waitUntil(5_000) { search.isDisplayed() }
            search.assertTextContains("已评论")
            compose.onNodeWithText("reviewer-31").assertIsDisplayed()
            compose.onNodeWithContentDescription("清空搜索").performClick()
            compose.waitUntil(3000) { compose.onNodeWithText("reviewer-1").isDisplayed() }
            compose.onNodeWithText("reviewer-1").assertIsDisplayed()
            val list = compose.onNode(hasScrollToIndexAction())
            list.performScrollToIndex(24)
            compose.onNodeWithText("reviewer-25").assertIsDisplayed().performClick()
            compose.waitForIdle()
            assertEquals(Screen.Profile("reviewer-25"), nav.top.screen)
            compose.runOnIdle { nav.pop() }
            compose.waitUntil(5_000) { search.isDisplayed() }
            compose.onNodeWithText("reviewer-25").assertIsDisplayed()
            compose.onNodeWithContentDescription("返回").performClick()
            compose.waitUntil(5_000) { compose.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText(label).performScrollTo().assertIsDisplayed()
            assertEquals(pr, nav.top.screen)
            assertEquals(1, reads.get())
        }
    }

    @Test fun laterFailurePreservesGraphqlRowsAndRetryUsesTheSamePage() {
        val calls = AtomicInteger()
        val scope = nav.root.scope
        val latest = Pager<PullReviewer>(scope, fetchPage = { page, _ ->
            check(page == 2)
            if (calls.incrementAndGet() == 1) error("fixture read failed")
            PagerPage(listOf(PullReviewer(User(login = "second"), "COMMENTED")), hasMore = false)
        }).apply { restoreFrom(listOf(PullReviewer(User(login = "first"), "APPROVED")), 1, false) }
        val pull = Loader<Pull?>(scope) { null }.apply { accept(Pull(number = 1707)) }
        val data = PullReviewData(pull, Pager(scope), latest, Loader(scope) { Repo() })
        val requested = mutableListOf<String>()
        compose.setContent {
            CompositionLocalProvider(LocalNav provides nav, LocalEntry provides nav.root) {
                MobileGhTheme {
                    ReviewerDirectory(requireNotNull(data.model()), data.active, { requested.add(it) }, false)
                }
            }
        }
        compose.waitUntil(5000) { compose.onNodeWithText("重试").isDisplayed() }
        compose.onNodeWithText("first").assertIsDisplayed()
        compose.onNodeWithContentDescription("重新请求审查").performClick()
        assertEquals(listOf("first"), requested)
        compose.onNodeWithText("重试").performClick()
        compose.waitUntil(5000) { compose.onNodeWithText("second").isDisplayed() }
        compose.onNodeWithText("first").assertIsDisplayed()
        assertEquals(2, calls.get())
        assertEquals(Screen.Root, nav.top.screen)
    }

    @Test fun searchUsesBoundedReadsAndAllowsManualContinuation() {
        val calls = AtomicInteger()
        val pager = Pager<Review>(nav.root.scope, fetchPage = { page, _ ->
            calls.incrementAndGet()
            val login = if (page == 5) "later" else "other-$page"
            PagerPage(listOf(Review(user = User(login = login), state = "COMMENTED")), hasMore = page < 5)
        })
        pager.restoreFrom(reviews, 1, false)
        compose.setContent {
            CompositionLocalProvider(LocalNav provides nav, LocalEntry provides nav.root) {
                MobileGhTheme {
                    val model = remember(pager.contentVersion) {
                        reviewerListState(pager.items.map { it.user!! to it.state })
                    }
                    ReviewerDirectory(model, pager, null, false)
                }
            }
        }
        search.performTextInput("later")
        compose.waitUntil(6000) { calls.get() == 3 && compose.onNodeWithText("加载更多").isDisplayed() }
        compose.mainClock.advanceTimeBy(1200)
        assertEquals(3, calls.get())
        compose.onNodeWithText("加载更多").performClick()
        compose.waitUntil(5000) { compose.onAllNodesWithText("later").fetchSemanticsNodes().size == 2 }
        assertEquals(4, calls.get())
    }

    @Test fun reviewerListSupportsRightSideScrollbarDrag() {
        val pager = Pager<Review>(nav.root.scope, fetchPage = { _, _ -> PagerPage(emptyList(), hasMore = false) })
        pager.restoreFrom(reviews, 1, true)
        compose.setContent {
            CompositionLocalProvider(LocalNav provides nav, LocalEntry provides nav.root) {
                MobileGhTheme {
                    val model = remember(pager.contentVersion) {
                        reviewerListState(pager.items.map { it.user!! to it.state })
                    }
                    ReviewerDirectory(model, pager, null, false)
                }
            }
        }
        compose.onNodeWithText("reviewer-1").assertIsDisplayed()
        val list = compose.onNode(hasScrollToIndexAction())
        list.performTouchInput {
            down(androidx.compose.ui.geometry.Offset(right - 4f, height * 0.08f))
            moveTo(androidx.compose.ui.geometry.Offset(right - 4f, bottom - 8f))
            up()
        }
        compose.waitUntil(5000) { compose.onAllNodesWithText("reviewer-31").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("reviewer-31").assertIsDisplayed()
    }
}


internal fun captureLayoutIfRequested(root: SemanticsNodeInteraction, name: String) {
    if (InstrumentationRegistry.getArguments().getString("screenshots") != "true") return
    val inst = InstrumentationRegistry.getInstrumentation()
    val image = root.captureToImage().asAndroidBitmap()
    java.io.File(inst.targetContext.cacheDir, "$name.png").outputStream().use {
        image.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
    }
    image.recycle()
}
