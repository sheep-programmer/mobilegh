package com.mobilegh.data

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import com.mobilegh.i18n.tr

/** GitHub 短码表由 tools/update_emoji.py 更新。别名指向同一项，选择器里只显示一次。 */
object GitHubEmoji {
    internal enum class Category(val id: String, val icon: String) {
        Smileys("smileys", "😀"),
        People("people", "👋"),
        Animals("animals", "🐻"),
        Food("food", "🍔"),
        Travel("travel", "🚀"),
        Activities("activities", "⚽"),
        Objects("objects", "💡"),
        Symbols("symbols", "❤️"),
        Flags("flags", "🏁"),
        GitHub("github", ":octocat:");

        val label: String get() = when (this) {
            Smileys -> tr("表情")
            People -> tr("人物")
            Animals -> tr("自然")
            Food -> tr("饮食")
            Travel -> tr("旅行")
            Activities -> tr("活动")
            Objects -> tr("物品")
            Symbols -> tr("符号")
            Flags -> tr("旗帜")
            GitHub -> "GitHub"
        }

        val fullTitle: String get() = when (this) {
            Smileys -> tr("表情与情绪")
            People -> tr("人物与手势")
            Animals -> tr("动物与自然")
            Food -> tr("饮食与饮品")
            Travel -> tr("旅行与地点")
            Activities -> tr("活动与运动")
            Objects -> tr("物品与工具")
            Symbols -> tr("符号与标识")
            Flags -> tr("旗帜")
            GitHub -> tr("GitHub 专属")
        }

        companion object {
            private val byId = entries.associateBy { it.id }
            fun fromId(id: String): Category? = byId[id]
        }
    }

    internal class Entry(
        val aliases: List<String>,
        val unicode: String?,
        val category: Category = Category.Symbols,
        val keywords: List<String> = emptyList(),
    ) {
        val shortcode = ":${aliases.first()}:"
        internal val lowerKeywords: List<String> = keywords.map { it.lowercase() }

        // 图片地址只从随包词表构造，不使用外部 HTML 传入的 src。
        val imageUrl = if (unicode == null) {
            "https://github.githubassets.com/images/icons/emoji/${aliases.first()}.png?v8"
        } else null
    }

    internal val entries: List<Entry> by lazy {
        val stream = checkNotNull(GitHubEmoji::class.java.getResourceAsStream("/github-emojis.tsv"))
        stream.bufferedReader().useLines { lines ->
            lines.filter { it.isNotBlank() }.map { line ->
                val parts = line.split('\t')
                val names = parts[0].split(',')
                val codes = parts[1]
                val glyph = if (codes == "png") null else buildString {
                    for (code in codes.split('-')) append(Character.toChars(code.toInt(16)))
                }
                val category = parts.getOrNull(2)?.let(Category::fromId)
                    ?: if (codes == "png") Category.GitHub else Category.Symbols
                val keywords = parts.getOrNull(3)?.takeIf { it.isNotEmpty() }?.split(',') ?: emptyList()
                Entry(names, glyph, category, keywords)
            }.toList()
        }
    }

    internal val byCategory: Map<Category, List<Entry>> by lazy {
        entries.groupBy { it.category }
    }

    internal fun entriesFor(category: Category): List<Entry> = byCategory[category].orEmpty()

    private val byName by lazy {
        buildMap<String, Entry> {
            for (entry in GitHubEmoji.entries) for (name in entry.aliases) put(name, entry)
            put("laptop", getValue("computer"))
        }
    }

    private const val RECENT_PREFS = "emoji_picker"
    private const val RECENT_KEY = "recent_shortcodes"
    private const val MAX_RECENT = 24
    private val recentLock = Any()
    private var recentLoaded = false
    private val recentAliases = ArrayList<String>()
    internal var recentVersion by mutableIntStateOf(0)
        private set

    private fun ensureRecentLoaded(context: Context) {
        if (recentLoaded) return
        val saved = context.applicationContext.getSharedPreferences(RECENT_PREFS, Context.MODE_PRIVATE)
            .getString(RECENT_KEY, null)
            .orEmpty()
        recentAliases.clear()
        saved.split(',').asSequence().map(String::trim).filter(String::isNotEmpty)
            .distinct().take(MAX_RECENT).forEach(recentAliases::add)
        recentLoaded = true
    }

    internal fun recent(context: Context): List<Entry> {
        val snapshot = synchronized(recentLock) {
            ensureRecentLoaded(context)
            recentAliases.toList()
        }
        return snapshot.mapNotNull(::find)
    }

    internal fun recordRecent(context: Context, entry: Entry) {
        val alias = entry.aliases.first()
        val encoded = synchronized(recentLock) {
            ensureRecentLoaded(context)
            recentAliases.remove(alias)
            recentAliases.add(0, alias)
            while (recentAliases.size > MAX_RECENT) recentAliases.removeAt(recentAliases.lastIndex)
            recentAliases.joinToString(",")
        }
        context.applicationContext.getSharedPreferences(RECENT_PREFS, Context.MODE_PRIVATE)
            .edit().putString(RECENT_KEY, encoded).apply()
        recentVersion++
    }

    internal fun warmUp() {
        byName
        byCategory
    }

    internal fun find(value: String): Entry? {
        val name = value.trim().removeSurrounding(":")
        if (name.isEmpty() || name.length > 64 || name.first().code > 127) return null
        return byName[name.lowercase()]
    }

    fun decode(text: String?): String {
        val raw = text?.trim().orEmpty()
        return find(raw)?.unicode ?: raw
    }

    internal fun search(query: String): List<Entry> {
        val raw = query.trim()
        if (raw.isEmpty()) return entries
        val cleaned = raw.trim(':').lowercase()
        if (cleaned.isEmpty()) return entries
        val underscoreTerm = cleaned.replace(' ', '_')
        val strippedRaw = raw.replace("\uFE0F", "")
        val tokens = cleaned.split(Regex("\\s+")).filter { it.isNotEmpty() }
        val exact = find(underscoreTerm)

        val tier0 = ArrayList<Entry>()
        val tier1 = ArrayList<Entry>()
        val tier2 = ArrayList<Entry>()
        val tier3 = ArrayList<Entry>()
        val tier4 = ArrayList<Entry>()
        val tier5 = ArrayList<Entry>()

        if (exact != null) tier0.add(exact)
        for (entry in entries) {
            if (entry === exact) continue
            val unicode = entry.unicode
            if (unicode != null && (unicode == raw || unicode.replace("\uFE0F", "") == strippedRaw)) {
                tier0.add(entry)
                continue
            }
            if (entry.lowerKeywords.firstOrNull() == cleaned) {
                tier1.add(entry)
                continue
            }
            if (entry.lowerKeywords.any { it == cleaned }) {
                tier2.add(entry)
                continue
            }
            if (entry.aliases.any { it.startsWith(underscoreTerm) } ||
                entry.lowerKeywords.any { it.startsWith(cleaned) }
            ) {
                tier3.add(entry)
                continue
            }
            if (entry.aliases.any { underscoreTerm in it } ||
                entry.lowerKeywords.any { cleaned in it }
            ) {
                tier4.add(entry)
                continue
            }
            if (tokens.size > 1 && tokens.all { token ->
                    entry.aliases.any { token in it } || entry.lowerKeywords.any { token in it }
                }
            ) {
                tier5.add(entry)
            }
        }
        return buildList(tier0.size + tier1.size + tier2.size + tier3.size + tier4.size + tier5.size) {
            addAll(tier0)
            addAll(tier1)
            addAll(tier2)
            addAll(tier3)
            addAll(tier4)
            addAll(tier5)
        }
    }
}
