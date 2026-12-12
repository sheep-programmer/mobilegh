package com.mobilegh.data

import java.io.File
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import kotlinx.serialization.SerializationException
import okio.ByteString.Companion.encodeUtf8

internal fun String.snapshotDigest() = encodeUtf8().sha256().hex()

private inline fun <T> optionalSnapshot(block: () -> T): T? = try {
    block()
} catch (_: IOException) {
    null
} catch (_: SerializationException) {
    null
} catch (_: SecurityException) {
    null
}

internal inline fun <reified T> File.readSnapshot(maxBytes: Long): T? = optionalSnapshot {
    if (isFile && length() in 1..maxBytes) Api.plain.decodeFromString<T>(readText()) else null
}

internal inline fun <reified T> File.writeSnapshot(
    value: T,
    maxBytes: Long,
    isCurrent: () -> Boolean = { true },
) {
    optionalSnapshot {
        val bytes = Api.plain.encodeToString(value).encodeToByteArray()
        if (bytes.size <= maxBytes) replaceSnapshot(bytes, isCurrent = isCurrent)
    }
}

internal inline fun File.replaceSnapshot(
    bytes: ByteArray,
    savedAt: Long? = null,
    isCurrent: () -> Boolean = { true },
) {
    val directory = absoluteFile.parentFile
    directory?.mkdirs()
    val temp = File.createTempFile("snapshot-", ".tmp", directory)
    try {
        temp.writeBytes(bytes)
        if (savedAt != null) temp.setLastModified(savedAt)
        if (!isCurrent()) return
        try {
            Files.move(temp.toPath(), toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
        } catch (failure: AtomicMoveNotSupportedException) {
            if (!temp.renameTo(this)) throw failure
        }
    } finally {
        temp.delete()
    }
}
