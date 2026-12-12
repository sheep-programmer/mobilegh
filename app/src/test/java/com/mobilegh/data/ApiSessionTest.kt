package com.mobilegh.data

import java.net.SocketTimeoutException
import java.nio.file.Files
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.runTest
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
    @Test fun overlappingReadsShareOneRequestUntilTheLastReaderLeaves() = runTest {
        val reads = SharedApiReads(this)
        val request = Api.buildApiRequest("GET", "/repos/demo/docs/readme", accept = Api.HTML)
        val response = Resp(200, "document", okhttp3.Headers.Builder().build())
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val first = async {
            reads.read(request) {
                started.complete(Unit)
                release.await()
                response
            }
        }
        started.await()
        val second = async(start = CoroutineStart.UNDISPATCHED) {
            reads.read(request) { error("duplicate request") }
        }
        first.cancelAndJoin()
        release.complete(Unit)
        assertEquals(response, second.await())
        val stopped = CompletableDeferred<Unit>()
        val running = CompletableDeferred<Unit>()
        val last = async {
            reads.read(request) {
                running.complete(Unit)
                try {
                    awaitCancellation()
                } finally {
                    stopped.complete(Unit)
                }
            }
        }
        running.await()
        last.cancelAndJoin()
        stopped.await()
    }

    @Test fun formatsAccountsAndForcedRefreshNeverJoinAnEarlierRead() = runTest {
        val reads = SharedApiReads(this)
        val path = "/repos/demo/docs/readme"
        val request = Api.buildApiRequest("GET", path, accept = Api.HTML, callToken = "first")
        val release = CompletableDeferred<Unit>()
        val old = async(start = CoroutineStart.UNDISPATCHED) {
            reads.read(request) {
                release.await()
                Resp(200, "old", request.headers)
            }
        }
        try {
            val other = listOf(
                request.newBuilder().header("Accept", Api.RAW).build(),
                request.newBuilder().header("Authorization", "Bearer second").build(),
                request.newBuilder().url(request.url.newBuilder().addQueryParameter("ref", "dev").build()).build(),
                Api.buildApiRequest("GET", path, accept = Api.HTML, callToken = "first", force = true),
                request,
            )
            for (fresh in other) {
                assertEquals("new", reads.read(fresh) { Resp(200, "new", fresh.headers) }.body)
            }
        } finally {
            release.complete(Unit)
        }
        assertEquals("old", old.await().body)
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test fun slowRepositoryProxyRacesOfficialReadAndCancelsTheLoser() = runTest {
        val previous = Net.apiProxy
        try {
            Net.apiProxy = "https://proxy.example.org/api"
            Api.clearProxyBypass()
            val path = "/repos/octo/demo/readme?ref=topic%2Ftest"
            val request = Api.buildApiRequest("GET", path, accept = Api.HTML, headers = mapOf("Authorization" to "Bearer original"))
            val hosts = mutableListOf<String>()
            var cancelled = false
            val response = Api.proxyRepositoryRead(path, request) { target ->
                hosts += target.url.host
                if (target.url.host == "proxy.example.org") {
                    try {
                        awaitCancellation()
                    } finally {
                        cancelled = true
                    }
                }
                assertEquals("https://api.github.com$path", target.url.toString())
                assertEquals("Bearer original", target.header("Authorization"))
                assertEquals(Api.HTML, target.header("Accept"))
                Resp(200, "ready", okhttp3.Headers.Builder().build())
            }
            assertEquals("ready", response.body)
            assertEquals(400L, testScheduler.currentTime)
            assertEquals(listOf("proxy.example.org", "api.github.com"), hosts)
            assertEquals(true, cancelled)
            assertEquals(true, Api.isApiProxyBypassed())
        } finally {
            Net.apiProxy = previous
            Api.clearProxyBypass()
        }
    }

    @Test fun fastPrimarySkipsBackupAndFailureStillWaitsForValidContent() = runTest {
        assertEquals("cached", firstAvailableRead(300, { "cached" }, { error("unneeded fallback") }))
        assertEquals("slow", firstAvailableRead(300, { kotlinx.coroutines.delay(500); "slow" }, { null }))
        assertEquals("fallback", firstAvailableRead(300, { null }, { "fallback" }))
        assertNull(firstAvailableRead<String>(300, { null }, { null }))
    }

    @Test fun switchingNetworksDuringARepositoryRaceRetriesOnlyOnTheConfiguredEndpoint() = runTest {
        val previous = Net.apiProxy
        try {
            Net.apiProxy = "https://proxy.example.org/api"
            Api.clearProxyBypass()
            val path = "/repos/demo/docs/readme"
            val request = Api.buildApiRequest("GET", path, accept = Api.HTML)
            val hosts = mutableListOf<String>()
            val response = Api.proxyRepositoryRead(path, request) { target ->
                hosts += target.url.host
                when (hosts.size) {
                    1 -> {
                        kotlinx.coroutines.delay(500)
                        throw java.net.SocketException()
                    }
                    2 -> {
                        AppNetwork.routeChanged(available = true)
                        throw java.net.SocketException()
                    }
                    else -> Resp(200, "ready", request.headers)
                }
            }
            assertEquals("ready", response.body)
            assertEquals(listOf("proxy.example.org", "api.github.com", "proxy.example.org"), hosts)
            assertEquals(false, Api.isApiProxyBypassed())
        } finally {
            Net.apiProxy = previous
            Api.clearProxyBypass()
        }
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test fun slowSourceMirrorDoesNotBlockOfficialContentAndSurvivesGatewayFailure() = runTest {
        assertEquals("fast", GitHub.readSource({ "fast" }, { error("unneeded fallback") }))
        assertEquals("official", GitHub.readSource({ awaitCancellation() }, { "official" }))
        assertEquals(450L, testScheduler.currentTime)
        assertEquals("mirror", GitHub.readSource({ kotlinx.coroutines.delay(600); "mirror" }, { throw ApiException(502, "gateway") }))
        val error = runCatching { GitHub.readSource({ null }, { throw ApiException(503, "unavailable") }) }.exceptionOrNull()
        assertEquals(503, (error as ApiException).code)
    }

    private fun setToken(value: String?) {
        Session::class.java.getDeclaredField("token").apply { isAccessible = true }.set(null, value)
    }

    private fun respond(
        authorization: String? = null,
        queued: Request? = null,
        resource: String? = null,
        beforeResponse: () -> Unit = {},
    ): String? {
        Api.cacheDir = Files.createTempDirectory("api-session-test").toFile().apply { deleteOnExit() }
        val client = Api.http.newBuilder().addInterceptor { chain ->
            beforeResponse()
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(200).message("OK").header("X-OAuth-Scopes", "repo")
                .apply {
                    if (resource != null) {
                        header("X-RateLimit-Resource", resource)
                        header("X-RateLimit-Remaining", "3")
                    }
                }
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

    @Test fun onlyTheActiveAccountsCoreQuotaCanPausePrefetching() = withSession {
        Session.generation++
        respond(resource = "search")
        respond(resource = "graphql")
        respond(authorization = "Bearer other", resource = "core")
        assertEquals(false, Api.prefetchLimited())
        respond(resource = "core")
        assertEquals(true, Api.prefetchLimited())
        assertEquals(false, Api.prefetchLimited(System.currentTimeMillis() + 65_000))
        Session.generation++
        assertEquals(false, Api.prefetchLimited())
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
                    502 to Unit
                }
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
                Api.connect<Unit>("/graphql", request) {
                    calls++
                    throw SocketTimeoutException()
                }
            }
        }
        assertEquals(1, calls)
    }
}
