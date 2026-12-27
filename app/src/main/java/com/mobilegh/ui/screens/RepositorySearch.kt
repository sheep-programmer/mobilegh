package com.mobilegh.ui.screens

import com.mobilegh.data.CodeReading
import com.mobilegh.data.CodeSearchHit
import com.mobilegh.data.SearchFilters
import com.mobilegh.data.SearchQuery
import com.mobilegh.data.SearchType
import com.mobilegh.i18n.tr
import com.mobilegh.nav.Links
import com.mobilegh.nav.Screen

private val quotedText = Regex("\"[^\"]*\"")
private val scopeQualifier = Regex("""(?i)\b(?:repo|repository|user|org|owner|organization)\s*:(?!:)""")
private val booleanOperator = Regex("""(?:^|[\s()])(?:OR|AND|NOT)(?=$|[\s()])""")
private val qualifier = Regex("""^-?[a-zA-Z][\w-]*:(?!:)""")

internal data class RepositoryCodeSearch(
    val keyword: String,
    val filters: SearchFilters,
    val highlight: String,
) {
    val query = SearchQuery.build(SearchType.CODE, keyword, filters)
}

internal fun repositoryQueryError(input: String): String? {
    val syntax = quotedText.replace(input, " ")
    return when {
        input.isBlank() -> tr("请输入要搜索的代码")
        '"' in syntax || input.contains("\\\"") || input.endsWith('\\') -> tr("请检查引号和反斜杠")
        scopeQualifier.containsMatchIn(syntax) -> tr("这里只搜索当前仓库，请移除仓库、用户或组织筛选条件")
        booleanOperator.containsMatchIn(syntax) -> tr("要查找 AND、OR 或 NOT，请加双引号")
        else -> null
    }
}

internal fun repositoryCodeSearch(
    owner: String,
    name: String,
    input: String,
    filters: SearchFilters,
): RepositoryCodeSearch? {
    if (Links.fromInput("$owner/$name") != Screen.Repo(owner, name)) return null
    val keyword = input.trim()
    if (repositoryQueryError(keyword) != null) return null
    val terms = mutableListOf<String>()
    var quoted = false
    var start = 0
    for (index in 0..keyword.length) {
        val character = keyword.getOrNull(index)
        if (character == '"') quoted = !quoted
        if (quoted || character != null && !character.isWhitespace()) continue
        val token = keyword.substring(start, index)
        start = index + 1
        if (!qualifier.containsMatchIn(token) && token.trim('"').isNotBlank()) terms += token
    }
    if (terms.isEmpty()) return null
    val scoped = SearchFilters(
        codeRepo = "$owner/$name",
        codeLanguage = filters.codeLanguage,
        path = filters.path,
        filename = filters.filename,
    )
    return RepositoryCodeSearch(keyword, scoped, terms.joinToString(" "))
}

internal fun CodeSearchHit.belongsTo(owner: String, name: String): Boolean {
    val fullName = "$owner/$name"
    val repo = repository
    return CodeReading.validPath(path) &&
        (repo.fullName.isBlank() || repo.fullName.equals(fullName, ignoreCase = true)) &&
        (repo.owner.login.isBlank() || repo.owner.login.equals(owner, ignoreCase = true)) &&
        (repo.name.isBlank() || repo.name.equals(name, ignoreCase = true)) &&
        (repo.fullName.isNotBlank() || repo.owner.login.isNotBlank() && repo.name.isNotBlank())
}

internal fun fileSearchQuery(owner: String, name: String, input: String): String? {
    val tokens = CodeReading.splitQueryTokens(input)
    if (tokens.isEmpty()) return null
    if (Links.fromInput("$owner/$name") != Screen.Repo(owner, name)) return null
    val terms = mutableListOf<String>()
    val parts = mutableListOf<String>()
    for ((position, token) in tokens.withIndex()) {
        if (token.any { it in ":\"\\()" }) return null
        val value = token.trim('/')
        val term = value.substringAfterLast('/').trimStart('.')
        if (term.none(Char::isLetterOrDigit) || booleanOperator.matches(term) || term.startsWith('-')) return null
        terms += term
        when {
            '/' in token -> parts += "path:$value"
            value.startsWith('.') -> parts += "extension:$term"
            position == tokens.lastIndex -> parts += "filename:$value"
        }
    }
    return (terms + "in:path" + parts + "repo:$owner/$name").joinToString(" ")
}
