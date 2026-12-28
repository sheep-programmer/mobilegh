package com.mobilegh.data

import java.net.InetAddress
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.nio.file.Files
import java.security.cert.CertificateException
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLPeerUnverifiedException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.SocketEffect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class ApiRecoveryTest {
    @Before fun prepareCache() {
        Api.cacheDir = Files.createTempDirectory("api-recovery").toFile().apply { deleteOnExit() }
    }

    private fun truncated(code: Int = 200) = MockResponse.Builder().code(code)
        .body("part").setHeader("Content-Length", 20).onResponseEnd(SocketEffect.CloseSocket()).build()

    private fun server() = MockWebServer().apply { start(InetAddress.getByName("127.0.0.1"), 0) }

    @Test fun readmeRevalidationKeepsTheDocumentOn304AndRenewsExpiredLinks() = runBlocking {
        val previous = Net.apiProxy
        try {
            server().use { server ->
                Net.apiProxy = server.url("/").toString().trimEnd('/')
                server.enqueue(MockResponse.Builder().setHeader("ETag", "W/\"first\"").body("old").build())
                server.enqueue(MockResponse.Builder().code(304).build())
                server.enqueue(MockResponse.Builder().setHeader("ETag", "\"new\"").body("new").build())
                server.enqueue(MockResponse.Builder().code(404).build())
                val cached = requireNotNull(GitHub.readmeBody("demo", "docs", "main", true, null))
                assertEquals("W/\"first\"", cached.etag)
                assertTrue(GitHub.readmeBody("demo", "docs", "main", true, cached) === cached)
                val expired = cached.copy(html = """<img src="https://example.org/a?jwt=a.eyJleHAiOjF9.c">""")
                val updated = GitHub.readmeBody("demo", "docs", "main", true, expired)
                assertEquals(ReadmeBody("new", "\"new\""), updated)
                assertEquals(null, GitHub.readmeBody("demo", "docs", "main", true, updated))
                val headers = List(4) { requireNotNull(server.takeRequest(1, TimeUnit.SECONDS)).headers["If-None-Match"] }
                assertEquals(listOf(null, "W/\"first\"", null, "\"new\""), headers)
            }
        } finally {
            Net.apiProxy = previous
        }
    }

    @Test fun idleReadmeConnectionGetsOneFreshAttemptBeforeNormalReadTimeout() = runBlocking {
        val previous = Net.apiProxy
        try {
            server().use { server ->
                Net.apiProxy = server.url("/").toString().trimEnd('/')
                server.enqueue(MockResponse.Builder().headersDelay(10, TimeUnit.SECONDS).body("stalled").build())
                server.enqueue(MockResponse.Builder().body("ready").build())
                val value = withTimeout(8_500) { GitHub.readme("demo", "docs", null, force = true) }
                assertEquals("ready", value)
                assertEquals(2, server.requestCount)
            }
        } finally {
            Net.apiProxy = previous
        }
    }

    @Test fun stalledHomeRefreshRetriesOnceAndKeepsBothReadsForced() = runBlocking {
        val previous = Net.apiProxy
        try {
            server().use { server ->
                Net.apiProxy = server.url("/").toString().trimEnd('/')
                server.enqueue(MockResponse.Builder().headersDelay(10, TimeUnit.SECONDS).body("{}").build())
                server.enqueue(MockResponse.Builder().body("""{"login":"ready"}""").build())
                assertEquals("ready", withTimeout(8500) { GitHub.viewer(force = true) }.login)
                assertEquals(2, server.requestCount)
                repeat(2) {
                    val request = requireNotNull(server.takeRequest(1, TimeUnit.SECONDS))
                    assertEquals("/user", request.target)
                    assertEquals("no-cache", request.headers["Cache-Control"])
                }
            }
        } finally {
            Net.apiProxy = previous
        }
    }

    @Test fun aReadStuckOnTheOldNetworkWaitsForReconnectAndRestartsOnce() = runBlocking {
        server().use { server ->
            server.enqueue(MockResponse.Builder().body("old").bodyDelay(3, TimeUnit.SECONDS).build())
            server.enqueue(MockResponse.Builder().body("new").build())
            val url = server.url("/readme").toString()
            val response = async(Dispatchers.IO) { Api.text(url, force = true) }
            checkNotNull(server.takeRequest(2, TimeUnit.SECONDS))
            delay(100)
            AppNetwork.routeChanged(available = false)
            try {
                delay(150)
                assertEquals(1, server.requestCount)
            } finally {
                AppNetwork.routeChanged(available = true)
            }
            assertEquals("new", withTimeout(1_500) { response.await() })
            assertEquals(2, server.requestCount)
        }
    }

    @Test fun interruptedGraphqlQueryCanRecoverWithoutRepeatingAMutation() = runBlocking {
        val previous = Net.apiProxy
        try {
            server().use { server ->
                Net.apiProxy = server.url("/").toString().trimEnd('/')
                val complete = MockResponse.Builder().body("""{"data":{"ready":true}}""").build()
                repeat(2) {
                    server.enqueue(truncated())
                    server.enqueue(complete)
                }
                assertEquals(true, Api.graphql("query DirectoryCommits { ready }").bool("ready"))
                assertEquals(2, server.requestCount)
                assertTrue(runCatching { Api.graphql("mutation Change { ready }") }.isFailure)
                assertEquals(3, server.requestCount)
            }
        } finally {
            Net.apiProxy = previous
        }
    }

    @Test fun interruptedReadRetriesTheWholeBodyAndKeepsRefreshHeaders() = runBlocking {
        server().use { server ->
            server.enqueue(truncated())
            server.enqueue(MockResponse.Builder().body("complete").build())
            val response = Api.text(server.url("/readme").toString(), Api.HTML, force = true)
            assertEquals("complete", response)
            assertEquals(2, server.requestCount)
            repeat(2) {
                val request = checkNotNull(server.takeRequest(1, TimeUnit.SECONDS))
                assertEquals(Api.HTML, request.headers["Accept"])
                assertEquals("no-cache", request.headers["Cache-Control"])
            }
        }
    }

    @Test fun interruptedReadsHaveOneRetryAndWritesAndHttpErrorsHaveNone() = runBlocking {
        for ((method, code, attempts) in listOf(
            Triple("GET", 200, 2), Triple("POST", 200, 1),
            Triple("GET", 401, 1), Triple("GET", 403, 1), Triple("GET", 404, 1), Triple("GET", 429, 1),
        )) {
            server().use { server ->
                repeat(3) { server.enqueue(truncated(code)) }
                val result = runCatching { Api.call(method, server.url("/api").toString()) }
                assertTrue(result.isFailure || result.getOrThrow().code == code && code >= 400)
                assertEquals("$method $code", attempts, server.requestCount)
            }
        }
    }

    @Test fun aSingleTimeoutDoesNotDiscardAnotherHostsHealthyConnection() = runBlocking {
        server().use { server ->
            repeat(2) { server.enqueue(MockResponse.Builder().body("ok").build()) }
            val url = server.url("/keep-alive").toString()
            assertEquals("ok", Api.text(url, force = true))
            val request = Api.buildApiRequest("GET", "/user")
            val error = runCatching { Api.connect<String>("/user", request) { throw SocketTimeoutException() } }
            assertTrue(error.isFailure)
            assertEquals("ok", Api.text(url, force = true))
            val first = checkNotNull(server.takeRequest(1, TimeUnit.SECONDS))
            val second = checkNotNull(server.takeRequest(1, TimeUnit.SECONDS))
            assertEquals(first.connectionIndex, second.connectionIndex)
        }
    }

    @Test fun transientDnsFailuresCanRecoverButUntrustedCertificatesFailImmediately() {
        assertTrue(Api.isRetryableNetworkFailure(UnknownHostException()))
        assertFalse(Api.isRetryableNetworkFailure(SSLPeerUnverifiedException("certificate mismatch")))
        val invalid = SSLHandshakeException("untrusted").apply { initCause(CertificateException()) }
        assertFalse(Api.isRetryableNetworkFailure(invalid))
    }
}
