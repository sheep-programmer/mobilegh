package com.mobilegh.data

import android.webkit.CookieManager
import com.mobilegh.i18n.tr
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Cookie
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.jsoup.Jsoup
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume

class WebSessionMissing : IllegalStateException(tr("请验证当前 GitHub 账号后继续"))
internal class WebAccessDenied : IllegalStateException(tr("GitHub 拒绝了操作，请检查账号权限后重试。"))

/** One browser store per process. A native request must wait for its account's local restore,
 * but never for a network check. All changes to the store run in order, including logout. */
internal object GitHubSession {
    private const val SITE = "https://github.com"
    private val origin = SITE.toHttpUrl()
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val renewal = Mutex()
    @Volatile private var pending: Job? = null
    @Volatile private var browserOpen = false
    @Volatile private var adding = false
    @Volatile private var epoch = 0L
    var changing by mutableStateOf(false)
        private set
    var available by mutableStateOf(false)
        private set
    var revision by mutableIntStateOf(0)
        private set

    private fun manager() = runCatching { CookieManager.getInstance() }.getOrNull()
    private fun live() = runCatching { manager()?.getCookie(SITE) }.getOrNull()

    private fun signedOut(value: String?) = WebCookieVault.parseCookiePairs(value).any { (name, field) ->
        (name == "user_session" && field.isBlank()) || (name == "logged_in" && field == "no")
    }

    fun matches(value: String?, login: String?) = !login.isNullOrBlank() && !signedOut(value) &&
        WebCookieVault.hasValidUserSession(value) && login.equals(WebCookieVault.extractOwner(value), true)

    fun select(login: String, live: String?, saved: () -> String?): String? {
        if (signedOut(live) || WebCookieVault.extractOwner(live)?.equals(login, true) == false) return null
        if (WebCookieVault.hasValidUserSession(live)) return live?.takeIf { matches(it, login) }
        return saved()?.takeIf { matches(it, login) }
    }

    @Synchronized
    private fun enqueue(block: suspend () -> Unit): Job {
        val previous = pending
        val job = scope.launch(start = CoroutineStart.LAZY) {
            previous?.join()
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // A missing WebView provider must not prevent API access.
            }
        }
        pending = job
        job.start()
        return job
    }

    private suspend fun clear(cm: CookieManager) = withContext(Dispatchers.Main) {
        suspendCancellableCoroutine { continuation ->
            cm.removeAllCookies { if (continuation.isActive) continuation.resume(Unit) }
        }
    }

    /** Use the verified OAuth identity to adopt a login. On account changes the old jar
     * is cleared before importing the new account, even for fast A -> B -> A switches. */
    @Synchronized
    fun activate(previous: String? = null, newLogin: Boolean = false, restore: Boolean = false) {
        val turn = ++epoch
        val target = Session.login?.takeUnless { newLogin }
        adding = newLogin
        changing = true
        available = false
        enqueue {
            try {
                val cm = manager() ?: return@enqueue
                val value = live()
                if (previous != null && !previous.equals(target, true)) {
                    if (matches(value, previous)) Session.saveWebCookies(previous, value!!)
                    else if (signedOut(value) && newLogin) Session.forgetWebCookies(previous)
                }
                if (target != null && matches(value, target)) {
                    Session.saveWebCookies(target, value!!)
                } else {
                    if (target != null && signedOut(value) && previous == null && !restore) {
                        Session.forgetWebCookies(target)
                    }
                    val stored = target?.let(Session::savedWebCookies)
                    clear(cm)
                    if (turn == epoch && stored != null && matches(stored, target)) {
                        WebCookieVault.toSetCookieDirectives(stored).forEach { cm.setCookie(SITE, it) }
                    }
                }
                cm.flush()
            } finally {
                if (turn == epoch) {
                    available = matches(live(), target)
                    revision++
                    changing = false
                }
            }
        }
    }

    fun cancelNewLogin() {
        if (adding) activate(restore = true)
    }

    fun browserOpened() { browserOpen = true }
    fun browserFinished() { browserOpen = false }

    /** Called after the user finishes or dismisses a GitHub page in this app. */
    fun browserClosed() {
        browserOpen = false
        if (Session.login != null && !adding && !changing) activate()
    }

    fun liveMatches(login: String?) = !changing && !adding && matches(live(), login)

    suspend fun header(): String? = withContext(Dispatchers.IO) {
        val generation = Session.generation
        val login = Session.login ?: return@withContext null
        pending?.join()
        if (adding || changing || generation != Session.generation || login != Session.login) return@withContext null
        select(login, live()) { Session.savedWebCookies(login) }
            ?.takeIf { generation == Session.generation && login == Session.login && !adding && !changing }
    }

    fun sameOrigin(url: HttpUrl?) = url != null && url.isHttps && url.host == origin.host &&
        url.port == origin.port && url.toUri().rawUserInfo == null

    fun checkAccess(response: Response) {
        if (response.code == 401 || loginRedirect(response)) throw WebSessionMissing()
        if (response.code == 403) throw WebAccessDenied()
    }

    fun loginRedirect(response: Response): Boolean {
        if (!response.isRedirect) return false
        val location = response.header("Location")?.let { response.request.url.resolve(it) } ?: return false
        return sameOrigin(location) && location.encodedPath == "/login"
    }

    /** No API interceptor, disk cache, redirect or automatic write retry on private requests. */
    private val http by lazy {
        OkHttpClient.Builder().proxySelector(AppNetwork.proxySelector()).followRedirects(false)
            .followSslRedirects(false).retryOnConnectionFailure(false)
            .connectTimeout(8, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS).build().routed()
    }

    fun client(): OkHttpClient {
        val login = Session.login
        val generation = Session.generation
        return http.newBuilder().addInterceptor { chain ->
            val request = chain.request()
            if (generation != Session.generation || login != Session.login || adding) throw IOException("Account changed")
            val cookie = request.header("Cookie")
            if (cookie != null && (!sameOrigin(request.url) || !matches(cookie, login))) throw IOException("Session mismatch")
            val turn = epoch
            val response = chain.proceed(request)
            if (generation != Session.generation || login != Session.login) {
                response.close()
                throw IOException("Account changed")
            }
            if (login != null && cookie != null) {
                val update = updates(response, login)
                if (update != null) enqueue { apply(turn, login, cookie, update) }
            }
            response
        }.build()
    }

    // null = inconclusive or unchanged, empty list = GitHub explicitly ended this session.
    internal fun updates(response: Response, login: String): List<String>? {
        val url = response.request.url
        if (!sameOrigin(url)) return null
        if (response.code == 401 || loginRedirect(response)) return emptyList()
        if (!response.isSuccessful) return null
        val headers = response.headers("Set-Cookie").filter { header ->
            val cookie = Cookie.parse(url, header) ?: return@filter false
            if (!cookie.matches(origin)) return@filter false
            if (cookie.name == "dotcom_user" && !cookie.value.equals(login, true)) return null
            if ((cookie.name == "user_session" && (cookie.value.isBlank() || cookie.expiresAt <= System.currentTimeMillis())) ||
                (cookie.name == "logged_in" && cookie.value == "no")) return emptyList()
            true
        }
        return headers.ifEmpty { null }
    }

    private suspend fun apply(turn: Long, login: String, cookie: String, updates: List<String>) {
        fun current() = epoch == turn && login == Session.login && !adding && !browserOpen
        if (!current() || !matches(cookie, login)) return
        val cm = manager() ?: return
        val actual = live()
        val selected = select(login, actual) { Session.savedWebCookies(login) } ?: return
        if (sessionId(selected) != sessionId(cookie)) return
        if (updates.isEmpty()) {
            Session.forgetWebCookies(login)
            clear(cm)
        } else {
            if (!matches(actual, login)) {
                WebCookieVault.toSetCookieDirectives(selected).forEach { cm.setCookie(SITE, it) }
            }
            updates.forEach { cm.setCookie(SITE, it) }
            val value = live()
            if (current() && matches(value, login)) Session.saveWebCookies(login, value!!)
        }
        cm.flush()
        val valid = matches(live(), login)
        if (current() && available != valid) {
            available = valid
            revision++
        }
    }

    private fun sessionId(value: String?) = WebCookieVault.parseCookiePairs(value).firstOrNull { it.first == "user_session" }?.second

    private var lastCheck = -1L
    private var retryAfter = 0L
    fun maintain() {
        scope.launch {
            val oauth = Session.oauth
            if (oauth != null && oauth.expiresAt > 0 && oauth.expiresAt <= System.currentTimeMillis() + 60_000) {
                OAuthRefresh.renew(oauth.token)
            }
        }
        if (Session.login == null || adding || browserOpen) return
        scope.launch {
            val login = Session.login ?: return@launch
            if (!changing && !liveMatches(login) && available) {
                withContext(Dispatchers.Main) {
                    if (Session.login == login && !adding && !browserOpen && !changing) activate()
                }
            }
            renew(http)
        }
    }

    /** Login redirects and 401 are definitive. A generic 200, permission denial or outage
     * must never extend a stale session or sign the account out. */
    internal suspend fun renew(client: OkHttpClient) = renewal.withLock {
        val turn = epoch
        val now = System.nanoTime()
        if (turn == lastCheck && now < retryAfter) return@withLock
        val login = Session.login ?: return@withLock
        val cookie = header() ?: return@withLock
        if (epoch != turn || browserOpen || adding) return@withLock
        lastCheck = turn
        retryAfter = now + TimeUnit.MINUTES.toNanos(5)
        val request = Request.Builder().url("$SITE/settings/profile")
            .header("Cookie", cookie).header("Accept", "text/html").build()
        try {
            client.newCall(request).await().use { response ->
                val change = updates(response, login)
                if (change != null && change.isEmpty()) {
                    enqueue { apply(turn, login, cookie, change) }.join()
                } else if (response.isSuccessful && sameOrigin(response.request.url)) {
                    val head = response.peekBody(128 * 1024L).string().substringBefore("</head>")
                    if (!verified(head, login)) return@use
                    if (change != null) enqueue { apply(turn, login, cookie, change) }.join()
                    retryAfter = now + TimeUnit.HOURS.toNanos(12)
                }
            }
        } catch (_: IOException) {
            // Try on a later foreground event. Keep the current session during outages.
        }
    }

    internal fun verified(html: String, login: String): Boolean =
        login.isNotBlank() && Jsoup.parse(html).selectFirst("meta[name=user-login]")?.attr("content").equals(login, true)
}
