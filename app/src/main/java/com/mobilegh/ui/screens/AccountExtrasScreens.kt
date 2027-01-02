package com.mobilegh.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mobilegh.R
import com.mobilegh.data.AccountEmail
import com.mobilegh.data.AccountExtras
import com.mobilegh.data.AppInstallation
import com.mobilegh.data.BlockedAccount
import com.mobilegh.data.Session
import com.mobilegh.i18n.tr
import com.mobilegh.i18n.trf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalFocusManager
import com.mobilegh.ui.components.CompactSearchField
import com.mobilegh.ui.components.EmptyState
import com.mobilegh.ui.components.FieldAction
import com.mobilegh.ui.components.HDivider
import com.mobilegh.ui.components.verticalScrollWithBar
import com.mobilegh.nav.LocalNav
import com.mobilegh.nav.Screen
import com.mobilegh.nav.rememberLoader
import com.mobilegh.ui.components.Avatar
import com.mobilegh.ui.components.Card
import com.mobilegh.ui.components.GhButton
import com.mobilegh.ui.components.GhDialog
import com.mobilegh.ui.components.GhField
import com.mobilegh.ui.components.InlineError
import com.mobilegh.ui.components.Loading
import com.mobilegh.ui.components.Oc
import com.mobilegh.ui.components.Page
import com.mobilegh.ui.components.Pill
import com.mobilegh.ui.components.rememberCtx
import com.mobilegh.ui.components.toast
import com.mobilegh.ui.components.openBrowser
import com.mobilegh.ui.theme.Gh
import kotlinx.coroutines.launch

@Composable
fun AccountEmailsScreen() {
    val loader = rememberLoader("account-emails") { AccountExtras.emails(it) }
    val scope = rememberCoroutineScope()
    val ctx = rememberCtx()
    var add by remember { mutableStateOf(false) }
    var newEmail by remember { mutableStateOf("") }
    var remove by remember { mutableStateOf<AccountEmail?>(null) }
    Page(tr("账号邮箱")) { pad ->
        Column(Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
            GhButton(tr("添加新邮箱"), primary = true, onClick = { add = true })
            Spacer(Modifier.height(12.dp))
            when {
                loader.loading && loader.data == null -> Loading(Modifier.fillMaxWidth().height(100.dp))
                loader.error != null && loader.data == null && loader.httpErrorCode != 403 -> InlineError(loader.error!!, Modifier.fillMaxWidth()) { loader.load(true) }
                loader.httpErrorCode == 403 -> Text(tr("管理账号邮箱需要 user:email 权限。请重新授权。"), color = Gh.c.fgMuted)
                loader.data.orEmpty().isEmpty() -> Text(tr("还没有添加邮箱"), color = Gh.c.fgMuted)
                else -> loader.data.orEmpty().forEach { email -> EmailRow(email, onDelete = { if (!email.primary) remove = email }, onVisibility = { visibility ->
                    scope.launch { runCatching { AccountExtras.setEmailVisibility(visibility) }.onSuccess { loader.load(true) }.onFailure { ctx.toast(it.message ?: tr("操作失败")) } }
                }) }
            }
        }
    }
    if (add) GhDialog(tr("添加新邮箱"), { add = false }, confirm = tr("添加"), confirmEnabled = newEmail.isNotBlank(), onConfirm = {
        val value = newEmail.trim()
        if (value.isNotBlank()) scope.launch { runCatching { AccountExtras.addEmail(value) }.onSuccess { loader.load(true); add = false; newEmail = "" }.onFailure { ctx.toast(it.message ?: tr("操作失败")) } }
    }) {
        GhField(newEmail, { newEmail = it }, tr("新邮箱地址"))
    }
    remove?.let { email -> GhDialog(tr("移除邮箱"), { remove = null }, confirm = tr("移除"), danger = true, onConfirm = {
        remove = null
        scope.launch { runCatching { AccountExtras.deleteEmail(email.email) }.onSuccess { loader.load(true) }.onFailure { ctx.toast(it.message ?: tr("操作失败")) } }
    }) { Text(trf("从 GitHub 账号移除 {0}？", email.email), color = Gh.c.fg) } }
}

@Composable
private fun EmailRow(email: AccountEmail, onDelete: () -> Unit, onVisibility: (String) -> Unit) {
    Card(Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(email.email, Modifier.weight(1f), color = Gh.c.fg)
                if (email.primary) Pill(tr("主邮箱"), Gh.c.accent)
                if (email.verified) Pill(tr("已验证"), Gh.c.success, Modifier.padding(start = 4.dp))
            }
            Text(if (email.visibility.equals("public", true)) tr("公开") else tr("私有"), color = Gh.c.fgMuted, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
                if (email.primary) {
                    GhButton(if (email.visibility.equals("public", true)) tr("设为私有") else tr("设为公开"), onClick = { onVisibility(if (email.visibility.equals("public", true)) "private" else "public") })
                }
                if (!email.primary) GhButton(tr("移除"), danger = true, onClick = onDelete)
            }
        }
    }
}

@Composable
fun BlockedUsersScreen() {
    val loader = rememberLoader("blocked-users") { AccountExtras.blockedUsers(it) }
    val nav = LocalNav.current
    val scope = rememberCoroutineScope(); val ctx = rememberCtx()
    val focus = LocalFocusManager.current
    var query by rememberSaveable { mutableStateOf("") }
    var remove by remember { mutableStateOf<BlockedAccount?>(null) }
    Page(tr("屏蔽名单")) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            val all = loader.data.orEmpty()
            val q = query.trim().removePrefix("@")
            val filtered = remember(all, q) {
                if (q.isEmpty()) all else all.filter { it.login.contains(q, ignoreCase = true) }
            }
            if (all.isNotEmpty()) {
                CompactSearchField(
                    query, { query = it }, tr("搜索用户名或姓名"),
                    Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    onSearch = { focus.clearFocus() },
                ) {
                    if (query.isNotEmpty()) FieldAction(R.drawable.oc_x, tr("清空搜索")) { query = "" }
                }
                HDivider()
            }
            Column(Modifier.weight(1f).fillMaxWidth().verticalScrollWithBar().padding(16.dp)) {
                when {
                    loader.loading && loader.data == null -> Loading(Modifier.fillMaxWidth().height(100.dp))
                    loader.error != null && loader.data == null && loader.httpErrorCode != 403 -> InlineError(loader.error!!, Modifier.fillMaxWidth()) { loader.load(true) }
                    loader.httpErrorCode == 403 -> EmptyState(tr("你没有管理屏蔽名单的权限。"), R.drawable.oc_lock, Modifier.fillMaxWidth().padding(vertical = 32.dp))
                    all.isEmpty() -> EmptyState(tr("还没有屏蔽任何人"), R.drawable.oc_people, Modifier.fillMaxWidth().padding(vertical = 32.dp))
                    filtered.isEmpty() -> EmptyState(tr("无匹配结果"), R.drawable.oc_people, Modifier.fillMaxWidth().padding(vertical = 32.dp))
                    else -> filtered.forEach { user ->
                        Card(Modifier.fillMaxWidth().padding(vertical = 5.dp)) { Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                            Avatar(user.avatarUrl, 34.dp, Modifier.clickable { nav.push(Screen.Profile(user.login)) })
                            Text(user.login, Modifier.weight(1f).padding(horizontal = 10.dp).clickable { nav.push(Screen.Profile(user.login)) }, color = Gh.c.fg)
                            GhButton(tr("解除屏蔽"), danger = true, onClick = { remove = user })
                        } }
                    }
                }
            }
        }
    }
    remove?.let { user -> GhDialog(tr("解除屏蔽"), { remove = null }, confirm = tr("解除屏蔽"), danger = true, onConfirm = {
        remove = null
        scope.launch { runCatching { AccountExtras.unblock(user.login) }.onSuccess { loader.load(true) }.onFailure { ctx.toast(it.message ?: tr("操作失败")) } }
    }) { Text(trf("要解除对 {0} 的屏蔽吗？", user.login), color = Gh.c.fg) } }
}

@Composable
fun InstalledAppsScreen() {
    val loader = rememberLoader("installed-apps") { AccountExtras.installations(it) }
    val ctx = rememberCtx()
    Page(tr("已安装的 GitHub 应用")) { pad ->
        Column(Modifier.padding(pad).fillMaxSize().verticalScrollWithBar().padding(16.dp)) {
            when {
                loader.loading && loader.data == null -> Loading(Modifier.fillMaxWidth().height(100.dp))
                loader.error != null && loader.data == null && loader.httpErrorCode != 403 -> InlineError(loader.error!!, Modifier.fillMaxWidth()) { loader.load(true) }
                loader.httpErrorCode == 403 -> Text(tr("当前令牌无权查看已安装的 GitHub 应用。"), color = Gh.c.fgMuted)
                loader.data.orEmpty().isEmpty() -> Text(tr("还没有安装 GitHub 应用"), color = Gh.c.fgMuted)
                else -> loader.data.orEmpty().forEach { installation -> InstallationRow(installation, ctx) }
            }
        }
    }
}

@Composable
private fun InstallationRow(installation: AppInstallation, ctx: android.content.Context) {
    Card(Modifier.fillMaxWidth().padding(vertical = 5.dp).clickable { installation.htmlUrl?.let(ctx::openBrowser) }) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Avatar(installation.account?.avatarUrl, 36.dp)
            Column(Modifier.weight(1f).padding(start = 10.dp)) {
                Text(installation.appSlug.orEmpty().ifBlank { tr("GitHub App") }, color = Gh.c.fg)
                Text(installation.account?.login.orEmpty(), color = Gh.c.fgMuted, fontSize = 12.sp)
                val repositories = when (installation.repositorySelection) {
                    "all" -> tr("所有仓库")
                    "selected" -> tr("仅选定的仓库")
                    else -> installation.repositorySelection
                }
                Text(trf("可访问的仓库：{0}", repositories), color = Gh.c.fgMuted, fontSize = 12.sp)
            }
            if (installation.suspendedAt != null) Pill(tr("已暂停"), Gh.c.attention)
            else Oc(R.drawable.oc_link, Gh.c.fgMuted)
        }
    }
}
