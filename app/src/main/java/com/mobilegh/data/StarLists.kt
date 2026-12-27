package com.mobilegh.data

import android.content.Context
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.Locale
import java.util.UUID
import com.mobilegh.i18n.tr
import com.mobilegh.i18n.trf

/** Only repository identity is persisted, not tokens, private descriptions, or API responses. */
@Serializable
data class ListedRepository(val id: Long, val fullName: String, val isPrivate: Boolean = false) {
    val owner: String get() = fullName.substringBefore('/')
    val name: String get() = fullName.substringAfter('/')

    companion object {
        fun from(repo: Repo) = ListedRepository(repo.id, "${repo.owner.login}/${repo.name}", repo.isPrivate)
    }
}

@Serializable
data class LocalStarList(
    val id: String,
    val name: String,
    val description: String = "",
    val repositories: List<ListedRepository> = emptyList(),
)

/** Captured when opening the screen; old jobs cannot read/write after logout/account switch. */
data class StarListAccount(val login: String, val generation: Int) {
    internal fun matches(active: StarListAccount?) =
        active != null && active.generation == generation && active.login.equals(login, true)

    companion object {
        internal fun current() = Session.login?.takeIf { Session.token != null }?.let { StarListAccount(it, Session.generation) }
    }
}

internal interface StarListStorage {
    fun read(key: String): String?
    fun write(key: String, value: String): Boolean
}

@Serializable
private data class StoredStarLists(val savedAt: Long = 0, val lists: List<LocalStarList> = emptyList())

/** Account-guarded local CRUD. Run disk operations on Dispatchers.IO. No GitHub writes. */
class LocalStarListsStore internal constructor(
    private val storage: StarListStorage,
    private val activeAccount: () -> StarListAccount?,
) {
    companion object {
        const val MAX_LISTS = 40
        const val MAX_REPOSITORIES = 200
        const val MAX_MEMBERSHIPS = 1000
        const val MAX_NAME = 80
        const val MAX_DESCRIPTION = 280
        internal const val MAX_BYTES = 512 * 1024
        private val lock = Any()
        private val json = Json { ignoreUnknownKeys = true }
        private val LOGIN = Regex("[A-Za-z0-9-]{1,39}")
        private val FULL_NAME = Regex("[A-Za-z0-9-]{1,39}/[A-Za-z0-9_.-]{1,100}")
    }

    fun read(account: StarListAccount): List<LocalStarList> = synchronized(lock) {
        val state = readState(account)
        checkAccount(account)
        state.lists
    }

    fun create(account: StarListAccount, name: String, description: String = ""): List<LocalStarList> = change(account) { lists ->
        require(lists.size < MAX_LISTS) { trf("每个账号最多创建 {0} 个本机列表", MAX_LISTS) }
        val clean = checkedName(name)
        checkUniqueName(lists, clean)
        lists + LocalStarList(UUID.randomUUID().toString(), clean, checkedDescription(description))
    }

    fun update(account: StarListAccount, id: String, name: String, description: String): List<LocalStarList> = change(account) { lists ->
        require(lists.any { it.id == id }) { tr("列表已被删除，请返回重试") }
        val clean = checkedName(name)
        checkUniqueName(lists.filterNot { it.id == id }, clean)
        lists.map { if (it.id == id) it.copy(name = clean, description = checkedDescription(description)) else it }
    }

    fun delete(account: StarListAccount, id: String): List<LocalStarList> = change(account) { lists ->
        require(lists.any { it.id == id }) { tr("列表已被删除，请返回重试") }
        lists.filterNot { it.id == id }
    }

    fun addRepositories(account: StarListAccount, id: String, repositories: List<ListedRepository>): List<LocalStarList> = change(account) { lists ->
        require(lists.any { it.id == id }) { tr("列表已被删除，请返回重试") }
        repositories.forEach(::checkRepository)
        lists.map { list ->
            if (list.id != id) list else {
                val merged = (list.repositories + repositories).distinctBy { it.id }
                require(merged.size <= MAX_REPOSITORIES) { trf("每个本机列表最多保存 {0} 个仓库", MAX_REPOSITORIES) }
                list.copy(repositories = merged)
            }
        }
    }

    fun removeRepository(account: StarListAccount, id: String, repositoryId: Long): List<LocalStarList> = change(account) { lists ->
        require(lists.any { it.id == id }) { tr("列表已被删除，请返回重试") }
        lists.map { if (it.id == id) it.copy(repositories = it.repositories.filterNot { repo -> repo.id == repositoryId }) else it }
    }

    /** Apply only the picker delta to the latest disk state, preserving concurrent memberships. */
    fun setRepositoryLists(
        account: StarListAccount,
        repository: ListedRepository,
        listIds: Set<String>,
        originalListIds: Set<String>,
    ): List<LocalStarList> = change(account) { lists ->
        checkRepository(repository)
        val added = listIds - originalListIds
        val removed = originalListIds - listIds
        require(added.all { id -> lists.any { it.id == id } }) { tr("列表已被删除，请重新选择") }
        lists.map { list ->
            if (list.id !in added && list.id !in removed) list else {
                val others = list.repositories.filterNot { it.id == repository.id }
                val members = if (list.id in added) others + repository else others
                require(members.size <= MAX_REPOSITORIES) { trf("「{0}」最多保存 {1} 个仓库", list.name, MAX_REPOSITORIES) }
                list.copy(repositories = members)
            }
        }
    }

    private fun change(account: StarListAccount, transform: (List<LocalStarList>) -> List<LocalStarList>): List<LocalStarList> = synchronized(lock) {
        val lists = transform(readState(account).lists)
        checkLists(lists)
        val encoded = json.encodeToString(StoredStarLists(System.currentTimeMillis(), lists))
        require(encoded.toByteArray(Charsets.UTF_8).size <= MAX_BYTES) { tr("本机列表内容过多，无法保存") }
        val key = key(account)
        checkAccount(account)
        check(storage.write(key, encoded)) { tr("本机列表保存失败，请重试") }
        checkAccount(account)
        lists
    }

    private fun readState(account: StarListAccount): StoredStarLists {
        checkAccount(account)
        val raw = storage.read(key(account)) ?: return StoredStarLists()
        require(raw.length <= MAX_BYTES && raw.toByteArray(Charsets.UTF_8).size <= MAX_BYTES) { tr("本机列表内容过多，无法读取") }
        val state = try { json.decodeFromString<StoredStarLists>(raw) } catch (_: Exception) {
            throw IllegalStateException(tr("无法读取本机列表，原有数据已保留"))
        }
        checkLists(state.lists)
        return state
    }

    private fun checkAccount(account: StarListAccount) {
        check(LOGIN.matches(account.login) && account.matches(activeAccount())) { tr("账号已切换或退出，请重新打开本机列表") }
    }

    private fun key(account: StarListAccount) = "account:${account.login.lowercase(Locale.ROOT)}"

    private fun checkedName(value: String): String = value.trim().also {
        require(it.isNotEmpty() && it.length <= MAX_NAME && it.none(Char::isISOControl)) { trf("列表名称需为 1–{0} 个字符", MAX_NAME) }
    }

    private fun checkedDescription(value: String): String = value.trim().also {
        require(it.length <= MAX_DESCRIPTION) { trf("列表描述最多 {0} 个字符", MAX_DESCRIPTION) }
    }

    private fun checkUniqueName(lists: List<LocalStarList>, name: String) {
        require(lists.none { it.name.equals(name, true) }) { tr("本机已有同名列表，请换个名称") }
    }

    private fun checkRepository(repo: ListedRepository) {
        require(repo.id > 0 && FULL_NAME.matches(repo.fullName) && repo.name !in setOf(".", "..")) { tr("无效的仓库信息") }
    }

    private fun checkLists(lists: List<LocalStarList>) {
        require(lists.size <= MAX_LISTS && lists.sumOf { it.repositories.size } <= MAX_MEMBERSHIPS) {
            trf("每个账号最多保存 {0} 个本机列表、{1} 条仓库记录", MAX_LISTS, MAX_MEMBERSHIPS)
        }
        require(lists.distinctBy { it.id }.size == lists.size) { tr("本机列表数据重复") }
        lists.forEach { list ->
            require(list.id.isNotBlank() && list.id.length <= 64) { tr("无效的本机列表数据") }
            checkedName(list.name)
            checkedDescription(list.description)
            require(list.repositories.size <= MAX_REPOSITORIES && list.repositories.distinctBy { it.id }.size == list.repositories.size) { tr("本机列表中的仓库数量超限或有重复") }
            list.repositories.forEach(::checkRepository)
        }
    }
}

/** Lazy initialization keeps AppRoot/Session unchanged. Tokens and cookies are never stored here. */
object StarLists {
    fun store(context: Context): LocalStarListsStore {
        val prefs = context.applicationContext.getSharedPreferences("local_star_lists_v1", Context.MODE_PRIVATE)
        return LocalStarListsStore(object : StarListStorage {
            override fun read(key: String) = prefs.getString(key, null)
            override fun write(key: String, value: String) = prefs.edit().putString(key, value).commit()
        }, StarListAccount::current)
    }
}
