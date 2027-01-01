package com.mobilegh.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.mobilegh.R
import com.mobilegh.data.AiChannel
import com.mobilegh.data.AiModelInfo
import com.mobilegh.data.AiReasoningEffort
import com.mobilegh.data.TranslationEngine
import com.mobilegh.data.TranslationProviderKind
import com.mobilegh.data.aiChannelName
import com.mobilegh.i18n.tr
import com.mobilegh.i18n.trc
import com.mobilegh.i18n.trf
import com.mobilegh.ui.components.*
import com.mobilegh.ui.theme.Gh
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

private val channelWindow = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
private val cardShape = RoundedCornerShape(12.dp)

@Composable
internal fun AiChannelManager(onDismiss: () -> Unit) {
    val channels = TranslationEngine.aiChannels
    var editing by remember { mutableStateOf<String?>(if (channels.isEmpty()) "" else null) }
    var error by remember { mutableStateOf(false) }
    val back = { if (editing == null || channels.isEmpty()) onDismiss() else editing = null }
    Dialog(onDismissRequest = back, properties = channelWindow) {
        val g = Gh.c
        val id = editing
        if (id != null) {
            key(id) {
                AiChannelEditor(channels.find { it.id == id }, back) {
                    editing = null
                    if (TranslationEngine.aiChannels.isEmpty()) onDismiss()
                }
            }
        } else {
            Page(tr("翻译渠道"), onBack = onDismiss, showTranslateButton = false, actions = {
                OcButton(R.drawable.oc_plus, { editing = "" }, tint = g.accent, description = tr("添加渠道"))
            }) { padding ->
                LazyColumn(
                    Modifier.padding(padding).fillMaxSize().selectableGroup(),
                    contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    item { Hint(tr("点选渠道用于翻译。每个渠道单独保存模型和密钥。")) }
                    if (error) item { InlineError(tr("无法读取密钥，请重新填写。")) }
                    items(channels, key = { it.id }) { channel ->
                        val selected = channel.id == TranslationEngine.activeChannel?.id &&
                            TranslationEngine.provider == TranslationProviderKind.CustomAi
                        Row(
                            Modifier.fillMaxWidth().clip(cardShape)
                                .background(if (selected) g.accentSubtle else g.canvas)
                                .border(1.dp, if (selected) g.accent else g.borderMuted, cardShape)
                                .padding(end = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(
                                Modifier.weight(1f).selectable(selected, role = Role.RadioButton) {
                                    error = runCatching { TranslationEngine.chooseAiChannel(channel.id) }.isFailure
                                }.padding(14.dp), verticalArrangement = Arrangement.spacedBy(5.dp),
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    if (selected) {
                                        Oc(R.drawable.oc_check_circle_fill, g.accent, 18.dp)
                                        Spacer(Modifier.width(7.dp))
                                    }
                                    Text(channel.name, fontSize = 16.sp, fontWeight = FontWeight.SemiBold,
                                        color = if (selected) g.accent else g.fg, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                Text(channel.model, fontSize = 14.sp, color = g.fg, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                val summary = listOfNotNull(
                                    channel.baseUrl.toHttpUrlOrNull()?.host?.takeUnless { it == channel.name },
                                    if (channel.streaming) tr("流式输出") else null,
                                    trf("推理强度 · {0}", effortLabel(channel.reasoning)),
                                )
                                Text(summary.joinToString("   /   "), fontSize = 12.sp, color = g.fgMuted)
                            }
                            OcButton(R.drawable.oc_pencil, { editing = channel.id; error = false },
                                description = trf("编辑渠道 {0}", channel.name))
                        }
                    }
                    item {
                        GhButton(tr("新建渠道"), Modifier.fillMaxWidth(), icon = R.drawable.oc_plus) { editing = "" }
                    }
                }
            }
        }
    }
}

@Composable
private fun Hint(text: String) {
    Text(text, fontSize = 13.sp, lineHeight = 19.sp, color = Gh.c.fgMuted)
}

@Composable
private fun OptionPill(label: String, selected: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val g = Gh.c
    val shape = RoundedCornerShape(10.dp)
    Box(
        Modifier.heightIn(min = 44.dp).clip(shape)
            .background(if (selected) g.accentSubtle else g.canvasSubtle)
            .border(1.dp, if (selected) g.accent else g.borderMuted, shape)
            .selectable(selected, enabled = enabled, role = Role.RadioButton, onClick = onClick).padding(horizontal = 12.dp, vertical = 7.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = if (selected) g.accent else g.fg)
    }
}

private fun effortLabel(effort: AiReasoningEffort): String = when (effort) {
    AiReasoningEffort.Default -> tr("默认")
    AiReasoningEffort.None -> trc("关闭", "reasoning")
    AiReasoningEffort.Minimal -> tr("极低")
    AiReasoningEffort.Low -> tr("低")
    AiReasoningEffort.Medium -> tr("中")
    AiReasoningEffort.High -> tr("高")
    AiReasoningEffort.XHigh -> tr("极高")
    AiReasoningEffort.Max -> tr("最大")
}

@Composable
private fun AiChannelEditor(original: AiChannel?, back: () -> Unit, saved: () -> Unit) {
    val g = Gh.c
    val scope = rememberCoroutineScope()
    val id = remember { original?.id ?: UUID.randomUUID().toString() }
    var name by remember { mutableStateOf(original?.name.orEmpty()) }
    var url by remember { mutableStateOf(original?.baseUrl.orEmpty()) }
    val initialKey = remember { runCatching { original?.let { TranslationEngine.channelKey(id) }.orEmpty() } }
    var secret by remember { mutableStateOf(initialKey.getOrDefault("")) }
    var keyCleared by remember { mutableStateOf(false) }
    var model by remember { mutableStateOf(original?.model.orEmpty()) }
    var streaming by remember { mutableStateOf(original?.streaming ?: false) }
    var reasoning by remember { mutableStateOf(original?.reasoning ?: AiReasoningEffort.Default) }
    var refresh by remember(url, secret) { mutableIntStateOf(0) }
    var models by remember(url, secret) { mutableStateOf(emptyList<AiModelInfo>()) }
    var loading by remember(url, secret) { mutableStateOf(false) }
    var catalogError by remember(url, secret) { mutableStateOf<String?>(null) }
    var showModels by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var testing by remember { mutableStateOf(false) }
    var error by remember(url, secret, model, streaming, reasoning) { mutableStateOf<String?>(null) }
    var result by remember(url, secret, model, streaming, reasoning) { mutableStateOf<String?>(null) }
    val base = remember(url) {
        val trimmed = url.trim().trimEnd('/')
        when {
            trimmed == original?.baseUrl?.trimEnd('/') -> trimmed
            trimmed.endsWith("/models") -> trimmed.removeSuffix("/models")
            trimmed.toHttpUrlOrNull()?.encodedPath == "/" -> "$trimmed/v1"
            else -> trimmed
        }
    }
    val valid = remember(base) { runCatching { TranslationEngine.normalizeAiEndpoint(base) }.isSuccess }
    val host = remember(base) { base.toHttpUrlOrNull()?.host }
    val auto = valid && (secret.isNotBlank() || host in listOf("127.0.0.1", "localhost", "::1", "10.0.2.2"))
    val preset = TranslationEngine.aiPresets.find { it.baseUrl == base }
    val ready = valid && model.isNotBlank() && !testing && (initialKey.isSuccess || secret.isNotBlank())
    val info = remember(models, model) { models.find { it.id == model.trim() } }
    val efforts = remember(info, host) { info?.levelsFor(host) }

    fun changeAddress(value: String) {
        if (value.trim().trimEnd('/') != url.trim().trimEnd('/')) {
            if (secret.isNotEmpty()) { secret = ""; keyCleared = true }
            model = ""
            reasoning = AiReasoningEffort.Default
        }
        url = value
    }

    LaunchedEffect(url, secret, refresh) {
        if (!valid || !auto && refresh == 0) return@LaunchedEffect
        if (refresh == 0) delay(650)
        loading = true
        catalogError = null
        try {
            val found = TranslationEngine.discoverAiModels(base, secret)
            models = found
            if (model.isBlank()) {
                model = found.find { it.id == preset?.model }?.id
                    ?: found.firstOrNull { it.id.contains("chat", ignoreCase = true) }?.id
                    ?: found.first().id
            }
            val supported = found.find { it.id == model }?.levelsFor(host)
            if (supported != null && reasoning !in supported) reasoning = AiReasoningEffort.Default
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (e: Exception) {
            catalogError = when (e.message) {
                "HTTP 401", "HTTP 403" -> tr("认证失败，请检查 API Key 和渠道权限。")
                else -> tr("无法获取模型列表，可刷新或手动填写模型名称。")
            }
        } finally {
            loading = false
        }
    }

    Page(
        if (original == null) tr("添加渠道") else tr("编辑渠道"),
        onBack = back, showTranslateButton = false,
        actions = {
            if (original != null) OcButton(R.drawable.oc_trash, { confirmDelete = true },
                tint = g.danger, enabled = !testing, description = tr("删除渠道"))
        },
        bottomBar = {
            Column(Modifier.background(g.canvas).navigationBarsPadding().imePadding()) {
                HDivider()
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    GhButton(if (testing) tr("测试中…") else tr("测试连接"), Modifier.weight(1f), enabled = ready) {
                        testing = true
                        error = null
                        result = null
                        scope.launch {
                            try {
                                val start = android.os.SystemClock.elapsedRealtime()
                                TranslationEngine.testAiConnection(base, model, secret, streaming, reasoning)
                                result = trf("连接成功，用时 {0} 毫秒", android.os.SystemClock.elapsedRealtime() - start)
                            } catch (cancel: CancellationException) {
                                throw cancel
                            } catch (_: Exception) {
                                error = tr("连接失败，请检查地址、密钥和模型参数。")
                            } finally {
                                testing = false
                            }
                        }
                    }
                    GhButton(tr("保存并使用"), Modifier.weight(1f), primary = true, enabled = ready) {
                        val channel = AiChannel(id, name.trim().ifBlank { aiChannelName(base) }, base,
                            model.trim(), streaming, reasoning)
                        try {
                            TranslationEngine.saveAiChannel(channel, secret)
                            TranslationEngine.selectProvider(TranslationProviderKind.CustomAi)
                            saved()
                        } catch (_: Exception) {
                            error = tr("保存失败，请检查渠道配置后重试。")
                        }
                    }
                }
                error?.let { Text(it, Modifier.padding(horizontal = 16.dp, vertical = 6.dp), color = g.danger, fontSize = 13.sp) }
                result?.let { Text(it, Modifier.padding(horizontal = 16.dp, vertical = 6.dp), color = g.success, fontSize = 13.sp) }
            }
        },
    ) { padding ->
        Column(
            Modifier.padding(padding).fillMaxSize().verticalScrollWithBar().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(tr("服务接口"), fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = g.fg)
            FlowRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)) {
                TranslationEngine.aiPresets.forEach { option ->
                    OptionPill(option.name, option == preset, !testing) {
                        if (option != preset) {
                            changeAddress(option.baseUrl)
                            name = ""
                        }
                    }
                }
            }
            GhField(url, ::changeAddress, tr("API 地址"), labelAbove = true, enabled = !testing,
                placeholder = "https://example.com/v1", keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
            if (url.isNotBlank() && !valid) Text(tr("AI 接口地址格式无效"), fontSize = 13.sp, color = g.danger)
            GhField(secret, { secret = it.trim(); keyCleared = false }, "API Key", labelAbove = true, enabled = !testing,
                placeholder = tr("本地 Ollama 可留空"), visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                trailing = if (secret.isNotBlank()) ({
                    OcButton(R.drawable.oc_x, { secret = "" }, enabled = !testing, description = tr("清空 Key"))
                }) else null)
            if (initialKey.isFailure && secret.isBlank()) InlineError(tr("无法读取密钥，请重新填写。"))
            if (keyCleared) Hint(tr("地址已更改，请填写新渠道的密钥。"))
            HDivider()
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(tr("翻译模型"), Modifier.weight(1f), fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = g.fg)
                if (models.isNotEmpty()) SectionActionChip(trf("选择模型（{0}）", models.size), enabled = !testing) { showModels = true }
                OcButton(R.drawable.oc_sync, { refresh++ }, tint = g.accent,
                    enabled = valid && !loading && !testing, description = tr("刷新模型列表"))
            }
            when {
                loading -> { GhProgressBar(Modifier.fillMaxWidth()); Hint(tr("正在获取模型列表…")) }
                catalogError != null -> Hint(catalogError.orEmpty())
                models.isEmpty() -> Hint(tr("填入地址和密钥后自动获取模型，也可手动填写。"))
            }
            GhField(model, { model = it; reasoning = AiReasoningEffort.Default }, tr("模型名称"),
                labelAbove = true, enabled = !testing, placeholder = preset?.model ?: tr("输入模型 ID"))
            Text(tr("推理强度"), fontSize = 14.sp, color = g.fg, fontWeight = FontWeight.Medium)
            if (efforts == null) Hint(tr("渠道未提供档位，手动选择前请确认模型支持。"))
            else if (efforts.isEmpty()) Hint(tr("此模型使用服务默认设置。"))
            else if (info?.efforts == null) Hint(tr("按官方模型规格列出，实际权限以渠道为准。"))
            else info.defaultEffort?.let { Hint(trf("服务默认使用「{0}」。", effortLabel(it))) }
            if (efforts == null || efforts.isNotEmpty()) {
                FlowRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    val options = if (efforts == null) AiReasoningEffort.entries else listOf(AiReasoningEffort.Default) + efforts
                    options.forEach { option ->
                        OptionPill(effortLabel(option), option == reasoning, !testing) { reasoning = option }
                    }
                }
            }
            MenuGroup(Modifier) {
                SwitchRow(tr("流式输出"), tr("翻译选中文字或输入的文本时，逐步显示译文。"), streaming, enabled = !testing) {
                    streaming = it
                }
            }
            GhField(name, { name = it.take(64) }, tr("渠道名称（可选）"), labelAbove = true, enabled = !testing,
                placeholder = if (valid) aiChannelName(base) else tr("默认使用服务域名"))
            Hint(tr("测试连接会发送一条简短翻译请求，可能产生费用。"))
        }
    }
    if (showModels) ModelPicker(models, host, model, { showModels = false }) {
        model = it
        reasoning = AiReasoningEffort.Default
        showModels = false
    }
    if (confirmDelete) GhDialog(tr("删除渠道"), onDismiss = { confirmDelete = false }, danger = true,
        confirm = tr("删除"), onConfirm = { TranslationEngine.deleteAiChannel(id); saved() }) {
        Text(if (id == TranslationEngine.activeChannel?.id && TranslationEngine.provider == TranslationProviderKind.CustomAi)
            tr("同时删除密钥并切回自动翻译。") else tr("同时删除此渠道的密钥。"))
    }
}

@Composable
private fun ModelPicker(models: List<AiModelInfo>, host: String?, selected: String, back: () -> Unit, select: (String) -> Unit) {
    var query by remember { mutableStateOf("") }
    val matches = remember(models, query) {
        val term = query.trim()
        models.filter { it.id.contains(term, true) || it.displayName?.contains(term, true) == true }
    }
    Dialog(onDismissRequest = back, properties = channelWindow) {
        Page(tr("选择模型"), onBack = back, showTranslateButton = false) { padding ->
            Column(Modifier.padding(padding).fillMaxSize().imePadding()) {
                GhField(query, { query = it }, tr("搜索模型"), Modifier.padding(16.dp), leading = { Oc(R.drawable.oc_search) })
                if (matches.isEmpty()) Text(tr("没有匹配的模型"), Modifier.padding(16.dp), color = Gh.c.fgMuted)
                LazyColumn(Modifier.fillMaxWidth().weight(1f).selectableGroup()) {
                    items(matches, key = { it.id }) { info ->
                        val checked = info.id == selected
                        Row(Modifier.fillMaxWidth().heightIn(min = 54.dp)
                            .selectable(checked, role = Role.RadioButton) { select(info.id) }
                            .padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(info.id, color = if (checked) Gh.c.accent else Gh.c.fg, fontSize = 15.sp)
                                val detail = listOfNotNull(
                                    info.displayName,
                                    info.contextWindow?.let { trf("上下文 {0} tokens", it) },
                                    info.levelsFor(host)?.takeIf { it.isNotEmpty() }
                                        ?.let { trf("推理强度 · {0}", it.joinToString(" / ") { e -> effortLabel(e) }) },
                                )
                                if (detail.isNotEmpty()) Hint(detail.joinToString("  ·  "))
                            }
                            if (checked) Oc(R.drawable.oc_check, Gh.c.accent, 18.dp)
                        }
                        HDivider()
                    }
                }
            }
        }
    }
}
