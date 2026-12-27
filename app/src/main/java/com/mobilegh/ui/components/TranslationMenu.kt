package com.mobilegh.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mobilegh.R
import com.mobilegh.data.TranslationDisplayMode
import com.mobilegh.data.TranslationEngine
import com.mobilegh.i18n.tr
import com.mobilegh.i18n.trf
import com.mobilegh.nav.LocalNav
import com.mobilegh.nav.Screen
import com.mobilegh.ui.theme.Gh

/** 顶栏只反映开关状态。翻译结果是否已出现在屏幕里，单独在菜单提示。 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun PageTranslationButton(translation: PageTranslation) {
    val g = Gh.c
    val nav = LocalNav.current
    val haptic = LocalHapticFeedback.current
    val quickTranslate = LocalQuickTranslate.current
    var menuOpen by remember(translation) { mutableStateOf(false) }
    var showTargetPicker by remember(translation) { mutableStateOf(false) }
    val enabled = translation.active
    Box {
        Box(
            Modifier.minimumInteractiveComponentSize().size(40.dp).clip(CircleShape)
                .testTag("translation-topbar-button")
                .semantics { selected = enabled }
                .combinedClickable(
                    role = Role.Button,
                    onClickLabel = tr("打开翻译菜单"),
                    onClick = { menuOpen = true },
                    onLongClickLabel = if (enabled) tr("关闭全局翻译") else tr("开启全局翻译"),
                    onLongClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        translation.toggleQuick()
                    },
                ),
            contentAlignment = Alignment.Center,
        ) {
            Oc(R.drawable.oc_translate, if (enabled) g.accent else g.fgMuted, 20.dp,
                contentDescription = if (enabled) tr("全局翻译已开启") else tr("全局翻译已关闭"))
        }
        if (menuOpen) {
            DropdownMenu(
                expanded = true,
                onDismissRequest = { menuOpen = false },
                modifier = Modifier.width(292.dp).testTag("translation-topbar-menu"),
                shape = RoundedCornerShape(14.dp),
                containerColor = if (g.dark) g.canvasSubtle else g.canvas,
                border = BorderStroke(1.dp, g.border),
                shadowElevation = 4.dp,
            ) {
                Column(Modifier.padding(horizontal = 12.dp)) {
                    TranslationControls(translation, onPickLanguage = {
                        menuOpen = false
                        showTargetPicker = true
                    }, onChoose = { menuOpen = false })
                    HDivider()
                    if (quickTranslate != null) TranslationAction(R.drawable.oc_pencil, tr("翻译文本")) {
                        menuOpen = false
                        quickTranslate("")
                    }
                    val ballVisible = TranslationEngine.floatingBallVisible
                    TranslationAction(
                        R.drawable.oc_translate,
                        when {
                            ballVisible -> tr("关闭悬浮翻译球")
                            TranslationEngine.floatingBallEnabled -> tr("恢复悬浮翻译球")
                            else -> tr("显示悬浮翻译球")
                        },
                    ) {
                        menuOpen = false
                        if (TranslationEngine.floatingBallEnabled && !ballVisible) {
                            TranslationEngine.restoreFloatingBallForSession()
                        } else {
                            TranslationEngine.chooseFloatingBallEnabled(!ballVisible)
                        }
                    }
                    TranslationAction(R.drawable.oc_gear, tr("翻译设置"),
                        detail = TranslationEngine.shortProviderLabel(TranslationEngine.provider)) {
                        menuOpen = false
                        if (nav.top.screen !is Screen.TranslationSettings) nav.push(Screen.TranslationSettings)
                    }
                }
            }
        }
    }
    if (showTargetPicker) TranslationTargetPicker(translation) { showTargetPicker = false }
}

private val quickLanguages = listOf("zh" to "中文", "en" to "EN", "ja" to "日本語", "ko" to "한국어")

/** 两个入口用同一个开关。选项只在开启时出现，切换语言不会意外重新启用翻译。 */
@Composable
internal fun TranslationControls(
    translation: PageTranslation,
    onPickLanguage: () -> Unit,
    onChoose: () -> Unit,
) {
    val g = Gh.c
    val tick = rememberTick()
    val enabled = translation.active
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).testTag("translation-master-switch")
            .toggleable(enabled, role = Role.Switch, onValueChange = { tick(); translation.setEnabled(it) })
            .padding(horizontal = 6.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(tr("全局翻译"), color = g.fg, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, lineHeight = 22.sp)
            val status = when {
                !enabled -> tr("所有页面显示原文")
                translation.displayedMode == TranslationDisplayMode.Off -> tr("当前显示原文")
                else -> tr("已显示译文")
            }
            Text(status, color = g.fgMuted, fontSize = 12.sp, lineHeight = 17.sp)
        }
        Switch(
            checked = enabled, onCheckedChange = null,
            colors = SwitchDefaults.colors(
                checkedTrackColor = g.accent, checkedThumbColor = Color.White,
                uncheckedTrackColor = g.neutralMuted, uncheckedBorderColor = g.border,
            ),
        )
    }
    if (!enabled) return
    HDivider()
    Column(Modifier.padding(vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        val modes = listOf(TranslationDisplayMode.Bilingual, TranslationDisplayMode.Translated)
        Segmented(
            listOf(tr("双语对照"), tr("仅显示译文")),
            modes.indexOf(translation.mode),
            Modifier.fillMaxWidth(),
        ) {
            translation.mode = modes[it]
            onChoose()
        }
        val target = translation.effectiveTarget()
        val targetName = TranslationEngine.languageLabel(target)
        TranslationAction(
            R.drawable.oc_globe, tr("目标语言"),
            detail = if (translation.selectedTargetCode == "auto") trf("{0}（跟随应用）", targetName) else targetName,
            onClick = onPickLanguage,
        )
        FlowRow(
            Modifier.fillMaxWidth().selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            quickLanguages.forEach { (code, label) ->
                val selected = code == target
                Box(
                    Modifier.clip(RoundedCornerShape(8.dp))
                        .background(if (selected) g.accentSubtle else g.canvasSubtle)
                        .selectable(selected, role = Role.RadioButton) {
                            translation.selectTarget(code)
                            onChoose()
                        }
                        .heightIn(min = 38.dp).padding(horizontal = 12.dp, vertical = 5.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(label, color = if (selected) g.accent else g.fg, fontSize = 13.sp,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal)
                }
            }
        }
    }
}

@Composable
internal fun TranslationTargetPicker(translation: PageTranslation, onDismiss: () -> Unit) {
    GhDialog(tr("选择目标语言"), onDismiss = onDismiss) {
        Column(Modifier.verticalScrollWithBar().selectableGroup()) {
            TranslationEngine.targetLanguageOptions.forEach { option ->
                val name = TranslationEngine.languageLabel(option.code)
                RadioRow(
                    selected = translation.selectedTargetCode == option.code,
                    title = name,
                    desc = option.nativeName.takeUnless { option.code == "auto" || it == name },
                ) {
                    translation.selectTarget(option.code)
                    onDismiss()
                }
            }
        }
    }
}

@Composable
internal fun TranslationAction(
    icon: Int,
    label: String,
    detail: String? = null,
    onClick: () -> Unit,
) {
    val g = Gh.c
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = 44.dp).padding(horizontal = 6.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Oc(icon, g.fgMuted, 17.dp)
        if (detail == null || LocalDensity.current.fontScale > 1.15f) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(label, color = g.fg, fontSize = 14.sp, lineHeight = 19.sp)
                if (detail != null) Text(detail, fontSize = 12.sp, lineHeight = 17.sp, color = g.fgMuted)
            }
        } else {
            Text(label, color = g.fg, fontSize = 14.sp, lineHeight = 19.sp)
            Text(detail, Modifier.weight(1f), fontSize = 12.sp, lineHeight = 17.sp, textAlign = TextAlign.End,
                color = g.fgMuted, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        if (detail != null) Oc(R.drawable.oc_chevron_right, g.fgMuted, 13.dp)
    }
}
