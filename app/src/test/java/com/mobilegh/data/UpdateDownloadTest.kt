package com.mobilegh.data

import org.junit.Assert.*
import org.junit.Test

class UpdateDownloadTest {
    private val name = "app-arm64-v8a-release.apk"
    private val link = "https://github.com/sheep-programmer/mobilegh/releases/download/v2.1.0/$name"
    private val digest = "1".repeat(64)
    private val info = Update.Info("2.1.0", "v2.1.0", null, name, link, 42, "sha256:$digest")
    private val update = DownloadTask(key = "wanted", url = link, filename = name, state = DownloadState.Complete,
        downloaded = 42, total = 42, expectedSha256 = digest, isAppUpdate = true)

    @Test fun numberedFilesMatchOnlyTheActualReleaseAndDigest() {
        assertTrue(update.copy(filename = "app (1).apk", requestedFilename = name).matchesUpdate(info))
        assertFalse(update.copy(url = link.replace("2.1.0","2.0.0")).matchesUpdate(info))
        assertFalse(update.copy(isAppUpdate = false).matchesUpdate(info))
        assertFalse(update.copy(expectedSha256 = null).matchesUpdate(info))
        assertFalse(update.copy(downloaded = 18).matchesUpdate(info))
        assertTrue(update.copy(state = DownloadState.Waiting, paused = true, downloaded = 18).matchesUpdate(info))
    }

    @Test fun cleanupCannotRemoveAnUnrelatedOrOlderPackage() {
        fun matches(task: DownloadTask, key: String?) = installedUpdateMatches(task, key, name, info.version)
        assertTrue(matches(update, "wanted"))
        assertFalse(matches(update.copy(key = "other"), "wanted"))
        assertFalse(matches(update.copy(isAppUpdate = false), "wanted"))
        assertFalse(matches(update.copy(state = DownloadState.Running), "wanted"))
        assertTrue(matches(update.copy(filename = "copy.apk", requestedFilename = name), null))
        assertFalse(matches(update.copy(url = link.replace("2.1.0", "2.0.0")), null))
        assertFalse(matches(update.copy(url = link.replace("sheep-programmer", "other")), null))
        assertFalse(shouldRemoveInstalledPackage("invalid1", "2.1.0"))
    }

    @Test fun architectureSelectionRejectsPluginsDebugBuildsAndIncompatibleApks() {
        fun asset(name: String) = Asset(name = name, browserDownloadUrl = "https://example.test/$name")
        val exact = asset(name)
        val universal = asset("app-universal-release.apk")
        val wrong = listOf(asset("mobilegh-offline-translation.apk"), asset("app-x86_64-release.apk"),
            asset("app-arm64-v8a-debug.apk"), exact.copy(digest = "sha256:bad"), exact.copy(browserDownloadUrl = ""))
        assertNull(selectUpdateApk(wrong, "arm64-v8a"))
        assertEquals(universal, selectUpdateApk(wrong + universal, "arm64-v8a"))
        assertEquals(exact, selectUpdateApk(wrong + universal + exact, "arm64-v8a"))
    }

    @Test fun aStalledConnectionStopsShowingAnOutdatedSpeed() {
        val pace = DownloadPace(0, 0)
        pace.sample(1200, 12000)
        assertEquals(10000L, pace.displaySpeed)
        pace.sample(4200, 12000)
        assertNull(pace.displaySpeed)
        pace.sample(4700, 14000)
        assertNotNull(pace.displaySpeed)
    }

    @Test fun savingCannotBePausedOrCancelledAndTransientStateIsNotRestored() {
        val saving = update.copy(state = DownloadState.Running, saving = true, bytesPerSecond = 45000)
        assertTrue(saving.active)
        assertFalse(saving.canCancel)
        assertFalse(saving.canTogglePause)
        val restored = Api.plain.decodeFromString<DownloadTask>(Api.plain.encodeToString(DownloadTask.serializer(), saving))
        assertFalse(restored.saving)
        assertNull(restored.bytesPerSecond)
    }
}
