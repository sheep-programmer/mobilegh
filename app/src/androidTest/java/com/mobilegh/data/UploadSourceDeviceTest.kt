package com.mobilegh.data

import android.content.ContentProvider
import android.content.ContentResolver
import android.content.ContentValues
import android.content.ContextWrapper
import android.database.MatrixCursor
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.DocumentsContract
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class UploadSourceDeviceTest {
    private class Folder : ContentProvider() {
        override fun onCreate() = true
        override fun getType(uri: Uri) = DocumentsContract.Document.MIME_TYPE_DIR
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0

        override fun query(
            uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?,
        ): MatrixCursor {
            val cursor = MatrixCursor(requireNotNull(projection))
            if (uri.lastPathSegment != "children") {
                cursor.addRow(arrayOf<Any?>(if (DocumentsContract.getDocumentId(uri) == "project") "demo" else ".github"))
                return cursor
            }
            val dir = DocumentsContract.Document.MIME_TYPE_DIR
            when (DocumentsContract.getDocumentId(uri)) {
                "project" -> cursor.addRow(arrayOf<Any?>("root", ".github", dir, null))
                "root" -> {
                    cursor.addRow(arrayOf<Any?>("flows", "workflows", dir, null))
                    cursor.addRow(arrayOf<Any?>("internal", ".git", dir, null))
                    cursor.addRow(arrayOf<Any?>("cloud", "cloud", dir, null))
                    cursor.addRow(arrayOf<Any?>(null, "lost.kt", "text/plain", 0))
                }
                "flows" -> cursor.addRow(arrayOf<Any?>("ci", "ci.yml", "text/plain", 5))
                "cloud" -> {
                    cursor.setExtras(Bundle().apply { putBoolean(DocumentsContract.EXTRA_LOADING, true) })
                    cursor.addRow(arrayOf<Any?>("partial", "partial.kt", "text/plain", 1))
                }
                else -> error("Unexpected folder")
            }
            return cursor
        }
    }

    @Test fun folderIncludesHiddenWorkflowsAndFlagsPartialDirectoryResults() = runBlocking {
        assumeTrue(Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
        val resolver = ContentResolver.wrap(Folder())
        val ctx = object : ContextWrapper(InstrumentationRegistry.getInstrumentation().targetContext) {
            override fun getContentResolver() = resolver
        }
        val group = UploadSource.readFolder(ctx, DocumentsContract.buildTreeDocumentUri("fixture", "root"))
        val selection = GitUpload.triage(group.entries.map { it.target("") })
        assertEquals(".github/workflows/ci.yml", selection.files.single().path)
        assertEquals(1, selection.githubFiles)
        assertEquals(listOf(".github/.git", ".github/cloud", ".github/lost.kt"), selection.excluded.map { it.path })
        assertTrue(selection.excluded[1].skip!!.contains("仍在加载"))
        val project = UploadSource.readFolder(ctx, DocumentsContract.buildTreeDocumentUri("fixture", "project"))
        assertEquals("demo/.github/workflows/ci.yml", project.entries.first().target("").path)
        val contents = GitUpload.triage(project.entries.map { it.target("", contentsOnly = true) })
        assertEquals(selection.files.map { it.path }, contents.files.map { it.path })
        assertEquals(selection.excluded.map { it.path to it.skip }, contents.excluded.map { it.path to it.skip })
    }
}
