package com.mobilegh.ui.components

import android.content.ContentResolver
import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import com.mobilegh.data.CommentAttachments
import com.mobilegh.data.Session
import com.mobilegh.data.WebSessionMissing
import com.mobilegh.nav.Entry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume
import com.mobilegh.i18n.tr
import com.mobilegh.i18n.trf
import com.mobilegh.nav.LocalEntry
import com.mobilegh.nav.act

/**
 * 评论附件的选择与上传：从系统原生选择器一次选择多张图片或多段视频，先在光标处插入
 * GitHub 网页版同款的上传占位符（`<!-- Uploading "..."... -->`），让用户继续输入不受打断；
 * 每个文件上传完成后按占位符原地替换为最终 Markdown 地址，并保持光标位置稳定。
 */
data class UploadedAttachment(
    val url: String,
    val fileName: String,
    val isVideo: Boolean,
    val localUri: String? = null,
)

class CommentAttachmentState(
    val uploading: String?,
    val items: List<UploadedAttachment>,
    val pick: () -> Unit,
    val remove: (UploadedAttachment) -> Unit,
)

@Composable
fun rememberCommentAttachments(
    repoId: Long?,
    onUploadingChange: (Boolean) -> Unit = {},
    onTransformText: (((TextFieldValue) -> TextFieldValue) -> Unit)? = null,
    onUploaded: ((url: String, fileName: String) -> Unit)? = null,
): CommentAttachmentState {
    val ctx = rememberCtx()
    val entry = LocalEntry.current
    var uploading by remember { mutableStateOf<String?>(null) }
    var items by remember { mutableStateOf<List<UploadedAttachment>>(emptyList()) }
    val latestTransform by rememberUpdatedState(onTransformText)
    val latestUploaded by rememberUpdatedState(onUploaded)

    fun start(uris: List<Uri>) {
        val uniqueUris = uris.distinct()
        if (uniqueUris.isEmpty()) return
        if (uploading != null) return
        val resolver = ctx.contentResolver
        uploading = tr("读取附件…")
        onUploadingChange(true)
        entry.act({ ctx.toast(trf("附件上传失败：{0}", it)) }) {
            val pendingPlaceholders = LinkedHashMap<Uri, String>()
            try {
                require(repoId != null && repoId > 0) { tr("无法确定所属仓库，请稍后重试") }
                val transform = latestTransform
                if (transform != null) {
                    val names = withContext(Dispatchers.IO) {
                        uniqueUris.map { uri -> queryDisplayName(resolver, uri) }
                    }
                    val placeholders = buildUploadPlaceholders(names)
                    uniqueUris.forEachIndexed { idx, uri -> pendingPlaceholders[uri] = placeholders[idx] }
                    transform { cur -> insertUploadPlaceholders(cur, placeholders) }
                }
                var inserted = 0
                var failedCount = 0
                var firstFailure: String? = null
                val total = uniqueUris.size
                for ((idx, uri) in uniqueUris.withIndex()) {
                    val placeholder = pendingPlaceholders[uri]
                    try {
                        val (name, bytes) = withContext(Dispatchers.IO) { readSelection(resolver, uri) }
                        require(CommentAttachments.isAllowed(name)) { tr("只支持图片和视频附件") }
                        uploading = if (total > 1) "$name (${idx + 1}/$total)" else name
                        val url = entry.uploadWithLogin { webOnly ->
                            CommentAttachments.upload(repoId, name, bytes, webOnly)
                        }
                        if (url == null) {
                            // 用户关闭登录框取消后续上传，清掉所有尚未完成的占位符
                            break
                        }
                        val isVideo = CommentAttachments.VIDEO_EXT.contains(name.substringAfterLast('.', "").lowercase())
                        val uploadedItem = UploadedAttachment(url, name, isVideo, uri.toString())
                        items = items.filterNot { it.url == url } + uploadedItem
                        val snippet = attachmentMarkdown(url, name)
                        if (transform != null && placeholder != null) {
                            pendingPlaceholders.remove(uri)
                            var replaced = false
                            transform { cur ->
                                if (placeholder in cur.text) replaced = true
                                replaceUploadPlaceholder(cur, placeholder, snippet)
                            }
                            if (replaced) inserted++
                        } else {
                            latestUploaded?.invoke(url, name)
                            inserted++
                        }
                    } catch (c: CancellationException) {
                        throw c
                    } catch (e: Throwable) {
                        if (transform != null && placeholder != null) {
                            pendingPlaceholders.remove(uri)
                            transform { cur -> replaceUploadPlaceholder(cur, placeholder, null) }
                        }
                        failedCount++
                        if (firstFailure == null) firstFailure = e.message ?: tr("上传失败")
                        if (total == 1) throw e
                    }
                }
                when {
                    inserted > 0 && failedCount == 0 -> ctx.toast(trf("已插入 {0} 个附件", inserted))
                    inserted > 0 && failedCount > 0 -> ctx.toast(trf("已插入 {0} 个附件，另有 {1} 个失败：{2}", inserted, failedCount, firstFailure.orEmpty()))
                    failedCount > 0 -> ctx.toast(trf("附件上传失败：{0}", firstFailure.orEmpty()))
                }
            } finally {
                val transform = latestTransform
                if (transform != null && pendingPlaceholders.isNotEmpty()) {
                    val remaining = pendingPlaceholders.values.toList()
                    pendingPlaceholders.clear()
                    transform { cur ->
                        remaining.fold(cur) { acc, ph -> replaceUploadPlaceholder(acc, ph, null) }
                    }
                }
                uploading = null
                onUploadingChange(false)
            }
        }
    }

    val openPicker = rememberNativePickMultipleVisualMedia { uris ->
        if (uris.isNotEmpty()) start(uris)
    }
    val removeItem: (UploadedAttachment) -> Unit = { target ->
        items = items.filterNot { it.url == target.url }
    }
    return remember(uploading, items) { CommentAttachmentState(uploading, items, openPicker, removeItem) }
}

/** 只允许原页面、原账号续传一次。用户关闭登录框时不再发送文件。 */
internal suspend fun Entry.uploadWithLogin(
    loginPrompt: suspend () -> Boolean = {
        if (GitHubWebLogin.url != null) throw WebSessionMissing()
        suspendCancellableCoroutine { continuation ->
            GitHubWebLogin.verify(
                onDismiss = { if (continuation.isActive) continuation.resume(false) },
                done = { if (continuation.isActive) continuation.resume(true) },
            )
        }
    },
    upload: suspend (webOnly: Boolean) -> String,
): String? {
    fun checkAccount() {
        if (generation != Session.generation || login != Session.login) throw CancellationException("Account changed")
    }
    checkAccount()
    val url = try {
        upload(false)
    } catch (_: WebSessionMissing) {
        checkAccount()
        if (!loginPrompt()) return null
        checkAccount()
        upload(true)
    }
    checkAccount()
    return url
}

private fun queryDisplayName(resolver: ContentResolver, uri: Uri): String {
    var name: String? = null
    runCatching {
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) name = c.getString(idx)
            }
        }
    }
    return name?.takeIf { it.isNotBlank() }
        ?: uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
        ?: "attachment"
}

/** 文档提供方可能只允许打开一次。校验、Token 上传与网页登录续传共用同一份有上限的内容。 */
private fun readSelection(resolver: ContentResolver, uri: Uri): Pair<String, ByteArray> {
    var name: String? = null
    var size = 0L
    resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
        if (c.moveToFirst()) {
            val nameIndex = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            val sizeIndex = c.getColumnIndex(OpenableColumns.SIZE)
            if (nameIndex >= 0) name = c.getString(nameIndex)
            if (sizeIndex >= 0 && !c.isNull(sizeIndex)) size = c.getLong(sizeIndex)
        }
    }
    require(size <= CommentAttachments.MAX_SIZE) { tr("附件不能超过 10 MB") }
    val fileName = name?.takeIf { it.isNotBlank() } ?: uri.lastPathSegment.orEmpty()
    val bytes = resolver.openInputStream(uri)?.use(CommentAttachments::readAttachment)
        ?: error(tr("无法读取所选文件"))
    return CommentAttachments.normalizedName(fileName, resolver.getType(uri), bytes) to bytes
}

/** 生成与 GitHub 网页版一致的上传占位符；同批次出现同名文件时自动附加序号以精确定位替换。 */
internal fun buildUploadPlaceholders(fileNames: List<String>): List<String> {
    val counts = HashMap<String, Int>()
    return fileNames.map { raw ->
        val safe = raw.replace("\"", "").replace("-->", "").replace('\n', ' ').trim().ifBlank { "attachment" }
        val seen = (counts[safe] ?: 0) + 1
        counts[safe] = seen
        if (seen == 1) """<!-- Uploading "$safe"... -->"""
        else """<!-- Uploading "$safe" ($seen)... -->"""
    }
}

private val BARE_USER_ATTACHMENT_URL = Regex("""^https://github\.com/user-attachments/assets/[A-Za-z0-9-]+$""")

/** 在当前光标处一次性插入整批上传占位符，光标停在占位符之后的空行，避免紧跟正文破坏 GitHub 视频渲染。 */
internal fun insertUploadPlaceholders(value: TextFieldValue, placeholders: List<String>): TextFieldValue {
    if (placeholders.isEmpty()) return value
    return insertAtCursor(value, placeholders.joinToString("\n\n"), blankLines = true)
}

/**
 * 原地替换上传占位符，同时按长度差精确调整用户当前光标与选区：
 * - 用户在占位符之后继续打字时，光标保持停留在正在输入的字符位置，不会被截断或跳走；
 * - 若替换结果是裸视频附件链接，自动补足前后空行使其独占段落，与 GitHub 网页版视频渲染规则一致；
 * - 若用户在上传期间手动删掉了该占位符，则尊重用户意图，不再强行插回；
 * - [replacement] 为 null 表示上传失败或取消，移除该占位符及其独占空行。
 */
internal fun replaceUploadPlaceholder(
    value: TextFieldValue,
    placeholder: String,
    replacement: String?,
): TextFieldValue {
    val text = value.text
    val start = text.indexOf(placeholder)
    if (start < 0) return value
    var replaceStart = start
    var replaceEnd = start + placeholder.length
    val actualReplacement: String
    if (replacement != null) {
        if (BARE_USER_ATTACHMENT_URL.matches(replacement.trim())) {
            val needLeadingBlank = replaceStart > 0 && !text.substring(0, replaceStart).endsWith("\n\n") &&
                text.substring(0, replaceStart).any { !it.isWhitespace() }
            val leading = when {
                !needLeadingBlank -> ""
                text[replaceStart - 1] == '\n' -> "\n"
                else -> "\n\n"
            }
            val after = text.substring(replaceEnd)
            val needTrailingBlank = after.any { !it.isWhitespace() } && !after.startsWith("\n\n")
            val trailing = when {
                !needTrailingBlank -> ""
                after.startsWith("\n") -> "\n"
                else -> "\n\n"
            }
            actualReplacement = leading + replacement + trailing
        } else {
            actualReplacement = replacement
        }
    } else {
        // 移除失败/取消的占位符时顺带清理它独占的那一行换行，不留下多余空行
        val startsLine = replaceStart == 0 || text[replaceStart - 1] == '\n'
        val endsLine = replaceEnd == text.length || text[replaceEnd] == '\n'
        if (startsLine && replaceEnd < text.length && text[replaceEnd] == '\n') {
            replaceEnd += 1
        } else if (endsLine && replaceStart > 0 && text[replaceStart - 1] == '\n') {
            replaceStart -= 1
        }
        actualReplacement = ""
    }
    val updated = buildString(text.length - (replaceEnd - replaceStart) + actualReplacement.length) {
        append(text, 0, replaceStart)
        append(actualReplacement)
        append(text, replaceEnd, text.length)
    }
    val delta = actualReplacement.length - (replaceEnd - replaceStart)
    fun shift(pos: Int): Int = when {
        pos <= replaceStart -> pos
        pos >= replaceEnd -> (pos + delta).coerceIn(0, updated.length)
        else -> (replaceStart + actualReplacement.length).coerceIn(0, updated.length)
    }
    val newSelection = TextRange(shift(value.selection.start), shift(value.selection.end))
    return value.copy(text = updated, selection = newSelection)
}

/** 附件插入正文的 Markdown：图片用图语法，视频用裸链接（GitHub 会渲染成视频播放器） */
fun attachmentMarkdown(url: String, fileName: String): String =
    if (CommentAttachments.VIDEO_EXT.contains(fileName.substringAfterLast('.', "").lowercase())) url
    else "![${fileName}](${url})"

/**
 * 在光标处插入一段内容；视频链接或上传占位符（[blankLines] = true）前后保留空行，
 * 防止紧贴文字导致 GitHub 把视频附件退化成普通链接。
 */
fun insertAtCursor(value: TextFieldValue, snippet: String, blankLines: Boolean = BARE_USER_ATTACHMENT_URL.matches(snippet.trim())): TextFieldValue {
    val at = value.selection.min.coerceIn(0, value.text.length)
    val before = value.text.substring(0, at)
    val after = value.text.substring(at)
    val prefix = if (blankLines) {
        when {
            before.isEmpty() || before.endsWith("\n\n") -> ""
            before.endsWith("\n") -> "\n"
            else -> "\n\n"
        }
    } else {
        if (at == 0 || before.endsWith("\n")) "" else "\n"
    }
    val suffix = if (blankLines) {
        when {
            after.startsWith("\n\n") -> ""
            after.startsWith("\n") -> "\n"
            else -> "\n\n"
        }
    } else "\n"
    val inserted = prefix + snippet + suffix
    return TextFieldValue(before + inserted + after, TextRange(at + inserted.length))
}

private val MD_IMAGE_REGEX = Regex("""!\[([^\]]*)]\((https://[^)\s]+)\)""")
private val ASSET_URL_REGEX = Regex("""https://github\.com/user-attachments/assets/[A-Za-z0-9-]+""")

/**
 * 从当前编辑框正文汇总附件预览列表，并复用 [uploaded] 中的本地缩略图与文件名信息。
 * 仅保留正文里仍然存在的附件链接：用户手动删掉文本中的附件链接后，下方预览条立即同步消失。
 */
fun parseEditorAttachments(text: String, uploaded: List<UploadedAttachment>): List<UploadedAttachment> {
    if (text.isBlank()) return emptyList()
    val byUrl = uploaded.associateBy { it.url }
    val ordered = mutableListOf<UploadedAttachment>()
    val seen = HashSet<String>()
    for (match in MD_IMAGE_REGEX.findAll(text)) {
        val alt = match.groupValues[1].ifBlank { tr("图片附件") }
        val url = match.groupValues[2]
        if (seen.add(url)) ordered += byUrl[url] ?: UploadedAttachment(url, alt, isVideo = false)
    }
    for (match in ASSET_URL_REGEX.findAll(text)) {
        val url = match.value
        if (seen.add(url)) ordered += byUrl[url] ?: UploadedAttachment(url, tr("视频/媒体附件"), isVideo = true)
    }
    for (item in uploaded) {
        if (item.url in text && seen.add(item.url)) ordered += item
    }
    return ordered
}

/** 从编辑器文本中移除指定附件对应的 Markdown 图片语法或裸链接 */
fun removeAttachmentSnippet(value: TextFieldValue, attachment: UploadedAttachment): TextFieldValue {
    val escaped = Regex.escape(attachment.url)
    val updated = value.text
        .replace(Regex("""\n?!\[[^\]]*]\($escaped\)\n?"""), "\n")
        .replace(Regex("""\n?$escaped\n?"""), "\n")
        .trim('\n')
    val cursor = value.selection.min.coerceIn(0, updated.length)
    return TextFieldValue(updated, TextRange(cursor))
}
