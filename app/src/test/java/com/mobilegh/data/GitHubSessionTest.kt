package com.mobilegh.data

import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test

class GitHubSessionTest {
    private fun response(code: Int = 200, location: String? = null, vararg cookies: String) =
        Response.Builder().request(Request.Builder().url("https://github.com/settings/profile").build())
            .protocol(Protocol.HTTP_1_1).code(code).message("fixture").apply {
                if (location != null) header("Location", location)
                cookies.forEach { addHeader("Set-Cookie", it) }
            }.build()

    @Test fun rejectsAnonymousOrWrongAccountPages() {
        assertTrue(GitHubSession.verified("""<meta content="Alice" name="user-login">""", "alice"))
        for (page in listOf("", "<title>GitHub</title>", """<meta name="user-login" content="bob">""")) {
            assertFalse(GitHubSession.verified(page, "alice"))
        }
        assertFalse(GitHubSession.matches("user_session=legacy", "alice"))
        assertFalse(GitHubSession.matches("dotcom_user=alice; user_session=old; logged_in=no", "alice"))
    }

    @Test fun onlyDefinitiveExpiryInvalidatesTheLogin() {
        for (code in listOf(403, 429, 502, 503)) assertNull(GitHubSession.updates(response(code), "alice"))
        assertNull(GitHubSession.updates(response(302, "/sessions/two-factor"), "alice"))
        assertNull(GitHubSession.updates(response(302, "https://example.org/login"), "alice"))
        assertEquals(emptyList<String>(), GitHubSession.updates(response(302, "/login?return_to=%2F"), "alice"))
        assertEquals(emptyList<String>(), GitHubSession.updates(response(401), "alice"))
        assertEquals(emptyList<String>(), GitHubSession.updates(response(200, null, "user_session=; Max-Age=0; Path=/"), "alice"))
    }

    @Test fun rejectsCrossAccountAndUnrelatedCookieChanges() {
        val value = "user_session=rotated; Secure; Path=/"
        assertNull(GitHubSession.updates(response(200, null, value, "dotcom_user=bob; Path=/"), "alice"))
        assertEquals(listOf(value), GitHubSession.updates(response(200, null, value,
            "other=example; Domain=example.org; Path=/", "scoped=example; Path=/billing"), "alice"))
    }

    @Test fun onlyCanonicalGitHubOriginCanReceiveAccountData() {
        assertTrue(GitHubSession.sameOrigin("https://github.com/settings/profile".toHttpUrl()))
        for (url in listOf("https://github.com:444/", "http://github.com/", "https://id@github.com/",
            "https://github.com.example.org/", "https://api.github.com/")) {
            assertFalse(GitHubSession.sameOrigin(url.toHttpUrl()))
        }
    }

    @Test fun nativeOrganizationFormRefusesExternalPostTargets() = runBlocking {
        var requests = 0
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            requests++
            val html = """<form action="https://example.org/organizations">
                <input name="authenticity_token" value="test"></form>"""
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(200).message("fixture").body(html.toResponseBody()).build()
        }.build()
        val result = OrganizationCreator.createFreeOrganization("demo", "test@example.org", false,
            cookieHeader = { "user_session=test" }, client = client)
        assertTrue(result is OrganizationCreator.CreateOrgResult.Failed)
        assertEquals(1, requests)
    }
}
