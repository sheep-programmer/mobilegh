package com.mobilegh.data

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

sealed interface TransferResult {
    /** partial file now holds the complete content */
    data object Complete : TransferResult
    /** retries exhausted or non-retryable error; partial file is kept */
    data class Failed(val message: String, val retryable: Boolean, val httpCode: Int? = null) : TransferResult
}

private const val BUFFER_SIZE = 128 * 1024
private const val PROGRESS_INTERVAL_NANOS = 150_000_000L
private val CONTENT_RANGE = Regex("""bytes\s+(\d+)-(\d+)/(\d+|\*)""", RegexOption.IGNORE_CASE)
private val UNSATISFIED_RANGE_TOTAL = Regex("""bytes\s+\*/(\d+)""")

/** 可重试的 HTTP 状态码，供重试耗尽后填充 Failed.httpCode */
private class RetryableHttpException(val code: Int) : IOException("HTTP $code")

/** 响应是否是 HTML 页面。GitHub 的文件、压缩包和 Release 资源都不是 text/html，所以它只可能是代理的错误页。 */
internal fun isHtmlResponse(response: Response): Boolean =
    response.header("Content-Type")?.trimStart()?.lowercase()?.startsWith("text/html") == true

internal fun Response.rangeTotal(offset: Long): Long {
    val range = CONTENT_RANGE.matchEntire(header("Content-Range").orEmpty().trim())?.groupValues
        ?: throw IOException("Missing Content-Range")
    val end = range[2].toLongOrNull() ?: throw IOException("Invalid Content-Range")
    val total = range[3].toLongOrNull() ?: -1L
    if (range[1].toLongOrNull() != offset || end < offset || (total >= 0 && end >= total)) {
        throw IOException("Unexpected Content-Range")
    }
    return total
}

internal suspend fun <Result> Call.useTransferResponse(read: suspend (Response) -> Result): Result = coroutineScope {
    val owner = coroutineContext.job
    val watcher = launch(start = CoroutineStart.UNDISPATCHED) {
        try {
            awaitCancellation()
        } finally {
            if (!owner.isActive) this@useTransferResponse.cancel()
        }
    }
    try {
        await().use { read(it) }
    } finally {
        watcher.cancel()
    }
}

/** 断点续传下载：partial 文件保留已写入字节，重试与取消都从它继续 */
class ResumableTransfer(
    private val client: OkHttpClient,
    private val retryBaseMillis: Long = 1000L,
) {
    suspend fun run(
        url: String,
        headers: Map<String, String>,
        partial: File,
        maxAttempts: Int = 3,
        rejectHtml: Boolean = false,
        onProgress: (downloaded: Long, total: Long) -> Unit,
    ): TransferResult = withContext(Dispatchers.IO) {
        val progress = Progress(onProgress)
        val result = transfer(url, headers, partial, maxAttempts, progress, rejectHtml)
        progress.finish(partial.length())
        result
    }

    /**
     * 先探测总长与 Range 支持：
     * - 首次下载时直接请求第 0 块范围（bytes=0..MIN_PIECE-1），拿到 206 响应头立即复用重定向后的最终 CDN 地址，
     *   一边把第 0 块流直接落盘、一边并行拉取其余分块，省去单独一次 bytes=0-0 探测往返和后续每块的 302 跳转。
     * - 续传时仍用 bytes=0-0 探测总长并复用最终 CDN 地址，不重复下载第 0 块。
     * - 不支持分段或文件较小时直接消费探测响应或退回单连接续传。
     */
    suspend fun runParallel(
        url: String,
        headers: Map<String, String>,
        partial: File,
        onProgress: (downloaded: Long, total: Long) -> Unit,
        segments: SegmentedTransfer = SegmentedTransfer(client),
        rejectHtml: Boolean = false,
    ): TransferResult = withContext(Dispatchers.IO) {
        val hasPlan = SegmentedTransfer.hasPlan(partial)
        if (!hasPlan && (segments.maxSegments <= 1 || partial.length() > 0L)) {
            return@withContext run(url, headers, partial, rejectHtml = rejectHtml, onProgress = onProgress)
        }
        val canStreamProbe = !hasPlan
        val probeRange = if (canStreamProbe) "bytes=0-${SegmentPlan.MIN_PIECE - 1}" else "bytes=0-0"
        val probe = Request.Builder().url(url)
            .header("Accept-Encoding", "identity")
            .header("Range", probeRange)
            .apply { headers.forEach { (n, v) -> header(n, v) } }
            .build()
        val call = client.newCall(probe)
        val result = try {
            call.useTransferResponse { resp ->
                if (rejectHtml && isHtmlResponse(resp)) {
                    return@useTransferResponse TransferResult.Failed("HTML response", retryable = false)
                }
                if (resp.code != 200 && resp.code != 206) {
                    if (!hasPlan && resp.code in setOf(400, 405, 416, 501)) return@useTransferResponse null
                    val retryable = resp.code in setOf(408, 425, 429) || resp.code in 500..599
                    return@useTransferResponse TransferResult.Failed("HTTP ${resp.code}", retryable, resp.code)
                }
                val total = if (resp.code == 206) resp.rangeTotal(0L) else -1L
                if (SegmentPlan.worthSplitting(total)) {
                    val finalUrl = resp.request.url
                    val sameOrigin = finalUrl.host == probe.url.host && finalUrl.port == probe.url.port && finalUrl.scheme == probe.url.scheme
                    val resolvedHeaders = if (sameOrigin) headers else headers.filterKeys { !it.equals("Authorization", ignoreCase = true) }
                    if (!canStreamProbe) resp.close()
                    return@useTransferResponse segments.run(
                        url = url, headers = headers, partial = partial, total = total,
                        rejectHtml = rejectHtml, onProgress = onProgress,
                        resolvedUrl = finalUrl.toString(), resolvedHeaders = resolvedHeaders,
                        initialResponse = resp.takeIf { canStreamProbe }, initialCall = call.takeIf { canStreamProbe },
                    )
                }
                if (hasPlan && rejectHtml) return@useTransferResponse TransferResult.Failed("proxy ignored Range", retryable = true)
                if (resp.code == 206 && total !in 1..SegmentPlan.MIN_PIECE) return@useTransferResponse null
                val progress = Progress(onProgress)
                try {
                    consume(resp, partial, 0L, progress, rejectHtml)?.also { progress.finish(partial.length()) }
                } catch (_: IOException) {
                    currentCoroutineContext().ensureActive()
                    null
                }
            }
        } catch (error: IOException) {
            currentCoroutineContext().ensureActive()
            return@withContext TransferResult.Failed(error.message ?: "probe failed", retryable = true)
        }
        val completed = result ?: run(url, headers, partial, rejectHtml = rejectHtml, onProgress = onProgress)
        if (completed == TransferResult.Complete && hasPlan) SegmentedTransfer.cleanup(partial)
        completed
    }

    private suspend fun transfer(
        url: String,
        headers: Map<String, String>,
        partial: File,
        maxAttempts: Int,
        progress: Progress,
        rejectHtml: Boolean,
    ): TransferResult {
        var failures = 0
        while (true) {
            try {
                // null 表示需要从 0 重新请求（不计入重试次数）
                return fetch(url, headers, partial, progress, rejectHtml) ?: continue
            } catch (e: IOException) {
                // 取消会关闭连接并产生 IOException，这里统一转为 CancellationException
                currentCoroutineContext().ensureActive()
                if (++failures >= maxAttempts) {
                    return TransferResult.Failed(
                        message = e.message ?: "Transfer failed",
                        retryable = true,
                        httpCode = (e as? RetryableHttpException)?.code,
                    )
                }
                delay(retryBaseMillis shl (failures - 1))
            }
        }
    }

    private suspend fun fetch(
        url: String,
        headers: Map<String, String>,
        partial: File,
        progress: Progress,
        rejectHtml: Boolean,
    ): TransferResult? {
        val offset = partial.length()
        val request = Request.Builder()
            .url(url)
            // 避免 gzip 透明解压破坏字节偏移
            .header("Accept-Encoding", "identity")
            .apply { headers.forEach { (name, value) -> header(name, value) } }
            .apply { if (offset > 0) header("Range", "bytes=$offset-") }
            .build()
        return client.newCall(request).useTransferResponse { response ->
            consume(response, partial, offset, progress, rejectHtml)
        }
    }

    private fun consume(response: Response, partial: File, offset: Long, progress: Progress, rejectHtml: Boolean): TransferResult? {
        val code = response.code
        if (code == 416) {
            if (offset == 0L) return TransferResult.Failed("HTTP 416 without a Range request", retryable = false, httpCode = code)
            val total = UNSATISFIED_RANGE_TOTAL.find(response.header("Content-Range").orEmpty())
                ?.groupValues?.get(1)?.toLongOrNull()
            if (total == offset) {
                progress.total = offset
                return TransferResult.Complete
            }
            partial.delete()
            return null
        }
        if (code != 200 && code != 206) {
            val retryable = code == 408 || code == 425 || code == 429 || code in 500..599
            if (retryable) throw RetryableHttpException(code)
            return TransferResult.Failed("HTTP $code", retryable = false, httpCode = code)
        }

        // 经加速节点下载时，代理的错误页常以 200 返回 HTML；那不是文件内容，直接失败，交给上层换节点
        if (rejectHtml && isHtmlResponse(response)) return TransferResult.Failed("HTML response", retryable = false)

        // 经加速节点续传时，节点若忽略 Range 返回整文件（200），截断重来会把已下好的字节全部丢掉（即「又从头下」）。
        // 这里判为可重试失败，由上层换到下一个候选节点（直连 GitHub 支持 Range），已下的部分保留。
        if (rejectHtml && code == 200 && offset > 0) return TransferResult.Failed("proxy ignored Range", retryable = true)

        // 206 从 offset 追加；200 表示服务器忽略了 Range，需要截断重来（直连或私有下载的最后兜底）
        val start = if (code == 206) offset else 0L
        val total = if (code == 206) response.rangeTotal(start) else response.body.contentLength()
        progress.total = total

        var written = start
        BufferedOutputStream(FileOutputStream(partial, start > 0), BUFFER_SIZE).use { out ->
            response.body.byteStream().use { input ->
                val buffer = ByteArray(BUFFER_SIZE)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    out.write(buffer, 0, n)
                    written += n
                    if (progress.isDue()) {
                        out.flush()
                        progress.report(written)
                    }
                }
            }
        }

        // 总长已知但未写满，说明连接提前断开，交给重试逻辑续传
        val size = partial.length()
        if (total >= 0 && size != total) throw IOException("Stream ended at $size of $total bytes")
        return TransferResult.Complete
    }

    private class Progress(private val onProgress: (Long, Long) -> Unit) {
        var total = -1L
        private var lastReport = System.nanoTime() - PROGRESS_INTERVAL_NANOS

        fun isDue(): Boolean = System.nanoTime() - lastReport >= PROGRESS_INTERVAL_NANOS

        fun report(downloaded: Long) {
            lastReport = System.nanoTime()
            onProgress(downloaded, total)
        }

        fun finish(downloaded: Long) = onProgress(downloaded, total)
    }
}
