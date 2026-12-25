package com.mobilegh.ui.components

/**
 * 端侧小模型的译后修正。只做两类确定、可逆、不会越界的事：
 *  - 英译中时，把模型在 GitHub 语境里稳定出错的术语改成 App 自己的叫法（源文里确实出现了对应英文词才改）。
 *  - 源文里写法特殊的标识符（MobileGH、GitHub、iOS……）被模型改了大小写时，还原成源文写法。
 */
internal fun polishTranslation(source: String, translated: String, sourceLanguage: String, targetLanguage: String): String {
    var result = restoreIdentifierCase(source, translated)
    if (sourceLanguage == "en" && targetLanguage == "zh") {
        for (rule in glossary) {
            if (rule.trigger.containsMatchIn(source)) result = rule.wrong.replace(result, rule.right)
        }
    }
    return result
}

private class GlossaryRule(val trigger: Regex, val wrong: Regex, val right: String)

private val glossary = listOf(
    // pull request：ML Kit 常译成「拉请求」「拉拔请求」「提取请求」，GitHub 中文界面叫「拉取请求」
    GlossaryRule(Regex("(?i)pull[ -]?requests?"), Regex("拉拔请求|拉请求|提取请求|拉动请求"), "拉取请求"),
    // repository：模型译成「存储库」，App 里统一叫「仓库」
    GlossaryRule(Regex("(?i)repositor(?:y|ies)"), Regex("存储库|储存库"), "仓库"),
)

/** 至少 3 个字母，且带内部大写或全大写：MobileGH、GitHub、iOS、README。只有首字母大写的普通单词不算。 */
private val identifier = Regex("""(?<![A-Za-z0-9])(?:[A-Za-z][a-z0-9]*[A-Z][A-Za-z0-9]*|[A-Z][A-Z0-9]{2,})(?![A-Za-z0-9])""")

private fun isAsciiWordChar(c: Char): Boolean =
    (c in 'A'..'Z') || (c in 'a'..'z') || (c in '0'..'9')

private fun replaceWordIgnoreCase(text: String, token: String): String {
    val tokenLen = token.length
    val textLen = text.length
    if (tokenLen == 0 || textLen < tokenLen) return text
    var pos = text.indexOf(token, 0, ignoreCase = true)
    if (pos < 0) return text
    var sb: StringBuilder? = null
    var lastCopied = 0
    while (pos >= 0) {
        val beforeOk = pos == 0 || !isAsciiWordChar(text[pos - 1])
        val end = pos + tokenLen
        val afterOk = end == textLen || !isAsciiWordChar(text[end])
        if (beforeOk && afterOk) {
            // 已经与原大小写完全一致时无需拷贝
            var same = true
            for (i in 0 until tokenLen) {
                if (text[pos + i] != token[i]) {
                    same = false
                    break
                }
            }
            if (!same) {
                val out = sb ?: StringBuilder(textLen).also { sb = it }
                out.append(text, lastCopied, pos)
                out.append(token)
                lastCopied = end
            }
            pos = text.indexOf(token, end, ignoreCase = true)
        } else {
            pos = text.indexOf(token, pos + 1, ignoreCase = true)
        }
    }
    val out = sb ?: return text
    out.append(text, lastCopied, textLen)
    return out.toString()
}

private fun restoreIdentifierCase(source: String, translated: String): String {
    var result = translated
    var seen: HashSet<String>? = null
    for (match in identifier.findAll(source)) {
        val token = match.value
        val set = seen ?: HashSet<String>(8).also { seen = it }
        if (!set.add(token)) continue
        result = replaceWordIgnoreCase(result, token)
    }
    return result
}
