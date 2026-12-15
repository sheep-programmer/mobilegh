package com.mobilegh.data

import com.mobilegh.i18n.tr
import com.mobilegh.nav.Links
import com.mobilegh.nav.Screen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import okhttp3.HttpUrl.Companion.toHttpUrl

internal val MarketplaceSlug = Regex("[A-Za-z0-9][A-Za-z0-9_.-]{0,199}")

@Serializable
internal data class MarketItem(
    val name: String, val slug: String, val summary: String, val logo: String?, val verified: Boolean,
)

@Serializable
internal data class MarketPlan(val name: String, val price: String?, val description: String?)

@Serializable
internal data class MarketDetails(
    val item: MarketItem, val owner: String?, val repo: String?, val html: String,
    val categories: List<String>, val versions: List<String>, val usage: String?,
    val plans: List<MarketPlan>, val permissions: List<String>, val installs: Int?, val stars: Int?,
)

internal data class MarketResults(val items: List<MarketItem>, val total: Int, val pages: Int)

internal object Marketplace {
    private const val base = "https://github.com/marketplace"
    private val tag = Regex("[a-zA-Z0-9_][a-zA-Z0-9_./+-]{0,180}")

    fun searchUrl(actions: Boolean, query: String, page: Int): String {
        require(page > 0)
        return base.toHttpUrl().newBuilder()
            .addQueryParameter("type", if (actions) "actions" else "apps")
            .addQueryParameter("query", query.trim().take(200))
            .addQueryParameter("page", page.toString()).build().toString()
    }

    fun detailUrl(actions: Boolean, slug: String): String {
        require(MarketplaceSlug.matches(slug))
        return if (actions) "$base/actions/$slug" else "$base/$slug"
    }

    private suspend fun read(url: String, force: Boolean): JsonObject = withContext(Dispatchers.IO) {
        val request = Api.buildApiRequest("GET", url, accept = "application/json", force = force, callToken = null)
        Api.http.routed().newCall(request).await().use { response ->
            if (!response.isSuccessful) throw ApiException(response.code, Api.friendly(response.code, null))
            val raw = response.body.string()
            if (!raw.trimStart().startsWith('{')) throw ApiException(502, tr("无法读取 Marketplace 数据"))
            Json.parseToJsonElement(raw).jsonObject
        }
    }

    private fun item(node: JsonObject, actions: Boolean): MarketItem? {
        val slug = node.str("slug")?.takeIf(MarketplaceSlug::matches) ?: return null
        if (node.str("type") != if (actions) "repository_action" else "marketplace_listing") return null
        return MarketItem(node.str("name") ?: slug, slug,
            node.str(if (actions) "description" else "shortDescription").orEmpty().trim(),
            node.str("listingLogoUrl")?.takeIf { it.startsWith("https://avatars.githubusercontent.com/") },
            node.bool("isVerifiedOwner") == true)
    }

    fun results(payload: JsonObject, actions: Boolean): MarketResults {
        val source = payload.arr("results") ?: throw ApiException(502, tr("无法读取 Marketplace 数据"))
        val entries = source.objects().mapNotNull { item(it, actions) }
        check(entries.isNotEmpty() || source.isEmpty()) { tr("无法读取 Marketplace 数据") }
        return MarketResults(entries, payload.int("total") ?: entries.size, payload.int("totalPages") ?: 1)
    }

    suspend fun search(actions: Boolean, query: String, page: Int, force: Boolean) =
        results(read(searchUrl(actions, query, page), force), actions)

    suspend fun detail(actions: Boolean, slug: String, force: Boolean) =
        details(read(detailUrl(actions, slug), force), actions, slug)

    fun details(root: JsonObject, actions: Boolean, slug: String): MarketDetails {
        val data = root.obj("payload") ?: throw ApiException(502, tr("无法读取 Marketplace 数据"))
        val listing = data.obj(if (actions) "action" else "listing") ?: throw ApiException(404, tr("未找到该 Marketplace 条目"))
        val entry = item(listing, actions)
        check(entry != null && entry.slug.equals(slug, true)) { tr("未找到该 Marketplace 条目") }
        val owner = listing.str("ownerLogin")
        val repo = if (actions) {
            val repository = data.obj("repository")
            val path = "${repository.str("owner")}/${repository.str("name")}"
            if (repository.str("owner") != null && repository.str("name") != null) Links.fromInput(path) as? Screen.Repo else null
        } else listing.str("repositoryUrl")?.let { Links.fromInput(it) as? Screen.Repo }
        val fullName = repo?.let { "${it.owner}/${it.name}" }
        val releases = data.obj("releaseData")
        val versions = (listOfNotNull(releases.obj("latestRelease").str("tagName")) +
            releases.arr("releases")?.objects().orEmpty().mapNotNull { it.str("tagName") }).filter(tag::matches).distinct()
        val prefix = listing.str("externalUsesPathPrefix")?.takeIf { value ->
            fullName != null && value.endsWith('@') && value.dropLast(1).let { path ->
                (path == fullName || path.startsWith("$fullName/")) && path.split('/').all { MarketplaceSlug.matches(it) }
            }
        }
        val plans = data.obj("planInfo").arr("plans")?.objects().orEmpty().mapNotNull { plan ->
            MarketPlan(plan.str("name") ?: return@mapNotNull null, plan.str("price"), plan.str("description"))
        }
        val permissions = data.arr("permissionsData")?.objects().orEmpty().mapNotNull { row ->
            val values = row.arr("values").orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
            if (values.isEmpty()) null else listOfNotNull(row.str("scope"), row.str("permissionLevel"), values.joinToString(", ")).joinToString("  ")
        }
        val html = if (actions) data.str("readmeHtml").orEmpty()
            else listOfNotNull(listing.str("fullDescription"), listing.str("extendedDescription")).joinToString("\n")
        return MarketDetails(entry, owner, fullName, html,
            listing.arr("categories")?.objects().orEmpty().mapNotNull { it.str("name") },
            versions, prefix, plans, permissions, listing.int("installationCount"), listing.int("stars"))
    }
}
