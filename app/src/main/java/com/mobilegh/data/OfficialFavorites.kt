package com.mobilegh.data

import android.content.Context
import com.mobilegh.i18n.tr
import com.mobilegh.i18n.trf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put

enum class CloudFavoritesSupport { Unknown, Supported, Unavailable }

data class CloudFavoritesState(
    val login: String? = null,
    val support: CloudFavoritesSupport = CloudFavoritesSupport.Unknown,
    val syncing: Boolean = false,
    val syncedAtMs: Long = 0L,
    val lastError: String? = null,
    val items: List<PinnedRepo> = emptyList(),
)

data class FavoriteWriteResult(
    val added: Boolean,
    val syncedToCloud: Boolean,
)

internal class OfficialFavoritesUnavailableException(message: String) : IllegalStateException(message)

/**
 * 与官方 GitHub Android 客户端（com.github.android v1.289.1）完全一致的首页收藏（Favorites）云端同步协议。
 *
 * 官方实际接口：
 * - 查询：`query PinnedItems($pinnedItemsCount: Int = 25)` → `viewer.dashboardPinnedItems`
 * - 单条新增：`mutation AddPinnedItem($itemId: ID!)` → `createUserDashboardPin`
 * - 单条移除：`mutation RemovePinnedItem($itemId: ID!)` → `deleteUserDashboardPin`
 * - 全量替换/排序：`mutation UpdatePinnedItems($itemIds: [ID!]!, $pinnedItemsCount: Int = 25)` → `updateUserDashboardPins`
 *
 * 所有请求支持离线注入测试，并按账号身份（login + generation）严格隔离。
 */
internal class OfficialFavoritesClient(
    private val activeAccount: () -> StarListAccount?,
    private val request: suspend (StarListAccount, String, JsonObject) -> JsonObject,
) {
    companion object {
        const val MAX_FAVORITES = HomeLayout.MAX_FAVORITES
        private val OWNER_RE = Regex("[A-Za-z0-9-]{1,39}")
        private val NAME_RE = Regex("[A-Za-z0-9_.-]{1,100}")

        private const val REPO_NODE_FIELDS = """
            id
            name
            description
            stargazerCount
            forkCount
            isPrivate
            primaryLanguage { name color }
            owner { login avatarUrl }
        """

        internal const val FETCH_QUERY = """
            query PinnedItems(${'$'}pinnedItemsCount: Int = $MAX_FAVORITES) {
              viewer {
                login
                dashboardPinnedItems(first: ${'$'}pinnedItemsCount) {
                  nodes {
                    __typename
                    ... on Repository { $REPO_NODE_FIELDS }
                  }
                }
              }
            }
        """

        internal const val ADD_MUTATION = """
            mutation AddPinnedItem(${'$'}itemId: ID!) {
              createUserDashboardPin(input: { itemId: ${'$'}itemId }) {
                clientMutationId
              }
            }
        """

        internal const val REMOVE_MUTATION = """
            mutation RemovePinnedItem(${'$'}itemId: ID!) {
              deleteUserDashboardPin(input: { itemId: ${'$'}itemId }) {
                clientMutationId
              }
            }
        """

        internal const val UPDATE_ALL_MUTATION = """
            mutation UpdatePinnedItems(${'$'}itemIds: [ID!]!, ${'$'}pinnedItemsCount: Int = $MAX_FAVORITES) {
              updateUserDashboardPins(input: { itemIds: ${'$'}itemIds }) {
                user {
                  login
                  dashboardPinnedItems(first: ${'$'}pinnedItemsCount) {
                    nodes {
                      __typename
                      ... on Repository { $REPO_NODE_FIELDS }
                    }
                  }
                }
              }
            }
        """

        internal const val REPO_NODE_ID_QUERY = """
            query MobileGHRepoNodeId(${'$'}owner: String!, ${'$'}name: String!) {
              repository(owner: ${'$'}owner, name: ${'$'}name) {
                id
                name
                owner { login }
              }
            }
        """

        internal fun isSchemaUnavailableMessage(message: String): Boolean {
            val low = message.lowercase()
            val mentionsField = low.contains("dashboardpinneditems") ||
                low.contains("createuserdashboardpin") ||
                low.contains("deleteuserdashboardpin") ||
                low.contains("updateuserdashboardpins")
            return mentionsField && (
                low.contains("doesn't exist") ||
                    low.contains("does not exist") ||
                    low.contains("undefined") ||
                    low.contains("unknown")
                )
        }

        internal fun parseNodes(connection: JsonObject?): List<PinnedRepo> {
            val nodes = connection?.get("nodes") as? JsonArray ?: return emptyList()
            val seen = HashSet<String>()
            val out = ArrayList<PinnedRepo>(nodes.size)
            for (element in nodes) {
                val obj = element as? JsonObject ?: continue
                val typename = (obj["__typename"] as? JsonPrimitive)?.contentOrNull
                if (typename != null && typename != "Repository") continue
                val name = (obj["name"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
                val ownerObj = obj["owner"] as? JsonObject
                val ownerLogin = (ownerObj?.get("login") as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
                if (name.isBlank() || ownerLogin.isBlank()) continue
                val key = "$ownerLogin/$name".lowercase()
                if (!seen.add(key)) continue
                val langObj = obj["primaryLanguage"] as? JsonObject
                val langName = (langObj?.get("name") as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
                val langColor = (langObj?.get("color") as? JsonPrimitive)?.contentOrNull
                out += PinnedRepo(
                    id = (obj["id"] as? JsonPrimitive)?.contentOrNull.orEmpty(),
                    name = name,
                    owner = GqlOwner(
                        login = ownerLogin,
                        avatarUrl = (ownerObj?.get("avatarUrl") as? JsonPrimitive)?.contentOrNull.orEmpty(),
                    ),
                    description = (obj["description"] as? JsonPrimitive)?.contentOrNull,
                    stargazerCount = (obj["stargazerCount"] as? JsonPrimitive)?.intOrNull ?: 0,
                    forkCount = (obj["forkCount"] as? JsonPrimitive)?.intOrNull ?: 0,
                    isPrivate = (obj["isPrivate"] as? JsonPrimitive)?.booleanOrNull == true,
                    primaryLanguage = langName?.let { GqlLang(it, langColor) },
                )
                if (out.size >= MAX_FAVORITES) break
            }
            return out
        }
    }

    private fun checkAccount(account: StarListAccount) {
        check(account.matches(activeAccount())) { tr("账号已切换或退出") }
    }

    private suspend fun call(account: StarListAccount, query: String, vars: JsonObject): JsonObject {
        currentCoroutineContext().ensureActive()
        checkAccount(account)
        val data = request(account, query, vars)
        currentCoroutineContext().ensureActive()
        checkAccount(account)
        return data
    }

    suspend fun fetch(account: StarListAccount): List<PinnedRepo> {
        val data = call(account, FETCH_QUERY, buildJsonObject { put("pinnedItemsCount", MAX_FAVORITES) })
        val viewer = data["viewer"] as? JsonObject ?: error(tr("未能完整加载 GitHub 收藏，请刷新后再试"))
        val login = (viewer["login"] as? JsonPrimitive)?.contentOrNull.orEmpty()
        require(login.equals(account.login, ignoreCase = true)) { tr("GitHub 收藏属于其他账号，请检查登录账号") }
        return parseNodes(viewer["dashboardPinnedItems"] as? JsonObject)
    }

    suspend fun addPin(account: StarListAccount, itemId: String) {
        require(itemId.isNotBlank()) { tr("无法识别所选仓库，请刷新后重新选择") }
        call(account, ADD_MUTATION, buildJsonObject { put("itemId", itemId) })
    }

    suspend fun removePin(account: StarListAccount, itemId: String) {
        require(itemId.isNotBlank()) { tr("无法识别所选仓库，请刷新后重新选择") }
        call(account, REMOVE_MUTATION, buildJsonObject { put("itemId", itemId) })
    }

    suspend fun updatePins(account: StarListAccount, itemIds: List<String>): List<PinnedRepo> {
        val clean = itemIds.filter { it.isNotBlank() }.distinct().take(MAX_FAVORITES)
        val data = call(
            account,
            UPDATE_ALL_MUTATION,
            buildJsonObject {
                put("itemIds", JsonArray(clean.map(::JsonPrimitive)))
                put("pinnedItemsCount", MAX_FAVORITES)
            },
        )
        val user = (data["updateUserDashboardPins"] as? JsonObject)?.get("user") as? JsonObject
            ?: error(tr("无法确认收藏顺序是否已更新，请刷新查看"))
        val login = (user["login"] as? JsonPrimitive)?.contentOrNull.orEmpty()
        require(login.equals(account.login, ignoreCase = true)) { tr("GitHub 收藏属于其他账号，请检查登录账号") }
        return parseNodes(user["dashboardPinnedItems"] as? JsonObject)
    }

    suspend fun resolveNodeId(account: StarListAccount, owner: String, name: String): String {
        require(OWNER_RE.matches(owner) && NAME_RE.matches(name)) { tr("无效的仓库名") }
        val data = call(account, REPO_NODE_ID_QUERY, buildJsonObject { put("owner", owner); put("name", name) })
        val repo = data["repository"] as? JsonObject ?: error(trf("找不到仓库 {0}/{1}", owner, name))
        return (repo["id"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
            ?: error(trf("无法确认仓库 {0}/{1} 的信息，请刷新后重试", owner, name))
    }
}

/**
 * 首页收藏仓库云端双向同步中枢：
 * - 拉取：读取 GitHub 官方 `viewer.dashboardPinnedItems` 并同步至 [HomePrefs]（首次迁移且云端为空时自动上传本机旧收藏，避免丢失）。
 * - 写入：增删改序直接调用官方 `createUserDashboardPin` / `deleteUserDashboardPin` / `updateUserDashboardPins`，
 *   与官方 GitHub Android / iOS 客户端实时双向互通。
 * - 兜底：若当前登录为无官方私域权限的普通 PAT 且未启用本机 2FA 授权，自动平滑降级为本机模式而不报错打断。
 */
object OfficialFavorites {
    private const val SYNC_TTL_MS = 30_000L
    private val SCHEMA_HINTS = listOf(
        "dashboardPinnedItems",
        "createUserDashboardPin",
        "deleteUserDashboardPin",
        "updateUserDashboardPins",
    )
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val syncMutex = Mutex()
    private val writeMutex = Mutex()

    private val mutableState = MutableStateFlow(CloudFavoritesState())
    val state = mutableState.asStateFlow()

    private val client = OfficialFavoritesClient(StarListAccount::current, ::graphql)

    fun init(context: Context) {
        MobileGraphQL.init(context)
    }

    private suspend fun graphql(account: StarListAccount, query: String, vars: JsonObject): JsonObject = try {
        MobileGraphQL.execute(
            account = account,
            query = query,
            variables = vars,
            schemaHints = SCHEMA_HINTS,
            fallbackError = tr("GitHub 收藏同步失败"),
        )
    } catch (e: MobileGraphQLUnavailableException) {
        throw OfficialFavoritesUnavailableException(e.message.orEmpty())
    }

    private fun resetIfAccountChanged(login: String?) {
        if (!mutableState.value.login.equals(login, ignoreCase = true)) {
            mutableState.value = CloudFavoritesState(login = login)
        }
    }

    fun syncAsync(force: Boolean = false) {
        scope.launch { runCatching { syncFromCloud(force = force) } }
    }

    /** 从 GitHub 官方云端拉取收藏仓库列表，并在首次升级且云端为空时无损迁移本机收藏。 */
    suspend fun syncFromCloud(force: Boolean = false): CloudFavoritesState = syncMutex.withLock {
        val account = StarListAccount.current() ?: run {
            mutableState.value = CloudFavoritesState()
            return@withLock mutableState.value
        }
        resetIfAccountChanged(account.login)
        val cur = mutableState.value
        val now = System.currentTimeMillis()
        if (!force && cur.support == CloudFavoritesSupport.Supported && cur.syncedAtMs > 0L && now - cur.syncedAtMs < SYNC_TTL_MS) {
            return@withLock cur
        }
        mutableState.value = cur.copy(login = account.login, syncing = true, lastError = null)
        try {
            val remote = client.fetch(account)
            if (!account.matches(StarListAccount.current())) return@withLock mutableState.value
            val local = HomePrefs.layout()
            val finalItems = if (!force && !local.cloudFavoritesSynced && remote.isEmpty() && local.favorites.isNotEmpty()) {
                // 升级前已有本机收藏而官方云端为空：主动上传一次，实现无损双向对齐
                val resolved = resolveAllNodeIds(account, local.favorites)
                if (resolved.isNotEmpty()) {
                    client.updatePins(account, resolved.mapNotNull { it.nodeId })
                } else {
                    remote
                }
            } else {
                remote
            }
            if (!account.matches(StarListAccount.current())) return@withLock mutableState.value
            HomePrefs.applyCloudFavorites(finalItems.map { it.toFavoriteRepo() })
            val next = CloudFavoritesState(
                login = account.login,
                support = CloudFavoritesSupport.Supported,
                syncing = false,
                syncedAtMs = System.currentTimeMillis(),
                lastError = null,
                items = finalItems,
            )
            mutableState.value = next
            next
        } catch (cancelled: CancellationException) {
            mutableState.value = mutableState.value.copy(syncing = false)
            throw cancelled
        } catch (_: OfficialFavoritesUnavailableException) {
            val next = mutableState.value.copy(
                login = account.login,
                support = CloudFavoritesSupport.Unavailable,
                syncing = false,
                lastError = null,
            )
            mutableState.value = next
            next
        } catch (failure: Exception) {
            val next = mutableState.value.copy(
                login = account.login,
                syncing = false,
                lastError = failure.networkHint() ?: failure.message ?: tr("无法同步 GitHub 收藏，请稍后重试"),
            )
            mutableState.value = next
            next
        }
    }

    /** 切换单个仓库的收藏状态：先更新本机，再同步至官方 `createUserDashboardPin` / `deleteUserDashboardPin`。 */
    suspend fun toggle(owner: String, name: String, nodeId: String? = null): FavoriteWriteResult {
        val currentlyFavorite = HomePrefs.layout().isFavorite(owner, name)
        return if (currentlyFavorite) {
            remove(owner, name, nodeId)
            FavoriteWriteResult(added = false, syncedToCloud = mutableState.value.support == CloudFavoritesSupport.Supported)
        } else {
            add(owner, name, nodeId)
            FavoriteWriteResult(added = true, syncedToCloud = mutableState.value.support == CloudFavoritesSupport.Supported)
        }
    }

    suspend fun add(owner: String, name: String, nodeId: String? = null): Boolean = writeMutex.withLock {
        val account = StarListAccount.current() ?: error(tr("请先登录 GitHub"))
        resetIfAccountChanged(account.login)
        val before = HomePrefs.layout().favorites
        if (before.any { it.fullName.equals("$owner/$name", ignoreCase = true) }) {
            return@withLock mutableState.value.support == CloudFavoritesSupport.Supported
        }
        require(before.size < HomeLayout.MAX_FAVORITES) { trf("首页最多收藏 {0} 个仓库", HomeLayout.MAX_FAVORITES) }
        val resolvedId = nodeId?.takeIf { it.isNotBlank() }
            ?: mutableState.value.items.firstOrNull { it.matchesRepo(owner, name) }?.id?.takeIf { it.isNotBlank() }
        HomePrefs.toggleFavorite(owner, name, resolvedId)
        if (mutableState.value.support == CloudFavoritesSupport.Unavailable) return@withLock false
        try {
            val itemId = resolvedId ?: client.resolveNodeId(account, owner, name)
            client.addPin(account, itemId)
            if (account.matches(StarListAccount.current())) {
                val updated = HomePrefs.layout().favorites.map {
                    if (it.fullName.equals("$owner/$name", ignoreCase = true)) it.copy(nodeId = itemId) else it
                }
                HomePrefs.applyCloudFavorites(updated)
                val refreshed = runCatching { client.fetch(account) }.getOrNull()
                mutableState.value = mutableState.value.copy(
                    login = account.login,
                    support = CloudFavoritesSupport.Supported,
                    syncedAtMs = System.currentTimeMillis(),
                    lastError = null,
                    items = refreshed ?: mutableState.value.items,
                )
            }
            true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: OfficialFavoritesUnavailableException) {
            mutableState.value = mutableState.value.copy(login = account.login, support = CloudFavoritesSupport.Unavailable, lastError = null)
            false
        } catch (failure: Exception) {
            if (account.matches(StarListAccount.current())) HomePrefs.setFavorites(before)
            throw failure
        }
    }

    suspend fun remove(owner: String, name: String, nodeId: String? = null): Boolean = writeMutex.withLock {
        val account = StarListAccount.current() ?: error(tr("请先登录 GitHub"))
        resetIfAccountChanged(account.login)
        val before = HomePrefs.layout().favorites
        val existing = before.firstOrNull { it.fullName.equals("$owner/$name", ignoreCase = true) } ?: return@withLock false
        val knownId = nodeId?.takeIf { it.isNotBlank() }
            ?: existing.nodeId?.takeIf { it.isNotBlank() }
            ?: mutableState.value.items.firstOrNull { it.matchesRepo(owner, name) }?.id?.takeIf { it.isNotBlank() }
        HomePrefs.removeFavorite(existing)
        val prevItems = mutableState.value.items
        mutableState.value = mutableState.value.copy(items = prevItems.filterNot { it.matchesRepo(owner, name) })
        if (mutableState.value.support == CloudFavoritesSupport.Unavailable) return@withLock false
        try {
            val itemId = knownId ?: client.resolveNodeId(account, existing.owner, existing.name)
            client.removePin(account, itemId)
            mutableState.value = mutableState.value.copy(
                login = account.login,
                support = CloudFavoritesSupport.Supported,
                syncedAtMs = System.currentTimeMillis(),
                lastError = null,
            )
            true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: OfficialFavoritesUnavailableException) {
            mutableState.value = mutableState.value.copy(login = account.login, support = CloudFavoritesSupport.Unavailable, lastError = null)
            false
        } catch (failure: Exception) {
            if (account.matches(StarListAccount.current())) {
                HomePrefs.setFavorites(before)
                mutableState.value = mutableState.value.copy(items = prevItems)
            }
            throw failure
        }
    }

    suspend fun restore(index: Int, repo: FavoriteRepo): Boolean {
        HomePrefs.restoreFavorite(index, repo)
        return pushCurrentOrder()
    }

    suspend fun move(fromIndex: Int, toIndex: Int): Boolean {
        HomePrefs.moveFavoriteTo(fromIndex, toIndex)
        return pushCurrentOrder()
    }

    suspend fun moveBy(index: Int, delta: Int): Boolean {
        HomePrefs.moveFavorite(index, delta)
        return pushCurrentOrder()
    }

    /** 将给定收藏全量同步至 GitHub 官方云端（`updateUserDashboardPins`），并刷新本地与富卡片缓存。 */
    suspend fun replaceAll(favorites: List<FavoriteRepo>): Boolean = writeMutex.withLock {
        val account = StarListAccount.current() ?: error(tr("请先登录 GitHub"))
        resetIfAccountChanged(account.login)
        val before = HomePrefs.layout().favorites
        HomePrefs.setFavorites(favorites)
        if (mutableState.value.support == CloudFavoritesSupport.Unavailable) return@withLock false
        try {
            val resolved = resolveAllNodeIds(account, HomePrefs.layout().favorites)
            val confirmed = client.updatePins(account, resolved.mapNotNull { it.nodeId })
            if (account.matches(StarListAccount.current())) {
                HomePrefs.applyCloudFavorites(confirmed.map { it.toFavoriteRepo() })
                mutableState.value = CloudFavoritesState(
                    login = account.login,
                    support = CloudFavoritesSupport.Supported,
                    syncing = false,
                    syncedAtMs = System.currentTimeMillis(),
                    lastError = null,
                    items = confirmed,
                )
            }
            true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: OfficialFavoritesUnavailableException) {
            mutableState.value = mutableState.value.copy(login = account.login, support = CloudFavoritesSupport.Unavailable, lastError = null)
            false
        } catch (failure: Exception) {
            if (account.matches(StarListAccount.current())) HomePrefs.setFavorites(before)
            throw failure
        }
    }

    /** 将当前本机收藏顺序同步推送到官方云端（拖拽排序、上移/下移、撤销移除后调用）。 */
    suspend fun pushCurrentOrder(): Boolean = writeMutex.withLock {
        val account = StarListAccount.current() ?: return@withLock false
        resetIfAccountChanged(account.login)
        if (mutableState.value.support == CloudFavoritesSupport.Unavailable) return@withLock false
        val desired = HomePrefs.layout().favorites
        try {
            val resolved = resolveAllNodeIds(account, desired)
            val confirmed = client.updatePins(account, resolved.mapNotNull { it.nodeId })
            if (account.matches(StarListAccount.current())) {
                HomePrefs.applyCloudFavorites(confirmed.map { it.toFavoriteRepo() })
                mutableState.value = CloudFavoritesState(
                    login = account.login,
                    support = CloudFavoritesSupport.Supported,
                    syncing = false,
                    syncedAtMs = System.currentTimeMillis(),
                    lastError = null,
                    items = confirmed,
                )
            }
            true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: OfficialFavoritesUnavailableException) {
            mutableState.value = mutableState.value.copy(login = account.login, support = CloudFavoritesSupport.Unavailable, lastError = null)
            false
        } catch (failure: Exception) {
            mutableState.value = mutableState.value.copy(lastError = failure.networkHint() ?: failure.message)
            throw failure
        }
    }

    private suspend fun resolveAllNodeIds(account: StarListAccount, list: List<FavoriteRepo>): List<FavoriteRepo> = coroutineScope {
        val cachedByName = mutableState.value.items.associateBy { "${it.owner.login}/${it.name}".lowercase() }
        list.map { fav ->
            async {
                val known = fav.nodeId?.takeIf { it.isNotBlank() }
                    ?: cachedByName[fav.fullName.lowercase()]?.id?.takeIf { it.isNotBlank() }
                if (known != null) fav.copy(nodeId = known)
                else runCatching { fav.copy(nodeId = client.resolveNodeId(account, fav.owner, fav.name)) }.getOrNull()
            }
        }.awaitAll().filterNotNull()
    }

    /** 将已知云端卡片元数据与本机收藏列表对齐（即使网络尚未回来也能先展示本机收藏）。 */
    fun displayCards(favorites: List<FavoriteRepo>, cloudItems: List<PinnedRepo>): List<PinnedRepo> {
        if (favorites.isEmpty()) return emptyList()
        val byName = cloudItems.associateBy { "${it.owner.login}/${it.name}".lowercase() }
        return favorites.map { fav ->
            byName[fav.fullName.lowercase()] ?: PinnedRepo(
                id = fav.nodeId.orEmpty(),
                name = fav.name,
                owner = GqlOwner(login = fav.owner, avatarUrl = "https://avatars.githubusercontent.com/${fav.owner}"),
            )
        }
    }
}

private fun PinnedRepo.toFavoriteRepo(): FavoriteRepo =
    FavoriteRepo(owner = owner.login, name = name, nodeId = id.takeIf { it.isNotBlank() })

private fun PinnedRepo.matchesRepo(owner: String, name: String): Boolean =
    this.owner.login.equals(owner, ignoreCase = true) && this.name.equals(name, ignoreCase = true)
