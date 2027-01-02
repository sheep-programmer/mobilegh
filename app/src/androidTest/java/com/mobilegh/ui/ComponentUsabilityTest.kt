package com.mobilegh.ui

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.mobilegh.data.Reactions
import com.mobilegh.i18n.AppLanguage
import com.mobilegh.i18n.I18n
import com.mobilegh.nav.Loader
import com.mobilegh.ui.components.ErrorState
import com.mobilegh.ui.components.GhTopTabBar
import com.mobilegh.ui.components.LoadBox
import com.mobilegh.ui.components.CardDropdownMenu
import com.mobilegh.ui.components.DropdownButton
import com.mobilegh.ui.components.GhButton
import com.mobilegh.ui.components.Loading
import com.mobilegh.ui.components.MenuAction
import com.mobilegh.ui.components.RadioRow
import com.mobilegh.ui.components.Segmented
import com.mobilegh.ui.components.SwitchRow
import com.mobilegh.ui.screens.ReactionBar
import com.mobilegh.ui.screens.RepositoryTabs
import com.mobilegh.ui.theme.MobileGhTheme
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ComponentUsabilityTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun failedLoadCanBeRetriedOnceAndReplacedWithContent() {
        val attempts = java.util.concurrent.atomic.AtomicInteger()
        compose.setContent {
            val scope = androidx.compose.runtime.rememberCoroutineScope()
            val loader = androidx.compose.runtime.remember {
                Loader(scope) { force ->
                    attempts.incrementAndGet()
                    if (!force) error("Unavailable")
                    "Loaded"
                }
            }
            androidx.compose.runtime.LaunchedEffect(loader) { loader.load() }
            MobileGhTheme { LoadBox(loader) { androidx.compose.material3.Text(it) } }
        }
        compose.waitUntil(5_000) { compose.onNodeWithText("重试").isDisplayed() }
        compose.onNodeWithText("重试").performClick()
        compose.waitUntil(5_000) { compose.onNodeWithText("Loaded").isDisplayed() }
        compose.onNodeWithText("重试").assertDoesNotExist()
        assertEquals(2, attempts.get())
    }

    @Test fun authorizationAndRetryUseIndependentActions() {
        var retried = 0
        var authorized = 0
        compose.setContent {
            MobileGhTheme {
                ErrorState("Unavailable", Modifier, { retried++ }, "Authorize") { authorized++ }
            }
        }
        compose.onNodeWithText("Authorize").performClick()
        compose.runOnIdle { assertEquals(1, authorized); assertEquals(0, retried) }
        compose.onNodeWithText("重试").performClick()
        compose.runOnIdle { assertEquals(1, authorized); assertEquals(1, retried) }
    }

    @Test fun repositoryFiltersRemainVisibleAndSelectableOnNarrowScreens() {
        val previous = I18n.choice
        val selected = mutableStateOf(0)
        try {
            compose.runOnUiThread { I18n.select(AppLanguage.Chinese) }
            compose.setContent {
                val density = Density(LocalDensity.current.density, fontScale = 1.35f)
                MobileGhTheme {
                    CompositionLocalProvider(LocalDensity provides density) {
                        Box(Modifier.width(320.dp)) { RepositoryTabs(selected.value) { selected.value = it } }
                    }
                }
            }
            fun checkRow(labels: List<String>) {
                val bounds = labels.map { label ->
                    compose.onNodeWithText(label).assertIsDisplayed().assertHasClickAction()
                        .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab))
                        .assertHeightIsAtLeast(48.dp).getUnclippedBoundsInRoot()
                }
                bounds.zipWithNext().forEach { (left, right) ->
                    assertEquals(left.top, right.top)
                    assertTrue(left.right < right.left)
                }
            }
            checkRow(listOf("全部", "我的", "协作", "组织"))
            compose.onNodeWithText("全部").assertIsSelected()
            compose.onNodeWithText("协作").performClick().assertIsSelected()
            compose.onNodeWithText("全部").assertIsNotSelected()
            compose.runOnIdle { I18n.select(AppLanguage.English) }
            checkRow(listOf("All", "Me"))
            checkRow(listOf("Collaborations", "Organizations"))
            val top = compose.onNodeWithText("All").getUnclippedBoundsInRoot()
            val bottom = compose.onNodeWithText("Collaborations").assertIsSelected().getUnclippedBoundsInRoot()
            assertTrue(top.bottom <= bottom.top)
            compose.onNodeWithText("Organizations").performClick().assertIsSelected()
            compose.runOnIdle { assertEquals(3, selected.value) }
        } finally {
            compose.runOnUiThread { I18n.select(previous) }
        }
    }

    @Test fun selectedTabFollowsProgrammaticChangesOnNarrowScreens() {
        val selected = mutableStateOf(0)
        val labels = List(9) { "Category $it" }
        compose.setContent {
            MobileGhTheme {
                GhTopTabBar(labels, selected.value, Modifier.width(192.dp)) { selected.value = it }
            }
        }
        compose.onNodeWithText(labels.first()).assertIsDisplayed().assertIsSelected()
        compose.runOnIdle { selected.value = labels.lastIndex }
        compose.waitUntil(5_000) { compose.onNodeWithText(labels.last()).isDisplayed() }
        compose.onNodeWithText(labels.last()).assertIsSelected()
        compose.runOnIdle { selected.value = 0 }
        compose.waitUntil(5_000) { compose.onNodeWithText(labels.first()).isDisplayed() }
        compose.onNodeWithText(labels.first()).assertIsSelected()
    }

    @Test fun repositoryMenuShowsAllActionsWhenTheyFit() {
        val labels = listOf("刷新", "复制链接", "分享", "克隆地址…", "下载源码（ZIP）",
            "加入 Star 列表…", "保存到稍后阅读", "加入收藏", "生成仓库名片", "仓库设置")
        compose.setContent {
            MobileGhTheme {
                Box {
                    CardDropdownMenu(true, {}, labels.map { MenuAction(it) {} })
                }
            }
        }
        labels.forEach { compose.onNodeWithText(it).assertIsDisplayed() }
        compose.onAllNodes(hasScrollAction()).assertCountEquals(1)
    }

    @Test fun shortMenuViewportScrollsToLastActionAndReopensAtTop() {
        val expanded = mutableStateOf(true)
        var selected = -1
        compose.setContent {
            MobileGhTheme {
                Box {
                    CardDropdownMenu(
                        expanded.value, { expanded.value = false },
                        List(18) { index -> MenuAction("Action $index") { selected = index } },
                        Modifier.heightIn(max = 180.dp),
                    )
                }
            }
        }
        compose.onNodeWithText("Action 17").assertIsNotDisplayed().performScrollTo().assertIsDisplayed().performClick()
        compose.runOnIdle {
            assertEquals(17, selected)
            expanded.value = true
        }
        compose.onNodeWithText("Action 0").assertIsDisplayed()
    }

    @Test fun longPressButtonHasButtonRoleAndDisabledInteraction() {
        val enabled = mutableStateOf(true)
        var clicks = 0
        var longClicks = 0
        compose.setContent {
            MobileGhTheme {
                GhButton("Star", primary = true, enabled = enabled.value,
                    onLongClick = { longClicks++ }, onClick = { clicks++ })
            }
        }
        val button = compose.onNodeWithText("Star")
        button.assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
        button.performTouchInput { longClick() }
        compose.runOnIdle { assertEquals(1, longClicks); assertEquals(0, clicks) }
        compose.runOnIdle { enabled.value = false }
        button.assertIsNotEnabled()
        button.performTouchInput { click(); longClick() }
        compose.runOnIdle { assertEquals(1, longClicks); assertEquals(0, clicks) }
    }

    @Test fun longPressAndMaterialButtonsUseTheSameDisabledContainer() {
        compose.setContent {
            MobileGhTheme {
                Column {
                    GhButton("Material", Modifier.width(160.dp), primary = true, enabled = false) {}
                    GhButton("Long press", Modifier.width(160.dp), primary = true, enabled = false, onLongClick = {}) {}
                }
            }
        }
        fun background(label: String): Color {
            val pixels = compose.onNodeWithText(label).captureToImage().toPixelMap()
            return pixels[8, pixels.height / 2]
        }
        assertEquals(background("Material"), background("Long press"))
    }

    @Test fun selectionControlsExposeStateAndOneSwitchTargetAtLargeFonts() {
        compose.setContent {
            MobileGhTheme {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                    Column(Modifier.width(280.dp)) {
                        Segmented(listOf("GitHub", "本机"), selected = 0) {}
                        RadioRow(selected = true, title = "当前选项") {}
                        SwitchRow("自动刷新", checked = true) {}
                    }
                }
            }
        }
        compose.onNodeWithText("GitHub").assertIsSelected().assertIsEnabled()
        compose.onNodeWithText("当前选项").assertIsSelected()
        compose.onNodeWithText("自动刷新").assertIsOn()
        compose.onAllNodes(isToggleable()).assertCountEquals(1)
        val bounds = compose.onNodeWithText("本机").getUnclippedBoundsInRoot()
        assertTrue(bounds.bottom - bounds.top >= 48.dp)
    }

    @Test fun reactionBarDoesNotFakeIncrementBeforeServerConfirmsUnknownReaction() {
        val gate = CompletableDeferred<Boolean>()
        compose.setContent {
            MobileGhTheme {
                ReactionBar(Reactions(plusOne = 2)) {
                    gate.await()
                }
            }
        }
        compose.onNodeWithText("2").assertIsDisplayed()
        compose.onNodeWithText("2").performClick()
        compose.waitForIdle()
        // Viewer state was unknown on first tap: count stays at 2 while request is in flight.
        compose.onNodeWithText("2").assertIsDisplayed()
        compose.onNodeWithText("3").assertDoesNotExist()
        gate.complete(false)
        compose.waitUntil(5_000) {
            compose.onAllNodesWithText("1").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("1").assertIsDisplayed()
    }

    @Test fun disabledDropdownAndSwitchIgnoreClicks() {
        var dropdownClicks = 0
        var switchChanges = 0
        compose.setContent {
            MobileGhTheme {
                Column {
                    DropdownButton("排序", enabled = false) { dropdownClicks++ }
                    SwitchRow("允许 Fork", checked = false, enabled = false) { switchChanges++ }
                }
            }
        }
        compose.onNodeWithText("排序").performClick()
        compose.onNodeWithText("允许 Fork").assertIsNotEnabled().performClick()
        compose.runOnIdle {
            assertEquals(0, dropdownClicks)
            assertEquals(0, switchChanges)
        }
    }

    @Test fun loadingAnimationCentersHorizontallyWithinContainer() {
        compose.setContent {
            MobileGhTheme {
                Loading(Modifier.width(300.dp))
            }
        }
        val indicator = compose.onNode(
            SemanticsMatcher.expectValue(SemanticsProperties.ProgressBarRangeInfo, androidx.compose.ui.semantics.ProgressBarRangeInfo.Indeterminate),
        )
        val bounds = indicator.getUnclippedBoundsInRoot()
        val center = (bounds.left + bounds.right) / 2f
        assertEquals(150f, center.value, 2f)
    }
}
