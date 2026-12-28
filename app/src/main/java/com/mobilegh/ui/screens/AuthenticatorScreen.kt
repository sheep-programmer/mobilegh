package com.mobilegh.ui.screens

import androidx.activity.compose.BackHandler
import com.mobilegh.ui.components.ScrollbarLazyColumn
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mobilegh.R
import com.mobilegh.data.Session
import com.mobilegh.data.Totp
import com.mobilegh.nav.LocalNav
import com.mobilegh.ui.components.*
import com.mobilegh.ui.theme.Gh
import kotlinx.coroutines.delay
import com.mobilegh.i18n.tr
import com.mobilegh.i18n.trf

/** Available before login, so a user can actually use it as a second factor. */
@Composable
fun AuthenticatorScreen(onBack: (() -> Unit)? = null) {
    val nav = LocalNav.current
    val ctx = rememberCtx()
    val g = Gh.c
    var accounts by remember { mutableStateOf(Session.totpAccounts()) }
    var tick by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var editing by remember { mutableStateOf(false) }
    var scanning by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { while (true) { tick = System.currentTimeMillis(); delay(1000) } }
    BackHandler { if (onBack != null) onBack() else nav.pop() }
    if (scanning) {
        QrScannerScreen(
            onScanned = { result ->
                scanning = false
                // 密钥可能不带 otpauth 前缀；两种都交给编辑框让用户确认归属账号
                editingSecret = result.text
                editing = true
            },
            onBack = { scanning = false },
        )
        return
    }
    Page(tr("两步验证"), onBack = onBack, showTranslateButton = false, actions = {
        OcButton(R.drawable.oc_scan, { scanning = true }, description = tr("扫码导入"))
        OcButton(R.drawable.oc_plus, { editingSecret = null; editing = true })
    }) { pad ->
        ScrollbarLazyColumn(Modifier.padding(pad).fillMaxSize().background(g.canvas), verticalArrangement = Arrangement.spacedBy(12.dp), contentPadding = PaddingValues(16.dp)) {
            item { MobileApprovalCard() }
            item {
                Column(Modifier.padding(horizontal = 4.dp, vertical = 2.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(tr("验证器验证码"), color = g.fg, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                    Text(tr("在 GitHub 选择「验证器应用」，再填入这里的六位验证码。"), color = g.fgMuted, fontSize = 13.sp)
                }
            }
            if (accounts.isEmpty()) item {
                Card {
                    Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(tr("添加 GitHub 验证器"), color = g.fg, fontWeight = FontWeight.SemiBold)
                        Text(tr("扫描 GitHub 两步验证页面上的二维码，或粘贴密钥、otpauth 链接。"), color = g.fgMuted, fontSize = 14.sp)
                        ButtonRowAdaptive {
                            GhButton(tr("扫码导入"), primary = true, icon = R.drawable.oc_scan) { scanning = true }
                            GhButton(tr("手动添加"), icon = R.drawable.oc_key) { editingSecret = null; editing = true }
                        }
                    }
                }
            }
            items(accounts, key = { it }) { login ->
                val code = remember(login, tick) { Session.totpCode(login) }
                val left = (30 - tick / 1000 % 30).toInt()
                Card {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("GitHub @$login", color = g.fg, fontWeight = FontWeight.SemiBold)
                            MoreMenu(listOf(MenuAction(tr("移除密钥"), danger = true) { deleting = login }))
                        }
                        Text(code?.let { "${it.take(3)} ${it.takeLast(3)}" } ?: tr("密钥无法解密"), color = if (code == null) g.danger else g.accent,
                            fontSize = 34.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
                        LinearProgressIndicator(progress = { left / 30f }, modifier = Modifier.fillMaxWidth(), color = g.accent, trackColor = g.neutralMuted)
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(trf("{0}s 后刷新", left), color = g.fgMuted, fontSize = 13.sp)
                            if (code != null) SectionActionChip(tr("复制验证码")) { ctx.copy(code, tr("验证码已复制")) }
                        }
                    }
                }
            }
            item {
                Box(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 24.dp), contentAlignment = Alignment.Center) {
                    GhButton(tr("打开 GitHub 两步验证设置")) { GitHubWebLogin.request(tr("两步验证"), "https://github.com/settings/security") }
                }
            }
        }
    }
    deleting?.let { login ->
        GhDialog(tr("移除验证器"), { deleting = null }, confirm = tr("移除"), danger = true, onConfirm = {
            Session.setTotpSecret(login, null); accounts = Session.totpAccounts(); deleting = null
        }) { Text(trf("只会删除这台设备上 {0} 的密钥。GitHub 两步验证仍然开启，请先确认还有其他登录或恢复方式。", login), fontSize = 14.sp) }
    }
    if (editing) {
        AddAuthenticatorDialog(
            initialSecret = editingSecret,
            onDismiss = { editing = false; editingSecret = null },
            onSaved = { accounts = Session.totpAccounts(); editing = false; editingSecret = null },
        )
    }
}

/** 编辑框里待保存的预填密钥（扫码导入时先存到这里） */
private var editingSecret by mutableStateOf<String?>(null)

/** GitHub 用户名：字母、数字和连字符，最多 39 个字符 */
private val LOGIN_PATTERN = Regex("[A-Za-z0-9][A-Za-z0-9-]{0,38}")

/**
 * 添加验证器的草稿检查：返回保存按钮不可用的原因（第一个需要处理的问题），全部通过时返回 null。
 * 界面据此说明「为什么不能保存」，而不是只把按钮置灰。
 */
internal fun authenticatorDraftProblem(login: String, secret: String): String? = when {
    login.isBlank() -> tr("请填写 GitHub 用户名")
    !login.matches(LOGIN_PATTERN) -> tr("用户名只能包含字母、数字和连字符，最多 39 个字符")
    secret.isBlank() -> tr("请粘贴密钥或 otpauth 链接")
    !Totp.isValid(secret) -> tr("密钥格式不对。仅支持 GitHub 使用的 6 位 TOTP，每 30 秒更新一次，算法为 SHA1。")
    else -> null
}

/** otpauth 链接标签里的账号名（如 GitHub:用户名）；不是可解析的链接时为 null */
private fun accountFromLink(text: String): String? = runCatching { Totp.parseOtpAuth(text)?.account }.getOrNull()

@Composable
private fun AddAuthenticatorDialog(initialSecret: String?, onDismiss: () -> Unit, onSaved: () -> Unit) {
    val g = Gh.c
    var secret by remember(initialSecret) { mutableStateOf(initialSecret.orEmpty()) }
    // 链接标签里的账号名优先，否则用当前登录账号；无论哪种都由用户确认后再保存
    var login by remember(initialSecret) { mutableStateOf(accountFromLink(initialSecret.orEmpty()) ?: Session.login.orEmpty()) }
    var verifyInput by remember { mutableStateOf("") }
    var verifyResult by remember { mutableStateOf<Boolean?>(null) }
    val problem = authenticatorDraftProblem(login, secret)
    val normalized = remember(secret) { runCatching { Totp.normalize(secret) }.getOrNull() }
    GhDialog(tr("添加验证器"), onDismiss, confirm = tr("保存"), confirmEnabled = problem == null, onConfirm = {
        Session.setTotpSecret(login, secret)
        onSaved()
    }) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(tr("请选择使用这个验证器的 GitHub 账号。"), color = g.fgMuted, fontSize = 13.sp)
            GhField(login, { login = it.trim() }, tr("GitHub 用户名"))
            GhField(secret, { value ->
                secret = value
                verifyResult = null
                accountFromLink(value)?.let { login = it }
            }, tr("密钥或 otpauth 链接"), visualTransformation = PasswordVisualTransformation())
            // 密钥框是密码样式看不到内容，用末四位让用户核对扫到的是哪一个密钥
            if (normalized != null && Totp.isValid(normalized)) {
                Text(trf("请核对 GitHub 上的密钥是否以 {0} 结尾。", normalized.takeLast(4)), color = g.fgMuted, fontSize = 13.sp)
            }
            problem?.let { Text(it, color = g.attention, fontSize = 13.sp) }
            if (normalized != null && Totp.isValid(normalized)) {
                Text(tr("输入 GitHub 要求的六位验证码，检查是否与本机一致。"), color = g.fgMuted, fontSize = 13.sp)
                GhField(verifyInput, { verifyInput = it.filter(Char::isDigit).take(6) }, tr("六位验证码"),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword))
                if (verifyInput.length == 6) {
                    val ok = remember(verifyInput, normalized) { Totp.verify(normalized, verifyInput) }
                    LaunchedEffect(ok) { verifyResult = ok }
                    Text(
                        when (verifyResult) {
                            true -> tr("两端一致，密钥有效。")
                            false -> tr("验证码不匹配。请检查密钥对应的账号，并开启手机的自动校时。")
                            null -> ""
                        },
                        color = if (verifyResult == true) g.success else g.danger, fontSize = 13.sp,
                    )
                }
            }
            Text(tr("保存后，把生成的验证码填回 GitHub，完成设置。密钥由 Android Keystore 加密保护。"), color = g.fgMuted, fontSize = 13.sp)
        }
    }
}
