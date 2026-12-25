package com.mobilegh.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mobilegh.R
import com.mobilegh.data.Session
import com.mobilegh.data.TranslationDisplayMode
import com.mobilegh.data.TranslationEngine
import com.mobilegh.data.TranslationProviderKind
import com.mobilegh.i18n.tr
import com.mobilegh.i18n.trf
import com.mobilegh.ui.components.Dropdown
import com.mobilegh.ui.components.GhButton
import com.mobilegh.ui.components.GhDialog
import com.mobilegh.ui.components.GhField
import com.mobilegh.ui.components.InlineError
import com.mobilegh.ui.components.LocalTranslationCache
import com.mobilegh.ui.components.MenuGroup
import com.mobilegh.ui.components.MenuRow
import com.mobilegh.ui.components.Oc
import com.mobilegh.ui.components.Page
import com.mobilegh.ui.components.SectionActionChip
import com.mobilegh.ui.components.SectionTitle
import com.mobilegh.ui.components.Segmented
import com.mobilegh.ui.components.SwitchRow
import com.mobilegh.ui.components.friendlyTranslationError
import com.mobilegh.ui.components.rememberCtx
import com.mobilegh.ui.components.toast
import com.mobilegh.ui.components.verticalScrollWithBar
import com.mobilegh.ui.theme.Gh
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * 原生翻译设置页内容：开箱即用，支持内置必应/Google 自动容灾、自定义 OpenAI 兼容 AI 模型、
 * 悬浮翻译球、顶栏双语按钮、默认目标语言与划词翻译。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TranslationSettingsPageContent(onOpenQuickTranslate: (() -> Unit)? = null) {
    val g = Gh.c
    val ctx = rememberCtx()
    val cache = LocalTranslationCache.current
    var showAiConfig by remember { mutableStateOf(false) }

    SectionTitle(tr("全局翻译"))
    MenuGroup {
        SwitchRow(
            tr("开启全局翻译"),
            tr("开启后首页、列表与仓库内所有页面同步翻译；关闭则全部恢复原文"),
            Session.translateDocuments,
        ) { Session.chooseDocumentTranslation(it) }
        if (onOpenQuickTranslate != null) {
            MenuRow(R.drawable.oc_pencil, tr("快捷翻译文本…"), g.accent) {
                onOpenQuickTranslate()
            }
        }
    }

    SectionTitle(tr("显示样式"))
    Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val modes = listOf(TranslationDisplayMode.Bilingual, TranslationDisplayMode.Translated)
        Segmented(
            listOf(tr("双语对照"), tr("仅显示译文")),
            if (TranslationEngine.defaultDisplayMode == TranslationDisplayMode.Translated) 1 else 0,
            Modifier.fillMaxWidth(),
        ) { idx ->
            TranslationEngine.selectDefaultDisplayMode(modes[idx])
        }
        Text(
            tr("双语对照会在原文下方紧跟译文，方便阅读 README、Issue、PR、Commit 和评论；所有页面实时同步生效。"),
            fontSize = 12.sp,
            lineHeight = 18.sp,
            color = g.fgMuted,
        )
    }

    SectionTitle(tr("目标语言"))
    Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val options = TranslationEngine.targetLanguageOptions
        val currentIdx = options.indexOfFirst { it.code == TranslationEngine.targetLanguage }.coerceAtLeast(0)
        Dropdown(
            TranslationEngine.languageLabel(options[currentIdx].code),
            options.map { TranslationEngine.languageLabel(it.code) },
            { idx -> TranslationEngine.selectTargetLanguage(options[idx].code) },
        )
    }

    SectionTitle(tr("悬浮球与入口"))
    MenuGroup {
        SwitchRow(
            tr("悬浮翻译球"),
            tr("默认关闭；开启后在页面边缘悬浮显示，单击自动开启翻译并展开菜单，长按一键开关，拖动到底部可关闭"),
            TranslationEngine.floatingBallEnabled,
        ) { TranslationEngine.chooseFloatingBallEnabled(it) }
        if (TranslationEngine.floatingBallEnabled && TranslationEngine.floatingBallHiddenForSession) {
            MenuRow(R.drawable.oc_translate, tr("恢复本次隐藏的悬浮翻译球"), g.accent) {
                TranslationEngine.restoreFloatingBallForSession()
            }
        }
        if (TranslationEngine.floatingBallEnabled) {
            SwitchRow(
                tr("空闲时半透明靠边"),
                tr("未开启翻译时自动淡化微收，减少对正文与代码的遮挡"),
                TranslationEngine.floatingBallAutoFade,
            ) { TranslationEngine.chooseFloatingBallAutoFade(it) }
        }
        SwitchRow(
            tr("顶栏翻译按钮"),
            tr("仓库内可一键开关翻译，仓库外直接打开全局翻译设置"),
            TranslationEngine.topBarButtonEnabled,
        ) { TranslationEngine.chooseTopBarButtonEnabled(it) }
        SwitchRow(
            tr("划词翻译"),
            tr("长按选中任意文本后，在菜单中点击「翻译」查看对照"),
            TranslationEngine.selectionEnabled,
        ) { TranslationEngine.chooseSelectionEnabled(it) }
    }

    SectionTitle(tr("翻译引擎"))
    MenuGroup {
        val providers = TranslationProviderKind.entries
        providers.forEach { kind ->
            val selected = TranslationEngine.provider == kind
            val subtitle = when (kind) {
                TranslationProviderKind.Auto -> tr("默认推荐：自动按延迟优选 Google 批量通道与必应直连，超时自动对冲容灾")
                TranslationProviderKind.Bing -> tr("内置必应翻译，直连友好，响应迅速")
                TranslationProviderKind.Google -> tr("内置 Google 翻译，支持百余种语言（受网络代理设置控制）")
                TranslationProviderKind.CustomAi -> if (TranslationEngine.aiModel.isNotBlank()) {
                    trf("当前模型：{0}（点击下方配置接口）", TranslationEngine.aiModel)
                } else {
                    tr("接入 DeepSeek、OpenAI、硅基流动或本地 Ollama 等 OpenAI 兼容接口")
                }
            }
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable {
                        TranslationEngine.selectProvider(kind)
                        if (kind == TranslationProviderKind.CustomAi && !TranslationEngine.aiHasKey &&
                            !TranslationEngine.aiBaseUrl.contains("127.0.0.1") && !TranslationEngine.aiBaseUrl.contains("localhost")) {
                            showAiConfig = true
                        }
                    }
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        TranslationEngine.providerLabel(kind),
                        fontSize = 15.sp,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (selected) g.accent else g.fg,
                    )
                    Text(subtitle, fontSize = 12.sp, lineHeight = 17.sp, color = g.fgMuted)
                }
                if (selected) Oc(R.drawable.oc_check, g.accent, 18.dp)
            }
        }
        MenuRow(
            R.drawable.oc_gear,
            tr("配置自定义 AI 模型"),
            g.accent,
            value = TranslationEngine.aiModel.takeIf { it.isNotBlank() } ?: tr("未配置"),
        ) { showAiConfig = true }
    }

    SectionTitle(tr("缓存"))
    MenuGroup {
        MenuRow(R.drawable.oc_trash, tr("清空本次翻译缓存"), g.fgMuted) {
            cache?.clear()
            TranslationEngine.invalidateCaches()
            ctx.toast(tr("已清空翻译缓存"))
        }
    }

    if (showAiConfig) {
        CustomAiTranslationDialog(onDismiss = { showAiConfig = false })
    }
}

/** 独立全屏翻译设置页：与「设置 → 翻译」共享同一套内容与实时状态，随时修改即时同步。 */
@Composable
fun TranslationSettingsScreen() {
    val quickTranslate = com.mobilegh.ui.components.LocalQuickTranslate.current
    Page(tr("翻译"), showTranslateButton = false) { pad ->
        Column(Modifier.padding(pad).fillMaxSize().verticalScrollWithBar()) {
            TranslationSettingsPageContent(
                onOpenQuickTranslate = quickTranslate?.let { open -> { open("") } },
            )
            Spacer(Modifier.height(32.dp))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CustomAiTranslationDialog(onDismiss: () -> Unit) {
    val g = Gh.c
    val ctx = rememberCtx()
    val scope = rememberCoroutineScope()
    var baseUrl by remember { mutableStateOf(TranslationEngine.aiBaseUrl) }
    var model by remember { mutableStateOf(TranslationEngine.aiModel) }
    var apiKey by remember { mutableStateOf(TranslationEngine.currentAiApiKeyForEdit()) }
    var testing by remember { mutableStateOf(false) }
    var testResult by remember { mutableStateOf<String?>(null) }
    var testError by remember { mutableStateOf<String?>(null) }

    GhDialog(
        tr("自定义 AI 翻译模型"),
        onDismiss = onDismiss,
        confirm = tr("保存"),
        confirmEnabled = baseUrl.isNotBlank() && model.isNotBlank() && !testing,
        onConfirm = {
            try {
                TranslationEngine.normalizeAiEndpoint(baseUrl)
                TranslationEngine.saveAiConfig(baseUrl, model, apiKey)
                TranslationEngine.selectProvider(TranslationProviderKind.CustomAi)
                ctx.toast(tr("已保存并切换至自定义 AI 翻译"))
                onDismiss()
            } catch (error: Exception) {
                testError = friendlyTranslationError(error)
            }
        },
    ) {
        Column(Modifier.verticalScrollWithBar(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                tr("兼容 OpenAI /chat/completions 协议。API Key 使用系统 Keystore (AES-GCM) 加密保存在本机。"),
                fontSize = 12.sp,
                lineHeight = 18.sp,
                color = g.fgMuted,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                TranslationEngine.aiPresets.forEach { preset ->
                    val shape = RoundedCornerShape(50)
                    Box(
                        Modifier
                            .clip(shape)
                            .background(g.canvasSubtle)
                            .border(1.dp, g.borderMuted, shape)
                            .clickable {
                                baseUrl = preset.baseUrl
                                model = preset.model
                                testError = null
                                testResult = null
                            }
                            .padding(horizontal = 10.dp, vertical = 5.dp),
                    ) {
                        Text(preset.name, fontSize = 12.sp, color = g.fg)
                    }
                }
            }
            GhField(
                value = baseUrl,
                onValueChange = { baseUrl = it; testError = null },
                label = tr("API 地址 (Base URL)"),
                placeholder = "https://api.deepseek.com/v1",
                labelAbove = true,
            )
            GhField(
                value = model,
                onValueChange = { model = it; testError = null },
                label = tr("模型名称"),
                placeholder = "deepseek-chat",
                labelAbove = true,
            )
            GhField(
                value = apiKey,
                onValueChange = { apiKey = it; testError = null },
                label = tr("API Key（本地 Ollama 可留空）"),
                visualTransformation = PasswordVisualTransformation(),
                labelAbove = true,
            )
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SectionActionChip(if (testing) tr("测试中…") else tr("测试连接"), enabled = !testing && baseUrl.isNotBlank() && model.isNotBlank()) {
                    testing = true
                    testError = null
                    testResult = null
                    scope.launch {
                        try {
                            val start = System.currentTimeMillis()
                            val out = TranslationEngine.testAiConnection(baseUrl, model, apiKey)
                            val ms = System.currentTimeMillis() - start
                            testResult = trf("连接成功（{0}ms）：{1}", ms, out.text)
                        } catch (cancel: CancellationException) {
                            throw cancel
                        } catch (error: Exception) {
                            testError = friendlyTranslationError(error)
                        } finally {
                            testing = false
                        }
                    }
                }
                if (apiKey.isNotBlank()) {
                    SectionActionChip(tr("清空 Key")) { apiKey = "" }
                }
            }
            if (testing) LinearProgressIndicator(Modifier.fillMaxWidth())
            testResult?.let { msg ->
                Text(msg, fontSize = 12.sp, lineHeight = 18.sp, color = g.success)
            }
            testError?.let { err ->
                InlineError(err)
            }
            Spacer(Modifier.height(2.dp))
        }
    }
}
