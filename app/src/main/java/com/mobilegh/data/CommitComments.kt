package com.mobilegh.data

import com.mobilegh.i18n.tr
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

internal class CommitCommentLine private constructor(
    val sha: String,
    val path: String,
    val position: Int,
    val kind: Char,
    val text: String,
    val oldNo: Int?,
    val newNo: Int?,
) {
    val selectable: Boolean get() = kind == '+' || kind == '-'

    companion object {
        private val hunk = Regex("""@@ -(\d+)(?:,(\d+))? \+(\d+)(?:,(\d+))? @@(?: .*)?""")

        private fun range(startText: String, countText: String): IntRange? {
            val start = startText.toIntOrNull() ?: return null
            val count = countText.ifEmpty { "1" }.toIntOrNull() ?: return null
            if (start == 0 && count > 0 || start > Int.MAX_VALUE - count) return null
            return start until start + count
        }

        fun parse(commit: Commit, file: CommitFile): List<CommitCommentLine> {
            val patch = file.patch ?: return emptyList()
            if (file !in commit.files.orEmpty() || file.filename.isBlank() || !CodeReading.validPath(file.filename) ||
                !patch.startsWith("@@ ") || '\u0000' in patch) return emptyList()
            val rows = ArrayList<CommitCommentLine>()
            var oldRange = 0 until 0
            var newRange = 0 until 0
            var oldLine = 0
            var newLine = 0
            var additions = 0
            var deletions = 0
            for (raw in patch.removeSuffix("\n").splitToSequence('\n')) {
                val row = raw.removeSuffix("\r")
                val kind = row.firstOrNull() ?: return emptyList()
                var oldNo: Int? = null
                var newNo: Int? = null
                when (kind) {
                    '@' -> {
                        if (oldLine in oldRange || newLine in newRange) return emptyList()
                        val header = hunk.matchEntire(row)?.groupValues ?: return emptyList()
                        oldRange = range(header[1], header[2]) ?: return emptyList()
                        newRange = range(header[3], header[4]) ?: return emptyList()
                        if (oldRange.isEmpty() && newRange.isEmpty() || oldRange.first < oldLine || newRange.first < newLine) return emptyList()
                        oldLine = oldRange.first
                        newLine = newRange.first
                    }
                    '\\' -> if (row != "\\ No newline at end of file" || rows.last().kind !in " +-") return emptyList()
                    '+', '-', ' ' -> {
                        if (kind != '+') {
                            if (oldLine !in oldRange) return emptyList()
                            oldNo = oldLine++
                        }
                        if (kind != '-') {
                            if (newLine !in newRange) return emptyList()
                            newNo = newLine++
                        }
                        if (kind == '+') additions++
                        if (kind == '-') deletions++
                    }
                    else -> return emptyList()
                }
                val text = if (kind == '@' || kind == '\\') row else row.drop(1)
                rows.add(CommitCommentLine(commit.sha, file.filename, rows.size, kind, text, oldNo, newNo))
            }
            if (oldLine in oldRange || newLine in newRange || additions + deletions == 0) return emptyList()
            if (file.additions != additions || file.deletions != deletions ||
                file.changes != 0 && file.changes != additions + deletions) return emptyList()
            return rows
        }
    }
}

internal object CommitComments {
    private val revision = Regex("[a-fA-F0-9]{7,64}")

    fun matches(sha: String, commitSha: String): Boolean =
        revision.matches(sha) && revision.matches(commitSha) && commitSha.startsWith(sha, ignoreCase = true)

    private fun path(owner: String, name: String, sha: String): String {
        require(revision.matches(sha))
        return "${CodeReading.repoPath(owner, name)}/commits/$sha/comments"
    }

    suspend fun list(owner: String, name: String, sha: String, page: Int, force: Boolean): List<Comment> =
        Api.get("${path(owner, name, sha)}?per_page=${GitHub.PER}&page=$page", force, Api.FULL)

    fun commentBody(sha: String, id: Long?, body: String, line: CommitCommentLine? = null) = buildJsonObject {
        require(body.isNotBlank() && (id == null || id > 0))
        put("body", body)
        if (line != null) {
            require(id == null && line.selectable && matches(sha, line.sha)) { tr("提交信息不完整") }
            put("path", line.path)
            put("position", line.position)
        }
    }

    suspend fun save(owner: String, name: String, sha: String, id: Long?, body: String, line: CommitCommentLine? = null) {
        val payload = commentBody(sha, id, body, line)
        val url = if (id == null) path(owner, name, line?.sha ?: sha) else "${CodeReading.repoPath(owner, name)}/comments/$id"
        Api.exec(if (id == null) "POST" else "PATCH", url, payload)
        RepoWrite.changed(owner, name)
    }

    suspend fun delete(owner: String, name: String, id: Long) {
        require(id > 0)
        Api.exec("DELETE", "${CodeReading.repoPath(owner, name)}/comments/$id")
        RepoWrite.changed(owner, name)
    }
}
