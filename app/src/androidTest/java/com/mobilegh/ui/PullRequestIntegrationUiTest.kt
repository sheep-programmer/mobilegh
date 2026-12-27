package com.mobilegh.ui

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.Density
import androidx.compose.material3.Text
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.mobilegh.data.GitHubStarList
import com.mobilegh.data.OrganizationDirectory
import com.mobilegh.data.Repo
import com.mobilegh.data.Session
import com.mobilegh.data.StarListCache
import com.mobilegh.data.User
import com.mobilegh.data.UserLists
import com.mobilegh.nav.Loader
import com.mobilegh.nav.LocalEntry
import com.mobilegh.nav.LocalNav
import com.mobilegh.nav.Navigator
import com.mobilegh.nav.Pager
import com.mobilegh.ui.components.PagedList
import com.mobilegh.ui.screens.RepoScreen
import com.mobilegh.ui.screens.LIST_SORTS
import com.mobilegh.ui.screens.SortBar
import com.mobilegh.ui.screens.StarSearchControls
import com.mobilegh.ui.screens.StarredRepoPage
import com.mobilegh.ui.screens.autoPageStarFeed
import com.mobilegh.ui.screens.rememberSharedListBrowser
import com.mobilegh.ui.screens.resetListBrowsers
import com.mobilegh.ui.theme.MobileGhTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

/** PR #2/#3/#4 的设备 UI 回归；所有数据都是本地 fixture，不写 GitHub。 */
@RunWith(AndroidJUnit4::class)
class PullRequestIntegrationUiTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private var navigator: Navigator? = null

    @After fun cleanUp() {
        compose.runOnUiThread {
            navigator?.dispose()
            navigator = null
            if (Session.login == TEST_LOGIN) Session.signOut()
        }
    }

    private fun signInFixture(): Navigator {
        Session.signIn("local-fixture-token", User(login = TEST_LOGIN))
        return Navigator().also { navigator = it }
    }

    private fun seedStarFeed(
        nav: Navigator,
        repos: List<Repo> = emptyList(),
        query: String = "",
        descending: Boolean = true,
        revision: Long = StarListCache.starRevision,
        fetch: suspend (Int, Boolean) -> List<Repo> = { _, _ -> error("Unexpected Star feed request") },
    ) {
        val key = "rl-starred:$TEST_LOGIN:$TEST_LOGIN:0:$descending:$query:true:session:${Session.generation}"
        nav.root.bag[key] = Pager(nav.root.scope, fetch = fetch).apply {
            restoreFrom(repos, pages = 1, ended = true)
        }
        nav.root.bag["$key:loaded-revision"] = longArrayOf(revision)
    }

    private fun seedStarLists(nav: Navigator, vararg lists: GitHubStarList) {
        val catalog = lists.toList()
        nav.root.bag["star-lists:$TEST_LOGIN:$TEST_LOGIN:${Session.generation}"] =
            Loader(nav.root.scope) { catalog }.apply { accept(catalog) }
    }

    private fun seedListDetail(nav: Navigator, listId: String, pager: Pager<Repo>) {
        val key = "rl-list:$TEST_LOGIN:$listId:true"
        nav.root.bag[key] = pager
        nav.root.bag["$key:loaded-revision"] = longArrayOf(UserLists.changes.value)
    }

    @Test fun sharedListBrowserIsClearedWhenTheAccountGenerationChanges() {
        val previousGeneration = Session.generation
        var initial: com.mobilegh.ui.screens.ListBrowserState? = null
        var current: com.mobilegh.ui.screens.ListBrowserState? = null
        try {
            compose.setContent {
                current = rememberSharedListBrowser("account-switch-test")
                if (initial == null) initial = current
            }
            compose.runOnIdle { current!!.input = "previous account query" }
            compose.runOnUiThread { Session.generation++ }
            compose.runOnIdle {
                assertTrue(current !== initial)
                assertEquals("", current!!.input)
                assertEquals("", current!!.query)
            }
        } finally {
            compose.runOnUiThread {
                Session.generation = previousGeneration
                resetListBrowsers()
            }
        }
    }

    @Test fun starListNameAndMetadataStayOnSeparateRowsAtLargeFonts() {
        val longName = "A very long Star list name whose metadata must not squeeze or overlap the title"
        val list = GitHubStarList("list-1", longName, "", true, "learning", TEST_LOGIN, 128)
        val repo = Repo(42, "Hello-World", "octocat/Hello-World", User(login = "octocat"))
        val nav = compose.runOnUiThread {
            signInFixture().also {
                seedStarFeed(it)
                seedStarLists(it, list)
                val detail = Pager<Repo>(it.root.scope).apply {
                    restoreFrom(listOf(repo), pages = 1, ended = true)
                }
                seedListDetail(it, list.id, detail)
            }
        }

        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                MobileGhTheme {
                    CompositionLocalProvider(LocalNav provides nav, LocalEntry provides nav.root) {
                        StarredRepoPage(TEST_LOGIN, "")
                    }
                }
            }
        }
        compose.onNodeWithText("列表").performClick()
        compose.onNode(hasScrollAction()).performScrollToNode(hasText(longName))
        val row = compose.onNodeWithText(longName).assertIsDisplayed()
        val title = compose.onNodeWithText(longName, useUnmergedTree = true).assertIsDisplayed()
        val metadata = compose.onNodeWithText("私有（128 个仓库）", useUnmergedTree = true).assertIsDisplayed()
        val titleBounds = title.getUnclippedBoundsInRoot()
        val metadataBounds = metadata.getUnclippedBoundsInRoot()
        assertTrue("列表标签不能压住名称：title=$titleBounds, metadata=$metadataBounds", metadataBounds.top >= titleBounds.bottom)
        row.performClick()
        compose.onNodeWithText("从列表移出仓库不会取消 Star。").assertIsDisplayed()
        val repoLabel = "${repo.owner.login} / ${repo.name}"
        compose.onNode(hasScrollAction()).performScrollToNode(hasText(repoLabel))
        compose.onNodeWithText(repoLabel).assertIsDisplayed()
        compose.onNodeWithContentDescription("更多").performClick()
        compose.onNodeWithText("移除").assertIsDisplayed()
    }

    @Test fun searchStatusKeepsDirectionVisibleAtLargeFonts() {
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                MobileGhTheme {
                    StarSearchControls(
                        input = "hello", query = "hello", index = 0, descending = true,
                        searching = true, status = "", onInput = {}, onApply = {}, onClear = {},
                        onPick = {}, onFlip = {},
                    )
                }
            }
        }
        compose.onNodeWithText("倒序").assertIsDisplayed()
    }

    @Test fun starFeedRowsStayBelowSearchAndSortWhenSwitchingTabs() {
        val repo = Repo(42, "layout-fixture", "octocat/layout-fixture", User(login = "octocat"))
        val list = GitHubStarList("reading", "Layout fixture list", "", false, "reading", TEST_LOGIN, 1)
        val nav = compose.runOnUiThread {
            signInFixture().also {
                seedStarFeed(it, repos = listOf(repo))
                seedStarLists(it, list)
            }
        }
        compose.setContent {
            MobileGhTheme {
                CompositionLocalProvider(LocalNav provides nav, LocalEntry provides nav.root) {
                    StarredRepoPage(TEST_LOGIN, "", isRootTab = true)
                }
            }
        }

        fun assertFeedLayout() {
            val search = compose.onNodeWithContentDescription("搜索已 Star 的仓库").assertIsDisplayed().getUnclippedBoundsInRoot()
            val sort = compose.onNodeWithText("倒序", useUnmergedTree = true).assertIsDisplayed().getUnclippedBoundsInRoot()
            val title = compose.onNodeWithText("octocat / layout-fixture").assertIsDisplayed().getUnclippedBoundsInRoot()
            assertTrue("Search must end before the sort row: search=$search, sort=$sort", search.bottom <= sort.top)
            assertTrue("Sort must end before the first repository: sort=$sort, title=$title", sort.bottom <= title.top)
        }

        assertFeedLayout()
        compose.onNodeWithText("列表").performClick()
        compose.onNodeWithText("Layout fixture list").assertIsDisplayed()
        compose.onNodeWithText("全部 Star").performClick()
        assertFeedLayout()
    }

    @Test fun starQueryAndDirectionSurviveAVisitToLists() {
        val list = GitHubStarList("reading", "Read later", "", false, "reading", TEST_LOGIN, 1)
        val repo = Repo(42, "sample", "octocat/sample", User(login = "octocat"))
        val nav = compose.runOnUiThread {
            signInFixture().also {
                seedStarFeed(it)
                seedStarFeed(it, query = "sample")
                seedStarFeed(it, listOf(repo), query = "sample", descending = false)
                seedStarLists(it, list)
            }
        }
        compose.setContent {
            MobileGhTheme {
                CompositionLocalProvider(LocalNav provides nav, LocalEntry provides nav.root) {
                    StarredRepoPage(TEST_LOGIN, "", isRootTab = true)
                }
            }
        }
        val search = compose.onNodeWithContentDescription("搜索已 Star 的仓库")
        search.performTextReplacement("sample")
        search.performImeAction()
        compose.onNodeWithContentDescription("倒序，点按改为正序").performClick()
        compose.onNodeWithText("octocat / sample").assertIsDisplayed()
        compose.onNodeWithText("列表").performClick()
        compose.onNodeWithText(list.name).assertIsDisplayed()
        compose.onNodeWithText("全部 Star").performClick()
        compose.onNodeWithText("sample").assertIsDisplayed()
        compose.onNodeWithContentDescription("正序，点按改为倒序").assertIsDisplayed()
        compose.onNodeWithText("octocat / sample").assertIsDisplayed()
        compose.onNodeWithContentDescription("清空搜索").assertIsDisplayed()
    }

    @Test fun disabledSortsDoNotReact() {
        compose.setContent {
            MobileGhTheme {
                SortBar(LIST_SORTS, index = 0, descending = true, onPick = {}, onFlip = {}, enabled = false)
            }
        }
        compose.onNodeWithText("最后更新时间").assertIsNotEnabled()
        compose.onNodeWithText("倒序").assertIsNotEnabled()
    }

    @Test fun disablingSortsClosesAnAlreadyOpenMenu() {
        val enabled = mutableStateOf(true)
        compose.setContent {
            MobileGhTheme {
                SortBar(
                    LIST_SORTS, index = 0, descending = true,
                    onPick = {}, onFlip = {}, enabled = enabled.value,
                )
            }
        }
        compose.onNodeWithText("最后更新时间").performClick()
        compose.onNodeWithText("创建时间").assertIsDisplayed()
        compose.runOnUiThread { enabled.value = false }
        compose.onNodeWithText("创建时间").assertDoesNotExist()
    }

    @Test fun forkFieldsRemainScrollableAndValidateRepositoryNamesAtLargeFonts() {
        val repo = Repo(
            42, "Hello-World", "octocat/Hello-World", User(login = "octocat"),
            description = "Original description", defaultBranch = "main",
        )
        val nav = signInFixture()
        nav.root.bag["repo"] = Loader(nav.root.scope) { repo }.also { it.accept(repo) }
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 1.5f)) {
                MobileGhTheme {
                    CompositionLocalProvider(LocalNav provides nav, LocalEntry provides nav.root) {
                        RepoScreen("octocat", "Hello-World")
                    }
                }
            }
        }
        compose.onNodeWithContentDescription("Fork 此仓库").performClick()
        compose.onNodeWithText("Fork 到我的账号").assertIsSelected()
        compose.onNodeWithText("仓库名称（可选）").performScrollTo().performTextReplacement("repo..name")
        compose.onNodeWithText("仓库名称无效").assertDoesNotExist()
        compose.onNodeWithText("仓库名称（可选）").performTextReplacement("bad/name")
        compose.onNodeWithText("仓库名称无效").assertIsDisplayed()
        compose.onNodeWithText("Fork").assertIsNotEnabled()
        compose.onNodeWithText("只复制默认分支").performScrollTo().assertIsOn()
        compose.onNodeWithText("Fork 到组织").performScrollTo().performClick().assertIsSelected()
        compose.onNodeWithText("Fork").assertIsNotEnabled()
    }

    @Test fun localStarSearchPagesOnlyAfterAnExplicitRequest() {
        val nav = signInFixture()
        val requests = AtomicInteger()
        val repo = Repo(42, "Hello-World", "octocat/Hello-World", User(login = "octocat"))
        val pager = Pager<Repo>(nav.root.scope, pageSize = 1, fetch = { page, _ ->
            requests.incrementAndGet()
            if (page == 1) listOf(repo) else emptyList()
        }).also { it.loadMore() }

        compose.setContent {
            MobileGhTheme {
                PagedList(
                    pager,
                    autoLoad = autoPageStarFeed(query = "missing", searching = false),
                    itemFilter = { false },
                    filteredEmpty = "已加载的仓库里没有匹配的结果",
                ) { Text(it.name) }
            }
        }
        compose.waitForIdle()
        assertEquals("本地过滤不能自动请求下一页", 1, requests.get())
        compose.onNodeWithText("加载更多").performClick()
        compose.waitForIdle()
        assertEquals(2, requests.get())
        compose.onNodeWithText("已加载的仓库里没有匹配的结果").assertIsDisplayed()
    }

    @Test fun localListDetailSearchPagesOnlyAfterAnExplicitRequest() {
        val list = GitHubStarList("list-1", "Reading", "", true, "reading", TEST_LOGIN, 40)
        val requestedPages = CopyOnWriteArrayList<Int>()
        val nav = compose.runOnUiThread { signInFixture() }
        val detail = compose.runOnUiThread {
            seedStarFeed(nav)
            seedStarLists(nav, list)
            Pager(nav.root.scope, pageSize = 20, fetch = { page, _ ->
                requestedPages += page
                if (page <= 2) List(20) { index ->
                    val name = "Hello-$page-$index"
                    Repo(page * 100L + index, name, "octocat/$name", User(login = "octocat"))
                } else emptyList()
            }).apply { loadMore() }
        }
        compose.waitUntil(5000) { requestedPages == listOf(1) && !detail.loading }
        compose.runOnUiThread {
            // Hold pagination until the user enters a query.
            detail.loading = true
            seedListDetail(nav, list.id, detail)
        }
        compose.setContent {
            MobileGhTheme {
                CompositionLocalProvider(LocalNav provides nav, LocalEntry provides nav.root) {
                    StarredRepoPage(TEST_LOGIN, "")
                }
            }
        }
        compose.onNodeWithText("列表").performClick()
        compose.onNode(hasScrollAction()).performScrollToNode(hasText(list.name))
        compose.onNodeWithText(list.name).performClick()
        compose.onNodeWithText("octocat / Hello-1-0").assertIsDisplayed()
        compose.onNodeWithContentDescription("搜索列表中的仓库").performTextReplacement("missing")
        compose.onNodeWithText("octocat / Hello-1-0").assertDoesNotExist()
        compose.runOnUiThread { detail.loading = false }
        compose.onNodeWithText("已加载的仓库里没有匹配的结果").assertIsDisplayed()
        val loadMore = compose.onNodeWithText("加载更多").assertIsDisplayed()
        assertEquals("列表内本地搜索不能自动请求下一页", listOf(1), requestedPages.toList())
        loadMore.performClick()
        compose.waitUntil(5000) { requestedPages.size >= 2 && !detail.loading }
        assertEquals(listOf(1, 2), requestedPages.toList())
    }

    @Test fun forkShowsPartialOrganizationDiscoveryWarnings() {
        val repo = Repo(42, "Hello-World", "octocat/Hello-World", User(login = "octocat"))
        val nav = signInFixture()
        nav.root.bag["repo"] = Loader(nav.root.scope) { repo }.also { it.accept(repo) }
        val directory = OrganizationDirectory(
            orgs = emptyList(),
            warnings = listOf("组织成员身份：读取失败"),
            scopes = null,
        )
        nav.root.bag["fork-orgs:true"] = Loader(nav.root.scope) { directory }.also { it.accept(directory) }
        compose.setContent {
            MobileGhTheme {
                CompositionLocalProvider(LocalNav provides nav, LocalEntry provides nav.root) {
                    RepoScreen("octocat", "Hello-World")
                }
            }
        }
        compose.onNodeWithContentDescription("Fork 此仓库").performClick()
        compose.onNodeWithText("Fork 到组织").performClick()
        compose.onNodeWithText("组织成员身份：读取失败", substring = true).assertIsDisplayed()
        compose.onNodeWithText("当前授权下没有可选的组织").assertDoesNotExist()
    }

    @Test fun onlyTheDisplayedRetainedStarFeedRefreshes() {
        val visibleRequests = AtomicInteger()
        val abandonedRequests = AtomicInteger()
        val nav = compose.runOnUiThread {
            signInFixture().also {
                val staleRevision = StarListCache.starRevision - 1
                seedStarFeed(it, revision = staleRevision) { _, _ ->
                    visibleRequests.incrementAndGet()
                    emptyList()
                }
                seedStarFeed(it, query = "old", revision = staleRevision) { _, _ ->
                    abandonedRequests.incrementAndGet()
                    emptyList()
                }
            }
        }
        compose.setContent {
            MobileGhTheme {
                CompositionLocalProvider(LocalNav provides nav, LocalEntry provides nav.root) {
                    StarredRepoPage(TEST_LOGIN, "")
                }
            }
        }
        compose.waitUntil(5000) { visibleRequests.get() == 1 }
        assertEquals(0, abandonedRequests.get())
    }

    private companion object {
        const val TEST_LOGIN = "mobilegh-ui-test"
    }
}
