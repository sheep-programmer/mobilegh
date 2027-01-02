package com.mobilegh.ui

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.sp
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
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
import androidx.compose.ui.test.hasSetTextAction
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
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTextInputSelection
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.isDialog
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
import com.mobilegh.data.ApiException
import com.mobilegh.data.BatchAction
import com.mobilegh.data.BatchTarget
import com.mobilegh.data.IssueBatchEdit
import com.mobilegh.data.BrowseCache
import com.mobilegh.data.Drafts
import com.mobilegh.data.DraftValue
import com.mobilegh.data.browseKey
import com.mobilegh.data.repoGroup
import com.mobilegh.data.ContribDay
import com.mobilegh.data.ContribCalendar
import com.mobilegh.data.ContribWeek
import com.mobilegh.data.Contributions
import com.mobilegh.data.Repo
import com.mobilegh.data.RepoWrite
import com.mobilegh.data.DiscussionPage
import com.mobilegh.data.MarketDetails
import com.mobilegh.data.MarketItem
import com.mobilegh.data.ProjectColor
import com.mobilegh.data.ProjectDetail
import com.mobilegh.data.ProjectField
import com.mobilegh.data.ProjectItem
import com.mobilegh.data.ProjectItemType
import com.mobilegh.data.ProjectOption
import com.mobilegh.data.withSingleSelect
import com.mobilegh.data.Session
import com.mobilegh.data.SearchType
import com.mobilegh.data.User
import com.mobilegh.i18n.AppLanguage
import com.mobilegh.i18n.I18n
import com.mobilegh.i18n.tr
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
import com.mobilegh.ui.screens.CommitConversationScreen
import com.mobilegh.ui.screens.CommitDetailScreen
import com.mobilegh.ui.screens.IssueCatalogScreen
import com.mobilegh.ui.screens.IssuesScreen
import com.mobilegh.ui.screens.SearchScreen
import com.mobilegh.ui.screens.WatchedRepositoriesScreen
import com.mobilegh.ui.screens.CommunityScreen
import com.mobilegh.ui.screens.CodespacesScreen
import com.mobilegh.ui.screens.EnterprisePoliciesScreen
import com.mobilegh.ui.screens.OrgTeamsScreen
import com.mobilegh.ui.screens.ProjectDetailScreen
import com.mobilegh.ui.screens.ProjectWorkflowsScreen
import com.mobilegh.ui.screens.MarketplaceScreen
import com.mobilegh.ui.screens.RepositoryActivityScreen
import com.mobilegh.ui.screens.AddFavoritesScreen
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
import com.mobilegh.ui.screens.ProfileScreen
import com.mobilegh.ui.screens.profilePinsChanged
import com.mobilegh.ui.screens.RepoScreen
import com.mobilegh.ui.screens.ReposTab
import com.mobilegh.ui.screens.RepoPrefetch
import com.mobilegh.ui.screens.repoSlot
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
        compose.onNodeWithText("Issues").performScrollTo().performClick()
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
        compose.onNodeWithText("周二的贡献").assertIsDisplayed()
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
            compose.waitUntil(10_000) { compose.onNodeWithText("查看占比").isDisplayed() }
            compose.onNodeWithText("所在周（30 次）").performClick()
            compose.waitUntil(10_000) { requests.get() == 2 && compose.onNodeWithText("查看占比").isDisplayed() }
            compose.onNodeWithText("查看占比").performClick()
            compose.onNodeWithText("贡献分布").assertIsDisplayed()
            compose.onNodeWithText("@octo  /  2026-09-08 至 2026-09-09").assertIsDisplayed()
            compose.onNodeWithTag("contribution-ring").performTouchInput {
                swipe(Offset(width * 0.91f, centerY), Offset(width * 0.09f, centerY), 300)
                click(center)
            }
            val commits = compose.onNode(hasText("代码提交") and hasClickAction())
            commits.assertIsNotSelected()
            compose.onNodeWithTag("contribution-ring").performTouchInput { click(Offset(width * 0.91f, centerY)) }
            commits.assertIsSelected()
            compose.onNodeWithTag("contribution-ring").performTouchInput { swipeDown() }
            commits.assertIsSelected()
            compose.onNodeWithTag("contribution-ring").performTouchInput { swipeUp() }
            compose.onNodeWithText("另有 4 次私有仓库贡献", substring = true).performScrollTo().assertIsDisplayed()
            commits.assertIsSelected()
            compose.onNodeWithContentDescription("返回").performClick()
            compose.onNodeWithText("2026-09-08 至 2026-09-09").assertIsDisplayed()
            compose.onNodeWithText("代码审查").performClick()
            compose.onNode(hasText("代码审查") and hasClickAction()).assertIsSelected()
            compose.runOnIdle { nav.pop() }
            compose.onNodeWithText("当天贡献").performClick()
            compose.onNodeWithText("查看占比").performClick()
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
            commits.assertIsNotSelected()
            compose.runOnIdle { assertEquals(2, requests.get()) }
        }
    }

    @Test fun ownerCanStartWithNoPinsAndBothTabsRefreshAfterAnEdit() {
        val pinned = java.util.concurrent.atomic.AtomicBoolean(false)
        LoopbackApi { _, path, body ->
            when {
                path == "/user" -> 200 to """{"login":"$fixtureLogin"}"""
                path == "/graphql" && "ProfilePinChoices" in body ->
                    200 to """{"data":{"viewer":{"login":"$fixtureLogin","viewerCanChangePinnedItems":true,"pinnedItemsRemaining":6,
                        "pinnedItems":{"nodes":[],"totalCount":0},"pinnableItems":{"nodes":[{"__typename":"Repository","databaseId":1,
                        "nameWithOwner":"$fixtureLogin/candidate"}],"pageInfo":{"hasNextPage":false}}}}}"""
                path == "/graphql" && "itemShowcase" in body -> {
                    val repo = if (pinned.get()) """{"__typename":"Repository","name":"new-pin","owner":{"login":"$fixtureLogin"}}""" else ""
                    200 to """{"data":{"repositoryOwner":{"itemShowcase":{"hasPinnedItems":${pinned.get()},"items":{"nodes":[$repo]}}}}}"""
                }
                else -> 404 to "{}"
            }
        }.use { server ->
            compose.runOnUiThread {
                Net.apiProxy = server.base
                Session.signIn("browse-loopback-fixture", User(login = fixtureLogin))
            }
            mount {
                CompositionLocalProvider(LocalEntry provides nav.tabEntries.getValue(nav.tab)) {
                    if (nav.tab == Tab.Home) HomeScreen() else ProfileScreen(fixtureLogin)
                }
            }
            fun editButton() = compose.onNodeWithContentDescription("编辑置顶仓库")
            fun scrollToEditor() {
                compose.waitUntil(8000) {
                    compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.ScrollToIndex)).fetchSemanticsNodes().isNotEmpty()
                }
                compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.ScrollToIndex)).onFirst()
                    .performScrollToNode(hasContentDescription("编辑置顶仓库"))
                editButton().assertIsDisplayed().assertHasClickAction()
            }
            scrollToEditor()
            editButton().performClick()
            compose.waitUntil(8000) { compose.onNodeWithText("$fixtureLogin/candidate").isDisplayed() }
            compose.onNodeWithText("登录 GitHub 网页版").assertDoesNotExist()
            compose.onNodeWithText("$fixtureLogin/candidate").assertIsOff()
            assertEquals(1, server.requestBodies.count { "ProfilePinChoices" in it })
            compose.onNodeWithContentDescription("关闭").performClick()
            compose.runOnIdle { nav.select(Tab.Me) }
            scrollToEditor()
            compose.runOnIdle {
                pinned.set(true)
                profilePinsChanged()
            }
            compose.waitUntil(8000) { compose.onNodeWithText("new-pin").isDisplayed() }
            compose.runOnIdle { nav.select(Tab.Home) }
            scrollToEditor()
            compose.waitUntil(8000) { compose.onNodeWithText("new-pin").isDisplayed() }
        }
    }

    @Test fun homeRequestsStatusOnlyAfterOpeningProfile() {
        val expires = "2099-06-11T04:30:00Z"
        val status = """{"emoji":":hedgehog:","emojiHTML":"<div>🦔</div>","message":"Reading today","expiresAt":"$expires","organization":{"id":"org-1","login":"acme"}}"""
        val saved = status.replace("today", "tomorrow🦦")
        val profile = mutableStateOf(false)
        LoopbackApi { _, path, body ->
            when {
                path == "/graphql" && "ViewerStatus" in body ->
                    200 to """{"data":{"viewer":{"status":$status}}}"""
                path == "/graphql" && "ChangeUserStatus" in body ->
                    200 to """{"data":{"changeUserStatus":{"status":$saved}}}"""
                path == "/user" -> 200 to """{"login":"$fixtureLogin"}"""
                else -> 404 to "{}"
            }
        }.use { server ->
            compose.runOnUiThread {
                Net.apiProxy = server.base
                Session.signIn("browse-loopback-fixture", User(login = fixtureLogin))
            }
            mount { if (profile.value) ProfileScreen(fixtureLogin) else HomeScreen() }
            compose.waitUntil(8000) { "GET /user" in server.requests }
            compose.waitForIdle()
            assertTrue(server.requestBodies.none { "ViewerStatus" in it })
            compose.onNodeWithTag("home_avatar_btn").performClick()
            compose.waitUntil(8000) { compose.onNodeWithText("Reading today").isDisplayed() }
            assertTrue("emojiHTML" in server.requestBodies.single { "ViewerStatus" in it })
            compose.onNodeWithText("🦔").assertIsDisplayed().performClick()
            compose.onNodeWithText("🦔").assertIsDisplayed()
            compose.onNode(hasSetTextAction()).performTextReplacement("Reading tomorrow")
            compose.onNodeWithContentDescription("在状态说明中插入表情").performClick()
            pickEmoji("otter")
            compose.onNodeWithText("保留原清除时间").performScrollTo().assertIsDisplayed()
            compose.onNodeWithText("保存").assertIsDisplayed().performClick()
            compose.waitUntil(8000) { !compose.onNodeWithText("设置状态").isDisplayed() }
            val change = server.requestBodies.single { "ChangeUserStatus" in it }
            assertTrue(""""emoji":":hedgehog:"""" in change)
            assertTrue("Reading tomorrow🦦" in change)
            assertTrue(expires in change)
            assertTrue(""""organizationId":"org-1"""" in change)
            compose.runOnIdle { profile.value = true }
            compose.waitUntil(8000) { compose.onNodeWithText("Reading tomorrow🦦").isDisplayed() }
            compose.onNodeWithText("🦔").assertIsDisplayed()
            assertEquals(1, server.requestBodies.count { "ViewerStatus" in it })
        }
    }

    @Test fun statusPickerSearchesSavesRetriesAndClears() {
        val attempts = AtomicInteger()
        LoopbackApi { _, path, body ->
            when {
                path == "/user" -> 200 to """{"login":"$fixtureLogin"}"""
                path == "/graphql" && "ViewerStatus" in body ->
                    200 to """{"data":{"viewer":{"status":null}}}"""
                path == "/graphql" && "ChangeUserStatus" in body -> when (attempts.incrementAndGet()) {
                    1 -> 200 to """{"data":{"changeUserStatus":null},"errors":[{"message":"Try again"}]}"""
                    2 -> 200 to """{"data":{"changeUserStatus":{"status":{"emoji":":otter:","message":"Swimming"}}}}"""
                    else -> 200 to """{"data":{"changeUserStatus":{"status":null}}}"""
                }
                else -> 404 to "{}"
            }
        }.use { server ->
            compose.runOnUiThread {
                Net.apiProxy = server.base
                Session.signIn("browse-loopback-fixture", User(login = fixtureLogin))
            }
            mount { HomeScreen() }
            compose.onNodeWithTag("home_avatar_btn").performClick()
            compose.waitUntil(8000) { compose.onNodeWithText("设置状态").isDisplayed() }
            compose.onNodeWithText("设置状态").performClick()
            compose.onNode(hasSetTextAction()).performTextReplacement("Swimming")
            compose.onNodeWithText("全部表情").performScrollTo().performClick()
            val search = compose.onNodeWithContentDescription("搜索表情")
            search.performTextReplacement("no_such_emoji")
            compose.onNodeWithText("没有匹配的表情").assertIsDisplayed()
            search.performTextReplacement(":Otter:")
            compose.onNodeWithContentDescription(":otter:").assertIsDisplayed().performClick()
            compose.onNodeWithText("🦦").assertIsDisplayed()
            compose.onNodeWithText("保存").assertIsDisplayed().performClick()
            compose.waitUntil(8000) { compose.onNodeWithText("Try again").isDisplayed() }
            compose.onNodeWithText("Swimming").performScrollTo().assertIsDisplayed()
            compose.onNodeWithText("保存").assertIsDisplayed().performClick()
            compose.waitUntil(8000) { !compose.onNodeWithText("设置状态").isDisplayed() }
            compose.onNodeWithTag("home_avatar_btn").performClick()
            compose.onNodeWithText("🦦").assertIsDisplayed().performClick()
            compose.onNodeWithText("清除状态").assertIsDisplayed().performClick()
            compose.waitUntil(8000) { !compose.onNodeWithText("设置状态").isDisplayed() }
            compose.onNodeWithTag("home_avatar_btn").performClick()
            compose.onNodeWithText("设置状态").assertIsDisplayed()
            compose.onNodeWithText("🦦").assertDoesNotExist()
            val updates = server.requestBodies.filter { "ChangeUserStatus" in it }
            assertEquals(3, updates.size)
            assertTrue(""""emoji":":otter:"""" in updates[1] && "Swimming" in updates[1])
            assertTrue(""""emoji":null""" in updates.last() && """"message":null""" in updates.last())
            assertEquals(1, server.requestBodies.count { "ViewerStatus" in it })
        }
    }

    @Test fun failedStatusReadCanBeRetriedBeforeEditing() {
        val reads = AtomicInteger()
        LoopbackApi { _, path, body ->
            when {
                path == "/user" -> 200 to """{"login":"$fixtureLogin"}"""
                path == "/graphql" && "ViewerStatus" in body -> if (reads.incrementAndGet() == 1) {
                    200 to """{"data":{"viewer":{"status":null}},"errors":[{"message":"Status unavailable"}]}"""
                } else 200 to """{"data":{"viewer":{"status":{"emoji":":otter:"}}}}"""
                else -> 404 to "{}"
            }
        }.use { server ->
            compose.runOnUiThread {
                Net.apiProxy = server.base
                Session.signIn("browse-loopback-fixture", User(login = fixtureLogin))
            }
            mount { HomeScreen() }
            compose.onNodeWithTag("home_avatar_btn").performClick()
            compose.waitUntil(8000) { compose.onNodeWithText("加载失败，点击重试").isDisplayed() }
            compose.onNodeWithText("设置状态").assertDoesNotExist()
            compose.onNodeWithText("加载失败，点击重试").performClick()
            compose.waitUntil(8000) { compose.onNodeWithText("🦦").isDisplayed() }
            assertEquals(2, reads.get())
        }
    }

    @Test fun expiredStatusesStayHiddenAndMessageEditsKeepRawShortcodes() {
        val original = com.mobilegh.data.UserStatus(message = "Reading :otter:", expiresAt = "2020-01-01T00:00:00Z")
        val status = mutableStateOf(original)
        mount {
            val active = com.mobilegh.ui.screens.activeStatus(status.value)
            if (active != null) {
                com.mobilegh.ui.components.StatusMessage(active.message.orEmpty(), Modifier, 14.sp, 2)
            }
        }
        compose.onNodeWithText("Reading 🦦").assertDoesNotExist()
        compose.runOnIdle { status.value = original.copy(expiresAt = null) }
        compose.onNodeWithText("Reading 🦦").assertIsDisplayed()
        assertEquals("Reading :otter:", status.value.message)
    }

    @Test fun profileDisplaysGitHubStatusEmojiInsteadOfShortcode() {
        LoopbackApi { _, path, body ->
            when {
                path == "/users/octo" -> 200 to """{"login":"octo"}"""
                path == "/graphql" && "itemShowcase" in body ->
                    200 to """{"data":{"repositoryOwner":{"itemShowcase":{"hasPinnedItems":true,"items":{"nodes":[{"name":"octo-pin","owner":{"login":"octo"}}]}}}}}"""
                path == "/graphql" && "query UserStatus" in body ->
                    200 to """{"data":{"user":{"status":{"emoji":":otter:","emojiHTML":"<div>🦦</div>"}}}}"""
                else -> 404 to "{}"
            }
        }.use { server ->
            compose.runOnUiThread { Net.apiProxy = server.base }
            mount { ProfileScreen("octo") }
            compose.waitUntil(8000) { compose.onNodeWithText("🦦").isDisplayed() }
            compose.onNodeWithText(":otter:").assertDoesNotExist()
            compose.waitUntil(8000) { compose.onNodeWithText("octo-pin").isDisplayed() }
            compose.onNodeWithContentDescription("编辑置顶仓库").assertDoesNotExist()
            assertTrue("emojiHTML" in server.requestBodies.single { "query UserStatus" in it })
        }
    }

    @Test fun feedReusesRepositoryMetadataAfterMemoryIsDropped() {
        val root = "/repos/studio/reuse"
        LoopbackApi { _, path, _ ->
            if (path == root) 200 to """{"name":"reuse","owner":{"login":"studio"},"description":"Shared description"}"""
            else 404 to "{}"
        }.use { server ->
            compose.runOnUiThread { Net.apiProxy = server.base }
            val visible = mutableStateOf(true)
            mount {
                if (visible.value) {
                    val description = com.mobilegh.ui.screens.rememberRepoDesc("studio", "reuse")
                    androidx.compose.material3.Text(description.orEmpty())
                }
            }
            compose.waitUntil(8000) { compose.onNodeWithText("Shared description").isDisplayed() }
            compose.runOnIdle { visible.value = false }
            compose.waitForIdle()
            compose.runOnIdle {
                com.mobilegh.data.BrowseCache.dropMemory()
                visible.value = true
            }
            compose.waitUntil(8000) { compose.onNodeWithText("Shared description").isDisplayed() }
            assertEquals(1, server.requests.count { it == "GET $root" })
        }
    }

    @Test fun homePullPublishesInvitesWhileStarListsAreSlow() {
        val catalogReads = AtomicInteger()
        val invites = AtomicInteger()
        val userReads = AtomicInteger()
        val slowList = CountDownLatch(1)
        LoopbackApi { _, path, body ->
            when {
                path == "/user" -> {
                    userReads.incrementAndGet()
                    200 to """{"login":"$fixtureLogin"}"""
                }
                path.startsWith("/user/repository_invitations") ->
                    200 to if (invites.incrementAndGet() == 1) "[]" else """[{"id":42}]"""
                path.startsWith("/user/memberships/orgs") -> 200 to "[]"
                "MobileGHLists" in body -> {
                    val first = catalogReads.incrementAndGet() == 1
                    if (!first) check(slowList.await(20, TimeUnit.SECONDS))
                    val name = if (first) "Original list" else "Updated list"
                    val node = """{"id":"L1","slug":"tools","name":"$name","isPrivate":false,"user":{"login":"$fixtureLogin"},"items":{"totalCount":1}}"""
                    200 to """{"data":{"viewer":{"login":"$fixtureLogin"},"user":{"lists":{"nodes":[$node],"totalCount":1,"pageInfo":{"hasNextPage":false,"endCursor":null}}}}}"""
                }
                "itemShowcase" in body -> 200 to """{"data":{"repositoryOwner":{"itemShowcase":{"items":{"nodes":[]}}}}}"""
                else -> 404 to "{}"
            }
        }.use { server ->
            try {
                compose.runOnUiThread {
                    Net.apiProxy = server.base
                    Session.signIn("browse-loopback-fixture", User(login = fixtureLogin))
                }
                mount { HomeScreen() }
                compose.waitUntil(10_000) {
                    catalogReads.get() == 1 && invites.get() == 1 && userReads.get() == 1 &&
                        compose.onAllNodes(progress).fetchSemanticsNodes().isEmpty()
                }
                val list = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.ScrollToIndex)).onFirst()
                list.performScrollToIndex(6)
                compose.waitUntil(5000) { compose.onNodeWithText("Original list").isDisplayed() }
                list.performScrollToIndex(0)
                list.performTouchInput { swipeDown() }
                compose.waitUntil(6000) { catalogReads.get() == 2 && compose.onNodeWithText("你有 1 个待处理邀请").isDisplayed() }
                compose.waitUntil(6000) { compose.onAllNodes(progress).fetchSemanticsNodes().isEmpty() }
                list.performTouchInput { swipeDown() }
                compose.waitUntil(6000) {
                    userReads.get() == 3 && invites.get() == 3 && compose.onAllNodes(progress).fetchSemanticsNodes().isEmpty()
                }
                list.performScrollToIndex(6)
                compose.onNodeWithText("Original list").assertIsDisplayed()
                slowList.countDown()
                compose.waitUntil(6000) { compose.onNodeWithText("Updated list").isDisplayed() }
                assertEquals(2, catalogReads.get())
            } finally {
                slowList.countDown()
            }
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
                compose.onNodeWithText("查找文件").assertIsDisplayed()
                compose.onNodeWithText("搜索代码").assertIsDisplayed()
                compose.onNodeWithText("上传文件").assertDoesNotExist()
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
            if (Session.token == null) {
                assertFalse(server.requestBodies.any { "hasDiscussionsEnabled" in it || "mergeQueue" in it })
            }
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
                "$repository/contributors" -> if ("per_page=3&" in path) {
                    200 to """[{"id":21,"login":"preview-author","contributions":${contributions.get()}}]"""
                } else 202 to "{}"
                else -> 200 to "[]"
            }
        }.use { server ->
            compose.runOnUiThread { Net.apiProxy = server.base }
            mount { RepoScreen("loading-fixture", "contributor-refresh") }
            compose.waitUntil(15_000) { "GET $repository/languages" in server.requests }
            val list = compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.ScrollToIndex))
            list.performScrollToIndex(5)
            compose.waitUntil(10_000) { compose.onNodeWithText("累计提交 17 次").isDisplayed() }
            contributions.set(32)
            list.performScrollToIndex(0)
            list.performTouchInput { swipeDown() }
            compose.waitUntil(10_000) { server.requests.count { it == "GET $repository" } >= 2 }
            list.performScrollToIndex(5)
            compose.waitUntil(10_000) { compose.onNodeWithText("累计提交 32 次").isDisplayed() }
            compose.onNodeWithText("累计提交 17 次").assertDoesNotExist()
            assertTrue(server.requests.count { "/contributors?anon=1&per_page=3&" in it } >= 2)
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
            compose.waitUntil(8_000) { compose.onNodeWithText("累计提交 85 次").isDisplayed() }
            total.set(82)
            compose.onNodeWithText("详细统计").performClick()
            compose.waitUntil(8_000) { compose.onAllNodesWithText("82").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("72").assertDoesNotExist()
            compose.runOnIdle { nav.pop() }
            compose.waitUntil(8_000) { compose.onNodeWithText("累计提交 82 次").isDisplayed() }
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
            compose.onNodeWithText("关注动态").performClick()
            compose.waitUntil(10_000) { compose.onNodeWithText("还没有动态。试试关注开发者或 Star 仓库。", substring = true).isDisplayed() }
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

    @Test fun openingTheFirstExploreTileUsesPreparedMetadataOnce() {
        val network = compose.activity.getSystemService(android.net.ConnectivityManager::class.java)
        org.junit.Assume.assumeTrue(network.activeNetwork != null && !network.isActiveNetworkMetered)
        val root = "/repos/ready/tile"
        val row = """{"id":871,"name":"tile","full_name":"ready/tile","owner":{"login":"ready"}}"""
        val details = row.dropLast(1) + ""","description":"Prepared repository","visibility":"public"}"""
        LoopbackApi { _, path, _ ->
            when {
                path.startsWith("/search/repositories?") -> 200 to """{"total_count":1,"items":[$row]}"""
                path == root -> 200 to details
                path == "$root/readme" -> 200 to "<p>Tile readme</p>"
                path == "$root/languages" -> 200 to "{}"
                path.startsWith("$root/pulls") -> 200 to "[]"
                else -> 404 to "{}"
            }
        }.use { server ->
            compose.runOnUiThread {
                Net.apiProxy = server.base
                Session.signIn("browse-loopback-fixture", User(login = fixtureLogin))
            }
            mount {
                when (val screen = nav.top.screen) {
                    is Screen.Repo -> RepoScreen(screen.owner, screen.name)
                    else -> ExploreScreen()
                }
            }
            val slot = checkNotNull(repoSlot("ready", "tile"))
            compose.waitUntil(10_000) { slot.peek()?.data?.description == "Prepared repository" }
            compose.onNodeWithText("tile").performClick()
            compose.onNodeWithText("Prepared repository").assertIsDisplayed()
            compose.waitUntil(10_000) { "GET $root/languages" in server.requests }
            assertEquals(1, server.requests.count { it == "GET $root" })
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

    @Test fun coldDirectoryCentersProgressThenAllowsBrowsingWhileCommitsArePending() {
        val contents = CountDownLatch(1)
        val release = CountDownLatch(1)
        val root = "/repos/ready/blocked"
        LoopbackApi { _, path, body ->
            when {
                path == root -> 200 to """{"name":"blocked","owner":{"login":"ready"}}"""
                path == "$root/contents/" -> {
                    check(contents.await(15, TimeUnit.SECONDS))
                    200 to """[{"name":"index.kt","path":"index.kt","sha":"a"}]"""
                }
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
                compose.waitUntil(8_000) { "GET $root/contents/" in server.requests }
                compose.onNodeWithText("index.kt").assertDoesNotExist()
                val screen = compose.onRoot().fetchSemanticsNode().boundsInRoot
                val header = compose.onNodeWithText("ready/blocked").fetchSemanticsNode().boundsInRoot
                val spinner = compose.onNode(progress).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
                assertEquals(screen.center.x, spinner.center.x, 2f)
                assertEquals((screen.bottom + header.bottom) / 2, spinner.center.y, screen.height * 0.035f)
                contents.countDown()
                compose.waitUntil(3_000) { compose.onNodeWithText("index.kt").isDisplayed() }
                compose.onNodeWithText("正在加载提交记录…").assertIsDisplayed()
                compose.onNodeWithText("暂时无法获取提交信息").assertDoesNotExist()
                compose.onNodeWithText("index.kt").assertHasClickAction()
                release.countDown()
                compose.waitUntil(5_000) { compose.onNodeWithText("Added index").isDisplayed() }
                compose.onNodeWithText("正在加载提交记录…").assertDoesNotExist()
                compose.onNodeWithText("Current head").assertIsDisplayed()
                compose.onNodeWithText("Added index").assertIsDisplayed()
                compose.onNode(progress).assertDoesNotExist()
            } finally {
                contents.countDown()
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
                compose.onNodeWithText("多选").performClick()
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

    @Test fun commitSearchOpensNativeDetailThenCommentsAndCanPost() {
        val root = "/repos/fixture/parity/commits/123abcd"
        val search = Screen.Search(SearchType.COMMIT, "inspect")
        val commit = """{"sha":"123abcd","commit":{"message":"Inspect history","comment_count":0,
            "verification":{"verified":true}},"repository":{"owner":{"login":"fixture"},"name":"parity","full_name":"fixture/parity"}}"""
        val posted = AtomicInteger()
        LoopbackApi { method, path, body ->
            when {
                path.startsWith("/search/commits?") -> 200 to """{"total_count":1,"items":[$commit]}"""
                path == root -> 200 to commit
                path == "/repos/fixture/parity" -> 200 to """{"name":"parity","permissions":{"pull":true}}"""
                path == "$root/comments" && method == "POST" && "Feedback" in body -> {
                    posted.incrementAndGet()
                    201 to """{"id":7}"""
                }
                path.startsWith("$root/comments?") -> 200 to if (posted.get() == 0) "[]" else
                    """[{"id":7,"user":{"login":"$fixtureLogin"},"body":"Feedback","path":"App.kt","line":7}]"""
                else -> 404 to "{}"
            }
        }.use { server ->
            compose.runOnUiThread {
                Net.apiProxy = server.base
                Session.signIn("browse-loopback-fixture", User(login = fixtureLogin))
                nav.push(search)
            }
            mount {
                when (val screen = nav.top.screen) {
                    is Screen.Search -> SearchScreen(screen.type, screen.query)
                    is Screen.CommitDetail -> CommitDetailScreen(screen.owner, screen.name, screen.sha)
                    is Screen.CommitConversation -> CommitConversationScreen(screen.owner, screen.name, screen.sha)
                    else -> Unit
                }
            }
            compose.waitUntil(10_000) { compose.onNodeWithText("Inspect history").isDisplayed() }
            compose.onNodeWithText("Inspect history").performClick()
            compose.waitUntil(10_000) { compose.onNodeWithText("已验证").isDisplayed() }
            compose.onNodeWithContentDescription("更多").performClick()
            compose.onNodeWithText("提交评论 (0)").performClick()
            compose.waitUntil(10_000) { compose.onNodeWithContentDescription("添加评论").isDisplayed() }
            compose.onNodeWithContentDescription("添加评论").performClick()
            compose.onNode(hasSetTextAction()).performTextInput("Feedback")
            compose.onNodeWithText("保存").performClick()
            compose.waitUntil(10_000) { compose.onNodeWithText("App.kt#L7").isDisplayed() }
            compose.onNodeWithText("Feedback").assertIsDisplayed()
            assertEquals(1, posted.get())
        }
    }

    @Test fun discussionAndTopicSearchUseSeparateResultsAndNativeDestinations() {
        val search = Screen.Search(SearchType.DISCUSSION, "compose")
        LoopbackApi { _, path, body ->
            when {
                path == "/graphql" && "FindDiscussions" in body -> 200 to """{"data":{"search":{"discussionCount":1,
                    "pageInfo":{"hasNextPage":false},"nodes":[{"number":6,"title":"Compose question","isAnswered":true,
                    "repository":{"name":"docs","owner":{"login":"fixture"}}}]}}}"""
                path.startsWith("/search/topics?") -> 200 to """{"total_count":1,"items":[{"name":"compose-ui","display_name":"Compose UI"}]}"""
                else -> 404 to "{}"
            }
        }.use { server ->
            compose.runOnUiThread { Net.apiProxy = server.base; nav.push(search) }
            mount { if (nav.top.screen == search) SearchScreen(search.type, search.query) }
            compose.waitUntil(10_000) { compose.onNodeWithText("Compose question").isDisplayed() }
            compose.onNodeWithText("Compose question").performClick()
            compose.runOnIdle { assertEquals(Screen.DiscussionDetail("fixture", "docs", 6), nav.top.screen); nav.pop() }
            compose.onNodeWithText("主题").performClick()
            compose.waitUntil(10_000) { compose.onNodeWithText("Compose UI").isDisplayed() }
            compose.onNodeWithText("Compose UI").performClick()
            compose.runOnIdle { assertEquals("compose-ui", (nav.top.screen as Screen.Search).filters.topic) }
        }
    }

    @Test fun readOnlyMilestonesOpenScopedPullsAndNeverOfferCreation() {
        val screen = Screen.IssueCatalog("fixture", "dates", milestones = true, pulls = true)
        LoopbackApi { _, path, _ ->
            when {
                path == "/repos/fixture/dates" -> 200 to """{"permissions":{"pull":true,"push":false}}"""
                path.contains("milestones?state=closed") -> 200 to """[{"number":9,"title":"Legacy","state":"closed","closed_issues":4}]"""
                path.contains("milestones?state=open") -> 200 to """[{"number":11,"title":"Next","open_issues":3,"closed_issues":1}]"""
                else -> 404 to "{}"
            }
        }.use { server ->
            compose.runOnUiThread {
                Net.apiProxy = server.base
                Session.signIn("browse-loopback-fixture", User(login = fixtureLogin))
                nav.push(screen)
            }
            mount { if (nav.top.screen == screen) IssueCatalogScreen(screen.owner, screen.name, true, true) }
            compose.waitUntil(10_000) { compose.onNodeWithText("Next").isDisplayed() }
            compose.onNodeWithText("已完成 25%，3 个仍开放，1 个已关闭").assertIsDisplayed()
            compose.onNodeWithContentDescription("新建里程碑").assertDoesNotExist()
            compose.onNodeWithText("已关闭").performClick()
            compose.waitUntil(10_000) { compose.onNodeWithText("Legacy").isDisplayed() }
            compose.onNodeWithText("Legacy").performClick()
            compose.runOnIdle {
                val result = nav.top.screen as Screen.Issues
                assertTrue(result.pulls)
                assertEquals("Legacy", result.preset?.milestone)
            }
        }
    }

    @Test fun activityShowsRealBranchEventsAndComparesTheExactRevisions() {
        val before = "a".repeat(40)
        val after = "b".repeat(40)
        val screen = Screen.RepositoryActivity("fixture", "activity")
        LoopbackApi { _, path, _ ->
            if (path.startsWith("/repos/fixture/activity/activity?")) 200 to """[{"id":1,"activity_type":"force_push",
                "ref":"refs/heads/fix/demo","actor":{"login":"octo"},"before":"$before","after":"$after","timestamp":"2026-12-15T00:00:00Z"}]"""
            else 404 to "{}"
        }.use { server ->
            compose.runOnUiThread { Net.apiProxy = server.base; nav.push(screen) }
            mount { if (nav.top.screen == screen) RepositoryActivityScreen(screen.owner, screen.name) }
            compose.waitUntil(8_000) { compose.onNodeWithText("强制推送").isDisplayed() }
            compose.onNodeWithText("fix/demo").performClick()
            compose.waitUntil(8_000) { server.requests.any { "ref=fix%2Fdemo" in it } }
            compose.waitUntil(8_000) { compose.onNodeWithText("比较变更").isDisplayed() }
            compose.onNodeWithText("比较变更").performClick()
            compose.runOnIdle { assertEquals(Screen.Compare(screen.owner, screen.name, before, after), nav.top.screen) }
        }
    }

    @Test fun communityFilesCanOpenAnInheritedCodeOfConduct() {
        val screen = Screen.Community("fixture", "community")
        LoopbackApi { _, path, _ ->
            if (path == "/repos/fixture/community/community/profile") 200 to """{"health_percentage":75,"files":{
                "code_of_conduct_file":{"html_url":"https://github.com/fixture/.github/blob/main/CODE_OF_CONDUCT.md"},"license":null}}"""
            else 404 to "{}"
        }.use { server ->
            compose.runOnUiThread { Net.apiProxy = server.base; nav.push(screen) }
            mount { if (nav.top.screen == screen) CommunityScreen(screen.owner, screen.name) }
            compose.waitUntil(8_000) { compose.onNodeWithText("社区标准完成度 75%").isDisplayed() }
            compose.onNodeWithText("行为准则").performClick()
            compose.runOnIdle { assertEquals(Screen.Blob("fixture", ".github", "main/CODE_OF_CONDUCT.md"), nav.top.screen) }
        }
    }

    @Test fun labelCreationRefreshesTheCatalogAndPreservesTheSelectedLabel() {
        val screen = Screen.IssueCatalog("fixture", "manage-labels")
        val created = AtomicInteger()
        LoopbackApi { method, path, body ->
            when {
                path == "/repos/fixture/manage-labels" -> 200 to """{"permissions":{"push":true}}"""
                method == "POST" && path.endsWith("/labels") && "bug/fix" in body -> {
                    created.incrementAndGet()
                    201 to """{"id":5,"name":"bug/fix"}"""
                }
                path.startsWith("/repos/fixture/manage-labels/labels?") -> 200 to if (created.get() > 0)
                    """[{"id":5,"name":"bug/fix","color":"0969da"}]""" else "[]"
                else -> 404 to "{}"
            }
        }.use { server ->
            compose.runOnUiThread {
                Net.apiProxy = server.base
                Session.signIn("browse-loopback-fixture", User(login = fixtureLogin))
                nav.push(screen)
            }
            mount { if (nav.top.screen == screen) IssueCatalogScreen(screen.owner, screen.name, false, false) }
            compose.waitUntil(8_000) { compose.onNodeWithContentDescription("新建标签").isDisplayed() }
            compose.onNodeWithContentDescription("新建标签").performClick()
            compose.onNodeWithText("名称").performTextInput("bug/fix")
            compose.onNodeWithText("保存").performClick()
            compose.waitUntil(8_000) { created.get() == 1 && compose.onNodeWithText("bug/fix").isDisplayed() }
            compose.onNodeWithText("bug/fix").performClick()
            compose.runOnIdle { assertEquals(listOf("bug/fix"), (nav.top.screen as Screen.Issues).preset?.labels) }
        }
    }

    @Test fun issueBatchStopsOnFailureAndRetriesOnlyUnconfirmedChanges() {
        val screen = Screen.Issues("fixture", "bulk", false)
        val attempts = AtomicInteger()
        LoopbackApi { method, path, body ->
            when {
                path == "/repos/fixture/bulk" -> 200 to """{"permissions":{"triage":true}}"""
                path.startsWith("/repos/fixture/bulk/issues?") -> 200 to """[{"id":41,"number":41,"title":"First task"},{"id":42,"number":42,"title":"Second task"}]"""
                method == "PATCH" && path.endsWith("/issues/41") && "closed" in body -> 200 to """{"number":41,"state":"closed"}"""
                method == "PATCH" && path.endsWith("/issues/42") && "closed" in body -> if (attempts.incrementAndGet() == 1)
                    422 to """{"message":"not permitted"}""" else 200 to """{"number":42,"state":"closed"}"""
                else -> 404 to "{}"
            }
        }.use { server ->
            compose.runOnUiThread {
                Net.apiProxy = server.base
                Session.signIn("browse-loopback-fixture", User(login = fixtureLogin))
                nav.push(screen)
            }
            mount { IssuesScreen(screen.owner, screen.name, screen.pulls) }
            compose.waitUntil(10_000) { compose.onNodeWithText("Second task").isDisplayed() }
            compose.onNodeWithContentDescription("更多").performClick()
            compose.waitUntil(5_000) { compose.onNodeWithText("批量编辑").isDisplayed() }
            compose.onNodeWithText("批量编辑").performClick()
            compose.onNodeWithText("First task").performClick()
            compose.onNodeWithText("Second task").performClick()
            compose.onNodeWithText("已选择 2 条").assertIsDisplayed()
            fun confirmClose() {
                compose.onNodeWithContentDescription("更多").performClick()
                compose.onNodeWithText("关闭所选").performClick()
                compose.onAllNodesWithText("关闭所选").onLast().performClick()
            }
            confirmClose()
            compose.waitUntil(10_000) { compose.onNodeWithText("更新到 #42 时中断", substring = true).isDisplayed() }
            compose.onNodeWithText("关闭").performClick()
            compose.onNodeWithText("已选择 1 条").assertIsDisplayed()
            compose.onNodeWithText("First task").assertDoesNotExist()
            confirmClose()
            compose.waitUntil(8_000) { attempts.get() == 2 && compose.onNodeWithText("Issues").isDisplayed() }
            compose.onNodeWithText("Second task").assertDoesNotExist()
            assertEquals(1, server.requests.count { it == "PATCH /repos/fixture/bulk/issues/41" })
        }
    }

    @Test fun addingLabelsToSelectedPullsPreservesUnrelatedLabels() {
        val screen = Screen.Issues("fixture", "bulk-pulls", true)
        val applied = AtomicInteger()
        LoopbackApi { method, path, body ->
            when {
                path == "/repos/fixture/bulk-pulls" -> 200 to """{"permissions":{"push":true}}"""
                path.startsWith("/repos/fixture/bulk-pulls/pulls?") -> 200 to """[{"id":46,"number":46,"title":"Fix card","labels":[{"name":"existing"}]}]"""
                path.startsWith("/repos/fixture/bulk-pulls/labels?") -> 200 to """[{"name":"mobile"}]"""
                method == "POST" && path.endsWith("/issues/46/labels") && "mobile" in body -> {
                    applied.incrementAndGet()
                    200 to """[{"name":"existing"},{"name":"mobile"}]"""
                }
                else -> 404 to "{}"
            }
        }.use { server ->
            compose.runOnUiThread {
                Net.apiProxy = server.base
                Session.signIn("browse-loopback-fixture", User(login = fixtureLogin))
                nav.push(screen)
            }
            mount { IssuesScreen(screen.owner, screen.name, screen.pulls) }
            compose.waitUntil(10_000) { compose.onNodeWithText("Fix card").isDisplayed() }
            compose.onNodeWithContentDescription("更多").performClick()
            compose.waitUntil(5_000) { compose.onNodeWithText("批量编辑").isDisplayed() }
            compose.onNodeWithText("批量编辑").performClick()
            compose.onNodeWithText("选择已加载的 1 条").performClick()
            compose.onNodeWithContentDescription("更多").performClick()
            compose.onNodeWithText("添加标签").performClick()
            compose.waitUntil(5_000) { compose.onNodeWithText("mobile").isDisplayed() }
            compose.onNodeWithText("确定").assertIsNotEnabled()
            compose.onNodeWithText("mobile").performClick()
            compose.onNodeWithText("确定").performClick()
            assertEquals(0, applied.get())
            compose.onAllNodesWithText("添加标签").onLast().performClick()
            compose.waitUntil(8_000) { applied.get() == 1 && compose.onNodeWithText("Pull Requests").isDisplayed() }
            assertFalse(server.requests.any { it.startsWith("PUT ") })
        }
    }

    @Test fun missingLabelIsOnlyAcceptedAfterCheckingTheActualIssue() {
        LoopbackApi { method, path, _ ->
            when {
                method == "GET" && path.endsWith("/issues/61") -> 200 to """{"number":61,"labels":[{"name":"keep"}]}"""
                method == "GET" && path.endsWith("/issues/62") -> 200 to """{"number":62,"labels":[{"name":"target"}]}"""
                else -> 404 to "{}"
            }
        }.use { server ->
            compose.runOnUiThread {
                Net.apiProxy = server.base
                Session.signIn("browse-loopback-fixture", User(login = fixtureLogin))
            }
            val edit = IssueBatchEdit(BatchAction.RemoveLabel, listOf("target"))
            kotlinx.coroutines.runBlocking {
                edit.apply("fixture", "bulk-missing", false, BatchTarget(61, "open", false))
                val failure = runCatching { edit.apply("fixture", "bulk-missing", false, BatchTarget(62, "open", false)) }.exceptionOrNull()
                assertEquals(404, (failure as? ApiException)?.code)
            }
            assertEquals(2, server.requests.count { it.startsWith("DELETE ") && it.endsWith("/labels/target") })
            assertEquals(2, server.requests.count { it.startsWith("GET /repos/fixture/bulk-missing/issues/") })
        }
    }

    @Test fun readOnlyRepositoryNeverOffersBulkEditing() {
        val screen = Screen.Issues("fixture", "bulk-readonly", false)
        LoopbackApi { _, path, _ ->
            when {
                path == "/repos/fixture/bulk-readonly" -> 200 to """{"permissions":{"pull":true}}"""
                path.startsWith("/repos/fixture/bulk-readonly/issues?") -> 200 to """[{"id":51,"number":51,"title":"Read only"}]"""
                else -> 404 to "{}"
            }
        }.use { server ->
            compose.runOnUiThread {
                Net.apiProxy = server.base
                Session.signIn("browse-loopback-fixture", User(login = fixtureLogin))
                nav.push(screen)
            }
            mount { IssuesScreen(screen.owner, screen.name, screen.pulls) }
            compose.waitUntil(10_000) { compose.onNodeWithText("Read only").isDisplayed() }
            compose.onNodeWithContentDescription("更多").performClick()
            compose.onNodeWithText("管理标签").assertIsDisplayed()
            compose.onNodeWithText("批量编辑").assertDoesNotExist()
        }
    }

    @Test fun watchedRepositoriesCanUnwatchAndRestore() {
        LoopbackApi { method, path, _ ->
            when {
                path.startsWith("/user/subscriptions?") -> 200 to """[{"id":31,"name":"watched","full_name":"fixture/watched","owner":{"login":"fixture"}}]"""
                path == "/repos/fixture/watched/subscription" && method == "DELETE" -> 204 to ""
                path == "/repos/fixture/watched/subscription" && method == "PUT" -> 200 to """{"subscribed":true,"ignored":false}"""
                else -> 404 to "{}"
            }
        }.use { server ->
            compose.runOnUiThread {
                Net.apiProxy = server.base
                Session.signIn("browse-loopback-fixture", User(login = fixtureLogin))
                nav.push(Screen.WatchedRepositories)
            }
            mount { WatchedRepositoriesScreen() }
            compose.waitUntil(10_000) { compose.onNodeWithText("取消订阅").isDisplayed() }
            compose.onNodeWithText("取消订阅").performClick()
            compose.onAllNodesWithText("取消订阅").onLast().performClick()
            compose.waitUntil(10_000) { compose.onNodeWithText("恢复订阅").isDisplayed() }
            compose.onNodeWithText("恢复订阅").performClick()
            compose.waitUntil(10_000) { compose.onNodeWithText("取消订阅").isDisplayed() }
            assertEquals(1, server.requests.count { it == "DELETE /repos/fixture/watched/subscription" })
            assertEquals(1, server.requests.count { it == "PUT /repos/fixture/watched/subscription" })
        }
    }

    @Test fun pullHistoryIncludesCommitsAfterTheFirstHundred() {
        val screen = Screen.PullCommits("fixture", "large-pr", 13)
        val commits = (1..100).joinToString(",", "[", "]") { index ->
            """{"sha":"${index.toString(16).padStart(40, '0')}","commit":{"message":"Change $index"}}"""
        }
        LoopbackApi { _, path, _ ->
            when {
                path.endsWith("/commits?per_page=100&page=1") -> 200 to commits
                path.endsWith("/commits?per_page=100&page=2") -> 200 to """[{"sha":"abcdef0","commit":{"message":"Latest change"}}]"""
                else -> 200 to "[]"
            }
        }.use { server ->
            compose.runOnUiThread { Net.apiProxy = server.base; nav.push(screen) }
            mount { if (nav.top.screen == screen) CommitsScreen(screen.owner, screen.name, null, null, pullNumber = screen.number) }
            compose.waitUntil(10_000) { compose.onNodeWithText("Latest change").isDisplayed() }
            compose.onNodeWithText("提交 (101)").assertIsDisplayed()
            compose.onNodeWithText("列表").performClick()
            compose.onNodeWithText("Latest change").performClick()
            compose.runOnIdle { assertEquals(Screen.CommitDetail(screen.owner, screen.name, "abcdef0"), nav.top.screen) }
            assertEquals(2, server.requests.count { "/pulls/13/commits?" in it })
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
                    """[{"sha":"1234567","commit":{"message":"Topic only","author":{"name":"octocat"}},"parents":[{"sha":"1111111"}]},
                        {"sha":"1111111","commit":{"message":"Earlier change","author":{"name":"小明"}}}]"""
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
            val title = compose.onNodeWithText("Topic only", useUnmergedTree = true).getUnclippedBoundsInRoot()
            val initial = compose.onNodeWithText("O", useUnmergedTree = true).assertIsDisplayed().getUnclippedBoundsInRoot()
            assertTrue(initial.right < title.left)
            compose.onNodeWithText("小", useUnmergedTree = true).assertIsDisplayed()
            compose.onNodeWithText("列表").performClick()
            compose.onNodeWithText("O", useUnmergedTree = true).assertDoesNotExist()
            compose.onNodeWithText("Earlier change").assertIsDisplayed()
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

    @Test fun unavailableShortcutsAreHiddenAndCodeSearchStaysInTheRepository() {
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
            compose.onNodeWithText("Pull Requests").assertIsDisplayed()
            compose.onNodeWithText("Wiki").assertDoesNotExist()
            compose.onNodeWithText("Issues").assertDoesNotExist()
            compose.onNodeWithText(tr("讨论")).assertDoesNotExist()
            compose.onNodeWithText(tr("项目")).assertDoesNotExist()
            compose.onNodeWithText(tr("安全告警")).assertDoesNotExist()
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
            compose.waitUntil(15_000) {
                compose.onAllNodesWithText("共 12 周，提交 154 次", substring = true).onFirst().isDisplayed()
            }
            compose.onNodeWithText("自定义").assertIsDisplayed()
            compose.onNodeWithText("自定义").performClick()
            val start = compose.onNodeWithContentDescription("开始日期（UTC）")
            start.assertIsDisplayed()
            compose.onNodeWithContentDescription("结束日期（UTC，含当天）").assertIsDisplayed()
            start.performClick().assertIsFocused()
            start.performTextReplacement("")
            start.assertIsFocused()
            compose.onNodeWithText("请检查日期范围").assertExists()
            start.performTextInput(firstWeek.toString())
            compose.waitUntil(8_000) { compose.onNodeWithText("所选日期：$firstWeek", substring = true).isDisplayed() }
            start.assertIsFocused()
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
            compose.onNodeWithText("搜索用户名或姓名").performTextInput("@Mona")
            compose.onNodeWithText("monalisa").assertExists()
            assertFalse(server.requests.any { it.contains("author=") })
            compose.onNodeWithText("在整个仓库中查找 @mona").performClick()
            compose.waitUntil(10_000) { compose.onNodeWithText("@mona 在默认分支提交了 1 次").isDisplayed() }
            compose.onNodeWithText("默认分支共 1 次提交").assertIsDisplayed()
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
            val events = "GET /users/$fixtureLogin/events/orgs/tools?"
            assertFalse(server.requests.any { it.startsWith(events) })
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
            assertEquals(1, server.requests.count { it.startsWith(events) })
            assertEquals(1, server.requests.count { it.startsWith("GET /orgs/tools/repos?") })
            compose.runOnIdle {
                nav.select(Tab.Repos, nowMs = 1_000)
                nav.select(Tab.Repos, nowMs = 1_150)
            }
            compose.waitUntil(10_000) { first.isDisplayed() }
        }
    }

    private fun assertRepositoryMargins(label: String) {
        val list = compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.ScrollToIndex)).getUnclippedBoundsInRoot()
        val row = compose.onNode(hasClickAction() and hasText(label)).getUnclippedBoundsInRoot()
        assertEquals(16f, (row.left - list.left).value, 0.5f)
        assertEquals(16f, (list.right - row.right).value, 0.5f)
    }

    @Test fun addFavoritesKeepsMarginsForOwnedStarredAndSearchResults() {
        fun repo(id: Int, name: String) =
            """{"id":$id,"name":"$name","full_name":"demo/$name","owner":{"login":"demo"}}"""
        LoopbackApi { _, path, _ ->
            when {
                path.startsWith("/user/repos?") -> 200 to "[${repo(1, "mine")}]"
                path.substringBefore('?').endsWith("/starred") -> 200 to "[${repo(2, "starred")}]"
                path.startsWith("/search/repositories?") -> 200 to """{"total_count":1,"items":[${repo(3, "found")}]}"""
                else -> 200 to "[]"
            }
        }.use { server ->
            compose.runOnUiThread { Net.apiProxy = server.base }
            mount { AddFavoritesScreen() }
            compose.waitUntil(10_000) { compose.onNodeWithText("demo/mine").isDisplayed() && compose.onNodeWithText("demo/starred").isDisplayed() }
            assertRepositoryMargins("demo/mine")
            assertRepositoryMargins("demo/starred")
            compose.onNode(hasSetTextAction()).performTextInput("found")
            compose.waitUntil(10_000) { compose.onNodeWithText("demo/found").isDisplayed() }
            assertRepositoryMargins("demo/found")
        }
    }

    @Test fun repositoriesRefreshOnPullAndReuseTheListOnReturn() {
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
                assertRepositoryMargins("demo / widget")
                assertEquals(1, reads.get())
                assertFalse(server.requests.any { it.startsWith("GET /user/orgs?") })
                // 单击不刷新，双击只回顶。下拉刷新才需要重新请求健康的首页。
                compose.runOnIdle { nav.select(Tab.Repos, nowMs = 1_000) }
                compose.runOnIdle { nav.select(Tab.Repos, nowMs = 1_150) }
                compose.waitForIdle()
                assertEquals(1, reads.get())
                compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.ScrollToIndex)).performTouchInput { swipeDown() }
                compose.waitUntil(8_000) { reads.get() == 2 }
                compose.onNodeWithText("Version 1").assertIsDisplayed()
                compose.onNode(progress).assertIsDisplayed()
                release.countDown()
                compose.waitUntil(5_000) { compose.onNodeWithText("Version 2").isDisplayed() }
                compose.runOnIdle { nav.select(Tab.Home) }
                compose.waitForIdle()
                compose.runOnIdle { nav.select(Tab.Repos) }
                compose.onNodeWithText("Version 2").assertIsDisplayed()
                assertEquals(2, reads.get())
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
                compose.runOnIdle {
                    BrowseCache.expire(repoGroup("cached", "docs"))
                    nav.push(repository)
                }
                compose.waitUntil(5_000) { metadata.get() == 2 && documents.get() == 2 }
                assertContent(1)
                compose.onNode(progress).assertDoesNotExist()
                release.countDown()
                assertContent(2)
                compose.runOnIdle { nav.push(Screen.Commits("cached", "docs", null)) }
                compose.waitForIdle()
                compose.runOnIdle { nav.pop() }
                // 立即从子页面返回时复用刚刷新的两份内容。
                assertContent(2)
                assertEquals(2, metadata.get())
                assertEquals(2, documents.get())
                compose.runOnIdle { nav.pop() }
                compose.waitForIdle()
                compose.runOnIdle {
                    BrowseCache.expire(repoGroup("cached", "docs"))
                    nav.push(repository)
                }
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
        val category = """{"id":"cat","name":"Q&A","emoji":":question:","isAnswerable":true}"""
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
            compose.onNodeWithContentDescription("搜索已加载的讨论").performTextInput("octo #7")
            compose.onNodeWithText("匹配 1/2").assertIsDisplayed()
            compose.onNodeWithText("#8").assertDoesNotExist()
            compose.onNodeWithText("#7").assertIsDisplayed()
            compose.onNodeWithText("octo").assertIsDisplayed()
            compose.onNodeWithText("已关闭").assertIsDisplayed()
            compose.onNodeWithText("Usage · examples").assertIsDisplayed()
            compose.onNodeWithText("❓ Q&A").assertIsDisplayed()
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

    private fun pickEmoji(name: String) {
        compose.onNodeWithContentDescription("搜索表情").performTextReplacement(name)
        compose.onNodeWithContentDescription(":$name:").assertIsDisplayed().performClick()
    }

    @Test fun plainTextEmojiReplacesOnlyTheSelectionAndCancellingDoesNothing() {
        val text = mutableStateOf("Hello world!")
        mount {
            com.mobilegh.ui.components.GhField(text.value, { text.value = it }, "标题", allowEmoji = true)
        }
        val field = compose.onNode(hasSetTextAction())
        field.performTextInputSelection(TextRange(6, 11))
        val button = compose.onNodeWithContentDescription("在标题中插入表情")
        button.performClick()
        compose.onNodeWithContentDescription("关闭").performClick()
        compose.runOnIdle { assertEquals("Hello world!", text.value) }
        button.performClick()
        pickEmoji("otter")
        compose.runOnIdle { assertEquals("Hello 🦦!", text.value) }
        button.performClick()
        pickEmoji("rocket")
        compose.runOnIdle { assertEquals("Hello 🦦🚀!", text.value) }
    }

    @Test fun issueEmojiTravelsFromQuickReplyToFullscreenAndEditRequests() {
        val path = "/repos/octo/emoji/issues/47"
        val page = Screen.IssueDetail("octo", "emoji", 47, false)
        fun comment(text: String) = """{"id":81,"user":{"login":"$fixtureLogin"},"body":"$text","body_html":"<p>$text</p>"}"""
        LoopbackApi { method, target, _ ->
            when {
                target == path -> 200 to """{"id":47,"number":47,"title":"Emoji issue","state":"open","body_html":"<p>Test</p>"}"""
                target == "/repos/octo/emoji" -> 200 to """{"id":9,"name":"emoji","owner":{"login":"octo"}}"""
                method == "POST" && target == "$path/comments" -> 201 to comment("A🦦🚀B")
                method == "PATCH" && target == "/repos/octo/emoji/issues/comments/81" -> 200 to comment("A🦔B")
                target.startsWith("$path/") -> 200 to "[]"
                target == "/graphql" -> 200 to """{"data":{}}"""
                else -> 404 to "{}"
            }
        }.use { server ->
            openAsFixture(server, page)
            val store = Drafts.store(compose.activity)
            val key = "comment:octo/emoji:47"
            store.save(fixtureLogin, key, DraftValue(body = "A"))
            mount { IssueDetailScreen("octo", "emoji", 47, false) }
            val quick = compose.onNodeWithContentDescription("在评论中插入表情")
            compose.waitUntil(10000) { quick.isDisplayed() }
            quick.performClick()
            pickEmoji("otter")
            compose.onNodeWithText("A🦦").performClick()
            val field = compose.onNode(hasSetTextAction() and hasAnyAncestor(isDialog()))
            field.performTextInput("B")
            field.performTextInputSelection(TextRange(3))
            compose.onNodeWithContentDescription("插入表情").performClick()
            pickEmoji("rocket")
            compose.onNode(hasSetTextAction() and hasText("A🦦🚀B")).assertIsDisplayed()
            compose.onNodeWithContentDescription("关闭").performClick()
            compose.onNodeWithText("A🦦🚀B").assertIsDisplayed()
            assertTrue(server.requests.none { it == "POST $path/comments" })
            compose.onNodeWithContentDescription("发表评论").performClick()
            compose.waitUntil(10000) {
                compose.onNodeWithText("写评论…").isDisplayed() && compose.onNodeWithText("A🦦🚀B").isDisplayed()
            }
            fun sent(prefix: String) = server.requestBodies.single { it.startsWith(prefix) }
                .removePrefix(prefix)
            assertEquals("""{"body":"A🦦🚀B"}""", sent("POST $path/comments "))
            assertTrue(store.load(fixtureLogin, key).empty)
            val menus = compose.onAllNodesWithContentDescription("更多")
            val bottomMenu = menus.fetchSemanticsNodes().withIndex().maxBy { it.value.boundsInRoot.top }.index
            menus[bottomMenu].assertIsDisplayed().performClick()
            compose.waitUntil(5000) { compose.onNodeWithText("编辑").isDisplayed() }
            compose.onNodeWithText("编辑").performClick()
            field.performTextInputSelection(TextRange(1, 5))
            compose.onNodeWithContentDescription("插入表情").performScrollTo().performClick()
            pickEmoji("hedgehog")
            compose.onNodeWithText("保存").performClick()
            compose.waitUntil(10000) { compose.onNodeWithText("A🦔B").isDisplayed() && !compose.onNodeWithText("编辑评论").isDisplayed() }
            assertEquals("""{"body":"A🦔B"}""", sent("PATCH /repos/octo/emoji/issues/comments/81 "))
        }
    }

    @Test fun issueRestoresFirstPageAndLoadsLaterEmojiCommentsOnDemand() {
        val page = Screen.IssueDetail("cached", "issues", 3, false)
        val path = "/repos/cached/issues/issues/3"
        fun comments(numbers: IntRange) = numbers.joinToString(",", "[", "]") { number ->
            val emoji = if (number == 101) "<g-emoji alias='otter'>🦦</g-emoji>" else ""
            """{"id":$number,"body":"Comment $number","body_html":"<p>Comment $number$emoji</p>"}"""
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
                val timeline = compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.ScrollToIndex))
                fun hasComment(id: Int) = timeline.fetchSemanticsNode().config[SemanticsProperties.IndexForKey]("c$id") >= 0
                compose.waitUntil(10_000) { hasComment(100) }
                assertFalse(hasComment(101))
                assertEquals(visit, server.requests.count { it.startsWith("GET $path/comments?") && it.endsWith("&page=2") })
                timeline.performScrollToKey("conversation-pages")
                compose.onNodeWithText("加载更多评论").assertIsDisplayed().performClick()
                compose.waitUntil(10_000) { hasComment(101) }
                timeline.performScrollToKey("c101")
                compose.onNodeWithText("Comment 101🦦").assertIsDisplayed()
            }
            assertEquals(1, server.requests.count { it == "GET $path" })
            assertEquals(1, server.requests.count { it.startsWith("GET $path/comments?") && it.endsWith("&page=1") })
            assertEquals(2, server.requests.count { it.startsWith("GET $path/comments?") && it.endsWith("&page=2") })
        }
    }

    private fun openAsFixture(server: LoopbackApi, target: Screen) = compose.runOnUiThread {
        Net.apiProxy = server.base
        Session.signIn("browse-loopback-fixture", User(login = fixtureLogin))
        nav.push(target)
    }

    @Test fun codespaceDetailsCheckRemoteStateAndRequireDeletionConfirmation() {
        val record = """{"id":17,"name":"blue-sky-17","display_name":"Fixture workspace","owner":{"login":"$fixtureLogin"},
            "repository":{"full_name":"octo/mobile"},"state":"Available","git_status":{"ref":"feature/ui","has_uncommitted_changes":true}}"""
        LoopbackApi { method, path, _ ->
            when {
                method != "GET" -> 403 to "{}"
                path.startsWith("/user/codespaces?") -> 200 to """{"total_count":1,"codespaces":[$record]}"""
                path == "/user/codespaces/blue-sky-17" -> 200 to record
                else -> 404 to "{}"
            }
        }.use { server ->
            openAsFixture(server, Screen.Codespaces())
            mount { CodespacesScreen(null, null, null) }
            compose.waitUntil(10_000) { compose.onNodeWithText("Fixture workspace").isDisplayed() }
            compose.onNodeWithText("Fixture workspace").performClick()
            compose.waitUntil(10_000) { compose.onNodeWithText("有未提交或未推送的更改").isDisplayed() }
            compose.onNodeWithText("删除").performClick()
            compose.onNodeWithText("删除工作区？").assertIsDisplayed()
            compose.onNodeWithText("永久删除").assertIsNotEnabled()
            assertTrue(server.requests.none { it.startsWith("DELETE") })
        }
    }

    @Test fun cachedMarketplaceActionLinksToTheNativeRepository() {
        val listing = MarketItem("Example build", "build-fixture", "Compile a project", null, true)
        val action = MarketDetails(listing, "octo", "octo/build", "<p>Build example</p>", listOf("Build"),
            listOf("v4", "v3"), "octo/build@", emptyList(), emptyList(), null, 3)
        val target = Screen.Marketplace(true, slug = listing.slug)
        compose.runOnUiThread {
            nav.push(target)
            BrowseCache.slot<MarketDetails>("marketplace", "market:true:${listing.slug}")!!.save(action)
        }
        mount { if (nav.top.screen == target) MarketplaceScreen(true, "", listing.slug) }
        compose.waitUntil(10_000) { compose.onNodeWithText("复制用法示例").isDisplayed() }
        compose.onNodeWithText("v4").performClick()
        compose.onNodeWithText("v3").performClick()
        compose.onNodeWithText("v3").assertIsDisplayed()
        compose.onNodeWithText("octo/build").performClick()
        compose.runOnIdle { assertEquals(Screen.Repo("octo", "build"), nav.top.screen) }
    }

    @Test fun inlineCommitCommentPostsTheRealDiffPosition() {
        val root = "/repos/octo/diff/commits/abc1234"
        val commit = """{"sha":"abc1234","files":[{"filename":"Main.kt","additions":1,"deletions":1,"changes":2,
            "patch":"@@ -10 +10 @@\n-oldValue\n+newValue"}]}"""
        val writes = AtomicInteger()
        LoopbackApi { method, path, _ ->
            when {
                path == "/repos/octo/diff" -> 200 to """{"name":"diff","permissions":{"pull":true}}"""
                path == root -> 200 to commit
                path == "$root/comments" && method == "POST" -> {
                    writes.incrementAndGet()
                    201 to """{"id":41}"""
                }
                path.startsWith("$root/comments?") -> 200 to if (writes.get() == 0) "[]" else
                    """[{"id":41,"path":"Main.kt","line":10,"body":"Inline feedback","user":{"login":"$fixtureLogin"}}]"""
                else -> 404 to "{}"
            }
        }.use { server ->
            openAsFixture(server, Screen.CommitConversation("octo", "diff", "abc1234"))
            mount { CommitConversationScreen("octo", "diff", "abc1234") }
            compose.waitUntil(10_000) { compose.onNodeWithContentDescription("添加行内评论").isDisplayed() }
            compose.onNodeWithContentDescription("添加行内评论").performClick()
            compose.waitUntil(10_000) { compose.onNodeWithText("Main.kt").isDisplayed() }
            compose.onNodeWithText("Main.kt").performClick()
            compose.waitUntil(10_000) { compose.onNodeWithText("newValue").isDisplayed() }
            compose.onNodeWithText("newValue").performClick()
            compose.onNode(hasSetTextAction()).performTextInput("Inline feedback")
            compose.onNodeWithText("保存").performClick()
            compose.waitUntil(10_000) { compose.onNodeWithText("Main.kt#L10").isDisplayed() }
            val request = server.requestBodies.single { it.startsWith("POST $root/comments ") }
            assertTrue(request.contains("\"position\":2"))
            assertTrue(request.contains("\"path\":\"Main.kt\""))
        }
    }

    @Test fun orgTeamsOpenMembersAndInheritedRolesAreReadOnly() {
        val team = """"name":"Mobile team","slug":"mobile","privacy":"VISIBLE""""
        val page = """"totalCount":1,"pageInfo":{"hasNextPage":false}"""
        LoopbackApi { _, path, body ->
            val child = body.contains("CHILD_TEAM")
            val login = if (child) "inherited-user" else "direct-user"
            val rows = when {
                body.contains("query OrgTeams") -> """"viewerCanCreateTeams":true,"teams":{$page,"nodes":[{$team}]}"""
                body.contains("query OrgTeamMembers") -> """"team":{$team,"viewerCanAdminister":true,"members":{$page,
                    "edges":[{"role":"MEMBER","node":{"login":"$login"}}]}}"""
                else -> null
            }
            if (path == "/graphql" && rows != null) 200 to """{"data":{"viewer":{"login":"$fixtureLogin"},"organization":{"login":"octo",$rows}}}"""
            else 404 to "{}"
        }.use { server ->
            openAsFixture(server, Screen.OrgTeams("octo"))
            mount {
                val target = nav.top.screen as Screen.OrgTeams
                androidx.compose.runtime.key(target) { OrgTeamsScreen(target.org, target.slug) }
            }
            compose.waitUntil(10_000) { compose.onNodeWithText("Mobile team").isDisplayed() }
            compose.onNodeWithText("Mobile team").performClick()
            compose.waitUntil(10_000) { compose.onNodeWithText("添加成员").isDisplayed() }
            compose.onNodeWithText("子团队成员").performClick()
            compose.waitUntil(10_000) { compose.onNodeWithText("只读").isDisplayed() }
            compose.onNodeWithText("添加成员").assertDoesNotExist()
            assertTrue(server.requestBodies.any { it.contains("CHILD_TEAM") })
        }
    }

    @Test fun insufficientEnterpriseScopeDoesNotRequestPolicies() {
        LoopbackApi { _, _, _ -> 403 to "{}" }.use { server ->
            compose.runOnUiThread {
                Net.apiProxy = server.base
                Session.signIn("browse-loopback-fixture", User(login = fixtureLogin), scopes = setOf("repo"))
                nav.push(Screen.EnterprisePolicies("octo"))
            }
            mount { EnterprisePoliciesScreen("octo") }
            compose.onNodeWithText("当前令牌缺少 admin:enterprise 权限").assertIsDisplayed()
            assertTrue(server.requests.none { it.contains("/enterprises/") })
        }
    }

    @Test fun transferChecksBothRepositoriesAndNavigatesToTheNewIssueNumber() {
        val source = Screen.IssueDetail("octo", "old", 7, false)
        val issue = "/repos/octo/old/issues/7"
        val attributes = """"visibility":"PUBLIC","viewerPermission":"WRITE","isArchived":false,"isDisabled":false,"hasIssuesEnabled":true"""
        LoopbackApi { _, path, body ->
            when {
                path == issue -> 200 to """{"id":71,"number":7,"node_id":"issue7","title":"Move this","state":"open"}"""
                path == "/repos/octo/old" -> 200 to """{"name":"old","owner":{"login":"octo"},"permissions":{"push":true}}"""
                path.startsWith("$issue/") -> 200 to "[]"
                path == "/graphql" && body.contains("TransferTargets") -> 200 to """{"data":{
                    "source":{"id":"src","nameWithOwner":"octo/old","issue":{"id":"issue7","state":"OPEN"},$attributes},
                    "target":{"id":"dst","nameWithOwner":"octo/new",$attributes}}}"""
                path == "/graphql" && body.contains("MoveIssue") -> 200 to """{"data":{"transferIssue":{"issue":{"number":25,"repository":{"id":"dst","nameWithOwner":"octo/new"}}}}}"""
                else -> 404 to "{}"
            }
        }.use { server ->
            openAsFixture(server, source)
            mount { if (nav.top.screen == source) IssueDetailScreen("octo", "old", 7, false) }
            compose.waitUntil(10_000) { compose.onNodeWithText("Move this").isDisplayed() }
            compose.onAllNodesWithContentDescription("更多").onLast().performClick()
            compose.waitUntil(10_000) { compose.onNodeWithText("转移 Issue").isDisplayed() }
            compose.onNodeWithText("转移 Issue").performClick()
            compose.onNode(hasSetTextAction() and hasAnyAncestor(isDialog())).performTextInput("new")
            compose.onNodeWithText("下一步").performClick()
            assertTrue(server.requestBodies.none { it.contains("MoveIssue") })
            compose.onNodeWithText("确认转移").performClick()
            compose.waitUntil(10_000) { compose.runOnIdle { nav.top.screen == Screen.IssueDetail("octo", "new", 25, false) } }
            assertEquals(1, server.requestBodies.count { it.contains("MoveIssue") })
        }
    }

    @Test fun projectRoadmapAndLocalRuleOnlyWriteAfterPreviewConfirmation() {
        val id = "fixture-project-${System.nanoTime()}"
        val options = listOf(ProjectOption("from", "Waiting", ProjectColor.Gray), ProjectOption("to", "Done", ProjectColor.Green))
        val status = ProjectField("field", "Status", "SINGLE_SELECT", options)
        val task = ProjectItem("task", ProjectItemType.Issue, false, "Scheduled change", state = "CLOSED", stateReason = "COMPLETED")
            .withSingleSelect(status, options[0])
        val detail = ProjectDetail(id, 7, "Release plan", null, false, "", true,
            listOf(status, ProjectField("start", "Start", "DATE"), ProjectField("end", "End", "DATE")),
            emptyList(), DiscussionPage(listOf(task, task.copy(id = "second-task", title = "Other change")), null, false, 2))
        val attempts = AtomicInteger()
        LoopbackApi { _, _, body ->
            val taskId = if (body.contains("second-task")) "second-task" else "task"
            when {
                body.contains("query ProjectWorkflows") -> 200 to """{"data":{"node":{"id":"$id","viewerCanUpdate":true,"closed":false,
                    "fields":{"nodes":[{"name":"Status","id":"field","options":[{"id":"from","name":"Waiting"},{"id":"to","name":"Done"}]}]},
                    "workflows":{"nodes":[{"id":"actual","name":"Auto-close","enabled":true}],"pageInfo":{"hasNextPage":false}}}}}"""
                body.contains("query CheckRuleItem") -> 200 to """{"data":{"node":{"id":"$taskId","isArchived":false,"project":{"id":"$id","closed":false,"viewerCanUpdate":true},
                    "content":{"__typename":"Issue","issueState":"CLOSED","stateReason":"COMPLETED"},
                    "fieldValues":{"nodes":[{"optionId":"from","field":{"id":"field"}}]}}}}"""
                body.contains("mutation ApplyRule") && taskId == "second-task" && attempts.incrementAndGet() == 1 ->
                    200 to """{"data":null,"errors":[{"message":"Fixture conflict"}]}"""
                body.contains("mutation ApplyRule") -> 200 to """{"data":{"updateProjectV2ItemFieldValue":{"projectV2Item":{"id":"$taskId",
                    "fieldValues":{"nodes":[{"optionId":"to","field":{"id":"field"}}]}}}}}"""
                else -> 404 to "{}"
            }
        }.use { server ->
            openAsFixture(server, Screen.ProjectDetail(id, detail.title))
            mount {
                if (nav.top.screen is Screen.ProjectWorkflows) ProjectWorkflowsScreen(id, detail.title)
                else ProjectDetailScreen(id, detail.title) { detail }
            }
            compose.waitUntil(10_000) { compose.onNodeWithText("路线图").isDisplayed() }
            compose.onNodeWithText("路线图").performClick()
            compose.waitUntil(10_000) { compose.onNodeWithText("未排期").isDisplayed() }
            compose.onAllNodesWithContentDescription("更多").onLast().performClick()
            compose.onNodeWithText("自动化规则").performClick()
            compose.waitUntil(10_000) { compose.onNodeWithText("Auto-close").isDisplayed() }
            compose.onNodeWithText("设置规则").performClick()
            compose.onNodeWithText("启用预览").performClick()
            compose.runOnIdle { nav.pop() }
            compose.waitUntil(10_000) { compose.onNodeWithText("查看符合本机规则的 2 项").isDisplayed() }
            compose.onNodeWithText("查看符合本机规则的 2 项").performClick()
            assertTrue(server.requestBodies.none { it.contains("mutation") })
            compose.onNodeWithText("应用到 2 项").performClick()
            compose.waitUntil(10_000) { compose.onNodeWithText("Fixture conflict", substring = true).isDisplayed() }
            compose.onNodeWithText("应用到 1 项").performClick()
            compose.waitUntil(10_000) { !compose.onNodeWithText("更新 GitHub 项目字段？").isDisplayed() }
            compose.onNodeWithText("查看符合本机规则的 1 项").assertDoesNotExist()
            assertEquals(1, server.requestBodies.count { it.contains("mutation ApplyRule") && !it.contains("second-task") })
            assertEquals(2, attempts.get())
        }
    }

    private fun mount(content: @androidx.compose.runtime.Composable () -> Unit) = compose.setContent {
        CompositionLocalProvider(LocalNav provides nav, LocalEntry provides nav.top) {
            MobileGhTheme { content() }
        }
    }
}
