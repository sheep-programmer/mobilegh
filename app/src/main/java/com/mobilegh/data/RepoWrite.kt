package com.mobilegh.data

import androidx.compose.runtime.mutableStateMapOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.util.Base64

/** 仓库写入（编辑文件、分支、Release）的纯逻辑与写入后的刷新通知 */
object RepoWrite {
    /** 手机上可编辑的文件上限：contents 接口超过 1MB 不再返回内容 */
    const val MAX_EDIT_BYTES = 1_000_000L

    /** 草稿只保存不超过此长度的文件，更大的文件不写入本机草稿 */
    const val MAX_DRAFT_CHARS = 60_000

    fun encode(text: String): String = Base64.getEncoder().encodeToString(text.toByteArray(Charsets.UTF_8))

    /** 解码 contents 接口的 Base64 内容；非 UTF-8 或含 NUL 的文件视为二进制，返回 null */
    fun decode(base64: String): String? {
        val bytes = runCatching { Base64.getMimeDecoder().decode(base64) }.getOrNull() ?: return null
        val text = runCatching {
            Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes)).toString()
        }.getOrNull() ?: return null
        return if ('\u0000' in text) null else text
    }

    /** 编辑框只处理 \n；原文件使用 CRLF 时提交前还原，避免整份文件出现换行差异 */
    fun usesCrlf(text: String): Boolean = text.contains("\r\n")
    fun toEditor(text: String): String = text.replace("\r\n", "\n")
    fun fromEditor(text: String, crlf: Boolean): String = if (crlf) text.replace("\r\n", "\n").replace("\n", "\r\n") else text

    fun lineCount(text: String): Int = if (text.isEmpty()) 1 else text.count { it == '\n' } + 1

    fun commitMessage(summary: String, description: String): String =
        if (description.isBlank()) summary.trim() else summary.trim() + "\n\n" + description.trim()

    /** 与 GitHub 网页一致的默认分支名：<login>-patch-1，已存在则递增 */
    fun patchBranch(login: String?, existing: Collection<String>): String {
        val base = if (login.isNullOrBlank()) "patch" else "$login-patch"
        val taken = existing.map { it.lowercase() }.toSet()
        var i = 1
        while ("$base-$i".lowercase() in taken) i++
        return "$base-$i"
    }

    /** 分支名的基本校验（git check-ref-format 的常见规则） */
    fun validBranch(name: String): Boolean {
        if (name.isBlank() || name.length > 250) return false
        if (name.startsWith('/') || name.endsWith('/') || name.endsWith('.') || name.startsWith('-')) return false
        if (name.endsWith(".lock") || name == "@" || name.contains("..") || name.contains("//") || name.contains("@{")) return false
        return name.none { it.isWhitespace() || it.isISOControl() || it in "~^:?*[\\" }
    }

    /** sha 冲突：409（文件已被别人修改），或 422 且提示与 sha 相关 */
    fun isShaConflict(e: Throwable): Boolean =
        e is ApiException && (e.code == 409 || (e.code == 422 && e.message.contains("sha", ignoreCase = true)))

    fun isAlreadyExists(e: Throwable): Boolean =
        e is ApiException && e.code == 422 && e.message.contains("already exists", ignoreCase = true)

    private suspend fun bumpChanges(block: () -> Unit) {
        try {
            withContext(Dispatchers.Main.immediate) { block() }
        } catch (_: IllegalStateException) {
            block()
        }
    }

    /**
     * 写入成功后：丢弃该仓库的 HTTP 缓存，并通知已打开的页面刷新。
     * 同时记一次「任意仓库」的变化（[ANY]），跨仓库的列表（我的 Issues、仓库列表）据此刷新。
     */
    suspend fun changed(owner: String, name: String, kind: String = CODE) {
        val group = repoGroup(owner, name, kind)
        val repo = repoGroup(owner, name, REPOS)
        if (kind == ISSUES || kind == CODE || kind == DISCUSSIONS) BrowseCache.expire(group, repo, kind)
        else BrowseCache.expire(group, repo)
        val path = "/repos/$owner/$name"
        if (kind == ISSUES) Api.invalidateAfterWrite(path, "/search/issues") else Api.invalidate(path)
        bumpChanges {
            RepoChanges.bump(owner, name, kind)
            RepoChanges.bump(ANY, ANY, kind)
        }
    }

    /** 新建、编辑、删除或 Fork 仓库后：丢弃仓库列表的缓存，通知仓库列表刷新 */
    suspend fun reposChanged() {
        BrowseCache.expire(REPOS)
        Api.invalidate("/user/repos", "/users/", "/orgs/")
        bumpChanges { RepoChanges.bump(ANY, ANY, REPOS) }
    }

    /** Star / 取消 Star 后：丢弃星标列表缓存并通知「已 Star」与仓库页刷新 */
    suspend fun starsChanged(owner: String, name: String) {
        BrowseCache.expire(STARS, repoGroup(owner, name, REPOS))
        BrowseCache.invalidate(repoGroup(owner, name, STARS))
        Api.invalidate("/starred", "/repos/$owner/$name")
        bumpChanges {
            RepoChanges.bump(owner, name, STARS)
            RepoChanges.bump(ANY, ANY, STARS)
        }
    }

    /** 关注 / 取消关注后：丢弃用户与关注列表缓存并通知相关页面静默刷新 */
    suspend fun socialChanged(login: String) {
        BrowseCache.expire(SOCIAL)
        Api.invalidate("/users/$login", "/user")
        bumpChanges { RepoChanges.bump(ANY, ANY, SOCIAL) }
    }

    /** 编辑组织资料后：丢弃组织缓存并通知组织页静默刷新 */
    suspend fun orgChanged(login: String) {
        BrowseCache.expire(REPOS)
        Api.invalidate("/orgs/$login", "/user/orgs")
        bumpChanges {
            RepoChanges.bump(login, ANY, REPOS)
            RepoChanges.bump(ANY, ANY, REPOS)
        }
    }

    suspend fun invalidateNotifications() {
        BrowseCache.invalidate("notifications")
        Api.invalidate("/notifications")
    }

    suspend fun invalidateGists() {
        BrowseCache.invalidate("gists")
        Api.invalidate("/gists")
    }

    const val CODE = "code"
    const val ACTIONS = "actions"
    /** Issue / PR 的新建、关闭、重新开启、评论、合并、审查、元数据 */
    const val ISSUES = "issues"
    /** 仓库本身的新建、Fork、设置修改、删除 */
    const val REPOS = "repos"
    /** Star / 取消 Star */
    const val STARS = "stars"
    /** 关注 / 取消关注 */
    const val SOCIAL = "social"
    /** Discussions 新建、回复、标记答案、删除 */
    const val DISCUSSIONS = "discussions"
    /** 「任意仓库」：跨仓库的页面用它监听变化 */
    const val ANY = "*"
}

/** 每个仓库的写入版本号：页面记下打开时的版本，返回时版本变了就强制刷新 */
object RepoChanges {
    private val versions = mutableStateMapOf<String, Int>()
    private fun key(owner: String, name: String, kind: String) = "${owner.lowercase()}/${name.lowercase()}:$kind"
    fun version(owner: String, name: String, kind: String = RepoWrite.CODE): Int = versions[key(owner, name, kind)] ?: 0
    fun bump(owner: String, name: String, kind: String = RepoWrite.CODE) {
        val k = key(owner, name, kind)
        versions[k] = (versions[k] ?: 0) + 1
    }
}

/**
 * 近期已确认写入的 Issue / PR 状态覆盖：
 * GitHub 搜索索引（/search/issues）存在数秒延迟，刚关闭或重新开启的条目在搜索结果里仍会被旧条件返回
 * （甚至 state 字段已变成 closed）。在内存中短暂记住已确认状态，列表即可在返回当帧立即过滤或更新图标。
 */
object IssueLocalChanges {
    data class Patch(
        val state: String? = null,
        val stateReason: String? = null,
        val merged: Boolean = false,
        val title: String? = null,
        val comments: Int? = null,
        val created: Issue? = null,
        val atMs: Long = System.currentTimeMillis(),
    )

    private const val TTL_MS = 60_000L
    private val patches = mutableStateMapOf<String, Patch>()

    private fun key(owner: String, name: String, number: Int): String =
        "${Session.generation}:${owner.lowercase()}/${name.lowercase()}#$number"

    private fun rememberPatch(key: String, patch: Patch) {
        patches.entries.removeAll { patch.atMs - it.value.atMs > TTL_MS }
        if (key !in patches && patches.size >= 128) {
            patches.minByOrNull { it.value.atMs }?.let { patches.remove(it.key) }
        }
        patches[key] = patch
    }

    fun recordState(owner: String, name: String, number: Int, open: Boolean, reason: String? = null, merged: Boolean = false) {
        val k = key(owner, name, number)
        val prev = patchFor(owner, name, number)
        rememberPatch(k, (prev ?: Patch()).copy(
            state = if (open) "open" else "closed",
            stateReason = reason,
            merged = merged,
            atMs = System.currentTimeMillis(),
        ))
    }

    fun recordComments(owner: String, name: String, number: Int, count: Int) {
        val k = key(owner, name, number)
        rememberPatch(k, (patchFor(owner, name, number) ?: Patch()).copy(
            comments = count.coerceAtLeast(0), atMs = System.currentTimeMillis(),
        ))
    }

    fun recordCreated(owner: String, name: String, issue: Issue) {
        rememberPatch(key(owner, name, issue.number), Patch(created = issue.copy(body = null, bodyHtml = null)))
    }

    fun recentIssues(owner: String, name: String, now: Long = System.currentTimeMillis()): List<Issue> {
        val prefix = key(owner, name, 0).dropLast(1)
        return patches.entries.asSequence().filter { (k, patch) -> k.startsWith(prefix) && now - patch.atMs <= TTL_MS }
            .mapNotNull { it.value.created }.sortedByDescending { it.number }.toList()
    }

    fun recordTitle(owner: String, name: String, number: Int, title: String) {
        val k = key(owner, name, number)
        val prev = patchFor(owner, name, number)
        rememberPatch(k, (prev ?: Patch()).copy(title = title, atMs = System.currentTimeMillis()))
    }

    fun patchFor(owner: String, name: String, number: Int, nowMs: Long = System.currentTimeMillis()): Patch? {
        val p = patches[key(owner, name, number)] ?: return null
        return p.takeIf { nowMs - it.atMs <= TTL_MS }
    }

    fun apply(issue: Issue, fallbackOwner: String? = null, fallbackName: String? = null): Issue {
        val repoPath = issue.repositoryUrl?.substringAfter("/repos/")?.takeIf { it.contains('/') }
        val o = repoPath?.substringBefore('/') ?: fallbackOwner ?: return issue
        val n = repoPath?.substringAfter('/') ?: fallbackName ?: return issue
        val p = patchFor(o, n, issue.number) ?: return issue
        val nextPr = if (p.merged && issue.pullRequest != null && issue.pullRequest.mergedAt == null) {
            issue.pullRequest.copy(mergedAt = java.time.Instant.now().toString())
        } else issue.pullRequest
        return issue.copy(
            state = p.state ?: issue.state,
            stateReason = if (p.state != null) p.stateReason else issue.stateReason,
            title = p.title ?: issue.title,
            comments = p.comments ?: issue.comments,
            pullRequest = nextPr,
        )
    }

    fun apply(pr: Pull, owner: String, name: String): Pull {
        val p = patchFor(owner, name, pr.number) ?: return pr
        return pr.copy(
            state = p.state ?: pr.state,
            title = p.title ?: pr.title,
            comments = p.comments ?: pr.comments,
            mergedAt = if (p.merged && pr.mergedAt == null) java.time.Instant.now().toString() else pr.mergedAt,
        )
    }
}

/** 写入目标：仓库权限 + 当前查看的 ref 是否为分支（标签和提交不能直接提交） */
data class WriteTarget(val repo: Repo, val baseRef: String, val branch: Branch?, val emptyRepo: Boolean = false) {
    val canPush: Boolean get() = repo.permissions?.push == true && !repo.archived
    /** 发起拉取请求时的目标分支：当前分支，查看标签/提交时退回默认分支 */
    val prBase: String get() = branch?.name ?: repo.defaultBranch

    companion object {
        suspend fun load(owner: String, name: String, ref: String?): WriteTarget {
            val repo = GitHub.repo(owner, name, true)
            val base = ref ?: repo.defaultBranch
            val branch = try {
                GitHub.branch(owner, name, base)
            } catch (e: ApiException) {
                if (e.code == 404) null else throw e
            }
            // 空仓库（一个提交都没有）时连默认分支都读不到；实测提交列表会 409「Git Repository is empty」。
            // 只有分支查不到时才多跑这一项，普通仓库不会多花请求
            val empty = branch == null && try {
                GitHub.commits(owner, name, null, null, 1, true).isEmpty()
            } catch (e: ApiException) {
                e.code == 409 || e.message.contains("empty", ignoreCase = true)
            }
            return WriteTarget(repo, base, branch, empty)
        }
    }
}
