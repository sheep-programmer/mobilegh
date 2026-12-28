package com.mobilegh.data

/** GitHub 短码表由 tools/update_emoji.py 更新。别名指向同一项，选择器里只显示一次。 */
object GitHubEmoji {
    internal class Entry(val aliases: List<String>, val unicode: String?) {
        val shortcode = ":${aliases.first()}:"

        // 图片地址只从随包词表构造，不使用外部 HTML 传入的 src。
        val imageUrl = if (unicode == null) {
            "https://github.githubassets.com/images/icons/emoji/${aliases.first()}.png?v8"
        } else null
    }

    internal val entries: List<Entry> by lazy {
        val stream = checkNotNull(GitHubEmoji::class.java.getResourceAsStream("/github-emojis.tsv"))
        stream.bufferedReader().useLines { lines ->
            lines.map { line ->
                val names = line.substringBefore('\t').split(',')
                val codes = line.substringAfter('\t')
                val glyph = if (codes == "png") null else buildString {
                    for (code in codes.split('-')) append(Character.toChars(code.toInt(16)))
                }
                Entry(names, glyph)
            }.toList()
        }
    }

    private val byName by lazy {
        buildMap<String, Entry> {
            for (entry in GitHubEmoji.entries) for (name in entry.aliases) put(name, entry)
            put("laptop", getValue("computer"))
        }
    }

    internal fun warmUp() {
        byName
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
        val term = query.trim().trim(':').lowercase().replace(' ', '_')
        if (term.isEmpty()) return entries
        val exact = find(term)
        return buildList {
            if (exact != null) add(exact)
            for (entry in entries) {
                if (entry !== exact && (term == entry.unicode || entry.aliases.any { term in it })) add(entry)
            }
        }
    }
}
