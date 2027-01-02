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
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mobilegh.R
import com.mobilegh.data.RepoDeployKey
import com.mobilegh.data.GitHub
import com.mobilegh.data.RepoEnvironment
import com.mobilegh.data.RepoOps
import com.mobilegh.data.RepoWebhook
import com.mobilegh.data.WebhookDelivery
import com.mobilegh.data.webhookPatchPayload
import com.mobilegh.i18n.tr
import com.mobilegh.i18n.trf
import com.mobilegh.nav.rememberLoader
import com.mobilegh.ui.components.Card
import com.mobilegh.ui.components.EmptyState
import com.mobilegh.ui.components.GhButton
import com.mobilegh.ui.components.GhDialog
import com.mobilegh.ui.components.GhField
import com.mobilegh.ui.components.OcButton
import com.mobilegh.ui.components.InlineError
import com.mobilegh.ui.components.Loading
import com.mobilegh.ui.components.Oc
import com.mobilegh.ui.components.Page
import com.mobilegh.ui.components.ScrollbarLazyColumn
import com.mobilegh.ui.components.toast
import com.mobilegh.ui.components.rememberCtx
import com.mobilegh.ui.theme.Gh
import kotlinx.coroutines.launch
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
@Composable
fun RepoWebhooksScreen(owner: String, name: String) {
    val hooks = rememberLoader("webhooks") { RepoOps.webhooks(owner, name, it) }
    var selected by remember { mutableStateOf<Long?>(null) }
    var adding by remember { mutableStateOf(false) }
    var hookUrl by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope(); val ctx = rememberCtx()
    Page(tr("Webhooks"), subtitle = "$owner/$name", actions = { OcButton(R.drawable.oc_plus, { adding = true }, description = tr("新建 Webhook")) }) { pad ->
        when {
            hooks.loading && hooks.data == null -> Loading(Modifier.padding(pad).fillMaxSize())
            hooks.error != null && hooks.data == null && !hooks.panelHidden() -> InlineError(hooks.error!!, Modifier.padding(pad)) { hooks.load(true) }
            hooks.data.orEmpty().isEmpty() -> EmptyState(tr("还没有配置 Webhook"), R.drawable.oc_link, Modifier.padding(pad).fillMaxSize())
            else -> ScrollbarLazyColumn(Modifier.padding(pad).fillMaxSize(), state = rememberEntryLazyListState("webhooks")) {
                hooks.data.orEmpty().forEach { hook ->
                    item(key = hook.id) { WebhookRow(owner, name, hook, selected == hook.id, { selected = if (selected == hook.id) null else hook.id }, hooks::load) }
                    if (selected == hook.id) item(key = "deliveries-${hook.id}") { WebhookDeliveries(owner, name, hook.id) }
                }
            }
        }
    }
    if (adding) GhDialog(tr("新建 Webhook"), { adding = false }, confirm = tr("添加"), onConfirm = {
        if (hookUrl.isNotBlank()) scope.launch { runCatching { RepoOps.createWebhook(owner, name, com.mobilegh.data.webhookPayload(hookUrl, "json", null, listOf("push"))) }.onSuccess { adding = false; hookUrl = ""; hooks.load(true) }.onFailure { ctx.toast(it.message ?: tr("操作失败")) } }
    }) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            GhField(hookUrl, { hookUrl = it }, tr("接收推送事件的 URL"))
            Text(tr("每次推送时，GitHub 都会把推送详情以 JSON 格式发送到这个地址。请只填写你信任的地址。"), color = Gh.c.fgMuted, fontSize = 13.sp)
        }
    }
}

@Composable
private fun WebhookRow(owner: String, name: String, hook: RepoWebhook, expanded: Boolean, onExpand: () -> Unit, reload: (Boolean) -> Unit) {
    val scope = rememberCoroutineScope()
    val ctx = rememberCtx()
    Card(Modifier.padding(horizontal = 12.dp, vertical = 5.dp).clickable(onClick = onExpand)) {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Oc(R.drawable.oc_link, Gh.c.accent)
                Spacer(Modifier.padding(4.dp))
                Text(hook.config["url"]?.toString()?.trim('"').orEmpty().ifBlank { hook.name }, Modifier.weight(1f), color = Gh.c.fg, fontWeight = FontWeight.SemiBold)
                Text(if (hook.active) tr("已启用") else tr("已停用"), color = if (hook.active) Gh.c.success else Gh.c.fgMuted, fontSize = 12.sp)
            }
            Text(hook.events.joinToString(", ").ifBlank { tr("所有事件") }, color = Gh.c.fgMuted, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))
            GhButton(if (hook.active) tr("停用 Webhook") else tr("启用 Webhook"), Modifier.fillMaxWidth().padding(top = 8.dp)) {
                scope.launch {
                    runCatching { RepoOps.updateWebhook(owner, name, hook.id, webhookPatchPayload(active = !hook.active)) }
                        .onSuccess { reload(true) }.onFailure { ctx.toast(it.message ?: tr("操作失败")) }
                }
            }
        }
    }
}

@Composable
private fun WebhookDeliveries(owner: String, name: String, id: Long) {
    val deliveries = rememberLoader("deliveries:$id") { RepoOps.deliveries(owner, name, id, it) }
    val scope = rememberCoroutineScope(); val ctx = rememberCtx()
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp)) {
        Text(tr("最近投递"), fontWeight = FontWeight.SemiBold, color = Gh.c.fg)
        when {
            deliveries.loading && deliveries.data == null -> Loading(Modifier.fillMaxWidth().height(48.dp))
            deliveries.error != null && deliveries.data == null && !deliveries.panelHidden() -> InlineError(deliveries.error!!) { deliveries.load(true) }
            else -> deliveries.data.orEmpty().take(20).forEach { delivery -> DeliveryRow(owner, name, id, delivery, scope, ctx, deliveries::load) }
        }
    }
}

@Composable
private fun DeliveryRow(owner: String, name: String, id: Long, delivery: WebhookDelivery, scope: kotlinx.coroutines.CoroutineScope, ctx: android.content.Context, reload: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("${delivery.event.orEmpty()} · ${delivery.statusCode ?: delivery.status.orEmpty()}", color = Gh.c.fg, fontSize = 13.sp)
            Text(delivery.deliveredAt.orEmpty(), color = Gh.c.fgMuted, fontSize = 11.sp)
        }
        GhButton(tr("重新投递"), onClick = {
            scope.launch { runCatching { RepoOps.redeliver(owner, name, id, delivery.id) }.onSuccess { reload(true) }.onFailure { ctx.toast(it.message ?: tr("操作失败")) } }
        })
    }
}

@Composable
fun RepoDeployKeysScreen(owner: String, name: String) {
    val keys = rememberLoader("deploy-keys") { RepoOps.deployKeys(owner, name, it) }
    val scope = rememberCoroutineScope(); val ctx = rememberCtx()
    var adding by remember { mutableStateOf(false) }
    var title by remember { mutableStateOf("") }; var publicKey by remember { mutableStateOf("") }
    Page(tr("部署密钥"), subtitle = "$owner/$name", actions = { OcButton(R.drawable.oc_plus, { adding = true }, description = tr("新增部署密钥")) }) { pad ->
        when {
            keys.loading && keys.data == null -> Loading(Modifier.padding(pad).fillMaxSize())
            keys.error != null && keys.data == null && !keys.panelHidden() -> InlineError(keys.error!!, Modifier.padding(pad)) { keys.load(true) }
            keys.data.orEmpty().isEmpty() -> EmptyState(tr("没有部署密钥"), R.drawable.oc_key, Modifier.padding(pad).fillMaxSize())
            else -> ScrollbarLazyColumn(Modifier.padding(pad).fillMaxSize(), state = rememberEntryLazyListState("deploy-keys")) {
                keys.data.orEmpty().forEach { key ->
                    item(key = key.id) {
                        Card(Modifier.padding(horizontal = 12.dp, vertical = 5.dp)) {
                            Column(Modifier.padding(14.dp)) {
                                Text(key.title, fontWeight = FontWeight.SemiBold, color = Gh.c.fg)
                                Text(if (key.readOnly) tr("只读") else tr("读写"), color = Gh.c.fgMuted, fontSize = 12.sp)
                                Text(key.key.take(80), color = Gh.c.fgMuted, fontSize = 11.sp)
                                GhButton(tr("删除"), Modifier.fillMaxWidth().padding(top = 6.dp), danger = true) {
                                    scope.launch { runCatching { RepoOps.deleteDeployKey(owner, name, key.id) }.onSuccess { keys.load(true) }.onFailure { ctx.toast(it.message ?: tr("操作失败")) } }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    if (adding) GhDialog(tr("新增部署密钥"), { adding = false }, confirm = tr("添加"), onConfirm = {
        runCatching { com.mobilegh.data.deployKeyPayload(title, publicKey, true) }.onSuccess { payload ->
            scope.launch { runCatching { RepoOps.addDeployKey(owner, name, payload) }.onSuccess { adding = false; title = ""; publicKey = ""; keys.load(true) }.onFailure { ctx.toast(it.message ?: tr("操作失败")) } }
        }.onFailure { ctx.toast(it.message ?: tr("SSH 公钥无效，请检查后重试")) }
    }) { Column { GhField(title, { title = it }, tr("标题")); GhField(publicKey, { publicKey = it }, tr("部署用 SSH 公钥"), modifier = Modifier.padding(top = 8.dp)) } }
}

@Composable
fun RepoAutolinksScreen(owner: String, name: String) {
    val links = rememberLoader("autolinks") { GitHub.autolinks(owner, name, it) }
    val scope = rememberCoroutineScope(); val ctx = rememberCtx()
    var adding by remember { mutableStateOf(false) }
    var prefix by remember { mutableStateOf("") }; var template by remember { mutableStateOf("") }
    Page(tr("自动链接"), subtitle = "$owner/$name", actions = { OcButton(R.drawable.oc_plus, { adding = true }, description = tr("添加自动链接")) }) { pad ->
        when {
            links.loading && links.data == null -> Loading(Modifier.padding(pad).fillMaxSize())
            links.error != null && links.data == null && !links.panelHidden() -> InlineError(links.error!!, Modifier.padding(pad)) { links.load(true) }
            links.data.orEmpty().isEmpty() -> EmptyState(tr("没有配置自动链接"), R.drawable.oc_link, Modifier.padding(pad).fillMaxSize())
            else -> ScrollbarLazyColumn(Modifier.padding(pad).fillMaxSize(), state = rememberEntryLazyListState("autolinks")) {
                links.data.orEmpty().forEach { link ->
                    val id = link["id"]?.toString()?.trim('"')?.toLongOrNull() ?: return@forEach
                    item(key = id) {
                        Card(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 5.dp)) { Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(link["key_prefix"]?.toString()?.trim('"').orEmpty(), color = Gh.c.fg, fontWeight = FontWeight.SemiBold)
                                Text(link["url_template"]?.toString()?.trim('"').orEmpty(), color = Gh.c.fgMuted, fontSize = 12.sp)
                            }
                            GhButton(tr("删除"), danger = true, onClick = { scope.launch { runCatching { GitHub.deleteAutolink(owner, name, id) }.onSuccess { links.load(true) }.onFailure { ctx.toast(it.message ?: tr("操作失败")) } } })
                        } }
                    }
                }
            }
        }
    }
    if (adding) GhDialog(tr("添加自动链接"), { adding = false }, confirm = tr("添加"), onConfirm = {
        if (prefix.isNotBlank() && template.isNotBlank()) scope.launch { runCatching { GitHub.createAutolink(owner, name, buildJsonObject { put("key_prefix", prefix.trim()); put("url_template", template.trim()); put("is_alphanumeric", false) }) }.onSuccess { adding = false; prefix = ""; template = ""; links.load(true) }.onFailure { ctx.toast(it.message ?: tr("操作失败")) } }
    }) { Column { GhField(prefix, { prefix = it }, tr("前缀")); GhField(template, { template = it }, tr("URL 模板"), modifier = Modifier.padding(top = 8.dp)) } }
}

@Composable
fun EnvironmentsSettingsScreen(owner: String, name: String) {
    val repo = rememberLoader("environments") { RepoOps.environments(owner, name, it) }
    Page(tr("环境"), subtitle = "$owner/$name") { pad ->
        when {
            repo.loading && repo.data == null -> Loading(Modifier.padding(pad).fillMaxSize())
            repo.error != null && repo.data == null && !repo.panelHidden() -> InlineError(repo.error!!, Modifier.padding(pad)) { repo.load(true) }
            repo.data.orEmpty().isEmpty() -> EmptyState(tr("没有配置环境"), R.drawable.oc_rocket, Modifier.padding(pad).fillMaxSize())
            else -> ScrollbarLazyColumn(Modifier.padding(pad).fillMaxSize(), state = rememberEntryLazyListState("environments")) {
                repo.data.orEmpty().forEach { env -> item(key = env.id) { EnvironmentRow(env) } }
            }
        }
    }
}

@Composable
private fun EnvironmentRow(env: RepoEnvironment) {
    Card(Modifier.padding(horizontal = 12.dp, vertical = 5.dp)) {
        Column(Modifier.padding(14.dp)) {
            Text(env.name, fontWeight = FontWeight.SemiBold, color = Gh.c.fg)
            Text(trf("等待 {0} 秒", env.waitTimer), color = Gh.c.fgMuted, fontSize = 12.sp)
            if (env.preventSelfReview) Text(tr("不能审批自己发起的部署"), color = Gh.c.fgMuted, fontSize = 12.sp)
        }
    }
}
