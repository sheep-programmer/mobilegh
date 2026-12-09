package com.mobilegh.ui

import android.content.Intent
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.mobilegh.MainActivity
import com.mobilegh.data.Api
import com.mobilegh.data.Session
import com.mobilegh.data.User
import com.mobilegh.i18n.AppLanguage
import com.mobilegh.i18n.I18n
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch

/** Opens the real activity with offline data for manual acceptance on a dedicated emulator. */
@RunWith(AndroidJUnit4::class)
class ReadingPositionFixtureTest {
    @Test fun openOfflineSession() {
        val registry = InstrumentationRegistry.getInstrumentation()
        assumeTrue(InstrumentationRegistry.getArguments().getString("manualReading") == "true")
        check(android.os.Build.FINGERPRINT.contains("generic") || android.os.Build.HARDWARE.startsWith("ranchu"))
        check(Session.accounts.all { it.login == LOGIN }) { "Use a dedicated emulator with no real accounts" }
        val media = if (InstrumentationRegistry.getArguments().getString("manualMedia") == "true") {
            val svg = registry.context.assets.open("stellar-architecture.svg").use { it.readBytes() }
            LoopbackApi.media { path ->
                if (path == "/architecture.svg") LoopbackApi.Response(200, "image/svg+xml", svg)
                else LoopbackApi.Response(404, "text/plain")
            }
        } else null
        val svgUrl = media?.let { "${it.base}/architecture.svg" }
        val fixture = ReadingFixture(svgUrl)
        val measureRefresh = InstrumentationRegistry.getArguments().getString("measureRefresh") == "true"
        val slowLoading = InstrumentationRegistry.getArguments().getString("slowLoading") == "true"
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val path = request.url.encodedPath
            if (measureRefresh && path == "/repos/$LOGIN/reading-lab/readme") {
                android.util.Log.i("ReadingFixture", "README request")
            }
            if (slowLoading && (path.endsWith("/readme") || path == "/search/repositories")) {
                Thread.sleep(4_000)
            }
            if (request.url.toString() == svgUrl) chain.proceed(request) else fixture.respond(request)
        }.build()
        val delegate = Api::class.java.getDeclaredField("http\$delegate")
        delegate.isAccessible = true
        delegate.set(null, lazyOf(client))
        registry.runOnMainSync {
            registry.targetContext.getSharedPreferences("permissions", 0).edit()
                .putBoolean("notification_requested", true)
                .putBoolean("background_requested", true)
                .apply()
            I18n.select(AppLanguage.Chinese)
            Session.signIn("offline-reading-fixture", User(login = LOGIN, name = "离线验收账号"))
        }
        if (InstrumentationRegistry.getArguments().getString("manualTranslation") == "true") {
            runBlocking { Session.enableDocumentTranslation() }
        }
        val url = InstrumentationRegistry.getArguments().getString("fixtureUrl") ?: "$WEB/$LOGIN/reading-lab"
        registry.startActivitySync(
            Intent(Intent.ACTION_VIEW, Uri.parse(url), registry.targetContext, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        // Keep the fake client and activity in the instrumentation process until force-stop.
        try {
            CountDownLatch(1).await()
        } finally {
            media?.close()
        }
    }
}

private const val LOGIN = "mobilegh-fixture"
private const val OTHER = "reading-visitor"
private const val WEB = "https://github.com"
private const val SHA = "0123456789abcdef0123456789abcdef01234567"
private const val DATE = "2026-12-01T09:00:00Z"

private class ReadingFixture(private val svgUrl: String?) {
    private val repositories = listOf("reading-lab", "reading-companion")
    private val listNames = linkedMapOf("guides" to "阅读指南", "private" to "私有待读", "tools" to "开发工具")
    private val memberships = mutableMapOf("R_reading-lab" to setOf("guides"))
    private val pageInfo = JSONObject("""{"hasNextPage":false,"hasPreviousPage":false}""")
    private val viewer = JSONObject().put("login", LOGIN)

    fun respond(request: Request): Response {
        val path = request.url.encodedPath
        val ref = request.url.queryParameter("ref") ?: "main"
        val accept = request.header("Accept").orEmpty()
        val body = Buffer().also { request.body?.writeTo(it) }.readUtf8()
        val result = when {
            path == "/graphql" -> graphql(JSONObject(body))
            path == "/markdown" -> {
                val payload = JSONObject(body)
                val repository = payload.optString("context").substringAfter('/')
                val page = payload.getString("text")
                document(repository, "Wiki $page", "main")
            }
            path.startsWith("/wiki/$LOGIN/") -> path.substringAfterLast('/').removeSuffix(".md")
            path == "/user" -> user(LOGIN)
            path.startsWith("/users/") && request.url.pathSegments.size == 2 -> user(request.url.pathSegments[1])
            path.startsWith("/user/starred/") -> ""
            path.endsWith("/repos") || path.endsWith("/starred") -> array(repositories.map(::repo))
            path == "/search/repositories" -> JSONObject().put("total_count", repositories.size).put("items", array(repositories.map(::repo)))
            path.startsWith("/repos/$LOGIN/") -> {
                val repository = request.url.pathSegments[2]
                repositoryResponse(repository, path.removePrefix("/repos/$LOGIN/$repository"), ref, accept)
            }
            path == "/rate_limit" -> JSONObject()
            path == "/notifications" || path.endsWith("/orgs") || path.endsWith("/events") -> JSONArray()
            else -> null
        }
        val code = when (result) {
            null -> 404
            "" -> 204
            else -> 200
        }
        return Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
            .code(code).message(if (code == 404) "Not Found" else "OK")
            .body((result?.toString() ?: """{"message":"Not Found"}""").toResponseBody(
                (if (result is String && result.startsWith("<")) "text/html" else "application/json").toMediaType(),
            )).build()
    }

    private fun repositoryResponse(name: String, path: String, ref: String, accept: String): Any? {
        if (name !in repositories || ref !in setOf("main", "dev", "v1")) return null
        return when {
            path.isEmpty() -> repo(name)
            path == "/readme" -> document(name, "README", ref)
            path == "/languages" -> if (name == "reading-lab") JSONObject().put("Kotlin", 1000) else JSONObject()
            path == "/branches" -> array(listOf("main", "dev").map { JSONObject().put("name", it).put("commit", JSONObject().put("sha", SHA)) })
            path == "/tags" -> array(listOf(JSONObject().put("name", "v1").put("commit", JSONObject().put("sha", SHA))))
            path == "/commits" -> JSONArray()
            svgUrl != null && path == "/issues/7" -> JSONObject()
                .put("id", 7).put("number", 7).put("state", "open").put("user", user(LOGIN))
                .put("title", "Instant Issue Title").put("body", "Instant body")
                .put("body_html", "<p>Instant body</p>").put("created_at", DATE)
            svgUrl != null && path == "/issues/7/comments" -> {
                Thread.sleep(12_000) // Leave time to inspect the issue while comments are in flight.
                array(listOf(JSONObject().put("id", 501).put("user", user(OTHER))
                    .put("body", "Slow comment").put("body_html", "<p>Slow comment</p>")
                    .put("created_at", DATE)))
            }
            path.startsWith("/contents/") -> contents(name, path.removePrefix("/contents/"), ref, accept)
            path in listOf("/pulls", "/topics", "/contributors", "/releases") -> JSONArray()
            else -> null
        }
    }

    private fun user(login: String) = JSONObject().put("id", if (login == LOGIN) 3801 else 3802)
        .put("login", login).put("name", if (login == LOGIN) "离线验收账号" else "离线访客").put("type", "User")

    private fun repoId(name: String) = repositories.indexOf(name) + 3803

    private fun repo(name: String) = JSONObject().put("id", repoId(name)).put("name", name)
        .put("full_name", "$LOGIN/$name").put("owner", user(LOGIN)).put("html_url", "$WEB/$LOGIN/$name")
        .put("description", "离线验收 · $name").put("default_branch", "main").put("has_wiki", true)
        .put("stargazers_count", 3).put("language", "Kotlin").put("pushed_at", DATE)

    private fun graphRepo(name: String) = JSONObject().put("id", "R_$name").put("databaseId", repoId(name))
        .put("name", name).put("nameWithOwner", "$LOGIN/$name").put("owner", viewer)
        .put("description", "离线验收 · $name").put("isPrivate", false)

    private fun entry(path: String, type: String) = JSONObject().put("path", path).put("name", path.substringAfterLast('/'))
        .put("type", type).put("sha", SHA)

    private fun contents(repository: String, path: String, ref: String, accept: String): Any? = when {
        path.isEmpty() -> array(listOf(entry("docs", "dir"), entry("samples", "dir"), entry("README.md", "file")))
        path == "docs" || path == "samples" -> array(
            (1..30).map { entry("$path/${it.toString().padStart(2, '0')}-Note.md", "file") } +
                listOf(entry("$path/Guide.md", "file"), entry("$path/Reference.md", "file")),
        )
        path.endsWith(".md") && (path == "README.md" || path.substringBefore('/') in listOf("docs", "samples")) ->
            if (accept.contains("html")) document(repository, path, ref) else entry(path, "file")
        else -> null
    }

    private fun document(repository: String, title: String, ref: String) = buildString {
        val base = "$WEB/$LOGIN/$repository"
        append("<h1>$repository · $ref · $title</h1>")
        if (title == "README" && svgUrl != null) {
            append(link("$base/issues/7", "打开慢评论 Issue"))
            append("<p><img src=\"$svgUrl\" alt=\"分层架构\" /></p>")
        }
        for (number in 1..38) {
            val section = number.toString().padStart(2, '0')
            append("<div class=\"markdown-heading\"><h2>$title · 第 $section 段</h2>")
            append("<a id=\"user-content-section-$section\" class=\"anchor\" href=\"#section-$section\"></a></div>")
            append("<p>阅读位置验收正文。返回时检查这段标题与屏幕顶部的距离。</p>")
            if (title == "README") append("<p>Read the installation guide before configuring the application.</p>")
            if (number != 12) continue
            when {
                title == "README" -> {
                    append(link("docs/Guide.md", "打开 Markdown 指南"))
                    append(link("$base/tree/$ref/docs", "打开 docs 目录"))
                    append(link("$base/wiki", "打开 Wiki 首页"))
                    append(link("$WEB/$LOGIN/reading-companion", "打开第二个仓库"))
                    append(link("$WEB/$OTHER", "打开其他用户主页"))
                }
                title.startsWith("Wiki ") -> append(link("$base/wiki/More", "打开 Wiki More"))
                else -> append(link("$base/blob/$ref/docs/Reference.md", "打开 Markdown 参考页"))
            }
        }
    }

    private fun link(url: String, label: String) = "<p><a href=\"$url\">$label</a></p>"

    private fun listNode(id: String, owner: String) = JSONObject().put("id", id).put("slug", id)
        .put("name", listNames.getValue(id)).put("user", JSONObject().put("login", owner))
        .put("isPrivate", id == "private").put("updatedAt", DATE).put("description", "离线验收列表")
        .put("items", JSONObject().put("totalCount", memberships.count { id in it.value }))

    private fun connection(nodes: List<JSONObject>) = JSONObject().put("nodes", array(nodes))
        .put("pageInfo", pageInfo).put("totalCount", nodes.size)

    @Synchronized private fun graphql(body: JSONObject): JSONObject {
        val query = body.getString("query")
        val vars = body.optJSONObject("variables") ?: JSONObject()
        val login = vars.optString("login", LOGIN)
        val data = JSONObject().put("viewer", viewer)
        when {
            "MobileGHStarFeed" in query -> {
                val edges = repositories.map { JSONObject().put("node", graphRepo(it)).put("starredAt", DATE) }
                val feed = JSONObject().put("edges", array(edges)).put("pageInfo", pageInfo).put("totalCount", edges.size)
                data.put("repositoryOwner", JSONObject().put("__typename", "User").put("login", login).put("starredRepositories", feed))
            }
            "MobileGHLists" in query -> {
                val lists = listNames.keys.filter { login == LOGIN || it != "private" }.map { listNode(it, login) }
                data.put("user", JSONObject().put("lists", connection(lists)))
            }
            "MobileGHRepositoryLists" in query -> {
                val name = vars.getString("name")
                val lists = memberships["R_$name"].orEmpty().map { listNode(it, LOGIN) }
                data.put("repository", graphRepo(name).put("viewerHasStarred", true).put("lists", connection(lists)))
            }
            "MobileGHSetListMemberships" in query -> {
                val input = vars.getJSONObject("input")
                val id = input.getString("itemId")
                val ids = input.getJSONArray("listIds").let { items -> (0 until items.length()).map(items::getString).toSet() }
                memberships[id] = ids
                data.put("updateUserListsForItem", JSONObject().put("user", viewer)
                    .put("item", JSONObject().put("id", id)).put("lists", array(ids.map { JSONObject().put("id", it) })))
            }
            "MobileGHListItems" in query -> {
                val id = vars.getString("id")
                val repos = repositories.filter { id in memberships["R_$it"].orEmpty() }.map(::graphRepo)
                data.put("node", listNode(id, LOGIN).put("items", connection(repos)))
            }
        }
        return JSONObject().put("data", data)
    }

    private fun array(elements: Collection<JSONObject>) = JSONArray(elements)
}
