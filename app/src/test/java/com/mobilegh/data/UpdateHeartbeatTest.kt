package com.mobilegh.data

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.encodeToString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class UpdateHeartbeatTest {
    private fun info(version: String) = Update.Info(version, "v$version", null, "app.apk", "https://example.org/app.apk", 100)

    @Test fun oneImmediateCheckThenCooldownAcrossRapidSwitches() = runTest {
        val checks = mutableListOf<Long>()
        val timer = UpdateHeartbeat(backgroundScope, { currentTime }) { checks += currentTime }
        timer.setForeground(true)
        timer.setForeground(true)
        runCurrent()
        assertEquals(listOf(0L), checks)
        timer.setForeground(false)
        advanceTimeBy(30_000)
        timer.setForeground(true)
        advanceTimeBy(89_999)
        runCurrent()
        assertEquals(1, checks.size)
        advanceTimeBy(1)
        runCurrent()
        assertEquals(listOf(0L, 120_000L), checks)
        timer.setForeground(false)
        advanceTimeBy(120_000)
        timer.setForeground(true)
        runCurrent()
        assertEquals(240_000L, checks.last())
    }

    @Test fun heartbeatStopsWhenBackgroundedAndResumesOnce() = runTest {
        val checks = mutableListOf<Long>()
        val timer = UpdateHeartbeat(backgroundScope, { currentTime }) { checks += currentTime }
        timer.setForeground(true)
        advanceTimeBy(1_800_001)
        assertEquals(listOf(0L, 900_000L, 1_800_000L), checks)
        timer.setForeground(false)
        advanceTimeBy(9_000_000)
        assertEquals(3, checks.size)
        timer.setForeground(true)
        runCurrent()
        assertEquals(4, checks.size)
        assertEquals(currentTime, checks.last())
    }

    @Test fun leavingForegroundCancelsAnActiveRequest() = runTest {
        var cancelled = false
        val timer = UpdateHeartbeat(backgroundScope, { currentTime }) {
            try { awaitCancellation() } finally { cancelled = true }
        }
        timer.setForeground(true)
        runCurrent()
        timer.setForeground(false)
        runCurrent()
        assertTrue(cancelled)
    }

    @Test fun unchangedReleaseKeepsThePersistedInfoAndAdvancesLastCheckTime() = runTest {
        val initial = ReleaseSnapshot("W/\"etag\"", info("0.42.0"))
        val restored = Api.plain.decodeFromString<ReleaseSnapshot>(Api.plain.encodeToString(initial))
        val checks = UpdateChecks(restored, { currentTime }, { validator, force ->
            assertEquals(initial.latestEtag, validator)
            assertTrue(force)
            ReleaseResult.NotModified
        }, { error("304 has no payload") }, { error("304 must keep the cached result") })
        advanceTimeBy(7_000)
        assertEquals(initial.available, checks.check(force = true, quiet = true))
        assertEquals(7_000L, checks.lastCheckAt)
        assertEquals(initial, checks.snapshot)
        assertNull(checks.error)
        assertFalse(checks.checking)
    }

    @Test fun silentFailureDoesNotClearAnUpdateOrReplaceAManualFailure() = runTest {
        val initial = ReleaseSnapshot("etag", info("0.42.0"))
        val checks = UpdateChecks(initial, { currentTime }, { validator, _ ->
            throw ApiException(503, if (validator == null) "manual" else "silent")
        }, { null }, {})
        checks.check(true, true)
        assertNull(checks.error)
        assertNull(checks.lastCheckAt)
        checks.check(true, false)
        assertEquals("manual", checks.error)
        checks.check(true, true)
        assertEquals("manual", checks.error)
        assertEquals(initial, checks.snapshot)
    }

    @Test fun newerReleaseSupersedesSkippedOrPromptedVersion() = runTest {
        var saved: ReleaseSnapshot? = null
        val checks = UpdateChecks(ReleaseSnapshot("old", info("0.42.0")), { currentTime }, { etag, _ ->
            assertEquals("old", etag)
            ReleaseResult.Modified(Release(tagName = "v0.42.1"), "new")
        }, { info(it.tagName.removePrefix("v")) }, { saved = it })
        val found = requireNotNull(checks.check(true, true))
        assertEquals(ReleaseSnapshot("new", info("0.42.1")), saved)
        assertTrue(shouldPromptUpdate(found.version, "0.42.0", "0.42.0"))
        assertFalse(shouldPromptUpdate(found.version, found.version, null))
        assertFalse(shouldPromptUpdate(found.version, null, found.version))
    }

    @Test fun manualCheckBypassesValidatorAndNeverOverlapsSilentRequests() = runTest {
        val gate = CompletableDeferred<Unit>()
        val validators = mutableListOf<String?>()
        val checks = UpdateChecks(ReleaseSnapshot("etag", info("0.42.0")), { currentTime }, { etag, _ ->
            validators += etag
            gate.await()
            if (etag == null) ReleaseResult.NotFound else ReleaseResult.NotModified
        }, { null }, {})
        val silent = async { checks.check(true, true) }
        runCurrent()
        assertFalse(checks.checking)
        val manual = async { checks.check(true, false) }
        runCurrent()
        assertEquals(listOf("etag"), validators)
        gate.complete(Unit)
        silent.await()
        manual.await()
        assertEquals(listOf("etag", null), validators)
        assertEquals(ReleaseSnapshot(), checks.snapshot)
    }
}
