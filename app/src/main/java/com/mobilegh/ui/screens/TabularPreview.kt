package com.mobilegh.ui.screens

/** RFC-4180 compatible parser used by CSV and TSV previews. */
fun parseDelimitedTable(source: String, delimiter: Char = ','): List<List<String>> {
    val rows = mutableListOf<MutableList<String>>()
    var row = mutableListOf<String>(); val cell = StringBuilder(); var quoted = false; var i = 0
    fun finishCell() { row += cell.toString(); cell.clear() }
    fun finishRow() { finishCell(); rows += row; row = mutableListOf() }
    while (i < source.length) {
        val c = source[i]
        when {
            c == '"' && quoted && i + 1 < source.length && source[i + 1] == '"' -> { cell.append('"'); i++ }
            c == '"' -> quoted = !quoted
            c == delimiter && !quoted -> finishCell()
            (c == '\n' || c == '\r') && !quoted -> { finishRow(); if (c == '\r' && i + 1 < source.length && source[i + 1] == '\n') i++ }
            else -> cell.append(c)
        }
        i++
    }
    if (cell.isNotEmpty() || row.isNotEmpty() || source.endsWith(delimiter)) finishRow()
    return rows
}

fun parseCsv(source: String): List<List<String>> = parseDelimitedTable(source, ',')
fun parseTsv(source: String): List<List<String>> = parseDelimitedTable(source, '\t')
