package com.mobilegh.ui.components

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mobilegh.data.AppNetwork
import com.mobilegh.data.NetworkProxy
import com.mobilegh.data.ProxyMode
import com.mobilegh.ui.theme.Gh
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import com.mobilegh.i18n.tr

@Composable
fun NetworkSettingsDialog(onDismiss: () -> Unit) {
    val ctx = rememberCtx()
    val g = Gh.c
    val saved = AppNetwork.config
    var mode by remember { mutableStateOf(saved.mode) }
    var host by remember { mutableStateOf(saved.host) }
    var port by remember { mutableStateOf(saved.port.toString()) }
    var error by remember { mutableStateOf<String?>(null) }
    var checking by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var results by remember { mutableStateOf(emptyList<AppNetwork.Connection>()) }
    val scope = rememberCoroutineScope()

    fun draft() = NetworkProxy(mode, host, port.toIntOrNull() ?: 0).validated()
    fun changed() { error = null; results = emptyList() }

    GhDialog(tr("应用网络代理"), { if (!saving) onDismiss() }, confirm = if (saving) tr("保存中…") else tr("保存"), confirmEnabled = !checking && !saving, onConfirm = {
        val value = try { draft() } catch (e: Exception) {
            error = e.message; return@GhDialog
        }
        saving = true
        scope.launch {
            try {
                AppNetwork.save(value)
                ctx.toast(tr("网络设置已保存。请重新登录或刷新页面。"))
                onDismiss()
            } catch (e: CancellationException) { throw e
            } catch (e: Exception) {
                error = e.message ?: tr("无法保存网络设置")
            } finally { saving = false }
        }
    }) {
        Column(Modifier.verticalScrollWithBar(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            // 与「加速节点」是两件事：这里只改变 App 自己发出的请求走哪条线路
            Text(tr("登录、授权、API 请求、推送和私有仓库下载会使用此代理。公开文件由系统下载，使用系统网络设置。"), color = g.fgMuted, fontSize = 12.sp)
            ProxyMode.entries.forEach { option ->
                RadioRow(mode == option, option.label, enabled = !checking && !saving) {
                    mode = option; changed()
                }
            }
            if (mode != ProxyMode.System) {
                GhField(host, { if (!checking && !saving) { host = it; changed() } }, tr("代理主机"), placeholder = tr("127.0.0.1 或局域网 IP"))
                GhField(port, { if (!checking && !saving) { port = it; changed() } }, tr("代理端口"),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                Text(tr("只使用可信的代理。本机代理填 127.0.0.1，电脑代理填电脑的局域网 IP，并允许局域网连接。不支持需要账号和密码的代理。"), color = g.fgMuted, fontSize = 12.sp)
            } else {
                Text(tr("如果 VPN 只代理部分应用，请把 MobileGH 和登录用的浏览器都加进去。"), color = g.fgMuted, fontSize = 12.sp)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                GhButton(if (checking) tr("检查中…") else tr("检查连接"), enabled = !checking && !saving) {
                    val value = try { draft() } catch (e: Exception) {
                        error = e.message; return@GhButton
                    }
                    checking = true
                    results = emptyList()
                    error = null
                    scope.launch {
                        try { results = AppNetwork.check(value) }
                        catch (e: CancellationException) { throw e }
                        catch (e: Exception) { error = e.message ?: tr("连接检查失败") }
                        finally { checking = false }
                    }
                }
                GhButton(tr("系统网络设置")) {
                    runCatching { ctx.startActivity(Intent(Settings.ACTION_WIRELESS_SETTINGS)) }
                        .onFailure { ctx.toast(tr("无法打开系统网络设置")) }
                }
            }
            results.forEach {
                Text("${it.label}：${it.message}", color = if (it.reachable) g.success else g.danger, fontSize = 13.sp)
            }
            error?.let { InlineError(it) }
            Text(tr("检查连接时只访问 GitHub，不发送 Token，也不验证账号权限。浏览器和系统下载器使用系统代理或 VPN。"), color = g.fgMuted, fontSize = 12.sp)
        }
    }
}

@Composable
fun NetworkSettingsRow() {
    var open by remember { mutableStateOf(false) }
    MenuRow(com.mobilegh.R.drawable.oc_globe, tr("应用网络代理"), value = AppNetwork.config.mode.label, onClick = { open = true })
    if (open) NetworkSettingsDialog { open = false }
}
