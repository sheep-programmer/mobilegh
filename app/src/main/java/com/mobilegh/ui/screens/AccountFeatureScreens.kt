package com.mobilegh.ui.screens

import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import com.mobilegh.R
import com.mobilegh.nav.Screen
import com.mobilegh.nav.act
import com.mobilegh.nav.refreshRetained
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.mobilegh.ui.components.verticalScrollWithBar
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mobilegh.data.*
import com.mobilegh.nav.LocalNav
import com.mobilegh.nav.rememberLoader
import com.mobilegh.nav.Loader
import com.mobilegh.nav.friendly
import com.mobilegh.ui.components.*
import com.mobilegh.ui.theme.Gh
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import com.mobilegh.i18n.tr
import com.mobilegh.i18n.trf

@Composable
fun DeveloperKeysScreen() {
    val g = Gh.c
    val ctx = rememberCtx()
    val entry = com.mobilegh.nav.LocalEntry.current
    var selected by rememberSaveable { mutableIntStateOf(0) }
    val categories = remember(Session.grantedScopes) {
        KeyCategory.entries.filter {
            when (it) {
                KeyCategory.Authentication -> canReadSshAuthKeys(Session.grantedScopes)
                KeyCategory.Signing -> canReadSshSigningKeys(Session.grantedScopes)
                KeyCategory.Gpg -> canReadGpgKeys(Session.grantedScopes)
            }
        }
    }
    if (categories.isEmpty()) {
        Page(tr("SSH 与 GPG 密钥")) { pad ->
            Text(tr("当前授权无法查看 SSH 和 GPG 密钥。"), Modifier.padding(pad).padding(16.dp), color = g.fgMuted)
        }
        return
    }
    val selectedIndex = selected.coerceIn(0, categories.lastIndex)
    val category = categories[selectedIndex]
    val loader = rememberLoader("developer-keys:$category") { GitHub.developerKeys(category) }
    var adding by remember(category) { mutableStateOf(false) }
    var removing by remember(category) { mutableStateOf<DeveloperKey?>(null) }
    var busy by remember(category) { mutableStateOf(false) }
    var failure by remember(category) { mutableStateOf<String?>(null) }
    Page(tr("SSH 与 GPG 密钥"), actions = {
        if (loader.data?.canAdd == true) OcButton(R.drawable.oc_plus, { failure = null; adding = true },
            description = tr("添加公钥"))
    }) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            Chips(categories.map { it.title() }, selectedIndex) { selected = it }
            HDivider()
            LoadBox(loader, Modifier.weight(1f).fillMaxWidth()) { result ->
                Column(Modifier.fillMaxSize().verticalScrollWithBar().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (!result.canAdd || !result.canDelete) {
                        Text(category.missingScope("admin"), fontSize = 13.sp, color = g.fgMuted)
                    }
                    if (result.keys.isEmpty()) Text(tr("还没有添加公钥"), color = g.fgMuted)
                    result.keys.forEach { key ->
                        Card {
                            Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(key.label, Modifier.weight(1f), fontWeight = FontWeight.SemiBold, color = g.fg)
                                    if (result.canDelete) OcButton(R.drawable.oc_trash, { failure = null; removing = key },
                                        tint = g.danger, description = tr("删除公钥"))
                                }
                                val detail = key.keyId ?: key.key
                                if (!detail.isNullOrBlank() && detail != key.label) {
                                    Text(detail, color = g.fgMuted, fontSize = 12.sp, maxLines = 3, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                                }
                                if (key.revoked) Pill(tr("密钥已撤销"), g.danger)
                                key.createdAt?.let { Text(fmtDateTime(it), color = g.fgMuted, fontSize = 12.sp) }
                            }
                        }
                    }
                }
            }
        }
    }
    if (adding) {
        var title by remember { mutableStateOf("") }
        var publicKey by remember { mutableStateOf("") }
        val valid = remember(publicKey) { category.valid(publicKey) }
        GhDialog(category.title(), { if (!busy) adding = false }, confirm = tr("添加公钥"),
            confirmEnabled = valid && title.isNotBlank() && !busy, onConfirm = {
                busy = true
                failure = null
                entry.act({ failure = it; busy = false }) {
                    GitHub.addDeveloperKey(category, title, publicKey)
                    busy = false
                    adding = false
                    ctx.toast(tr("公钥已添加"))
                    loader.refresh()
                }
            }) {
            Column(Modifier.verticalScrollWithBar(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                GhField(title, { title = it }, tr("标题"), enabled = !busy)
                GhField(publicKey, { publicKey = it }, tr("公钥"), Modifier.heightIn(max = 220.dp),
                    singleLine = false, minLines = 4, enabled = !busy)
                if (publicKey.isNotBlank() && !valid) Text(tr("请粘贴完整的公钥。不要粘贴私钥。"), color = g.danger)
                failure?.let { InlineError(it) }
            }
        }
    }
    removing?.let { key ->
        GhDialog(tr("删除公钥"), { if (!busy) removing = null }, confirm = tr("删除"), danger = true,
            confirmEnabled = !busy, onConfirm = {
                busy = true
                failure = null
                entry.act({ failure = it; busy = false }) {
                    GitHub.removeDeveloperKey(category, key.id)
                    removing = null
                    busy = false
                    ctx.toast(tr("公钥已删除"))
                    loader.refresh()
                }
            }) {
            Column {
                Text(trf("从账号中删除公钥「{0}」？", key.label), color = g.fg)
                failure?.let { InlineError(it) }
            }
        }
    }
}

@Composable
fun SubscriptionDialog(owner: String, name: String, onDismiss: () -> Unit, onSaved: (SubscriptionMode) -> Unit) {
    val account = remember { Session.login to Session.generation }
    val scope = rememberCoroutineScope()
    val state = remember(owner, name) { Loader(scope) { SubscriptionSettings.current(owner, name) } }
    LaunchedEffect(state) { state.load(true) }
    var selected by remember { mutableStateOf<SubscriptionMode?>(null) }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    GhDialog(tr("仓库订阅"), { if (!saving) onDismiss() }, confirm = if (saving) tr("保存中…") else tr("保存"),
        confirmEnabled = state.data != null && !saving, onConfirm = {
            val target = selected ?: state.data ?: return@GhDialog
            saving = true
            scope.launch {
                try {
                    check(Session.login == account.first && Session.generation == account.second && Session.token != null) { tr("账号已切换，请重新打开订阅设置") }
                    SubscriptionSettings.set(owner, name, target)
                    check(Session.login == account.first && Session.generation == account.second) { tr("账号已切换。请切回原账号查看订阅结果。") }
                    onSaved(target)
                    onDismiss()
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) { error = e.friendly() }
                finally { saving = false }
            }
        }) {
        Column {
            if (state.loading && state.data == null) Loading(Modifier.fillMaxWidth().height(96.dp))
            state.error?.let { Text(it, color = Gh.c.danger); SectionActionChip(tr("重试")) { state.load(true) } }
            if (state.data != null) SubscriptionMode.entries.forEach { mode ->
                RadioRow((selected ?: state.data) == mode, mode.title, mode.description, enabled = !saving) { selected = mode }
            }
            error?.let { Text(it, color = Gh.c.danger, fontSize = 12.sp) }
        }
    }
}

private val ProfileFieldsSaver = listSaver<ProfileFields, String>(
    save = { listOf(it.name, it.bio, it.company, it.location, it.website, it.twitter, it.email, it.hireable.toString()) },
    restore = { ProfileFields(it[0], it[1], it[2], it[3], it[4], it[5], it[6], it[7].toBoolean()) },
)
@Composable
fun EditProfileScreen() {
    val nav = LocalNav.current
    val user = rememberLoader("profile-edit") { GitHub.viewer(true) }
    // 与原始资料不一致即为「有未保存修改」：顶栏返回和系统返回都先确认，不直接丢弃
    var dirty by remember { mutableStateOf(false) }
    var confirmLeave by remember { mutableStateOf(false) }
    fun leave() { if (dirty) confirmLeave = true else nav.pop() }
    BackHandler(enabled = dirty) { leave() }
    Page(tr("编辑个人资料"), onBack = { leave() }) { pad ->
        LoadBox(user, Modifier.padding(pad).fillMaxSize()) { original ->
            var fields by rememberSaveable(original.login, stateSaver = ProfileFieldsSaver) { mutableStateOf(ProfileFields.from(original)) }
            var saving by remember { mutableStateOf(false) }
            var error by remember { mutableStateOf<String?>(null) }
            val scope = rememberCoroutineScope()
            SideEffect { dirty = fields != ProfileFields.from(original) }
            ProfileEditorForm(fields, { fields = it }, saving, error) {
                saving = true
                error = null
                scope.launch {
                    try { ProfileEditing.save(original, fields); dirty = false; nav.pop() }
                    catch (e: CancellationException) { throw e }
                    catch (e: Exception) { error = e.friendly() }
                    finally { saving = false }
                }
            }
        }
    }
    if (confirmLeave) GhDialog(tr("放弃修改？"), { confirmLeave = false }, confirm = tr("放弃"), danger = true, onConfirm = {
        confirmLeave = false
        dirty = false
        nav.pop()
    }) {
        Text(tr("离开后，未保存的个人资料更改会丢失。"), color = Gh.c.fg)
    }
}

/** 与资料接口的简介上限一致（[ProfileFields.patch] 对 bio 的 160 字符检查） */
private const val BIO_MAX = 160

@Composable
fun ProfileEditorForm(fields: ProfileFields, onChange: (ProfileFields) -> Unit, saving: Boolean, error: String?, onSave: () -> Unit) {
    val bioOver = fields.bio.length - BIO_MAX
    Column(Modifier.fillMaxSize().verticalScrollWithBar().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        fun change(next: ProfileFields) { if (!saving) onChange(next) }
        GhField(fields.name, { change(fields.copy(name = it)) }, tr("显示名称"))
        Column {
            GhField(fields.bio, { change(fields.copy(bio = it)) }, tr("个人简介（最多 160 个字符）"), singleLine = false, minLines = 3, allowEmoji = true)
            // 超限时写明是哪个字段、超了多少，保存按钮同时禁用，不再等服务端报内部错误
            Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp), horizontalArrangement = Arrangement.End) {
                Text("${fields.bio.length}/$BIO_MAX", fontSize = 12.sp, color = if (bioOver > 0) Gh.c.danger else Gh.c.fgMuted)
            }
            if (bioOver > 0) Text(trf("个人简介不能超过 {0} 个字符", BIO_MAX), color = Gh.c.danger, fontSize = 13.sp)
        }
        GhField(fields.company, { change(fields.copy(company = it)) }, tr("公司 / 组织"))
        GhField(fields.location, { change(fields.copy(location = it)) }, tr("所在地"))
        GhField(fields.website, { change(fields.copy(website = it)) }, tr("网站"))
        GhField(fields.twitter, { change(fields.copy(twitter = it)) }, tr("Twitter 用户名"))
        GhField(fields.email, { change(fields.copy(email = it)) }, tr("公开邮箱"))
        SwitchRow(tr("接受工作机会"), checked = fields.hireable, enabled = !saving) { change(fields.copy(hireable = it)) }
        error?.let { Text(it, color = Gh.c.danger, fontSize = 13.sp) }
        GhButton(if (saving) tr("保存中…") else tr("保存资料"), Modifier.fillMaxWidth(), primary = true, enabled = !saving && bioOver <= 0, onClick = onSave)
    }
}

private val OrgFieldsSaver = listSaver<OrgFields, String>(
    save = { listOf(it.name, it.description, it.company, it.location, it.website, it.twitter, it.email, it.billingEmail) },
    restore = { OrgFields(it[0], it[1], it[2], it[3], it[4], it[5], it[6], it[7]) },
)

@Composable
fun EditOrgScreen(login: String) {
    val nav = LocalNav.current
    val ctx = rememberCtx()
    val g = Gh.c
    val org = rememberLoader("org-edit:$login") { GitHub.org(login, true) }
    var dirty by remember { mutableStateOf(false) }
    var confirmLeave by remember { mutableStateOf(false) }
    fun leave() { if (dirty) confirmLeave = true else nav.pop() }
    BackHandler(enabled = dirty) { leave() }

    Page(tr("编辑组织信息"), subtitle = login, onBack = { leave() }) { pad ->
        LoadBox(org, Modifier.padding(pad).fillMaxSize()) { original ->
            var fields by rememberSaveable(original.login, stateSaver = OrgFieldsSaver) { mutableStateOf(OrgFields.from(original)) }
            var saving by remember { mutableStateOf(false) }
            var avatarUploading by remember { mutableStateOf(false) }
            var error by remember { mutableStateOf<String?>(null) }
            var localPreview by remember { mutableStateOf<ImageBitmap?>(null) }
            val scope = rememberCoroutineScope()
            SideEffect { dirty = fields != OrgFields.from(original) }

            fun uploadSelectedUri(uri: Uri) {
                avatarUploading = true
                error = null
                scope.launch {
                    try {
                        val payload = withContext(Dispatchers.IO) {
                            val resolver = ctx.contentResolver
                            var name = "avatar.png"
                            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                                if (c.moveToFirst()) c.getString(0)?.takeIf { it.isNotBlank() }?.let { name = it }
                            }
                            val mime = resolver.getType(uri) ?: "image/png"
                            val bytes = resolver.openInputStream(uri)?.use { it.readBytes() }
                                ?: throw IllegalStateException(tr("无法读取所选图片"))
                            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
                            val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
                            Triple(name to mime, bytes, Triple(opts.outWidth.coerceAtLeast(1), opts.outHeight.coerceAtLeast(1), bmp))
                        }
                        localPreview = payload.third.third
                        OrgAvatarUploader.upload(
                            orgId = original.id,
                            orgLogin = original.login,
                            fileName = payload.first.first,
                            mime = payload.first.second,
                            bytes = payload.second,
                            widthPx = payload.third.first,
                            heightPx = payload.third.second,
                        )
                        ctx.toast(tr("组织头像已更新"))
                        org.load(true)
                        nav.refreshRetained { s -> s is Screen.Org && s.login.equals(login, true) }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: WebSessionMissing) {
                        GitHubWebLogin.request(
                            customTitle = tr("登录 GitHub 网页版以更换组织头像"),
                            urlToOpen = "https://github.com/login",
                        ) { uploadSelectedUri(uri) }
                    } catch (e: Exception) {
                        error = e.friendly()
                    } finally {
                        avatarUploading = false
                    }
                }
            }

            val pickAvatar = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
                if (uri != null) uploadSelectedUri(uri)
            }

            val descOver = fields.description.length - BIO_MAX
            Column(
                Modifier.fillMaxSize().verticalScrollWithBar().padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                val cardShape = RoundedCornerShape(12.dp)
                Row(
                    Modifier.fillMaxWidth()
                        .clip(cardShape)
                        .background(g.canvasSubtle, cardShape)
                        .border(1.dp, g.borderMuted, cardShape)
                        .padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    val bmp = localPreview
                    if (bmp != null) {
                        Image(
                            bitmap = bmp,
                            contentDescription = original.login,
                            modifier = Modifier.size(64.dp).clip(RoundedCornerShape(12.dp)),
                            contentScale = ContentScale.Crop,
                        )
                    } else {
                        Avatar(original.avatarUrl, 64.dp, square = true)
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(tr("组织头像"), fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = g.fg)
                        Text(tr("选好图片后会立即上传到 GitHub 并更换组织头像。"), fontSize = 12.sp, color = g.fgMuted)
                    }
                    GhButton(
                        if (avatarUploading) tr("上传中…") else tr("更换头像"),
                        enabled = !avatarUploading && !saving,
                    ) { pickAvatar.launch(arrayOf("image/*")) }
                }

                fun change(next: OrgFields) { if (!saving) fields = next }
                GhField(fields.name, { change(fields.copy(name = it)) }, tr("组织显示名称"))
                Column {
                    GhField(fields.description, { change(fields.copy(description = it)) }, tr("组织简介（最多 160 个字符）"), singleLine = false, minLines = 3, allowEmoji = true)
                    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp), horizontalArrangement = Arrangement.End) {
                        Text("${fields.description.length}/$BIO_MAX", fontSize = 12.sp, color = if (descOver > 0) g.danger else g.fgMuted)
                    }
                    if (descOver > 0) Text(trf("组织简介不能超过 {0} 个字符", BIO_MAX), color = g.danger, fontSize = 13.sp)
                }
                GhField(fields.company, { change(fields.copy(company = it)) }, tr("所属公司 / 团队"))
                GhField(fields.location, { change(fields.copy(location = it)) }, tr("所在地"))
                GhField(fields.website, { change(fields.copy(website = it)) }, tr("网站链接"))
                GhField(fields.twitter, { change(fields.copy(twitter = it)) }, tr("Twitter 用户名"))
                GhField(fields.email, { change(fields.copy(email = it)) }, tr("公开邮箱"))
                GhField(fields.billingEmail, { change(fields.copy(billingEmail = it)) }, tr("账单 / 联系邮箱"))

                error?.let { Text(it, color = g.danger, fontSize = 13.sp) }
                GhButton(
                    if (saving) tr("保存中…") else tr("保存组织信息"),
                    Modifier.fillMaxWidth(),
                    primary = true,
                    enabled = !saving && !avatarUploading && descOver <= 0,
                ) {
                    saving = true
                    error = null
                    scope.launch {
                        try {
                            OrgEditing.save(original, fields)
                            dirty = false
                            nav.refreshRetained { s -> s is Screen.Org && s.login.equals(login, true) }
                            ctx.toast(tr("已更新组织信息"))
                            nav.pop()
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            error = e.friendly()
                        } finally {
                            saving = false
                        }
                    }
                }
            }
        }
    }
    if (confirmLeave) GhDialog(tr("放弃修改？"), { confirmLeave = false }, confirm = tr("放弃"), danger = true, onConfirm = {
        confirmLeave = false
        dirty = false
        nav.pop()
    }) {
        Text(tr("离开后，未保存的组织资料更改会丢失。"), color = Gh.c.fg)
    }
}
