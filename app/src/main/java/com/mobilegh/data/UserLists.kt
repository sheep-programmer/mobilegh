package com.mobilegh.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.util.concurrent.atomic.AtomicInteger
import com.mobilegh.i18n.tr
import com.mobilegh.i18n.trf

/** Public GitHub GraphQL UserList API, not GitHub's private web endpoints. */
@Serializable
data class GitHubStarList(
    val id: String,
    val name: String,
    val description: String,
    val isPrivate: Boolean,
    val slug: String,
    val owner: String,
    val count: Int,
    /** 列表创建时间（ISO 8601） */
    val createdAt: String = "",
    /** 列表最后更新时间 */
    val updatedAt: String = "",
    /** 最后一次往列表里添加仓库的时间 */
    val lastAddedAt: String = "",
)

/**
 * Picker order: lists that already contain the repository come first, then the remaining
 * lists in GitHub's order. [memberships] must be the snapshot taken when the picker opened,
 * so rows do not jump while the user is changing the selection. The next time the picker
 * opens it re-reads memberships and the newly added lists move to the front.
 */
internal fun starListsForRepository(lists: List<GitHubStarList>, memberships: Set<String>): List<GitHubStarList> {
    val (joined, rest) = lists.partition { it.id in memberships }
    return joined + rest
}

data class UserListPage<T>(val items: List<T>, val totalCount: Int, val nextCursor: String?)
data class UserListRepository(val nodeId: String, val repo: Repo)
data class RepositoryListMemberships(
    val repositoryId: String,
    val starred: Boolean,
    val lists: List<GitHubStarList>,
    val memberships: Set<String>,
)

/** Injectable client so pagination, account changes, and replacement writes can be tested offline. */
class UserListsClient internal constructor(
    private val activeAccount: () -> StarListAccount?,
    private val request: suspend (StarListAccount, String, JsonObject) -> JsonObject,
) {
    companion object {
        const val PAGE_SIZE = 100
        /** GitHub 现在的上限是一个账号 32 个列表（新建第 33 个会被拒），满额后界面不再给新建入口。 */
        const val MAX_LISTS = 32
        const val MAX_SCAN_ITEMS = 40_000
        const val MAX_SCAN_PAGES = 200
        /** 归属判断一次请求里并排读几个列表的第一页（别名），以及同时发几个请求。 */
        private const val MEMBERSHIP_BATCH = 6
        private const val MEMBERSHIP_PARALLEL = 4
        /** 列表详情的每页条数：与官方 FetchList 的 `first: 30` 保持一致 */
        const val DETAIL_PAGE_SIZE = 30
        const val MAX_LIST_ITEMS = 50_000
        const val MAX_DETAIL_ITEMS = 5000
        const val MAX_BATCH_ADD = 10
        const val MAX_NAME = 80
        const val MAX_DESCRIPTION = 280
        internal const val LIST_FIELDS = "id name description isPrivate slug createdAt updatedAt lastAddedAt user { login } items { totalCount }"
        /** 取仓库节点 id、Star 状态和它所属的列表：官方客户端的读法，一个请求。 */
        private const val REPOSITORY_LISTS = "query MobileGHRepositoryLists(\$owner:String!,\$name:String!) { viewer { login } repository(owner:\$owner,name:\$name) { id viewerHasStarred lists(first:$PAGE_SIZE, onlyOwnedByViewer: true) { nodes { $LIST_FIELDS } } } }"
        /** 取仓库节点 id 与 Star 状态：兜底扫描用。 */
        private const val REPOSITORY_PROBE = "query MobileGHRepositoryId(\$owner:String!,\$name:String!) { viewer { login } repository(owner:\$owner,name:\$name) { id viewerHasStarred } }"
        /**
         * 写入归属的 mutation。
         *
         * 结果里的 `lists` 是 `[UserList!]`（普通数组，不是连接），不能带 `first`／`after` 之类的分页参数，
         * 带上会被 GitHub 判成未知参数、整个 mutation 直接失败。
         */
        private const val UPDATE_LISTS = "mutation MobileGHSetListMemberships(\$input:UpdateUserListsForItemInput!) { updateUserListsForItem(input:\$input) { item { ... on Repository { id } } lists { id } user { login } } }"
        private const val PAGE_FIELDS = "totalCount pageInfo { hasNextPage endCursor hasPreviousPage startCursor }"
        /**
         * 读一个列表的条目 id，用来判断仓库是否在这个列表里。
         *
         * 这是应用里一直在用的形状（列表详情页同样走 `node(id:)` + `items`），
         * 不再把上百个列表塞进一个嵌套请求里。
         */
        private const val LIST_CONTAINS_REPOSITORY = "query MobileGHListContainsRepository(\$id:ID!,\$after:String) { viewer { login } node(id:\$id) { ... on UserList { id user { login } items(first:$PAGE_SIZE,after:\$after) { $PAGE_FIELDS nodes { ... on Repository { id } } } } } }"
        private const val REPO_FIELDS = StarredReposClient.NODE_FIELDS
        private val LOGIN = Regex("[A-Za-z0-9-]{1,39}")
        private val NAME = Regex("[A-Za-z0-9_.-]{1,100}")
    }
    private val mutationLock = Mutex()

    private fun checkAccount(account: StarListAccount) {
        check(account.matches(activeAccount())) {
            tr("账号已切换或退出，请重新打开 GitHub 列表")
        }
    }

    private suspend fun call(account: StarListAccount, query: String, vars: JsonObject): JsonObject {
        currentCoroutineContext().ensureActive()
        checkAccount(account)
        val data = request(account, query, vars)
        currentCoroutineContext().ensureActive()
        checkAccount(account)
        // viewer is a Query field. Mutations validate the owner in their own payload below.
        if (query.startsWith("query ")) require(data.requiredObject("viewer").requiredString("login").equals(account.login, true)) { tr("GitHub 返回的列表属于其他账号，请检查登录账号") }
        return data
    }

    suspend fun lists(account: StarListAccount, login: String, cursor: String? = null): UserListPage<GitHubStarList> {
        require(LOGIN.matches(login)) { tr("无效的 GitHub 用户名") }
        val query = "query MobileGHLists(\$login:String!,\$after:String) { viewer { login } user(login:\$login) { lists(first:$PAGE_SIZE,after:\$after) { $PAGE_FIELDS nodes { $LIST_FIELDS } } } }"
        val data = call(account, query, buildJsonObject { put("login", login); putCursor(cursor) })
        return listPage(data.requiredObject("user").requiredObject("lists"), login)
    }

    suspend fun allLists(account: StarListAccount, login: String): List<GitHubStarList> {
        val result = ArrayList<GitHubStarList>()
        var cursor: String? = null
        val seenIds = HashSet<String>()
        val seenCursors = HashSet<String>()
        do {
            val page = lists(account, login, cursor)
            // 读的时候按翻页上限卡，不按新建上限卡：账号里真有几个超额的列表也要能显示出来
            require(page.totalCount <= PAGE_SIZE) { trf("GitHub 列表超过 {0} 个，请到 GitHub 网页查看全部列表", PAGE_SIZE) }
            require(result.size + page.items.size <= PAGE_SIZE && page.items.all { seenIds.add(it.id) }) { tr("GitHub 列表有重复或超过读取上限，请刷新") }
            result += page.items
            cursor = page.nextCursor
            if (cursor != null) require(seenCursors.add(cursor)) { tr("GitHub 重复返回了同一页列表，请刷新") }
            else require(result.size == page.totalCount) { tr("GitHub 列表没有加载完整，请刷新") }
        } while (cursor != null)
        return result
    }

    /**
     * 列表里的仓库。两个方向各自向服务端发不同的请求：
     * - 正序 [descending] = false：`items(first:, after:)`，从列表头部往后翻；
     * - 倒序 [descending] = true：`items(last:, before:)`，从列表尾部往回翻，
     *   并把这页结果倒过来放，界面上就是「倒着看同一份列表」。
     *
     * 倒序绝不是复用正序的请求再把结果反转：那样只能看到已经加载过的那部分，
     * 列表尾部的内容永远不会被请求。
     */
    suspend fun items(
        account: StarListAccount,
        list: GitHubStarList,
        cursor: String? = null,
        descending: Boolean = false,
    ): UserListPage<UserListRepository> {
        val args = if (descending) "last:$DETAIL_PAGE_SIZE,before:\$cursor" else "first:$DETAIL_PAGE_SIZE,after:\$cursor"
        val query = "query MobileGHListItems(\$id:ID!,\$cursor:String) { viewer { login } node(id:\$id) { ... on UserList { id user { login } items($args) { $PAGE_FIELDS nodes { ... on Repository { $REPO_FIELDS } } } } } }"
        val data = call(account, query, buildJsonObject { put("id", list.id); put("cursor", cursor?.let(::JsonPrimitive) ?: JsonNull) })
        val node = data.requiredObject("node")
        require(node.requiredString("id") == list.id && node.requiredObject("user").requiredString("login").equals(list.owner, true)) { tr("工作区列表已变化，请刷新") }
        val result = page(node.requiredObject("items"), fromEnd = descending) { value ->
            val fullName = value.requiredString("nameWithOwner")
            val owner = value.requiredObject("owner")
            val id = (value["databaseId"] as? JsonPrimitive)?.longOrNull ?: 0L
            UserListRepository(value.requiredString("id"), Repo(
                id = id, name = value.requiredString("name"), fullName = fullName,
                owner = User(login = owner.requiredString("login"), avatarUrl = owner.stringOrEmpty("avatarUrl"), type = owner.requiredString("__typename")),
                isPrivate = value.requiredBoolean("isPrivate"), description = value.stringOrEmpty("description").takeIf { it.isNotEmpty() },
                fork = (value["isFork"] as? JsonPrimitive)?.booleanOrNull == true,
                archived = (value["isArchived"] as? JsonPrimitive)?.booleanOrNull == true,
                stargazersCount = value.requiredInt("stargazerCount"), forksCount = value.requiredInt("forkCount"),
                language = (value["primaryLanguage"] as? JsonObject)?.requiredString("name"),
                pushedAt = value.stringOrEmpty("pushedAt").takeIf { it.isNotEmpty() },
                updatedAt = value.stringOrEmpty("updatedAt").takeIf { it.isNotEmpty() },
            ))
        }
        // 从尾部取回来的这一页仍是「旧 → 新」，倒着放才是用户要的倒序
        return if (descending) result.copy(items = result.items.reversed()) else result
    }


    suspend fun create(account: StarListAccount, name: String, description: String, isPrivate: Boolean): GitHubStarList = mutationLock.withLock {
        val input = metadata(name, description, isPrivate)
        val data = call(account, "mutation MobileGHCreateList(\$input:CreateUserListInput!) { createUserList(input:\$input) { list { $LIST_FIELDS } } }", buildJsonObject { put("input", input) })
        parseList(data.requiredObject("createUserList").requiredObject("list"), account.login)
    }

    suspend fun update(account: StarListAccount, list: GitHubStarList, name: String, description: String, isPrivate: Boolean): GitHubStarList = mutationLock.withLock {
        require(list.owner.equals(account.login, true)) { tr("只能管理你自己的 GitHub 列表") }
        val input = JsonObject(metadata(name, description, isPrivate) + ("listId" to JsonPrimitive(list.id)))
        val data = call(account, "mutation MobileGHUpdateList(\$input:UpdateUserListInput!) { updateUserList(input:\$input) { list { $LIST_FIELDS } } }", buildJsonObject { put("input", input) })
        parseList(data.requiredObject("updateUserList").requiredObject("list"), account.login).also { require(it.id == list.id) { tr("GitHub 返回的列表和你选择的不一致，请刷新核对") } }
    }

    suspend fun delete(account: StarListAccount, list: GitHubStarList) = mutationLock.withLock {
        require(list.owner.equals(account.login, true)) { tr("只能管理你自己的 GitHub 列表") }
        val data = call(account, "mutation MobileGHDeleteList(\$input:DeleteUserListInput!) { deleteUserList(input:\$input) { user { login } } }", buildJsonObject { put("input", buildJsonObject { put("listId", list.id) }) })
        require(data.requiredObject("deleteUserList").requiredObject("user").requiredString("login").equals(account.login, true)) { tr("无法确认列表是否已删除，请刷新查看") }
    }

    /**
     * 仓库属于哪些列表。
     *
     * GitHub 的 `Repository.lists` 直接给出答案（官方 Android 客户端就是这么读的）：一个请求
     * 同时拿到仓库节点 id、Star 状态和所属列表的完整信息。这个字段没写进公开文档，万一不可用，
     * 退回 [scanMemberships] 逐个列表读条目——慢一些，结果一样。
     */
    suspend fun memberships(account: StarListAccount, owner: String, name: String): RepositoryListMemberships {
        require(LOGIN.matches(owner) && NAME.matches(name) && name !in setOf(".", "..")) { tr("无效的仓库信息") }
        return try {
            repositoryLists(account, owner, name)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (failure: Exception) {
            if (!fieldUnavailable(failure)) throw failure
            scanMemberships(account, owner, name)
        }
    }

    /** 失败只是因为「这个字段不给你用」时返回 true，其它错误照常往上抛。 */
    private fun fieldUnavailable(failure: Exception): Boolean {
        if (failure !is ApiException) return false
        val message = failure.message.orEmpty()
        return message.contains("lists") &&
            (message.contains("doesn't exist") || message.contains("undefined") || message.contains("not exist") || message.contains("Unknown"))
    }

    /** 一个请求读出仓库的归属：`Repository.lists`，与官方客户端一致。 */
    private suspend fun repositoryLists(account: StarListAccount, owner: String, name: String): RepositoryListMemberships {
        val data = call(account, REPOSITORY_LISTS, buildJsonObject { put("owner", owner); put("name", name) })
        val repository = data.requiredObject("repository")
        val lists = repository.requiredObject("lists").requiredArray("nodes")
            .map { parseList(it as? JsonObject ?: error(tr("无法确认仓库已加入哪些列表，未更改任何分类")), account.login) }
        require(lists.map { it.id }.distinct().size == lists.size) { tr("GitHub 列表重复，请刷新") }
        require(lists.size <= PAGE_SIZE) { trf("一次最多读取 {0} 个 GitHub 列表，请刷新后再试", PAGE_SIZE) }
        return RepositoryListMemberships(
            repository.requiredString("id"),
            repository.requiredBoolean("viewerHasStarred"),
            lists,
            lists.map { it.id }.toSet(),
        )
    }

    /**
     * 兜底：没有 `Repository.lists` 时只能逐个列表读条目。为了少跑来回，一次请求用别名并排读
     * [MEMBERSHIP_BATCH] 个列表的第一页，[MEMBERSHIP_PARALLEL] 个请求并发；超过一页的大列表
     * 再单独往后翻，找到目标仓库就停。
     */
    private suspend fun scanMemberships(account: StarListAccount, owner: String, name: String): RepositoryListMemberships {
        val probe = call(account, REPOSITORY_PROBE, buildJsonObject { put("owner", owner); put("name", name) })
        val repository = probe.requiredObject("repository")
        val repositoryId = repository.requiredString("id")
        val starred = repository.requiredBoolean("viewerHasStarred")
        val lists = allLists(account, account.login)
        val pages = AtomicInteger()
        val records = AtomicInteger()
        val memberships = LinkedHashSet<String>()
        // 第一页放不下的大列表，等第一页都读完再单独往后翻
        val pending = LinkedHashMap<String, Pagination>()
        val waves = lists.chunked(MEMBERSHIP_BATCH).chunked(MEMBERSHIP_PARALLEL)
        for (wave in waves) {
            val scans = coroutineScope {
                wave.map { batch -> async { scanBatch(account, batch, repositoryId, pages, records) } }.awaitAll()
            }
            scans.forEach { scan ->
                scan.memberships.forEach { memberships += it }
                pending.putAll(scan.pending)
            }
        }
        // 大列表：接着往后翻，找到就停；读不完就报错
        for ((listId, start) in pending) {
            if (listId in memberships) continue
            val list = lists.first { it.id == listId }
            if (containsRepository(account, list, repositoryId, start, pages, records)) memberships += listId
        }
        return RepositoryListMemberships(repositoryId, starred, lists, memberships)
    }

    private class Pagination(val total: Int, val cursor: String, val read: Int, val firstIds: Set<String>)
    private class BatchScan(val memberships: List<String>, val pending: Map<String, Pagination>)

    /** 一次请求读完几个列表的第一页：别名并排，省掉每个列表一趟来回。 */
    private suspend fun scanBatch(
        account: StarListAccount,
        batch: List<GitHubStarList>,
        repositoryId: String,
        pages: AtomicInteger,
        records: AtomicInteger,
    ): BatchScan {
        require(pages.incrementAndGet() <= MAX_SCAN_PAGES) { incompleteMessage() }
        val fields = batch.indices.joinToString(" ") { index ->
            "l$index:node(id:\$id$index) { ... on UserList { id user { login } items(first:$PAGE_SIZE) { $PAGE_FIELDS nodes { ... on Repository { id } } } } }"
        }
        val declared = batch.indices.joinToString(", ") { "\$id$it:ID!" }
        val vars = buildJsonObject { batch.forEachIndexed { index, list -> put("id$index", list.id) } }
        val data = call(account, "query MobileGHBatchMemberships($declared) { viewer { login } $fields }", vars)
        val memberships = ArrayList<String>()
        val pending = LinkedHashMap<String, Pagination>()
        batch.forEachIndexed { index, list ->
            val node = data.requiredObject("l$index")
            require(node.requiredString("id") == list.id) { tr("GitHub 列表有变动，未更改任何分类。请刷新后再试") }
            require(node.requiredObject("user").requiredString("login").equals(account.login, true)) { tr("GitHub 列表有变动，未更改任何分类。请刷新后再试") }
            val itemPage = page(node.requiredObject("items")) { it.requiredString("id") }
            require(itemPage.items.toSet().size == itemPage.items.size) { tr("GitHub 返回了重复的仓库记录，未更改任何分类。请刷新后再试") }
            require(itemPage.totalCount <= MAX_LIST_ITEMS && records.addAndGet(itemPage.items.size) <= MAX_SCAN_ITEMS) { incompleteMessage() }
            val next = itemPage.nextCursor
            when {
                repositoryId in itemPage.items -> memberships += list.id
                next != null -> pending[list.id] = Pagination(itemPage.totalCount, next, itemPage.items.size, itemPage.items.toSet())
                else -> require(itemPage.items.size == itemPage.totalCount) { tr("未能加载列表里的所有仓库，未更改任何分类。请刷新后再试") }
            }
        }
        return BatchScan(memberships, pending)
    }

    /** 大列表：从第二页往后翻，读到目标仓库就停；超出总预算就报错。 */
    private suspend fun containsRepository(
        account: StarListAccount,
        list: GitHubStarList,
        repositoryId: String,
        start: Pagination,
        pages: AtomicInteger,
        records: AtomicInteger,
    ): Boolean {
        var after = start.cursor
        var read = 0
        val seen = HashSet(start.firstIds)
        val cursors = HashSet<String>()
        while (true) {
            require(pages.incrementAndGet() <= MAX_SCAN_PAGES) { incompleteMessage() }
            require(cursors.add(after)) { tr("GitHub 返回了重复的仓库记录，未更改任何分类。请刷新后再试") }
            val data = call(account, LIST_CONTAINS_REPOSITORY, buildJsonObject { put("id", list.id); putCursor(after) })
            val node = data.requiredObject("node")
            require(node.requiredString("id") == list.id) { tr("GitHub 列表有变动，未更改任何分类。请刷新后再试") }
            require(node.requiredObject("user").requiredString("login").equals(account.login, true)) { tr("GitHub 列表有变动，未更改任何分类。请刷新后再试") }
            val itemPage = page(node.requiredObject("items")) { it.requiredString("id") }
            require(itemPage.totalCount == start.total) { tr("GitHub 列表有变动，未更改任何分类。请刷新后再试") }
            require(itemPage.totalCount <= MAX_LIST_ITEMS && records.addAndGet(itemPage.items.size) <= MAX_SCAN_ITEMS) { incompleteMessage() }
            itemPage.items.forEach { itemId -> require(seen.add(itemId)) { tr("GitHub 返回了重复的仓库记录，未更改任何分类。请刷新后再试") } }
            if (repositoryId in itemPage.items) return true
            read += itemPage.items.size
            after = itemPage.nextCursor ?: break
        }
        require(start.read + read == start.total) { tr("未能加载列表里的所有仓库，未更改任何分类。请刷新后再试") }
        return false
    }

    /**
     * Replacement API: re-read complete memberships, then merge just the user's picker delta.
     *
     * GitHub 的列表不要求仓库在 Star 里，只是网页入口在 Stars 页；[allowUnstarred] 用于
     * 明确知道自己拥有的仓库（UI 已核实所有权限），此时不加 Star 也能加入列表。
     */
    suspend fun setRepositoryLists(
        account: StarListAccount, owner: String, name: String, selected: Set<String>, original: Set<String>,
        allowUnstarred: Boolean = false,
    ): Set<String> = mutationLock.withLock {
        val added = selected - original
        val removed = original - selected
        if (added.isEmpty() && removed.isEmpty()) return@withLock selected
        val latest = memberships(account, owner, name)
        require(added.isEmpty() || latest.starred || allowUnstarred) { tr("请先 Star 此仓库，再加入 GitHub 列表") }
        // 要新增的列表必须在自己的列表目录里；只做移除时用当前归属就够了
        val available = if (added.isEmpty()) latest.lists.map { it.id }.toSet() else allLists(account, account.login).map { it.id }.toSet()
        val ids = replacementMemberships(available, latest.memberships, added, removed)
        writeMemberships(account, latest.repositoryId, ids)
        ids
    }

    internal suspend fun editPicker(
        account: StarListAccount, owner: String, name: String, catalog: List<GitHubStarList>,
        edits: Map<String, Boolean>, allowUnstarred: Boolean, justRead: () -> RepositoryListMemberships?,
    ): RepositoryListMemberships = mutationLock.withLock {
        checkAccount(account)
        val latest = justRead() ?: memberships(account, owner, name)
        val added = edits.filterValues { it }.keys - latest.memberships
        val removed = edits.filterValues { !it }.keys
        require(added.isEmpty() || latest.starred || allowUnstarred) { tr("请先 Star 此仓库，再加入 GitHub 列表") }
        val available = catalog.filter { it.owner.equals(account.login, true) }.map { it.id }.toSet()
        val desired = replacementMemberships(available + latest.memberships, latest.memberships, added, removed)
        if (desired == latest.memberships) return@withLock latest
        writeMemberships(account, latest.repositoryId, desired)
        val joined = (latest.lists + catalog).filter { it.id in desired }.distinctBy { it.id }
        latest.copy(lists = joined, memberships = desired)
    }

    /**
     * 直接写入最终归属：勾了哪几个列表就写哪几个。
     *
     * 弹窗里已经读过一遍归属时不需要再扫所有列表——[updateUserListsForItem] 本来就是整组替换，
     * 传进去的就是结果。这样保存只有两个请求（取仓库节点 id + 写入），不会因为扫描慢或者
     * 扫描失败而保存不了。
     */
    suspend fun saveRepositoryLists(
        account: StarListAccount, owner: String, name: String, desired: Set<String>, allowUnstarred: Boolean = false,
    ) = mutationLock.withLock {
        require(LOGIN.matches(owner) && NAME.matches(name) && name !in setOf(".", "..")) { tr("无效的仓库信息") }
        require(desired.size <= MAX_LISTS) { trf("选择的列表超过 {0} 个，请到 GitHub 网页管理", MAX_LISTS) }
        val probe = call(account, REPOSITORY_PROBE, buildJsonObject { put("owner", owner); put("name", name) })
        val node = probe.requiredObject("repository")
        val repositoryId = node.requiredString("id")
        require(desired.isEmpty() || node.requiredBoolean("viewerHasStarred") || allowUnstarred) { tr("请先 Star 此仓库，再加入 GitHub 列表") }
        writeMemberships(account, repositoryId, desired)
    }

    private suspend fun writeMemberships(account: StarListAccount, repositoryId: String, desired: Set<String>) {
        val input = buildJsonObject { put("itemId", repositoryId); put("listIds", JsonArray(desired.sorted().map(::JsonPrimitive))) }
        val data = call(account, UPDATE_LISTS, buildJsonObject { put("input", input) })
        confirmLists(data.requiredObject("updateUserListsForItem"), repositoryId, account, desired)
    }

    /** 核对写入结果。目标账号、仓库和完整列表都必须明确返回，缺失字段不能当成成功。 */
    private fun confirmLists(payload: JsonObject, repositoryId: String, account: StarListAccount, expected: Set<String>) {
        val owner = payload.requiredObject("user").requiredString("login")
        require(owner.equals(account.login, true)) { tr("GitHub 返回了其他账号的列表") }
        val item = payload.requiredObject("item").requiredString("id")
        require(item == repositoryId) { tr("无法确认分类是否已更新，请刷新查看") }
        val returned = payload.requiredArray("lists")
            .map { (it as? JsonObject)?.requiredString("id") ?: error(tr("GitHub 返回的分类不完整，请刷新查看保存结果")) }
            .toSet()
        require(returned == expected) { tr("GitHub 上的分类与你选择的不一致，请刷新核对") }
    }

    internal fun replacementMemberships(available: Set<String>, current: Set<String>, added: Set<String>, removed: Set<String>): Set<String> {
        require(added.all { it in available } && current.all { it in available }) { tr("列表已删除或未完全加载，请重新选择") }
        return (current + added) - removed
    }

    private fun metadata(name: String, description: String, isPrivate: Boolean): JsonObject {
        val clean = name.trim()
        require(clean.isNotEmpty() && clean.length <= MAX_NAME && clean.none(Char::isISOControl)) { trf("列表名称需为 1–{0} 个字符", MAX_NAME) }
        require(description.trim().length <= MAX_DESCRIPTION) { trf("列表描述最多 {0} 个字符", MAX_DESCRIPTION) }
        return buildJsonObject { put("name", clean); put("description", description.trim()); put("isPrivate", isPrivate) }
    }

    private fun parseList(node: JsonObject, owner: String) = GitHubStarList(
        node.requiredString("id"), node.requiredString("name"), node.stringOrEmpty("description"), node.requiredBoolean("isPrivate"),
        node.requiredString("slug"), node.requiredObject("user").requiredString("login"), node.requiredObject("items").requiredInt("totalCount"),
        createdAt = node.stringOrEmpty("createdAt"),
        updatedAt = node.stringOrEmpty("updatedAt"),
        lastAddedAt = node.stringOrEmpty("lastAddedAt"),
    ).also { require(it.owner.equals(owner, true)) { tr("GitHub 返回了其他账号的列表") } }

    private fun listPage(connection: JsonObject, owner: String) = page(connection) { parseList(it, owner) }

    /**
     * 解析一页连接。[fromEnd] 表示这一页是用 `last:`/`before:` 从尾部读的：
     * 那么「还有更多」看 [hasPreviousPage]，下一页游标取 [startCursor]。
     */
    private fun <T> page(connection: JsonObject, fromEnd: Boolean = false, parse: (JsonObject) -> T): UserListPage<T> {
        val info = connection.requiredObject("pageInfo")
        val more = info.requiredBoolean(if (fromEnd) "hasPreviousPage" else "hasNextPage")
        val raw = info.stringOrEmpty(if (fromEnd) "startCursor" else "endCursor").takeIf { it.isNotBlank() }
        require(!more || raw != null) { tr("无法继续加载下一页，请刷新") }
        val nodes = connection.requiredArray("nodes")
        require(nodes.size <= PAGE_SIZE) { tr("这一页的内容超过读取上限，无法全部加载") }
        return UserListPage(nodes.map { parse(it as? JsonObject ?: error(tr("无法读取 GitHub 列表，未更改任何分类。请刷新后再试"))) }, connection.requiredInt("totalCount"), raw.takeIf { more })
    }
    private fun incompleteMessage() = trf("读取分类时超过上限（{0} 个列表、{1} 条记录、{2} 页）。为保留已有分类，没有更改任何列表。请到 GitHub 网页管理。", PAGE_SIZE, MAX_SCAN_ITEMS, MAX_SCAN_PAGES)
}

/** Strict GraphQL transport rejects partial errors and pins the account token for each request. */
object UserLists {
    val changes = MutableStateFlow(0L)
    private val json = Json { ignoreUnknownKeys = true }
    private val http by lazy { Api.http.newBuilder().retryOnConnectionFailure(false).build() }
    private val client = UserListsClient(StarListAccount::current, ::graphql)
    private const val MAX_RESPONSE_BYTES = 4L * 1024 * 1024
    @Volatile private var appContext: android.content.Context? = null

    fun init(context: android.content.Context) {
        appContext = context.applicationContext
    }

    private suspend fun executeGraphql(account: StarListAccount, token: String, requireSessionTokenMatch: Boolean, query: String, vars: JsonObject): JsonObject {
        val body = buildJsonObject { put("query", query); put("variables", vars) }
        val request = Api.buildApiRequest("POST", "/graphql", Api.jsonBody(body), force = true, callToken = token)
        suspend fun send(): Resp {
            currentCoroutineContext().ensureActive()
            check((!requireSessionTokenMatch || Session.token == token) && account.matches(StarListAccount.current())) { tr("账号已切换或退出") }
            return http.routed().newCall(request).await().use { response ->
                val source = response.body.source()
                require(!source.request(MAX_RESPONSE_BYTES + 1)) { tr("GitHub 列表数据过多，无法全部加载") }
                Resp(response.code, source.readUtf8(), response.headers)
            }
        }
        val data = withContext(Dispatchers.IO) {
            // Only queries may be retried: a failed mutation response can follow a committed write.
            var response = send()
            if (query.startsWith("query ") && response.code in 500..599) {
                AppLog.warn("lists", trf("GitHub 列表请求返回 {0}，正在重试", response.code))
                delay(800)
                response = send()
            }
            val raw = Api.ensureOk(response).body
            strictGraphqlData(json.parseToJsonElement(raw) as? JsonObject ?: error(tr("无法读取 GitHub 列表，请刷新后再试")))
        }
        check(account.matches(StarListAccount.current())) { tr("账号已切换或退出") }
        return data
    }

    private suspend fun graphql(account: StarListAccount, query: String, vars: JsonObject): JsonObject {
        check(account.matches(StarListAccount.current())) { tr("账号已切换或退出") }
        val token = Session.token ?: error(tr("请先登录 GitHub"))
        return try {
            executeGraphql(account, token, requireSessionTokenMatch = true, query = query, vars = vars)
        } catch (failure: ApiException) {
            // 官方 `Repository.lists(onlyOwnedByViewer: true)` 属于一方移动端字段：
            // 若当前使用普通 PAT 登录但同账号已启用本机 2FA 一方令牌，自动改用一方令牌直连，省去慢速全表扫描。
            val msg = failure.message.orEmpty()
            val mobileToken = if (query.contains("onlyOwnedByViewer") && msg.contains("lists") &&
                (msg.contains("doesn't exist") || msg.contains("undefined") || msg.contains("not exist") || msg.contains("Unknown"))
            ) appContext?.let { MobileApproval.mobileTokenFor(it, account.login) } else null
            if (mobileToken != null && mobileToken != token) {
                executeGraphql(account, mobileToken, requireSessionTokenMatch = false, query = query, vars = vars)
            } else {
                throw failure
            }
        }
    }
    internal fun strictGraphqlData(root: JsonObject): JsonObject {
        val errors = root["errors"] as? JsonArray
        if (!errors.isNullOrEmpty()) {
            val message = (errors.firstOrNull() as? JsonObject)?.stringOrEmpty("message")?.take(240)
            throw ApiException(400, DeviceAuth.insufficientScopes(message) ?: message?.takeIf { it.isNotBlank() } ?: tr("未能完成 GitHub 列表操作，请刷新查看结果"))
        }
        return root.requiredObject("data")
    }
    suspend fun lists(account: StarListAccount, login: String) = client.allLists(account, login)
    suspend fun items(account: StarListAccount, list: GitHubStarList, cursor: String? = null, descending: Boolean = false) =
        client.items(account, list, cursor, descending)
    suspend fun memberships(account: StarListAccount, owner: String, name: String) = client.memberships(account, owner, name)
    internal suspend fun editPicker(
        account: StarListAccount, repo: Repo, catalog: List<GitHubStarList>, edits: Map<String, Boolean>,
        allowUnstarred: Boolean, justRead: () -> RepositoryListMemberships?,
    ): RepositoryListMemberships {
        val confirmed = client.editPicker(account, repo.owner.login, repo.name, catalog, edits, allowUnstarred, justRead)
        changes.update { it + 1 }
        return confirmed
    }
    suspend fun create(account: StarListAccount, name: String, description: String, isPrivate: Boolean) = client.create(account, name, description, isPrivate).also { changes.update { it + 1 } }
    suspend fun update(account: StarListAccount, list: GitHubStarList, name: String, description: String, isPrivate: Boolean) = client.update(account, list, name, description, isPrivate).also { changes.update { it + 1 } }
    suspend fun delete(account: StarListAccount, list: GitHubStarList) { client.delete(account, list); changes.update { it + 1 } }
    suspend fun setRepositoryLists(
        account: StarListAccount, owner: String, name: String, selected: Set<String>, original: Set<String>,
        allowUnstarred: Boolean = false,
    ): Set<String> {
        val confirmed = client.setRepositoryLists(account, owner, name, selected, original, allowUnstarred)
        changes.update { it + 1 }
        return confirmed
    }
    suspend fun saveRepositoryLists(
        account: StarListAccount, owner: String, name: String, desired: Set<String>, allowUnstarred: Boolean = false,
    ) {
        client.saveRepositoryLists(account, owner, name, desired, allowUnstarred)
        changes.update { it + 1 }
    }
    suspend fun addRepositories(account: StarListAccount, listId: String, repos: List<Repo>) {
        require(repos.size <= UserListsClient.MAX_BATCH_ADD) { trf("一次最多添加 {0} 个仓库", UserListsClient.MAX_BATCH_ADD) }
        var completed = 0
        try {
            for (repo in repos.distinctBy { it.id }) {
                setRepositoryLists(account, repo.owner.login, repo.name, setOf(listId), emptySet())
                completed++
            }
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            val reason = failure.networkHint() ?: failure.message ?: tr("请求失败")
            throw IllegalStateException(trf("已处理 {0} 个仓库。请刷新查看结果，已有分类会在重试时保留。{1}", completed, reason), failure)
        }
    }
}

private fun kotlinx.serialization.json.JsonObjectBuilder.putCursor(cursor: String?) { put("after", cursor?.let(::JsonPrimitive) ?: JsonNull) }
private fun JsonObject.requiredObject(name: String) = this[name] as? JsonObject ?: error(trf("GitHub 列表信息不完整（{0}），请刷新", name))
private fun JsonObject.requiredArray(name: String) = this[name] as? JsonArray ?: error(trf("GitHub 列表信息不完整（{0}），请刷新", name))
private fun JsonObject.requiredString(name: String) = (this[name] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() } ?: error(trf("GitHub 列表信息不完整（{0}），请刷新", name))
private fun JsonObject.stringOrEmpty(name: String) = (this[name] as? JsonPrimitive)?.contentOrNull.orEmpty()
private fun JsonObject.requiredBoolean(name: String) = (this[name] as? JsonPrimitive)?.booleanOrNull ?: error(trf("GitHub 列表信息不完整（{0}），请刷新", name))
private fun JsonObject.requiredInt(name: String) = (this[name] as? JsonPrimitive)?.intOrNull?.takeIf { it >= 0 } ?: error(trf("GitHub 列表信息不完整（{0}），请刷新", name))
