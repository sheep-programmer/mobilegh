package com.mobilegh.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class AppLogStoreTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    @get:Rule val directory = TemporaryFolder(context.cacheDir)
    private val all = LogFilter()
    private val limit = AppLog.RETAINED_ENTRIES

    private fun store() = AppLogStore(context, directory.root, Json)

    private fun entry(index: Int) = AppLogEntry(
        id = "id-$index", time = "same-time", message = "记录 $index", detail = "旧日志".repeat(60),
    )

    private fun seed(size: Int): File {
        val file = File(directory.root, "mobilegh.log")
        file.bufferedWriter().use { output ->
            output.appendLine("bad truncated JSON")
            repeat(size) { index -> output.appendLine(Json.encodeToString(AppLogEntry.serializer(), entry(index))) }
        }
        return file
    }

    @Test fun migrationAndOverflowKeepExactlyTheMostRecentCompleteEntries() {
        val legacy = seed(limit + 2)
        assertTrue(legacy.length() > 2 * 1024 * 1024)
        store().use { logs ->
            assertEquals(limit, logs.configure(true))
            assertFalse(legacy.exists())
            assertEquals(entry(2), logs.page(all, limit).entries.last())
            assertEquals(limit, logs.append(entry(limit + 2)))
            assertEquals(limit, logs.append(entry(10).copy(message = "updated")))
        }
        store().use { logs ->
            val page = logs.page(all, limit + 1)
            assertEquals(limit, page.total)
            assertEquals(limit, page.entries.distinctBy { it.id }.size)
            assertEquals("updated", page.entries.first().message)
            assertEquals(entry(limit + 2), page.entries[1])
            assertEquals(entry(3), page.entries.last())
        }
    }

    @Test fun disabledKeepsHistoryAcrossRestartAndEnablingTrimsWithoutAnotherWrite() {
        seed(limit + 1)
        store().use { logs ->
            assertEquals(limit + 1, logs.configure(false))
            assertEquals(limit + 2, logs.append(entry(limit + 1)))
        }
        store().use { logs ->
            assertEquals(limit + 2, logs.configure(false))
            assertEquals(entry(0), logs.page(all, limit + 2).entries.last())
            assertEquals(limit, logs.configure(true))
        }
        store().use { logs ->
            assertEquals(limit, logs.count(all))
            assertEquals(entry(2), logs.page(all, limit).entries.last())
            logs.configure(false)
            logs.clear()
            assertEquals(0, logs.count(all))
            assertEquals(1, logs.append(entry(99)))
        }
        store().use { assertEquals(listOf(entry(99)), it.page(all, 10).entries) }
    }

    @Test fun filteringAndExportIncludeOlderEntriesAndMatchLiteralQueryText() {
        seed(AppLog.PAGE_SIZE + 1)
        store().use { logs ->
            logs.configure(true)
            val detail = "File%_9\n日志"
            logs.append(entry(500).copy(detail = detail))
            logs.append(entry(501).copy(detail = detail, category = "network"))
            logs.append(entry(502).copy(message = "FILE%_9"))
            val filter = LogFilter("app", "file%_9")
            assertEquals(2, logs.page(filter, 1).total)
            assertEquals("id-502", logs.page(filter, 1).entries.single().id)
            val exported = mutableListOf<String>()
            logs.forEachEntry(filter) { exported.add(it.id) }
            assertEquals(listOf("id-500", "id-502"), exported)
            assertEquals(entry(0), logs.page(LogFilter(query = "记录 0"), 1).entries.single())
        }
    }
}
