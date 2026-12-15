package com.mobilegh.data

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import okhttp3.Headers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class OrgTeamsTest {
    private val team = OrgTeam("core", "Core", null, false)
    private val member = OrgTeamMember(User(login = "Alice"), OrgTeamRole.Member)
    private val directory = OrgTeamPage("Cat", null, true, listOf(team), 1, null)
    private val members = OrgTeamPage("Cat", team, true, listOf(member), 1, null)
    private val existing = """{"state":"active","role":"member"}"""
    private val teamFields = """"slug":"core","name":"Core","description":null,"privacy":"VISIBLE""""
    private val teams = """{"data":{"viewer":{"login":"me"},"organization":{"login":"Cat","viewerCanCreateTeams":true,
        "teams":{"nodes":[{$teamFields}],"totalCount":31,"pageInfo":{"hasNextPage":true,"endCursor":"next"}}}}}"""
    private val users = """{"data":{"viewer":{"login":"me"},"organization":{"login":"Cat","team":{$teamFields,
        "viewerCanAdminister":true,"members":{"totalCount":1,"pageInfo":{"hasNextPage":false,"endCursor":"end"},
        "edges":[{"role":"MAINTAINER","node":{"login":"Alice","avatarUrl":"image","name":"Alice Cat"}}]}}}}}"""

    private fun response(code: Int, body: String = "") = Resp(code, body, Headers.headersOf())

    private fun client(
        active: () -> Boolean = { true },
        graph: suspend (String, Map<String, Any?>) -> JsonObject = { _, _ -> throw AssertionError("Unexpected query") },
        rest: suspend (String, String, JsonObject?) -> Resp = { _, _, _ -> throw AssertionError("Unexpected REST request") },
    ) = OrgTeamsClient("Me", active, graph, rest)

    private fun read(body: String) = client(graph = { _, _ -> Json.parseToJsonElement(body).jsonObject })

    @Test fun directoryReturnsCursorAndRequiresExplicitPermission() = runBlocking {
        val api = client(graph = { query, variables ->
            assertTrue(query.contains("viewerCanCreateTeams"))
            assertEquals(mapOf("org" to "cat", "after" to "first"), variables)
            Json.parseToJsonElement(teams).jsonObject
        })
        val result = api.page("cat", null, "first")
        assertEquals(listOf(team), result.rows)
        assertTrue(result.writable)
        assertEquals(31, result.total)
        assertEquals("next", result.next)
        assertFalse(read(teams.replace("viewerCanCreateTeams", "unknown")).page("Cat", null, null).writable)
    }

    @Test fun memberPageUsesDirectRolesAndMakesChildMembersReadOnly() = runBlocking {
        val kinds = mutableListOf<Any?>()
        val api = client(graph = { query, variables ->
            assertTrue(query.contains("edges { role"))
            assertEquals("core", variables["slug"])
            assertEquals("previous", variables["after"])
            kinds += variables["kind"]
            Json.parseToJsonElement(users).jsonObject
        })
        val page = api.page("Cat", "core", "previous")
        assertTrue(page.writable)
        assertEquals(team, page.team)
        assertNull(page.next)
        val row = page.rows.single() as OrgTeamMember
        assertEquals(OrgTeamRole.Maintainer, row.role)
        assertEquals("Alice", row.user.login)
        assertEquals("image", row.user.avatarUrl)
        assertFalse(api.page("Cat", "core", "previous", inherited = true).writable)
        assertEquals(listOf("IMMEDIATE", "CHILD_TEAM"), kinds)
    }

    @Test fun rejectsStalledCursorsAndMismatchedIdentities() {
        assertThrows(IllegalStateException::class.java) { runBlocking { read(teams).page("Cat", null, "next") } }
        assertThrows(IllegalStateException::class.java) { runBlocking { read(teams).page("Other", null, null) } }
        assertThrows(IllegalStateException::class.java) { runBlocking { read(users).page("Cat", "other", null) } }
        assertThrows(IllegalStateException::class.java) {
            runBlocking { read(users.replace("\"me\"", "\"other\"")).page("Cat", "core", null) }
        }
        assertThrows(IllegalStateException::class.java) {
            runBlocking { read(users.replace("MAINTAINER", "UNKNOWN")).page("Cat", "core", null) }
        }
    }

    @Test fun validatesRoutesAndUsernameBeforeRequests() {
        assertEquals("Alice-1", teamLogin(" @Alice-1 "))
        assertNull(teamLogin("a".repeat(40)))
        assertNull(teamLogin("@@Alice"))
        assertNull(teamLogin("a?b"))
        assertThrows(IllegalArgumentException::class.java) { runBlocking { client().page("a/b", null, null) } }
        assertThrows(IllegalStateException::class.java) { runBlocking { client().page("Cat", "..", null) } }
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { client().setMember(members, "a/b", OrgTeamRole.Member) }
        }
    }

    @Test fun preventsWritesOnReadOnlyPages() {
        assertFalse(teamWriteScope(setOf("read:org")))
        assertTrue(teamWriteScope(setOf("write:org")))
        assertTrue(teamWriteScope(setOf("admin:org")))
        assertTrue(teamWriteScope(setOf("repo")))
        assertTrue(teamWriteScope(null))
        val page = members.copy(writable = false)
        assertThrows(IllegalStateException::class.java) { runBlocking { client().remove(page, member) } }
        assertThrows(IllegalStateException::class.java) {
            runBlocking { client().setMember(page, "Alice", OrgTeamRole.Member) }
        }
        assertThrows(IllegalStateException::class.java) {
            runBlocking { client().create(directory.copy(writable = false), "Core", "", false) }
        }
    }

    @Test fun createsTeamWithExplicitVisibilityAndUsesReturnedSlug() = runBlocking {
        val bodies = mutableListOf<JsonObject>()
        val api = client { method, path, body ->
            assertEquals("POST", method)
            assertEquals("/orgs/Cat/teams", path)
            bodies += requireNotNull(body)
            response(201, """{"slug":"core-2"}""")
        }
        assertEquals("core-2", api.create(directory, " Core ", " Description ", secret = true))
        api.create(directory, "Docs", "  ", secret = false)
        assertEquals("Core", bodies.first().str("name"))
        assertEquals("Description", bodies.first().str("description"))
        assertEquals("secret", bodies.first().str("privacy"))
        assertEquals("closed", bodies.last().str("privacy"))
        assertFalse("description" in bodies.last())
    }

    @Test fun addsByUsernameAndDistinguishesInvitationFromActiveMembership() = runBlocking {
        val methods = mutableListOf<String>()
        val api = client { method, path, body ->
            methods += method
            assertEquals("/orgs/Cat/teams/core/memberships/Alice", path)
            if (method == "GET") response(404) else {
                assertEquals("member", body.str("role"))
                response(200, if (methods.size == 2) existing else existing.replace("active", "pending"))
            }
        }
        assertFalse(api.setMember(members, " @Alice ", OrgTeamRole.Member).pending)
        assertTrue(api.setMember(members, "@Alice", OrgTeamRole.Member).pending)
        assertEquals(listOf("GET", "PUT", "GET", "PUT"), methods)
    }

    @Test fun avoidsOverwritingExistingPendingOrChangedMembership() {
        val api = client { method, _, _ ->
            assertEquals("GET", method)
            response(200, existing)
        }
        assertThrows(IllegalStateException::class.java) {
            runBlocking { api.setMember(members, "Alice", OrgTeamRole.Maintainer) }
        }
        assertThrows(IllegalStateException::class.java) {
            runBlocking { api.remove(members, member.copy(role = OrgTeamRole.Maintainer)) }
        }
        val pending = client { method, _, _ ->
            assertEquals("GET", method)
            response(200, existing.replace("active", "pending"))
        }
        assertThrows(IllegalStateException::class.java) {
            runBlocking { pending.setMember(members, "Alice", OrgTeamRole.Member) }
        }
    }

    @Test fun updatesRoleAndRemovesThroughTeamEndpoint() = runBlocking {
        val methods = mutableListOf<String>()
        val api = client { method, path, body ->
            assertEquals("/orgs/Cat/teams/core/memberships/Alice", path)
            methods += method
            when (method) {
                "GET" -> response(200, existing)
                "PUT" -> {
                    assertEquals("maintainer", body.str("role"))
                    response(200, existing.replace("member", "maintainer"))
                }
                else -> {
                    assertNull(body)
                    response(204)
                }
            }
        }
        assertEquals(OrgTeamRole.Maintainer, api.setMember(members, "Alice", OrgTeamRole.Maintainer, member.role).role)
        api.remove(members, member)
        assertEquals(listOf("GET", "PUT", "GET", "DELETE"), methods)
    }

    @Test fun propagatesAccessErrorsAndRejectsUnconfirmedDeletion() {
        val denied = client { method, _, _ ->
            assertEquals("GET", method)
            response(403, """{"message":"forbidden"}""")
        }
        val failure = assertThrows(ApiException::class.java) {
            runBlocking { denied.setMember(members, "Alice", OrgTeamRole.Member) }
        }
        assertEquals(403, failure.code)
        val api = client { _, _, _ -> response(200, existing) }
        assertThrows(IllegalStateException::class.java) { runBlocking { api.remove(members, member) } }
    }

    @Test fun rejectsAccountChangesBeforeDuringAndAfterRequests() {
        var active = false
        val methods = mutableListOf<String>()
        val api = client(active = { active }) { method, _, _ ->
            methods += method
            active = false
            response(404)
        }
        assertThrows(IllegalStateException::class.java) { runBlocking { api.page("Cat", null, null) } }
        assertThrows(IllegalStateException::class.java) { runBlocking { api.remove(members, member) } }
        assertTrue(methods.isEmpty())
        active = true
        assertThrows(IllegalStateException::class.java) {
            runBlocking { api.setMember(members, "Alice", OrgTeamRole.Member) }
        }
        assertEquals(listOf("GET"), methods)
        active = true
        assertThrows(IllegalStateException::class.java) { runBlocking { api.create(directory, "Core", "", false) } }
        assertEquals(listOf("GET", "POST"), methods)
    }
}
