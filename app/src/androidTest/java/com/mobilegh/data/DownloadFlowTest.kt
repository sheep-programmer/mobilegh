package com.mobilegh.data

import android.content.ContentResolver
import android.content.ContentValues
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.StrictMode
import android.provider.MediaStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.net.InetAddress
import java.net.Proxy
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockResponseBody
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.Request
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import okio.Buffer
import okio.BufferedSink
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DownloadFlowTest {
    @Test fun deletingAndDownloadingANumberedCopyKeepsBothFilesAndTheirIdentities() = runBlocking {
        assumeTrue(Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val resolver = context.contentResolver
        val stem = "Snap2Excel-PP-win64-${System.nanoTime()}"
        val filename = "$stem.zip"
        val previousWifiOnly = Downloads.wifiOnly
        MockWebServer().use { server ->
            server.start(InetAddress.getByName("127.0.0.1"), 0)
            val url = "http://127.0.0.1:${server.port}/$filename"
            suspend fun download(body: String, retry: DownloadTask? = null): DownloadTask {
                server.enqueue(MockResponse.Builder().body(body).build())
                val key = withContext(Dispatchers.Main) {
                    if (retry == null) Downloads.start(url, filename, false, "application/zip") else Downloads.retry(retry)
                    Downloads.tasks.first { it.url == url && it.active }.key
                }
                return withTimeout(15_000) {
                    var task = Downloads.tasks.first { it.key == key }
                    while (task.active) {
                        delay(50)
                        task = Downloads.tasks.first { it.key == key }
                    }
                    assertEquals(task.message, DownloadState.Complete, task.state)
                    val uri = Uri.parse(checkNotNull(task.contentUri))
                    resolver.query(uri, arrayOf(MediaStore.Downloads.DISPLAY_NAME, MediaStore.Downloads.IS_PENDING), null, null, null)!!.use { cursor ->
                        assertTrue(cursor.moveToFirst())
                        assertEquals(task.filename, cursor.getString(0))
                        assertEquals(0, cursor.getInt(1))
                    }
                    assertEquals(body, readAll(resolver, task).decodeToString())
                    task
                }
            }
            try {
                withContext(Dispatchers.Main) { Downloads.changeWifiOnly(false) }
                val original = download("original")
                val copy = download("copy")
                assertEquals(filename, original.filename)
                assertEquals("$stem (1).zip", copy.filename)
                assertTrue(withContext(Dispatchers.Main) { Downloads.deleteFile(context, copy) })
                val deleted = Downloads.tasks.first { it.key == copy.key }
                val replacement = download("replacement", deleted)
                assertEquals(copy.filename, replacement.filename)
                assertNotEquals(copy.contentUri, replacement.contentUri)
                assertEquals(1, resolver.delete(Uri.parse(replacement.contentUri), null, null))
                val reserved = checkNotNull(resolver.insert(MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, copy.filename)
                    put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                    put(MediaStore.Downloads.MIME_TYPE, "application/zip")
                }))
                try {
                    val another = download("after stale entry", replacement)
                    assertEquals("$stem (2).zip", another.filename)
                } finally {
                    resolver.delete(reserved, null, null)
                }
                val latest = download("latest")
                assertEquals(copy.filename, latest.filename)
                assertFalse(withContext(Dispatchers.Main) { Downloads.deleteFile(context, replacement) })
                assertFalse(withContext(Dispatchers.Main) { Downloads.deleteFile(context, deleted) })
                assertEquals("latest", readAll(resolver, latest).decodeToString())
                assertEquals("original", readAll(resolver, original).decodeToString())
                assertEquals(5, server.requestCount)
            } finally {
                withContext(Dispatchers.Main) {
                    Downloads.tasks.filter { it.url == url }.forEach { task ->
                        if (task.state == DownloadState.Complete && Downloads.fileExists(task)) Downloads.deleteFile(context, task)
                        Downloads.forget(context, task)
                    }
                    Downloads.changeWifiOnly(previousWifiOnly)
                }
            }
        }
    }

    @Test fun cancellingBeforeServiceStartupDoesNotLeaveAForegroundService() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val url = "http://127.0.0.1:1/cancel-now.bin"
        val previousWifiOnly = Downloads.wifiOnly
        withContext(Dispatchers.Main) {
            Downloads.changeWifiOnly(false)
            try {
                repeat(3) {
                    Downloads.start(url, "cancel-now.bin", isPrivate = false)
                    val task = Downloads.tasks.first { it.url == url }
                    try {
                        assertTrue(task.state == DownloadState.Preparing || task.state == DownloadState.Running)
                        Downloads.cancel(task)
                    } finally {
                        Downloads.forget(context, task)
                    }
                }
            } finally {
                Downloads.changeWifiOnly(previousWifiOnly)
            }
        }
        val manager = checkNotNull(context.getSystemService(android.app.ActivityManager::class.java))
        withTimeout(5_000) {
            do {
                delay(100)
            } while (manager.getRunningServices(100).any { it.service.className == "com.mobilegh.service.DownloadService" })
        }
    }

    @Test fun simultaneousStalledDownloadsChangeNodesAndKeepTheirOwnOffsets() = runBlocking {
        checkRecovery(changeRoute = false)
    }

    @Test fun disconnectedDownloadWaitsForTheNewRouteAndResumesWithoutBurningNodes() = runBlocking {
        checkRecovery(changeRoute = true)
    }

    private suspend fun checkRecovery(changeRoute: Boolean) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val previousClient = Downloads.transferHttpOverride
        val previousThreads = Downloads.threads
        val previousWifiOnly = Downloads.wifiOnly
        val payload = ByteArray(256 * 1024) { index -> (index * 13 + index / 251).toByte() }
        val offsets = ConcurrentLinkedQueue<Int>()
        val release = CountDownLatch(1)
        val paths = if (changeRoute) listOf("/network") else listOf("/first", "/second")
        MockWebServer().use { server ->
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val start = request.headers["Range"]?.substringAfter('=')?.substringBefore('-')?.toInt() ?: 0
                    offsets.add(start)
                    val response = MockResponse.Builder().code(206)
                        .addHeader("Content-Range", "bytes $start-${payload.lastIndex}/${payload.size}")
                        .body(Buffer().write(payload, start, payload.size - start))
                    if (start == 0) {
                        val prefix = if (request.target == "/second") 16384 else 8192
                        response.body(object : MockResponseBody {
                            override val contentLength = payload.size.toLong()
                            override fun writeTo(sink: BufferedSink) {
                                sink.write(payload, 0, prefix)
                                sink.flush()
                                release.await(20, TimeUnit.SECONDS)
                            }
                        })
                    }
                    return response.build()
                }
            }
            server.start(InetAddress.getByName("127.0.0.1"), 0)
            val urls = paths.map { "https://github.com/example/fixture/releases/download/v1$it" }
            val client = Downloads.transferHttp.newBuilder().proxy(Proxy.NO_PROXY).addInterceptor { chain ->
                val request = chain.request()
                val path = paths.singleOrNull { request.url.encodedPath.endsWith(it) }
                    ?: throw java.io.IOException("Unexpected fixture path")
                chain.proceed(request.newBuilder().url("http://127.0.0.1:${server.port}$path").build())
            }.build()
            fun tasks() = Downloads.tasks.filter { it.url in urls }
            suspend fun waitUntil(timeout: Long, predicate: (DownloadTask) -> Boolean) = withTimeout(timeout) {
                while (true) {
                    val snapshot = withContext(Dispatchers.Main) { tasks() }
                    snapshot.forEach(::assertTransferHasNotFailed)
                    if (snapshot.size == urls.size && snapshot.all(predicate)) break
                    delay(50)
                }
            }
            try {
                withContext(Dispatchers.Main) {
                    Downloads.transferHttpOverride = client
                    Downloads.changeThreads(2)
                    Downloads.changeWifiOnly(false)
                    val mirror = Net.enabledNodes.first { it.type == NodeType.Prefix }
                    urls.forEach { url ->
                        val targets = orderDownloadTargets(listOf(mirror), url, emptyMap(), emptySet(), mirror.id)
                        val task = DownloadTask(url = url, filename = "recovery-${url.substringAfterLast('/')}.bin",
                            targets = targets, state = DownloadState.Queued, paused = true)
                        Downloads.tasks.add(task)
                        Downloads.togglePause(task)
                    }
                }
                waitUntil(5_000) { it.downloaded > 0L }
                if (changeRoute) {
                    AppNetwork.routeChanged(available = false)
                    waitUntil(3_000) { it.waitingForSlot }
                    assertEquals(listOf(0), offsets.toList())
                    AppNetwork.routeChanged(available = true)
                }
                waitUntil(if (changeRoute) 4_000 else 9_500) { offsets.size == paths.size * 2 }
                assertEquals(if (changeRoute) listOf(0, 8192) else listOf(0, 0, 8192, 16384), offsets.sorted())
                waitUntil(15_000) { it.state == DownloadState.Complete }
                val completed = withContext(Dispatchers.Main) { tasks() }
                for (task in completed) {
                    assertEquals(if (changeRoute) 0 else 1, task.attempt)
                    assertTrue(payload.contentEquals(readAll(context.contentResolver, task)))
                }
            } finally {
                release.countDown()
                if (!AppNetwork.routeAvailable) AppNetwork.routeChanged(available = true)
                withContext(Dispatchers.Main) {
                    tasks().forEach { task ->
                        if (task.state == DownloadState.Complete) Downloads.deleteFile(context, task)
                        Downloads.forget(context, task)
                    }
                    Downloads.transferHttpOverride = previousClient
                    Downloads.changeThreads(previousThreads)
                    Downloads.changeWifiOnly(previousWifiOnly)
                }
                client.connectionPool.evictAll()
            }
        }
    }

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
