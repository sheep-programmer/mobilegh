package com.mobilegh.ui

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.mobilegh.data.*
import com.mobilegh.nav.LocalEntry
import com.mobilegh.nav.LocalNav
import com.mobilegh.nav.Navigator
import com.mobilegh.ui.components.ApprovalSettingsRows
import com.mobilegh.ui.components.GitHubWebLogin
import com.mobilegh.ui.components.MobileApprovalHost
import com.mobilegh.ui.screens.LoginScreen
import com.mobilegh.ui.theme.MobileGhTheme
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.IOException

@RunWith(AndroidJUnit4::class)
class OptionalApprovalLoginTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val auth = MobileApprovalOAuth
    private val user = User(login = "approval-fixture")
    private val nav = Navigator()
    private val context get() = compose.activity.applicationContext
    private val previous = Session.login
    private val fixtureToken = "approval-fixture-local"
    private val pending get() = context.getSharedPreferences("mobile_approval_oauth", 0).getString("pending", null)

    @Before fun prepare() = compose.runOnUiThread {
        auth.cancel(context)
        MobileApprovalMonitor.reload(context)
    }

    @After fun cleanup() = compose.runOnUiThread {
        GitHubWebLogin.close()
        auth.cancel(context)
        if (Session.login == user.login) Session.signOut()
        previous?.let(Session::switchTo)
        nav.dispose()
    }

    private fun finish(enable: Boolean, activate: ApprovalActivator) {
        auth.finishVerified(context, ApprovalOAuthPurpose.SignIn, enable, Session.login, fixtureToken, user, null, activate)
    }

    private fun shot(name: String) {
        if (InstrumentationRegistry.getArguments().getString("screenshots") != "true") return
        compose.mainClock.advanceTimeBy(400)
        compose.waitForIdle()
        val bitmap = compose.onRoot().captureToImage().asAndroidBitmap()
        File(context.cacheDir, "approval-$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
    }

    @Test fun optInIsOffByDefaultAndBoundToThisAuthorization() {
        compose.setContent {
            MobileGhTheme {
                CompositionLocalProvider(LocalNav provides nav, LocalEntry provides nav.root) { LoginScreen() }
            }
        }
        fun requested(): Boolean = compose.runOnIdle {
            val json = Api.plain.parseToJsonElement(Crypto.decrypt(checkNotNull(pending))).jsonObject
            json.getValue("enableApproval").jsonPrimitive.boolean
        }
        val option = compose.onNodeWithText("登录后启用数字审批")
        option.assertIsOff()
        shot("default")
        compose.onNodeWithText("前往 GitHub 授权").performClick()
        assertFalse(requested())
        compose.runOnIdle { GitHubWebLogin.close() }
        option.performClick().assertIsOn()
        compose.onNodeWithText("应用网络代理").assertIsDisplayed()
        shot("enabled")
        compose.onNodeWithText("前往 GitHub 授权").performClick()
        assertTrue(requested())
        compose.runOnIdle { GitHubWebLogin.close() }
    }

    @Test fun loginWithoutApprovalDoesNotPromptOrRegisterAndCanEnableLater() {
        var calls = 0
        val record: ApprovalActivator = { _, token, login, checkSession ->
            checkSession()
            assertEquals(fixtureToken, token)
            assertEquals(user.login, login)
            calls++
            MobileApprovalDevice(user.login, "test-only")
        }
        compose.runOnIdle {
            auth.begin(context, ApprovalOAuthPurpose.SignIn)
            finish(false, record)
            assertEquals(0, calls)
            assertEquals(user.login, Session.login)
            assertEquals(fixtureToken, Session.token)
            assertNull(pending)
            assertFalse(auth.state.value.busy)
            assertTrue(MobileGraphQL.isFirstPartySessionToken(user.login))
        }
        compose.setContent { MobileGhTheme { Column { ApprovalSettingsRows() }; MobileApprovalHost() } }
        compose.onNodeWithText("数字审批未启用").assertIsDisplayed()
        compose.onNode(isDialog()).assertDoesNotExist()
        compose.onNodeWithText("应用网络代理").performClick()
        compose.onNodeWithText("检查连接").assertExists()
        compose.onNodeWithText("取消").performClick()
        compose.runOnIdle {
            assertTrue(auth.enableForCurrentSession(context, record))
            assertEquals(1, calls)
            assertNull(pending)
            assertEquals(fixtureToken, Session.token)
        }
    }

    @Test fun slowSetupAndNetworkFailureCannotUndoLoginAndRetryDoesNotSignInAgain() {
        val ready = CompletableDeferred<Unit>()
        var calls = 0
        val generation = compose.runOnIdle {
            finish(true) { _, _, login, checkSession ->
                checkSession()
                assertEquals(login, Session.login)
                assertEquals(fixtureToken, Session.token)
                calls++
                if (calls == 1) {
                    ready.await()
                    throw IOException("offline fixture")
                }
                MobileApprovalDevice(user.login, "test-only")
            }
            assertTrue(auth.state.value.registration)
            assertTrue(auth.state.value.busy)
            assertEquals(user.login, Session.login)
            assertNull(pending)
            Session.generation
        }
        compose.setContent { MobileGhTheme { Column { ApprovalSettingsRows() } } }
        compose.onNodeWithText("正在注册本机验证设备…").assertIsDisplayed()
        ready.complete(Unit)
        compose.waitUntil(6_000) { auth.state.value.canRetry }
        assertEquals(fixtureToken, Session.token)
        compose.onNodeWithText("重试").assertIsDisplayed()
        shot("retry")
        compose.onNodeWithText("重试").performClick()
        compose.runOnIdle {
            assertEquals(2, calls)
            assertEquals(generation, Session.generation)
            assertEquals(fixtureToken, Session.token)
            assertEquals(ApprovalSetupState(), auth.state.value)
        }
    }

    @Test fun accountChangesCancelRegistrationAndDropStaleRetries() {
        var cancelled = false
        compose.runOnIdle {
            finish(true) { _, _, _, _ ->
                try { awaitCancellation() } finally { cancelled = true }
            }
            Session.signOut()
        }
        compose.waitUntil(5_000) { cancelled }
        compose.runOnIdle {
            assertEquals(ApprovalSetupState(), auth.state.value)
            var count = 0
            finish(true) { _, _, _, _ -> count++; throw IOException("offline fixture") }
            assertTrue(auth.state.value.canRetry)
            Session.signOut()
            auth.retry(context)
            assertEquals(1, count)
            assertEquals(ApprovalSetupState(), auth.state.value)
        }
    }

    @Test fun proxyCheckCoversBothVerificationServicesWithoutCredentials() {
        LoopbackApi { _, _, _ -> 503 to "" }.use { proxy ->
            val route = NetworkProxy(ProxyMode.Http, "127.0.0.1", proxy.base.substringAfterLast(':').toInt())
            val results = runBlocking { AppNetwork.check(route) }
            assertEquals(4, results.size)
            assertTrue(results.none { it.reachable })
            val hosts = proxy.requests.map { it.removePrefix("CONNECT ").substringBefore(':') }.toSet()
            assertEquals(setOf("github.com", "api.github.com", "android.clients.google.com", "firebaseinstallations.googleapis.com"), hosts)
            assertTrue(proxy.requestHeaderNames.none { "authorization" in it || "cookie" in it })
        }
    }

    @Test fun reauthorizationAndSeparateApprovalCannotSwitchAccounts() = compose.runOnIdle {
        Session.signIn(fixtureToken, user)
        assertFalse(auth.enableForCurrentSession(context) { _, _, _, _ -> error("PAT should require authorization") })
        for (purpose in listOf(ApprovalOAuthPurpose.Reauthorize, ApprovalOAuthPurpose.ApprovalOnly)) {
            assertThrows(IllegalStateException::class.java) {
                auth.finishVerified(context, purpose, true, user.login, "another", User(login = "other-fixture"), null) { _, _, _, _ ->
                    error("wrong account")
                }
            }
            assertEquals(fixtureToken, Session.token)
        }
        val generation = Session.generation
        var registered = false
        auth.finishVerified(context, ApprovalOAuthPurpose.ApprovalOnly, false, user.login, "separate", user, null) { _, token, _, check ->
            check()
            assertEquals("separate", token)
            registered = true
            MobileApprovalDevice(user.login, "test-only")
        }
        assertTrue(registered)
        assertEquals(fixtureToken, Session.token)
        assertEquals(generation, Session.generation)
        auth.finishVerified(context, ApprovalOAuthPurpose.Reauthorize, false, user.login, "renewed", user, null) { _, _, _, _ ->
            error("unexpected registration")
        }
        assertEquals("renewed", Session.token)
    }
}
