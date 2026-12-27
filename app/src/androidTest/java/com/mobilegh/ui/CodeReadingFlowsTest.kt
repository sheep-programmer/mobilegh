package com.mobilegh.ui

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.mobilegh.data.*
import com.mobilegh.nav.*
import com.mobilegh.ui.screens.*
import com.mobilegh.ui.theme.MobileGhTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CodeReadingFlowsTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val nav = Navigator()
    private val sha = "a".repeat(40)
    @After fun dispose() { compose.runOnUiThread { nav.dispose() } }
    private fun showFinder(index: RepositoryFileIndex) {
        compose.runOnUiThread {
            nav.root.bag["file-index:main"] = Loader<RepositoryFileIndex>(nav.root.scope) { error("unexpected network request") }.apply {
                data = index
            }
        }
        compose.setContent { MobileGhTheme { CompositionLocalProvider(LocalNav provides nav, LocalEntry provides nav.root) { FileFinderScreen("mona", "repo", "main") } } }
    }

    private fun showCodeSearch() {
        compose.setContent { MobileGhTheme { CompositionLocalProvider(LocalNav provides nav, LocalEntry provides nav.root) { CodeSearchScreen("mona", "repo") } } }
    }

    @Test fun fileFinderOpensTheFileAtTheIndexedCommit() {
        showFinder(RepositoryFileIndex(sha, listOf(RepositoryTreeEntry("src/Main.kt", "blob")), false))
        compose.onNodeWithText("快速查找").assertIsDisplayed()
        compose.onNodeWithText("src/Main.kt").assertDoesNotExist()
        compose.onNode(hasSetTextAction()).performTextInput("main")
        compose.waitUntil(5000) { compose.onAllNodesWithText("src/Main.kt").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("src/Main.kt").performClick()
        compose.runOnIdle { assertEquals(Screen.FileView("mona", "repo", "src/Main.kt", sha), nav.top.screen) }
    }

    @Test fun openingAnUncachedFinderDoesNotStartARequestOrShowTemporaryActions() {
        compose.setContent { MobileGhTheme { CompositionLocalProvider(LocalNav provides nav, LocalEntry provides nav.root) { FileFinderScreen("mona", "repo", null) } } }
        compose.onNodeWithText("快速查找").assertIsDisplayed()
        compose.onNodeWithText("先浏览目录").assertDoesNotExist()
        compose.onNodeWithText("正在读取文件树…").assertDoesNotExist()
        compose.runOnIdle { assertFalse(nav.root.bag.keys.any { it.startsWith("file-index:") || it.startsWith("file-search:") }) }
        compose.onNodeWithContentDescription("搜索代码内容").performClick()
        compose.runOnIdle { assertEquals(Screen.CodeSearch("mona", "repo"), nav.top.screen) }
    }

    @Test fun shortcutsAndClearKeepThePartialIndexLocalUntilExplicitlySwitched() {
        showFinder(RepositoryFileIndex(sha, listOf(RepositoryTreeEntry("docs/README.md", "blob")), true))
        compose.onNodeWithText("README").performClick()
        compose.waitUntil(5000) { compose.onAllNodesWithText("docs/README.md").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("用 GitHub 搜索默认分支").assertIsDisplayed()
        compose.runOnIdle { assertFalse(nav.root.bag.keys.any { it.startsWith("file-search:") }) }
        compose.onNodeWithContentDescription("清除输入").performClick()
        compose.onNodeWithText("docs/README.md").assertDoesNotExist()
        compose.onNodeWithText("用 GitHub 搜索默认分支").assertDoesNotExist()
        compose.onNodeWithText("快速查找").assertIsDisplayed()
    }

    @Test fun explicitDefaultBranchSearchCanReturnToTheSameIndexedResults() {
        compose.runOnUiThread {
            nav.root.bag["file-search:README in:path filename:README repo:mona/repo"] = Pager<CodeSearchHit>(nav.root.scope) { _, _ -> error("unexpected network request") }.apply {
                items.add(CodeSearchHit(path = "remote/README.md", repository = Repo(fullName = "mona/repo")))
                items.add(CodeSearchHit(path = "foreign/README.md", repository = Repo(fullName = "other/repo")))
                loadedOnce = true
                end = true
            }
        }
        showFinder(RepositoryFileIndex(sha, listOf(RepositoryTreeEntry("local/README.md", "blob")), true))
        compose.onNodeWithText("README").performClick()
        compose.onNodeWithText("用 GitHub 搜索默认分支").performClick()
        compose.onNodeWithText("remote/README.md").assertIsDisplayed()
        compose.onNodeWithText("foreign/README.md").assertDoesNotExist()
        compose.onNodeWithText("返回文件树").performClick()
        compose.waitUntil(5000) { compose.onAllNodesWithText("local/README.md").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("local/README.md").performClick()
        compose.runOnIdle { assertEquals(Screen.FileView("mona", "repo", "local/README.md", sha), nav.top.screen) }
    }

    @Test fun directoriesOpenAtTheIndexedCommit() {
        showFinder(RepositoryFileIndex(sha, listOf(RepositoryTreeEntry("src/main", "tree")), false))
        compose.onNode(hasSetTextAction()).performTextInput("src main")
        compose.waitUntil(5000) { compose.onAllNodesWithText("src/main").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("src/main").performClick()
        compose.runOnIdle { assertEquals(Screen.Files("mona", "repo", "src/main", sha), nav.top.screen) }
    }

    @Test fun codeFiltersDoNotExposeARepositoryPickerOrSubmitWithoutKeywords() {
        showCodeSearch()
        compose.onNodeWithContentDescription("筛选").performClick()
        compose.onNodeWithContentDescription("语言：不限").assertExists()
        compose.onNodeWithContentDescription("路径").assertExists()
        compose.onNodeWithContentDescription("文件名").assertExists()
        compose.onNodeWithText("仓库").assertDoesNotExist()
        compose.onNodeWithText("仓库所属用户或组织").assertDoesNotExist()
        compose.onNodeWithText("取消").performClick()
        val field = compose.onNode(hasSetTextAction())
        field.performTextInput("language:Kotlin path:src")
        field.performImeAction()
        field.performTextReplacement("foo repo:other/repo")
        field.performImeAction()
        compose.runOnIdle { assertFalse(nav.root.bag.keys.any { it.startsWith("code-search:") }) }
    }

    @Test fun repositoryPathTagCanBeEditedCancelledAndRemovedWithoutRunningEmptySearches() {
        showCodeSearch()
        compose.onNodeWithContentDescription("编辑筛选条件 路径").performClick()
        compose.onNodeWithContentDescription("路径").performTextInput("src")
        compose.onNodeWithText("应用").performClick()
        compose.onNodeWithText("路径 src").performClick()
        compose.onNodeWithContentDescription("路径").performTextReplacement("docs")
        compose.onNodeWithText("取消").performClick()
        compose.onNodeWithText("路径 src").performClick()
        compose.onNodeWithContentDescription("路径").performTextReplacement("docs")
        compose.onNodeWithText("应用").performClick()
        compose.onNodeWithContentDescription("移除筛选条件 路径 docs").performClick()
        compose.onNodeWithContentDescription("编辑筛选条件 路径").assertIsDisplayed()
        compose.runOnIdle { assertFalse(nav.root.bag.keys.any { it.startsWith("code-search:") }) }
    }

    @Test fun languageTagOpensSearchableChoicesAndLeavesOtherFiltersAvailable() {
        showCodeSearch()
        compose.onNodeWithContentDescription("编辑筛选条件 语言").performClick()
        compose.onNodeWithContentDescription("搜索语言").performTextInput("kot")
        compose.onNodeWithText("Kotlin").performClick()
        compose.onNodeWithContentDescription("编辑筛选条件 Kotlin").assertIsDisplayed()
        compose.onNodeWithContentDescription("编辑筛选条件 路径").assertIsDisplayed()
        compose.onNodeWithContentDescription("编辑筛选条件 Kotlin").performClick()
        compose.onNodeWithText("不限").performClick()
        compose.onNodeWithContentDescription("编辑筛选条件 语言").assertIsDisplayed()
        compose.runOnIdle { assertFalse(nav.root.bag.keys.any { it.startsWith("code-search:") }) }
    }

    @Test fun repositoryTagAppliesCurrentKeywordAndRemovingItKeepsTheKeyword() {
        compose.runOnUiThread {
            listOf("compose stars:>=100", "compose").forEach { query ->
                nav.root.bag["search-repo:$query:0"] = Pager<Repo>(nav.root.scope) { _, _ -> error("unexpected request") }.apply {
                    loadedOnce = true
                    end = true
                }
            }
        }
        compose.setContent { MobileGhTheme { CompositionLocalProvider(LocalNav provides nav, LocalEntry provides nav.root) { SearchScreen() } } }
        compose.onNodeWithContentDescription("搜索 仓库").performTextInput("compose")
        compose.onNodeWithContentDescription("编辑筛选条件 最少 Star").performClick()
        compose.onNodeWithText("100 以上").performClick()
        compose.onNodeWithContentDescription("移除筛选条件 Star ≥ 100").assertIsDisplayed().performClick()
        compose.onNodeWithContentDescription("搜索 仓库").assertTextEquals("compose")
        compose.onNodeWithText("快速筛选").assertDoesNotExist()
        compose.runOnIdle { assertFalse(nav.root.bag.keys.any { it.startsWith("search-repo:stars") }) }
    }

    @Test fun structuredHistoryRestoresIndependentIssueLabelTags() {
        val filters = SearchFilters(labels = "bug,docs")
        val entry = SearchHistoryEntry("fix label:bug label:docs", SearchType.ISSUE, "fix", SearchFilterCodec.encode(filters))
        val screen = entry.searchScreen()
        assertEquals(Screen.Search(SearchType.ISSUE, "fix", filters), screen)
        assertEquals(Screen.Search(SearchType.REPO, "old query"), SearchHistoryEntry("old query").searchScreen())
        val current = androidx.compose.runtime.mutableStateOf(screen.filters)
        compose.setContent {
            MobileGhTheme {
                SearchTags(screen.type, current.value, compact = true, onEdit = {},
                    onRemove = { current.value = current.value.remove(screen.type, it) }, onClear = {})
            }
        }
        compose.onNodeWithContentDescription("移除筛选条件 标签 bug").performClick()
        compose.onNodeWithText("标签 docs").assertIsDisplayed()
        compose.onNodeWithText("标签 bug").assertDoesNotExist()
    }

    @Test fun repositorySearchFiltersCachedHitsAndUsesTheRepositoryDefaultBranch() {
        compose.runOnUiThread {
            nav.root.bag["code-search:foo repo:mona/repo"] = Pager<CodeSearchHit>(nav.root.scope) { _, _ -> error("unexpected network request") }.apply {
                items.add(CodeSearchHit(path = "src/Other.kt", repository = Repo(fullName = "other/repo")))
                items.add(CodeSearchHit(path = "src/Local.kt", repository = Repo(fullName = "Mona/Repo")))
                loadedOnce = true
                end = true
            }
        }
        showCodeSearch()
        compose.onNode(hasSetTextAction()).performTextInput("foo")
        compose.onNode(hasSetTextAction()).performImeAction()
        compose.onNodeWithText("src/Other.kt").assertDoesNotExist()
        compose.onNodeWithText("src/Local.kt").performClick()
        compose.runOnIdle { assertEquals(Screen.FileView("mona", "repo", "src/Local.kt", null), nav.top.screen) }
    }
    @Test fun blameCanFindALineAndOpenItsCommit() {
        val second = "b".repeat(40)
        compose.runOnUiThread {
            nav.root.bag["blame:main"] = Loader<BlameSnapshot>(nav.root.scope) { error("unexpected network request") }.apply {
                data = BlameSnapshot(sha, listOf(BlameRange(1, 3, sha, "first change", "Alice", null, ""), BlameRange(4, 5, second, "second change", "Bob", null, "")), listOf("one", "two", "three", "four", "five"))
            }
        }
        compose.setContent { MobileGhTheme { CompositionLocalProvider(LocalNav provides nav, LocalEntry provides nav.root) { BlameScreen("mona", "repo", "src/Main.kt", "main") } } }
        compose.onNodeWithText("输入行号（留空查看全部）").performTextInput("4")
        compose.onNodeWithText("first change").assertDoesNotExist()
        compose.onNodeWithText("second change").performClick()
        compose.runOnIdle { assertEquals(Screen.CommitDetail("mona", "repo", second), nav.top.screen) }
    }
    @Test fun codeSearchResultOpensTheNativeFileFromItsGithubUrl() {
        compose.runOnUiThread {
            nav.root.bag["code-search:foo"] = Pager<CodeSearchHit>(nav.root.scope) { _, _ -> error("unexpected network request") }.apply {
                items.add(CodeSearchHit(path = "src/Test.kt", htmlUrl = "https://github.com/mona/repo/blob/main/src/Test.kt", repository = Repo(name = "repo", fullName = "mona/repo", owner = User(login = "mona"))))
                loadedOnce = true
                end = true
            }
        }
        compose.setContent { MobileGhTheme { CompositionLocalProvider(LocalNav provides nav, LocalEntry provides nav.root) { CodeSearchResults("foo") } } }
        compose.onNodeWithText("src/Test.kt").performClick()
        compose.runOnIdle { assertEquals(Screen.FileView("mona", "repo", "src/Test.kt", "main"), nav.top.screen) }
    }
    @Test fun directoriesOpenedFromSearchCanNavigateToTheirRealParent() {
        compose.setContent { androidx.compose.material3.Text("fixture") }
        compose.runOnIdle {
            nav.push(Screen.FileFinder("mona", "repo", "main"))
            nav.push(Screen.Files("mona", "repo", "src/main", sha))
            nav.parentFiles("mona", "repo", "src/main", sha)
            assertEquals(Screen.Files("mona", "repo", "src", sha), nav.top.screen)
            assertEquals(2, nav.stack.size)
        }
    }
}
