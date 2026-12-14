package com.mobilegh.ui.screens

import com.mobilegh.data.Api
import com.mobilegh.data.ApiException
import com.mobilegh.data.Ruleset
import com.mobilegh.i18n.tr
import com.mobilegh.nav.Loader
import com.mobilegh.nav.Screen
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RepoPanelsTest {
    @Test fun permissionHintsRequireMatchingStatusAndEvidence() {
        val missing = Api.friendly(404, "Not Found")
        val limited = Api.friendly(403, "API rate limit exceeded")
        val noAccess = Api.friendly(403, "Resource not accessible by integration")
        val needsPush = Api.friendly(403, "Must have push access to repository")
        assertEquals(missing, panelMessage(404, missing))
        assertEquals(limited, panelMessage(403, limited))
        assertEquals(tr("GitHub 拒绝访问，请检查账号或令牌权限"), panelMessage(403, noAccess))
        assertEquals(tr("需要该仓库的写入权限才能查看"), panelMessage(403, needsPush))
        assertEquals(needsPush, panelMessage(-1, needsPush))
        assertEquals("Not Found (403)", panelMessage(null, "Not Found (403)"))
    }

    @Test fun protectionDenialDoesNotHideReadableRulesets() = runBlocking {
        val protection = coroutineScope {
            Loader<String>(this) { throw ApiException(403, "Forbidden (403)") }.also { it.load() }
        }
        val rulesets = coroutineScope {
            Loader(this) { listOf(Ruleset(id = 7, name = "Team checks")) }.also { it.load() }
        }
        assertNull(protection.panelData())
        assertEquals(tr("GitHub 拒绝访问，请检查账号或令牌权限"), protection.panelFailure())
        assertEquals("Team checks", rulesets.panelData()?.single()?.name)
        assertNull(rulesets.panelFailure())
    }

    @Test fun silentRefreshKeepsAnExplicitDisabledReason() = runBlocking {
        val message = tr("此仓库未启用该功能")
        val loader = coroutineScope {
            Loader<List<String>>(this) { throw ApiException(403, message) }.also {
                it.accept(emptyList())
                it.refreshSilently()
            }
        }
        assertNull(loader.error)
        assertNull(loader.panelData())
        assertEquals(message, loader.panelFailure())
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
