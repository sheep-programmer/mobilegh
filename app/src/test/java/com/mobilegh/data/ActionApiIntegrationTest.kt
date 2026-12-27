package com.mobilegh.data

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import com.mobilegh.MainDispatcherRule
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import kotlin.concurrent.thread

class ActionApiIntegrationTest {
    @Test fun runningStepReadsBoundedRealOutputAndHandlesUnpublishedLogs() {
        val paths = serve(listOf(200 to "line\n".repeat(6000) + "Latest output", 204 to "", 202 to "pending")) {
            val tail = requireNotNull(GitHub.actionLogTail("octo", "repo", 88, 4))
            assertTrue(tail.endsWith("Latest output"))
            assertTrue(tail.length <= 8192)
            assertNull(GitHub.actionLogTail("octo", "repo", 88, 5))
            val failure = runCatching { GitHub.jobLog("octo", "repo", 88) }.exceptionOrNull()
            assertEquals(202, (failure as ApiException).code)
        }
        assertEquals(listOf("steps/4/logs", "steps/5/logs", "logs"), paths.map { it.substringAfter("/actions/jobs/88/") })
    }

    @Test fun aLogServerRejectingSuffixRangesStillReturnsTheBoundedTail() {
        val paths = serve(listOf(416 to "", 200 to "old\n".repeat(5000) + "Done")) {
            val tail = requireNotNull(GitHub.actionLogTail("octo", "repo", 88, 4))
            assertTrue(tail.endsWith("Done"))
            assertEquals(8192, tail.length)
        }
        assertEquals(2, paths.size)
        assertEquals(paths.first(), paths.last())
    }

    @Test fun jobsIncludesRunningJobsOutsideTheFirstPage() {
        val first = (1..100).joinToString { """{"id":$it,"status":"completed"}""" }
        val responses = listOf(200 to """{"total_count":101,"jobs":[$first]}""",
            200 to """{"total_count":101,"jobs":[{"id":101,"status":"in_progress"}]}""")
        val paths = serve(responses) {
            val jobs = GitHub.jobs("octo", "repo", 7, true)
            assertEquals(101, jobs.size)
            assertEquals("in_progress", jobs.last().status)
        }
        assertTrue(paths.last().endsWith("?per_page=100&page=2"))
    }

    @Test fun stepLogReadsMoreThanPreviewAndOnlyTreatsUnpublishedAsPending() {
        val raw = "\uFEFF" + "build\n".repeat(6000)
        val errors = listOf(401, 403, 410, 429)
        val responses = listOf(200 to raw, 204 to "", 404 to "BlobNotFound",
            200 to "x".repeat(2 * 1024 * 1024) + "end") + errors.map { it to "{}" }
        val paths = serve(responses) {
            suspend fun read() = GitHub.stepLog("o", "r", 9, 4)
            assertEquals(raw, read())
            assertNull(read())
            assertNull(read())
            assertTrue(requireNotNull(read()).let { it.length == 2 * 1024 * 1024 && it.endsWith("end") })
            errors.forEach { code ->
                assertEquals(code, (runCatching { read() }.exceptionOrNull() as ApiException).code)
            }
        }
        assertEquals(listOf("/repos/o/r/actions/jobs/9/steps/4/logs"), paths.distinct())
    }

    @Test fun filteredRunsAndPagedAttemptJobs() {
        val first = (1..100).joinToString { """{"id":$it}""" }
        val paths = serve(listOf(200 to "{}", 200 to """{"run_attempt":2}""",
            200 to """{"total_count":101,"jobs":[$first]}""",
            200 to """{"total_count":101,"jobs":[{"id":101,"run_attempt":2,"head_sha":"abc"}]}""")) {
            GitHub.runs("o", "r", "build.yml", 3, true, "fix/a & b", "failure", "push")
            assertEquals(2, GitHub.runAttempt("o", "r", 7, 2, true).runAttempt)
            val jobs = GitHub.runAttemptJobs("o", "r", 7, 2, true)
            assertEquals(101, jobs.size)
            assertEquals(2, jobs.last().runAttempt)
            assertEquals("abc", jobs.last().headSha)
        }
        val base = "/repos/o/r/actions/runs/7/attempts/2"
        assertEquals(listOf("/repos/o/r/actions/workflows/build.yml/runs?per_page=30&page=3&branch=fix%2Fa+%26+b&status=failure&event=push",
            base, "$base/jobs?per_page=100", "$base/jobs?per_page=100&page=2"), paths)
    }

    @Test fun jobRerunsAndRunDeletesUseCorrectVerbsAndInvalidateActions() {
        val writes = mutableListOf<Pair<String, String>>()
        val version = RepoChanges.version("o", "r", RepoWrite.ACTIONS)
        val paths = serve(listOf(201 to "", 201 to "", 204 to "", 204 to ""), writes) {
            GitHub.rerunJob("o", "r", 42, true)
            GitHub.rerunJob("o", "r", 42)
            GitHub.deleteRunLogs("o", "r", 7)
            GitHub.deleteRun("o", "r", 7)
        }
        assertEquals(version + 4, RepoChanges.version("o", "r", RepoWrite.ACTIONS))
        assertEquals(listOf("POST", "POST", "DELETE", "DELETE"), writes.map { it.first })
        assertEquals("""{"enable_debug_logging":true}""", writes.first().second)
        assertFalse(writes[1].second.contains("true"))
        assertEquals(listOf("jobs/42/rerun", "jobs/42/rerun", "runs/7/logs", "runs/7"),
            paths.map { it.substringAfter("/actions/") })
    }

    @get:Rule val main = MainDispatcherRule()
    private var previousBase = ""

    @After fun restoreApi() {
        Net.apiProxy = previousBase
    }

    private fun serve(responses: List<Pair<Int, String>>, writes: MutableList<Pair<String, String>>? = null, block: suspend () -> Unit): List<String> = runBlocking {
        val paths = mutableListOf<String>()
        val server = ServerSocket(0, responses.size.coerceAtLeast(1), InetAddress.getByName("127.0.0.1"))
        val worker = thread(start = true) {
            responses.forEach { (code, body) ->
                server.accept().use { socket ->
                    val input = socket.getInputStream().bufferedReader(StandardCharsets.ISO_8859_1)
                    val (method, path) = input.readLine().split(' ')
                    paths += path
                    val headers = generateSequence { input.readLine().takeUnless { it.isNullOrEmpty() } }
                        .map { it.substringBefore(':').lowercase() to it.substringAfter(':').trim() }.toMap()
                    val length = headers["content-length"]?.toInt() ?: 0
                    val chars = CharArray(length)
                    var offset = 0
                    while (offset < length) {
                        val read = input.read(chars, offset, length - offset)
                        check(read >= 0)
                        offset += read
                    }
                    writes?.add(method to String(chars))
                    val bytes = body.toByteArray()
                    socket.getOutputStream().apply {
                        write("HTTP/1.1 $code Test\r\nContent-Type: application/json\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n".toByteArray())
                        write(bytes)
                        flush()
                    }
                }
            }
        }
        previousBase = Net.apiProxy
        Api.cacheDir = Files.createTempDirectory("actions-api-test").toFile().apply { deleteOnExit() }
        Net.apiProxy = "http://127.0.0.1:${server.localPort}"
        try {
            block()
        } finally {
            server.close()
            worker.join(5_000)
            Net.apiProxy = previousBase
        }
        paths
    }

    private fun variablePage(page: Int, count: Int) = buildJsonObject {
        put("total_count", 31)
        putJsonArray("variables") {
            repeat(count) { index ->
                add(buildJsonObject {
                    put("name", "V${(page - 1) * 30 + index}")
                    put("value", "")
                    put("created_at", "c")
                    put("updated_at", "u")
                })
            }
        }
    }.toString()

    private fun secretPage(page: Int, count: Int, total: Int = count) = buildJsonObject {
        put("total_count", total)
        putJsonArray("secrets") {
            repeat(count) { index ->
                add(buildJsonObject { put("name", "S${(page - 1) * 100 + index}") })
            }
        }
    }.toString()

    @Test fun streamingReadsRespectEmptyAndPendingResponsesAndUploadReturnsServerErrors() {
        val paths = serve(listOf(204 to "", 202 to "", 200 to "contents", 503 to "unavailable")) {
            assertNull(Api.streamJson("/empty") { error("empty response") })
            val failure = runCatching { Api.streamJson("/pending") { error("pending response") } }.exceptionOrNull()
            assertEquals(202, (failure as ApiException).code)
            assertEquals("contents", Api.streamJson("/file") { it.bufferedReader().readText() })
            val upload = Api.uploadRaw("/upload", "text/plain", 3, { "abc".byteInputStream() })
            assertEquals(503, upload.code)
            assertEquals("unavailable", upload.body)
        }
        assertEquals(listOf("/empty", "/pending", "/file", "/upload"), paths)
    }

    @Test fun listQueriesRetryOnceButMutationsAreNotReplayedAndLargeBodiesAreRejected() {
        val login = Session.login
        val token = Session.token
        val tokenField = Session::class.java.getDeclaredField("token").apply { isAccessible = true }
        val catalog = """{"data":{"viewer":{"login":"octo"},"user":{"lists":{"nodes":[],"pageInfo":{"hasNextPage":false},"totalCount":0}}}}"""
        try {
            Session.login = "octo"
            tokenField.set(null, "local-test")
            val account = checkNotNull(StarListAccount.current())
            val paths = serve(listOf(503 to "", 200 to catalog, 503 to "", 200 to "x".repeat(4 * 1024 * 1024 + 1))) {
                assertTrue(UserLists.lists(account, "octo").isEmpty())
                val write = runCatching { UserLists.create(account, "List", "", false) }.exceptionOrNull()
                assertEquals(503, (write as ApiException).code)
                val large = runCatching { UserLists.lists(account, "octo") }.exceptionOrNull()
                assertTrue(large is IllegalArgumentException)
                assertEquals("GitHub 列表数据过多，无法全部加载", large?.message)
            }
            assertEquals(List(4) { "/graphql" }, paths)
        } finally {
            tokenField.set(null, token)
            Session.login = login
        }
    }

    @Test fun failedSecondSecretPageIsNotPresentedAsTheWholeList() {
        // 第二页失败时若吞掉异常，界面会显示一份「好像只有 100 条」的密钥列表，用户会以为其余密钥丢了。
        val paths = serve(listOf(200 to secretPage(1, 100, total = 150), 500 to """{"message":"server exploded"}""")) {
            try {
                GitHub.actionSecrets("octo", "hello", force = true)
                fail("a failed page must surface instead of returning a partial list")
            } catch (e: ApiException) {
                assertEquals(500, e.code)
            }
        }
        assertEquals(
            listOf(
                "/repos/octo/hello/actions/secrets?per_page=100&page=1",
                "/repos/octo/hello/actions/secrets?per_page=100&page=2",
            ),
            paths,
        )
    }

    @Test fun malformedSecretListIsNotShownAsAnEmptyList() {
        val paths = serve(listOf(200 to """{"total_count":2,"secrets":"not-a-list"}""")) {
            try {
                GitHub.actionSecrets("octo", "hello", force = true)
                fail("a malformed list must not be reported as an empty secret list")
            } catch (_: SerializationException) {
                // 解码失败必须抛出去；当成空列表会让「仓库里其实有密钥」显示成没有。
            }
        }
        assertEquals(listOf("/repos/octo/hello/actions/secrets?per_page=100&page=1"), paths)
    }

    @Test fun secretPagingStopsOnAShortPageEvenIfTotalCountClaimsMore() {
        // 服务端 total_count 与实际返回不一致时，短页必须终止翻页，否则会多请求一页并卡在错误上。
        val paths = serve(listOf(200 to secretPage(1, 100, total = 150), 200 to secretPage(2, 3, total = 150))) {
            val secrets = GitHub.actionSecrets("octo", "hello", force = true)
            assertEquals(103, secrets.size)
            assertEquals("S102", secrets.last().name)
        }
        assertEquals(2, paths.size)
    }

    @Test fun variablesReadEveryThirtyItemPage() {
        val paths = serve(listOf(200 to variablePage(1, 30), 200 to variablePage(2, 1))) {
            val values = GitHub.actionVariables("octo", "hello", force = true)
            assertEquals(31, values.size)
            assertEquals("V30", values.last().name)
        }
        assertEquals(listOf("/repos/octo/hello/actions/variables?per_page=30&page=1", "/repos/octo/hello/actions/variables?per_page=30&page=2"), paths)
    }

    @Test fun workflowPolicyConflictIsNotSuccess() {
        val paths = serve(listOf(409 to """{"message":"blocked by organization"}""")) {
            try {
                GitHub.updateActionWorkflowPermissions("octo", "hello", "write", true)
                fail("409 must be surfaced")
            } catch (e: ApiException) {
                assertEquals(409, e.code)
                assertTrue(e.message.contains("blocked by organization"))
            }
        }
        assertEquals(listOf("/repos/octo/hello/actions/permissions/workflow"), paths)
    }

    @Test fun deleteByKeyParsesReturnedCacheListAndDoesNotRetryParseFailure() {
        val paths = serve(listOf(200 to "not-json")) {
            assertNull(GitHub.deleteActionCaches("octo", "hello", "npm", null))
        }
        assertEquals(1, paths.size)
        assertEquals("/repos/octo/hello/actions/caches?key=npm", paths.single())
    }

    @Test fun variableCreateUsesSubmittedValuesWhenSuccessfulResponseCannotBeDecoded() {
        val paths = serve(listOf(201 to "not-json")) {
            val created = GitHub.createActionVariable("octo", "hello", "EMPTY_VALUE", "")
            assertEquals(ActionVariable("EMPTY_VALUE", ""), created)
        }
        assertEquals(listOf("/repos/octo/hello/actions/variables"), paths)
    }

    @Test fun variableUpdateAcceptsNoContent() {
        val paths = serve(listOf(204 to "")) {
            GitHub.updateActionVariable("octo", "hello", "OLD", name = "NEW", value = null)
        }
        assertEquals(listOf("/repos/octo/hello/actions/variables/OLD"), paths)
    }
}
