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

class BranchHistoryTest {
    private val branches = List(7) { Branch("feature$it") }

    private fun server(response: (String) -> MockResponse, test: suspend (MockWebServer) -> Unit) {
        Api.cacheDir = Files.createTempDirectory("branch-history").toFile().apply { deleteOnExit() }
        val previous = Net.apiProxy
        try {
            MockWebServer().use { server ->
                server.dispatcher = object : Dispatcher() {
                    override fun dispatch(request: RecordedRequest) =
                        response(request.target.substringAfter("sha=").substringBefore('&'))
                }
                server.start(InetAddress.getByName("127.0.0.1"), 0)
                Net.apiProxy = server.url("/").toString().trimEnd('/')
                runBlocking { test(server) }
            }
        } finally {
            Net.apiProxy = previous
        }
    }

    @Test fun historiesOverlapAfterTheFirstBranchAndKeepInputOrderOnTies() {
        val ready = CountDownLatch(3)
        val active = AtomicInteger()
        val peak = AtomicInteger()
        server({ branch ->
            if (branch != "feature0") {
                val count = active.incrementAndGet()
                peak.updateAndGet { maxOf(it, count) }
                ready.countDown()
                check(ready.await(5, TimeUnit.SECONDS))
                active.decrementAndGet()
            }
            if (branch == "feature2") MockResponse.Builder().code(404).body("{}").build()
            else MockResponse.Builder().body("""[{"sha":"$branch"}]""").build()
        }) { server ->
            val (items, _) = GitHub.commitPushes("fixture", "repo", true, branches)
            assertEquals(3, peak.get())
            assertEquals(branches.size, server.requestCount)
            assertEquals(branches.map { it.name } - "feature2", items.map { it.ref })
        }
    }

    @Test fun fullFirstBranchAvoidsReadingAnyOtherBranch() {
        server({ MockResponse.Builder().body("""[{"sha":"first"},{"sha":"second"}]""").build() }) { server ->
            val (items, _) = GitHub.commitPushes("fixture", "repo", true, branches, limit = 2)
            assertEquals(listOf("first", "second"), items.map { it.headSha })
            assertEquals(1, server.requestCount)
        }
    }

    @Test fun accountChangeStopsLaterBranchRequests() {
        val generation = Session.generation
        try {
            server({
                Session.generation = generation + 1
                MockResponse.Builder().body("[]").build()
            }) { server ->
                val result = runCatching { GitHub.commitPushes("fixture", "repo", true, branches) }
                assertTrue(result.exceptionOrNull() is CancellationException)
                assertEquals(1, server.requestCount)
            }
        } finally {
            Session.generation = generation
        }
    }

    @Test fun autoDiscoveryUsesRepositoryActivityInsteadOfAlphabeticallyFirstBranch() {
        Api.cacheDir = Files.createTempDirectory("branch-history-auto").toFile().apply { deleteOnExit() }
        val previous = Net.apiProxy
        val pagesSha = "2c8f81ccee170497ac60651337ffd25c10dffa93"
        val oldSha = "cc1a82b000000000000000000000000000000000"
        val masterSha = "3724efc000000000000000000000000000000000"
        try {
            MockWebServer().use { server ->
                server.dispatcher = object : Dispatcher() {
                    override fun dispatch(request: RecordedRequest): MockResponse {
                        val target = request.target
                        return when {
                            target.contains("/activity?") -> MockResponse.Builder().body(
                                """[{"id":1,"activity_type":"push","ref":"refs/heads/pages","timestamp":"2027-01-01T10:39:13Z","after":"$pagesSha"}]"""
                            ).build()
                            target.endsWith("/repos/uazo/cromite") -> MockResponse.Builder().body(
                                """{"name":"cromite","default_branch":"master"}"""
                            ).build()
                            target.contains("/branches?") -> MockResponse.Builder().body(
                                """[{"name":"134_0_6998_178"},{"name":"ci"},{"name":"master"},{"name":"pages"}]"""
                            ).build()
                            target.contains("sha=pages") -> MockResponse.Builder().body(
                                """[{"sha":"$pagesSha","commit":{"message":"Update filters","committer":{"date":"2027-01-01T10:39:07Z"}},"author":{"login":"uazo"}}]"""
                            ).build()
                            target.contains("sha=master") -> MockResponse.Builder().body(
                                """[{"sha":"$masterSha","commit":{"message":"Sync Gerrit","committer":{"date":"2026-09-19T13:36:22Z"}},"author":{"login":"uazo"}}]"""
                            ).build()
                            target.contains("sha=134_0_6998_178") -> MockResponse.Builder().body(
                                """[{"sha":"$oldSha","commit":{"message":"Old release","committer":{"date":"2025-12-01T00:00:00Z"}},"author":{"login":"uazo"}}]"""
                            ).build()
                            else -> MockResponse.Builder().body("[]").build()
                        }
                    }
                }
                server.start(InetAddress.getByName("127.0.0.1"), 0)
                Net.apiProxy = server.url("/").toString().trimEnd('/')
                runBlocking {
                    val (items, ordered) = GitHub.commitPushes("uazo", "cromite", force = true, limit = 2)
                    assertEquals("pages", ordered.first().name)
                    assertEquals("master", ordered[1].name)
                    assertEquals(listOf("pages", "master"), items.map { it.ref })
                    assertEquals("2027-01-01T10:39:13Z", items.first().at)
                }
            }
        } finally {
            Net.apiProxy = previous
        }
    }
}
