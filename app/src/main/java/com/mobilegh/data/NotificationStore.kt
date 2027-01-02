package com.mobilegh.data

import android.content.Context
import android.content.SharedPreferences
import kotlinx.serialization.Serializable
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
)

/** REST 与 GraphQL 可能给同一条通知线程返回不同 id，按规范化主题地址识别同一线程。 */
fun notificationThreadKey(n: Notification): String {
    val subject = n.subject.url.orEmpty().substringBefore('?').substringBefore('#').trimEnd('/')
        .replace("https://api.github.com/repos/", "https://github.com/")
        .replace("/pulls/", "/pull/")
        .ifBlank { "${n.subject.type}|${n.subject.title.trim().lowercase()}" }
    return "${n.repository.fullName.trim().lowercase()}|$subject"
}

/** GitHub 不提供的通知状态按账号加密保存；未提交的撤销窗口不进入此存储。 */
object NotificationStore {
    internal class Storage(val prefs: SharedPreferences?) {
        val cache = ConcurrentHashMap<String, LocalNotifications>()
    }

    @Volatile internal var storage = Storage(null)

    fun init(ctx: Context) { storage = Storage(ctx.getSharedPreferences("local_notifications", Context.MODE_PRIVATE)) }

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
        WidgetStore.invalidateInbox(login)
    }

    /** 通知栏快捷操作等非页面入口标为已读时，同步写入本机状态，避免主页角标与小组件回弹。 */
    fun markReadLocal(login: String, threadId: String) {
        val prev = read(login)
        val nextUnread = prev.unread.filterNot { it == threadId }
        val nextRead = if (threadId in prev.read) prev.read else (prev.read + threadId).takeLast(5000)
        if (nextUnread == prev.unread && nextRead == prev.read) return
        runCatching { save(login, prev.copy(read = nextRead, unread = nextUnread)) }
    }

    fun unread(login: String, server: List<Notification>): List<Notification> {
        val local = read(login)
        val doneIds = local.done.mapTo(HashSet()) { it.id }
        val doneThreads = local.done.mapTo(HashSet(), ::notificationThreadKey)
        val read = local.read.toHashSet()
        val unread = local.unread.toHashSet()
        val seenIds = HashSet<String>()
        val seenThreads = HashSet<String>()
        return (server.asSequence() + local.known.asSequence().filter { it.id in unread })
            .filter {
                it.id !in doneIds &&
                    notificationThreadKey(it) !in doneThreads &&
                    (it.id in unread || (it.unread && it.id !in read)) &&
                    seenIds.add(it.id) &&
                    seenThreads.add(notificationThreadKey(it))
            }
            .map { it.copy(unread = true) }
            .toList()
    }
}
