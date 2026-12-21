package com.mobilegh.data

/**
 * Toggles one GitHub-flavoured Markdown task list checkbox.
 *
 * The returned string has the same line separators and all characters outside
 * the selected checkbox as [markdown].  Fenced code and indented code are
 * intentionally ignored because their square brackets are prose, not tasks.
 */
fun toggleTasklistCheckbox(markdown: String, index: Int): String? {
    if (index < 0 || markdown.isEmpty()) return null
    var inFence = false
    var fenceChar = '\u0000'
    var fenceLength = 0
    var task = 0
    var offset = 0

    while (offset <= markdown.length) {
        val lineStart = offset
        var end = offset
        while (end < markdown.length && markdown[end] != '\n' && markdown[end] != '\r') end++
        val contentEnd = end
        if (end < markdown.length) {
            if (markdown[end] == '\r' && end + 1 < markdown.length && markdown[end + 1] == '\n') end += 2
            else end++
        }
        val line = markdown.substring(lineStart, contentEnd)
        val leading = line.takeWhile { it == ' ' || it == '\t' }
        val indentColumns = leading.fold(0) { n, c -> if (c == '\t') ((n / 4) + 1) * 4 else n + 1 }
        val stripped = line.drop(leading.length)
        val fence = stripped.firstOrNull()?.let { it == '`' || it == '~' } == true &&
            stripped.takeWhile { it == stripped.first() }.length >= 3
        if (!inFence && indentColumns < 4 && fence) {
            fenceChar = stripped[0]
            fenceLength = stripped.takeWhile { it == fenceChar }.length
            inFence = true
        } else if (inFence && indentColumns < 4 && fence && stripped[0] == fenceChar &&
            stripped.takeWhile { it == fenceChar }.length >= fenceLength) {
            inFence = false
        } else if (!inFence && indentColumns < 4) {
            // A task marker must be followed by whitespace and a checkbox.
            val match = TASK_LINE.matchEntire(line)
            if (match != null) {
                if (task == index) {
                    val checkbox = match.groups[1]!!
                    val replacement = if (checkbox.value.equals("x", true)) " " else "x"
                    return buildString(markdown.length) {
                        val absoluteStart = lineStart + checkbox.range.first
                        append(markdown, 0, absoluteStart)
                        append(replacement)
                        append(markdown, lineStart + checkbox.range.last + 1, markdown.length)
                    }
                }
                task++
            }
        }
        if (end >= markdown.length) break
        offset = end
    }
    return null
}

private val TASK_LINE = Regex("""^[ \t]*(?:[-*+]|\d+[.)])[ \t]+\[([ xX])\](?=$|[ \t]+).*""")
