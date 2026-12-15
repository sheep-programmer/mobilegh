package com.mobilegh.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.*
import org.junit.Test

class MarketplaceTest {
    private val action = """{"type":"repository_action","slug":"checkout","name":"Checkout","description":"Get source",
        "externalUsesPathPrefix":"actions/checkout@","isVerifiedOwner":true,"stars":42}"""
    private val listing = """{"type":"marketplace_listing","name":"Notes","slug":"notes","shortDescription":"Share",
        "installationCount":25,"repositoryUrl":"https://github.com/octo/notes","listingLogoUrl":"https://unrelated.example/file"}"""
    private fun parse(raw: String) = Json.parseToJsonElement(raw).jsonObject

    @Test fun queryAndSlugCannotChangeTheEndpoint() {
        val url = Marketplace.searchUrl(true, "build&query=wrong#x", 3).toHttpUrl()
        assertEquals("github.com", url.host)
        assertEquals("actions", url.queryParameter("type"))
        assertEquals("3", url.queryParameter("page"))
        assertEquals("build&query=wrong#x", url.queryParameter("query"))
        assertEquals("https://github.com/marketplace/actions/checkout", Marketplace.detailUrl(true, "checkout"))
        for (slug in listOf("..", "./test", "org/action", "#test", "item?q=1", "foo%2fbar")) {
            assertThrows(IllegalArgumentException::class.java) { Marketplace.detailUrl(false, slug) }
        }
    }

    @Test fun paginationKeepsOnlyTheRequestedType() {
        val payload = parse("""{"results":[$action,$listing],"total":42,"totalPages":3}""")
        val page = Marketplace.results(payload, true)
        assertEquals(42, page.total)
        assertEquals(3, page.pages)
        assertTrue(page.items.single().verified)
        assertEquals("Share", Marketplace.results(payload, false).items.single().summary)
        assertThrows(ApiException::class.java) { Marketplace.results(parse("{}"), true) }
    }

    @Test fun usageIsRestrictedToTheListedRepositoryAndSafeReleaseTags() {
        val raw = """{"payload":{"action":$action,"repository":{"owner":"actions","name":"checkout"},
            "releaseData":{"latestRelease":{"tagName":"v3"},"releases":[{"tagName":"v3"},{"tagName":"v2"},{"tagName":"v1 # invalid"}]},
            "readmeHtml":"<p>Details</p>"}}"""
        val details = Marketplace.details(parse(raw), true, "checkout")
        assertEquals("actions/checkout@", details.usage)
        assertEquals(listOf("v3", "v2"), details.versions)
        assertEquals("<p>Details</p>", details.html)
        assertNull(Marketplace.details(parse(raw.replace("actions/checkout@", "unrelated/repo@")), true, "checkout").usage)
        assertThrows(IllegalStateException::class.java) { Marketplace.details(parse(raw), true, "other") }
    }

    @Test fun appPlansAndPermissionsAreDistinctFromActions() {
        val details = Marketplace.details(parse("""{"payload":{"listing":$listing,
            "permissionsData":[{"scope":"Repository","permissionLevel":"read","values":["Contents"]}],
            "planInfo":{"plans":[{"name":"Basic","price":"Free"}]}}}"""), false, "notes")
        assertEquals("octo/notes", details.repo)
        assertEquals(25, details.installs)
        assertNull(details.item.logo)
        assertEquals("Free", details.plans.single().price)
        assertTrue(details.permissions.single().contains("Contents"))
        assertNull(details.usage)
    }
}
