package com.mobilegh.data

import com.mobilegh.i18n.tr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.InputStream

/**
 * Issue / PR 评论的图片与视频附件（GitHub 网页版同款能力）。
 *
 * 优先走 GitHub 的 Token 附件接口。当前 Token 不具备上传资格时，如果已有网页会话，
 * 再回退到网页附件接口。服务器按**文件内容**校验类型，这里也先按扩展名做本地预判。
 */
object CommentAttachments {
    /** 上传前在本地预判的允许类型；服务器仍会做最终校验（magic bytes） */
    val IMAGE_EXT = setOf("png", "jpg", "jpeg", "gif", "webp")
    internal val VIDEO_EXT = setOf("mp4", "mov", "webm")

    /** 单个附件上限（网页端同款 10 MB） */
    const val MAX_SIZE = 10L * 1024 * 1024

    fun isAllowed(fileName: String): Boolean {
        val ext = fileName.substringAfterLast('.', "").lowercase()
        return ext in IMAGE_EXT || ext in VIDEO_EXT
    }

    fun mimeOf(fileName: String): String = when (fileName.substringAfterLast('.', "").lowercase()) {
        "png" -> "image/png"
        "jpg", "jpeg" -> "image/jpeg"
        "gif" -> "image/gif"
        "webp" -> "image/webp"
        "mp4" -> "video/mp4"
        "mov" -> "video/quicktime"
        "webm" -> "video/webm"
        else -> "application/octet-stream"
    }

    internal fun normalizedName(raw: String, declaredMime: String?, bytes: ByteArray? = null): String {
        val mime = ImageContent.mimeOf("", bytes) ?: declaredMime
        val name = raw.substringAfterLast('/').substringAfterLast('\\')
            .replace(Regex("""[\p{Cntrl}\[\]]"""), "_").trim().ifEmpty { "attachment" }
        val ext = (IMAGE_EXT + VIDEO_EXT).firstOrNull { mimeOf("a.$it") == mime } ?: return name
        if (mimeOf(name) == mime) return name
        return name.substringBeforeLast('.').ifBlank { "attachment" } + ".$ext"
    }

    internal fun readAttachment(input: InputStream): ByteArray {
        val bytes = ImageContent.readLimited(input, MAX_SIZE.toInt()) ?: error(tr("附件不能超过 10 MB"))
        require(bytes.isNotEmpty()) { tr("附件为空或大小未知，请重新选择文件") }
        return bytes
    }

    internal suspend fun upload(repoId: Long, fileName: String, bytes: ByteArray, webOnly: Boolean): String =
        send(repoId, fileName, bytes.size.toLong(), webOnly, bytes) { bytes.inputStream() }

    /** 已暂存的分享文件可重复打开，直接流式上传。 */
    suspend fun upload(
        repoId: Long, fileName: String, size: Long, webOnly: Boolean = false, open: () -> InputStream,
    ): String = if (size > 0L) send(repoId, fileName, size, webOnly, null, open) else {
        val bytes = withContext(Dispatchers.IO) { open().use(::readAttachment) }
        upload(repoId, fileName, bytes, webOnly)
    }

    /** Token 被拒绝时仅回退到同一账号的网页会话。登录后可直接续传。 */
    private suspend fun send(
        repoId: Long, fileName: String, size: Long, webOnly: Boolean, buffered: ByteArray?, open: () -> InputStream,
    ): String {
        require(repoId > 0) { tr("无法确定所属仓库，请稍后重试") }
        require(isAllowed(fileName)) { tr("GitHub 只支持上传图片和视频附件") }
        require(size in 1..MAX_SIZE) { tr("附件不能超过 10 MB") }
        val mime = mimeOf(fileName)
        val token = Session.token
        val generation = Session.generation
        if (!webOnly && token != null && Net.loginBase == Net.DEFAULT_LOGIN_BASE) {
            try {
                return TokenAttachmentUploader(Api.http, token = { token }).upload(repoId, fileName, mime, size, open)
            } catch (_: TokenAttachmentRejected) {
                // 仅鉴权拒绝可切换到网页上传，网络超时或存储失败不能自动重试。
            }
        }
        val cookie = runCatching { android.webkit.CookieManager.getInstance().getCookie("https://github.com") }.getOrNull()
        if (generation != Session.generation || !WebAttachmentUploader.hasSession(cookie)) throw WebSessionMissing()
        val bytes = buffered ?: withContext(Dispatchers.IO) { open().use(::readAttachment) }
        if (generation != Session.generation) throw kotlinx.coroutines.CancellationException("Account changed")
        return WebAttachmentUploader.forSession(cookie).upload(repoId, fileName, mime, bytes)
    }
}
