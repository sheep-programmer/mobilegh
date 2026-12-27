package com.mobilegh.ui.screens

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mobilegh.R
import com.mobilegh.data.*
import com.mobilegh.i18n.tr
import com.mobilegh.i18n.trf
import com.mobilegh.nav.*
import com.mobilegh.ui.components.*
import com.mobilegh.ui.theme.Gh
import kotlinx.coroutines.delay
import kotlinx.serialization.json.Json

private class RuleStore(context: Context, id: String) {
    private val preferences = context.getSharedPreferences("project_rules_v1", Context.MODE_PRIVATE)
    private val key = browseKey(Api.BASE, Session.login?.lowercase(), id).snapshotDigest()
    private val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, changed ->
        if (changed == key) rule = read()
    }
    var rule by mutableStateOf(read())
        private set

    private fun read() = preferences.getString(key, null)?.let {
        runCatching { Json.decodeFromString(ProjectRule.serializer(), it) }.getOrNull()
    }

    fun save(next: ProjectRule?) {
        preferences.edit().putString(key, next?.let { Json.encodeToString(ProjectRule.serializer(), it) }).apply()
        rule = next
    }

    fun start() = preferences.registerOnSharedPreferenceChangeListener(listener)
    fun stop() = preferences.unregisterOnSharedPreferenceChangeListener(listener)
}

@Composable
private fun rememberRuleStore(id: String): RuleStore {
    val context = rememberCtx().applicationContext
    val store = remember(Api.BASE, Session.generation, id) { RuleStore(context, id) }
    DisposableEffect(store) {
        store.start()
        onDispose { store.stop() }
    }
    return store
}

private fun ProjectTrigger.label() = when (this) {
    ProjectTrigger.CompletedIssue -> tr("Issue 已完成")
    ProjectTrigger.ClosedIssue -> tr("Issue 已关闭")
    ProjectTrigger.MergedPull -> tr("PR 已合并")
    ProjectTrigger.ClosedPull -> tr("PR 已关闭且未合并")
}

private fun ProjectRule.summary(field: ProjectField): String {
    val start = field.options.first { it.id == from }.name
    val end = field.options.first { it.id == to }.name
    return "${trigger.label()}\n${field.name}   $start → $end"
}

@Composable
internal fun ProjectWorkflowsScreen(id: String, title: String) {
    val entry = LocalEntry.current
    val nav = LocalNav.current
    val store = rememberRuleStore(id)
    val client = remember { ProjectWorkflowsClient() }
    val loader = rememberBrowseLoader("rules:$id", "projects", verifyCached = true) { client.load(id) }
    var remove by remember { mutableStateOf<ProjectWorkflow?>(null) }
    var busy by remember { mutableStateOf(false) }
    var failure by remember { mutableStateOf<String?>(null) }
    fun active() = entry.sameAccount() && !Session.authExpired && nav.top === entry
    Page(tr("自动化规则"), subtitle = title) { padding ->
        LoadBox(loader, Modifier.padding(padding).fillMaxSize(), onRefresh = { if (!busy) loader.refresh(fromPull = true) }) { data ->
            ScrollbarLazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                item { LocalRuleEditor(data, store, ::active) }
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(tr("GitHub 工作流"), fontWeight = FontWeight.SemiBold, color = Gh.c.fg)
                        Text(if (!data.editable) tr("只读") else tr("这里可以查看和删除工作流，暂时不能修改触发条件。"),
                            fontSize = 13.sp, color = Gh.c.fgMuted)
                        if (data.rules.isEmpty()) Text(tr("暂无工作流"), color = Gh.c.fgMuted)
                    }
                }
                items(data.rules, key = { it.id }) { workflow ->
                    Card {
                        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(workflow.name, fontWeight = FontWeight.Medium, color = Gh.c.fg)
                                workflow.updated?.let { Text(relTime(it), fontSize = 12.sp, color = Gh.c.fgMuted) }
                            }
                            if (workflow.enabled) Pill(tr("已启用"), Gh.c.success) else Pill(tr("已停用"))
                            if (data.editable) OcButton(R.drawable.oc_trash, {
                                failure = null
                                remove = workflow
                            }, enabled = !busy, description = tr("删除"))
                        }
                    }
                }
            }
        }
    }
    remove?.let { workflow ->
        GhDialog(tr("永久删除 GitHub 工作流？"), { if (!busy) remove = null }, confirm = tr("删除"), danger = true,
            confirmEnabled = !busy, dismissEnabled = !busy, onConfirm = {
                if (active() && !busy) {
                    busy = true
                    failure = null
                    entry.write(onError = { busy = false; failure = it }, onDone = { _: Unit ->
                        busy = false
                        remove = null
                        BrowseCache.invalidate("projects")
                        loader.data?.let { loader.accept(it.copy(rules = it.rules.filterNot { row -> row.id == workflow.id })) }
                        loader.refresh()
                    }) { client.delete(id, workflow, ::active) }
                }
            }) {
            Column {
                Text(trf("删除「{0}」会影响项目的所有成员，无法撤销。", workflow.name))
                failure?.let { InlineError(it) }
            }
        }
    }
}

@Composable
private fun LocalRuleEditor(data: ProjectWorkflows, store: RuleStore, active: () -> Boolean) {
    val saved = store.rule
    val valid = data.fields.firstOrNull { saved?.validFor(it) == true }
    var editing by remember(data, saved) { mutableStateOf(false) }
    Card {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(tr("本机规则"), fontWeight = FontWeight.SemiBold, color = Gh.c.fg)
            Text(tr("打开项目时，本机会检查已加载的条目。你确认后才会更新 GitHub 上的字段。"), color = Gh.c.fgMuted, fontSize = 13.sp)
            if (saved != null) Text(valid?.let(saved::summary) ?: tr("字段或选项已失效，请重新设置。"), color = Gh.c.fg)
            if (data.editable && data.fields.isEmpty()) Text(tr("请先在项目中添加一个至少有两个选项的单选字段。"), color = Gh.c.fgMuted)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (data.editable && data.fields.isNotEmpty()) GhButton(if (saved == null) tr("设置规则") else tr("编辑")) { editing = true }
                if (saved != null) GhButton(tr("停用")) { if (active()) store.save(null) }
            }
        }
    }
    if (!editing) return
    var trigger by remember { mutableStateOf(saved?.trigger ?: ProjectTrigger.CompletedIssue) }
    var field by remember { mutableStateOf(valid ?: data.fields.first()) }
    var start by remember(field) { mutableStateOf(field.options.firstOrNull { it.id == saved?.from } ?: field.options.first()) }
    val targets = field.options.filterNot { it.id == start.id }
    var end by remember(field, start) { mutableStateOf(targets.firstOrNull { it.id == saved?.to } ?: targets.first()) }
    GhDialog(tr("设置规则"), { editing = false }, confirm = tr("启用预览"), onConfirm = {
        if (active()) {
            store.save(ProjectRule(trigger, field.id, start.id, end.id))
            editing = false
        }
    }) {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Dropdown(trigger.label(), ProjectTrigger.entries.map { it.label() }, { trigger = ProjectTrigger.entries[it] }, Modifier.fillMaxWidth())
            Dropdown(field.name, data.fields.map { it.name }, { field = data.fields[it] }, Modifier.fillMaxWidth())
            Dropdown(trf("从 {0}", start.name), field.options.map { it.name }, { start = field.options[it] }, Modifier.fillMaxWidth())
            Dropdown(trf("改为 {0}", end.name), targets.map { it.name }, { end = targets[it] }, Modifier.fillMaxWidth())
            Text(tr("规则只在本机预览，不会在后台创建工作流。"), color = Gh.c.fgMuted, fontSize = 13.sp)
        }
    }
}

@Composable
internal fun ProjectRulePreview(detail: ProjectDetail, all: List<ProjectItem>, onChange: (ProjectItem) -> Unit) {
    val store = rememberRuleStore(detail.id)
    val rule = store.rule ?: return
    val field = detail.fields.firstOrNull(rule::validFor) ?: return
    val option = field.options.first { it.id == rule.to }
    val matches = remember(all, rule) { all.filter(rule::matches) }
    val entry = LocalEntry.current
    val nav = LocalNav.current
    val context = rememberCtx()
    var preview by remember(rule) { mutableStateOf(emptyList<ProjectItem>()) }
    var busy by remember { mutableStateOf(false) }
    var failure by remember { mutableStateOf<String?>(null) }
    if (matches.isNotEmpty()) SectionActionChip(trf("查看符合本机规则的 {0} 项", matches.size)) {
        preview = matches.take(10)
        failure = null
    }
    if (preview.isEmpty()) return
    fun current() = entry.sameAccount() && !Session.authExpired && nav.top === entry && store.rule == rule
    GhDialog(tr("更新 GitHub 项目字段？"), { if (!busy) preview = emptyList() }, confirm = trf("应用到 {0} 项", preview.size),
        confirmEnabled = !busy, dismissEnabled = !busy, onConfirm = {
            if (!busy && current()) {
                busy = true
                failure = null
                entry.write(onError = { failure = it; busy = false }, onDone = { count: Int ->
                    busy = false
                    preview = emptyList()
                    if (current()) context.toast(trf("已更新 {0} 项，跳过了状态已变化的条目", count))
                }) {
                    val client = ProjectWorkflowsClient()
                    var count = 0
                    val batch = preview
                    for ((index, item) in batch.withIndex()) {
                        if (!current()) break
                        if (client.apply(detail.id, item, rule, ::current)) {
                            BrowseCache.invalidate("projects")
                            if (!current()) break
                            onChange(item.withSingleSelect(field, option))
                            count++
                        }
                        if (index < batch.lastIndex) {
                            preview = batch.drop(index + 1)
                            delay(1000)
                        }
                    }
                    count
                }
            }
        }) {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(rule.summary(field), fontWeight = FontWeight.SemiBold)
            if (matches.size > preview.size && !busy && failure == null) {
                Text(
                    trf("共有 {0} 项符合规则，本次只更新以下 {1} 项。", matches.size, preview.size),
                    fontSize = 13.sp, color = Gh.c.fgMuted,
                )
            }
            preview.forEach { item -> Text(listOfNotNull(item.reference, item.title).joinToString("  "), fontSize = 13.sp) }
            failure?.let { InlineError(it) }
        }
    }
}
