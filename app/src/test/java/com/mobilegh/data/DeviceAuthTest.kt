package com.mobilegh.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.*
import org.junit.Test

class DeviceAuthTest {
    @Test fun codespacesIsOptionalAndDoesNotRequestEnterpriseAdministration() {
        assertEquals(DeviceAuth.SCOPES, DeviceAuth.requestedScopes(false))
        assertEquals(DeviceAuth.REQUIRED_SCOPES + "codespace", DeviceAuth.requestedScopes(true).split(' '))
        assertFalse("codespace" in DeviceAuth.REQUIRED_SCOPES)
    }

    private fun decode(text: String) = DeviceAuth.decodePoll(Json.parseToJsonElement(text).jsonObject)
    @Test fun deviceFlowHandlesPendingBackoffAndCompletion() {
        assertEquals(DevicePoll.Pending, decode("""{"error":"authorization_pending"}"""))
        assertEquals(DevicePoll.SlowDown(10), decode("""{"error":"slow_down","interval":10}"""))
        assertEquals(DevicePoll.SlowDown(null), decode("""{"error":"slow_down"}"""))
        assertEquals(DevicePoll.Authorized("test-only-token"), decode("""{"access_token":"test-only-token","token_type":"bearer"}"""))
    }
    @Test fun capturesRotatingCredentialsOnlyWhenGitHubReturnsThem() {
        assertEquals(DevicePoll.Authorized("test-access", "test-refresh", 28800),
            decode("""{"access_token":"test-access","refresh_token":"test-refresh","expires_in":28800}"""))
        assertEquals(DevicePoll.Authorized("test-access"), decode("""{"access_token":"test-access","expires_in":-1}"""))
    }
    @Test fun terminalErrorsNeverCountAsAuthorization() {
        assertTrue(decode("""{"error":"expired_token"}""") is DevicePoll.Failed)
        assertTrue(decode("""{"error":"access_denied"}""") is DevicePoll.Failed)
        assertTrue(decode("""{"error":"device_flow_disabled"}""") is DevicePoll.Failed)
        assertTrue(decode("""{"access_token":"","error":"unknown"}""") is DevicePoll.Failed)
        assertTrue(decode("{}") is DevicePoll.Failed)
    }
    @Test fun shortAuthorizationDeadlinesAreNeverExtendedLocally() {
        val data = Json.parseToJsonElement("""{"device_code":"device-test","user_code":"ABCD-EFGH","verification_uri":"https://github.com/login/device","expires_in":5,"interval":5}""").jsonObject
        assertEquals(5, DeviceAuth.decodeAuthorization(data).expiresIn)
    }
    @Test fun invalidAuthorizationLifetimeAndUnknownUrlsAreRejected() {
        for (expires in listOf("0", "-1", "null")) {
            val data = Json.parseToJsonElement("""{"device_code":"device-test","user_code":"ABCD-EFGH","verification_uri":"https://github.com/login/device","expires_in":$expires}""").jsonObject
            assertThrows(IllegalStateException::class.java) { DeviceAuth.decodeAuthorization(data) }
        }
        val data = Json.parseToJsonElement("""{"device_code":"device-test","user_code":"ABCD-EFGH","verification_uri":"https://example.com/login","expires_in":900}""").jsonObject
        assertThrows(IllegalArgumentException::class.java) { DeviceAuth.decodeAuthorization(data) }
    }
    @Test fun requiredScopesCoverEveryFeatureTheAppUses() {
        assertEquals(listOf("repo", "read:org", "notifications", "user", "gist", "workflow", "project", "delete_repo"), DeviceAuth.REQUIRED_SCOPES)
        // 每个必需权限都要能向用户解释影响什么功能
        DeviceAuth.REQUIRED_SCOPES.forEach { assertNotEquals(it, DeviceAuth.scopeFeature(it)) }
    }
    @Test fun scopeHeaderParsingToleratesWhitespaceAndEmptyEntries() {
        assertEquals(setOf("repo", "user"), DeviceAuth.parseScopes("repo, user"))
        assertEquals(setOf("repo"), DeviceAuth.parseScopes("repo,, ,"))
        assertNull(DeviceAuth.parseScopes(null))
        // 细粒度 PAT 不返回该头；空字符串同样视为无法获知
        assertTrue(DeviceAuth.parseScopes("").isNullOrEmpty())
    }
    @Test fun missingScopesOnlyReportedWhenGrantedSetIsKnown() {
        assertEquals(emptyList<String>(), DeviceAuth.missingScopes(null))
        assertEquals(emptyList<String>(), DeviceAuth.missingScopes(DeviceAuth.REQUIRED_SCOPES.toSet()))
        assertEquals(listOf("project", "delete_repo"), DeviceAuth.missingScopes(setOf("repo", "read:org", "notifications", "user", "gist", "workflow")))
        // 官方移动端 OAuth 不支持 project，不报 project 缺失
        assertEquals(listOf("delete_repo"), DeviceAuth.missingScopes(setOf("repo", "read:org", "notifications", "user", "gist", "workflow"), ApprovalOAuthProtocol.CLIENT_ID))
        // 授权里多出无关权限不影响判断
        assertEquals(listOf("delete_repo"), DeviceAuth.missingScopes(DeviceAuth.REQUIRED_SCOPES.toSet() - "delete_repo" + "admin:org"))
    }
    @Test fun insufficientScopeErrorsBecomeReadableGuidance() {
        // GitHub GraphQL INSUFFICIENT_SCOPES 的原文（列表功能需要 user scope，旧授权没有）
        val raw = "Your token has not been granted the required scopes to execute this query. " +
            "The 'createUserList' field requires one of the following scopes: ['user'], " +
            "but your token has only been granted the: ['gist', 'read:org', 'repo', 'workflow'] scopes."
        val friendly = DeviceAuth.insufficientScopes(raw)
        assertNotNull(friendly)
        assertTrue(friendly!!, friendly.contains("user"))
        assertTrue(friendly, friendly.contains(DeviceAuth.scopeFeature("user")))
        assertTrue(friendly, friendly.contains("重新登录"))
        assertFalse(friendly.contains("Your token"))
    }
    @Test fun unrelatedErrorsAreNotRewrittenAsScopeProblems() {
        assertNull(DeviceAuth.insufficientScopes(null))
        assertNull(DeviceAuth.insufficientScopes(""))
        assertNull(DeviceAuth.insufficientScopes("Could not resolve to a UserList with the id of 123."))
        assertNull(DeviceAuth.insufficientScopes("API 调用次数已达上限"))
    }
}
