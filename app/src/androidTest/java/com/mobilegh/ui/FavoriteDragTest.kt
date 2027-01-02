package com.mobilegh.ui

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.mobilegh.data.BuiltinShortcut
import com.mobilegh.data.FavoriteRepo
import com.mobilegh.data.HomePrefs
import com.mobilegh.data.Session
import com.mobilegh.data.User
import com.mobilegh.i18n.AppLanguage
import com.mobilegh.i18n.I18n
import com.mobilegh.nav.LocalEntry
import com.mobilegh.nav.LocalNav
import com.mobilegh.nav.Navigator
import com.mobilegh.ui.screens.FavoritesScreen
import com.mobilegh.ui.screens.HomeCustomizeScreen
import com.mobilegh.ui.theme.MobileGhTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class FavoriteDragTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val nav = Navigator()
    private val login = "mobilegh-drag-fixture"
    private var previousLogin: String? = null
    private var language = AppLanguage.Chinese

    private fun showPage(customize: Boolean = false, count: Int = 25) {
        compose.runOnUiThread {
            previousLogin = Session.login
            language = I18n.choice
            I18n.select(AppLanguage.Chinese)
            Session.signIn("local-drag-fixture", User(login = login))
            HomePrefs.setFavorites(List(count) { FavoriteRepo("octo", "repo-$it") })
            HomePrefs.resetShortcuts()
        }
        compose.setContent {
            CompositionLocalProvider(LocalNav provides nav, LocalEntry provides nav.top) {
                MobileGhTheme {
                    if (customize) HomeCustomizeScreen() else FavoritesScreen(initialOrganize = true)
                }
            }
        }
    }

    @After fun dispose() = compose.runOnUiThread {
        nav.dispose()
        if (Session.login == login) {
            Session.signOut()
            previousLogin?.let(Session::switchTo)
        }
        I18n.select(language)
    }

    private fun handle(index: Int) = compose.onNodeWithContentDescription("调整收藏 octo/repo-$index")
    private fun center(index: Int) = handle(index).assertIsDisplayed().fetchSemanticsNode().boundsInRoot.center
    private fun order() = compose.runOnIdle { HomePrefs.layout().favorites.map { it.name } }

    private fun drag(start: Offset, end: Offset, hold: Boolean = false, cancel: Boolean = false) {
        val root = compose.onRoot()
        root.performTouchInput { down(start) }
        if (hold) compose.mainClock.advanceTimeBy(650)
        repeat(5) { step ->
            root.performTouchInput { moveTo(start + (end - start) * ((step + 1) / 5f), 48) }
            compose.mainClock.advanceTimeBy(48)
        }
        root.performTouchInput { if (cancel) cancel() else up() }
    }

    @Test fun organizerKeepsTheDragAcrossFramesAndRepeatedMoves() {
        showPage()
        val top = center(0)
        val bottom = center(5)
        drag(top, bottom)
        assertEquals("repo-0", order()[5])
        drag(center(0), top, hold = true)
        assertEquals("repo-0", order().first())
    }

    @Test fun customizeFavoritesCanMoveByLongPressAndByHandle() {
        showPage(customize = true, count = 6)
        handle(5).performScrollTo()
        val title = compose.onNodeWithText("repo-4").assertIsDisplayed().fetchSemanticsNode().boundsInRoot.center
        drag(title, title + center(1) - center(4), hold = true)
        assertEquals("repo-4", order()[1])
        drag(center(4), center(2))
        assertEquals("repo-4", order()[3])
    }

    @Test fun draggingAtViewportEdgesReachesFavoritesBeyondTheScreen() {
        showPage()
        dragToBothEdges()
    }

    @Test fun customizeUsesItsOwnScrolledViewportForEdgeDragging() {
        showPage(customize = true)
        handle(0).performScrollTo()
        dragToBothEdges()
    }

    private fun dragToBothEdges() {
        val viewport = compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange))
            .fetchSemanticsNode().boundsInRoot
        val root = compose.onRoot()
        fun moveToEdge(edge: Float) {
            val before = order()
            val start = center(0)
            root.performTouchInput {
                down(start)
                moveTo(Offset(start.x, edge), 120)
            }
            compose.mainClock.advanceTimeBy(3_000)
            assertEquals(before, order())
            root.performTouchInput { up() }
        }
        moveToEdge(viewport.bottom - 4f)
        assertEquals("repo-0", order().last())
        moveToEdge(viewport.top + 4f)
        assertEquals("repo-0", order().first())
    }

    @Test fun replacingFavoritesDuringDragCancelsTheOldDropAndKeepsButtonsUsable() {
        showPage(count = 6)
        val root = compose.onRoot()
        val start = center(0)
        val target = center(4)
        root.performTouchInput { down(start); moveTo(target) }
        val names = order()
        assertEquals("repo-0", names.first())
        compose.runOnIdle { HomePrefs.setFavorites(HomePrefs.layout().favorites.reversed()) }
        root.performTouchInput { up() }
        assertEquals(names.reversed(), order())
        compose.onNodeWithContentDescription("下移 repo-5").performTouchInput { click() }
        assertEquals("repo-5", order()[1])
        drag(center(5), center(2))
        assertEquals("repo-5", order()[3])
    }

    @Test fun cancelledDragDoesNotMoveOrBlockNormalScrolling() {
        showPage()
        val before = order()
        drag(center(0), center(4), cancel = true)
        assertEquals(before, order())
        val original = center(1).y
        compose.onRoot().performTouchInput { swipeUp() }
        assertTrue(handle(1).fetchSemanticsNode().boundsInRoot.center.y < original)
        assertEquals(before, order())
    }

    @Test fun shortcutLongPressCanCrossGridRows() {
        showPage(customize = true)
        val from = compose.onNodeWithText("动态").assertIsDisplayed().fetchSemanticsNode().boundsInRoot.center
        val to = compose.onNodeWithText("仓库").assertIsDisplayed().fetchSemanticsNode().boundsInRoot.center
        val target = compose.runOnIdle { HomePrefs.layout().visibleSlots().indexOfFirst { it.id == BuiltinShortcut.Repos.id } }
        drag(from, to, hold = true)
        compose.runOnIdle { assertEquals(BuiltinShortcut.Activity.id, HomePrefs.layout().visibleSlots()[target].id) }
    }
}
