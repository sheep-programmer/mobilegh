package com.mobilegh.data

// Keep indexed colours independent of the current theme so theme changes need no new download.
internal data class AnsiColor(val index: Int? = null, val rgb: Int = 0) {
    fun resolve(dark: Boolean): Int {
        val n = index ?: return rgb
        return when (n) {
            in 0..15 -> (if (dark) darkColors else lightColors)[n]
            in 16..231 -> {
                val cube = n - 16
                fun channel(i: Int) = if (i == 0) 0 else 55 + 40 * i
                (channel(cube / 36) shl 16) or (channel(cube / 6 % 6) shl 8) or channel(cube % 6)
            }
            else -> (8 + (n - 232) * 10) * 0x010101
        }
    }

    companion object {
        private val darkColors = intArrayOf(
            0x8b949e, 0xff7b72, 0x7ee787, 0xe3b341, 0x79c0ff, 0xd2a8ff, 0x56d4dd, 0xe6edf3,
            0xa5adb6, 0xffa198, 0xaff5b4, 0xf2cc60, 0xa5d6ff, 0xe2c5ff, 0xb3f0ff, 0xffffff,
        )
        private val lightColors = intArrayOf(
            0x1f2328, 0xb62324, 0x116329, 0x7d4e00, 0x0550ae, 0x6639ba, 0x09616d, 0x57606a,
            0x636c76, 0xcf222e, 0x1a7f37, 0x906000, 0x0969da, 0x8250df, 0x087985, 0x424a53,
        )
    }
}

internal data class AnsiStyle(
    val fg: AnsiColor? = null,
    val bg: AnsiColor? = null,
    val bold: Boolean = false,
    val dim: Boolean = false,
    val italic: Boolean = false,
    val underline: Boolean = false,
    val reverse: Boolean = false,
    val strike: Boolean = false,
)

internal data class AnsiSpan(val start: Int, val end: Int, val style: AnsiStyle)

internal enum class LogKind(val prefix: String) {
    Group("##[group]"), EndGroup("##[endgroup]"), Error("##[error]"), Warning("##[warning]"),
    Notice("##[notice]"), Debug("##[debug]"), Command("[command]"), Plain(""),
}

internal data class ActionLine(
    val position: LogPosition,
    val timestamp: String,
    val text: String,
    val spans: List<AnsiSpan>,
    val kind: LogKind,
    val parents: List<LogPosition>,
) {
    val lineInStep get() = position.line
    val issue get() = kind == LogKind.Error || kind == LogKind.Warning
    fun visible(expanded: Set<Int>, groups: Set<LogPosition>, onlyIssues: Boolean): Boolean =
        if (onlyIssues) issue else (position.step == 0 || position.step in expanded) && parents.all { it in groups }
}

private val normal = AnsiStyle()
private val timestampPrefix = Regex("""^\d{4}-\d\d-\d\dT\d\d:\d\d:\d\d(?:\.\d+)?Z ?""")

private fun AnsiStyle.sgr(parameters: String): AnsiStyle {
    if (parameters.isEmpty()) return normal
    val codes = parameters.split(';', ':').map { if (it.isEmpty()) 0 else it.toIntOrNull() ?: -1 }
    var result = this
    var i = 0
    fun channel() = codes.getOrNull(i++)?.takeIf { it in 0..255 }
    while (i < codes.size) {
        result = with(result) {
            when (val code = codes[i++]) {
                0 -> normal
                1 -> copy(bold = true)
                2 -> copy(dim = true)
                3 -> copy(italic = true)
                4 -> copy(underline = true)
                7 -> copy(reverse = true)
                9 -> copy(strike = true)
                22 -> copy(bold = false, dim = false)
                23 -> copy(italic = false)
                24 -> copy(underline = false)
                27 -> copy(reverse = false)
                29 -> copy(strike = false)
                in 30..37 -> copy(fg = AnsiColor(code - 30))
                39 -> copy(fg = null)
                in 40..47 -> copy(bg = AnsiColor(code - 40))
                49 -> copy(bg = null)
                in 90..97 -> copy(fg = AnsiColor(code - 90 + 8))
                in 100..107 -> copy(bg = AnsiColor(code - 100 + 8))
                38, 48 -> {
                    val color = when (channel()) {
                        5 -> channel()?.let { AnsiColor(it) }
                        2 -> {
                            val red = channel()
                            val green = channel()
                            val blue = channel()
                            if (red == null || green == null || blue == null) null
                            else AnsiColor(rgb = (red shl 16) or (green shl 8) or blue)
                        }
                        else -> null
                    }
                    when {
                        color == null -> this
                        code == 38 -> copy(fg = color)
                        else -> copy(bg = color)
                    }
                }
                else -> this
            }
        }
    }
    return result
}

// Consume complete CSI and OSC sequences, including OSC 8 hyperlinks terminated with BEL or ST.
private val escape = Regex(
    """(?:\x1B\[|\x9B)[0-?]*[ -/]*+[@-~]?|(?:\x1B]|\x9D)[^\x07\x1B\x9C]*+(?:\x07|\x1B\\|\x9C)?|\x1B[ -/]*[0-~]?|[\x00-\x08\x0B\x0C\x0E-\x1F\x7F]"""
)

private class StepParser(val number: Int) {
    val lines = ArrayList<ActionLine>()
    private var style = normal
    private var parents = emptyList<LogPosition>()
    val inGroup get() = parents.isNotEmpty()

    fun append(timestamp: String, body: String) {
        val spans = mutableListOf<AnsiSpan>()
        val plain = buildString(body.length) {
            fun addRun(start: Int, end: Int) {
                if (end <= start) return
                val offset = length
                append(body, start, end)
                if (style != normal) spans += AnsiSpan(offset, length, style)
            }
            var cursor = 0
            for (match in escape.findAll(body)) {
                addRun(cursor, match.range.first)
                val sequence = match.value
                if (sequence.endsWith('m') && (sequence.startsWith("\u001b[") || sequence.startsWith('\u009b'))) {
                    style = style.sgr(sequence.substring(if (sequence[0] == '\u001b') 2 else 1, sequence.lastIndex))
                }
                cursor = match.range.last + 1
            }
            addRun(cursor, body.length)
        }
        val kind = LogKind.entries.first { plain.startsWith(it.prefix) }
        if (kind == LogKind.EndGroup) {
            if (parents.isNotEmpty()) parents = parents.dropLast(1)
            return
        }
        val skip = kind.prefix.length
        val styled = when {
            spans.isEmpty() -> emptyList()
            skip == 0 -> spans
            else -> spans.filter { it.end > skip }.map { it.copy(start = maxOf(0, it.start - skip), end = it.end - skip) }
        }
        val position = LogPosition(number, lines.size + 1)
        lines += ActionLine(position, timestamp, plain.substring(skip), styled, kind, parents)
        if (kind == LogKind.Group) parents = parents + position
    }
}

private inline fun parseLines(raw: String, append: (String, String) -> Unit) {
    // A final newline terminates the previous record and does not create a new line number.
    val reader = raw.reader().buffered()
    while (true) {
        val row = reader.readLine()?.removePrefix("\uFEFF") ?: break
        val prefix = timestampPrefix.find(row)?.value.orEmpty()
        append(prefix.trimEnd(), row.substring(prefix.length))
    }
}

internal fun parseStepLog(raw: String, step: Int): List<ActionLine> {
    val parser = StepParser(step)
    parseLines(raw, parser::append)
    return parser.lines
}

private fun startsStep(body: String, step: Step): Boolean = when {
    body.startsWith("Post job cleanup") -> step.name.startsWith("Post ", ignoreCase = true)
    body.startsWith("Cleaning up orphan processes") -> step.name.equals("Complete job", ignoreCase = true)
    body.startsWith("##[group]Run ") -> !step.name.startsWith("Post ", ignoreCase = true) &&
        !step.name.equals("Complete job", ignoreCase = true)
    else -> false
}

internal fun parseJobLog(raw: String, steps: List<Step>): List<ActionLine> {
    val executed = steps.filter { it.number > 0 && it.conclusion != "skipped" }
    if (executed.isEmpty()) return parseStepLog(raw, 0)
    val starts = executed.map { it.startedAt?.let(::logInstant) }
    val ends = executed.map { it.completedAt?.let(::logInstant) }
    val lines = ArrayList<ActionLine>()
    var index = -1
    var parser = StepParser(0)
    parseLines(raw) { timestamp, body ->
        // Step metadata is truncated to seconds. Within a shared second, a runner
        // banner starts one new step, never every step with the same started_at.
        val time = logInstant(timestamp)
        var next = index
        if (next < 0) {
            val reachedFirst = if (time == null) parser.lines.isEmpty() else starts.first()?.isAfter(time) != true
            if (reachedFirst) next = 0
        }
        while (next >= 0 && next < executed.lastIndex) {
            val start = starts[next + 1]
            val end = ends[next]
            if (time != null && start != null && time < start) break
            val sameStart = start != null && start.epochSecond == starts[next]?.epochSecond
            val shared = sameStart || (start != null && start.epochSecond == end?.epochSecond)
            val populated = next == index && parser.lines.isNotEmpty()
            val passed = when {
                time == null -> false
                start == null -> end != null && time.epochSecond > end.epochSecond
                !shared || time.epochSecond > (end ?: start).epochSecond -> true
                // Whole-second logs can use a distinct, exact start as the boundary.
                else -> populated && !sameStart && time == start && '.' !in timestamp
            }
            if (passed) {
                next++
                continue
            }
            if (populated && !parser.inGroup && startsStep(body, executed[next + 1])) next++
            break
        }
        if (next != index) {
            lines.addAll(parser.lines)
            index = next
            parser = StepParser(executed[index].number)
        }
        parser.append(timestamp, body)
    }
    lines.addAll(parser.lines)
    return lines
}

// A timestamped line may have landed in the next step's archive slice. Remove
// such overlaps when the exact step arrives, without deduplicating repeated text.
private fun ActionLine.record() = Triple(timestamp, kind, text)

internal fun mergeJobLog(
    steps: List<Step>, archive: List<ActionLine>?, outputs: Map<Int, List<ActionLine>>,
): List<ActionLine> {
    if (steps.isEmpty() || outputs.isEmpty()) return archive.orEmpty()
    if (archive.isNullOrEmpty()) return steps.flatMap { outputs[it.number].orEmpty() }
    val slices = archive.groupBy { it.position.step }
    val covered = outputs.asSequence().filter { (number, output) -> slices[number] != output }
        .flatMap { it.value.asSequence() }.filter { it.timestamp.isNotEmpty() }
        .groupingBy { it.record() }.eachCount().toMutableMap()

    fun consume(line: ActionLine): Boolean {
        if (covered.isEmpty() || line.timestamp.isEmpty()) return false
        val key = line.record()
        val count = covered[key] ?: return false
        if (count == 1) covered.remove(key) else covered[key] = count - 1
        return true
    }
    // Match the original section first. A different step can legitimately emit
    // the same text at the same timestamp, especially in low-precision archives.
    for ((number, exact) in outputs) {
        val original = slices[number].orEmpty()
        if (original != exact) original.forEach { consume(it) }
    }
    return buildList {
        fun addFallback(slice: List<ActionLine>) {
            if (covered.isEmpty()) {
                addAll(slice)
                return
            }
            val groups = mutableMapOf<LogPosition, LogPosition>()
            var number = 0
            for (line in slice) {
                if (consume(line)) continue
                number++
                val position = line.position.copy(line = number)
                if (line.kind == LogKind.Group) groups[line.position] = position
                if (number == line.lineInStep) add(line)
                else add(line.copy(position = position, parents = line.parents.mapNotNull(groups::get)))
            }
        }
        addFallback(slices[0].orEmpty())
        for (step in steps) {
            if (step.number <= 0) continue
            val exact = outputs[step.number]
            if (exact != null) addAll(exact) else addFallback(slices[step.number].orEmpty())
        }
    }
}
