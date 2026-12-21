package com.mobilegh.data

/** Entry-scoped, server-confirmed edits. A new comment can be hundreds of pages beyond the
 * currently loaded window. Keep it visible until ordinary paging catches up. */
internal class CommentWrites {
    private val changes = LinkedHashMap<Long, Comment?>()
    private val additions = LinkedHashSet<Long>()

    @Synchronized
    fun record(id: Long, comment: Comment?, added: Boolean = false) {
        changes[id] = comment
        if (added) additions.add(id)
        if (comment == null) additions.remove(id)
    }

    @Synchronized
    fun merge(rows: List<Comment>, firstPage: Boolean): List<Comment> {
        if (changes.isEmpty()) return rows
        val result = ArrayList<Comment>(rows.size + additions.size)
        val seen = HashSet<Long>()
        for (row in rows) {
            if (!seen.add(row.id)) continue
            if (row.id !in changes) result += row
            else if (firstPage || row.id !in additions) {
                val replacement = changes[row.id] ?: continue
                result += if (row.updatedAt.orEmpty() > replacement.updatedAt.orEmpty() ||
                    (row.body == replacement.body && !row.bodyHtml.isNullOrBlank())) row else replacement
            }
        }
        if (firstPage) for (id in additions) {
            if (id !in seen) changes[id]?.let(result::add)
        }
        return result
    }
}
