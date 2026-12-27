package com.mobilegh.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mobilegh.R
import com.mobilegh.data.Session
import com.mobilegh.data.TranslationDisplayMode
import com.mobilegh.data.AiReasoningEffort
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
@Composable
internal fun TranslationSettingsPageContent(onOpenQuickTranslate: (() -> Unit)? = null) {
    val g = Gh.c
    val ctx = rememberCtx()
    val cache = LocalTranslationCache.current
    var showAiConfig by remember { mutableStateOf(false) }

    MenuGroup(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
        SwitchRow(
            tr("开启全局翻译"),
            tr("全部页面共用这个开关。关闭后恢复原文。"),
            Session.translateDocuments,
        ) { Session.chooseDocumentTranslation(it) }
        if (onOpenQuickTranslate != null) {
            MenuRow(R.drawable.oc_pencil, tr("翻译文本"), g.accent) {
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
        if (TranslationEngine.defaultDisplayMode == TranslationDisplayMode.Bilingual) {
            Text(
                tr("译文显示在原文下方。"),
                fontSize = 13.sp, lineHeight = 19.sp, color = g.fgMuted,
            )
        }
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

    SectionTitle(tr("翻译快捷方式"))
    MenuGroup {
        SwitchRow(
            tr("悬浮翻译球"),
            tr("轻点打开菜单，长按切换翻译。拖到底部只关闭悬浮球。"),
            TranslationEngine.floatingBallEnabled,
        ) { TranslationEngine.chooseFloatingBallEnabled(it) }
        if (TranslationEngine.floatingBallEnabled && TranslationEngine.floatingBallHiddenForSession) {
            MenuRow(R.drawable.oc_translate, tr("重新显示翻译球"), g.accent) {
                TranslationEngine.restoreFloatingBallForSession()
            }
        }
        if (TranslationEngine.floatingBallEnabled) {
            SwitchRow(
                tr("不用时淡化翻译球"),
                tr("翻译关闭时，悬浮球会变淡并缩到屏幕边缘。"),
                TranslationEngine.floatingBallAutoFade,
            ) { TranslationEngine.chooseFloatingBallAutoFade(it) }
        }
        SwitchRow(
            tr("顶栏翻译按钮"),
            tr("轻点打开翻译菜单，长按可以直接开启或关闭全局翻译。"),
            TranslationEngine.topBarButtonEnabled,
        ) { TranslationEngine.chooseTopBarButtonEnabled(it) }
        SwitchRow(
            tr("划词翻译"),
            tr("选中文字后，在菜单里点「翻译」。"),
            TranslationEngine.selectionEnabled,
        ) { TranslationEngine.chooseSelectionEnabled(it) }
    }

    SectionTitle(tr("翻译引擎"))
    MenuGroup(Modifier.padding(horizontal = 16.dp).selectableGroup()) {
        val providers = TranslationProviderKind.entries
        providers.forEach { kind ->
            val selected = TranslationEngine.provider == kind
            val subtitle = when (kind) {
                TranslationProviderKind.Auto -> tr("优先用响应快的服务，超时后自动切换。")
                TranslationProviderKind.Bing, TranslationProviderKind.Google -> null
                TranslationProviderKind.CustomAi -> if (TranslationEngine.aiModel.isNotBlank()) {
                    trf("当前使用 {0}", TranslationEngine.aiModel)
                } else {
                    tr("可连接兼容 OpenAI 的服务或本机 Ollama。")
                }
            }
            Row(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .selectable(selected = selected, role = Role.RadioButton) {
                        TranslationEngine.selectProvider(kind)
                        if (kind == TranslationProviderKind.CustomAi && !TranslationEngine.aiHasKey &&
                            !TranslationEngine.aiBaseUrl.contains("127.0.0.1") && !TranslationEngine.aiBaseUrl.contains("localhost")) {
                            showAiConfig = true
                        }
                    }
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f).padding(end = 12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(
                        TranslationEngine.providerLabel(kind),
                        fontSize = 15.sp,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (selected) g.accent else g.fg,
                    )
                    if (subtitle != null) Text(subtitle, fontSize = 13.sp, lineHeight = 19.sp, color = g.fgMuted)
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

@Composable
private fun CustomAiTranslationDialog(onDismiss: () -> Unit) {
    val g = Gh.c
    val ctx = rememberCtx()
    val scope = rememberCoroutineScope()
    var baseUrl by remember { mutableStateOf(TranslationEngine.aiBaseUrl) }
    var model by remember { mutableStateOf(TranslationEngine.aiModel) }
    var apiKey by remember { mutableStateOf(TranslationEngine.currentAiApiKeyForEdit()) }
    var streaming by remember { mutableStateOf(TranslationEngine.aiStreaming) }
    var reasoning by remember { mutableStateOf(TranslationEngine.aiReasoning) }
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
                TranslationEngine.saveAiConfig(baseUrl, model, apiKey, streaming, reasoning)
                TranslationEngine.selectProvider(TranslationProviderKind.CustomAi)
                ctx.toast(tr("已切换到自定义模型"))
                onDismiss()
            } catch (error: Exception) {
                testError = friendlyTranslationError(error)
            }
        },
    ) {
        Column(Modifier.verticalScrollWithBar(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                tr("请选择兼容 OpenAI 的服务。翻译内容会发给该服务，API Key 加密保存在本机。"),
                fontSize = 13.sp,
                lineHeight = 18.sp,
                color = g.fgMuted,
            )
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                TranslationEngine.aiPresets.chunked(2).forEach { pair ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        pair.forEach { preset ->
                            val shape = RoundedCornerShape(8.dp)
                            val matches = baseUrl.trim().trimEnd('/') == preset.baseUrl && model.trim() == preset.model
                            Box(
                                Modifier.weight(1f).heightIn(min = 42.dp).clip(shape)
                                    .background(if (matches) g.accentSubtle else g.canvasSubtle)
                                    .border(1.dp, if (matches) g.accent else g.borderMuted, shape)
                                    .clickable(enabled = !testing, role = Role.Button) {
                                        baseUrl = preset.baseUrl
                                        model = preset.model
                                        reasoning = AiReasoningEffort.Default
                                        testError = null
                                        testResult = null
                                    }
                                    .padding(horizontal = 4.dp, vertical = 6.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(preset.name, fontSize = 13.sp, textAlign = TextAlign.Center,
                                    color = if (matches) g.accent else g.fg)
                            }
                        }
                        if (pair.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
            }
            GhField(
                value = baseUrl,
                onValueChange = { baseUrl = it; testError = null; testResult = null },
                enabled = !testing,
                label = tr("API 地址"),
                placeholder = "https://api.deepseek.com/v1",
                labelAbove = true,
            )
            GhField(
                value = model,
                onValueChange = { model = it; testError = null; testResult = null },
                enabled = !testing,
                label = tr("模型名称"),
                placeholder = "deepseek-chat",
                labelAbove = true,
            )
            GhField(
                value = apiKey,
                onValueChange = { apiKey = it; testError = null; testResult = null },
                enabled = !testing,
                label = tr("API Key（本地 Ollama 可留空）"),
                visualTransformation = PasswordVisualTransformation(),
                labelAbove = true,
            )
            SwitchRow(
                tr("流式输出"), tr("翻译选中文字或输入的文本时，逐步显示译文。"), streaming, enabled = !testing,
            ) {
                streaming = it
                testResult = null
                testError = null
            }
            Text(tr("推理强度"), fontSize = 14.sp, color = g.fg)
            Segmented(
                listOf(tr("默认"), tr("关闭"), tr("低")), reasoning.ordinal, Modifier.fillMaxWidth(), enabled = !testing,
            ) {
                reasoning = AiReasoningEffort.entries[it]
                testResult = null
                testError = null
            }
            Text(tr("如果模型不支持推理强度，选「默认」。"), fontSize = 12.sp, color = g.fgMuted)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GhButton(if (testing) tr("测试中…") else tr("测试连接"), modifier = Modifier.weight(1f),
                    enabled = !testing && baseUrl.isNotBlank() && model.isNotBlank()) {
                    testing = true
                    testError = null
                    testResult = null
                    scope.launch {
                        try {
                            val start = System.currentTimeMillis()
                            val out = TranslationEngine.testAiConnection(baseUrl, model, apiKey, streaming, reasoning)
                            val ms = System.currentTimeMillis() - start
                            testResult = trf("连接成功，用时 {0} 毫秒。{1}", ms, out.text)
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
                    SectionActionChip(tr("清空 Key"), enabled = !testing) {
                        apiKey = ""
                        testResult = null
                        testError = null
                    }
                }
            }
            if (testing) LinearProgressIndicator(Modifier.fillMaxWidth())
            testResult?.let { msg ->
                Text(msg, fontSize = 12.sp, lineHeight = 18.sp, color = g.success)
            }
            testError?.let { err ->
                InlineError(err)
            }
        }
    }
}
