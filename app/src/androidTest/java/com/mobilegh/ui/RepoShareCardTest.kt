package com.mobilegh.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.mobilegh.data.License
import com.mobilegh.data.Net
import com.mobilegh.data.Repo
import com.mobilegh.data.User
import com.mobilegh.i18n.AppLanguage
import com.mobilegh.i18n.I18n
import com.mobilegh.nav.LocalEntry
import com.mobilegh.nav.LocalNav
import com.mobilegh.nav.Navigator
import com.mobilegh.nav.Screen
import com.mobilegh.ui.components.Images
import com.mobilegh.ui.components.ShareCardRenderer
import com.mobilegh.ui.screens.RepoScreen
import com.mobilegh.ui.screens.loadOwnerPhoto
import com.mobilegh.ui.screens.repoAvatarSource
import com.mobilegh.ui.theme.MobileGhTheme
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RepoShareCardTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val ctx get() = compose.activity
    private val fixture = Repo(
        name = "sample", fullName = "kit/sample", owner = User(login = "kit", id = 417),
        description = "Repository card preview", language = "Kotlin", stargazersCount = 127_893,
        forksCount = 10_009, license = License(spdxId = "MIT"),
    )
    private val screenshots get() = InstrumentationRegistry.getArguments().getString("screenshots") == "true"

    @Test fun currentOwnerWinsOverAStaleOrTransferredPreview() {
        val preview = fixture.copy(owner = fixture.owner.copy(avatarUrl = "https://example.test/owner.png"))
        assertEquals(preview.owner.avatarUrl, repoAvatarSource(fixture, "kit", preview, true))
        val moved = fixture.copy(owner = User(login = "new-owner", id = 12, type = "Organization"))
        assertEquals("https://avatars.githubusercontent.com/u/12", repoAvatarSource(moved, "kit", preview, true))
        assertEquals(null, repoAvatarSource(moved, "kit", preview, false))
        assertEquals("https://avatars.githubusercontent.com/kit", repoAvatarSource(null, "kit", null, true))
        assertEquals(null, repoAvatarSource(null, "kit/other", null, true))
    }

    @Test fun sharingDuringTheFirstAvatarDownloadUsesOneRequestAndTheActualPixels() = runBlocking {
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val requests = AtomicInteger()
        val color = Color.rgb(34, 155, 91)
        val png = ByteArrayOutputStream().apply {
            Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888).also {
                it.eraseColor(color)
                it.compress(Bitmap.CompressFormat.PNG, 100, this)
                it.recycle()
            }
        }.toByteArray()
        LoopbackApi.media {
            requests.incrementAndGet()
            started.countDown()
            check(release.await(10, TimeUnit.SECONDS))
            LoopbackApi.Response(200, "image/png", png)
        }.use { server ->
            val url = "${server.base}/photo.png"
            val header = async(Dispatchers.IO) { loadOwnerPhoto(url) }
            try {
                assertTrue(started.await(5, TimeUnit.SECONDS))
                val share = async(start = CoroutineStart.UNDISPATCHED) { loadOwnerPhoto(url) }
                release.countDown()
                val avatar = checkNotNull(withTimeout(5_000) { share.await() })
                assertSame(avatar, header.await())
                val first = ShareCardRenderer.prepareRepoShare(ctx, fixture, false, avatar.asAndroidBitmap())
                val second = ShareCardRenderer.prepareRepoShare(ctx, fixture, true, null)
                assertNotEquals(first, second)
                val bitmap = ctx.contentResolver.openInputStream(first).use { checkNotNull(BitmapFactory.decodeStream(it)) }
                assertEquals(color, bitmap.getPixel(147, 147))
                assertNotEquals(color, bitmap.getPixel(85, 85))
                assertEquals(1, requests.get())
            } finally {
                release.countDown()
            }
        }
    }

    @Test fun longNamesWrapAndStatsKeepExactValues() {
        assertEquals(listOf("127,893 Star", "10,009 Fork", "Kotlin", "MIT"), ShareCardRenderer.repoStats(fixture).map { it.second })
        val source = fixture.copy(
            name = "very-long-library-name-".repeat(4) + "mobile", fullName = "",
            owner = User(login = "my-organization-with-a-long-name", type = "Organization"),
            language = "Objective-C++", archived = true, isPrivate = true,
            description = "方便在手机上查看仓库、跟进问题和审查代码。".repeat(6),
            license = License(spdxId = "Apache-2.0"),
        )
        val long = ShareCardRenderer.renderRepoCard(ctx, source, true, null)
        val short = ShareCardRenderer.renderRepoCard(ctx, fixture, true, null)
        assertEquals(1080, long.width)
        assertTrue(long.height > short.height)
        if (screenshots) save(long, "long")
    }

    @Test fun missingAvatarOffersRetryInsteadOfSilentlySharingABlankCard() = showRepo(null) {
        compose.onNodeWithContentDescription("更多").performClick()
        compose.onNodeWithText("生成仓库名片").performClick()
        compose.waitUntil(7_000) { compose.onAllNodesWithText("头像没加载出来").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("用首字母分享").assertExists()
        compose.onNodeWithText("重试").assertExists()
        compose.onNodeWithText("取消").performClick()
    }

    private fun showRepo(photo: ByteArray?, verify: (String) -> Unit) {
        val nav = Navigator()
        val old = Net.apiProxy
        val language = I18n.choice
        lateinit var base: String
        LoopbackApi.media { path ->
            fun json(body: String) = LoopbackApi.Response(200, "application/json", body.toByteArray())
            when {
                path == "/repos/kit/sample" -> {
                    val url = if (photo == null) "" else "$base/owner.png"
                    json("""{"id":9,"name":"sample","full_name":"kit/sample","owner":{"login":"kit","avatar_url":"$url"},
                        "description":"Repository card preview","stargazers_count":127893,"forks_count":10009,"visibility":"public"}""")
                }
                path == "/owner.png" && photo != null -> LoopbackApi.Response(200, "image/png", photo)
                path.endsWith("/languages") -> json("{}")
                path.contains("/pulls") -> json("[]")
                else -> LoopbackApi.Response(404, "application/json")
            }
        }.use { server ->
            try {
                base = server.base
                compose.runOnUiThread {
                    I18n.select(AppLanguage.Chinese)
                    Net.apiProxy = base
                    nav.push(Screen.Repo("kit", "sample"))
                }
                compose.setContent {
                    CompositionLocalProvider(LocalNav provides nav, LocalEntry provides nav.top) {
                        MobileGhTheme { RepoScreen("kit", "sample") }
                    }
                }
                compose.waitUntil(12_000) { compose.onAllNodesWithText("Repository card preview").fetchSemanticsNodes().isNotEmpty() }
                verify(base)
            } finally {
                compose.runOnUiThread {
                    nav.dispose()
                    Net.apiProxy = old
                    I18n.select(language)
                }
            }
        }
    }

    private fun save(image: Bitmap, name: String) {
        File(ctx.cacheDir, "card-$name.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun repositoryAndBothCardThemesReuseTheLoadedAvatar() {
        val bytes = ByteArrayOutputStream().apply {
            Bitmap.createBitmap(128, 128, Bitmap.Config.ARGB_8888).also {
                it.eraseColor(Color.BLUE)
                it.compress(Bitmap.CompressFormat.PNG, 100, this)
                it.recycle()
            }
        }.toByteArray()
        showRepo(bytes) { base ->
            compose.waitUntil(8_000) { Images.cached("$base/owner.png", 256) != null }
            val loaded = checkNotNull(Images.cached("$base/owner.png", 256)).asAndroidBitmap()
            for (dark in listOf(false, true)) {
                val bitmap = ShareCardRenderer.renderRepoCard(ctx, fixture, dark, loaded)
                assertEquals(1080, bitmap.width)
                assertEquals(Color.BLUE, bitmap.getPixel(147, 147))
            }
        }
    }
}
