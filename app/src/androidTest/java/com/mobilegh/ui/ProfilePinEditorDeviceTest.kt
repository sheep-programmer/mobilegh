package com.mobilegh.ui

import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.mobilegh.data.PinCatalog
import com.mobilegh.data.PinConfirmation
import com.mobilegh.data.PinResponseLost
import com.mobilegh.data.ProfileShowcase
import com.mobilegh.data.PinsChanged
import com.mobilegh.data.ProfilePin
import com.mobilegh.data.Session
import com.mobilegh.data.StarListAccount
import com.mobilegh.data.WebSessionMissing
import com.mobilegh.i18n.AppLanguage
import com.mobilegh.i18n.I18n
import com.mobilegh.nav.Loader
import com.mobilegh.ui.screens.ProfilePinEditor
import com.mobilegh.ui.theme.MobileGhTheme
import java.util.concurrent.atomic.AtomicInteger
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ProfilePinEditorDeviceTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val login = "pin-fixture"
    private var previousLogin: String? = null
    private var language = AppLanguage.Chinese
    private val open = mutableStateOf(true)
    private val writes = mutableListOf<Set<String>>()
    private val reads = AtomicInteger()
    private var finishLogin: (() -> Unit)? = null
    private var updated: ProfileShowcase? = null
    private val items = listOf("one", "snippet", "two", "three", "four", "five", "six")
        .map { ProfilePin(it, it, gist = it == "snippet") }

    @Before fun setup() = compose.runOnUiThread {
        previousLogin = Session.login
        language = I18n.choice
        I18n.select(AppLanguage.Chinese)
        Session.login = login
    }

    @After fun restore() = compose.runOnUiThread {
        open.value = false
        Session.login = previousLogin
        I18n.select(language)
    }

    private fun show(
        original: Set<String> = setOf("one"),
        error: Exception? = null,
        publish: Boolean = true,
        paged: Boolean = false,
        failFirstRead: Boolean = false,
    ) {
        var needsLogin = error is WebSessionMissing
        val account = StarListAccount(login, Session.generation)
        val first = PinCatalog(if (paged) items.take(2) else items, original, 6, if (paged) "cursor" else null)
        compose.setContent {
            val scope = rememberCoroutineScope()
            val loader = remember { Loader(scope) { first }.apply { accept(first) } }
            MobileGhTheme {
                if (open.value) ProfilePinEditor(
                    account, loader, { open.value = false }, { updated = it },
                    save = { _, _, keys ->
                        if (needsLogin) throw WebSessionMissing()
                        writes.add(keys)
                        if (error != null && error !is WebSessionMissing) throw error
                    },
                    load = { _, cursor ->
                        reads.incrementAndGet()
                        assertEquals("cursor", cursor)
                        PinCatalog(items, original, 6)
                    },
                    confirm = {
                        if (reads.incrementAndGet() == 1 && failFirstRead) error("network offline")
                        val checked = if (publish) writes.single() else original
                        PinConfirmation(checked, ProfileShowcase(hasPinnedItems = checked.isNotEmpty()))
                    },
                    requestLogin = { done ->
                        finishLogin = {
                            needsLogin = false
                            done()
                        }
                    },
                )
            }
        }
    }

    @Test fun swapsAtCapacityWithoutDroppingGistAndConfirmsWithApi() {
        val original = items.take(6).mapTo(mutableSetOf()) { it.key }
        show(original)
        compose.onNodeWithText("保存").assertIsNotEnabled()
        compose.onNodeWithText("six").performScrollTo().assertIsNotEnabled()
        compose.onNodeWithText("one").performScrollTo().assertIsOn().performClick()
        compose.onNode(hasSetTextAction()).performTextReplacement("SIX")
        compose.onNodeWithText("six").assertIsOff().performClick()
        compose.onNodeWithText("保存").performClick()
        compose.waitUntil(5000) { !open.value }
        assertEquals(original - "one" + "six", writes.single())
        assertEquals(1, reads.get())
    }

    @Test fun clearingTheLastPinDoesNotSelectPopularItems() {
        show()
        compose.onNodeWithText("one").assertIsOn().performClick()
        compose.onNodeWithText("保存").performClick()
        compose.waitUntil(5000) { !open.value }
        assertTrue(writes.single().isEmpty())
    }

    @Test fun opensWithoutWebLoginAndOnlyAsksWhenSaving() {
        show(error = WebSessionMissing())
        compose.onNodeWithText("登录并保存").assertDoesNotExist()
        compose.onNodeWithContentDescription("刷新可置顶仓库").assertIsEnabled()
        compose.onNodeWithText("one").performClick()
        compose.onNodeWithContentDescription("刷新可置顶仓库").assertIsNotEnabled()
        compose.onNodeWithText("保存").performClick()
        compose.onNodeWithText("登录并保存").assertIsDisplayed()
        compose.onNodeWithText("one").assertIsOff()
        assertEquals(0, reads.get())
    }

    @Test fun explicitSignInAndSaveResumesOnceWithOriginalSelection() {
        show(error = WebSessionMissing())
        compose.onNodeWithText("two").performClick()
        compose.onNodeWithText("保存").performClick()
        compose.onNodeWithText("登录并保存").performClick()
        assertTrue(writes.isEmpty())
        compose.runOnIdle {
            requireNotNull(finishLogin).invoke()
            requireNotNull(finishLogin).invoke()
        }
        compose.waitUntil(5000) { !open.value }
        assertEquals(setOf("one", "two"), writes.single())
        assertEquals(1, reads.get())
        assertEquals(true, updated?.hasPinnedItems)
    }

    @Test fun cancellingSignInKeepsTheDraftAndDoesNotSubmit() {
        show(error = WebSessionMissing())
        compose.onNodeWithText("two").performClick()
        compose.onNodeWithText("保存").performClick()
        compose.onNodeWithText("登录并保存").performClick()
        compose.onNodeWithText("two").assertIsOn().performClick()
        compose.onNodeWithText("登录并保存").assertDoesNotExist()
        compose.onNodeWithText("保存").assertIsNotEnabled()
        assertTrue(writes.isEmpty())
    }

    @Test fun returningFromLoginAfterAccountChangeNeverWrites() {
        show(error = WebSessionMissing())
        compose.onNodeWithText("one").performClick()
        compose.onNodeWithText("保存").performClick()
        compose.onNodeWithText("登录并保存").performClick()
        compose.runOnIdle {
            Session.login = "different"
            requireNotNull(finishLogin).invoke()
        }
        compose.onNodeWithText("保存").assertDoesNotExist()
        assertTrue(writes.isEmpty())
    }

    @Test fun lostResponseVerifiesTheProfileWithoutSubmittingTwice() {
        show(error = PinResponseLost())
        compose.onNodeWithText("one").performClick()
        compose.onNodeWithText("保存").performClick()
        compose.waitUntil(5000) { !open.value }
        assertEquals(1, writes.size)
        assertEquals(1, reads.get())
        assertEquals(false, updated?.hasPinnedItems)
    }

    @Test fun failedVerificationRetriesOnlyTheRead() {
        show(failFirstRead = true)
        compose.onNodeWithText("two").performClick()
        compose.onNodeWithText("保存").performClick()
        compose.onNodeWithText("重新检查").performClick()
        compose.waitUntil(5000) { !open.value }
        assertEquals(1, writes.size)
        assertEquals(2, reads.get())
    }

    @Test fun changedPinsRequireManualReload() {
        show(error = PinsChanged())
        compose.onNodeWithText("one").performClick()
        compose.onNodeWithText("保存").performClick()
        compose.onNodeWithText("置顶已在其他地方修改，请重新加载后再编辑。").assertIsDisplayed()
        assertEquals(0, reads.get())
        compose.onNodeWithText("重新加载").performClick()
        compose.onNodeWithText("one").assertIsOn()
    }

    @Test fun firstPageAppearsAndLaterCandidatesRemainSearchable() {
        show(paged = true)
        compose.waitUntil(5000) { reads.get() == 1 }
        compose.onNode(hasSetTextAction()).performTextReplacement("six")
        compose.onNode(hasText("six") and isToggleable()).assertIsDisplayed()
        assertTrue(writes.isEmpty())
    }

    @Test fun successfulHttpResponseWithUnchangedPinsNeverConfirms() {
        show(publish = false)
        compose.onNodeWithText("one").performClick()
        compose.onNodeWithText("保存").performClick()
        compose.onNodeWithText("重新加载").assertIsDisplayed()
        assertEquals(1, reads.get())
        assertTrue(open.value)
    }

    @Test fun deniedAccessDoesNotAskForAnotherLoginOrRetryTheWrite() {
        show(error = com.mobilegh.data.WebAccessDenied())
        compose.onNodeWithText("one").performClick()
        compose.onNodeWithText("保存").performClick()
        compose.onNodeWithText("GitHub 拒绝了操作，请检查账号权限后重试。").assertIsDisplayed()
        compose.onNodeWithText("登录并保存").assertDoesNotExist()
        assertEquals(1, writes.size)
    }

    @Test fun rejectedSaveIsNotReplayed() {
        show(error = IllegalStateException())
        compose.onNodeWithText("one").performClick()
        compose.onNodeWithText("保存").performClick()
        compose.onNodeWithText("暂时无法确认置顶是否已保存，请重新加载核对。").assertIsDisplayed()
        assertEquals(1, writes.size)
    }

    @Test fun changingAppAccountDiscardsDraftWithoutSubmit() {
        show()
        compose.onNodeWithText("one").performClick()
        compose.runOnIdle { Session.login = "other" }
        compose.onNodeWithText("保存").assertDoesNotExist()
        assertTrue(writes.isEmpty())
    }
}
