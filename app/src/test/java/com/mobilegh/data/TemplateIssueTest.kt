package com.mobilegh.data

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.*
import org.junit.Test

class TemplateIssueTest {
    private fun response(raw: String) = Api.plain.parseToJsonElement(raw).jsonObject

    @Test fun templateNameIsSentWithoutAnyManualMetadata() = runBlocking {
        val result = createTemplateIssue("repo", "问题反馈 / Bug 报告", "title", "body") { query, vars ->
            assertTrue(query.contains("CreateIssueInput!"))
            val input = vars["input"] as JsonObject
            assertEquals(setOf("repositoryId", "title", "body", "issueTemplate"), input.keys)
            assertEquals("问题反馈 / Bug 报告", input.str("issueTemplate"))
            assertEquals("repo", input.str("repositoryId"))
            response("""{"data":{"createIssue":{"issue":{"id":"I_1","databaseId":7286838096,"number":43,
                "author":{"login":"bob"},"labels":{"nodes":[{"name":"bug","color":"abcdef"}]},
                "assignees":{"nodes":[{"login":"alice"}]}}}},"errors":[{"message":"optional field"}]}""")
        }
        assertEquals(7286838096L, result?.id)
        assertEquals(43, result?.number)
        assertEquals("I_1", result?.nodeId)
        assertEquals("bug", result?.labels?.single()?.name)
        assertEquals("alice", result?.assignees?.single()?.login)
        assertEquals("bob", result?.user?.login)
    }

    @Test fun errorDoesNotCreateAgainAndMissingNumberStillAcknowledgesCreation() = runBlocking {
        var calls = 0
        val failure = runCatching {
            createTemplateIssue("r", "Bug", "title", "") { _, _ ->
                calls++
                response("""{"data":{"createIssue":null},"errors":[{"message":"Denied"}]}""")
            }
        }.exceptionOrNull()
        assertTrue(failure is ApiException)
        assertEquals(1, calls)
        assertNull(createTemplateIssue("r", "Bug", "title", "") { _, _ ->
            response("""{"data":{"createIssue":{"issue":{"id":"I_1"}}}}""")
        })
    }
}
