package com.mobilegh.data

import com.mobilegh.i18n.tr
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.Cookie
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okio.BufferedSink
import org.jsoup.Jsoup

/** A POST may have reached GitHub. Only read back the result, never replay the write. */
internal class PinResponseLost : IOException()

/**
 * The public API has no profile-pin mutation. Only an explicit Save obtains the
 * account's form authenticity field. Never send the API bearer or follow a redirect.
 */
internal object ProfilePinWriter {
    private const val FIELD = "pinned_items_id_and_type[]"
    private val origin = "https://github.com/".toHttpUrl()
    private fun invalid(): Nothing = throw ApiException(502, tr("无法验证 GitHub 的置顶表单，请重新加载。"))

    internal fun body(
        html: String, login: String, catalog: PinCatalog, selection: Set<String>,
    ): FormBody {
        val doc = Jsoup.parse(html, origin.toString())
        val form = doc.selectFirst("form#pinned-items-update-form") ?: invalid()
        val expected = origin.resolve("/users/$login/set_pinned_items")
        if (origin.resolve(form.attr("action")) != expected || !form.attr("method").equals("post", true) ||
            !form.selectFirst("input[name=_method]")?.attr("value").equals("put", true)) invalid()
        val csrf = form.selectFirst("input[name=authenticity_token]")?.attr("value")?.takeIf { it.isNotBlank() } ?: invalid()
        val fields = form.select("input[type=checkbox][name='$FIELD']")
        val values = fields.map { it.attr("value") }.toSet()
        if (fields.isEmpty() || fields.size != values.size || selection.size > catalog.limit) invalid()
        val active = fields.filter { it.hasAttr("checked") }.map { it.attr("value") }
        val items = catalog.items.associateBy { it.key }
        val originalGists = catalog.checked.filter { items[it]?.gist == true }.toSet()
        val currentGists = active.filter { it.endsWith("-Gist") }
        if (active.filterNot { it.endsWith("-Gist") }.toSet() != catalog.checked - originalGists ||
            originalGists.size != currentGists.size) throw PinsChanged()
        val wanted = selection.filterTo(linkedSetOf()) { items[it]?.gist == false }
        val selectedGists = selection.filterTo(linkedSetOf()) { items[it]?.gist == true }
        if (originalGists == selectedGists) {
            // GitHub exposes the Gist hash through GraphQL and a numeric ID in the
            // form. Keep the original numeric values unchanged on repository edits.
            wanted.addAll(currentGists)
        } else {
            fun gistValue(key: String): String {
                val gist = items.getValue(key)
                return fields.singleOrNull { field ->
                    if (!field.attr("value").endsWith("-Gist")) return@singleOrNull false
                    val row = field.closest("[data-pinnable-type]") ?: return@singleOrNull false
                    row.text().split(Regex("\\s+")).any { it == gist.gistName || it == gist.label }
                }?.attr("value") ?: invalid()
            }
            if (originalGists.map(::gistValue).toSet() != currentGists.toSet()) throw PinsChanged()
            wanted.addAll(selectedGists.map(::gistValue))
        }
        if (wanted.size != selection.size || !values.containsAll(wanted)) invalid()
        return FormBody.Builder().apply {
            add("_method", "put")
            add("authenticity_token", csrf)
            form.select("input[type=hidden][name='$FIELD']").filter { it.attr("value").isEmpty() }
                .forEach { add(FIELD, "") }
            (active.filter { it in wanted } + (wanted - active.toSet())).forEach { add(FIELD, it) }
        }.build()
    }

    suspend fun save(account: StarListAccount, catalog: PinCatalog, selection: Set<String>) = withContext(Dispatchers.IO) {
        val http = GitHubSession.client().newBuilder().callTimeout(18, TimeUnit.SECONDS).build()
        send(http, account.login, catalog, selection) {
            if (!account.matches(StarListAccount.current()) || Session.authExpired) throw CancellationException("Account changed")
            GitHubSession.header() ?: throw WebSessionMissing()
        }
    }

    internal suspend fun send(
        client: OkHttpClient, login: String, catalog: PinCatalog, selection: Set<String>, session: suspend () -> String,
    ) {
        if (!Regex("[A-Za-z0-9_-]{1,100}").matches(login) || selection == catalog.checked) invalid()
        val initial = WebCookieVault.parseCookiePairs(session()).toMap()
        val cookies = initial.toMutableMap()
        fun cookieHeader() = cookies.entries.joinToString("; ") { "${it.key}=${it.value}" }
        fun request(url: HttpUrl) = Request.Builder().url(url)
            .header("Cookie", cookieHeader())
            .header("Accept", "text/html").header("Referer", "https://github.com/$login")
        val modal = origin.resolve("/users/$login/pinned_items_modal")!!
        val target = origin.resolve("/users/$login/set_pinned_items")!!
        val get = request(modal).header("X-Requested-With", "XMLHttpRequest").build()
        val form = client.newCall(get).await().use { response ->
            GitHubSession.checkAccess(response)
            if (!response.isSuccessful) invalid()
            Cookie.parseAll(modal, response.headers).filter { it.matches(target) }.forEach {
                if (it.expiresAt <= System.currentTimeMillis()) cookies.remove(it.name) else cookies[it.name] = it.value
            }
            if (!WebCookieVault.belongsTo(cookieHeader(), login)) throw WebSessionMissing()
            body(response.body.string(), login, catalog, selection)
        }
        currentCoroutineContext().ensureActive()
        val currentSession = WebCookieVault.parseCookiePairs(session()).toMap()["user_session"]
        if (currentSession == null || currentSession !in listOf(initial["user_session"], cookies["user_session"])) {
            throw WebSessionMissing()
        }
        val once = object : RequestBody() {
            override fun contentType() = form.contentType()
            override fun contentLength() = form.contentLength()
            override fun writeTo(sink: BufferedSink) = form.writeTo(sink)
            override fun isOneShot() = true
        }
        val post = request(target).header("Origin", "https://github.com").post(once).build()
        try {
            client.newCall(post).await().use { response ->
                val location = response.header("Location")?.let { target.resolve(it) }
                GitHubSession.checkAccess(response)
                if (response.code >= 500) throw PinResponseLost()
                if (!response.isSuccessful && !(response.code in listOf(302, 303) &&
                        location?.newBuilder()?.query(null)?.fragment(null)?.build() == origin.resolve("/$login"))) invalid()
            }
        } catch (failure: IOException) {
            currentCoroutineContext().ensureActive()
            throw failure as? PinResponseLost ?: PinResponseLost()
        }
    }
}
