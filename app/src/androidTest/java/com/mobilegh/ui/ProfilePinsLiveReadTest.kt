package com.mobilegh.ui

import android.os.SystemClock
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.mobilegh.data.ProfilePins
import com.mobilegh.data.StarListAccount
import com.mobilegh.nav.Loader
import com.mobilegh.ui.screens.ProfilePinEditor
import com.mobilegh.ui.theme.MobileGhTheme
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Opt in with -e profilePinsRead true on a signed-in device. Never submit a change. */
@RunWith(AndroidJUnit4::class)
class ProfilePinsLiveReadTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun opensCachedChoicesWithoutASecondQuery() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("profilePinsRead") == "true")
        val account = requireNotNull(StarListAccount.current())
        val start = SystemClock.elapsedRealtime()
        val choices = runBlocking { ProfilePins.load(account) }
        val network = SystemClock.elapsedRealtime() - start
        val label = choices.items.firstOrNull()?.label ?: error("No pinnable items")
        val extra = AtomicInteger()
        val open = mutableStateOf(false)
        compose.setContent {
            val scope = rememberCoroutineScope()
            val loader = remember { Loader(scope) { extra.incrementAndGet(); choices }.apply { accept(choices) } }
            MobileGhTheme {
                if (open.value) ProfilePinEditor(
                    account, loader, { open.value = false }, {},
                    save = { _, _, _ -> error("Read-only test") },
                    load = { _, _ -> error("Unexpected additional page") },
                )
            }
        }
        repeat(3) { attempt ->
            val opened = compose.runOnIdle {
                SystemClock.elapsedRealtime().also { open.value = true }
            }
            compose.waitUntil(5000) { compose.onNodeWithText(label).isDisplayed() }
            val visible = SystemClock.elapsedRealtime() - opened
            Log.i("PinReadTiming", "items=${choices.items.size} requestMs=$network attempt=$attempt visibleMs=$visible")
            compose.runOnIdle { open.value = false }
            compose.waitForIdle()
        }
        assertEquals(0, extra.get())
    }
}
