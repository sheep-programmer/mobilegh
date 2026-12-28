package com.mobilegh.ui

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.mobilegh.data.Session
import com.mobilegh.data.parseStepLog
import com.mobilegh.ui.screens.LiveConnection
import com.mobilegh.ui.screens.LiveJobOutput
import com.mobilegh.ui.screens.TerminalLogs
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ActionLiveOutputDeviceTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val page = """
        <html><head><meta name="user-login" content="fixture"></head><body>
        <check-steps data-job-status="in_progress">
          <check-step data-number="2"><div class="CheckStep-line-content">wrong step</div></check-step>
          <check-step data-in-progress data-number="4"><details><summary>Build</summary>
            <div class="CheckStep-line"><a class="CheckStep-line-number">21</a><span class="CheckStep-line-content">first output</span></div>
          </details></check-step>
          <check-step data-in-progress data-number="5"><details><summary>Ship</summary>
            <div class="CheckStep-line"><span class="CheckStep-line-content">deploying</span></div>
          </details></check-step>
        </check-steps>
        <script>
        const step = document.querySelector('check-step[data-number="4"] details');
        step.addEventListener('toggle', () => {
          if (step.open) setTimeout(() => {
            step.insertAdjacentHTML('beforeend','<div class="CheckStep-line log-line-warning"><a class="CheckStep-line-number">22</a><span class="CheckStep-line-content">second <b>output</b></span></div>');
          }, 1300);
        });
        </script></body></html>
    """.trimIndent()

    @Test fun followsTheCurrentStepAndSwitchesToThePublishedLog() {
        val login = Session.login
        val logs = TerminalLogs()
        val step = mutableIntStateOf(4)
        val mounted = mutableStateOf(true)
        LoopbackApi.media { LoopbackApi.Response(200, "text/html", page.toByteArray()) }.use { server ->
            try {
                compose.runOnUiThread {
                    Session.login = "fixture"
                    logs.unpublished = 4
                }
                compose.setContent {
                    Column {
                        if (mounted.value) LiveJobOutput(server.base + "/job", "fixture", step.intValue, 0, logs)
                        logs.visibleOutputs()[step.intValue]?.forEach { Text(it.text) }
                    }
                }
                compose.waitUntil(15_000) { compose.onNodeWithText("first output").isDisplayed() }
                compose.onNodeWithText("wrong step").assertDoesNotExist()
                compose.waitUntil(10_000) { compose.onNodeWithText("second output").isDisplayed() }
                compose.runOnIdle {
                    assertEquals(listOf(21, 22), logs.live?.numbers)
                    assertEquals(true, logs.live?.lines?.last()?.issue)
                    logs.unpublished = 5
                    step.intValue = 5
                }
                compose.waitUntil(8_000) { compose.onNodeWithText("deploying").isDisplayed() }
                compose.onNodeWithText("first output").assertDoesNotExist()
                compose.runOnIdle {
                    assertEquals(1, server.requests.count { it == "GET /job" })
                    logs.publishStep(5, parseStepLog("published", 5))
                    mounted.value = false
                }
                compose.waitUntil(5_000) { compose.onNodeWithText("published").isDisplayed() }
                compose.onNodeWithText("deploying").assertDoesNotExist()
            } finally {
                compose.runOnUiThread { mounted.value = false; Session.login = login }
            }
        }
    }

    @Test fun changingAccountStopsTheLogReaderBeforeAnotherLineArrives() {
        val login = Session.login
        val logs = TerminalLogs()
        val mounted = mutableStateOf(true)
        LoopbackApi.media { LoopbackApi.Response(200, "text/html", page.toByteArray()) }.use { server ->
            try {
                compose.runOnUiThread {
                    Session.login = "fixture"
                    logs.unpublished = 4
                }
                compose.setContent {
                    if (mounted.value) LiveJobOutput(server.base + "/job", "fixture", 4, 0, logs)
                }
                compose.waitUntil(12_000) { logs.connection == LiveConnection.Receiving }
                compose.runOnIdle { Session.login = "new-account" }
                compose.waitForIdle()
                android.os.SystemClock.sleep(1600)
                compose.mainClock.advanceTimeBy(2500)
                compose.runOnIdle {
                    assertEquals(listOf("first output"), logs.live?.lines?.map { it.text })
                    assertEquals(1, server.requests.count { it == "GET /job" })
                }
            } finally {
                compose.runOnUiThread { mounted.value = false; Session.login = login }
            }
        }
    }

    @Test fun reconnectAfterRedirectDoesNotPublishAnotherPage() {
        val login = Session.login
        val logs = TerminalLogs()
        val retry = mutableIntStateOf(0)
        val attempt = java.util.concurrent.atomic.AtomicInteger()
        val mounted = mutableStateOf(true)
        LoopbackApi.media { path ->
            val html = if (path == "/job" && attempt.incrementAndGet() == 1) {
                """<script>location.replace('/different')</script>"""
            } else page
            LoopbackApi.Response(200, "text/html", html.toByteArray())
        }.use { server ->
            try {
                compose.runOnUiThread {
                    Session.login = "fixture"
                    logs.unpublished = 4
                }
                compose.setContent {
                    if (mounted.value) LiveJobOutput(server.base + "/job", "fixture", 4, retry.intValue, logs)
                }
                compose.waitUntil(12_000) { logs.connection == LiveConnection.Unavailable }
                compose.runOnIdle {
                    assertEquals(null, logs.live)
                    retry.intValue++
                }
                compose.waitUntil(12_000) { logs.connection == LiveConnection.Receiving }
                compose.runOnIdle { assertEquals("first output", logs.live?.lines?.first()?.text) }
                assertEquals(2, attempt.get())
            } finally {
                compose.runOnUiThread { mounted.value = false; Session.login = login }
            }
        }
    }

    @Test fun mismatchedWebAccountCannotPublishLines() {
        val login = Session.login
        val logs = TerminalLogs()
        val mounted = mutableStateOf(true)
        LoopbackApi.media { LoopbackApi.Response(200, "text/html", page.toByteArray()) }.use { server ->
            try {
                compose.runOnUiThread {
                    Session.login = "different"
                    logs.unpublished = 4
                }
                compose.setContent {
                    if (mounted.value) LiveJobOutput(server.base + "/job", "different", 4, 0, logs)
                }
                compose.waitUntil(15_000) { logs.connection == LiveConnection.SignIn }
                compose.runOnIdle { assertEquals(null, logs.live) }
            } finally {
                compose.runOnUiThread { mounted.value = false; Session.login = login }
            }
        }
    }
}
