package com.mobilegh.ui

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import com.mobilegh.data.*
import com.mobilegh.i18n.AppLanguage
import com.mobilegh.i18n.I18n
import com.mobilegh.nav.LocalEntry
import com.mobilegh.nav.LocalNav
import com.mobilegh.nav.Navigator
import com.mobilegh.ui.components.DownloadHost
import com.mobilegh.ui.components.FileInfoDialog
import com.mobilegh.ui.screens.UpdatePanel
import com.mobilegh.ui.theme.MobileGhTheme
import java.io.File
import org.junit.*
import org.junit.Assert.*

class UpdateAndDownloadUiTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val nav = Navigator()
    private val language = I18n.choice
    private val theme = Session.themeMode
    private val original = Downloads.tasks.toList()
    private val selected = Downloads.selectedKey
    private val history = Downloads.showHistory
    private val finished = Downloads.finishedKey
    private val minimized = Downloads.minimized
    private val closed = Downloads.overlayClosed
    private val digest = "fe".repeat(32)
    private val name = "app-arm64-v8a-release.apk"
    private val url = "https://github.com/sheep-programmer/mobilegh/releases/download/v1.2.0/$name"
    private val info = Update.Info("1.2.0", "v1.2.0", """
        **探索与阅读**

        - 探索页支持图文瀑布流和列表切换。
        - README 优先显示缓存，后台检查更新。

        **仓库与下载**

        - 新增贡献排名和每周趋势图。
        - 修复多个版本使用相同安装包名称时的识别问题。
    """.trimIndent(), name, url, 10626107, "sha256:$digest", publishedAt = "2026-12-25T12:30:00Z")
    private val running = DownloadTask(key = "transfer", url = url, filename = name, isAppUpdate = true,
        state = DownloadState.Running, downloaded = 6_321_012, total = info.size, nodeName = "GitHub", bytesPerSecond = 821_002,
        expectedSha256 = digest)
    private var active = false

    @Before fun setup() = compose.runOnUiThread {
        Assume.assumeTrue(Downloads.activeCount == 0)
        active = true
        Downloads.closeOverlay()
        Downloads.tasks.clear()
        I18n.select(AppLanguage.Chinese)
        Session.themeMode = 1
    }

    @After fun restore() = compose.runOnUiThread {
        if (active) {
            Downloads.tasks.clear()
            Downloads.tasks.addAll(original)
            Downloads.closeOverlay()
            Downloads.showHistory = history
            Downloads.selectedKey = selected
            Downloads.finishedKey = finished
            Downloads.minimized = minimized
            Downloads.overlayClosed = closed
            Session.themeMode = theme
            I18n.select(language)
        }
        nav.dispose()
    }

    private fun shot(label: String) {
        compose.waitForIdle()
        val bmp = compose.onNode(isDialog()).captureToImage().asAndroidBitmap()
        File(compose.activity.getExternalFilesDir(null), "$label.png").outputStream().use {
            check(bmp.compress(Bitmap.CompressFormat.PNG, 100, it))
        }
    }

    @Test fun announcementDistinguishesOldFilesAndReopensTheRightProgress() {
        val old = running.copy(key = "old", url = url.replace("1.2.0","1.1.0"))
        compose.runOnIdle { Downloads.tasks.add(old) }
        var dismissed = false
        compose.setContent {
            CompositionLocalProvider(LocalNav provides nav, LocalEntry provides nav.root) {
                MobileGhTheme { UpdatePanel(info, false, null, { dismissed = true }, {}, {}) }
            }
        }
        compose.waitUntil(12000) { compose.onNodeWithText("探索与阅读").isDisplayed() }
        compose.onNodeWithText("下载更新").assertIsDisplayed()
        compose.onNodeWithContentDescription("复制校验值").assertIsDisplayed()
        shot("update-announcement")
        compose.runOnIdle { Session.themeMode = 2 }
        shot("update-announcement-dark")
        compose.runOnIdle { Downloads.tasks.add(running) }
        compose.onNodeWithText("查看更新进度").performClick()
        compose.runOnIdle {
            assertTrue(dismissed)
            assertEquals(running.key, Downloads.selectedKey)
        }
    }

    @Test fun progressHistoryFilterAndMissingFileRecovery() {
        val failed = running.copy(key = "failed", filename = "linux-source.tar.gz", state = DownloadState.Failed,
            message = "网络中断，点「重试」可从上次中断处继续下载", isAppUpdate = false)
        val missing = running.copy(key = "missing", filename = "moved.zip", state = DownloadState.Complete, isAppUpdate = false)
        compose.runOnIdle {
            Downloads.tasks.addAll(listOf(running, failed, missing))
            Downloads.openTask(running.key)
        }
        compose.setContent { MobileGhTheme { Box(Modifier.fillMaxSize()) { DownloadHost() } } }
        compose.onNodeWithText("59%").assertIsDisplayed()
        compose.onNodeWithText("/s", substring = true).assertIsDisplayed()
        shot("download-progress")
        compose.runOnIdle { Session.themeMode = 2 }
        shot("download-progress-dark")
        compose.runOnIdle { Session.themeMode = 1; Downloads.openTask("removed") }
        compose.waitUntil(6000) { compose.onNodeWithText("文件已不在").isDisplayed() }
        shot("download-queue")
        compose.onAllNodesWithText("失败").onFirst().performClick()
        compose.onNodeWithText(failed.filename).assertIsDisplayed()
        compose.onNodeWithText(name).assertDoesNotExist()
        compose.onNodeWithText("全部").performClick()
        compose.onNodeWithText(missing.filename).performClick()
        compose.waitUntil(5000) { compose.onNodeWithText("重新下载").isDisplayed() }
        compose.onNodeWithText("打开文件").assertDoesNotExist()
        compose.runOnIdle { Downloads.openTask(running.key); Downloads.tasks[0] = running.copy(saving = true) }
        compose.onNodeWithText("正在保存文件…").assertIsDisplayed()
        compose.onNodeWithText("取消下载").assertDoesNotExist()
        compose.onNodeWithText("暂停").assertDoesNotExist()
    }

    @Test fun releaseShareActionOnlyUsesPublicOrExplicitCanonicalLinks() {
        val file = mutableStateOf(FileInfo(name, url, false, listOf("版本" to "v1.2.0", "大小" to "10.1 MB", "下载次数" to "172 次")))
        compose.setContent { MobileGhTheme { FileInfoDialog(file.value) {} } }
        compose.onNodeWithContentDescription("分享附件链接").assertIsDisplayed()
        shot("download-preview")
        compose.runOnIdle { file.value = file.value.copy(isPrivate = true, url = "https://example.test/private?token=sample") }
        compose.onNodeWithContentDescription("分享附件链接").assertDoesNotExist()
    }

    @Test fun englishAnnouncementKeepsAllActionsAtLargeFont() {
        compose.runOnIdle { I18n.select(AppLanguage.English) }
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalNav provides nav, LocalEntry provides nav.root,
                LocalDensity provides Density(density.density, 1.5f)) {
                MobileGhTheme {
                    UpdatePanel(info.copy(notes = "Long release notes. ".repeat(250)), false, null, {}, {}) {}
                }
            }
        }
        compose.onNodeWithText("Download update").assertIsDisplayed()
        compose.onNodeWithText("Later").assertIsDisplayed()
        compose.onNodeWithText("Skip this version").assertIsDisplayed()
        shot("update-english-large")
    }

    @Test fun aFailedCheckCanRetryWithoutShowingAnUpToDateMessage() {
        val failure = mutableStateOf<String?>("离线")
        compose.setContent { MobileGhTheme { UpdatePanel(null, false, failure.value, {}, null) { failure.value = null } } }
        compose.onNodeWithText("离线").assertIsDisplayed()
        compose.onNodeWithText("已是最新版本").assertDoesNotExist()
        compose.onNodeWithText("重新检查").performClick()
        compose.onNodeWithText("已是最新版本").assertIsDisplayed()
    }

    @Test fun pauseAndQueueCountsStaySeparateWhenMinimized() {
        compose.runOnIdle {
            Downloads.tasks.add(running.copy(key = "paused", state = DownloadState.Queued, paused = true))
            Downloads.tasks.add(running.copy(key = "waiting", state = DownloadState.Queued))
            Downloads.minimize()
            assertEquals(1, Downloads.queuedCount)
            assertEquals(1, Downloads.pausedCount)
        }
        compose.setContent { MobileGhTheme { DownloadHost() } }
        compose.onNodeWithText("排队中 (1) · 已暂停 (1)").assertIsDisplayed()
    }

    @Test fun cancelledTaskCannotClaimSuccessWhenMinimized() {
        compose.runOnIdle {
            Downloads.tasks.add(running.copy(state = DownloadState.Cancelled))
            Downloads.openTask(running.key)
            Downloads.minimize()
            assertNull(Downloads.finishedTask)
            assertNull(Downloads.finishedKey)
        }
    }
}
