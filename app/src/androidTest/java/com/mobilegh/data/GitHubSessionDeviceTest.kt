package com.mobilegh.data

import android.webkit.CookieManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.mobilegh.ui.components.GitHubWebLogin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** Only use an empty test profile. All network responses are generated in the interceptor. */
@RunWith(AndroidJUnit4::class)
class GitHubSessionDeviceTest {
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val site = "https://github.com"
    private val a = "session-test-a"
    private val b = "session-test-b"
    private val cm get() = CookieManager.getInstance()
    private var isolated = false
    private fun main(block: () -> Unit) = inst.runOnMainSync { block() }
    private fun settled() = runBlocking {
        withTimeout(8_000) { while (GitHubSession.changing) delay(20) }
    }

    @Before fun requireEmptyProfile() {
        settled()
        assumeTrue(Session.accounts.isEmpty() && !WebCookieVault.hasValidUserSession(cm.getCookie(site)))
        isolated = true
    }

    @After fun cleanup() {
        if (!isolated) return
        main {
            GitHubWebLogin.close()
            Session.removeAccount(a)
            Session.removeAccount(b)
        }
        settled()
        assertTrue(Session.accounts.isEmpty())
        assertNull(Session.login)
        // Wait for the last async preferences write before the instrumentation process exits.
        inst.targetContext.getSharedPreferences("session", 0).edit().commit()
    }

    private fun fill(login: String) {
        for (value in listOf("dotcom_user=$login", "user_session=example-$login", "logged_in=yes")) {
            cm.setCookie(site, "$value; Secure; Path=/")
        }
    }

    private fun signIn(login: String) {
        fill(login)
        main {
            MobileApprovalOAuth.finishVerified(inst.targetContext, ApprovalOAuthPurpose.SignIn, false,
                Session.login, "local-only-$login", User(login = login), null)
        }
        settled()
        assertTrue(GitHubSession.available)
        assertTrue(GitHubSession.matches(Session.savedWebCookies(login), login))
    }

    private fun localClient(response: (Response.Builder) -> Unit) = OkHttpClient.Builder().addInterceptor { chain ->
        val request = chain.request()
        check(request.url.toString() == "$site/settings/profile" && request.method == "GET")
        check(request.header("Authorization") == null && GitHubSession.matches(request.header("Cookie"), a))
        Response.Builder().request(request).code(200).protocol(Protocol.HTTP_1_1).message("fixture")
            .body("""<head><meta name="user-login" content="$a"></head>""".toResponseBody())
            .apply(response).build()
    }.build()

    @Test fun verifiedOAuthRestoresAfterColdStartAndCancelledSecondLogin() {
        signIn(a)
        val cleared = CountDownLatch(1)
        main { cm.removeAllCookies { cleared.countDown() } }
        assertTrue(cleared.await(5, TimeUnit.SECONDS))
        main { Session.init(inst.targetContext) }
        assertTrue(GitHubSession.matches(runBlocking { GitHubSession.header() }, a))
        assertTrue(GitHubSession.liveMatches(a))
        main { Session.prepareWebCookiesForNewLogin() }
        settled()
        assertNull(runBlocking { GitHubSession.header() })
        assertFalse(WebCookieVault.hasValidUserSession(cm.getCookie(site)))
        fill(b)
        main { Session.restoreActiveWebCookies() }
        settled()
        assertTrue(GitHubSession.liveMatches(a))
        assertNull(Session.savedWebCookies(b))
    }

    @Test fun quickAccountChangesAndRemovalLeaveOnlyTheSelectedLogin() {
        signIn(a)
        main { Session.prepareWebCookiesForNewLogin() }
        settled()
        signIn(b)
        main {
            Session.switchTo(a)
            Session.switchTo(b)
            Session.switchTo(a)
        }
        settled()
        assertTrue(GitHubSession.liveMatches(a))
        assertTrue(GitHubSession.matches(Session.savedWebCookies(b), b))
        main { Session.signOut() }
        settled()
        assertNull(Session.savedWebCookies(a))
        assertTrue(GitHubSession.liveMatches(b))
    }

    @Test fun rotatingApiCredentialsDoesNotDropTheBrowserOrResetNavigation() {
        fill(a)
        main { Session.signIn("first", User(login = a), "initial", 300, "fixture-client") }
        settled()
        val generation = Session.generation
        main {
            Session.renewOAuth("first", DevicePoll.Authorized("second", "next", 3600))
            Session.renewOAuth("first", DevicePoll.Authorized("stale", "unused", 1))
        }
        assertEquals(generation, Session.generation)
        assertTrue(GitHubSession.liveMatches(a))
        main { Session.init(inst.targetContext) }
        settled()
        assertTrue(Session.oauth?.token == "second" && Session.oauth?.refreshToken == "next")
        assertTrue((Session.oauth?.expiresAt ?: 0) > System.currentTimeMillis())
        assertTrue(GitHubSession.liveMatches(a))
    }

    @Test fun cancellingARequiredVerificationNeverReplaysThePendingAction() {
        main { Session.signIn("fixture", User(login = a)) }
        settled()
        var completed = 0
        var cancelled = 0
        main {
            GitHubWebLogin.verify(onDismiss = { cancelled++ }) { completed++ }
            GitHubWebLogin.close()
            GitHubWebLogin.loggedIn()
        }
        settled()
        assertEquals(1, cancelled)
        assertEquals(0, completed)
        assertNull(Session.savedWebCookies(a))
    }

    @Test fun simultaneousRenewalsRotateTheSavedAndLiveSessionOnce() {
        signIn(a)
        val count = AtomicInteger()
        val client = localClient {
            count.incrementAndGet()
            it.header("Set-Cookie", "user_session=rotated-example; Secure; HttpOnly; Path=/")
        }
        runBlocking { List(8) { async(Dispatchers.IO) { GitHubSession.renew(client) } }.awaitAll() }
        assertEquals(1, count.get())
        assertTrue(cm.getCookie(site).orEmpty().contains("user_session=rotated-example"))
        assertTrue(Session.savedWebCookies(a).orEmpty().contains("user_session=rotated-example"))
    }

    @Test fun loginRedirectExpiresOnlyTheWebsiteSession() {
        signIn(a)
        runBlocking { GitHubSession.renew(localClient { it.code(302).header("Location", "/login?return_to=/settings/profile") }) }
        assertFalse(GitHubSession.available)
        assertNull(Session.savedWebCookies(a))
        assertNull(runBlocking { GitHubSession.header() })
        assertEquals(a, Session.login)
        assertFalse(Session.authExpired)
    }

    @Test fun unrelatedOrUnavailablePagesCannotReplaceTheCurrentAuthorization() {
        signIn(a)
        for (status in listOf(200, 429, 503)) {
            main { GitHubSession.activate() }
            runBlocking {
                GitHubSession.renew(localClient {
                    it.code(status).header("Set-Cookie", "user_session=unexpected; Path=/; Secure")
                        .body("""<head><meta name="user-login" content="$b"></head>""".toResponseBody())
                })
            }
            assertTrue(cm.getCookie(site).orEmpty().contains("user_session=example-$a"))
            assertTrue(GitHubSession.available)
        }
    }

    @Test fun lateRenewalCannotWriteIntoTheNextAccount() {
        signIn(a)
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val client = localClient {
            started.countDown()
            check(release.await(10, TimeUnit.SECONDS))
            it.header("Set-Cookie", "user_session=unexpected; Secure; Path=/")
        }
        runBlocking {
            val job = async(Dispatchers.IO) { GitHubSession.renew(client) }
            try {
                assertTrue(started.await(5, TimeUnit.SECONDS))
                main { Session.prepareWebCookiesForNewLogin() }
                settled()
                signIn(b)
                main { Session.removeAccount(a) }
            } finally {
                release.countDown()
            }
            job.await()
        }
        assertNull(Session.savedWebCookies(a))
        assertTrue(cm.getCookie(site).orEmpty().contains("user_session=example-$b"))
    }

    @Test fun dismissingOneExpiryNoticeKeepsTheAccountReadOnlyUntilReauthorization() {
        signIn(a)
        main {
            Session.authExpired = true
            assertTrue(Session.showExpiryPrompt)
            Session.dismissExpiryPrompt()
            Session.authExpired = true
            assertTrue(Session.authExpired)
            assertFalse(Session.showExpiryPrompt)
            Session.signIn("new", User(login = a))
            assertFalse(Session.authExpired)
            Session.authExpired = true
            assertTrue(Session.showExpiryPrompt)
        }
    }

    @Test fun verificationResumesOnlyOnceAndOnlyForTheRequestedLogin() {
        main { Session.signIn("local-api-only", User(login = a)) }
        settled()
        assertFalse(GitHubSession.available)
        var completed = 0
        main { GitHubWebLogin.verify { completed++ } }
        fill(b)
        main { GitHubWebLogin.loggedIn() }
        assertEquals(0, completed)
        fill(a)
        main {
            GitHubWebLogin.loggedIn()
            GitHubWebLogin.loggedIn()
        }
        settled()
        assertEquals(1, completed)
        assertTrue(GitHubSession.liveMatches(a))
        assertTrue(GitHubSession.matches(Session.savedWebCookies(a), a))
    }
}
