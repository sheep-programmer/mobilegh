package com.mobilegh.ui.components

import android.content.Context
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.material3.TextButton
import androidx.lifecycle.compose.currentStateAsState
import com.mobilegh.data.trustedSha256
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt
import com.mobilegh.R
import com.mobilegh.data.DownloadState
import com.mobilegh.data.DownloadTask
import com.mobilegh.data.Downloads
import com.mobilegh.data.HISTORY_KEEP
import com.mobilegh.data.MAX_CONCURRENT_DOWNLOADS
import com.mobilegh.ui.theme.Gh
import kotlinx.coroutines.launch
import com.mobilegh.i18n.tr
import com.mobilegh.i18n.trf

/** 所有页面统一调用：点击资源后立即在应用内展示下载弹窗。 */
fun Context.downloadFile(rawUrl: String, filename: String? = null, isPrivate: Boolean = false, mimeType: String? = null) {
    Downloads.start(rawUrl, filename, isPrivate, mimeType)
}

/** 放在 AppRoot，弹窗不会因为进入/退出 Release 页而丢失。 */
@Composable
internal fun DownloadOverlayLayout(bottomBarVisible: Boolean, content: @Composable () -> Unit) {
    Box(
        Modifier.fillMaxSize().safeDrawingPadding().imePadding()
            .padding(bottom = if (bottomBarVisible) 80.dp else 0.dp).testTag("download-safe-area"),
    ) { content() }
}

@Composable
fun DownloadHost() {
    val g = Gh.c
    val ctx = rememberCtx()
    val scope = rememberCoroutineScope()
    var clearDialog by remember { mutableStateOf(false) }
    var pendingDelete by remember { mutableStateOf<DownloadTask?>(null) }
    val autoInstallKey = Downloads.pendingAutoInstallKey
    androidx.compose.runtime.LaunchedEffect(autoInstallKey) {
        if (autoInstallKey != null) {
            val task = Downloads.tasks.firstOrNull {
                it.key == autoInstallKey && it.state == DownloadState.Complete && com.mobilegh.data.Update.isPendingUpdate(it)
            }
            val readable = task != null && withContext(Dispatchers.IO) { Downloads.fileExists(task) }
            if (Downloads.pendingAutoInstallKey == autoInstallKey) {
                Downloads.pendingAutoInstallKey = null
                if (task != null && readable && Downloads.tasks.contains(task) && com.mobilegh.data.Update.isPendingUpdate(task)) {
                    Downloads.installApk(ctx, task)
                }
            }
        }
    }
    pendingDelete?.let { task ->
        // 删除手机上的文件无法恢复，先确认
        GhDialog(tr("删除本地文件？"), { pendingDelete = null }, confirm = tr("删除"), danger = true, onConfirm = {
            pendingDelete = null
            scope.launch {
                if (Downloads.deleteFile(ctx, task)) ctx.toast(tr("本地文件已删除")) else ctx.toast(tr("本地文件不存在或无法删除"))
            }
        }) { Text(trf("只删除手机上的「{0}」，GitHub 上的内容不受影响，删除后无法恢复。", task.filename), color = g.fg, fontSize = 14.sp) }
    }
    Downloads.inspectedFile?.let { info ->
        FileInfoDialog(info) { Downloads.inspectedFile = null }
    }
    val selected = Downloads.tasks.firstOrNull { it.key == Downloads.selectedKey }
    val notice = Downloads.finishedTask?.takeIf { selected == null && !Downloads.showHistory && !Downloads.overlayClosed }
    // 同一任务在详情和底部提示之间切换时保留检查结果，返回前台仍会重新检查。
    val available = downloadedFileAvailable(selected ?: notice)
    if (selected != null) {
        DownloadDetails(selected, available)
    } else if (Downloads.showHistory) {
        DownloadHistory(onClear = { clearDialog = true }, onDelete = { pendingDelete = it })
        if (clearDialog) {
            AlertDialog(
                onDismissRequest = { clearDialog = false },
                containerColor = g.canvas,
                shape = RoundedCornerShape(16.dp),
                tonalElevation = 0.dp,
                modifier = Modifier.dialogFrame(),
                title = { Text(tr("清空下载记录"), color = g.fg, fontSize = 18.sp, fontWeight = FontWeight.SemiBold) },
                text = { Text(tr("是否同时删除已下载到手机的文件？删除后无法恢复。正在下载或排队中的任务会保留。"), color = g.fgMuted, fontSize = 14.sp, lineHeight = 20.sp) },
                confirmButton = {
                    GhButton(tr("同时删除文件"), primary = true, danger = true) {
                        clearDialog = false
                        scope.launch {
                            val (n, f) = Downloads.clearHistory(ctx, true)
                            ctx.toast(trf("已清空 {0} 条记录，删除 {1} 个文件", n, f))
                        }
                    }
                },
                dismissButton = {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        itemVerticalAlignment = Alignment.CenterVertically,
                    ) {
                        GhButton(tr("仅清空记录")) {
                            clearDialog = false
                            scope.launch {
                                val (n, _) = Downloads.clearHistory(ctx, false)
                                ctx.toast(trf("已清空 {0} 条记录，文件保留在「下载」文件夹", n))
                            }
                        }
                        GhButton(tr("取消")) { clearDialog = false }
                    }
                },
            )
        }
    } else if (!Downloads.overlayClosed && Downloads.finishedTask == null && (Downloads.activeCount > 0 || Downloads.minimized)) {
        DownloadPill(Downloads.runningCount, Downloads.queuedCount, paused = Downloads.pausedCount, onOpen = Downloads::openHistory)
    }
    // 完成提示保留到用户主动关闭。
    if (notice != null && available != null) FinishedNotice(notice, available)
}

@Composable
private fun DownloadDetails(task: DownloadTask, available: Boolean?) {
    val g = Gh.c
    val ctx = rememberCtx()
    val missing = task.state == DownloadState.Complete && available == false
    val done = available == true
    val isUpdate = task.isAppUpdate
    val title = when {
        missing -> tr(if (isUpdate) "更新包已不在" else "文件已不在")
        done -> tr(if (isUpdate) "更新包已就绪" else "下载完成")
        task.state == DownloadState.Failed -> tr(if (isUpdate) "更新下载失败" else "下载失败")
        task.state == DownloadState.Cancelled -> tr(if (isUpdate) "已取消更新" else "已取消下载")
        else -> tr(if (isUpdate) "应用更新" else "下载详情")
    }
    TransferDialog(
        title, when {
            done -> R.drawable.oc_check_circle_fill
            missing || task.state == DownloadState.Failed -> R.drawable.oc_alert
            else -> R.drawable.oc_download
        }, Downloads::minimize, tint = taskColor(task, missing),
        actions = {
            if (done) TransferIcon(R.drawable.oc_file_directory, tr("打开所在文件夹")) { Downloads.revealFolder(ctx, task) }
            TransferIcon(R.drawable.oc_minimize, tr("最小化"), Downloads::minimize)
        },
        footer = {
            val closeLabel = if (task.active && !task.paused) tr("后台下载") else tr("关闭")
            FlowRow(
                Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                verticalArrangement = Arrangement.spacedBy(4.dp), itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                if (task.canCancel) {
                    TextButton(onClick = { Downloads.cancel(task) }) { Text(tr("取消下载"), color = g.danger) }
                }
                GhButton(closeLabel, Modifier.semantics { contentDescription = closeLabel },
                    onClick = if (task.active && !task.paused) Downloads::minimize else Downloads::closeOverlay)
                when {
                    done && task.actionsArchive -> GhButton(tr("查找 APK"), primary = true) { ApkArchiveDialogState.task = task }
                    done -> {
                        val apk = task.filename.endsWith(".apk", true)
                        val label = if (isUpdate) tr("安装更新") else if (apk) tr("安装应用") else tr("打开文件")
                        GhButton(label, primary = true) { if (apk) Downloads.installApk(ctx, task) else Downloads.open(ctx, task) }
                    }
                    task.canTogglePause -> GhButton(if (task.paused) tr("继续") else tr("暂停"), primary = true) {
                        Downloads.togglePause(task)
                    }
                    !task.active && available != null -> GhButton(
                        if (task.state == DownloadState.Failed) tr("重试") else tr("重新下载"), primary = true,
                    ) { Downloads.retry(task) }
                }
            }
        },
    ) {
        key(task.key) {
            Column(Modifier.fillMaxWidth().verticalScrollWithBar().padding(20.dp)) {
                FileHeading(task.filename, fileIcon(task), if (isUpdate) tr("MobileGH 应用更新") else null)
                Spacer(Modifier.height(20.dp))
                if (available == null) Text(tr("正在检查本地文件…"), color = g.fgMuted, fontSize = 13.sp)
                else DownloadProgress(task, missing = missing)
                if (!missing && (task.active || done)) {
                    Spacer(Modifier.height(16.dp))
                    HDivider()
                    Spacer(Modifier.height(10.dp))
                    if (task.active && !task.isPrivate && !task.nodeName.isNullOrBlank()) {
                        DetailLine(tr("下载节点"), task.nodeName)
                    }
                    if (done) DetailLine(tr("保存位置"), if (task.appDirectory) tr("应用下载目录") else tr("系统下载目录"))
                    if (task.expectedSha256 != null) {
                        DetailLine("SHA-256", if (done) tr("下载时已校验") else tr("下载后自动校验"))
                    }
                    if (isUpdate && (done || com.mobilegh.data.Update.isPendingUpdate(task))) Text(
                        if (done) tr("请在系统安装界面确认更新。") else tr("下载完成后将打开系统安装界面。"),
                        Modifier.padding(top = 6.dp), color = g.fgMuted, fontSize = 13.sp, lineHeight = 19.sp)
                }
            }
        }
    }
}

private fun fileIcon(task: DownloadTask) = when {
    task.isAppUpdate -> R.drawable.oc_rocket
    task.filename.endsWith(".apk", true) -> R.drawable.oc_package
    task.actionsArchive || task.filename.endsWith(".zip", true) -> R.drawable.oc_archive
    else -> R.drawable.oc_file
}

@Composable
private fun DetailLine(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Text(label, Modifier.fillMaxWidth(0.3f), color = Gh.c.fgMuted, fontSize = 13.sp, lineHeight = 18.sp)
        SelectionContainer(Modifier.weight(1f)) {
            Text(value, color = Gh.c.fg, fontSize = 13.sp, lineHeight = 18.sp)
        }
    }
}

@Composable
private fun DownloadHistory(onClear: () -> Unit, onDelete: (DownloadTask) -> Unit) {
    val g = Gh.c
    val windowHeight = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() }
    val tasks = Downloads.tasks.toList()
    val running = tasks.count { it.active }
    var filter by rememberSaveable { mutableIntStateOf(0) }
    val shown = when (filter) {
        1 -> tasks.filter { it.active }
        2 -> tasks.filter { it.state == DownloadState.Failed }
        else -> tasks.sortedByDescending { it.active }
    }
    TransferDialog(tr("下载记录"), R.drawable.oc_download, Downloads::minimize, actions = {
        if (running > 0) TransferIcon(R.drawable.oc_minimize, tr("最小化"), Downloads::minimize)
    }, footer = {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            if (tasks.size > running) TextButton(onClick = onClear) { Text(tr("清空"), color = g.danger) }
            Spacer(Modifier.weight(1f))
            val close = tr("关闭")
            GhButton(close, Modifier.semantics { contentDescription = close }, onClick = Downloads::closeOverlay)
        }
    }) {
        key(filter) {
            ScrollbarLazyColumn(Modifier.fillMaxWidth().heightIn(max = windowHeight * 0.68f)) {
                item(key = "policy") {
                    SwitchRow(tr("仅 Wi-Fi 下载"), checked = Downloads.wifiOnly, onChange = Downloads::changeWifiOnly)
                    if (Downloads.wifiOnly) Text(tr("已开始的下载不受影响"), Modifier.padding(start = 16.dp, end = 16.dp, bottom = 10.dp),
                        fontSize = 12.sp, color = g.fgMuted)
                    if (tasks.isNotEmpty()) Segmented(
                        listOf(tr("全部"), tr("进行中"), tr("失败")), filter,
                        Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp).fillMaxWidth(),
                    ) { filter = it }
                    HDivider()
                }
                if (shown.isEmpty()) item {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 34.dp),
                        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Oc(if (filter == 2) R.drawable.oc_check_circle else R.drawable.oc_inbox, g.fgMuted, 32.dp)
                        Text(when {
                            tasks.isEmpty() -> tr("还没有下载记录")
                            filter == 1 -> tr("没有进行中的下载")
                            else -> tr("没有失败的下载")
                        }, fontSize = 15.sp, color = g.fg, fontWeight = FontWeight.Medium)
                        if (tasks.isNotEmpty()) TextButton(onClick = { filter = 0 }) { Text(tr("查看全部下载"), color = g.accent) }
                    }
                }
                items(shown, key = { it.key }) { task ->
                    DownloadRow(task, onDelete)
                    HDivider(Modifier.padding(start = 64.dp))
                }
                if (Downloads.droppedRecords > 0 && filter == 0) item {
                    Text(trf("较早的 {0} 条记录已移出列表（最多保留 {1} 条），本地文件不受影响", Downloads.droppedRecords, HISTORY_KEEP),
                        color = g.fgMuted, fontSize = 12.sp, lineHeight = 18.sp, modifier = Modifier.padding(16.dp))
                }
            }
        }
    }
}

@Composable
private fun DownloadRow(task: DownloadTask, onDelete: (DownloadTask) -> Unit) {
    val g = Gh.c
    val ctx = rememberCtx()
    var menu by remember { mutableStateOf(false) }
    val available = downloadedFileAvailable(task)
    val missing = task.state == DownloadState.Complete && available == false
    val color = taskColor(task, missing)
    Row(Modifier.fillMaxWidth().clickable(onClickLabel = tr("下载详情")) { Downloads.openTask(task.key) }
        .padding(start = 16.dp, end = 4.dp, top = 12.dp, bottom = 12.dp)) {
        Box(Modifier.size(36.dp).clip(RoundedCornerShape(9.dp)).background(color.copy(alpha = 0.10f)),
            contentAlignment = Alignment.Center) {
            Oc(when {
                missing || task.state == DownloadState.Failed -> R.drawable.oc_alert
                task.paused -> R.drawable.oc_clock
                else -> fileIcon(task)
            }, color, 19.dp)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            if (task.isAppUpdate) Text(tr("应用更新"), color = g.accent, fontSize = 12.sp, fontWeight = FontWeight.Medium)
            Text(task.filename, color = g.fg, fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(6.dp))
            if (available == null) Text(tr("正在检查本地文件…"), fontSize = 12.sp, color = g.fgMuted)
            else DownloadProgress(task, compact = true, missing = missing)
        }
        Box {
            TransferIcon(R.drawable.oc_kebab_horizontal, trf("管理下载：{0}", task.filename)) { menu = true }
            CardDropdownMenu(expanded = menu, onDismissRequest = { menu = false }, actions = buildList {
                if (available == true) {
                    if (task.actionsArchive) add(MenuAction(tr("查找 APK"), icon = R.drawable.oc_package) {
                        Downloads.openTask(task.key)
                        ApkArchiveDialogState.task = task
                    })
                    add(MenuAction(tr("打开文件"), icon = R.drawable.oc_file) {
                        if (task.filename.endsWith(".apk", true)) Downloads.installApk(ctx, task) else Downloads.open(ctx, task)
                    })
                    add(MenuAction(tr("打开所在文件夹"), icon = R.drawable.oc_file_directory) { Downloads.revealFolder(ctx, task) })
                    add(MenuAction(tr("删除本地文件"), danger = true, icon = R.drawable.oc_trash) { onDelete(task) })
                }
                if (task.canTogglePause) add(MenuAction(if (task.paused) tr("继续") else tr("暂停"),
                    icon = if (task.paused) R.drawable.oc_play else R.drawable.oc_clock) { Downloads.togglePause(task) })
                if (task.canCancel) add(MenuAction(tr("取消下载"), danger = true, icon = R.drawable.oc_x) { Downloads.cancel(task) })
                if (!task.active) {
                    add(MenuAction(if (task.state == DownloadState.Failed) tr("重试") else tr("重新下载"),
                        icon = R.drawable.oc_sync) { Downloads.retry(task) })
                    add(MenuAction(tr("从记录中移除"), icon = R.drawable.oc_x_circle) { Downloads.forget(ctx, task) })
                }
                add(MenuAction(tr("复制文件名"), icon = R.drawable.oc_copy) { ctx.copy(task.filename, tr("文件名已复制")) })
            })
        }
    }
}

@Composable
private fun FinishedNotice(task: DownloadTask, available: Boolean) {
    val g = Gh.c
    val ctx = rememberCtx()
    val failed = task.state == DownloadState.Failed
    val isUpdate = task.isAppUpdate
    val missing = !failed && !available
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
        Row(
            Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp).fillMaxWidth().testTag("download-completion-notice")
                .clip(RoundedCornerShape(12.dp)).background(g.canvas)
                .border(1.dp, g.border, RoundedCornerShape(12.dp))
                .clickable {
                    if (isUpdate && available) {
                        Downloads.openTask(task.key)
                        Downloads.installApk(ctx, task)
                    } else {
                        // 查看详情后返回仍能找到，只有明确关闭才移除悬浮提示。
                        Downloads.selectedKey = task.key
                    }
                }
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Oc(if (failed || missing) R.drawable.oc_alert else R.drawable.oc_check_circle_fill, taskColor(task, missing), 20.dp)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    when {
                        missing -> tr("文件已不在")
                        failed && isUpdate -> tr("应用更新失败")
                        failed -> tr("下载失败")
                        isUpdate -> tr("应用更新已就绪")
                        else -> tr("下载完成")
                    },
                    color = g.fg, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                )
                Text(task.filename, color = g.fgMuted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Text(tr(if (isUpdate && available) "立即安装" else "点按查看"), color = g.accent, fontSize = 12.sp, fontWeight = FontWeight.Medium)
            DownloadCircleAction(R.drawable.oc_x, Downloads::closeOverlay, tr("关闭"), size = 36.dp, danger = false)
        }
    }
}

@Composable
private fun DownloadCircleAction(
    icon: Int,
    onClick: () -> Unit,
    description: String,
    size: androidx.compose.ui.unit.Dp = 40.dp,
    danger: Boolean = false,
) {
    val g = Gh.c
    GhTooltip(description) {
        Box(
            Modifier
                .size(size)
                .clip(CircleShape)
                .background(if (danger) g.danger.copy(alpha = 0.10f) else g.canvasSubtle, CircleShape)
                .border(1.dp, if (danger) g.danger else g.border, CircleShape)
                .clickable(role = Role.Button, onClick = onClick)
                .semantics { contentDescription = description },
            contentAlignment = Alignment.Center,
        ) {
            Oc(icon, if (danger) g.danger else g.fgMuted, 18.dp)
        }
    }
}

/**
 * 下载中的悬浮胶囊：默认贴在右下角，可以按住拖到屏幕任意位置，拖动范围限制在屏幕内。
 * 只有胶囊本身接收触摸，屏幕其余部分照常点按和滚动。
 */
@Composable
internal fun DownloadPill(running: Int, queued: Int, paused: Int = 0, onOpen: () -> Unit) {
    val g = Gh.c
    var screen by remember { mutableStateOf(IntSize.Zero) }
    var pill by remember { mutableStateOf(IntSize.Zero) }
    // 相对默认位置（右下角）的拖动量，单位像素
    var drag by remember { mutableStateOf(Offset.Zero) }
    fun bounded(offset: Offset): Offset = Offset(
        offset.x.coerceIn(-(screen.width - pill.width).coerceAtLeast(0).toFloat(), 0f),
        offset.y.coerceIn(-(screen.height - pill.height).coerceAtLeast(0).toFloat(), 0f),
    )
    Box(Modifier.fillMaxSize().padding(16.dp).onSizeChanged { screen = it }) {
        Row(
            Modifier.align(Alignment.BottomEnd)
                .offset { bounded(drag).let { IntOffset(it.x.roundToInt(), it.y.roundToInt()) } }
                .onSizeChanged { pill = it }
                .pointerInput(screen, pill) {
                    detectDragGestures { change, delta ->
                        change.consume()
                        drag = bounded(drag + delta)
                    }
                }
                .testTag("download-minimized-pill")
                .border(1.dp, g.border, RoundedCornerShape(20.dp))
                .background(g.canvas, RoundedCornerShape(20.dp))
                .clip(RoundedCornerShape(20.dp))
                .clickable(onClick = onOpen)
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Oc(R.drawable.oc_download, g.accent, 16.dp)
            Spacer(Modifier.width(6.dp))
            Text(
                listOfNotNull(
                    if (running > 0) trf("下载中 ({0})", running) else null,
                    if (queued > 0) trf("排队中 ({0})", queued) else null,
                    if (paused > 0) trf("已暂停 ({0})", paused) else null,
                ).joinToString(" · ").ifEmpty { tr("下载记录") },
                color = g.fg, fontSize = 12.sp,
            )
        }
    }
}

@Composable
private fun taskColor(task: DownloadTask, missing: Boolean) = with(Gh.c) {
    when {
        missing || task.paused -> attention
        task.state == DownloadState.Complete -> success
        task.state == DownloadState.Failed -> danger
        task.state == DownloadState.Cancelled || task.waitingForSlot -> fgMuted
        else -> accent
    }
}

@Composable
internal fun DownloadProgress(task: DownloadTask, compact: Boolean = false, missing: Boolean = false) {
    val g = Gh.c
    val color = taskColor(task, missing)
    val progress = task.progress
    val live = task.state == DownloadState.Running && !task.saving && task.message == null && !task.paused
    val speed = task.bytesPerSecond?.takeIf { live && it > 0 }
    val status = when {
        missing -> tr("文件已不在")
        task.saving -> tr("正在保存文件…")
        task.paused || task.state == DownloadState.Waiting -> tr("已暂停")
        task.waitingForSlot -> task.message ?: tr("排队中")
        task.state == DownloadState.Preparing -> tr("准备中")
        task.state == DownloadState.Complete -> tr("已完成")
        task.state == DownloadState.Cancelled -> tr("已取消")
        task.state == DownloadState.Failed -> tr("失败")
        else -> progress?.let { "${(it * 100).toInt()}%" } ?: tr("下载中")
    }
    val bytes = when {
        task.total > 0 && task.state == DownloadState.Complete -> fmtSize(task.total)
        task.total > 0 -> fmtSize(task.downloaded) + " / " + fmtSize(task.total)
        task.downloaded > 0 -> fmtSize(task.downloaded)
        else -> null
    }
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp),
        itemVerticalAlignment = Alignment.CenterVertically) {
        Text(status, color = color, fontSize = if (compact) 12.sp else 16.sp, fontWeight = FontWeight.SemiBold)
        if (bytes != null) Text(bytes, color = g.fgMuted, fontSize = if (compact) 12.sp else 13.sp)
    }
    if (task.active) {
        val track = Modifier.padding(top = 8.dp).fillMaxWidth().height(if (compact) 4.dp else 7.dp).clip(CircleShape)
        if (progress == null && !task.paused && !task.waitingForSlot && task.state != DownloadState.Waiting) {
            LinearProgressIndicator(track, color = color, trackColor = g.neutralMuted)
        } else {
            LinearProgressIndicator(progress = { progress ?: 0f }, modifier = track, color = color, trackColor = g.neutralMuted,
                gapSize = 0.dp, drawStopIndicator = {})
        }
    }
    if (speed != null) {
        val seconds = if (task.total > task.downloaded) (task.total - task.downloaded - 1) / speed + 1 else null
        val eta = when {
            seconds == null -> null
            seconds < 60 -> trf("约剩 {0} 秒", seconds)
            seconds < 3600 -> trf("约剩 {0} 分钟", (seconds + 59) / 60)
            else -> trf("约剩 {0} 小时", seconds / 3600 + if (seconds % 3600 == 0L) 0 else 1)
        }
        Text(listOfNotNull(fmtSize(speed) + "/s", eta).joinToString("  ·  "), Modifier.padding(top = 7.dp),
            fontSize = 12.sp, color = g.fgMuted)
    }
    val note = when {
        task.paused && task.waitingForSlot -> null
        missing -> if (compact) null else tr("文件已被移动或删除，可以重新下载")
        task.saving || task.message == status -> null
        task.waitingForSlot && !task.paused && !compact -> trf("同时下载最多 {0} 个，前面的完成后自动开始", MAX_CONCURRENT_DOWNLOADS)
        else -> task.message
    }
    if (!note.isNullOrBlank()) Text(note, Modifier.padding(top = 6.dp), fontSize = 13.sp, lineHeight = 19.sp,
        color = if (task.state == DownloadState.Failed || missing) color else g.fgMuted,
        maxLines = if (compact) 2 else Int.MAX_VALUE, overflow = TextOverflow.Ellipsis)
}

typealias FileInfo = com.mobilegh.data.FileInfo

@Composable
fun FileInfoDialog(info: FileInfo, onDismiss: () -> Unit) {
    val g = Gh.c
    val ctx = rememberCtx()
    val checksum = trustedSha256(info.digest)
    val matches = Downloads.tasks.filter { it.url == info.url && it.expectedSha256 == checksum && it.isPrivate == info.isPrivate }
    val running = matches.firstOrNull { it.active }
    val saved = matches.filter { it.state == DownloadState.Complete }
    val lifecycle by androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    var done by remember(saved) { mutableStateOf<DownloadTask?>(null) }
    var probing by remember(saved) { mutableStateOf(saved.isNotEmpty()) }
    LaunchedEffect(saved, lifecycle) {
        if (lifecycle == androidx.lifecycle.Lifecycle.State.RESUMED) {
            probing = saved.isNotEmpty()
            done = withContext(Dispatchers.IO) { saved.firstOrNull(Downloads::fileExists) }
            probing = false
        }
    }
    val completed = done
    val shareUrl = (info.shareUrl ?: info.url.takeUnless { info.isPrivate })
        ?.takeIf { it.startsWith("https://") && '?' !in it && '@' !in it && '#' !in it }
    TransferDialog(tr("文件信息"), R.drawable.oc_info, onDismiss, actions = {
        if (shareUrl != null) TransferIcon(R.drawable.oc_share_android, tr("分享附件链接")) { ctx.share(shareUrl) }
    }, footer = {
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            itemVerticalAlignment = Alignment.CenterVertically) {
            GhButton(tr("取消"), onClick = onDismiss)
            when {
                running != null -> GhButton(tr("查看进度"), primary = true) { onDismiss(); Downloads.openTask(running.key) }
                probing -> GhButton(tr("正在检查本地文件…"), enabled = false) {}
                completed != null -> {
                    GhButton(tr("重新下载")) {
                        onDismiss()
                        Downloads.start(info.url, info.name, info.isPrivate, info.mimeType, openDialog = true, digest = info.digest)
                    }
                    val apk = completed.filename.endsWith(".apk", true)
                    GhButton(if (completed.isAppUpdate) tr("安装更新") else if (apk) tr("安装应用") else tr("打开"), primary = true) {
                        onDismiss()
                        if (apk) Downloads.installApk(ctx, completed) else Downloads.open(ctx, completed)
                    }
                }
                else -> GhButton(tr("下载"), primary = true, icon = R.drawable.oc_download) {
                    onDismiss()
                    Downloads.start(info.url, info.name, info.isPrivate, info.mimeType, openDialog = true, digest = info.digest)
                }
            }
        }
    }) {
        Column(Modifier.fillMaxWidth().verticalScrollWithBar().padding(20.dp)) {
            FileHeading(info.name, if (info.name.endsWith(".apk", true)) R.drawable.oc_package else R.drawable.oc_file)
            Spacer(Modifier.height(10.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TextButton(onClick = { ctx.copy(info.name, tr("文件名已复制")) }) { Text(tr("复制文件名"), color = g.accent) }
                TextButton(onClick = { ctx.copy(shareUrl ?: info.url, tr("链接已复制")) }) { Text(tr("复制链接"), color = g.accent) }
            }
            if (running != null) DownloadProgress(running, compact = true)
            else if (!probing && completed != null) Text(tr("此文件已下载"), color = g.success, fontSize = 13.sp)
            HDivider(Modifier.padding(vertical = 10.dp))
            info.details.filter { it.second.isNotBlank() && it.first != tr("文件名") }.forEach { (k, v) ->
                DetailLine(k, v)
            }
        }
    }
}
