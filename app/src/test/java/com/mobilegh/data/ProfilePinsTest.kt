package com.mobilegh.data

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test

class ProfilePinsTest {
    private val json = """
      {"data":{"viewer":{"login":"fixture","viewerCanChangePinnedItems":true,"pinnedItemsRemaining":4,
        "pinnedItems":{"totalCount":2,"nodes":[
          {"__typename":"Repository","databaseId":41,"nameWithOwner":"org/one"},
          {"__typename":"Gist","name":"abcdef","files":[{"name":"notes.md"}]}]},
        "pinnableItems":{"nodes":[
          {"__typename":"Repository","databaseId":41,"nameWithOwner":"org/one"},
          {"__typename":"Repository","databaseId":4294967298,"nameWithOwner":"fixture/two"}],
          "pageInfo":{"hasNextPage":true,"endCursor":"page2"}}}}}
    """.trimIndent()
    private fun parse(text: String = json) =
        ProfilePins.parse(Json.parseToJsonElement(text).jsonObject, "Fixture")
    private val html = """
        <form id="pinned-items-update-form" method="post" action="/users/fixture/set_pinned_items">
        <input type="hidden" name="authenticity_token" value="fixture">
        <input type="hidden" name="_method" value="put">
        <input type="checkbox" name="pinned_items_id_and_type[]" value="41-Repository" checked>
        <input type="checkbox" name="pinned_items_id_and_type[]" value="4294967298-Repository">
        <div data-pinnable-type="gist"><input type="checkbox" name="pinned_items_id_and_type[]" value="76-Gist" checked>notes.md</div>
        </form>
    """.trimIndent()

    @Test fun nativeChoicesUseOwnerNamesAndHandleLargeIdsAndGists() {
        val data = parse()
        assertEquals(6, data.limit)
        assertEquals(setOf("41-Repository", "gist:abcdef"), data.checked)
        assertEquals(listOf("org/one", "notes.md", "fixture/two"), data.items.map { it.label })
        assertEquals("page2", data.next)
        assertEquals("4294967298-Repository", data.items.last().key)
        val page = data.copy(next = null, items = listOf(data.items.last(), ProfilePin("49-Repository", "org/three")))
        assertEquals(4, data.append(page).items.size)
        assertThrows(PinsChanged::class.java) { data.append(page.copy(checked = emptySet())) }
    }

    @Test fun wrongAccountMissingNodesOrInsufficientPermissionsNeverBecomeEmptyPins() {
        for (input in listOf(
            json.replace("\"fixture\"", "\"other\""),
            json.replace("\"totalCount\":2", "\"totalCount\":3"),
            json.replace("\"viewerCanChangePinnedItems\":true", "\"viewerCanChangePinnedItems\":false"),
            json.replace("\"endCursor\":\"page2\"", "\"endCursor\":null"),
        )) assertThrows(ApiException::class.java) { parse(input) }
    }

    @Test fun saveKeepsPinnedGistsAndOnlyChangesSelectedRepositories() {
        val body = ProfilePinWriter.body(html, "fixture", parse(), setOf("gist:abcdef", "4294967298-Repository"))
        assertEquals(listOf("76-Gist", "4294967298-Repository"),
            (0 until body.size).filter { body.name(it) == "pinned_items_id_and_type[]" }.map(body::value))
    }

    @Test fun changedServerSelectionFailsBeforeSubmission() {
        val changed = html.replace("41-Repository\" checked", "41-Repository\"")
        assertThrows(PinsChanged::class.java) { ProfilePinWriter.body(changed, "fixture", parse(), emptySet()) }
    }

    @Test fun otherAccountAndForeignFormTargetsAreRejected() {
        for (target in listOf("https://example.invalid/save", "/users/other/set_pinned_items", "/settings/profile")) {
            val wrong = html.replace("/users/fixture/set_pinned_items", target)
            assertThrows(ApiException::class.java) { ProfilePinWriter.body(wrong, "fixture", parse(), emptySet()) }
        }
    }

    @Test fun liveSessionHasPriorityAndSavedSessionMustMatchTheActiveAccount() {
        val active = "dotcom_user=fixture; user_session=live"
        val saved = "dotcom_user=Fixture; user_session=saved"
        assertEquals(active, GitHubSession.select("fixture", active) { error("unexpected restore") })
        assertEquals(saved, GitHubSession.select("fixture", null) { saved })
        assertEquals(saved, GitHubSession.select("fixture", "tz=UTC") { saved })
        listOf(null, "user_session=legacy", "dotcom_user=other; user_session=other").forEach { cookie ->
            assertNull(GitHubSession.select("fixture", null) { cookie })
        }
    }

    @Test fun logoutOrANewAccountCannotReviveThePreviousWebSession() {
        listOf("logged_in=no", "user_session=", "logged_in=no; user_session=old",
            "dotcom_user=other", "dotcom_user=other; user_session=new").forEach { live ->
            assertNull(GitHubSession.select("fixture", live) { error("unexpected restore") })
        }
    }

    private fun client(seen: MutableList<Request>, status: Int = 302, location: String = "/fixture") =
        OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            seen.add(request)
            val response = Response.Builder().request(request).protocol(Protocol.HTTP_1_1).message("fixture")
            if (request.method == "GET") {
                response.code(200).header("Set-Cookie", "_gh_sess=rotated; Path=/; Secure").body(html.toResponseBody())
            } else {
                response.code(status).header("Location", location).body("".toResponseBody())
            }.build()
        }.build()

    @Test fun submitsOnlyTheSelectedPinsToGithubAndNeverUsesAnApiBearer() = runBlocking {
        val seen = mutableListOf<Request>()
        ProfilePinWriter.send(client(seen), "fixture", parse(), setOf("gist:abcdef", "4294967298-Repository")) {
            "dotcom_user=fixture; user_session=live; _gh_sess=initial"
        }
        assertEquals(listOf("GET", "POST"), seen.map { it.method })
        assertTrue(seen.all { it.url.isHttps && it.url.host == "github.com" && it.header("Authorization") == null })
        val post = seen.last()
        assertEquals("/users/fixture/set_pinned_items", post.url.encodedPath)
        assertTrue(post.header("Cookie").orEmpty().contains("_gh_sess=rotated"))
        val body = requireNotNull(post.body)
        assertTrue(body.isOneShot())
        val payload = Buffer().also { body.writeTo(it) }.readUtf8()
        assertTrue(payload.contains("4294967298-Repository") && payload.contains("76-Gist"))
        assertFalse(payload.contains("41-Repository"))
    }

    @Test fun sessionChangesAfterReadingTheFormBlockTheWrite() {
        val seen = mutableListOf<Request>()
        assertThrows(WebSessionMissing::class.java) {
            runBlocking {
                ProfilePinWriter.send(client(seen), "fixture", parse(), emptySet()) {
                    if (seen.isEmpty()) "user_session=first" else "user_session=second"
                }
            }
        }
        assertEquals(listOf("GET"), seen.map { it.method })
    }

    @Test fun aLostOrRedirectedPostNeverSendsASecondWrite() {
        for (code in listOf(503, 302)) {
            val seen = mutableListOf<Request>()
            val error = assertThrows(Exception::class.java) {
                runBlocking {
                    ProfilePinWriter.send(client(seen, code, "https://example.invalid/login"), "fixture", parse(), emptySet()) {
                        "user_session=fixture"
                    }
                }
            }
            assertTrue(if (code == 503) error is PinResponseLost else error is ApiException)
            assertEquals(listOf("GET", "POST"), seen.map { it.method })
        }
    }

    @Test fun confirmationIncludesTheCardAndExcludesGistsFromRepositoryRows() {
        val root = json.replace("\"pinnableItems\":", """
            "itemShowcase":{"hasPinnedItems":true,"items":{"nodes":[
              {"__typename":"Repository","name":"one","owner":{"login":"org"},"stargazerCount":8},
              {"__typename":"Gist"}]}},
            "pinnableItems":
        """)
        val result = ProfilePins.parseConfirmation(Json.parseToJsonElement(root).jsonObject, "fixture")
        assertEquals(setOf("41-Repository", "gist:abcdef"), result.checked)
        assertEquals(8, result.showcase?.items?.single()?.stargazerCount)
        val stale = root.replace("\"name\":\"one\"", "\"name\":\"stale\"")
        assertNull(ProfilePins.parseConfirmation(Json.parseToJsonElement(stale).jsonObject, "fixture").showcase)
    }

    @Test fun lastRemovalReadsTheAutomaticShowcaseWithoutRepinningIt() {
        val root = Json.parseToJsonElement("""
            {"data":{"viewer":{"login":"fixture","viewerCanChangePinnedItems":true,"pinnedItemsRemaining":6,
              "pinnedItems":{"totalCount":0,"nodes":[]},"itemShowcase":{"hasPinnedItems":false,
              "items":{"nodes":[{"__typename":"Repository","name":"popular","owner":{"login":"fixture"}}]}}}}}
        """).jsonObject
        val result = ProfilePins.parseConfirmation(root, "fixture")
        assertTrue(result.checked.isEmpty())
        assertEquals(false, result.showcase?.hasPinnedItems)
        assertEquals("popular", result.showcase?.items?.single()?.name)
    }
}
