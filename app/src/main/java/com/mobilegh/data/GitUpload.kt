package com.mobilegh.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.InputStream
import java.security.MessageDigest
import com.mobilegh.i18n.tr
import com.mobilegh.i18n.trc
import com.mobilegh.i18n.trf

/**
 * 待上传的一个文件：本机地址 [uri]（SAF content://）对应仓库里的路径 [path]。
 * [size] 由系统给出，读不到时为 0（上传时按实际字节数重新检查）；
 * [skip] 非空表示这一项不会进入提交，界面上必须写明原因。
 */
data class UploadItem(
    val uri: String,
    val name: String,
    val path: String,
    val size: Long = 0,
    val skip: String? = null,
    /** 超过仓库 100 MiB 上限的文件：改用 Git LFS，仓库里只放指针文件 */
    val lfs: Boolean = false,
)

/** 文件和子模块的对象 ID 与模式。160000 是子模块引用，上传不能覆盖它。 */
data class RepoBlob(val sha: String, val mode: String)

/** 递归读到的仓库现有文件表；[truncated] 为 true 时这份表不完整，不能用来判断「有没有变化」 */
data class TreeIndex(val blobs: Map<String, RepoBlob>, val truncated: Boolean)

/** 要写进新树的一个条目 */
data class TreeWrite(val path: String, val mode: String, val sha: String) {
    fun payload() = JsonObject(
        linkedMapOf(
            "path" to JsonPrimitive(path),
            "mode" to JsonPrimitive(mode),
            "type" to JsonPrimitive("blob"),
            "sha" to JsonPrimitive(sha),
        )
    )
}

/**
 * 上传阶段。字节数只在 [Reading] 是「已经读了多少」，能算成真实百分比；
 * [Sending] 阶段要先把 deflate 填满才能确认写出字节数，OkHttp 又自己缓冲，
 * 本机拿不到可靠的已发送量——界面在这一步得改用不确定进度条，
 * 否则会出现「进度 100% 但还在上传」这种自相矛盾的显示。
 * [Lfs] 是例外：LFS 上传是我们自己按字节写出的，已发送量是真实的，进度条可以确定。
 */
enum class UploadStage { Reading, Lfs, Sending, Finalizing }

/** 上传进度：已处理文件数、总数、已读字节、总字节、当前在做的件事、处于哪个阶段 */
data class UploadProgress(
    val done: Int,
    val total: Int,
    val bytesDone: Long,
    val totalBytes: Long,
    val current: String,
    val stage: UploadStage = UploadStage.Reading,
)

/** 全部未变时不创建提交，仍把逐项核对结果交给上传页。 */
data class UploadResult(
    val sha: String?,
    val branch: String,
    val title: String,
    val writtenPaths: List<String>,
    val unchangedPaths: List<String>,
)

/** 本机要推的一个对象：blob 的 sha、大小、怎么打开内容 */
internal class Pending(val sha: String, val size: Long, val open: () -> InputStream?)

/**
 * 上传文件（夹）：本机内容用 **git 自己的传输**写成对象，再用 Data API 在当前树之上
 * 生成新树和一个提交，最后把分支快进过去。一次上传只产生**一个**提交。
 *
 * 为什么大文件必须走 git 协议：GitHub 的仓库单文件上限是 100 MiB（实测 100 MiB 可推、
 * 101 MiB 被 GH001 硬拒），但三条 REST 写对象的路径全都在 40 MiB 拒收（422
 * “your input was too large”）。所以这里不再用 `PUT /contents/{path}`（一次只能写一个
 * 文件、多选会产生同样数量的提交），也不用 `POST /git/blobs`；对象一律用 packfile 送进去。
 *
 * 组合方式：pack 只负责「把对象放进仓库」，用一行 old == new 的空操作指令完成，
 * 实测分支 sha 不会变；之后 `createTree(base_tree, …)` 由**服务端**决定哪些原有文件
 * 保留，所以我们不需要自己重建树，也不可能漏掉没选中的文件。
 */
object GitUpload {
    /** GitHub 仓库的单文件硬上限，也是这里允许的最大值 */
    const val MAX_FILE_BYTES = GitPack.MAX_OBJECT_BYTES

    /** 一次 tree 请求最多带多少条目，超出时分批在同一棵树上继续叠加 */
    const val TREE_BATCH = 500

    /** 一次 receive-pack 大概带多少原始字节；分小点能让长连接不至于跑太久，失败也只重传这一批 */
    const val PACK_BATCH_BYTES = 64L * 1024 * 1024

    /** 文件夹递归展开的深度与数量上限，防止异常目录结构把手机卡住 */
    const val MAX_DEPTH = 24
    const val MAX_FOLDER_FILES = 3000

    /**
     * commit 对象里的身份行：`名字 <邮箱> <秒级时间> <时区>`。
     *
     * 邮箱不是摆设：GitHub 只认 `<用户号>+<登录名>@users.noreply.github.com` 这个形式会
     * 把提交关联到账号（实测：用用户号能关联上，拿占位的 43 就只显示文本、`author` 为 null）。
     * 拿不到用户号时退回不带前缀的写法：提交仍然合法，只是不关联账号。
     * [epochSeconds] 由调用方传入而不是这里取当前时间：时间进到对象字节里，要能复算 sha 就得可控制。
     */
    internal fun identOf(login: String, id: Long, epochSeconds: Long): String {
        val mail = if (id > 0) "$id+$login@users.noreply.github.com" else "$login@users.noreply.github.com"
        return "$login <$mail> $epochSeconds +0000"
    }

    val UNREADABLE: String get() = tr("打不开该文件，可能已被移动、删除，或应用失去了访问权限")

    /** 本机名称 → 仓库里的一段路径。任何一段不能用就整体返回 null，由调用标成「路径无效」 */
    fun sanitizeName(raw: String?): String? = raw?.replace('/', '_')?.trim()?.takeIf { it.isNotEmpty() && it != "." && it != ".." }

    /** 目标路径：当前浏览的目录 [dir] + 文件夹内部分级 [segments] + 文件名 [fileName]；非法路径返回 null */
    fun pathOf(dir: String, segments: List<String>, fileName: String): String? {
        val file = sanitizeName(fileName) ?: return null
        val segs = segments.map { sanitizeName(it) ?: return null }
        val parts = dir.split('/').filter { it.isNotBlank() } + segs + file
        val path = parts.joinToString("/")
        return if (CodeReading.validPath(path)) path else null
    }

    /** 每条选择保留一行。只有可上传的项占用路径和名额，移除后重新计算。 */
    fun triage(items: List<UploadItem>): Triage {
        val seen = HashSet<String>()
        val kept = ArrayList<UploadItem>()
        val rows = items.map { item ->
            if (item.skip != null) return@map item
            val path = item.path.trim().trim('/')
            val base = item.copy(path = path, name = path.substringAfterLast('/'))
            when {
                !CodeReading.validPath(path) -> item.copy(skip = tr("目标路径无效"))
                path.split('/').any { it.equals(".git", ignoreCase = true) } ->
                    base.copy(skip = tr("不上传 Git 内部目录"))
                path in seen -> base.copy(skip = tr("目标路径重复，已保留先选的文件"))
                item.size > GitLfs.MAX_BYTES -> base.copy(
                    skip = trf("文件超过 Git LFS 的单文件上限（{0} GB），无法上传", GitLfs.MAX_BYTES / 1024 / 1024 / 1024)
                ).also { kept.add(it) }
                seen.size >= MAX_FOLDER_FILES -> base.copy(skip = fileLimitReason())
                else -> {
                    seen.add(path)
                    (if (item.size > MAX_FILE_BYTES) base.copy(lfs = true) else base).also { kept.add(it) }
                }
            }
        }
        return Triage(kept, rows)
    }

    internal fun fileLimitReason() = trf("超过每次 {0} 个文件的上限，请分批上传", MAX_FOLDER_FILES)

    class Triage(val items: List<UploadItem>, val rows: List<UploadItem>) {
        val dropped get() = rows.size - items.size
        val files = usable(items)
        val excluded = rows.filter { it.skip != null }
        val bytes = files.sumOf { it.size }
        val githubFiles = files.count { it.path.startsWith(".github/") || "/.github/" in it.path }
    }

    /** 会真正进入提交的文件 */
    fun usable(items: List<UploadItem>): List<UploadItem> = items.filter { it.skip == null }

    /** 单文件用文件名，多文件用数量。提交时使用扫描后的路径。 */
    fun defaultMessage(items: List<UploadItem>): String = defaultTitle(usable(items).map { it.path })

    private fun defaultTitle(paths: List<String>): String =
        when (paths.size) {
            1 -> "Add " + paths.single().substringAfterLast('/')
            0 -> ""
            else -> "Add ${paths.size} files"
        }

    /** Git 的 blob 对象 sha：`sha1("blob <长度>\0" + 内容)`，与 `git hash-object` 完全一致 */
    fun blobSha(bytes: ByteArray): String {
        val md = MessageDigest.getInstance("SHA-1")
        md.update("blob ${bytes.size}\u0000".toByteArray(Charsets.UTF_8))
        md.update(bytes)
        return hex(md.digest())
    }

    /** 单个文件的 git 摘要：[sha]、实际字节数、文件开头若干字节（判断脚本用） */
    class HashedFile(val sha: String, val size: Long, val head: ByteArray)

    /**
     * 流式算 blob sha，整份文件不会进内存。
     * git 把长度写在内容前面，而流式读取时长度是读到最后才知道的：系统报了大小时先按这个长度试读一次，
     * 对不上再量一次真实长度重读（普通文件只读一次）；没报大小时先量长度。
     */
    fun hash(open: () -> InputStream?, sizeHint: Long, limit: Long = MAX_FILE_BYTES): HashedFile {
        if (sizeHint > 0 && sizeHint <= limit) {
            when (val hinted = pass(open(), sizeHint, limit)) {
                is PassResult.Ok -> return hinted.file
                is PassResult.Unreadable -> throw ApiException(-1, UNREADABLE)
                is PassResult.LengthMismatch -> Unit
            }
        }
        val real = when (val m = pass(open(), -1L, limit)) {
            is PassResult.Unreadable -> throw ApiException(-1, UNREADABLE)
            else -> m.length()
        }
        return when (val again = pass(open(), real, limit)) {
            is PassResult.Ok -> again.file
            else -> throw ApiException(-1, tr("文件在读取期间发生了变化，请重新选择"))
        }
    }

    private sealed interface PassResult {
        class Ok(val file: HashedFile) : PassResult
        class LengthMismatch(val actual: Long) : PassResult
        object Unreadable : PassResult
        fun length(): Long = when (this) {
            is Ok -> file.size
            is LengthMismatch -> actual
            Unreadable -> 0L
        }
    }

    /**
     * 按 [expect] 作为长度算 sha（[expect] 为负数表示只统计长度，不算 sha）。
     * 边读边卡上限，超过 [limit] 立刻失败，不会先把整份大文件读完。
     */
    private fun pass(input: InputStream?, expect: Long, limit: Long): PassResult {
        val stream = input ?: return PassResult.Unreadable
        stream.use {
            val md = MessageDigest.getInstance("SHA-1")
            if (expect >= 0) md.update("blob $expect\u0000".toByteArray(Charsets.UTF_8))
            val buf = ByteArray(64 * 1024)
            val head = ByteArray(16)
            var headLen = 0
            var count = 0L
            while (true) {
                val n = it.read(buf)
                if (n < 0) break
                if (count + n > limit) throw ApiException(413, tooBigMessage(limit))
                if (headLen < head.size) {
                    val take = minOf(n, head.size - headLen)
                    System.arraycopy(buf, 0, head, headLen, take)
                    headLen += take
                }
                md.update(buf, 0, n)
                count += n
            }
            if (expect < 0 || count != expect) return PassResult.LengthMismatch(count)
            return PassResult.Ok(HashedFile(hex(md.digest()), count, head.copyOf(headLen)))
        }
    }

    private fun tooBigMessage(limit: Long) =
        trf("文件超过 GitHub 的单文件上限（{0} MB），无法提交。请改用 Git LFS", limit / 1024 / 1024)

    private fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it) }

    /**
     * 权限位：仓库里同路径已经是 100755 就保持可执行；新文件只有 shebang 能证明它应当可执行。
     * SAF 不携带 POSIX 权限位，不能仅凭 `.py`、`.sh` 等扩展名改变仓库权限。
     */
    fun modeOf(path: String, head: ByteArray, existing: RepoBlob?): String = when {
        head.size >= 2 && head[0] == '#'.code.toByte() && head[1] == '!'.code.toByte() -> "100755"
        existing?.mode == "100755" -> "100755"
        else -> "100644"
    }

    /** 内容和权限位都没变就不必重新写入 */
    fun needsWrite(sha: String, mode: String, existing: RepoBlob?): Boolean {
        val e = existing ?: return true
        return e.sha != sha || e.mode != mode
    }

    fun <T> batches(list: List<T>, size: Int = TREE_BATCH): List<List<T>> =
        if (list.isEmpty()) emptyList() else list.chunked(size.coerceAtLeast(1))

    /** 按原始字节数把待推对象分组，保证一次请求不会拖得太长 */
    internal fun packGroups(objects: List<Pending>, maxBytes: Long = PACK_BATCH_BYTES): List<List<Pending>> {
        if (objects.isEmpty()) return emptyList()
        val out = ArrayList<ArrayList<Pending>>()
        var current = ArrayList<Pending>()
        var sum = 0L
        for (o in objects) {
            // 单个对象就超一批上限时也要能发出去：一批至少放一个
            if (current.isNotEmpty() && sum + o.size > maxBytes) {
                out.add(current); current = ArrayList(); sum = 0
            }
            current.add(o); sum += o.size
        }
        out.add(current)
        return out
    }

    /** 只整理用户输入，不向提交信息追加任何工具署名。 */
    fun commitMessage(message: String): String = message.trim()

    /** 覆盖文件时必须有完整基准树，否则无法可靠保留现有权限位。 */
    fun completeSnapshot(index: TreeIndex): Map<String, RepoBlob> {
        if (index.truncated)
            throw ApiException(409, tr("未能加载完整的仓库目录。为保留文件权限，上传已停止，请稍后再试"))
        return index.blobs
    }

    /** 每次网络阶段前复核账号，避免上传中途切换账号后拿新凭据继续写。 */
    internal fun uploadAccountGuard(): () -> Unit {
        val generation = Session.generation
        val login = Session.login
        return {
            if (Session.generation != generation || Session.login != login)
                throw ApiException(409, tr("账号已切换，上传已停止。请用新账号重新选择文件再上传"))
        }
    }

    /** 一行清单说明：文件数 + 合计大小 + 被排除的数量 */
    fun summary(ok: Int, bytes: Long, skipped: Int): String {
        val files = if (ok == 0) trf("{0} 个文件", ok) else trf("{0} 个文件，共 {1}", ok, com.mobilegh.ui.components.fmtSize(bytes))
        return if (skipped > 0) files + trf("，跳过 {0} 项", skipped) else files
    }

    /**
     * 把上传失败换成能看懂的下一步。分支引用只允许快进，所以「别人先推了」和「受保护分支」
     * 是最常见的两种真失败，必须分开说；提交已经生成而分支没跟上时要把 sha 说出来。
     * [commit] 为 null 表示提交还没生成（包括对象上传阶段）。
     */
    private class BranchUnconfirmed(sha: String) : Exception(
        trf("已创建提交 {0}，但还不能确认分支是否已更新。重试前请先查看分支和提交记录。", sha.take(7))
    )

    fun explain(error: Throwable, commit: String?): String =
        if (error is BranchUnconfirmed) error.message.orEmpty() else explain(error.message.orEmpty(), commit)

    /** [raw] 是服务端或底层错误的原文片段 */
    fun explain(raw: String, commit: String?): String {
        val saved = commit?.takeIf { it.isNotEmpty() }?.let {
            val uncertain = raw.isBlank() || listOf("timeout", "network", "socket", "connection", tr("网络"), tr("连接"), tr("中断"))
                .any { word -> raw.contains(word, true) }
            if (uncertain) trf("已创建提交 {0}，但还不能确认分支是否已更新。重试前请先查看分支和提交记录。", it.take(7))
            else trf("已创建提交 {0}，但分支没有更新。", it.take(7))
        } ?: ""
        val hint = when {
            raw.contains("not a fast forward", true) || raw.contains("cannot lock ref", true) ->
                tr("上传时这个分支有了新提交。请重新上传，改动会加到最新版本上。")
            raw.contains("pre-receive hook declined", true) || raw.contains("Large files detected", true) ->
                trf("GitHub 拒绝了上传。请检查是否有文件超过 {0} MB 的单文件上限。大文件请用 Git LFS。", MAX_FILE_BYTES / 1024 / 1024)
            raw.contains("index-pack failed", true) ->
                tr("GitHub 拒绝了这批文件，可能有文件在上传时被修改。请重新选择文件再上传。")
            raw.contains("protected", true) || raw.contains("blocked", true) ->
                tr("这个分支受保护。请在仓库设置中允许你的角色推送，或新建分支后发起拉取请求。")
            raw.contains("SAML", true) -> tr("该组织启用了 SAML SSO，请先在网页上为本应用授权 SSO。")
            raw.contains("Resource not accessible", true) || raw.contains("admin rights", true) ->
                tr("你对这个仓库或分支没有推送权限。")
            raw.contains("BadObjectState", true) ->
                tr("仓库中已有同名文件或目录，请换个路径再上传。")
            raw.isNotBlank() -> raw
            else -> tr("请检查网络后重试")
        }
        return trf("未能完成上传。{0}{1}", saved, hint)
    }

    /**
     * 执行上传。[files] 必须是 [triage] 之后的可用项；[open] 按 SAF 地址打开本地文件（会在后台线程调用，
     * 并且必须可以重复调用——pack 请求体可能被重发）。
     * [message] 留空时根据最终写入路径生成标题，保留用户单独填写的 [description]。
     * [newBranch] 表示目标分支还不存在，直接让新分支指向这个提交。
     * [onCommit] 在提交已经生成、但分支还没更新时回调：那一步失败时内容不会回滚，界面必须说清楚。
     */
    @Suppress("ComplexMethod")
    internal suspend fun run(
        owner: String,
        name: String,
        targetBranch: String,
        baseRef: String,
        files: List<UploadItem>,
        message: String,
        newBranch: Boolean,
        open: (UploadItem) -> InputStream?,
        onProgress: (UploadProgress) -> Unit = {},
        onCommit: suspend (String) -> Unit = {},
        description: String = "",
        transport: PackTransport = GitPack,
    ): UploadResult {
        if (files.isEmpty()) throw ApiException(400, tr("请先选择要上传的文件"))
        val checkAccount = uploadAccountGuard()
        val total = files.sumOf { it.size }.coerceAtLeast(0)

        // 基准提交。实测：空仓库（没有任何提交）时 /commits/{ref} 返回 409「Git Repository is empty」，
        // ref 不存在才是 404。空仓库没有基准可用，走 bootstrap（本地建树与建提交），不拦用户
        if (baseRef.isBlank()) throw ApiException(400, tr("分支名无效，请重新选择分支后再上传"))
        val base = try {
            checkAccount()
            withContext(Dispatchers.IO) { GitHub.resolveSha(owner, name, baseRef) }
        } catch (e: ApiException) {
            if (e.code == 409 || e.message.contains("empty", true)) null
            else if (e.code == 404) throw ApiException(404, trf("找不到 {0}，请重新选择分支后再上传", baseRef))
            else throw e
        }
        if (base == null) return bootstrap(owner, name, targetBranch, files, message, description, open, onProgress, checkAccount, transport)

        var bytesDone = 0L
        var done = 0
        fun step(current: String, stage: UploadStage = UploadStage.Reading) =
            onProgress(UploadProgress(done, files.size, bytesDone.coerceAtMost(total), total, current, stage))

        step(tr("读取仓库当前内容"))
        checkAccount()
        val baseTree = withContext(Dispatchers.IO) { GitHub.commitTreeSha(owner, name, base) }
        // 读取失败或树被截断时不能猜现有权限位；必须停止，而不是把可执行文件改成普通文件。
        checkAccount()
        val snapshot = completeSnapshot(withContext(Dispatchers.IO) { GitHub.treeIndex(owner, name, baseTree) })

        // 1) 流式算 sha，确定哪些文件真的要写入
        val scanned0 = scan(files, open, snapshot) { d, b, n -> done = d; bytesDone = b; step(n) }
        checkAccount()
        if (scanned0.writes.isEmpty()) return UploadResult(null, baseRef, "", emptyList(), scanned0.unchangedPaths)
        // 有大文件走 LFS：先读到现有的 .gitattributes，读不到就停下，绝不盲写覆盖别人的规则
        val attributesBlob = snapshot[ATTRIBUTES]
        val scanned = if (scanned0.lfs.isEmpty() || attributesBlob == null) withAttributes(scanned0, null, files)
        else {
            checkAccount()
            val text = try {
                withContext(Dispatchers.IO) { GitHub.fileRaw(owner, name, ATTRIBUTES, base, force = true) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                throw ApiException(-1, trf("无法读取仓库中的 .gitattributes。为保留原有规则，已停止上传。{0}", e.message ?: tr("请重试")))
            }
            withAttributes(scanned0, text, files)
        }
        // 1.5) 大文件先传到 Git LFS（仓库里提交的只是指针）
        uploadLfs(owner, name, targetBranch, scanned.lfs, onProgress, checkAccount)

        // 2) 用 git 传输把 blob 推进仓库：借一条确实存在的 ref 发空操作指令（实测不会动到分支）
        checkAccount()
        val ref = GitPack.pickRef(transport.advertise(owner, name), baseRef)
            ?: throw ApiException(409, tr("仓库已变更，找不到可用的分支。请重新打开此页再上传"))
        val groups = packGroups(scanned.pending)
        for ((i, part) in groups.withIndex()) {
            val batchNote = if (groups.size > 1) trf("（第 {0}/{1} 批）", i + 1, groups.size) else ""
            step(trf("打包上传{0}", batchNote), UploadStage.Sending)
            checkAccount()
            val receipt = transport.push(
                owner, name, GitPack.noOpCommand(ref),
                part.map { it.sha to PackObject(GitPack.TYPE_BLOB, it.size, it.open) },
            ) { index, sha ->
                // 回调来自 OkHttp 的写线程，Compose state 要回主线程改
                withContext(Dispatchers.Main) {
                    step(trf("上传 {0}（{1}/{2}）{3}", scanned.labelOf[sha] ?: trc("文件", "noun"), index + 1, part.size, batchNote), UploadStage.Sending)
                }
            }
            // 借的 ref 被拒不影响对象落库（见 Receipt 的实测说明）；只有整包被拒才是真失败
            // 只把服务端原文往上抛，由界面统一 explain()：这里套一层、界面再套一层会变成「上传未完成。上传未完成。」
            receipt.failure?.let { throw ApiException(-1, it) }
        }

        // 3) 让服务端在基准树上叠加新条目：没选中的文件由 base_tree 保留。
        // createTree 会校验对象确实存在（不存在直接 422 not a valid blob），不可能静默建出坏树
        var tree = baseTree
        val treeGroups = batches(scanned.writes)
        for ((i, part) in treeGroups.withIndex()) {
            step(if (treeGroups.size > 1) trf("整理文件 {0}/{1}", i + 1, treeGroups.size) else "")
            checkAccount()
            tree = withContext(Dispatchers.IO) {
                try {
                    GitHub.createTree(owner, name, tree, part.map { it.payload() })
                } catch (e: ApiException) {
                    if (e.message.contains("not a valid blob", true))
                        throw ApiException(e.code, tr("GitHub 找不到刚上传的文件，上传可能没有完成。请重新上传"))
                    throw e
                }
            }
        }

        // 以最终树为准。分批叠加时，即使末批响应成功也要核对前面各批的路径和权限。
        step(tr("核对上传文件"), UploadStage.Finalizing)
        checkAccount()
        withContext(Dispatchers.IO) {
            verifyTree(snapshot, scanned.writes, GitHub.treeIndex(owner, name, tree))
        }
        val title = scanned.title(message)
        step(tr("生成提交"), UploadStage.Finalizing)
        checkAccount()
        val sha = withContext(Dispatchers.IO) {
            GitHub.createCommit(owner, name, RepoWrite.commitMessage(title, description), tree, listOf(base))
        }
        // 到这里内容已经是一个完整提交，只是分支还没跟上来
        withContext(Dispatchers.Main) { onCommit(sha) }
        step(if (newBranch) trf("创建分支 {0}", targetBranch) else trf("推送到 {0}", targetBranch), UploadStage.Finalizing)
        checkAccount()
        withContext(Dispatchers.IO) {
            fun matches(ref: GitRef) = ref.ref == "refs/heads/$targetBranch" && ref.target.sha == sha
            val response = try {
                if (newBranch) GitHub.createBranch(owner, name, targetBranch, sha)
                else GitHub.updateBranch(owner, name, targetBranch, sha)
            } catch (e: CancellationException) {
                throw e
            } catch (e: ApiException) {
                if (e.code in 400..499) throw e
                null
            } catch (_: kotlinx.serialization.SerializationException) {
                null
            }
            checkAccount()
            // 写请求的响应可能在途中丢失。只回读一次，不能重发创建或更新分支的请求。
            if (response == null || !matches(response)) {
                val actual = try {
                    GitHub.branchRef(owner, name, targetBranch)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    throw BranchUnconfirmed(sha)
                }
                checkAccount()
                if (!matches(actual)) throw BranchUnconfirmed(sha)
            }
        }
        return UploadResult(sha, targetBranch, title, scanned.writtenPaths, scanned.unchangedPaths)
    }

    internal fun verifyTree(before: Map<String, RepoBlob>, writes: List<TreeWrite>, result: TreeIndex) {
        val after = completeSnapshot(result)
        val changes = writes.associate { it.path to RepoBlob(it.sha, it.mode) }
        val mismatches = sequence {
            for ((path, value) in changes) if (after[path] != value) yield(path)
            for ((path, value) in before) if (path !in changes && after[path] != value) yield(path)
            for (path in after.keys) if (path !in before && path !in changes) yield(path)
        }.joinToString("\n", limit = 10, truncated = "…")
        if (mismatches.isNotEmpty())
            throw ApiException(409, trf("文件树核对失败，未创建提交。以下路径与预期不符。{0}", "\n$mismatches"))
    }

    /**
     * 有 LFS 文件时，把它们的跟踪规则并进根目录的 .gitattributes（没有就新建），一起作为这次提交的内容。
     * 克隆下来的 git-lfs 靠这个文件才知道要还原哪些大文件。用户自己选了 .gitattributes 时尊重他们的内容，不再改。
     */
    private fun withAttributes(scanned: Scanned, existing: String?, selected: List<UploadItem>): Scanned {
        if (scanned.lfs.isEmpty() || selected.any { it.path == ATTRIBUTES }) return scanned
        val merged = GitLfs.mergeAttributes(existing, scanned.lfs.map { it.path }.distinct()) ?: return scanned
        val bytes = merged.toByteArray(Charsets.UTF_8)
        val sha = blobSha(bytes)
        return Scanned(
            scanned.writes.filter { it.path != ATTRIBUTES } + TreeWrite(ATTRIBUTES, "100644", sha),
            scanned.pending.filter { it.sha != sha } + Pending(sha, bytes.size.toLong()) { bytes.inputStream() },
            scanned.labelOf + (sha to ATTRIBUTES), scanned.unchangedPaths, scanned.lfs,
        )
    }

    private const val ATTRIBUTES = ".gitattributes"

    /** 上传 LFS 文件；进度走 [UploadStage.Lfs]，字节数是真实已发送量 */
    private suspend fun uploadLfs(
        owner: String, name: String, targetBranch: String, lfs: List<LfsFile>,
        onProgress: (UploadProgress) -> Unit, checkAccount: () -> Unit,
    ) {
        if (lfs.isEmpty()) return
        checkAccount()
        val token = Session.token ?: throw ApiException(401, tr("请先登录 GitHub"))
        val unique = lfs.distinctBy { it.oid }
        val total = unique.sumOf { it.size }
        GitLfs.upload(GitPack.client.routed(), token, owner, name, "refs/heads/$targetBranch", lfs) { done, bytes, current ->
            onProgress(UploadProgress(done, unique.size, bytes.coerceAtMost(total), total, trf("上传到 Git LFS：{0}", current), UploadStage.Lfs))
        }
        checkAccount()
    }

    /** 文件路径与待传对象分开统计。同一个对象可以出现在多个路径。 */
    internal class Scanned(
        val writes: List<TreeWrite>,
        val pending: List<Pending>,
        val labelOf: Map<String, String>,
        val unchangedPaths: List<String>,
        /** 需要先上传到 Git LFS 的大文件（仓库里放的是它们的指针） */
        val lfs: List<LfsFile> = emptyList(),
    ) {
        val writtenPaths = writes.map { it.path }
        fun title(input: String) = commitMessage(input).ifEmpty { defaultTitle(writtenPaths) }
    }

    private fun checkPaths(files: List<UploadItem>, before: Map<String, RepoBlob>) {
        val selected = files.mapTo(HashSet()) { it.path }
        fun conflict(path: String): Nothing = throw ApiException(409, trf("路径冲突：{0} 同时是文件和目录", path))
        fun checkParents(path: String, checkExisting: Boolean) {
            var end = path.lastIndexOf('/')
            while (end > 0) {
                val parent = path.substring(0, end)
                if (parent in selected || (checkExisting && parent in before)) conflict(parent)
                end = path.lastIndexOf('/', end - 1)
            }
        }
        for (path in selected) {
            if (before[path]?.mode == "160000") throw ApiException(409, trf("上传不能覆盖子模块 {0}", path))
            checkParents(path, true)
        }
        for (path in before.keys) checkParents(path, false)
    }

    /**
     * 流式算完每个文件的 blob sha 与权限位，并滤掉与仓库内容一致的项。
     * 两条上传路（普通上传、空仓库起步）都用它，避免这套要小心处理读取的逻辑出现两份。
     * [onFile] 在每开始一个文件时回调（已处理数、累计字节、文件名），界面用它显示真实进度。
     */
    internal suspend fun scan(
        files: List<UploadItem>,
        open: (UploadItem) -> InputStream?,
        snapshot: Map<String, RepoBlob>?,
        onFile: (Int, Long, String) -> Unit,
    ): Scanned {
        withContext(Dispatchers.Default) { checkPaths(files, snapshot.orEmpty()) }
        val writes = ArrayList<TreeWrite>(files.size)
        val pending = LinkedHashMap<String, Pending>()
        val labelOf = HashMap<String, String>()
        val lfsFiles = ArrayList<LfsFile>()
        val unchanged = ArrayList<String>()
        var bytes = 0L
        files.forEachIndexed { i, f ->
            onFile(i, bytes, f.name)
            var asLfs = f.lfs
            var hashed: HashedFile? = null
            try {
                if (!asLfs) hashed = withContext(Dispatchers.IO) { hash({ open(f) }, f.size) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: ApiException) {
                // 系统没报大小的文件读到一半才发现超过 100 MiB：改走 LFS，而不是失败
                if (e.code == 413) asLfs = true else throw ApiException(e.code, "${f.name}：${e.message}")
            } catch (e: Throwable) {
                throw ApiException(-1, trf("读取 {0} 失败：", f.name) + (e.message ?: tr("无法读取该文件")))
            }
            if (asLfs) {
                val d = try {
                    withContext(Dispatchers.IO) { GitLfs.digest({ open(f) }) }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: ApiException) {
                    throw ApiException(e.code, "${f.name}：${e.message}")
                } catch (e: Throwable) {
                    throw ApiException(-1, trf("读取 {0} 失败：", f.name) + (e.message ?: tr("无法读取该文件")))
                }
                bytes += d.size
                val pointer = GitLfs.pointer(d.oid, d.size)
                val pointerSha = blobSha(pointer)
                val existing = snapshot?.get(f.path)
                val mode = if (existing?.mode == "100755") "100755" else "100644"
                // 仓库里已经是同一个指针：对象早就上传过了，不重复传
                if (!needsWrite(pointerSha, mode, existing)) { unchanged.add(f.path); return@forEachIndexed }
                lfsFiles.add(LfsFile(f.path, f.name, d.oid, d.size) { open(f) })
                pending.getOrPut(pointerSha) { Pending(pointerSha, pointer.size.toLong()) { pointer.inputStream() } }
                labelOf.putIfAbsent(pointerSha, f.name)
                writes.add(TreeWrite(f.path, mode, pointerSha))
                return@forEachIndexed
            }
            hashed!!
            bytes += hashed.size
            val existing = snapshot?.get(f.path)
            val mode = modeOf(f.path, hashed.head, existing)
            if (!needsWrite(hashed.sha, mode, existing)) { unchanged.add(f.path); return@forEachIndexed }
            // 内容完全相同的文件只推一个对象，和 git 一致；实测一个 pack 里放重复对象会让
            // 服务端 index-pack 整包失败，所以去重不是优化而是必须
            pending.getOrPut(hashed.sha) { Pending(hashed.sha, hashed.size) { open(f) } }
            labelOf.putIfAbsent(hashed.sha, f.name)
            writes.add(TreeWrite(f.path, mode, hashed.sha))
        }
        val accounted = writes.mapTo(HashSet()) { it.path }.apply { addAll(unchanged) }
        if (accounted.size != files.size || files.any { it.path !in accounted })
            throw ApiException(409, tr("上传清单与所选路径不一致，请重新选择文件"))
        return Scanned(writes, pending.values.toList(), labelOf, unchanged, lfsFiles)
    }

    /**
     * 空仓库起步。没有提交可当基准，也没有 ref 可借（借用指令要求那条 ref 真的存在），
     * 所以本地把 tree 与 commit 对象算出来，和 blob 一起放进**同一个 pack**，
     * 用 `ZERO → 新提交 refs/heads/<分支>` 的建分支指令一次推上去 —— 就是 `git push`
     * 初始化仓库时做的事，实测 GitHub 会 `unpack ok` 并把分支建出来。
     *
     * 这里自己拼树是安全的：空仓库里没有别人的文件，不可能漏保留谁。非空仓库仍然走
     * 服务端的 base_tree 合并。
     */
    private suspend fun bootstrap(
        owner: String,
        name: String,
        targetBranch: String,
        files: List<UploadItem>,
        message: String,
        description: String,
        open: (UploadItem) -> InputStream?,
        onProgress: (UploadProgress) -> Unit,
        checkAccount: () -> Unit,
        transport: PackTransport,
    ): UploadResult {
        val plan = planBootstrap(files, message, open, onProgress, checkAccount, description)
        uploadLfs(owner, name, targetBranch, plan.lfs, onProgress, checkAccount)
        onProgress(UploadProgress(files.size, files.size, plan.total, plan.total,
            trf("创建分支 {0}", targetBranch), UploadStage.Sending))
        checkAccount()
        val receipt = transport.push(owner, name, GitPack.createCommand(targetBranch, plan.commitSha), plan.objects)
        // 这一条指令是真的要把分支建出来的：没建出来就是失败，不能只当对象落库就算成功
        // 只抛服务端原文，由界面统一 explain()：这里套一层、界面再套一层会变成
        // 「上传未完成。上传未完成。」
        receipt.failure?.let { throw ApiException(-1, it) }
        if (!receipt.updatedBranch(targetBranch))
            throw ApiException(-1, receipt.detail ?: trf("未能创建分支 {0}", targetBranch))
        return UploadResult(plan.commitSha, targetBranch, plan.title, plan.writtenPaths, emptyList())
    }

    /** 空仓库起步要推的东西：根提交 sha、随 pack 一起送的对象、写入/跳过的数量、合计字节 */
    internal class BootPlan(
        val commitSha: String,
        val objects: List<Pair<String, PackObject>>,
        val title: String,
        val writtenPaths: List<String>,
        val total: Long,
        val lfs: List<LfsFile> = emptyList(),
    ) {
        val written get() = writtenPaths.size
    }

    /**
     * 为空仓库起步准备 pack 内容：tree 与 commit 在本地算出来，和 blob 一起带上。
     * blob 仍然流式读，不进内存。
     *
     * 单独成为一个函数，是为了让 E2E（GitBootstrapE2ETest）能把**这一段真实产物**写成请求体
     * 发给 GitHub：如果测试里照抄一遍构造逻辑，那份抄的通了不等于生产的通了。
     */
    internal suspend fun planBootstrap(
        files: List<UploadItem>,
        message: String,
        open: (UploadItem) -> InputStream?,
        onProgress: (UploadProgress) -> Unit = {},
        checkAccount: () -> Unit = {},
        description: String = "",
    ): BootPlan {
        val total = files.sumOf { it.size }.coerceAtLeast(0)
        val scanned = withAttributes(scan(files, open, null) { d, b, n ->
            onProgress(UploadProgress(d, files.size, b.coerceAtMost(total), total, n, UploadStage.Reading))
        }, null, files)
        if (scanned.writes.isEmpty()) throw ApiException(400, tr("没有需要上传的文件"))

        val entries = scanned.writes.map { GitTree.Entry(it.path.split('/'), it.mode, it.sha) }
        val built = withContext(Dispatchers.Default) { GitTree.buildRootTree(entries) }
        // 作者身份只影响首个提交显示成谁；拿不到（未登录或断网）就用登录名，GitHub 照样接受
        val ident = withContext(Dispatchers.IO) {
            checkAccount()
            val me = runCatching { GitHub.viewer() }.getOrNull()
            identOf(me?.login?.takeIf { it.isNotBlank() } ?: Session.login ?: "MobileGH", me?.id ?: 0L,
                java.time.ZonedDateTime.now().toEpochSecond())
        }
        val title = scanned.title(message)
        val commit = withContext(Dispatchers.Default) {
            GitTree.commitBytes(built.sha, RepoWrite.commitMessage(title, description), emptyList(), ident)
        }
        val commitSha = GitTree.commitSha(commit)

        val objects = scanned.pending.map {
            it.sha to PackObject(GitPack.TYPE_BLOB, it.size, it.open)
        } + built.trees.map {
            GitTree.objectSha("tree", it.bytes) to PackObject(GitPack.TYPE_TREE, it.size) { it.bytes.inputStream() }
        } + listOf(
            commitSha to PackObject(GitPack.TYPE_COMMIT, commit.size.toLong()) { commit.inputStream() },
        )
        return BootPlan(commitSha, objects.distinctBy { it.first }, title, scanned.writtenPaths, total, scanned.lfs)
    }
}
