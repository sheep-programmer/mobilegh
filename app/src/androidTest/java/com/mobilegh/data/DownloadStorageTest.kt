package com.mobilegh.data

import android.content.ContentProvider
import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.content.ContextWrapper
import android.database.MatrixCursor
import android.database.sqlite.SQLiteConstraintException
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DownloadStorageTest {
    private class Store(val output: File, val publish: Store.() -> Int) : ContentProvider() {
        val names = mutableListOf<String>()
        val deleted = mutableListOf<Long>()
        var pending = true

        override fun onCreate() = true
        override fun getType(uri: Uri) = "application/zip"
        override fun insert(uri: Uri, values: ContentValues?): Uri {
            names.add(checkNotNull(values).getAsString(MediaStore.Downloads.DISPLAY_NAME))
            pending = true
            return ContentUris.withAppendedId(uri, names.size.toLong())
        }

        override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): MatrixCursor {
            if (selection == null && projection?.first() == MediaStore.Downloads.DISPLAY_NAME) error("Name unavailable")
            return MatrixCursor(arrayOf(MediaStore.Downloads.IS_PENDING)).apply {
                if (selection == null) addRow(arrayOf(if (pending) 1 else 0))
            }
        }

        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor =
            ParcelFileDescriptor.open(output, ParcelFileDescriptor.parseMode(mode))

        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = publish()

        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int {
            deleted.add(ContentUris.parseId(uri))
            return if (output.delete()) 1 else 0
        }
    }

    private fun checkPublish(publish: Store.() -> Int, verify: Store.(Result<PublishedDownload>, String) -> Unit) {
        assumeTrue(Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val source = File.createTempFile("source-", ".zip", context.cacheDir)
        val output = File.createTempFile("output-", ".zip", context.cacheDir)
        try {
            source.writeText("already downloaded")
            val store = Store(output, publish)
            val resolver = ContentResolver.wrap(store)
            val wrapped = object : ContextWrapper(context) {
                override fun getContentResolver() = resolver
            }
            val result = runCatching { publishDownload(wrapped, source, source.name, "application/zip") }
            store.verify(result, source.nameWithoutExtension)
        } finally {
            source.delete()
            output.delete()
        }
    }

    @Test fun lateConflictRetriesLocalBytesAndRecognizesACompletedPublish() = checkPublish({
        if (names.size == 1) throw SQLiteConstraintException("UNIQUE constraint failed: files._data")
        pending = false
        error("Provider failed after committing")
    }) { result, stem ->
        assertEquals("$stem (1).zip", result.getOrThrow().name)
        assertEquals(listOf("$stem.zip", "$stem (1).zip"), names)
        assertEquals(listOf(1L), deleted)
        assertEquals("already downloaded", output.readText())
    }

    @Test fun aPendingRowIsNotACompletedDownload() = checkPublish({ 0 }) { result, _ ->
        assertTrue(result.exceptionOrNull() is IOException)
        assertEquals(1, names.size)
        assertEquals(listOf(1L), deleted)
    }

    @Test fun wrongSizeDoesNotCountAsARecoveredPublish() = checkPublish({
        pending = false
        output.writeText("short")
        0
    }) { result, _ ->
        assertTrue(result.exceptionOrNull() is IOException)
        assertTrue(deleted.isEmpty())
    }
}
