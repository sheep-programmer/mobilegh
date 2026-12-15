package com.mobilegh.data

import kotlinx.coroutines.runBlocking
import okhttp3.Headers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class CodespacesTest {
    private val repo = "octo/mobile"
    private val space = Codespace(17, "blue-sky-17", User(login = "octo"), Repo(fullName = repo), "Available")
    private val record = """{
        "id":17,"name":"blue-sky-17","display_name":"Work","owner":{"login":"Octo"},
        "repository":{"full_name":"octo/mobile"},"state":"Available","pending_operation":null,
        "git_status":{"ref":"feature/ui","has_uncommitted_changes":true,"has_unpushed_changes":false},
        "machine":{"name":"large","display_name":"4 cores"},"billable_owner":{"login":"team"},
        "idle_timeout_minutes":30,"retention_expires_at":"2026-12-21T00:00:00Z"
    }"""

    private fun response(code: Int, body: String = "") = Resp(code, body, Headers.headersOf())
    private fun page(total: Int, vararg items: String) =
        response(200, """{"total_count":$total,"codespaces":[${items.joinToString(",")}]}""")

    @Test fun readsAllPagesAndDeduplicatesOverlappingResults() = runBlocking {
        val paths = mutableListOf<String>()
        val client = CodespacesClient("octo", { true }) { method, path, body ->
            assertEquals("GET", method)
            assertEquals(null, body)
            paths += path
            if (paths.size == 1) page(2, record) else page(2, record, record.replace("17", "18"))
        }
        val result = client.list()
        assertEquals(listOf(17L, 18L), result.map { it.id })
        assertEquals(listOf("/user/codespaces?per_page=100&page=1", "/user/codespaces?per_page=100&page=2"), paths)
        assertEquals("Work", result.first().title)
        assertFalse(result.first().pendingOperation)
        assertTrue(result.first().gitStatus?.atRisk == true)
        assertEquals("team", result.first().billableOwner?.login)
        assertEquals(30, result.first().idleTimeoutMinutes)
        assertEquals("4 cores", result.first().machine?.displayName)
        assertEquals("2026-12-21T00:00:00Z", result.first().retentionExpiresAt)
    }

    @Test fun repeatedPagesAndMissingRowsCannotLoopOrLookComplete() {
        for (batch in listOf(page(2, record), page(2))) {
            var requests = 0
            val client = CodespacesClient("octo", { true }) { _, _, _ ->
                check(++requests <= 2)
                batch
            }
            assertThrows(IllegalStateException::class.java) { runBlocking { client.list() } }
            assertEquals(if (batch.body.contains("blue-sky")) 2 else 1, requests)
        }
    }

    @Test fun repositoryListAndLocalFilterRespectOwnerAndBranch() = runBlocking {
        val client = CodespacesClient("octo", { true }) { _, path, _ ->
            assertEquals("/repos/octo/mobile/codespaces?per_page=100&page=1", path)
            page(1, record)
        }
        val result = client.list(repo)
        assertEquals(result, filterCodespaces(result, " OCTO/Mobile  ui "))
        assertEquals(result, filterCodespaces(result, "work sky"))
        assertTrue(filterCodespaces(result, "other/mobile").isEmpty())
    }

    @Test fun refusesForeignWorkspacesAndChangedDetailIdentity() {
        for (wrong in listOf(record.replace("Octo", "elsewhere"), record.replace(repo, "elsewhere/mobile"))) {
            val client = CodespacesClient("octo", { true }) { _, _, _ -> page(1, wrong) }
            assertThrows(IllegalStateException::class.java) { runBlocking { client.list(repo) } }
        }
        for (wrong in listOf(record.replace(":17,", ":18,"), record.replace(space.name, "another"))) {
            val client = CodespacesClient("octo", { true }) { _, _, _ -> response(200, wrong) }
            assertThrows(IllegalStateException::class.java) { runBlocking { client.detail(space) } }
        }
    }

    @Test fun detailFetchesCurrentStateByUniqueName() = runBlocking {
        val client = CodespacesClient("octo", { true }) { method, path, _ ->
            assertEquals("GET", method)
            assertEquals("/user/codespaces/blue-sky-17", path)
            response(200, record.replace("Available", "Shutdown"))
        }
        val fresh = client.detail(space)
        assertTrue(fresh.allows(CodespaceAction.Start))
        assertFalse(fresh.allows(CodespaceAction.Stop))
        assertEquals("feature/ui", fresh.gitStatus?.ref)
        assertTrue(CodespaceGitStatus(ahead = 1).atRisk)
        assertTrue(CodespaceGitStatus(hasUnpushedChanges = true).atRisk)
    }

    @Test fun createSendsBranchUnescapedAndAcceptsQueuedOrCreatedWithoutParsing() = runBlocking {
        for (code in listOf(201, 202)) {
            var requests = 0
            val client = CodespacesClient("octo", { true }) { method, path, body ->
                requests++
                assertEquals("POST", method)
                assertEquals("/repos/octo/mobile/codespaces", path)
                assertEquals("feature/测试+ui", body.str("ref"))
                assertEquals(true, body?.bool("multi_repo_permissions_opt_out"))
                response(code)
            }
            client.create(repo, "feature/测试+ui")
            assertEquals(1, requests)
        }
    }

    @Test fun startStopAndAsynchronousDeleteUseUserEndpoints() = runBlocking {
        val sent = mutableListOf<String>()
        val client = CodespacesClient("octo", { true }) { method, path, body ->
            if (method == "GET") {
                val state = if (sent.isEmpty()) "Shutdown" else "Available"
                return@CodespacesClient response(200, record.replace("Available", state))
            }
            sent += "$method $path"
            assertEquals(null, body)
            response(if (method == "DELETE") 202 else 200)
        }
        client.change(space.copy(state = "Shutdown"), CodespaceAction.Start)
        client.change(space, CodespaceAction.Stop)
        client.change(space.copy(gitStatus = CodespaceGitStatus("feature/ui", true, false)), CodespaceAction.Delete)
        assertEquals(listOf("POST /user/codespaces/blue-sky-17/start", "POST /user/codespaces/blue-sky-17/stop",
            "DELETE /user/codespaces/blue-sky-17"), sent)
    }

    @Test fun uncommittedChangesAfterOpeningDetailsBlockDeletion() {
        val client = CodespacesClient("octo", { true }) { method, _, _ ->
            assertEquals("GET", method)
            response(200, record)
        }
        assertThrows(IllegalStateException::class.java) { runBlocking { client.change(space, CodespaceAction.Delete) } }
    }

    @Test fun invalidPathsAndInvalidTransitionsNeverReachTransport() {
        val client = CodespacesClient("octo", { true }) { _, _, _ -> throw AssertionError("unexpected request") }
        for (bad in listOf("../repo", "/repo", "octo/repo?spoof", "octo/repo/extra", "octo/%2e%2e")) {
            assertThrows(IllegalArgumentException::class.java) { runBlocking { client.list(bad) } }
            assertThrows(IllegalArgumentException::class.java) { runBlocking { client.create(bad, "main") } }
        }
        for (bad in listOf("", "HEAD", "../main", "refs/tags/main", "with spaces")) {
            assertThrows(IllegalArgumentException::class.java) { runBlocking { client.create(repo, bad) } }
        }
        for (bad in listOf("../other", "space/start", "space?query", "%2F", "")) {
            assertThrows(IllegalStateException::class.java) {
                runBlocking { client.change(space.copy(name = bad), CodespaceAction.Delete) }
            }
        }
        assertThrows(IllegalStateException::class.java) { runBlocking { client.change(space, CodespaceAction.Start) } }
        assertThrows(IllegalStateException::class.java) {
            runBlocking { client.change(space.copy(pendingOperation = true), CodespaceAction.Stop) }
        }
        assertTrue(space.copy(state = "Starting").transitioning)
        assertFalse(space.copy(state = "Deleted").allows(CodespaceAction.Delete))
    }

    @Test fun guardsAccountBeforeRequestsAndDiscardsLateResponses() {
        var active = false
        var calls = 0
        val client = CodespacesClient("octo", { active }) { method, _, _ ->
            calls++
            active = false
            if (method == "GET") page(1, record) else response(202)
        }
        assertThrows(IllegalStateException::class.java) { runBlocking { client.create(repo, "main") } }
        assertThrows(IllegalStateException::class.java) { runBlocking { client.change(space, CodespaceAction.Delete) } }
        assertThrows(IllegalStateException::class.java) { runBlocking { client.list() } }
        assertEquals(0, calls)
        active = true
        assertThrows(IllegalStateException::class.java) { runBlocking { client.list() } }
        active = true
        assertThrows(IllegalStateException::class.java) { runBlocking { client.change(space, CodespaceAction.Delete) } }
        assertEquals(2, calls)
    }

    @Test fun failuresPreserveStatusAndNeverResubmit() {
        for (code in listOf(401, 402, 403, 404, 409, 422, 429, 503)) {
            var requests = 0
            val client = CodespacesClient("octo", { true }) { _, _, _ ->
                requests++
                response(code, """{"message":"denied"}""")
            }
            val error = assertThrows(ApiException::class.java) { runBlocking { client.create(repo, "main") } }
            assertEquals(code, error.code)
            if (code == 403) assertTrue(error.message.contains("codespace"))
            assertEquals(1, requests)
        }
    }
}
