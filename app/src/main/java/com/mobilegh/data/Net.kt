package com.mobilegh.data

import android.content.Context
import android.content.SharedPreferences
import android.net.ConnectivityManager
import android.net.Network
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URI
import java.util.Collections
import java.util.concurrent.TimeUnit
import com.mobilegh.i18n.tr

enum class NodeType { Direct, JsDelivr, Prefix }

@Serializable
data class CdnNode(val id: String, val name: String, val type: NodeType, val base: String, val custom: Boolean = false)

/** 一次下载尝试：使用哪个节点、该节点上的实际地址 */
@Serializable
data class DownloadTarget(val nodeId: String, val nodeName: String, val url: String)

/**
 * 网络加速：为 raw 文件、README 图片、Release 下载、克隆地址选择最快的 CDN / 代理节点。
 *
 * 镜像请求只用于公开内容。私有仓库和需要授权的请求走 GitHub。
 */
object Net {
    val DIRECT = CdnNode("direct", tr("直连 GitHub"), NodeType.Direct, "")
    var builtins by mutableStateOf(listOf(DIRECT) + MirrorCatalog.bundled)
        private set

    /** 下载最多依次尝试的代理个数（之后回退直连）：节点多了也不会让失败的下载等太久 */
    const val MAX_DOWNLOAD_PROXIES = 8

    /** 未测速前的默认值：取自实测延迟最低且稳定的节点 */
    private const val DEFAULT_RAW = "jsd-mirror"
    internal const val DEFAULT_DL = "gh-proxy"

    private const val TEST_PATH = "github/gitignore/main/Global/macOS.gitignore"
    private const val TEST_MARK = "DS_Store"
    private const val LAUNCH_TEST_TTL_MS = 30 * 60_000L
    private const val STARTUP_PROBE_CONCURRENCY = 4
    private const val MIRROR_RETRY_MS = 2 * 60_000L
    private const val MIRROR_REFRESH_MS = 30 * 60_000L
    private const val MIRROR_TEXT_KEY = "mirrorCatalog"
    private const val MIRROR_TIME_KEY = "mirrorCheckedAt"
    private const val DISABLED_NODES_KEY = "disabledNodes"
    private const val IMAGE_OK_KEY = "imageOk"
    private const val LAST_README_KEY = "lastReadmeSource"

    private lateinit var prefs: SharedPreferences
    private lateinit var appContext: Context
    private val connectivity by lazy {
        appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
    }
    private val scope by lazy { CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate) }
    private var startupTest: Job? = null
    private val mirrorRefresh = Mutex()
    private var mirrorLastAttempt = 0L
    internal var mirrorGeneration by mutableLongStateOf(0L)
        private set

    var rawMode by mutableIntStateOf(0) // 0 自动 1 手动 2 关闭
    var downloadMode by mutableIntStateOf(0)
    var manualRawId by mutableStateOf(DEFAULT_RAW)
    var manualDownloadId by mutableStateOf(DEFAULT_DL)
    var apiProxy by mutableStateOf("")
    val custom = mutableStateListOf<CdnNode>()

    /** 最近一次测速结果（毫秒，-1 表示不可用） */
    val latency = mutableStateMapOf<String, Long>()
    var testing by mutableStateOf(false)
    var bestRawId by mutableStateOf(DEFAULT_RAW)
    var bestDlId by mutableStateOf(DEFAULT_DL)
    var lastTest by mutableLongStateOf(0L)

    private val privateRepos = Collections.synchronizedSet(HashSet<String>())
    private val publicRepos = Collections.synchronizedSet(HashSet<String>())
    private val unverifiedImageRepos = Collections.synchronizedSet(HashSet<String>())
    private val publicBranches = object : LinkedHashMap<String, String>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?): Boolean = size > 1024
    }

    val nodes: List<CdnNode> get() = builtins + custom
    private var disabledNodeIds by mutableStateOf(emptySet<String>())
    internal val enabledNodes: List<CdnNode> get() = nodes.filter { isNodeEnabled(it.id) }

    internal fun isNodeEnabled(id: String): Boolean = id !in disabledNodeIds

    private fun validOr(id: String?, fallback: String, download: Boolean = false): String {
        for (candidate in listOfNotNull(id, fallback)) {
            val node = byId(candidate)
            if (node != null && (!download || node.type != NodeType.JsDelivr)) return node.id
        }
        return DIRECT.id
    }

    fun init(ctx: Context) {
        appContext = ctx.applicationContext
        prefs = ctx.getSharedPreferences("net", Context.MODE_PRIVATE)
        disabledNodeIds = prefs.getStringSet(DISABLED_NODES_KEY, emptySet()).orEmpty() - DIRECT.id
        builtins = listOf(DIRECT) + (prefs.getString(MIRROR_TEXT_KEY, null)?.let(MirrorCatalog::parse) ?: MirrorCatalog.bundled)
        val legacyMode = prefs.getInt("mode", 0)
        val legacyManual = prefs.getString("manual", DEFAULT_RAW) ?: DEFAULT_RAW
        // 旧版本可能保存过 http:// 地址：Token 不能再发往明文地址，校验不过就回退官方 API
        apiProxy = prefs.getString("api", "")?.takeIf { apiProxyError(it) == null } ?: ""
        lastTest = prefs.getLong("lastTest", 0)
        // 先恢复自定义节点，否则下面校验 id 时会把自定义节点误判成已下线
        custom.clear()
        prefs.getString("custom", null)?.let {
            runCatching { custom.addAll(Api.plain.decodeFromString(ListSerializer(CdnNode.serializer()), it)) }
        }
        rawMode = prefs.getInt("rawMode", legacyMode)
        val savedRaw = prefs.getString("manualRaw", legacyManual)
        if (rawMode == 1 && byId(savedRaw.orEmpty()) == null) rawMode = 0
        manualRawId = validOr(savedRaw, DEFAULT_RAW)
        val legacyDownloadId = legacyManual.takeIf { id ->
            nodes.any { it.id == id && it.type != NodeType.JsDelivr }
        } ?: DEFAULT_DL
        // 旧版文件选择为 jsDelivr 时，下载实际上偷偷使用自动节点；迁移后明确显示为自动。
        val legacyDownloadMode = if (legacyMode == 1 && legacyDownloadId != legacyManual) 0 else legacyMode
        downloadMode = prefs.getInt("downloadMode", legacyDownloadMode)
        val savedDownload = prefs.getString("manualDownload", legacyDownloadId)
        if (downloadMode == 1 && byId(savedDownload.orEmpty())?.type.let { it == null || it == NodeType.JsDelivr }) {
            downloadMode = 0
        }
        manualDownloadId = validOr(savedDownload, DEFAULT_DL, download = true)
        bestRawId = validOr(prefs.getString("bestRaw", DEFAULT_RAW), DEFAULT_RAW)
        bestDlId = validOr(prefs.getString("bestDl", DEFAULT_DL), DEFAULT_DL, download = true)
        val ids = nodes.mapTo(HashSet()) { it.id }
        restoreMeasurements("latency", latency, ids)
        restoreMeasurements("speeds", speeds, ids)
        restoreImageNodeMemory(ids)
        AppNetwork.addRouteChangeListener { scope.launch { onNetworkRouteChanged() } }
    }

    private val measurements get() = MapSerializer(String.serializer(), Long.serializer())
    private val stringMapSerializer get() = MapSerializer(String.serializer(), String.serializer())

    private fun restoreImageNodeMemory(ids: Set<String>) {
        imageOk.clear()
        prefs.getString(IMAGE_OK_KEY, null)?.let { text ->
            runCatching { Api.plain.decodeFromString(stringMapSerializer, text) }.getOrNull()?.let { saved ->
                saved.forEach { (cls, id) ->
                    if (id in ids && isNodeEnabled(id) && id != GITHUB_API_ID) imageOk[cls] = id
                }
            }
        }
        lastReadmeSource = prefs.getString(LAST_README_KEY, null)
            ?.takeIf { it in ids && isNodeEnabled(it) }
            ?.let { mirrorGeneration to it }
    }

    private fun persistImageOk() {
        if (!::prefs.isInitialized) return
        val snapshot = synchronized(this) { imageOk.toMap() }
        prefs.edit().putString(IMAGE_OK_KEY, Api.plain.encodeToString(stringMapSerializer, snapshot)).apply()
    }

    private fun recordReadmeSource(generation: Long, id: String) {
        val previous = lastReadmeSource?.takeIf { it.first == generation }?.second
        lastReadmeSource = generation to id
        if (previous != id && ::prefs.isInitialized) {
            prefs.edit().putString(LAST_README_KEY, id).apply()
        }
    }

    private fun restoreMeasurements(key: String, target: MutableMap<String, Long>, ids: Set<String>) {
        target.clear()
        prefs.getString(key, null)?.let { text ->
            runCatching { Api.plain.decodeFromString(measurements, text) }.getOrNull()?.let { saved ->
                target.putAll(saved.filterKeys { it in ids })
            }
        }
    }

    fun refreshMirrorsAndProbeAsync(fullProbe: Boolean = false, forceRefresh: Boolean = false) {
        scope.launch {
            val generation = mirrorGeneration
            if (!fullProbe) startupSpeedTestAsync()
            refreshMirrorCatalog(forceRefresh)
            if (fullProbe && (forceRefresh || System.currentTimeMillis() - lastTest > LAUNCH_TEST_TTL_MS)) speedTest()
            else if (generation != mirrorGeneration) {
                startupTest?.cancelAndJoin()
                startupSpeedTestAsync()
            } else if (fullProbe) startupSpeedTestAsync()
        }
    }

    internal suspend fun refreshMirrorCatalog(force: Boolean = false, url: String = MirrorCatalog.url) =
        withContext(Dispatchers.Main.immediate) {
            mirrorRefresh.withLock {
                val now = System.currentTimeMillis()
                val checked = prefs.getLong(MIRROR_TIME_KEY, 0L)
                if (!force && (now - checked in 0 until MIRROR_REFRESH_MS ||
                        now - mirrorLastAttempt in 0 until MIRROR_RETRY_MS)) return@withLock
                mirrorLastAttempt = now
                val catalog = withContext(Dispatchers.IO) { MirrorCatalog.fetch(mirrorClient, url) } ?: return@withLock
                applyMirrorCatalog(catalog, now)
            }
        }

    @Synchronized
    private fun applyMirrorCatalog(catalog: MirrorCatalog.Download, checkedAt: Long) {
        val next = listOf(DIRECT) + catalog.nodes
        val editor = prefs.edit().putString(MIRROR_TEXT_KEY, catalog.text).putLong(MIRROR_TIME_KEY, checkedAt)
        if (next != builtins) {
            val previous = builtins.associateBy { it.id }
            val updated = next.associateBy { it.id }
            val changed = (previous.keys + updated.keys).filterTo(HashSet()) { id ->
                val old = previous[id]
                val new = updated[id]
                old?.base != new?.base || old?.type != new?.type
            }
            if (changed.isNotEmpty()) {
                latency.keys.removeAll(changed)
                speeds.keys.removeAll(changed)
                downloadFailed.removeAll(changed)
                if (downloadOkId in changed) downloadOkId = null
                imageOk.values.removeAll(changed)
                imageFailedByClass.values.forEach { it.keys.removeAll(changed) }
                imageTransientFailures.values.forEach { it.keys.removeAll(changed) }
                if (lastReadmeSource?.second in changed) {
                    lastReadmeSource = null
                    editor.remove(LAST_README_KEY)
                }
                lastTest = 0L
                editor.putLong("lastTest", 0L)
                    .putString("latency", Api.plain.encodeToString(measurements, latency.toMap()))
                    .putString("speeds", Api.plain.encodeToString(measurements, speeds.toMap()))
                    .putString(IMAGE_OK_KEY, Api.plain.encodeToString(stringMapSerializer, imageOk.toMap()))
            }
            builtins = next
            reconcileNodeSelection(editor, changed)
            if (changed.isNotEmpty()) mirrorGeneration++
        }
        editor.apply()
    }

    // ---------------- API 地址 ----------------

    val apiBase: String get() = apiProxy.trim().trimEnd('/').ifEmpty { "https://api.github.com" }
    val apiHost: String get() = runCatching { URI(apiBase).host }.getOrNull() ?: "api.github.com"

    /**
     * API 反向代理地址的校验：返回中文错误，合法（含留空，表示官方地址）返回 null。
     *
     * 与 [addCustom] 的加速节点规则一致（必须是 https://），再加上必须有域名、不能带账号信息。
     * Token 会直接发给这个地址，所以 http:// 一律拒绝。
     */
    fun apiProxyError(input: String): String? {
        val url = input.trim()
        if (url.isEmpty()) return null
        if (!url.startsWith("https://")) return tr("地址必须以 https:// 开头")
        if (url.any { it.isWhitespace() }) return tr("地址中不能包含空格")
        val uri = runCatching { URI(url) }.getOrNull() ?: return tr("地址格式无效")
        if (uri.host.isNullOrBlank()) return tr("地址缺少域名或 IP")
        if (uri.rawUserInfo != null) return tr("地址中不能包含账号信息")
        return null
    }

    // ---------------- 登录地址 ----------------

    /** 登录（设备授权、网页授权）默认站点；与 API 反向代理互相独立 */
    const val DEFAULT_LOGIN_BASE = "https://github.com"
    private var loginOverride by mutableStateOf("")
    private var loginOverrideLoaded = false

    /** 用户保存的登录地址原文，留空表示默认。首次读取时从 prefs 加载，存储值无效则回退为默认 */
    val loginProxy: String get() {
        ensureLoginOverride()
        return loginOverride
    }

    /** 登录请求实际使用的站点（无末尾斜杠），默认 https://github.com */
    val loginBase: String get() = loginProxy.trim().trimEnd('/').ifEmpty { DEFAULT_LOGIN_BASE }

    private fun ensureLoginOverride() {
        if (loginOverrideLoaded || !::prefs.isInitialized) return
        loginOverrideLoaded = true
        val saved = prefs.getString("login", "").orEmpty()
        loginOverride = if (loginProxyError(saved) == null) saved.trim() else ""
    }

    /**
     * 登录地址的校验：返回中文错误，合法（含留空，表示默认 github.com）返回 null。
     * 规则与 [apiProxyError] 一致（https://、有域名、无账号信息、无空格），
     * 另外登录站点只接受域名（可带端口），不允许路径、查询参数和片段。
     */
    fun loginProxyError(input: String): String? {
        val url = input.trim()
        if (url.isEmpty()) return null
        if (!url.startsWith("https://")) return tr("地址必须以 https:// 开头")
        if (url.any { it.isWhitespace() }) return tr("地址中不能包含空格")
        val uri = runCatching { URI(url) }.getOrNull() ?: return tr("地址格式无效")
        if (uri.host.isNullOrBlank()) return tr("地址缺少域名或 IP")
        if (uri.rawUserInfo != null) return tr("地址中不能包含账号信息")
        if (uri.rawQuery != null || uri.rawFragment != null) return tr("登录地址不能包含查询参数或 # 片段")
        if (!uri.rawPath.isNullOrEmpty() && uri.rawPath != "/") return tr("请去掉登录地址中域名后面的路径")
        return null
    }

    /** 保存登录地址；传入空白即恢复默认 github.com */
    fun setLogin(url: String) {
        loginProxyError(url)?.let { throw IllegalArgumentException(it) }
        loginOverride = url.trim()
        loginOverrideLoaded = true
        prefs.edit().putString("login", loginOverride).apply()
    }

    /** 登录站点上的端点，如 loginEndpoint("/login/device/code") → https://github.com/login/device/code */
    fun loginEndpoint(path: String, base: String = loginBase): String = base + path

    /**
     * 上游返回的地址（设备授权的 verification_uri、授权回调的 iss）是否正好指向 [base] 站点上的 [path]：
     * scheme 为 https，host（忽略大小写）与端口一致，路径完全等于 [path]，且不带查询参数、片段或账号信息。
     */
    fun isLoginUrl(candidate: String, path: String, base: String = loginBase): Boolean {
        val uri = runCatching { URI(candidate) }.getOrNull() ?: return false
        val origin = runCatching { URI(base) }.getOrNull() ?: return false
        fun port(u: URI) = if (u.port == -1) 443 else u.port
        return uri.scheme.equals("https", ignoreCase = true) && origin.host != null &&
            uri.host.equals(origin.host, ignoreCase = true) && port(uri) == port(origin) &&
            uri.rawPath == path && uri.rawQuery == null && uri.rawFragment == null && uri.rawUserInfo == null
    }

    // ---------------- 节点选择 ----------------

    private fun byId(id: String) = nodes.firstOrNull { it.id == id && isNodeEnabled(id) }

    fun rawNode(): CdnNode = when (rawMode) {
        2 -> DIRECT
        1 -> byId(manualRawId) ?: DIRECT
        else -> byId(bestRawId) ?: DIRECT
    }

    fun dlNode(): CdnNode = when (downloadMode) {
        2 -> DIRECT
        // 损坏或旧版的不兼容下载选择只能直连，不能悄悄换成另一条自动代理。
        1 -> byId(manualDownloadId)?.takeIf { it.type != NodeType.JsDelivr } ?: DIRECT
        else -> byId(bestDlId)?.takeIf { it.type != NodeType.JsDelivr } ?: DIRECT
    }

    /** 当前下载使用的节点，供下载日志和设置页显示。 */
    fun downloadNode(): CdnNode = dlNode()

    /** 本次运行中最近一次下载成功的节点；失败过的节点在下次选择时排到最后 */
    @Volatile private var downloadOkId: String? = null
    private val downloadFailed = Collections.synchronizedSet(HashSet<String>())

    internal fun isCurrentDownloadTarget(target: DownloadTarget, source: String): Boolean {
        val node = byId(target.nodeId) ?: return false
        return when (node.type) {
            NodeType.Direct -> target.url == source
            NodeType.Prefix -> target.url == node.base + source
            NodeType.JsDelivr -> false
        }
    }

    @Synchronized
    fun markDownloadOk(target: DownloadTarget, source: String) {
        if (!isCurrentDownloadTarget(target, source)) return
        downloadOkId = target.nodeId
        downloadFailed.remove(target.nodeId)
    }

    @Synchronized
    fun markDownloadFail(target: DownloadTarget, source: String) {
        if (!isCurrentDownloadTarget(target, source)) return
        downloadFailed.add(target.nodeId)
        if (downloadOkId == target.nodeId) downloadOkId = null
    }

    /** 节点的实测下载速度（字节/秒），来自完成的下载；排序时比延迟更能反映真实可用的带宽 */
    private val speeds = mutableStateMapOf<String, Long>()

    /** 记录一次成功下载的实测速度，和之前的记录取平均，避免单次偶然快或慢就改变排序 */
    fun recordDownloadSpeed(id: String, bytesPerSec: Long) {
        val previous = speeds[id]
        speeds[id] = if (previous == null) bytesPerSec else (previous + bytesPerSec) / 2
        prefs.edit()
            .putString("speeds", Api.plain.encodeToString(MapSerializer(String.serializer(), Long.serializer()), speeds.toMap()))
            .apply()
    }

    /**
     * 下载候选地址：按节点顺序排列，第一个失败就自动换下一个，直连 GitHub 永远兜底。
     *
     * 手动选定的节点只按用户的选择来（不擅自换），关闭加速时只有直连。
     */
    fun downloadTargets(url: String): List<DownloadTarget> {
        if (downloadMode == 2 || !isProxyable(url)) return listOf(DownloadTarget(DIRECT.id, DIRECT.name, url))
        val preferred = dlNode()
        val ordered = orderDownloadTargets(
            if (downloadMode == 1) listOf(preferred) else enabledNodes,
            url,
            latency,
            downloadFailed,
            downloadOkId ?: preferred.id,
            speeds = speeds,
            maxProxies = MAX_DOWNLOAD_PROXIES,
        )
        // 自动测速选择直连时，UI 与实际请求必须一致；代理保留为后续后备而不是抢在前面。
        if (shouldPreferDirectFirst(downloadMode, preferred, downloadFailed)) {
            return listOf(DownloadTarget(DIRECT.id, DIRECT.name, url)) +
                ordered.filterNot { it.nodeId == DIRECT.id }
        }
        return ordered
    }

    fun markPrivate(fullName: String) {
        val key = fullName.lowercase()
        privateRepos.add(key)
        publicRepos.remove(key)
        synchronized(publicBranches) { publicBranches.remove(key) }
    }

    internal fun deferImageMirrors(owner: String, name: String) {
        unverifiedImageRepos.add("$owner/$name".lowercase())
    }

    internal fun visibilityPending(owner: String, name: String) = "$owner/$name".lowercase() in unverifiedImageRepos

    internal fun confirmImageVisibility(owner: String, name: String, privateRepo: Boolean, defaultBranch: String? = null) {
        val key = "$owner/$name".lowercase()
        if (privateRepo) {
            markPrivate(key)
        } else {
            privateRepos.remove(key)
            publicRepos.add(key)
            if (!defaultBranch.isNullOrBlank()) synchronized(publicBranches) { publicBranches[key] = defaultBranch }
        }
        unverifiedImageRepos.remove(key)
    }

    internal fun trackRepoVisibility(repo: Repo) {
        val fullName = repo.fullName.ifBlank {
            if (repo.owner.login.isNotBlank() && repo.name.isNotBlank()) "${repo.owner.login}/${repo.name}" else ""
        }
        if (fullName.isBlank()) return
        val key = fullName.lowercase()
        if (repo.isPrivate || repo.visibility == "internal") {
            markPrivate(key)
        } else if (repo.visibility == "public" && key !in privateRepos) {
            publicRepos.add(key)
            if (repo.defaultBranch.isNotBlank()) synchronized(publicBranches) { publicBranches[key] = repo.defaultBranch }
        }
    }

    internal fun knownPublicBranch(owner: String, name: String): String? {
        if (!isConfirmedPublic(owner, name)) return null
        return synchronized(publicBranches) { publicBranches["$owner/$name".lowercase()] }
    }

    internal fun isConfirmedPublic(owner: String, name: String): Boolean {
        val key = "$owner/$name".lowercase()
        return key in publicRepos && key !in privateRepos && key !in unverifiedImageRepos
    }

    internal fun isConfirmedPublicRepoUrl(url: String): Boolean {
        val (host, path, _) = ImageContent.parseUrl(url) ?: return false
        if (host != "github.com") return false
        val segs = path.split('/').filter { it.isNotEmpty() }
        if (segs.size < 2) return false
        return isConfirmedPublic(segs[0], segs[1])
    }

    fun isPrivate(o: String, r: String) = "$o/$r".lowercase() in privateRepos

    /** 该仓库是否已知为私有（用于下载时决定直连+带 Token 还是走加速） */
    fun isPrivateRepo(fullName: String) = fullName.lowercase() in privateRepos

    private fun build(node: CdnNode, o: String, r: String, ref: String, path: String): String? = when (node.type) {
        NodeType.Direct -> "https://raw.githubusercontent.com/$o/$r/$ref/$path"
        NodeType.JsDelivr -> if (ref == "HEAD") "${node.base}/gh/$o/$r/$path" else "${node.base}/gh/$o/$r@$ref/$path"
        NodeType.Prefix -> "${node.base}https://raw.githubusercontent.com/$o/$r/$ref/$path"
    }

    const val GITHUB_API_ID = "github-api"

    fun githubApiContentsUrl(raw: List<String>): String {
        val o = raw[0]
        val r = raw[1]
        val ref = raw[2]
        val decodedRef = runCatching { java.net.URLDecoder.decode(ref, "UTF-8") }.getOrDefault(ref)
        val encodedRef = java.net.URLEncoder.encode(decodedRef, "UTF-8").replace("+", "%20")
        val encodedPath = raw.drop(3).joinToString("/") { seg ->
            val dec = runCatching { java.net.URLDecoder.decode(seg, "UTF-8") }.getOrDefault(seg)
            java.net.URLEncoder.encode(dec, "UTF-8").replace("+", "%20")
        }
        return "${apiBase}/repos/$o/$r/contents/$encodedPath" + (if (encodedRef.isNotEmpty()) "?ref=$encodedRef" else "")
    }

    /** 解析 raw.githubusercontent.com 链接 */
    fun parseRaw(url: String): List<String>? {
        val (host, path) = ImageContent.parseUrl(url) ?: return null
        if (host != "raw.githubusercontent.com") return null
        val segs = path.split('/').filter { it.isNotEmpty() }
        return if (segs.size >= 4) segs else null
    }

    // ---------------- 图片 ----------------

    /**
     * 按地址类型分别记住图片节点的表现。
     *
     * 同一个代理对 raw 文件、头像和 camo 图片的支持完全不同：实测 ghfast 等代理对
     * `avatars.githubusercontent.com` 直接返回 403，gh-proxy 对 camo 返回 404。如果只用一个
     * 全局「最近成功节点」，头像就会反复先撞上 raw 上很快、对头像却不可用的节点，每张图都要
     * 白白等一次失败；反过来，raw 图片也不该被头像的结果带偏。
     */
    private val imageOk = Collections.synchronizedMap(HashMap<String, String>())
    private val imageFailedByClass = Collections.synchronizedMap(HashMap<String, MutableMap<String, Long>>())
    private val imageTransientFailures = Collections.synchronizedMap(HashMap<String, MutableMap<String, Long>>())
    @Volatile private var avatarDirectFailedAt = 0L

    /** 失败只是暂时降级：网络抖动后过一会儿仍会重新尝试，避免一个瞬时超时永久废掉一个节点 */
    private const val IMAGE_FAIL_TTL_MS = 2 * 60 * 1000L
    private const val IMAGE_TRANSIENT_FAIL_TTL_MS = 15 * 1000L
    private const val AVATAR_DIRECT_FAIL_TTL_MS = 60_000L

    fun imageClass(url: String): String {
        val host = ImageContent.parseUrl(url)?.first ?: return "other"
        return when {
            host == "raw.githubusercontent.com" || host == "gist.githubusercontent.com" -> "raw"
            host == "avatars.githubusercontent.com" -> "avatar"
            host == "camo.githubusercontent.com" -> "camo"
            host == "github.com" && url.substringBefore('?').contains("/user-attachments/") -> "attachment"
            host == "github.com" && url.substringBefore('?').endsWith("/badge.svg", ignoreCase = true) -> "badge"
            else -> "other"
        }
    }

    @Synchronized
    fun markImageOk(url: String, id: String, generation: Long = mirrorGeneration) {
        if (generation != mirrorGeneration) return
        // 私有仓库或未确认公开性的仓库会走 GITHUB_API_ID，不能让它覆盖公开 raw 图片的加速节点记忆。
        if (id == GITHUB_API_ID && rawMode != 2) return
        val cls = imageClass(url)
        val previous = imageOk.put(cls, id)
        imageFailedByClass[cls]?.remove(id)
        if (cls == "avatar" && id == DIRECT.id) avatarDirectFailedAt = 0L
        if (previous != id) persistImageOk()
    }

    @Synchronized
    fun markAvatarDirectFailed(generation: Long = mirrorGeneration) {
        if (generation == mirrorGeneration) avatarDirectFailedAt = System.currentTimeMillis()
    }

    @Synchronized
    fun markImageFail(url: String, id: String, generation: Long = mirrorGeneration) {
        if (generation != mirrorGeneration) return
        val cls = imageClass(url)
        imageFailedByClass.getOrPut(cls) { HashMap() }[id] = System.currentTimeMillis()
        if (imageOk[cls] == id) {
            imageOk.remove(cls)
            persistImageOk()
        }
    }

    @Synchronized
    fun markImageTransientFail(url: String, id: String, generation: Long = mirrorGeneration) {
        if (generation != mirrorGeneration) return
        if (id == DIRECT.id || id == GITHUB_API_ID) return
        val cls = imageClass(url)
        imageTransientFailures.getOrPut(cls) { HashMap() }[id] = System.currentTimeMillis()
    }

    @Synchronized
    fun clearImageTransientFailures(url: String) {
        imageTransientFailures.remove(imageClass(url))
    }

    /** 当前仍在「冷却」中的失败节点 */
    private fun currentFailures(cls: String): Set<String> {
        val now = System.currentTimeMillis()
        val map = imageFailedByClass[cls] ?: return emptySet()
        map.entries.removeAll { now - it.value > IMAGE_FAIL_TTL_MS }
        return map.keys.toSet()
    }

    private fun currentTransientFailures(cls: String): Set<String> {
        val now = System.currentTimeMillis()
        val map = imageTransientFailures[cls] ?: return emptySet()
        map.entries.removeAll { now - it.value > IMAGE_TRANSIENT_FAIL_TTL_MS }
        return map.keys.toSet()
    }

    private fun isGithubImageHost(host: String) = host == "avatars.githubusercontent.com" ||
        host == "camo.githubusercontent.com" ||
        host == "user-images.githubusercontent.com" || host == "private-user-images.githubusercontent.com" ||
        host == "objects.githubusercontent.com"

    /** 公开仓库的 GitHub Actions 工作流徽章允许参与 Prefix 镜像竞速，避免直连 github.com 缓慢卡住整行徽标。 */
    private fun isPublicGitHubBadgeUrl(url: String): Boolean {
        val (host, path) = ImageContent.parseUrl(url) ?: return false
        if (host != "github.com" || !path.endsWith("/badge.svg", ignoreCase = true)) return false
        val segs = path.split('/').filter { it.isNotEmpty() }
        if (segs.size < 5) return false
        val repoKey = "${segs[0]}/${segs[1]}".lowercase()
        return !isPrivate(segs[0], segs[1]) && repoKey !in unverifiedImageRepos
    }

    /** 签名 URL 本身就是凭据，不能转发给公共镜像。 */
    fun requiresDirectImage(url: String): Boolean {
        val parsed = ImageContent.parseUrl(url) ?: return true
        val host = parsed.first
        if (!url.startsWith("https://", ignoreCase = true) || host == "private-user-images.githubusercontent.com" ||
            host == "objects.githubusercontent.com") return true
        val query = parsed.third
        val privateQuery = query.orEmpty().split('&').any {
            val key = runCatching { java.net.URLDecoder.decode(it.substringBefore('='), "UTF-8") }.getOrDefault("").lowercase()
            key in setOf("jwt", "token", "access_token", "auth", "signature", "sig", "policy", "credential", "expires") ||
                key.startsWith("x-amz-") || key.startsWith("x-goog-")
        }
        if (privateQuery) return true
        val raw = parseRaw(url)
        return raw != null && (isPrivate(raw[0], raw[1]) || "${raw[0]}/${raw[1]}".lowercase() in unverifiedImageRepos)
    }

    internal fun lastImageNode(url: String): String? = imageOk[imageClass(url)]

    /**
     * 图片候选地址 (节点 id, 地址)。
     *
     * 只试一个加速节点 + 直连时，只要那个节点在当前网络不通（jsDelivr 在国内常被污染），图片就会裂开。
     * 这里依次尝试所有加速节点：上次成功的 → 当前选中的 → 按测速快慢 → 未测速的 → 失败过的，最后直连。
     *
     * 本轮已经被证明与同类资源不兼容的节点（见 [markImageFail]）会被直接跳过，不再白等一次失败。
     */
    fun imageCandidates(url: String): List<Pair<String, String>> {
        val raw = parseRaw(url)
        val host = ImageContent.parseUrl(url)?.first ?: return listOf(DIRECT.id to url)
        if (host == "camo.githubusercontent.com") return listOf(DIRECT.id to url)
        if (requiresDirectImage(url)) {
            if (raw != null) return listOf(GITHUB_API_ID to githubApiContentsUrl(raw), DIRECT.id to url)
            return listOf(DIRECT.id to url)
        }
        if (rawMode == 2) {
            if (raw != null) return listOf(GITHUB_API_ID to githubApiContentsUrl(raw), DIRECT.id to url)
            return listOf(DIRECT.id to url)
        }
        if (raw == null && !isGithubImageHost(host) &&
            !(host == "github.com" && (url.contains("/user-attachments/") || isPublicGitHubBadgeUrl(url)))
        ) return listOf(DIRECT.id to url)
        if (raw != null && isPrivate(raw[0], raw[1])) {
            return listOf(GITHUB_API_ID to githubApiContentsUrl(raw), DIRECT.id to url)
        }
        val cls = imageClass(url)
        val failed = synchronized(this) { currentFailures(cls) + currentTransientFailures(cls) }
        val okId = synchronized(this) { imageOk[cls] }
        val list = imageCandidates(url, raw, failed, okId)
        if (cls != "avatar") return list
        if (okId == DIRECT.id) return listOf(DIRECT.id to url)
        if (okId != null) {
            val mirror = list.firstOrNull { it.first == okId }
            return listOfNotNull(mirror, DIRECT.id to url).distinctBy { it.second }
        }
        val directFailed = avatarDirectFailedAt > 0L &&
            System.currentTimeMillis() - avatarDirectFailedAt <= AVATAR_DIRECT_FAIL_TTL_MS
        val mirrors = list.filter { (id, _) ->
            id != DIRECT.id && id != GITHUB_API_ID && byId(id)?.type == NodeType.Prefix
        }
        return if (!directFailed) {
            listOf(DIRECT.id to url) + mirrors.take(1)
        } else {
            mirrors.take(4) + (DIRECT.id to url)
        }
    }

    private fun imageCandidates(
        url: String,
        raw: List<String>?,
        failed: Set<String>,
        okId: String?,
    ): List<Pair<String, String>> {
        val selectedRawId = rawNode().id
        val ordered = enabledNodes.filter {
            it.type != NodeType.Direct && it.id !in failed && (rawMode != 1 || it.id == selectedRawId)
        }.sortedWith(
            compareBy<CdnNode>(
                { it.id != okId },
                { it.id != selectedRawId },
                { latency[it.id]?.takeIf { l -> l >= 0 } ?: Long.MAX_VALUE },
            ),
        ).toMutableList()
        // 新仓库的 raw 图片在 jsDelivr 上常遇首次回源慢或限流：在自动模式下确保前两位覆盖不同类型节点（JsDelivr + Prefix），
        // 避免竞速窗口里两条线路撞在同一个上游 CDN 上。
        if (raw != null && rawMode == 0 && ordered.size >= 3 && ordered[0].type == ordered[1].type) {
            val alternateIdx = ordered.indexOfFirst { it.type != ordered[0].type }
            if (alternateIdx > 1) ordered.add(1, ordered.removeAt(alternateIdx))
        }
        val list = ArrayList<Pair<String, String>>()
        val query = ImageContent.parseUrl(url)?.third
        for (n in ordered) {
            val u = if (raw != null) {
                build(n, raw[0], raw[1], raw[2], raw.drop(3).joinToString("/"))?.let { candidate ->
                    query?.let { "$candidate?$it" } ?: candidate
                }
            } else if (n.type == NodeType.Prefix) n.base + url else null
            if (u != null) list += n.id to u
        }
        if (raw != null) {
            list += GITHUB_API_ID to githubApiContentsUrl(raw)
        }
        list += DIRECT.id to url
        return list.distinctBy { it.second }
    }

    /** 源码原文镜像失败冷却（避免切 VPN 后每次打开文件都白等同一个失效镜像 6 秒超时）。 */
    private val rawMirrorFailed = Collections.synchronizedMap(HashMap<String, Long>())
    @Volatile private var routeReprobeJob: Job? = null

    private fun currentRawMirrorFailures(now: Long = System.currentTimeMillis()): Set<String> {
        synchronized(rawMirrorFailed) {
            rawMirrorFailed.entries.removeAll { now - it.value > IMAGE_FAIL_TTL_MS }
            return rawMirrorFailed.keys.toSet()
        }
    }

    internal fun markRawMirrorFailed(url: String) {
        val node = enabledNodes.firstOrNull { it.type == NodeType.Prefix && url.startsWith(it.base) } ?: return
        synchronized(rawMirrorFailed) { rawMirrorFailed[node.id] = System.currentTimeMillis() }
    }

    /** 系统网络或 VPN 状态变更后，立刻清空旧线路的节点失败/成功记忆，并在自动模式下防抖重新测速选优。 */
    internal fun onNetworkRouteChanged() {
        Api.clearProxyBypass()
        startupTest?.cancel()
        routeReprobeJob?.cancel()
        synchronized(this) {
            imageOk.clear()
            imageFailedByClass.clear()
            imageTransientFailures.clear()
            avatarDirectFailedAt = 0L
            downloadOkId = null
            downloadFailed.clear()
            speeds.clear()
            latency.clear()
            lastReadmeSource = null
            bestRawId = validOr(null, DEFAULT_RAW)
            bestDlId = validOr(null, DEFAULT_DL, download = true)
            lastTest = 0L
        }
        synchronized(rawMirrorFailed) { rawMirrorFailed.clear() }
        mirrorGeneration++
        if (!::appContext.isInitialized) return
        prefs.edit().remove("latency").remove("speeds").remove("bestRaw").remove("bestDl")
            .remove("lastTest").remove(IMAGE_OK_KEY).remove(LAST_README_KEY).apply()
        if (rawMode != 0 && downloadMode != 0) return
        routeReprobeJob = scope.launch {
            delay(350)
            startupSpeedTestAsync()
        }
    }

    /** 源码文本：手动严格跟随文件选择；自动在文件类健康 Prefix 中选优，不借用下载状态。 */
    fun freshRawUrl(o: String, r: String, ref: String, encodedPath: String): String? {
        if (rawMode == 2 || isPrivate(o, r) || visibilityPending(o, r)) return null
        val selected = rawNode()
        val timings = latency.toMap()
        // 自动模式下若直连已被测速证明健康且最优（如已开启 VPN），直接走官方 API/直连，不再绕路国内镜像。
        if (rawMode == 0 && selected.type == NodeType.Direct && (timings[DIRECT.id] ?: -1) >= 0) return null
        val failed = currentRawMirrorFailures()
        val node = when {
            selected.type == NodeType.Prefix && selected.id !in failed -> selected
            rawMode == 0 -> enabledNodes.filter { node ->
                node.type == NodeType.Prefix && node.id !in failed && (timings[node.id] ?: -1) >= 0
            }.minByOrNull { timings.getValue(it.id) }
                ?: enabledNodes.firstOrNull { it.type == NodeType.Prefix && it.id !in failed && it.id == DEFAULT_DL }
                ?: enabledNodes.firstOrNull { it.type == NodeType.Prefix && it.id !in failed }
            else -> null
        }
        return if (node?.type == NodeType.Prefix) build(node, o, r, ref, encodedPath) else null
    }

    /** Wiki 原文加速地址：规则与 [freshRawUrl] 一致，仅用于已确认非私有仓库。 */
    internal fun freshWikiRawUrl(owner: String, name: String, page: String? = null): String? {
        if (rawMode == 2 || isPrivate(owner, name) || visibilityPending(owner, name)) return null
        val selected = rawNode()
        val timings = latency.toMap()
        if (rawMode == 0 && selected.type == NodeType.Direct && (timings[DIRECT.id] ?: -1) >= 0) return null
        val failed = currentRawMirrorFailures()
        val node = when {
            selected.type == NodeType.Prefix && selected.id !in failed -> selected
            rawMode == 0 -> enabledNodes.filter { n ->
                n.type == NodeType.Prefix && n.id !in failed && (timings[n.id] ?: -1) >= 0
            }.minByOrNull { timings.getValue(it.id) }
                ?: enabledNodes.firstOrNull { it.type == NodeType.Prefix && it.id !in failed && it.id == DEFAULT_DL }
                ?: enabledNodes.firstOrNull { it.type == NodeType.Prefix && it.id !in failed }
            else -> null
        }
        return if (node?.type == NodeType.Prefix) node.base + Wiki.rawUrl(owner, name, page) else null
    }

    /** 经公共 Prefix 镜像探测公开仓库是否存在 Wiki 首页；返回 null 表示镜像不可用，由调用方回退直连。 */
    internal suspend fun probePublicWikiHome(mirrorUrl: String): Boolean? {
        val generation = mirrorGeneration
        val target = mirrorUrl.toHttpUrlOrNull()?.takeIf { it.isHttps } ?: return null
        val request = Request.Builder().url(target).header("Range", "bytes=0-1023").build()
        val call = testClient.routed().newCall(request)
        call.timeout().timeout(3, TimeUnit.SECONDS)
        return try {
            call.readResponse { response ->
                val html = response.header("Content-Type")?.startsWith("text/html", ignoreCase = true) == true
                when (response.code) {
                    200, 206 -> if (html) {
                        if (generation == mirrorGeneration) markRawMirrorFailed(mirrorUrl)
                        null
                    } else response.body.string().isNotBlank()
                    404, 410 -> false
                    416 -> if (response.header("Content-Range") == "bytes */0") false else null
                    else -> {
                        if (generation == mirrorGeneration) markRawMirrorFailed(mirrorUrl)
                        null
                    }
                }
            }
        } catch (_: java.io.IOException) {
            if (generation == mirrorGeneration) markRawMirrorFailed(mirrorUrl)
            null
        }
    }

    private fun isProxyable(url: String) = isProxyableDownloadUrl(url)

    /** Release 资源 / 源码压缩包下载链接 */
    fun download(url: String): String {
        val n = dlNode()
        return if (n.type == NodeType.Prefix && isProxyable(url)) n.base + url else url
    }

    /** 加速克隆地址（仅代理类节点支持 git clone） */
    fun cloneUrl(httpsUrl: String): Pair<String, String>? {
        val n = dlNode()
        return if (n.type == NodeType.Prefix) n.name to n.base + httpsUrl else null
    }

    // ---------------- 设置 ----------------

    @Synchronized
    internal fun setNodeEnabled(id: String, enabled: Boolean) {
        if (id == DIRECT.id || nodes.none { it.id == id } || isNodeEnabled(id) == enabled) return
        disabledNodeIds = if (enabled) disabledNodeIds - id else disabledNodeIds + id
        mirrorGeneration++
        val editor = prefs.edit().putStringSet(DISABLED_NODES_KEY, disabledNodeIds)
        if (!enabled) {
            if (imageOk.values.removeAll(setOf(id))) {
                editor.putString(IMAGE_OK_KEY, Api.plain.encodeToString(stringMapSerializer, imageOk.toMap()))
            }
            if (lastReadmeSource?.second == id) {
                lastReadmeSource = null
                editor.remove(LAST_README_KEY)
            }
        }
        reconcileNodeSelection(editor)
        editor.apply()
    }

    private fun reconcileNodeSelection(editor: SharedPreferences.Editor, changed: Set<String> = emptySet()) {
        if (rawMode == 1 && byId(manualRawId) == null) rawMode = 0
        val selectedDownload = byId(manualDownloadId)
        if (downloadMode == 1 && (selectedDownload == null || selectedDownload.type == NodeType.JsDelivr)) downloadMode = 0
        manualRawId = validOr(manualRawId, DEFAULT_RAW)
        manualDownloadId = validOr(manualDownloadId, DEFAULT_DL, download = true)
        bestRawId = validOr(bestRawId.takeUnless { it in changed }, DEFAULT_RAW)
        bestDlId = validOr(bestDlId.takeUnless { it in changed }, DEFAULT_DL, download = true)
        editor.putInt("rawMode", rawMode).putInt("downloadMode", downloadMode)
            .putString("manualRaw", manualRawId).putString("manualDownload", manualDownloadId)
            .putString("bestRaw", bestRawId).putString("bestDl", bestDlId)
    }

    fun changeRawMode(value: Int) {
        require(value in 0..2)
        rawMode = value
        prefs.edit().putInt("rawMode", value).apply()
    }

    fun changeDownloadMode(value: Int) {
        require(value in 0..2)
        downloadMode = value
        prefs.edit().putInt("downloadMode", value).apply()
    }

    fun setRawManual(id: String) {
        if (byId(id) == null) return
        manualRawId = id
        rawMode = 1
        prefs.edit().putString("manualRaw", id).putInt("rawMode", 1).apply()
    }

    fun setDownloadManual(id: String) {
        if (byId(id)?.let { it.type != NodeType.JsDelivr } != true) return
        manualDownloadId = id
        downloadMode = 1
        prefs.edit().putString("manualDownload", id).putInt("downloadMode", 1).apply()
    }

    /** 保存 API 反向代理地址；不合法时抛出带中文说明的异常（界面会先校验，这里是最后一道保护） */
    fun setApi(url: String) {
        apiProxyError(url)?.let { throw IllegalArgumentException(it) }
        apiProxy = url.trim()
        prefs.edit().putString("api", apiProxy).apply()
        Api.clearProxyBypass()
        Api.clearCache()
    }

    fun addCustom(name: String, base: String): Boolean {
        val b = base.trim().let { if (it.endsWith("/")) it else "$it/" }
        if (!b.startsWith("https://")) return false
        val n = CdnNode(
            nextCustomNodeId(nodes.mapTo(HashSet()) { it.id }, System.currentTimeMillis()),
            name.ifBlank { URI(b).host ?: b },
            NodeType.Prefix,
            b,
            custom = true,
        )
        custom.add(n)
        saveCustom()
        speedTestAsync()
        return true
    }

    fun removeCustom(id: String) {
        if (!custom.removeAll { it.id == id }) return
        disabledNodeIds = disabledNodeIds - id
        saveCustom()
        if (manualRawId == id) changeRawMode(0)
        if (manualDownloadId == id) changeDownloadMode(0)
    }

    private fun saveCustom() = prefs.edit()
        .putString("custom", Api.plain.encodeToString(ListSerializer(CdnNode.serializer()), custom.toList()))
        .putStringSet(DISABLED_NODES_KEY, disabledNodeIds)
        .apply()

    // ---------------- 测速 ----------------

    // 与其它客户端一样经 routed() 登记：代理设置变化时 AppNetwork 会清空它的空闲连接，测速不会沿用旧线路
    private val testClient by lazy {
        OkHttpClient.Builder().proxySelector(AppNetwork.proxySelector())
            .callTimeout(6, TimeUnit.SECONDS)
            .connectTimeout(5, TimeUnit.SECONDS)
            .retryOnConnectionFailure(false)
            .build()
            .routed()
    }

    private val mirrorClient by lazy { testClient.newBuilder().followRedirects(false).build() }
    @Volatile private var lastReadmeSource: Pair<Long, String>? = null

    internal fun readmeSources(repo: Repo, ref: String, file: Content): List<Pair<String, String>> {
        val owner = repo.owner.login
        val name = repo.name
        if (rawMode == 2 || repo.visibility != "public" || repo.isPrivate || isPrivate(owner, name) ||
            visibilityPending(owner, name) || owner.isBlank() || name.isBlank() || ref.isBlank() ||
            file.type != "file" || file.path != file.name || !file.name.equals("README.md", true) ||
            file.size !in 1L..1_048_576L || file.sha.length != 40) return emptyList()
        val chosen = rawNode()
        val failed = currentRawMirrorFailures()
        val timings = latency.toMap()
        val recent = lastReadmeSource?.takeIf { it.first == mirrorGeneration }?.second
        val candidates = if (rawMode == 1) listOf(chosen) else enabledNodes.sortedWith(
            compareBy<CdnNode>(
                { (timings[it.id] ?: 0) < 0 },
                { it.id != recent },
                { it.id !in timings },
                { it.id != chosen.id },
                { timings[it.id] ?: Long.MAX_VALUE },
            ),
        )
        return candidates.asSequence().filter { rawMode == 1 || it.id !in failed }
            .filterNot { it.type == NodeType.JsDelivr && '/' in ref }
            .mapNotNull { node ->
                build(node, Api.q(owner), Api.q(name), Api.encodePath(ref), file.name)?.let { node.id to it }
            }.distinctBy { it.second }.take(3).toList()
    }

    internal sealed interface ReadmeReadOutcome {
        class Found(val bytes: ByteArray) : ReadmeReadOutcome
        data object Missing : ReadmeReadOutcome
        data object Failed : ReadmeReadOutcome
    }

    private suspend fun fetchReadmeOutcome(url: String, limit: Int): ReadmeReadOutcome {
        val target = url.toHttpUrlOrNull()?.takeIf { it.isHttps } ?: return ReadmeReadOutcome.Failed
        val call = mirrorClient.routed().newCall(Request.Builder().url(target).build())
        call.timeout().timeout(3, TimeUnit.SECONDS)
        return try {
            call.readResponse { response ->
                when (response.code) {
                    200 -> ImageContent.readLimited(response.body.byteStream(), limit)
                        ?.let(ReadmeReadOutcome::Found) ?: ReadmeReadOutcome.Failed
                    404, 410 -> ReadmeReadOutcome.Missing
                    else -> ReadmeReadOutcome.Failed
                }
            }
        } catch (_: java.io.IOException) {
            ReadmeReadOutcome.Failed
        }
    }

    private suspend fun fetchReadmeBytes(url: String, limit: Int): ByteArray? =
        (fetchReadmeOutcome(url, limit) as? ReadmeReadOutcome.Found)?.bytes

    internal suspend fun readmeMarkdown(
        repo: Repo,
        ref: String,
        file: Content,
        read: suspend (String, Int) -> ByteArray? = ::fetchReadmeBytes,
    ): String? {
        val generation = mirrorGeneration
        val account = Session.generation
        val sources = readmeSources(repo, ref, file)
        if (sources.isEmpty()) return null
        fun current() = generation == mirrorGeneration && account == Session.generation
        fun allowed(id: String) = current() && (rawMode == 0 || rawMode == 1 && rawNode().id == id) &&
            byId(id) != null && !isPrivate(repo.owner.login, repo.name) && !visibilityPending(repo.owner.login, repo.name)
        suspend fun fetch(source: Pair<String, String>): Pair<String, String>? {
            if (!allowed(source.first)) return null
            val text = try {
                read(source.second, file.size.toInt())?.let { verifiedReadme(it, file) }
            } catch (_: java.io.IOException) {
                null
            }
            if (!allowed(source.first)) return null
            if (text == null) rawMirrorFailed[source.first] = System.currentTimeMillis()
            return text?.let { source.first to it }
        }
        val winner = withTimeoutOrNull(3_000) {
            firstAvailableRead(150, { fetch(sources.first()) }) {
                val second = sources.getOrNull(1) ?: return@firstAvailableRead null
                firstAvailableRead(250, { fetch(second) }) { sources.getOrNull(2)?.let { fetch(it) } }
            }
        }
        if (!current()) return null
        if (winner == null) {
            if (rawMode == 0) {
                val now = System.currentTimeMillis()
                val remaining = readmeSources(repo, ref, file)
                sources.filter { it in remaining }.forEach { rawMirrorFailed[it.first] = now }
            }
            return null
        }
        if (rawMode == 0) recordReadmeSource(generation, winner.first)
        return winner.second
    }

    internal fun verifiedReadme(bytes: ByteArray, file: Content): String? =
        if (bytes.size.toLong() == file.size && GitUpload.blobSha(bytes).equals(file.sha, true)) bytes.decodeToString() else null

    /**
     * 已知公开仓库的快速 README 镜像直取：不等待 `/contents/` 返回文件列表和 SHA，
     * 在官方 `/readme` 响应偏慢时先用最快 CDN 节点拉出 `README.md` 原文渲染，官方回包后自动无缝替换。
     */
    internal fun fastPublicReadmeSources(repo: Repo, ref: String, fileName: String = "README.md"): List<Pair<String, String>> {
        val owner = repo.owner.login
        val name = repo.name
        if (rawMode == 2 || repo.visibility != "public" || repo.isPrivate || isPrivate(owner, name) ||
            visibilityPending(owner, name) || owner.isBlank() || name.isBlank() || ref.isBlank()) return emptyList()
        val chosen = rawNode()
        val failed = currentRawMirrorFailures()
        val timings = latency.toMap()
        val recent = lastReadmeSource?.takeIf { it.first == mirrorGeneration }?.second
        val candidates = if (rawMode == 1) listOf(chosen) else enabledNodes.sortedWith(
            compareBy<CdnNode>(
                { (timings[it.id] ?: 0) < 0 },
                { it.id != recent },
                { it.id !in timings },
                { it.id != chosen.id },
                { timings[it.id] ?: Long.MAX_VALUE },
            ),
        )
        val filtered = candidates.asSequence().filter { rawMode == 1 || it.id !in failed }
            .filterNot { it.type == NodeType.JsDelivr && '/' in ref }
            .toMutableList()
        if (rawMode == 0 && filtered.size >= 3 && filtered[0].type == filtered[1].type) {
            val alternateIdx = filtered.indexOfFirst { it.type != filtered[0].type && it.type != NodeType.Direct }
            if (alternateIdx > 1) filtered.add(1, filtered.removeAt(alternateIdx))
        }
        return filtered.asSequence()
            .mapNotNull { node ->
                build(node, Api.q(owner), Api.q(name), Api.encodePath(ref), fileName)?.let { node.id to it }
            }.distinctBy { it.second }.take(3).toList()
    }

    internal suspend fun fastPublicReadmeMarkdown(
        repo: Repo,
        ref: String,
        read: (suspend (String, Int) -> ByteArray?)? = null,
    ): String? {
        val reader: suspend (String, Int) -> ReadmeReadOutcome = if (read != null) {
            { url, limit ->
                try {
                    read(url, limit)?.let(ReadmeReadOutcome::Found) ?: ReadmeReadOutcome.Failed
                } catch (_: java.io.IOException) {
                    ReadmeReadOutcome.Failed
                }
            }
        } else ::fetchReadmeOutcome
        return fastPublicReadmeMarkdownWithOutcome(repo, ref, reader)
    }

    internal suspend fun fastPublicReadmeMarkdownWithOutcome(
        repo: Repo,
        ref: String,
        read: suspend (String, Int) -> ReadmeReadOutcome,
    ): String? {
        val generation = mirrorGeneration
        val account = Session.generation
        val sources = fastPublicReadmeSources(repo, ref)
        if (sources.isEmpty()) return null
        fun current() = generation == mirrorGeneration && account == Session.generation
        fun allowed(id: String) = current() && (rawMode == 0 || rawMode == 1 && rawNode().id == id) &&
            byId(id) != null && !isPrivate(repo.owner.login, repo.name) && !visibilityPending(repo.owner.login, repo.name)
        fun validMarkdown(bytes: ByteArray): String? {
            if (bytes.isEmpty() || bytes.size > 1_048_576) return null
            val head = String(bytes, 0, minOf(bytes.size, 96), Charsets.ISO_8859_1).trimStart().lowercase()
            if (head.startsWith("<!doctype html") || head.startsWith("<html")) return null
            return bytes.decodeToString().takeIf { it.isNotBlank() }
        }
        val missingOnMirror = java.util.concurrent.atomic.AtomicBoolean(false)
        suspend fun fetch(source: Pair<String, String>): Pair<String, String>? {
            if (!allowed(source.first)) return null
            val outcome = read(source.second, 1_048_576)
            if (!allowed(source.first)) return null
            return when (outcome) {
                is ReadmeReadOutcome.Found -> {
                    val text = validMarkdown(outcome.bytes)
                    if (text == null) rawMirrorFailed[source.first] = System.currentTimeMillis()
                    text?.let { source.first to it }
                }
                ReadmeReadOutcome.Missing -> {
                    // 仓库使用小写 readme.md 或没有 README 时，镜像返回 404 不代表节点故障，不能误拉黑最快镜像。
                    missingOnMirror.set(true)
                    null
                }
                ReadmeReadOutcome.Failed -> {
                    rawMirrorFailed[source.first] = System.currentTimeMillis()
                    null
                }
            }
        }
        val stagger = if (rawMode == 0 && lastReadmeSource?.first != generation) 0L else 60L
        var winner = withTimeoutOrNull(2_800) {
            firstAvailableRead(stagger, { fetch(sources.first()) }) {
                val second = sources.getOrNull(1) ?: return@firstAvailableRead null
                firstAvailableRead(120, { fetch(second) }) { sources.getOrNull(2)?.let { fetch(it) } }
            }
        }
        if (winner == null && missingOnMirror.get() && current()) {
            val lowerSources = fastPublicReadmeSources(repo, ref, "readme.md").take(2)
            if (lowerSources.isNotEmpty()) {
                winner = withTimeoutOrNull(1_600) {
                    firstAvailableRead(60, { fetch(lowerSources.first()) }) {
                        lowerSources.getOrNull(1)?.let { fetch(it) }
                    }
                }
            }
        }
        if (!current() || winner == null) return null
        if (rawMode == 0) recordReadmeSource(generation, winner.first)
        return winner.second
    }

    internal suspend fun readPublicRawMirror(url: String, allowHtml: Boolean): String? {
        val generation = mirrorGeneration
        val request = Request.Builder().url(url).build()
        return try {
            testClient.routed().newCall(request).readResponse { response ->
                val html = response.header("Content-Type")?.startsWith("text/html", ignoreCase = true) == true
                if (response.code == 200 && (!html || allowHtml)) response.body.string() else null
            }.also { if (it == null && generation == mirrorGeneration) markRawMirrorFailed(url) }
        } catch (_: java.io.IOException) {
            if (generation == mirrorGeneration) markRawMirrorFailed(url)
            null
        }
    }

    private fun testUrl(n: CdnNode): String = when (n.type) {
        NodeType.Direct -> "https://raw.githubusercontent.com/$TEST_PATH"
        NodeType.JsDelivr -> "${n.base}/gh/github/gitignore@main/Global/macOS.gitignore"
        NodeType.Prefix -> "${n.base}https://raw.githubusercontent.com/$TEST_PATH"
    }

    private suspend fun probe(url: String, automatic: Boolean): Long {
        val start = System.nanoTime()
        val target = url.toHttpUrlOrNull()?.takeIf { it.isHttps } ?: return -1
        val request = Request.Builder().url(target).header("Cache-Control", "no-cache").header("User-Agent", "MobileGH").build()
        val call = testClient.newCall(request)
        if (automatic) call.timeout().timeout(3, TimeUnit.SECONDS)
        val registration = AppNetwork.routeChange.invokeOnCompletion { call.cancel() }
        return try {
            call.readResponse {
                val ok = it.isSuccessful && it.peekBody(8192).string().contains(TEST_MARK)
                if (ok) (System.nanoTime() - start) / 1_000_000 else -1
            }
        } catch (_: java.io.IOException) {
            -1
        } finally {
            registration.dispose()
        }
    }

    /** 每个节点测两次：两次都成功取平均；只成功一次视为不稳定并加罚时 */
    private suspend fun score(node: CdnNode, automatic: Boolean = false): Long {
        if (!isNodeEnabled(node.id)) return -1
        val generation = mirrorGeneration
        val url = testUrl(node)
        val first = probe(url, automatic)
        currentCoroutineContext().ensureActive()
        if (generation != mirrorGeneration || !isNodeEnabled(node.id)) return -1
        val second = probe(url, automatic)
        return when {
            first >= 0 && second >= 0 -> (first + second) / 2
            first >= 0 || second >= 0 -> maxOf(first, second) + 1500
            else -> -1
        }
    }

    /** 仅限制启动时的测速；测速页、添加节点和下载失败重试不受影响。 */
    internal fun shouldSpeedTestOnLaunch(now: Long = System.currentTimeMillis()): Boolean {
        if (testing || startupTest != null) return false
        // 与 rawNode()/dlNode() 一致，旧设置中的未知模式也回退为自动。
        val autoRaw = rawMode != 1 && rawMode != 2
        val autoDownload = downloadMode != 1 && downloadMode != 2
        if (!autoRaw && !autoDownload) return false

        val testedAt = lastTest
        if (testedAt <= 0L || testedAt > now || now - testedAt > LAUNCH_TEST_TTL_MS) return true

        // -1 是已测结果；只有尚未测速的相关节点才需要提前刷新。
        return enabledNodes.any { (autoRaw || it.type != NodeType.JsDelivr) && it.id !in latency }
    }

    private data class ProbeRoute(val network: Network?, val proxy: NetworkProxy)

    private fun probeRoute() = ProbeRoute(
        runCatching { connectivity?.activeNetwork }.getOrNull(),
        AppNetwork.externalProxy(),
    )

    fun startupSpeedTestAsync() {
        scope.launch {
            if (!shouldSpeedTestOnLaunch()) return@launch
            val route = probeRoute()
            if (route.network == null) return@launch
            val candidates = enabledNodes
            val generation = mirrorGeneration
            startupTest = currentCoroutineContext()[Job]
            try {
                val results = probeForStartup(candidates, isCurrent = {
                    mirrorGeneration == generation && enabledNodes == candidates
                }, onProgress = { partial ->
                    if (lastTest == 0L) {
                        latency.putAll(partial)
                        selectProbeResults(candidates, partial, automatic = true)
                    }
                }) { score(it, automatic = true) }
                if (results != null && probeRoute() == route) saveProbeResults(candidates, results, automatic = true)
            } finally {
                if (startupTest === currentCoroutineContext()[Job]) startupTest = null
            }
        }
    }

    internal suspend fun probeForStartup(
        candidates: List<CdnNode>,
        isCurrent: () -> Boolean,
        onProgress: (Map<String, Long>) -> Unit = {},
        probe: suspend (CdnNode) -> Long,
    ): Map<String, Long>? = coroutineScope {
        val results = mutableMapOf<String, Long>()
        val pending = mutableMapOf<CdnNode, Deferred<Long>>()
        val remaining = candidates.iterator()
        try {
            while (isCurrent()) {
                while (pending.size < STARTUP_PROBE_CONCURRENCY && remaining.hasNext()) {
                    val node = remaining.next()
                    pending[node] = async { probe(node) }
                }
                if (pending.isEmpty()) return@coroutineScope results.takeIf { it.values.any { score -> score >= 0 } }
                val (node, timing) = select<Pair<CdnNode, Long>> {
                    pending.forEach { (candidate, task) -> task.onAwait { candidate to it } }
                }
                pending.remove(node)
                if (!isCurrent()) break
                results[node.id] = timing
                if (timing >= 0) onProgress(results.toMap())
            }
            null
        } finally {
            pending.values.forEach { it.cancel() }
        }
    }

    fun speedTestAsync() {
        scope.launch { speedTest() }
    }

    suspend fun speedTest() = withContext(Dispatchers.Main.immediate) {
        if (testing) return@withContext
        testing = true
        try {
            // Wait for the active startup requests to leave IO before starting the full test.
            startupTest?.cancelAndJoin()
            val route = probeRoute()
            val candidates = enabledNodes
            val generation = mirrorGeneration
            val results = probeBatch(candidates)
            if (mirrorGeneration == generation && probeRoute() == route && enabledNodes == candidates) {
                saveProbeResults(candidates, results, automatic = false)
            }
        } finally {
            testing = false
        }
    }

    private fun selectProbeResults(candidates: List<CdnNode>, results: Map<String, Long>, automatic: Boolean) {
        val bestRaw = candidates.filter { (results[it.id] ?: -1) >= 0 }.minByOrNull { results.getValue(it.id) }
        val direct = results[DIRECT.id] ?: -1
        bestRawId = when {
            bestRaw == null -> validOr(null, DEFAULT_RAW)
            direct >= 0 && direct - results.getValue(bestRaw.id) < 80 -> DIRECT.id
            else -> bestRaw.id
        }
        // Startup may find working jsDelivr nodes while all download routes fail. Keep the saved download choice then.
        if (!automatic || candidates.any { it.type != NodeType.JsDelivr && (results[it.id] ?: -1) >= 0 }) {
            bestDlId = selectAutoDownloadNode(candidates, results)
        }
    }

    private fun saveProbeResults(candidates: List<CdnNode>, results: Map<String, Long>, automatic: Boolean) {
        selectProbeResults(candidates, results, automatic)
        latency.clear()
        latency.putAll(results)
        lastTest = System.currentTimeMillis()
        prefs.edit()
            .putString("bestRaw", bestRawId)
            .putString("bestDl", bestDlId)
            .putLong("lastTest", lastTest)
            .putString("latency", Api.plain.encodeToString(MapSerializer(String.serializer(), Long.serializer()), results))
            .apply()
    }

    private suspend fun probeBatch(list: List<CdnNode>): Map<String, Long> = kotlinx.coroutines.coroutineScope {
        list.map { n -> async(Dispatchers.IO) { n.id to score(n) } }.awaitAll().toMap()
    }

    fun nodeName(id: String) = nodes.firstOrNull { it.id == id }?.name ?: id
}

/** 自动下载选优只看 Prefix 代理和直连；直连与最快代理相差不足 80ms 时优先直连。 */
internal fun selectAutoDownloadNode(candidates: List<CdnNode>, results: Map<String, Long>): String {
    val eligible = candidates.filter { it.type == NodeType.Prefix || it.type == NodeType.Direct }
    val best = eligible.filter { (results[it.id] ?: -1) >= 0 }
        .minByOrNull { results.getValue(it.id) }
        ?.id ?: return Net.DIRECT.id
    val direct = results[Net.DIRECT.id] ?: -1
    return if (direct >= 0 && direct - results.getValue(best) < 80) Net.DIRECT.id else best
}

/** 自动直连只有在没有近期失败记忆时才强制排第一。 */
internal fun shouldPreferDirectFirst(mode: Int, preferred: CdnNode, failedNodes: Set<String>): Boolean =
    mode == 0 && preferred.type == NodeType.Direct && preferred.id !in failedNodes

/** 同毫秒连续导入也必须得到不同自定义节点 ID。 */
internal fun nextCustomNodeId(existingIds: Set<String>, now: Long): String {
    var value = now
    while ("c$value" in existingIds) value += 1
    return "c$value"
}

/** 属于 GitHub 下载内容的地址（Release、源码包、raw、gist 原文）。 */
internal fun isGithubDownloadUrl(url: String) = url.startsWith("https://github.com/") || url.startsWith("https://raw.githubusercontent.com/") ||
    url.startsWith("https://gist.githubusercontent.com/") || url.startsWith("https://codeload.github.com/")

/**
 * 能否经转发类代理下载。
 *
 * Issue / 评论里上传的附件（github.com/user-attachments/…）不被任何公共代理支持：实测返回 404、403、
 * 301 跳转，或者一个 200 的 HTML 错误页。这类地址只走直连，避免白白换节点。
 */
internal fun isProxyableDownloadUrl(url: String): Boolean = isGithubDownloadUrl(url) && !url.contains("/user-attachments/")

/**
 * Release 资源的下载地址。
 *
 * github.com/…/releases/download/… 是网页地址，私有仓库只认浏览器会话；带 API token
 * 请求一律返回 404（公开仓库正常 302）。私有仓库必须走 API 资源端点，并带
 * `Accept: application/octet-stream`，见 [Downloads.resolvePrivateUrl]。
 */
fun releaseAssetDownloadUrl(owner: String, name: String, assetId: Long, browserUrl: String, isPrivate: Boolean): String =
    if (isPrivate && assetId > 0) "https://api.github.com/repos/$owner/$name/releases/assets/$assetId" else browserUrl

/** 文件下载地址：私有仓库的 github.com/…/raw/… 同样只认浏览器会话，改为 raw 主机 + token */
fun repoFileDownloadUrl(owner: String, name: String, ref: String, path: String, isPrivate: Boolean): String {
    // ref 和路径里的 / 是分隔符，其余保留字符必须编码，否则 #、? 会改变 URL 的含义。
    val encodedRef = Api.encodePath(ref)
    val encodedPath = Api.encodePath(path)
    return if (isPrivate) "https://raw.githubusercontent.com/$owner/$name/$encodedRef/$encodedPath"
    else "https://github.com/$owner/$name/raw/$encodedRef/$encodedPath"
}

/**
 * 源码压缩包下载地址，支持 zip 和 tar.gz。
 *
 * 公开仓库走网页 archive 地址，转发类加速节点同样能改写；私有仓库换成 API 的
 * zipball/tarball 端点，和 raw 一样带 Token 请求网页地址不可靠。
 * 压缩包是 GitHub 收到请求时现打包的，地址本身不能预测大小。
 */
fun repoArchiveDownloadUrl(owner: String, name: String, ref: String, extension: String, isPrivate: Boolean): String {
    require(extension == "zip" || extension == "tar.gz") { tr("不支持的源码压缩包格式") }
    // 保留 ref 里的 / 分隔，其余保留字符必须编码，否则 # 会变成 URL 片段。
    val encodedRef = Api.encodePath(ref)
    if (isPrivate) {
        val endpoint = if (extension == "zip") "zipball" else "tarball"
        return "https://api.github.com/repos/$owner/$name/$endpoint/$encodedRef"
    }
    return "https://github.com/$owner/$name/archive/$encodedRef.$extension"
}

fun repoZipDownloadUrl(owner: String, name: String, ref: String, isPrivate: Boolean): String =
    repoArchiveDownloadUrl(owner, name, ref, "zip", isPrivate)

/**
 * 私有下载要发的 Accept。
 *
 * Actions 产物和源码打包端点都只接受 JSON（源码打包端发 octet-stream 会得 415，
 * 实测 API 会直接拒绝整个请求），其余下载端点要 octet-stream。
 */
fun privateDownloadAccept(url: String): String =
    if (url.contains("/actions/artifacts/") || url.contains("/zipball/") || url.contains("/tarball/")) "application/vnd.github+json"
    else "application/octet-stream"

/**
 * 下载地址按节点排序：有实测下载速度的（快的在前）→ 上次成功的 → 测速延迟低的 → 未测速的 → 失败过的，
 * 直连 GitHub 永远排在最后兜底。
 *
 * 实测速度比延迟更能反映下载能跑多快，所以只要测过速度，就排在只有延迟数据的节点前面。
 *
 * 只有转发类（Prefix）节点能代理 Release 资源和源码包：jsDelivr 不提供这些文件，
 * 直连节点不需要改写地址。
 */
fun orderDownloadTargets(
    candidates: List<CdnNode>,
    url: String,
    latency: Map<String, Long>,
    failedNodes: Set<String>,
    preferredId: String,
    direct: CdnNode = CdnNode("direct", tr("直连 GitHub"), NodeType.Direct, ""),
    speeds: Map<String, Long> = emptyMap(),
    /** 最多保留的代理个数（直连兜底不计入）；默认不限制，下载时由 [Net.MAX_DOWNLOAD_PROXIES] 限制 */
    maxProxies: Int = Int.MAX_VALUE,
): List<DownloadTarget> {
    val ordered = candidates.filter { it.type == NodeType.Prefix }.sortedWith(
        compareBy<CdnNode>(
            { it.id in failedNodes },
            { (latency[it.id] ?: 0L) < 0L },
            { speeds[it.id] == null },
            { -(speeds[it.id] ?: 0L) },
            { it.id != preferredId },
            { latency[it.id]?.takeIf { l -> l >= 0 } ?: Long.MAX_VALUE },
        ),
    )
    val list = ordered.take(maxProxies).map { DownloadTarget(it.id, it.name, it.base + url) }
    return (list + DownloadTarget(direct.id, direct.name, url)).distinctBy { it.url }
}
