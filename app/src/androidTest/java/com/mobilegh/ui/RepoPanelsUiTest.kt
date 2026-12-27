package com.mobilegh.ui

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.mobilegh.data.Api
import com.mobilegh.data.Net
import com.mobilegh.i18n.tr
import com.mobilegh.i18n.trf
import com.mobilegh.nav.LocalEntry
import com.mobilegh.nav.LocalNav
import com.mobilegh.nav.Navigator
import com.mobilegh.nav.Screen
import com.mobilegh.ui.screens.BranchRulesScreen
import com.mobilegh.ui.screens.InsightsScreen
import com.mobilegh.ui.screens.SecurityAlertsScreen
import com.mobilegh.ui.theme.MobileGhTheme
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RepoPanelsUiTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private fun withPanel(
        screen: Screen,
        respond: (String) -> Pair<Int, String>,
        check: (LoopbackApi) -> Unit,
    ) {
        val server = LoopbackApi { _, path, _ -> respond(path.substringBefore('?').removePrefix("/repos/fixture/panels")) }
        val previous = Net.apiProxy
        val navigator = Navigator()
        try {
            compose.runOnUiThread {
                Net.apiProxy = server.base
                navigator.push(screen)
            }
            compose.setContent {
                MobileGhTheme {
                    CompositionLocalProvider(LocalNav provides navigator, LocalEntry provides navigator.top) {
                        when (screen) {
                            is Screen.BranchRules -> BranchRulesScreen(screen.owner, screen.name)
                            is Screen.SecurityAlerts -> SecurityAlertsScreen(screen.owner, screen.name)
                            is Screen.Insights -> InsightsScreen(screen.owner, screen.name)
                            else -> error("Unexpected panel")
                        }
                    }
                }
            }
            check(server)
        } finally {
            compose.runOnUiThread {
                navigator.dispose()
                Net.apiProxy = previous
            }
            server.close()
        }
    }

    @Test fun nonAdminReadsRulesetsWithoutRequestingClassicProtection() {
        withPanel(Screen.BranchRules("fixture", "panels"), { path ->
            when (path) {
                "" -> 200 to """{"default_branch":"main","permissions":{"pull":true,"admin":false}}"""
                "/rulesets" -> 200 to """[{"id":12,"name":"Team checks","target":"branch","enforcement":"active"}]"""
                "/rulesets/12" -> 200 to """{"id":12,"name":"Team checks","rules":[{"type":"pull_request"}]}"""
                else -> 404 to "{}"
            }
        }) { server ->
            compose.waitUntil(8_000) { compose.onNodeWithText("Team checks").isDisplayed() }
            compose.onNodeWithText(tr("默认分支保护")).assertDoesNotExist()
            compose.onNodeWithText(tr("重试")).assertDoesNotExist()
            compose.onNodeWithText("Team checks").performClick()
            compose.waitUntil(8_000) { compose.onNodeWithText("pull request").isDisplayed() }
            compose.onNodeWithText(tr("复制链接")).assertIsDisplayed()
            assertTrue(server.requests.none { it.endsWith("/protection") })
        }
    }

    @Test fun protectionNotFoundAndEmptyRulesetsGiveOneEmptyNote() {
        withPanel(Screen.BranchRules("fixture", "panels"), { path ->
            when (path) {
                "" -> 200 to """{"default_branch":"main","permissions":{"admin":true}}"""
                "/rulesets" -> 200 to "[]"
                else -> 404 to """{"message":"Not Found"}"""
            }
        }) { server ->
            compose.waitUntil(8_000) { compose.onNodeWithText(tr("没有可查看的分支规则")).isDisplayed() }
            assertTrue(server.requests.any { it.endsWith("/branches/main/protection") })
            compose.onNodeWithText(tr("默认分支保护")).assertDoesNotExist()
            compose.onNodeWithText(tr("规则集")).assertDoesNotExist()
            compose.onNodeWithText(tr("重试")).assertDoesNotExist()
        }
    }

    @Test fun adminRetriesExpiredTokenWithoutRefetchingRulesets() {
        val attempts = AtomicInteger()
        withPanel(Screen.BranchRules("fixture", "panels"), { path ->
            when (path) {
                "" -> 200 to """{"default_branch":"main","permissions":{"admin":true}}"""
                "/rulesets" -> 200 to "[]"
                "/branches/main/protection" -> if (attempts.incrementAndGet() == 1) {
                    401 to """{"message":"Bad credentials"}"""
                } else {
                    404 to """{"message":"Branch not protected"}"""
                }
                else -> 404 to "{}"
            }
        }) { server ->
            compose.waitUntil(8_000) { compose.onNodeWithText(Api.friendly(401, null)).isDisplayed() }
            compose.onNodeWithText(tr("重试")).performClick()
            compose.waitUntil(8_000) { compose.onNodeWithText(trf("分支 {0} 没有启用经典分支保护", "main")).isDisplayed() }
            assertEquals(1, server.requests.count { it.startsWith("GET /repos/fixture/panels/rulesets?") })
        }
    }

    @Test fun inaccessibleAlertsCollapseIntoOneEmptyNote() {
        withPanel(Screen.SecurityAlerts("fixture", "panels"), { path ->
            if ("dependabot" in path) 403 to "{}" else 404 to "{}"
        }) {
            compose.waitUntil(8_000) { compose.onNodeWithText(tr("没有可查看的安全告警")).isDisplayed() }
            compose.onNodeWithText(tr("依赖漏洞（Dependabot）")).assertDoesNotExist()
            compose.onNodeWithText(tr("代码扫描（Code scanning）")).assertDoesNotExist()
            compose.onNodeWithText(tr("密钥泄露（Secret scanning）")).assertDoesNotExist()
            compose.onNodeWithText(tr("重试")).assertDoesNotExist()
        }
    }

    @Test fun alertsSeparateDisabledFeaturesAndRetryableFailuresFromDeniedAccess() {
        withPanel(Screen.SecurityAlerts("fixture", "panels"), { path ->
            when {
                "dependabot" in path -> 403 to """{"message":"Dependabot alerts are disabled for this repository."}"""
                "code-scanning" in path -> 429 to "{}"
                else -> 404 to "{}"
            }
        }) {
            compose.waitUntil(8_000) {
                compose.onNodeWithText(tr("此仓库未启用该功能")).isDisplayed() &&
                    compose.onNodeWithText(Api.friendly(429, null)).isDisplayed() &&
                    !compose.onNodeWithText(tr("密钥泄露（Secret scanning）")).isDisplayed()
            }
            compose.onNodeWithText(tr("重试")).assertIsDisplayed()
            compose.onNodeWithText(tr("没有可查看的安全告警")).assertDoesNotExist()
        }
    }

    @Test fun trafficDenialsLeavePublicInsightsAndRealFailuresVisible() {
        withPanel(Screen.Insights("fixture", "panels"), { path ->
            when (path) {
                "/languages" -> 200 to "{}"
                "/stats/commit_activity", "/contributors" -> 200 to "[]"
                "/traffic/clones" -> 503 to "{}"
                "/traffic/views" -> 403 to """{"message":"Must have push access to repository"}"""
                else -> 404 to "{}"
            }
        }) {
            compose.waitUntil(8_000) {
                compose.onNodeWithText(Api.friendly(503, null)).isDisplayed() &&
                    !compose.onNodeWithText(tr("访问量（最近 14 天）")).isDisplayed()
            }
            compose.onNodeWithText(tr("语言")).assertIsDisplayed()
            compose.onNodeWithText(tr("克隆（最近 14 天）")).assertIsDisplayed()
            compose.onNodeWithText(tr("重试")).assertIsDisplayed()
            compose.onNodeWithText(tr("来源网站")).assertDoesNotExist()
            compose.onNodeWithText(tr("热门内容")).assertDoesNotExist()
        }
    }
}
