package com.mobilegh.data

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import com.mobilegh.i18n.tr
import com.mobilegh.i18n.trf

/** Issue / PR 列表的状态筛选 */
@Serializable
enum class IssueStateFilter(private val labelZh: String, private val apiZh: String) { Open("开放", "open"), Closed("已关闭", "closed"), All("全部", "all");
    val label: String get() = tr(labelZh)
    val api: String get() = tr(apiZh) }

/**
 * 排序：search 与 list 两种接口的参数各不相同。
 * [Relevance]（相关）是 GitHub 搜索的默认排序：请求不传 sort 即为按相关度，仓库列表接口没有这个概念，
 * 因此选中它时改走 Search API。
 */
@Serializable
enum class IssueSort(private val labelZh: String, private val fieldZh: String?, private val orderZh: String?) {
    Relevance("相关", null, null),
    Newest("最新", "created", "desc"),
    Oldest("最早", "created", "asc"),
    Comments("最多评论", "comments", "desc"),
    Updated("最近更新", "updated", "desc");
    val label: String get() = tr(labelZh)
    val field: String? get() = fieldZh?.let(::tr)
    val order: String? get() = orderZh?.let(::tr)
}

/** PR 的评审状态 */
@Serializable
enum class ReviewFilter(private val labelZh: String, private val qualifierZh: String) {
    Required("需要评审", "review:required"),
    Approved("已批准", "review:approved"),
    ChangesRequested("请求修改", "review:changes_requested");
    val label: String get() = tr(labelZh)
    val qualifier: String get() = tr(qualifierZh)
}

/** 「我的 Issues / PR」中与我相关的方式 */
@Serializable
enum class Involvement(private val labelZh: String, private val qualifierZh: String, val pullsOnly: Boolean = false) {
    Created("创建的", "author:@me"),
    Assigned("指派给我", "assignee:@me"),
    Mentioned("提及我", "mentions:@me"),
    // 与我相关：创建、指派、提及或评论过的全部 Issue / PR（GitHub 的 involves 限定符）
    Involved("相关", "involves:@me"),
    ReviewRequested("评审请求", "review-requested:@me", pullsOnly = true);
    val label: String get() = tr(labelZh)
    val qualifier: String get() = tr(qualifierZh)
}

enum class FilterKind(private val labelZh: String) { Author("作者"), Assignee("指派人"), Label("标签"), Milestone("里程碑"), IssueType("类型"), Review("评审"), Draft("草稿"), Language("语言"), Text("搜索");
    val label: String get() = tr(labelZh) }

/** 一个可单独移除的已生效筛选条件 */
data class ActiveFilter(val kind: FilterKind, val value: String, val text: String)

/**
 * Issue / PR 列表的完整查询条件。repo 为空表示跨仓库（需配合 [involves]）。
 * 只有状态与排序时可以走仓库的列表接口；其余条件都需要 Search API。
 */
@Serializable
data class IssueQuery(
    val pulls: Boolean = false,
    val repo: String? = null,
    val state: IssueStateFilter = IssueStateFilter.Open,
    val sort: IssueSort = IssueSort.Newest,
    val author: String? = null,
    val assignee: String? = null,
    val labels: List<String> = emptyList(),
    val milestone: String? = null,
    val issueType: String? = null,
    val review: ReviewFilter? = null,
    val draft: Boolean? = null,
    val text: String = "",
    val involves: Involvement? = null,
    val language: String? = null,
) {
    fun exactNumber(): Int? {
        val digits = text.trim().removePrefix("#")
        if (digits.isEmpty() || digits.any { it !in '0'..'9' }) return null
        return digits.toIntOrNull()?.takeIf { it > 0 }
    }

    val contentLanguage get() = language?.takeIf { pulls && repo != null }

    /** 除状态、排序与「与我相关」外，是否还有其他筛选 */
    private val hasSearchFilters: Boolean
        get() = author != null || assignee != null || labels.isNotEmpty() || milestone != null ||
            text.isNotBlank() || (if (pulls) review != null || draft != null else !issueType.isNullOrBlank())

    val hasFilters: Boolean get() = hasSearchFilters || (pulls && !language.isNullOrBlank())

    /** 是否必须使用 Search API（列表接口无法表达的条件） */
    val needsSearch: Boolean
        get() = hasSearchFilters || involves != null || repo == null || sort == IssueSort.Relevance || (pulls && sort == IssueSort.Comments)

    /** 生成 /search/issues 的 q 参数 */
    fun searchQuery(): String = buildList {
        repo?.let { add("repo:$it") }
        add(if (pulls) "is:pr" else "is:issue")
        if (state != IssueStateFilter.All) add("state:${state.api}")
        involves?.takeIf { pulls || !it.pullsOnly }?.let { add(it.qualifier) }
        author?.let { add("author:${login(it)}") }
        assignee?.let { add("assignee:${login(it)}") }
        labels.forEach { add("label:${quoted(it)}") }
        milestone?.let { add("milestone:${quoted(it)}") }
        if (!pulls) issueType?.let { add("type:${quoted(it)}") }
        if (pulls) {
            if (repo == null) language?.let(::programmingLanguage)?.let {
                add("language:" + if (' ' in it) quoted(it) else it)
            }
            review?.let { add(it.qualifier) }
            draft?.let { add("draft:$it") }
        }
        if (repo == null) add("archived:false")
        text.trim().takeIf { it.isNotEmpty() }?.let { add(it) }
    }.joinToString(" ")

    /** 已生效的筛选条件（用于可移除的标签） */
    fun activeFilters(): List<ActiveFilter> = buildList {
        author?.let { add(ActiveFilter(FilterKind.Author, it, trf("作者：{0}", it))) }
        assignee?.let { add(ActiveFilter(FilterKind.Assignee, it, trf("指派人：{0}", it))) }
        labels.forEach { add(ActiveFilter(FilterKind.Label, it, trf("标签：{0}", it))) }
        milestone?.let { add(ActiveFilter(FilterKind.Milestone, it, trf("里程碑：{0}", it))) }
        if (!pulls) issueType?.trim()?.takeIf { it.isNotEmpty() }?.let { add(ActiveFilter(FilterKind.IssueType, it, trf("类型：{0}", it))) }
        if (pulls) {
            language?.let {
                val label = if (repo == null) it else contentLanguageName(it)
                add(ActiveFilter(FilterKind.Language, it, trf("语言：{0}", label)))
            }
            review?.let { add(ActiveFilter(FilterKind.Review, it.name, trf("评审：{0}", it.label))) }
            draft?.let { add(ActiveFilter(FilterKind.Draft, it.toString(), if (it) tr("仅草稿") else tr("排除草稿"))) }
        }
        text.trim().takeIf { it.isNotEmpty() }?.let { add(ActiveFilter(FilterKind.Text, it, "“$it”")) }
    }

    fun without(f: ActiveFilter): IssueQuery = when (f.kind) {
        FilterKind.Author -> copy(author = null)
        FilterKind.Assignee -> copy(assignee = null)
        FilterKind.Label -> copy(labels = labels - f.value)
        FilterKind.Milestone -> copy(milestone = null)
        FilterKind.IssueType -> copy(issueType = null)
        FilterKind.Review -> copy(review = null)
        FilterKind.Draft -> copy(draft = null)
        FilterKind.Language -> copy(language = null)
        FilterKind.Text -> copy(text = "")
    }

    /** 清除筛选：保留类型、仓库、状态、排序与「与我相关」 */
    fun cleared(): IssueQuery = IssueQuery(pulls, repo, state, sort, involves = involves)

    /** 规范化：去掉空白值，避免产生空的限定词 */
    fun normalized(): IssueQuery = copy(
        repo = repo?.trim()?.takeIf { REPO.matches(it) },
        author = author?.let(::login)?.takeIf { it.isNotEmpty() },
        assignee = assignee?.let(::login)?.takeIf { it.isNotEmpty() },
        labels = labels.map { it.trim() }.filter { it.isNotEmpty() }.distinct().take(MAX_LABELS),
        milestone = milestone?.trim()?.takeIf { it.isNotEmpty() },
        issueType = issueType?.trim()?.takeIf { !pulls && it.isNotEmpty() },
        review = if (pulls) review else null,
        draft = if (pulls) draft else null,
        language = when {
            !pulls -> null
            repo == null -> language?.let(::programmingLanguage)
            else -> language?.trim()?.takeIf { it in CONTENT_LANGUAGES }
        },
        text = text.trim().take(MAX_TEXT),
        involves = involves?.takeIf { pulls || !it.pullsOnly },
    )

    /** 用于缓存 key：不同条件对应不同的分页器 */
    fun key(): String = json.encodeToString(this)

    /** 简短描述，用于保存的搜索 */
    fun summary(): String = buildList {
        add(repo ?: involves?.label ?: tr("全部"))
        add(state.label)
        addAll(activeFilters().map { it.text })
        if (sort != IssueSort.Newest) add(sort.label)
    }.joinToString("  ")

    companion object {
        const val MAX_LABELS = 10
        const val MAX_TEXT = 256
        private val REPO = Regex("[A-Za-z0-9-]{1,39}/[A-Za-z0-9_.-]{1,100}")
        private val json = Json { encodeDefaults = false }

        /** 登录名只保留合法字符，防止注入其他限定词 */
        fun login(s: String): String = s.trim().let { t -> if (t == "@me") t else t.removePrefix("@").filter { it.isLetterOrDigit() || it == '-' || it == '[' || it == ']' || it == '/' } }

        /** 标签、里程碑一律加引号；搜索语法不支持转义，直接去掉值里的引号 */
        fun quoted(s: String): String = "\"" + s.replace("\"", "").trim() + "\""
    }
}

private fun programmingLanguage(input: String): String? = input.trim().takeIf { name ->
    name.length in 1..64 && name.all { it.isLetterOrDigit() || it in " .+#-_" }
}

internal val CONTENT_LANGUAGES = listOf("zh", "en", "ja", "ko", "ru", "other")

internal fun contentLanguageName(lang: String): String = when (lang) {
    "zh" -> tr("中文")
    "en" -> "English"
    "ja" -> tr("日本語")
    "ko" -> tr("한국어")
    "ru" -> tr("俄文")
    else -> tr("其他")
}

/** Sample the title and the start of the body. Kana and Hangul disambiguate shared Han characters.
 * Latin and Cyrillic are script heuristics, not a natural language classifier. */
internal fun matchesContentLanguage(title: String, body: String?, lang: String?): Boolean {
    if (lang.isNullOrBlank()) return true
    var han = 0
    var kana = 0
    var hangul = 0
    var cyrillic = 0
    var latin = 0
    var other = 0
    fun count(text: String, limit: Int, weight: Int) {
        for (i in 0 until minOf(text.length, limit)) {
            when (val c = text[i].code) {
                in 65..90, in 97..122 -> latin += weight
                in 0x3041..0x30ff, in 0xff66..0xff9d -> kana += weight
                in 0xac00..0xd7af, in 0x1100..0x11ff, in 0x3130..0x318f -> hangul += weight
                in 0x3400..0x9fff, in 0xf900..0xfaff -> han += weight
                in 0x400..0x52f -> cyrillic += weight
                else -> if (c > 127 && Character.isLetter(c)) other += weight
            }
        }
    }
    count(title, 256, 4)
    count(body.orEmpty(), 512, 1)
    val detected = when {
        kana > 0 && kana >= hangul -> "ja"
        hangul > 0 -> "ko"
        han > 0 && han >= cyrillic && han >= other -> "zh"
        cyrillic > 0 && cyrillic >= other -> "ru"
        latin > other -> "en"
        else -> "other"
    }
    return detected == lang
}
