package com.mobilegh.ui.screens

import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mobilegh.R
import com.mobilegh.i18n.tr
import com.mobilegh.ui.components.GhButton
import com.mobilegh.ui.components.GhDialog
import com.mobilegh.ui.components.MenuGroup
import com.mobilegh.ui.components.MenuRow
import com.mobilegh.ui.components.SectionTitle
import com.mobilegh.ui.components.rememberCtx
import com.mobilegh.ui.components.toast
import com.mobilegh.ui.theme.AppFonts
import com.mobilegh.ui.theme.FontSlot
import com.mobilegh.ui.theme.Gh
import com.mobilegh.ui.theme.Mono
import com.mobilegh.ui.theme.ReaderFonts
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun ReaderFontSettings(fonts: ReaderFonts? = AppFonts.current) {
    if (fonts == null) return
    val ctx = rememberCtx()
    val scope = rememberCoroutineScope()
    var selected by rememberSaveable { mutableStateOf<FontSlot?>(null) }
    var busy by remember { mutableStateOf(false) }
    fun change(action: suspend () -> Unit) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                action()
                selected = null
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                ctx.toast(if (error is IllegalArgumentException || error is IllegalStateException)
                    error.message ?: tr("导入失败") else tr("无法读取所选文件"))
            } finally {
                busy = false
            }
        }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val slot = selected
        if (uri != null && slot != null) change {
            val resolver = ctx.contentResolver
            val name = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                runCatching {
                    resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                        if (it.moveToFirst()) it.getString(0) else null
                    }
                }.getOrNull()
            }
            fonts.install(slot, name.orEmpty()) { resolver.openInputStream(uri) }
        }
    }
    val g = Gh.c
    SectionTitle(tr("字体"))
    MenuGroup {
        MenuRow(R.drawable.oc_pencil, tr("界面字体"), g.accent,
            value = fonts.interfaceFont?.name ?: tr("跟随系统")) { selected = FontSlot.Interface }
        MenuRow(R.drawable.oc_code, tr("代码字体"), g.accent,
            value = fonts.codeFont?.name ?: "JetBrains Mono") { selected = FontSlot.Code }
    }
    selected?.let { slot ->
        val code = slot == FontSlot.Code
        GhDialog(
            if (code) tr("代码字体") else tr("界面字体"),
            onDismiss = { if (!busy) selected = null },
            confirm = tr("选择字体文件"),
            confirmEnabled = !busy,
            dismissEnabled = !busy,
            onConfirm = { picker.launch(arrayOf("*/*")) },
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                if (code) {
                    Text("val index = 1024\niiii WWWW 0O 1l", fontFamily = Mono, color = g.fg, fontSize = 16.sp, lineHeight = 23.sp)
                } else {
                    Text(tr("在手机上浏览仓库，阅读代码和评论。"), color = g.fg, fontSize = 16.sp)
                }
                Text(if (code) tr("请选择等宽的 TTF 或 OTF 字体。文件只保存在本机，最大 32 MB。")
                    else tr("支持 TTF 和 OTF 字体。文件只保存在本机，最大 32 MB。"),
                    color = g.fgMuted, fontSize = 13.sp, lineHeight = 19.sp)
                if (fonts[slot] != null) GhButton(tr("恢复默认"), Modifier.fillMaxWidth(), enabled = !busy) {
                    change { fonts.reset(slot) }
                }
            }
        }
    }
}
