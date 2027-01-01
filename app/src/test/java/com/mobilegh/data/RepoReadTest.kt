package com.mobilegh.data

import com.mobilegh.i18n.tr
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.jsonObject
import okhttp3.Headers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class RepoReadTest {
    private fun response(code: Int, body: String = "") = Resp(code, body, Headers.Builder().build())

    @Test fun wikiShortcutRequiresAnActualHomeAndDoesNotCacheNetworkErrorsAsMissing() {
        assertTrue(wikiHomeExists(response(206, "# Guide")))
        assertTrue(wikiHomeExists(response(200, "Welcome")))
        assertFalse(wikiHomeExists(response(200, " \n")))
        assertFalse(wikiHomeExists(response(404)))
        assertFalse(wikiHomeExists(Resp(416, "", Headers.Builder().add("Content-Range", "bytes */0").build())))
        for (code in listOf(401, 403, 429, 500)) {
            val error = runCatching { wikiHomeExists(response(code)) }.exceptionOrNull()
            assertEquals(code, (error as ApiException).code)
        }
    }

    @Test fun emptyAdminWikiDoesNotSuggestTheOwnerLacksAccess() = runTest {
        val failure = runCatching {
            loadWikiContent(
                { throw ApiException(404, "missing") },
                { Api.json.parseToJsonElement("""{"has_wiki":true,"permissions":{"admin":true}}""").jsonObject },
                { error("Unexpected render") },
                home = true,
            )
        }.exceptionOrNull()
        assertEquals(tr("此仓库暂无 Wiki 首页"), failure?.message)
    }

    @Test fun wikiReadsAndRendersWithoutDependingOnRepositoryMetadata() = runTest {
        val html = loadWikiContent({ "Guide" }, { error("Unexpected metadata lookup") }, { "<p>$it</p>" })
        assertEquals("<p>Guide</p>", html)
        val empty = loadWikiContent({ " \n" }, { error("Unexpected metadata lookup") }, { error("Unexpected render") })
        assertEquals("", empty)
    }

    @Test fun wikiOnlyReportsDisabledForAnExplicitBooleanAfterPageNotFound() = runTest {
        val uncertain = tr("找不到这个 Wiki 页面")
        suspend fun missing(metadata: String): ApiException {
            val result = runCatching {
                loadWikiContent(
                    { throw ApiException(404, "Missing page") },
                    { Api.json.parseToJsonElement(metadata).jsonObject },
                    { error("Unexpected render") },
                )
            }
            return result.exceptionOrNull() as ApiException
        }
        assertEquals(tr("此仓库未启用 Wiki"), missing("""{"has_wiki":false}""").message)
        listOf("{}", """{"has_wiki":true}""", """{"has_wiki":null}""", """{"has_wiki":"false"}""").forEach { metadata ->
            val failure = missing(metadata)
            assertEquals(404, failure.code)
            assertEquals(uncertain, failure.message)
        }
    }

    @Test fun wikiMetadataFailureDoesNotReplacePageEvidenceOrSwallowCancellation() = runTest {
        suspend fun lookupFailure(cause: Exception) = runCatching {
            loadWikiContent({ throw ApiException(404, "Missing page") }, { throw cause }, { it })
        }.exceptionOrNull()
        val failure = lookupFailure(ApiException(403, "Denied on repository")) as ApiException
        assertEquals(404, failure.code)
        assertEquals(tr("找不到这个 Wiki 页面"), failure.message)
        val cancelled = CancellationException("Cancelled")
        assertSame(cancelled, lookupFailure(cancelled))
    }

    @Test fun wikiPreservesRealFailuresEvenWhenMessagesMentionNotFound() = runTest {
        listOf(-1, 401, 403, 429, 503).forEach { code ->
            val cause = ApiException(code, "Not Found 404")
            val failure = runCatching {
                loadWikiContent({ throw cause }, { error("Unexpected metadata lookup") }, { it })
            }.exceptionOrNull()
            assertSame(cause, failure)
        }
        val rendering = ApiException(404, "Markdown service")
        val failure = runCatching {
            loadWikiContent({ "Page" }, { error("Unexpected metadata lookup") }, { throw rendering })
        }.exceptionOrNull()
        assertSame(rendering, failure)
    }

    @Test fun onlyAnExplicitUnprotectedBranchResponseMeansNoClassicProtection() {
        assertTrue(response(404, """{"message":"Branch not protected"}""").unprotectedBranch())
        assertFalse(response(404, """{"message":"Not Found"}""").unprotectedBranch())
        assertFalse(response(403, """{"message":"Branch not protected"}""").unprotectedBranch())
        assertFalse(response(404, "Branch not protected").unprotectedBranch())
        assertEquals("/repos/octo/app/branches/release%2Fone%20two/protection", protectionPath("octo", "app", "release/one two"))
    }

    @Test fun absentRuleDetailsAreNotFalseOrZero() {
        val partial = Api.json.decodeFromString<BranchProtection>("""{"enforce_admins":{},"required_pull_request_reviews":{}}""")
        assertNull(partial.enforceAdmins?.enabled)
        assertNull(partial.requiredPullRequestReviews?.requiredApprovingReviewCount)
        assertNull(Api.json.decodeFromString<Ruleset>("""{"id":1}""").rules)
        assertEquals(emptyList<RulesetRule>(), Api.json.decodeFromString<Ruleset>("""{"rules":[]}""").rules)
    }

    @Test fun alertResponsesKeepDisabledMissingAnalysisAccessAndRateLimitsSeparate() {
        fun failure(code: Int, message: String) = runCatching {
            response(code, """{"message":"$message"}""").checkAlertResponse()
        }.exceptionOrNull() as ApiException
        assertEquals(tr("此仓库未启用该功能"), failure(403, "Dependabot alerts are disabled for this repository.").message)
        assertEquals(tr("仓库还没有代码扫描结果"), failure(404, "No analysis found").message)
        assertEquals(Api.friendly(404, null), failure(404, "Not Found").message)
        assertEquals(Api.friendly(403, "Not authorized"), failure(403, "Not authorized").message)
        assertEquals(Api.friendly(403, "Rate limit"), failure(403, "Rate limit").message)
        assertEquals("[]", response(200, "[]").checkAlertResponse().body)
    }

    @Test fun pendingActivityRetriesWithoutCachingAnEmptySuccess() = runTest {
        val refreshes = mutableListOf<Boolean>()
        val weeks = RepoInsights.activity("octo", "app", false) { path, refresh ->
            assertEquals("/repos/octo/app/stats/commit_activity", path)
            refreshes += refresh
            if (refreshes.size == 1) response(202) else response(200, """[{"total":4}]""")
        }
        assertEquals(listOf(false, true), refreshes)
        assertEquals(4, weeks.single().total)
        val pending = runCatching {
            RepoInsights.activity("octo", "app", false) { _, _ -> response(202) }
        }.exceptionOrNull() as ApiException
        assertEquals(202, pending.code)
    }

    @Test fun emptyActivityAndMissingDataDoNotMeanPendingOrWriteAccessRequired() = runTest {
        listOf(response(200, "[]"), response(204)).forEach { empty ->
            assertTrue(RepoInsights.activity("octo", "app", true) { _, _ -> empty }.isEmpty())
        }
        val missing = runCatching {
            RepoInsights.activity("octo", "app", false) { _, _ -> response(404) }
        }.exceptionOrNull() as ApiException
        assertEquals(404, missing.code)
        assertEquals(Api.friendly(404, null), missing.message)
    }

    @Test fun insightsDistinguishOversizedListsFromDeniedAccess() {
        assertTrue(response(403, """{"message":"The history or contributor list is too large"}""").contributorListTooLarge())
        assertFalse(response(403, """{"message":"Forbidden"}""").contributorListTooLarge())
        assertFalse(response(429, """{"message":"too large"}""").contributorListTooLarge())
    }

    @Test fun dailyLabelsTolerateMissingAndMalformedTimestamps() {
        assertEquals("02-28", RepoInsights.trafficDate("2026-02-28T00:00:00Z"))
        assertEquals(tr("未知"), RepoInsights.trafficDate("2026-02-30"))
        assertEquals(tr("未知"), RepoInsights.trafficDate(""))
    }
}
