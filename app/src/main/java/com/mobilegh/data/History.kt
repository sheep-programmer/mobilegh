package com.mobilegh.data

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import com.mobilegh.nav.Links
import com.mobilegh.nav.Screen
import java.util.concurrent.Executor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asExecutor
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

class HistoryStore internal constructor(
    private val storage: LocalRecordStorage,
    private val writer: Executor = Executor { it.run() },
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val loginPattern = Regex("[A-Za-z0-9][A-Za-z0-9-]{0,38}")
    private val snapshots = mutableMapOf<String, HistoryData>()
    private val pendingVisits = mutableMapOf<String, List<RecentRepository>>()

    private fun key(login: String): String {
        require(loginPattern.matches(login))
        return "history:${login.lowercase()}"
    }

    private fun load(key: String): HistoryData {
        val raw = storage.read(key) ?: return HistoryData()
        if (raw.length > 131_072) return HistoryData()
        val data = runCatching { json.decodeFromString<HistoryData>(raw) }.getOrDefault(HistoryData())
        return HistoryData(
            data.searches.filter { validSearch(it) }.distinct().take(20),
            recent(data.repositories.filter { validRepo(it) }),
        )
    }

    fun read(login: String): HistoryData = snapshot(key(login))

    private fun snapshot(key: String): HistoryData {
        synchronized(this) { snapshots[key]?.let { return it } }
        val stored = load(key)
        return synchronized(this) {
            snapshots[key]?.let { return it }
            snapshots[key] = stored
            val visits = pendingVisits.remove(key) ?: return stored
            save(key, stored.copy(repositories = recent(visits + stored.repositories)))
        }
    }

    private fun recent(entries: List<RecentRepository>) = entries.distinctBy { it.fullName.lowercase() }.take(50)

    @Synchronized
    internal fun visit(login: String, owner: String, name: String): Boolean {
        val key = key(login)
        val entry = RecentRepository(owner, name)
        val old = snapshots[key]
        val repositories = old?.repositories ?: pendingVisits[key].orEmpty()
        if (repositories.firstOrNull() == entry || !validRepo(entry)) return false
        val updated = (listOf(entry) + repositories.filterNot {
            it.owner.equals(owner, true) && it.name.equals(name, true)
        }).take(50)
        if (old != null) {
            save(key, old.copy(repositories = updated))
        } else if (pendingVisits.put(key, updated) == null) {
            writer.execute { snapshot(key) }
        }
        return true
    }

    private fun change(login: String, transform: (HistoryData) -> HistoryData): HistoryData {
        val key = key(login)
        snapshot(key)
        return synchronized(this) { save(key, transform(snapshots.getValue(key))) }
    }

    private fun save(key: String, data: HistoryData): HistoryData {
        val old = snapshots.getValue(key)
        if (old == data) return old
        snapshots[key] = data
        writer.execute { storage.write(key, json.encodeToString(data)) }
        return data
    }

    fun search(login: String, query: String, type: Int, keyword: String = "", filters: String? = null): HistoryData {
        val entry = SearchHistoryEntry(query.trim(), type, keyword.trim(), filters)
        return change(login) { old ->
            if (!validSearch(entry)) old
            else old.copy(searches = (listOf(entry) + old.searches.filterNot { it == entry }).take(20))
        }
    }
    fun repository(login: String, owner: String, name: String): HistoryData {
        visit(login, owner, name)
        return read(login)
    }
    fun removeSearch(login: String, entry: SearchHistoryEntry): HistoryData = change(login) { old ->
        val exactRemoved = old.searches.filterNot { it == entry }
        val next = if (exactRemoved.size != old.searches.size) exactRemoved
        else old.searches.filterNot { it.type == entry.type && it.query.equals(entry.query, ignoreCase = true) }
        old.copy(searches = next)
    }
    fun clearSearches(login: String): HistoryData = change(login) { old ->
        old.copy(searches = emptyList())
    }
    fun removeRepository(login: String, entry: RecentRepository): HistoryData = change(login) { old ->
        old.copy(repositories = old.repositories.filterNot { it.fullName.equals(entry.fullName, true) })
    }
    fun clearRepositories(login: String): HistoryData = change(login) { old ->
        old.copy(repositories = emptyList())
    }
    fun restoreSearches(login: String, entries: List<SearchHistoryEntry>): HistoryData = change(login) { old ->
        old.copy(searches = entries.filter { validSearch(it) }.distinct().take(20))
    }
    fun restoreRepositories(login: String, entries: List<RecentRepository>): HistoryData = change(login) { old ->
        old.copy(repositories = recent(entries.filter { validRepo(it) }))
    }
    private fun validSearch(entry: SearchHistoryEntry) = entry.query.length in 1..512 && entry.query.isNotBlank() && entry.query.none(Char::isISOControl) && entry.type in SearchType.REPO..SearchType.TOPIC
    private fun validRepo(entry: RecentRepository) = Links.fromInput(entry.fullName) is Screen.Repo
}

object History {
    private var store: HistoryStore? = null
    private val writer = Dispatchers.IO.limitedParallelism(1).asExecutor()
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
        }, writer)
    }
    fun data(): HistoryData {
        revision
        return Session.login?.let { store?.read(it) } ?: HistoryData()
    }
    private fun change(block: HistoryStore.(String) -> HistoryData) {
        val login = Session.login ?: return
        val current = store ?: return
        val before = current.read(login)
        if (current.block(login) !== before) changed()
    }
    private fun changed() {
        revision++
        _changes.value = revision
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
        val login = Session.login ?: return
        if (store?.visit(login, repo.first, repo.second) == true) changed()
    }
}
