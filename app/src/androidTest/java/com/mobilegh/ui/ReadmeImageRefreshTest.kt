package com.mobilegh.ui

import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.mobilegh.data.AppNetwork
import com.mobilegh.data.ImageFetch
import com.mobilegh.ui.components.Images
import com.mobilegh.ui.components.ReadmeImageRefresh
import java.io.ByteArrayOutputStream
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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
