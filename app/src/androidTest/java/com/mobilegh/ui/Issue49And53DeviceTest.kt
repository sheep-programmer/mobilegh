package com.mobilegh.ui

import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.mobilegh.data.Invitation
import com.mobilegh.data.LocalNotifications
import com.mobilegh.data.Net
import com.mobilegh.data.Notification
import com.mobilegh.data.NotificationStore
import com.mobilegh.data.OrgMembership
import com.mobilegh.data.Repo
import com.mobilegh.data.Session
import com.mobilegh.data.Subject
import com.mobilegh.data.User
import com.mobilegh.i18n.AppLanguage
import com.mobilegh.i18n.I18n
import com.mobilegh.nav.Loader
import com.mobilegh.nav.LocalEntry
import com.mobilegh.nav.LocalNav
import com.mobilegh.nav.Navigator
import com.mobilegh.nav.Pager
import com.mobilegh.nav.Screen
import com.mobilegh.ui.components.NATIVE_DOCUMENTS_UI_PACKAGES
import com.mobilegh.ui.components.NativeOpenDocumentTreeContract
import com.mobilegh.ui.components.NativeOpenMultipleDocumentsContract
import com.mobilegh.ui.screens.DiscussionDetailScreen
import com.mobilegh.ui.screens.FilesScreen
import com.mobilegh.ui.screens.IssueDetailScreen
import com.mobilegh.ui.screens.NotificationsScreen
import com.mobilegh.ui.screens.SettingsScreen
import com.mobilegh.ui.theme.MobileGhTheme
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class Issue49And53DeviceTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val nav = Navigator()
    private val oldProxy = Net.apiProxy
    private val oldLanguage = I18n.choice
    private val oldClipPrompt = Session.clipboardLinkPrompt
    private val oldClipRepeat = Session.clipboardRepeatPrompt
    private val oldPreferNativePicker = Session.preferNativeFilePicker
    private val fixtureLogin = "mobilegh-issue49-53-fixture"
    private var previousAccount: String? = null

    @Before fun setup() = compose.runOnUiThread {
        previousAccount = Session.login
        I18n.select(AppLanguage.Chinese)
        Session.chooseClipboardLinkPrompt(true)
        Session.chooseClipboardRepeatPrompt(false)
        Session.choosePreferNativeFilePicker(true)
    }

    @After fun restore() = compose.runOnUiThread {
        nav.dispose()
        Net.apiProxy = oldProxy
        if (Session.login == fixtureLogin) {
            Session.signOut()
            previousAccount?.let(Session::switchTo)
        }
        I18n.select(oldLanguage)
        Session.chooseClipboardLinkPrompt(oldClipPrompt)
        Session.chooseClipboardRepeatPrompt(oldClipRepeat)
        Session.choosePreferNativeFilePicker(oldPreferNativePicker)
    }

    private fun mount(server: LoopbackApi?, screen: Screen?, content: @Composable () -> Unit) {
        compose.runOnUiThread {
            if (server != null) Net.apiProxy = server.base
            if (screen != null) nav.push(screen)
        }
        val entry = nav.top
        compose.setContent {
            CompositionLocalProvider(LocalNav provides nav, LocalEntry provides entry) {
                MobileGhTheme { content() }
            }
        }
    }

    private fun clipboardText(): String? {
        var result: String? = null
        compose.runOnUiThread {
            val cm = compose.activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            result = cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(compose.activity)?.toString()
        }
        return result
    }

    private fun snap(name: String) {
        if (InstrumentationRegistry.getArguments().getString("captureScreenshots") != "true") return
        compose.waitForIdle()
        Thread.sleep(350)
        val bmp = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot() ?: return
        val extra = InstrumentationRegistry.getArguments().getString("additionalTestOutputDir")
        val dir = (extra?.let { File(it) } ?: File(compose.activity.getExternalFilesDir(null), "issue_screenshots")).apply { mkdirs() }
        File(dir, name).outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun clipboardSettingsToggleAndPersist() {
        mount(null, null) { SettingsScreen() }
        compose.onNodeWithText("安全与隐私").performScrollTo().performClick()
        compose.onNodeWithText("剪贴板链接提示").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("重复提示相同链接").performScrollTo().assertIsDisplayed()
        snap("01-settings-clipboard.png")

        compose.onNodeWithText("重复提示相同链接").performClick()
        compose.runOnIdle { assertTrue(Session.clipboardRepeatPrompt) }

        compose.onNodeWithText("剪贴板链接提示").performClick()
        compose.runOnIdle { assertFalse(Session.clipboardLinkPrompt) }
        compose.onNodeWithText("重复提示相同链接").assertDoesNotExist()
    }

    @Test fun nativeFilePickerSettingTargetsDocumentsUiAndCanBeToggled() {
        mount(null, null) { SettingsScreen() }
        compose.onNodeWithText("存储与诊断").performScrollTo().performClick()
        compose.onNodeWithText("优先使用安卓原生文件选择器").performScrollTo().assertIsDisplayed()
        snap("02-settings-native-picker.png")

        compose.runOnUiThread {
            val multiIntent = NativeOpenMultipleDocumentsContract().createIntent(compose.activity, arrayOf("image/*", "video/*"))
            assertTrue("Expected native DocumentsUI package, got ${multiIntent.`package`}", multiIntent.`package` in NATIVE_DOCUMENTS_UI_PACKAGES)
            assertTrue(multiIntent.getBooleanExtra(android.content.Intent.EXTRA_ALLOW_MULTIPLE, false))
            val treeIntent = NativeOpenDocumentTreeContract().createIntent(compose.activity, null)
            assertTrue("Expected native DocumentsUI package for tree, got ${treeIntent.`package`}", treeIntent.`package` in NATIVE_DOCUMENTS_UI_PACKAGES)
            assertTrue(androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia.isPhotoPickerAvailable(compose.activity))
        }

        compose.onNodeWithText("优先使用安卓原生文件选择器").performClick()
        compose.runOnIdle { assertFalse(Session.preferNativeFilePicker) }

        compose.runOnUiThread {
            val defaultIntent = NativeOpenMultipleDocumentsContract().createIntent(compose.activity, arrayOf("image/*", "video/*"))
            assertEquals(null, defaultIntent.`package`)
        }
    }

    @Test fun copyNumberCopiesHashReferenceOnIssueDetail() {
        val issueJson = """{
            "number":52,"title":"Adjust video player","state":"open","body":"body","body_html":"<p>body</p>",
            "html_url":"https://github.com/octo/app/issues/52","user":{"login":"alice"},
            "created_at":"2027-01-02T05:00:00Z","updated_at":"2027-01-02T05:00:00Z"
        }"""
        val repoJson = """{"name":"app","owner":{"login":"octo"},"default_branch":"main","permissions":{"push":true}}"""
        LoopbackApi { _, path, _ ->
            when (path.substringBefore('?')) {
                "/repos/octo/app" -> 200 to repoJson
                "/repos/octo/app/issues/52" -> 200 to issueJson
                "/repos/octo/app/issues/52/timeline" -> 200 to "[]"
                else -> 404 to "{}"
            }
        }.use { server ->
            mount(server, Screen.IssueDetail("octo", "app", 52, false)) {
                IssueDetailScreen("octo", "app", 52, false)
            }
            compose.waitUntil(8000) { compose.onNodeWithText("Adjust video player").isDisplayed() }
            val moreNodes = compose.onAllNodesWithContentDescription("更多").fetchSemanticsNodes()
            val topIndex = moreNodes.indices.minBy { moreNodes[it].boundsInRoot.top }
            compose.onAllNodesWithContentDescription("更多")[topIndex].performClick()
            compose.onNodeWithText("复制编号").assertIsDisplayed()
            snap("07-issue-copy-number.png")
            compose.onNodeWithText("复制编号").performClick()
            compose.runOnIdle { assertEquals("#52", clipboardText()) }
        }
    }

    @Test fun copyNumberCopiesHashReferenceOnDiscussionDetail() {
        compose.runOnUiThread { Session.signIn("fixture-token", User(login = fixtureLogin)) }
        val discussionGraphQl = """{
            "data":{"repository":{"id":"repo","hasDiscussionsEnabled":true,"viewerPermission":"WRITE","isArchived":false,"discussion":{
                "id":"D_1","number":18,"title":"Ideas","body":"hello","bodyHTML":"<p>hello</p>",
                "url":"https://github.com/octo/app/discussions/18","createdAt":"2027-01-02T05:00:00Z",
                "updatedAt":"2027-01-02T05:00:00Z","closed":false,"locked":false,"isAnswered":false,
                "upvoteCount":0,"viewerHasUpvoted":false,"viewerSubscription":"UNSUBSCRIBED",
                "viewerCanSubscribe":true,"viewerCanUpdate":false,"viewerCanDelete":false,"viewerCanClose":false,"viewerCanReopen":false,
                "author":{"login":"alice","avatarUrl":""},
                "category":{"id":"C_1","name":"General","emoji":"","isAnswerable":false},
                "comments":{"totalCount":0,"nodes":[],"pageInfo":{"hasNextPage":false,"endCursor":null}},
                "reactionGroups":[]
            }}}
        }"""
        LoopbackApi { _, path, _ ->
            when (path.substringBefore('?')) {
                "/graphql" -> 200 to discussionGraphQl
                else -> 404 to "{}"
            }
        }.use { server ->
            mount(server, Screen.DiscussionDetail("octo", "app", 18)) {
                DiscussionDetailScreen("octo", "app", 18)
            }
            compose.waitUntil(8000) { compose.onNodeWithText("Ideas").isDisplayed() }
            val moreNodes = compose.onAllNodesWithContentDescription("更多").fetchSemanticsNodes()
            val topIndex = moreNodes.indices.minBy { moreNodes[it].boundsInRoot.top }
            compose.onAllNodesWithContentDescription("更多")[topIndex].performClick()
            compose.onNodeWithText("复制编号").assertIsDisplayed()
            snap("08-discussion-copy-number.png")
            compose.onNodeWithText("复制编号").performClick()
            compose.runOnIdle { assertEquals("#18", clipboardText()) }
        }
    }

    @Test fun rootDirectoryMenuHidesDeleteAndLongPressDeletesFolder() {
        val headSha = "1".repeat(40)
        val rootTree = "2".repeat(40)
        val dirTree = "3".repeat(40)
        val readmeSha = "4".repeat(40)
        val newRootTree = "5".repeat(40)
        val newCommit = "6".repeat(40)
        var deletedRefUpdated = false

        LoopbackApi { method, path, _ ->
            when {
                path.substringBefore('?') == "/repos/octo/app" -> 200 to """{"name":"app","owner":{"login":"octo"},"default_branch":"main","permissions":{"push":true}}"""
                path.substringBefore('?') == "/repos/octo/app/branches/main" -> 200 to """{"name":"main","protected":false,"commit":{"sha":"$headSha"}}"""
                path.substringBefore('?') == "/repos/octo/app/contents/" -> 200 to """[
                    {"name":".github","path":".github","type":"dir","sha":"$dirTree"},
                    {"name":"README.md","path":"README.md","type":"file","size":120,"sha":"$readmeSha"}
                ]"""
                path.substringBefore('?') == "/repos/octo/app/commits" -> 200 to """[{"sha":"$headSha","commit":{"message":"init"}}]"""
                path == "/repos/octo/app/git/ref/heads/main" -> 200 to """{"ref":"refs/heads/main","object":{"sha":"$headSha","type":"commit"}}"""
                path == "/repos/octo/app/commits/$headSha" -> 200 to """{"sha":"$headSha","commit":{"tree":{"sha":"$rootTree"}}}"""
                path == "/repos/octo/app/git/trees/$rootTree" -> 200 to """{"sha":"$rootTree","truncated":false,"tree":[
                    {"path":".github","mode":"040000","type":"tree","sha":"$dirTree"},
                    {"path":"README.md","mode":"100644","type":"blob","sha":"$readmeSha"}
                ]}"""
                method == "POST" && path == "/repos/octo/app/git/trees" -> 200 to """{"sha":"$newRootTree"}"""
                method == "POST" && path == "/repos/octo/app/git/commits" -> 200 to """{"sha":"$newCommit","tree":{"sha":"$newRootTree"},"parents":[{"sha":"$headSha"}]}"""
                method == "PATCH" && path == "/repos/octo/app/git/refs/heads/main" -> {
                    deletedRefUpdated = true
                    200 to """{"ref":"refs/heads/main","object":{"sha":"$newCommit","type":"commit"}}"""
                }
                else -> 404 to "{}"
            }
        }.use { server ->
            mount(server, Screen.Files("octo", "app", "", "main")) {
                FilesScreen("octo", "app", "", "main")
            }
            compose.waitUntil(8000) { compose.onNodeWithText(".github").isDisplayed() }
            compose.onNodeWithContentDescription("更多").performClick()
            compose.onNodeWithText("新建文件").assertIsDisplayed()
            compose.onNodeWithText("删除当前文件夹").assertDoesNotExist()
            compose.onNodeWithText("刷新").performClick()

            compose.onNodeWithText(".github").performTouchInput { longClick() }
            compose.waitUntil(5000) { compose.onNodeWithText("文件详情").isDisplayed() }
            compose.onNodeWithText("删除文件夹").assertIsDisplayed()
            snap("04-longpress-folder-details.png")
            compose.onNodeWithText("删除文件夹").performClick()
            compose.waitUntil(5000) { compose.onNodeWithText("删除并提交").isDisplayed() }
            snap("05-delete-folder-dialog.png")
            compose.onNodeWithText("删除并提交").performClick()
            compose.waitUntil(5000) { deletedRefUpdated }
            assertTrue(deletedRefUpdated)
        }
    }

    @Test fun subDirectoryMenuShowsDeleteAndLongPressShowsDeleteFile() {
        val headSha = "1".repeat(40)
        val readmeSha = "4".repeat(40)
        LoopbackApi { _, path, _ ->
            when (path.substringBefore('?')) {
                "/repos/octo/app" -> 200 to """{"name":"app","owner":{"login":"octo"},"default_branch":"main","permissions":{"push":true}}"""
                "/repos/octo/app/branches/main" -> 200 to """{"name":"main","protected":false,"commit":{"sha":"$headSha"}}"""
                "/repos/octo/app/contents/docs" -> 200 to """[
                    {"name":"guide.md","path":"docs/guide.md","type":"file","size":40,"sha":"$readmeSha"}
                ]"""
                "/repos/octo/app/commits" -> 200 to """[{"sha":"$headSha","commit":{"message":"init"}}]"""
                else -> 404 to "{}"
            }
        }.use { server ->
            mount(server, Screen.Files("octo", "app", "docs", "main")) {
                FilesScreen("octo", "app", "docs", "main")
            }
            compose.waitUntil(8000) { compose.onNodeWithText("guide.md").isDisplayed() }
            compose.onNodeWithContentDescription("更多").performClick()
            compose.onNodeWithText("删除当前文件夹").assertIsDisplayed()
            snap("03-folder-menu-delete.png")
            compose.onNodeWithText("删除当前文件夹").performClick()
            compose.waitUntil(5000) { compose.onNodeWithText("删除文件夹").isDisplayed() }
            compose.onNodeWithText("取消").performClick()

            compose.onNodeWithText("guide.md").performTouchInput { longClick() }
            compose.waitUntil(5000) { compose.onNodeWithText("文件详情").isDisplayed() }
            compose.onNodeWithText("删除文件").assertIsDisplayed()
            snap("06-longpress-file-details.png")
        }
    }

    @Test fun unreadTabShowsNoUnreadEmptyStateAndZeroBadgeWhenAllServerRowsLocallyRead() {
        val readItem = Notification(
            id = "rest-51",
            unread = true,
            subject = Subject(type = "Issue", title = "Already read", url = "https://api.github.com/repos/octo/app/issues/51"),
            repository = Repo(fullName = "octo/app"),
        )
        val entry = nav.top
        val previousStore = NotificationStore.storage
        val previousBadge = Badges.unread
        val isolated = NotificationStore.Storage(null)
        isolated.cache[""] = LocalNotifications(read = listOf(readItem.id))
        try {
            NotificationStore.storage = isolated
            Badges.unread = 1
            entry.bag.remove("notif:state")
            entry.bag["notif:0"] = Pager<Notification>(entry.scope).apply {
                restoreFrom(listOf(readItem), pages = 1, ended = true)
            }
            entry.bag["rinv"] = Loader<List<Invitation>>(entry.scope) { emptyList() }.apply { accept(emptyList()) }
            entry.bag["oinv"] = Loader<List<OrgMembership>>(entry.scope) { emptyList() }.apply { accept(emptyList()) }
            compose.setContent {
                CompositionLocalProvider(LocalNav provides nav, LocalEntry provides entry) {
                    MobileGhTheme { NotificationsScreen() }
                }
            }
            compose.waitUntil(5000) { compose.onNodeWithText("没有未读通知").isDisplayed() }
            compose.runOnIdle { assertEquals(0, Badges.unread) }
            snap("09-notifications-no-false-unread.png")
        } finally {
            NotificationStore.storage = previousStore
            Badges.unread = previousBadge
        }
    }
}
