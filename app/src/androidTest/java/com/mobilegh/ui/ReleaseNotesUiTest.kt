package com.mobilegh.ui

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.mobilegh.data.Net
import com.mobilegh.data.Update
import com.mobilegh.nav.LocalEntry
import com.mobilegh.nav.LocalNav
import com.mobilegh.nav.Navigator
import com.mobilegh.nav.Pager
import com.mobilegh.nav.Screen
import com.mobilegh.ui.screens.ReleasesScreen
import com.mobilegh.ui.screens.UpdateDialog
import com.mobilegh.ui.theme.MobileGhTheme
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ReleaseNotesUiTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private var server: LoopbackApi? = null
    private var previousProxy: String? = null
    private var nav: Navigator? = null

    @After fun tearDown() {
        compose.runOnUiThread {
            nav?.dispose()
            previousProxy?.let { Net.apiProxy = it }
        }
        server?.close()
    }

    @Test fun longUpdateNotesScrollThroughTheLastLineWithActionsVisible() {
        val end = "End of the update announcement"
        val notes = (1..65).joinToString("\n") { "Change $it: regression fixes and layout improvements." } + "\n$end"
        val available = AtomicBoolean(true)
        serve { path ->
            if (!available.get() || path != "/repos/sheep-programmer/mobilegh/releases/latest") 404 to "{}"
            else 200 to releaseBody(notes)
        }
        val fullText = compose.onNodeWithText(end, substring = true, useUnmergedTree = true)
        try {
            compose.waitUntil(15_000) { !Update.checking }
            assertEquals(notes, runBlocking { Update.check() }?.notes)
            show(Screen.Root) { UpdateDialog(onDismiss = {}, onSkip = {}) }
            compose.waitUntil(8_000) { fullText.isDisplayed() }
            val layouts = mutableListOf<TextLayoutResult>()
            fullText.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
            assertTrue(layouts.single().getLineForOffset(notes.length - 1) >= 65)
            assertTrue(!layouts.single().hasVisualOverflow)

            val scroller = compose.onNode(hasScrollAction())
            val axis = scroller.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange]
            assertTrue(axis.maxValue() > 0)
            repeat(5) {
                if (axis.value() < axis.maxValue() - 1) scroller.performTouchInput { swipeUp() }
            }
            compose.waitUntil(5_000) { axis.value() >= axis.maxValue() - 1 }
            compose.onNodeWithText("下载更新").assertIsDisplayed()
            compose.onNodeWithText("稍后").assertIsDisplayed()
            compose.onNodeWithText("跳过此版本").assertIsDisplayed()
        } finally {
            available.set(false)
            runBlocking { Update.check() }
        }
    }

    @Test fun releaseWithoutRenderedHtmlStillShowsItsFullMarkdown() {
        val end = "End of the release description"
        val notes = "# Changelog\n\nFirst section.\n\n$end"
        serveRelease(releaseBody(notes))
        showReleases()
        val expand = compose.onNodeWithText("展开说明")
        compose.waitUntil(8_000) { expand.isDisplayed() }
        expand.performClick()
        val fullText = compose.onNodeWithText(notes, useUnmergedTree = true)
        compose.waitUntil(5_000) { fullText.isDisplayed() }
        compose.onNodeWithText("收起").performScrollTo().assertIsDisplayed()
    }

    @Test fun onlyReleaseOpenedByTagEndsAfterItsAssets() {
        val tag = "v1.0.0"
        val release = releaseBody("首次发布，支持离线阅读和书签。", listOf("notes-1.0.0.apk"), id = 1)
        serveRelease(release, tag)
        showReleases(tag)
        waitForReleaseList()
        compose.waitUntil(8_000) { compose.onNodeWithText("收起").isDisplayed() }
        compose.onAllNodesWithText("Notes 1.0").assertCountEquals(1)
        compose.onNodeWithText("源代码 (tar.gz)").performScrollTo().assertIsDisplayed()
        screenshot("single")
        assertNoEmptyReleaseState()
    }

    @Test fun latestReleaseIsContentEvenIfTheListReturnsNoRows() {
        val release = releaseBody("Release notes", emptyList())
        val allowLatest = CountDownLatch(1)
        serve { path ->
            when (path.substringBefore('?')) {
                "/repos/fixture/notes" -> 200 to "{}"
                "/repos/fixture/notes/releases" -> 200 to "[]"
                "/repos/fixture/notes/releases/latest" -> {
                    check(allowLatest.await(20, TimeUnit.SECONDS))
                    200 to release
                }
                else -> 404 to "{}"
            }
        }
        try {
            showReleases(tag = "latest")
            waitForReleaseList()
            assertNoEmptyReleaseState()
        } finally {
            allowLatest.countDown()
        }
        compose.waitUntil(8_000) { compose.onNodeWithText("收起").isDisplayed() }
        compose.onNodeWithText("源代码 (zip)").assertIsDisplayed()
        assertNoEmptyReleaseState()
    }

    @Test fun emptyRepositoryOffersRefreshUntilTheFirstReleaseAppears() {
        val published = AtomicBoolean(false)
        val release = releaseBody("", id = 1)
        serve { path ->
            when (path.substringBefore('?')) {
                "/repos/fixture/notes" -> 200 to "{}"
                "/repos/fixture/notes/releases" -> 200 to if (published.get()) "[$release]" else "[]"
                "/repos/fixture/notes/releases/latest" -> if (published.get()) 200 to release else 404 to "{}"
                else -> 404 to "{}"
            }
        }
        showReleases()
        compose.waitUntil(8_000) { compose.onNodeWithText("还没有发布版本").isDisplayed() }
        screenshot("empty")
        published.set(true)
        compose.onNodeWithText("刷新").performClick()
        compose.waitUntil(8_000) { compose.onNodeWithText("Notes 1.0").isDisplayed() }
        assertNoEmptyReleaseState()
    }

    @Test fun releaseByIdKeepsOtherReleasesAndRetriesTheNextPage() {
        val firstPage = (11 downTo 2).joinToString(prefix = "[", postfix = "]") { releaseBody("", emptyList(), it) }
        val failOnce = AtomicBoolean(true)
        serve { path ->
            when (path.substringBefore('?')) {
                "/repos/fixture/notes" -> 200 to "{}"
                "/repos/fixture/notes/releases/latest" -> 200 to releaseBody("", emptyList(), 11)
                "/repos/fixture/notes/releases/8" -> 200 to releaseBody("Selected release", emptyList(), 8)
                "/repos/fixture/notes/releases" -> when {
                    path.endsWith("&page=1") -> 200 to firstPage
                    path.endsWith("&page=2") && failOnce.getAndSet(false) -> 400 to "{}"
                    path.endsWith("&page=2") -> 200 to "[${releaseBody("", emptyList(), 1)}]"
                    else -> 404 to "{}"
                }
                else -> 404 to "{}"
            }
        }
        showReleases(releaseId = 8)
        compose.waitUntil(8_000) { compose.onNodeWithText("收起").isDisplayed() && compose.onNodeWithText("Notes 11.0").isDisplayed() }
        val list = compose.onNode(hasScrollToIndexAction())
        list.performScrollToIndex(10)
        val retry = compose.onNodeWithText("加载失败，点击重试")
        compose.waitUntil(8_000) { retry.isDisplayed() }
        retry.performClick()
        waitForReleaseList()
        list.performScrollToNode(hasText("Notes 1.0"))
        compose.onNodeWithText("Notes 1.0").assertIsDisplayed()
        assertNoEmptyReleaseState()
    }

    private fun waitForReleaseList() {
        compose.waitUntil(8_000) { compose.runOnIdle { (nav?.top?.bag?.get("releases") as? Pager<*>)?.end == true } }
    }

    private fun assertNoEmptyReleaseState() {
        compose.onNodeWithText("没有匹配的内容").assertDoesNotExist()
        compose.onNodeWithText("还没有发布版本").assertDoesNotExist()
        compose.onNodeWithText("刷新").assertDoesNotExist()
    }

    private fun screenshot(name: String) {
        if (InstrumentationRegistry.getArguments().getString("screenshots") != "true") return
        val image = compose.onRoot().captureToImage().asAndroidBitmap()
        File(compose.activity.cacheDir, "release-$name.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun narrowAssetRowKeepsSuffixAndPlacesDownloadCountBelowFilename() {
        val filename = "MobileGH-特别长的发布构建名称-with-an-extremely-long-build-identifier-linux-arm64.tar.gz"
        serveRelease(releaseBody("", listOf(filename)))
        show(Screen.Releases("fixture", "notes")) {
            Box(Modifier.width(280.dp)) { ReleasesScreen("fixture", "notes") }
        }
        val fullName = compose.onNodeWithText(filename, useUnmergedTree = true)
        compose.waitUntil(8_000) { fullName.isDisplayed() }
        val suffix = compose.onNodeWithText(".tar.gz", useUnmergedTree = true)
        val basename = compose.onNodeWithText(filename.removeSuffix(".tar.gz"), useUnmergedTree = true)
        val count = compose.onNodeWithText("123 次下载", substring = true, useUnmergedTree = true)
        val suffixLayouts = mutableListOf<TextLayoutResult>()
        suffix.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(suffixLayouts) }
        val suffixLayout = suffixLayouts.single()
        assertEquals("The entire suffix must be visible", ".tar.gz".length, suffixLayout.getLineEnd(0, visibleEnd = true))
        val nameLayouts = mutableListOf<TextLayoutResult>()
        basename.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(nameLayouts) }
        val nameLayout = nameLayouts.single()
        assertTrue("Basename must be shortened: ${nameLayout.size}, ${nameLayout.layoutInput.constraints}", nameLayout.isLineEllipsized(0))
        assertTrue(count.fetchSemanticsNode().boundsInRoot.top >= suffix.fetchSemanticsNode().boundsInRoot.bottom)
        compose.onNodeWithText(filename).performClick()
        compose.onNodeWithText("文件信息").assertIsDisplayed()
        compose.onNode(hasText(filename) and hasAnyAncestor(isDialog()), useUnmergedTree = true).assertIsDisplayed()
    }

    @Test fun releaseOpensTheDiscussionForTheSameRepository() {
        val json = releaseBody("").replaceFirst("{", """{"discussion_url":"https://github.com/fixture/notes/discussions/38",""")
        serveRelease(json)
        showReleases()
        compose.waitUntil(8_000) { compose.onNodeWithText("参与版本讨论").isDisplayed() }
        compose.onNodeWithText("参与版本讨论").performClick()
        compose.runOnIdle { assertEquals(Screen.DiscussionDetail("fixture", "notes", 38), nav?.top?.screen) }
    }

    @Test fun platformPickerFiltersArchivesAndInstallersWithoutShowingChecksums() {
        val android = "client-linux-android.APKS"
        val windows = "client-windows11-x64.zip"
        val mac = "client-darwin-arm64.tar.gz"
        val linux = "client-ubuntu22.04-x64.tar.zst"
        val checksum = "$windows.sha256"
        val assets = listOf(android, windows, mac, linux, checksum)
        serveRelease(releaseBody("", assets))
        showReleases()
        compose.waitUntil(8_000) { compose.onNodeWithText(android).isDisplayed() }
        var selected = "全部平台"
        for ((platform, file) in listOf("Android" to android, "Windows" to windows, "macOS" to mac, "Linux" to linux)) {
            compose.onNodeWithText(selected).performClick()
            compose.onNodeWithText(platform).performClick()
            compose.onNodeWithText(file).assertIsDisplayed()
            assets.filterNot { it == file }.forEach { compose.onNodeWithText(it).assertDoesNotExist() }
            selected = platform
        }
        compose.onNodeWithText(selected).performClick()
        compose.onNodeWithText("全部平台").performClick()
        compose.onNodeWithText(checksum).assertIsDisplayed()
    }

    @Test fun searchAndCollapseReturnToTheCollapsedReleaseHeader() {
        val longNotes = (1..55).joinToString("\n\n") { "Release highlight paragraph $it with detailed changelog notes." }
        val rel1 = releaseBody(longNotes, listOf("app-v2.0.0.apk"), id = 200)
        val rel2 = releaseBody("Beta preview build", listOf("app-v1.9.0-beta.apk"), id = 190, prerelease = true)
        val rel3 = releaseBody("Previous stable release", listOf("app-v1.8.0.apk"), id = 180)
        serve { path ->
            when (path.substringBefore('?')) {
                "/repos/fixture/notes" -> 200 to "{}"
                "/repos/fixture/notes/releases" -> 200 to "[$rel1,$rel2,$rel3]"
                "/repos/fixture/notes/releases/latest" -> 200 to rel1
                else -> 404 to "{}"
            }
        }
        showReleases()
        compose.waitUntil(8_000) { compose.onNodeWithText("Notes 200.0").isDisplayed() }

        // 展开长版本说明，滚到底部点「收起」，应回到 Notes 200.0 顶部而不是跳到下方其他版本
        compose.onAllNodesWithText("展开说明").onFirst().performClick()
        compose.waitUntil(5_000) { compose.onNodeWithText("Release highlight paragraph 1 ", substring = true).isDisplayed() }
        compose.onNodeWithText("收起").performScrollTo().performClick()
        compose.waitUntil(5_000) { compose.onNodeWithText("Notes 200.0").isDisplayed() }

        // 顶部搜索框按版本号/说明搜索
        compose.onNodeWithContentDescription("搜索版本").performTextInput("190")
        compose.waitUntil(5_000) {
            compose.onNodeWithText("Notes 190.0").isDisplayed() &&
                compose.onAllNodesWithText("Notes 200.0").fetchSemanticsNodes().isEmpty()
        }
        compose.onNodeWithContentDescription("清除搜索").performClick()
        compose.waitUntil(5_000) { compose.onNodeWithText("Notes 200.0").isDisplayed() }
    }

    private fun showReleases(tag: String? = null, releaseId: Long? = null) {
        show(Screen.Releases("fixture", "notes", tag, releaseId)) {
            ReleasesScreen("fixture", "notes", tag, releaseId)
        }
    }

    private fun serveRelease(release: String, tag: String? = null) = serve { path ->
        when (path.substringBefore('?')) {
            "/repos/fixture/notes" -> 200 to "{}"
            "/repos/fixture/notes/releases" -> 200 to "[$release]"
            "/repos/fixture/notes/releases/latest", tag?.let { "/repos/fixture/notes/releases/tags/$it" } -> 200 to release
            else -> 404 to "{}"
        }
    }

    private fun releaseBody(body: String, assets: List<String> = listOf("mobilegh-universal.apk"), id: Int = 987, prerelease: Boolean = false): String = buildJsonObject {
        put("id", id)
        put("tag_name", "v$id.0.0")
        put("name", "Notes $id.0")
        put("prerelease", prerelease)
        put("published_at", "2026-12-26T08:00:00Z")
        put("body", body)
        put("assets", buildJsonArray {
            for (file in assets) add(buildJsonObject {
                put("name", file)
                put("browser_download_url", "https://example.test/asset")
                put("size", 1000)
                put("download_count", 123)
            })
        })
    }.toString()

    private fun serve(handler: (String) -> Pair<Int, String>) {
        previousProxy = Net.apiProxy
        server = LoopbackApi { _, path, _ -> handler(path) }.also { Net.apiProxy = it.base }
    }

    private fun show(screen: Screen, content: @Composable () -> Unit) {
        val navigator = Navigator()
        nav = navigator
        compose.runOnUiThread { navigator.push(screen) }
        compose.setContent {
            MobileGhTheme { CompositionLocalProvider(LocalNav provides navigator, LocalEntry provides navigator.top) { content() } }
        }
    }
}
