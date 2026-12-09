package com.mobilegh.ui

import android.content.Context
import android.content.ContextWrapper
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.mobilegh.data.Api
import com.mobilegh.data.CdnNode
import com.mobilegh.data.Net
import com.mobilegh.data.NodeType
import com.mobilegh.i18n.tr
import com.mobilegh.nav.LocalEntry
import com.mobilegh.nav.LocalNav
import com.mobilegh.nav.Navigator
import com.mobilegh.ui.screens.SettingsScreen
import com.mobilegh.ui.theme.MobileGhTheme
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.builtins.ListSerializer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MirrorCatalogDeviceTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun catalogChangesAppearInSettingsAndRestoreFromDiskAfterFetchFailure() {
        val app = compose.activity.applicationContext
        val preferences = app.getSharedPreferences("mirror_catalog_device_test", Context.MODE_PRIVATE)
        val isolated = object : ContextWrapper(app) {
            override fun getSharedPreferences(name: String, mode: Int) =
                if (name == "net") preferences else super.getSharedPreferences(name, mode)
        }
        val custom = CdnNode("c100", "Local custom mirror", NodeType.Prefix, "https://custom.example/", custom = true)
        preferences.edit().clear().putString("custom", Api.plain.encodeToString(
            ListSerializer(CdnNode.serializer()), listOf(custom),
        )).apply()
        val header = "# MobileGH mirror list v1\n"
        val first = header + """
            moving | Prefix | Original mirror | https://original.example/
            retiring | Prefix | Retiring mirror | https://retiring.example/
        """.trimIndent()
        val revised = header + """
            moving | JsDelivr | Updated mirror | https://updated.example/
            new | Prefix | Added mirror | https://added.example/
        """.trimIndent()
        val source = "https://github.com/example/project/releases/download/v1/app.apk"
        try {
            LoopbackApi { _, path, _ ->
                when (path) {
                    "/first" -> 200 to first
                    "/revised" -> 200 to revised
                    "/renamed" -> 200 to revised.replace("Added mirror | https://added.example/", "Renamed mirror | https://renamed.example/")
                    "/bad" -> 200 to (header + "moving | Prefix | Broken mirror | http://invalid.example/")
                    "/readme" -> 200 to "public fixture text"
                    else -> 503 to "unavailable"
                }
            }.use { server ->
                fun fetch(path: String) = runBlocking { Net.refreshMirrorCatalog(force = true, url = server.base + path) }
                compose.runOnIdle { Net.init(isolated) }
                fetch("/unavailable")
                compose.runOnIdle {
                    assertTrue(Net.nodes.any { it.id == "jsd-mirror" })
                    assertFalse(Net.nodes.any { it.id == "imciel" })
                }
                fetch("/first")
                val navigator = Navigator()
                compose.setContent {
                    MobileGhTheme {
                        CompositionLocalProvider(LocalNav provides navigator, LocalEntry provides navigator.top) {
                            SettingsScreen()
                        }
                    }
                }
                compose.onNodeWithText(tr("网络与加速")).performScrollTo().performClick()
                compose.onNodeWithText("Original mirror").performScrollTo().assertIsDisplayed()
                val oldTarget = compose.runOnIdle {
                    Net.setRawManual("retiring")
                    Net.setDownloadManual("moving")
                    Net.latency["moving"] = 28L
                    Net.lastTest = System.currentTimeMillis()
                    Net.downloadTargets(source).first().also { assertEquals("moving", it.nodeId) }
                }

                fetch("/revised")
                compose.onNodeWithText("Original mirror").assertDoesNotExist()
                compose.onNodeWithText("Updated mirror").performScrollTo().assertIsDisplayed()
                compose.onNodeWithText("Added mirror").performScrollTo().assertIsDisplayed()
                compose.runOnIdle {
                    assertEquals(0, Net.rawMode)
                    assertEquals(0, Net.downloadMode)
                    assertFalse("moving" in Net.latency)
                    assertFalse(Net.isCurrentDownloadTarget(oldTarget, source))
                    val direct = Net.downloadTargets(source).single { it.nodeId == Net.DIRECT.id }
                    assertEquals(source, direct.url)
                    assertTrue(Net.isCurrentDownloadTarget(direct, source))
                }

                val selectedTarget = compose.runOnIdle {
                    Net.setRawManual("new")
                    Net.setDownloadManual("new")
                    Net.downloadTargets(source).first().also { assertEquals("new", it.nodeId) }
                }
                compose.onNodeWithContentDescription("Added mirror").performScrollTo().assertIsOn().performClick()
                val disabled = compose.onNodeWithContentDescription("Added mirror").assertIsOff()
                val customSwitch = compose.onNodeWithContentDescription(custom.name).assertIsOn()
                assertTrue(disabled.getUnclippedBoundsInRoot().top > customSwitch.getUnclippedBoundsInRoot().top)
                compose.runOnIdle {
                    assertEquals(0, Net.rawMode)
                    assertEquals(0, Net.downloadMode)
                    assertFalse(Net.isCurrentDownloadTarget(selectedTarget, source))
                    assertFalse(Net.downloadTargets(source).any { it.nodeId == "new" })
                    assertFalse(Net.imageCandidates("https://raw.githubusercontent.com/example/project/main/img.png")
                        .any { it.first == "new" })
                }

                fetch("/renamed")
                val renamed = compose.onNodeWithContentDescription("Renamed mirror").assertIsOff()
                assertTrue(renamed.getUnclippedBoundsInRoot().top > customSwitch.getUnclippedBoundsInRoot().top)
                fetch("/bad")
                fetch("/unavailable")
                compose.runOnIdle {
                    Net.init(isolated)
                    assertEquals(listOf(Net.DIRECT.id, "moving", "new", custom.id), Net.nodes.map { it.id })
                    assertEquals(0, Net.rawMode)
                    assertEquals(0, Net.downloadMode)
                }
                renamed.performScrollTo().assertIsOff().performClick()
                renamed.assertIsOn()
                compose.runOnIdle {
                    assertTrue(Net.downloadTargets(source).any { it.nodeId == "new" })
                }
                assertEquals("public fixture text", runBlocking { Net.readPublicRawMirror(server.base + "/readme", false) })
                assertEquals(7, server.requests.size)
                assertTrue(server.requestHeaderNames.all { "authorization" !in it && "cookie" !in it })
            }
        } finally {
            compose.runOnIdle {
                Net.init(app)
                preferences.edit().clear().apply()
            }
        }
    }
}
