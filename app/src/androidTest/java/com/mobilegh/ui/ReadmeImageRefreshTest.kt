package com.mobilegh.ui

import android.graphics.Bitmap
import android.graphics.Color
import android.os.SystemClock
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.mobilegh.data.AppNetwork
import com.mobilegh.data.ImageFetch
import com.mobilegh.data.Session
import com.mobilegh.ui.components.Images
import com.mobilegh.ui.components.ReadmeImageRefresh
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ReadmeImageRefreshTest {
    @Test fun switchingNetworksReleasesAStuckImageAndForgetsTransientFailures() = runBlocking {
        MockWebServer().use { server ->
            server.start(java.net.InetAddress.getByName("127.0.0.1"), 0)
            val image = MockResponse.Builder().body(Buffer().write(png(Color.BLUE))).setHeader("Content-Type", "image/png")
            server.enqueue(MockResponse.Builder().headersDelay(4, TimeUnit.SECONDS).code(503).build())
            server.enqueue(image.build())
            server.enqueue(image.build())
            val url = "http://127.0.0.1:${server.port}/${UUID.randomUUID()}.png"
            val failed = "http://127.0.0.1:${server.port}/${UUID.randomUUID()}.png"
            ImageFetch.markFailed(failed)
            val waiting = async(Dispatchers.IO) { Images.load(url, 128) }
            checkNotNull(server.takeRequest(3, TimeUnit.SECONDS))
            AppNetwork.routeChanged(available = true)
            assertEquals(Color.BLUE, pixel(withTimeout(2_000) { waiting.await() }))
            assertEquals(Color.BLUE, pixel(Images.load(failed, 128)))
            assertEquals(3, server.requestCount)
        }
    }

    @Test fun sameRefreshSharesNetworkAcrossSizesAndSupersedesAnOrdinaryLoad() = runBlocking {
        val ordinaryStarted = CountDownLatch(1)
        val releaseOrdinary = CountDownLatch(1)
        val requests = AtomicInteger()
        val red = png(Color.RED)
        val blue = png(Color.BLUE)
        LoopbackApi.media {
            val bytes = if (requests.incrementAndGet() == 1) {
                ordinaryStarted.countDown()
                check(releaseOrdinary.await(15, TimeUnit.SECONDS))
                red
            } else blue
            LoopbackApi.Response(200, "image/png", bytes)
        }.use { server ->
            val url = "${server.base}/${UUID.randomUUID()}.png"
            val ordinary = async { Images.load(url, 128) }
            try {
                assertTrue(withContext(Dispatchers.IO) {
                    ordinaryStarted.await(5, TimeUnit.SECONDS)
                })
                val refresh = ReadmeImageRefresh()
                val first = async { Images.refreshReadme(url, 128, refresh) }
                val second = async { Images.refreshReadme(url, 256, refresh) }
                assertEquals(Color.BLUE, pixel(withTimeout(5_000) { first.await() }))
                assertEquals(Color.BLUE, pixel(withTimeout(5_000) { second.await() }))
                releaseOrdinary.countDown()
                withTimeout(5_000) { ordinary.await() }
                assertEquals(Color.BLUE, pixel(Images.cached(url, 128)))
                assertTrue(ImageFetch.cached(url)?.bytes?.contentEquals(blue) == true)
                assertEquals(Color.BLUE, pixel(Images.refreshReadme(url, 128, refresh)))
                assertEquals(2, requests.get())
            } finally {
                releaseOrdinary.countDown()
            }
        }
    }

    @Test fun failedRefreshKeepsTheLastGoodBitmapAndDoesNotRepeatForTheSameScope() = runBlocking {
        val requests = AtomicInteger()
        val red = png(Color.RED)
        val blue = png(Color.BLUE)
        LoopbackApi.media {
            when (requests.incrementAndGet()) {
                1 -> LoopbackApi.Response(200, "image/png", red)
                2 -> LoopbackApi.Response(404, "text/plain")
                else -> LoopbackApi.Response(200, "image/png", blue)
            }
        }.use { server ->
            val url = "${server.base}/${UUID.randomUUID()}.png"
            assertEquals(Color.RED, pixel(Images.load(url, 128)))
            val refresh = ReadmeImageRefresh()
            assertNull(Images.refreshReadme(url, 128, refresh))
            assertEquals(Color.RED, pixel(Images.cached(url, 128)))
            assertTrue(ImageFetch.cached(url)?.bytes?.contentEquals(red) == true)
            assertNull(Images.refreshReadme(url, 256, refresh))
            assertEquals(2, requests.get())
            assertEquals(Color.BLUE, pixel(Images.refreshReadme(url, 128, ReadmeImageRefresh())))
            assertEquals(3, requests.get())
        }
    }

    @Test fun jpegSharesOnlyEqualSamplesAndSurvivesBitmapEviction() = runBlocking {
        val bytes = jpeg(Color.RED)
        LoopbackApi.media { LoopbackApi.Response(200, "image/jpeg", bytes) }.use { server ->
            val url = "${server.base}/${UUID.randomUUID()}.jpg"
            val sizes = listOf(479, 480, 500, 512, 640, 959, 960)
            val images = sizes.map { size ->
                val bitmap = requireNotNull(Images.load(url, size))
                val reference = requireNotNull(Images.decode(bytes, size))
                assertTrue("size=$size", reference.asAndroidBitmap().sameAs(bitmap.asAndroidBitmap()))
                assertSame(bitmap, Images.cached(url, size))
                bitmap
            }
            assertNotSame(images.first(), images[1])
            for (i in 2..5) assertSame(images[1], images[i])
            assertNotSame(images[5], images.last())
            assertNull(Images.cached(url, 500, fitWidth = true))
            assertNull(Images.cachedByKey(ImageFetch.version(url, Session.generation + 1).key, 500))
            assertNull(Images.cachedByKey(ImageFetch.version(url, account = UUID.randomUUID().toString()).key, 500))

            Images.clearCache()
            assertNull(Images.cached(url, 500))
            val concurrent = sizes.subList(1, 6).map { size ->
                async(Dispatchers.Default) { requireNotNull(Images.load(url, size)) }
            }.awaitAll()
            assertNotSame(images[1], concurrent.first())
            concurrent.forEach { assertSame(concurrent.first(), it) }
            val larger = requireNotNull(Images.load(url, 1024))
            assertSame(larger, Images.load(url, 641))
            assertEquals(1, server.requests.size)
        }
    }

    @Test fun jpegRefreshSupersedesLateBytesAndForcedReloadReplacesAllSamples() = runBlocking {
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val calls = AtomicInteger()
        val red = jpeg(Color.RED)
        val blue = jpeg(Color.BLUE)
        LoopbackApi.media {
            val bytes = when (calls.incrementAndGet()) {
                1 -> {
                    started.countDown()
                    check(release.await(15, TimeUnit.SECONDS))
                    red
                }
                2 -> blue
                else -> red
            }
            LoopbackApi.Response(200, "image/jpeg", bytes)
        }.use { server ->
            val url = "${server.base}/${UUID.randomUUID()}.jpg"
            val old = async(Dispatchers.IO) { Images.load(url, 480) }
            try {
                assertTrue(started.await(5, TimeUnit.SECONDS))
                val cancelled = async(start = CoroutineStart.UNDISPATCHED) { Images.load(url, 480) }
                cancelled.cancelAndJoin()
                val refresh = ReadmeImageRefresh()
                val current = requireNotNull(Images.refreshReadme(url, 500, refresh))
                assertTrue(current.asAndroidBitmap().sameAs(requireNotNull(Images.decode(blue, 500)).asAndroidBitmap()))
                release.countDown()
                assertNull(withTimeout(5000) { old.await() })
                assertSame(current, Images.load(url, 640))
                val replaced = requireNotNull(Images.load(url, 512, force = true))
                assertTrue(replaced.asAndroidBitmap().sameAs(requireNotNull(Images.decode(red, 512)).asAndroidBitmap()))
                assertSame(replaced, Images.load(url, 500))
                assertEquals(3, calls.get())
            } finally {
                release.countDown()
            }
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun bytesCache() = ImageFetch::class.java.getDeclaredField("cache").apply { isAccessible = true }
        .get(ImageFetch) as LruCache<String, ImageFetch.Result>

    private fun removeDiskCopy(version: ImageFetch.Version) {
        val dir = InstrumentationRegistry.getInstrumentation().targetContext.cacheDir
        assertTrue(File(dir, "image_cache/${version.entry.fileName}").delete())
    }

    @Test fun jpegAliasesSurviveByteEvictionAndPreserveLargerLadderHits() = runBlocking {
        val red = jpeg(Color.RED)
        LoopbackApi.media { LoopbackApi.Response(200, "image/jpeg", red) }.use { server ->
            val url = "${server.base}/${UUID.randomUUID()}.jpg"
            val version = ImageFetch.version(url)
            val first = requireNotNull(Images.load(url, 480))
            assertSame(first, Images.load(url, 500))
            assertSame(first, Images.load(url, 512))
            assertSame(first, Images.load(url, 300))
            bytesCache().remove(version.key)
            removeDiskCopy(version)
            synchronized(version.entry) {
                val lookup = CompletableFuture.supplyAsync { Images.cached(url, 500) }
                assertSame(first, lookup.get(3, TimeUnit.SECONDS))
            }
            assertSame(first, Images.load(url, 500))
            assertSame(first, Images.load(url, 300))
            assertEquals(1, server.requests.size)
            Images.clearCache()
            for (size in listOf(480, 500, 512, 300)) assertNull(Images.cached(url, size))
        }
    }

    @Test fun unseenSizeRequiresFreshBytesWhenDiskIsEmpty() = runBlocking {
        val red = jpeg(Color.RED)
        val blue = jpeg(Color.BLUE, 3000)
        val calls = AtomicInteger()
        LoopbackApi.media {
            LoopbackApi.Response(200, "image/jpeg", if (calls.incrementAndGet() == 1) red else blue)
        }.use { server ->
            val url = "${server.base}/${UUID.randomUUID()}.jpg"
            val version = ImageFetch.version(url)
            val original = requireNotNull(Images.load(url, 480))
            removeDiskCopy(version)
            val expired = ImageFetch.Result(red, "image/jpeg", SystemClock.elapsedRealtime() - 601_000L)
            bytesCache().put(version.key, expired)
            assertSame(original, Images.cached(url, 480))
            assertNull(Images.cached(url, 500))
            val fresh = requireNotNull(Images.load(url, 500))
            assertEquals(375, fresh.width)
            assertSame(fresh, Images.load(url, 480))
            assertEquals(2, calls.get())
        }
    }

    @Test fun oldSampleCannotUseReplacementAtTheSameKey() = interleaveJpegs(beforeLookup = true)

    @Test fun lateDecodeAfterForcedReplacementAndEvictionDoesNotRefetch() = interleaveJpegs(beforeLookup = false)

    @Test fun foregroundReaderRecoversAfterReplacement() =
        interleaveJpegs(beforeLookup = false, recover = true)

    @Test fun coverReaderJoinsPendingReplacement() =
        interleaveJpegs(beforeLookup = false, recover = true, cover = true)

    @Test fun foregroundReaderStopsWhenReadmeVersionChanges() =
        interleaveJpegs(beforeLookup = false, recover = true, replaceVersion = true)

    private fun interleaveJpegs(
        beforeLookup: Boolean, recover: Boolean = false, cover: Boolean = false, replaceVersion: Boolean = false,
    ) = runBlocking {
        val red = jpeg(Color.RED)
        val blue = jpeg(Color.BLUE, 3000)
        val calls = AtomicInteger()
        val paused = CountDownLatch(1)
        val resume = CountDownLatch(1)
        fun pause() {
            paused.countDown()
            check(resume.await(15, TimeUnit.SECONDS))
        }
        val refreshing = CountDownLatch(1)
        val releaseRefresh = CountDownLatch(1)
        LoopbackApi.media {
            val call = calls.incrementAndGet()
            if (call == 2 && cover) {
                refreshing.countDown()
                check(releaseRefresh.await(15, TimeUnit.SECONDS))
            }
            LoopbackApi.Response(200, "image/jpeg", if (call == 1) red else blue)
        }.use { server ->
            val url = "${server.base}/${UUID.randomUUID()}.jpg"
            val version = ImageFetch.version(url)
            val old = async(Dispatchers.IO) {
                val decoder = { bytes: ByteArray, size: Int, fit: Boolean ->
                    Images.decode(bytes, size, fit).also { if (!beforeLookup) pause() }
                }
                if (recover) {
                    val request = if (cover) Images.ImageRequest.Cover else null
                    Images.loadWithRecovery(url, 900, request = request, decoder = decoder)
                } else Images.load(version, 900, onSource = { if (beforeLookup) pause() }, decoder = decoder)?.bitmap
            }
            try {
                assertTrue(paused.await(5, TimeUnit.SECONDS))
                if (beforeLookup) assertEquals(480, requireNotNull(Images.load(url, 480)).width)
                val replacement = async(Dispatchers.IO) {
                    if (replaceVersion) Images.refreshReadme(url, 480, ReadmeImageRefresh())
                    else Images.load(url, 480, force = true)
                }
                if (cover) {
                    assertTrue(refreshing.await(5, TimeUnit.SECONDS))
                    resume.countDown()
                    delay(150)
                    assertFalse(old.isCompleted)
                    releaseRefresh.countDown()
                }
                val small = requireNotNull(replacement.await())
                if (replaceVersion) assertNotSame(version, ImageFetch.version(url))
                else assertSame(version, ImageFetch.version(url))
                assertEquals(375, small.width)
                if (!beforeLookup && !cover) bytesCache().remove(version.key)
                resume.countDown()
                val original = withTimeout(5000) { old.await() }
                if (recover && !replaceVersion) assertEquals(750, requireNotNull(original).width) else assertNull(original)
                assertSame(small, Images.cached(url, 480))
                val big = requireNotNull(Images.load(url, 900))
                if (recover && !replaceVersion) assertSame(original, big)
                assertEquals(750, big.width)
                assertTrue(big.asAndroidBitmap().sameAs(requireNotNull(Images.decode(blue, 900)).asAndroidBitmap()))
                assertSame(small, Images.load(url, 500))
                assertEquals(2, calls.get())
            } finally {
                resume.countDown()
                releaseRefresh.countDown()
            }
        }
    }

    @Test fun diskRereadOfSameRevisionDoesNotInvalidatePendingRefresh() = runBlocking {
        val blue = jpeg(Color.BLUE)
        LoopbackApi.media { LoopbackApi.Response(200, "image/jpeg", blue) }.use { server ->
            val url = "${server.base}/${UUID.randomUUID()}.jpg"
            val version = requireNotNull(ReadmeImageRefresh().version(url))
            val result = Images.load(version, 480, readme = true, onSource = { original ->
                bytesCache().remove(version.key)
                val reread = requireNotNull(ImageFetch.cachedSource(version))
                assertNotSame(original.result, reread.result)
                assertEquals(original.revision, reread.revision)
            })
            assertNotNull(result?.bitmap)
            assertFalse(version.replaceDecoded)
            assertSame(result?.bitmap, Images.load(url, 500))
            assertEquals(1, server.requests.size)
        }
    }

    @Test fun readmeReaderRecoversWhenBytesChange() = replaceDuringReadmeDecode(fitWidth = false)

    @Test fun widthPreviewRecoversWhenBytesChange() = replaceDuringReadmeDecode(fitWidth = true)

    private fun replaceDuringReadmeDecode(fitWidth: Boolean) = runBlocking {
        val first = jpeg(Color.RED)
        val next = jpeg(Color.BLUE, 3000)
        val calls = AtomicInteger()
        val paused = CountDownLatch(1)
        val resume = CountDownLatch(1)
        LoopbackApi.media {
            LoopbackApi.Response(200, "image/jpeg", if (calls.incrementAndGet() == 1) first else next)
        }.use { server ->
            val url = "${server.base}/${UUID.randomUUID()}.jpg"
            val scope = ReadmeImageRefresh()
            val reader = async(Dispatchers.IO) {
                Images.refreshReadme(url, 900, scope, fitWidth) { data, size, fit ->
                    Images.decode(data, size, fit).also {
                        paused.countDown()
                        check(resume.await(15, TimeUnit.SECONDS))
                    }
                }
            }
            try {
                assertTrue(paused.await(5, TimeUnit.SECONDS))
                assertEquals(375, requireNotNull(Images.load(url, 480, force = true)).width)
                resume.countDown()
                val result = requireNotNull(withTimeout(5000) { reader.await() })
                val reference = requireNotNull(Images.decode(next, 900, fitWidth))
                assertTrue(reference.asAndroidBitmap().sameAs(result.asAndroidBitmap()))
                assertSame(result, Images.refreshReadme(url, 900, scope, fitWidth))
                assertEquals(2, calls.get())
            } finally {
                resume.countDown()
            }
        }
    }

    @Test fun failedViewerReloadKeepsGoodBitmapUntilSuccessfulReplacement() = runBlocking {
        val first = jpeg(Color.RED)
        val next = jpeg(Color.BLUE, 3000)
        val calls = AtomicInteger()
        LoopbackApi.media {
            when (calls.incrementAndGet()) {
                1 -> LoopbackApi.Response(200, "image/jpeg", first)
                2 -> LoopbackApi.Response(404, "text/plain")
                else -> LoopbackApi.Response(200, "image/jpeg", next)
            }
        }.use { server ->
            val url = "${server.base}/${UUID.randomUUID()}.jpg"
            val version = ImageFetch.version(url)
            val good = requireNotNull(Images.load(url, 480))
            removeDiskCopy(version)
            assertNull(withContext(Dispatchers.IO) { ImageFetch.fetchResilient(url, force = true) })
            assertSame(good, Images.cached(url, 480))
            assertSame(good, Images.load(url, 480))
            assertSame(good, Images.load(url, 500))
            assertEquals(2, calls.get())
            assertNotNull(withContext(Dispatchers.IO) { ImageFetch.fetchResilient(url, force = true) })
            val replacement = requireNotNull(Images.load(url, 480))
            assertTrue(requireNotNull(Images.decode(next, 480)).asAndroidBitmap().sameAs(replacement.asAndroidBitmap()))
            assertSame(replacement, Images.load(url, 500))
            assertEquals(3, calls.get())
        }
    }

    @Test fun skippedDiskReplacementCannotRelabelAnOlderJpeg() = checkSkippedWrite(rebuild = false)

    @Test fun skippedDiskReplacementStaysInvalidAfterEntryRecreation() = checkSkippedWrite(rebuild = true)

    private fun checkSkippedWrite(rebuild: Boolean) = runBlocking {
        val red = jpeg(Color.RED)
        val blue = jpeg(Color.BLUE, 3000)
        val calls = AtomicInteger()
        LoopbackApi.media {
            LoopbackApi.Response(200, "image/jpeg", if (calls.incrementAndGet() == 1) red else blue)
        }.use { server ->
            val url = "${server.base}/${UUID.randomUUID()}.jpg"
            val version = ImageFetch.version(url)
            assertEquals(480, requireNotNull(Images.load(url, 480)).width)
            val dir = ImageFetch::class.java.getDeclaredField("explicitDiskDir").apply { isAccessible = true }
            val original = dir.get(ImageFetch) as File
            val oldFile = File(original, version.entry.fileName)
            val oldBytes = oldFile.readBytes()
            try {
                // A regular file cannot be a cache directory. The old disk copy survives the failed write.
                dir.set(ImageFetch, oldFile)
                assertEquals(375, requireNotNull(Images.load(url, 480, force = true)).width)
            } finally {
                dir.set(ImageFetch, original)
            }
            assertTrue(oldFile.readBytes().contentEquals(oldBytes))
            bytesCache().remove(version.key)
            val current = if (rebuild) {
                Images.clearCache()
                // Simulate collection of just this weak entry without relying on GC timing.
                val entries = ImageFetch::class.java.getDeclaredField("entries").apply { isAccessible = true }
                    .get(ImageFetch) as MutableMap<*, *>
                synchronized(entries) { entries.remove(version.key) }
                ImageFetch.version(url).also { assertNotSame(version.entry, it.entry) }
            } else {
                assertEquals(375, requireNotNull(Images.cached(url, 480)).width)
                version
            }
            assertNull(ImageFetch.cachedSource(current))
            for (size in listOf(300, 900, 480)) {
                val expected = requireNotNull(Images.decode(blue, size))
                val loaded = requireNotNull(Images.load(url, size))
                assertTrue("size=$size", expected.asAndroidBitmap().sameAs(loaded.asAndroidBitmap()))
            }
            assertEquals(3, calls.get())
            bytesCache().remove(version.key)
            assertTrue(requireNotNull(ImageFetch.cached(current)).bytes.contentEquals(blue))
        }
    }

    @Test fun diskRereadJoinsTheSamePixelDecode() = sharedDecode(reread = true)

    @Test fun cancelledWaiterNeverDecodesOrPublishesAfterFailure() = sharedDecode(cancelWaiter = true)

    @Test fun cancellingFirstReaderDoesNotRestartSurvivingDecode() = sharedDecode(cancelFirst = true)

    @Test fun sameSizeReaderKeepsTheOriginalDecodeAlive() = sharedDecode(cancelFirst = true, sameSize = true)

    private fun sharedDecode(
        reread: Boolean = false, cancelWaiter: Boolean = false, cancelFirst: Boolean = false, sameSize: Boolean = false,
    ) = runBlocking {
        val bytes = jpeg(Color.RED)
        val started = CountDownLatch(1)
        val resume = CountDownLatch(1)
        val decodes = AtomicInteger()
        LoopbackApi.media { LoopbackApi.Response(200, "image/jpeg", bytes) }.use { server ->
            val url = "${server.base}/${UUID.randomUUID()}.jpg"
            val version = ImageFetch.version(url)
            if (sameSize) assertNotNull(withContext(Dispatchers.IO) { ImageFetch.fetchResilient(url) })
            val first = async(Dispatchers.IO) {
                Images.load(version, 480, request = if (cancelWaiter) Images.ImageRequest.FirstRow else null) { data, size, fit ->
                    decodes.incrementAndGet()
                    started.countDown()
                    check(resume.await(15, TimeUnit.SECONDS))
                    if (cancelWaiter) null else Images.decode(data, size, fit)
                }?.bitmap
            }
            try {
                assertTrue(started.await(5, TimeUnit.SECONDS))
                val initial = requireNotNull(ImageFetch.cached(version))
                if (reread) bytesCache().remove(version.key)
                val secondSize = if (sameSize) 480 else 500
                val second = async(start = CoroutineStart.UNDISPATCHED) {
                    Images.load(version, secondSize) { data, size, fit ->
                        decodes.incrementAndGet()
                        Images.decode(data, size, fit)
                    }?.bitmap
                }
                // Identical sizes joined the outer request before the first suspension.
                if (!sameSize) withTimeout(5000) {
                    while (Images.pendingJpegReaders(version) != 2) delay(5)
                }
                if (reread) assertNotSame(initial, ImageFetch.cached(version))
                if (cancelWaiter) withTimeout(2000) { second.cancelAndJoin() }
                if (cancelFirst) withTimeout(2000) { first.cancelAndJoin() }
                // 另一位读者仍在等待。同一份采样的引用应当在取消返回时就已归还。
                if (cancelWaiter || cancelFirst) assertEquals(1, Images.pendingJpegReaders(version))
                resume.countDown()
                if (cancelWaiter) {
                    assertNull(first.await())
                    assertNull(Images.cached(url, 500))
                } else {
                    val result = requireNotNull(second.await())
                    if (!cancelFirst) assertSame(result, first.await())
                    assertSame(result, Images.cached(url, secondSize))
                }
                assertEquals(1, decodes.get())
                assertEquals(1, server.requests.size)
                assertEquals(0, Images.pendingJpegReaders(version))
            } finally {
                resume.countDown()
            }
        }
    }

    @Test fun finalReaderCancelsTheDecoderWithoutPublishing() = runBlocking {
        val bytes = jpeg(Color.RED)
        val started = CountDownLatch(1)
        val stopped = CountDownLatch(1)
        val resume = CountDownLatch(1)
        LoopbackApi.media { LoopbackApi.Response(200, "image/jpeg", bytes) }.use { server ->
            val url = "${server.base}/${UUID.randomUUID()}.jpg"
            val version = ImageFetch.version(url)
            val reader = async(Dispatchers.IO) {
                Images.load(version, 480) { data, size, fit ->
                    started.countDown()
                    try {
                        check(resume.await(15, TimeUnit.SECONDS))
                        Images.decode(data, size, fit)
                    } finally {
                        stopped.countDown()
                    }
                }
            }
            try {
                assertTrue(started.await(5, TimeUnit.SECONDS))
                withTimeout(2000) { reader.cancelAndJoin() }
                assertTrue(stopped.await(2, TimeUnit.SECONDS))
                assertEquals(0, Images.pendingJpegReaders(version))
                assertNull(Images.cached(url, 480))
            } finally {
                resume.countDown()
            }
        }
    }

    @Test fun cancellingNetworkSvgInterruptsDecoderAndReturnsPermits() = runBlocking {
        val svg = """<svg xmlns="http://www.w3.org/2000/svg" width="16" height="16"></svg>""".toByteArray()
        val started = CountDownLatch(1)
        val interrupted = CountDownLatch(1)
        val release = CountDownLatch(1)
        LoopbackApi.media { LoopbackApi.Response(200, "image/svg+xml", svg) }.use { server ->
            val url = "${server.base}/${UUID.randomUUID()}.svg"
            val version = ImageFetch.version(url)
            val host = Images::class.java.getDeclaredMethod("hostPermit", String::class.java).apply { isAccessible = true }
            val global = Images::class.java.getDeclaredField("globalLoads").apply { isAccessible = true }
            val request = Images.ImageRequest.Cover
            val budgets = listOf(request.permits, host.invoke(Images, url) as Semaphore, global.get(Images) as Semaphore)
            fun counts() = budgets.map { it.availablePermits }
            val original = counts()
            val reader = async(Dispatchers.IO) {
                Images.load(version, 128, request = request) { data, size, fit ->
                    started.countDown()
                    try {
                        check(release.await(15, TimeUnit.SECONDS))
                        Images.decode(data, size, fit)
                    } catch (e: InterruptedException) {
                        interrupted.countDown()
                        throw e
                    }
                }
            }
            try {
                assertTrue(started.await(5, TimeUnit.SECONDS))
                assertEquals(original.map { it - 1 }, counts())
                reader.cancel()
                assertTrue(interrupted.await(300, TimeUnit.MILLISECONDS))
                withTimeout(2000) {
                    reader.join()
                    while (counts() != original) delay(5)
                }
                assertNull(Images.cached(url, 128))
                assertEquals(1, server.requests.size)
            } finally {
                release.countDown()
            }
        }
    }

    @Test fun longUrlUsesOneCompactSizeIndexForATinyJpeg() = runBlocking {
        val tiny = jpeg(Color.BLUE, 16, 16)
        LoopbackApi.media { LoopbackApi.Response(200, "image/jpeg", tiny) }.use { server ->
            val url = "${server.base}/${UUID.randomUUID()}/${"x".repeat(370)}.jpg"
            val version = ImageFetch.version(url)
            val first = requireNotNull(Images.load(url, 64))
            for (size in 65..2048) assertSame(first, Images.load(url, size))
            bytesCache().remove(version.key)
            removeDiskCopy(version)
            for (size in 64..2048) assertSame(first, Images.cached(url, size))
            val index = Images::class.java.getDeclaredField("jpegByUrl").apply { isAccessible = true }.get(Images) as Map<*, *>
            val entry = (index[version.key] as List<*>).single()!!
            val sizes = entry.javaClass.getDeclaredField("sizes").apply { isAccessible = true }.get(entry) as java.util.BitSet
            assertEquals(1984, sizes.cardinality())
            assertTrue(sizes.toByteArray().size <= 257)
            Images.clearCache()
            assertFalse(index.containsKey(version.key))
            assertEquals(1, server.requests.size)
        }
    }

    private fun jpeg(color: Int, width: Int = 1920, height: Int = 1080): ByteArray {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        return try {
            bitmap.eraseColor(color)
            ByteArrayOutputStream().use {
                check(bitmap.compress(Bitmap.CompressFormat.JPEG, 88, it))
                it.toByteArray()
            }
        } finally {
            bitmap.recycle()
        }
    }

    private fun pixel(bitmap: ImageBitmap?): Int {
        assertNotNull(bitmap)
        return requireNotNull(bitmap).asAndroidBitmap().getPixel(0, 0)
    }

    private fun png(color: Int): ByteArray {
        val bitmap = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
        return try {
            bitmap.eraseColor(color)
            ByteArrayOutputStream().use {
                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
                it.toByteArray()
            }
        } finally {
            bitmap.recycle()
        }
    }
}
