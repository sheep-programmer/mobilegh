package com.mobilegh.data

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.*
import org.junit.Test

class OfficialFavoritesTest {
    private val alice = StarListAccount("alice", 1)

    @Test fun parseNodesFiltersNonRepositoriesDeduplicatesAndPreservesOrder() {
        val conn = Json.parseToJsonElement(
            """{
                "nodes": [
                    {
                        "__typename": "Repository",
                        "id": "R_1",
                        "name": "mobilegh",
                        "description": "Android client",
                        "stargazerCount": 42,
                        "forkCount": 3,
                        "isPrivate": false,
                        "primaryLanguage": {"name": "Kotlin", "color": "#A97BFF"},
                        "owner": {"login": "alice", "avatarUrl": "https://avatars.githubusercontent.com/u/1"}
                    },
                    {"__typename": "Issue", "id": "I_1"},
                    {
                        "__typename": "Repository",
                        "id": "R_1_DUP",
                        "name": "MOBILEGH",
                        "owner": {"login": "ALICE"}
                    },
                    {
                        "__typename": "Repository",
                        "id": "R_2",
                        "name": "compose",
                        "isPrivate": true,
                        "owner": {"login": "org", "avatarUrl": ""}
                    }
                ]
            }""",
        ).jsonObject

        val parsed = OfficialFavoritesClient.parseNodes(conn)
        assertEquals(2, parsed.size)
        assertEquals("R_1", parsed[0].id)
        assertEquals("alice", parsed[0].owner.login)
        assertEquals("mobilegh", parsed[0].name)
        assertEquals(42, parsed[0].stargazerCount)
        assertEquals("Kotlin", parsed[0].primaryLanguage?.name)
        assertEquals("R_2", parsed[1].id)
        assertEquals("org", parsed[1].owner.login)
        assertTrue(parsed[1].isPrivate)
    }

    @Test fun clientFetchesAddsRemovesAndUpdatesOfficialDashboardPins() = runBlocking {
        val seenQueries = mutableListOf<Pair<String, JsonObject>>()
        var currentAccount: StarListAccount? = alice
        val client = OfficialFavoritesClient({ currentAccount }) { _, query, vars ->
            seenQueries += query to vars
            when {
                query.contains("query PinnedItems") -> Json.parseToJsonElement(
                    """{
                        "viewer": {
                            "login": "alice",
                            "dashboardPinnedItems": {
                                "nodes": [
                                    {"__typename":"Repository","id":"R_1","name":"one","owner":{"login":"alice","avatarUrl":""}}
                                ]
                            }
                        }
                    }""",
                ).jsonObject
                query.contains("createUserDashboardPin") -> buildJsonObject {
                    put("createUserDashboardPin", buildJsonObject { put("clientMutationId", "m1") })
                }
                query.contains("deleteUserDashboardPin") -> buildJsonObject {
                    put("deleteUserDashboardPin", buildJsonObject { put("clientMutationId", "m2") })
                }
                query.contains("updateUserDashboardPins") -> {
                    val ids = vars["itemIds"]!!.jsonArray.map { it.jsonPrimitive.content }
                    buildJsonObject {
                        put("updateUserDashboardPins", buildJsonObject {
                            put("user", buildJsonObject {
                                put("login", "alice")
                                put("dashboardPinnedItems", buildJsonObject {
                                    put("nodes", JsonArray(ids.map { id ->
                                        buildJsonObject {
                                            put("__typename", "Repository")
                                            put("id", id)
                                            put("name", "repo-$id")
                                            put("owner", buildJsonObject { put("login", "alice") })
                                        }
                                    }))
                                })
                            })
                        })
                    }
                }
                query.contains("MobileGHRepoNodeId") -> buildJsonObject {
                    put("repository", buildJsonObject {
                        put("id", "R_RESOLVED")
                        put("name", vars["name"]!!.jsonPrimitive.content)
                        put("owner", buildJsonObject { put("login", vars["owner"]!!.jsonPrimitive.content) })
                    })
                }
                else -> error("unexpected query")
            }
        }

        val fetched = client.fetch(alice)
        assertEquals(listOf("R_1"), fetched.map { it.id })

        client.addPin(alice, "R_2")
        assertEquals("R_2", seenQueries.last().second["itemId"]?.jsonPrimitive?.content)

        client.removePin(alice, "R_1")
        assertEquals("R_1", seenQueries.last().second["itemId"]?.jsonPrimitive?.content)

        val reordered = client.updatePins(alice, listOf("R_2", "R_1", "R_2"))
        assertEquals(listOf("R_2", "R_1"), reordered.map { it.id })

        assertEquals("R_RESOLVED", client.resolveNodeId(alice, "alice", "demo"))

        // Switching accounts mid-session must reject operations
        currentAccount = StarListAccount("bob", 2)
        try {
            client.fetch(alice)
            fail("expected IllegalStateException on account change")
        } catch (_: IllegalStateException) {
            // expected
        }
    }

    @Test fun schemaUnavailableDetectorMatchesOnlyDashboardPinSchemaErrors() {
        assertTrue(OfficialFavoritesClient.isSchemaUnavailableMessage("Field 'dashboardPinnedItems' doesn't exist on type 'User'"))
        assertTrue(OfficialFavoritesClient.isSchemaUnavailableMessage("Field 'createUserDashboardPin' doesn't exist on type 'Mutation'"))
        assertTrue(OfficialFavoritesClient.isSchemaUnavailableMessage("Field 'deleteUserDashboardPin' does not exist"))
        assertTrue(OfficialFavoritesClient.isSchemaUnavailableMessage("Unknown field updateUserDashboardPins"))
        assertFalse(OfficialFavoritesClient.isSchemaUnavailableMessage("API rate limit exceeded"))
        assertFalse(OfficialFavoritesClient.isSchemaUnavailableMessage("Field 'lists' doesn't exist on type 'Repository'"))
    }

    @Test fun parseShowcaseDistinguishesPinnedVsPopularAndFiltersGists() {
        val popularData = Json.parseToJsonElement(
            """{
                "repositoryOwner": {
                    "itemShowcase": {
                        "hasPinnedItems": false,
                        "items": {
                            "nodes": [
                                {"__typename":"Gist","id":"G_1"},
                                {"__typename":"Repository","id":"R_10","name":"mobilegh","owner":{"login":"sheep","avatarUrl":"https://a"},"stargazerCount":39,"forkCount":2,"isPrivate":false}
                            ]
                        }
                    }
                }
            }""",
        ).jsonObject
        val popular = GitHub.parseShowcase(popularData)
        assertFalse(popular.hasPinnedItems)
        assertEquals(1, popular.items.size)
        assertEquals("R_10", popular.items.single().id)
        assertEquals("mobilegh", popular.items.single().name)

        val pinnedData = Json.parseToJsonElement(
            """{
                "repositoryOwner": {
                    "itemShowcase": {
                        "hasPinnedItems": true,
                        "items": {
                            "nodes": [
                                {"__typename":"Repository","id":"R_11","name":"core","owner":{"login":"org"}}
                            ]
                        }
                    }
                }
            }""",
        ).jsonObject
        val pinned = GitHub.parseShowcase(pinnedData)
        assertTrue(pinned.hasPinnedItems)
        assertEquals(listOf("core"), pinned.items.map { it.name })
    }

    @Test fun displayCardsMergeCloudMetadataWhilePreservingLocalFavoriteOrder() {
        val favs = listOf(
            FavoriteRepo("alice", "two", "R_2"),
            FavoriteRepo("alice", "one", "R_1"),
            FavoriteRepo("org", "pending", null),
        )
        val cloud = listOf(
            PinnedRepo(id = "R_1", name = "one", owner = GqlOwner("alice"), description = "First", stargazerCount = 10),
            PinnedRepo(id = "R_2", name = "two", owner = GqlOwner("alice"), description = "Second", stargazerCount = 20),
        )
        val cards = OfficialFavorites.displayCards(favs, cloud)
        assertEquals(listOf("two", "one", "pending"), cards.map { it.name })
        assertEquals("Second", cards[0].description)
        assertEquals(20, cards[0].stargazerCount)
        assertEquals("First", cards[1].description)
        assertNull(cards[2].description)
    }
}
