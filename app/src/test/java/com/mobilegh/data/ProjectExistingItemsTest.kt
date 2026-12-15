package com.mobilegh.data

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProjectExistingItemsTest {
    private fun json(text: String) = Json.parseToJsonElement(text).jsonObject

    @Test fun acceptsIssueAndPullLinksAndScopedNumbers() {
        val expected = ProjectItemRef("octo", "app.mobile", 42)
        assertEquals(expected, parseProjectItemRef(" https://github.com/octo/app.mobile/issues/42?x=1#issuecomment-83 "))
        assertEquals(expected, parseProjectItemRef("github.com/octo/app.mobile/pull/42/files"))
        assertEquals(expected, parseProjectItemRef("https://github.com/octo/app.mobile/pull/42"))
        assertEquals(expected, parseProjectItemRef("octo/app.mobile#42", "other/repo"))
        assertEquals(expected, parseProjectItemRef(" #42 ", " octo/app.mobile "))
        assertEquals(expected, parseProjectItemRef("42", "octo/app.mobile"))
        assertEquals("octo/app.mobile#42", expected.reference)
    }

    @Test fun rejectsUnknownReposInvalidNumbersAndUnrelatedLinks() {
        listOf(
            "", "#42", "42", "octo/app#0", "octo/app#-1", "octo/app#2147483648", "octo/..#1",
            "https://example.org/octo/app/issues/1", "https://github.com/octo/app/discussions/1",
            "https://github.com/octo/app/issues/0", "https://github.com/octo/app/pull/-1",
        ).forEach { assertNull(it, parseProjectItemRef(it)) }
        assertNull(parseProjectItemRef("23", "octo"))
    }

    @Test fun resolvesRepositoryContentThenAddsByNodeIdAndReadsProjectFields() = runBlocking {
        var calls = 0
        val client = ProjectsClient { query, variables ->
            when (++calls) {
                1 -> {
                    assertTrue(query.contains("issueOrPullRequest"))
                    assertEquals(mapOf("owner" to "octo", "name" to "app", "number" to 42), variables)
                    json("""{"data":{"repository":{"issueOrPullRequest":{"id":"PR_42"}}}}""")
                }
                2 -> {
                    assertTrue(query.contains("addProjectV2ItemById"))
                    assertEquals(json("""{"projectId":"P","contentId":"PR_42"}"""), variables["input"])
                    json("""{"data":{"addProjectV2ItemById":{"item":{
                        "id":"PVTI_1","type":"PULL_REQUEST","isArchived":false,
                        "content":{"title":"Fix","number":42,"repository":{"nameWithOwner":"octo/app"},"prState":"OPEN"},
                        "fieldValues":{"nodes":[{"__typename":"ProjectV2ItemFieldSingleSelectValue",
                        "name":"Todo","optionId":"A","field":{"id":"F","name":"Status","dataType":"SINGLE_SELECT"}}]}
                    }}}}""")
                }
                else -> error("Unexpected request")
            }
        }
        val contentId = client.resolveContentId(ProjectItemRef("octo", "app", 42))
        val item = client.addExisting("P", contentId)
        assertEquals(2, calls)
        assertEquals("PVTI_1", item.id)
        assertEquals(ProjectItemType.PullRequest, item.type)
        assertEquals("octo/app#42", item.reference)
        assertEquals("A", item.value("F")?.optionId)
        assertEquals(listOf(item), applyProjectEdits(listOf(item), emptyMap(), listOf(item)))
    }

    @Test fun inaccessibleContentStopsBeforeMutation() = runBlocking {
        val client = ProjectsClient { query, _ ->
            assertFalse(query.contains("mutation"))
            json("""{"data":{"repository":{"issueOrPullRequest":null}},"errors":[{"type":"NOT_FOUND"}]}""")
        }
        val failure = runCatching {
            client.addExisting("P", client.resolveContentId(ProjectItemRef("octo", "app", 12)))
        }.exceptionOrNull()
        assertEquals(404, (failure as ApiException).code)
    }

    @Test fun addRequiresWriteScopeAndConfirmedItem() = runBlocking {
        val denied = ProjectsClient { _, _ -> json("""{"errors":[{"type":"INSUFFICIENT_SCOPES"}]}""") }
        val missing = ProjectsClient { _, _ -> json("""{"data":{"addProjectV2ItemById":{"item":null}}}""") }
        assertEquals(ProjectErrors.WRITE_SCOPE_MESSAGE, runCatching { denied.addExisting("P", "I") }.exceptionOrNull()?.message)
        assertTrue(runCatching { missing.addExisting("P", "I") }.exceptionOrNull() is ApiException)
    }

    @Test fun removeTargetsOnlyProjectItemAndRequiresMatchingId() = runBlocking {
        val client = ProjectsClient { query, variables ->
            assertTrue(query.contains("deleteProjectV2Item"))
            assertFalse(query.contains("deleteIssue"))
            assertFalse(query.contains("deletePullRequest"))
            assertEquals(json("""{"projectId":"P","itemId":"PVTI_1"}"""), variables["input"])
            json("""{"data":{"deleteProjectV2Item":{"deletedItemId":"PVTI_2"}}}""")
        }
        assertTrue(runCatching { client.delete("P", "PVTI_1") }.exceptionOrNull() is ApiException)
    }
}
