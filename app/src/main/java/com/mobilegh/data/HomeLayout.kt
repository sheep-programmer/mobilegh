package com.mobilegh.data

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Job
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.UUID
import com.mobilegh.i18n.tr
import com.mobilegh.i18n.trf

/** 首页「我的工作」里的内置入口；顺序即默认布局 */
enum class BuiltinShortcut(val id: String, val defaultVisible: Boolean = true) {
    Activity("activity"), Issues("issues"), Pulls("pulls"), Favorites("favorites"), Saved("saved"), Repos("repos"), Orgs("orgs"),
    Stars("stars"), Lists("lists"), Gists("gists"), Recent("recent"),
    Projects("projects"), Drafts("drafts"), Settings("settings"), Invitations("invitations", defaultVisible = false),
    Codespaces("codespaces", defaultVisible = false), Marketplace("marketplace", defaultVisible = false);

    companion object {
        fun of(id: String) = entries.firstOrNull { it.id == id }
    }
}

/** 保存的搜索可选的图标（固定的一组 Octicon，界面层负责映射到图标资源） */
val SAVED_SEARCH_ICONS = listOf("search", "issue", "pr", "bug", "tag", "milestone", "mention", "eye", "flame", "zap", "star", "bookmark")

@Serializable
data class FavoriteRepo(val owner: String, val name: String, val nodeId: String? = null) {
    val fullName: String get() = "$owner/$name"
}

@Serializable
data class SavedSearch(
    val id: String,
    val name: String,
    val icon: String = "search",
    val query: IssueQuery = IssueQuery(),
    val cloudId: String? = null,
    val rawQuery: String? = null,
    val searchType: String? = null,
)

@Serializable
data class ShortcutSlot(val id: String, val visible: Boolean = true)

/** 首页布局；shortcuts 为 null 表示从未编辑过，使用默认布局 */
@Serializable
data class HomeLayout(
    val favorites: List<FavoriteRepo> = emptyList(),
    val shortcuts: List<ShortcutSlot>? = null,
    val searches: List<SavedSearch> = emptyList(),
    val pinnedSynced: Boolean = false,
    /** 上一次从 GitHub 置顶仓库同步进来的仓库全名（小写），用于后续取消置顶时精确同步移除。 */
    val syncedPinned: List<String> = emptyList(),
    /** 是否已与 GitHub 官方客户端云端收藏（dashboardPinnedItems）完成过至少一次同步。 */
    val cloudFavoritesSynced: Boolean = false,
    /** 是否已与 GitHub 官方客户端首页配置（dashboard.navLinks / shortcuts）完成过至少一次同步。 */
    val cloudDashboardSynced: Boolean = false,
) {
    /** 实际生效的入口顺序：未知 id 丢弃，新增的内置入口与保存的搜索追加在末尾 */
    fun slots(): List<ShortcutSlot> {
        val known = BuiltinShortcut.entries.map { it.id } + searches.map { searchSlotId(it.id) }
        val stored = (shortcuts ?: BuiltinShortcut.entries.map { ShortcutSlot(it.id, it.defaultVisible) }).filter { it.id in known }.distinctBy { it.id }
        val missing = known.filter { id -> stored.none { it.id == id } }.map { id ->
            ShortcutSlot(id, visible = BuiltinShortcut.of(id)?.defaultVisible ?: true)
        }
        return stored + missing
    }

    fun visibleSlots(): List<ShortcutSlot> = slots().filter { it.visible }

    /** Move a favorite to an absolute position; invalid or identical indices leave the layout unchanged. */
    fun moveFavoriteTo(fromIndex: Int, toIndex: Int): HomeLayout {
        val moved = favorites.movedTo(fromIndex, toIndex)
        return if (moved === favorites) this else copy(favorites = moved)
    }

    /** Move a shortcut slot to an absolute position while preserving visibility. */
    fun moveShortcutTo(fromIndex: Int, toIndex: Int): HomeLayout {
        val current = slots()
        val moved = current.movedTo(fromIndex, toIndex)
        return if (moved === current) this else copy(shortcuts = moved)
    }

    fun isFavorite(owner: String, name: String) = favorites.any { it.fullName.equals("$owner/$name", true) }

    fun search(slotId: String): SavedSearch? = searches.firstOrNull { searchSlotId(it.id) == slotId }

    companion object {
        const val MAX_FAVORITES = 25
        const val MAX_SEARCHES = 12
        const val MAX_NAME = 24
        fun searchSlotId(id: String) = "search:$id"
    }
}

/** 把 list[from] 移动到绝对位置 to，越界或位置相同时原样返回 */
fun <T> List<T>.movedTo(from: Int, to: Int): List<T> {
    if (from !in indices || to !in indices || from == to) return this
    val moved = toMutableList()
    moved.add(to, moved.removeAt(from))
    return moved
}

/** 把 list[from] 移动 delta 位，越界时原样返回 */
fun <T> List<T>.moved(from: Int, delta: Int): List<T> = movedTo(from, from + delta)

/** 按账号保存在本机；只保存仓库名与查询条件，不保存任何 API 数据 */
class HomeLayoutStore internal constructor(private val storage: LocalRecordStorage) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }
    internal var revision = 0
        private set
    private val repoName = Regex("[A-Za-z0-9-]{1,39}/[A-Za-z0-9_.-]{1,100}")

    private fun key(login: String): String {
        require(Regex("[A-Za-z0-9][A-Za-z0-9-]{0,38}").matches(login))
        return "home:${login.lowercase()}"
    }

    fun read(login: String): HomeLayout {
        val raw = storage.read(key(login)) ?: return HomeLayout()
        if (raw.length > 65_536) return HomeLayout()
        val data = runCatching { json.decodeFromString<HomeLayout>(raw) }.getOrDefault(HomeLayout())
        return data.copy(
            favorites = data.favorites.filter { repoName.matches(it.fullName) }.distinctBy { it.fullName.lowercase() }.take(HomeLayout.MAX_FAVORITES),
            searches = data.searches.filter { it.id.isNotBlank() && it.name.isNotBlank() }.distinctBy { it.id }.take(HomeLayout.MAX_SEARCHES)
                .map { it.copy(icon = it.icon.takeIf { i -> i in SAVED_SEARCH_ICONS } ?: "search", query = it.query.normalized()) },
        )
    }

    fun encode(layout: HomeLayout): String = json.encodeToString(layout)

    private fun change(login: String, block: (HomeLayout) -> HomeLayout): HomeLayout {
        val previous = read(login)
        val next = block(previous)
        if (next != previous) {
            storage.write(key(login), encode(next))
            revision++
        }
        return next
    }

    fun toggleFavorite(login: String, owner: String, name: String, nodeId: String? = null): Boolean {
        var added = false
        change(login) { l ->
            if (l.isFavorite(owner, name)) l.copy(favorites = l.favorites.filterNot { it.fullName.equals("$owner/$name", true) })
            else {
                val f = FavoriteRepo(owner, name, nodeId?.takeIf { it.isNotBlank() })
                require(repoName.matches(f.fullName)) { tr("无效的仓库名") }
                require(l.favorites.size < HomeLayout.MAX_FAVORITES) { trf("首页最多收藏 {0} 个仓库", HomeLayout.MAX_FAVORITES) }
                added = true
                l.copy(favorites = l.favorites + f)
            }
        }
        return added
    }

    fun moveFavorite(login: String, index: Int, delta: Int) = change(login) { it.copy(favorites = it.favorites.moved(index, delta)) }

    fun moveFavoriteTo(login: String, fromIndex: Int, toIndex: Int) = change(login) { it.moveFavoriteTo(fromIndex, toIndex) }

    fun removeFavorite(login: String, repo: FavoriteRepo) =
        change(login) { l -> l.copy(favorites = l.favorites.filterNot { it.fullName.equals(repo.fullName, true) }) }

    /** 直接设置收藏列表（用于从云端同步全量列表） */
    fun setFavorites(login: String, favorites: List<FavoriteRepo>) = change(login) {
        it.copy(favorites = favorites.filter { f -> repoName.matches(f.fullName) }.distinctBy { f -> f.fullName.lowercase() }.take(HomeLayout.MAX_FAVORITES))
    }

    /** 应用来自 GitHub 官方 `dashboardPinnedItems` 的云端收藏并标记已建立同步。 */
    fun applyCloudFavorites(login: String, favorites: List<FavoriteRepo>): HomeLayout = change(login) {
        it.copy(
            favorites = favorites.filter { f -> repoName.matches(f.fullName) }.distinctBy { f -> f.fullName.lowercase() }.take(HomeLayout.MAX_FAVORITES),
            cloudFavoritesSynced = true,
        )
    }

    fun markPinnedSynced(login: String): HomeLayout = change(login) { it.copy(pinnedSynced = true) }

    /**
     * 同步 GitHub 置顶仓库到本地收藏：
     * - `merge = false` 时完全以 GitHub 当前置顶为准（包括全部取消置顶时清空列表）。
     * - `merge = true` 时保留手动收藏，同时移除曾经同步过但已在 GitHub 取消置顶的仓库，并追加新置顶。
     */
    fun syncWithPinned(login: String, pinned: List<PinnedRepo>, merge: Boolean = true): HomeLayout = change(login) { l ->
        val pinnedFavs = pinned.mapNotNull { p ->
            val owner = p.owner.login
            val name = p.name
            if (owner.isNotBlank() && name.isNotBlank() && repoName.matches("$owner/$name")) {
                FavoriteRepo(owner, name, p.id.takeIf { it.isNotBlank() })
            } else null
        }.distinctBy { it.fullName.lowercase() }.take(HomeLayout.MAX_FAVORITES)
        val pinnedKeys = pinnedFavs.map { it.fullName.lowercase() }
        val pinnedSet = pinnedKeys.toSet()
        val previouslySynced = l.syncedPinned.map { it.lowercase() }.toSet()
        val nextFavs = if (!merge) {
            pinnedFavs
        } else {
            val kept = l.favorites.filterNot { fav ->
                val key = fav.fullName.lowercase()
                key in previouslySynced && key !in pinnedSet
            }
            val existing = kept.map { it.fullName.lowercase() }.toSet()
            val added = pinnedFavs.filterNot { it.fullName.lowercase() in existing }
            (kept + added).distinctBy { it.fullName.lowercase() }.take(HomeLayout.MAX_FAVORITES)
        }
        l.copy(favorites = nextFavs, pinnedSynced = true, syncedPinned = pinnedKeys)
    }

    /** 撤销「移出收藏」：按原位放回；已经存在或已达上限时保持不变 */
    fun restoreFavorite(login: String, index: Int, repo: FavoriteRepo) = change(login) { l ->
        if (l.isFavorite(repo.owner, repo.name) || l.favorites.size >= HomeLayout.MAX_FAVORITES) l
        else l.copy(favorites = l.favorites.toMutableList().apply { add(index.coerceIn(0, size), repo) })
    }

    fun moveShortcut(login: String, index: Int, delta: Int) = change(login) { it.copy(shortcuts = it.slots().moved(index, delta)) }

    fun moveShortcutTo(login: String, fromIndex: Int, toIndex: Int) = change(login) { it.moveShortcutTo(fromIndex, toIndex) }

    fun setShortcutVisible(login: String, id: String, visible: Boolean) =
        change(login) { l -> l.copy(shortcuts = l.slots().map { if (it.id == id) it.copy(visible = visible) else it }) }

    /** 直接按顺序更新所有入口与其可见性 */
    fun setShortcuts(login: String, slots: List<ShortcutSlot>) = change(login) { l ->
        val known = BuiltinShortcut.entries.map { it.id } + l.searches.map { HomeLayout.searchSlotId(it.id) }
        val valid = slots.filter { it.id in known }.distinctBy { it.id }
        val missing = known.filter { id -> valid.none { it.id == id } }.map { ShortcutSlot(it, visible = false) }
        l.copy(shortcuts = valid + missing)
    }

    /** 恢复默认：内置入口回到默认顺序并全部显示；保存的搜索保留并排在后面 */
    fun resetShortcuts(login: String) = change(login) { it.copy(shortcuts = null) }

    fun addSearch(login: String, name: String, icon: String, query: IssueQuery): SavedSearch {
        val clean = name.trim()
        require(clean.isNotEmpty() && clean.length <= HomeLayout.MAX_NAME && clean.none(Char::isISOControl)) { trf("名称需为 1–{0} 个字符", HomeLayout.MAX_NAME) }
        val s = SavedSearch(UUID.randomUUID().toString(), clean, icon.takeIf { it in SAVED_SEARCH_ICONS } ?: "search", query.normalized())
        change(login) { l ->
            require(l.searches.size < HomeLayout.MAX_SEARCHES) { trf("最多保存 {0} 个搜索", HomeLayout.MAX_SEARCHES) }
            val next = l.copy(searches = l.searches + s)
            // 已编辑过布局时，新的搜索会由 slots() 自动追加到末尾
            next.copy(shortcuts = l.shortcuts?.let { next.slots() })
        }
        return s
    }

    fun removeSearch(login: String, id: String) = change(login) { l ->
        l.copy(searches = l.searches.filterNot { it.id == id }, shortcuts = l.shortcuts?.filterNot { it.id == HomeLayout.searchSlotId(id) })
    }

    fun setSearchCloudId(login: String, id: String, cloudId: String, rawQuery: String? = null, searchType: String? = null) = change(login) { l ->
        l.copy(
            searches = l.searches.map { s ->
                if (s.id == id) s.copy(cloudId = cloudId, rawQuery = rawQuery ?: s.rawQuery, searchType = searchType ?: s.searchType) else s
            },
        )
    }

    fun applyCloudDashboard(login: String, slots: List<ShortcutSlot>, searches: List<SavedSearch>): HomeLayout = change(login) { l ->
        val cleanSearches = searches
            .filter { it.id.isNotBlank() && it.name.isNotBlank() }
            .distinctBy { it.id }
            .take(HomeLayout.MAX_SEARCHES)
            .map { it.copy(icon = it.icon.takeIf { i -> i in SAVED_SEARCH_ICONS } ?: "search", query = it.query.normalized()) }
        val known = BuiltinShortcut.entries.map { it.id } + cleanSearches.map { HomeLayout.searchSlotId(it.id) }
        val validSlots = slots.filter { it.id in known }.distinctBy { it.id }
        val missing = known.filter { id -> validSlots.none { it.id == id } }.map { id ->
            ShortcutSlot(id, visible = BuiltinShortcut.of(id)?.defaultVisible ?: true)
        }
        l.copy(
            shortcuts = validSlots + missing,
            searches = cleanSearches,
            cloudDashboardSynced = true,
        )
    }
}

object HomePrefs {
    private var lastWarmupAt = 0L
    private var lastWarmupGeneration = -1
    private var favoritesSync: Job? = null
    private var dashboardSync: Job? = null
    private var store: HomeLayoutStore? = null
    private var cachedLogin: String? = null
    private var cachedRevision = -1
    private var cachedLayout = HomeLayout()
    var revision by mutableIntStateOf(0)
        private set

    fun init(context: Context) {
        val prefs = context.getSharedPreferences("home_layout_v1", Context.MODE_PRIVATE)
        val localStore = HomeLayoutStore(object : LocalRecordStorage {
            override fun read(key: String) = prefs.getString(key, null)
            override fun write(key: String, value: String) { prefs.edit().putString(key, value).apply() }
            override fun remove(key: String) { prefs.edit().remove(key).apply() }
        })
        if (!prefs.getBoolean("migrated_settings_shortcut_v1", false)) {
            prefs.all.keys.filter { it.startsWith("home:") }.forEach { key ->
                val login = key.removePrefix("home:")
                if (login.isNotBlank()) {
                    val cur = runCatching { localStore.read(login) }.getOrNull()
                    val existing = cur?.shortcuts
                    if (existing != null && existing.none { it.id == BuiltinShortcut.Settings.id }) {
                        val updated = buildList {
                            var insertedSettings = false
                            existing.forEach { slot ->
                                if (slot.id == BuiltinShortcut.Invitations.id && slot.visible && !insertedSettings) {
                                    add(ShortcutSlot(BuiltinShortcut.Settings.id, visible = true))
                                    insertedSettings = true
                                } else if (slot.id != BuiltinShortcut.Invitations.id) {
                                    add(slot)
                                }
                            }
                            if (!insertedSettings) add(ShortcutSlot(BuiltinShortcut.Settings.id, visible = true))
                            add(ShortcutSlot(BuiltinShortcut.Invitations.id, visible = false))
                        }
                        localStore.setShortcuts(login, updated)
                    }
                }
            }
            prefs.edit().putBoolean("migrated_settings_shortcut_v1", true).apply()
        }
        store = localStore
        cachedLogin = null
        cachedRevision = -1
        cachedLayout = HomeLayout()
    }

    /** 仓库详情由可见行按需预取，启动时只同步首页的两组云端数据。 */
    @Synchronized
    fun warmFavoritesAsync(force: Boolean = false) {
        if (Session.login == null) return
        val now = System.currentTimeMillis()
        val sameAccount = lastWarmupGeneration == Session.generation
        if (!force && sameAccount && now - lastWarmupAt in 0L until 60_000L) return
        lastWarmupGeneration = Session.generation
        lastWarmupAt = now
        // 连续下拉不在同步锁后堆积请求。切换账号时必须为新账号单独读取。
        if (!sameAccount || favoritesSync?.isActive != true) favoritesSync = OfficialFavorites.syncAsync(force)
        if (!sameAccount || dashboardSync?.isActive != true) dashboardSync = OfficialDashboard.syncAsync(force)
    }

    /** 读取当前账号的布局；在 Composable 中调用会随修改自动刷新 */
    @Synchronized
    fun layout(): HomeLayout {
        val currentRevision = revision
        val login = Session.login
        if (login == null) return HomeLayout()
        if (cachedLogin == login && cachedRevision == currentRevision) return cachedLayout
        val value = store?.read(login) ?: HomeLayout()
        cachedLogin = login
        cachedRevision = currentRevision
        cachedLayout = value
        return value
    }

    // 收藏和快捷入口在不同协程中同步。串行合并本地布局，只有变动时才通知界面。
    @Synchronized
    private fun <T> change(syncWidget: Boolean = false, block: HomeLayoutStore.(String) -> T): T? {
        val login = Session.login ?: return null
        val s = store ?: return null
        val before = s.revision
        val result = s.block(login)
        if (s.revision != before) {
            revision++
            cachedRevision = -1
            if (syncWidget) syncShortcuts()
        }
        return result
    }

    private fun syncShortcuts() {
        Session.login?.let { WidgetStore.saveShortcuts(it, layout()) }
    }

    fun toggleFavorite(owner: String, name: String, nodeId: String? = null): Boolean = change { toggleFavorite(it, owner, name, nodeId) } ?: false
    fun setFavorites(favorites: List<FavoriteRepo>) = change { setFavorites(it, favorites) }
    fun applyCloudFavorites(favorites: List<FavoriteRepo>): HomeLayout? = change { applyCloudFavorites(it, favorites) }
    fun syncWithPinned(pinned: List<PinnedRepo>, merge: Boolean = true): HomeLayout? = change { syncWithPinned(it, pinned, merge) }
    fun markPinnedSynced(): HomeLayout? = change { markPinnedSynced(it) }
    fun moveFavorite(index: Int, delta: Int) = change { moveFavorite(it, index, delta) }
    fun moveFavoriteTo(fromIndex: Int, toIndex: Int) = change { moveFavoriteTo(it, fromIndex, toIndex) }
    fun removeFavorite(repo: FavoriteRepo) = change { removeFavorite(it, repo) }
    fun restoreFavorite(index: Int, repo: FavoriteRepo) = change { restoreFavorite(it, index, repo) }
    fun moveShortcut(index: Int, delta: Int) = change { moveShortcut(it, index, delta) }.also { syncShortcuts(); OfficialDashboard.syncNavLinksAsync() }
    fun moveShortcutTo(fromIndex: Int, toIndex: Int) = change { moveShortcutTo(it, fromIndex, toIndex) }.also { syncShortcuts(); OfficialDashboard.syncNavLinksAsync() }
    fun setShortcutVisible(id: String, visible: Boolean) = change { setShortcutVisible(it, id, visible) }.also { syncShortcuts(); OfficialDashboard.syncNavLinksAsync() }
    fun setShortcuts(slots: List<ShortcutSlot>) = change { setShortcuts(it, slots) }.also { syncShortcuts(); OfficialDashboard.syncNavLinksAsync() }
    fun resetShortcuts() = change { resetShortcuts(it) }.also { syncShortcuts(); OfficialDashboard.syncNavLinksAsync() }
    fun addSearch(name: String, icon: String, query: IssueQuery) = change { addSearch(it, name, icon, query) }.also { syncShortcuts() }
    fun removeSearch(id: String) = change { removeSearch(it, id) }.also { syncShortcuts() }
    fun setSearchCloudId(id: String, cloudId: String, rawQuery: String? = null, searchType: String? = null) =
        change { setSearchCloudId(it, id, cloudId, rawQuery, searchType) }
    fun applyCloudDashboard(slots: List<ShortcutSlot>, searches: List<SavedSearch>) =
        change(syncWidget = true) { applyCloudDashboard(it, slots, searches) }
}
