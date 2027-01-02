package com.mobilegh.ui.screens

import androidx.activity.compose.BackHandler
import com.mobilegh.ui.aboveNavigation
import com.mobilegh.ui.components.Skeleton
import com.mobilegh.ui.components.GhProgressBar
import com.mobilegh.ui.components.ScrollbarLazyColumn
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.mobilegh.ui.components.GhField
import com.mobilegh.ui.components.SectionActionChip
import com.mobilegh.ui.components.SwitchRow
import com.mobilegh.ui.components.verticalScrollWithBar
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mobilegh.R
import com.mobilegh.data.GitHub
import com.mobilegh.data.Notification
import com.mobilegh.data.ThreadApi
import java.time.Instant
import com.mobilegh.data.Session
import com.mobilegh.data.LocalNotifications
import com.mobilegh.data.NotificationStore
import com.mobilegh.nav.Links
import com.mobilegh.data.GitLinks
import com.mobilegh.nav.LocalEntry
import com.mobilegh.nav.LocalNav
import com.mobilegh.nav.Screen
import com.mobilegh.nav.Tab
import com.mobilegh.nav.act
import com.mobilegh.nav.friendly
import com.mobilegh.nav.rememberBrowsePager
import com.mobilegh.nav.retain
import com.mobilegh.ui.Badges
import com.mobilegh.ui.components.Avatar
import com.mobilegh.ui.components.Chips
import com.mobilegh.ui.components.GhButton
import com.mobilegh.ui.components.IconChipOption
import com.mobilegh.ui.components.IconChips
import com.mobilegh.ui.components.rememberTick
import com.mobilegh.ui.components.Counter
import com.mobilegh.ui.components.Dropdown
import com.mobilegh.ui.components.EmptyState
import com.mobilegh.ui.components.GhDialog
import com.mobilegh.ui.components.HDivider
import com.mobilegh.ui.components.InlineError
import com.mobilegh.ui.components.Loading
import com.mobilegh.ui.components.MdText
import com.mobilegh.ui.components.MenuAction
import com.mobilegh.ui.components.MoreMenu
import com.mobilegh.ui.components.MultiSelectDropdown
import com.mobilegh.ui.components.MultiSelectOption
import com.mobilegh.ui.components.inferActionIcon
import com.mobilegh.ui.components.Oc
import com.mobilegh.ui.components.OcButton
import com.mobilegh.ui.components.Page
import com.mobilegh.ui.components.fastScrollToTop
import com.mobilegh.ui.components.PagedList
import com.mobilegh.ui.components.Pill
import com.mobilegh.ui.components.boxedItems
import com.mobilegh.ui.components.relTime
import com.mobilegh.ui.components.rememberCtx
import com.mobilegh.ui.components.toast
import com.mobilegh.ui.theme.Gh
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeout
import com.mobilegh.i18n.tr
import com.mobilegh.i18n.trc
import com.mobilegh.i18n.trf

// ---------------- 文案映射 ----------------

val NOTIF_TYPE_OPTIONS = listOf(
    MultiSelectOption("Issue", "Issue", R.drawable.oc_issue_opened),
    MultiSelectOption("PullRequest", "Pull Request", R.drawable.oc_git_pull_request),
    MultiSelectOption("WorkflowRun", "Actions", R.drawable.oc_play),
    MultiSelectOption("Discussion", tr("讨论"), R.drawable.oc_comment_discussion),
    MultiSelectOption("Release", "Release", R.drawable.oc_tag),
    MultiSelectOption("Commit", "Commit", R.drawable.oc_git_commit),
)

internal fun matchNotifType(n: Notification, key: String?): Boolean = when (key) {
    null -> true
    "issues_prs" -> n.subject.type in setOf("Issue", "PullRequest")
    "WorkflowRun" -> n.subject.type in setOf("CheckSuite", "WorkflowRun")
    else -> n.subject.type == key
}

internal fun matchNotifFilters(
    n: Notification,
    selectedTypes: Set<String>,
    selectedReasons: Set<String>,
    selectedRepos: Set<String>,
    selectedOrganizations: Set<String> = emptySet(),
): Boolean = (selectedTypes.isEmpty() || selectedTypes.any { matchNotifType(n, it) }) &&
    (selectedReasons.isEmpty() || n.reason in selectedReasons) &&
    (selectedRepos.isEmpty() || n.repository.fullName in selectedRepos) &&
    (selectedOrganizations.isEmpty() || n.organizationLogin()?.lowercase() in selectedOrganizations)

private fun Notification.organizationLogin(): String? = repository.owner
    .takeIf { it.type == "Organization" }?.login?.takeIf { it.isNotBlank() }

internal fun notificationOrganizationOptions(items: List<Notification>, selected: Set<String>): List<MultiSelectOption> {
    val logins = buildMap {
        items.forEach { n -> n.organizationLogin()?.let { putIfAbsent(it.lowercase(), it) } }
        selected.forEach { putIfAbsent(it, it) }
    }
    return logins.toSortedMap().map { (id, login) -> MultiSelectOption(id, login, R.drawable.oc_organization) }
}

private data class NotificationReason(val icon: Int, val label: () -> String)

private val NOTIFICATION_REASONS = mapOf(
    "assign" to NotificationReason(R.drawable.oc_person) { tr("被指派") },
    "mention" to NotificationReason(R.drawable.oc_mention) { tr("被提及") },
    "review_requested" to NotificationReason(R.drawable.oc_eye) { tr("评审请求") },
    "author" to NotificationReason(R.drawable.oc_pencil) { tr("作者") },
    "comment" to NotificationReason(R.drawable.oc_comment) { trc("评论", "reason") },
    "team_mention" to NotificationReason(R.drawable.oc_people) { tr("团队提及") },
    "state_change" to NotificationReason(R.drawable.oc_git_commit) { tr("状态变化") },
    "ci_activity" to NotificationReason(R.drawable.oc_play) { tr("CI 活动") },
    "security_alert" to NotificationReason(R.drawable.oc_shield_lock) { tr("安全告警") },
    "subscribed" to NotificationReason(R.drawable.oc_bell) { tr("订阅") },
    "invitation" to NotificationReason(R.drawable.oc_mail) { tr("邀请") },
    "manual" to NotificationReason(R.drawable.oc_bell) { tr("手动订阅") },
    "approval_requested" to NotificationReason(R.drawable.oc_eye) { tr("等待批准") },
    "agent_session_finished" to NotificationReason(R.drawable.oc_check) { tr("Copilot 代理会话已完成") },
    "member_feature_requested" to NotificationReason(R.drawable.oc_organization) { tr("组织成员申请启用功能") },
    "security_advisory_credit" to NotificationReason(R.drawable.oc_shield_lock) { tr("安全公告贡献致谢") },
)

internal fun notificationReasonOptions(items: List<Notification>, selected: Set<String>): List<MultiSelectOption> {
    val discovered = (items.map { it.reason } + selected).filter { it.isNotBlank() }.toSortedSet()
    return (NOTIFICATION_REASONS.keys + discovered).map { id ->
        MultiSelectOption(id, reasonZh(id), NOTIFICATION_REASONS[id]?.icon ?: R.drawable.oc_bell)
    }
}

/** 需要优先处理的提及类原因：Pill 用强调色 */
private val REASON_ATTENTION = setOf("assign", "mention", "team_mention", "review_requested")

private fun reasonZh(r: String) = NOTIFICATION_REASONS[r]?.label?.invoke() ?: r

private fun subjectTypeZh(type: String) = when (type) {
    "Issue" -> "Issue"
    "PullRequest" -> "Pull Request"
    "Release" -> "Release"
    "Commit" -> "Commit"
    "Discussion" -> tr("讨论")
    "CheckSuite", "WorkflowRun" -> "Actions"
    "RepositoryInvitation" -> tr("仓库邀请")
    "RepositoryVulnerabilityAlert", "RepositoryDependabotAlertsThread" -> tr("安全告警")
    else -> type
}

private fun subjectIcon(type: String) = when (type) {
    "Issue" -> R.drawable.oc_issue_opened
    "PullRequest" -> R.drawable.oc_git_pull_request
    "Release" -> R.drawable.oc_tag
    "Commit" -> R.drawable.oc_git_commit
    "Discussion" -> R.drawable.oc_comment_discussion
    "CheckSuite", "WorkflowRun" -> R.drawable.oc_play
    "RepositoryInvitation" -> R.drawable.oc_mail
    "RepositoryVulnerabilityAlert", "RepositoryDependabotAlertsThread" -> R.drawable.oc_shield_lock
    else -> R.drawable.oc_bell
}

/** 从 subject.url 取 #编号（仅 issue / PR 有） */
private val SUBJECT_NUMBER = Regex("/+\\d+$")

private fun subjectNumber(n: Notification): Int? =
    SUBJECT_NUMBER.find(n.subject.url.orEmpty())?.value?.trimStart('/')?.toIntOrNull()

/** REST and GraphQL can use different ids for the same notification thread. */
internal fun notificationThreadKey(n: Notification): String = com.mobilegh.data.notificationThreadKey(n)

internal fun isNotificationVisibleInFilter(
    n: Notification,
    filter: Int,
    readIds: Set<String>,
    markedUnreadIds: Set<String>,
    readAt: Map<String, String> = emptyMap(),
    readThreads: Map<String, String> = emptyMap(),
): Boolean = filter != 0 || n.id in markedUnreadIds ||
    (n.unread && !com.mobilegh.data.isLocallyReadEffective(n, readIds, readAt, readThreads))

// ---------------- 本机状态 ----------------

/**
 * 通知列表的本地状态。
 * GitHub 的 REST 只提供「标为已读」（PATCH）与「完成」（DELETE）；
 * 标为未读、取消完成、已完成列表都没有服务端接口，只能保存在本机。
 * 实例放在页面 Entry 的 bag 里，切走再回来不会丢。
 */
internal class NotifState(saved: LocalNotifications) {
    val known = mutableStateListOf<Notification>().apply { addAll(saved.known) }
    /** 服务端仍为 unread，但本机已点开或标为已读 */
    val read = mutableStateListOf<String>().apply { addAll(saved.read) }
    val readAt = mutableStateMapOf<String, String>().apply { putAll(saved.readAt) }
    val readThreads = mutableStateMapOf<String, String>().apply { putAll(saved.readThreads) }

    /** 服务端已是已读，本机又改回未读 */
    val markedUnread = mutableStateListOf<String>().apply { addAll(saved.unread) }

    /** 已完成：不再出现在收件箱里 */
    val done = mutableStateListOf<String>().apply { addAll(saved.done.map { it.id }) }

    /** 已完成条目本身，供「已完成」视图使用 */
    val doneItems = mutableStateListOf<Notification>().apply { addAll(saved.done) }
    val doneAt = mutableStateMapOf<String, String>().apply { putAll(saved.doneAt) }

    /** 本机刚取消订阅 / 忽略的线程（仅用于显示「已取消订阅」图标） */
    val unsubscribed = mutableStateListOf<String>()

    /** 本机忽略过的线程（持久化）：只有这里的线程才提供「恢复订阅」 */
    val ignored = mutableStateListOf<String>().apply { addAll(saved.ignored) }

    /** 正在等撤销窗口结束的「完成」操作：id -> 撤销所需信息 */
    val pending = mutableStateMapOf<String, Pending>()

    val writing = mutableStateMapOf<String, Boolean>()

    var busyLabel by mutableStateOf<String?>(null)
    var busyDone by mutableIntStateOf(0)
    /** 0 表示总数未知（如「全部标为已读」），进度条按不确定状态显示 */
    var busyTotal by mutableIntStateOf(0)
    /** 用户点了批量操作的「取消」：正在进行的请求会完成，之后的条目不再发起 */
    var busyCancelRequested by mutableStateOf(false)

    class Pending(
        val wasRead: Boolean,
        val wasUnread: Boolean,
        val prevReadAt: String? = null,
        val prevReadThreadAt: String? = null,
        val threadKey: String? = null,
    ) {
        var job: Job? = null
        var committing by mutableStateOf(false)
    }

    // 可见行、分组头、未读计数共用索引。列表仍保留写入顺序，供保存最近的本机记录。
    val readIds by derivedStateOf { read.toList().toHashSet() }
    val markedUnreadIds by derivedStateOf { markedUnread.toList().toHashSet() }
    val doneIds by derivedStateOf { done.toList().toHashSet() }
    val doneThreadKeys by derivedStateOf { doneItems.toList().mapTo(HashSet(), ::notificationThreadKey) }
    val doneItemUpdatedAtByKey by derivedStateOf { doneItems.toList().associate { notificationThreadKey(it) to it.updatedAt } }

    fun isDone(n: Notification): Boolean =
        com.mobilegh.data.isLocallyDoneEffective(n, doneIds, doneThreadKeys, doneAt.toMap(), doneItemUpdatedAtByKey)

    fun isRead(n: Notification): Boolean =
        com.mobilegh.data.isLocallyReadEffective(n, readIds, readAt.toMap(), readThreads.toMap())

    fun unread(n: Notification): Boolean =
        !isDone(n) && (n.id in markedUnreadIds || (n.unread && !isRead(n)))

    fun markMany(items: List<Notification>, asRead: Boolean) {
        val ids = items.mapTo(LinkedHashSet()) { it.id }
        val (add, remove) = if (asRead) read to markedUnread else markedUnread to read
        remove.removeAll(ids)
        ids.removeAll(add.toList().toSet())
        add.addAll(ids)
        if (asRead) {
            items.forEach { n ->
                val ts = n.updatedAt?.takeIf { it.isNotBlank() }
                if (ts != null) {
                    readAt[n.id] = com.mobilegh.data.latestNotificationTimestamp(readAt[n.id], ts) ?: ts
                    val key = notificationThreadKey(n)
                    readThreads[key] = com.mobilegh.data.latestNotificationTimestamp(readThreads[key], ts) ?: ts
                }
            }
        } else {
            items.forEach { n ->
                readAt.remove(n.id)
                readThreads.remove(notificationThreadKey(n))
            }
        }
    }

    fun snapshot(): LocalNotifications {
        val undo = pending.toMap()
        val pendingKeys = undo.values.mapNotNull { it.threadKey }.toSet()
        fun ids(list: List<String>, restore: (Pending) -> Boolean): List<String> =
            if (undo.isEmpty()) list.takeLast(5000)
            else (list.filterNot { it in undo } + undo.filterValues(restore).keys).takeLast(5000)
        val snapReadAt = LinkedHashMap<String, String>()
        readAt.forEach { (k, v) -> if (k !in undo) snapReadAt[k] = v }
        undo.forEach { (id, p) -> if (p.prevReadAt != null) snapReadAt[id] = p.prevReadAt }
        val snapReadThreads = LinkedHashMap<String, String>()
        readThreads.forEach { (k, v) -> if (k !in pendingKeys) snapReadThreads[k] = v }
        undo.values.forEach { p -> if (p.threadKey != null && p.prevReadThreadAt != null) snapReadThreads[p.threadKey] = p.prevReadThreadAt }
        val snapDoneAt = LinkedHashMap<String, String>()
        doneAt.forEach { (k, v) -> if (k !in undo && k !in pendingKeys) snapDoneAt[k] = v }
        return LocalNotifications(
            read = ids(read.toList()) { it.wasRead },
            unread = ids(markedUnread.toList()) { it.wasUnread },
            done = doneItems.toList().asSequence().filterNot { it.id in undo }.take(500).toList(),
            known = known.toList(),
            ignored = ignored.toList(),
            readAt = snapReadAt,
            doneAt = snapDoneAt,
            readThreads = snapReadThreads,
        )
    }

    fun markRead(id: String) {
        markedUnread.remove(id)
        if (id !in read) read.add(id)
    }

    fun markRead(n: Notification) {
        markRead(n.id)
        val ts = n.updatedAt?.takeIf { it.isNotBlank() } ?: Instant.now().toString()
        readAt[n.id] = com.mobilegh.data.latestNotificationTimestamp(readAt[n.id], ts) ?: ts
        val key = notificationThreadKey(n)
        readThreads[key] = com.mobilegh.data.latestNotificationTimestamp(readThreads[key], ts) ?: ts
    }

    fun markUnread(id: String) {
        if (id !in markedUnread) markedUnread.add(id)
        read.remove(id)
        readAt.remove(id)
    }

    fun markUnread(n: Notification) {
        markUnread(n.id)
        readThreads.remove(notificationThreadKey(n))
    }

    /** 撤销一次「完成」：按 ID 与规范化线程键同时清理本地 REST/GraphQL 副本，避免撤销后残留幽灵项 */
    fun restore(id: String) {
        val existing = doneItems.firstOrNull { it.id == id }
        val p = pending.remove(id)
        val key = p?.threadKey ?: existing?.let(::notificationThreadKey)
        purgeDone(id, key)
        read.remove(id)
        readAt.remove(id)
        if (key != null) readThreads.remove(key)
        markedUnread.remove(id)
        if (p != null) {
            if (p.wasRead) read.add(id)
            if (p.wasUnread) markedUnread.add(id)
            if (p.prevReadAt != null) readAt[id] = p.prevReadAt
            if (key != null && p.prevReadThreadAt != null) readThreads[key] = p.prevReadThreadAt
        }
    }

    fun restore(n: Notification) {
        val key = notificationThreadKey(n)
        val matchingIds = doneItems.filter { it.id == n.id || notificationThreadKey(it) == key }.map { it.id } + n.id
        var restoredPending: Pending? = null
        matchingIds.distinct().forEach { mid ->
            pending.remove(mid)?.let { if (restoredPending == null) restoredPending = it }
            read.remove(mid)
            readAt.remove(mid)
            markedUnread.remove(mid)
        }
        purgeDone(n.id, key)
        readThreads.remove(key)
        val p = restoredPending
        if (p != null) {
            if (p.wasRead) read.add(n.id)
            if (p.wasUnread) markedUnread.add(n.id)
            if (p.prevReadAt != null) readAt[n.id] = p.prevReadAt
            if (p.prevReadThreadAt != null) readThreads[key] = p.prevReadThreadAt
        }
    }

    private fun purgeDone(id: String, key: String?) {
        val removedIds = doneItems.filter { it.id == id || (key != null && notificationThreadKey(it) == key) }.map { it.id }.toSet() + id
        done.removeAll(removedIds)
        doneItems.removeAll { it.id in removedIds || (key != null && notificationThreadKey(it) == key) }
        removedIds.forEach { doneAt.remove(it) }
        if (key != null) doneAt.remove(key)
    }

    /** 失败回滚：条目仍在列表里，只需还原已读标记 */
    fun rollbackRead(id: String, wasRead: Boolean, wasUnread: Boolean, prevReadAt: String? = null, threadKey: String? = null, prevReadThreadAt: String? = null) {
        read.remove(id)
        markedUnread.remove(id)
        readAt.remove(id)
        if (threadKey != null) readThreads.remove(threadKey)
        if (wasRead) read.add(id)
        if (wasUnread) markedUnread.add(id)
        if (prevReadAt != null) readAt[id] = prevReadAt
        if (threadKey != null && prevReadThreadAt != null) readThreads[threadKey] = prevReadThreadAt
    }

    fun complete(n: Notification) {
        val key = notificationThreadKey(n)
        purgeDone(n.id, key)
        done.add(n.id)
        doneItems.add(0, n)
        val ts = n.updatedAt?.takeIf { it.isNotBlank() }
        if (ts != null) {
            doneAt[n.id] = ts
            doneAt[key] = ts
        }
    }

    /** 服务端推来带新 updatedAt 的未读通知（新评论/新回复/CI 重跑）时，自动清理过期的本地已读/完成标记。 */
    fun reconcileWithServer(items: List<Notification>) {
        if (items.isEmpty()) return
        for (n in items) {
            if (!n.unread || n.id in pending) continue
            val key = notificationThreadKey(n)
            if ((n.id in doneIds || key in doneThreadKeys) && !isDone(n)) {
                purgeDone(n.id, key)
            }
            if ((n.id in readIds || key in readThreads) && !isRead(n)) {
                read.remove(n.id)
                readAt.remove(n.id)
                readThreads.remove(key)
            }
        }
    }

    /** 云端已完成列表刷新后，移除已在云端撤销完成的本地残余条目（保留撤销窗口内与刚提交的条目）。 */
    fun reconcileCloudDone(cloudDone: List<Notification>, recentCompletedKeys: Set<String>) {
        val cloudKeys = cloudDone.mapTo(HashSet(), ::notificationThreadKey)
        val stale = doneItems.filter { item ->
            val k = notificationThreadKey(item)
            item.id !in pending && k !in cloudKeys && k !in recentCompletedKeys
        }
        stale.forEach { purgeDone(it.id, notificationThreadKey(it)) }
    }

    /** 合并其他页面（如直接打开 Issue/PR/系统通知/通知栏操作）写入的本机已读状态。 */
    fun mergeExternal(saved: LocalNotifications) {
        val externalReadIds = saved.read.toSet()
        saved.readAt.forEach { (id, ts) ->
            if (id in pending || id in writing) return@forEach
            val prev = readAt[id]
            val latest = com.mobilegh.data.latestNotificationTimestamp(prev, ts) ?: ts
            if (latest != prev) {
                readAt[id] = latest
                markedUnread.remove(id)
                if (id !in read) read.add(id)
            }
        }
        saved.readThreads.forEach { (tk, ts) ->
            val prev = readThreads[tk]
            val latest = com.mobilegh.data.latestNotificationTimestamp(prev, ts) ?: ts
            if (latest != prev) {
                readThreads[tk] = latest
            }
        }
        externalReadIds.forEach { id ->
            if (id !in pending && id !in writing && id !in read && id !in markedUnread) {
                read.add(id)
            }
        }
    }
}

/** 本地未读数变化时同步底部 Tab 角标；未读筛选下由精确统计覆盖 */
private fun bumpBadge(delta: Int) {
    if (delta != 0) Badges.unread = (Badges.unread + delta).coerceAtLeast(0)
}

// ---------------- 批量操作 ----------------

private enum class BulkKind(private val labelZh: String) { Done("完成"), Read("标为已读"), Ignore("忽略");
    val label: String get() = tr(labelZh) }

/** [skipped] 为取消后未发起请求的条数；它们既不算成功也不算失败 */
internal class BulkResult(
    val ok: Int,
    val failed: Int,
    val failedIds: List<String>,
    val firstError: String?,
    val skipped: Int = 0,
)

/** 每批同时最多调用多少个接口 */
private const val BULK_CONCURRENCY = 4

/**
 * 有界并发地逐条调用接口，返回成功/失败/跳过数并报告进度。
 * [shouldStop] 在每条真正发起请求前检查（拿到并发许可之后），返回 true 则跳过该条：
 * 已经发出的请求会正常结束，之后的条目不再发起。
 */
internal suspend fun runBulk(
    ids: List<String>,
    onProgress: (Int) -> Unit,
    shouldStop: () -> Boolean = { false },
    run: suspend (String) -> Unit,
): BulkResult {
    val sem = Semaphore(BULK_CONCURRENCY)
    var finished = 0
    var firstError: String? = null
    val succeeded = java.util.concurrent.atomic.AtomicInteger(0)
    val skipped = java.util.concurrent.atomic.AtomicInteger(0)
    val failures = java.util.Collections.synchronizedList(ArrayList<String>())
    coroutineScope {
        ids.map { id ->
            async {
                try {
                    sem.withPermit {
                        if (shouldStop()) {
                            skipped.incrementAndGet()
                        } else {
                            run(id)
                            succeeded.incrementAndGet()
                        }
                    }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    failures.add(id)
                    if (firstError == null) firstError = e.friendly()
                } finally {
                    finished++
                    onProgress(finished)
                }
            }
        }.awaitAll()
    }
    return BulkResult(succeeded.get(), failures.size, failures.toList(), firstError, skipped.get())
}

// ---------------- 小部件 ----------------

/**
 * 批量执行期间的进度条。总数为 0（如「全部标为已读」只有一次请求）时显示不确定进度，
 * 不显示 0/0；[onCancel] 为空时不显示取消按钮。
 */
@Composable
private fun BulkBanner(label: String, finished: Int, total: Int, onCancel: (() -> Unit)?) {
    val g = Gh.c
    Column(Modifier.fillMaxWidth().background(g.canvasSubtle).padding(horizontal = 16.dp, vertical = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (total <= 0) trf("正在{0}…", label) else trf("正在{0}：{1}/{2}", label, finished, total),
                Modifier.weight(1f), fontSize = 12.sp, color = g.fg,
            )
            if (onCancel != null) SectionActionChip(tr("停止")) { onCancel() }
        }
        Spacer(Modifier.height(6.dp))
        if (total <= 0) {
            GhProgressBar(
                modifier = Modifier.fillMaxWidth().height(4.dp),
                color = g.accent,
                trackColor = g.neutralMuted,
            )
        } else {
            GhProgressBar(
                progress = { finished.toFloat() / total },
                modifier = Modifier.fillMaxWidth().height(4.dp),
                color = g.accent,
                trackColor = g.neutralMuted,
            )
        }
    }
}

/** 仓库分组头：owner 头像 + 完整仓库名 + 条数；[onMarkRead] 为空时不显示「标为已读」 */
@Composable
private fun RepoHeader(list: List<Notification>, onClick: () -> Unit, onMarkRead: (() -> Unit)?) {
    val repo = list.first().repository
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Avatar(repo.owner.avatarUrl, 20.dp)
        Spacer(Modifier.width(8.dp))
        Text(
            repo.fullName,
            fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Gh.c.fg,
            modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.width(8.dp))
        if (onMarkRead != null) {
            SectionActionChip(tr("标为已读")) { onMarkRead() }
            Spacer(Modifier.width(8.dp))
        }
        Counter(list.size)
    }
}

/** 多选模式的勾选标记（自绘，避免 Material 勾选框的固定尺寸打乱行高） */
@Composable
private fun CheckMark(checked: Boolean) {
    if (checked) {
        Box(Modifier.size(18.dp).clip(CircleShape).background(Gh.c.accent), contentAlignment = Alignment.Center) {
            Oc(R.drawable.oc_check, Gh.c.canvas, 12.dp)
        }
    } else {
        Box(Modifier.size(18.dp).clip(CircleShape).border(1.dp, Gh.c.border, CircleShape))
    }
}

/** 滑动露出的动作底色：图标 + 文案 */
@Composable
internal fun SwipeAction(icon: Int, label: String, bg: Color, fg: Color, atEnd: Boolean) {
    Row(
        Modifier.fillMaxSize().background(bg).padding(horizontal = 16.dp),
        horizontalArrangement = if (atEnd) Arrangement.End else Arrangement.Start,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Oc(icon, fg, 16.dp)
        Spacer(Modifier.width(6.dp))
        Text(label, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = fg)
    }
}

// ---------------- 列表行 ----------------

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
private fun NotificationRow(
    n: Notification,
    grouped: Boolean,
    state: NotifState,
    saved: Boolean,
    canRestore: Boolean,
    cloudSavedSupported: Boolean,
    selection: Boolean,
    selected: Boolean,
    busy: Boolean,
    onOpen: () -> Unit,
    onToggleSelect: () -> Unit,
    onDone: () -> Unit,
    onToggleRead: () -> Unit,
    onToggleSaved: () -> Unit,
    onUnsubscribe: () -> Unit,
    onIgnore: () -> Unit,
    onRestore: () -> Unit,
) {
    val g = Gh.c
    val scope = rememberCoroutineScope()
    val unread = state.unread(n)
    val dismiss = rememberSwipeToDismissBoxState()
    val tick = rememberTick()
    val enabled = !selection && !busy

    SwipeToDismissBox(
        state = dismiss,
        enableDismissFromStartToEnd = enabled,
        enableDismissFromEndToStart = enabled,
        gesturesEnabled = enabled,
        backgroundContent = {
            // 用 dismissDirection 而不是 targetValue：后者在越过阈值前一直是 Settled
            if (dismiss.dismissDirection == SwipeToDismissBoxValue.EndToStart) {
                SwipeAction(R.drawable.oc_check, tr("完成"), g.doneSubtle, g.done, atEnd = true)
            } else {
                SwipeAction(
                    if (unread) R.drawable.oc_dot_fill else R.drawable.oc_eye,
                    if (unread) tr("标为已读") else tr("标为未读"),
                    g.accentSubtle, g.accent, atEnd = false,
                )
            }
        },
        onDismiss = { value ->
            // 完成：条目随即被移出列表，滑动状态随条目一起消失
            // 已读 / 未读：条目保留，需要回弹复位
            tick()
            if (value == SwipeToDismissBoxValue.EndToStart) {
                onDone()
            } else {
                onToggleRead()
                scope.launch { dismiss.reset() }
            }
        },
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .background(g.canvas)
                .combinedClickable(enabled = !busy, onClick = onOpen, onLongClick = onToggleSelect)
                .padding(start = 14.dp, end = 6.dp, top = 12.dp, bottom = 12.dp),
        ) {
            if (selection) {
                Box(Modifier.padding(top = 2.dp, end = 10.dp), contentAlignment = Alignment.Center) {
                    CheckMark(selected)
                }
            }
            Box(contentAlignment = Alignment.TopEnd) {
                Oc(subjectIcon(n.subject.type), if (unread) g.fg else g.fgMuted, 16.dp, Modifier.padding(top = 2.dp))
                if (unread) {
                    Box(
                        Modifier
                            .size(7.dp)
                            .offset(x = 3.dp, y = 0.dp)
                            .background(g.accent, CircleShape)
                            .border(1.dp, g.canvas, CircleShape)
                            .semantics { contentDescription = tr("未读") },
                    )
                }
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                if (!grouped) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Avatar(n.repository.owner.avatarUrl, 16.dp)
                        Spacer(Modifier.width(6.dp))
                        Text(
                            n.repository.fullName,
                            fontSize = 12.sp, color = g.fgMuted,
                            modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                        Text(relTime(n.updatedAt), fontSize = 12.sp, color = g.fgMuted)
                    }
                }
                MdText(
                    n.subject.title,
                    fontSize = 14.sp, lineHeight = 20.sp, maxLines = 2,
                    fontWeight = if (unread) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (unread) g.fg else g.fgMuted,
                )
                Spacer(Modifier.height(4.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val num = subjectNumber(n)
                    Text(
                        if (grouped) subjectTypeZh(n.subject.type) + (num?.let { " #$it" } ?: "") else subjectTypeZh(n.subject.type),
                        fontSize = 12.sp, color = g.fgMuted, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.width(6.dp))
                    Pill(reasonZh(n.reason), if (n.reason in REASON_ATTENTION) g.accent else g.fgMuted)
                    if (grouped) {
                        Spacer(Modifier.width(6.dp))
                        Text(relTime(n.updatedAt), fontSize = 12.sp, color = g.fgMuted)
                    }
                    if (saved) {
                        Spacer(Modifier.width(6.dp))
                        Oc(R.drawable.oc_bookmark, g.attention, 12.dp)
                    }
                    if (n.id in state.unsubscribed) {
                        Spacer(Modifier.width(6.dp))
                        Oc(R.drawable.oc_bell_slash, g.fgMuted, 12.dp)
                    }
                }
            }
            if (!selection && !busy) {
                MoreMenu(
                    buildList<MenuAction> {
                        add(MenuAction(if (unread) tr("标为已读") else tr("标为未读"), onClick = onToggleRead))
                        if (cloudSavedSupported) {
                            add(MenuAction(if (saved) tr("取消保存通知") else tr("保存通知"), onClick = onToggleSaved))
                        }
                        add(MenuAction(tr("标为已完成"), onClick = onDone))
                        add(MenuAction(tr("取消订阅此对话"), onClick = onUnsubscribe))
                        add(MenuAction(tr("忽略此对话"), danger = true, onClick = onIgnore))
                        if (canRestore) add(MenuAction(tr("恢复订阅"), onClick = onRestore))
                    },
                    tint = g.fgMuted,
                )
            }
        }
    }
}

/** 已完成的条目：点开查看，撤销窗口内还能回到收件箱 */
@Composable
private fun DoneRow(n: Notification, pending: Boolean, onOpen: () -> Unit, onUndo: (() -> Unit)?) {
    val g = Gh.c
    Row(
        Modifier
            .fillMaxWidth()
            .background(g.canvas)
            .clickable(onClick = onOpen)
            .padding(start = 14.dp, end = 12.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Oc(subjectIcon(n.subject.type), g.fgMuted, 16.dp)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(n.repository.fullName, fontSize = 12.sp, color = g.fgMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            MdText(n.subject.title, fontSize = 14.sp, lineHeight = 20.sp, maxLines = 2, color = g.fgMuted)
            Spacer(Modifier.height(4.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Oc(R.drawable.oc_check, g.done, 12.dp)
                Spacer(Modifier.width(4.dp))
                Text(if (pending) tr("已完成（待同步）") else trf("完成于 {0}", relTime(n.updatedAt)), fontSize = 12.sp, color = g.done)
            }
        }
        if (onUndo != null) SectionActionChip(tr("撤销"), onClick = onUndo)
    }
}

/** 「已完成」视图：优先同步 GitHub 云端已完成通知并支持移回收件箱，无一方授权时回落至本机列表。 */
@Composable
private fun DoneView(
    items: List<Notification>,
    state: NotifState,
    cloudSynced: Boolean,
    loading: Boolean,
    error: String?,
    onRefresh: () -> Unit,
    onOpen: (Notification) -> Unit,
    onUndo: (String) -> Unit,
    onCloudUndone: (Notification) -> Unit,
) {
    val g = Gh.c
    val listState = rememberLazyListState()
    ScrollbarLazyColumn(Modifier.fillMaxSize(), state = listState, contentPadding = PaddingValues(0.dp).aboveNavigation()) {
        item {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    if (cloudSynced) tr("已完成的通知会与 GitHub 同步。点「撤销」可移回收件箱。")
                    else tr("这里只显示本机已完成的通知。要跨设备同步，请在本机启用数字审批，或使用 GitHub 移动端登录。"),
                    fontSize = 11.sp, color = g.fgMuted, modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                SectionActionChip(tr("刷新"), enabled = !loading, onClick = onRefresh)
            }
        }
        if (error != null) {
            item { InlineError(error, Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) { onRefresh() } }
        }
        if (loading && items.isEmpty()) {
            item { Loading(Modifier.fillMaxWidth().height(288.dp), Skeleton.Issue) }
        } else if (items.isEmpty()) {
            item {
                EmptyState(tr("还没有已完成的通知"), R.drawable.oc_check_circle, Modifier.fillMaxWidth().height(240.dp))
            }
        } else {
            boxedItems(items, key = { it.id }) { n ->
                val pending = state.pending[n.id]
                DoneRow(
                    n = n,
                    pending = pending != null,
                    onOpen = { onOpen(n) },
                    onUndo = when {
                        pending != null && !pending.committing -> ({ onUndo(n.id) })
                        pending == null && cloudSynced -> ({ onCloudUndone(n) })
                        else -> null
                    },
                )
            }
        }
    }
}

/** 「已保存」通知视图：直接同步 GitHub 云端 Saved notifications。 */
@Composable
private fun SavedThreadsView(
    items: List<Notification>,
    cloudSupported: Boolean,
    loading: Boolean,
    error: String?,
    onRefresh: () -> Unit,
    onOpen: (Notification) -> Unit,
    onUnsave: (Notification) -> Unit,
) {
    val g = Gh.c
    val listState = rememberLazyListState()
    ScrollbarLazyColumn(Modifier.fillMaxSize(), state = listState, contentPadding = PaddingValues(0.dp).aboveNavigation()) {
        item {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    if (cloudSupported) tr("已保存的通知会与 GitHub 网页版和 GitHub Mobile 同步。")
                    else tr("当前授权无法读取 GitHub 上保存的通知。请在设置中启用数字审批，或使用 GitHub 移动端登录。"),
                    fontSize = 11.sp, color = g.fgMuted, modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                SectionActionChip(tr("刷新"), enabled = !loading, onClick = onRefresh)
            }
        }
        if (error != null) {
            item { InlineError(error, Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) { onRefresh() } }
        }
        if (loading && items.isEmpty()) {
            item { Loading(Modifier.fillMaxWidth().height(288.dp), Skeleton.Issue) }
        } else if (items.isEmpty()) {
            item {
                EmptyState(
                    if (cloudSupported) tr("暂无已保存的通知") else tr("无法同步已保存的通知"),
                    R.drawable.oc_bookmark,
                    Modifier.fillMaxWidth().height(240.dp),
                )
            }
        } else {
            boxedItems(items, key = { it.id }) { n ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .background(g.canvas)
                        .clickable { onOpen(n) }
                        .padding(start = 14.dp, end = 10.dp, top = 12.dp, bottom = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Oc(subjectIcon(n.subject.type), if (n.unread) g.fg else g.fgMuted, 16.dp)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(n.repository.fullName, fontSize = 12.sp, color = g.fgMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        MdText(
                            n.subject.title,
                            fontSize = 14.sp, lineHeight = 20.sp, maxLines = 2,
                            fontWeight = if (n.unread) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (n.unread) g.fg else g.fgMuted,
                        )
                        Spacer(Modifier.height(4.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Oc(R.drawable.oc_bookmark, g.attention, 12.dp)
                            Spacer(Modifier.width(4.dp))
                            Text(relTime(n.updatedAt), fontSize = 12.sp, color = g.fgMuted)
                        }
                    }
                    SectionActionChip(tr("取消保存")) { onUnsave(n) }
                }
            }
        }
    }
}

// ---------------- 页面 ----------------

/** 「完成」的撤销窗口 */
private const val UNDO_MS = 5000L

@Composable
fun NotificationsScreen() {
    val nav = LocalNav.current
    val entry = LocalEntry.current
    val ctx = rememberCtx()
    val g = Gh.c

    var filter by rememberSaveable { mutableIntStateOf(0) }
    val selectedTypes = remember { mutableStateListOf<String>() }
    val selectedReasons = remember { mutableStateListOf<String>() }
    val selectedRepos = remember { mutableStateListOf<String>() }
    val selectedOrganizations = remember { mutableStateListOf<String>() }
    val notifPrefs = remember { ctx.getSharedPreferences("notification_ui_prefs", android.content.Context.MODE_PRIVATE) }
    var grouped by rememberSaveable { mutableStateOf(notifPrefs.getBoolean("grouped", true)) }
    var selection by rememberSaveable { mutableStateOf(false) }
    var confirmAll by remember { mutableStateOf(false) }
    var askBulk by remember { mutableStateOf<BulkKind?>(null) }
    // 单条「忽略此线程」先确认，与批量忽略的确认保持一致
    var askIgnore by remember { mutableStateOf<Notification?>(null) }
    val selected = remember { mutableStateListOf<String>() }
    val selectedIds = remember(selected.toList()) { selected.toSet() }

    val snackbar = retain("notif:snackbar") { SnackbarHostState() }
    val cloudNotif by com.mobilegh.data.OfficialNotifications.state.collectAsState()
    var selectedCloudFilter by remember { mutableStateOf<com.mobilegh.data.OfficialNotificationFilter?>(null) }
    var cloudSavedItems by remember { mutableStateOf<List<Notification>>(emptyList()) }
    var cloudDoneItems by remember { mutableStateOf<List<Notification>>(emptyList()) }
    var cloudDoneSyncedOnce by remember { mutableStateOf(false) }
    val recentDoneAt = remember { mutableStateMapOf<String, Long>() }
    var cloudQueryItems by remember { mutableStateOf<List<Notification>>(emptyList()) }
    var cloudViewLoading by remember { mutableStateOf(false) }
    var cloudViewError by remember { mutableStateOf<String?>(null) }

    fun refreshCloudView(
        mode: Int = filter,
        cloudFilter: com.mobilegh.data.OfficialNotificationFilter? = selectedCloudFilter,
        onCloudDoneFetched: ((List<Notification>) -> Unit)? = null,
    ) {
        entry.scope.launch {
            cloudViewLoading = true
            cloudViewError = null
            try {
                when {
                    cloudFilter != null -> {
                        val list = com.mobilegh.data.OfficialNotifications.fetchByQuery(cloudFilter.queryString)
                        cloudQueryItems = list.orEmpty().map { it.toNotification() }
                    }
                    mode == 3 -> {
                        val list = com.mobilegh.data.OfficialNotifications.fetchSavedThreads()
                        cloudSavedItems = list.orEmpty().map { it.toNotification() }
                    }
                    mode == 4 -> {
                        val list = com.mobilegh.data.OfficialNotifications.fetchDoneThreads()
                        if (list != null) {
                            val mapped = list.map { it.toNotification() }
                            cloudDoneItems = mapped
                            cloudDoneSyncedOnce = true
                            onCloudDoneFetched?.invoke(mapped)
                        }
                    }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Throwable) {
                cloudViewError = e.friendly()
            } finally {
                cloudViewLoading = false
            }
        }
    }

    LaunchedEffect(entry.login) {
        if (!entry.login.isNullOrBlank()) com.mobilegh.data.OfficialNotifications.syncMetaAsync(force = false)
    }

    val f = filter.coerceIn(0, 2) // 固定到当前 REST Pager（0 未读 / 1 全部 / 2 参与）
    val pager = rememberBrowsePager("notif:$f", "notifications", verifyCached = true) { p, force -> GitHub.notifications(f == 1, f == 2, p, force) }
    val listState = rememberLazyListState()
    com.mobilegh.nav.OnTabReselect(Tab.Notifications) { listState.fastScrollToTop() }

    // 服务器请求已启动。本机冷读涉及解密和反序列化，完成前不允许用空状态覆盖旧记录。
    var restored by remember(entry) { mutableStateOf(entry.bag["notif:state"] as? NotifState) }
    val state = restored
    if (state == null) {
        LaunchedEffect(entry) {
            val saved = withContext(Dispatchers.IO) { NotificationStore.read(entry.login.orEmpty()) }
            restored = entry.bag.getOrPut("notif:state") { NotifState(saved) } as NotifState
        }
        Page(tr("通知"), back = nav.stack.isNotEmpty()) { pad -> Loading(Modifier.padding(pad).fillMaxSize(), Skeleton.Issue) }
        return
    }

    fun pruneRecentDoneKeys(): Set<String> {
        val now = System.currentTimeMillis()
        val expired = recentDoneAt.entries.filter { now - it.value > 20_000L }.map { it.key }
        expired.forEach { recentDoneAt.remove(it) }
        return recentDoneAt.keys.toSet()
    }

    LaunchedEffect(filter, selectedCloudFilter) {
        if (selectedCloudFilter != null || filter == 3 || filter == 4) {
            refreshCloudView(filter, selectedCloudFilter) { fetched ->
                state.reconcileCloudDone(fetched, pruneRecentDoneKeys())
            }
        }
    }

    // 监听外部页面（如直接打开 Issue/PR/Discussion、通知栏快捷已读、系统通知点按）写入的本机已读状态
    val storeRevision by NotificationStore.changes.collectAsState()
    LaunchedEffect(storeRevision, entry.login) {
        val login = entry.login ?: return@LaunchedEffect
        val latest = withContext(Dispatchers.IO) { NotificationStore.read(login) }
        state.mergeExternal(latest)
    }

    // 从详情页返回或回到前台时，立刻合并本地已读状态并静默拉取最新通知，保证读完即消失、新回复及时出现
    val isTopEntry = nav.stack.lastOrNull()?.id == entry.id || (nav.stack.isEmpty() && nav.tab == Tab.Notifications)
    val lastReturnSync = retain("notif:return-sync") { longArrayOf(0L) }
    val wasAway = retain("notif:was-away") { booleanArrayOf(false) }
    val wasPaused = retain("notif:was-paused") { booleanArrayOf(false) }
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    androidx.compose.runtime.DisposableEffect(lifecycleOwner, isTopEntry, pager, filter, selectedCloudFilter) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_PAUSE) {
                wasPaused[0] = true
            } else if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME && isTopEntry && wasPaused[0]) {
                wasPaused[0] = false
                if (!entry.login.isNullOrBlank() && Session.token != null) {
                    val now = android.os.SystemClock.elapsedRealtime()
                    if (now - lastReturnSync[0] >= 3_000L) {
                        lastReturnSync[0] = now
                        if (selectedCloudFilter != null || filter == 3 || filter == 4) {
                            refreshCloudView(filter, selectedCloudFilter) { fetched ->
                                state.reconcileCloudDone(fetched, pruneRecentDoneKeys())
                            }
                        } else if (pager.loadedOnce && !pager.refreshing) {
                            pager.refreshSilently()
                        }
                    }
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(isTopEntry, f) {
        if (!isTopEntry) {
            wasAway[0] = true
            return@LaunchedEffect
        }
        val login = entry.login
        if (!login.isNullOrBlank()) {
            val latest = withContext(Dispatchers.IO) { NotificationStore.read(login) }
            state.mergeExternal(latest)
        }
        if (wasAway[0]) {
            wasAway[0] = false
            if (!login.isNullOrBlank() && Session.token != null) {
                val now = android.os.SystemClock.elapsedRealtime()
                if (pager.loadedOnce && !pager.refreshing && now - lastReturnSync[0] >= 3_000L) {
                    lastReturnSync[0] = now
                    pager.refreshSilently()
                }
            }
        }
    }

    val syncedRemoteReadIds = remember { HashSet<String>() }
    LaunchedEffect(pager, f) {
        androidx.compose.runtime.snapshotFlow { pager.items.toList() }.collect { loaded ->
            if (loaded.isNotEmpty()) {
                state.reconcileWithServer(loaded)
                val login = entry.login
                if (f == 0 && !login.isNullOrBlank()) {
                    NotificationStore.rememberServerInbox(login, loaded)
                }
                // 如果用户之前在其他页面（如仓库 Issue 列表）已经阅读过该主题，这里补发一次远端已读同步
                if (!login.isNullOrBlank() && Session.token != null) {
                    loaded.forEach { n ->
                        val tk = notificationThreadKey(n)
                        if (n.unread && tk in state.readThreads && state.isRead(n) && n.id !in state.markedUnread && syncedRemoteReadIds.add(n.id)) {
                            entry.scope.launch {
                                runCatching { com.mobilegh.data.OfficialNotifications.markRead(n.id, tk) }
                            }
                        }
                    }
                }
            }
            val merged = (loaded + state.known).distinctBy { it.id }.take(1000)
            if (merged != state.known.toList()) { state.known.clear(); state.known.addAll(merged) }
        }
    }
    // 在 Entry 作用域保存：切换 Tab 不取消保存；本机状态与撤销中的操作分开处理。
    retain("notif:persistence") {
        entry.scope.launch {
            val login = entry.login ?: return@launch
            // 写入期间的变化由 snapshotFlow 合并，单次操作无需额外等待。
            androidx.compose.runtime.snapshotFlow { state.snapshot() }.collect { saved ->
                try {
                    withContext(Dispatchers.IO) { NotificationStore.save(login, saved) }
                } catch (e: kotlinx.coroutines.CancellationException) { throw e
                } catch (e: Exception) { com.mobilegh.data.AppLog.warn("notifications", tr("本机通知状态保存失败"), e) }
            }
        }
    }
    val pagerItems = pager.items.toList()
    val knownItems = state.known.toList()
    val markedUnreadIds = state.markedUnreadIds
    val doneIds = state.doneIds
    val readIds = state.readIds
    val readAtMap = state.readAt.toMap()
    val readThreadsMap = state.readThreads.toMap()
    val doneAtMap = state.doneAt.toMap()
    val doneThreadKeys = state.doneThreadKeys
    val doneUpdatedByKey = state.doneItemUpdatedAtByKey
    val extraUnread = remember(knownItems, markedUnreadIds, doneIds, doneThreadKeys, doneAtMap, doneUpdatedByKey) {
        if (markedUnreadIds.isEmpty()) emptyList()
        else knownItems.filter {
            it.id in markedUnreadIds &&
                !com.mobilegh.data.isLocallyDoneEffective(it, doneIds, doneThreadKeys, doneAtMap, doneUpdatedByKey)
        }
    }
    val visible = remember(
        pagerItems, extraUnread, doneIds, doneThreadKeys, doneAtMap, doneUpdatedByKey,
        readIds, readAtMap, readThreadsMap, markedUnreadIds, filter,
    ) {
        val seenIds = HashSet<String>()
        val seenThreads = HashSet<String>()
        (pagerItems.asSequence() + extraUnread.asSequence())
            .filter {
                !com.mobilegh.data.isLocallyDoneEffective(it, doneIds, doneThreadKeys, doneAtMap, doneUpdatedByKey) &&
                    isNotificationVisibleInFilter(it, filter, readIds, markedUnreadIds, readAtMap, readThreadsMap) &&
                    seenIds.add(it.id) &&
                    seenThreads.add(notificationThreadKey(it))
            }.toList()
    }
    val unreadCount = remember(visible, readIds, readAtMap, readThreadsMap, markedUnreadIds, doneIds, doneThreadKeys, doneAtMap, doneUpdatedByKey) {
        visible.count(state::unread)
    }
    LaunchedEffect(f, unreadCount, pager.loadedOnce) {
        if (f == 0 && pager.loadedOnce) Badges.unread = unreadCount
    }
    // 本地状态变化会通过 NotificationStore 重新计算角标，无需再次序列化服务端列表。
    val more = !pager.end
    LaunchedEffect(f, pagerItems, pager.loadedOnce, more) {
        val login = entry.login ?: return@LaunchedEffect
        if (f == 0 && pager.loadedOnce) withContext(Dispatchers.IO) {
            if (entry.generation == Session.generation && login == Session.login) {
                com.mobilegh.data.WidgetStore.saveInbox(login, pagerItems, more)
            }
        }
    }

    /** 还原一次「完成」：条目回到列表，已读标记与角标一并还原 */
    fun restoreDone(id: String) {
        val n = state.doneItems.firstOrNull { it.id == id } ?: return
        recentDoneAt.remove(notificationThreadKey(n))
        state.restore(id)
        if (state.unread(n)) bumpBadge(1)
    }

    /** 用户点了「撤销」：取消等待中的 DELETE 并还原 */
    fun undoDone(id: String) {
        val p = state.pending[id] ?: return
        if (p.committing) return
        p.job?.cancel()
        restoreDone(id)
    }

    /** 完成一条：先本地生效，撤销窗口结束后才真正 DELETE */
    fun finish(n: Notification) {
        if (state.isDone(n) || state.busyLabel != null || n.id in state.writing) return
        val key = notificationThreadKey(n)
        val p = NotifState.Pending(
            wasRead = n.id in state.read,
            wasUnread = n.id in state.markedUnread,
            prevReadAt = state.readAt[n.id],
            prevReadThreadAt = state.readThreads[key],
            threadKey = key,
        )
        if (state.unread(n)) bumpBadge(-1)
        state.complete(n)
        state.markRead(n)
        state.pending[n.id] = p
        selected.remove(n.id)
        com.mobilegh.service.GitHubNotificationDelivery.cancel(ctx, n.id)

        // 放在 Entry 作用域：切走页面也会按时提交
        p.job = entry.scope.launch {
            try {
                // 新的一条顶掉旧提示：旧的立即提交，新的重新计时
                snackbar.currentSnackbarData?.dismiss()
                val result = try {
                    withTimeout(UNDO_MS) {
                        snackbar.showSnackbar(
                            trf("已将「{0}」标为已完成", n.subject.title.take(24)),
                            actionLabel = tr("撤销"),
                            withDismissAction = true,
                            duration = SnackbarDuration.Indefinite,
                        )
                    }
                } catch (e: TimeoutCancellationException) {
                    SnackbarResult.Dismissed
                }
                if (result == SnackbarResult.ActionPerformed) {
                    restoreDone(n.id)
                    return@launch
                }
                p.committing = true
                try {
                    com.mobilegh.data.OfficialNotifications.markDone(n.id, key)
                    state.pending.remove(n.id)
                    recentDoneAt[key] = System.currentTimeMillis()
                    cloudDoneItems = (listOf(n) + cloudDoneItems).distinctBy(::notificationThreadKey)
                    if (filter == 4) {
                        refreshCloudView(4, null) { fetched ->
                            state.reconcileCloudDone(fetched, pruneRecentDoneKeys())
                        }
                    }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    // 服务端失败：本地也撤回，条目回到列表
                    restoreDone(n.id)
                    ctx.toast(trf("没能标为已完成，通知已移回收件箱。{0}", e.friendly()))
                }
            } finally {
                // Entry cancellation must not leave a permanently hidden, pending row.
                if (state.pending[n.id] === p) restoreDone(n.id)
            }
        }
    }

    /** 单条已读 / 未读切换 */
    fun toggleRead(n: Notification) {
        if (state.busyLabel != null || n.id in state.writing || n.id in state.pending) return
        val key = notificationThreadKey(n)
        if (state.unread(n)) {
            val wasRead = n.id in state.read
            val wasUnread = n.id in state.markedUnread
            val prevReadAt = state.readAt[n.id]
            val prevReadThreadAt = state.readThreads[key]
            state.markRead(n)
            bumpBadge(-1)
            com.mobilegh.service.GitHubNotificationDelivery.cancel(ctx, n.id)
            entry.login?.let { NotificationStore.markReadLocal(it, n.id, n.updatedAt, key) }
            if (n.unread) {
                state.writing[n.id] = true
                entry.scope.launch {
                    try {
                        com.mobilegh.data.OfficialNotifications.markRead(n.id, key)
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        state.rollbackRead(n.id, wasRead, wasUnread, prevReadAt, key, prevReadThreadAt)
                        bumpBadge(1)
                        throw e
                    } catch (e: Throwable) {
                        state.rollbackRead(n.id, wasRead, wasUnread, prevReadAt, key, prevReadThreadAt)
                        bumpBadge(1)
                        ctx.toast(e.friendly())
                    } finally {
                        state.writing.remove(n.id)
                    }
                }
            }
        } else {
            val wasRead = n.id in state.read
            val wasUnread = n.id in state.markedUnread
            val prevReadAt = state.readAt[n.id]
            val prevReadThreadAt = state.readThreads[key]
            state.markUnread(n)
            bumpBadge(1)
            state.writing[n.id] = true
            entry.scope.launch {
                try {
                    val synced = com.mobilegh.data.OfficialNotifications.markUnread(n.id, key)
                    ctx.toast(
                        if (synced) tr("已标为未读（已同步至 GitHub）")
                        else tr("已在本机标为未读，当前授权无法同步到 GitHub"),
                    )
                } catch (e: kotlinx.coroutines.CancellationException) {
                    state.rollbackRead(n.id, wasRead, wasUnread, prevReadAt, key, prevReadThreadAt)
                    bumpBadge(-1)
                    throw e
                } catch (e: Throwable) {
                    state.rollbackRead(n.id, wasRead, wasUnread, prevReadAt, key, prevReadThreadAt)
                    bumpBadge(-1)
                    ctx.toast(e.friendly())
                } finally {
                    state.writing.remove(n.id)
                }
            }
        }
    }

    /** 云端保存 / 取消保存通知 */
    fun toggleSaved(n: Notification) {
        if (state.busyLabel != null || n.id in state.writing || n.id in state.pending) return
        val key = notificationThreadKey(n)
        state.writing[n.id] = true
        entry.scope.launch {
            try {
                val (nowSaved, synced) = com.mobilegh.data.OfficialNotifications.toggleSaved(n.id, key)
                if (synced) {
                    if (!nowSaved) cloudSavedItems = cloudSavedItems.filterNot { it.id == n.id || notificationThreadKey(it) == key }
                    ctx.toast(if (nowSaved) tr("通知已保存到 GitHub") else tr("已在 GitHub 上取消保存这条通知"))
                } else {
                    ctx.toast(tr("当前授权无法将通知保存到 GitHub"))
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Throwable) {
                ctx.toast(e.friendly())
            } finally {
                state.writing.remove(n.id)
            }
        }
    }

    /** 将已完成的云端通知移回收件箱（markNotificationAsUndone） */
    fun undoCloudDone(n: Notification) {
        if (state.busyLabel != null || n.id in state.writing) return
        val key = notificationThreadKey(n)
        state.writing[n.id] = true
        entry.scope.launch {
            try {
                val synced = com.mobilegh.data.OfficialNotifications.markUndone(n.id, key)
                if (synced) {
                    recentDoneAt.remove(key)
                    state.restore(n)
                    cloudDoneItems = cloudDoneItems.filterNot { it.id == n.id || notificationThreadKey(it) == key }
                    ctx.toast(tr("已移回收件箱（已同步至 GitHub）"))
                    pager.refreshSilently()
                } else {
                    ctx.toast(tr("当前授权无法将 GitHub 通知移回收件箱"))
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Throwable) {
                ctx.toast(e.friendly())
            } finally {
                state.writing.remove(n.id)
            }
        }
    }

    /**
     * 打开通知：不要在列表页点按的瞬间立刻把条目删掉，避免还没进入目标页/内容尚未加载就消失。
     * - Issue / PR / Discussion / Release / Commit 等详情页会在正文真正加载出来后再自动标为已读，
     *   用户看完返回通知页时条目即刻消失；若尚未加载完就提前返回，条目保持未读不丢失。
     * - 其他入口（Actions、邀请、仓库页）在跳转生效后再写入已读状态，返回后同样立即同步。
     */
    fun open(n: Notification) {
        val key = notificationThreadKey(n)
        val login = entry.login?.takeIf { it.isNotBlank() }
        if (login != null) NotificationStore.rememberServerInbox(login, listOf(n))
        val (o, r) = n.repository.owner.login to n.repository.name
        val target = n.subject.url?.let { Links.route(it) }
            ?: when (n.subject.type) {
                "CheckSuite", "WorkflowRun" -> Screen.Actions(o, r)
                "Release" -> Screen.Releases(o, r)
                "RepositoryInvitation" -> Screen.Invitations
                else -> Screen.Repo(o, r)
            }
        fun markAfterPush(destination: Screen) {
            val marksOnContentLoad = destination is Screen.IssueDetail ||
                destination is Screen.DiscussionDetail ||
                destination is Screen.Releases ||
                destination is Screen.CommitDetail
            if (marksOnContentLoad || !state.unread(n)) return
            bumpBadge(-1)
            com.mobilegh.service.GitHubNotificationDelivery.cancel(ctx, n.id)
            login?.let { NotificationStore.markReadLocal(it, n.id, n.updatedAt, key) }
            if (n.unread) entry.scope.launch {
                runCatching { com.mobilegh.data.OfficialNotifications.markRead(n.id, key) }
            }
        }
        val latest = n.subject.latestCommentUrl
        // 通知对应的最新评论：读出它的网页地址（带 #issuecomment-N 之类的锚点）再定位；取不到时退回主题页
        if (latest.isNullOrBlank()) {
            nav.push(target)
            markAfterPush(target)
        } else {
            entry.act({
                nav.push(target)
                markAfterPush(target)
            }) {
                val dest = Links.route(GitLinks.commentWebUrl(latest)) ?: target
                nav.push(dest)
                markAfterPush(dest)
            }
        }
    }

    /** 取消订阅 / 忽略线程。忽略会记入本机（持久化），之后才能「恢复订阅」 */
    fun unsubscribe(ids: List<String>, ignore: Boolean) {
        if (ids.isEmpty() || state.busyLabel != null || ids.any { it in state.writing || it in state.pending }) return
        ids.forEach { state.writing[it] = true }
        entry.scope.launch {
            try {
                ids.forEach { id ->
                    if (ignore) ThreadApi.ignoreThread(id) else GitHub.unsubscribeThread(id)
                    if (id !in state.unsubscribed) state.unsubscribed.add(id)
                    if (ignore && id !in state.ignored) state.ignored.add(id)
                }
                ctx.toast(if (ignore) tr("已忽略此对话") else tr("已取消订阅此对话"))
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Throwable) {
                ctx.toast(e.friendly())
            } finally {
                ids.forEach { state.writing.remove(it) }
            }
        }
    }

    /** 恢复订阅：对本机或云端记录为忽略/取消订阅的线程恢复订阅 */
    fun restoreThread(id: String) {
        if (state.busyLabel != null || id in state.writing) return
        if (id !in state.ignored && id !in cloudNotif.ignoredThreadIds) return
        state.writing[id] = true
        entry.scope.launch {
            try {
                ThreadApi.restoreThread(id)
                state.ignored.remove(id)
                state.unsubscribed.remove(id)
                ctx.toast(tr("已恢复订阅"))
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Throwable) {
                ctx.toast(e.friendly())
            } finally {
                state.writing.remove(id)
            }
        }
    }

    /** 仓库分组头的「标为已读」：仓库级接口，截至现在该仓库的通知全部已读（包括未加载的） */
    fun markRepoRead(list: List<Notification>) {
        if (list.isEmpty() || state.busyLabel != null) return
        val repo = list.first().repository
        val targets = list.distinctBy { it.id }
        state.busyLabel = tr("标为已读")
        state.busyDone = 0
        state.busyTotal = 0
        entry.scope.launch {
            try {
                ThreadApi.markRepoRead(repo.owner.login, repo.name, Instant.now().toString())
                val count = targets.count(state::unread)
                state.markMany(targets, asRead = true)
                bumpBadge(-count)
                ctx.toast(trf("已将 {0} 的通知标为已读", repo.fullName))
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Throwable) {
                // 服务端失败时本机已读状态不改动，给出明确的失败提示
                ctx.toast(trf("标为已读失败：{0}", e.friendly()))
            } finally {
                state.busyLabel = null
            }
        }
    }

    /** 批量操作：有界并发逐条调用接口，显示进度、可取消，并报告成功 / 跳过 / 失败数 */
    fun runBatch(kind: BulkKind, items: List<Notification>) {
        if (items.isEmpty() || state.busyLabel != null || state.writing.isNotEmpty()) return
        val unique = items.distinctBy { it.id }.filter { it.id !in state.pending }
        if (unique.isEmpty()) return
        val ids = unique.map { it.id }
        val byId = unique.associateBy { it.id }
        state.busyLabel = kind.label
        state.busyDone = 0
        state.busyTotal = ids.size
        state.busyCancelRequested = false
        fun report(res: BulkResult, verb: String) = ctx.toast(
            when {
                res.skipped > 0 -> trf("已停止批量操作。已{0} {1} 条，{2} 条未处理，{3} 条失败", verb, res.ok, res.skipped, res.failed)
                res.failed == 0 -> trf("已{0} {1} 条", verb, res.ok)
                else -> trf("已{0} {1} 条，另有 {2} 条失败。{3}", verb, res.ok, res.failed, res.firstError ?: "")
            },
        )
        entry.scope.launch {
            try {
                val res = runBulk(
                    ids,
                    onProgress = { state.busyDone = it },
                    shouldStop = { state.busyCancelRequested },
                ) { id ->
                    val n = byId.getValue(id)
                    when (kind) {
                        BulkKind.Done -> {
                            val key = notificationThreadKey(n)
                            com.mobilegh.data.OfficialNotifications.markDone(id, key)
                            val wasUnread = state.unread(n)
                            state.complete(n)
                            recentDoneAt[key] = System.currentTimeMillis()
                            cloudDoneItems = (listOf(n) + cloudDoneItems).distinctBy(::notificationThreadKey)
                            com.mobilegh.service.GitHubNotificationDelivery.cancel(ctx, id)
                            if (wasUnread) bumpBadge(-1)
                        }
                        BulkKind.Read -> {
                            val key = notificationThreadKey(n)
                            if (n.unread && !state.isRead(n)) com.mobilegh.data.OfficialNotifications.markRead(id, key)
                            val wasUnread = state.unread(n)
                            state.markRead(n)
                            com.mobilegh.service.GitHubNotificationDelivery.cancel(ctx, id)
                            if (wasUnread) bumpBadge(-1)
                        }
                        BulkKind.Ignore -> {
                            ThreadApi.ignoreThread(id)
                            if (id !in state.unsubscribed) state.unsubscribed.add(id)
                            if (id !in state.ignored) state.ignored.add(id)
                        }
                    }
                }
                report(res, kind.label)
            } finally {
                state.busyLabel = null
                state.busyCancelRequested = false
            }
        }
    }

    // 本地筛掉已完成的条目：如果留给 item lambda 提前 return，会渲染成空白块并撑坏分页
    val availableRepos = remember(visible) { visible.map { it.repository.fullName }.distinct().sorted() }
    val selectedTypesSet = remember(selectedTypes.toList()) { selectedTypes.toSet() }
    val selectedReasonsSet = remember(selectedReasons.toList()) { selectedReasons.toSet() }
    val selectedReposSet = remember(selectedRepos.toList()) { selectedRepos.toSet() }
    val selectedOrganizationsSet = remember(selectedOrganizations.toList()) { selectedOrganizations.toSet() }
    val reasonOptions = remember(visible, selectedReasonsSet) { notificationReasonOptions(visible, selectedReasonsSet) }
    val organizationOptions = remember(visible, selectedOrganizationsSet) {
        notificationOrganizationOptions(visible, selectedOrganizationsSet)
    }
    val muteConfig = com.mobilegh.data.NotificationMuteRules.config
    val mutedCount = remember(visible, muteConfig) {
        if (!muteConfig.hasMuteRules) 0 else visible.count { com.mobilegh.data.NotificationMuteRules.isMuted(it, muteConfig) }
    }
    val matched = remember(visible, selectedTypesSet, selectedReasonsSet, selectedReposSet, selectedOrganizationsSet, muteConfig) {
        visible.filter { n ->
            !com.mobilegh.data.NotificationMuteRules.isMuted(n, muteConfig) &&
                matchNotifFilters(n, selectedTypesSet, selectedReasonsSet, selectedReposSet, selectedOrganizationsSet)
        }
    }
    var muteDialog by remember { mutableStateOf(false) }
    val matchedIds = remember(matched) { matched.mapTo(HashSet()) { it.id } }
    val matchedUnread = remember(matched, state.readIds, markedUnreadIds) {
        if (matched.size == visible.size) unreadCount else matched.count(state::unread)
    }
    val busy = state.busyLabel != null
    val hasActiveFilter = selectedTypes.isNotEmpty() || selectedReasons.isNotEmpty() ||
        selectedRepos.isNotEmpty() || selectedOrganizations.isNotEmpty()

    fun clearSelection() {
        selection = false
        selected.clear()
    }

    fun clearFilters() {
        selectedTypes.clear()
        selectedReasons.clear()
        selectedRepos.clear()
        selectedOrganizations.clear()
        clearSelection()
    }

    fun toggleSelect(n: Notification) {
        selection = true
        if (n.id in selected) selected.remove(n.id) else selected.add(n.id)
    }

    BackHandler(enabled = selection) { clearSelection() }

    Page(
        if (selection) trf("已选择 {0} 条", selected.size) else tr("通知"),
        back = nav.stack.isNotEmpty() || selection,
        onBack = if (selection) { { clearSelection() } } else null,
        snackbar = snackbar,
        subtitle = when {
            selection -> null
            busy -> if (state.busyTotal <= 0) trf("正在{0}…", state.busyLabel) else trf("正在{0}：{1}/{2}", state.busyLabel, state.busyDone, state.busyTotal)
            matched.isEmpty() -> null
            hasActiveFilter -> trf("已加载 {1} 条，筛选后剩 {0} 条", matched.size, visible.size)
            filter == 0 -> trf("{0} 条未读", matchedUnread)
            else -> trf("{0} 条", matched.size)
        },
        actions = {
            when {
                selection -> {
                    val all = matchedIds.isNotEmpty() && selectedIds.containsAll(matchedIds)
                    SectionActionChip(if (all) tr("取消全选") else tr("全选")) {
                        if (all) selected.removeAll(matchedIds)
                        else {
                            selected.addAll(matchedIds.filterNot { it in selectedIds })
                            // 全选只作用于已加载的条目：还有未加载的页时明确告知，避免误以为是全部
                            if (!pager.end && matchedIds.isNotEmpty()) ctx.toast(trf("只选中了已加载的 {0} 条通知", matchedIds.size))
                        }
                    }
                    val canAct = selected.isNotEmpty() && !busy && state.writing.isEmpty()
                    OcButton(R.drawable.oc_eye, {
                        runBatch(BulkKind.Read, visible.filter { it.id in selectedIds })
                        clearSelection()
                    }, enabled = canAct, description = tr("标为已读"))
                    OcButton(R.drawable.oc_check, { askBulk = BulkKind.Done }, enabled = canAct, description = tr("标为已完成"))
                    MoreMenu(
                        listOf(
                            MenuAction(tr("标为已读"), enabled = canAct) {
                                if (canAct) {
                                    runBatch(BulkKind.Read, visible.filter { it.id in selectedIds })
                                    clearSelection()
                                }
                            },
                            MenuAction(tr("标为已完成"), enabled = canAct) { if (canAct) askBulk = BulkKind.Done },
                            MenuAction(tr("标为未读"), enabled = canAct) {
                                if (!canAct) return@MenuAction
                                val items = visible.filter { it.id in selectedIds }
                                val wasUnread = items.count { state.unread(it) }
                                state.markMany(items, asRead = false)
                                bumpBadge(items.size - wasUnread)
                                clearSelection()
                                if (items.isNotEmpty()) {
                                    entry.scope.launch {
                                        val synced = runCatching {
                                            com.mobilegh.data.OfficialNotifications.markManyUnread(
                                                items.map { it.id },
                                                items.associate { it.id to notificationThreadKey(it) },
                                            )
                                        }.getOrDefault(false)
                                        ctx.toast(
                                            if (synced) trf("已将 {0} 条标为未读（已同步至 GitHub）", items.size)
                                            else trf("已在本机将 {0} 条标为未读", items.size),
                                        )
                                    }
                                }
                            },
                            MenuAction(tr("忽略所选对话"), danger = true, enabled = canAct) { if (canAct) askBulk = BulkKind.Ignore },
                            MenuAction(tr("取消")) { clearSelection() },
                        ),
                    )
                }
                else -> {
                    // 按仓库分组 / 按时间排列
                    OcButton(
                        R.drawable.oc_repo, {
                            grouped = !grouped
                            notifPrefs.edit().putBoolean("grouped", grouped).apply()
                        }, if (grouped) g.accent else g.fg,
                        description = if (grouped) tr("取消按仓库分组") else tr("按仓库分组"),
                    )
                    OcButton(
                        R.drawable.oc_bell_slash, { muteDialog = true },
                        if (muteConfig.hasMuteRules) g.accent else g.fg,
                        description = tr("提醒与静音"),
                    )
                    OcButton(
                        R.drawable.oc_checklist, { confirmAll = true },
                        enabled = !busy && state.writing.isEmpty() && state.pending.isEmpty(),
                        description = tr("全部标为已读"),
                    )
                }
            }
        },
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            Chips(listOf(tr("未读"), tr("全部"), tr("参与的"), tr("已保存"), tr("已完成")), filter) {
                filter = it
                selectedCloudFilter = null
                clearSelection()
            }
            HDivider()

            if (filter == 3) {
                SavedThreadsView(
                    items = cloudSavedItems,
                    cloudSupported = cloudNotif.support != com.mobilegh.data.MobileCloudSupport.Unavailable,
                    loading = cloudViewLoading,
                    error = cloudViewError,
                    onRefresh = { refreshCloudView(3, null) },
                    onOpen = { open(it) },
                    onUnsave = { toggleSaved(it) },
                )
            } else if (filter == 4) {
                val cloudSynced = cloudNotif.support == com.mobilegh.data.MobileCloudSupport.Supported
                val mergedDone = remember(cloudDoneItems, cloudSynced, cloudDoneSyncedOnce, state.doneItems.toList(), state.pending.toMap(), recentDoneAt.toMap()) {
                    val pendingDone = state.doneItems.filter { it.id in state.pending }
                    val localExtras = if (cloudSynced && cloudDoneSyncedOnce) {
                        val recent = pruneRecentDoneKeys()
                        state.doneItems.filter { notificationThreadKey(it) in recent }
                    } else state.doneItems.toList()
                    (pendingDone + localExtras + cloudDoneItems)
                        .distinctBy(::notificationThreadKey)
                }
                DoneView(
                    items = mergedDone,
                    state = state,
                    cloudSynced = cloudSynced,
                    loading = cloudViewLoading,
                    error = cloudViewError,
                    onRefresh = {
                        refreshCloudView(4, null) { fetched ->
                            state.reconcileCloudDone(fetched, pruneRecentDoneKeys())
                        }
                    },
                    onOpen = { open(it) },
                    onUndo = { undoDone(it) },
                    onCloudUndone = { undoCloudDone(it) },
                )
            } else {
            // 紧凑单行筛选栏，可横向滚动。
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (cloudNotif.filters.isNotEmpty()) {
                    val cloudFilterOptions = listOf(tr("GitHub 筛选器（默认）")) + cloudNotif.filters.map { cf ->
                        if (cf.unreadCount > 0) "${cf.name} (${cf.unreadCount})" else cf.name
                    }
                    val activeFilterLabel = selectedCloudFilter?.name ?: tr("GitHub 筛选器")
                    Dropdown(
                        label = activeFilterLabel,
                        options = cloudFilterOptions,
                        onSelect = { idx ->
                            selectedCloudFilter = if (idx == 0) null else cloudNotif.filters.getOrNull(idx - 1)
                            clearSelection()
                        },
                        active = selectedCloudFilter != null,
                    )
                }
                val typeLabel = when {
                    selectedTypes.isEmpty() -> tr("类型")
                    selectedTypes.size == 1 -> NOTIF_TYPE_OPTIONS.firstOrNull { it.id == selectedTypes.first() }?.label ?: tr("类型")
                    else -> trf("类型 ({0})", selectedTypes.size)
                }
                MultiSelectDropdown(
                    label = typeLabel,
                    options = NOTIF_TYPE_OPTIONS,
                    selectedIds = selectedTypesSet,
                    onApply = { newSet ->
                        selectedTypes.clear()
                        selectedTypes.addAll(newSet)
                        clearSelection()
                    },
                    active = selectedTypes.isNotEmpty(),
                )

                val reasonLabel = when {
                    selectedReasons.isEmpty() -> tr("原因")
                    selectedReasons.size == 1 -> reasonZh(selectedReasons.first())
                    else -> trf("原因 ({0})", selectedReasons.size)
                }
                MultiSelectDropdown(
                    label = reasonLabel,
                    options = reasonOptions,
                    selectedIds = selectedReasonsSet,
                    onApply = { newSet ->
                        selectedReasons.clear()
                        selectedReasons.addAll(newSet)
                        clearSelection()
                    },
                    active = selectedReasons.isNotEmpty(),
                )

                val organizationLabel = when (selectedOrganizations.size) {
                    0 -> tr("组织")
                    1 -> organizationOptions.first { it.id == selectedOrganizations.first() }.label
                    else -> trf("组织 ({0})", selectedOrganizations.size)
                }
                MultiSelectDropdown(
                    label = organizationLabel,
                    options = organizationOptions,
                    selectedIds = selectedOrganizationsSet,
                    onApply = { newSet ->
                        selectedOrganizations.clear()
                        selectedOrganizations.addAll(newSet)
                        clearSelection()
                    },
                    active = selectedOrganizations.isNotEmpty(),
                    enabled = organizationOptions.isNotEmpty(),
                    searchable = true,
                    dialogTitle = tr("筛选组织"),
                )

                if (availableRepos.isNotEmpty()) {
                    val repoOptions = remember(availableRepos) {
                        availableRepos.map { MultiSelectOption(it, it, R.drawable.oc_repo) }
                    }
                    val repoLabel = when {
                        selectedRepos.isEmpty() -> tr("仓库")
                        selectedRepos.size == 1 -> selectedRepos.first().substringAfterLast('/')
                        else -> trf("仓库 ({0})", selectedRepos.size)
                    }
                    MultiSelectDropdown(
                        label = repoLabel,
                        options = repoOptions,
                        selectedIds = selectedReposSet,
                        onApply = { newSet ->
                            selectedRepos.clear()
                            selectedRepos.addAll(newSet)
                            clearSelection()
                        },
                        active = selectedRepos.isNotEmpty(),
                        searchable = true,
                        dialogTitle = tr("筛选仓库"),
                    )
                }

                if (hasActiveFilter) {
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(g.danger.copy(alpha = 0.08f))
                            .border(1.dp, g.danger.copy(alpha = 0.25f), RoundedCornerShape(6.dp))
                            .clickable(onClick = ::clearFilters)
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Oc(R.drawable.oc_filter_remove, g.danger, 13.dp)
                            Spacer(Modifier.width(4.dp))
                            Text(tr("重置"), fontSize = 12.sp, color = g.danger, fontWeight = FontWeight.Medium)
                        }
                    }
                }
            }
            HDivider()

            Box(Modifier.weight(1f)) {
                val activeCloudFilter = selectedCloudFilter
                if (activeCloudFilter != null) {
                    val onlyUnreadQuery = activeCloudFilter.queryString.contains("is:unread", ignoreCase = true)
                    val cloudFiltered = remember(
                        cloudQueryItems, doneIds, doneThreadKeys, doneAtMap, doneUpdatedByKey,
                        readIds, readAtMap, readThreadsMap, markedUnreadIds, onlyUnreadQuery,
                    ) {
                        cloudQueryItems.filter { n ->
                            !com.mobilegh.data.isLocallyDoneEffective(n, doneIds, doneThreadKeys, doneAtMap, doneUpdatedByKey) &&
                                (!onlyUnreadQuery || state.unread(n))
                        }
                    }
                    ScrollbarLazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(0.dp).aboveNavigation()) {
                        item {
                            Row(
                                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    trf("GitHub 筛选器「{0}」（{1}）", activeCloudFilter.name, activeCloudFilter.queryString),
                                    fontSize = 11.sp, color = g.fgMuted, modifier = Modifier.weight(1f),
                                )
                                SectionActionChip(tr("刷新"), enabled = !cloudViewLoading) { refreshCloudView(filter, activeCloudFilter) }
                            }
                        }
                        if (cloudViewError != null) {
                            item { InlineError(cloudViewError!!, Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) { refreshCloudView(filter, activeCloudFilter) } }
                        }
                        if (cloudViewLoading && cloudFiltered.isEmpty()) {
                            item { Loading(Modifier.fillMaxWidth().height(288.dp), Skeleton.Issue) }
                        } else if (cloudFiltered.isEmpty()) {
                            item { EmptyState(tr("没有符合此 GitHub 筛选条件的通知"), R.drawable.oc_bell, Modifier.fillMaxWidth().height(240.dp)) }
                        } else {
                            boxedItems(cloudFiltered, key = { it.id }) { n ->
                                NotificationRow(
                                    n = n,
                                    grouped = false,
                                    state = state,
                                    saved = n.id in cloudNotif.savedThreadIds,
                                    canRestore = n.id in state.ignored || n.id in cloudNotif.ignoredThreadIds,
                                    cloudSavedSupported = cloudNotif.support != com.mobilegh.data.MobileCloudSupport.Unavailable,
                                    selection = false,
                                    selected = false,
                                    busy = busy || n.id in state.writing,
                                    onOpen = { open(n) },
                                    onToggleSelect = { toggleSelect(n) },
                                    onDone = { finish(n) },
                                    onToggleRead = { toggleRead(n) },
                                    onToggleSaved = { toggleSaved(n) },
                                    onUnsubscribe = { unsubscribe(listOf(n.id), false) },
                                    onIgnore = { askIgnore = n },
                                    onRestore = { restoreThread(n.id) },
                                )
                            }
                        }
                    }
                } else {
                val noMatches = tr("没有匹配的通知")
                PagedList(
                    pager,
                    state = listState,
                    empty = when {
                        hasActiveFilter -> noMatches
                        filter == 0 -> tr("没有未读通知")
                        else -> tr("暂无通知")
                    },
                    emptyIcon = R.drawable.oc_bell,
                    emptyAction = when {
                        hasActiveFilter -> tr("清除筛选")
                        filter == 0 -> tr("查看全部通知")
                        else -> tr("刷新")
                    },
                    onEmptyAction = when {
                        hasActiveFilter -> ::clearFilters
                        filter == 0 -> ({ filter = 1 })
                        else -> pager::refresh
                    },
                    autoLoad = !hasActiveFilter,
                    itemKey = { it.id },
                    extraItems = extraUnread,
                    // 和数量、全选共用去重后的匹配结果，已读条目仍留在列表。
                    itemFilter = { it.id in matchedIds },
                    filteredEmpty = when {
                        hasActiveFilter && !pager.end -> tr("已加载的通知里没有匹配的结果")
                        hasActiveFilter -> noMatches
                        filter == 0 -> tr("没有未读通知")
                        else -> tr("暂无通知")
                    },
                    groupKey = if (grouped) { n -> n.repository.id } else null,
                    groupHeader = { list ->
                        RepoHeader(
                            list,
                            onClick = { nav.push(Screen.Repo(list.first().repository.owner.login, list.first().repository.name)) },
                            onMarkRead = if (!busy && list.any { state.unread(it) }) ({ markRepoRead(list) }) else null,
                        )
                    },
                    header = {
                        // 仓库协作邀请和组织邀请不在通知接口里，这里单独合并进来，接受 / 拒绝与「仓库 → 待处理邀请」一致
                        item(key = "invites") { InvitationBlock() }
                        if (mutedCount > 0) item(key = "muted-notice") {
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 6.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(g.canvasSubtle)
                                    .border(1.dp, g.borderMuted, RoundedCornerShape(8.dp))
                                    .clickable { muteDialog = true }
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Oc(R.drawable.oc_bell_slash, g.fgMuted, 14.dp)
                                Text(
                                    trf("已按静音规则隐藏 {0} 条通知", mutedCount),
                                    fontSize = 12.sp,
                                    color = g.fgMuted,
                                    modifier = Modifier.weight(1f),
                                )
                                Text(tr("调整"), fontSize = 12.sp, color = g.accent, fontWeight = FontWeight.Medium)
                            }
                        }
                        if (busy) item(key = "bulk") {
                            BulkBanner(
                                state.busyLabel ?: "", state.busyDone, state.busyTotal,
                                // 只有逐条的批量操作可以取消；「全部标为已读」等单次请求没有可中断的点
                                onCancel = if (state.busyTotal > 0) ({ state.busyCancelRequested = true }) else null,
                            )
                        }
                    },
                    skeleton = Skeleton.Issue,
                ) { n ->
                    NotificationRow(
                        n = n,
                        grouped = grouped,
                        state = state,
                        saved = n.id in cloudNotif.savedThreadIds,
                        canRestore = n.id in state.ignored || n.id in cloudNotif.ignoredThreadIds,
                        cloudSavedSupported = cloudNotif.support != com.mobilegh.data.MobileCloudSupport.Unavailable,
                        selection = selection,
                        selected = n.id in selectedIds,
                        busy = busy || n.id in state.writing,
                        onOpen = { if (selection) toggleSelect(n) else open(n) },
                        onToggleSelect = { toggleSelect(n) },
                        onDone = { finish(n) },
                        onToggleRead = { toggleRead(n) },
                        onToggleSaved = { toggleSaved(n) },
                        onUnsubscribe = { unsubscribe(listOf(n.id), false) },
                        // 单条忽略先弹确认，确认后才真正调用接口
                        onIgnore = { askIgnore = n },
                        onRestore = { restoreThread(n.id) },
                    )
                }
                }
            }
            }
        }
    }

    if (confirmAll) {
        GhDialog(tr("全部标为已读"), { confirmAll = false }, confirm = tr("标为已读"), confirmEnabled = !busy && state.writing.isEmpty() && state.pending.isEmpty(), onConfirm = {
            if (state.busyLabel != null || state.writing.isNotEmpty() || state.pending.isNotEmpty()) return@GhDialog
            confirmAll = false
            state.busyLabel = tr("全部标为已读")
            // 单次请求没有逐条进度：总数记为 0，进度条显示为不确定状态
            state.busyDone = 0
            state.busyTotal = 0
            entry.scope.launch {
                try {
                    GitHub.markAllRead()
                    state.markedUnread.clear()
                    state.markMany(pager.items + state.known, asRead = true)
                    Badges.unread = 0
                    entry.login?.let { login ->
                        withContext(Dispatchers.IO) {
                            if (entry.generation == Session.generation && login == Session.login) {
                                com.mobilegh.data.WidgetStore.saveInbox(login, emptyList(), false)
                            }
                        }
                    }
                    ctx.toast(tr("已全部标为已读"))
                    pager.refresh()
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    ctx.toast(e.friendly())
                } finally {
                    state.busyLabel = null
                }
            }
        }) { Text(tr("确定将所有通知标记为已读吗？"), color = g.fg) }
    }

    askBulk?.let { kind ->
        val items = visible.filter { it.id in selectedIds }
        if (items.isNotEmpty()) {
            GhDialog(
                if (kind == BulkKind.Done) tr("将所选通知标为已完成？") else tr("忽略所选对话？"),
                onDismiss = { askBulk = null },
                confirm = if (kind == BulkKind.Done) tr("标为已完成") else kind.label,
                danger = kind == BulkKind.Ignore,
                onConfirm = {
                    askBulk = null
                    runBatch(kind, items)
                    clearSelection()
                },
            ) {
                Text(
                    if (kind == BulkKind.Done) {
                        when (cloudNotif.support) {
                            com.mobilegh.data.MobileCloudSupport.Supported ->
                                trf("这 {0} 条通知会从收件箱移到「已完成」。无法批量撤销，但可以在「已完成」里逐条移回。", items.size)
                            com.mobilegh.data.MobileCloudSupport.Unavailable ->
                                trf("这 {0} 条通知会从收件箱移到「已完成」。当前授权不支持移回收件箱，批量操作后无法撤销。", items.size)
                            else -> trf("这 {0} 条通知会从收件箱移到「已完成」，无法批量撤销。只有支持 GitHub 同步时，才能在「已完成」里逐条移回。", items.size)
                        }
                    } else {
                        trf("你将不再收到这 {0} 个对话的通知，即使有人 @ 你。要重新接收通知，请在各条通知的菜单里选「恢复订阅」。", items.size)
                    },
                    color = g.fg,
                )
            }
        }
    }

    askIgnore?.let { target ->
        GhDialog(
            tr("忽略此对话？"),
            onDismiss = { askIgnore = null },
            confirm = tr("忽略"),
            danger = true,
            onConfirm = {
                askIgnore = null
                unsubscribe(listOf(target.id), true)
            },
        ) {
            Text(
                trf("你将不再收到「{0}」的通知，即使有人 @ 你。要重新接收通知，请在这条通知的菜单里选「恢复订阅」。", target.subject.title.take(60)),
                color = g.fg,
            )
        }
    }

    if (muteDialog) {
        val current = com.mobilegh.data.NotificationMuteRules.config
        var notifyComments by remember(muteDialog) { mutableStateOf(current.notifyComments) }
        var notifyIssues by remember(muteDialog) { mutableStateOf(current.notifyIssues) }
        var notifyPrs by remember(muteDialog) { mutableStateOf(current.notifyPrs) }
        var notifyDiscussions by remember(muteDialog) { mutableStateOf(current.notifyDiscussions) }
        var notifyCi by remember(muteDialog) { mutableStateOf(current.notifyCi) }
        var notifyReleases by remember(muteDialog) { mutableStateOf(current.notifyReleases) }
        var muteBots by remember(muteDialog) { mutableStateOf(current.muteBots) }
        var mutedRepos by remember(muteDialog) { mutableStateOf(current.mutedRepos.toList().sorted()) }
        var mutedKeywords by remember(muteDialog) { mutableStateOf(current.mutedKeywords) }
        var repoDraft by remember(muteDialog) { mutableStateOf("") }
        var keywordDraft by remember(muteDialog) { mutableStateOf("") }
        fun saveAndClose() {
            val finalRepos = (mutedRepos + repoDraft.trim().lowercase()).filter { it.isNotEmpty() }.toSet()
            val finalKeywords = (mutedKeywords + keywordDraft.trim()).filter { it.isNotEmpty() }.distinct()
            com.mobilegh.data.NotificationMuteRules.update(
                com.mobilegh.data.NotificationMuteConfig(
                    muteBots = muteBots,
                    mutedRepos = finalRepos,
                    mutedKeywords = finalKeywords,
                    notifyComments = notifyComments,
                    notifyIssues = notifyIssues,
                    notifyPrs = notifyPrs,
                    notifyDiscussions = notifyDiscussions,
                    notifyCi = notifyCi,
                    notifyReleases = notifyReleases,
                ),
            )
            muteDialog = false
        }
        Dialog(
            onDismissRequest = { muteDialog = false },
            properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
        ) {
            Column(
                Modifier.fillMaxSize()
                    .background(g.canvas)
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .imePadding(),
            ) {
                Row(
                    Modifier.fillMaxWidth()
                        .background(g.header)
                        .padding(start = 4.dp, end = 12.dp, top = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OcButton(R.drawable.oc_arrow_left, { muteDialog = false }, description = tr("关闭"))
                    Spacer(Modifier.width(4.dp))
                    Text(
                        tr("通知提醒与静音"),
                        fontSize = 18.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = g.fg,
                        modifier = Modifier.weight(1f),
                    )
                    GhButton(tr("保存"), primary = true) { saveAndClose() }
                }
                HDivider()
                Column(
                    Modifier.fillMaxWidth()
                        .weight(1f)
                        .verticalScrollWithBar()
                        .padding(horizontal = 16.dp, vertical = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    val cardShape = RoundedCornerShape(12.dp)
                    Column(
                        Modifier.fillMaxWidth()
                            .clip(cardShape)
                            .background(g.canvas, cardShape)
                            .border(1.dp, g.border, cardShape)
                            .padding(horizontal = 14.dp, vertical = 6.dp),
                    ) {
                        SwitchRow(tr("评论、回复与 @ 提及"), tr("有人评论、回复你的 Issue / PR / 讨论或 @ 提及你时发送系统提醒"), notifyComments) { notifyComments = it }
                        HDivider()
                        SwitchRow(tr("Issue 提醒"), tr("收到新的或状态变更的 Issue 通知时发送系统提醒"), notifyIssues) { notifyIssues = it }
                        HDivider()
                        SwitchRow(tr("Pull Request 提醒"), tr("收到新的 PR 活动或评审通知时发送系统提醒"), notifyPrs) { notifyPrs = it }
                        HDivider()
                        SwitchRow(tr("讨论提醒"), tr("收到新的 Discussion 讨论通知时发送系统提醒"), notifyDiscussions) { notifyDiscussions = it }
                        HDivider()
                        SwitchRow(tr("CI / Actions 提醒"), tr("工作流失败或 CI 活动更新时发送系统提醒"), notifyCi) { notifyCi = it }
                        HDivider()
                        SwitchRow(tr("Release 与其他通知"), tr("关注的仓库发布新版本或其他仓库通知时发送系统提醒"), notifyReleases) { notifyReleases = it }
                    }
                    Column(
                        Modifier.fillMaxWidth()
                            .clip(cardShape)
                            .background(g.canvas, cardShape)
                            .border(1.dp, g.border, cardShape)
                            .padding(horizontal = 14.dp, vertical = 6.dp),
                    ) {
                        SwitchRow(tr("自动静音机器人通知"), tr("隐藏 Dependabot、Renovate 和 GitHub Actions 等机器人通知。"), muteBots) { muteBots = it }
                    }
                    MuteRuleListSection(
                        title = tr("静音仓库"),
                        placeholder = tr("输入 owner/repo"),
                        emptyText = tr("暂无静音仓库"),
                        items = mutedRepos,
                        draft = repoDraft,
                        onDraftChange = { repoDraft = it },
                        onAdd = { raw ->
                            val v = raw.trim().lowercase()
                            if (v.isNotEmpty() && v !in mutedRepos) mutedRepos = mutedRepos + v
                            repoDraft = ""
                        },
                        onRemove = { target -> mutedRepos = mutedRepos - target },
                    )
                    MuteRuleListSection(
                        title = tr("静音关键词"),
                        placeholder = tr("输入标题关键词"),
                        emptyText = tr("暂无静音关键词"),
                        items = mutedKeywords,
                        draft = keywordDraft,
                        onDraftChange = { keywordDraft = it },
                        onAdd = { raw ->
                            val v = raw.trim()
                            if (v.isNotEmpty() && mutedKeywords.none { it.equals(v, ignoreCase = true) }) {
                                mutedKeywords = mutedKeywords + v
                            }
                            keywordDraft = ""
                        },
                        onRemove = { target -> mutedKeywords = mutedKeywords - target },
                    )
                }
            }
        }
    }
}

private const val MUTE_RULE_PREVIEW_LIMIT = 3

@Composable
private fun MuteRuleListSection(
    title: String,
    placeholder: String,
    emptyText: String,
    items: List<String>,
    draft: String,
    onDraftChange: (String) -> Unit,
    onAdd: (String) -> Unit,
    onRemove: (String) -> Unit,
) {
    val g = Gh.c
    var fullDialogOpen by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(6.dp)
    Column(
        Modifier.fillMaxWidth()
            .clip(shape)
            .background(g.canvasSubtle, shape)
            .border(1.dp, g.borderMuted, shape)
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(title, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = g.fg)
            if (items.isNotEmpty()) {
                Spacer(Modifier.width(6.dp))
                Text("${items.size}", fontSize = 12.sp, color = g.fgMuted)
            }
            Spacer(Modifier.weight(1f))
            if (items.size > MUTE_RULE_PREVIEW_LIMIT) {
                SectionActionChip(trf("查看全部 ({0})", items.size)) { fullDialogOpen = true }
            }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            GhField(
                value = draft,
                onValueChange = onDraftChange,
                label = placeholder,
                modifier = Modifier.weight(1f),
                singleLine = true,
            )
            SectionActionChip(tr("添加"), enabled = draft.isNotBlank()) { onAdd(draft) }
        }
        if (items.isEmpty()) {
            Text(emptyText, fontSize = 12.sp, color = g.fgMuted)
        } else {
            val preview = items.take(MUTE_RULE_PREVIEW_LIMIT)
            val rowShape = RoundedCornerShape(6.dp)
            Column(
                Modifier.fillMaxWidth()
                    .clip(rowShape)
                    .background(g.canvas, rowShape)
                    .border(1.dp, g.borderMuted, rowShape),
            ) {
                preview.forEachIndexed { index, item ->
                    if (index > 0) HDivider(Modifier.padding(start = 10.dp))
                    MuteRuleRow(item) { onRemove(item) }
                }
                if (items.size > MUTE_RULE_PREVIEW_LIMIT) {
                    HDivider()
                    Row(
                        Modifier.fillMaxWidth()
                            .clickable { fullDialogOpen = true }
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                    ) {
                        Text(
                            trf("还有 {0} 项，点按查看全部", items.size - MUTE_RULE_PREVIEW_LIMIT),
                            fontSize = 12.sp,
                            color = g.accent,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
            }
        }
    }
    if (fullDialogOpen) {
        GhDialog(
            title = "$title (${items.size})",
            onDismiss = { fullDialogOpen = false },
            dismissText = tr("完成"),
        ) {
            if (items.isEmpty()) {
                Text(emptyText, fontSize = 13.sp, color = g.fgMuted)
            } else {
                val listShape = RoundedCornerShape(6.dp)
                Column(
                    Modifier.fillMaxWidth()
                        .heightIn(max = 360.dp)
                        .clip(listShape)
                        .background(g.canvasSubtle, listShape)
                        .border(1.dp, g.borderMuted, listShape)
                        .verticalScrollWithBar(),
                ) {
                    items.forEachIndexed { index, item ->
                        if (index > 0) HDivider(Modifier.padding(start = 12.dp))
                        MuteRuleRow(item) { onRemove(item) }
                    }
                }
            }
        }
    }
}

@Composable
private fun MuteRuleRow(text: String, onRemove: () -> Unit) {
    val g = Gh.c
    Row(
        Modifier.fillMaxWidth().padding(start = 10.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text,
            Modifier.weight(1f),
            fontSize = 13.sp,
            color = g.fg,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        OcButton(R.drawable.oc_x_circle, onRemove, tint = g.fgMuted, description = tr("移除"))
    }
}
