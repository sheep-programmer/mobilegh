package com.mobilegh.ui

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import com.mobilegh.data.Net
import com.mobilegh.data.Repo
import com.mobilegh.data.Session
import com.mobilegh.data.StarListAccount
import com.mobilegh.data.StarListCache
import com.mobilegh.data.User
import com.mobilegh.i18n.AppLanguage
import com.mobilegh.i18n.I18n
import com.mobilegh.nav.LocalEntry
import com.mobilegh.nav.LocalNav
import com.mobilegh.nav.Navigator
import com.mobilegh.nav.Screen
import com.mobilegh.ui.screens.RepoScreen
import com.mobilegh.ui.screens.StarPickerState
import com.mobilegh.ui.screens.StarListsScreen
import com.mobilegh.ui.theme.MobileGhTheme
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class StarPickerInteractionDeviceTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val nav = Navigator()
    private val login = "mobilegh-picker-fixture"
    private val oldLogin = Session.login
    private val oldLanguage = I18n.choice
    private val oldProxy = Net.apiProxy
    private val repo = Repo(7284, "compose", "octo/compose", User(login = "octo"))
    private val root = "/repos/octo/compose"
    private val star = "/user/starred/octo/compose"
    private val starred = AtomicBoolean(true)
    private val releaseStar = CountDownLatch(1)
    private val releaseSave = CountDownLatch(1)
    private val releaseCreate = CountDownLatch(1)
    private val failNextSave = AtomicBoolean(false)
    private val joined = AtomicBoolean(false)
    private val viewer = """{"login":"$login"}"""
    private val node = """{"id":"L0","name":"Android","slug":"android","isPrivate":false,"user":$viewer,"items":{"totalCount":3}}"""
    private val other = node.replace("L0", "L1").replace("Android", "开发工具").replace("android", "tools")
    private val picker get() = StarPickerState.forRepo(checkNotNull(StarListAccount.current()), repo)
    private val arrow get() = compose.onNodeWithContentDescription("加入 Star 列表…")
    private val row get() = compose.onNodeWithText("Android")
    private val server = LoopbackApi { method, path, body ->
        when {
            path == root -> 200 to """{"id":7284,"name":"compose","full_name":"octo/compose","stargazers_count":42,"owner":{"login":"octo"},"description":"Jetpack Compose"}"""
            path == "$root/readme" -> 200 to "<h1>Compose</h1><p>Android UI</p>"
            path == "$root/languages" -> 200 to """{"Kotlin":2400}"""
            path == star && method == "GET" -> (if (starred.get()) 204 else 404) to ""
            path == star && method == "PUT" -> {
                check(releaseStar.await(25, TimeUnit.SECONDS))
                starred.set(true)
                204 to ""
            }
            path.startsWith("/user/starred?") ->
                200 to """[{"id":7284,"name":"compose","full_name":"octo/compose","owner":{"login":"octo"}}]"""
            path == "/graphql" && "MobileGHListItems" in body ->
                200 to """{"data":{"viewer":$viewer,"node":{"id":"L0","user":$viewer,"items":{"totalCount":0,"pageInfo":{"hasPreviousPage":false},"nodes":[]}}}}"""
            path == "/graphql" && "MobileGHLists(" in body ->
                200 to """{"data":{"viewer":$viewer,"user":{"lists":{"totalCount":2,"pageInfo":{"hasNextPage":false},"nodes":[$node,$other]}}}}"""
            path == "/graphql" && "MobileGHRepositoryLists" in body -> {
                val ids = if (joined.get()) "$node,$other" else other
                200 to """{"data":{"viewer":$viewer,"repository":{"id":"R1","viewerHasStarred":${starred.get()},"lists":{"nodes":[$ids]}}}}"""
            }
            path == "/graphql" && "MobileGHCreateList" in body -> {
                check(releaseCreate.await(25, TimeUnit.SECONDS))
                val created = node.replace("L0", "L2").replace("Android", "Reading")
                200 to """{"data":{"createUserList":{"list":$created}}}"""
            }
            path == "/graphql" && "MobileGHSetListMemberships" in body -> {
                check(releaseSave.await(25, TimeUnit.SECONDS))
                check("L1" in body)
                if (failNextSave.getAndSet(false)) {
                    200 to """{"errors":[{"message":"Write rejected"}]}"""
                } else {
                    joined.set("L0" in body)
                    val ids = listOf("L0", "L1", "L2").filter { it in body }.joinToString(",") { """{"id":"$it"}""" }
                    200 to """{"data":{"updateUserListsForItem":{"user":$viewer,"item":{"id":"R1"},"lists":[$ids]}}}"""
                }
            }
            path.startsWith("$root/pulls") -> 200 to "[]"
            else -> 404 to "{}"
        }
    }

    @After fun finish() {
        releaseStar.countDown()
        releaseCreate.countDown()
        releaseSave.countDown()
        compose.runOnUiThread {
            nav.dispose()
            if (Session.login == login) {
                Session.signOut()
                oldLogin?.let(Session::switchTo)
            }
            Net.apiProxy = oldProxy
            I18n.select(oldLanguage)
        }
        server.close()
    }

    private fun open(list: Boolean = false) {
        compose.runOnUiThread {
            StarListCache.clearForTest()
            Net.apiProxy = server.base
            I18n.select(AppLanguage.Chinese)
            Session.signIn("loopback-picker-fixture", User(login = login))
            nav.push(if (list) Screen.StarLists(login, "L0") else Screen.Repo("octo", "compose"))
        }
        compose.setContent {
            CompositionLocalProvider(LocalNav provides nav, LocalEntry provides nav.top) {
                MobileGhTheme {
                    when (nav.top.screen) {
                        is Screen.Repo -> RepoScreen("octo", "compose")
                        is Screen.StarLists -> StarListsScreen(login, "L0")
                        else -> Text("仓库列表")
                    }
                }
            }
        }
        if (!list) compose.waitUntil(12_000) { arrow.isDisplayed() && "GET $star" in server.requests }
    }

    private fun capture(name: String) {
        if (InstrumentationRegistry.getArguments().getString("screenshots") != "true") return
        compose.waitForIdle()
        val bitmap = if (name == "star-repo") compose.onRoot().captureToImage().asAndroidBitmap()
        else {
            val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
            var image: Bitmap? = null
            repeat(5) {
                if (image == null) image = automation.takeScreenshot()
                if (image == null) Thread.sleep(500)
            }
            checkNotNull(image)
        }
        File(compose.activity.cacheDir, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun longPressClosesOnSelectionAndArrowCanUndoBeforeAcknowledgement() {
        open()
        val button = compose.onNodeWithText("已 Star 42")
        compose.waitUntil(10_000) { button.isDisplayed() }
        capture("star-repo")
        button.performTouchInput { longClick() }
        compose.waitUntil(10_000) { row.isDisplayed() && picker.confirmed != null }
        compose.onNodeWithText("开发工具").assertIsOn()
        capture("star-lists")
        row.performTouchInput { click() }
        compose.waitUntil(5_000) { server.requestBodies.any { "MobileGHSetListMemberships" in it } }
        row.assertDoesNotExist()
        arrow.assertIsEnabled().performTouchInput { click() }
        compose.waitUntil(5_000) { row.isDisplayed() }
        row.assertIsOn().performClick()
        row.assertDoesNotExist()
        assertFalse(joined.get())
        releaseSave.countDown()
        compose.waitUntil(10_000) { !picker.saving && server.requestBodies.count { "MobileGHSetListMemberships" in it } == 2 }
        assertFalse(joined.get())
        assertEquals(setOf("L1"), picker.applied)
        assertTrue(server.requests.none { it == "PUT $star" || it == "DELETE $star" })
    }

    @Test fun addingFromListDetailReleasesDialogBeforeTheRequestCompletes() {
        open(list = true)
        val add = compose.onNodeWithText("添加仓库")
        compose.waitUntil(12_000) { add.isDisplayed() }
        add.performClick()
        val target = compose.onNodeWithText("octo/compose")
        compose.waitUntil(10_000) { target.isDisplayed() }
        target.performClick()
        compose.onNodeWithText("添加 (1)").performClick()
        compose.onNodeWithText("添加已 Star 的仓库").assertDoesNotExist()
        compose.waitUntil(10_000) { server.requestBodies.any { "MobileGHSetListMemberships" in it } }
        add.performClick()
        compose.waitUntil(10_000) { target.isDisplayed() }
        compose.onNodeWithText("保存中…").assertIsDisplayed()
        compose.onNodeWithText("添加 (0)").assertIsNotEnabled()
        compose.onNodeWithText("取消").performClick()
        compose.runOnIdle { nav.pop() }
        compose.onNodeWithText("仓库列表").assertIsDisplayed()
        releaseSave.countDown()
        compose.waitUntil(10_000) { joined.get() }
        assertEquals(1, server.requestBodies.count { "MobileGHSetListMemberships" in it })
    }

    @Test fun failedQuickAddCanBeRetriedAfterReopening() {
        open()
        failNextSave.set(true)
        releaseSave.countDown()
        arrow.performClick()
        compose.waitUntil(10_000) { row.isDisplayed() && picker.confirmed != null }
        row.performClick()
        row.assertDoesNotExist()
        compose.waitUntil(10_000) { picker.error != null }
        arrow.performClick()
        compose.waitUntil(10_000) { row.isDisplayed() }
        row.assertIsOff()
        compose.onNodeWithText("重试").performClick()
        compose.waitUntil(10_000) { joined.get() && !picker.saving }
        row.assertIsOn()
        compose.onNodeWithText("开发工具").assertIsOn()
        assertNull(picker.error)
        assertEquals(2, server.requestBodies.count { "MobileGHSetListMemberships" in it })
    }

    @Test fun newListIsCreatedAndFilledAfterLeaving() {
        open()
        arrow.performClick()
        compose.waitUntil(10_000) { row.isDisplayed() && picker.confirmed != null }
        compose.onNodeWithContentDescription("新建列表").performClick()
        compose.onAllNodes(hasSetTextAction()).onFirst().performTextInput("Reading")
        compose.onNodeWithText("保存到 GitHub").performClick()
        compose.onNodeWithText("保存到 GitHub").assertDoesNotExist()
        row.assertDoesNotExist()
        compose.waitUntil(8_000) { server.requestBodies.any { "MobileGHCreateList" in it } }
        compose.runOnIdle { nav.pop() }
        compose.onNodeWithText("仓库列表").assertIsDisplayed()
        assertTrue(picker.saving)
        releaseCreate.countDown()
        compose.waitUntil(10_000) {
            assertTrue("List creation must stay pending until membership is confirmed", picker.saving)
            server.requestBodies.any { "MobileGHSetListMemberships" in it }
        }
        assertTrue(picker.checked("L2"))
        assertEquals(setOf("L1"), picker.applied)
        releaseSave.countDown()
        compose.waitUntil(10_000) { !picker.saving }
        assertEquals(setOf("L1", "L2"), picker.applied)
        assertEquals(1, server.requestBodies.count { "MobileGHCreateList" in it })
        assertEquals(1, server.requestBodies.count { "MobileGHSetListMemberships" in it })
    }

    @Test fun pendingStarDoesNotBlockChoosingAListOrLeavingThePage() {
        starred.set(false)
        open()
        compose.onNodeWithText("Star 42").performClick()
        compose.waitUntil(8_000) { "PUT $star" in server.requests }
        arrow.performClick()
        compose.waitUntil(8_000) { row.isDisplayed() }
        row.performClick()
        row.assertDoesNotExist()
        assertTrue(server.requestBodies.none { "MobileGHSetListMemberships" in it })
        compose.runOnIdle { nav.pop() }
        compose.onNodeWithText("仓库列表").assertIsDisplayed()
        releaseStar.countDown()
        compose.waitUntil(10_000) { server.requestBodies.any { "MobileGHSetListMemberships" in it } }
        assertTrue(starred.get())
        releaseSave.countDown()
        compose.waitUntil(10_000) { joined.get() && !picker.saving }
        assertEquals(setOf("L0", "L1"), picker.applied)
        assertEquals(1, server.requests.count { it == "PUT $star" })
    }

    @Test fun longPressNeverStarsWithoutAnExplicitTap() {
        starred.set(false)
        open()
        compose.onNodeWithText("Star 42").performTouchInput { longClick() }
        compose.waitUntil(10_000) { row.isDisplayed() && compose.onNodeWithText("Star").isDisplayed() }
        row.assertIsNotEnabled()
        assertTrue(server.requests.none { it == "PUT $star" || it == "DELETE $star" })
        compose.onNodeWithText("Star").performClick()
        compose.waitUntil(8_000) { "PUT $star" in server.requests }
        row.assertIsEnabled().performClick()
        row.assertDoesNotExist()
        releaseStar.countDown()
        releaseSave.countDown()
        compose.waitUntil(10_000) { joined.get() && !picker.saving }
        assertEquals(1, server.requests.count { it == "PUT $star" })
    }
}
