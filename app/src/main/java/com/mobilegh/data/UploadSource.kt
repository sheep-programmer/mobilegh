package com.mobilegh.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.InputStream
import com.mobilegh.i18n.tr
import com.mobilegh.i18n.trf

/**
 * 从系统文件选择器（SAF）读要上传的内容。
 *
 * 文件可以任意多选；文件夹用「选择目录」拿到并递归展开，[Entry.relative] 始终带上顶层文件夹名，
 * 因此在仓库里的层级由「当前浏览目录 + 这份相对路径」拼出来。
 * 这里只回答「本机有什么」，仓库路径拼接与提交都由 [GitUpload] 和上传页处理。
 */
object UploadSource {
    class Entry(val uri: String, val relative: String, val size: Long, val skip: String? = null) {
        fun target(dir: String, contentsOnly: Boolean = false): UploadItem {
            val selected = if (contentsOnly) relative.substringAfter('/') else relative
            val parts = selected.split('/')
            val path = GitUpload.pathOf(dir, parts.dropLast(1), parts.last())
            val display = path ?: listOf(dir, selected).filter { it.isNotBlank() }.joinToString("/")
            return UploadItem(uri, parts.last(), display, size, skip ?: if (path == null) tr("目标路径无效") else null)
        }
    }

    /** 对未展开的目录也保留一行，不把读取失败当成一个空目录。 */
    class Group {
        private val rows = ArrayList<Entry>()
        val entries: List<Entry> get() = rows
        private var count = 0
        internal val full get() = count >= MAX_FOLDER_FILES

        internal fun exclude(path: String, reason: String) {
            rows.add(Entry("", path, 0, reason))
        }

        internal fun add(entry: Entry) {
            // 已枚举到的文件保留原始地址，由整份清单统一计算名额，移除旧项后可以递补。
            rows.add(entry)
            count++
        }
    }

    private const val MAX_DEPTH = GitUpload.MAX_DEPTH
    internal const val MAX_FOLDER_FILES = GitUpload.MAX_FOLDER_FILES

    internal fun shouldRecurseDirectory(name: String): Boolean = !name.equals(".git", ignoreCase = true)

    private val CHILD_COLUMNS = arrayOf(
        DocumentsContract.Document.COLUMN_DOCUMENT_ID,
        DocumentsContract.Document.COLUMN_DISPLAY_NAME,
        DocumentsContract.Document.COLUMN_MIME_TYPE,
        DocumentsContract.Document.COLUMN_SIZE,
    )

    /** 读取用户多选的内容；个别设备的选择器也会给出目录，目录按文件夹递归展开 */
    suspend fun readFiles(ctx: Context, uris: List<Uri>): Group = withContext(Dispatchers.IO) {
        val out = Group()
        uris.forEachIndexed { index, uri ->
            val fallback = uri.lastPathSegment?.tail()?.takeIf { it.isNotBlank() } ?: trf("所选项目 {0}", index + 1)
            if (isDirectory(ctx, uri)) {
                val tree = treeOf(uri)
                val docId = runCatching { DocumentsContract.getDocumentId(uri) }.getOrNull()
                val raw = displayName(ctx, uri) ?: fallback
                val name = safeName(raw)
                when {
                    tree == null || docId.isNullOrBlank() -> out.exclude(raw, tr("无法读取该位置"))
                    name == null -> out.exclude(raw, tr("目标路径无效"))
                    else -> walk(ctx, tree, docId, name, 0, out)
                }
            } else {
                val info = meta(ctx, uri)
                if (info == null) out.exclude(displayName(ctx, uri) ?: fallback, tr("无法读取有效的文件名"))
                else out.add(Entry(uri.toString(), info.first, info.second))
            }
        }
        out
    }

    /** 递归读取用户选中的文件夹；文件夹名成为顶层目录 */
    suspend fun readFolder(ctx: Context, root: Uri): Group = withContext(Dispatchers.IO) {
        val treeId = runCatching { DocumentsContract.getTreeDocumentId(root) }.getOrNull()
        val out = Group()
        if (treeId.isNullOrBlank()) {
            out.exclude(root.lastPathSegment?.tail().orEmpty(), tr("无法读取该位置"))
        } else {
            val raw = displayName(ctx, DocumentsContract.buildDocumentUriUsingTree(root, treeId)) ?: treeId.tail()
            val name = safeName(raw)
            if (name == null) out.exclude(raw, tr("文件夹名称无效，请改名后重试"))
            else walk(ctx, root, treeId, name, 0, out)
        }
        out
    }

    /** "primary:Documents/sub" → "sub"；没有分隔符时原样返回 */
    private fun String.tail(): String = trimEnd('/').substringAfterLast('/').substringAfterLast(':').trim()

    private fun safeName(raw: String?): String? = GitUpload.sanitizeName(raw)

    /** 树地址（.../tree/<treeId>[/document/<docId>]）；不是 SAF 树地址时返回 null */
    private fun treeOf(uri: Uri): Uri? = runCatching {
        if (!DocumentsContract.isTreeUri(uri)) null else uri
    }.getOrNull()

    /** 目录判定：SAF 的目录 MIME 是 vnd.android.document/directory */
    private fun isDirectory(ctx: Context, uri: Uri): Boolean =
        column(ctx, uri, DocumentsContract.Document.COLUMN_MIME_TYPE) == DocumentsContract.Document.MIME_TYPE_DIR

    private class Child(val id: String, val name: String, val mime: String?, val size: Long)

    /** 保留隐藏目录及各级相对路径。到达上限后仅列出未展开的子目录。 */
    private fun walk(ctx: Context, tree: Uri, docId: String, prefix: String, depth: Int, out: Group) {
        if (!shouldRecurseDirectory(prefix.substringAfterLast('/'))) return out.exclude(prefix, tr("不上传 Git 内部目录"))
        if (depth > MAX_DEPTH) return out.exclude(prefix, trf("目录深度超过 {0} 层", MAX_DEPTH))
        if (out.full) return out.exclude(prefix, GitUpload.fileLimitReason())
        val rows = runCatching {
            val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, docId)
            ctx.contentResolver.query(children, CHILD_COLUMNS, null, null, null)?.use { c ->
                // 云端文件提供方可能先返回不完整的缓存，不能按完整目录提交。
                if (c.extras.getBoolean(DocumentsContract.EXTRA_LOADING)) {
                    return out.exclude(prefix, tr("目录仍在加载，请稍后重新选择"))
                }
                if (c.extras.getString(DocumentsContract.EXTRA_ERROR) != null) return@use null
                buildList<Child> {
                    while (c.moveToNext()) {
                        val id = c.getString(0).orEmpty()
                        val raw = c.getString(1)?.takeIf { it.isNotBlank() } ?: id.tail()
                        val mime = c.getString(2)
                        val size = runCatching { if (c.isNull(3)) 0L else c.getLong(3) }.getOrDefault(0L)
                        add(Child(id, raw, mime, size))
                    }
                }
            }
        }.getOrNull() ?: return out.exclude(prefix, tr("无法读取该目录"))
        for (child in rows) {
            val id = child.id
            val raw = child.name
            val name = safeName(raw)
            val rel = "$prefix/${name ?: raw}"
            when {
                id.isBlank() -> out.exclude(rel, tr("无法读取该位置"))
                name == null -> out.exclude(rel, tr("目标路径无效"))
                child.mime == DocumentsContract.Document.MIME_TYPE_DIR -> walk(ctx, tree, id, rel, depth + 1, out)
                else -> out.add(Entry(DocumentsContract.buildDocumentUriUsingTree(tree, id).toString(), rel, child.size.coerceAtLeast(0)))
            }
        }
    }

    /** 文件的显示名与大小；读不到返回 null（选择失效、文件被移动等） */
    private fun meta(ctx: Context, uri: Uri): Pair<String, Long>? {
        val row = runCatching {
            ctx.contentResolver.query(uri, arrayOf(
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_SIZE,
            ), null, null, null)?.use { c ->
                if (!c.moveToFirst()) null else (if (c.isNull(0)) null else c.getString(0)) to
                    if (c.isNull(1)) 0L else runCatching { c.getLong(1) }.getOrDefault(0L)
            }
        }.getOrNull()
        val name = safeName(row?.first ?: uri.lastPathSegment?.substringAfterLast('/')) ?: return null
        return name to (row?.second ?: 0L).coerceAtLeast(0)
    }

    private fun column(ctx: Context, uri: Uri, key: String): String? = runCatching {
        ctx.contentResolver.query(uri, arrayOf(key), null, null, null)?.use { c ->
            if (c.moveToFirst() && !c.isNull(0)) c.getString(0) else null
        }
    }.getOrNull()

    private fun displayName(ctx: Context, uri: Uri): String? =
        column(ctx, uri, DocumentsContract.Document.COLUMN_DISPLAY_NAME)

    /** 打开本机文件；授权失效或文件被删时返回 null，由调用方给出提示 */
    fun open(ctx: Context, uri: String): InputStream? =
        runCatching { ctx.contentResolver.openInputStream(Uri.parse(uri)) }.getOrNull()

    /** 尽量记住读取授权：多数选择器只给一次性授权，不记住的话离开本页后就读不到了 */
    fun persistRead(ctx: Context, uri: Uri) {
        runCatching { ctx.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
    }
}
