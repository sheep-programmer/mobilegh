package com.mobilegh.data

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import com.mobilegh.i18n.tr

@Serializable
data class LocalNotifications(
    val read: List<String> = emptyList(),
    val unread: List<String> = emptyList(),
    val done: List<Notification> = emptyList(),
    val known: List<Notification> = emptyList(),
    /** 本机忽略过的线程 id：GitHub 列表不返回订阅状态，「恢复订阅」只能对这里记录的线程使用 */
    val ignored: List<String> = emptyList(),
    /** 标记已读时线程的服务端 updatedAt，用于识别后续新评论/新回复 */
    val readAt: Map<String, String> = emptyMap(),
    /** 标记已完成时线程的服务端 updatedAt（按 id 与 threadKey），新活动到来时自动回到收件箱 */
    val doneAt: Map<String, String> = emptyMap(),
    /** 按规范化 threadKey 记录本机已读时间戳，用于从任意页面打开 Issue/PR/讨论后同步已读 */
    val readThreads: Map<String, String> = emptyMap(),
)

private val GENERIC_NOTIFICATION_SUBJECT_URL = Regex(
    """^https?://[^/]+/[^/]+/[^/]+(?:/(?:actions|releases|commits|issues|pulls|discussions|security(?:/[a-z-]+)?))?$""",
    RegexOption.IGNORE_CASE,
)

/** REST 与 GraphQL 可能给同一条通知线程返回不同 id，按规范化主题地址识别同一线程。 */
fun notificationThreadKey(n: Notification): String {
    val raw = n.subject.url.orEmpty().substringBefore('?').substringBefore('#').trimEnd('/')
        .replace("https://api.github.com/repos/", "https://github.com/")
        .replace("/pulls/", "/pull/")
        .lowercase()
    val subject = if (raw.isBlank() || GENERIC_NOTIFICATION_SUBJECT_URL.matches(raw)) {
        "${n.subject.type}|${n.subject.title.trim().lowercase().ifBlank { n.id }}"
    } else raw
    return "${n.repository.fullName.trim().lowercase()}|$subject"
}

/** 构造 Issue / PR / Discussion 页面的规范化线程键，用于阅读正文时同步关联通知。 */
fun threadKeyForWebUrl(owner: String, repo: String, segment: String, number: Int): String {
    val o = owner.trim().lowercase()
    val r = repo.trim().lowercase()
    val seg = if (segment.equals("pulls", ignoreCase = true)) "pull" else segment.trim().lowercase()
    return "$o/$r|https://github.com/$o/$r/$seg/$number"
}

/** 构造 Release / Commit 等带字符串标识页面的规范化线程键。 */
fun threadKeyForSegment(owner: String, repo: String, segment: String, id: String): String {
    val o = owner.trim().lowercase()
    val r = repo.trim().lowercase()
    val seg = segment.trim().lowercase()
    val ident = id.trim().lowercase()
    return "$o/$r|https://github.com/$o/$r/$seg/$ident"
}

fun parseNotificationInstant(timestamp: String?): Instant? =
    timestamp?.trim()?.takeIf { it.isNotEmpty() }?.let { runCatching { Instant.parse(it) }.getOrNull() }

fun latestNotificationTimestamp(a: String?, b: String?): String? {
    val ta = a?.trim()?.takeIf { it.isNotEmpty() }
    val tb = b?.trim()?.takeIf { it.isNotEmpty() }
    if (ta == null) return tb
    if (tb == null) return ta
    val ia = parseNotificationInstant(ta)
    val ib = parseNotificationInstant(tb)
    return when {
        ia != null && ib != null -> if (ib.isAfter(ia)) tb else ta
        else -> maxOf(ta, tb)
    }
}

/** 服务端线程更新时间严格晚于本地已读/完成记录时，说明有新回复、新评论或 CI 重新运行。 */
fun hasNewerServerActivity(serverUpdatedAt: String?, localStamp: String?): Boolean {
    val server = parseNotificationInstant(serverUpdatedAt) ?: return false
    val local = parseNotificationInstant(localStamp) ?: return false
    return server.isAfter(local)
}

internal fun isLocallyReadEffective(
    n: Notification,
    readIds: Set<String>,
    readAt: Map<String, String>,
    readThreads: Map<String, String>,
): Boolean {
    val key = notificationThreadKey(n)
    val stamp = latestNotificationTimestamp(readAt[n.id], readThreads[key])
    if (stamp != null) {
        return !(n.unread && hasNewerServerActivity(n.updatedAt, stamp))
    }
    return n.id in readIds
}

internal fun isLocallyDoneEffective(
    n: Notification,
    doneIds: Set<String>,
    doneThreadKeys: Set<String>,
    doneAt: Map<String, String>,
    doneItemUpdatedAtByKey: Map<String, String?>,
): Boolean {
    val key = notificationThreadKey(n)
    if (n.id !in doneIds && key !in doneThreadKeys) return false
    val stamp = latestNotificationTimestamp(
        doneAt[n.id],
        latestNotificationTimestamp(doneAt[key], doneItemUpdatedAtByKey[key]),
    )
    if (n.unread && hasNewerServerActivity(n.updatedAt, stamp)) return false
    return true
}

/** GitHub 不提供的通知状态按账号加密保存；未提交的撤销窗口不进入此存储。 */
object NotificationStore {
    internal class Storage(val prefs: SharedPreferences?) {
        val cache = ConcurrentHashMap<String, LocalNotifications>()
        val serverInbox = ConcurrentHashMap<String, List<Notification>>()
    }

    @Volatile internal var storage = Storage(null)
    private val mutableChanges = MutableStateFlow(0L)
    val changes: StateFlow<Long> = mutableChanges.asStateFlow()

    fun init(ctx: Context) { storage = Storage(ctx.getSharedPreferences("local_notifications", Context.MODE_PRIVATE)) }

    private fun notifyChanged() {
        mutableChanges.value = mutableChanges.value + 1L
    }

    fun rememberServerInbox(login: String, items: List<Notification>) {
        if (login.isBlank()) return
        storage.serverInbox[login.lowercase()] = items
    }

    fun read(login: String): LocalNotifications {
        val current = storage
        val key = login.lowercase()
        return current.cache.getOrPut(key) {
            current.prefs?.getString(key, null)?.let { encrypted ->
                runCatching { Api.plain.decodeFromString(LocalNotifications.serializer(), Crypto.decrypt(encrypted)) }
                    .onFailure { AppLog.warn("notifications", tr("本机通知状态读取失败")) }.getOrNull()
            } ?: LocalNotifications()
        }
    }

    /** 调用者在 IO 上执行，账号作为参数固定，不使用保存时的当前账号。 */
    fun save(login: String, value: LocalNotifications) {
        val current = storage
        val key = login.lowercase()
        if (current.cache[key] == value) return
        val encrypted = Crypto.encrypt(Api.plain.encodeToString(LocalNotifications.serializer(), value))
        check(current.prefs?.edit()?.putString(key, encrypted)?.commit() == true) { tr("无法保存本机通知状态") }
        current.cache[key] = value
        notifyChanged()
        WidgetStore.invalidateInbox(login)
    }

    /** 通知栏快捷操作、系统通知点按等入口标为已读时，同步写入本机状态与时间戳，避免角标与列表回弹。 */
    fun markReadLocal(
        login: String,
        threadId: String,
        updatedAt: String? = null,
        threadKey: String? = null,
    ) {
        val prev = read(login)
        val matched = (storage.serverInbox[login.lowercase()].orEmpty() + prev.known)
            .firstOrNull { it.id == threadId || (threadKey != null && notificationThreadKey(it) == threadKey) }
        val resolvedKey = threadKey?.takeIf { it.isNotBlank() } ?: matched?.let(::notificationThreadKey)
        val stamp = latestNotificationTimestamp(updatedAt, matched?.updatedAt) ?: Instant.now().toString()
        val nextUnread = prev.unread.filterNot { it == threadId }
        val nextRead = if (threadId in prev.read) prev.read else (prev.read + threadId).takeLast(5000)
        val nextReadAt = LinkedHashMap(prev.readAt).apply {
            put(threadId, latestNotificationTimestamp(get(threadId), stamp) ?: stamp)
            while (size > 5000) remove(entries.first().key)
        }
        val nextReadThreads = LinkedHashMap(prev.readThreads).apply {
            if (resolvedKey != null) put(resolvedKey, latestNotificationTimestamp(get(resolvedKey), stamp) ?: stamp)
            while (size > 5000) remove(entries.first().key)
        }
        val next = prev.copy(read = nextRead, unread = nextUnread, readAt = nextReadAt, readThreads = nextReadThreads)
        if (next == prev) return
        val current = storage
        val key = login.lowercase()
        current.cache[key] = next
        notifyChanged()
        runCatching {
            val encrypted = Crypto.encrypt(Api.plain.encodeToString(LocalNotifications.serializer(), next))
            current.prefs?.edit()?.putString(key, encrypted)?.commit()
            WidgetStore.invalidateInbox(login)
        }
    }

    /**
     * 在任意页面阅读了 Issue / PR / Discussion 正文后调用：
     * 立即按线程键写入本机已读状态，并返回匹配到的未读通知列表（供调用方同步远端已读与取消系统提醒）。
     */
    fun markViewedThreadsRead(
        login: String,
        threadKeys: Set<String>,
        viewedTimestamp: String? = null,
    ): List<Notification> {
        if (login.isBlank() || threadKeys.isEmpty()) return emptyList()
        val prev = read(login)
        val server = storage.serverInbox[login.lowercase()].orEmpty()
        val combined = (server + prev.known).distinctBy { it.id }
        val matched = combined.filter { notificationThreadKey(it) in threadKeys }
        val matchedUnread = matched.filter {
            val doneIds = prev.done.mapTo(HashSet()) { d -> d.id }
            val doneKeys = prev.done.mapTo(HashSet(), ::notificationThreadKey)
            val doneMap = prev.done.associate { d -> notificationThreadKey(d) to d.updatedAt }
            !isLocallyDoneEffective(it, doneIds, doneKeys, prev.doneAt, doneMap) &&
                (it.id in prev.unread || (it.unread && !isLocallyReadEffective(it, prev.read.toSet(), prev.readAt, prev.readThreads)))
        }
        val stamp = matched.mapNotNull { it.updatedAt }
            .fold(viewedTimestamp?.takeIf { it.isNotBlank() }) { acc, cur -> latestNotificationTimestamp(acc, cur) }
            ?: Instant.now().toString()
        val matchedIds = matched.mapTo(LinkedHashSet()) { it.id }
        val nextUnread = prev.unread.filterNot { it in matchedIds }
        val nextRead = (prev.read + matchedIds.filterNot { it in prev.read }).takeLast(5000)
        val nextReadAt = LinkedHashMap(prev.readAt).apply {
            matched.forEach { n ->
                val s = latestNotificationTimestamp(n.updatedAt, stamp) ?: stamp
                put(n.id, latestNotificationTimestamp(get(n.id), s) ?: s)
            }
            while (size > 5000) remove(entries.first().key)
        }
        val nextReadThreads = LinkedHashMap(prev.readThreads).apply {
            threadKeys.forEach { tk ->
                put(tk, latestNotificationTimestamp(get(tk), stamp) ?: stamp)
            }
            while (size > 5000) remove(entries.first().key)
        }
        val next = prev.copy(read = nextRead, unread = nextUnread, readAt = nextReadAt, readThreads = nextReadThreads)
        if (next != prev) {
            val current = storage
            val key = login.lowercase()
            current.cache[key] = next
            notifyChanged()
            runCatching {
                val encrypted = Crypto.encrypt(Api.plain.encodeToString(LocalNotifications.serializer(), next))
                current.prefs?.edit()?.putString(key, encrypted)?.commit()
                WidgetStore.invalidateInbox(login)
            }
        }
        return matchedUnread
    }

    fun unread(login: String, server: List<Notification>): List<Notification> {
        val local = read(login)
        val doneIds = local.done.mapTo(HashSet()) { it.id }
        val doneThreads = local.done.mapTo(HashSet(), ::notificationThreadKey)
        val doneUpdatedByKey = local.done.associate { notificationThreadKey(it) to it.updatedAt }
        val read = local.read.toHashSet()
        val unread = local.unread.toHashSet()
        val seenIds = HashSet<String>()
        val seenThreads = HashSet<String>()
        return (server.asSequence() + local.known.asSequence().filter { it.id in unread })
            .filter {
                !isLocallyDoneEffective(it, doneIds, doneThreads, local.doneAt, doneUpdatedByKey) &&
                    (it.id in unread || (it.unread && !isLocallyReadEffective(it, read, local.readAt, local.readThreads))) &&
                    seenIds.add(it.id) &&
                    seenThreads.add(notificationThreadKey(it))
            }
            .map { it.copy(unread = true) }
            .toList()
    }
}
