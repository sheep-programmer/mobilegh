package com.mobilegh.ui

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.mobilegh.data.Net
import com.mobilegh.i18n.tr
import com.mobilegh.i18n.trf
import com.mobilegh.nav.LocalEntry
import com.mobilegh.nav.LocalNav
import com.mobilegh.nav.Navigator
import com.mobilegh.nav.Screen
import com.mobilegh.ui.screens.BranchRulesScreen
import com.mobilegh.ui.theme.MobileGhTheme
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RepoPanelsUiTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun nonAdminCanReadRulesetsAndRetryProtectionSeparately() {
        val attempts = AtomicInteger()
        val server = LoopbackApi { _, path, _ ->
            when (path.substringBefore('?').removePrefix("/repos/fixture/readonly")) {
                "" -> 200 to """{"default_branch":"main","permissions":{"pull":true,"admin":false}}"""
                "/branches/main/protection" -> if (attempts.incrementAndGet() == 1) {
                    403 to """{"message":"Forbidden"}"""
                } else {
                    404 to """{"message":"Branch not protected"}"""
                }
                "/rulesets" -> 200 to """[{"id":12,"name":"Team checks","target":"branch","enforcement":"active"}]"""
                "/rulesets/12" -> 200 to """{"id":12,"name":"Team checks","rules":[{"type":"pull_request"}]}"""
                else -> 404 to "{}"
            }
        }
        val previous = Net.apiProxy
        val navigator = Navigator()
        try {
            compose.runOnUiThread {
                Net.apiProxy = server.base
                navigator.push(Screen.BranchRules("fixture", "readonly"))
            }
            compose.setContent {
                MobileGhTheme {
                    CompositionLocalProvider(LocalNav provides navigator, LocalEntry provides navigator.top) {
                        BranchRulesScreen("fixture", "readonly")
                    }
                }
            }
            compose.waitUntil(8_000) {
                compose.onNodeWithText(tr("GitHub 拒绝访问，请检查账号或令牌权限")).isDisplayed() &&
                    compose.onNodeWithText("Team checks").isDisplayed()
            }
            compose.onNodeWithText(tr("重试")).performClick()
            compose.waitUntil(8_000) { compose.onNodeWithText(trf("分支 {0} 未开启经典保护", "main")).isDisplayed() }
            assertEquals(1, server.requests.count { it.startsWith("GET /repos/fixture/readonly/rulesets?") })
            compose.onNodeWithText("Team checks").performClick()
            compose.waitUntil(8_000) { compose.onNodeWithText("pull request").isDisplayed() }
            compose.onNodeWithText(tr("复制链接")).assertIsDisplayed()
        } finally {
            compose.runOnUiThread {
                navigator.dispose()
                Net.apiProxy = previous
            }
            server.close()
        }
    }
}
