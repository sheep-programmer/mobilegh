package com.mobilegh.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mobilegh.R
import com.mobilegh.data.ApiException
import com.mobilegh.data.EnterpriseOrganization
import com.mobilegh.data.EnterprisePoliciesClient
import com.mobilegh.data.EnterprisePolicy
import com.mobilegh.data.EnterprisePolicyGroup
import com.mobilegh.data.OrganizationCreator
import com.mobilegh.data.Session
import com.mobilegh.data.enterpriseAccessError
import com.mobilegh.data.validEnterpriseSlug
import com.mobilegh.i18n.tr
import com.mobilegh.i18n.trf
import com.mobilegh.nav.Loader
import com.mobilegh.nav.LocalEntry
import com.mobilegh.nav.friendly
import com.mobilegh.nav.sameAccount
import com.mobilegh.ui.components.*
import com.mobilegh.ui.theme.Gh
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject

@Composable
fun EnterprisePoliciesScreen(enterprise: String?) {
    val entry = LocalEntry.current
    fun active() = entry.sameAccount() && !entry.login.isNullOrBlank() && !Session.authExpired
    val accessError = if (!active()) tr("账号已切换或登录已过期，请重新打开页面")
        else enterpriseAccessError(Session.token, Session.grantedScopes)
    var draft by rememberSaveable(enterprise) { mutableStateOf(enterprise.orEmpty().trim()) }
    var slug by rememberSaveable(enterprise) { mutableStateOf(draft.takeIf(::validEnterpriseSlug)) }
    var revision by remember { mutableIntStateOf(0) }
    val current = slug
    Page(tr("企业策略"), subtitle = current ?: "GitHub Enterprise Cloud", actions = {
        if (current != null && accessError == null) {
            SectionActionChip(tr("切换")) { slug = null }
            OcButton(R.drawable.oc_sync, { revision++ }, description = tr("刷新"))
        }
    }) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).imePadding()
                .verticalScroll(rememberScrollState(), flingBehavior = rememberDampedFlingBehavior())
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            PolicyNote(tr("请使用企业所有者账号，并提供具有 admin:enterprise 权限的 OAuth 令牌或经典 PAT。"))
            when {
                accessError != null -> InlineError(accessError)
                current == null -> {
                    val valid = validEnterpriseSlug(draft.trim())
                    GhField(draft, { draft = it }, tr("企业 slug"), placeholder = "octo-enterprise")
                    if (draft.isNotBlank() && !valid) InlineError(tr("请输入有效的企业 slug"))
                    GhButton(tr("查看"), Modifier.fillMaxWidth(), primary = true, enabled = valid) {
                        slug = draft.trim()
                    }
                }
                else -> key(current, revision) {
                    val client = remember(entry) {
                        EnterprisePoliciesClient(current, active = {
                            active() && slug == current && enterpriseAccessError(Session.token, Session.grantedScopes) == null
                        })
                    }
                    EnterprisePolicies(client, onRefresh = { revision++ })
                }
            }
        }
    }
}

@Composable
private fun EnterprisePolicies(client: EnterprisePoliciesClient, onRefresh: () -> Unit) {
    val actions = EnterprisePolicyGroup.Actions
    PolicyLoad(tr("Actions 权限"), { client.load(actions) }) { source ->
        PolicyCard {
            PolicyNote(tr("企业可以指定哪些组织能使用 Actions。组织和仓库还能进一步限制使用范围。"))
            PolicyRows(client, actions, source, onRefresh)
        }
        val enabled = EnterprisePolicy.Organizations.value(source)
        if (enabled == "selected") {
            PolicyLoad(tr("已选组织"), client::organizations) { organizations ->
                OrganizationPolicy(client, organizations, onRefresh)
            }
        }
        for (group in EnterprisePolicyGroup.entries) {
            if (group == actions) continue
            if (group == EnterprisePolicyGroup.Selected && EnterprisePolicy.Allowed.value(source) != "selected") continue
            key(group) {
                PolicyLoad(group.fields.first().title(), { client.load(group) }) { values ->
                    PolicyCard { PolicyRows(client, group, values, onRefresh) }
                }
            }
        }
    }
}

@Composable
private fun <Value : Any> PolicyLoad(
    label: String,
    load: suspend () -> Value,
    content: @Composable (Value) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val loader = remember { Loader(scope) { load() } }
    LaunchedEffect(loader) { loader.load() }
    val value = loader.data
    val error = loader.error
    when {
        error != null -> {
            val message = if (loader.httpErrorCode == 404) tr("请检查企业 slug 和访问权限，并确认企业支持这项策略。") else error
            InlineError(trf("{0}：{1}", label, message)) { loader.load(true) }
        }
        value == null || loader.loading -> Loading(Modifier.fillMaxWidth().height(38.dp))
        else -> content(value)
    }
}

@Composable
private fun PolicyCard(content: @Composable ColumnScope.() -> Unit) {
    Card {
        Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp), content = content)
    }
}

@Composable
private fun PolicyNote(text: String) {
    Text(text, Modifier.padding(vertical = 4.dp), fontSize = 13.sp, lineHeight = 18.sp, color = Gh.c.fgMuted)
}

@Composable
private fun PolicyRows(
    client: EnterprisePoliciesClient,
    group: EnterprisePolicyGroup,
    source: JsonObject,
    onRefresh: () -> Unit,
) {
    var editing by remember { mutableStateOf<EnterprisePolicy?>(null) }
    for (policy in group.fields) {
        val value = policy.value(source)
        if (policy != group.fields.first() || group == EnterprisePolicyGroup.Actions) HDivider()
        Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(end = 8.dp)) {
                Text(policy.title(), color = Gh.c.fg, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                Text(
                    value?.let { policy.label(it) } ?: tr("GitHub 未提供当前设置，无法修改"),
                    color = Gh.c.fgMuted, fontSize = 13.sp, lineHeight = 18.sp,
                    maxLines = 3, overflow = TextOverflow.Ellipsis,
                )
            }
            if (value != null) SectionActionChip(tr("编辑")) { editing = policy }
        }
    }
    editing?.let { policy ->
        PolicyEditor(client, policy, source, onDismiss = { editing = null }, onRefresh = onRefresh)
    }
}

private fun EnterprisePolicy.title(): String = when (this) {
    EnterprisePolicy.Organizations -> tr("可使用 Actions 的组织")
    EnterprisePolicy.Allowed -> tr("允许的 Actions")
    EnterprisePolicy.Pinning -> tr("要求将 Actions 固定到完整的提交 SHA")
    EnterprisePolicy.GitHubOwned -> tr("允许 GitHub 创建的 Actions")
    EnterprisePolicy.Verified -> tr("允许已验证的创建者发布的 Actions")
    EnterprisePolicy.Patterns -> tr("Actions 匹配规则（每行一条）")
    EnterprisePolicy.Token -> tr("GITHUB_TOKEN 默认权限")
    EnterprisePolicy.PullRequests -> tr("允许工作流创建和批准拉取请求")
    EnterprisePolicy.ForkApproval -> tr("公开仓库的 Fork PR 审批")
    EnterprisePolicy.Days -> tr("产物和日志保留时间")
    EnterprisePolicy.Runners -> tr("禁止所有组织使用自托管运行器")
}

private fun EnterprisePolicy.label(value: String): String = when (this) {
    EnterprisePolicy.Patterns -> value.ifEmpty { tr("无") }
    EnterprisePolicy.Days -> trf("{0} 天", value)
    else -> when (value) {
        "all" -> if (this == EnterprisePolicy.Organizations) tr("全部组织") else tr("允许所有 Actions 和可重用工作流")
        "selected" -> if (this == EnterprisePolicy.Organizations) tr("已选组织") else tr("企业内部和选定的外部 Actions")
        "none" -> tr("已禁用 Actions")
        "local_only" -> tr("仅限企业内部的 Actions 和可重用工作流")
        "read" -> tr("只读")
        "write" -> tr("读取和写入")
        "true" -> tr("已开启")
        "false" -> tr("已禁用")
        "first_time_contributors_new_to_github" -> tr("刚加入 GitHub 且首次贡献的用户需审批")
        "first_time_contributors" -> tr("首次为此仓库做贡献的用户需审批")
        "all_external_contributors" -> tr("所有外部贡献者均需审批")
        else -> value
    }
}

@Composable
private fun PolicyEditor(
    client: EnterprisePoliciesClient,
    policy: EnterprisePolicy,
    source: JsonObject,
    onDismiss: () -> Unit,
    onRefresh: () -> Unit,
) {
    val original = policy.value(source) ?: return
    var input by remember { mutableStateOf(original) }
    val error = policy.validationError(input, source)
    val changed = input != original && (policy != EnterprisePolicy.Days || input.toIntOrNull() != original.toInt())
    EnterpriseConfirmation(
        client.slug, policy.title(), changed && error == null, onDismiss, onRefresh,
        save = { client.save(policy, source, input) },
    ) { enabled ->
        if (policy.group == EnterprisePolicyGroup.Actions && policy != EnterprisePolicy.Organizations) {
            val organizations = EnterprisePolicy.Organizations
            val scope = organizations.value(source) ?: return@EnterpriseConfirmation
            PolicyNote(trf("保存时需一并提交当前的组织范围：{0}", organizations.label(scope)))
        }
        when (policy) {
            EnterprisePolicy.Patterns -> {
                PolicyNote(tr("保存会替换所有规则。留空保存会删除全部规则。"))
                GhField(input, { input = it }, policy.title(), singleLine = false, minLines = 3, enabled = enabled)
            }
            EnterprisePolicy.Days -> GhField(input, { input = it }, tr("保留天数"), enabled = enabled)
            else -> policy.choices.forEach { choice ->
                RadioRow(input == choice, policy.label(choice), enabled = enabled) { input = choice }
            }
        }
        error?.let { InlineError(it) }
        if (changed && error == null) PolicyNote("${policy.label(original)} → ${policy.label(input)}")
        if (policy == EnterprisePolicy.Organizations && input == "selected" && changed) {
            PolicyNote(tr("未选中的组织将无法使用 Actions。保存后可以逐个添加组织。"))
        }
    }
}

@Composable
private fun OrganizationPolicy(
    client: EnterprisePoliciesClient,
    organizations: List<EnterpriseOrganization>,
    onRefresh: () -> Unit,
) {
    var adding by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf<EnterpriseOrganization?>(null) }
    var visible by remember { mutableIntStateOf(10) }
    PolicyCard {
        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(trf("{0} 个组织", organizations.size), Modifier.weight(1f), color = Gh.c.fg, fontWeight = FontWeight.SemiBold)
            SectionActionChip(tr("添加")) { adding = true }
        }
        organizations.take(visible).forEach { org ->
            HDivider()
            Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(org.login, Modifier.weight(1f), color = Gh.c.fg, fontSize = 14.sp)
                SectionActionChip(tr("移除")) { removing = org }
            }
        }
        if (visible < organizations.size) {
            GhButton(tr("加载更多"), Modifier.fillMaxWidth()) { visible += 10 }
        }
    }
    val target = removing
    if (!adding && target == null) return
    var draft by remember { mutableStateOf("") }
    val login = target?.login ?: draft.trim()
    val valid = OrganizationCreator.isValidOrgLogin(login) &&
        (target != null || organizations.none { it.login.equals(login, ignoreCase = true) })
    EnterpriseConfirmation(
        client.slug, tr("可使用 Actions 的组织"), valid, onDismiss = { adding = false; removing = null },
        onRefresh = onRefresh, save = { client.setOrganization(login, target?.id) },
    ) { enabled ->
        if (target == null) {
            GhField(draft, { draft = it }, tr("组织名称"), enabled = enabled)
            if (login.isNotEmpty() && !valid) InlineError(tr("组织名称无效或已在列表中"))
        }
        if (valid) PolicyNote(if (target == null) trf("为 {0} 启用 Actions", login) else trf("为 {0} 停用 Actions", login))
    }
}

@Composable
private fun EnterpriseConfirmation(
    slug: String,
    title: String,
    valid: Boolean,
    onDismiss: () -> Unit,
    onRefresh: () -> Unit,
    save: suspend () -> Unit,
    content: @Composable (enabled: Boolean) -> Unit,
) {
    val context = rememberCtx()
    val scope = rememberCoroutineScope()
    var typed by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var failure by remember { mutableStateOf<String?>(null) }
    val enabled = !busy && failure == null
    fun ready() = enabled && valid && typeToConfirmMatches(typed, slug, ignoreCase = false)
    GhDialog(
        title, onDismiss = { if (!busy) onDismiss() },
        confirm = when {
            busy -> tr("保存中…")
            failure != null -> tr("刷新")
            else -> tr("保存修改")
        },
        danger = failure == null, confirmEnabled = ready() || failure != null,
        dismissEnabled = !busy, dismissOnClickOutside = false,
        onConfirm = {
            if (failure != null) onRefresh()
            else if (!busy && ready()) {
                busy = true
                scope.launch {
                    try {
                        save()
                        context.toast(tr("已保存"))
                        onRefresh()
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        failure = if (error is ApiException && error.code == 404)
                            tr("请检查企业 slug 和访问权限，并确认企业支持这项策略。") else error.friendly()
                    } finally {
                        busy = false
                    }
                }
            }
        },
    ) {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            content(enabled)
            Text(
                trf("这会影响企业 {0} 下的工作流。请输入企业 slug 确认更改。", slug),
                color = Gh.c.danger, fontSize = 13.sp, lineHeight = 18.sp,
            )
            GhField(typed, { typed = it }, tr("企业 slug"), enabled = enabled)
            failure?.let { InlineError(it) }
        }
    }
}
