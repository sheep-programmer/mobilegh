package com.mobilegh.data

import android.app.DownloadManager
import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.database.sqlite.SQLiteFullException
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.system.ErrnoException
import android.system.OsConstants
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import com.mobilegh.i18n.tr
import java.io.File
import java.io.IOException

internal class PublishedDownload(
    val name: String, val filePath: String? = null, val contentUri: String? = null, val appDirectory: Boolean = false,
)

internal fun downloadStorageError(error: Throwable): Int {
    for (cause in generateSequence(error) { it.cause }) {
        val message = cause.message.orEmpty()
        if (cause is SQLiteFullException || cause is ErrnoException && cause.errno == OsConstants.ENOSPC ||
            message.contains("ENOSPC") || message.contains("no space left", ignoreCase = true)
        ) return DownloadManager.ERROR_INSUFFICIENT_SPACE
        if (cause is java.nio.file.FileAlreadyExistsException || cause is ErrnoException && cause.errno == OsConstants.EEXIST ||
            message.contains("EEXIST") || message.contains("UNIQUE constraint failed: files._data", ignoreCase = true) ||
            message.contains("Failed to build unique file", ignoreCase = true)
        ) return DownloadManager.ERROR_FILE_ALREADY_EXISTS
    }
    return DownloadManager.ERROR_FILE_ERROR
}

internal fun publishDownload(context: Context, partial: File, filename: String, mime: String): PublishedDownload {
    @Suppress("DEPRECATION")
    val publicDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
    val suffix = releaseAssetSuffix(filename)
    val stem = filename.removeSuffix(suffix)
    fun candidate(number: Int) = if (number == 0) filename else "$stem ($number)$suffix"
    var number = 0
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        val resolver = context.contentResolver
        val collection = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val indexed = indexedDownloadNames(resolver, collection, stem)
        var conflicts = 0
        while (true) {
            val name = candidate(number++)
            if (name in indexed || publicDir != null && File(publicDir, name).exists()) continue
            try {
                return publishMediaDownload(resolver, collection, partial, name, mime)
            } catch (error: Exception) {
                if (downloadStorageError(error) != DownloadManager.ERROR_FILE_ALREADY_EXISTS) throw error
                if (++conflicts >= 3) throw error
            }
        }
    }
    val canWritePublic = ContextCompat.checkSelfPermission(context, android.Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
    val directory = if (canWritePublic && publicDir != null) publicDir else context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: context.filesDir
    directory.mkdirs()
    var target: File
    do {
        target = File(directory, candidate(number++))
    } while (!target.createNewFile())
    try {
        if (!partial.renameTo(target)) {
            partial.inputStream().use { input -> target.outputStream().use { output -> input.copyTo(output, 256 * 1024) } }
        }
        return PublishedDownload(target.name, filePath = target.absolutePath, appDirectory = directory != publicDir)
    } catch (error: Exception) {
        target.delete()
        throw error
    }
}

@RequiresApi(Build.VERSION_CODES.Q)
private fun indexedDownloadNames(resolver: ContentResolver, collection: Uri, stem: String): Set<String> {
    val names = sortedSetOf(String.CASE_INSENSITIVE_ORDER)
    try {
        resolver.query(
            collection, arrayOf(MediaStore.Downloads.DISPLAY_NAME),
            "${MediaStore.Downloads.RELATIVE_PATH} = ? AND ${MediaStore.Downloads.DISPLAY_NAME} LIKE ?",
            arrayOf("${Environment.DIRECTORY_DOWNLOADS}/", "$stem%"), null,
        )?.use { cursor ->
            while (cursor.moveToNext()) cursor.getString(0)?.let(names::add)
        }
    } catch (error: Exception) {
        AppLog.warn("download", "MediaStore query", error)
    }
    return names
}

@RequiresApi(Build.VERSION_CODES.Q)
private fun publishMediaDownload(resolver: ContentResolver, collection: Uri, partial: File, name: String, mime: String): PublishedDownload {
    val values = ContentValues().apply {
        put(MediaStore.Downloads.DISPLAY_NAME, name)
        put(MediaStore.Downloads.MIME_TYPE, mime)
        put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
        put(MediaStore.Downloads.IS_PENDING, 1)
    }
    val uri = resolver.insert(collection, values) ?: throw IOException(tr("无法创建下载文件"))
    val size = partial.length()
    var written = false
    try {
        val stream = resolver.openOutputStream(uri) ?: throw IOException(tr("无法写入下载文件"))
        val copied = stream.use { output -> partial.inputStream().use { input -> android.os.FileUtils.copy(input, output) } }
        if (copied != size) throw IOException(tr("无法写入下载文件"))
        written = true
        val ready = ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }
        if (resolver.update(uri, ready, null, null) != 1) throw IOException(tr("无法写入下载文件"))
    } catch (error: Exception) {
        val pending = if (written) runCatching {
            resolver.query(uri, arrayOf(MediaStore.Downloads.IS_PENDING), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst() && !cursor.isNull(0)) cursor.getInt(0) != 0 else null
            }
        }.getOrNull() else true
        if (pending == true) runCatching { resolver.delete(uri, null, null) }
        val committed = pending == false && runCatching { resolver.openFileDescriptor(uri, "r")?.use { it.statSize } }.getOrNull() == size
        if (!committed) throw error
    }
    val actualName = runCatching {
        resolver.query(uri, arrayOf(MediaStore.Downloads.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }
    }.getOrNull()
    return PublishedDownload(actualName ?: name, contentUri = uri.toString())
}
