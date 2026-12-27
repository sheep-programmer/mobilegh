package com.mobilegh.ui.components

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.font.FontWeight
import com.mobilegh.i18n.trf
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalConfiguration
import com.mobilegh.data.Session
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import kotlin.math.roundToInt
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mobilegh.ui.theme.CodeStyle
import com.mobilegh.ui.theme.Gh
import com.mobilegh.ui.theme.GhColors
import com.mobilegh.i18n.tr

// ============ 轻量语法高亮 ============

@Immutable
data class SyntaxColors(val kw: Color, val str: Color, val com: Color, val num: Color, val fn: Color, val type: Color, val tag: Color, val attr: Color)

fun syntaxColors(g: GhColors) = if (g.dark) {
    SyntaxColors(Color(0xFFFF7B72), Color(0xFFA5D6FF), Color(0xFF9198A1), Color(0xFF79C0FF), Color(0xFFD2A8FF), Color(0xFFFFA657), Color(0xFF7EE787), Color(0xFF79C0FF))
} else {
    SyntaxColors(Color(0xFFCF222E), Color(0xFF0A3069), Color(0xFF59636E), Color(0xFF0550AE), Color(0xFF6639BA), Color(0xFF953800), Color(0xFF116329), Color(0xFF0550AE))
}

private enum class Fam { C, Py, Sh, Markup, Markdown, Sql, Lua, Plain, Json, Yaml }

private data class Lang(val fam: Fam, val keywords: Set<String>)

private val C_KW = "abstract as async await break case catch class const continue default defer delete do else enum export extends extern final finally for fun func function go goto if impl implements import in instanceof interface internal is let match mod module mut namespace new object open operator override package private protected pub public readonly return sealed select static struct super suspend switch this throw throws trait try type typealias typeof union unsafe use using val var virtual void volatile when where while with yield lateinit inline data companion constructor init get set crate self Self dyn ref move loop fn chan range map defer fallthrough var elif then extension protocol guard inout lazy weak mutating required convenience fileprivate throws rethrows associatedtype some any".split(" ").toSet()
private val C_LIT = setOf("true", "false", "null", "nil", "None", "True", "False", "undefined", "NaN", "Infinity", "nullptr", "it")
private val PY_KW = "and as assert async await break class continue def del elif else except finally for from global if import in is lambda nonlocal not or pass raise return try while with yield match case self print".split(" ").toSet()
private val SH_KW = "if then else elif fi case esac for while until do done in function return exit export local readonly echo cd set unset source alias sudo".split(" ").toSet()
private val SQL_KW = "select from where and or not insert into values update set delete create table drop alter index primary key foreign references join left right inner outer on group by order having limit offset as distinct union all case when then else end null is in like between exists default unique view trigger begin commit rollback".split(" ").toSet()
private val LUA_KW = "and break do else elseif end false for function goto if in local nil not or repeat return then true until while".split(" ").toSet()
private val RB_KW = "alias and begin break case class def defined do else elsif end ensure false for if in module next nil not or redo rescue retry return self super then true undef unless until when while yield require attr_accessor puts".split(" ").toSet()
private val YAML_KW = setOf("true", "false", "null", "yes", "no", "on", "off")

// 语言表只建一次：每行 diff 都会调用 langOf，不能每次重新分配扩展名集合
private val DOCKER_KW = SH_KW + setOf("from", "run", "cmd", "copy", "add", "env", "workdir", "expose", "entrypoint", "arg", "label", "volume", "user")
private val CSS_KW = setOf("important", "media", "import", "keyframes", "from", "to", "include", "mixin", "extend", "if", "else", "each")
private val C_EXT = setOf("kt", "kts", "kotlin", "java", "js", "javascript", "mjs", "cjs", "jsx", "ts", "typescript", "tsx", "go", "golang", "rs", "rust", "c", "h", "cc", "cpp", "c++", "hpp", "cxx", "cs", "csharp", "swift", "m", "mm", "dart", "scala", "groovy", "gradle", "php", "zig", "v", "sol", "vue", "svelte", "proto", "glsl", "cu", "ex", "exs", "hs", "graphql", "gql", "prisma", "astro")
private val PY_EXT = setOf("py", "pyi", "pyw", "python")
private val RB_EXT = setOf("rb", "rake", "gemspec", "ruby")
private val SH_EXT = setOf("sh", "bash", "zsh", "fish", "ps1", "powershell", "bat", "cmd", "env", "conf", "ini", "cfg", "properties", "toml", "r", "pl", "perl", "nix", "tf", "hcl", "shell")
private val YAML_EXT = setOf("yml", "yaml")
private val JSON_EXT = setOf("json", "jsonc", "json5", "ipynb", "lock")
private val MARKDOWN_EXT = setOf("md", "mdx", "markdown", "gfm", "mdown", "mkd")
private val MARKDOWN_LANG = Lang(Fam.Markdown, emptySet())
private val MARKUP_EXT = setOf("xml", "html", "htm", "xhtml", "svg", "plist", "vue", "xaml", "csproj", "storyboard")
private val SQL_EXT = setOf("sql")
private val LUA_EXT = setOf("lua")
private val CSS_EXT = setOf("css", "scss", "less", "sass")
private val DOCKER_LANG = Lang(Fam.Sh, DOCKER_KW)
private val SH_LANG = Lang(Fam.Sh, SH_KW)
private val C_LANG = Lang(Fam.C, C_KW)
private val PY_LANG = Lang(Fam.Py, PY_KW)
private val RB_LANG = Lang(Fam.Py, RB_KW)
private val YAML_LANG = Lang(Fam.Yaml, YAML_KW)
private val JSON_LANG = Lang(Fam.Json, emptySet())
private val MARKUP_LANG = Lang(Fam.Markup, emptySet())
private val SQL_LANG = Lang(Fam.Sql, SQL_KW)
private val LUA_LANG = Lang(Fam.Lua, LUA_KW)
private val CSS_LANG = Lang(Fam.C, CSS_KW)
private val PLAIN_LANG = Lang(Fam.Plain, emptySet())
/** 用 # 作注释的语言族（与 highlightLines 中的判断共用） */
private val HASH_COMMENT_FAMS = setOf(Fam.Py, Fam.Sh, Fam.Yaml)

private fun langOf(file: String): Lang {
    val name = file.substringAfterLast('/').lowercase().trim()
    val ext = if (name.contains('.')) name.substringAfterLast('.') else name
    return when {
        name == "dockerfile" || ext == "dockerfile" || ext == "docker" -> DOCKER_LANG
        name == "makefile" || name == "cmakelists.txt" || ext == "makefile" || ext == "mk" || ext == "cmake" -> SH_LANG
        ext in C_EXT -> C_LANG
        ext in PY_EXT -> PY_LANG
        ext in RB_EXT -> RB_LANG
        ext in SH_EXT -> SH_LANG
        ext in YAML_EXT -> YAML_LANG
        ext in JSON_EXT -> JSON_LANG
        ext in MARKDOWN_EXT -> MARKDOWN_LANG
        ext in MARKUP_EXT -> MARKUP_LANG
        ext in SQL_EXT -> SQL_LANG
        ext in LUA_EXT -> LUA_LANG
        ext in CSS_EXT -> CSS_LANG
        else -> PLAIN_LANG
    }
}

/**
 * 自动识别代码片段的语言类型。如果无法识别或为纯文本，则返回 "text"。
 */
fun detectCodeLanguage(code: String): String {
    val trimmed = code.trim()
    if (trimmed.isEmpty()) return "text"

    // JSON
    if ((trimmed.startsWith("{") && trimmed.endsWith("}")) || (trimmed.startsWith("[") && trimmed.endsWith("]"))) {
        if (trimmed.contains(Regex("\"[^\"]+\"\\s*:"))) return "json"
    }

    // HTML / XML
    if (trimmed.startsWith("<!DOCTYPE", ignoreCase = true) || trimmed.startsWith("<?xml", ignoreCase = true) ||
        (trimmed.startsWith("<") && trimmed.contains(Regex("</[a-zA-Z0-9]+>")))) {
        return "xml"
    }

    val lines = trimmed.lineSequence().take(30).toList()
    val firstLine = lines.firstOrNull()?.trim().orEmpty()

    // Shebang
    if (firstLine.startsWith("#!")) {
        return when {
            firstLine.contains("python") -> "python"
            firstLine.contains("bash") || firstLine.contains("sh") || firstLine.contains("zsh") -> "bash"
            firstLine.contains("node") -> "javascript"
            firstLine.contains("ruby") -> "ruby"
            else -> "bash"
        }
    }

    if ((MD_HEADING.containsMatchIn(firstLine) && lines.any { MD_PREFIX.containsMatchIn(it) }) ||
        firstLine.startsWith("```")) return "markdown"

    // Shell 命令与脚手架调用
    val shellPrefixes = listOf("$ ", "curl ", "npm ", "yarn ", "pnpm ", "npx ", "git ", "pip ", "docker ", "apt ", "brew ", "cargo ", "gradle ", "./gradlew ")
    if (lines.any { line -> shellPrefixes.any { line.trimStart().startsWith(it) } }) {
        return "bash"
    }

    // SQL 语句
    val sqlKeywords = listOf("SELECT ", "INSERT INTO ", "UPDATE ", "DELETE FROM ", "CREATE TABLE ", "ALTER TABLE ", "DROP TABLE ")
    if (sqlKeywords.any { trimmed.startsWith(it, ignoreCase = true) }) {
        return "sql"
    }

    // Python 语法特征
    if (lines.any { it.matches(Regex("""^\s*(def\s+\w+|class\s+\w+.*:|import\s+\w+|from\s+\w+\s+import|if\s+__name__\s*==).*""")) }) {
        return "python"
    }

    // Go 特征
    if (lines.any { it.matches(Regex("""^\s*(func\s+\w+|import\s+\(|fmt\.Print).*""")) } ||
        (firstLine.startsWith("package ") && (trimmed.contains("func ") || trimmed.contains("fmt.")))) {
        return "go"
    }

    // Kotlin / Java 特征
    if (lines.any { it.matches(Regex("""^\s*(package\s+[\w.]+|import\s+[\w.*]+;|fun\s+\w+|val\s+\w+|var\s+\w+|public\s+class\s+\w+|private\s+val\s+\w+).*""")) }) {
        return if (trimmed.contains("fun ") || trimmed.contains("val ") || trimmed.contains("var ")) "kotlin" else "java"
    }

    // Rust 特征
    if (lines.any { it.matches(Regex("""^\s*(fn\s+\w+|let\s+mut\s+|pub\s+fn\s+|impl\s+\w+|use\s+std::).*""")) }) {
        return "rust"
    }

    // C / C++ 特征
    if (lines.any { it.startsWith("#include <") || it.startsWith("#define ") || it.contains("std::") }) {
        return "cpp"
    }

    // JavaScript / TypeScript 特征
    if (lines.any { it.matches(Regex("""^\s*(const\s+\w+|let\s+\w+|function\s+\w+|export\s+default|import\s+.*\s+from\s+['"]).*""")) }) {
        return if (trimmed.contains(": string") || trimmed.contains(": number") || trimmed.contains(": boolean") || trimmed.contains("interface ")) "typescript" else "javascript"
    }

    // YAML 特征（多行键值对且无分号）
    if (!trimmed.contains(";") && lines.count { it.matches(Regex("""^\s*[a-zA-Z0-9_-]+:\s*.*""")) } >= 2) {
        return "yaml"
    }

    return "text"
}

fun canHighlight(file: String) = langOf(file).fam != Fam.Plain

private val MD_HEADING = Regex("""^ {0,3}#{1,6}(?:\s|$)""")
private val MD_PREFIX = Regex("""^\s*(?:>+|(?:[-*+]|\d{1,9}[.)])(?:\s+\[[ xX]])?)(?=\s|$)""")
private val MD_INLINE = Regex("""`[^`]+`|\[[^\]\n]{1,512}]\([^()\n]{1,2048}\)|\*\*[^*]+\*\*""")

private fun markdownLine(line: String, sc: SyntaxColors): AnnotatedString = buildAnnotatedString {
    append(line)
    if (MD_HEADING.containsMatchIn(line)) {
        addStyle(SpanStyle(color = sc.attr, fontWeight = FontWeight.Bold), 0, line.length)
    } else {
        MD_PREFIX.find(line)?.let { addStyle(SpanStyle(color = sc.kw), 0, it.value.length) }
    }
    MD_INLINE.findAll(line).forEach {
        val style = when (it.value.first()) {
            '*' -> SpanStyle(fontWeight = FontWeight.Bold)
            '[' -> SpanStyle(color = sc.fn)
            else -> SpanStyle(color = sc.str)
        }
        addStyle(style, it.range.first, it.range.last + 1)
    }
}

/** 高亮整段文本并按行切分（块注释、多行字符串跨行正确着色） */
fun highlightLines(text: String, file: String, sc: SyntaxColors): List<AnnotatedString> {
    val lang = langOf(file)
    val src = text.replace("\t", "    ")
    // 超过高亮预算时仍保留全文和行号，避免末尾内容丢失。
    if (lang.fam == Fam.Plain || src.length > 400_000) return src.lineSequence().map { AnnotatedString(it) }.toList()
    if (lang.fam == Fam.Markdown) return src.lineSequence().map { markdownLine(it, sc) }.toList()
    val spans = ArrayList<Triple<Int, Int, SpanStyle>>()
    val com = SpanStyle(color = sc.com, fontStyle = FontStyle.Italic)
    val str = SpanStyle(color = sc.str)
    val kw = SpanStyle(color = sc.kw)
    val num = SpanStyle(color = sc.num)
    val fn = SpanStyle(color = sc.fn)
    val type = SpanStyle(color = sc.type)
    val tag = SpanStyle(color = sc.tag)
    val attr = SpanStyle(color = sc.attr)
    val n = src.length
    var i = 0
    val hashComment = lang.fam in HASH_COMMENT_FAMS
    val slashComment = lang.fam == Fam.C || lang.fam == Fam.Json
    val dashComment = lang.fam == Fam.Sql || lang.fam == Fam.Lua

    fun add(a: Int, b: Int, s: SpanStyle) { if (b > a) spans.add(Triple(a, b, s)) }

    if (lang.fam == Fam.Markup) {
        while (i < n) {
            when {
                src.startsWith("<!--", i) -> { val e = src.indexOf("-->", i + 4).let { if (it < 0) n else it + 3 }; add(i, e, com); i = e }
                src[i] == '<' -> {
                    val e = src.indexOf('>', i).let { if (it < 0) n else it + 1 }
                    var j = i + 1
                    while (j < e && (src[j] == '/' || src[j] == '?' || src[j] == '!')) j++
                    val ns = j
                    while (j < e && !src[j].isWhitespace() && src[j] != '>' && src[j] != '/') j++
                    add(ns, j, tag)
                    while (j < e) {
                        val c = src[j]
                        if (c == '"' || c == '\'') {
                            val q = src.indexOf(c, j + 1).let { if (it < 0 || it > e) e else it + 1 }
                            add(j, q, str); j = q
                        } else if (c.isLetter()) {
                            val s0 = j
                            while (j < e && (src[j].isLetterOrDigit() || src[j] in ":-_.")) j++
                            add(s0, j, attr)
                        } else j++
                    }
                    i = e
                }
                else -> i++
            }
        }
    } else {
        while (i < n) {
            val c = src[i]
            when {
                slashComment && src.startsWith("//", i) -> { val e = src.indexOf('\n', i).let { if (it < 0) n else it }; add(i, e, com); i = e }
                slashComment && src.startsWith("/*", i) -> { val e = src.indexOf("*/", i + 2).let { if (it < 0) n else it + 2 }; add(i, e, com); i = e }
                hashComment && c == '#' && (i == 0 || src[i - 1].isWhitespace() || lang.fam != Fam.Sh) -> {
                    val e = src.indexOf('\n', i).let { if (it < 0) n else it }; add(i, e, com); i = e
                }
                dashComment && src.startsWith("--", i) -> {
                    val e = if (lang.fam == Fam.Lua && src.startsWith("--[[", i)) src.indexOf("]]", i).let { if (it < 0) n else it + 2 }
                    else src.indexOf('\n', i).let { if (it < 0) n else it }
                    add(i, e, com); i = e
                }
                lang.fam == Fam.Py && (src.startsWith("\"\"\"", i) || src.startsWith("'''", i)) -> {
                    val q = src.substring(i, i + 3)
                    val e = src.indexOf(q, i + 3).let { if (it < 0) n else it + 3 }; add(i, e, str); i = e
                }
                c == '"' || c == '\'' || (c == '`' && lang.fam == Fam.C) -> {
                    var j = i + 1
                    while (j < n && src[j] != c) {
                        if (src[j] == '\\') j++
                        else if (src[j] == '\n' && c != '`') break
                        j++
                    }
                    val e = (j + 1).coerceAtMost(n)
                    // JSON 的 key 用属性色
                    val isKey = lang.fam == Fam.Json && src.indexOfFirstNonSpace(e) == ':'
                    add(i, e, if (isKey) attr else str); i = e
                }
                c.isDigit() && (i == 0 || !src[i - 1].isLetterOrDigit() && src[i - 1] != '_') -> {
                    var j = i
                    while (j < n && (src[j].isLetterOrDigit() || src[j] == '.' || src[j] == '_')) j++
                    add(i, j, num); i = j
                }
                c.isLetter() || c == '_' || c == '@' || c == '$' -> {
                    var j = i + 1
                    while (j < n && (src[j].isLetterOrDigit() || src[j] == '_')) j++
                    val w = src.substring(i, j)
                    when {
                        lang.fam == Fam.Yaml && src.indexOfFirstNonSpace(j) == ':' && lineStartSpaces(src, i) -> add(i, j, tag)
                        w in lang.keywords || (lang.fam == Fam.Sql && w.lowercase() in lang.keywords) -> add(i, j, kw)
                        w in C_LIT -> add(i, j, num)
                        c == '@' -> add(i, j, type)
                        lang.fam == Fam.C && w[0].isUpperCase() && w.length > 1 -> add(i, j, type)
                        j < n && src[j] == '(' -> add(i, j, fn)
                    }
                    i = j
                }
                else -> i++
            }
        }
    }
    // 切行
    val lines = ArrayList<AnnotatedString>()
    var lineStart = 0
    var si = 0
    spans.sortBy { it.first }
    while (lineStart <= n) {
        val lineEnd = src.indexOf('\n', lineStart).let { if (it < 0) n else it }
        val line = src.substring(lineStart, lineEnd).trimEnd('\r')
        while (si < spans.size && spans[si].second <= lineStart) si++
        val b = AnnotatedString.Builder(line)
        var k = si
        while (k < spans.size && spans[k].first < lineEnd) {
            val (a, e, s) = spans[k]
            val from = (a - lineStart).coerceAtLeast(0)
            val to = (e - lineStart).coerceAtMost(line.length)
            if (to > from) b.addStyle(s, from, to)
            k++
        }
        lines.add(b.toAnnotatedString())
        if (lineEnd >= n) break
        lineStart = lineEnd + 1
    }
    return lines
}

private fun String.indexOfFirstNonSpace(from: Int): Char? {
    var j = from
    while (j < length && (this[j] == ' ' || this[j] == '\t')) j++
    return getOrNull(j)
}

private fun lineStartSpaces(s: String, i: Int): Boolean {
    var j = i - 1
    while (j >= 0 && s[j] != '\n') {
        if (s[j] != ' ' && s[j] != '-' && s[j] != '\t') return false
        j--
    }
    return true
}

/** 单行超过这个字符数时只显示前一段，完整内容由「查看完整行」打开；横向宽度也以它为上限。 */
const val LONG_LINE_CHARS = 2000

/** 一次定位（跳到行、链接里的 #L 锚点）。每次定位都是新对象，同一行再次定位也会重新滚动。 */
class LineFocus(val range: IntRange)

/** 文件内搜索匹配项：行号（从 1 开始）与行内起止字符位置（[start, end)） */
@Immutable
data class SearchMatch(val line: Int, val start: Int, val end: Int)

/** 搜索文件中所有匹配项，精确统计每一个匹配词/字符 */
fun findSearchMatches(lines: List<AnnotatedString>, query: String, checkActive: () -> Unit = {}): List<SearchMatch> {
    val q = query.trim()
    if (q.isEmpty()) return emptyList()
    val matches = mutableListOf<SearchMatch>()
    lines.forEachIndexed { lineIdx, line ->
        if (lineIdx % 128 == 0) checkActive()
        val text = line.text
        var start = 0
        while (start <= text.length - q.length) {
            val idx = text.indexOf(q, start, ignoreCase = true)
            if (idx < 0) break
            matches.add(SearchMatch(line = lineIdx + 1, start = idx, end = idx + q.length))
            if (matches.size % 1024 == 0) checkActive()
            start = idx + q.length.coerceAtLeast(1)
        }
    }
    return matches
}

/** 高亮代码行里的搜索关键词，保留原有的语法高亮；当前选中的匹配项以醒目颜色与加粗突出 */
internal fun highlightCodeLine(
    line: AnnotatedString,
    query: String,
    bg: Color,
    activeRange: IntRange? = null,
    activeBg: Color = Color.Unspecified,
    activeFg: Color = Color.Unspecified,
): AnnotatedString {
    val q = query.trim()
    if (q.isEmpty()) return line
    val text = line.text
    var start = 0
    val ranges = mutableListOf<IntRange>()
    while (start <= text.length - q.length) {
        val idx = text.indexOf(q, start, ignoreCase = true)
        if (idx < 0) break
        ranges.add(idx until idx + q.length)
        start = idx + q.length.coerceAtLeast(1)
    }
    if (ranges.isEmpty()) return line
    val builder = AnnotatedString.Builder(line)
    for (r in ranges) {
        val isActive = activeRange != null && r.first == activeRange.first && r.last == activeRange.last
        if (isActive && activeBg != Color.Unspecified) {
            builder.addStyle(
                SpanStyle(
                    background = activeBg,
                    color = if (activeFg != Color.Unspecified) activeFg else Color.White,
                    fontWeight = FontWeight.Bold,
                ),
                r.first, r.last + 1,
            )
        } else {
            builder.addStyle(
                SpanStyle(background = bg, fontWeight = FontWeight.SemiBold),
                r.first, r.last + 1,
            )
        }
    }
    return builder.toAnnotatedString()
}

/** 代码块卡片统一灰色底色，让每个代码块在浅色/深色主题下都清晰成块。 */
internal fun codeBlockSurface(g: GhColors): Color = if (g.dark) Color(0xFF161B22) else Color(0xFFF0F3F6)

/** 代码块顶栏稍深灰底色，区分语言标签、操作按钮与代码正文。 */
internal fun codeBlockHeaderSurface(g: GhColors): Color = if (g.dark) Color(0xFF1F2630) else Color(0xFFE6EBF0)

/** 独立行号栏底色与加深数字标颜色（与代码正文字色分离，读数清晰不干扰语法高亮）。 */
internal fun codeLineNumberBg(g: GhColors): Color = if (g.dark) Color(0xFF1E2530) else Color(0xFFE2E7EE)
internal fun codeLineNumberFg(g: GhColors): Color = if (g.dark) Color(0xFFA5B6C9) else Color(0xFF3A4756)

/**
 * 将代码行按固定大小分组放入独立的非懒加载 SelectionContainer，
 * 避免外层 SelectionContainer 包裹 LazyColumn 在拖拽选区并回收离屏项时触发
 * SelectionManager.getSelectionLayout -> NoSuchElementException (Cannot find value for key)。
 */
internal const val CODE_SELECTION_CHUNK_LINES = 40

internal fun codeSelectionChunkCount(lineCount: Int, chunkSize: Int = CODE_SELECTION_CHUNK_LINES): Int {
    require(chunkSize > 0)
    return if (lineCount <= 0) 0 else (lineCount + chunkSize - 1) / chunkSize
}

internal fun codeSelectionChunkRange(
    chunkIndex: Int,
    lineCount: Int,
    chunkSize: Int = CODE_SELECTION_CHUNK_LINES,
): IntRange {
    require(chunkSize > 0)
    val start = (chunkIndex * chunkSize).coerceAtLeast(0)
    val endExclusive = minOf(start + chunkSize, lineCount.coerceAtLeast(0))
    return if (start >= endExclusive) IntRange.EMPTY else start until endExclusive
}

internal fun codeSelectionScrollTarget(
    lineNumber: Int,
    lineCount: Int,
    chunkSize: Int = CODE_SELECTION_CHUNK_LINES,
): Pair<Int, Int> {
    require(chunkSize > 0)
    if (lineCount <= 0) return 0 to 0
    val idx = (lineNumber - 1).coerceIn(0, lineCount - 1)
    return (idx / chunkSize) to (idx % chunkSize)
}

/**
 * 代码查看：行号 + 高亮 + 可选自动换行。
 * [focus] 非空时滚动到该范围的第一行，并把范围内的行染上底色；长按行号回调 [onLineLongPress]（参数为行号，从 1 开始）。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun CodeView(
    lines: List<AnnotatedString>,
    wrap: Boolean,
    modifier: Modifier = Modifier,
    showLineNumbers: Boolean = true,
    focus: LineFocus? = null,
    searchQuery: String? = null,
    activeMatch: SearchMatch? = null,
    onLineLongPress: ((Int) -> Unit)? = null,
    fontSizeSp: Int? = null,
) {
    val g = Gh.c
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val compactCodeStyle = remember(fontSizeSp, CodeStyle) {
        if (fontSizeSp == null) CodeStyle.copy(lineHeight = 16.5.sp)
        else CodeStyle.copy(fontSize = fontSizeSp.sp, lineHeight = (fontSizeSp * 1.32f).sp)
    }
    val charW = remember(measurer, compactCodeStyle) { measurer.measure("0", compactCodeStyle).size.width }
    val gutterChars = lines.size.toString().length.coerceAtLeast(2)
    val gutter = if (showLineNumbers) with(density) { (charW * gutterChars).toDp() } + 20.dp else 0.dp
    val maxChars = remember(lines) { minOf(lines.maxOfOrNull { it.length } ?: 0, LONG_LINE_CHARS) }
    val contentW = with(density) { (charW * (maxChars + 2)).toDp() } + gutter + 28.dp
    val hs = rememberScrollState()
    val listState = rememberLazyListState()
    var fullLine by remember { mutableStateOf<String?>(null) }
    val target = focus?.range
    val codeBg = codeBlockSurface(g)
    val codeAltBg = if (g.dark) Color(0xFF1A2029) else Color(0xFFE9EEF3)
    val gutterBg = codeLineNumberBg(g)
    val gutterAltBg = if (g.dark) Color(0xFF232B37) else Color(0xFFDCE2EA)
    val gutterFg = codeLineNumberFg(g)
    val gutterBorder = g.borderMuted.copy(alpha = 0.8f)
    val rowDivider = g.borderMuted.copy(alpha = 0.42f)
    val estimatedRowHeightPx = remember(density, compactCodeStyle) {
        with(density) { (compactCodeStyle.lineHeight.toPx() + 7.dp.toPx()).roundToInt() }
    }
    val chunkCount = codeSelectionChunkCount(lines.size)
    LaunchedEffect(focus, lines.size) {
        focus?.let {
            if (lines.isNotEmpty()) {
                val (chunkIdx, offsetInChunk) = codeSelectionScrollTarget(it.range.first, lines.size)
                listState.animateScrollToItem(chunkIdx, offsetInChunk * estimatedRowHeightPx)
            }
        }
    }
    LaunchedEffect(activeMatch, lines.size) {
        activeMatch?.let {
            if (lines.isNotEmpty()) {
                val (chunkIdx, offsetInChunk) = codeSelectionScrollTarget(it.line, lines.size)
                listState.animateScrollToItem(chunkIdx, offsetInChunk * estimatedRowHeightPx)
            }
        }
    }
    // 滚动条挂在外层可视区域上：不换行时内容比屏幕宽，挂在列表上会画到屏幕外
    val fling = rememberDampedFlingBehavior()
    Box(
        modifier
            .fillMaxSize()
            .background(codeBg)
            .lazyScrollbar(listState)
            .then(if (wrap) Modifier else Modifier.horizontalScroll(hs, flingBehavior = fling)),
    ) {
        LazyColumn(
            state = listState,
            flingBehavior = fling,
            modifier = if (wrap) Modifier.fillMaxSize() else Modifier.width(contentW).fillMaxSize(),
        ) {
            items(
                count = chunkCount,
                key = { chunkIdx -> chunkIdx },
            ) { chunkIdx ->
                val chunkRange = codeSelectionChunkRange(chunkIdx, lines.size)
                key(chunkRange) {
                    SelectionContainer {
                        Column(Modifier.fillMaxWidth()) {
                            for (idx in chunkRange) {
                                key(idx) {
                                    val line = lines[idx]
                                    val number = idx + 1
                                    val marked = target != null && number in target
                                    val long = line.length > LONG_LINE_CHARS
                                    val lineActiveRange = if (activeMatch?.line == number) activeMatch.start until activeMatch.end else null
                                    val displayLine = remember(line, searchQuery, lineActiveRange, g.dark) {
                                        if (searchQuery.isNullOrBlank()) line
                                        else highlightCodeLine(
                                            line = line,
                                            query = searchQuery,
                                            bg = if (g.dark) Color(0x66B58900) else Color(0x66FFE58F),
                                            activeRange = lineActiveRange,
                                            activeBg = g.accent,
                                            activeFg = Color.White,
                                        )
                                    }
                                    val isOdd = idx % 2 == 1
                                    val isLast = idx == lines.lastIndex
                                    Row(
                                        Modifier
                                            .fillMaxWidth()
                                            .height(IntrinsicSize.Min)
                                            .background(
                                                when {
                                                    marked -> g.accent.copy(alpha = 0.15f)
                                                    isOdd -> codeAltBg
                                                    else -> Color.Transparent
                                                },
                                            )
                                            .drawBehind {
                                                if (!isLast) {
                                                    drawLine(
                                                        color = rowDivider,
                                                        start = Offset(0f, size.height - 0.5.dp.toPx()),
                                                        end = Offset(size.width, size.height - 0.5.dp.toPx()),
                                                        strokeWidth = 0.75.dp.toPx(),
                                                    )
                                                }
                                            },
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        if (showLineNumbers) {
                                            val gutterMod = Modifier
                                                .width(gutter)
                                                .fillMaxHeight()
                                                .background(
                                                    when {
                                                        marked -> g.accent.copy(alpha = 0.18f)
                                                        isOdd -> gutterAltBg
                                                        else -> gutterBg
                                                    },
                                                )
                                                .drawBehind {
                                                    drawLine(
                                                        color = gutterBorder,
                                                        start = Offset(size.width - 0.5.dp.toPx(), 0f),
                                                        end = Offset(size.width - 0.5.dp.toPx(), size.height),
                                                        strokeWidth = 1.dp.toPx(),
                                                    )
                                                    if (!isLast) {
                                                        drawLine(
                                                            color = rowDivider,
                                                            start = Offset(0f, size.height - 0.5.dp.toPx()),
                                                            end = Offset(size.width, size.height - 0.5.dp.toPx()),
                                                            strokeWidth = 0.75.dp.toPx(),
                                                        )
                                                    }
                                                }
                                                .padding(horizontal = 6.dp, vertical = 3.dp)
                                            DisableSelection {
                                                Box(
                                                    if (onLineLongPress != null) {
                                                        gutterMod.combinedClickable(
                                                            interactionSource = remember { MutableInteractionSource() },
                                                            indication = null,
                                                            onLongClickLabel = tr("复制带行号的链接"),
                                                            onClick = {},
                                                            onLongClick = { onLineLongPress(number) },
                                                        )
                                                    } else gutterMod,
                                                    contentAlignment = Alignment.Center,
                                                ) {
                                                    Text(
                                                        number.toString(),
                                                        style = compactCodeStyle.copy(fontWeight = FontWeight.SemiBold),
                                                        color = if (marked) g.accent else gutterFg,
                                                        textAlign = TextAlign.Center,
                                                    )
                                                }
                                            }
                                        }
                                        Column(Modifier.padding(start = 10.dp, end = 12.dp, top = 3.5.dp, bottom = 3.5.dp)) {
                                            Text(if (long) displayLine.subSequence(0, LONG_LINE_CHARS) else displayLine, style = compactCodeStyle, color = g.fg, softWrap = wrap)
                                            if (long) DisableSelection {
                                                Row(Modifier.padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                                                    Text(trf("超长行（{0} 字符）", line.length), color = g.fgMuted, fontSize = 12.sp)
                                                    Spacer(Modifier.width(12.dp))
                                                    Text(
                                                        tr("查看完整行"), color = g.accent, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                                                        modifier = Modifier.clickable { fullLine = line.text }.padding(vertical = 4.dp),
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    // 复用 Html.kt 里的全屏代码查看：不换行、可横向和纵向滚动
    fullLine?.let { code -> CodeZoomDialog(code) { fullLine = null } }
}

// ============ Diff ============

@Immutable
data class DiffLine(val text: String, val kind: Char, val oldNo: Int?, val newNo: Int?)

fun parsePatch(patch: String): List<DiffLine> {
    var o = 0
    var nn = 0
    val re = Regex("""^@@ -(\d+)(?:,\d+)? \+(\d+)(?:,\d+)? @@""")
    return patch.split('\n').map { l ->
        when {
            l.startsWith("@@") -> {
                re.find(l)?.let { o = it.groupValues[1].toInt(); nn = it.groupValues[2].toInt() }
                DiffLine(l, '@', null, null)
            }
            l.startsWith("+") -> DiffLine(l.substring(1), '+', null, nn++)
            l.startsWith("-") -> DiffLine(l.substring(1), '-', o++, null)
            l.startsWith("\\") -> DiffLine(l, '\\', null, null)
            else -> DiffLine(l.removePrefix(" "), ' ', o++, nn++)
        }
    }
}

/** 在 LazyColumn 中逐行渲染 diff：分栏模式左旧右新，否则单栏统一视图 */
fun LazyListScope.diffLines(key: String, lines: List<DiffLine>, g: GhColors) {
    if (Session.diffSplit) {
        val rows = splitRows(lines)
        val scroll = SplitScroll.of(key)
        itemsIndexed(rows, contentType = { _, _ -> "split-diff" }, key = { i, _ -> "$key:$i" }) { _, r -> SplitDiffRow(r, g, key, scroll) }
    } else {
        itemsIndexed(lines, contentType = { _, _ -> "diff" }, key = { i, _ -> "$key:$i" }) { _, d -> DiffRow(d, g, key) }
    }
}

/** 分栏的一行：左边是旧文件的行，右边是新文件的行；[note] 非空时是横跨两栏的 hunk 头或说明行 */
@Immutable
class SplitRow(val left: DiffLine?, val right: DiffLine?, val note: DiffLine? = null)

/**
 * 把统一 diff 配成左右对照：上下文行两边相同；连续的删除与新增按顺序一一配对（改动的行并排显示），
 * 多出来的一侧留空。
 */
fun splitRows(lines: List<DiffLine>): List<SplitRow> {
    val out = ArrayList<SplitRow>(lines.size)
    var i = 0
    while (i < lines.size) {
        val d = lines[i]
        when (d.kind) {
            '@', '\\' -> { out.add(SplitRow(null, null, d)); i++ }
            '-', '+' -> {
                val dels = ArrayList<DiffLine>()
                val adds = ArrayList<DiffLine>()
                while (i < lines.size && lines[i].kind == '-') dels.add(lines[i++])
                while (i < lines.size && lines[i].kind == '+') adds.add(lines[i++])
                for (k in 0 until maxOf(dels.size, adds.size)) out.add(SplitRow(dels.getOrNull(k), adds.getOrNull(k)))
            }
            else -> { out.add(SplitRow(d, d)); i++ }
        }
    }
    return out
}

/**
 * 同一文件的所有分栏行共用一个横向滚动状态：栏宽恰为半屏时没有滚动范围，
 * 在窗口比两栏更窄（分屏、大字体）时才会出现，此时整个文件各行一起滑动、两栏始终对齐。
 * 按文件键缓存，最多保留 64 个。
 */
object SplitScroll {
    private val cache = object : LinkedHashMap<String, ScrollState>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ScrollState>?) = size > 64
    }

    @Synchronized
    fun of(key: String): ScrollState = cache.getOrPut(key) { ScrollState(0) }
}

@Composable
fun SplitDiffRow(
    r: SplitRow, g: GhColors, file: String, scroll: ScrollState,
    selectedLeft: Boolean = false, selectedRight: Boolean = false,
    onLeftClick: ((DiffLine) -> Unit)? = null, onLineClick: ((DiffLine) -> Unit)? = null,
) {
    // 左右两栏各占一半屏宽，一眼同时看到旧、新两侧；长行在栏内换行，不需要左右滑动
    val side = LocalConfiguration.current.screenWidthDp.dp / 2
    val note = r.note
    Box(Modifier.fillMaxWidth().horizontalScroll(scroll)) {
        if (note != null) {
            Text(
                note.text,
                Modifier.width(side * 2).background(if (note.kind == '@') g.diffHunk else g.canvasSubtle).padding(horizontal = 8.dp, vertical = 2.dp),
                style = CodeStyle, color = g.fgMuted,
            )
        } else {
            Row(Modifier.height(IntrinsicSize.Min)) {
                SplitCell(r.left, old = true, g, file, side, selectedLeft, onLeftClick ?: onLineClick)
                SplitCell(r.right, old = false, g, file, side, selectedRight, onLineClick)
            }
        }
    }
}

@Composable
private fun SplitCell(d: DiffLine?, old: Boolean, g: GhColors, file: String, width: androidx.compose.ui.unit.Dp, selected: Boolean, onLineClick: ((DiffLine) -> Unit)?) {
    val bg = when {
        selected -> g.accentSubtle
        d == null -> g.border.copy(alpha = 0.12f)
        d.kind == '-' -> g.diffDel
        d.kind == '+' -> g.diffAdd
        else -> g.canvasSubtle
    }
    Row(
        Modifier.width(width).fillMaxHeight().background(bg)
            .then(if (!old) Modifier.drawBehind { drawLine(g.border, Offset(0f, 0f), Offset(0f, size.height), 1.dp.toPx()) } else Modifier)
            .then(if (d != null && onLineClick != null) Modifier.clickable { onLineClick(d) } else Modifier)
            .padding(vertical = 2.dp),
    ) {
        if (d == null) return@Row
        val no = if (old) d.oldNo else d.newNo
        DisableSelection {
            Text(no?.toString() ?: "", Modifier.width(30.dp).padding(end = 4.dp), style = SplitStyle, color = g.fgMuted.copy(alpha = 0.7f), textAlign = TextAlign.End)
        }
        val sc = syntaxColors(g)
        val code = remember(d, file, g.dark) { highlightLines(d.text, file, sc).firstOrNull() ?: AnnotatedString(d.text) }
        Text(code, Modifier.weight(1f).padding(end = 4.dp), style = SplitStyle, color = g.fg)
    }
}

/** 分栏里每栏只有半屏宽，字号比整行代码小一档 */
private val SplitStyle get() = CodeStyle.copy(fontSize = 11.sp, lineHeight = 16.sp)

/** 统一 / 分栏 切换，选择会保存下来；各 diff 页面放在文件列表上方 */
@Composable
fun DiffModeToggle(modifier: Modifier = Modifier) {
    Segmented(listOf(tr("统一"), tr("分栏")), if (Session.diffSplit) 1 else 0, modifier.width(132.dp)) { Session.chooseDiffSplit(it == 1) }
}

@Composable
fun DiffRow(d: DiffLine, g: GhColors, file: String = "", selected: Boolean = false, onLineClick: (() -> Unit)? = null) {
    val bg = if (selected) g.accentSubtle else when (d.kind) {
        '+' -> g.diffAdd
        '-' -> g.diffDel
        '@' -> g.diffHunk
        else -> g.canvasSubtle
    }
    Row(
        Modifier.fillMaxWidth().background(bg).then(
            // 代码行（含上下文行）可点按发表行内评论；hunk 头与「\ 无换行」标记不可
            if (onLineClick != null && d.kind != '@' && d.kind != '\\') Modifier.clickable(onClick = onLineClick) else Modifier,
        ).padding(vertical = 2.dp),
    ) {
        val no = when (d.kind) {
            '+' -> d.newNo?.toString() ?: ""
            '-' -> d.oldNo?.toString() ?: ""
            '@', '\\' -> ""
            else -> d.newNo?.toString() ?: ""
        }
        DisableSelection {
            Text(no, Modifier.width(40.dp).padding(end = 6.dp), style = CodeStyle, color = g.fgMuted.copy(alpha = 0.7f), textAlign = TextAlign.End)
        }
        Text(
            if (d.kind == '@' || d.kind == '\\') "" else d.kind.toString(),
            Modifier.width(14.dp), style = CodeStyle,
            color = when (d.kind) { '+' -> g.success; '-' -> g.danger; else -> g.fgMuted },
        )
        // 每行只高亮一次：语言由文件名决定，颜色只随深浅色变化，重组时直接复用结果
        val code = remember(d.text, d.kind, file, g.dark) {
            if (d.kind == '@' || d.kind == '\\' || file.isBlank()) AnnotatedString(d.text)
            else highlightLines(d.text, file, syntaxColors(g)).firstOrNull() ?: AnnotatedString(d.text)
        }
        Text(
            code,
            Modifier.weight(1f).padding(end = 8.dp), style = CodeStyle,
            color = if (d.kind == '@') g.fgMuted else g.fg,
        )
    }
}

fun annotated(s: String, style: SpanStyle) = buildAnnotatedString { pushStyle(style); append(s); pop() }
