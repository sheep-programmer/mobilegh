package com.mobilegh.ui.screens

import com.mobilegh.ui.components.GhSpinner
import com.mobilegh.ui.components.ApprovalSettingsRows
import com.mobilegh.ui.components.verticalScrollWithBar
import com.mobilegh.data.AppLock
import com.mobilegh.ui.components.Biometrics
import com.mobilegh.ui.components.findFragmentActivity
import com.mobilegh.ui.components.InlineError
import com.mobilegh.ui.components.RadioRow

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mobilegh.BuildConfig
import com.mobilegh.R
import com.mobilegh.ui.components.LinkDefaultRow
import com.mobilegh.data.Api
import com.mobilegh.data.AppLog
import com.mobilegh.data.BillingUsage
import com.mobilegh.data.BillingWebReader
import com.mobilegh.data.DeviceAuth
import com.mobilegh.data.Downloads
import com.mobilegh.data.GitHub
import com.mobilegh.data.GitHubSession
import com.mobilegh.data.CdnNode
import com.mobilegh.data.Net
import com.mobilegh.data.NodeType
import com.mobilegh.data.ProxyMode
import com.mobilegh.data.AccentStyle
import com.mobilegh.data.Session
import com.mobilegh.data.SettingsBackup
import com.mobilegh.data.SettingsBackupCodec
import com.mobilegh.data.SettingsBackupPayload
import com.mobilegh.data.Totp
import com.mobilegh.data.Update
import com.mobilegh.data.canManageBlocks
import com.mobilegh.data.canReadAnyDeveloperKeys
import com.mobilegh.data.canReadEmails
import com.mobilegh.data.canReadInstalledApps
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.mobilegh.nav.LocalNav
import com.mobilegh.nav.Screen
import com.mobilegh.nav.rememberLoader
import com.mobilegh.ui.components.Avatar
import com.mobilegh.ui.components.Card
import com.mobilegh.ui.components.GitHubWebLogin
import com.mobilegh.ui.components.MenuIcon
import com.mobilegh.ui.components.Dropdown
import com.mobilegh.ui.components.GhButton
import com.mobilegh.ui.components.GhDialog
import com.mobilegh.ui.components.GhField
import com.mobilegh.ui.components.GhTooltip
import com.mobilegh.ui.components.HDivider
import com.mobilegh.ui.components.MenuAction
import com.mobilegh.ui.components.MenuRow
import com.mobilegh.ui.components.MenuGroup
import com.mobilegh.ui.components.MoreMenu
import com.mobilegh.ui.components.Oc
import com.mobilegh.ui.components.OcButton
import com.mobilegh.ui.components.Page
import com.mobilegh.ui.components.Pill
import com.mobilegh.ui.components.SectionActionChip
import com.mobilegh.ui.components.SectionTitle
import com.mobilegh.ui.components.Segmented
import com.mobilegh.ui.components.SwitchRow
import com.mobilegh.ui.components.pressScale
import com.mobilegh.ui.components.copy
import com.mobilegh.ui.components.openBrowser
import com.mobilegh.ui.components.rememberCtx
import com.mobilegh.ui.components.toast
import com.mobilegh.ui.theme.DarkGh
import com.mobilegh.ui.theme.Gh
import com.mobilegh.ui.theme.GhColors
import com.mobilegh.ui.theme.LightGh
import com.mobilegh.ui.theme.withAccent
import com.mobilegh.i18n.tr
import com.mobilegh.i18n.trf

// ======================= 两步验证（TOTP） =======================

/**
 * 存本账号的 TOTP 密钥后，登录时验证器这一步会自动填码——不用再掏第二台设备。
 * 密钥经 Keystore 加密存本机，只在本机算码。
 */
@Composable
private fun TwoFactorSection() {
    val nav = LocalNav.current
    SectionTitle(tr("两步验证"))
    MenuGroup {
        ApprovalSettingsRows()
        MenuRow(R.drawable.oc_shield_lock, tr("验证器账号"), count = Session.totpAccounts().size.takeIf { it > 0 }) {
            nav.push(Screen.Authenticator)
        }
        MenuRow(R.drawable.oc_organization, tr("组织访问诊断")) { nav.push(Screen.OrgDiagnostics) }
    }
}

// ======================= 设置 =======================

/** 应用锁：开关本身（开启和关闭）都需要先通过一次系统验证 */
@Composable
private fun AppLockSection() {
    val g = Gh.c
    val ctx = rememberCtx()
    var pickTimeout by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    fun toggle(on: Boolean) {
        val activity = ctx.findFragmentActivity() ?: return
        error = null
        if (!Biometrics.available(ctx)) {
            if (on) error = tr("请先设置锁屏密码，或在系统设置里录入指纹或面容。") else AppLock.setLockEnabled(false)
            return
        }
        Biometrics.authenticate(
            activity, if (on) tr("开启应用锁") else tr("关闭应用锁"), tr("验证身份以更改设置"),
            onSuccess = {
                AppLock.setLockEnabled(on)
                ctx.toast(if (on) tr("应用锁已开启") else tr("应用锁已关闭"))
            },
            onError = { error = it },
        )
    }

    SectionTitle(tr("应用锁"))
    MenuGroup {
        SwitchRow(tr("启动时需要验证"), tr("使用指纹、面容或锁屏密码保护 MobileGH"), AppLock.enabled) { toggle(it) }
        if (AppLock.enabled) {
            MenuRow(R.drawable.oc_clock, tr("离开后重新锁定"), value = AppLock.timeouts[AppLock.timeoutIndex].second) { pickTimeout = true }
        }
    }
    error?.let { InlineError(it, Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) }

    if (pickTimeout) GhDialog(tr("离开后重新锁定"), { pickTimeout = false }) {
        Column {
            AppLock.timeouts.forEachIndexed { i, (_, label) ->
                RadioRow(i == AppLock.timeoutIndex, label, if (i == 0) tr("每次回到应用都需要验证") else trf("离开应用超过 {0} 后再次验证", label)) {
                    AppLock.setTimeout(i)
                    pickTimeout = false
                }
            }
        }
    }
}

/** 设置的页面：先是一张分类清单，每个分类再进入自己的子页，不再把所有选项堆在一个长页面里 */
private enum class SettingsPage {
    Home, Appearance, Translation, Security, TwoFactor, Network, Quota, Storage, Developer, About;
    val title: String get() = when (this) {
        Home -> tr("设置")
        Appearance -> tr("外观与语言")
        Translation -> tr("翻译")
        Security -> tr("安全与隐私")
        TwoFactor -> tr("两步验证与数字审批")
        Network -> tr("网络与加速")
        Quota -> tr("Token 与 API 配额")
        Storage -> tr("存储与诊断")
        Developer -> tr("开发者设置")
        About -> tr("关于与更新")
    }
}

@Composable
fun SettingsScreen() {
    val g = Gh.c
    val nav = LocalNav.current
    val ctx = rememberCtx()
    val translations = com.mobilegh.ui.components.LocalTranslationCache.current
    var page by rememberSaveable { mutableStateOf(SettingsPage.Home) }
    var addNode by remember { mutableStateOf(false) }
    var apiDialog by remember { mutableStateOf(false) }
    var loginDialog by remember { mutableStateOf(false) }
    var showUpdate by remember { mutableStateOf(false) }

    androidx.activity.compose.BackHandler(enabled = page != SettingsPage.Home) { page = SettingsPage.Home }
    Page(
        page.title,
        onBack = if (page != SettingsPage.Home) ({ page = SettingsPage.Home }) else null,
        showTranslateButton = page != SettingsPage.Translation,
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize().verticalScrollWithBar()) {
            when (page) {
                SettingsPage.Home -> SettingsHome(open = { page = it })
                SettingsPage.Appearance -> AppearanceSettings(openTranslation = { page = SettingsPage.Translation })
                SettingsPage.Translation -> {
                    val quickTranslate = com.mobilegh.ui.components.LocalQuickTranslate.current
                    TranslationSettingsPageContent(
                        onOpenQuickTranslate = quickTranslate?.let { open -> { open("") } },
                    )
                }
                SettingsPage.Security -> {
                    val developerKeysVisible = canReadAnyDeveloperKeys(Session.grantedScopes)
                    val emailsVisible = canReadEmails(Session.grantedScopes)
                    val blocksVisible = canManageBlocks(Session.grantedScopes)
                    val installedAppsVisible = canReadInstalledApps(Session.token, Session.grantedScopes)
                    if (Session.token != null && !Session.authExpired &&
                        (developerKeysVisible || emailsVisible || blocksVisible || installedAppsVisible)) MenuGroup {
                        if (developerKeysVisible) MenuRow(R.drawable.oc_key, tr("SSH 与 GPG 密钥"), g.accent) { nav.push(Screen.DeveloperKeys) }
                        if (emailsVisible) MenuRow(R.drawable.oc_mail, tr("账号邮箱"), g.accent) { nav.push(Screen.AccountEmails) }
                        if (blocksVisible) MenuRow(R.drawable.oc_person, tr("屏蔽的用户"), g.danger) { nav.push(Screen.BlockedUsers) }
                        if (installedAppsVisible) MenuRow(R.drawable.oc_apps, tr("已安装的 GitHub Apps"), g.done) { nav.push(Screen.InstalledApps) }
                    }
                    LoginLifetimeSection()
                    AppLockSection()
                    NotificationScheduleSection()
                    SectionTitle(tr("桌面小组件"))
                    MenuGroup {
                        SwitchRow(tr("隐藏通知详情"), tr("桌面只显示未读数，隐藏仓库名和通知标题。应用锁无法保护桌面内容。"),
                            com.mobilegh.data.WidgetStore.hideInboxDetails) { com.mobilegh.data.WidgetStore.changeInboxPrivacy(it) }
                    }
                    SectionTitle(tr("剪贴板"))
                    MenuGroup {
                        SwitchRow(
                            tr("剪贴板链接提示"),
                            tr("回到应用时检测剪贴板中的 GitHub 链接，关闭后不再读取剪贴板。"),
                            Session.clipboardLinkPrompt,
                        ) { Session.chooseClipboardLinkPrompt(it) }
                        if (Session.clipboardLinkPrompt) {
                            SwitchRow(
                                tr("重复提示相同链接"),
                                tr("关闭时，同一条剪贴板链接只提示一次；开启后，每次切回应用都会再次提示。"),
                                Session.clipboardRepeatPrompt,
                            ) { Session.chooseClipboardRepeatPrompt(it) }
                        }
                    }
                }
                SettingsPage.TwoFactor -> TwoFactorSection()
                SettingsPage.Network -> NetworkSection(onAdd = { addNode = true }, onApi = { apiDialog = true }, onLogin = { loginDialog = true })
                SettingsPage.Quota -> QuotaSection()
                SettingsPage.Storage -> {
                    SectionTitle(tr("存储"))
                    MenuGroup {
                        SwitchRow(
                            tr("优先使用安卓原生文件选择器"),
                            tr("上传文件、选择目录或附加任意文件时优先拉起安卓原生「文件」（DocumentsUI）；当前设备不可用时自动回退到系统默认选择器。"),
                            Session.preferNativeFilePicker,
                        ) { Session.choosePreferNativeFilePicker(it) }
                        val threadChoices = com.mobilegh.data.SegmentPlan.THREAD_CHOICES
                        val threadLabels = threadChoices.map { trf("{0} 线程", it) }
                        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                            MenuIcon(R.drawable.oc_download, Gh.c.attention)
                            Spacer(Modifier.width(14.dp))
                            Column(Modifier.weight(1f)) {
                                Text(tr("下载线程数"), fontSize = 15.sp, color = Gh.c.fg)
                                Text(tr("每个文件可同时使用的连接数。选 1 时只用一条连接。"), fontSize = 12.sp, color = Gh.c.fgMuted)
                            }
                            Dropdown(
                                threadLabels[threadChoices.indexOf(Downloads.threads).coerceAtLeast(0)],
                                threadLabels,
                                { Downloads.changeThreads(threadChoices[it]) },
                            )
                        }
                        MenuRow(R.drawable.oc_download, tr("下载记录"), count = Downloads.activeCount.takeIf { it > 0 }) { Downloads.showHistory = true }
                        MenuRow(R.drawable.oc_log, tr("日志与诊断"), value = AppLog.entryCount.toString() + tr(" 条")) { nav.push(Screen.Logs) }
                        MenuRow(R.drawable.oc_trash, tr("清除缓存")) {
                            Api.clearCache()
                            translations?.clear()
                            com.mobilegh.data.TranslationEngine.invalidateCaches()
                            com.mobilegh.data.BrowseCache.clear()
                            com.mobilegh.data.ImageFetch.clearCache()
                            com.mobilegh.ui.components.Images.clearCache()
                            ctx.cacheDir.listFiles()?.filter { it.name != "http" }?.forEach { it.deleteRecursively() }
                            ctx.toast(tr("缓存已清除"))
                        }
                    }
                    SettingsBackupSection()
                }
                SettingsPage.Developer -> {
                    SectionTitle(tr("日志与诊断"))
                    MenuGroup {
                        SwitchRow(
                            tr("自动清理日志"),
                            if (AppLog.autoCleanup) trf("保留最近 {0} 条日志，自动删除更早的记录。", AppLog.RETAINED_ENTRIES)
                            else trf("日志会一直保留。重新开启后，只保留最近 {0} 条。", AppLog.RETAINED_ENTRIES),
                            AppLog.autoCleanup, onChange = AppLog::changeAutoCleanup,
                        )
                        MenuRow(R.drawable.oc_log, tr("查看日志"), value = AppLog.entryCount.toString() + tr(" 条")) { nav.push(Screen.Logs) }
                    }
                }
                SettingsPage.About -> {
                    val available = Update.available
                    SectionTitle("MobileGH")
                    MenuGroup {
                        MenuRow(
                            R.drawable.oc_download,
                            tr("检查更新"),
                            value = when {
                                Update.checking -> tr("检查中…")
                                available != null -> trf("有新版 v{0}", available.version)
                                else -> "v${BuildConfig.VERSION_NAME}"
                            },
                        ) { showUpdate = true }
                        LinkDefaultRow()
                        MenuRow(R.drawable.oc_mark_github, tr("MobileGH 源码"), value = "v${BuildConfig.VERSION_NAME}") { nav.push(Screen.Repo("sheep-programmer", "mobilegh")) }
                    }
                    SectionTitle(tr("GitHub 账号设置"))
                    MenuGroup {
                        MenuRow(R.drawable.oc_link_external, tr("管理 GitHub Token")) { GitHubWebLogin.request(tr("管理 GitHub Token"), "https://github.com/settings/tokens") }
                        MenuRow(R.drawable.oc_shield_lock, tr("已授权的 OAuth 应用")) { GitHubWebLogin.request(tr("已授权的 OAuth 应用"), "https://github.com/settings/applications") }
                        MenuRow(R.drawable.oc_bell, tr("GitHub 通知设置")) { GitHubWebLogin.request(tr("GitHub 通知设置"), "https://github.com/settings/notifications") }
                    }
                }
            }
            Spacer(Modifier.height(32.dp))
        }
    }

    if (addNode) {
        var name by remember { mutableStateOf("") }
        var url by remember { mutableStateOf("https://") }
        GhDialog(tr("添加自定义加速节点"), { addNode = false }, confirm = tr("添加"), confirmEnabled = url.length > 10, onConfirm = {
            if (Net.addCustom(name, url)) { addNode = false; ctx.toast(tr("已添加，正在测速")) } else ctx.toast(tr("地址必须以 https:// 开头"))
        }) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(tr("填写 gh-proxy 的地址。访问时会把它加在 GitHub 原始链接前。"), fontSize = 13.sp, color = g.fgMuted)
                GhField(name, { name = it }, tr("名称（可选）"))
                GhField(url, { url = it }, tr("前缀地址，如 https://gh-proxy.org/"))
            }
        }
    }

    if (apiDialog) {
        var url by remember { mutableStateOf(Net.apiProxy) }
        var apiError by remember { mutableStateOf<String?>(null) }
        GhDialog(tr("API 反向代理（高级）"), { apiDialog = false }, confirm = tr("保存"), onConfirm = {
            // Token 会发往这个地址：地址不合法（尤其是 http://）时不保存，原因显示在弹窗里
            val problem = Net.apiProxyError(url)
            if (problem != null) { apiError = problem; return@GhDialog }
            apiDialog = false
            Net.setApi(url)
            ctx.toast(if (url.isBlank()) tr("已恢复官方 API") else tr("已启用 API 代理"))
        }) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                ProxyWarning(tr("代理能看到你的 Token 和所有 API 请求。请勿使用公共代理。"))
                Text(tr("只填自己部署的 HTTPS 地址。留空使用 api.github.com。"),
                    fontSize = 13.sp, lineHeight = 19.sp, color = g.fgMuted)
                GhField(url, { url = it; apiError = null }, tr("代理地址"), placeholder = "https://gh-api.example.workers.dev")
                apiError?.let { InlineError(it) }
            }
        }
    }

    if (loginDialog) {
        var url by remember { mutableStateOf(Net.loginProxy) }
        var loginError by remember { mutableStateOf<String?>(null) }
        GhDialog(tr("登录地址（高级）"), { loginDialog = false }, confirm = tr("保存"), onConfirm = {
            // 登录请求会经过该地址：地址不合法时不保存，原因显示在弹窗里
            val problem = Net.loginProxyError(url)
            if (problem != null) { loginError = problem; return@GhDialog }
            loginDialog = false
            Net.setLogin(url)
            ctx.toast(if (url.isBlank()) tr("已恢复默认登录地址") else tr("已启用自定义登录地址"))
        }) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                ProxyWarning(tr("设备码登录会经过这个地址。请只填自己部署的 HTTPS 域名。"))
                Text(tr("留空使用 github.com。网页授权和其他 API 请求不受影响。"),
                    fontSize = 13.sp, lineHeight = 19.sp, color = g.fgMuted)
                GhField(url, { url = it; loginError = null }, tr("登录地址"), placeholder = "https://login.example.workers.dev")
                loginError?.let { InlineError(it) }
                SectionActionChip(tr("恢复默认")) {
                    loginDialog = false
                    Net.setLogin("")
                    ctx.toast(tr("已恢复默认登录地址"))
                }
            }
        }
    }

    if (showUpdate) UpdateDialog(onDismiss = { showUpdate = false })
}

@Composable
private fun ProxyWarning(message: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Oc(R.drawable.oc_alert, Gh.c.attention, 18.dp)
        Text(message, Modifier.weight(1f), fontSize = 14.sp, lineHeight = 20.sp, color = Gh.c.fg)
    }
}

/** 设置首页：账号 + 分类入口 + 退出登录 */
@Composable
private fun SettingsHome(open: (SettingsPage) -> Unit) {
    val g = Gh.c
    val nav = LocalNav.current

    // 只有当前账号能根据实际 API 响应判断授权是否过期。
    val curLogin = Session.login
    val accountList = Session.accounts.toList()
    var confirmRemoveLogin by remember { mutableStateOf<String?>(null) }
    if (accountList.isNotEmpty()) {
        val viewer = rememberLoader("settings_viewer") { GitHub.viewer(false) }.data
        Card(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp).padding(top = 14.dp),
        ) {
            Column(Modifier.fillMaxWidth()) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        trf("登录账号（{0}）", accountList.size),
                        Modifier.weight(1f).padding(end = 8.dp),
                        fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = g.fg,
                    )
                    SectionActionChip(tr("添加账号")) { nav.push(Screen.Login) }
                }
                accountList.forEach { acc ->
                    val isCurrent = acc.login == curLogin
                    HDivider()
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable {
                                if (isCurrent) nav.push(Screen.Me) else Session.switchTo(acc.login)
                            }
                            .padding(start = 14.dp, end = 6.dp, top = 12.dp, bottom = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Avatar(acc.avatarUrl, 40.dp)
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                val displayName = if (isCurrent) viewer?.name?.takeIf { it.isNotBlank() && !it.equals(acc.login, true) } else null
                                Text(
                                    if (displayName != null) "$displayName (@${acc.login})" else "@${acc.login}",
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 14.sp,
                                    color = g.fg,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false),
                                )
                                if (isCurrent && accountList.size > 1) {
                                    Pill(tr("当前"), g.accent)
                                }
                            }
                            if (showExpiredAuthorization(isCurrent, Session.authExpired)) {
                                Text(tr("授权已过期"), Modifier.clickable { nav.push(Screen.Reauthorize) }.padding(vertical = 4.dp),
                                    fontSize = 13.sp, color = g.danger)
                            }
                        }
                        MoreMenu(
                            buildList {
                                if (isCurrent) {
                                    add(MenuAction(tr("查看个人主页"), icon = R.drawable.oc_person) { nav.push(Screen.Me) })
                                    add(MenuAction(tr("重新登录并授权"), icon = R.drawable.oc_mark_github) { nav.push(Screen.Reauthorize) })
                                    add(MenuAction(tr("退出此账号"), danger = true, icon = R.drawable.oc_sign_out) {
                                        confirmRemoveLogin = acc.login
                                    })
                                } else {
                                    add(MenuAction(tr("切换到此账号"), icon = R.drawable.oc_sync) { Session.switchTo(acc.login) })
                                    add(MenuAction(tr("查看个人主页"), icon = R.drawable.oc_person) { nav.push(Screen.Profile(acc.login)) })
                                    add(MenuAction(tr("移除此账号"), danger = true, icon = R.drawable.oc_trash) {
                                        confirmRemoveLogin = acc.login
                                    })
                                }
                            },
                        )
                    }
                }
            }
        }
    }
    confirmRemoveLogin?.let { target ->
        val isTargetCurrent = target == curLogin
        val title = if (isTargetCurrent) tr("退出当前账号？") else tr("移除已保存账号？")
        val confirmText = if (isTargetCurrent) tr("退出") else tr("移除")
        GhDialog(
            title = title,
            onDismiss = { confirmRemoveLogin = null },
            confirm = confirmText,
            danger = true,
            onConfirm = {
                confirmRemoveLogin = null
                Session.removeAccount(target)
            },
        ) {
            Text(
                if (isTargetCurrent && accountList.size > 1) {
                    trf("退出 @{0} 后，会切换到下一个已登录的账号。", target)
                } else if (isTargetCurrent) {
                    trf("会从这台设备移除 @{0} 的登录信息，并返回登录页。", target)
                } else {
                    trf("只会从这台设备上移除 @{0} 的登录信息。", target)
                },
                color = g.fg, fontSize = 14.sp, lineHeight = 20.sp,
            )
        }
    }
    SectionTitle(tr("显示与阅读"))
    MenuGroup {
        MenuRow(R.drawable.oc_sun, tr("外观与语言"), g.accent, value = themeName() + " · " + languageName()) { open(SettingsPage.Appearance) }
        MenuRow(
            R.drawable.oc_translate,
            tr("翻译"),
            g.accent,
            value = if (!Session.translateDocuments) tr("全局翻译已关闭") else
                com.mobilegh.data.TranslationEngine.shortProviderLabel(com.mobilegh.data.TranslationEngine.provider) +
                " · " + com.mobilegh.data.TranslationEngine.modeLabel(com.mobilegh.data.TranslationEngine.defaultDisplayMode),
        ) { open(SettingsPage.Translation) }
    }
    SectionTitle(tr("账号安全"))
    MenuGroup {
        MenuRow(
            R.drawable.oc_lock,
            tr("安全与隐私"),
            g.done,
            value = if (AppLock.enabled) tr("应用锁已开启") else tr("应用锁已关闭"),
        ) { open(SettingsPage.Security) }
        MenuRow(R.drawable.oc_shield_lock, tr("两步验证与数字审批"), g.success, count = Session.totpAccounts().size.takeIf { it > 0 }) { open(SettingsPage.TwoFactor) }
    }
    SectionTitle(tr("网络与权限"))
    MenuGroup {
        MenuRow(
            R.drawable.oc_globe,
            tr("网络与加速"),
            g.attention,
            value = trf("文件 {0} · 下载 {1}", accelerationModeLabels()[Net.rawMode.coerceIn(0, 2)],
                accelerationModeLabels()[Net.downloadMode.coerceIn(0, 2)]),
        ) { open(SettingsPage.Network) }
        MenuRow(R.drawable.oc_key, tr("Token 与 API 配额"), g.severe) { open(SettingsPage.Quota) }
    }
    SectionTitle(tr("应用"))
    MenuGroup {
        MenuRow(R.drawable.oc_log, tr("存储与诊断"), g.fgMuted,
            value = trf("{0} 条日志", AppLog.entryCount)) { open(SettingsPage.Storage) }
        MenuRow(R.drawable.oc_code, tr("开发者设置"), g.fgMuted) { open(SettingsPage.Developer) }
        MenuRow(
            R.drawable.oc_info, tr("关于与更新"), g.accent,
            value = "v${BuildConfig.VERSION_NAME}" + if (Update.available != null) " (${tr("有新版")})" else "",
        ) { open(SettingsPage.About) }
    }
    if (curLogin != null) {
        Spacer(Modifier.height(18.dp))
        GhButton(tr("退出当前账号"), Modifier.padding(horizontal = 16.dp).fillMaxWidth(), danger = true, icon = R.drawable.oc_sign_out) {
            confirmRemoveLogin = curLogin
        }
    }
}

internal fun showExpiredAuthorization(isCurrent: Boolean, authExpired: Boolean) = isCurrent && authExpired

@Composable
private fun themeName() = listOf(tr("跟随系统"), tr("浅色"), tr("深色"))[Session.themeMode.coerceIn(0, 2)]

@Composable
private fun languageName() = when (com.mobilegh.i18n.I18n.choice) {
    com.mobilegh.i18n.AppLanguage.Chinese -> tr("简体中文")
    com.mobilegh.i18n.AppLanguage.English -> "English"
    com.mobilegh.i18n.AppLanguage.System -> tr("跟随系统")
}

/** 加速节点的三种模式：摘要和选项使用同一组文字，避免「自动加速」与「自动（推荐）」对不上 */
private fun accelerationModeLabels() = listOf(tr("自动（推荐）"), tr("手动选择"), tr("关闭"))

/** 外观与语言：主题、界面语言、代码换行 */
@Composable
private fun AppearanceSettings(openTranslation: () -> Unit) {
    val g = Gh.c
    val ctx = rememberCtx()
    SectionTitle(tr("主题"))
    ThemeSettingsCard()
    SectionTitle(tr("界面语言"))
    Card(Modifier.padding(horizontal = 16.dp)) {
        Column(Modifier.padding(12.dp)) {
            // 语言名用各自的文字显示，不随界面语言翻译
            Segmented(
                listOf(tr("简体中文"), "English", tr("跟随系统")), com.mobilegh.i18n.I18n.choice.ordinal, Modifier.fillMaxWidth(),
            ) { index ->
                val target = com.mobilegh.i18n.AppLanguage.entries[index]
                if (target != com.mobilegh.i18n.I18n.choice) {
                    com.mobilegh.i18n.I18n.select(target)
                    ctx.findFragmentActivity()?.recreate()
                }
            }
            Text(
                tr("选择「跟随系统」时，中文系统显示中文，其他语言显示英文。"),
                Modifier.padding(top = 8.dp), fontSize = 12.sp, lineHeight = 18.sp, color = g.fgMuted,
            )
        }
    }
    ReaderFontSettings()
    SectionTitle(tr("启动页"))
    Column(Modifier.padding(horizontal = 16.dp)) {
        val tabs = com.mobilegh.data.startupTabs
        Dropdown(Session.startupTab.title, tabs.map { it.title }, { Session.chooseStartupTab(tabs[it]) })
    }
    SectionTitle(tr("阅读"))
    MenuGroup {
        SwitchRow(tr("悬浮底栏"), tr("让内容在半透明的玻璃底栏下方滚动"), Session.floatingNavigation, onChange = Session::chooseFloatingNavigation)
        MenuRow(
            R.drawable.oc_translate,
            tr("翻译引擎与双语对照"),
            g.accent,
            value = com.mobilegh.data.TranslationEngine.shortProviderLabel(com.mobilegh.data.TranslationEngine.provider),
            onClick = openTranslation,
        )
        SwitchRow(tr("代码自动换行"), tr("查看源码和日志时自动折行"), Session.codeWrap) { Session.toggleWrap() }
        SwitchRow(tr("回到顶部按钮"), tr("向下滚动一屏后显示在右下角。"), Session.scrollToTopButton) { Session.chooseScrollToTopButton(it) }
    }
}

/** 明暗和强调色放在同一张卡片里：预览用固定的浅色/深色底，不跟着当前主题翻转。 */
@Composable
private fun ThemeSettingsCard() {
    val g = Gh.c
    val mode = Session.themeMode.coerceIn(0, 2)
    val styles = AccentStyle.entries
    Card(Modifier.padding(horizontal = 16.dp)) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(0 to tr("跟随系统"), 1 to tr("浅色"), 2 to tr("深色")).forEach { (value, label) ->
                    ThemeChoice(value, label, value == mode, Modifier.weight(1f)) { Session.setTheme(value) }
                }
            }
            HDivider()
            Text(tr("强调色"), fontSize = 13.sp, color = g.fg)
            Row(
                Modifier.fillMaxWidth().selectableGroup(),
                horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                styles.forEach { style ->
                    val color = withAccent(if (g.dark) DarkGh else LightGh, style).accent
                    val selected = style == Session.accentStyle
                    Box(
                        Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .selectable(selected = selected, role = Role.RadioButton) { Session.chooseAccentStyle(style) }
                            .semantics { contentDescription = tr(style.label) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            Modifier
                                .size(26.dp)
                                .border(if (selected) 1.5.dp else 1.dp, if (selected) g.fg else g.border, CircleShape)
                                .padding(if (selected) 4.dp else 0.dp)
                                .clip(CircleShape)
                                .background(color),
                        )
                    }
                }
            }
            Text(
                tr(Session.accentStyle.label),
                Modifier.align(Alignment.CenterHorizontally),
                fontSize = 12.sp,
                color = g.fgMuted,
            )
        }
    }
}

@Composable
private fun ThemeChoice(mode: Int, label: String, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val g = Gh.c
    val shape = RoundedCornerShape(6.dp)
    Column(
        modifier.selectable(selected = selected, role = Role.RadioButton, onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(72.dp)
                .border(if (selected) 1.5.dp else 1.dp, if (selected) g.accent else g.border, shape)
                .clip(shape),
        ) {
            when (mode) {
                1 -> MiniSurface(LightGh, Modifier.fillMaxSize())
                2 -> MiniSurface(DarkGh, Modifier.fillMaxSize())
                else -> Row(Modifier.fillMaxSize()) {
                    MiniSurface(LightGh, Modifier.weight(1f).fillMaxHeight())
                    MiniSurface(DarkGh, Modifier.weight(1f).fillMaxHeight())
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            label,
            fontSize = 12.sp,
            lineHeight = 15.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected) g.fg else g.fgMuted,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun MiniSurface(palette: GhColors, modifier: Modifier) {
    val accent = withAccent(palette, Session.accentStyle).accent
    Column(modifier.background(palette.canvas)) {
        Box(Modifier.fillMaxWidth().height(14.dp).background(palette.header))
        Column(Modifier.padding(horizontal = 6.dp, vertical = 7.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Box(Modifier.fillMaxWidth(0.72f).height(5.dp).clip(RoundedCornerShape(2.dp)).background(palette.fg.copy(alpha = 0.88f)))
            Box(Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)).background(palette.border))
            Box(Modifier.fillMaxWidth(0.52f).height(4.dp).clip(RoundedCornerShape(2.dp)).background(palette.borderMuted))
            Box(Modifier.width(22.dp).height(7.dp).clip(RoundedCornerShape(2.dp)).background(accent))
        }
    }
}

/** 登录时长：OAuth 授权有效期由 GitHub 决定，这里给出重新授权与检查入口 */
@Composable
private fun LoginLifetimeSection() {
    val g = Gh.c
    val nav = LocalNav.current
    val ctx = rememberCtx()
    SectionTitle(tr("登录时长"))
    MenuGroup {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                MenuIcon(R.drawable.oc_clock, g.success)
                Spacer(Modifier.width(14.dp))
                Text(tr("授权有效期"), Modifier.weight(1f), fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = g.fg)
                Pill(tr("由 GitHub 决定"), g.fgMuted)
            }
            Spacer(Modifier.height(8.dp))
            Text(
                tr("应用会自动更新 GitHub 允许续期的授权。GitHub 要求再次验证时，需要你本人确认。\n") +
                    tr("Token 按你在 GitHub 设置的日期到期。如果提前撤销了授权，需要重新登录。"),
                fontSize = 12.sp, lineHeight = 18.sp, color = g.fgMuted,
            )
        }
        MenuRow(R.drawable.oc_mark_github, tr("重新授权")) { nav.push(Screen.Reauthorize) }
        MenuRow(R.drawable.oc_link_external, tr("检查 OAuth 过期设置")) {
            val url = BuildConfig.GITHUB_CLIENT_SETTINGS_URL
            if (url.startsWith("https://github.com/")) GitHubWebLogin.request(tr("检查 OAuth 过期设置"), url)
            else ctx.openBrowser(url)
        }
    }
    Text(
        tr("只有 OAuth 应用所有者能修改。看到 Opt-in 表示已关闭固定到期时间。若显示 Opt-out，点它并验证身份即可关闭。"),
        Modifier.padding(horizontal = 20.dp, vertical = 6.dp), fontSize = 12.sp, lineHeight = 18.sp, color = g.fgMuted,
    )
}

/** Token 权限与 API 配额 */
@Composable
private fun QuotaSection() {
    val g = Gh.c
    val nav = LocalNav.current
    val rate = rememberLoader("rate") { GitHub.rateLimit() }
    val scopes = rememberLoader("scopes") { GitHub.tokenScopes() }
    SectionTitle(tr("Token 与 API 配额"))
    Card(Modifier.padding(horizontal = 16.dp)) {
        Column(Modifier.padding(14.dp)) {
            Text(tr("Token 权限"), fontSize = 13.sp, color = g.fgMuted)
            Text(
                scopes.data?.ifBlank { tr("细粒度 Token 不提供 scope 列表") } ?: if (scopes.loading) tr("加载中…") else tr("未知"),
                fontSize = 13.sp, fontFamily = FontFamily.Monospace, color = g.fg, modifier = Modifier.padding(top = 2.dp, bottom = 10.dp),
            )
            // 与应用所需权限比对，缺什么、影响什么、怎么补，一眼可见（细粒度 Token 无 scope 列表，不报缺失）
            val granted = DeviceAuth.parseScopes(scopes.data?.takeIf { it.isNotBlank() })
            LaunchedEffect(scopes.data) { if (granted != null) Session.applyScopes(granted) }
            val missingScopes = Session.missingScopes
            if (missingScopes.isNotEmpty()) {
                Text(trf("还缺 {0} 项权限，以下功能暂不可用", missingScopes.size), fontSize = 13.sp, fontWeight = FontWeight.Medium, color = g.attention)
                missingScopes.forEach {
                    Text("• $it：${DeviceAuth.scopeFeature(it)}", fontSize = 12.sp, color = g.fgMuted, modifier = Modifier.padding(top = 3.dp))
                }
                Spacer(Modifier.height(8.dp))
                SectionActionChip(tr("重新登录补齐权限")) { nav.push(Screen.Reauthorize) }
                Spacer(Modifier.height(4.dp))
            }
            val res = rate.data?.resources
            listOf("core" to "REST API", "graphql" to "GraphQL", "search" to tr("搜索")).forEach { (k, label) ->
                res?.get(k)?.let { r ->
                    com.mobilegh.ui.components.RatioRow(trf("{0} 剩余 {1}/{2}", label, r.remaining, r.limit), r.remaining, r.limit, if (r.remaining < r.limit / 10) g.danger else g.success)
                }
            }
            res?.get("core")?.let {
                Text(trf("重置时间：{0}", java.time.Instant.ofEpochSecond(it.reset).atZone(java.time.ZoneId.systemDefault()).toLocalTime().withNano(0)), fontSize = 12.sp, color = g.fgMuted)
            }
            Spacer(Modifier.height(8.dp))
            Text(tr("GitHub 确认缓存内容未变时，这次请求不计入主要 API 配额。"), fontSize = 12.sp, color = g.fgMuted)
        }
    }
    ActionsQuotaCard()
}

@Composable
internal fun ActionsQuotaCard() {
    val g = Gh.c
    val login = Session.login ?: return
    val billing = rememberLoader("billing:$login") { GitHub.billingUsage(login, it) }
    var webExtracted by remember(login) { mutableStateOf<BillingUsage?>(null) }
    var webExtractFailed by remember(login) { mutableStateOf(false) }
    var showDetailDialog by remember { mutableStateOf(false) }
    val viewer = rememberLoader("settings_viewer") { GitHub.viewer(false) }.data
    val planName = viewer?.plan?.name
    val data = webExtracted ?: billing.data

    SectionTitle(tr("Actions 与存储配额"))
    Card(Modifier.padding(horizontal = 16.dp, vertical = 2.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            when {
                billing.loading && data == null -> Text(tr("正在查询 Actions 和存储用量…"), fontSize = 13.sp, color = g.fgMuted)
                billing.error != null && data == null -> InlineError(billing.error!!) {
                    webExtracted = null; webExtractFailed = false; billing.refresh()
                }
                data?.needsWebSession == true || (data?.needsWebExtract == true && !GitHubSession.available && !GitHubSession.changing) -> {
                    Text(
                        data.unavailableReason ?: tr("验证当前账号后即可查看 Actions 和存储用量。"),
                        fontSize = 13.sp, color = g.fgMuted, lineHeight = 19.sp,
                    )
                    GhButton(tr("验证账号"), primary = true) {
                        GitHubWebLogin.verify() {
                            webExtracted = null
                            webExtractFailed = false
                            billing.refresh()
                        }
                    }
                }
                data?.needsWebExtract == true && !webExtractFailed -> {
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 8.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        GhSpinner(Modifier.size(16.dp), strokeWidth = 2.dp, color = g.accent)
                        Spacer(Modifier.width(8.dp))
                        Text(tr("正在查询 GitHub 用量…"), fontSize = 13.sp, color = g.fgMuted)
                    }
                    BillingWebExtractor(
                        planName = planName,
                        onExtracted = { webExtracted = it },
                        onFailed = { webExtractFailed = true },
                        onSignIn = { webExtracted = BillingUsage(needsWebSession = true) },
                    )
                }
                data?.needsWebExtract == true && webExtractFailed -> {
                    Text(tr("暂时查不到配额。请刷新，或打开「查看用量明细」核对。"), fontSize = 13.sp, color = g.fgMuted, lineHeight = 19.sp)
                }
                data != null -> {
                    data.actions?.let { a ->
                        val limit = a.includedMinutes.coerceAtLeast(1)
                        val remaining = (a.includedMinutes - a.totalMinutesUsed).coerceAtLeast(0)
                        com.mobilegh.ui.components.RatioRow(
                            trf("Actions 已用 {0}/{1} 分钟", a.totalMinutesUsed, a.includedMinutes),
                            remaining,
                            limit,
                            if (a.totalMinutesUsed >= a.includedMinutes && a.includedMinutes > 0) g.danger else g.accent,
                        )
                        if (a.minutesUsedBreakdown.isNotEmpty()) {
                            val detail = a.minutesUsedBreakdown.entries
                                .filter { it.value > 0 }
                                .joinToString("  ") { "${it.key}: ${it.value}m" }
                            if (detail.isNotEmpty()) {
                                Text(detail, fontSize = 12.sp, fontFamily = FontFamily.Monospace, color = g.fgMuted)
                            }
                        }
                        if (a.totalPaidMinutesUsed > 0) {
                            Text(trf("额外付费分钟：{0} 分钟", a.totalPaidMinutesUsed), fontSize = 12.sp, color = g.attention)
                        }
                    }
                    data.storage?.let { s ->
                        Text(
                            trf("预计使用 {0} GB 共享存储，本周期还剩 {1} 天", s.estimatedStorageForMonth, s.daysLeftInBillingCycle),
                            fontSize = 12.sp, color = g.fgMuted,
                        )
                    }
                    data.packages?.let { p ->
                        Text(
                            trf("Packages 流量：已用 {0}/{1} GB", p.totalGigabytesBandwidthUsed, p.includedGigabytesBandwidth),
                            fontSize = 12.sp, color = g.fgMuted,
                        )
                    }
                    data.unavailableReason?.let { reason ->
                        Text(reason, fontSize = 12.sp, color = g.fgMuted)
                    }
                }
            }
            val refreshRotate = remember { Animatable(0f) }
            LaunchedEffect(billing.loading) {
                if (billing.loading) {
                    refreshRotate.animateTo(
                        targetValue = refreshRotate.value + 360f,
                        animationSpec = infiniteRepeatable(
                            animation = tween(durationMillis = 800, easing = LinearEasing),
                            repeatMode = RepeatMode.Restart,
                        ),
                    )
                } else {
                    val mod = refreshRotate.value % 360f
                    if (mod > 1f) {
                        refreshRotate.animateTo(refreshRotate.value + (360f - mod), tween(220, easing = LinearEasing))
                    }
                    refreshRotate.snapTo(0f)
                }
            }
            Row(
                Modifier.fillMaxWidth().padding(top = 2.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                GhTooltip(tr("刷新配额")) {
                    Box(
                        Modifier
                            .pressScale(enabled = !billing.loading)
                            .clip(RoundedCornerShape(50))
                            .background(g.canvasSubtle)
                            .border(1.dp, g.border, RoundedCornerShape(50))
                            .clickable(enabled = !billing.loading) {
                                webExtracted = null
                                webExtractFailed = false
                                billing.refresh()
                            }
                            .padding(horizontal = 11.dp, vertical = 6.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Oc(
                            R.drawable.oc_sync,
                            g.accent,
                            15.dp,
                            Modifier.graphicsLayer { rotationZ = refreshRotate.value },
                        )
                    }
                }
                SectionActionChip(tr("查看用量明细")) { showDetailDialog = true }
            }
        }
    }
    if (showDetailDialog) {
        NativeBillingDetailDialog(
            login = login,
            usage = data,
            viewerDiskKb = viewer?.diskUsage,
            planName = planName ?: data?.planName,
            onDismiss = { showDetailDialog = false },
        )
    }
}

@Composable
private fun NativeBillingDetailDialog(
    login: String,
    usage: BillingUsage?,
    viewerDiskKb: Long?,
    planName: String?,
    onDismiss: () -> Unit,
) {
    val g = Gh.c
    val detailLoader = rememberLoader("billing-detail:$login") { GitHub.billingUsageDetail(login, true) }
    val items = detailLoader.data ?: usage?.items.orEmpty()

    GhDialog(
        title = tr("用量与计费明细"),
        onDismiss = onDismiss,
        confirm = tr("关闭"),
        onConfirm = onDismiss,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .heightIn(max = 440.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (!planName.isNullOrBlank() || viewerDiskKb != null) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(
                        trf("当前方案：{0}", planName?.uppercase() ?: "FREE"),
                        fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = g.fg,
                    )
                    viewerDiskKb?.let { kb ->
                        val sizeText = if (kb >= 1024) "${String.format(java.util.Locale.US, "%.1f", kb / 1024.0)} MB" else "$kb KB"
                        Text(trf("仓库占用：{0}", sizeText), fontSize = 12.sp, color = g.fgMuted)
                    }
                }
            }
            usage?.actions?.let { a ->
                val remaining = (a.includedMinutes - a.totalMinutesUsed).coerceAtLeast(0)
                com.mobilegh.ui.components.RatioRow(
                    trf("Actions 已用 {0}/{1} 分钟", a.totalMinutesUsed, a.includedMinutes),
                    remaining,
                    a.includedMinutes.coerceAtLeast(1),
                    if (a.totalMinutesUsed >= a.includedMinutes && a.includedMinutes > 0) g.danger else g.accent,
                )
            }
            usage?.packages?.let { p ->
                Text(
                    trf("Packages 流量：已用 {0}/{1} GB", p.totalGigabytesBandwidthUsed, p.includedGigabytesBandwidth),
                    fontSize = 12.sp, color = g.fgMuted,
                )
            }
            usage?.storage?.let { s ->
                Text(
                    trf("预计使用 {0} GB 共享存储，本周期还剩 {1} 天", s.estimatedStorageForMonth, s.daysLeftInBillingCycle),
                    fontSize = 12.sp, color = g.fgMuted,
                )
            }
            HDivider()
            Text(tr("本月计费条目"), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = g.fg)
            when {
                detailLoader.loading && items.isEmpty() -> Row(
                    Modifier.fillMaxWidth().padding(vertical = 8.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    GhSpinner(Modifier.size(15.dp), strokeWidth = 2.dp, color = g.accent)
                    Spacer(Modifier.width(8.dp))
                    Text(tr("正在读取计费明细…"), fontSize = 12.sp, color = g.fgMuted)
                }
                detailLoader.error != null && items.isEmpty() -> Text(
                    detailLoader.error!!, fontSize = 12.sp, color = g.danger,
                )
                items.isEmpty() -> Text(
                    tr("本月还没有计费用量记录。"),
                    fontSize = 12.sp, color = g.fgMuted, lineHeight = 18.sp,
                )
                else -> {
                    items.take(40).forEach { item ->
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .padding(vertical = 4.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(
                                    listOf(item.product, item.sku).filter { it.isNotBlank() }.distinct().joinToString("  "),
                                    fontSize = 13.sp, fontWeight = FontWeight.Medium, color = g.fg,
                                    modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    "${String.format(java.util.Locale.US, "%.2f", item.quantity)} ${item.unitType}",
                                    fontSize = 12.sp, fontFamily = FontFamily.Monospace, color = g.fgMuted,
                                )
                            }
                            val meta = buildList {
                                if (item.repositoryName.isNotBlank()) add(item.repositoryName)
                                if (item.date.isNotBlank()) add(item.date.take(10))
                                if (item.discountAmount > 0) add(trf("额度抵扣 \${0}", String.format(java.util.Locale.US, "%.2f", item.discountAmount)))
                                if (item.netAmount > 0) add(trf("实付 \${0}", String.format(java.util.Locale.US, "%.2f", item.netAmount)))
                            }.joinToString("  ")
                            if (meta.isNotBlank()) {
                                Text(meta, fontSize = 11.sp, color = g.fgMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        HDivider()
                    }
                }
            }
        }
    }
}

@Composable
private fun BillingWebExtractor(
    planName: String?,
    onExtracted: (BillingUsage) -> Unit,
    onFailed: () -> Unit,
    onSignIn: () -> Unit,
) {
    val login = Session.login ?: return
    if (GitHubSession.changing || GitHubWebLogin.url != null) return
    val generation = Session.generation
    key(generation, GitHubSession.revision) {
        val page = remember { GitHubPage(BillingWebReader.BILLING_URL) }
        if (page.failure == null) GitHubPageView(page)
        LaunchedEffect(page.failure, page.ready) {
            when (page.failure) {
                PageFailure.SignIn -> return@LaunchedEffect onSignIn()
                PageFailure.Unavailable -> return@LaunchedEffect onFailed()
                null -> Unit
            }
            if (!page.ready) {
                delay(10_000)
                return@LaunchedEffect onFailed()
            }
            val web = page.web ?: return@LaunchedEffect onFailed()
            val script = """
                (() => {
                  if (location.origin + location.pathname !== '${page.url}') return null;
                  const user = document.querySelector('meta[name="user-login"]');
                  if (!user || user.content.toLowerCase() !== ${kotlinx.serialization.json.JsonPrimitive(login.lowercase())}) return false;
                  return document.body ? document.body.innerText.slice(0, 131072) : '';
                })()
            """.trimIndent()
            repeat(12) {
                val raw = kotlinx.coroutines.withTimeoutOrNull(2_000) { web.evaluatePage(script) }
                if (generation != Session.generation || login != Session.login || web !== page.web) return@LaunchedEffect
                if (raw == "false") return@LaunchedEffect onSignIn()
                if (raw == null || raw == "null" || !page.matches(web.url)) return@LaunchedEffect onFailed()
                val parsed = withContext(Dispatchers.Default) {
                    runCatching { BillingWebReader.parseBillingText(Api.plain.decodeFromString<String>(raw), planName) }.getOrNull()
                }
                if (parsed != null) return@LaunchedEffect onExtracted(parsed)
                delay(550)
            }
            onFailed()
        }
    }
}

@Composable
private fun AccelerationSetting(
    icon: Int,
    title: String,
    description: String,
    mode: Int,
    selected: CdnNode,
    options: List<CdnNode>,
    onMode: (Int) -> Unit,
    onNode: (String) -> Unit,
) {
    val g = Gh.c
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            MenuIcon(icon, g.attention)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f).padding(end = 8.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(title, fontSize = 15.sp, color = g.fg)
                Text(description, fontSize = 13.sp, lineHeight = 18.sp, color = g.fgMuted)
                if (mode != 1) Text(
                    if (mode == 0) trf("当前节点：{0}", selected.name) else tr("直连 GitHub"),
                    fontSize = 12.sp, lineHeight = 18.sp, color = g.fgMuted,
                )
            }
            val modes = accelerationModeLabels()
            Dropdown(modes[mode.coerceIn(0, 2)], modes, onMode)
        }
        if (mode == 1) {
            Row(
                Modifier.fillMaxWidth().padding(start = 54.dp, end = 16.dp, bottom = 10.dp),
                horizontalArrangement = Arrangement.End,
            ) {
                Dropdown(
                    selected.name,
                    options.map { it.name },
                    { index -> onNode(options[index].id) },
                    active = true,
                )
            }
        }
    }
}

@Composable
private fun NetworkSection(onAdd: () -> Unit, onApi: () -> Unit, onLogin: () -> Unit) {
    val g = Gh.c
    val enabledNodes = Net.enabledNodes
    LaunchedEffect(Unit) {
        Net.refreshMirrorsAndProbeAsync(fullProbe = true)
    }
    SectionTitle(tr("加速节点")) {
        if (Net.testing) GhSpinner(Modifier.size(14.dp), strokeWidth = 2.dp, color = g.fgMuted)
        else SectionActionChip(tr("立即测速")) { Net.refreshMirrorsAndProbeAsync(fullProbe = true, forceRefresh = true) }
    }
    MenuGroup {
        AccelerationSetting(
            icon = R.drawable.oc_file,
            title = tr("文件与图片"),
            description = tr("源文件和 README 图片"),
            mode = Net.rawMode,
            selected = Net.rawNode(),
            options = enabledNodes,
            onMode = Net::changeRawMode,
            onNode = Net::setRawManual,
        )
        AccelerationSetting(
            icon = R.drawable.oc_download,
            title = tr("下载与克隆"),
            description = tr("发布附件、源码压缩包、文件下载和 git clone"),
            mode = Net.downloadMode,
            selected = Net.downloadNode(),
            options = enabledNodes.filter { it.type != NodeType.JsDelivr },
            onMode = Net::changeDownloadMode,
            onNode = Net::setDownloadManual,
        )
    }
    Spacer(Modifier.height(8.dp))
    MenuGroup {
        Column {
            val raw = Net.rawNode().id
            val dl = Net.downloadNode().id
            Net.nodes.sortedBy { !Net.isNodeEnabled(it.id) }.forEachIndexed { i, node ->
                key(node.id) {
                    if (i > 0) HDivider()
                    AccelerationNodeRow(node, activeForFiles = node.id == raw, activeForDownloads = node.id == dl)
                }
            }
        }
    }
    Column(Modifier.padding(horizontal = 20.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(tr("加速节点只处理公开内容，不接收 Token。私有仓库不走加速节点。"),
            fontSize = 13.sp, lineHeight = 19.sp, color = g.fg)
        Text(tr("自动模式按测速结果选择节点。手动指定的节点不可用时会直连 GitHub。"),
            fontSize = 13.sp, lineHeight = 19.sp, color = g.fgMuted)
    }
    MenuGroup {
        MenuRow(R.drawable.oc_plus, tr("添加自定义节点"), onClick = onAdd)
    }
    SectionTitle(tr("代理与登录"))
    MenuGroup {
        com.mobilegh.ui.components.NetworkSettingsRow()
        MenuRow(R.drawable.oc_globe, tr("API 反向代理（高级）"), value = if (Net.apiProxy.isBlank()) "api.github.com" else tr("已启用"), onClick = onApi)
        MenuRow(R.drawable.oc_globe, tr("登录地址"), value = if (Net.loginProxy.isBlank()) "github.com" else tr("自定义"), onClick = onLogin)
    }
    Text(
        tr("应用网络代理和加速节点单独设置。浏览器和系统下载器使用系统网络设置。"),
        Modifier.padding(horizontal = 20.dp, vertical = 6.dp), fontSize = 12.sp, lineHeight = 18.sp, color = g.fgMuted,
    )
}

@Composable
private fun AccelerationNodeRow(node: CdnNode, activeForFiles: Boolean, activeForDownloads: Boolean) {
    val g = Gh.c
    val enabled = Net.isNodeEnabled(node.id)
    val ms = Net.latency[node.id]
    val latencyColor = when {
        !enabled || ms == null -> g.neutralMuted
        ms < 0 -> g.danger
        ms < 600 -> g.success
        ms < 1500 -> g.attention
        else -> g.severe
    }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(8.dp).background(latencyColor, CircleShape))
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                node.name,
                fontSize = 14.sp,
                color = if (enabled) g.fg else g.fgMuted,
                fontWeight = if (activeForFiles || activeForDownloads) FontWeight.SemiBold else null,
            )
            Text(
                when (node.type) {
                    NodeType.Direct -> tr("官方地址")
                    NodeType.JsDelivr -> tr("通过 CDN 加载图片和文件，分支内容可能有延迟")
                    NodeType.Prefix -> if (node.custom) tr("自定义代理，支持文件、下载和克隆") else tr("代理加速文件、下载和克隆")
                },
                fontSize = 11.sp,
                color = g.fgMuted,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                if (activeForFiles) Pill(tr("文件"), g.accent)
                if (activeForDownloads) Pill(tr("下载"), g.done)
                Text(
                    when {
                        !enabled -> tr("已禁用")
                        ms == null -> "—"
                        ms < 0 -> tr("超时")
                        else -> "${ms}ms"
                    },
                    fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace,
                    color = if (enabled && ms != null && ms < 0) g.danger else g.fgMuted,
                )
            }
        }
        if (node.type != NodeType.Direct) {
            Spacer(Modifier.width(8.dp))
            val tick = com.mobilegh.ui.components.rememberTick()
            Switch(
                checked = enabled,
                onCheckedChange = { tick(); Net.setNodeEnabled(node.id, it) },
                modifier = Modifier.semantics { contentDescription = node.name },
                colors = SwitchDefaults.colors(
                    checkedTrackColor = g.btnPrimary,
                    checkedThumbColor = Color.White,
                    uncheckedTrackColor = g.neutralMuted,
                    uncheckedBorderColor = g.border,
                ),
            )
        }
        if (node.custom) OcButton(R.drawable.oc_x, { Net.removeCustom(node.id) }, g.fgMuted, description = tr("删除"))
    }
}

/** 设置备份：导出为 JSON（复制到剪贴板）或粘贴导入；明确列出不包含的内容 */
@Composable
private fun SettingsBackupSection() {
    val g = Gh.c
    val ctx = rememberCtx()
    var importing by remember { mutableStateOf(false) }
    SectionTitle(tr("设置备份"))
    MenuGroup {
        MenuRow(R.drawable.oc_download, tr("导出设置（复制 JSON）")) { ctx.copy(SettingsBackup.export(), tr("设置已复制到剪贴板")) }
        MenuRow(R.drawable.oc_sync, tr("导入设置（粘贴 JSON）")) { importing = true }
    }
    Text(
        tr("备份会保存网络代理、API 反向代理地址、加速设置和自定义节点。应用锁状态仅供查看，导入时不会更改。") + "\n" +
            tr("GitHub Token、验证器密钥和应用锁凭据只保存在本机，不会写入备份。"),
        Modifier.padding(horizontal = 20.dp, vertical = 6.dp), fontSize = 12.sp, lineHeight = 18.sp, color = g.fgMuted,
    )
    if (importing) SettingsImportDialog { importing = false }
}

/** 粘贴设置 JSON 并导入。先校验并给出预览；API 反向代理会收到 Token，单独提醒后才写入。 */
@Composable
private fun SettingsImportDialog(onDismiss: () -> Unit) {
    val g = Gh.c
    val ctx = rememberCtx()
    val scope = rememberCoroutineScope()
    var text by remember { mutableStateOf("") }
    var preview by remember { mutableStateOf<SettingsBackupPayload?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val payload = preview
    GhDialog(
        if (payload == null) tr("导入设置") else tr("确认导入"),
        { if (!busy) onDismiss() },
        confirm = when {
            busy -> tr("导入中…")
            payload == null -> tr("检查")
            else -> tr("导入")
        },
        confirmEnabled = !busy && (payload != null || text.isNotBlank()),
        onConfirm = {
            if (payload == null) {
                runCatching { SettingsBackupCodec.decode(text) }
                    .onSuccess { preview = it; error = null }
                    .onFailure { error = it.message ?: tr("设置内容无效") }
            } else {
                busy = true
                scope.launch {
                    try {
                        SettingsBackup.apply(payload)
                        ctx.toast(tr("设置已导入"))
                        onDismiss()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        error = e.message ?: tr("导入失败")
                        busy = false
                    }
                }
            }
        },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (payload == null) {
                GhField(text, { text = it; error = null }, tr("设置 JSON"), singleLine = false, minLines = 5,
                    placeholder = tr("粘贴之前导出的设置内容"))
                SectionActionChip(tr("从剪贴板粘贴")) {
                    val clip = (ctx.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager)
                        .primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(ctx)?.toString()
                    if (clip.isNullOrBlank()) ctx.toast(tr("剪贴板里没有文字")) else { text = clip; error = null }
                }
            } else {
                Text(tr("将写入以下设置："), color = g.fg, fontSize = 14.sp)
                Text(trf("应用网络代理：{0}", ProxyMode.valueOf(payload.network.mode).label), color = g.fgMuted, fontSize = 13.sp)
                Text(
                    trf("文件 {0}  下载 {1}",
                        accelerationModeLabels()[payload.acceleration.mode],
                        accelerationModeLabels()[payload.acceleration.downloadMode],
                    ),
                    color = g.fgMuted,
                    fontSize = 13.sp,
                )
                Text(trf("自定义加速节点：{0} 个", payload.customNodes.size), color = g.fgMuted, fontSize = 13.sp)
                if (payload.apiProxy.isBlank()) {
                    Text(tr("API 反向代理：官方"), color = g.fgMuted, fontSize = 13.sp)
                } else {
                    val host = runCatching { java.net.URI(payload.apiProxy).host }.getOrNull().orEmpty()
                    Text(trf("API 反向代理：{0}", host), color = g.fg, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    Text(tr("这个代理会收到你的 Token。请确认地址由你自己部署，再导入设置。"), color = g.attention, fontSize = 12.sp)
                }
                Text(tr("导入不会更改应用锁。请在这台设备上单独设置。"), color = g.fgMuted, fontSize = 12.sp)
                SectionActionChip(tr("返回修改")) { preview = null }
            }
            error?.let { InlineError(it) }
        }
    }
}
