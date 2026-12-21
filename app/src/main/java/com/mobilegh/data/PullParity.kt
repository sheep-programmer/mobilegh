package com.mobilegh.data

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** A location used to render check-run annotations below a diff line. */
data class AnnotationLocation(val path: String, val line: Int)

fun groupCheckRunAnnotations(annotations: List<CheckAnnotation>): Map<AnnotationLocation, List<CheckAnnotation>> =
    annotations.filter { it.path.isNotBlank() && it.endLine > 0 }
        .groupBy { AnnotationLocation(it.path, it.endLine) }

/** Alias kept small so callers can use the wording from the GitHub API. */
fun groupAnnotationsByFileAndLine(annotations: List<CheckAnnotation>): Map<AnnotationLocation, List<CheckAnnotation>> =
    groupCheckRunAnnotations(annotations)

/** Removes whitespace-only changed pairs while retaining hunk and context lines. */
fun filterDiffWhitespace(patch: String): String {
    val lines = patch.split('\n')
    val out = ArrayList<String>(lines.size)
    var i = 0
    while (i < lines.size) {
        val line = lines[i]
        if (line.startsWith("-") && i + 1 < lines.size && lines[i + 1].startsWith("+")) {
            if (line.drop(1).trim() == lines[i + 1].drop(1).trim()) { i += 2; continue }
        }
        out += line
        i++
    }
    return out.joinToString("\n")
}

fun filterWhitespaceOnlyChanges(patch: String): String = filterDiffWhitespace(patch)

/** Returns unchanged raw-file lines between two one-based line numbers, inclusive. */
fun contextGapLines(raw: String, firstLine: Int, lastLine: Int): List<String> {
    if (firstLine < 1 || lastLine < firstLine) return emptyList()
    val lines = raw.split(Regex("\\r\\n|\\n|\\r"))
    return lines.subList((firstLine - 1).coerceAtMost(lines.size), lastLine.coerceAtMost(lines.size))
}

fun sliceContextGap(rawLines: List<String>, fromLine: Int, toLine: Int): List<String> =
    if (fromLine < 1 || toLine < fromLine) emptyList() else rawLines.subList((fromLine - 1).coerceAtMost(rawLines.size), toLine.coerceAtMost(rawLines.size))

val pullRequestTemplatePaths: List<String>
    get() = listOf(".github/pull_request_template.md", ".github/PULL_REQUEST_TEMPLATE.md", "docs/pull_request_template.md", "pull_request_template.md")

fun resolvePullRequestTemplate(files: Map<String, String>): String? =
    pullRequestTemplatePaths.firstNotNullOfOrNull { path -> files[path] }

fun singlePullCommentBody(
    body: String,
    commitId: String,
    path: String,
    line: Int?,
    side: String = "RIGHT",
    startLine: Int? = null,
    startSide: String? = null,
): JsonObject = buildJsonObject {
    put("body", body)
    put("commit_id", commitId)
    put("path", path)
    if (line == null) put("subject_type", "file") else {
        put("line", line)
        put("side", side)
        if (startLine != null && startLine < line) {
            put("start_line", startLine)
            put("start_side", startSide ?: side)
        }
    }
}
