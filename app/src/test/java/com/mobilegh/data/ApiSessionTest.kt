package com.mobilegh.data

import java.net.SocketTimeoutException
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class ApiSessionTest {
    private fun setToken(value: String?) {
        Session::class.java.getDeclaredField("token").apply { isAccessible = true }.set(null, value)
    }

    private fun respond(authorization: String? = null, queued: Request? = null, beforeResponse: () -> Unit = {}): String? {
        Api.cacheDir = Files.createTempDirectory("api-session-test").toFile().apply { deleteOnExit() }
        val client = Api.http.newBuilder().addInterceptor { chain ->
            beforeResponse()
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(200).message("OK").header("X-OAuth-Scopes", "repo")
                .body("{}".toResponseBody()).build()
        }.build()
        val request = Request.Builder().url("https://api.github.com/user")
        authorization?.let { request.header("Authorization", it) }
        return client.newCall(queued ?: request.build()).execute().use { it.request.header("Authorization") }
    }

    private fun withSession(test: () -> Unit) {
        val token = Session.token
        val generation = Session.generation
        val scopes = Session.grantedScopes
        val login = Session.login
        try {
            Session.login = null // No persisted account is needed for these response checks.
            setToken("current-token")
            Session.applyScopes(null)
            test()
        } finally {
            setToken(token)
            Session.generation = generation
            Session.applyScopes(scopes)
            Session.login = login
        }
    }

    @Test fun explicitOtherTokenCannotSetCurrentScopes() = withSession {
        respond(authorization = "Bearer other-token")
        assertNull(Session.grantedScopes)
    }

    @Test fun accountSwitchDiscardsOldResponseScopes() = withSession {
        respond { setToken("next-account-token"); Session.generation++ }
        assertNull(Session.grantedScopes)
    }

    @Test fun switchingAwayAndBackDiscardsPreviousGenerationScopes() = withSession {
        respond { Session.generation += 2 }
        assertNull(Session.grantedScopes)
    }

    @Test fun currentAccountResponseFillsUnknownScopes() = withSession {
        respond()
        assertEquals(setOf("repo"), Session.grantedScopes)
    }

    @Test fun queuedGuestRequestDoesNotPickUpANewLogin() = withSession {
        setToken(null)
        val request = Api.buildApiRequest("GET", "https://api.github.com/user")
        setToken("next-account")
        assertNull(respond(queued = request))
        assertNull(Api.buildApiRequest("POST", "https://example.org/upload", "data".toRequestBody()).header("Authorization"))
    }

    @Test fun proxyRetryKeepsTheOriginalHeadersAndStopsAfterOneFallback() = withSession {
        val previous = Net.apiProxy
        try {
            Net.apiProxy = "https://proxy.example.org/api"
            val request = Api.buildApiRequest("GET", "/user", force = true, headers = mapOf("authorization" to "Bearer original"))
            val hosts = mutableListOf<String>()
            runBlocking {
                Api.connect("/user", request) { attempt ->
                    hosts += attempt.url.host
                    assertEquals("Bearer original", attempt.header("Authorization"))
                    assertEquals("no-cache", attempt.header("Cache-Control"))
                    if (hosts.size == 1) {
                        setToken("next-account")
                        throw SocketTimeoutException()
                    }
                    Response.Builder().request(attempt).protocol(Protocol.HTTP_1_1)
                        .code(502).message("Bad Gateway").body("".toResponseBody()).build()
                }.close()
            }
            assertEquals(listOf("proxy.example.org", "api.github.com"), hosts)
        } finally {
            Net.apiProxy = previous
            Api.clearProxyBypass()
        }
    }

    @Test fun failedWritesAreNeverReplayedByTheFallback() {
        val request = Api.buildApiRequest("POST", "/graphql", "{}".toRequestBody())
        var calls = 0
        assertThrows(SocketTimeoutException::class.java) {
            runBlocking {
                Api.connect("/graphql", request) {
                    calls++
                    throw SocketTimeoutException()
                }
            }
        }
        assertEquals(1, calls)
    }
}
