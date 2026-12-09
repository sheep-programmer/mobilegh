package com.mobilegh.data

import android.content.ContentResolver
import android.net.Uri
import android.os.StrictMode
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.net.InetAddress
import java.net.Proxy
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.Request
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DownloadFlowTest {
    @Test fun pauseKeepsProgressAndResumeCompletesWithFullContent() {
        runBlocking {
            val instrumentation = InstrumentationRegistry.getInstrumentation()
            val ctx = instrumentation.targetContext
            val payload = ByteArray(8 * 1024 * 1024) { index -> ((index * 31 + index / 251) and 0xff).toByte() }
            val certificate = HeldCertificate.Builder()
                .addSubjectAlternativeName("127.0.0.1")
                .addSubjectAlternativeName("localhost")
                .build()
            val serverTls = HandshakeCertificates.Builder().heldCertificate(certificate).build()
            val clientTls = HandshakeCertificates.Builder().addTrustedCertificate(certificate.certificate).build()
            val client = Downloads.transferHttp.newBuilder().proxy(Proxy.NO_PROXY)
                .sslSocketFactory(clientTls.sslSocketFactory(), clientTls.trustManager)
                .build()
            val fixture = DownloadResponses(payload)
            MockWebServer().use { server ->
                server.useHttps(serverTls.sslSocketFactory())
                server.dispatcher = fixture
                server.start(InetAddress.getByName("127.0.0.1"), 0)
                val url = server.url("/big.bin").toString()
                fun task() = Downloads.tasks.firstOrNull { it.url == url }
                val previousClient = Downloads.transferHttpOverride
                val previousThreads = Downloads.threads
                val previousWifiOnly = Downloads.wifiOnly
                try {
                    instrumentation.runOnMainSync {
                        Downloads.transferHttpOverride = client
                        Downloads.changeThreads(2)
                        Downloads.changeWifiOnly(false)
                        Downloads.start(url, "flow-test.bin", isPrivate = false)
                    }
                    withTimeout(30_000) {
                        while ((task()?.downloaded ?: 0L) < 2_000_000L) {
                            assertTransferHasNotFailed(task())
                            delay(100)
                        }
                    }

                    // Keep a TLS socket idle so pausing exercises socket shutdown in the real pool.
                    client.newCall(Request.Builder().url(server.url("/keepalive")).build()).execute().use {
                        assertEquals(200, it.code)
                        it.body.bytes()
                    }
                    assertTrue("The download pool must contain an idle TLS connection", client.connectionPool.idleConnectionCount() > 0)
                    var pauseResult: Result<Unit>? = null
                    instrumentation.runOnMainSync {
                        val oldPolicy = StrictMode.getThreadPolicy()
                        StrictMode.setThreadPolicy(StrictMode.ThreadPolicy.Builder(oldPolicy).detectNetwork().penaltyDeathOnNetwork().build())
                        try {
                            pauseResult = runCatching {
                                val running = checkNotNull(task())
                                assertEquals(DownloadState.Running, running.state)
                                Downloads.togglePause(running)
                            }
                        } finally {
                            StrictMode.setThreadPolicy(oldPolicy)
                        }
                    }
                    checkNotNull(pauseResult).getOrThrow()
                    withTimeout(20_000) { while (task()?.state != DownloadState.Waiting) delay(100) }
                    assertTrue(task()!!.paused)
                    val pausedAt = task()!!.downloaded
                    delay(2_000)
                    assertEquals("暂停期间进度不应增长", pausedAt, task()!!.downloaded)

                    fixture.resuming.set(true)
                    instrumentation.runOnMainSync { Downloads.togglePause(task()!!) }
                    withTimeout(30_000) {
                        while (task()?.state != DownloadState.Complete) {
                            assertTransferHasNotFailed(task())
                            delay(100)
                        }
                    }
                    val pieceSize = SegmentPlan.pieceSize(payload.size.toLong(), 2)
                    assertTrue("继续下载时应从分块内的断点开始", fixture.resumedOffsets.any { it % pieceSize != 0L })
                    val done = task()!!
                    assertTrue("文件应可读取", Downloads.fileExists(done))
                    val bytes = readAll(ctx.contentResolver, done)
                    assertEquals("文件大小应与服务器一致", payload.size, bytes.size)
                    assertEquals("第一个不一致的字节位置", -1, bytes.indices.firstOrNull { bytes[it] != payload[it] } ?: -1)
                } finally {
                    task()?.takeIf { it.state == DownloadState.Complete }?.let { Downloads.deleteFile(ctx, it) }
                    instrumentation.runOnMainSync {
                        task()?.let {
                            if (it.active) Downloads.cancel(it)
                            Downloads.forget(ctx, it)
                        }
                        Downloads.transferHttpOverride = previousClient
                        Downloads.changeThreads(previousThreads)
                        Downloads.changeWifiOnly(previousWifiOnly)
                    }
                    client.connectionPool.evictAll()
                }
            }
        }
    }

    private class DownloadResponses(private val payload: ByteArray) : Dispatcher() {
        private val rangePattern = Regex("bytes=(\\d+)-(\\d*)")
        val resuming = AtomicBoolean(false)
        val resumedOffsets = ConcurrentLinkedQueue<Int>()

        override fun dispatch(request: RecordedRequest): MockResponse {
            if (request.target == "/keepalive") return MockResponse()
            if (request.target != "/big.bin") return MockResponse.Builder().code(404).build()
            val range = request.headers["Range"]
            val match = range?.let(rangePattern::matchEntire)
            val start = match?.groupValues?.get(1)?.toIntOrNull() ?: 0
            val end = match?.groupValues?.get(2)?.toIntOrNull()?.coerceAtMost(payload.lastIndex) ?: payload.lastIndex
            if ((range != null && match == null) || start !in 0..end) {
                return MockResponse.Builder().code(416).addHeader("Content-Range", "bytes */${payload.size}").build()
            }
            val response = MockResponse.Builder()
                .addHeader("Accept-Ranges", "bytes")
                .addHeader("Content-Type", "application/octet-stream")
                .body(Buffer().write(payload, start, end - start + 1))
            if (range != null) response.code(206).addHeader("Content-Range", "bytes $start-$end/${payload.size}")
            if (resuming.get()) resumedOffsets += start
            else response.throttleBody(16 * 1024L, 70, TimeUnit.MILLISECONDS)
            return response.build()
        }
    }

    private fun assertTransferHasNotFailed(task: DownloadTask?) {
        assertTrue("下载失败：${task?.message}", task?.state != DownloadState.Failed)
    }

    private fun readAll(resolver: ContentResolver, task: DownloadTask): ByteArray {
        val stream = task.contentUri?.let { resolver.openInputStream(Uri.parse(it)) }
            ?: task.filePath?.let { File(it).inputStream() }
            ?: error("没有可读取的文件")
        return stream.use { it.readBytes() }
    }
}
