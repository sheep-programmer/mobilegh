package com.mobilegh.ui.screens

import com.mobilegh.data.Api
import com.mobilegh.data.ApiException
import com.mobilegh.data.Resp
import com.mobilegh.data.Ruleset
import com.mobilegh.data.checkAlertResponse
import com.mobilegh.i18n.tr
import com.mobilegh.nav.Loader
import com.mobilegh.nav.Screen
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import okhttp3.Headers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNull
import org.junit.Test

class RepoPanelsTest {
    private suspend fun panel(code: Int, message: String, headers: Headers = Headers.Builder().build()) = coroutineScope {
        Loader<List<String>>(this) {
            val response = Resp(code, """{"message":"$message"}""", headers)
            response.checkAlertResponse()
            emptyList()
        }.also { it.load() }
    }

    @Test fun optionalPanelsHideOnlyInaccessibleResponses() = runBlocking {
        val denied = listOf(panel(403, "Forbidden"), panel(403, "Resource not accessible by integration"),
            panel(403, "Must have push access to repository"), panel(404, "Not Found"))
        assertTrue(denied.allPanelsHidden())
        for (code in listOf(401, 429, -1, 500, 502, 503, 504)) {
            val loader = panel(code, "Failed")
            assertFalse(loader.panelHidden())
            assertEquals(Api.friendly(code, "Failed"), loader.panelFailure())
            assertFalse((denied + loader).allPanelsHidden())
        }
        assertFalse((denied + panel(200, "Ok")).allPanelsHidden())
    }

    @Test fun throttlingByBodyOrHeadersIsRetryableEvenWithStatus403() = runBlocking {
        val failures = listOf(
            panel(403, "API rate limit exceeded"),
            panel(403, "Please wait a few minutes before you try again"),
            panel(403, "Forbidden", Headers.Builder().add("Retry-After", "60").build()),
            panel(403, "Forbidden", Headers.Builder().add("X-RateLimit-Remaining", "0").build()),
        )
        failures.forEach { loader ->
            assertFalse(loader.panelHidden())
            assertEquals(403, loader.httpErrorCode)
            assertNull(loader.panelNotice())
            assertTrue(loader.panelFailure() != null)
        }
        assertEquals(Api.friendly(403, "Rate limit", 60), failures[2].panelFailure())
    }

    @Test fun protectionDenialDoesNotHideReadableRulesets() = runBlocking {
        val protection = panel(404, "Not Found")
        val rulesets = coroutineScope {
            Loader(this) { listOf(Ruleset(id = 7, name = "Team checks")) }.also { it.load() }
        }
        assertNull(protection.panelData())
        assertTrue(protection.panelHidden())
        assertFalse(rulesets.panelHidden())
        assertEquals("Team checks", rulesets.panelData()?.single()?.name)
        assertNull(rulesets.panelFailure())
    }

    @Test fun disabledAndNoAnalysisAreNotesWithoutRetry() = runBlocking {
        val disabled = panel(403, "Dependabot alerts are disabled for this repository.")
        val noAnalysis = panel(404, "No analysis found")
        assertEquals(tr("此仓库未启用该功能"), disabled.panelNotice())
        assertEquals(tr("该仓库还没有代码扫描分析"), noAnalysis.panelNotice())
        for (loader in listOf(disabled, noAnalysis)) {
            assertFalse(loader.panelHidden())
            assertNull(loader.panelFailure())
        }
    }

    @Test fun silentPermissionLossHidesTheCachedPanelUntilAccessReturns() = runBlocking {
        val loader = coroutineScope {
            Loader<List<String>>(this) { throw ApiException(403, "Forbidden") }.also {
                it.accept(listOf("cached"))
                it.refreshSilently()
            }
        }
        assertNull(loader.error)
        assertNull(loader.panelData())
        assertTrue(loader.panelHidden())
        loader.accept(listOf("restored"))
        assertFalse(loader.panelHidden())
        assertEquals(listOf("restored"), loader.panelData())
    }

    @Test fun cachedDataSurvivesNetworkErrorsButNotAccessLossOrRemoval() = runBlocking {
        suspend fun refresh(code: Int, cached: List<String>) = coroutineScope {
            Loader<List<String>>(this) { throw ApiException(code, "Failure") }.also {
                it.accept(cached)
                it.refresh(fromPull = true)
            }
        }
        val previous = listOf("cached")
        val offline = refresh(-1, previous)
        assertEquals(previous, offline.panelData())
        assertEquals("Failure", offline.panelFailure())
        assertNull(refresh(-1, emptyList()).panelData())
        listOf(401, 403, 404, 410).forEach { code ->
            assertNull(refresh(code, previous).panelData())
        }
    }

    @Test fun popularContentOnlyOffersSupportedInAppRoutes() {
        assertEquals(Screen.Repo("octo", "app"), insightTarget("/octo/app"))
        assertEquals(Screen.Wiki("octo", "app", "Guide"), insightTarget("/octo/app/wiki/Guide"))
        assertNull(insightTarget("/octo/app/wiki/_edit/Guide"))
        assertNull(insightTarget("//example.org/path"))
        assertNull(insightTarget("https://example.org"))
        assertNull(insightTarget(""))
    }
}
