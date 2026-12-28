package com.mobilegh.data

import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test

class GistSourceTest {
    private val gist = Gist(id = "12345", owner = User(login = "demo"))
    private val url = "https://gist.githubusercontent.com/demo/12345/raw/${"a".repeat(40)}/file.txt"
    private val file = GistFile(filename = "file.txt", rawUrl = url, truncated = true, size = 5)
    private var requests = 0

    private fun client(bytes: ByteArray) = OkHttpClient.Builder().addInterceptor {
        requests++
        val request = it.request()
        check(request.header("Cookie") == null && request.header("Authorization") == null)
        Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
            .body(bytes.toResponseBody()).build()
    }.build()

    @Test fun usesOnlyASnapshotOfThisExactFile() {
        val http = client("hello".toByteArray())
        for (bad in listOf(url.replace("https:", "http:"), url.replace("demo", "other"),
            url.replace("12345", "12346"), url.replace("file.txt", "other.txt"),
            url.replace("gist.githubusercontent.com", "example.org"), url.replace("a".repeat(40), "HEAD"))) {
            assertThrows(IllegalArgumentException::class.java) { runBlocking { GistSource.read(gist, file.copy(rawUrl = bad), http) } }
        }
        assertEquals(0, requests)
        assertEquals("hello", runBlocking { GistSource.read(gist, file, http) })
        assertEquals(1, requests)
    }

    @Test fun rejectsPartialExcessBinaryAndInvalidUtf8Content() {
        for (bytes in listOf("hell".toByteArray(), "hello!".toByteArray(), ByteArray(5), ByteArray(5) { -1 })) {
            assertThrows(Exception::class.java) { runBlocking { GistSource.read(gist, file, client(bytes)) } }
        }
    }

    @Test fun roundTripsEmojiNewlinesAndLongLines() {
        val source = "1234567😀987654\r\nabc\nabcde\n" + "x".repeat(100_000)
        val parts = GistSource.parts(source, 8)
        assertTrue(parts.all { it.length <= 8 && !it.first().isLowSurrogate() && !it.last().isHighSurrogate() && !it.endsWith('\r') })
        assertEquals(source, parts.joinToString(""))
    }
}
