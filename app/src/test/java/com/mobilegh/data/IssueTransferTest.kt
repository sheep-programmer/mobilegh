package com.mobilegh.data

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.*
import org.junit.Test

class IssueTransferTest {
    private val repositories = """{
        "source":{"id":"src","nameWithOwner":"octo/old","visibility":"PRIVATE","viewerPermission":"WRITE",
            "isArchived":false,"isDisabled":false,"hasIssuesEnabled":true,"issue":{"id":"issue7","state":"OPEN"}},
        "target":{"id":"dst","nameWithOwner":"octo/new","visibility":"PRIVATE","viewerPermission":"TRIAGE",
            "isArchived":false,"isDisabled":false,"hasIssuesEnabled":true}
    }"""
    private val receipt = """{"transferIssue":{"issue":{"number":25,"repository":{"id":"dst","nameWithOwner":"octo/new"}}}}"""
    private var writes = 0

    private fun transfer(lookup: String = repositories, result: String = receipt, current: () -> Boolean = { true }) = runBlocking {
        IssueTransfer.transfer("octo", "old", 7, "issue7", "octo/new", current) { query, variables ->
            if (query.startsWith("query")) {
                assertEquals(mapOf("owner" to "octo", "source" to "old", "number" to 7, "target" to "new"), variables)
                Json.parseToJsonElement(lookup).jsonObject
            } else {
                writes++
                assertEquals(mapOf("issue" to "issue7", "target" to "dst"), variables)
                Json.parseToJsonElement(result).jsonObject
            }
        }
    }

    @Test fun targetMustBeAnotherRepositoryOwnedByTheSameAccount() {
        for (target in listOf("old", "OCTO/Old", "other/new", "octo/a/b", "..", "", "a?b", "octo/")) {
            assertNull(target, IssueTransfer.targetName("octo", "old", target))
        }
        assertEquals("new", IssueTransfer.targetName("octo", "old", " Octo/new "))
    }

    @Test fun opensTheNewNumberOnlyAfterGithubConfirmsTheRepository() {
        assertEquals(IssueDestination("octo", "new", 25), transfer())
        assertEquals(1, writes)
        assertThrows(IllegalStateException::class.java) { transfer(result = receipt.replace("dst", "wrong")) }
        assertThrows(IllegalStateException::class.java) { transfer(result = receipt.replace("25", "0")) }
    }

    @Test fun rejectsMorePublicTargetsMissingIssuesAndStalePermissionsBeforeWriting() {
        for (lookup in listOf(
            repositories.replace("new\",\"visibility\":\"PRIVATE", "new\",\"visibility\":\"PUBLIC"),
            repositories.replace("issue7", "issue8"), repositories.replace("\"issue\"", "\"pullRequest\""),
            repositories.replace("OPEN", "CLOSED"), repositories.replace("TRIAGE", "READ"),
            repositories.replace("octo/new", "other/new"), repositories.replace("false", "true"),
            repositories.replace("PRIVATE", "UNKNOWN"), repositories.replace("dst", "src"),
        )) assertThrows(IllegalStateException::class.java) { transfer(lookup) }
        var calls = 0
        assertThrows(IllegalStateException::class.java) { transfer { ++calls == 1 } }
        assertEquals(0, writes)
    }
}
