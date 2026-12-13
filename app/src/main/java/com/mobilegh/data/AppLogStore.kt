package com.mobilegh.data

import android.content.Context
import android.database.Cursor
import android.database.DatabaseUtils
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import androidx.core.database.sqlite.transaction
import kotlinx.serialization.json.Json
import java.io.File

internal data class LogFilter(val category: String = "all", val query: String = "") {
    val selection = buildList {
        if (category != "all") add("category = ?")
        if (query.isNotBlank()) add("(instr(lower(message), lower(?)) > 0 OR instr(lower(detail), lower(?)) > 0)")
    }.joinToString(" AND ").ifEmpty { null }

    val args = buildList {
        if (category != "all") add(category)
        if (query.isNotBlank()) { add(query); add(query) }
    }.toTypedArray()
}

internal data class LogPage(val entries: List<AppLogEntry>, val total: Int)

internal class AppLogStore(context: Context, directory: File, private val json: Json) :
    SQLiteOpenHelper(context, File(directory, "diagnostics.db").absolutePath, null, 1) {
    private val legacy = File(directory, "mobilegh.log")
    private var cleanup = true
    private var storedCount: Int? = null

    override fun onConfigure(db: SQLiteDatabase) {
        if (db.version == 0) db.execSQL("PRAGMA auto_vacuum = FULL")
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("""CREATE TABLE logs (
            seq INTEGER PRIMARY KEY, id TEXT NOT NULL UNIQUE ON CONFLICT REPLACE,
            time TEXT NOT NULL, level TEXT NOT NULL, category TEXT NOT NULL,
            message TEXT NOT NULL, detail TEXT, thread TEXT
        )""")
        if (legacy.isFile) legacy.forEachLine { line ->
            val entry = runCatching { json.decodeFromString(AppLogEntry.serializer(), line) }.getOrNull()
            if (entry != null) db.insertLog(entry)
        }
    }

    override fun onOpen(db: SQLiteDatabase) {
        if (!db.isReadOnly) legacy.delete()
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

    private fun SQLiteDatabase.insertLog(entry: AppLogEntry) {
        execSQL("INSERT INTO logs(id,time,level,category,message,detail,thread) VALUES(?,?,?,?,?,?,?)",
            arrayOf(entry.id, entry.time, entry.level, entry.category, entry.message, entry.detail, entry.thread))
    }

    fun configure(enabled: Boolean): Int {
        cleanup = enabled
        return writableDatabase.transaction {
            trim(DatabaseUtils.queryNumEntries(this, "logs").toInt())
        }.also { storedCount = it }
    }

    fun append(entry: AppLogEntry): Int = writableDatabase.transaction {
        val current = storedCount ?: DatabaseUtils.queryNumEntries(this, "logs").toInt()
        val replaced = DatabaseUtils.queryNumEntries(this, "logs", "id = ?", arrayOf(entry.id)).toInt()
        insertLog(entry)
        trim(current + 1 - replaced)
    }.also { storedCount = it }

    private fun SQLiteDatabase.trim(total: Int): Int {
        if (!cleanup || total <= AppLog.RETAINED_ENTRIES) return total
        val excess = total - AppLog.RETAINED_ENTRIES
        execSQL("DELETE FROM logs WHERE seq <= (SELECT seq FROM logs ORDER BY seq LIMIT 1 OFFSET ?)", arrayOf(excess - 1))
        return AppLog.RETAINED_ENTRIES
    }

    fun clear() {
        writableDatabase.delete("logs", null, null)
        storedCount = 0
    }

    fun count(filter: LogFilter): Int =
        DatabaseUtils.queryNumEntries(readableDatabase, "logs", filter.selection, filter.args).toInt()

    fun page(filter: LogFilter, limit: Int): LogPage = readableDatabase.transaction {
        val total = count(filter)
        val entries = queryEntries(filter, "seq DESC", limit).use { cursor ->
            buildList { while (cursor.moveToNext()) add(cursor.entry()) }
        }
        LogPage(entries, total)
    }

    fun forEachEntry(filter: LogFilter, onCount: (Int) -> Unit = {}, consume: (AppLogEntry) -> Unit) = readableDatabase.transaction {
        queryEntries(filter, "seq ASC").use { cursor ->
            onCount(cursor.count)
            while (cursor.moveToNext()) consume(cursor.entry())
        }
    }

    private fun SQLiteDatabase.queryEntries(filter: LogFilter, order: String, limit: Int? = null) =
        query("logs", arrayOf("id", "time", "level", "category", "message", "detail", "thread"),
            filter.selection, filter.args, null, null, order, limit?.toString())

    private fun Cursor.entry() = AppLogEntry(
        id = getString(0), time = getString(1), level = getString(2), category = getString(3),
        message = getString(4), detail = getString(5), thread = getString(6),
    )
}
