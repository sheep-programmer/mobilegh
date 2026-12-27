package com.mobilegh.data

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import com.mobilegh.i18n.tr

/** Keep signing and user confirmation in the already registered GitHub Mobile app. */
object GitHubCompanion {
    const val PACKAGE = "com.github.android"
    const val STORE_URL = "https://play.google.com/store/apps/details?id=com.github.android"

    data class Availability(val installed: Boolean, val launchable: Boolean, val version: String? = null)

    fun availability(context: Context): Availability {
        return try {
            @Suppress("DEPRECATION")
            val info = context.packageManager.getPackageInfo(PACKAGE, 0)
            Availability(true, context.packageManager.getLaunchIntentForPackage(PACKAGE) != null, info.versionName)
        } catch (_: PackageManager.NameNotFoundException) {
            Availability(false, false)
        } catch (_: SecurityException) {
            Availability(false, false)
        }
    }

    /** No request ids, challenge digits, tokens or private Activity extras leave MobileGH. */
    fun open(context: Context): String? {
        val intent = context.packageManager.getLaunchIntentForPackage(PACKAGE)
            ?: return tr("找不到 GitHub Mobile，请先安装并登录这款官方应用")
        return try {
            // The package manager supplies the app's exported launcher. Don't guess private routes.
            context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            AppLog.info("auth", tr("已打开 GitHub Mobile；等待用户在官方 App 完成验证"))
            null
        } catch (_: ActivityNotFoundException) {
            tr("打不开 GitHub Mobile，请更新或重新启用这款官方应用")
        } catch (_: SecurityException) {
            tr("系统阻止了 GitHub Mobile 启动，请检查是否已启用该应用")
        }
    }

    fun openStore(context: Context): Boolean {
        return try {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$PACKAGE"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            true
        } catch (_: ActivityNotFoundException) {
            false
        } catch (_: SecurityException) {
            false
        }
    }
}
