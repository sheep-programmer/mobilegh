package com.mobilegh.ui

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.mobilegh.data.ContributionPoint
import com.mobilegh.data.ContributionRange
import com.mobilegh.nav.LocalEntry
import com.mobilegh.nav.LocalNav
import com.mobilegh.nav.Navigator
import com.mobilegh.nav.Screen
import com.mobilegh.ui.components.ContributionPieScreen
import com.mobilegh.ui.components.GhTopTabBar
import com.mobilegh.ui.screens.ContributionRangeFilter
import com.mobilegh.ui.screens.WeeklyContributionGraph
import com.mobilegh.ui.theme.MobileGhTheme
import java.time.LocalDate
import org.junit.Assert.assertTrue
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ContributionGraphTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun narrowContributionPageScrollsFromTheRingAndRetainsSelection() {
        val nav = Navigator()
        val route = Screen.ContributionPie("octo", 30, 10, 5, 0, 0, 3, selected = 1)
        try {
            compose.runOnUiThread { nav.push(route) }
            compose.setContent {
                MobileGhTheme {
                    CompositionLocalProvider(LocalNav provides nav, LocalEntry provides nav.top,
                        LocalDensity provides Density(LocalDensity.current.density, 1.8f)) {
                        Column(Modifier.width(300.dp).height(550.dp)) { ContributionPieScreen(route) }
                    }
                }
            }
            val initialTop = compose.onNodeWithTag("contribution-ring").fetchSemanticsNode().boundsInRoot.top
            compose.onNodeWithTag("contribution-ring").performTouchInput { swipeUp() }
            val movedTop = compose.onNodeWithTag("contribution-ring").fetchSemanticsNode().boundsInRoot.top
            assertTrue(movedTop < initialTop)
            val pullRequests = compose.onNode(hasText("Pull Requests") and hasClickAction())
            pullRequests.performScrollTo().assertIsSelected()
            compose.onNodeWithText("Issues").performScrollTo().assertIsNotEnabled()
            compose.onNodeWithText("另有 3 次私有仓库贡献", substring = true).performScrollTo().assertIsDisplayed()
            compose.onNodeWithTag("contribution-ring").performScrollTo().assertIsDisplayed()
            pullRequests.assertIsSelected()
        } finally {
            compose.runOnUiThread { nav.dispose() }
        }
    }

    @Test fun tabSelectionDoesNotShiftShortLabels() {
        val selected = androidx.compose.runtime.mutableIntStateOf(0)
        compose.setContent {
            MobileGhTheme { GhTopTabBar(listOf("A", "B", "C"), selected.intValue) { selected.intValue = it } }
        }
        val before = compose.onNodeWithText("B").fetchSemanticsNode().boundsInRoot
        compose.onNodeWithText("C").performClick()
        val after = compose.onNodeWithText("B").fetchSemanticsNode().boundsInRoot
        assertEquals(before, after)
    }

    @Test fun emptyWeeksHaveAnEmptyState() {
        compose.setContent { MobileGhTheme { WeeklyContributionGraph(emptyList(), 42.dp) } }
        compose.onNodeWithText("暂无每周趋势数据").assertIsDisplayed()
    }

    @Test fun narrowChartFilterKeepsAllRangesAndCustomDatesReachable() {
        val range = mutableStateOf(ContributionRange.All)
        val today = LocalDate.of(2026, 1, 29)
        compose.setContent {
            MobileGhTheme {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                    Column(Modifier.width(280.dp).verticalScroll(rememberScrollState())) {
                        ContributionRangeFilter(
                            range.value, "2026-01-01", today.toString(), today, null,
                            onSelect = { range.value = it }, onStartChange = {}, onEndChange = {},
                        )
                    }
                }
            }
        }
        for (option in ContributionRange.entries) {
            val button = compose.onNodeWithText(option.label)
            button.performScrollTo().performClick().assertIsSelected()
            button.assertHeightIsAtLeast(48.dp)
        }
        compose.onNodeWithText("2026-01-01").performScrollTo().assertIsDisplayed()
        compose.onNodeWithContentDescription("选择结束日期（UTC，含当天）").performScrollTo().assertHasClickAction()
    }

    @Test fun singleWeekShowsItsExactValueWithoutAnUnscaledBar() {
        compose.setContent {
            MobileGhTheme { WeeklyContributionGraph(listOf(point(1, 1234)), 42.dp) }
        }
        compose.onNodeWithText("1,234 次提交", substring = true).assertIsDisplayed()
    }

    @Test fun narrowLargeFontGraphKeepsExactZeroMissingAndLargeValuesReadable() {
        compose.setContent {
            MobileGhTheme {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                    Column(Modifier.width(180.dp).verticalScroll(rememberScrollState())) {
                        WeeklyContributionGraph(listOf(point(1, Long.MAX_VALUE), point(8, 0), point(15, null)), 42.dp)
                    }
                }
            }
        }
        // 默认选中最后一周（数据缺失），用前一周按钮逐周回看，每周只显示一行明细
        compose.onNodeWithText("数据缺失", substring = true).performScrollTo().assertIsDisplayed()
        val before = compose.onAllNodes(hasClickAction()).fetchSemanticsNodes().size
        assertTrue("应有前后周按钮", before >= 2)
        compose.onAllNodes(hasClickAction())[0].performClick()
        compose.onNodeWithText("0 次提交", substring = true).assertExists()
        compose.onAllNodes(hasClickAction())[0].performClick()
        compose.onNodeWithText("9,223,372,036,854,775,807 次提交", substring = true).performScrollTo().assertIsDisplayed()
    }

    @Test fun tapDragAndAccessibilityCanInspectAndReopenTheChart() {
        compose.setContent {
            MobileGhTheme {
                WeeklyContributionGraph(listOf(point(1, 4), point(8, 0), point(15, 11)), 42.dp)
            }
        }
        val chart = compose.onNodeWithContentDescription("的每周提交", substring = true)
        compose.onNodeWithContentDescription("下一周").assertIsNotEnabled()
        chart.performTouchInput { click(center) }
        compose.onNodeWithText("0 次提交").assertIsDisplayed()
        chart.performTouchInput { swipe(center, Offset(width * 0.05f, center.y)) }
        compose.onNodeWithText("4 次提交").assertIsDisplayed()
        compose.onNodeWithContentDescription("上一周").assertIsNotEnabled()
        compose.onNodeWithContentDescription("下一周").performClick()
        chart.performTouchInput { click(center) }
        compose.onNodeWithText("0 次提交").assertDoesNotExist()
        chart.performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        compose.onNodeWithText("11 次提交").assertIsDisplayed()
    }

    @Test fun pagingBackSelectsTheAdjacentWeekAndKeepsTheNewerWeeksReachable() {
        val weeks = mutableStateOf(listOf(point(22, 3), point(29, 9)))
        compose.setContent {
            MobileGhTheme {
                WeeklyContributionGraph(weeks.value, 42.dp, hasEarlier = weeks.value.size == 2) {
                    weeks.value = listOf(point(1, 8), point(8, 7), point(15, 6)) + weeks.value
                }
            }
        }
        compose.onNodeWithContentDescription("上一周").performClick()
        compose.onNodeWithContentDescription("再往前看 3 周").performClick()
        compose.onNodeWithText("6 次提交").assertIsDisplayed()
        compose.onNodeWithContentDescription("下一周").performClick()
        compose.onNodeWithText("3 次提交").assertIsDisplayed()
    }

    @Test fun allWeeksRemainReachableAcrossAQuietYearAndTheCaptionCountsEveryVisibleBar() {
        val start = LocalDate.of(2024, 1, 7)
        val points = (0L..53L).map { week ->
            ContributionPoint(start.plusWeeks(week), when (week) {
                0L -> 17L
                2L -> 8L
                53L -> 2L
                else -> 0L
            })
        }
        compose.setContent { MobileGhTheme { WeeklyContributionGraph(points, 68.dp) } }
        compose.onNodeWithText("共 52 周，提交 10 次").assertIsDisplayed()
        compose.onNodeWithContentDescription("查看更早的周").performClick()
        compose.onNodeWithText("共 2 周，提交 17 次").assertIsDisplayed()
        compose.onNodeWithContentDescription("查看更早的周").assertIsNotEnabled()
        compose.onNodeWithContentDescription("查看更新的周").performClick()
        compose.onNodeWithText("共 52 周，提交 10 次").assertIsDisplayed()
    }

    @Test fun recentTotalsDoNotWrapOrTreatMissingWeeksAsZero() {
        compose.setContent {
            MobileGhTheme {
                WeeklyContributionGraph(listOf(point(1, Long.MAX_VALUE), point(8, 1), point(15, null)), 42.dp)
            }
        }
        compose.onNodeWithText("≥9,223,372,036,854,775,808", substring = true).assertExists()
    }

    private fun point(day: Int, commits: Long?) = ContributionPoint(
        start = LocalDate.of(2026, 1, day), commits = commits,
    )
}
