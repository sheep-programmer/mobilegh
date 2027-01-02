package com.mobilegh.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mobilegh.R
import com.mobilegh.data.ActionAccess
import com.mobilegh.data.ActionArtifactRetention
import com.mobilegh.data.ActionForkApproval
import com.mobilegh.data.ActionPermissions
import com.mobilegh.data.ActionPrivateForks
import com.mobilegh.data.ActionSelectedActions
import com.mobilegh.data.ActionWorkflowPermissions
import com.mobilegh.data.GitHub
import com.mobilegh.data.Repo
import com.mobilegh.i18n.tr
import com.mobilegh.i18n.trc
import com.mobilegh.i18n.trf
import com.mobilegh.nav.ActionsSettingsSection
import com.mobilegh.nav.Loader
import com.mobilegh.nav.friendly
import com.mobilegh.nav.rememberLoader
import com.mobilegh.ui.components.Card
import com.mobilegh.ui.components.Dropdown
import com.mobilegh.ui.components.EmptyState
import com.mobilegh.ui.components.ErrorState
import com.mobilegh.ui.components.GhDialog
import com.mobilegh.ui.components.GhField
import com.mobilegh.ui.components.GhTopTabBar
import com.mobilegh.ui.components.InlineError
import com.mobilegh.ui.components.Loading
import com.mobilegh.ui.components.Page
import com.mobilegh.ui.components.SwitchRow
import com.mobilegh.ui.components.SectionActionChip
import com.mobilegh.ui.theme.Gh
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
fun ActionsSettingsScreen(
    owner: String,
    name: String,
    initialSection: ActionsSettingsSection = ActionsSettingsSection.General,
) {
    var section by rememberSaveable(owner, name) { mutableStateOf(initialSection) }
    val sectionState = rememberSaveableStateHolder()
    val repo = rememberLoader("actions-settings-repo") { GitHub.repo(owner, name, it) }
    val repository = repo.data
    val sections = ActionsSettingsSection.entries
    Page(tr("Actions 设置"), subtitle = "$owner/$name") { pad ->
        Column(Modifier.fillMaxSize().padding(pad)) {
            when {
                repo.error != null && repo.data == null -> ErrorState(repo.error!!, Modifier.fillMaxSize()) { repo.load(true) }
                repository == null -> Loading()
                repository.permissions?.admin != true || repository.archived -> EmptyState(
                    tr("只有仓库管理员能修改 Actions 设置。仓库归档后无法修改。"),
                    R.drawable.oc_lock,
                    Modifier.fillMaxSize(),
                )
                else -> {
                    val tabTitles = listOf(
                        tr("通用权限"),
                        trc("机密", "actions"),
                        trc("变量", "actions"),
                        trc("运行器", "actions"),
                        trc("缓存", "actions"),
                        tr("环境"),
                    )
                    val tabAliases = listOf(
                        listOf("General", "通用"),
                        listOf("Secrets", "Secret"),
                        listOf("Variables", "Variable"),
                        listOf("Runners", "Runner"),
                        listOf("Caches", "Cache"),
                        listOf("Environments", "Environment"),
                    )
                    GhTopTabBar(
                        tabs = tabTitles,
                        selected = sections.indexOf(section).coerceAtLeast(0),
                        tabAliases = tabAliases,
                        onSelect = { section = sections[it] },
                        modifier = Modifier.padding(bottom = 6.dp),
                    )
                    sectionState.SaveableStateProvider(section.name) {
                        when (section) {
                            ActionsSettingsSection.General -> GeneralSettings(owner, name, repository)
                            ActionsSettingsSection.Secrets -> SecretsSettings(owner, name, repository.owner.type == "Organization")
                            ActionsSettingsSection.Variables -> VariablesSettings(owner, name)
                            ActionsSettingsSection.Runners -> RunnersSettings(owner, name)
                            ActionsSettingsSection.Caches -> CachesSettings(owner, name)
                            ActionsSettingsSection.Environments -> EnvironmentsSettingsScreen(owner, name)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun GeneralSettings(owner: String, name: String, repo: Repo) {
    val permissions = rememberLoader("actions-permissions") { GitHub.actionPermissions(owner, name, it) }
    val retention = rememberLoader("actions-retention") { GitHub.actionArtifactRetention(owner, name, it) }
    val workflow = rememberLoader("actions-workflow") { GitHub.actionWorkflowPermissions(owner, name, it) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState(), flingBehavior = com.mobilegh.ui.components.rememberDampedFlingBehavior()).padding(vertical = 4.dp)) {
        PermissionsSetting(owner, name, permissions)
        if (permissions.data?.let { it.enabled && it.allowedActions == "selected" } == true) {
            val selected = rememberLoader("actions-selected") { GitHub.actionSelectedActions(owner, name, it) }
            SelectedActionsSetting(owner, name, selected, repo.isPrivate)
        }
        RetentionSetting(owner, name, retention)
        if (repo.isPrivate) {
            PrivateAccessSetting(owner, name, repo.owner.type == "Organization")
            PrivateForksSetting(owner, name)
        } else {
            val forkApproval = rememberLoader("actions-fork-approval") { GitHub.actionForkApproval(owner, name, it) }
            ForkApprovalSetting(owner, name, forkApproval)
        }
        WorkflowSetting(owner, name, workflow)
    }
}

private fun formatAllowedActions(allowed: String): String = when (allowed) {
    "all" -> tr("允许所有 Actions 和可重用工作流")
    "local_only" -> tr("仅允许此仓库中的 Actions")
    "selected" -> tr("只允许选中的 Actions")
    else -> allowed
}

private fun formatForkApproval(policy: String): String = when (policy) {
    "first_time_contributors_new_to_github" -> tr("刚加入 GitHub 且首次贡献的用户需审批")
    "first_time_contributors" -> tr("首次为此仓库做贡献的用户需审批")
    "all_external_contributors" -> tr("所有外部贡献者均需审批")
    else -> policy
}

private fun formatAccessLevel(level: String): String = when (level) {
    "none" -> tr("不允许其他私有仓库访问")
    "organization" -> tr("允许本组织的所有私有仓库访问")
    "user" -> tr("允许此账号下的所有私有仓库访问")
    else -> level
}

private fun formatWorkflowPermission(permission: String): String = when (permission) {
    "read" -> tr("只读（受限）")
    "write" -> tr("读写（完整权限）")
    else -> permission
}

@Composable
private fun PermissionsSetting(owner: String, name: String, loader: Loader<ActionPermissions>) {
    var editing by remember { mutableStateOf(false) }
    ActionSettingItem(tr("Actions 权限"), loader, tr("修改 Actions 权限"), { editing = true }) {
        val display = if (it.enabled) formatAllowedActions(it.allowedActions) else tr("已禁用 Actions")
        Text(
            text = display,
            color = Gh.c.fgMuted,
            fontSize = 13.sp,
            modifier = Modifier.semantics {
                set(SemanticsProperties.Text, listOf(AnnotatedString(display), AnnotatedString(if (it.enabled) it.allowedActions else "disabled")))
            },
        )
    }
    loader.data?.let { original ->
        if (editing) {
            var enabled by remember(original) { mutableStateOf(original.enabled) }
            var allowed by remember(original) { mutableStateOf(original.allowedActions) }
            var shaPinning by remember(original) { mutableStateOf(original.shaPinningRequired) }
            val allowedOptions = listOf("all", "local_only", "selected")
            val allowedLabels = allowedOptions.map { formatAllowedActions(it) }
            ActionEditorDialog(
                title = tr("Actions 权限"),
                onDismiss = { editing = false },
                onSave = {
                    GitHub.updateActionPermissions(owner, name, enabled, allowed, shaPinning)
                    original.copy(enabled = enabled, allowedActions = allowed, shaPinningRequired = shaPinning)
                },
                onSaved = loader::accept,
            ) { saving ->
                SwitchRow(tr("启用 Actions"), checked = enabled, enabled = !saving) { enabled = it }
                Dropdown(
                    label = formatAllowedActions(allowed),
                    options = allowedOptions,
                    onSelect = { allowed = allowedOptions[it] },
                    optionLabels = allowedLabels,
                    labelAliases = listOf(allowed),
                    enabled = !saving,
                )
                SwitchRow(tr("要求将 Actions 固定到完整的提交 SHA"), checked = shaPinning, enabled = !saving) { shaPinning = it }
            }
        }
    }
}

@Composable
private fun RetentionSetting(owner: String, name: String, loader: Loader<ActionArtifactRetention>) {
    var editing by remember { mutableStateOf(false) }
    ActionSettingItem(tr("产物和日志保留时间"), loader, tr("修改保留时间"), { editing = true }) {
        Text(trf("保留 {0} 天（上限 {1} 天）", it.days, it.maximumAllowedDays), color = Gh.c.fgMuted, fontSize = 13.sp)
    }
    loader.data?.let { original ->
        if (editing) {
            var days by remember(original) { mutableStateOf(original.days.toString()) }
            ActionEditorDialog(
                title = tr("产物和日志保留时间"),
                onDismiss = { editing = false },
                validate = {
                    val value = days.toIntOrNull()
                    when {
                        value == null || value <= 0 -> tr("请输入正整数天数")
                        value > original.maximumAllowedDays -> trf("不能超过 {0} 天", original.maximumAllowedDays)
                        else -> null
                    }
                },
                onSave = {
                    val value = days.toInt()
                    GitHub.updateActionArtifactRetention(owner, name, value)
                    original.copy(days = value)
                },
                onSaved = loader::accept,
            ) { saving ->
                GhField(days, { days = it }, tr("保留天数"), enabled = !saving)
            }
        }
    }
}

@Composable
private fun ForkApprovalSetting(owner: String, name: String, loader: Loader<ActionForkApproval>) {
    var editing by remember { mutableStateOf(false) }
    ActionSettingItem(tr("来自 Fork 的 PR 审批"), loader, tr("修改 Fork PR 审批要求"), { editing = true }) {
        val display = formatForkApproval(it.approvalPolicy)
        Text(
            text = display,
            color = Gh.c.fgMuted,
            fontSize = 13.sp,
            modifier = Modifier.semantics {
                set(SemanticsProperties.Text, listOf(AnnotatedString(display), AnnotatedString(it.approvalPolicy)))
            },
        )
    }
    loader.data?.let { original ->
        if (editing) {
            val policies = listOf(
                "first_time_contributors_new_to_github",
                "first_time_contributors",
                "all_external_contributors",
            )
            val policyLabels = policies.map { formatForkApproval(it) }
            var policy by remember(original) { mutableStateOf(original.approvalPolicy) }
            ActionEditorDialog(
                title = tr("来自 Fork 的 PR 审批"),
                onDismiss = { editing = false },
                onSave = {
                    GitHub.updateActionForkApproval(owner, name, policy)
                    original.copy(approvalPolicy = policy)
                },
                onSaved = loader::accept,
            ) { saving ->
                Dropdown(
                    label = formatForkApproval(policy),
                    options = policies,
                    onSelect = { policy = policies[it] },
                    optionLabels = policyLabels,
                    labelAliases = listOf(policy),
                    enabled = !saving,
                )
            }
        }
    }
}

@Composable
private fun PrivateAccessSetting(owner: String, name: String, organization: Boolean) {
    val loader = rememberLoader("actions-access") { GitHub.actionAccess(owner, name, it) }
    var editing by remember { mutableStateOf(false) }
    ActionSettingItem(tr("私有仓库对工作流的访问权限"), loader, tr("修改工作流访问权限"), { editing = true }) {
        val display = formatAccessLevel(it.accessLevel)
        Text(
            text = display,
            color = Gh.c.fgMuted,
            fontSize = 13.sp,
            modifier = Modifier.semantics {
                set(SemanticsProperties.Text, listOf(AnnotatedString(display), AnnotatedString(it.accessLevel)))
            },
        )
    }
    loader.data?.let { original ->
        if (editing) {
            val levels = listOf("none", if (organization) "organization" else "user")
            val levelLabels = levels.map { formatAccessLevel(it) }
            var level by remember(original) { mutableStateOf(original.accessLevel) }
            ActionEditorDialog(
                title = tr("私有仓库对工作流的访问权限"),
                onDismiss = { editing = false },
                onSave = {
                    GitHub.updateActionAccess(owner, name, level)
                    original.copy(accessLevel = level)
                },
                onSaved = loader::accept,
            ) { saving ->
                Dropdown(
                    label = formatAccessLevel(level),
                    options = levels,
                    onSelect = { level = levels[it] },
                    optionLabels = levelLabels,
                    labelAliases = listOf(level),
                    enabled = !saving,
                )
            }
        }
    }
}

@Composable
private fun PrivateForksSetting(owner: String, name: String) {
    val loader = rememberLoader("actions-private-forks") { GitHub.actionPrivateForks(owner, name, it) }
    var editing by remember { mutableStateOf(false) }
    ActionSettingItem(tr("私有仓库的 Fork 工作流"), loader, tr("修改私有仓库的 Fork 工作流设置"), { editing = true }) {
        Text(if (it.run) tr("允许来自 Fork 的 PR 运行工作流") else tr("禁止来自 Fork 的 PR 运行工作流"), color = Gh.c.fgMuted, fontSize = 13.sp)
    }
    loader.data?.let { original ->
        if (editing) {
            var run by remember(original) { mutableStateOf(original.run) }
            var writeTokens by remember(original) { mutableStateOf(original.writeTokens) }
            var secrets by remember(original) { mutableStateOf(original.secrets) }
            var approval by remember(original) { mutableStateOf(original.approval) }
            ActionEditorDialog(
                title = tr("私有仓库的 Fork 工作流"),
                onDismiss = { editing = false },
                onSave = {
                    val updated = original.copy(run = run, writeTokens = writeTokens, secrets = secrets, approval = approval)
                    GitHub.updateActionPrivateForks(owner, name, updated)
                    updated
                },
                onSaved = loader::accept,
            ) { saving ->
                SwitchRow(tr("允许来自 Fork 的 PR 运行工作流"), checked = run, enabled = !saving) { run = it }
                SwitchRow(tr("向 Fork 的工作流发送有写入权限的令牌"), checked = writeTokens, enabled = !saving) { writeTokens = it }
                SwitchRow(tr("向 Fork 的工作流发送机密和变量"), checked = secrets, enabled = !saving) { secrets = it }
                SwitchRow(tr("来自 Fork 的 PR 需审批后才能运行工作流"), checked = approval, enabled = !saving) { approval = it }
            }
        }
    }
}

@Composable
private fun SelectedActionsSetting(
    owner: String,
    name: String,
    loader: Loader<ActionSelectedActions>,
    isPrivate: Boolean,
) {
    var editing by remember { mutableStateOf(false) }
    ActionSettingItem(tr("允许的 Actions"), loader, tr("编辑允许范围"), { editing = true }) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (!isPrivate && it.patternsAllowed.isNotEmpty()) {
                Text(it.patternsAllowed.joinToString("\n"), color = Gh.c.fgMuted, fontSize = 13.sp)
            }
            Text(trf("GitHub 发布：{0} · 已验证的创建者：{1}", tr(if (it.githubOwnedAllowed) "允许" else "禁止"), tr(if (it.verifiedAllowed) "允许" else "禁止")), color = Gh.c.fgMuted, fontSize = 12.sp)
        }
    }
    loader.data?.let { original ->
        if (editing) {
            var githubOwned by remember(original) { mutableStateOf(original.githubOwnedAllowed) }
            var verified by remember(original) { mutableStateOf(original.verifiedAllowed) }
            var patterns by remember(original) { mutableStateOf(original.patternsAllowed.joinToString("\n")) }
            ActionEditorDialog(
                title = tr("允许的 Actions"),
                onDismiss = { editing = false },
                onSave = {
                    val values = if (isPrivate) null else patterns.lines().map { it.trim() }.filter { it.isNotEmpty() }
                    GitHub.updateActionSelectedActions(owner, name, githubOwned, verified, values)
                    original.copy(githubOwnedAllowed = githubOwned, verifiedAllowed = verified, patternsAllowed = values.orEmpty())
                },
                onSaved = loader::accept,
            ) { saving ->
                SwitchRow(tr("允许 GitHub 创建的 Actions"), checked = githubOwned, enabled = !saving) { githubOwned = it }
                SwitchRow(tr("允许已验证的创建者发布的 Actions"), checked = verified, enabled = !saving) { verified = it }
                if (!isPrivate) {
                    GhField(patterns, { patterns = it }, tr("Actions 匹配规则（每行一条）"), singleLine = false, minLines = 3, enabled = !saving)
                }
            }
        }
    }
}

@Composable
private fun WorkflowSetting(owner: String, name: String, loader: Loader<ActionWorkflowPermissions>) {
    var editing by remember { mutableStateOf(false) }
    ActionSettingItem(tr("工作流权限"), loader, tr("修改工作流权限"), { editing = true }) {
        Text(formatWorkflowPermission(it.defaultWorkflowPermissions), color = Gh.c.fgMuted, fontSize = 13.sp)
    }
    loader.data?.let { original ->
        if (editing) {
            var permission by remember(original) { mutableStateOf(original.defaultWorkflowPermissions) }
            var canApprove by remember(original) { mutableStateOf(original.canApprovePullRequestReviews) }
            val options = listOf("read", "write")
            val optionLabels = options.map { formatWorkflowPermission(it) }
            ActionEditorDialog(
                title = tr("工作流权限"),
                onDismiss = { editing = false },
                onSave = {
                    GitHub.updateActionWorkflowPermissions(owner, name, permission, canApprove)
                    original.copy(defaultWorkflowPermissions = permission, canApprovePullRequestReviews = canApprove)
                },
                onSaved = loader::accept,
            ) { saving ->
                Dropdown(
                    label = formatWorkflowPermission(permission),
                    options = options,
                    onSelect = { permission = options[it] },
                    optionLabels = optionLabels,
                    labelAliases = listOf(permission),
                    enabled = !saving,
                )
                SwitchRow(tr("允许工作流批准拉取请求"), checked = canApprove, enabled = !saving) { canApprove = it }
            }
        }
    }
}

@Composable
private fun <T> ActionEditorDialog(
    title: String,
    onDismiss: () -> Unit,
    onSave: suspend () -> T,
    onSaved: (T) -> Unit,
    validate: () -> String? = { null },
    content: @Composable (saving: Boolean) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    GhDialog(
        title = title,
        onDismiss = onDismiss,
        confirm = tr(if (saving) "保存中…" else "保存"),
        confirmEnabled = !saving,
        dismissEnabled = !saving,
        dismissOnClickOutside = !saving,
        onConfirm = {
            val validationError = validate()
            if (validationError != null) {
                error = validationError
            } else {
                saving = true
                error = null
                scope.launch {
                    try {
                        val updated = onSave()
                        onSaved(updated)
                        onDismiss()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        error = e.friendly()
                    } finally {
                        saving = false
                    }
                }
            }
        },
    ) {
        Column(
            Modifier.verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            content(saving)
            error?.let { Text(it, color = Gh.c.danger, fontSize = 12.sp) }
        }
    }
}

@Composable
private fun <T> ActionSettingItem(
    title: String,
    loader: Loader<T>,
    editLabel: String? = null,
    onEdit: (() -> Unit)? = null,
    content: @Composable (T) -> Unit,
) {
    Card(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
        Column(Modifier.fillMaxWidth().padding(14.dp)) {
            Row(
                Modifier.fillMaxWidth().padding(bottom = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(title, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = Gh.c.fg)
                if (editLabel != null && onEdit != null && loader.data != null) {
                    SectionActionChip(editLabel, onClick = onEdit)
                }
            }
            val data = loader.data
            when {
                data != null -> content(data)
                loader.error != null -> InlineError(loader.error!!) { loader.load(true) }
                else -> Loading(Modifier.fillMaxWidth().height(36.dp))
            }
        }
    }
}

internal fun ActionsSettingsSection.title(): String = when (this) {
    ActionsSettingsSection.General -> tr("通用权限")
    ActionsSettingsSection.Secrets -> tr("机密（Secrets）")
    ActionsSettingsSection.Variables -> tr("变量（Variables）")
    ActionsSettingsSection.Runners -> tr("运行器（Runners）")
    ActionsSettingsSection.Caches -> tr("缓存（Caches）")
    ActionsSettingsSection.Environments -> tr("环境（Environments）")
}
