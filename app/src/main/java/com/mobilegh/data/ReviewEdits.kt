package com.mobilegh.data

import com.mobilegh.i18n.tr
import kotlinx.serialization.json.JsonObject

/** GitHub line numbers are inclusive. A trailing newline does not add a selectable line. */
internal fun applySuggestionPatch(
    text: String, startLine: Int, line: Int, suggestion: String, expected: List<String>? = null,
): String {
    require(startLine in 1..line) { tr("建议的行号超出文件范围") }
    var start = 0
    var end = 0
    var current = 1
    while (current <= line) {
        require(end < text.length) { tr("建议的行号超出文件范围") }
        if (current == startLine) start = end
        val newline = text.indexOf('\n', end)
        end = if (newline < 0) text.length else newline + 1
        current++
    }
    val original = text.substring(start, end)
    val ending = when {
        original.endsWith("\r\n") -> "\r\n"
        original.endsWith('\n') -> "\n"
        else -> ""
    }
    if (expected != null && RepoWrite.toEditor(original.removeSuffix(ending)).split('\n') != expected) {
        throw ApiException(409, tr("代码已变化，请刷新文件变更后重试"))
    }
    val crlf = ending == "\r\n" || (ending.isEmpty() && RepoWrite.usesCrlf(text))
    val replacement = if (suggestion.isEmpty()) "" else RepoWrite.fromEditor(RepoWrite.toEditor(suggestion), crlf) + ending
    return text.replaceRange(start, end, replacement)
}

internal data class SuggestionCommit(
    val owner: String, val repo: String, val branch: String, val head: String,
    val path: String, val blob: String, val range: IntRange, val original: List<String>, val replacement: String,
)

internal suspend fun SuggestionCommit.commit(baseOwner: String, baseRepo: String, number: Int, message: String) {
    val generation = Session.generation
    val pull = GitHub.pull(baseOwner, baseRepo, number, true)
    val current = pull.head
    val target = current.repo
    if (pull.state != "open" || pull.merged || current.sha != head || current.ref != branch ||
        target?.owner?.login != owner || target.name != repo) {
        throw ApiException(409, tr("PR 已更新，请刷新文件变更"))
    }
    val file = GitHub.fileContent(owner, repo, path, branch, true)
    if (file.sha != blob || file.type != "file") throw ApiException(409, tr("代码已变化，请刷新文件变更后重试"))
    val text = file.content?.takeIf { file.encoding == "base64" }?.let(RepoWrite::decode)
        ?: throw ApiException(422, tr("无法读取该文件的文本内容"))
    val patch = applySuggestionPatch(text, range.first, range.last, replacement, original)
    require(patch != text) { tr("文件内容没有变化") }
    if (generation != Session.generation) throw kotlinx.coroutines.CancellationException()
    GitHub.putFile(owner, repo, path, patch, message, file.sha, branch)
    RepoWrite.changed(owner, repo)
    RepoWrite.changed(baseOwner, baseRepo, RepoWrite.ISSUES)
}

internal enum class CommentClassifier {
    SPAM, OFF_TOPIC, OUTDATED, RESOLVED, DUPLICATE, ABUSE;

    fun label() = when (this) {
        SPAM -> tr("垃圾信息")
        OFF_TOPIC -> tr("偏离主题")
        OUTDATED -> tr("已过时")
        RESOLVED -> tr("已解决")
        DUPLICATE -> tr("重复")
        ABUSE -> tr("辱骂")
    }
}

internal data class CommentVisibility(val minimized: Boolean, val reason: String?, val canChange: Boolean) {
    companion object {
        fun parse(node: JsonObject): CommentVisibility? {
            val minimized = node.bool("isMinimized") ?: return null
            val reason = node.str("minimizedReason")?.takeIf { minimized }?.replace('-', '_')?.uppercase()
            val permission = if (minimized) "viewerCanUnminimize" else "viewerCanMinimize"
            return CommentVisibility(minimized, reason, node.bool(permission) == true)
        }
    }
}

internal data class LinkedBranch(val owner: String, val repo: String, val ref: String)
