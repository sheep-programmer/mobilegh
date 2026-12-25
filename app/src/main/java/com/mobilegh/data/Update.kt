package com.mobilegh.data

import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import android.os.SystemClock
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.mobilegh.BuildConfig
import com.mobilegh.i18n.trf

/**
 * 在线更新：从 GitHub Release 读取最新版本，按当前设备架构挑选对应 APK。
 *
 * 下载复用 [Downloads]，因此公开仓库的 APK 会走已配置的加速节点；
 * 更新源就是本项目自己的 Release，无需额外的更新服务器。
 */
object Update {
    private const val OWNER = "sheep-programmer"
    private const val REPO = "mobilegh"
    internal const val REPOSITORY_URL = "https://github.com/$OWNER/$REPO"
    /** 界面相关的清理（删除下载记录）需要在主线程执行 */
    private val mainScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private const val PREFS = "update"
    private lateinit var prefs: SharedPreferences

    private lateinit var checks: UpdateChecks
    private val heartbeat = UpdateHeartbeat(mainScope, SystemClock::elapsedRealtime) {
        withContext(Dispatchers.IO) { check(quiet = true) }
    }

    fun init(ctx: Context) {
        prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        // A validator is only useful with the matching response, ABI and installed version.
        val key = "latest:${BuildConfig.VERSION_NAME}:$abi"
        val initial = prefs.getString(key, null)?.let { raw ->
            runCatching { Api.plain.decodeFromString<ReleaseSnapshot>(raw) }.getOrNull()
        } ?: ReleaseSnapshot()
        checks = UpdateChecks(initial, SystemClock::elapsedRealtime,
            fetch = { etag, force -> GitHub.latestReleaseConditional(OWNER, REPO, etag, force) },
            resolve = ::resolve,
            save = { prefs.edit().putString(key, Api.plain.encodeToString(it)).apply() },
        )
    }

    @Serializable
    data class Info(
        val version: String,
        val tag: String,
        val notes: String?,
        val assetName: String,
        val url: String,
        val size: Long,
        val digest: String? = null,
        val notesHtml: String? = null,
        val releaseUrl: String = REPOSITORY_URL,
    )

    /** 当前设备最匹配的 ABI 关键字，与 Release 资源命名保持一致 */
    val abi: String = when {
        Build.SUPPORTED_ABIS.any { it.equals("arm64-v8a", true) } -> "arm64-v8a"
        Build.SUPPORTED_ABIS.any { it.equals("armeabi-v7a", true) } -> "armeabi-v7a"
        Build.SUPPORTED_ABIS.any { it.equals("x86_64", true) } -> "x86_64"
        else -> "universal"
    }

    val checking get() = checks.checking
    val available get() = checks.snapshot.available
    val error get() = checks.error

    fun setForeground(visible: Boolean) = heartbeat.setForeground(visible)

    suspend fun check(force: Boolean = true, quiet: Boolean = false): Info? = checks.check(force, quiet)

    private fun resolve(rel: Release): Info? {
        val version = rel.tagName.trimStart('v', 'V')
        if (!isNewer(version, BuildConfig.VERSION_NAME)) return null
        val allApks = rel.assets.filter { it.name.endsWith(".apk", ignoreCase = true) }
        val apk = allApks.filter { !it.name.contains("translation", ignoreCase = true) }.ifEmpty { allApks }
        val asset = apk.firstOrNull { it.name.contains(abi, ignoreCase = true) }
            ?: apk.firstOrNull { it.name.contains("universal", ignoreCase = true) }
            ?: apk.firstOrNull()
            ?: return null
        return Info(version, rel.tagName, rel.body, asset.name, asset.browserDownloadUrl, asset.size, asset.digest,
            notesHtml = rel.bodyHtml, releaseUrl = rel.htmlUrl.ifBlank { REPOSITORY_URL },
        )
    }

    /**
     * 启动检查发现新版本时是否自动弹窗：同一版本只弹一次；选了「跳过此版本」后，这个版本不再自动提示
     * （设置里仍能手动查看与下载）。
     */
    fun shouldPrompt(info: Info): Boolean =
        ::prefs.isInitialized && shouldPromptUpdate(info.version, prefs.getString("skippedVersion", null), prompted)

    /** 本次运行中已经自动提示过的版本 */
    private var prompted: String? = null

    fun markPrompted(info: Info) { prompted = info.version }

    fun skip(info: Info) {
        prompted = info.version
        if (::prefs.isInitialized) prefs.edit().putString("skippedVersion", info.version).apply()
    }

    /** 是否是正在或等待安装的本应用安装包 */
    fun isPendingUpdate(filename: String): Boolean =
        ::prefs.isInitialized && prefs.getString("pendingFile", null) == filename

    /** 下载并安装；完成后调用方负责触发安装 */
    fun download(info: Info) {
        // 记下待安装的版本：下次启动时若已是这个版本，说明安装包已经装好，可以删除
        prefs.edit().putString("pendingFile", info.assetName).putString("pendingVersion", info.version).apply()
        Downloads.start(
            rawUrl = info.url,
            filename = info.assetName,
            isPrivate = false,
            mimeType = "application/vnd.android.package-archive",
            isAppUpdate = true,
            openDialog = true,
            digest = info.digest,
        )
    }

    /**
     * 启动时调用：上次下载的安装包对应的版本已经在运行，说明更新已装好。
     * 删除安装包和它的下载记录，释放空间；版本还没到（没装、或取消了）则保留，方便之后再装。
     */
    fun removeInstalledPackage(ctx: Context) {
        val file = prefs.getString("pendingFile", null) ?: return
        val version = prefs.getString("pendingVersion", null) ?: return
        if (!shouldRemoveInstalledPackage(version, BuildConfig.VERSION_NAME)) return
        prefs.edit().remove("pendingFile").remove("pendingVersion").apply()
        mainScope.launch {
            val installed = Downloads.tasks.filter { it.filename == file && it.state == DownloadState.Complete }
            installed.forEach { task ->
                Downloads.deleteFile(ctx, task)
                Downloads.forget(ctx, task)
            }
            if (installed.isNotEmpty()) AppLog.info("update", trf("已删除已安装更新的安装包：{0}", file))
        }
    }

    /** 版本号比较：按数字段依次比较，允许 "1.2.3" 形式 */
    fun isNewer(remote: String, current: String): Boolean = isNewerVersion(remote, current)
}

/**
 * 版本号比较：按数字段依次比较，允许 "1.2.3" 形式。
 * 放在 object 外面：单测不会初始化 [Update]（它依赖 android.os.Build）。
 */
internal fun isNewerVersion(remote: String, current: String): Boolean {
    val r = remote.split('.', '-', '+').mapNotNull { it.toIntOrNull() }
    val c = current.split('.', '-', '+').mapNotNull { it.toIntOrNull() }
    if (r.isEmpty()) return false
    for (i in 0 until maxOf(r.size, c.size)) {
        val a = r.getOrElse(i) { 0 }
        val b = c.getOrElse(i) { 0 }
        if (a != b) return a > b
    }
    return false
}

/**
 * 上次下载的安装包是否可以删除：记录下来的版本已经不低于当前运行的版本，
 * 说明新版本已经装好；版本无法识别时保守地保留安装包。
 */
internal fun shouldRemoveInstalledPackage(pendingVersion: String?, currentVersion: String): Boolean {
    if (pendingVersion.isNullOrBlank()) return false
    if (pendingVersion.none { it.isDigit() }) return false
    return !isNewerVersion(pendingVersion, currentVersion)
}
