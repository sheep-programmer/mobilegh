package com.mobilegh.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.mobilegh.R
import com.mobilegh.data.AppLog
import com.mobilegh.data.BackgroundNotificationSettings
import com.mobilegh.data.GitHub
import com.mobilegh.data.GitLinks
import com.mobilegh.data.MobileApprovalNotifications
import com.mobilegh.data.Notification as GitHubNotification
import com.mobilegh.data.NotificationStore
import com.mobilegh.data.Session
import com.mobilegh.data.notificationThreadKey
import com.mobilegh.i18n.tr
import com.mobilegh.i18n.trc
import com.mobilegh.nav.Tab
import com.mobilegh.widget.WidgetIntents
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull

class NotificationPollingWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        return try {
            if (NotificationStore.storage.prefs == null) NotificationStore.init(applicationContext)
            val previews = HashMap<String, GitLinks.CommentPreview>()
            NotificationPollRunner.run(
                config = { BackgroundNotificationSettings.config },
                login = { Session.login },
                generation = { Session.generation },
                foreground = { BackgroundNotificationSettings.foreground },
                fetch = {
                    val server = GitHub.notifications(all = false, participating = false, page = 1, force = true)
                    val login = Session.login
                    val unread = if (login != null) {
                        NotificationStore.rememberServerInbox(login, server)
                        NotificationStore.unread(login, server)
                    } else server
                    val alreadySent = if (login != null) BackgroundNotificationSettings.notified(login) else emptyMap()
                    // 对最新几条待发送通知尽力拉取最新评论摘要，超时或失败不影响投递。
                    unread.asSequence()
                        .filter { it.unread && alreadySent[it.id] != it.updatedAt.orEmpty() }
                        .take(5)
                        .forEach { n ->
                            val latest = n.subject.latestCommentUrl?.takeIf { it.isNotBlank() } ?: return@forEach
                            val preview = withTimeoutOrNull(2_500L) {
                                runCatching { GitLinks.commentPreview(latest) }.getOrNull()
                            }
                            if (preview != null) previews[n.id] = preview
                        }
                    unread
                },
                notified = BackgroundNotificationSettings::notified,
                deliver = { GitHubNotificationDelivery.show(applicationContext, it, previews[it.id]) },
                record = { BackgroundNotificationSettings.recordNotified(requireNotNull(Session.login), it) },
            )
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.warn("notifications", tr("后台通知检查失败"), e)
            Result.retry()
        }
    }

    companion object {
        private const val UNIQUE = "github_notification_polling"

        fun sync(ctx: Context) {
            if (!BackgroundNotificationSettings.config.enabled || Session.login == null) {
                WorkManager.getInstance(ctx.applicationContext).cancelUniqueWork(UNIQUE)
                return
            }
            val manager = WorkManager.getInstance(ctx.applicationContext)
            val request = PeriodicWorkRequestBuilder<NotificationPollingWorker>(15, TimeUnit.MINUTES)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            manager.enqueueUniquePeriodicWork(UNIQUE, ExistingPeriodicWorkPolicy.UPDATE, request)
        }
    }
}

/** 通用 GitHub 收件箱提醒与两步验证提醒分频道，避免用户只能同时开关两种功能。 */
object GitHubNotificationDelivery {
    private const val CHANNEL = "github_inbox_updates"
    private const val GROUP = "github_inbox"
    private const val SUMMARY_ID = 31000
    const val EXTRA_NOTIFICATION_ID = "github_notification_id"
    const val EXTRA_NOTIFICATION_UPDATED_AT = "github_notification_updated_at"
    const val EXTRA_NOTIFICATION_THREAD_KEY = "github_notification_thread_key"
    const val EXTRA_NOTIFICATION_NOTIF_ID = "github_notification_notif_id"

    private val SUBJECT_NUM_REGEX = Regex("""/(\d+)$""")

    internal fun formatReasonLabel(reason: String): String = when (reason.lowercase()) {
        "assign" -> tr("被指派")
        "mention" -> tr("被提及")
        "review_requested" -> tr("评审请求")
        "author" -> tr("作者")
        "comment" -> trc("评论", "reason")
        "team_mention" -> tr("团队提及")
        "state_change" -> tr("状态变化")
        "ci_activity" -> tr("CI 活动")
        "security_alert" -> tr("安全告警")
        "subscribed" -> tr("订阅")
        "invitation" -> tr("邀请")
        "manual" -> tr("手动订阅")
        "approval_requested" -> tr("等待批准")
        else -> reason
    }

    internal fun formatTypeLabel(type: String): String = when (type) {
        "Issue" -> "Issue"
        "PullRequest" -> "PR"
        "Discussion" -> tr("讨论")
        "Release" -> "Release"
        "Commit" -> "Commit"
        "CheckSuite", "WorkflowRun" -> "Actions"
        "RepositoryInvitation" -> tr("仓库邀请")
        "RepositoryVulnerabilityAlert", "RepositoryDependabotAlertsThread" -> tr("安全告警")
        else -> type
    }

    internal fun formatNotificationTitle(n: GitHubNotification): String {
        val rawTitle = n.subject.title.ifBlank { tr("GitHub 通知") }
        val num = SUBJECT_NUM_REGEX.find(n.subject.url.orEmpty().substringBefore('?').substringBefore('#'))
            ?.groupValues?.get(1)
        return if (num != null && n.subject.type in setOf("Issue", "PullRequest", "Discussion") && !rawTitle.startsWith("#$num")) {
            "#$num $rawTitle"
        } else rawTitle
    }

    internal fun formatNotificationText(
        n: GitHubNotification,
        repo: String,
        preview: GitLinks.CommentPreview? = null,
    ): Pair<String, String> {
        val reason = formatReasonLabel(n.reason)
        val typeLabel = formatTypeLabel(n.subject.type)
        val meta = listOf(repo, typeLabel, reason).filter { it.isNotBlank() }.joinToString(" · ")
        val snippet = preview?.snippet?.takeIf { it.isNotBlank() }
        val author = preview?.author?.takeIf { it.isNotBlank() }
        val bodyLine = when {
            author != null && snippet != null -> "@$author: $snippet"
            snippet != null -> snippet
            author != null -> "@$author · $reason"
            else -> meta
        }
        val expanded = buildList {
            if (meta.isNotBlank()) add(meta)
            if (bodyLine != meta) add(bodyLine)
            else if (n.subject.title.isNotBlank()) add(n.subject.title)
        }.joinToString("\n")
        return bodyLine to expanded
    }

    fun cancel(ctx: Context, threadId: String) {
        if (threadId.isBlank()) return
        runCatching { NotificationManagerCompat.from(ctx.applicationContext).cancel(threadId.hashCode()) }
    }

    fun show(ctx: Context, n: GitHubNotification, preview: GitLinks.CommentPreview? = null): Boolean {
        if (!MobileApprovalNotifications.allowed(ctx)) return false
        val manager = ctx.getSystemService(NotificationManager::class.java) ?: return false
        manager.createNotificationChannel(NotificationChannel(CHANNEL, tr("GitHub 收件箱"), NotificationManager.IMPORTANCE_DEFAULT).apply {
            description = tr("有新的未读通知时提醒你，包括评论、回复、Issue、PR 和仓库更新")
            lockscreenVisibility = Notification.VISIBILITY_PRIVATE
        })
        val repo = n.repository.fullName.ifBlank {
            listOf(n.repository.owner.login, n.repository.name).filter { it.isNotBlank() }.joinToString("/")
        }
        val threadKey = notificationThreadKey(n)
        val targetUrl = preview?.htmlUrl?.takeIf { it.isNotBlank() } ?: n.subject.url
        val notifId = n.id.hashCode()
        val open = WidgetIntents.open(ctx, Tab.Notifications, targetUrl).apply {
            // 不同线程不能使用同一 PendingIntent，否则 extra 会互相覆盖。
            data = android.net.Uri.parse("mobilegh://notification/${n.id}")
            putExtra(EXTRA_NOTIFICATION_ID, n.id)
            putExtra(EXTRA_NOTIFICATION_UPDATED_AT, n.updatedAt)
            putExtra(EXTRA_NOTIFICATION_THREAD_KEY, threadKey)
            putExtra(EXTRA_NOTIFICATION_NOTIF_ID, notifId)
        }
        val content = PendingIntent.getActivity(ctx, notifId, open, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val title = formatNotificationTitle(n)
        val (bodyLine, expandedText) = formatNotificationText(n, repo, preview)
        val subText = listOf(repo, formatReasonLabel(n.reason)).filter { it.isNotBlank() }.joinToString(" · ")
        val builder = NotificationCompat.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.oc_bell)
            .setContentTitle(title)
            .setContentText(bodyLine)
            .setSubText(subText.ifBlank { null })
            .setStyle(NotificationCompat.BigTextStyle().bigText(expandedText))
            .setContentIntent(content)
            .setAutoCancel(true)
            .setGroup(GROUP)
            .setCategory(NotificationCompat.CATEGORY_SOCIAL)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .addAction(
                R.drawable.oc_check,
                tr("标为已读"),
                NotificationActionReceiver.markReadIntent(ctx, n.id, notifId, n.updatedAt, threadKey),
            )
        NotificationActionReceiver.parseIssueTarget(n.subject.url, n.subject.type)?.let { (owner, repoName, number) ->
            builder.addAction(
                NotificationActionReceiver.quickReplyAction(ctx, n.id, notifId, owner, repoName, number, n.updatedAt, threadKey),
            )
        }
        val notification = builder.build()
        @Suppress("MissingPermission")
        return try {
            val compat = NotificationManagerCompat.from(ctx)
            compat.notify(notifId, notification)
            compat.notify(SUMMARY_ID, NotificationCompat.Builder(ctx, CHANNEL)
                .setSmallIcon(R.drawable.oc_bell)
                .setContentTitle(tr("GitHub 通知"))
                .setContentText(tr("有新的未读通知"))
                .setContentIntent(PendingIntent.getActivity(ctx, SUMMARY_ID,
                    WidgetIntents.open(ctx, Tab.Notifications), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
                .setAutoCancel(true).setGroup(GROUP).setGroupSummary(true)
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE).build())
            true
        } catch (_: SecurityException) { false }
    }
}
