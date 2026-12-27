package com.mobilegh.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import com.mobilegh.data.DownloadState
import com.mobilegh.data.DownloadTask
import com.mobilegh.data.Downloads
import com.mobilegh.ui.theme.Gh
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** File providers can be slow. Recheck on returning from Files, without querying on each progress tick. */
@Composable
internal fun downloadedFileAvailable(task: DownloadTask?): Boolean? {
    if (task?.state != DownloadState.Complete) return false
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    var present by remember(task) { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(task, lifecycle) {
        if (lifecycle == androidx.lifecycle.Lifecycle.State.RESUMED) {
            present = withContext(Dispatchers.IO) { Downloads.fileExists(task) }
        }
    }
    return present
}

@Composable
internal fun TransferDialog(
    title: String,
    icon: Int,
    onDismiss: () -> Unit,
    tint: Color = Gh.c.accent,
    dismissOutside: Boolean = true,
    actions: @Composable RowScope.() -> Unit = {},
    footer: @Composable () -> Unit,
    body: @Composable ColumnScope.() -> Unit,
) {
    val g = Gh.c
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = dismissOutside),
    ) {
        Column(
            Modifier.padding(horizontal = 16.dp, vertical = 18.dp).widthIn(max = 540.dp).fillMaxWidth()
                .clip(RoundedCornerShape(20.dp)).background(g.canvas),
        ) {
            Row(
                Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp).heightIn(min = 62.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Oc(icon, tint, 22.dp)
                Spacer(Modifier.width(10.dp))
                Text(title, Modifier.weight(1f), color = g.fg, fontSize = 18.sp, lineHeight = 23.sp,
                    fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                actions()
            }
            HDivider()
            Column(Modifier.fillMaxWidth().weight(1f, fill = false), content = body)
            HDivider()
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) { footer() }
        }
    }
}

@Composable
internal fun TransferIcon(icon: Int, label: String, onClick: () -> Unit) {
    GhTooltip(label) {
        IconButton(onClick, Modifier.size(48.dp)) { Oc(icon, Gh.c.fgMuted, 19.dp, contentDescription = label) }
    }
}

@Composable
internal fun FileHeading(name: String, icon: Int, subtitle: String? = null) {
    val g = Gh.c
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(44.dp).clip(RoundedCornerShape(10.dp)).background(g.accentSubtle), contentAlignment = Alignment.Center) {
            Oc(icon, g.accent, 23.dp)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            SelectionContainer {
                Text(name, fontSize = 15.sp, lineHeight = 21.sp, fontWeight = FontWeight.SemiBold, color = g.fg)
            }
            if (!subtitle.isNullOrBlank()) {
                Text(subtitle, Modifier.padding(top = 3.dp), fontSize = 13.sp, lineHeight = 18.sp, color = g.fgMuted)
            }
        }
    }
}
