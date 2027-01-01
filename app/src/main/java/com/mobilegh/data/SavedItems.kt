package com.mobilegh.data

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
enum class SavedKind {
    Issue, PullRequest, Repo, Discussion
}

@Serializable
data class SavedItem(
    val id: String,
    val kind: SavedKind,
    val owner: String,
    val name: String,
    val number: Int? = null,
    val title: String,
    val state: String? = null,
    val savedAt: Long = System.currentTimeMillis(),
)

object SavedItems {
    private var prefs: android.content.SharedPreferences? = null
    private class Snapshot(val login: String?, val revision: Int, val items: List<SavedItem>) {
        val ids = items.mapTo(HashSet(items.size)) { it.id }
    }
    @Volatile private var cached: Snapshot? = null
    var revision by mutableIntStateOf(0)
        private set
    private val _changes = MutableStateFlow(0)
    val changes: StateFlow<Int> get() = _changes
    private val json = Json { ignoreUnknownKeys = true }

    fun init(context: Context) {
        prefs = context.applicationContext.getSharedPreferences("saved_items_v1", Context.MODE_PRIVATE)
        cached = null
    }

    private fun key(login: String?) = "saved:${login ?: "anonymous"}"

    private fun snapshot(): Snapshot {
        val rev = revision
        val login = Session.login
        cached?.let { if (it.revision == rev && it.login == login) return it }
        val raw = prefs?.getString(key(login), null)
        val loaded = if (raw == null) emptyList() else runCatching { json.decodeFromString<List<SavedItem>>(raw) }.getOrDefault(emptyList())
        return Snapshot(login, rev, loaded).also { cached = it }
    }

    fun all(): List<SavedItem> = snapshot().items

    fun isSaved(id: String): Boolean = id in snapshot().ids

    fun count(): Int = all().size

    private fun commit(next: List<SavedItem>) {
        val p = prefs ?: return
        val login = Session.login
        p.edit().putString(key(login), json.encodeToString(next)).apply()
        val nextRev = revision + 1
        cached = Snapshot(login, nextRev, next)
        revision = nextRev
        _changes.value = nextRev
    }

    fun save(item: SavedItem) {
        val current = all().filter { it.id != item.id }.toMutableList()
        current.add(0, item)
        commit(current)
    }

    fun remove(id: String) {
        commit(all().filter { it.id != id })
    }

    fun toggle(item: SavedItem): Boolean {
        return if (isSaved(item.id)) {
            remove(item.id)
            false
        } else {
            save(item)
            true
        }
    }
}
