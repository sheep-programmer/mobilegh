package com.mobilegh.data

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.mobilegh.MainActivity
import com.mobilegh.R
import com.mobilegh.i18n.tr
import com.mobilegh.i18n.trf

object MobileApprovalNotifications {
    const val EXTRA_REQUEST = "com.mobilegh.extra.APPROVAL_REQUEST"
    const val EXTRA_OPEN = "com.mobilegh.extra.OPEN_APPROVAL"
    private const val REQUEST_RC = 20001
    private const val REQUEST_ID = 20002
    private const val REQUEST_CHANNEL = "github_2fa_requests_v2"
    private const val LEGACY_REQUEST_CHANNEL = "github_2fa_requests"
    private const val LEGACY_MONITOR_CHANNEL = "github_2fa_monitor"

    /**
     * 频道只需建一次。这些调用都是到 system_server 的 binder 往返，system_server 忙的时候
     * 单次能阻塞好几秒；之前每次 onStart 都调一遍，卡顿看门狗抓到过
     * `deleteNotificationChannel` 阻塞主线程超过 5 秒。所以进程内只做一次。
     */
    @Volatile private var channelsReady = false
    private val channelLock = Any()

    fun allowed(context: Context): Boolean = (Build.VERSION.SDK_INT < 33 ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) &&
        NotificationManagerCompat.from(context).areNotificationsEnabled()

    /**
     * 验证请求通知只在应用不在前台时发送：应用开着就直接弹对话框，不做任何系统提醒。
     * 频道用普通重要级别（不悬浮、不打断），旧的「正在监控」常驻通知频道一并清掉。
     */
    fun channels(context: Context) {
        if (channelsReady) return
        synchronized(channelLock) {
            if (channelsReady) return
            val manager = context.getSystemService(NotificationManager::class.java) ?: return
            manager.createNotificationChannel(NotificationChannel(REQUEST_CHANNEL, tr("GitHub 两步验证"), NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = tr("MobileGH 不在前台时，收到 GitHub 数字验证请求就提醒你")
                lockscreenVisibility = Notification.VISIBILITY_PRIVATE
            })
            channelsReady = true
            // 删旧频道只是清理，失败不影响新频道
            runCatching { manager.deleteNotificationChannel(LEGACY_REQUEST_CHANNEL) }
            runCatching { manager.deleteNotificationChannel(LEGACY_MONITOR_CHANNEL) }
        }
    }

    private fun intent(context: Context, request: Int? = null): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            .putExtra(EXTRA_OPEN, true)
        request?.let { intent.putExtra(EXTRA_REQUEST, it) }
        return PendingIntent.getActivity(context, request ?: REQUEST_RC, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    private fun formatTime(epochMs: Long): String? {
        if (epochMs <= 0L) return null
        return runCatching {
            java.time.Instant.ofEpochMilli(epochMs)
                .atZone(java.time.ZoneId.systemDefault())
                .format(java.time.format.DateTimeFormatter.ofPattern("HH:mm:ss"))
        }.getOrNull()
    }

    fun request(context: Context, device: MobileApprovalDevice, request: MobileApprovalRequest): Boolean {
        channels(context)
        if (!allowed(context)) return false
        val ctx = request.context
        val timeText = formatTime(request.effectiveTimeMs)
        val summaryLine = trf("@{0}，点此输入浏览器上显示的数字", device.login)
        val details = buildList {
            add(summaryLine)
            timeText?.let { add(trf("时间：{0}", it)) }
            ctx?.device?.takeIf { it.isNotBlank() }?.let { add(trf("设备：{0}", it)) }
            ctx?.ip?.takeIf { it.isNotBlank() }?.let { add(trf("IP 地址：{0}", it)) }
            ctx?.location?.takeIf { it.isNotBlank() }?.let { add(trf("地点：{0}", it)) }
            ctx?.pushBody?.takeIf { it.isNotBlank() }?.let { add(it) }
        }
        val builder = NotificationCompat.Builder(context, REQUEST_CHANNEL).setSmallIcon(R.drawable.oc_shield_lock)
            .setContentTitle(tr("GitHub 验证请求"))
            .setContentText(summaryLine)
            .setContentIntent(intent(context, request.id)).setAutoCancel(true).setOnlyAlertOnce(true)
            .setTimeoutAfter(120_000).setPriority(NotificationCompat.PRIORITY_DEFAULT).setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
        if (details.size > 1) {
            builder.setStyle(NotificationCompat.BigTextStyle().bigText(details.joinToString("\n")))
        }
        val notification = builder.build()
        @Suppress("MissingPermission")
        return try {
            NotificationManagerCompat.from(context).notify(REQUEST_ID, notification)
            true
        } catch (_: SecurityException) { false }
    }

    fun clearRequest(context: Context) = NotificationManagerCompat.from(context).cancel(REQUEST_ID)
}
