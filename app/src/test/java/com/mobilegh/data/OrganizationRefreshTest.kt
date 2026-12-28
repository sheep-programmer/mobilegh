package com.mobilegh.data

import java.net.InetAddress
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OrganizationRefreshTest {
    private fun withServer(
        concurrent: Int,
        response: (String) -> MockResponse,
        test: suspend (MockWebServer) -> Unit,
    ) {
        Api.cacheDir = Files.createTempDirectory("org-refresh").toFile().apply { deleteOnExit() }
        val previous = Net.apiProxy
        val ready = CountDownLatch(concurrent)
        val active = AtomicInteger()
        val peak = AtomicInteger()
        try {
            MockWebServer().use { server ->
                server.dispatcher = object : Dispatcher() {
                    override fun dispatch(request: RecordedRequest): MockResponse {
                        val count = active.incrementAndGet()
                        peak.updateAndGet { maxOf(it, count) }
                        try {
                            ready.countDown()
                            if (!ready.await(3, TimeUnit.SECONDS)) return MockResponse.Builder().code(504).build()
                            return response(request.target.substringBefore('?'))
                        } finally {
                            active.decrementAndGet()
                        }
                    }
                }
                server.start(InetAddress.getByName("127.0.0.1"), 0)
                Net.apiProxy = server.url("/").toString().trimEnd('/')
                runBlocking { test(server) }
                assertEquals(concurrent, peak.get())
            }
        } finally {
            Net.apiProxy = previous
        }
    }

    @Test fun directoryMergesSourcesInOrderAndKeepsWarningsFromFailedReads() = withServer(3, { path ->
        when (path) {
            "/user/orgs" -> MockResponse.Builder().body("""[{"login":"Tools"},{"login":"alpha"}]""").build()
            "/user/memberships/orgs" -> MockResponse.Builder().setHeader("x-oauth-scopes", "read:org")
                .body("""[{"state":"active","organization":{"login":"tools","id":7}},{"state":"pending","organization":{"login":"other"}}]""").build()
            else -> MockResponse.Builder().code(403).setHeader("x-github-sso", "required").body("{}").build()
        }
    }) { server ->
        val directory = OrganizationAccess.read(force = true)
        assertEquals(listOf("alpha", "tools"), directory.orgs.map { it.login })
        assertEquals(7L, directory.orgs.last().id)
        assertEquals("read:org", directory.scopes)
        assertTrue(directory.warnings.any { "SSO" in it })
        assertEquals(3, server.requestCount)
    }

    @Test fun forkDestinationsSkipTheRepositoryScan() = withServer(2, {
        MockResponse.Builder().body("[]").build()
    }) { server ->
        OrganizationAccess.read(force = true, includeRepositoryOwners = false)
        assertEquals(2, server.requestCount)
        repeat(2) {
            assertTrue(!requireNotNull(server.takeRequest(1, TimeUnit.SECONDS)).target.startsWith("/user/repos"))
        }
    }

    @Test fun repositorySourcesOverlapAndDeduplicateEvenWhenAnOrgIsRestricted() = withServer(3, { path ->
        when (path) {
            "/user/repos" -> MockResponse.Builder().body("""[
                {"id":1,"owner":{"login":"one"},"full_name":"one/old"},
                {"id":2,"owner":{"login":"two"},"full_name":"two/member"},
                {"id":3,"owner":{"login":"other"},"full_name":"other/ignore"}
            ]""").build()
            "/orgs/one/repos" -> MockResponse.Builder().body("""[{"id":1,"full_name":"one/new"}]""").build()
            else -> MockResponse.Builder().code(403).body("{}").build()
        }
    }) { server ->
        val repos = GitHub.organizationRepos(listOf("one", "ONE", "two"), "full_name", true)
        assertEquals(listOf("one/new", "two/member"), repos.map { it.fullName })
        assertEquals(3, server.requestCount)
    }

    @Test fun inaccessibleSingleOrgStillReportsFailureWhenNoMemberReposExist() = withServer(2, { path ->
        if (path == "/user/repos") MockResponse.Builder().body("[]").build()
        else MockResponse.Builder().code(404).body("{}").build()
    }) {
        val failure = runCatching { GitHub.organizationRepos(listOf("one"), "pushed", true) }.exceptionOrNull()
        assertEquals(404, (failure as? ApiException)?.code)
    }

    @Test fun switchingAccountsStopsOrganizationPagination() {
        val generation = Session.generation
        try {
            withServer(2, { path ->
                if (path == "/user/repos") {
                    Session.generation = generation + 1
                    MockResponse.Builder().body((1..100).joinToString(",", "[", "]") { """{"id":$it}""" }).build()
                } else MockResponse.Builder().body("[]").build()
            }) { server ->
                val failure = runCatching { GitHub.organizationRepos(listOf("one"), "pushed", true) }.exceptionOrNull()
                assertTrue(failure is CancellationException)
                assertEquals(2, server.requestCount)
            }
        } finally {
            Session.generation = generation
        }
    }

    @Test fun eventReadsAreBoundedAndTiesKeepInputOrder() = withServer(3, { path ->
        val org = path.substringAfterLast('/')
        val day = if (org == "four") "02" else "01"
        MockResponse.Builder().body("""[{"id":"$org","created_at":"2026-01-${day}T00:00:00Z"}]""").build()
    }) { server ->
        val events = GitHub.organizationEvents("alice", listOf("one", "two", "three", "four", "ONE"), true)
        assertEquals(listOf("four", "one", "two", "three"), events.map { it.id })
        assertEquals(4, server.requestCount)
    }
}
