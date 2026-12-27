package com.mobilegh.data

import com.mobilegh.i18n.tr
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

data class OfficialNavLink(
    val identifier: String,
    val hidden: Boolean,
)

data class OfficialSearchShortcut(
    val id: String,
    val name: String,
    val query: String,
    val description: String? = null,
    val searchType: String = "ISSUES",
    val icon: String = "TELESCOPE",
    val color: String = "GREEN",
    val scopingRepository: String? = null,
)

data class OfficialDashboardSnapshot(
    val login: String,
    val navLinks: List<OfficialNavLink>,
    val shortcuts: List<OfficialSearchShortcut>,
)

data class CloudDashboardState(
    val login: String? = null,
    val support: MobileCloudSupport = MobileCloudSupport.Unknown,
    val syncing: Boolean = false,
    val syncedAtMs: Long = 0L,
    val lastError: String? = null,
    val navLinks: List<OfficialNavLink> = emptyList(),
    val shortcuts: List<OfficialSearchShortcut> = emptyList(),
)

data class SearchShortcutWriteResult(
    val saved: SavedSearch,
    val syncedToCloud: Boolean,
)

/**
 * 与官方 GitHub Android 客户端一致的首页 Dashboard 同步协议：
 * - 入口顺序与显隐：`viewer.dashboard.navLinks` + `updateUserDashboardNavLinks`
 * - 搜索快捷键：`viewer.dashboard.shortcuts` + `createDashboardSearchShortcut` / `removeDashboardSearchShortcut` / `moveDashboardSearchShortcut`
 */
internal class OfficialDashboardClient(
    private val activeAccount: () -> StarListAccount?,
    private val request: suspend (StarListAccount, String, JsonObject) -> JsonObject,
) {
    companion object {
        internal val SCHEMA_HINTS = listOf(
            "dashboard",
            "navLinks",
            "updateUserDashboardNavLinks",
            "createDashboardSearchShortcut",
            "updateDashboardSearchShortcut",
            "removeDashboardSearchShortcut",
            "moveDashboardSearchShortcut",
            "setDashboardSearchShortcuts",
        )

        /** 官方 7 项导航标识中与 MobileGH 内置入口的精确映射（DISCUSSIONS 保留在云端顺序中不丢失）。 */
        internal val OFFICIAL_TO_BUILTIN: Map<String, BuiltinShortcut> = linkedMapOf(
            "ISSUES" to BuiltinShortcut.Issues,
            "PULL_REQUESTS" to BuiltinShortcut.Pulls,
            "PROJECTS" to BuiltinShortcut.Projects,
            "REPOSITORIES" to BuiltinShortcut.Repos,
            "ORGANIZATIONS" to BuiltinShortcut.Orgs,
            "STARRED" to BuiltinShortcut.Stars,
        )

        internal val BUILTIN_TO_OFFICIAL: Map<String, String> =
            OFFICIAL_TO_BUILTIN.entries.associate { (official, builtin) -> builtin.id to official }

        internal val DEFAULT_OFFICIAL_ORDER = listOf(
            "ISSUES",
            "PULL_REQUESTS",
            "DISCUSSIONS",
            "PROJECTS",
            "REPOSITORIES",
            "ORGANIZATIONS",
            "STARRED",
        )

        internal const val FETCH_QUERY = """
            query OfficialDashboard {
              viewer {
                login
                dashboard {
                  navLinks {
                    identifier
                    hidden
                  }
                  shortcuts(first: 25) {
                    nodes {
                      id
                      name
                      query
                      description
                      searchType
                      icon
                      color
                      scopingRepository { nameWithOwner }
                    }
                  }
                }
              }
            }
        """

        internal const val UPDATE_NAV_LINKS_MUTATION = """
            mutation UpdateUserDashboardNavLinks(
              ${'$'}sortedLinks: [UserDashboardNavLinkIdentifier!]!,
              ${'$'}hiddenLinks: [UserDashboardNavLinkIdentifier!]
            ) {
              updateUserDashboardNavLinks(input: { sortedLinks: ${'$'}sortedLinks, hiddenLinks: ${'$'}hiddenLinks }) {
                clientMutationId
              }
            }
        """

        internal const val CREATE_SHORTCUT_MUTATION = """
            mutation CreateDashboardSearchShortcut(
              ${'$'}name: String!,
              ${'$'}query: String!,
              ${'$'}searchType: SearchShortcutType!,
              ${'$'}icon: SearchShortcutIcon!,
              ${'$'}color: SearchShortcutColor!,
              ${'$'}scopingRepository: RepositoryNameWithOwner
            ) {
              createDashboardSearchShortcut(input: {
                name: ${'$'}name,
                query: ${'$'}query,
                searchType: ${'$'}searchType,
                icon: ${'$'}icon,
                color: ${'$'}color,
                scopingRepository: ${'$'}scopingRepository
              }) {
                searchShortcut {
                  id
                  name
                  query
                  description
                  searchType
                  icon
                  color
                  scopingRepository { nameWithOwner }
                }
              }
            }
        """

        internal const val REMOVE_SHORTCUT_MUTATION = """
            mutation RemoveDashboardSearchShortcut(${'$'}shortcutId: ID!) {
              removeDashboardSearchShortcut(input: { shortcutId: ${'$'}shortcutId }) {
                clientMutationId
              }
            }
        """

        internal const val MOVE_SHORTCUT_MUTATION = """
            mutation MoveDashboardSearchShortcut(${'$'}shortcutId: ID!, ${'$'}afterShortcutId: ID) {
              moveDashboardSearchShortcut(input: { shortcutId: ${'$'}shortcutId, afterShortcutId: ${'$'}afterShortcutId }) {
                clientMutationId
              }
            }
        """

        internal fun mapLocalIconToCloud(icon: String): String = when (icon) {
            "issue" -> "ISSUE_OPENED"
            "pr" -> "GIT_PULL_REQUEST"
            "bug" -> "BUG"
            "tag" -> "BOOKMARK"
            "milestone" -> "CALENDAR"
            "mention" -> "MENTION"
            "eye" -> "EYE"
            "flame" -> "FLAME"
            "zap" -> "ZAP"
            "star" -> "STAR"
            "bookmark" -> "BOOKMARK"
            else -> "TELESCOPE"
        }

        internal fun mapCloudIconToLocal(icon: String?): String = when (icon?.uppercase()) {
            "ISSUE_OPENED" -> "issue"
            "GIT_PULL_REQUEST" -> "pr"
            "BUG" -> "bug"
            "CALENDAR" -> "milestone"
            "MENTION" -> "mention"
            "EYE" -> "eye"
            "FLAME" -> "flame"
            "ZAP" -> "zap"
            "STAR" -> "star"
            "BOOKMARK" -> "bookmark"
            else -> "search"
        }

        /** 解析 GitHub 搜索快捷键的查询字符串为 MobileGH 的 [IssueQuery]，尽量还原状态/归属/标签/仓库与关键词。 */
        internal fun parseCloudQuery(
            rawQuery: String,
            searchType: String?,
            scopingRepository: String?,
        ): IssueQuery {
            val tokens = tokenizeSearch(rawQuery)
            var pulls = searchType.equals("PULL_REQUESTS", ignoreCase = true)
            var repo = scopingRepository?.trim()?.takeIf { it.isNotBlank() }
            var state = IssueStateFilter.All
            var involves: Involvement? = null
            var author: String? = null
            var assignee: String? = null
            val labels = mutableListOf<String>()
            var milestone: String? = null
            var review: ReviewFilter? = null
            var draft: Boolean? = null
            var language: String? = null
            val textParts = mutableListOf<String>()

            for (token in tokens) {
                val low = token.lowercase()
                when {
                    low == "is:pr" || low == "type:pr" -> pulls = true
                    low == "is:issue" || low == "type:issue" -> pulls = false
                    low == "is:open" || low == "state:open" -> state = IssueStateFilter.Open
                    low == "is:closed" || low == "state:closed" -> state = IssueStateFilter.Closed
                    low == "archived:false" -> Unit
                    low == "author:@me" -> involves = Involvement.Created
                    low == "assignee:@me" -> involves = Involvement.Assigned
                    low == "mentions:@me" -> involves = Involvement.Mentioned
                    low == "involves:@me" -> involves = Involvement.Involved
                    low == "review-requested:@me" -> {
                        pulls = true
                        involves = Involvement.ReviewRequested
                    }
                    low == "review:required" -> review = ReviewFilter.Required
                    low == "review:approved" -> review = ReviewFilter.Approved
                    low == "review:changes_requested" -> review = ReviewFilter.ChangesRequested
                    low == "draft:true" || low == "is:draft" -> draft = true
                    low == "draft:false" -> draft = false
                    low.startsWith("repo:") -> repo = unquote(token.substring(5))
                    low.startsWith("author:") -> author = unquote(token.substring(7))
                    low.startsWith("assignee:") -> assignee = unquote(token.substring(9))
                    low.startsWith("label:") -> unquote(token.substring(6)).takeIf { it.isNotBlank() }?.let(labels::add)
                    low.startsWith("milestone:") -> milestone = unquote(token.substring(10))
                    low.startsWith("language:") -> language = unquote(token.substring(9))
                    else -> textParts += token
                }
            }

            return IssueQuery(
                pulls = pulls,
                repo = repo,
                state = state,
                author = author,
                assignee = assignee,
                labels = labels,
                milestone = milestone,
                review = review,
                draft = draft,
                text = textParts.joinToString(" "),
                involves = involves,
                language = language,
            ).normalized()
        }

        private fun tokenizeSearch(input: String): List<String> {
            val out = mutableListOf<String>()
            val cur = StringBuilder()
            var inQuotes = false
            for (ch in input.trim()) {
                when {
                    ch == '"' -> {
                        inQuotes = !inQuotes
                        cur.append(ch)
                    }
                    ch.isWhitespace() && !inQuotes -> {
                        if (cur.isNotEmpty()) {
                            out += cur.toString()
                            cur.clear()
                        }
                    }
                    else -> cur.append(ch)
                }
            }
            if (cur.isNotEmpty()) out += cur.toString()
            return out
        }

        private fun unquote(value: String): String =
            value.trim().removePrefix("\"").removeSuffix("\"").trim()

        /**
         * 将云端 `navLinks` 合并进本机 [HomeLayout.slots]：
         * - 仅重排并更新与官方映射的 6 个入口的顺序与显隐；
         * - 保留所有 MobileGH 扩展入口和保存的搜索在原相对槽位。
         */
        internal fun mergeNavLinks(
            currentSlots: List<ShortcutSlot>,
            cloudLinks: List<OfficialNavLink>,
        ): List<ShortcutSlot> {
            val mappedCloud = cloudLinks.mapNotNull { link ->
                val builtin = OFFICIAL_TO_BUILTIN[link.identifier] ?: return@mapNotNull null
                ShortcutSlot(builtin.id, visible = !link.hidden)
            }.distinctBy { it.id }
            if (mappedCloud.isEmpty()) return currentSlots

            val mappedIds = mappedCloud.mapTo(HashSet()) { it.id }
            val result = currentSlots.toMutableList()
            val mappedIndices = result.indices.filter { result[it].id in mappedIds }
            val cloudById = mappedCloud.associateBy { it.id }

            // 将已存在于本地的官方槽位按云端顺序回填到原有槽位，避免打乱 MobileGH 自定义入口的相对位置
            val orderedExisting = mappedCloud.filter { slot -> mappedIndices.any { result[it].id == slot.id } }
            mappedIndices.forEachIndexed { idx, slotIndex ->
                if (idx < orderedExisting.size) {
                    result[slotIndex] = orderedExisting[idx]
                }
            }
            // 补充本地缺失的官方入口
            val presentIds = result.mapTo(HashSet()) { it.id }
            for (slot in mappedCloud) {
                if (slot.id !in presentIds) result += slot
            }
            return result.map { slot -> cloudById[slot.id] ?: slot }
        }

        /**
         * 从当前本机布局提取要写回云端的 `(sortedLinks, hiddenLinks)`：
         * 保留 `DISCUSSIONS` 等 MobileGH 未暴露的官方入口原有顺序与隐藏状态，避免覆盖官方 App 设置。
         */
        internal fun extractNavLinks(
            currentSlots: List<ShortcutSlot>,
            lastCloudLinks: List<OfficialNavLink>,
        ): Pair<List<String>, List<String>> {
            val localOrdered = currentSlots.mapNotNull { slot ->
                val official = BUILTIN_TO_OFFICIAL[slot.id] ?: return@mapNotNull null
                OfficialNavLink(official, hidden = !slot.visible)
            }.distinctBy { it.identifier }
            val localById = localOrdered.associateBy { it.identifier }

            val baseOrder = if (lastCloudLinks.isNotEmpty()) {
                lastCloudLinks.map { it.identifier }.distinct()
            } else {
                DEFAULT_OFFICIAL_ORDER
            }
            val lastCloudById = lastCloudLinks.associateBy { it.identifier }

            val sorted = mutableListOf<String>()
            val localQueue = ArrayDeque(localOrdered.map { it.identifier })
            for (id in baseOrder) {
                if (id in localById) {
                    if (localQueue.isNotEmpty()) sorted += localQueue.removeFirst()
                } else {
                    sorted += id
                }
            }
            while (localQueue.isNotEmpty()) {
                val id = localQueue.removeFirst()
                if (id !in sorted) sorted += id
            }
            for (defaultId in DEFAULT_OFFICIAL_ORDER) {
                if (defaultId !in sorted) sorted += defaultId
            }

            val hidden = sorted.filter { id ->
                localById[id]?.hidden ?: lastCloudById[id]?.hidden ?: false
            }
            return sorted to hidden
        }

        /**
         * 合并云端快捷键与本机 [SavedSearch]：
         * - 已带 `cloudId` 的条目以云端为准（云端删除则本机同步移除）；
         * - 尚未上云的纯本地条目保留在末尾（首次同步时由上层决定是否上传）。
         */
        internal fun mergeShortcuts(
            localSearches: List<SavedSearch>,
            cloudShortcuts: List<OfficialSearchShortcut>,
        ): List<SavedSearch> {
            val localByCloudId = localSearches.mapNotNull { s -> s.cloudId?.let { it to s } }.toMap()
            val mergedCloud = cloudShortcuts.map { remote ->
                val existing = localByCloudId[remote.id]
                val cleanName = remote.name.trim().take(HomeLayout.MAX_NAME).ifBlank { remote.id.take(12) }
                SavedSearch(
                    id = existing?.id ?: "gh_${remote.id}",
                    name = cleanName,
                    icon = mapCloudIconToLocal(remote.icon),
                    query = parseCloudQuery(remote.query, remote.searchType, remote.scopingRepository),
                    cloudId = remote.id,
                    rawQuery = remote.query,
                    searchType = remote.searchType,
                )
            }
            val localOnly = localSearches.filter { it.cloudId.isNullOrBlank() }
            return (mergedCloud + localOnly)
                .distinctBy { it.id }
                .take(HomeLayout.MAX_SEARCHES)
        }

        internal fun parseSnapshot(data: JsonObject): OfficialDashboardSnapshot {
            val viewer = data["viewer"] as? JsonObject ?: error(tr("未能完整加载 GitHub 首页设置，请刷新后再试"))
            val login = (viewer["login"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
            val dashboard = viewer["dashboard"] as? JsonObject ?: error(tr("找不到 GitHub 首页设置，请刷新后再试"))
            val navLinks = (dashboard["navLinks"] as? JsonArray).orEmpty().mapNotNull { elem ->
                val obj = elem as? JsonObject ?: return@mapNotNull null
                val id = (obj["identifier"] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotBlank() }
                    ?: return@mapNotNull null
                val hidden = (obj["hidden"] as? JsonPrimitive)?.booleanOrNull == true
                OfficialNavLink(id, hidden)
            }
            val shortcutNodes = (dashboard["shortcuts"] as? JsonObject)?.get("nodes") as? JsonArray
            val shortcuts = shortcutNodes.orEmpty().mapNotNull { elem -> parseShortcut(elem as? JsonObject) }
            return OfficialDashboardSnapshot(login, navLinks, shortcuts)
        }

        internal fun parseShortcut(obj: JsonObject?): OfficialSearchShortcut? {
            if (obj == null) return null
            val id = (obj["id"] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotBlank() } ?: return null
            val name = (obj["name"] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotBlank() } ?: return null
            val query = (obj["query"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
            val scopingRepo = (obj["scopingRepository"] as? JsonObject)?.get("nameWithOwner")
                ?.let { (it as? JsonPrimitive)?.contentOrNull }
                ?.takeIf { it.isNotBlank() }
            return OfficialSearchShortcut(
                id = id,
                name = name,
                query = query,
                description = (obj["description"] as? JsonPrimitive)?.contentOrNull,
                searchType = (obj["searchType"] as? JsonPrimitive)?.contentOrNull ?: "ISSUES",
                icon = (obj["icon"] as? JsonPrimitive)?.contentOrNull ?: "TELESCOPE",
                color = (obj["color"] as? JsonPrimitive)?.contentOrNull ?: "GREEN",
                scopingRepository = scopingRepo,
            )
        }
    }

    private fun checkAccount(account: StarListAccount) {
        check(account.matches(activeAccount())) { tr("账号已切换或退出") }
    }

    private suspend fun call(account: StarListAccount, query: String, vars: JsonObject = JsonObject(emptyMap())): JsonObject {
        currentCoroutineContext().ensureActive()
        checkAccount(account)
        val data = request(account, query, vars)
        checkAccount(account)
        return data
    }

    suspend fun fetch(account: StarListAccount): OfficialDashboardSnapshot {
        val data = call(account, FETCH_QUERY)
        val snapshot = parseSnapshot(data)
        check(snapshot.login.isBlank() || snapshot.login.equals(account.login, ignoreCase = true)) {
            tr("GitHub 首页设置属于其他账号，请检查登录账号")
        }
        return snapshot
    }

    suspend fun updateNavLinks(
        account: StarListAccount,
        sortedLinks: List<String>,
        hiddenLinks: List<String>,
    ) {
        val vars = buildJsonObject {
            put("sortedLinks", buildJsonArray { sortedLinks.forEach { add(JsonPrimitive(it)) } })
            put("hiddenLinks", buildJsonArray { hiddenLinks.forEach { add(JsonPrimitive(it)) } })
        }
        call(account, UPDATE_NAV_LINKS_MUTATION, vars)
    }

    suspend fun createShortcut(
        account: StarListAccount,
        name: String,
        icon: String,
        query: IssueQuery,
    ): OfficialSearchShortcut {
        val normalized = query.normalized()
        val rawQuery = normalized.searchQuery()
        val searchType = if (normalized.pulls) "PULL_REQUESTS" else "ISSUES"
        val cloudIcon = mapLocalIconToCloud(icon)
        val cloudColor = if (normalized.pulls) "BLUE" else "GREEN"
        val vars = buildJsonObject {
            put("name", name.trim())
            put("query", rawQuery)
            put("searchType", searchType)
            put("icon", cloudIcon)
            put("color", cloudColor)
            normalized.repo?.takeIf { it.contains('/') }?.let { repo ->
                val owner = repo.substringBefore('/')
                val repoName = repo.substringAfter('/')
                put(
                    "scopingRepository",
                    buildJsonObject {
                        put("owner", owner)
                        put("name", repoName)
                    },
                )
            }
        }
        val data = call(account, CREATE_SHORTCUT_MUTATION, vars)
        val node = (data["createDashboardSearchShortcut"] as? JsonObject)?.get("searchShortcut") as? JsonObject
        return parseShortcut(node) ?: error(tr("无法确认搜索快捷键是否已创建，请刷新首页查看"))
    }

    suspend fun removeShortcut(account: StarListAccount, shortcutId: String) {
        require(shortcutId.isNotBlank()) { tr("找不到这个快捷键，请刷新首页后再试") }
        call(account, REMOVE_SHORTCUT_MUTATION, buildJsonObject { put("shortcutId", shortcutId) })
    }

    suspend fun moveShortcut(account: StarListAccount, shortcutId: String, afterShortcutId: String?) {
        require(shortcutId.isNotBlank()) { tr("找不到这个快捷键，请刷新首页后再试") }
        val vars = buildJsonObject {
            put("shortcutId", shortcutId)
            if (!afterShortcutId.isNullOrBlank()) put("afterShortcutId", afterShortcutId)
        }
        call(account, MOVE_SHORTCUT_MUTATION, vars)
    }
}

/**
 * 首页「我的工作」入口排布与搜索快捷键双向云端同步中枢。
 */
object OfficialDashboard {
    private const val SYNC_TTL_MS = 30_000L
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val syncMutex = Mutex()
    private val writeMutex = Mutex()

    private val mutableState = MutableStateFlow(CloudDashboardState())
    val state = mutableState.asStateFlow()

    private val client = OfficialDashboardClient(StarListAccount::current) { account, query, vars ->
        MobileGraphQL.execute(
            account = account,
            query = query,
            variables = vars,
            schemaHints = OfficialDashboardClient.SCHEMA_HINTS,
            fallbackError = tr("GitHub 首页配置同步失败"),
        )
    }

    private fun resetIfAccountChanged(login: String?) {
        if (!mutableState.value.login.equals(login, ignoreCase = true)) {
            mutableState.value = CloudDashboardState(login = login)
        }
    }

    fun syncAsync(force: Boolean = false) {
        scope.launch { runCatching { syncFromCloud(force = force) } }
    }

    suspend fun syncFromCloud(force: Boolean = false): CloudDashboardState = syncMutex.withLock {
        val account = StarListAccount.current() ?: run {
            mutableState.value = CloudDashboardState()
            return@withLock mutableState.value
        }
        resetIfAccountChanged(account.login)
        val cur = mutableState.value
        val now = System.currentTimeMillis()
        if (!force && cur.support != MobileCloudSupport.Unknown && now - cur.syncedAtMs < SYNC_TTL_MS) {
            return@withLock cur
        }
        mutableState.value = cur.copy(login = account.login, syncing = true, lastError = null)
        try {
            val snapshot = client.fetch(account)
            val layout = HomePrefs.layout()
            val mergedSlots = OfficialDashboardClient.mergeNavLinks(layout.slots(), snapshot.navLinks)
            var mergedSearches = OfficialDashboardClient.mergeShortcuts(layout.searches, snapshot.shortcuts)
            val firstSync = !layout.cloudDashboardSynced

            // 首次同步且本机有纯本地搜索快捷键时，顺带上传到官方云端避免双端割裂
            val uploadedShortcuts = mutableListOf<OfficialSearchShortcut>()
            if (firstSync) {
                val localOnly = layout.searches.filter { it.cloudId.isNullOrBlank() }
                if (localOnly.isNotEmpty()) {
                    val updatedList = mergedSearches.toMutableList()
                    for (local in localOnly) {
                        runCatching {
                            val created = client.createShortcut(account, local.name, local.icon, local.query)
                            uploadedShortcuts += created
                            val idx = updatedList.indexOfFirst { it.id == local.id }
                            if (idx >= 0) {
                                updatedList[idx] = local.copy(
                                    cloudId = created.id,
                                    rawQuery = created.query,
                                    searchType = created.searchType,
                                )
                            }
                        }
                    }
                    mergedSearches = updatedList
                }
            }

            if (account.matches(StarListAccount.current())) {
                HomePrefs.applyCloudDashboard(mergedSlots, mergedSearches)
            }
            val next = CloudDashboardState(
                login = account.login,
                support = MobileCloudSupport.Supported,
                syncing = false,
                syncedAtMs = System.currentTimeMillis(),
                lastError = null,
                navLinks = snapshot.navLinks,
                shortcuts = snapshot.shortcuts + uploadedShortcuts,
            )
            mutableState.value = next
            next
        } catch (e: CancellationException) {
            mutableState.value = mutableState.value.copy(syncing = false)
            throw e
        } catch (_: MobileGraphQLUnavailableException) {
            val next = CloudDashboardState(
                login = account.login,
                support = MobileCloudSupport.Unavailable,
                syncing = false,
                syncedAtMs = System.currentTimeMillis(),
                lastError = null,
            )
            mutableState.value = next
            next
        } catch (e: Throwable) {
            val next = mutableState.value.copy(
                login = account.login,
                syncing = false,
                lastError = e.message ?: tr("GitHub 首页配置同步失败"),
            )
            mutableState.value = next
            next
        }
    }

    /** 将当前本机「我的工作」顺序与显示状态同步到 GitHub 官方云端。 */
    fun syncNavLinksAsync() {
        scope.launch {
            runCatching { pushNavLinks() }
        }
    }

    suspend fun pushNavLinks(): Boolean = writeMutex.withLock {
        val account = StarListAccount.current() ?: return@withLock false
        resetIfAccountChanged(account.login)
        if (mutableState.value.support == MobileCloudSupport.Unavailable) return@withLock false
        val slots = HomePrefs.layout().slots()
        val (sorted, hidden) = OfficialDashboardClient.extractNavLinks(slots, mutableState.value.navLinks)
        try {
            client.updateNavLinks(account, sorted, hidden)
            val hiddenSet = hidden.toSet()
            mutableState.value = mutableState.value.copy(
                login = account.login,
                support = MobileCloudSupport.Supported,
                syncedAtMs = System.currentTimeMillis(),
                lastError = null,
                navLinks = sorted.map { OfficialNavLink(it, it in hiddenSet) },
            )
            true
        } catch (e: CancellationException) {
            throw e
        } catch (_: MobileGraphQLUnavailableException) {
            mutableState.value = mutableState.value.copy(support = MobileCloudSupport.Unavailable, syncedAtMs = System.currentTimeMillis())
            false
        }
    }

    /** 新建搜索快捷键：本地立即可用，同时推送到官方 `createDashboardSearchShortcut`。 */
    suspend fun addSearch(name: String, icon: String, query: IssueQuery): SearchShortcutWriteResult = writeMutex.withLock {
        val account = StarListAccount.current() ?: error(tr("请先登录"))
        resetIfAccountChanged(account.login)
        val saved = HomePrefs.addSearch(name, icon, query) ?: error(tr("请先登录"))
        if (mutableState.value.support == MobileCloudSupport.Unavailable) {
            return@withLock SearchShortcutWriteResult(saved, syncedToCloud = false)
        }
        try {
            val remote = client.createShortcut(account, saved.name, saved.icon, saved.query)
            HomePrefs.setSearchCloudId(saved.id, remote.id, remote.query, remote.searchType)
            mutableState.value = mutableState.value.copy(
                login = account.login,
                support = MobileCloudSupport.Supported,
                syncedAtMs = System.currentTimeMillis(),
                lastError = null,
                shortcuts = (mutableState.value.shortcuts.filterNot { it.id == remote.id } + remote),
            )
            SearchShortcutWriteResult(
                saved.copy(cloudId = remote.id, rawQuery = remote.query, searchType = remote.searchType),
                syncedToCloud = true,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (_: MobileGraphQLUnavailableException) {
            mutableState.value = mutableState.value.copy(support = MobileCloudSupport.Unavailable, syncedAtMs = System.currentTimeMillis())
            SearchShortcutWriteResult(saved, syncedToCloud = false)
        } catch (e: Throwable) {
            // 本地已创建成功，仅回滚或保留本地？保留本地避免用户输入白费，同时记录错误供提示
            mutableState.value = mutableState.value.copy(lastError = e.message)
            SearchShortcutWriteResult(saved, syncedToCloud = false)
        }
    }

    /** 删除搜索快捷键：本地移除，若有 cloudId 同步删除云端。 */
    suspend fun removeSearch(search: SavedSearch): Boolean = writeMutex.withLock {
        val account = StarListAccount.current() ?: return@withLock false
        resetIfAccountChanged(account.login)
        HomePrefs.removeSearch(search.id)
        val cloudId = search.cloudId?.takeIf { it.isNotBlank() } ?: return@withLock false
        if (mutableState.value.support == MobileCloudSupport.Unavailable) return@withLock false
        try {
            client.removeShortcut(account, cloudId)
            mutableState.value = mutableState.value.copy(
                login = account.login,
                support = MobileCloudSupport.Supported,
                syncedAtMs = System.currentTimeMillis(),
                lastError = null,
                shortcuts = mutableState.value.shortcuts.filterNot { it.id == cloudId },
            )
            true
        } catch (e: CancellationException) {
            throw e
        } catch (_: MobileGraphQLUnavailableException) {
            mutableState.value = mutableState.value.copy(support = MobileCloudSupport.Unavailable, syncedAtMs = System.currentTimeMillis())
            false
        }
    }
}
