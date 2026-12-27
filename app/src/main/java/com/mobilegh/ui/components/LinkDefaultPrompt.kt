package com.mobilegh.ui.components

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.mobilegh.R
import com.mobilegh.data.LinkDefault
import com.mobilegh.i18n.tr
import com.mobilegh.ui.theme.Gh

/**
 * 每次启动应用时询问一次「是否用 MobileGH 打开 GitHub 链接」（仅在尚未设为默认时）。
 * 「下次再说」会在下次启动时再次询问。其他选项仍可在设置页更改。
 */
@Composable
fun LinkDefaultPrompt() {
    val ctx = rememberCtx()
    val g = Gh.c
    var show by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        if (!LinkDefault.askedThisLaunch) {
            LinkDefault.askedThisLaunch = true
            show = LinkDefault.shouldAsk(ctx)
        }
    }
    if (!show) return
    AlertDialog(
        onDismissRequest = {
            show = false
            LinkDefault.set(LinkDefault.Status.Skipped)
        },
        containerColor = g.canvas,
        shape = RoundedCornerShape(16.dp),
        tonalElevation = 0.dp,
        // 需要明确选择的提示：点框外不会关闭（以前点一下框外就被当成「跳过」，看起来像弹窗自己消失）
        properties = ModalDialogProperties,
        modifier = Modifier.dialogFrame(),
        title = { Text(tr("用 MobileGH 打开 GitHub 链接？"), color = g.fg, fontSize = 18.sp) },
        text = {
            Text(
                tr("以后点开 github.com 链接，会用 MobileGH 打开。") + "\n\n" +
                    tr("如果系统询问用哪个应用打开，选择 MobileGH，再点「始终」。部分手机还需在系统设置中点「添加链接」，勾选 github.com。"),
                color = g.fgMuted, fontSize = 14.sp, lineHeight = 20.sp,
            )
        },
        confirmButton = {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                GhButton(tr("不再询问")) {
                    show = false
                    LinkDefault.set(LinkDefault.Status.Declined)
                }
                GhButton(tr("下次再说")) {
                    show = false
                    LinkDefault.set(LinkDefault.Status.Skipped)
                }
                GhButton(tr("去设置"), primary = true) {
                    show = false
                    LinkDefault.set(LinkDefault.Status.Accepted)
                    openLinkSettings(ctx)
                }
            }
        },
        dismissButton = null,
    )
}

/** 设置页里的一行：显示当前是否已是默认打开方式，点按去系统设置。回到应用时重新检查。 */
@Composable
fun LinkDefaultRow() {
    val ctx = rememberCtx()
    val owner = LocalLifecycleOwner.current
    var isDefault by remember { mutableStateOf(LinkDefault.isConfigured(ctx)) }
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) isDefault = LinkDefault.isConfigured(ctx)
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
    MenuRow(
        R.drawable.oc_link_external,
        tr("默认打开链接"),
        value = if (isDefault) tr("已设为默认") else tr("未设置"),
    ) { openLinkSettings(ctx) }
}

private fun openLinkSettings(ctx: Context) {
    runCatching { ctx.startActivity(LinkDefault.settingsIntent(ctx).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        .onFailure { ctx.toast(tr("无法打开系统设置，请在应用信息中设置默认链接。")) }
}
