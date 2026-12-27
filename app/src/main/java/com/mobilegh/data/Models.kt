package com.mobilegh.data

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

// 说明：REST 使用 SnakeCase 命名策略，属性名写 camelCase 即可；
// 必须用 @SerialName 的地方，值本身保持 snake_case。

@Serializable
data class User(
    val login: String = "",
    val id: Long = 0,
    val nodeId: String? = null,
    val avatarUrl: String = "",
    val htmlUrl: String = "",
    val type: String = "User",
    val name: String? = null,
    val company: String? = null,
    val blog: String? = null,
    val location: String? = null,
    val email: String? = null,
    val bio: String? = null,
    val twitterUsername: String? = null,
    val publicRepos: Int = 0,
    val publicGists: Int = 0,
    val followers: Int = 0,
    val following: Int = 0,
    val createdAt: String? = null,
    val updatedAt: String? = null,
    val totalPrivateRepos: Int? = null,
    val ownedPrivateRepos: Int? = null,
    val privateGists: Int? = null,
    val diskUsage: Long? = null,
    val twoFactorAuthentication: Boolean? = null,
    val plan: Plan? = null,
    val siteAdmin: Boolean = false,
    val hireable: Boolean? = null,
    // 仅协作者接口
    val roleName: String? = null,
    val contributions: Int? = null,
    val description: String? = null,
    val pronouns: String? = null,
    val socialAccounts: List<SocialAccount> = emptyList(),
) {
    init {
        ImageContent.rememberAvatarAlias(login, avatarUrl)
    }
}

@Serializable
data class Plan(val name: String = "", val privateRepos: Long = 0)

@Serializable
data class License(val key: String = "", val name: String = "", val spdxId: String? = null)

/** GET /repos/{o}/{r}/license 的 path：仓库里许可证文件的路径（如 LICENSE、COPYING） */
@Serializable
data class LicenseFile(val path: String = "", val name: String = "")

@Serializable
data class Permissions(
    val admin: Boolean = false,
    val maintain: Boolean = false,
    val push: Boolean = false,
    val triage: Boolean = false,
    val pull: Boolean = false,
)

@Serializable
data class Repo(
    val id: Long = 0,
    val name: String = "",
    val fullName: String = "",
    val owner: User = User(),
    @SerialName("private") val isPrivate: Boolean = false,
    val htmlUrl: String = "",
    val description: String? = null,
    val fork: Boolean = false,
    val language: String? = null,
    val stargazersCount: Int = 0,
    val watchersCount: Int = 0,
    val forksCount: Int = 0,
    val openIssuesCount: Int = 0,
    val subscribersCount: Int? = null,
    val defaultBranch: String = "main",
    val topics: List<String> = emptyList(),
    val archived: Boolean = false,
    val disabled: Boolean = false,
    val visibility: String? = null,
    val pushedAt: String? = null,
    val updatedAt: String? = null,
    val createdAt: String? = null,
    val homepage: String? = null,
    val size: Long = 0,
    val license: License? = null,
    val permissions: Permissions? = null,
    val parent: Repo? = null,
    val hasIssues: Boolean = true,
    val hasWiki: Boolean = false,
    val hasPages: Boolean = false,
    val hasProjects: Boolean = false,
    val hasDiscussions: Boolean = false,
    val isTemplate: Boolean = false,
    val allowForking: Boolean = true,
    val cloneUrl: String? = null,
    val sshUrl: String? = null,
    val securityAndAnalysis: JsonObject? = null,
    val allowMergeCommit: Boolean? = null,
    val allowSquashMerge: Boolean? = null,
    val allowRebaseMerge: Boolean? = null,
    val allowAutoMerge: Boolean? = null,
    val deleteBranchOnMerge: Boolean? = null,
    @SerialName("node_id") val nodeId: String? = null,
)

@Serializable
data class Label(val id: Long = 0, val name: String = "", val color: String = "888888", val description: String? = null)

@Serializable
data class Milestone(
    val number: Int = 0, val title: String = "", val state: String = "open",
    val description: String? = null, val dueOn: String? = null, val openIssues: Int = 0, val closedIssues: Int = 0,
)

@Serializable
data class PrRef(val url: String? = null, val htmlUrl: String? = null, val mergedAt: String? = null)

@Serializable
data class Reactions(
    val totalCount: Int = 0,
    @SerialName("+1") val plusOne: Int = 0,
    @SerialName("-1") val minusOne: Int = 0,
    val laugh: Int = 0,
    val hooray: Int = 0,
    val confused: Int = 0,
    val heart: Int = 0,
    val rocket: Int = 0,
    val eyes: Int = 0,
) {
    fun count(content: String): Int = when (content) {
        "+1" -> plusOne; "-1" -> minusOne; "laugh" -> laugh; "hooray" -> hooray
        "confused" -> confused; "heart" -> heart; "rocket" -> rocket; "eyes" -> eyes
        else -> 0
    }
}

@Serializable
data class ReactionResp(val id: Long = 0, val content: String = "")

@Serializable
data class Assignable(val login: String = "", val avatarUrl: String = "") {
    init {
        ImageContent.rememberAvatarAlias(login, avatarUrl)
    }
}

@Serializable
data class Issue(
    val id: Long = 0,
    val number: Int = 0,
    val title: String = "",
    val user: User? = null,
    val state: String = "open",
    @SerialName("state_reason") val stateReason: String? = null,
    @SerialName("closed_by") val closedBy: User? = null,
    val labels: List<Label> = emptyList(),
    val assignees: List<User> = emptyList(),
    val milestone: Milestone? = null,
    val comments: Int = 0,
    val createdAt: String? = null,
    val updatedAt: String? = null,
    val closedAt: String? = null,
    val body: String? = null,
    val bodyHtml: String? = null,
    val pullRequest: PrRef? = null,
    val htmlUrl: String = "",
    val locked: Boolean = false,
    val draft: Boolean = false,
    val repositoryUrl: String? = null,
    val authorAssociation: String? = null,
    val reactions: Reactions? = null,
    @SerialName("node_id") val nodeId: String? = null,
)

@Serializable
data class Comment(
    val id: Long = 0,
    val user: User? = null,
    val body: String? = null,
    val bodyHtml: String? = null,
    val createdAt: String? = null,
    val updatedAt: String? = null,
    val authorAssociation: String? = null,
    val htmlUrl: String = "",
    val reactions: Reactions? = null,
    @SerialName("node_id") val nodeId: String? = null,
    val path: String? = null,
    val line: Int? = null,
)

@Serializable
data class PrBranch(val label: String = "", val ref: String = "", val sha: String = "", val repo: Repo? = null)

@Serializable
data class Pull(
    val id: Long = 0,
    /** GraphQL 节点 id，用于「标记为可评审」等仅 GraphQL 提供的操作 */
    val nodeId: String = "",
    val number: Int = 0,
    val title: String = "",
    val user: User? = null,
    val state: String = "open",
    val body: String? = null,
    val bodyHtml: String? = null,
    val draft: Boolean = false,
    val merged: Boolean = false,
    val mergeable: Boolean? = null,
    val mergeableState: String? = null,
    /** 非空表示已开启自动合并（所选合并方式） */
    val autoMerge: AutoMergeInfo? = null,
    val mergedAt: String? = null,
    val closedAt: String? = null,
    val createdAt: String? = null,
    val updatedAt: String? = null,
    val head: PrBranch = PrBranch(),
    val base: PrBranch = PrBranch(),
    val additions: Int = 0,
    val deletions: Int = 0,
    val changedFiles: Int = 0,
    val commits: Int = 0,
    val comments: Int = 0,
    val reviewComments: Int = 0,
    val labels: List<Label> = emptyList(),
    val htmlUrl: String = "",
    val mergedBy: User? = null,
    val requestedReviewers: List<User> = emptyList(),
    val requestedTeams: List<ReviewTeam> = emptyList(),
    val maintainerCanModify: Boolean? = null,
    val authorAssociation: String? = null,
)

@Serializable
data class ReviewTeam(val slug: String, val name: String = "")

@Serializable
data class Review(
    val id: Long = 0,
    val nodeId: String? = null,
    val user: User? = null,
    val body: String? = null,
    val bodyHtml: String? = null,
    val state: String = "",
    val submittedAt: String? = null,
)

@Serializable
data class PullReviewer(
    val user: User,
    val state: String? = null,
)

data class PullReviewerPage(
    val items: List<PullReviewer>,
    val totalCount: Int,
    val hasNextPage: Boolean,
    val endCursor: String? = null,
)

/** 审查意见（行内评论）/pulls/{n}/comments —— 与普通 Issue 评论是不同的接口 */
@Serializable
data class ReviewComment(
    val id: Long = 0,
    val nodeId: String? = null,
    /** 回复某条评论时回填的父评论 id */
    val inReplyToId: Long? = null,
    val user: User? = null,
    val body: String? = null,
    val bodyHtml: String? = null,
    val path: String? = null,
    /** 评论所在行；null 表示文件级评论或位置已失效 */
    val line: Int? = null,
    val originalLine: Int? = null,
    val side: String? = null,
    val originalSide: String? = null,
    val startLine: Int? = null,
    val startSide: String? = null,
    val originalStartLine: Int? = null,
    val commitId: String? = null,
    val originalCommitId: String? = null,
    val subjectType: String? = null,
    val diffHunk: String? = null,
    /** 位置已失效：行号对不上当前 diff（2019 年前的接口字段，老评论可能没有） */
    val position: Int? = null,
    val originalPosition: Int? = null,
    val createdAt: String? = null,
    val updatedAt: String? = null,
    val htmlUrl: String = "",
    val authorAssociation: String? = null,
    val reactions: Reactions? = null,
    // 以下三项 REST 不返回，由 GraphQL 的 reviewThreads 补充
    val resolved: Boolean = false,
    val isOutdated: Boolean = false,
    val threadId: String? = null,
) {
    val fileLevel: Boolean get() = subjectType == "file"
    /** 代码已变更，评论无法再对应到当前 diff 的行 */
    val outdated: Boolean get() = isOutdated || (!fileLevel && line == null)
}

/** 评论正文里的一段 ```suggestion 代码块 */
class Suggestion(val startLine: Int, val endLine: Int, val newText: String)

/** 评论正文按「普通 Markdown 段落 / 建议块」切分后的片段 */
sealed interface BodySegment {
    data class Text(val text: String) : BodySegment
    data class Suggest(val suggestion: Suggestion, val raw: String) : BodySegment
}

private val SUGGESTION_FENCE = Regex("^`{3,}\\s*suggestion\\s*$", RegexOption.IGNORE_CASE)
private val SUGGESTION_RANGE = Regex("""^\{-(\d+)(?:-(\d+))?#-\}$""")
private val FENCE_END = Regex("^`{3,}\\s*$")

/**
 * 把评论正文切成普通段落与建议块。
 *
 * GitHub 只识别 ```suggestion（可选带 {-起始行-结束行#-} 续行标记）这一种建议语法；
 * 建议块自身没有行号，实际作用范围由评论挂在哪一行决定。
 */
fun splitSuggestions(body: String, fallbackLine: Int = 1): List<BodySegment> {
    val lines = body.split('\n')
    val out = ArrayList<BodySegment>()
    val buffer = StringBuilder()
    var i = 0
    fun flush() {
        if (buffer.isNotEmpty()) out.add(BodySegment.Text(buffer.toString()))
        buffer.clear()
    }
    while (i < lines.size) {
        val line = lines[i]
        if (!SUGGESTION_FENCE.matches(line.trim())) {
            buffer.append(line).append('\n')
            i++
            continue
        }
        flush()
        val raw = StringBuilder(line).append('\n')
        var j = i + 1
        var start = fallbackLine
        var end = fallbackLine
        SUGGESTION_RANGE.find(lines.getOrNull(j)?.trim().orEmpty())?.let {
            start = it.groupValues[1].toIntOrNull() ?: fallbackLine
            end = it.groupValues[2].toIntOrNull() ?: start
            raw.append(lines[j]).append('\n')
            j++
        }
        val content = ArrayList<String>()
        while (j < lines.size && !FENCE_END.matches(lines[j].trim())) {
            content.add(lines[j])
            raw.append(lines[j]).append('\n')
            j++
        }
        if (j < lines.size) raw.append(lines[j]).append('\n')
        if (end < start) end = start
        out.add(BodySegment.Suggest(Suggestion(start, end, content.joinToString("\n")), raw.toString()))
        i = maxOf(j + 1, i + 1)
    }
    flush()
    return out
}

/** 检查项：把 Actions 的 check run 与旧的 commit status 统一成一行 */
@Serializable
data class CheckRun(
    val id: Long = 0,
    val name: String = "",
    val status: String? = null,
    val conclusion: String? = null,
    val startedAt: String? = null,
    val completedAt: String? = null,
    val htmlUrl: String? = null,
    val detailsUrl: String? = null,
    val output: CheckOutput? = null,
    val app: CheckApp? = null,
)

@Serializable
data class CheckOutput(val title: String? = null, val summary: String? = null, val annotationsCount: Int = 0)

@Serializable
data class CheckAnnotation(
    val path: String = "",
    val startLine: Int = 0,
    val endLine: Int = 0,
    val annotationLevel: String = "",
    val message: String = "",
    val title: String? = null,
)

@Serializable
data class CheckApp(val name: String? = null, val slug: String? = null)

@Serializable
data class CheckRuns(val totalCount: Int = 0, val checkRuns: List<CheckRun> = emptyList())

@Serializable
data class CommitStatus(
    val id: Long = 0,
    val state: String = "",
    val context: String = "",
    val description: String? = null,
    val targetUrl: String? = null,
    val createdAt: String? = null,
)

@Serializable
data class CombinedStatus(val state: String = "", val statuses: List<CommitStatus> = emptyList())

/** 检查汇总结果 */
@Serializable
class Checks(val runs: List<CheckRun>, val statuses: List<CommitStatus>) {
    val total: Int get() = runs.size + statuses.size
    val failed: Int get() = runs.count { it.conclusion in FAILED } + statuses.count { it.state in setOf("failure", "error") }
    val pending: Int get() = runs.count { it.status != "completed" } + statuses.count { it.state == "pending" }
    val passed: Int get() = maxOf(0, total - failed - pending)

    companion object {
        private val FAILED = setOf("failure", "timed_out", "startup_failure", "action_required", "cancelled")
    }
}

@Serializable
data class CommitFile(
    val filename: String = "",
    val status: String = "",
    val additions: Int = 0,
    val deletions: Int = 0,
    val changes: Int = 0,
    val patch: String? = null,
    val previousFilename: String? = null,
    val sha: String? = null,
)

@Serializable
data class GitActor(val name: String? = null, val email: String? = null, val date: String? = null)

@Serializable
data class CommitInfo(
    val message: String = "", val author: GitActor? = null, val committer: GitActor? = null,
    val commentCount: Int = 0, val tree: ShaRef? = null, val verification: CommitVerification? = null,
)

@Serializable
data class CommitVerification(val verified: Boolean = false, val reason: String? = null, val verifiedAt: String? = null)

@Serializable
data class CommitStats(val total: Int = 0, val additions: Int = 0, val deletions: Int = 0)

@Serializable
data class ShaRef(val sha: String = "", val url: String? = null)

@Serializable
data class Commit(
    val sha: String = "",
    val commit: CommitInfo = CommitInfo(),
    val author: User? = null,
    val committer: User? = null,
    val htmlUrl: String = "",
    val stats: CommitStats? = null,
    val files: List<CommitFile>? = null,
    val parents: List<ShaRef> = emptyList(),
    val repository: Repo? = null,
)

@Serializable
data class Branch(val name: String = "", val protected: Boolean = false, val commit: ShaRef = ShaRef())

@Serializable
data class Tag(val name: String = "", val commit: ShaRef = ShaRef())

@Serializable
data class GitObject(val sha: String = "", val type: String = "")

@Serializable
data class GitRef(val ref: String = "", @SerialName("object") val target: GitObject = GitObject())

/** PUT / DELETE contents 的返回：新的文件元数据（删除时为 null）和生成的提交 */
@Serializable
data class FileCommitInfo(val sha: String = "", val htmlUrl: String? = null, val message: String = "")

@Serializable
data class FileCommit(val content: Content? = null, val commit: FileCommitInfo = FileCommitInfo())

@Serializable
data class Content(
    val name: String = "",
    val path: String = "",
    val sha: String = "",
    val size: Long = 0,
    val type: String = "file",
    val downloadUrl: String? = null,
    val htmlUrl: String? = null,
    val content: String? = null,
    val encoding: String? = null,
    val submoduleGitUrl: String? = null,
)

@Serializable
data class Asset(
    val id: Long = 0,
    val name: String = "",
    val label: String? = null,
    val size: Long = 0,
    val downloadCount: Int = 0,
    val browserDownloadUrl: String = "",
    val contentType: String? = null,
    val createdAt: String? = null,
    val updatedAt: String? = null,
    val uploader: User? = null,
    val digest: String? = null,
)

@Serializable
data class Release(
    val id: Long = 0,
    val tagName: String = "",
    val name: String? = null,
    val body: String? = null,
    val bodyHtml: String? = null,
    val draft: Boolean = false,
    val prerelease: Boolean = false,
    val createdAt: String? = null,
    val publishedAt: String? = null,
    val author: User? = null,
    val assets: List<Asset> = emptyList(),
    val htmlUrl: String = "",
    val targetCommitish: String? = null,
    val discussionUrl: String? = null,
)

/** 新建 / 编辑 Release 的表单内容；target 为新标签指向的分支或提交 */
data class ReleaseEdit(
    val tag: String,
    val target: String?,
    val title: String,
    val notes: String,
    val draft: Boolean,
    val prerelease: Boolean,
    val latest: Boolean,
)

@Serializable
data class ReleaseNotes(val name: String = "", val body: String = "")

@Serializable
data class Subject(val title: String = "", val url: String? = null, val latestCommentUrl: String? = null, val type: String = "")

@Serializable
data class Notification(
    val id: String = "",
    val unread: Boolean = false,
    val reason: String = "",
    val updatedAt: String? = null,
    val subject: Subject = Subject(),
    val repository: Repo = Repo(),
)

@Serializable
data class Run(
    val id: Long = 0,
    @SerialName("node_id") val nodeId: String? = null,
    val name: String? = null,
    val displayTitle: String? = null,
    val headBranch: String? = null,
    val headSha: String = "",
    val event: String = "",
    val status: String? = null,
    val conclusion: String? = null,
    val runNumber: Int = 0,
    val runAttempt: Int = 1,
    val createdAt: String? = null,
    val updatedAt: String? = null,
    val runStartedAt: String? = null,
    val actor: User? = null,
    val htmlUrl: String = "",
    val workflowId: Long = 0,
    val path: String? = null,
)

@Serializable
data class Runs(val totalCount: Int = 0, val workflowRuns: List<Run> = emptyList())

@Serializable
data class Step(val name: String = "", val status: String = "", val conclusion: String? = null, val number: Int = 0, val startedAt: String? = null, val completedAt: String? = null)

@Serializable
data class Job(
    val id: Long = 0,
    val runId: Long = 0,
    val name: String = "",
    val status: String = "",
    val conclusion: String? = null,
    val startedAt: String? = null,
    val completedAt: String? = null,
    val steps: List<Step> = emptyList(),
    val htmlUrl: String? = null,
    val labels: List<String> = emptyList(),
    val runnerName: String? = null,
    val runAttempt: Int = 0,
    val headSha: String? = null,
)

@Serializable
data class Jobs(val totalCount: Int = 0, val jobs: List<Job> = emptyList())

@Serializable
data class Workflow(val id: Long = 0, val name: String = "", val path: String = "", val state: String = "", val htmlUrl: String = "")

@Serializable
data class Environment(val name: String = "")

@Serializable
data class Environments(val totalCount: Int = 0, val environments: List<Environment> = emptyList())

@Serializable
data class Workflows(val totalCount: Int = 0, val workflows: List<Workflow> = emptyList())

@Serializable
data class Artifact(val id: Long = 0, val name: String = "", val sizeInBytes: Long = 0, val expired: Boolean = false, val createdAt: String? = null, val digest: String? = null)

@Serializable
data class Artifacts(val totalCount: Int = 0, val artifacts: List<Artifact> = emptyList())

@Serializable
data class SearchResult<T>(val totalCount: Int = 0, val incompleteResults: Boolean = false, val items: List<T> = emptyList())

@Serializable
data class Org(
    val login: String = "",
    val id: Long = 0,
    val avatarUrl: String = "",
    val description: String? = null,
    val name: String? = null,
    val blog: String? = null,
    val location: String? = null,
    val email: String? = null,
    val company: String? = null,
    val twitterUsername: String? = null,
    val billingEmail: String? = null,
    val publicRepos: Int = 0,
    val followers: Int = 0,
    val htmlUrl: String? = null,
    val totalPrivateRepos: Int? = null,
    val isVerified: Boolean = false,
)

@Serializable
data class Invitation(
    val id: Long = 0,
    val repository: Repo = Repo(),
    val inviter: User? = null,
    val invitee: User? = null,
    val permissions: String = "",
    val createdAt: String? = null,
    val expired: Boolean = false,
)

@Serializable
data class OrgMembership(val state: String = "", val role: String = "", val organization: Org = Org())

@Serializable
data class EventActor(val login: String = "", val displayLogin: String? = null, val avatarUrl: String = "") {
    init {
        ImageContent.rememberAvatarAlias(login, avatarUrl)
    }
}

@Serializable
data class EventRepo(val name: String = "")

@Serializable
data class Event(
    val id: String = "",
    val type: String? = null,
    val actor: EventActor = EventActor(),
    val repo: EventRepo = EventRepo(),
    val payload: JsonObject = JsonObject(emptyMap()),
    val public: Boolean = true,
    val createdAt: String? = null,
)

@Serializable
data class TrafficPoint(val timestamp: String = "", val count: Int = 0, val uniques: Int = 0)

@Serializable
data class Traffic(val count: Int = 0, val uniques: Int = 0, val views: List<TrafficPoint>? = null, val clones: List<TrafficPoint>? = null)

@Serializable
data class Referrer(val referrer: String = "", val count: Int = 0, val uniques: Int = 0)

@Serializable
data class PopularPath(val path: String = "", val title: String = "", val count: Int = 0, val uniques: Int = 0)

@Serializable
data class WeekActivity(val days: List<Int> = emptyList(), val total: Int = 0, val week: Long = 0)

@Serializable
data class GistFile(val filename: String = "", val type: String? = null, val language: String? = null, val rawUrl: String = "", val size: Long = 0, val content: String? = null, val truncated: Boolean = false)

@Serializable
data class Gist(
    val id: String = "",
    val description: String? = null,
    val htmlUrl: String = "",
    val files: Map<String, GistFile> = emptyMap(),
    val public: Boolean = true,
    val createdAt: String? = null,
    val updatedAt: String? = null,
    val owner: User? = null,
    val comments: Int = 0,
)

@Serializable
data class RateItem(val limit: Int = 0, val remaining: Int = 0, val reset: Long = 0, val used: Int = 0)

@Serializable
data class RateLimit(val resources: Map<String, RateItem> = emptyMap())

@Serializable
data class ActionsBilling(
    val totalMinutesUsed: Int = 0,
    val totalPaidMinutesUsed: Int = 0,
    val includedMinutes: Int = 0,
    val minutesUsedBreakdown: Map<String, Int> = emptyMap(),
)

@Serializable
data class SharedStorageBilling(
    val daysLeftInBillingCycle: Int = 0,
    val estimatedPaidStorageForMonth: Double = 0.0,
    val estimatedStorageForMonth: Double = 0.0,
)

@Serializable
data class PackagesBilling(
    val totalGigabytesBandwidthUsed: Double = 0.0,
    val totalPaidGigabytesBandwidthUsed: Double = 0.0,
    val includedGigabytesBandwidth: Double = 0.0,
)

@Serializable
data class BillingUsageItem(
    val date: String = "",
    val product: String = "",
    val sku: String = "",
    val unitType: String = "",
    val quantity: Double = 0.0,
    val pricePerUnit: Double = 0.0,
    val grossAmount: Double = 0.0,
    val discountAmount: Double = 0.0,
    val netAmount: Double = 0.0,
    val repositoryName: String = "",
)

@Serializable
data class BillingUsageReport(
    val user: String? = null,
    val usageItems: List<BillingUsageItem> = emptyList(),
)

data class BillingUsage(
    val actions: ActionsBilling? = null,
    val storage: SharedStorageBilling? = null,
    val packages: PackagesBilling? = null,
    val unavailableReason: String? = null,
    val needsWebSession: Boolean = false,
    val needsWebExtract: Boolean = false,
    val items: List<BillingUsageItem> = emptyList(),
    val planName: String? = null,
) {
    companion object {
        fun planIncludedActionsMinutes(planName: String?): Int =
            if (planName?.contains("pro", ignoreCase = true) == true) 3000 else 2000

        fun planIncludedPackagesGb(planName: String?): Double =
            if (planName?.contains("pro", ignoreCase = true) == true) 10.0 else 1.0

        fun fromEnhancedReport(report: BillingUsageReport, planName: String? = null): BillingUsage {
            val actionsItems = report.usageItems.filter { it.product.contains("action", ignoreCase = true) }
            val storageItems = report.usageItems.filter { it.product.contains("storage", ignoreCase = true) }
            val packageItems = report.usageItems.filter { it.product.contains("package", ignoreCase = true) }

            val totalMinutes = actionsItems.sumOf { it.quantity }.toInt()
            val paidMinutes = actionsItems.sumOf {
                if (it.netAmount > 0 && it.pricePerUnit > 0) (it.netAmount / it.pricePerUnit).toInt() else 0
            }
            val breakdown = actionsItems
                .groupBy {
                    it.sku.removePrefix("Actions ").removePrefix("actions ").trim().uppercase().ifBlank { "OTHER" }
                }
                .mapValues { (_, items) -> items.sumOf { it.quantity }.toInt() }
                .filterValues { it > 0 }

            val actions = ActionsBilling(
                totalMinutesUsed = totalMinutes,
                totalPaidMinutesUsed = paidMinutes,
                includedMinutes = planIncludedActionsMinutes(planName),
                minutesUsedBreakdown = breakdown,
            )

            val storageGb = storageItems.sumOf { item ->
                if (item.unitType.contains("hour", ignoreCase = true)) item.quantity / (24.0 * 30.0) else item.quantity
            }
            val storage = if (storageItems.isNotEmpty() || !planName.isNullOrBlank()) {
                SharedStorageBilling(
                    daysLeftInBillingCycle = daysLeftInCurrentMonth(),
                    estimatedStorageForMonth = ((storageGb * 100.0).toInt() / 100.0),
                )
            } else null

            val packagesUsed = packageItems.sumOf { it.quantity }
            val packages = if (packageItems.isNotEmpty() || !planName.isNullOrBlank()) {
                PackagesBilling(
                    totalGigabytesBandwidthUsed = ((packagesUsed * 100.0).toInt() / 100.0),
                    includedGigabytesBandwidth = planIncludedPackagesGb(planName),
                )
            } else null

            return BillingUsage(
                actions = actions,
                storage = storage,
                packages = packages,
                items = report.usageItems,
                planName = planName,
            )
        }

        private fun daysLeftInCurrentMonth(): Int {
            val today = java.time.LocalDate.now(java.time.ZoneOffset.UTC)
            return (today.lengthOfMonth() - today.dayOfMonth).coerceAtLeast(0)
        }
    }
}

// ---------- GraphQL（camelCase，用 Api.plain 解析） ----------

@Serializable
data class ContribDay(val date: String = "", val contributionCount: Int = 0, val contributionLevel: String = "NONE", val weekday: Int = 0)

@Serializable
data class ContribWeek(val contributionDays: List<ContribDay> = emptyList())

@Serializable
data class ContribCalendar(val totalContributions: Int = 0, val weeks: List<ContribWeek> = emptyList())

@Serializable
data class GqlRepoRef(val nameWithOwner: String = "", val isPrivate: Boolean = false)

@Serializable
data class GqlCount(val totalCount: Int = 0)

@Serializable
data class RepoContrib(val repository: GqlRepoRef = GqlRepoRef(), val contributions: GqlCount = GqlCount())

@Serializable
data class Contributions(
    val contributionYears: List<Int> = emptyList(),
    val totalCommitContributions: Int = 0,
    val totalIssueContributions: Int = 0,
    val totalPullRequestContributions: Int = 0,
    val totalPullRequestReviewContributions: Int = 0,
    val totalRepositoryContributions: Int = 0,
    val restrictedContributionsCount: Int = 0,
    val contributionCalendar: ContribCalendar = ContribCalendar(),
    val commitContributionsByRepository: List<RepoContrib> = emptyList(),
)

@Serializable
data class GqlLang(val name: String = "", val color: String? = null)

@Serializable
data class GqlOwner(val login: String = "", val avatarUrl: String = "")

@Serializable
data class PinnedRepo(
    val name: String = "",
    val owner: GqlOwner = GqlOwner(),
    val description: String? = null,
    val stargazerCount: Int = 0,
    val forkCount: Int = 0,
    val isPrivate: Boolean = false,
    val primaryLanguage: GqlLang? = null,
    val id: String = "",
)

/** 对应官方 `ProfileItemShowcase`：`hasPinnedItems = true` 为手动置顶仓库，`false` 为 GitHub 自动精选的热门仓库。 */
@Serializable
data class ProfileShowcase(
    val hasPinnedItems: Boolean = false,
    val items: List<PinnedRepo> = emptyList(),
)
