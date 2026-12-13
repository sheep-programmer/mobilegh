package com.mobilegh.data

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class ImageRetryTest {
    private val gif = java.util.Base64.getDecoder().decode("R0lGODlhAQABAIAAAAAAAP///ywAAAAAAQABAAACAUwAOw==")

    private fun withDiskImage(
        onOpen: (ImageFetch.Version) -> Unit = {},
        test: (ImageFetch.Version, File) -> Unit,
    ) {
        val version = ImageFetch.version("https://example.invalid/${UUID.randomUUID()}.gif")
        val field = ImageFetch::class.java.getDeclaredField("explicitDiskDir").apply { isAccessible = true }
        val previous = field.get(ImageFetch)
        val root = Files.createTempDirectory("mobilegh-image-cache").toFile()
        try {
            val directory = object : File(root.path) {
                override fun isDirectory(): Boolean {
                    onOpen(version)
                    return super.isDirectory()
                }
            }
            field.set(ImageFetch, directory)
            val file = File(root, version.entry.fileName)
            val mime = "image/gif".toByteArray()
            file.writeBytes(byteArrayOf(mime.size.toByte()) + mime + gif)
            test(version, file)
        } finally {
            field.set(ImageFetch, previous)
            root.deleteRecursively()
        }
    }

    @Test
    fun corruptDiskCacheIsRejectedAndRemoved() = withDiskImage { version, file ->
        val mime = "image/png".toByteArray()
        file.writeBytes(byteArrayOf(mime.size.toByte()) + mime + byteArrayOf(1, 2, 3, 4))
        assertNull(ImageFetch.cached(version))
        assertFalse(file.exists())
    }

    @Test
    fun newerBytesWinDuringDiskReadAndUntilWriteFinishes() {
        val fresh = ImageFetch.Result("<svg></svg>".toByteArray(), "image/svg+xml")
        var opens = 0
        withDiskImage(onOpen = { version ->
            opens++
            version.ifCurrent {
                version.byteRevision++
                version.flight = ImageFetch.InFlight(background = false).apply { result = fresh }
            }
        }) { version, _ ->
            assertSame(fresh, ImageFetch.cached(version))
            assertSame(fresh, ImageFetch.cached(version))
            assertEquals(1, opens)
        }
    }

    @Test
    fun forcedReloadRejectsAnOlderReadAndSkipsTheOldFileWhilePending() {
        var opens = 0
        withDiskImage(onOpen = { version ->
            opens++
            version.ifCurrent {
                version.byteRevision++
                version.flight = ImageFetch.InFlight(background = false, force = true)
            }
        }) { version, _ ->
            assertNull(ImageFetch.cached(version))
            assertNull(ImageFetch.cached(version))
            assertEquals(1, opens)
        }
    }

    @Test
    fun slowDiskReadLetsSameUrlRefreshStartAndDiscardsOldResult() {
        val opened = CountDownLatch(1)
        val resume = CountDownLatch(1)
        withDiskImage(onOpen = { version ->
            opened.countDown()
            assertFalse(Thread.holdsLock(version.entry))
            check(resume.await(5, TimeUnit.SECONDS))
        }) { version, _ ->
            val worker = Executors.newSingleThreadExecutor()
            try {
                val pending = worker.submit<ImageFetch.Result?> { ImageFetch.cached(version) }
                assertTrue(opened.await(5, TimeUnit.SECONDS))
                val entry = version.entry
                val refresh = ImageFetch.beginReadmeRefresh(entry.target, entry.generation, entry.account, 1L)
                assertNotNull(refresh)
                resume.countDown()
                assertNull(pending.get(5, TimeUnit.SECONDS))
                val hit = ImageFetch.cached(requireNotNull(refresh))
                assertEquals("image/gif", hit?.mime)
                assertArrayEquals(gif, hit?.bytes)
            } finally {
                resume.countDown()
                worker.shutdownNow()
                worker.awaitTermination(5, TimeUnit.SECONDS)
            }
        }
    }

    @Test
    fun accountChangeDuringDiskReadDiscardsBytes() {
        val login = Session.login
        try {
            withDiskImage(onOpen = { Session.login = "other-${UUID.randomUUID()}" }) { version, _ ->
                assertNull(ImageFetch.cached(version))
            }
        } finally {
            Session.login = login
        }
    }

    @Test
    fun interruptedReadDoesNotPublishOrRemoveTheFile() {
        try {
            withDiskImage(onOpen = { Thread.currentThread().interrupt() }) { version, file ->
                assertNull(ImageFetch.cached(version))
                assertTrue(Thread.interrupted())
                assertTrue(file.isFile)
            }
        } finally {
            Thread.interrupted()
        }
    }

    @Test
    fun transientFailureIsRetriedAndCanRecover() = runTest {
        var attempts = 0

        val result = ImageFetch.retryImageLoad(
            maxAttempts = 3,
            retryDelayMs = 0,
            isMissing = { false },
        ) { _ ->
            attempts++
            if (attempts == 1) null else "decoded"
        }

        assertEquals("decoded", result)
        assertEquals(2, attempts)
    }

    @Test
    fun missingImageStopsWithoutRepeatedRequests() = runTest {
        var attempts = 0

        val result = ImageFetch.retryImageLoad(
            maxAttempts = 3,
            retryDelayMs = 0,
            isMissing = { true },
        ) { _ ->
            attempts++
            null
        }

        assertNull(result)
        assertEquals(1, attempts)
    }

    @Test
    fun transientHttpFailuresDoNotQuarantineAnImageNode() {
        assertFalse(shouldQuarantineImageNode(code = 408, transportFailure = false, invalidBody = false))
        assertFalse(shouldQuarantineImageNode(code = 429, transportFailure = false, invalidBody = false))
        assertFalse(shouldQuarantineImageNode(code = 503, transportFailure = false, invalidBody = false))
        assertFalse(shouldQuarantineImageNode(code = null, transportFailure = true, invalidBody = false))
        assertEquals(true, shouldQuarantineImageNode(code = 403, transportFailure = false, invalidBody = false))
        assertEquals(true, shouldQuarantineImageNode(code = null, transportFailure = false, invalidBody = true))
    }
}
