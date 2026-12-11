package com.mobilegh.data

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import com.mobilegh.nav.Links
import com.mobilegh.nav.Screen
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

internal interface LocalRecordStorage {
    fun read(key: String): String?
    fun write(key: String, value: String)
    fun remove(key: String)
    /** 已保存的全部键（草稿列表用来遍历）；不需要遍历的存储可以不实现 */
    fun keys(): Collection<String> = emptyList()
}

@Serializable
data class SearchHistoryEntry(val query: String, val type: Int = 0, val keyword: String = "", val filters: String? = null)

@Serializable
data class RecentRepository(val owner: String, val name: String) {
    val fullName: String get() = "$owner/$name"
}

@Serializable
data class HistoryData(
    val searches: List<SearchHistoryEntry> = emptyList(),
    val repositories: List<RecentRepository> = emptyList(),
)

class HistoryStore internal constructor(private val storage: LocalRecordStorage) {
    private val json = Json { ignoreUnknownKeys = true }
    private fun key(login: String): String {
        require(Regex("[A-Za-z0-9][A-Za-z0-9-]{0,38}").matches(login))
        return "history:${login.lowercase()}"
    }
    fun read(login: String): HistoryData {
        val raw = storage.read(key(login)) ?: return HistoryData()
        if (raw.length > 131_072) return HistoryData()
        val data = runCatching { json.decodeFromString<HistoryData>(raw) }.getOrDefault(HistoryData())
        return HistoryData(
            data.searches.filter { validSearch(it) }.distinct().take(20),
            data.repositories.filter { validRepo(it) }.distinctBy { it.fullName.lowercase() }.take(50),
        )
    }
    fun search(login: String, query: String, type: Int, keyword: String = "", filters: String? = null): HistoryData {
        val entry = SearchHistoryEntry(query.trim(), type, keyword.trim(), filters)
        val old = read(login)
        if (!validSearch(entry)) return old
        return old.copy(searches = (listOf(entry) + old.searches.filterNot { it == entry }).take(20)).also { save(login, it) }
    }
    fun repository(login: String, owner: String, name: String): HistoryData {
        val entry = RecentRepository(owner, name)
        val old = read(login)
        if (!validRepo(entry)) return old
        return old.copy(repositories = (listOf(entry) + old.repositories.filterNot { it.fullName.equals(entry.fullName, true) }).take(50)).also { save(login, it) }
    }
    fun removeSearch(login: String, entry: SearchHistoryEntry): HistoryData = read(login).let { old ->
        val exactRemoved = old.searches.filterNot { it == entry }
        val next = if (exactRemoved.size != old.searches.size) exactRemoved
        else old.searches.filterNot { it.type == entry.type && it.query.equals(entry.query, ignoreCase = true) }
        old.copy(searches = next).also { save(login, it) }
    }
    fun clearSearches(login: String): HistoryData = read(login).let { old ->
        old.copy(searches = emptyList()).also { save(login, it) }
    }
    fun removeRepository(login: String, entry: RecentRepository): HistoryData = read(login).let { old ->
        old.copy(repositories = old.repositories.filterNot { r -> r.fullName.equals(entry.fullName, true) }).also { save(login, it) }
    }
    fun clearRepositories(login: String): HistoryData = read(login).let { old ->
        old.copy(repositories = emptyList()).also { save(login, it) }
    }
    fun restoreSearches(login: String, entries: List<SearchHistoryEntry>): HistoryData = read(login).let { old ->
        old.copy(searches = entries.filter { validSearch(it) }.distinct().take(20)).also { save(login, it) }
    }
    fun restoreRepositories(login: String, entries: List<RecentRepository>): HistoryData = read(login).let { old ->
        old.copy(repositories = entries.filter { validRepo(it) }.distinctBy { it.fullName.lowercase() }.take(50)).also { save(login, it) }
    }
    private fun save(login: String, data: HistoryData) = storage.write(key(login), json.encodeToString(data))
    private fun validSearch(entry: SearchHistoryEntry) = entry.query.length in 1..512 && entry.query.isNotBlank() && entry.query.none(Char::isISOControl) && entry.type in 0..4
    private fun validRepo(entry: RecentRepository) = Links.fromInput(entry.fullName) is Screen.Repo
}

object History {
    private var store: HistoryStore? = null
    @Volatile private var cachedKey: String? = null
    @Volatile private var cachedData: HistoryData = HistoryData()
    var revision by mutableIntStateOf(0)
        private set
    private val _changes = MutableStateFlow(0)
    val changes: StateFlow<Int> get() = _changes

    fun init(context: Context) {
        val prefs = context.getSharedPreferences("navigation_history_v1", Context.MODE_PRIVATE)
        store = HistoryStore(object : LocalRecordStorage {
            override fun read(key: String) = prefs.getString(key, null)
            override fun write(key: String, value: String) { prefs.edit().putString(key, value).apply() }
            override fun remove(key: String) { prefs.edit().remove(key).apply() }
        })
        cachedKey = null
    }
    fun data(): HistoryData = readCached(Session.login, revision)
    private fun readCached(login: String?, rev: Int): HistoryData {
        if (login == null) return HistoryData()
        val key = "$rev:${login.lowercase()}"
        if (cachedKey == key) return cachedData
        val loaded = store?.read(login) ?: HistoryData()
        cachedKey = key
        cachedData = loaded
        return loaded
    }
    private fun change(block: HistoryStore.(String) -> HistoryData) {
        val login = Session.login ?: return
        val updated = store?.block(login) ?: return
        val nextRev = revision + 1
        cachedKey = "$nextRev:${login.lowercase()}"
        cachedData = updated
        revision = nextRev
        _changes.value = nextRev
    }
    fun search(query: String, type: Int, keyword: String = "", filters: String? = null) = change { login -> search(login, query, type, keyword, filters) }
    fun removeSearch(entry: SearchHistoryEntry) = change { removeSearch(it, entry) }
    fun clearSearches() = change { clearSearches(it) }
    fun restoreSearches(entries: List<SearchHistoryEntry>) = change { restoreSearches(it, entries) }
    fun removeRepository(entry: RecentRepository) = change { removeRepository(it, entry) }
    fun clearRepositories() = change { clearRepositories(it) }
    fun restoreRepositories(entries: List<RecentRepository>) = change { restoreRepositories(it, entries) }
    fun navigation(screen: Screen) {
        val repo = when (screen) {
            is Screen.Repo -> screen.owner to screen.name
            is Screen.Files -> screen.owner to screen.name
            is Screen.FileView -> screen.owner to screen.name
            is Screen.Blob -> screen.owner to screen.name
            is Screen.IssueDetail -> screen.owner to screen.name
            is Screen.DiscussionDetail -> screen.owner to screen.name
            else -> null
        } ?: return
        change { repository(it, repo.first, repo.second) }
    }
}
