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
import com.mobilegh.i18n.tr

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
        val key = "latest-v2:${BuildConfig.VERSION_NAME}:$abi"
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
        val publishedAt: String? = null,
    )

    /** 当前设备最匹配的 ABI 关键字，与 Release 资源命名保持一致 */
    val abi: String = Build.SUPPORTED_ABIS.firstOrNull {
        it in setOf("arm64-v8a", "armeabi-v7a", "x86_64")
    } ?: "universal"

    val checking get() = checks.checking
    val available get() = checks.snapshot.available
    val error get() = checks.error

    fun setForeground(visible: Boolean) = heartbeat.setForeground(visible)

    suspend fun check(force: Boolean = true, quiet: Boolean = false): Info? = checks.check(force, quiet)

    private fun resolve(rel: Release): Info? {
        val version = rel.tagName.trimStart('v', 'V')
        if (!isNewer(version, BuildConfig.VERSION_NAME)) return null
        val asset = selectUpdateApk(rel.assets, abi)
            ?: throw IllegalStateException(tr("新版本暂时没有适合此设备的安装包，请稍后再试"))
        return Info(version, rel.tagName, rel.body, asset.name, asset.browserDownloadUrl, asset.size, asset.digest,
            notesHtml = rel.bodyHtml, releaseUrl = rel.htmlUrl.ifBlank { "$REPOSITORY_URL/releases/tag/${Api.encodeSegment(rel.tagName)}" },
            publishedAt = rel.publishedAt ?: rel.createdAt,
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

    // 各版本的文件名相同，下载目录还可能自动增加序号。仅跟踪用户实际选择的更新任务。
    internal fun isPendingUpdate(task: DownloadTask): Boolean =
        ::prefs.isInitialized && task.isAppUpdate && task.key == prefs.getString("pendingKey", null)

    fun download(info: Info) {
        val taskKey = Downloads.start(
            rawUrl = info.url, filename = info.assetName, isPrivate = false,
            mimeType = "application/vnd.android.package-archive",
            isAppUpdate = true, openDialog = true, digest = info.digest,
        )
        rememberDownload(taskKey, info.version)
    }

    internal fun rememberDownload(key: String, version: String) {
        prefs.edit().putString("pendingKey", key).putString("pendingVersion", version).remove("pendingFile").apply()
    }

    internal fun replacePending(previous: DownloadTask, key: String) {
        if (isPendingUpdate(previous)) prefs.edit().putString("pendingKey", key).apply()
    }

    fun removeInstalledPackage(ctx: Context) {
        val version = prefs.getString("pendingVersion", null) ?: return
        if (!shouldRemoveInstalledPackage(version, BuildConfig.VERSION_NAME)) return
        val key = prefs.getString("pendingKey", null)
        val legacy = prefs.getString("pendingFile", null)
        mainScope.launch {
            val task = Downloads.tasks.singleOrNull { installedUpdateMatches(it, key, legacy, version) }
            if (task != null) {
                val removed = Downloads.deleteFile(ctx, task)
                if (!removed && withContext(Dispatchers.IO) { Downloads.fileExists(task) }) return@launch
                Downloads.forget(ctx, task)
                if (removed) AppLog.info("update", trf("已删除已安装更新的安装包：{0}", task.filename))
            }
            if (key == prefs.getString("pendingKey", null) && version == prefs.getString("pendingVersion", null)) {
                prefs.edit().remove("pendingKey").remove("pendingFile").remove("pendingVersion").apply()
            }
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
    if (!Regex("""[0-9]+(?:[.+-][0-9]+)*""").matches(pendingVersion)) return false
    return !isNewerVersion(pendingVersion, currentVersion)
}

internal fun installedUpdateMatches(task: DownloadTask, key: String?, legacyName: String?, version: String): Boolean {
    if (!task.isAppUpdate || task.state != DownloadState.Complete) return false
    if (key != null) return task.key == key
    if (legacyName.isNullOrBlank() || (task.requestedFilename ?: task.filename) != legacyName) return false
    return listOf("v$version", version).any { task.url == "${Update.REPOSITORY_URL}/releases/download/$it/$legacyName" }
}

internal fun DownloadTask.matchesUpdate(info: Update.Info): Boolean =
    isAppUpdate && !isPrivate && url == info.url && (requestedFilename ?: filename) == info.assetName &&
        expectedSha256 == trustedSha256(info.digest) &&
        (state != DownloadState.Complete || info.size <= 0 || downloaded == info.size)

private val updateAbi = Regex("""(?:^|[-_.])(arm64-v8a|armeabi-v7a|x86_64|x86|universal)(?=[-_.]|$)""", RegexOption.IGNORE_CASE)

internal fun selectUpdateApk(assets: List<Asset>, abi: String): Asset? {
    val apks = assets.filter {
        it.name.endsWith(".apk", true) && !it.name.contains("translation", true) && !it.name.contains("debug", true) &&
            it.browserDownloadUrl.startsWith("https://", true) && (it.digest.isNullOrBlank() || trustedSha256(it.digest) != null)
    }
    fun arch(asset: Asset) = updateAbi.find(asset.name)?.groupValues?.get(1)?.lowercase()
    return apks.firstOrNull { arch(it) == abi } ?: apks.firstOrNull { arch(it) == "universal" }
        ?: apks.singleOrNull { it.name.equals("app-release.apk", true) || it.name.equals("mobilegh.apk", true) }
}
