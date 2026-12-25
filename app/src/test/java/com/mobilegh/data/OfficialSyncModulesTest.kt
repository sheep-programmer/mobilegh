package com.mobilegh.data

import java.time.DayOfWeek
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OfficialSyncModulesTest {
    private val alice = StarListAccount("alice", 1)

    // ==================== MobileGraphQL ====================

    @Test fun schemaUnavailableMatchesMissingFirstPartyFieldsOnly() {
        assertTrue(
            MobileGraphQL.isSchemaUnavailable(
                "Field 'notificationThreads' doesn't exist on type 'User'",
                OfficialNotificationsClient.SCHEMA_HINTS,
            ),
        )
        assertTrue(
            MobileGraphQL.isSchemaUnavailable(
                "Field 'updateUserDashboardNavLinks' does not exist on type 'Mutation'",
                OfficialDashboardClient.SCHEMA_HINTS,
            ),
        )
        assertFalse(
            MobileGraphQL.isSchemaUnavailable(
                "API rate limit exceeded",
                OfficialDashboardClient.SCHEMA_HINTS,
            ),
        )
        assertFalse(
            MobileGraphQL.isSchemaUnavailable(
                "Field 'unrelatedField' doesn't exist on type 'User'",
                OfficialDashboardClient.SCHEMA_HINTS,
            ),
        )
    }

    // ==================== OfficialDashboard ====================

    @Test fun mergeAndExtractNavLinksPreservesCustomSlotsAndHiddenDiscussions() {
        val localSlots = listOf(
            ShortcutSlot(BuiltinShortcut.Activity.id, visible = true),
            ShortcutSlot(BuiltinShortcut.Issues.id, visible = true),
            ShortcutSlot(BuiltinShortcut.Pulls.id, visible = true),
            ShortcutSlot(BuiltinShortcut.Saved.id, visible = true),
            ShortcutSlot(BuiltinShortcut.Repos.id, visible = true),
            ShortcutSlot(BuiltinShortcut.Orgs.id, visible = true),
            ShortcutSlot(BuiltinShortcut.Stars.id, visible = true),
            ShortcutSlot(BuiltinShortcut.Projects.id, visible = true),
            ShortcutSlot(BuiltinShortcut.Settings.id, visible = true),
        )
        val cloudLinks = listOf(
            OfficialNavLink("PULL_REQUESTS", hidden = false),
            OfficialNavLink("ISSUES", hidden = true),
            OfficialNavLink("DISCUSSIONS", hidden = true),
            OfficialNavLink("STARRED", hidden = false),
            OfficialNavLink("REPOSITORIES", hidden = false),
            OfficialNavLink("ORGANIZATIONS", hidden = true),
            OfficialNavLink("PROJECTS", hidden = false),
        )

        val merged = OfficialDashboardClient.mergeNavLinks(localSlots, cloudLinks)
        // MobileGH-only slots keep their exact anchor indices
        assertEquals(BuiltinShortcut.Activity.id, merged[0].id)
        assertEquals(BuiltinShortcut.Saved.id, merged[3].id)
        assertEquals(BuiltinShortcut.Settings.id, merged[8].id)
        // Mapped official slots follow cloud order and visibility
        assertEquals(BuiltinShortcut.Pulls.id, merged[1].id)
        assertTrue(merged[1].visible)
        assertEquals(BuiltinShortcut.Issues.id, merged[2].id)
        assertFalse(merged[2].visible)
        assertEquals(BuiltinShortcut.Stars.id, merged[4].id)
        assertEquals(BuiltinShortcut.Repos.id, merged[5].id)
        assertEquals(BuiltinShortcut.Orgs.id, merged[6].id)
        assertFalse(merged[6].visible)
        assertEquals(BuiltinShortcut.Projects.id, merged[7].id)

        // Round-trip extract keeps DISCUSSIONS in its cloud slot and preserves its hidden=true flag
        val (sorted, hidden) = OfficialDashboardClient.extractNavLinks(merged, cloudLinks)
        assertEquals(
            listOf("PULL_REQUESTS", "ISSUES", "DISCUSSIONS", "STARRED", "REPOSITORIES", "ORGANIZATIONS", "PROJECTS"),
            sorted,
        )
        assertEquals(listOf("ISSUES", "DISCUSSIONS", "ORGANIZATIONS"), hidden)
    }

    @Test fun parseCloudQueryRestoresPullRequestQualifiersAndLabels() {
        val parsed = OfficialDashboardClient.parseCloudQuery(
            rawQuery = """is:pr state:open review-requested:@me label:"good first issue" draft:false repo:octo/app auth""",
            searchType = "PULL_REQUESTS",
            scopingRepository = null,
        )
        assertTrue(parsed.pulls)
        assertEquals(IssueStateFilter.Open, parsed.state)
        assertEquals(Involvement.ReviewRequested, parsed.involves)
        assertEquals("octo/app", parsed.repo)
        assertEquals(listOf("good first issue"), parsed.labels)
        assertEquals(false, parsed.draft)
        assertEquals("auth", parsed.text)
    }

    @Test fun dashboardClientFetchAndCreateShortcutSerializeExactProtocol() = runBlocking {
        var lastQuery = ""
        var lastVars = JsonObject(emptyMap())
        val client = OfficialDashboardClient({ alice }) { _, query, vars ->
            lastQuery = query
            lastVars = vars
            when {
                "OfficialDashboard" in query -> buildJsonObject {
                    put(
                        "viewer",
                        buildJsonObject {
                            put("login", "alice")
                            put(
                                "dashboard",
                                buildJsonObject {
                                    put(
                                        "navLinks",
                                        buildJsonArray {
                                            add(buildJsonObject { put("identifier", "ISSUES"); put("hidden", false) })
                                            add(buildJsonObject { put("identifier", "STARRED"); put("hidden", true) })
                                        },
                                    )
                                    put(
                                        "shortcuts",
                                        buildJsonObject {
                                            put(
                                                "nodes",
                                                buildJsonArray {
                                                    add(
                                                        buildJsonObject {
                                                            put("id", "SC_1")
                                                            put("name", "My Bugs")
                                                            put("query", "is:issue is:open label:bug")
                                                            put("searchType", "ISSUES")
                                                            put("icon", "BUG")
                                                            put("color", "GREEN")
                                                        },
                                                    )
                                                },
                                            )
                                        },
                                    )
                                },
                            )
                        },
                    )
                }
                "CreateDashboardSearchShortcut" in query -> buildJsonObject {
                    put(
                        "createDashboardSearchShortcut",
                        buildJsonObject {
                            put(
                                "searchShortcut",
                                buildJsonObject {
                                    put("id", "SC_NEW")
                                    put("name", "PR Reviews")
                                    put("query", "repo:octo/app is:pr state:open")
                                    put("searchType", "PULL_REQUESTS")
                                    put("icon", "GIT_PULL_REQUEST")
                                    put("color", "BLUE")
                                    put("scopingRepository", buildJsonObject { put("nameWithOwner", "octo/app") })
                                },
                            )
                        },
                    )
                }
                else -> buildJsonObject {}
            }
        }

        val snap = client.fetch(alice)
        assertEquals(2, snap.navLinks.size)
        assertEquals(1, snap.shortcuts.size)
        assertEquals("SC_1", snap.shortcuts.first().id)

        val merged = OfficialDashboardClient.mergeShortcuts(emptyList(), snap.shortcuts)
        assertEquals(1, merged.size)
        assertEquals("SC_1", merged.first().cloudId)
        assertEquals("bug", merged.first().icon)
        assertEquals(listOf("bug"), merged.first().query.labels)

        val created = client.createShortcut(
            alice,
            name = "PR Reviews",
            icon = "pr",
            query = IssueQuery(pulls = true, repo = "octo/app", state = IssueStateFilter.Open),
        )
        assertTrue("createDashboardSearchShortcut" in lastQuery)
        assertEquals("PULL_REQUESTS", (lastVars["searchType"] as JsonPrimitive).contentOrNull)
        assertEquals("GIT_PULL_REQUEST", (lastVars["icon"] as JsonPrimitive).contentOrNull)
        assertEquals("BLUE", (lastVars["color"] as JsonPrimitive).contentOrNull)
        val scopeRepo = lastVars["scopingRepository"] as JsonObject
        assertEquals("octo", (scopeRepo["owner"] as JsonPrimitive).contentOrNull)
        assertEquals("app", (scopeRepo["name"] as JsonPrimitive).contentOrNull)
        assertEquals("SC_NEW", created.id)
    }

    // ==================== OfficialNotifications ====================

    @Test fun notificationsClientParsesThreadsFiltersAndMutations() = runBlocking {
        val calls = mutableListOf<Pair<String, JsonObject>>()
        val client = OfficialNotificationsClient({ alice }) { _, query, vars ->
            calls += query to vars
            if ("OfficialNotificationMeta" in query) {
                buildJsonObject {
                    put(
                        "viewer",
                        buildJsonObject {
                            put("login", "alice")
                            put(
                                "notificationFilters",
                                buildJsonObject {
                                    put(
                                        "nodes",
                                        buildJsonArray {
                                            add(
                                                buildJsonObject {
                                                    put("id", "NF_1")
                                                    put("name", "Custom CI")
                                                    put("queryString", "reason:ci_activity")
                                                    put("isDefaultFilter", false)
                                                    put("unreadCount", 3)
                                                },
                                            )
                                        },
                                    )
                                },
                            )
                            put(
                                "notificationThreads",
                                buildJsonObject {
                                    put(
                                        "nodes",
                                        buildJsonArray {
                                            add(
                                                buildJsonObject {
                                                    put("id", "NT_abc")
                                                    put("threadId", "998877")
                                                    put("title", "Fix sync race")
                                                    put("url", "https://github.com/octo/app/pull/42")
                                                    put("isUnread", true)
                                                    put("isDone", false)
                                                    put("isSaved", true)
                                                    put("isArchived", false)
                                                    put("reason", "REVIEW_REQUESTED")
                                                    put("subscriptionStatus", "LIST_IGNORED")
                                                    put("lastUpdatedAt", "2026-12-25T10:00:00Z")
                                                    put("unreadItemsCount", 2)
                                                    put(
                                                        "optionalList",
                                                        buildJsonObject {
                                                            put("__typename", "Repository")
                                                            put("databaseId", 12345)
                                                            put("name", "app")
                                                            put("nameWithOwner", "octo/app")
                                                            put("isPrivate", true)
                                                            put(
                                                                "owner",
                                                                buildJsonObject {
                                                                    put("login", "octo")
                                                                    put("avatarUrl", "https://avatars/octo")
                                                                },
                                                            )
                                                        },
                                                    )
                                                    put(
                                                        "optionalSubject",
                                                        buildJsonObject {
                                                            put("__typename", "PullRequest")
                                                            put("number", 42)
                                                            put("url", "https://github.com/octo/app/pull/42")
                                                        },
                                                    )
                                                },
                                            )
                                        },
                                    )
                                },
                            )
                        },
                    )
                }
            } else {
                buildJsonObject {}
            }
        }

        val (filters, threads) = client.fetchMeta(alice)
        assertEquals(1, filters.size)
        assertEquals("Custom CI", filters.first().name)
        assertEquals(3, filters.first().unreadCount)

        assertEquals(1, threads.size)
        val t = threads.first()
        assertEquals("NT_abc", t.nodeId)
        assertEquals("998877", t.threadId)
        assertTrue(t.isSaved)
        assertTrue(t.isIgnoredOrUnsubscribed)
        val notif = t.toNotification()
        assertEquals("998877", notif.id)
        assertEquals("review_requested", notif.reason)
        assertEquals("PullRequest", notif.subject.type)
        assertEquals("octo/app", notif.repository.fullName)
        assertTrue(notif.repository.isPrivate)

        client.markUnread(alice, "NT_abc")
        client.markUndone(alice, "NT_abc")
        client.saveThread(alice, "NT_abc")
        client.unsaveThread(alice, "NT_abc")
        client.markManyUnread(alice, listOf("NT_abc", "NT_def"))

        assertTrue(calls.any { "markNotificationAsUnread" in it.first })
        assertTrue(calls.any { "markNotificationAsUndone" in it.first })
        assertTrue(calls.any { "createSavedNotificationThread" in it.first })
        assertTrue(calls.any { "deleteSavedNotificationThread" in it.first })
        val bulkCall = calls.first { "markNotificationsAsUnread" in it.first }
        assertEquals(2, (bulkCall.second["ids"] as JsonArray).size)
    }

    // ==================== OfficialPushSettings ====================

    @Test fun pushScheduleConversionAndDiffAreExact() {
        assertEquals(9 * 60 + 30, OfficialPushSettingsClient.parseTimeToMinute("09:30"))
        assertNull(OfficialPushSettingsClient.parseTimeToMinute("25:00"))
        assertEquals("08:05", OfficialPushSettingsClient.formatMinute(8 * 60 + 5))

        val existing = listOf(
            CloudPushSchedule("S1", DayOfWeek.MONDAY, "09:00", "18:00", "Asia/Shanghai"),
            CloudPushSchedule("S2", DayOfWeek.TUESDAY, "09:00", "18:00", "Asia/Shanghai"),
            CloudPushSchedule("S3", DayOfWeek.SUNDAY, "09:00", "18:00", "Asia/Shanghai"),
        )
        val wh = OfficialPushSettingsClient.toWorkingHours(scheduledEnabled = true, schedules = existing)
        assertTrue(wh.enabled)
        assertEquals(9 * 60, wh.startMinute)
        assertEquals(18 * 60, wh.endMinute)
        assertEquals(setOf(DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.SUNDAY), wh.days)

        val diff = OfficialPushSettingsClient.diffSchedules(
            existing = existing,
            targetDays = setOf(DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY),
            startTime = "10:00",
            endTime = "19:00",
        )
        assertEquals(listOf("S2", "S3"), diff.toDeleteIds)
        assertEquals(listOf(DayOfWeek.WEDNESDAY), diff.toCreateDays)
        assertEquals(listOf(DayOfWeek.MONDAY), diff.toUpdateDays)
    }

    @Test fun pushSettingsClientParsesFullSnapshotAndChecksAccount() = runBlocking {
        val client = OfficialPushSettingsClient({ alice }) { _, _, _ ->
            buildJsonObject {
                put(
                    "viewer",
                    buildJsonObject {
                        put("login", "alice")
                        put("mobileTimeZone", "Asia/Shanghai")
                        put(
                            "mobilePushNotificationSettings",
                            buildJsonObject {
                                put("getsDirectMentions", true)
                                put("getsAssignments", false)
                                put("getsReviewRequests", true)
                                put("getsPullRequestReviews", true)
                                put("getsDeploymentRequests", false)
                                put("getsCiActivity", true)
                                put("getsCiFailedOnly", true)
                                put("getsReleases", true)
                                put("scheduledNotifications", true)
                            },
                        )
                        put(
                            "mobilePushNotificationSchedules",
                            buildJsonObject {
                                put(
                                    "nodes",
                                    buildJsonArray {
                                        add(
                                            buildJsonObject {
                                                put("id", "SCH_1")
                                                put("day", "FRIDAY")
                                                put("startTime", "09:30")
                                                put("endTime", "17:45")
                                                put("timeZone", "Asia/Shanghai")
                                            },
                                        )
                                    },
                                )
                            },
                        )
                        put(
                            "notificationSettings",
                            buildJsonObject {
                                put("enabledCiNotifications", true)
                                put("getsDirectMentionMobilePush", true)
                                put("getsParticipatingEmail", false)
                                put("getsParticipatingWeb", true)
                                put("getsVulnerabilityAlertsWeb", false)
                                put("getsWatchingEmail", false)
                                put("getsWatchingWeb", true)
                            },
                        )
                    },
                )
            }
        }
        val snap = client.fetch(alice)
        assertEquals("Asia/Shanghai", snap.mobileTimeZone)
        assertFalse(snap.push.getsAssignments)
        assertTrue(snap.push.getsReleases)
        assertTrue(snap.push.scheduledNotifications)
        assertFalse(snap.web.getsVulnerabilityAlertsWeb)
        assertEquals(1, snap.schedules.size)
        assertEquals(DayOfWeek.FRIDAY, snap.schedules.first().day)
    }

    // ==================== OfficialRecentInteractions ====================

    @Test fun recentInteractionsParsesIssuesAndPullRequests() = runBlocking {
        val client = OfficialRecentInteractionsClient({ alice }) { _, _, _ ->
            buildJsonObject {
                put(
                    "viewer",
                    buildJsonObject {
                        put("login", "alice")
                        put(
                            "recentInteractions",
                            buildJsonArray {
                                add(
                                    buildJsonObject {
                                        put("interaction", "COMMENTED")
                                        put("occurredAt", "2026-12-25T08:00:00Z")
                                        put("commentId", 555)
                                        put(
                                            "interactable",
                                            buildJsonObject {
                                                put("__typename", "PullRequest")
                                                put("number", 12)
                                                put("title", "Add sync")
                                                put("state", "MERGED")
                                                put("isDraft", false)
                                                put("merged", true)
                                                put("url", "https://github.com/octo/app/pull/12")
                                                put(
                                                    "repository",
                                                    buildJsonObject {
                                                        put("name", "app")
                                                        put("nameWithOwner", "octo/app")
                                                        put("owner", buildJsonObject { put("login", "octo") })
                                                    },
                                                )
                                            },
                                        )
                                    },
                                )
                                add(
                                    buildJsonObject {
                                        put("interaction", "AUTHORED")
                                        put("occurredAt", "2026-12-24T08:00:00Z")
                                        put(
                                            "interactable",
                                            buildJsonObject {
                                                put("__typename", "Issue")
                                                put("number", 7)
                                                put("title", "Bug report")
                                                put("state", "OPEN")
                                                put("url", "https://github.com/octo/app/issues/7")
                                                put(
                                                    "repository",
                                                    buildJsonObject {
                                                        put("name", "app")
                                                        put("nameWithOwner", "octo/app")
                                                        put("owner", buildJsonObject { put("login", "octo") })
                                                    },
                                                )
                                            },
                                        )
                                    },
                                )
                            },
                        )
                    },
                )
            }
        }
        val items = client.fetch(alice, limit = 10)
        assertEquals(2, items.size)
        assertTrue(items[0].isPullRequest)
        assertTrue(items[0].merged)
        assertEquals(555, items[0].commentId)
        assertEquals("octo/app", items[0].repoFullName)
        assertFalse(items[1].isPullRequest)
        assertEquals(7, items[1].number)
        assertNotNull(items[1].interactionLabel())
    }
}
