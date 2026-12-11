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
    @Volatile private var cachedKey: String? = null
    @Volatile private var cachedItems: List<SavedItem> = emptyList()
    var revision by mutableIntStateOf(0)
        private set
    private val _changes = MutableStateFlow(0)
    val changes: StateFlow<Int> get() = _changes
    private val json = Json { ignoreUnknownKeys = true }

    fun init(context: Context) {
        prefs = context.applicationContext.getSharedPreferences("saved_items_v1", Context.MODE_PRIVATE)
        cachedKey = null
    }

    private fun key(): String = Session.login?.let { "saved:$it" } ?: "saved:anonymous"

    fun all(): List<SavedItem> {
        val rev = revision
        val k = "$rev:${key()}"
        if (cachedKey == k) return cachedItems
        val p = prefs ?: return emptyList()
        val raw = p.getString(key(), null)
        val loaded = if (raw == null) emptyList() else runCatching { json.decodeFromString<List<SavedItem>>(raw) }.getOrDefault(emptyList())
        cachedKey = k
        cachedItems = loaded
        return loaded
    }

    fun isSaved(id: String): Boolean = all().any { it.id == id }

    fun count(): Int = all().size

    private fun commit(next: List<SavedItem>) {
        val p = prefs ?: return
        p.edit().putString(key(), json.encodeToString(next)).apply()
        val nextRev = revision + 1
        cachedKey = "$nextRev:${key()}"
        cachedItems = next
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
