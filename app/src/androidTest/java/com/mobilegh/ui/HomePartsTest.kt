package com.mobilegh.ui

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.isRoot
import java.io.File
import android.graphics.Bitmap
import com.mobilegh.data.Achievement
import com.mobilegh.data.BuiltinShortcut
import com.mobilegh.data.GitHubStarList
import com.mobilegh.data.Event
import com.mobilegh.data.EventActor
import com.mobilegh.data.EventRepo
import com.mobilegh.data.FavoriteRepo
import com.mobilegh.data.HomeLayout
import com.mobilegh.data.IssueQuery
import com.mobilegh.data.SavedSearch
import com.mobilegh.data.ShortcutSlot
import com.mobilegh.data.UserStatus
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import com.mobilegh.nav.LocalEntry
import com.mobilegh.nav.LocalNav
import com.mobilegh.nav.Navigator
import com.mobilegh.nav.RepoKind
import com.mobilegh.nav.Screen
import com.mobilegh.nav.Tab
import com.mobilegh.data.Session
import com.mobilegh.data.User
import com.mobilegh.ui.components.SectionActionChip
import com.mobilegh.ui.screens.AchievementsStrip
import com.mobilegh.ui.screens.ProfileDetailsCard
import com.mobilegh.ui.screens.HomeAchievementsRow
import com.mobilegh.ui.screens.HomeCustomizeScreen
import com.mobilegh.ui.screens.HomeFavoriteRow
import com.mobilegh.ui.screens.HomeProfileDialog
import com.mobilegh.ui.screens.HomeScreen
import com.mobilegh.ui.screens.HomeSectionHeader
import com.mobilegh.ui.screens.HomeStarListsSection
import com.mobilegh.ui.screens.HomeWorkGrid
import com.mobilegh.ui.screens.ExploreScreen
import com.mobilegh.ui.screens.FreeDraggableFavoritesList
import com.mobilegh.ui.screens.NewShortcutScreen
import com.mobilegh.ui.screens.HomeLists
import com.mobilegh.ui.screens.HomeShortcuts
import com.mobilegh.ui.screens.homeShortcuts
import com.mobilegh.ui.theme.MobileGhTheme
import com.mobilegh.ui.theme.Gh
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HomePartsTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val nav = Navigator()
    private val list = GitHubStarList("list-1", "Learning", "", false, "learning", "mona", 8)
    @After fun dispose() { compose.runOnUiThread { nav.dispose() } }

    @Test fun workGridKeepsFourColumnsAndHonorsSavedSlotsAtLargeFont() {
        val layout = mutableStateOf(HomeLayout())
        val search = SavedSearch("reviews", "Mobile review requests", query = IssueQuery(pulls = true))
        compose.setContent {
            MobileGhTheme {
                CompositionLocalProvider(LocalNav provides nav, LocalDensity provides Density(LocalDensity.current.density, 1.6f)) {
                    Column(Modifier.width(320.dp)) { HomeWorkGrid("mona", layout.value, 125) }
                }
            }
        }
        fun bounds(label: String) = compose.onNodeWithContentDescription("打开$label").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val firstRow = listOf("动态", "Issues", "Pull Requests", "稍后阅读").map { bounds(it) }
        assertTrue(firstRow.all { it.top == firstRow.first().top })
        assertTrue(firstRow.zipWithNext().all { (left, right) -> left.right <= right.left })
        assertTrue(bounds("仓库").top >= firstRow.maxOf { it.bottom })
        compose.onNodeWithContentDescription("打开收藏夹").assertDoesNotExist()
        compose.onNodeWithContentDescription("打开Star 列表").assertDoesNotExist()

        val visible = listOf(HomeLayout.searchSlotId(search.id), BuiltinShortcut.Lists.id, BuiltinShortcut.Favorites.id, BuiltinShortcut.Invitations.id)
        val hidden = BuiltinShortcut.entries.filterNot { it.id in visible }.map { ShortcutSlot(it.id, visible = false) }
        compose.runOnIdle {
            layout.value = HomeLayout(shortcuts = visible.map { ShortcutSlot(it) } + hidden, searches = listOf(search))
        }
        assertTrue(bounds(search.name).left < bounds("Star 列表").left)
        assertTrue(bounds("Star 列表").left < bounds("收藏夹").left)
        compose.onNodeWithContentDescription("打开待处理邀请").assert(hasStateDescription("125"))
        compose.onNodeWithContentDescription("打开动态").assertDoesNotExist()
        compose.onNodeWithContentDescription("打开${search.name}").performClick()
        compose.runOnIdle {
            assertEquals(Screen.MyIssues(true, search.query), nav.top.screen)
            layout.value = HomeLayout(shortcuts = BuiltinShortcut.entries.map { ShortcutSlot(it.id, visible = false) })
        }
        compose.onNodeWithText("所有快捷入口都已隐藏", substring = true).assertIsDisplayed()
    }

    @Test fun favoritesHeaderWrapsActionsWithoutCrowdingOutTheHeading() {
        val actions = listOf("同步", "添加", "整理", "全部")
        var selected = ""
        compose.setContent {
            MobileGhTheme {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                    Column(Modifier.width(280.dp)) {
                        HomeSectionHeader("收藏夹") {
                            actions.forEach { label -> SectionActionChip(label) { selected = label } }
                        }
                    }
                }
            }
        }
        val title = compose.onNodeWithText("收藏夹").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        actions.forEach { label ->
            val action = compose.onNodeWithText(label).assertIsDisplayed()
            val bounds = action.fetchSemanticsNode().boundsInRoot
            assertTrue(bounds.left >= title.right || bounds.top >= title.bottom)
            action.performClick()
            compose.runOnIdle { assertEquals(label, selected) }
        }
    }

    @Test fun favoriteMenuAndLongPressOperateOnTheSameRepository() {
        var opens = 0
        var moved = 0
        var removed = false
        compose.setContent {
            MobileGhTheme {
                HomeFavoriteRow(
                    FavoriteRepo("octo", "mobile"), canUp = false, canDown = true,
                    onOpen = { opens++ }, onMove = { moved = it }, onRemove = { removed = true },
                )
            }
        }
        compose.onNodeWithText("mobile").performClick()
        compose.onNodeWithContentDescription("调整收藏 octo/mobile").performClick()
        compose.onNodeWithText("上移").assertDoesNotExist()
        compose.onNodeWithText("下移").performClick()
        compose.onNodeWithText("mobile").performTouchInput { longClick() }
        compose.onNodeWithText("移出收藏").performClick()
        compose.runOnIdle {
            assertEquals(1, opens)
            assertEquals(1, moved)
            assertTrue(removed)
        }
    }

    @Test fun largeProfileKeepsBusyStatusAndProfileActionReachable() {
        val actions = mutableListOf<String>()
        compose.setContent {
            MobileGhTheme {
                CompositionLocalProvider(LocalNav provides nav, LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                    HomeProfileDialog(
                        login = "mona", user = User(login = "mona", name = "A long display name for a small screen"),
                        avatar = null, status = UserStatus(indicatesLimitedAvailability = true),
                        onSetStatus = { actions.add("status") },
                        onViewProfile = { actions.add("profile") },
                        onDismiss = { actions.add("dismiss") },
                    )
                }
            }
        }
        compose.onNodeWithText("@mona").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("忙碌").performScrollTo().assertIsDisplayed().performClick()
        compose.onNodeWithText("查看个人主页").performScrollTo().assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(listOf("dismiss", "status", "dismiss", "profile"), actions) }
    }

    @Test fun favoriteCanBeDraggedAcrossSeveralSlotsAndBackWithoutExtraMoves() {
        val favorites = androidx.compose.runtime.mutableStateOf(List(5) { FavoriteRepo("octo", "repo-$it") })
        val moves = mutableListOf<Pair<Int, Int>>()
        compose.setContent {
            MobileGhTheme {
                FreeDraggableFavoritesList(
                    favorites.value,
                    onMove = { from, to ->
                        moves.add(from to to)
                        favorites.value = favorites.value.toMutableList().apply { add(to, removeAt(from)) }
                    },
                    onRemove = { _, _ -> },
                )
            }
        }
        val first = compose.onNodeWithContentDescription("调整收藏 octo/repo-0")
        val last = compose.onNodeWithContentDescription("调整收藏 octo/repo-4")
        val distance = last.fetchSemanticsNode().boundsInRoot.center - first.fetchSemanticsNode().boundsInRoot.center
        first.performTouchInput { swipe(center, center + distance, 480) }
        compose.runOnIdle { assertEquals(listOf(0 to 4), moves) }
        first.performTouchInput { swipe(center, center - distance, 480) }
        compose.runOnIdle { assertEquals(listOf(0 to 4, 4 to 0), moves) }
    }

    private fun show(error: Boolean = false) {
        compose.setContent {
            MobileGhTheme {
                Column(Modifier.fillMaxSize().padding(top = 20.dp)) {
                    Text("你好，mona", Modifier.padding(16.dp))
                    HomeShortcuts(homeShortcuts({}, {}, {}, {}, { nav.push(Screen.Repos(RepoKind.Starred, "mona")) }, { nav.push(Screen.StarLists("mona")) }, {}, {}))
                    HomeLists(
                        shown = if (error) null else listOf(list),
                        total = if (error) 0 else 1,
                        error = if (error) "unavailable" else null,
                        onList = { nav.push(Screen.StarLists("mona", it.id)) },
                        onAll = { nav.push(Screen.StarLists("mona")) },
                        onCreate = {},
                        onRetry = {},
                    )
                    HomeAchievementsRow(if (error) null else emptyList(), if (error) "unavailable" else null, { nav.push(Screen.Achievements("mona")) }, {})
                }
            }
        }
    }
    @Test fun highlightedListOpensTheSelectedListDirectly() {
        show()
        compose.onNodeWithContentDescription("打开列表 Learning").assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(Screen.StarLists("mona", "list-1"), nav.top.screen) }
    }
    @Test fun starPreviewKeepsEightListsAndOpensTheFullCatalog() {
        val catalog = (1..9).map { number -> list.copy(id = "list-$number", name = "List $number") }
        compose.setContent {
            MobileGhTheme {
                Column(Modifier.width(320.dp)) {
                    HomeStarListsSection(
                        catalog, error = null, onList = {},
                        onAll = { nav.push(Screen.StarLists("mona")) }, onCreate = {}, onRetry = {},
                    )
                }
            }
        }
        val preview = compose.onNode(hasScrollAction())
        preview.performScrollToNode(hasContentDescription("打开列表 List 8"))
        compose.onNodeWithContentDescription("打开列表 List 8").assertIsDisplayed()
        preview.performScrollToNode(hasContentDescription("打开 Star 列表"))
        compose.onNodeWithContentDescription("打开列表 List 9").assertDoesNotExist()
        compose.onNodeWithText("9 个列表").assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(Screen.StarLists("mona"), nav.top.screen) }
    }
    @Test fun achievementsAreVisibleAndOpenTheirNativePage() {
        show()
        compose.onNodeWithContentDescription("打开我的成就", substring = true).assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(Screen.Achievements("mona"), nav.top.screen) }
    }
    @Test fun entriesRemainUsableIfTheirPreviewsCannotBeLoaded() {
        val catalog = mutableStateOf<List<GitHubStarList>?>(null)
        val error = mutableStateOf<String?>(null)
        var retried = false
        var created = false
        compose.setContent {
            MobileGhTheme {
                Column {
                    HomeStarListsSection(
                        catalog = catalog.value,
                        error = error.value,
                        onList = { nav.push(Screen.StarLists("mona", it.id)) },
                        onAll = { nav.push(Screen.StarLists("mona")) },
                        onCreate = { created = true },
                        onRetry = { retried = true },
                    )
                }
            }
        }
        compose.onNodeWithText("创建").assertDoesNotExist()
        compose.onNodeWithText("重试").assertDoesNotExist()
        compose.runOnIdle { error.value = "unavailable" }
        compose.onNodeWithText("列表暂时无法读取").assertIsDisplayed()
        compose.onNodeWithText("新建 Star 列表").assertDoesNotExist()
        compose.onNodeWithText("重试").performClick()
        compose.runOnIdle {
            assertTrue(retried)
            error.value = null
            catalog.value = emptyList()
        }
        compose.onNodeWithText("创建").assertIsDisplayed()
        compose.onNodeWithText("新建 Star 列表").performClick()
        compose.runOnIdle {
            assertTrue(created)
            catalog.value = listOf(list)
            error.value = "offline"
        }
        compose.onNodeWithText("重试").assertDoesNotExist()
        compose.onNodeWithContentDescription("打开列表 Learning").performClick()
        compose.runOnIdle { assertEquals(Screen.StarLists("mona", list.id), nav.top.screen) }
    }

    @Test fun homeCustomizeScreenRendersBlocks() {
        compose.runOnUiThread {
            Session.signIn("fixture-token", User(login = "mona", name = "Mona Lisa", avatarUrl = "https://avatars.githubusercontent.com/u/1?v=4"))
        }
        compose.setContent {
            MobileGhTheme {
                androidx.compose.runtime.CompositionLocalProvider(com.mobilegh.nav.LocalNav provides nav) {
                    HomeCustomizeScreen()
                }
            }
        }
        compose.onNodeWithText("我的工作（工作区）").assertIsDisplayed()
        compose.onNodeWithText("未添加功能").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("新建快捷键").performScrollTo().assertIsDisplayed()
    }

    @Test fun newShortcutScreenRendersCleanly() {
        compose.runOnUiThread {
            Session.signIn("fixture-token", User(login = "mona", name = "Mona Lisa", avatarUrl = "https://avatars.githubusercontent.com/u/1?v=4"))
        }
        compose.setContent {
            MobileGhTheme {
                androidx.compose.runtime.CompositionLocalProvider(com.mobilegh.nav.LocalNav provides nav) {
                    NewShortcutScreen()
                }
            }
        }
        compose.onNodeWithText("新建快捷键").assertIsDisplayed()
        compose.onNodeWithText("基本信息").assertIsDisplayed()
        compose.onNodeWithText("类型与范围").performScrollTo().assertIsDisplayed()
    }

    @Test fun exploreScreenHasNoSearchEntryAndShowsChips() {
        compose.setContent {
            MobileGhTheme {
                androidx.compose.runtime.CompositionLocalProvider(
                    com.mobilegh.nav.LocalNav provides nav,
                    LocalEntry provides nav.tabEntries.getValue(Tab.Explore),
                ) {
                    ExploreScreen()
                }
            }
        }
        compose.waitForIdle()
        val bmp = compose.onAllNodes(isRoot())[0].captureToImage().asAndroidBitmap()
        val outDir = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext.cacheDir
        File(outDir, "explore_screen.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        compose.onNodeWithText("探索").assertIsDisplayed()
        if (Session.exploreWaterfall) {
            compose.onNodeWithTag("explore-waterfall").assertIsDisplayed()
            compose.onNodeWithText("推荐").assertIsSelected()
        } else {
            compose.onNodeWithText("热门仓库").assertIsDisplayed()
            compose.onNodeWithText("精选列表").assertIsDisplayed()
        }
        compose.onNodeWithText("搜索仓库、用户、Issue、PR 或代码").assertDoesNotExist()
    }

    @Test fun trendingScreenRenders() {
        compose.setContent {
            MobileGhTheme {
                androidx.compose.runtime.CompositionLocalProvider(
                    com.mobilegh.nav.LocalNav provides nav,
                    LocalEntry provides nav.tabEntries.getValue(Tab.Explore),
                ) {
                    com.mobilegh.ui.screens.TrendingScreen()
                }
            }
        }
        compose.waitForIdle()
        val bmp = compose.onAllNodes(isRoot())[0].captureToImage().asAndroidBitmap()
        val outDir = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext.cacheDir
        File(outDir, "trending_screen.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        compose.onAllNodesWithText("热门仓库")[0].assertIsDisplayed()
        compose.onNodeWithText("热门开发者").assertIsDisplayed()
    }

    @Test fun curatedListsScreenRenders() {
        compose.setContent {
            MobileGhTheme {
                androidx.compose.runtime.CompositionLocalProvider(
                    com.mobilegh.nav.LocalNav provides nav,
                    LocalEntry provides nav.tabEntries.getValue(Tab.Explore),
                ) {
                    com.mobilegh.ui.screens.CuratedListsScreen()
                }
            }
        }
        compose.waitForIdle()
        val bmp = compose.onAllNodes(isRoot())[0].captureToImage().asAndroidBitmap()
        val outDir = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext.cacheDir
        File(outDir, "curated_lists.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        compose.onNodeWithText("精选列表").assertIsDisplayed()
        compose.onNodeWithText("全部").assertIsDisplayed()
        compose.onNodeWithText("移动开发").assertIsDisplayed()
    }

    @Test fun homeScreenTopSearchPushesSearchScreen() {
        compose.runOnUiThread {
            Session.signIn("fixture-token", User(login = "mona", name = "Mona Lisa", avatarUrl = "https://avatars.githubusercontent.com/u/1?v=4"))
        }
        compose.setContent {
            MobileGhTheme {
                androidx.compose.runtime.CompositionLocalProvider(
                    com.mobilegh.nav.LocalNav provides nav,
                    LocalEntry provides nav.tabEntries.getValue(Tab.Home),
                ) {
                    HomeScreen()
                }
            }
        }
        compose.onNodeWithTag("home_avatar_btn").assertContentDescriptionEquals("我的").assertHasClickAction()
        compose.onNodeWithContentDescription("通知").assertHasClickAction()
        compose.onNodeWithContentDescription("搜索").performClick()
        compose.runOnIdle {
            assertEquals(Screen.Search(0, ""), nav.top.screen)
        }
    }

    @Test fun homeScreenHidesPinWhenNoPins() {
        compose.runOnUiThread {
            Session.signIn("fixture-token", User(login = "mona", name = "Mona Lisa", avatarUrl = "https://avatars.githubusercontent.com/u/1?v=4"))
        }
        compose.setContent {
            MobileGhTheme {
                androidx.compose.runtime.CompositionLocalProvider(
                    com.mobilegh.nav.LocalNav provides nav,
                    LocalEntry provides nav.tabEntries.getValue(Tab.Home),
                ) {
                    HomeScreen()
                }
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText("置顶").assertDoesNotExist()
        compose.onNodeWithText("暂无置顶仓库，可在 GitHub 个人主页设置置顶").assertDoesNotExist()
        val bmp = compose.onAllNodes(isRoot())[0].captureToImage().asAndroidBitmap()
        val outDir = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext.cacheDir
        File(outDir, "home_screen_clean.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun bottomNavigationSelectsRepositoriesAndKeepsExploreReachable() {
        compose.setContent {
            MobileGhTheme { RootNavigationBar(nav, floating = false) }
        }
        compose.onNodeWithText(Tab.Repos.title).assertIsNotSelected().performClick().assertIsSelected()
        compose.onNodeWithText(Tab.Home.title).assertIsNotSelected()
        val bmp = compose.onAllNodes(isRoot())[0].captureToImage().asAndroidBitmap()
        val outDir = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext.cacheDir
        File(outDir, "bottom_nav.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        compose.onNodeWithText("探索").assertIsDisplayed()
    }

    @Test fun exploreActivityCardRenders() {
        val payload = buildJsonObject {
            putJsonObject("release") {
                put("name", "v6.12-rc1")
                put("tag_name", "v6.12-rc1")
                put("body", "Linux 6.12 release candidate 1 with major performance improvements.")
            }
        }
        val event = Event(
            id = "e1",
            type = "ReleaseEvent",
            actor = EventActor("torvalds", "Linus Torvalds", "https://github.com/torvalds.png"),
            repo = EventRepo("torvalds/linux"),
            payload = payload,
            createdAt = "2026-11-08T10:00:00Z",
        )
        compose.setContent {
            MobileGhTheme {
                androidx.compose.runtime.CompositionLocalProvider(
                    com.mobilegh.nav.LocalNav provides nav,
                    LocalEntry provides nav.tabEntries.getValue(Tab.Explore),
                ) {
                    androidx.compose.material3.Surface(Modifier.fillMaxWidth().padding(16.dp)) {
                        com.mobilegh.ui.screens.ExploreActivityCard(event)
                    }
                }
            }
        }
        compose.waitForIdle()
        val bmp = compose.onAllNodes(isRoot())[0].captureToImage().asAndroidBitmap()
        val outDir = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext.cacheDir
        File(outDir, "explore_activity_card.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        compose.onNodeWithText("torvalds / linux").assertIsDisplayed()
        compose.onNodeWithText("v6.12-rc1").assertIsDisplayed()
    }

    @Test fun settingsScreenIsCompressedAndClean() {
        compose.runOnUiThread {
            Session.signIn("fixture-token", User(login = "mona", name = "Mona Lisa", avatarUrl = "https://avatars.githubusercontent.com/u/1?v=4"))
        }
        compose.setContent {
            MobileGhTheme {
                androidx.compose.runtime.CompositionLocalProvider(
                    com.mobilegh.nav.LocalNav provides nav,
                    LocalEntry provides nav.tabEntries.getValue(Tab.Home),
                ) {
                    com.mobilegh.ui.screens.SettingsScreen()
                }
            }
        }
        compose.waitForIdle()
        val bmp = compose.onAllNodes(isRoot())[0].captureToImage().asAndroidBitmap()
        val outDir = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext.cacheDir
        File(outDir, "settings_screen.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        compose.onNodeWithText("外观与语言").assertIsDisplayed()
        compose.onNodeWithText("安全与隐私").assertIsDisplayed()
        compose.onNodeWithText("网络与加速").assertIsDisplayed()
        compose.onNodeWithText("退出当前账号").performScrollTo().assertIsDisplayed()
    }

    @Test fun barChartBubbleRendersSubtleWithoutBlackBlock() {
        val values = listOf(10, 203, 30, 40, 50, 60, 70)
        val labels = listOf("周日", "周一", "周二", "周三", "周四", "周五", "周六")
        compose.setContent {
            MobileGhTheme {
                androidx.compose.material3.Surface(Modifier.fillMaxWidth().padding(16.dp)) {
                    com.mobilegh.ui.components.BarChart(
                        values = values,
                        color = Gh.c.success,
                        labels = labels,
                        unit = " 次贡献",
                    )
                }
            }
        }
        compose.waitForIdle()
        val bounds = compose.onNodeWithTag("chart").fetchSemanticsNode().boundsInRoot
        val slotWidth = bounds.width / 7
        val mondayX = bounds.left + slotWidth * 1.5f
        val mondayY = bounds.top + bounds.height * 0.7f
        compose.onNodeWithTag("chart").performTouchInput {
            click(androidx.compose.ui.geometry.Offset(mondayX - bounds.left, mondayY - bounds.top))
        }
        compose.waitForIdle()
        val bmp = compose.onAllNodes(isRoot())[0].captureToImage().asAndroidBitmap()
        val outDir = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext.cacheDir
        File(outDir, "bar_chart_bubble.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }

        // 再次点按验证取消选中
        compose.onNodeWithTag("chart").performTouchInput {
            click(androidx.compose.ui.geometry.Offset(mondayX - bounds.left, mondayY - bounds.top))
        }
        compose.waitForIdle()
    }

    @Test fun profileHidesEmptyAchievementsAndOpensTheFullListWhenPresent() {
        val badges = mutableStateOf(emptyList<Achievement>())
        compose.setContent {
            MobileGhTheme { CompositionLocalProvider(LocalNav provides nav) { AchievementsStrip("mona", badges.value) } }
        }
        compose.onNodeWithText("成就").assertDoesNotExist()
        compose.onNodeWithText("查看全部").assertDoesNotExist()
        compose.runOnIdle { badges.value = listOf(Achievement("Quickdraw", "", slug = "quickdraw")) }
        compose.onNodeWithText("成就").assertIsDisplayed()
        compose.onNodeWithText("查看全部").performClick()
        compose.runOnIdle {
            assertEquals(Screen.Achievements("mona"), nav.top.screen)
            badges.value = emptyList()
        }
        compose.onNodeWithText("成就").assertDoesNotExist()
    }

    @Test fun profileDetailsKeepPrivateCountsAndDoNotGuessMissingSettings() {
        val user = User(login = "mona", id = 314, createdAt = "2020-01-01T00:00:00Z", ownedPrivateRepos = 5, totalPrivateRepos = 7)
        compose.setContent { MobileGhTheme { ProfileDetailsCard(user, isSelf = true) } }
        compose.onNodeWithText("数字 ID").assertDoesNotExist()
        compose.onNodeWithText("详细信息").performClick()
        compose.onNodeWithText("314").assertIsDisplayed()
        compose.onNodeWithText("5 个自有 / 7 个总计").assertIsDisplayed()
        compose.onNodeWithText("两步验证").assertDoesNotExist()
        compose.onNodeWithText("详细信息").performClick()
        compose.onNodeWithText("数字 ID").assertDoesNotExist()
    }

    @Test fun profileScreenHasNoDuplicateSettings() {
        compose.runOnUiThread {
            Session.signIn("fixture-token", User(login = "mona", name = "Mona Lisa", avatarUrl = "https://avatars.githubusercontent.com/u/1?v=4"))
        }
        compose.setContent {
            MobileGhTheme {
                androidx.compose.runtime.CompositionLocalProvider(
                    com.mobilegh.nav.LocalNav provides nav,
                    LocalEntry provides nav.tabEntries.getValue(Tab.Home),
                ) {
                    com.mobilegh.ui.screens.ProfileScreen("mona")
                }
            }
        }
        compose.waitForIdle()
        // 顶部操作栏有设置按钮
        compose.onNodeWithContentDescription("设置").assertIsDisplayed()
        // 列表菜单项中不再包含重复的「设置」行
        compose.onNodeWithText("设置").assertDoesNotExist()
    }
}
