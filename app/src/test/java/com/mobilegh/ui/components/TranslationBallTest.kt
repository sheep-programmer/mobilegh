package com.mobilegh.ui.components

import com.mobilegh.data.TranslationDisplayMode
import com.mobilegh.data.TranslationEngine
import com.mobilegh.nav.isRepoScope
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class TranslationBallTest {
    @After
    fun restoreEngineDefaults() {
        TranslationEngine.chooseFloatingBallEnabled(false)
        TranslationEngine.restoreFloatingBallForSession()
        TranslationEngine.chooseFloatingBallAutoFade(true)
        TranslationEngine.chooseTopBarButtonEnabled(true)
        TranslationEngine.updateFloatingBallDock(dockedRight = true, yFraction = 0.72f)
    }

    @Test
    fun snapBallEdgeChoosesNearestHorizontalSide() {
        assertFalse(snapBallEdge(centerX = 120f, containerWidth = 1080f))
        assertFalse(snapBallEdge(centerX = 539f, containerWidth = 1080f))
        assertTrue(snapBallEdge(centerX = 540f, containerWidth = 1080f))
        assertTrue(snapBallEdge(centerX = 960f, containerWidth = 1080f))
    }

    @Test
    fun clampBallYFractionStaysInsideSafeRange() {
        assertEquals(0.14f, clampBallYFraction(centerY = -50f, minY = 100f, maxY = 1100f), 0.0001f)
        assertEquals(0.50f, clampBallYFraction(centerY = 600f, minY = 100f, maxY = 1100f), 0.0001f)
        assertEquals(0.86f, clampBallYFraction(centerY = 2000f, minY = 100f, maxY = 1100f), 0.0001f)
    }

    @Test
    fun dismissZoneDetectsBottomCenterDrop() {
        assertTrue(
            isInDismissZone(
                ballCenterX = 540f,
                ballCenterY = 1860f,
                containerWidth = 1080f,
                containerHeight = 1920f,
                zoneRadiusPx = 180f,
                bottomMarginPx = 100f,
            ),
        )
        assertFalse(
            isInDismissZone(
                ballCenterX = 120f,
                ballCenterY = 1860f,
                containerWidth = 1080f,
                containerHeight = 1920f,
                zoneRadiusPx = 180f,
                bottomMarginPx = 100f,
            ),
        )
        assertFalse(
            isInDismissZone(
                ballCenterX = 540f,
                ballCenterY = 900f,
                containerWidth = 1080f,
                containerHeight = 1920f,
                zoneRadiusPx = 180f,
                bottomMarginPx = 100f,
            ),
        )
    }

    @Test
    fun panelOffsetOpensOppositeDockedEdgeAndStaysInBounds() {
        val (leftX, midY) = computePanelOffset(
            ballX = 920,
            ballY = 1000,
            ballSizePx = 120,
            panelWidthPx = 600,
            panelHeightPx = 700,
            containerWidth = 1080,
            containerHeight = 1920,
            marginPx = 24,
        )
        assertEquals(920 - 600 - 24, leftX)
        assertEquals(1000 + 60 - 350, midY)

        val (rightX, topClampedY) = computePanelOffset(
            ballX = 24,
            ballY = 40,
            ballSizePx = 120,
            panelWidthPx = 600,
            panelHeightPx = 700,
            containerWidth = 1080,
            containerHeight = 1920,
            marginPx = 24,
        )
        assertEquals(24 + 120 + 24, rightX)
        assertEquals(24, topClampedY)
    }

    @Test
    fun floatingBallVisibilitySupportsSessionHideAndPermanentDisable() {
        // Off by default until explicitly enabled
        assertFalse(TranslationEngine.floatingBallEnabled)
        assertFalse(TranslationEngine.floatingBallVisible)

        TranslationEngine.chooseFloatingBallEnabled(true)
        assertTrue(TranslationEngine.floatingBallVisible)

        TranslationEngine.hideFloatingBallForSession()
        assertTrue(TranslationEngine.floatingBallEnabled)
        assertTrue(TranslationEngine.floatingBallHiddenForSession)
        assertFalse(TranslationEngine.floatingBallVisible)

        TranslationEngine.restoreFloatingBallForSession()
        assertTrue(TranslationEngine.floatingBallVisible)

        TranslationEngine.chooseFloatingBallEnabled(false)
        assertFalse(TranslationEngine.floatingBallEnabled)
        assertFalse(TranslationEngine.floatingBallVisible)

        // Re-enabling clears any previous session hide as well
        TranslationEngine.hideFloatingBallForSession()
        TranslationEngine.chooseFloatingBallEnabled(true)
        assertTrue(TranslationEngine.floatingBallVisible)
        assertFalse(TranslationEngine.floatingBallHiddenForSession)
    }

    @Test
    fun masterSwitchRemembersTheStyleAndIsIndependentOfVisibleContent() {
        val prevEnabled = com.mobilegh.data.Session.translateDocuments
        val prevMode = TranslationEngine.defaultDisplayMode
        try {
            com.mobilegh.data.Session.chooseDocumentTranslation(false)
            TranslationEngine.selectDefaultDisplayMode(TranslationDisplayMode.Bilingual)

            val repo = PageTranslation()
            assertFalse(repo.active)

            repo.setEnabled(true)
            assertTrue(com.mobilegh.data.Session.translateDocuments)
            assertEquals(TranslationDisplayMode.Bilingual, repo.mode)

            repo.mode = TranslationDisplayMode.Translated
            repo.setTranslationVisible("row", true)
            repo.setTranslationVisible("row", false)
            assertEquals(TranslationDisplayMode.Off, repo.displayedMode)
            assertTrue(repo.active)
            repo.setEnabled(false)
            assertFalse(repo.active)
            repo.setEnabled(true)
            repo.setEnabled(true)
            assertTrue(com.mobilegh.data.Session.translateDocuments)
            assertEquals(TranslationDisplayMode.Translated, repo.mode)
        } finally {
            com.mobilegh.data.Session.chooseDocumentTranslation(prevEnabled)
            TranslationEngine.selectDefaultDisplayMode(prevMode)
        }
    }

    @Test
    fun pageTranslationRegistryTracksActiveEntrySafely() {
        val registry = PageTranslationRegistry()
        val first = PageTranslation(TranslationDisplayMode.Off, syncedToGlobal = false)
        val second = PageTranslation(TranslationDisplayMode.Bilingual, syncedToGlobal = false)

        registry.register("entry-1", first)
        assertSame(first, registry.activeFor("entry-1"))

        // Replacing same entry with a newer controller and disposing the stale one must not wipe the newer one
        registry.register("entry-1", second)
        registry.unregister("entry-1", first)
        assertSame(second, registry.activeFor("entry-1"))

        registry.unregister("entry-1", second)
        assertNull(registry.activeFor("entry-1"))
    }

    @Test
    fun pageTranslationSyncsGloballyAcrossAllPages() {
        val prevEnabled = com.mobilegh.data.Session.translateDocuments
        val prevMode = TranslationEngine.defaultDisplayMode
        val prevTarget = TranslationEngine.targetLanguage
        try {
            com.mobilegh.data.Session.chooseDocumentTranslation(false)
            TranslationEngine.selectDefaultDisplayMode(TranslationDisplayMode.Bilingual)
            TranslationEngine.selectTargetLanguage("auto")

            val home = PageTranslation()
            val repo = PageTranslation()
            val issue = PageTranslation()

            assertFalse(home.active)
            assertFalse(repo.active)
            assertFalse(issue.active)

            // Turning translation ON from one page activates all pages together
            home.toggleQuick()
            assertTrue(com.mobilegh.data.Session.translateDocuments)
            assertEquals(TranslationDisplayMode.Bilingual, home.mode)
            assertEquals(TranslationDisplayMode.Bilingual, repo.mode)
            assertEquals(TranslationDisplayMode.Bilingual, issue.mode)

            // Switching display style from a repo page syncs to Home and Issue
            repo.mode = TranslationDisplayMode.Translated
            assertEquals(TranslationDisplayMode.Translated, home.mode)
            assertEquals(TranslationDisplayMode.Translated, issue.mode)

            // Switching target language syncs globally
            issue.selectTarget("ja")
            assertEquals("ja", home.selectedTargetCode)
            assertEquals("ja", repo.selectedTargetCode)
            assertEquals("ja", TranslationEngine.targetLanguage)

            // Turning OFF from any page restores original everywhere
            repo.mode = TranslationDisplayMode.Off
            assertFalse(com.mobilegh.data.Session.translateDocuments)
            assertEquals(TranslationDisplayMode.Off, home.mode)
            assertEquals(TranslationDisplayMode.Off, issue.mode)
            issue.selectTarget("en")
            assertFalse(home.active)
            repo.setEnabled(true)
            val nextPage = PageTranslation()
            assertEquals("en", nextPage.selectedTargetCode)
            assertEquals(TranslationDisplayMode.Translated, nextPage.mode)
            assertTrue(home.active)
        } finally {
            com.mobilegh.data.Session.chooseDocumentTranslation(prevEnabled)
            TranslationEngine.selectDefaultDisplayMode(prevMode)
            TranslationEngine.selectTargetLanguage(prevTarget)
        }
    }

    @Test
    fun screenRepoScopeDistinguishesRepoPagesFromGlobalPages() {
        assertTrue(com.mobilegh.nav.Screen.Repo("o", "r").isRepoScope())
        assertTrue(com.mobilegh.nav.Screen.IssueDetail("o", "r", 1, false).isRepoScope())
        assertTrue(com.mobilegh.nav.Screen.CommitDetail("o", "r", "abc").isRepoScope())
        assertTrue(com.mobilegh.nav.Screen.Releases("o", "r").isRepoScope())
        assertTrue(com.mobilegh.nav.Screen.Wiki("o", "r").isRepoScope())
        assertTrue(com.mobilegh.nav.Screen.FileView("o", "r", "README.md", null).isRepoScope())
        assertTrue(com.mobilegh.nav.Screen.Projects(com.mobilegh.data.ProjectOwnerKind.Repo, "o", "r").isRepoScope())
        assertTrue(com.mobilegh.nav.Screen.Codespaces("o", "r").isRepoScope())

        assertFalse(com.mobilegh.nav.Screen.Root.isRepoScope())
        assertFalse(com.mobilegh.nav.Screen.Search().isRepoScope())
        assertFalse(com.mobilegh.nav.Screen.Settings.isRepoScope())
        assertFalse(com.mobilegh.nav.Screen.Notifications.isRepoScope())
        assertFalse(com.mobilegh.nav.Screen.Profile("u").isRepoScope())
        assertFalse(com.mobilegh.nav.Screen.Trending.isRepoScope())
        assertFalse(com.mobilegh.nav.Screen.Projects(com.mobilegh.data.ProjectOwnerKind.User, "u").isRepoScope())
        assertFalse(com.mobilegh.nav.Screen.Codespaces().isRepoScope())
    }
}
