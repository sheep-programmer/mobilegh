package com.mobilegh.data

import kotlinx.serialization.Serializable
import com.mobilegh.i18n.tr
import com.mobilegh.i18n.trf
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import java.time.Instant

/** REST timeline payload. Unknown GitHub event fields are deliberately ignored. */
@Serializable
data class IssueTimelineEvent(
    val id: Long = 0,
    val nodeId: String? = null,
    val event: String = "",
    val actor: User? = null,
    val author: GitActor? = null,
    val createdAt: String? = null,
    val commitId: String? = null,
    val commitUrl: String? = null,
    val message: String? = null,
    val source: JsonObject? = null,
    val rename: TimelineRename? = null,
    val label: Label? = null,
    val assignee: User? = null,
    val milestone: Milestone? = null,
    val requestedReviewer: User? = null,
    val requestedTeam: ReviewTeam? = null,
    val review: TimelineReview? = null,
    val dismissedReview: TimelineReview? = null,
    val ref: String? = null,
    val stateReason: String? = null,
)

typealias TimelineEvent = IssueTimelineEvent

@Serializable
data class TimelineRename(val from: String = "", val to: String = "")

@Serializable
data class TimelineReview(
    val id: Long = 0,
    val user: User? = null,
    val state: String? = null,
    val body: String? = null,
)

/** Normalised information extracted from the nested `source` object of cross-references. */
data class TimelineCrossReference(
    val repo: String,
    val number: Int,
    val title: String,
    val state: String,
    val isPull: Boolean,
    val htmlUrl: String? = null,
)

fun IssueTimelineEvent.crossReference(): TimelineCrossReference? {
    val issue = source?.get("issue") as? JsonObject ?: source ?: return null
    val repository = (issue["repository"] as? JsonObject)
    val repo = repository?.get("full_name")?.jsonPrimitive?.contentOrNull
        ?: repository?.get("fullName")?.jsonPrimitive?.contentOrNull
        ?: issue["repository_url"]?.jsonPrimitive?.contentOrNull?.substringAfter("/repos/")
        ?: ""
    val number = issue["number"]?.jsonPrimitive?.intOrNull ?: 0
    if (number <= 0) return null
    return TimelineCrossReference(
        repo = repo,
        number = number,
        title = issue["title"]?.jsonPrimitive?.contentOrNull.orEmpty(),
        state = issue["state"]?.jsonPrimitive?.contentOrNull.orEmpty(),
        isPull = issue["pull_request"] != null || issue["pullRequest"] != null,
        htmlUrl = issue["html_url"]?.jsonPrimitive?.contentOrNull ?: issue["htmlUrl"]?.jsonPrimitive?.contentOrNull,
    )
}

/** Events which have a rich card elsewhere in the conversation. */
fun IssueTimelineEvent.isDuplicateConversationEvent(): Boolean =
    event.equals("commented", true) || event.equals("reviewed", true)

/** The issue only describes the most recent close. Earlier closes may have different reasons. */
internal fun IssueTimelineEvent.closeReason(issue: Issue): String? {
    if (!event.equals("closed", true)) return null
    return stateReason ?: issue.stateReason?.takeIf {
        issue.state == "closed" && !createdAt.isNullOrBlank() && createdAt == issue.closedAt
    }
}

/** A stable, UI-friendly summary for compact timeline rows. */
fun IssueTimelineEvent.summary(reason: String? = stateReason, isPull: Boolean = false): String = when (event.lowercase()) {
    "committed" -> message?.lineSequence()?.firstOrNull().orEmpty().ifBlank { commitId.orEmpty() }
    "head_ref_force_pushed" -> trf("强制推送了提交 {0}", commitId.orEmpty().take(10)).trim()
    "cross-referenced" -> crossReference()?.let { trf("引用了 #{0} {1}", it.number, it.title) } ?: tr("引用了其他议题")
    "referenced" -> trf("引用了提交 {0}", commitId.orEmpty().take(10)).trim()
    "renamed" -> trf("将名称从 {0} 改为 {1}", rename?.from.orEmpty(), rename?.to.orEmpty()).trim()
    "labeled" -> trf("添加了标签 {0}", label?.name.orEmpty()).trim()
    "unlabeled" -> trf("移除了标签 {0}", label?.name.orEmpty()).trim()
    "assigned" -> trf("指派给 {0}", assignee?.login.orEmpty()).trim()
    "unassigned" -> trf("取消指派 {0}", assignee?.login.orEmpty()).trim()
    "milestoned" -> trf("添加了里程碑 {0}", milestone?.title.orEmpty()).trim()
    "demilestoned" -> trf("移除了里程碑 {0}", milestone?.title.orEmpty()).trim()
    "closed" -> when {
        isPull -> tr("关闭了此 PR")
        reason == "completed" -> tr("将此议题标记为已完成")
        reason == "not_planned" -> tr("以「不计划处理」关闭了此议题")
        reason == "duplicate" -> tr("将此议题标记为重复")
        else -> tr("关闭了此议题")
    }
    "reopened" -> if (isPull) tr("重新开启了此 PR") else tr("重新开启了此议题")
    "merged" -> tr("合并了此 PR")
    "locked" -> tr("锁定了对话")
    "unlocked" -> tr("解锁了对话")
    "pinned" -> tr("置顶了此议题")
    "unpinned" -> tr("取消置顶了此议题")
    "transferred" -> tr("转移了此议题")
    "convert_to_draft" -> tr("将 PR 转为草稿")
    "ready_for_review" -> tr("将 PR 标记为可审查")
    "review_requested" -> tr("请求了审查")
    "review_request_removed" -> tr("移除了审查请求")
    "review_dismissed" -> tr("驳回了审查")
    "head_ref_deleted" -> tr("删除了源分支")
    "head_ref_restored" -> tr("恢复了源分支")
    else -> trf("更新了时间线：{0}", event.replace('_', ' '))
}

sealed interface IssueTimelineEntry {
    val createdAt: String?
    data class Comment(val value: com.mobilegh.data.Comment) : IssueTimelineEntry { override val createdAt get() = value.createdAt }
    data class Review(val value: com.mobilegh.data.Review) : IssueTimelineEntry { override val createdAt get() = value.submittedAt }
    data class Event(val value: IssueTimelineEvent, val ordinal: Int = 0) : IssueTimelineEntry { override val createdAt get() = value.createdAt }
}

/** Chronologically merges REST comments, submitted reviews and timeline events. */
fun mergeIssueTimeline(
    comments: List<Comment>,
    reviews: List<Review>,
    events: List<IssueTimelineEvent>,
): List<IssueTimelineEntry> {
    val rows = ArrayList<IssueTimelineEntry>(comments.size + reviews.size + events.size)
    val commentIds = HashSet<Long>()
    val reviewIds = HashSet<Long>()
    val eventIds = HashSet<Long>()
    comments.forEach { if (commentIds.add(it.id)) rows += IssueTimelineEntry.Comment(it) }
    reviews.forEach {
        if (!it.state.equals("PENDING", true) && reviewIds.add(it.id)) rows += IssueTimelineEntry.Review(it)
    }
    events.forEachIndexed { index, event ->
        if (!event.isDuplicateConversationEvent() && (event.id == 0L || eventIds.add(event.id))) {
            rows += IssueTimelineEntry.Event(event, index)
        }
    }
    // Stable sort keeps comments before reviews before events on ties. Parse each timestamp once.
    val times = HashMap<String, Instant>()
    rows.sortBy { row ->
        row.createdAt?.let { times.getOrPut(it) { runCatching { Instant.parse(it) }.getOrDefault(Instant.MIN) } } ?: Instant.MIN
    }
    return rows
}

internal fun shouldSeekComment(id: Long?, comments: List<Comment>, reviews: List<Review>): Boolean =
    id != null && comments.none { it.id == id } && reviews.none { it.id == id }

internal fun commentWarmupWindow(comments: List<Comment>, previousSize: Int): List<String> {
    val start = previousSize.takeIf { it in 0..comments.size } ?: 0
    return comments.subList(start, minOf(comments.size, start + 24)).mapNotNull { it.bodyHtml }
}
