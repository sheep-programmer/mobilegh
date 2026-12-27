package com.mobilegh.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mobilegh.BuildConfig
import com.mobilegh.R
import com.mobilegh.data.DownloadState
import com.mobilegh.data.Downloads
import com.mobilegh.data.Update
import com.mobilegh.data.matchesUpdate
import com.mobilegh.data.trustedSha256
import com.mobilegh.i18n.tr
import com.mobilegh.i18n.trf
import com.mobilegh.ui.components.*
import com.mobilegh.ui.theme.Gh
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private var manualDialogVisible by mutableStateOf(false)

@Composable
fun UpdatePromptHost() {
    val info = Update.available ?: return
    if (manualDialogVisible || Downloads.dialogVisible) return
    var show by remember(info.version) { mutableStateOf(Update.shouldPrompt(info)) }
    if (!show) return
    LaunchedEffect(info.version) { Update.markPrompted(info) }
    UpdateDialog(onDismiss = { show = false }, onSkip = { Update.skip(info); show = false })
}

@Composable
fun UpdateDialog(onDismiss: () -> Unit, onSkip: (() -> Unit)? = null) {
    val scope = rememberCoroutineScope()
    val info = Update.available
    val manual = onSkip == null
    if (manual) {
        DisposableEffect(Unit) {
            manualDialogVisible = true
            onDispose { manualDialogVisible = false }
        }
        LaunchedEffect(info?.version) { info?.let(Update::markPrompted) }
    }
    var initial by remember { mutableStateOf(info == null) }
    LaunchedEffect(Unit) {
        if (info == null && !Update.checking) Update.check()
        initial = false
    }
    UpdatePanel(info, initial || Update.checking, Update.error, onDismiss, onSkip) { scope.launch { Update.check() } }
}

@Composable
internal fun UpdatePanel(
    info: Update.Info?, checking: Boolean, error: String?, onDismiss: () -> Unit, onSkip: (() -> Unit)?, onCheck: () -> Unit,
) {
    val ctx = rememberCtx()
    val g = Gh.c
    val existing = info?.let { release ->
        Downloads.tasks.filter { it.matchesUpdate(release) }.maxByOrNull {
            when {
                it.active -> 2
                it.state == DownloadState.Complete -> 1
                else -> 0
            }
        }
    }
    val ready = downloadedFileAvailable(existing)
    val retry = existing?.state == DownloadState.Failed || existing?.state == DownloadState.Cancelled
    val releaseUrl = info?.releaseUrl?.takeIf { it.startsWith("${Update.REPOSITORY_URL}/releases/") }
        ?: "${Update.REPOSITORY_URL}/releases"
    TransferDialog(
        if (info != null && !checking && error == null) tr("发现新版本") else tr("应用更新"),
        R.drawable.oc_download, onDismiss, dismissOutside = onSkip == null,
        actions = {
            if (!checking && info != null) TransferIcon(R.drawable.oc_sync, tr("重新检查"), onCheck)
            TransferIcon(R.drawable.oc_link_external, tr("在浏览器查看发布页")) { ctx.openBrowser(releaseUrl) }
        },
        footer = {
            if (info != null && !checking) {
                val label = when {
                    ready == null -> tr("正在检查本地文件…")
                    ready -> tr("立即安装")
                    existing?.paused == true -> tr("继续下载")
                    existing?.active == true -> tr("查看更新进度")
                    retry -> tr("重新下载")
                    else -> tr("下载更新")
                }
                GhButton(label, Modifier.fillMaxWidth(), primary = true, enabled = ready != null,
                    icon = if (ready == true) R.drawable.oc_package else R.drawable.oc_download) {
                    onDismiss()
                    if (existing != null && (ready == true || existing.active || retry)) {
                        Update.rememberDownload(existing.key, info.version)
                        Downloads.openTask(existing.key)
                        when {
                            ready == true -> Downloads.installApk(ctx, existing)
                            existing.paused -> Downloads.togglePause(existing)
                            retry -> Downloads.retry(existing)
                        }
                    } else Update.download(info)
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    if (onSkip != null) TextButton(onClick = onSkip, modifier = Modifier.weight(1f, fill = false)) { Text(tr("跳过此版本"), color = g.fgMuted) }
                    if (onSkip == null) Spacer(Modifier.weight(1f))
                    TextButton(onClick = onDismiss) { Text(if (onSkip != null) tr("稍后") else tr("关闭"), color = g.fg) }
                }
            } else Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End)) {
                GhButton(tr("关闭"), onClick = onDismiss)
                if (!checking) GhButton(tr("重新检查"), primary = true, onClick = onCheck)
            }
        },
    ) {
        key(info?.tag) {
            Column(Modifier.fillMaxWidth().verticalScrollWithBar(rememberScrollState()).padding(20.dp)) {
                when {
                    checking -> UpdateStatus(tr("正在检查更新…"), checking = true)
                    info == null -> UpdateStatus(error ?: tr("已是最新版本"), failed = error != null)
                    else -> {
                        Text("MobileGH v${info.version}", color = g.fg, fontWeight = FontWeight.Bold, fontSize = 23.sp, lineHeight = 29.sp)
                        val date = fmtDate(info.publishedAt)
                        Text(listOfNotNull(trf("当前版本 v{0}", BuildConfig.VERSION_NAME), date.takeIf { it.isNotEmpty() }?.let { trf("发布于 {0}", it) })
                            .joinToString("  ·  "), Modifier.padding(top = 4.dp), color = g.fgMuted, fontSize = 13.sp)
                        val sha = trustedSha256(info.digest)
                        val architecture = if (info.assetName.contains("universal", true)) tr("通用版") else Update.abi
                        Row(Modifier.padding(top = 16.dp).fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(g.canvasSubtle)
                            .padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Oc(R.drawable.oc_package, g.fgMuted, 20.dp)
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text(info.assetName, fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium, color = g.fg)
                                Text(listOfNotNull(architecture, info.size.takeIf { it > 0 }?.let(::fmtSize)).joinToString("  ·  "),
                                    fontSize = 12.sp, lineHeight = 17.sp, color = g.fgMuted)
                            }
                        }
                        if (sha != null) Row(
                            Modifier.fillMaxWidth().clickable(role = Role.Button, onClickLabel = tr("复制校验值")) {
                                ctx.copy(sha, tr("校验值已复制"))
                            }.heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Oc(R.drawable.oc_shield_lock, g.fgMuted, 16.dp)
                            Text("SHA-256  ${sha.take(8)}…${sha.takeLast(8)}", Modifier.padding(horizontal = 8.dp).weight(1f),
                                fontSize = 12.sp, color = g.fgMuted)
                            Oc(R.drawable.oc_copy, g.accent, 16.dp, contentDescription = tr("复制校验值"))
                        }
                        if (error != null) Text(trf("检查更新失败，以下是上次的结果。{0}", error), Modifier.padding(top = 8.dp),
                            color = g.attention, fontSize = 13.sp)
                        if (existing?.active == true) {
                            Spacer(Modifier.height(10.dp))
                            DownloadProgress(existing, compact = true)
                        }
                        Text(tr("发布说明"), Modifier.padding(top = if (sha == null) 20.dp else 8.dp, bottom = 8.dp),
                            color = g.fg, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                        UpdateNotes(info)
                    }
                }
            }
        }
    }
}

@Composable
private fun UpdateNotes(info: Update.Info) {
    val raw = info.notes
    if (raw.isNullOrBlank() && info.notesHtml.isNullOrBlank()) {
        Text(tr("此版本未提供发布说明"), color = Gh.c.fgMuted, fontSize = 14.sp)
        return
    }
    var rendered by remember(raw) { mutableStateOf<String?>(null) }
    LaunchedEffect(raw, info.notesHtml) {
        if (info.notesHtml.isNullOrBlank() && raw != null && Regex("(?m)^(#{1,6} |[-*] |[0-9]+\\. )").containsMatchIn(raw)) {
            rendered = withContext(Dispatchers.Default) { runCatching { renderReadmePreview(raw) }.getOrNull() }
        }
    }
    ReleaseNotes(raw, info.notesHtml?.takeIf { it.isNotBlank() } ?: rendered, info.releaseUrl, Modifier.fillMaxWidth())
}

@Composable
private fun UpdateStatus(label: String, checking: Boolean = false, failed: Boolean = false) {
    val g = Gh.c
    Column(Modifier.fillMaxWidth().padding(vertical = 14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        if (checking) CircularProgressIndicator(Modifier.size(30.dp), color = g.accent, strokeWidth = 3.dp)
        else Oc(if (failed) R.drawable.oc_alert else R.drawable.oc_check_circle_fill, if (failed) g.danger else g.success, 32.dp)
        Text(label, Modifier.padding(top = 12.dp), color = g.fg, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
        Text(trf("当前版本 v{0}（{1}）", BuildConfig.VERSION_NAME, Update.abi),
            Modifier.padding(top = 4.dp), fontSize = 13.sp, color = g.fgMuted)
    }
}
