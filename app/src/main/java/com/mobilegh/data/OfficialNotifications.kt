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
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

data class OfficialNotificationFilter(
    val id: String,
    val name: String,
    val queryString: String,
    val isDefaultFilter: Boolean = false,
    val unreadCount: Int = 0,
)

data class OfficialNotificationThread(
    val nodeId: String,
    val threadId: String,
    val title: String,
    val url: String,
    val isUnread: Boolean,
    val isDone: Boolean,
    val isSaved: Boolean,
    val isArchived: Boolean,
    val reason: String,
    val subscriptionStatus: String,
    val lastUpdatedAt: String? = null,
    val unreadItemsCount: Int = 0,
    val repoId: Long = 0L,
    val repoName: String = "",
    val repoFullName: String = "",
    val repoOwner: String = "",
    val repoAvatarUrl: String = "",
    val repoPrivate: Boolean = false,
    val subjectType: String = "",
    val subjectNumber: Int? = null,
    val subjectUrl: String? = null,
) {
    val isIgnoredOrUnsubscribed: Boolean
        get() = subscriptionStatus == "LIST_IGNORED" || subscriptionStatus == "UNSUBSCRIBED"

    fun toNotification(): Notification = Notification(
        id = threadId,
        unread = isUnread,
        reason = reason.lowercase(),
        updatedAt = lastUpdatedAt,
        subject = Subject(
            title = title,
            url = subjectUrl?.takeIf { it.isNotBlank() } ?: url.takeIf { it.isNotBlank() },
            latestCommentUrl = null,
            type = subjectType.ifBlank { "Issue" },
        ),
        repository = Repo(
            id = repoId,
            name = repoName.ifBlank { repoFullName.substringAfter('/', repoFullName) },
            fullName = repoFullName.ifBlank {
                if (repoOwner.isNotBlank() && repoName.isNotBlank()) "$repoOwner/$repoName" else repoOwner
            },
            owner = User(login = repoOwner, avatarUrl = repoAvatarUrl),
            isPrivate = repoPrivate,
        ),
    )
}

data class OfficialNotificationPage(
    val items: List<OfficialNotificationThread>,
    val hasNextPage: Boolean = false,
    val endCursor: String? = null,
)

data class OfficialNotificationQueryFilter(
    val statuses: List<String>? = null,
    val savedOnly: Boolean? = null,
    val starredOnly: Boolean? = null,
)

data class OfficialNotificationsState(
    val login: String? = null,
    val support: MobileCloudSupport = MobileCloudSupport.Unknown,
    val syncing: Boolean = false,
    val syncedAtMs: Long = 0L,
    val lastError: String? = null,
    val filters: List<OfficialNotificationFilter> = emptyList(),
    val savedThreadIds: Set<String> = emptySet(),
    val ignoredThreadIds: Set<String> = emptySet(),
    val nodeIdByThreadId: Map<String, String> = emptyMap(),
    val nodeIdByThreadKey: Map<String, String> = emptyMap(),
)

/**
 * GitHub 官方移动端通知中心 GraphQL 协议：
 * - 列表/状态查询：`viewer.notificationThreads`（支持 `isUnread`、`isDone`、`isSaved`、`subscriptionStatus`、`filterBy`、`query`）
 * - 云端筛选器：`viewer.notificationFilters`（默认 5 组 + 用户自定义 inbox filter + 实时未读数）
 * - 云端写状态：`markNotificationAsRead` / `markNotificationAsUnread` / `markNotificationAsDone` / `markNotificationAsUndone` /
 *   `markNotificationsAs*` / `createSavedNotificationThread` / `deleteSavedNotificationThread` / `markAllNotifications`
 */
internal class OfficialNotificationsClient(
    private val activeAccount: () -> StarListAccount?,
    private val request: suspend (StarListAccount, String, JsonObject) -> JsonObject,
) {
    companion object {
        internal val SCHEMA_HINTS = listOf(
            "notificationThreads",
            "notificationFilters",
            "markNotificationAsUnread",
            "markNotificationsAsUnread",
            "markNotificationAsRead",
            "markNotificationsAsRead",
            "markNotificationAsDone",
            "markNotificationsAsDone",
            "markNotificationAsUndone",
            "markNotificationsAsUndone",
            "createSavedNotificationThread",
            "deleteSavedNotificationThread",
            "markAllNotifications",
        )

        private const val THREAD_FIELDS = """
            id
            threadId
            title
            url
            isUnread
            isDone
            isSaved
            isArchived
            reason
            subscriptionStatus
            lastUpdatedAt
            unreadItemsCount
            listType
            optionalList {
              __typename
              ... on Repository {
                databaseId
                name
                nameWithOwner
                isPrivate
                owner { login avatarUrl }
              }
              ... on Organization {
                databaseId
                login
                avatarUrl
              }
              ... on User {
                databaseId
                login
                avatarUrl
              }
            }
            optionalSubject {
              __typename
              ... on Issue { number url }
              ... on PullRequest { number url }
              ... on Discussion { number url }
              ... on Release { tagName url }
              ... on Commit { oid url }
            }
        """

        internal const val FETCH_THREADS_QUERY = """
            query OfficialNotificationThreads(
              ${'$'}first: Int!,
              ${'$'}after: String,
              ${'$'}filterBy: NotificationThreadFilters,
              ${'$'}query: String
            ) {
              viewer {
                login
                notificationThreads(first: ${'$'}first, after: ${'$'}after, filterBy: ${'$'}filterBy, query: ${'$'}query) {
                  pageInfo { hasNextPage endCursor }
                  nodes { $THREAD_FIELDS }
                }
              }
            }
        """

        internal const val FETCH_META_QUERY = """
            query OfficialNotificationMeta(${'$'}first: Int!) {
              viewer {
                login
                notificationFilters(first: 25) {
                  nodes {
                    id
                    name
                    queryString
                    isDefaultFilter
                    unreadCount
                  }
                }
                notificationThreads(first: ${'$'}first) {
                  nodes { $THREAD_FIELDS }
                }
              }
            }
        """

        internal const val MARK_READ_MUTATION = """
            mutation MarkNotificationAsRead(${'$'}id: ID!) {
              markNotificationAsRead(input: { id: ${'$'}id }) { clientMutationId }
            }
        """

        internal const val MARK_UNREAD_MUTATION = """
            mutation MarkNotificationAsUnread(${'$'}id: ID!) {
              markNotificationAsUnread(input: { id: ${'$'}id }) { clientMutationId }
            }
        """

        internal const val MARK_MANY_UNREAD_MUTATION = """
            mutation MarkNotificationsAsUnread(${'$'}ids: [ID!]!) {
              markNotificationsAsUnread(input: { ids: ${'$'}ids }) { clientMutationId }
            }
        """

        internal const val MARK_DONE_MUTATION = """
            mutation MarkNotificationAsDone(${'$'}id: ID!) {
              markNotificationAsDone(input: { id: ${'$'}id }) { clientMutationId }
            }
        """

        internal const val MARK_UNDONE_MUTATION = """
            mutation MarkNotificationAsUndone(${'$'}id: ID!) {
              markNotificationAsUndone(input: { id: ${'$'}id }) { clientMutationId }
            }
        """

        internal const val SAVE_THREAD_MUTATION = """
            mutation CreateSavedNotificationThread(${'$'}id: ID!) {
              createSavedNotificationThread(input: { id: ${'$'}id }) { clientMutationId }
            }
        """

        internal const val UNSAVE_THREAD_MUTATION = """
            mutation DeleteSavedNotificationThread(${'$'}id: ID!) {
              deleteSavedNotificationThread(input: { id: ${'$'}id }) { clientMutationId }
            }
        """

        internal const val MARK_ALL_MUTATION = """
            mutation MarkAllNotifications(${'$'}query: String!, ${'$'}state: NotificationStatus!) {
              markAllNotifications(input: { query: ${'$'}query, state: ${'$'}state }) { clientMutationId }
            }
        """

        internal fun parseFilters(connection: JsonObject?): List<OfficialNotificationFilter> {
            val nodes = connection?.get("nodes") as? JsonArray ?: return emptyList()
            return nodes.mapNotNull { elem ->
                val obj = elem as? JsonObject ?: return@mapNotNull null
                val id = (obj["id"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                val name = (obj["name"] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                val queryString = (obj["queryString"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
                OfficialNotificationFilter(
                    id = id,
                    name = name,
                    queryString = queryString,
                    isDefaultFilter = (obj["isDefaultFilter"] as? JsonPrimitive)?.booleanOrNull == true,
                    unreadCount = (obj["unreadCount"] as? JsonPrimitive)?.intOrNull ?: 0,
                )
            }
        }

        internal fun parseThread(obj: JsonObject?): OfficialNotificationThread? {
            if (obj == null) return null
            val nodeId = (obj["id"] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotBlank() } ?: return null
            val threadId = (obj["threadId"] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotBlank() } ?: return null
            val title = (obj["title"] as? JsonPrimitive)?.contentOrNull.orEmpty()
            val url = (obj["url"] as? JsonPrimitive)?.contentOrNull.orEmpty()

            val listObj = obj["optionalList"] as? JsonObject
            val listType = (listObj?.get("__typename") as? JsonPrimitive)?.contentOrNull
            var repoId = 0L
            var repoName = ""
            var repoFullName = ""
            var repoOwner = ""
            var repoAvatar = ""
            var repoPrivate = false
            when (listType) {
                "Repository" -> {
                    repoId = (listObj["databaseId"] as? JsonPrimitive)?.longOrNull ?: 0L
                    repoName = (listObj["name"] as? JsonPrimitive)?.contentOrNull.orEmpty()
                    repoFullName = (listObj["nameWithOwner"] as? JsonPrimitive)?.contentOrNull.orEmpty()
                    repoPrivate = (listObj["isPrivate"] as? JsonPrimitive)?.booleanOrNull == true
                    val ownerObj = listObj["owner"] as? JsonObject
                    repoOwner = (ownerObj?.get("login") as? JsonPrimitive)?.contentOrNull.orEmpty()
                    repoAvatar = (ownerObj?.get("avatarUrl") as? JsonPrimitive)?.contentOrNull.orEmpty()
                }
                "Organization", "User" -> {
                    repoId = (listObj["databaseId"] as? JsonPrimitive)?.longOrNull ?: 0L
                    repoOwner = (listObj["login"] as? JsonPrimitive)?.contentOrNull.orEmpty()
                    repoAvatar = (listObj["avatarUrl"] as? JsonPrimitive)?.contentOrNull.orEmpty()
                    repoName = repoOwner
                    repoFullName = repoOwner
                }
            }
            if (repoFullName.isBlank() && url.contains("github.com/")) {
                val segs = url.substringAfter("github.com/").split('/').filter { it.isNotBlank() }
                if (segs.size >= 2) {
                    repoOwner = segs[0]
                    repoName = segs[1]
                    repoFullName = "$repoOwner/$repoName"
                }
            }

            val subjObj = obj["optionalSubject"] as? JsonObject
            val subjType = (subjObj?.get("__typename") as? JsonPrimitive)?.contentOrNull.orEmpty()
            val subjNumber = (subjObj?.get("number") as? JsonPrimitive)?.intOrNull
            val subjUrl = (subjObj?.get("url") as? JsonPrimitive)?.contentOrNull

            return OfficialNotificationThread(
                nodeId = nodeId,
                threadId = threadId,
                title = title,
                url = url,
                isUnread = (obj["isUnread"] as? JsonPrimitive)?.booleanOrNull == true,
                isDone = (obj["isDone"] as? JsonPrimitive)?.booleanOrNull == true,
                isSaved = (obj["isSaved"] as? JsonPrimitive)?.booleanOrNull == true,
                isArchived = (obj["isArchived"] as? JsonPrimitive)?.booleanOrNull == true,
                reason = (obj["reason"] as? JsonPrimitive)?.contentOrNull.orEmpty(),
                subscriptionStatus = (obj["subscriptionStatus"] as? JsonPrimitive)?.contentOrNull.orEmpty(),
                lastUpdatedAt = (obj["lastUpdatedAt"] as? JsonPrimitive)?.contentOrNull,
                unreadItemsCount = (obj["unreadItemsCount"] as? JsonPrimitive)?.intOrNull ?: 0,
                repoId = repoId,
                repoName = repoName,
                repoFullName = repoFullName,
                repoOwner = repoOwner,
                repoAvatarUrl = repoAvatar,
                repoPrivate = repoPrivate,
                subjectType = subjType,
                subjectNumber = subjNumber,
                subjectUrl = subjUrl,
            )
        }

        internal fun parsePage(connection: JsonObject?): OfficialNotificationPage {
            val nodes = connection?.get("nodes") as? JsonArray
            val items = nodes.orEmpty().mapNotNull { parseThread(it as? JsonObject) }
            val pageInfo = connection?.get("pageInfo") as? JsonObject
            val hasNext = (pageInfo?.get("hasNextPage") as? JsonPrimitive)?.booleanOrNull == true
            val cursor = (pageInfo?.get("endCursor") as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
            return OfficialNotificationPage(items, hasNext, cursor)
        }
    }

    private fun checkAccount(account: StarListAccount) {
        check(account.matches(activeAccount())) { tr("账号已切换或退出") }
    }

    private suspend fun call(account: StarListAccount, query: String, vars: JsonObject): JsonObject {
        currentCoroutineContext().ensureActive()
        checkAccount(account)
        val data = request(account, query, vars)
        checkAccount(account)
        return data
    }

    suspend fun fetchMeta(account: StarListAccount, threadCount: Int = 50): Pair<List<OfficialNotificationFilter>, List<OfficialNotificationThread>> {
        val data = call(account, FETCH_META_QUERY, buildJsonObject { put("first", threadCount.coerceIn(1, 100)) })
        val viewer = data["viewer"] as? JsonObject ?: error(tr("未能完整加载 GitHub 通知，请刷新后再试"))
        val login = (viewer["login"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        check(login.isBlank() || login.equals(account.login, ignoreCase = true)) { tr("GitHub 通知属于其他账号，请检查登录账号") }
        val filters = parseFilters(viewer["notificationFilters"] as? JsonObject)
        val threads = parsePage(viewer["notificationThreads"] as? JsonObject).items
        return filters to threads
    }

    suspend fun fetchThreads(
        account: StarListAccount,
        filterBy: OfficialNotificationQueryFilter? = null,
        query: String? = null,
        after: String? = null,
        first: Int = 30,
    ): OfficialNotificationPage {
        val vars = buildJsonObject {
            put("first", first.coerceIn(1, 100))
            if (!after.isNullOrBlank()) put("after", after)
            if (!query.isNullOrBlank()) put("query", query)
            if (filterBy != null) {
                put(
                    "filterBy",
                    buildJsonObject {
                        filterBy.statuses?.takeIf { it.isNotEmpty() }?.let { statuses ->
                            put("statuses", buildJsonArray { statuses.forEach { add(JsonPrimitive(it)) } })
                        }
                        filterBy.savedOnly?.let { put("savedOnly", it) }
                        filterBy.starredOnly?.let { put("starredOnly", it) }
                    },
                )
            }
        }
        val data = call(account, FETCH_THREADS_QUERY, vars)
        val viewer = data["viewer"] as? JsonObject ?: error(tr("未能完整加载 GitHub 通知，请刷新后再试"))
        val login = (viewer["login"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        check(login.isBlank() || login.equals(account.login, ignoreCase = true)) { tr("GitHub 通知属于其他账号，请检查登录账号") }
        return parsePage(viewer["notificationThreads"] as? JsonObject)
    }

    suspend fun markRead(account: StarListAccount, nodeId: String) {
        call(account, MARK_READ_MUTATION, buildJsonObject { put("id", nodeId) })
    }

    suspend fun markUnread(account: StarListAccount, nodeId: String) {
        call(account, MARK_UNREAD_MUTATION, buildJsonObject { put("id", nodeId) })
    }

    suspend fun markManyUnread(account: StarListAccount, nodeIds: List<String>) {
        if (nodeIds.isEmpty()) return
        call(
            account,
            MARK_MANY_UNREAD_MUTATION,
            buildJsonObject { put("ids", buildJsonArray { nodeIds.forEach { add(JsonPrimitive(it)) } }) },
        )
    }

    suspend fun markDone(account: StarListAccount, nodeId: String) {
        call(account, MARK_DONE_MUTATION, buildJsonObject { put("id", nodeId) })
    }

    suspend fun markUndone(account: StarListAccount, nodeId: String) {
        call(account, MARK_UNDONE_MUTATION, buildJsonObject { put("id", nodeId) })
    }

    suspend fun saveThread(account: StarListAccount, nodeId: String) {
        call(account, SAVE_THREAD_MUTATION, buildJsonObject { put("id", nodeId) })
    }

    suspend fun unsaveThread(account: StarListAccount, nodeId: String) {
        call(account, UNSAVE_THREAD_MUTATION, buildJsonObject { put("id", nodeId) })
    }

    suspend fun markAllRead(account: StarListAccount, query: String = "") {
        call(account, MARK_ALL_MUTATION, buildJsonObject { put("query", query); put("state", "READ") })
    }
}

/**
 * 通知中心官方云端同步中枢：
 * - 自动拉取 `notificationFilters` 及线程元数据（`nodeId`、`isSaved`、`subscriptionStatus`）；
 * - 优先使用官方 GraphQL 实现「远程标为未读」「保存/取消保存通知」「跨设备已完成列表与云端撤销完成」；
 * - 无一方令牌时无感回落至现有 REST / 本机状态。
 */
object OfficialNotifications {
    private const val META_TTL_MS = 20_000L
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val metaMutex = Mutex()
    private val writeMutex = Mutex()

    private val mutableState = MutableStateFlow(OfficialNotificationsState())
    val state = mutableState.asStateFlow()

    private val client = OfficialNotificationsClient(StarListAccount::current) { account, query, vars ->
        MobileGraphQL.execute(
            account = account,
            query = query,
            variables = vars,
            schemaHints = OfficialNotificationsClient.SCHEMA_HINTS,
            fallbackError = tr("GitHub 通知云端同步失败"),
        )
    }

    private fun resetIfAccountChanged(login: String?) {
        if (!mutableState.value.login.equals(login, ignoreCase = true)) {
            mutableState.value = OfficialNotificationsState(login = login)
        }
    }

    private fun ingestThreads(account: StarListAccount, threads: List<OfficialNotificationThread>, replaceSaved: Boolean = false) {
        if (!account.matches(StarListAccount.current())) return
        val cur = mutableState.value
        val nextNodes = LinkedHashMap(cur.nodeIdByThreadId)
        val nextNodesByKey = LinkedHashMap(cur.nodeIdByThreadKey)
        val nextSaved = if (replaceSaved) LinkedHashSet() else LinkedHashSet(cur.savedThreadIds)
        val nextIgnored = LinkedHashSet(cur.ignoredThreadIds)
        for (t in threads) {
            nextNodes[t.threadId] = t.nodeId
            nextNodesByKey[notificationThreadKey(t.toNotification())] = t.nodeId
            if (t.isSaved) nextSaved += t.threadId else if (!replaceSaved) nextSaved -= t.threadId
            if (t.isIgnoredOrUnsubscribed) nextIgnored += t.threadId else nextIgnored -= t.threadId
        }
        mutableState.value = cur.copy(
            login = account.login,
            support = MobileCloudSupport.Supported,
            savedThreadIds = nextSaved,
            ignoredThreadIds = nextIgnored,
            nodeIdByThreadId = nextNodes,
            nodeIdByThreadKey = nextNodesByKey,
        )
    }

    fun syncMetaAsync(force: Boolean = false) {
        scope.launch { runCatching { syncMeta(force = force) } }
    }

    suspend fun syncMeta(force: Boolean = false): OfficialNotificationsState = metaMutex.withLock {
        val account = StarListAccount.current() ?: run {
            mutableState.value = OfficialNotificationsState()
            return@withLock mutableState.value
        }
        resetIfAccountChanged(account.login)
        val cur = mutableState.value
        val now = System.currentTimeMillis()
        if (!force && cur.support != MobileCloudSupport.Unknown && now - cur.syncedAtMs < META_TTL_MS) {
            return@withLock cur
        }
        mutableState.value = cur.copy(login = account.login, syncing = true, lastError = null)
        try {
            val (filters, threads) = client.fetchMeta(account, threadCount = 60)
            val savedIds = threads.filter { it.isSaved }.mapTo(LinkedHashSet()) { it.threadId }
            val ignoredIds = threads.filter { it.isIgnoredOrUnsubscribed }.mapTo(LinkedHashSet()) { it.threadId }
            val nodeMap = LinkedHashMap(mutableState.value.nodeIdByThreadId)
            val nodeByKeyMap = LinkedHashMap(mutableState.value.nodeIdByThreadKey)
            threads.forEach { t ->
                nodeMap[t.threadId] = t.nodeId
                nodeByKeyMap[notificationThreadKey(t.toNotification())] = t.nodeId
            }
            val next = OfficialNotificationsState(
                login = account.login,
                support = MobileCloudSupport.Supported,
                syncing = false,
                syncedAtMs = System.currentTimeMillis(),
                lastError = null,
                filters = filters,
                savedThreadIds = savedIds,
                ignoredThreadIds = ignoredIds,
                nodeIdByThreadId = nodeMap,
                nodeIdByThreadKey = nodeByKeyMap,
            )
            mutableState.value = next
            next
        } catch (e: CancellationException) {
            mutableState.value = mutableState.value.copy(syncing = false)
            throw e
        } catch (_: MobileGraphQLUnavailableException) {
            val next = OfficialNotificationsState(
                login = account.login,
                support = MobileCloudSupport.Unavailable,
                syncing = false,
                syncedAtMs = System.currentTimeMillis(),
            )
            mutableState.value = next
            next
        } catch (e: Throwable) {
            val next = mutableState.value.copy(
                login = account.login,
                syncing = false,
                lastError = e.message ?: tr("GitHub 通知云端同步失败"),
            )
            mutableState.value = next
            next
        }
    }

    suspend fun fetchSavedThreads(first: Int = 50): List<OfficialNotificationThread>? {
        val account = StarListAccount.current() ?: return null
        resetIfAccountChanged(account.login)
        if (mutableState.value.support == MobileCloudSupport.Unavailable) return null
        return try {
            val page = client.fetchThreads(account, filterBy = OfficialNotificationQueryFilter(savedOnly = true), first = first)
            ingestThreads(account, page.items, replaceSaved = true)
            page.items
        } catch (e: CancellationException) {
            throw e
        } catch (_: MobileGraphQLUnavailableException) {
            mutableState.value = mutableState.value.copy(support = MobileCloudSupport.Unavailable, syncedAtMs = System.currentTimeMillis())
            null
        }
    }

    suspend fun fetchDoneThreads(first: Int = 50): List<OfficialNotificationThread>? {
        val account = StarListAccount.current() ?: return null
        resetIfAccountChanged(account.login)
        if (mutableState.value.support == MobileCloudSupport.Unavailable) return null
        return try {
            val page = client.fetchThreads(account, filterBy = OfficialNotificationQueryFilter(statuses = listOf("DONE")), first = first)
            ingestThreads(account, page.items)
            page.items
        } catch (e: CancellationException) {
            throw e
        } catch (_: MobileGraphQLUnavailableException) {
            mutableState.value = mutableState.value.copy(support = MobileCloudSupport.Unavailable, syncedAtMs = System.currentTimeMillis())
            null
        }
    }

    suspend fun fetchByQuery(queryString: String, first: Int = 50): List<OfficialNotificationThread>? {
        val account = StarListAccount.current() ?: return null
        resetIfAccountChanged(account.login)
        if (mutableState.value.support == MobileCloudSupport.Unavailable) return null
        return try {
            val page = client.fetchThreads(account, query = queryString, first = first)
            ingestThreads(account, page.items)
            page.items
        } catch (e: CancellationException) {
            throw e
        } catch (_: MobileGraphQLUnavailableException) {
            mutableState.value = mutableState.value.copy(support = MobileCloudSupport.Unavailable, syncedAtMs = System.currentTimeMillis())
            null
        }
    }

    private fun lookupCachedNodeId(threadId: String, threadKey: String?): String? {
        val cur = mutableState.value
        return cur.nodeIdByThreadId[threadId] ?: threadKey?.let { cur.nodeIdByThreadKey[it] }
    }

    private suspend fun resolveNodeId(
        account: StarListAccount,
        threadId: String,
        threadKey: String? = null,
        searchDone: Boolean = false,
    ): String? {
        lookupCachedNodeId(threadId, threadKey)?.let { return it }
        if (mutableState.value.support == MobileCloudSupport.Unavailable) return null
        if (searchDone) {
            // 已完成线程不会出现在默认收件箱 meta 里，必须显式拉取 DONE 列表以解析 nodeId。
            runCatching { fetchDoneThreads(first = 100) }
            lookupCachedNodeId(threadId, threadKey)?.let { return it }
        }
        runCatching { syncMeta(force = true) }
        return lookupCachedNodeId(threadId, threadKey)
    }

    /** 远程标为已读：REST 与 GraphQL ID 可能不同，优先匹配云端 nodeId，不可用或失败时回退 REST。 */
    suspend fun markRead(threadId: String, threadKey: String? = null) = writeMutex.withLock {
        val account = StarListAccount.current()
        val nodeId = if (account != null && mutableState.value.support != MobileCloudSupport.Unavailable) {
            lookupCachedNodeId(threadId, threadKey)
        } else null
        if (account != null && nodeId != null) {
            try {
                client.markRead(account, nodeId)
                RepoWrite.invalidateNotifications()
                return@withLock
            } catch (e: CancellationException) {
                throw e
            } catch (_: MobileGraphQLUnavailableException) {
                mutableState.value = mutableState.value.copy(support = MobileCloudSupport.Unavailable, syncedAtMs = System.currentTimeMillis())
            }
        }
        GitHub.markRead(threadId)
    }

    /** 远程标为未读：返回 true 表示已通过官方 GraphQL 云端同步，false 表示当前令牌不支持，需退回本机模拟。 */
    suspend fun markUnread(threadId: String, threadKey: String? = null): Boolean = writeMutex.withLock {
        val account = StarListAccount.current() ?: return@withLock false
        resetIfAccountChanged(account.login)
        val nodeId = resolveNodeId(account, threadId, threadKey) ?: return@withLock false
        return@withLock try {
            client.markUnread(account, nodeId)
            RepoWrite.invalidateNotifications()
            true
        } catch (e: CancellationException) {
            throw e
        } catch (_: MobileGraphQLUnavailableException) {
            mutableState.value = mutableState.value.copy(support = MobileCloudSupport.Unavailable, syncedAtMs = System.currentTimeMillis())
            false
        }
    }

    suspend fun markManyUnread(threadIds: List<String>, threadKeysById: Map<String, String> = emptyMap()): Boolean = writeMutex.withLock {
        val account = StarListAccount.current() ?: return@withLock false
        resetIfAccountChanged(account.login)
        if (mutableState.value.support == MobileCloudSupport.Unavailable) return@withLock false
        val missing = threadIds.any { lookupCachedNodeId(it, threadKeysById[it]) == null }
        if (missing) runCatching { syncMeta(force = true) }
        val nodeIds = threadIds.mapNotNull { lookupCachedNodeId(it, threadKeysById[it]) }.distinct()
        if (nodeIds.isEmpty()) return@withLock false
        return@withLock try {
            client.markManyUnread(account, nodeIds)
            RepoWrite.invalidateNotifications()
            true
        } catch (e: CancellationException) {
            throw e
        } catch (_: MobileGraphQLUnavailableException) {
            mutableState.value = mutableState.value.copy(support = MobileCloudSupport.Unavailable, syncedAtMs = System.currentTimeMillis())
            false
        }
    }

    /** 远程标为已完成：优先走官方 GraphQL，不可用时回退公开 REST DELETE /notifications/threads/{id}。 */
    suspend fun markDone(threadId: String, threadKey: String? = null) = writeMutex.withLock {
        val account = StarListAccount.current()
        val nodeId = if (account != null && mutableState.value.support != MobileCloudSupport.Unavailable) {
            lookupCachedNodeId(threadId, threadKey)
        } else null
        if (account != null && nodeId != null) {
            try {
                client.markDone(account, nodeId)
                RepoWrite.invalidateNotifications()
                return@withLock
            } catch (e: CancellationException) {
                throw e
            } catch (_: MobileGraphQLUnavailableException) {
                mutableState.value = mutableState.value.copy(support = MobileCloudSupport.Unavailable, syncedAtMs = System.currentTimeMillis())
            }
        }
        GitHub.markDone(threadId)
    }

    /** 远程撤销完成（移回收件箱）：支持 REST ID / GraphQL threadKey 双重索引并在必要时拉取 DONE 列表补全 nodeId。 */
    suspend fun markUndone(threadId: String, threadKey: String? = null): Boolean = writeMutex.withLock {
        val account = StarListAccount.current() ?: return@withLock false
        resetIfAccountChanged(account.login)
        val nodeId = resolveNodeId(account, threadId, threadKey, searchDone = true) ?: return@withLock false
        return@withLock try {
            client.markUndone(account, nodeId)
            RepoWrite.invalidateNotifications()
            true
        } catch (e: CancellationException) {
            throw e
        } catch (_: MobileGraphQLUnavailableException) {
            mutableState.value = mutableState.value.copy(support = MobileCloudSupport.Unavailable, syncedAtMs = System.currentTimeMillis())
            false
        }
    }

    /** 云端保存 / 取消保存通知线程（对应 GitHub 网页/官方 App 的 Saved）。返回 `(nowSaved, syncedToCloud)`。 */
    suspend fun toggleSaved(threadId: String, threadKey: String? = null): Pair<Boolean, Boolean> = writeMutex.withLock {
        val account = StarListAccount.current() ?: error(tr("请先登录 GitHub"))
        resetIfAccountChanged(account.login)
        val wasSaved = threadId in mutableState.value.savedThreadIds
        val nodeId = resolveNodeId(account, threadId, threadKey)
            ?: return@withLock (wasSaved to false)
        return@withLock try {
            if (wasSaved) {
                client.unsaveThread(account, nodeId)
                mutableState.value = mutableState.value.copy(savedThreadIds = mutableState.value.savedThreadIds - threadId)
                false to true
            } else {
                client.saveThread(account, nodeId)
                mutableState.value = mutableState.value.copy(savedThreadIds = mutableState.value.savedThreadIds + threadId)
                true to true
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: MobileGraphQLUnavailableException) {
            mutableState.value = mutableState.value.copy(support = MobileCloudSupport.Unavailable, syncedAtMs = System.currentTimeMillis())
            wasSaved to false
        }
    }
}
