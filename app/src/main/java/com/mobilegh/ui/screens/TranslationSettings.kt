package com.mobilegh.ui.screens

import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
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
import com.mobilegh.ui.components.LocalTranslationCache
import com.mobilegh.ui.components.MenuGroup
import com.mobilegh.ui.components.MenuRow
import com.mobilegh.ui.components.Oc
import com.mobilegh.ui.components.Page
import com.mobilegh.ui.components.SectionTitle
import com.mobilegh.ui.components.Segmented
import com.mobilegh.ui.components.SwitchRow
import com.mobilegh.ui.components.rememberCtx
import com.mobilegh.ui.components.toast
import com.mobilegh.ui.components.verticalScrollWithBar
import com.mobilegh.ui.theme.Gh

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
                TranslationProviderKind.CustomAi -> if (TranslationEngine.activeChannel != null) {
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
                        if (kind == TranslationProviderKind.CustomAi && TranslationEngine.activeChannel == null) {
                            showAiConfig = true
                        } else {
                            TranslationEngine.selectProvider(kind)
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
            value = TranslationEngine.activeChannel?.name ?: tr("未配置"),
        ) { showAiConfig = true }
    }

    SectionTitle(tr("缓存"))
    MenuGroup {
        MenuRow(R.drawable.oc_trash, tr("清空翻译缓存"), g.fgMuted) {
            cache?.clear()
            TranslationEngine.invalidateCaches()
            ctx.toast(tr("已清空翻译缓存"))
        }
    }

    if (showAiConfig) {
        AiChannelManager(onDismiss = { showAiConfig = false })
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
