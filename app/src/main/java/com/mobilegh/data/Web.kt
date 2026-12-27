package com.mobilegh.data

import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import kotlinx.coroutines.launch
import kotlinx.coroutines.async
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayOutputStream
import java.util.Locale
import java.util.concurrent.TimeUnit
import com.mobilegh.i18n.tr
import com.mobilegh.i18n.trf

@kotlinx.serialization.Serializable
data class Achievement(
    val name: String,
    val imageUrl: String,
    val tier: String = "default",
    /** GitHub's displayed badge multiplier, not a contribution/event count. */
    val count: Int = 1,
    val slug: String = "",
)

/** 成就详情：说明（如「@x opened pull requests that have been merged.」）和解锁历史 */
data class AchievementDetail(val description: String, val history: List<String>)

/** Public GitHub webpage list; never a local list and never written by this scraper. */
data class StarList(
    val name: String,
    val slug: String,
    val description: String? = null,
    val count: Int = 0,
    val url: String,
)

/**
 * Best-effort public HTML reads. No PAT, WebView cookies, login session, or CSRF writes.
 * Achievements may be hidden; GitHub lists also have a documented GraphQL UserList API:
 * https://docs.github.com/en/graphql/reference/users#userlist
 */
object Web {
    internal const val MAX_HTML_BYTES = 2 * 1024 * 1024
    private const val MAX_BADGES = 32
    private const val MAX_LISTS = 100
    private val github = "https://github.com/".toHttpUrl()
    /** 仅供测试替换为假的网络客户端；正常运行时为 null，始终使用默认客户端 */
    internal var transport: OkHttpClient? = null
    private val client: OkHttpClient get() = transport ?: defaultClient
    private val defaultClient by lazy {
        OkHttpClient.Builder().proxySelector(AppNetwork.proxySelector())
            // 连接保持 10 分钟：第一次建连（TLS 握手）要一秒多，之后的请求复用同一条连接只要几百毫秒
            .connectionPool(okhttp3.ConnectionPool(4, 10, TimeUnit.MINUTES))
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .callTimeout(30, TimeUnit.SECONDS)
            .build()
    }

    private suspend fun html(login: String, stars: Boolean): String = withContext(Dispatchers.IO) {
        require(LOGIN.matches(login)) { tr("无效的 GitHub 用户名") }
        val url = github.newBuilder().addPathSegment(login).apply {
            if (stars) addQueryParameter("tab", "stars")
        }.build()
        val request = Request.Builder().url(url)
            .header("User-Agent", "Mozilla/5.0 (compatible; MobileGH; public profile reader)")
            .header("Accept", "text/html")
            .header("Accept-Language", "en-US,en;q=0.9")
            .build()
        client.routed().newCall(request).await().use { response ->
            if (!response.isSuccessful) throw ApiException(response.code, trf("公开网页加载失败 ({0})", response.code))
            val finalUrl = response.request.url
            if (finalUrl.host != "github.com" || finalUrl.pathSegments.firstOrNull() in setOf("login", "session", "sessions")) {
                throw ApiException(403, tr("这里只显示公开内容。请登录 GitHub 网页查看这项内容"))
            }
            val body = response.body
            if (body.contentType()?.subtype?.contains("html") != true) {
                throw ApiException(502, tr("GitHub 返回了无法识别的网页"))
            }
            if (body.contentLength() > MAX_HTML_BYTES) throw ApiException(413, tr("GitHub 网页超过读取上限"))
            val bytes = ByteArrayOutputStream()
            body.byteStream().use { input ->
                val buffer = ByteArray(8192)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    if (bytes.size() + n > MAX_HTML_BYTES) throw ApiException(413, tr("GitHub 网页超过读取上限"))
                    bytes.write(buffer, 0, n)
                }
            }
            bytes.toByteArray().toString(body.contentType()?.charset(Charsets.UTF_8) ?: Charsets.UTF_8)
        }
    }

    // ---------------- 成就缓存 ----------------
    //
    // 成就要抓整个用户主页：主要耗时在建连（TLS 握手一秒多），页面本身只有约 30 KB。
    // 主页、「我的」、成就页各自读一遍很浪费，所以做了三层处理：
    // 1) 内存 + 磁盘缓存，5 分钟内直接用；更旧的先拿来显示，同时在后台刷新；
    // 2) 同一个用户同时发起多个读取时合并成一个请求；
    // 3) 启动后预先连好 github.com（见 [warmUp]）。

    /** 缓存里的一条：读取时间 + 内容 */
    @kotlinx.serialization.Serializable
    internal class CachedAchievements(val at: Long, val badges: List<Achievement>)

    internal const val FRESH_MS = 5 * 60_000L
    internal const val STALE_MAX_MS = 7 * 24 * 3600_000L

    /** 缓存是否还新鲜：不需要再联网 */
    internal fun isFresh(ageMs: Long) = ageMs in 0..FRESH_MS

    /** 缓存是否还能先拿来显示（再后台刷新）：太旧的不用，等新数据 */
    internal fun isUsableStale(ageMs: Long) = ageMs in 0..STALE_MAX_MS

    private val achCache = java.util.concurrent.ConcurrentHashMap<String, CachedAchievements>()
    private val inflight = java.util.concurrent.ConcurrentHashMap<String, kotlinx.coroutines.Deferred<List<Achievement>>>()
    private val bg = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.IO)
    @Volatile private var store: android.content.SharedPreferences? = null

    /** 后台刷新发现内容变化时加一：页面据此用新缓存更新（见 SyncAchievements） */
    var achievementsVersion by androidx.compose.runtime.mutableIntStateOf(0)
        private set

    fun init(ctx: android.content.Context) {
        store = ctx.applicationContext.getSharedPreferences("web_cache", android.content.Context.MODE_PRIVATE)
    }

    internal fun encodeCache(c: CachedAchievements): String = Api.plain.encodeToString(CachedAchievements.serializer(), c)
    internal fun decodeCache(raw: String): CachedAchievements? =
        runCatching { Api.plain.decodeFromString(CachedAchievements.serializer(), raw) }.getOrNull()

    private fun loadCached(key: String): CachedAchievements? {
        achCache[key]?.let { return it }
        val raw = store?.getString("ach:$key", null) ?: return null
        val c = decodeCache(raw) ?: return null
        achCache[key] = c
        return c
    }

    /** 已缓存的成就（不论新旧，太旧的除外）；没有返回 null。页面可以立即拿它显示 */
    fun cachedAchievements(login: String): List<Achievement>? =
        loadCached(login.lowercase())?.takeIf { isUsableStale(System.currentTimeMillis() - it.at) }?.badges

    private fun remember(key: String, badges: List<Achievement>) {
        val c = CachedAchievements(System.currentTimeMillis(), badges)
        achCache[key] = c
        store?.edit()?.putString("ach:$key", encodeCache(c))?.apply()
    }

    /** 真正联网读取（同一用户的并发请求共用一个），成功后写入缓存 */
    private suspend fun fetchShared(key: String, login: String): List<Achievement> {
        val job = inflight.computeIfAbsent(key) {
            bg.async {
                try {
                    val start = android.os.SystemClock.elapsedRealtime()
                    val page = html(login, stars = false)
                    val badges = withContext(Dispatchers.Default) { parseAchievements(page) }
                    AppLog.info("web", trf("成就读取完成：{0} 个，{1} 毫秒", badges.size, android.os.SystemClock.elapsedRealtime() - start))
                    remember(key, badges)
                    badges
                } finally {
                    inflight.remove(key)
                }
            }
        }
        return job.await()
    }

    /**
     * 读取用户的成就。[force] 为 true（下拉刷新、重试）时跳过缓存。
     * 缓存还新鲜就直接返回；较旧时先返回旧内容，同时后台刷新，有变化再通知页面更新。
     */
    @Suppress("UNUSED_PARAMETER") // self 从不授予读取浏览器 Cookie 的权限
    suspend fun achievements(login: String, self: Boolean = false, force: Boolean = false): List<Achievement> {
        require(LOGIN.matches(login)) { tr("无效的 GitHub 用户名") }
        val key = login.lowercase()
        val cached = if (force) null else loadCached(key)
        val age = cached?.let { System.currentTimeMillis() - it.at }
        if (cached != null && age != null && isUsableStale(age)) {
            if (!isFresh(age)) {
                bg.launch {
                    val fresh = runCatching { fetchShared(key, login) }.getOrNull() ?: return@launch
                    if (fresh != cached.badges) withContext(Dispatchers.Main) { achievementsVersion++ }
                }
            }
            return cached.badges
        }
        return fetchShared(key, login)
    }

    /**
     * 提前连上 github.com：建连（含 TLS 握手）要一秒多，先在后台做掉，
     * 之后的成就、Star 列表等请求直接复用这条连接。失败无所谓，只是少了预热。
     */
    fun warmUp() {
        bg.launch {
            runCatching {
                val request = Request.Builder().url(github).head().header("User-Agent", "Mozilla/5.0 (compatible; MobileGH; public profile reader)").build()
                client.routed().newCall(request).await().use { }
            }
        }
    }

    /** 仅测试用：清空内存缓存 */
    internal fun clearCacheForTests() { achCache.clear(); inflight.clear() }

    /**
     * 成就的说明和解锁历史：GitHub 在悬停卡片里用的公开片段（需要 XHR 请求头）。
     * 不需要登录，也不读取任何账号 Cookie。
     */
    suspend fun achievementDetail(login: String, slug: String): AchievementDetail {
        require(LOGIN.matches(login)) { tr("无效的 GitHub 用户名") }
        require(SLUG.matches(slug)) { tr("无效的成就标识") }
        return withContext(Dispatchers.IO) {
            val url = github.newBuilder().addPathSegments("users/$login/achievements/$slug/detail").addQueryParameter("hovercard", "1").build()
            val request = Request.Builder().url(url)
                .header("User-Agent", "Mozilla/5.0 (compatible; MobileGH; public profile reader)")
                .header("Accept", "text/html")
                .header("X-Requested-With", "XMLHttpRequest")
                .build()
            client.routed().newCall(request).await().use { response ->
                if (!response.isSuccessful) throw ApiException(response.code, trf("成就详情加载失败 ({0})", response.code))
                parseAchievementDetail(response.body.string())
            }
        }
    }

    /** 说明取标题后的第一段；历史取 History 标题之后的各行，逐行去掉标签和多余空白。 */
    internal fun parseAchievementDetail(fragment: String): AchievementDetail {
        val body = IGNORED.replace(fragment, "")
        val afterTitle = body.substringAfter("</h3>", "")
        val description = DESCRIPTION.find(afterTitle)?.groupValues?.get(1)?.let { text(it) }.orEmpty()
        val history = body.substringAfter("achievement-history\"", "").substringAfter(">", "")
            .let { block -> HISTORY_BREAK.replace(block, "\n") }
            .let { block -> unescape(TAG.replace(block, "")) }
            .lines()
            .map { SPACE.replace(it, " ").trim() }
            .filter { it.isNotEmpty() && it != "·" && it != "History" }
            .take(60)
        return AchievementDetail(description, history)
    }

    @Suppress("UNUSED_PARAMETER")
    suspend fun starLists(login: String, self: Boolean = false): List<StarList> {
        val page = html(login, stars = true)
        return withContext(Dispatchers.Default) { parseLists(page, login) }
    }

    private val LOGIN = Regex("[A-Za-z0-9-]{1,39}")
    private val SLUG = Regex("[a-zA-Z0-9_-]{1,160}")
    private val LIST_SLUG = Regex("[\\p{L}\\p{N}_-]{1,160}")
    private const val TAG_ATTRIBUTES = "(?:\"[^\"]*\"|'[^']*'|[^'\">]++)*"
    private val ANCHOR = Regex("<a\\b($TAG_ATTRIBUTES)>(.*?)</a\\s*>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
    private val IMAGE = Regex("<img\\b($TAG_ATTRIBUTES)>", RegexOption.IGNORE_CASE)
    private val ATTRIBUTE = Regex("([\\w:-]+)\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)'|([^\\s>]+))")
    private val TIER = Regex("-(default|bronze|silver|gold)(?:-|\\.)", RegexOption.IGNORE_CASE)
    // Lookahead also finds a label/description nested inside layout wrappers.
    private val LABEL = Regex("(?=<([a-z][a-z0-9]*)\\b($TAG_ATTRIBUTES)>(.*?)</\\1\\s*>)", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
    private val MULTIPLIER = Regex("(?:[x×]\\s*)?([0-9]{1,9})", RegexOption.IGNORE_CASE)
    private val HEADING = Regex("<h[1-6]\\b$TAG_ATTRIBUTES>(.*?)</h[1-6]\\s*>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
    private val REPOSITORY_COUNT = Regex("([0-9][0-9,]*)\\s+repositor(?:y|ies)\\b", RegexOption.IGNORE_CASE)
    private val IGNORED = Regex("<!--.*?-->|<(script|style)\\b[^>]*>.*?</\\1\\s*>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
    private val TAG = Regex("<$TAG_ATTRIBUTES>")
    private val SPACE = Regex("\\s+")
    private val DESCRIPTION = Regex("<div class=\"mt-1\"[^>]*>(.*?)</div>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
    private val HISTORY_BREAK = Regex("</?(?:div|p|li|h[1-6]|br)\\b[^>]*>", RegexOption.IGNORE_CASE)
    private val ENTITY = Regex("&(#(?:[xX][0-9a-fA-F]+|[0-9]+)|amp|lt|gt|quot|apos|nbsp);")

    /** Only GitHub's achievement image markup, deduplicated by slug across responsive layouts. */
    internal fun parseAchievements(page: String): List<Achievement> {
        val out = LinkedHashMap<String, Achievement>()
        for (anchor in ANCHOR.findAll(IGNORED.replace(page.take(MAX_HTML_BYTES), ""))) {
            val url = githubUrl(attributes(anchor.groupValues[1])["href"] ?: continue) ?: continue
            val slug = (url.queryParameter("achievement")
                ?: url.pathSegments.dropWhile { it != "achievements" }.getOrNull(1))
                ?.takeIf { SLUG.matches(it) }?.lowercase(Locale.ROOT) ?: continue
            if (anchor.groupValues[2].length > 16_384) continue
            val inner = anchor.groupValues[2]
            val img = IMAGE.findAll(inner).map { attributes(it.groupValues[1]) }.firstOrNull {
                it["data-hovercard-type"] == "achievement" ||
                    it["class"].orEmpty().split(SPACE).any { c -> c.startsWith("achievement-badge") }
            } ?: continue
            val name = img["alt"]?.substringAfter("Achievement:", "")?.trim()?.take(100)?.takeIf { it.isNotEmpty() } ?: continue
            val imageUrl = github.resolve(img["src"] ?: img["data-src"] ?: continue)?.takeIf {
                it.scheme == "https" && it.host in setOf("github.githubassets.com", "github.com") &&
                    it.username.isEmpty() && it.password.isEmpty() && it.port == 443
            } ?: continue
            val tier = TIER.find(imageUrl.encodedPath)?.groupValues?.get(1)?.lowercase(Locale.ROOT) ?: "default"
            val label = LABEL.findAll(inner).firstOrNull {
                attributes(it.groupValues[2])["class"].orEmpty().split(SPACE).contains("achievement-tier-label")
            }
            val count = label?.let { MULTIPLIER.matchEntire(text(it.groupValues[3]))?.groupValues?.get(1)?.toIntOrNull() }
                ?.coerceAtLeast(1) ?: 1
            val badge = Achievement(name, imageUrl.toString(), tier, count, slug)
            val old = out[slug]
            if (old == null || tierRank(badge.tier) > tierRank(old.tier) ||
                (badge.tier == old.tier && badge.count > old.count)
            ) out[slug] = badge
            if (out.size >= MAX_BADGES) break
        }
        return out.values.toList()
    }

    internal fun parseLists(page: String, login: String): List<StarList> {
        if (!LOGIN.matches(login)) return emptyList()
        val out = LinkedHashMap<String, StarList>()
        for (anchor in ANCHOR.findAll(IGNORED.replace(page.take(MAX_HTML_BYTES), ""))) {
            val url = githubUrl(attributes(anchor.groupValues[1])["href"] ?: continue) ?: continue
            val path = url.pathSegments
            if (path.size != 4 || path[0] != "stars" || !path[1].equals(login, true) || path[2] != "lists" || !LIST_SLUG.matches(path[3])) continue
            val slug = path[3]
            val inner = anchor.groupValues[2].take(16_384)
            val plain = text(inner)
            val name = HEADING.find(inner)?.groupValues?.get(1)?.let(::text)?.takeIf { it.isNotEmpty() }
                ?: plain.replace(REPOSITORY_COUNT, "").trim().takeIf { it.isNotEmpty() }
                ?: slug.replace('-', ' ')
            val count = REPOSITORY_COUNT.find(plain)?.groupValues?.get(1)?.filter(Char::isDigit)?.toIntOrNull() ?: 0
            val desc = LABEL.findAll(inner).firstOrNull {
                "color-fg-muted" in attributes(it.groupValues[2])["class"].orEmpty().split(SPACE) &&
                    !REPOSITORY_COUNT.containsMatchIn(text(it.groupValues[3]))
            }?.groupValues?.get(3)?.let(::text)?.take(280)?.takeIf { it.isNotEmpty() }
            val canonical = github.newBuilder().addPathSegment("stars").addPathSegment(login)
                .addPathSegment("lists").addPathSegment(slug).build().toString()
            val list = StarList(name.take(100), slug, desc, count, canonical)
            val old = out[slug]
            if (old == null || list.count > old.count || (old.description == null && list.description != null)) out[slug] = list
            if (out.size >= MAX_LISTS) break
        }
        return out.values.toList()
    }

    private fun tierRank(tier: String) = when (tier) { "gold" -> 3; "silver" -> 2; "bronze" -> 1; else -> 0 }

    private fun githubUrl(value: String): HttpUrl? = github.resolve(value)?.takeIf {
        it.scheme == "https" && it.host == "github.com" && it.port == 443 && it.username.isEmpty() && it.password.isEmpty()
    }

    private fun attributes(value: String): Map<String, String> = ATTRIBUTE.findAll(value).associate {
        it.groupValues[1].lowercase(Locale.ROOT) to unescape(it.groupValues.drop(2).firstOrNull(String::isNotEmpty).orEmpty())
    }

    private fun text(value: String) = SPACE.replace(unescape(TAG.replace(value, " ")), " ").trim()

    internal fun unescape(value: String): String = ENTITY.replace(value) { match ->
        when (val entity = match.groupValues[1]) {
            "amp" -> "&"; "lt" -> "<"; "gt" -> ">"; "quot" -> "\""; "apos" -> "'"; "nbsp" -> " "
            else -> {
                val number = if (entity.startsWith("#x", true)) entity.drop(2).toIntOrNull(16) else entity.drop(1).toIntOrNull()
                number?.takeIf { Character.isValidCodePoint(it) && it !in 0xD800..0xDFFF && it > 0 }
                    ?.let { String(Character.toChars(it)) } ?: match.value
            }
        }
    }
}
