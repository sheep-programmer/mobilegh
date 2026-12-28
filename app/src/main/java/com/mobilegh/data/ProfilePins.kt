package com.mobilegh.data

import com.mobilegh.i18n.tr
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

@Serializable
internal data class ProfilePin(val key: String, val label: String, val gist: Boolean = false, val gistName: String = "")

@Serializable
internal data class PinCatalog(
    val items: List<ProfilePin>,
    val checked: Set<String>,
    val limit: Int,
    val next: String? = null,
) {
    fun append(page: PinCatalog): PinCatalog {
        if (page.checked != checked || page.limit != limit || page.next == next) throw PinsChanged()
        return copy(items = (items + page.items).distinctBy { it.key }, next = page.next)
    }

    fun confirmed(keys: Set<String>) = copy(
        checked = keys,
        items = items.sortedByDescending { it.key in keys },
    )
}

internal data class PinConfirmation(val checked: Set<String>, val showcase: ProfileShowcase?)

internal class PinsChanged : IllegalStateException(tr("置顶已在其他地方修改，请重新加载后再编辑。"))

/** GitHub's profile pins are separate from dashboard favorites and the automatic showcase. */
internal object ProfilePins {
    const val CACHE_GROUP = "profile-pin-candidates"
    private const val FIELDS = """
        __typename
        ... on Repository { databaseId nameWithOwner }
        ... on Gist { name files { name } }
    """
    private const val CURRENT = """
        login viewerCanChangePinnedItems pinnedItemsRemaining
        pinnedItems(first: 6) { totalCount nodes { $FIELDS } }
    """
    private const val PAGE = """
        query ProfilePinChoices(${'$'}after: String) {
          viewer {
            $CURRENT
            pinnableItems(first: 100, after: ${'$'}after) {
              pageInfo { hasNextPage endCursor }
              nodes { $FIELDS }
            }
          }
        }
    """
    private const val CONFIRM = "query ProfilePinsAfterSave { viewer { $CURRENT ${GitHub.SHOWCASE_FIELDS} } }"

    private fun invalid(): Nothing = throw ApiException(502, tr("无法读取 GitHub 主页置顶，请重试。"))

    private fun item(node: JsonObject): ProfilePin = when (node.str("__typename")) {
        "Repository" -> {
            val id = node.long("databaseId")?.takeIf { it > 0 } ?: invalid()
            ProfilePin("$id-Repository", node.str("nameWithOwner")?.takeIf { it.isNotBlank() } ?: invalid())
        }
        "Gist" -> {
            val hash = node.str("name")?.takeIf { it.isNotBlank() } ?: invalid()
            val file = node.arr("files")?.firstOrNull()?.str("name")?.takeIf { it.isNotBlank() }
            ProfilePin("gist:$hash", file ?: hash, gist = true, gistName = hash)
        }
        else -> invalid()
    }

    internal fun parse(root: JsonObject, login: String, currentOnly: Boolean = false): PinCatalog {
        if (!root.arr("errors").isNullOrEmpty()) invalid()
        val viewer = root.obj("data").obj("viewer") ?: invalid()
        if (!login.equals(viewer.str("login"), true) || viewer.bool("viewerCanChangePinnedItems") != true) invalid()
        val pins = viewer.obj("pinnedItems") ?: invalid()
        val pinned = pins.arr("nodes")?.map { item(it.jsonObject) } ?: invalid()
        val checked = pinned.mapTo(linkedSetOf()) { it.key }
        val remaining = viewer.int("pinnedItemsRemaining") ?: invalid()
        val limit = checked.size + remaining
        if (remaining < 0 || limit !in 1..6 || checked.size != pinned.size || checked.size != pins.int("totalCount")) invalid()
        if (currentOnly) return PinCatalog(pinned, checked, limit)
        val choices = viewer.obj("pinnableItems") ?: invalid()
        val items = choices.arr("nodes")?.map { item(it.jsonObject) } ?: invalid()
        val page = choices.obj("pageInfo") ?: invalid()
        val next = if (page.bool("hasNextPage") ?: invalid()) {
            page.str("endCursor")?.takeIf { it.isNotBlank() } ?: invalid()
        } else null
        return PinCatalog((pinned + items).distinctBy { it.key }, checked, limit, next)
    }

    private suspend fun query(account: StarListAccount, query: String, vars: Map<String, Any?>): JsonObject {
        fun checkAccount() {
            if (!account.matches(StarListAccount.current())) throw CancellationException("Account changed")
        }
        checkAccount()
        val root = Api.graphqlRoot(query, vars, force = true)
        checkAccount()
        return root
    }

    suspend fun load(account: StarListAccount, after: String? = null): PinCatalog {
        val root = query(account, PAGE, mapOf("after" to after))
        return withContext(Dispatchers.Default) { parse(root, account.login) }
    }

    // Reuse the confirmation response to update the cards, including the popular
    // repositories GitHub picks when the user removes the last pin.
    internal fun parseConfirmation(root: JsonObject, login: String): PinConfirmation {
        val pins = parse(root, login, currentOnly = true)
        val owner = root.obj("data").obj("viewer")
        val showcase = GitHub.parseOwnerShowcase(owner)?.takeIf { cards ->
            cards.hasPinnedItems == pins.checked.isNotEmpty() &&
                owner.obj("itemShowcase").obj("items").arr("nodes") != null &&
                (!cards.hasPinnedItems || cards.items.map { "${it.owner.login}/${it.name}" } ==
                    pins.items.filterNot { it.gist }.map { it.label })
        }
        return PinConfirmation(pins.checked, showcase)
    }

    suspend fun confirm(account: StarListAccount): PinConfirmation {
        val root = query(account, CONFIRM, emptyMap())
        return withContext(Dispatchers.Default) { parseConfirmation(root, account.login) }
    }
}
