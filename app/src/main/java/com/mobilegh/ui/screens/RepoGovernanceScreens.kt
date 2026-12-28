package com.mobilegh.ui.screens

import androidx.compose.foundation.clickable
import com.mobilegh.ui.components.verticalScrollWithBar
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import android.content.ContentResolver
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import com.mobilegh.R
import com.mobilegh.data.AUTO_MERGE_METHODS
import com.mobilegh.data.Asset
import com.mobilegh.nav.LocalEntry
import com.mobilegh.nav.act
import com.mobilegh.ui.components.GhButton
import com.mobilegh.ui.components.fmtSize
import com.mobilegh.ui.components.copy
import com.mobilegh.ui.components.InlineError
import com.mobilegh.ui.components.toast
import java.io.IOException
import com.mobilegh.data.AlertCategory
import com.mobilegh.data.ScanLocation
import com.mobilegh.nav.LocalNav
import com.mobilegh.nav.Screen
import com.mobilegh.ui.components.GhField
import com.mobilegh.data.AlertLevel
import com.mobilegh.data.BranchProtection
import com.mobilegh.data.CodeScanningAlert
import com.mobilegh.data.DependabotAlert
import com.mobilegh.data.GOVERNANCE_PAGE
import com.mobilegh.data.RULESETS_PAGE
import com.mobilegh.data.RepoGovernance
import com.mobilegh.data.Ruleset
import com.mobilegh.data.RulesetEnforcement
import com.mobilegh.data.SecretAlert
import com.mobilegh.data.codeScanLevel
import com.mobilegh.data.dependabotLevel
import com.mobilegh.data.rulesetEnforcement
import com.mobilegh.i18n.tr
import com.mobilegh.i18n.trf
import com.mobilegh.nav.Loader
import com.mobilegh.nav.rememberLoader
import com.mobilegh.ui.components.Card
import com.mobilegh.ui.components.GhDialog
import com.mobilegh.ui.components.HDivider
import com.mobilegh.ui.components.RadioRow
import com.mobilegh.ui.components.Loading
import com.mobilegh.ui.components.MetadataRow
import com.mobilegh.ui.components.Oc
import com.mobilegh.ui.components.Page
import com.mobilegh.ui.components.Pill
import com.mobilegh.ui.components.ScrollbarLazyColumn
import com.mobilegh.ui.components.SectionTitle
import com.mobilegh.ui.components.boxedItems
import com.mobilegh.ui.components.fmtDateTime
import com.mobilegh.ui.components.relTime
import com.mobilegh.ui.components.rememberCtx
import com.mobilegh.ui.theme.Gh

/** 安全告警：依赖漏洞、代码扫描、密钥泄露三类开放告警。每类独立加载，一类没权限不影响其他类。 */
@Composable
fun SecurityAlertsScreen(owner: String, name: String) {
    var alertState by rememberSaveable { mutableStateOf("open") }
    var severity by rememberSaveable { mutableStateOf("") }
    var alertPage by rememberSaveable { mutableStateOf(1) }
    val repo = rememberRepoInfo(owner, name).data
    val canManage = repo != null && !repo.archived && !repo.disabled &&
        repo.permissions?.let { it.admin || it.maintain || it.push } == true
    val dependabot = rememberLoader("dependabot:$alertState:$severity:$alertPage") { RepoGovernance.dependabotAlerts(owner, name, it, alertPage, alertState, severity.ifBlank { null }) }
    val code = rememberLoader("code-scanning:$alertState:$severity:$alertPage") { RepoGovernance.codeScanningAlerts(owner, name, it, alertPage, alertState, severity.ifBlank { null }) }
    val secret = rememberLoader("secret-scanning:$alertState:$severity:$alertPage") { RepoGovernance.secretScanningAlerts(owner, name, it, alertPage, alertState, severity.ifBlank { null }) }
    val all = listOf<Loader<*>>(dependabot, code, secret)
    val colors = Gh.c
    Page(tr("安全告警"), subtitle = "$owner/$name") { pad ->
        PullToRefreshBox(all.any { it.refreshing }, { all.forEach { it.refresh(fromPull = true) } }, Modifier.padding(pad)) {
            ScrollbarLazyColumn(Modifier.fillMaxSize(), state = rememberEntryLazyListState("security-alerts")) {
                item(key = "security-filters") {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("open" to tr("未关闭"), "dismissed" to tr("已忽略"), "fixed" to tr("已修复"), "all" to tr("全部")).forEach { (value, label) ->
                            GhButton(label, Modifier.weight(1f), enabled = alertState != value) { alertState = value; alertPage = 1 }
                        }
                    }
                    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("" to tr("所有级别"), "critical" to tr("严重"), "high" to tr("高"), "medium" to tr("中"), "low" to tr("低")).forEach { (value, label) ->
                            GhButton(label, Modifier.weight(1f), enabled = severity != value) { severity = value; alertPage = 1 }
                        }
                    }
                }
                if (all.allPanelsHidden()) item { RepoPanelNote(tr("没有可查看的安全告警")) }
                governanceList(
                    tr("依赖漏洞（Dependabot）"), R.drawable.oc_package, colors.accent, dependabot,
                    tr("没有符合筛选条件的依赖漏洞"), GOVERNANCE_PAGE,
                ) { alert: DependabotAlert ->
                    val dependency = alert.dependency
                    val pkg = dependency?.pkg
                    val summary = alert.securityAdvisory?.summary.orEmpty()
                    val title = summary.ifBlank { pkg?.name.orEmpty().ifBlank { tr("依赖漏洞（Dependabot）") } }
                    val metadata = listOfNotNull(
                        pkg?.ecosystem, pkg?.name?.takeUnless { it == title },
                        dependency?.manifestPath, alert.securityAdvisory?.cveId,
                    ).filter(String::isNotBlank)
                    AlertRow(dependabotLevel(alert), title, metadata, alert.htmlUrl, alert.number, alert.createdAt,
                        owner, name, AlertCategory.Dependabot, if (canManage) dependabot else null)
                }
                governanceList(
                    tr("代码扫描（Code scanning）"), R.drawable.oc_code, colors.done, code,
                    tr("没有符合筛选条件的代码扫描告警"), GOVERNANCE_PAGE,
                ) { alert: CodeScanningAlert ->
                    val location = alert.mostRecentInstance?.location
                    val source = location?.path?.takeIf(String::isNotBlank)?.let { path ->
                        location.startLine?.let { "$path:$it" } ?: path
                    }
                    AlertRow(
                        codeScanLevel(alert), alert.rule?.description.orEmpty().ifBlank { tr("代码扫描告警") },
                        listOfNotNull(alert.tool?.name?.takeIf(String::isNotBlank), source),
                        alert.htmlUrl, alert.number, alert.createdAt,
                        owner, name, AlertCategory.Code, if (canManage) code else null, location,
                    )
                }
                governanceList(
                    tr("密钥泄露（Secret scanning）"), R.drawable.oc_key, colors.attention, secret,
                    tr("没有符合筛选条件的密钥泄露告警"), GOVERNANCE_PAGE,
                ) { alert: SecretAlert ->
                    AlertRow(
                        null, alert.secretTypeDisplayName.orEmpty().ifBlank { tr("疑似泄露的密钥") },
                        emptyList(), alert.htmlUrl, alert.number, alert.createdAt,
                        owner, name, AlertCategory.Secret, if (canManage) secret else null,
                    )
                }
                item { Spacer(Modifier.height(24.dp)) }
                if (dependabot.data.orEmpty().size >= GOVERNANCE_PAGE || code.data.orEmpty().size >= GOVERNANCE_PAGE || secret.data.orEmpty().size >= GOVERNANCE_PAGE) {
                    item(key = "security-more") {
                        GhButton(tr("加载更多"), Modifier.fillMaxWidth().padding(horizontal = 16.dp), onClick = { alertPage++ })
                    }
                }
            }
        }
    }
}

/** 分支规则：默认分支的经典保护规则，以及仓库的规则集。 */
@Composable
fun BranchRulesScreen(owner: String, name: String, ruleId: Long? = null) {
    val colors = Gh.c
    var selectedId by rememberSaveable(owner, name, ruleId) { mutableStateOf(ruleId) }
    val protection = rememberLoader("protection") { force ->
        RepoGovernance.adminDefaultBranch(owner, name, force)?.let { branch ->
            ProtectionState(branch, RepoGovernance.branchProtection(owner, name, branch, force))
        }
    }
    val rulesets = rememberLoader("rulesets") { RepoGovernance.rulesets(owner, name, it) }
    val all = listOf<Loader<*>>(protection, rulesets)
    Page(tr("分支规则"), subtitle = "$owner/$name") { pad ->
        PullToRefreshBox(all.any { it.refreshing }, { all.forEach { it.refresh(fromPull = true) } }, Modifier.padding(pad)) {
            ScrollbarLazyColumn(Modifier.fillMaxSize(), state = rememberEntryLazyListState("branch-rules")) {
                val showProtection = !protection.panelHidden() && (protection.panelData() != null || protection.panelFailure() != null)
                if (showProtection) item {
                    RepoPanelTitle(tr("默认分支保护"), R.drawable.oc_shield_lock)
                    RepoPanel(protection) { state ->
                        if (state.rules != null) ProtectionCard(state.branch, state.rules)
                        else RepoPanelNote(trf("分支 {0} 没有启用经典分支保护", state.branch), R.drawable.oc_git_branch)
                    }
                }
                val noRulesets = rulesets.panelHidden() || (rulesets.panelData()?.isEmpty() == true && rulesets.panelFailure() == null)
                if (!showProtection && noRulesets) {
                    if (all.none { it.loading }) item { RepoPanelNote(tr("没有可查看的分支规则")) }
                } else {
                    governanceList(
                        tr("规则集"), R.drawable.oc_law, colors.done, rulesets, tr("这个仓库没有规则集"), RULESETS_PAGE,
                    ) { ruleset -> RulesetRow(ruleset) { selectedId = ruleset.id } }
                }
                item { Spacer(Modifier.height(24.dp)) }
            }
        }
    }
    selectedId?.let { id ->
        val summary = rulesets.panelData()?.firstOrNull { it.id == id }
        RulesetDetails(owner, name, id, summary) { selectedId = null }
    }
}

@Composable
private fun RulesetDetails(owner: String, name: String, id: Long, summary: Ruleset?, close: () -> Unit) {
    val ctx = rememberCtx()
    val detail = rememberLoader("ruleset:$id") { RepoGovernance.ruleset(owner, name, id, it) }
    val ruleset = detail.panelData() ?: summary
    GhDialog(ruleset?.name.orEmpty().ifBlank { "${tr("规则集")} #$id" }, close) {
        Column(Modifier.fillMaxWidth().verticalScrollWithBar()) {
            if (ruleset != null) {
                RuleLine(tr("数字 ID"), id.toString())
                RuleLine(tr("状态"), enforcementText(ruleset.enforcement))
                RuleLine(tr("适用范围"), targetText(ruleset.target))
                ruleset.source?.takeIf(String::isNotBlank)?.let { RuleLine(tr("规则来源"), it) }
                fmtDateTime(ruleset.updatedAt).takeIf(String::isNotBlank)?.let { RuleLine(tr("更新时间"), it) }
                HDivider()
            }
            val failure = detail.panelFailure()
            when {
                detail.panelHidden() -> if (ruleset == null) RepoPanelNote(tr("没有可查看的分支规则"))
                failure != null -> InlineError(failure) { detail.refresh() }
                detail.data != null && ruleset != null -> {
                    val types = ruleset.rules?.joinToString("\n") { it.type.replace('_', ' ').ifBlank { tr("未知") } }
                    RuleLine(tr("规则类型"), types?.ifBlank { tr("无") } ?: tr("未知"))
                }
                else -> Loading(Modifier.fillMaxWidth().height(56.dp))
            }
            GhButton(tr("复制链接"), Modifier.fillMaxWidth(), icon = R.drawable.oc_copy) {
                ctx.copy("https://github.com/$owner/$name/rules/$id", tr("已复制链接"))
            }
        }
    }
}

private class ProtectionState(val branch: String, val rules: BranchProtection?)

private fun <Item> LazyListScope.governanceList(
    title: String,
    icon: Int,
    tint: Color,
    loader: Loader<List<Item>>,
    emptyText: String,
    limit: Int,
    row: @Composable (Item) -> Unit,
) {
    if (loader.panelHidden()) return
    val entries = loader.panelData()
    item {
        RepoPanelTitle(title, icon, tint, entries?.size, limit)
        if (entries.isNullOrEmpty()) {
            RepoPanel(loader) { RepoPanelNote(emptyText, R.drawable.oc_check_circle, Gh.c.success) }
        } else {
            loader.panelFailure()?.let { message ->
                InlineError(message, Modifier.padding(horizontal = 16.dp)) { loader.refresh() }
            }
        }
    }
    if (!entries.isNullOrEmpty()) boxedItems(entries, content = row)
}

@Composable
private fun AlertRow(
    level: AlertLevel?, title: String, metadata: List<String>, url: String, number: Int, createdAt: String?,
    owner: String, name: String, category: AlertCategory, manage: Loader<*>?, location: ScanLocation? = null,
) {
    val nav = LocalNav.current
    val entry = LocalEntry.current
    var dismissing by remember(number, category) { mutableStateOf(false) }
    val colors = Gh.c
    val ctx = rememberCtx()
    var expanded by remember(number, url) { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().clickable { expanded = true }.padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            MetadataRow {
                if (level != null) Pill(levelText(level), levelColor(level))
                if (number > 0) Text("#$number")
                relTime(createdAt).takeIf(String::isNotBlank)?.let { Text(it) }
            }
            Text(title, fontSize = 15.sp, lineHeight = 21.sp, fontWeight = FontWeight.SemiBold,
                color = colors.fg, maxLines = 3, overflow = TextOverflow.Ellipsis)
            if (metadata.isNotEmpty()) MetadataRow {
                metadata.forEach { Text(it, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            }
        }
        Oc(R.drawable.oc_chevron_right, colors.fgMuted, 14.dp)
    }
    if (expanded) GhDialog(if (number > 0) "${tr("安全告警")} #$number" else tr("安全告警"), { expanded = false }) {
        Column(Modifier.fillMaxWidth().verticalScrollWithBar(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (level != null) Pill(levelText(level), levelColor(level))
            Text(title, fontSize = 15.sp, lineHeight = 21.sp, fontWeight = FontWeight.SemiBold, color = colors.fg)
            metadata.forEach { value ->
                val path = location?.path
                val line = location?.startLine
                if (!path.isNullOrBlank() && line != null && line > 0 && value == "$path:$line") {
                    Text(value, Modifier.clickable {
                        expanded = false
                        nav.push(Screen.FileView(owner, name, path, null, line..line))
                    }, fontSize = 13.sp, color = colors.accent)
                } else Text(value, fontSize = 13.sp, lineHeight = 19.sp, color = colors.fgMuted)
            }
            fmtDateTime(createdAt).takeIf(String::isNotBlank)?.let {
                Text(trf("创建于 {0}", it), fontSize = 12.sp, color = colors.fgMuted)
            }
            if (url.isNotBlank()) GhButton(tr("复制链接"), Modifier.fillMaxWidth(), icon = R.drawable.oc_copy) {
                ctx.copy(url, tr("已复制链接"))
            }
            if (manage != null && number > 0) GhButton(tr("忽略告警"), Modifier.fillMaxWidth()) {
                expanded = false
                dismissing = true
            }
        }
    }
    if (dismissing && manage != null) {
        var reason by remember { mutableStateOf<String?>(null) }
        var comment by remember { mutableStateOf("") }
        var busy by remember { mutableStateOf(false) }
        GhDialog(trf("忽略告警 #{0}", number), { if (!busy) dismissing = false }, confirm = tr("忽略告警"),
            confirmEnabled = !busy && reason != null, onConfirm = {
                val selected = reason ?: return@GhDialog
                busy = true
                entry.act({ busy = false; ctx.toast(it) }) {
                    RepoGovernance.dismissAlert(owner, name, category, number, selected, comment)
                    dismissing = false
                    manage.refresh()
                    ctx.toast(tr("已忽略告警"))
                }
            }) {
            Column(Modifier.verticalScrollWithBar()) {
                category.reasons.forEach { value ->
                    RadioRow(reason == value, alertReason(value), enabled = !busy) { reason = value }
                }
                GhField(comment, { comment = it }, tr("说明（可选）"), singleLine = false, enabled = !busy, allowEmoji = true)
            }
        }
    }
}

private fun alertReason(value: String) = when (value) {
    "fix_started" -> tr("正在修复")
    "inaccurate", "false positive", "false_positive" -> tr("误报")
    "no_bandwidth" -> tr("暂时没有时间处理")
    "not_used" -> tr("未使用受影响的代码")
    "tolerable_risk" -> tr("风险可接受")
    "won't fix", "wont_fix" -> tr("不计划修复")
    "used in tests", "used_in_tests" -> tr("仅用于测试")
    "revoked" -> tr("密钥已撤销")
    else -> value
}

private fun levelText(level: AlertLevel): String = when (level) {
    AlertLevel.Critical -> tr("严重")
    AlertLevel.High -> tr("高危")
    AlertLevel.Medium -> tr("中危")
    AlertLevel.Low -> tr("低危")
    AlertLevel.Unknown -> tr("未知")
}

@Composable
private fun levelColor(level: AlertLevel): Color {
    val g = Gh.c
    return when (level) {
        AlertLevel.Critical, AlertLevel.High -> g.danger
        AlertLevel.Medium -> g.attention
        AlertLevel.Low, AlertLevel.Unknown -> g.fgMuted
    }
}

@Composable
private fun RulesetRow(ruleset: Ruleset, onOpen: () -> Unit) {
    val colors = Gh.c
    val tint = when (rulesetEnforcement(ruleset.enforcement)) {
        RulesetEnforcement.Active -> colors.success
        RulesetEnforcement.Evaluate -> colors.attention
        RulesetEnforcement.Disabled, RulesetEnforcement.Unknown -> colors.fgMuted
    }
    Row(
        Modifier.fillMaxWidth().clickable(enabled = ruleset.id > 0, onClick = onOpen).padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(ruleset.name.ifBlank { tr("规则集") }, fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
                color = colors.fg, maxLines = 2, overflow = TextOverflow.Ellipsis)
            MetadataRow {
                Pill(enforcementText(ruleset.enforcement), tint)
                Text(targetText(ruleset.target))
                ruleset.source?.takeIf(String::isNotBlank)?.let { Text(it, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            }
        }
        if (ruleset.id > 0) Oc(R.drawable.oc_chevron_right, colors.fgMuted, 14.dp)
    }
}

private fun enforcementText(enforcement: String) = when (rulesetEnforcement(enforcement)) {
    RulesetEnforcement.Active -> tr("生效中")
    RulesetEnforcement.Evaluate -> tr("仅评估")
    RulesetEnforcement.Disabled -> tr("已停用")
    RulesetEnforcement.Unknown -> enforcement.ifBlank { tr("未知") }
}

private fun targetText(target: String?): String = when (target?.lowercase()) {
    "branch" -> tr("作用于分支")
    "tag" -> tr("作用于标签")
    "push" -> tr("作用于推送")
    "repository" -> tr("作用于仓库")
    else -> target.orEmpty().ifBlank { tr("未知") }
}

@Composable
private fun ProtectionCard(branch: String, rules: BranchProtection) {
    Row(
        Modifier.fillMaxWidth().padding(14.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Oc(R.drawable.oc_git_branch, Gh.c.accent)
        Text(branch, Modifier.weight(1f), fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = Gh.c.fg)
        Pill(tr("已开启"), Gh.c.success)
    }
    HDivider()
    val reviews = rules.requiredPullRequestReviews
    RuleLine(tr("合并前需要审查"), buildList {
        add(when {
            reviews == null -> tr("未开启")
            reviews.requiredApprovingReviewCount == null -> tr("未知")
            reviews.requiredApprovingReviewCount == 0 -> tr("无需批准")
            else -> trf("需要 {0} 人批准", reviews.requiredApprovingReviewCount)
        })
        if (reviews?.dismissStaleReviews == true) add(tr("有新提交时撤销之前的批准"))
        if (reviews?.requireCodeOwnerReviews == true) add(tr("需要代码所有者（Code Owner）审查"))
    }.joinToString("\n"))
    HDivider()
    val checks = rules.requiredStatusChecks
    RuleLine(tr("要求状态检查通过"), when {
        checks == null -> tr("未开启")
        else -> checks.contexts.joinToString("\n").ifBlank { tr("已开启") } +
            if (checks.strict) "\n" + tr("（合并前需与目标分支同步）") else ""
    })
    HDivider()
    ProtectionToggle(tr("合并前须解决所有对话"), rules.requiredConversationResolution?.enabled)
    ProtectionToggle(tr("要求线性提交历史"), rules.requiredLinearHistory?.enabled)
    ProtectionToggle(tr("规则也适用于管理员"), rules.enforceAdmins?.enabled)
    HDivider()
    ProtectionToggle(tr("允许强制推送"), rules.allowForcePushes?.enabled, permission = true)
    ProtectionToggle(tr("允许删除分支"), rules.allowDeletions?.enabled, permission = true)
}

@Composable
private fun ProtectionToggle(label: String, enabled: Boolean?, permission: Boolean = false) {
    val color = when {
        enabled != true -> Gh.c.fgMuted
        permission -> Gh.c.attention
        else -> Gh.c.success
    }
    Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f).padding(end = 10.dp), fontSize = 14.sp, color = Gh.c.fg)
        Pill(if (permission) yesNo(enabled) else toggleText(enabled), color)
    }
}

@Composable
private fun RuleLine(label: String, value: String) {
    val g = Gh.c
    Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.Top) {
        Text(label, Modifier.weight(0.42f), fontSize = 14.sp, color = g.fgMuted)
        Spacer(Modifier.width(8.dp))
        Text(value, Modifier.weight(0.58f), fontSize = 14.sp, color = g.fg)
    }
}

private fun toggleText(enabled: Boolean?): String = when (enabled) {
    true -> tr("已开启")
    false -> tr("未开启")
    null -> tr("未知")
}

/** 开启自动合并前选择合并方式；检查通过且获得审查后，GitHub 按此方式自动合并 */
/**
 * Release 的附件区：列出已有附件，并可从系统文件选择器添加。只在编辑已存在的 Release 时显示（附件挂在 Release 上）。
 * 每个文件单独上传，上传成功一个就加入列表；中途失败时前面成功的保留，并提示失败原因。
 */
@Composable
fun ReleaseAssetsBlock(
    owner: String,
    name: String,
    releaseId: Long,
    assets: List<Asset>,
    canUpload: Boolean,
    onUploaded: (Asset) -> Unit,
) {
    val g = Gh.c
    val ctx = rememberCtx()
    val resolver = ctx.contentResolver
    val entry = LocalEntry.current
    var progress by remember { mutableStateOf<String?>(null) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNullOrEmpty()) return@rememberLauncherForActivityResult
        entry.act({
            progress = null
            ctx.toast(trf("附件上传失败：{0}", it))
        }) {
            uris.forEachIndexed { i, uri ->
                val (fileName, size) = describeDocument(resolver, uri)
                progress = trf("正在上传 {0}（{1}/{2}）", fileName, i + 1, uris.size)
                val mime = resolver.getType(uri) ?: "application/octet-stream"
                val asset = RepoGovernance.uploadReleaseAsset(owner, name, releaseId, fileName, mime, size) {
                    resolver.openInputStream(uri) ?: throw IOException(tr("无法读取所选文件"))
                }
                onUploaded(asset)
            }
            progress = null
            ctx.toast(tr("附件已上传"))
        }
    }
    SectionTitle(trf("附件（{0}）", assets.size)) {
        if (canUpload) {
            GhButton(tr("添加附件"), enabled = progress == null) { pick.launch(arrayOf("*/*")) }
        }
    }
    progress?.let { Text(it, Modifier.padding(horizontal = 16.dp), fontSize = 12.sp, color = g.accent) }
    Card(Modifier.padding(horizontal = 16.dp)) {
        if (assets.isEmpty()) {
            Text(tr("还没有附件"), Modifier.padding(14.dp), fontSize = 13.sp, color = g.fgMuted)
        } else {
            Column {
                assets.forEachIndexed { i, a ->
                    if (i > 0) HDivider()
                    Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(a.name, Modifier.weight(1f), fontSize = 14.sp, color = g.fg, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Spacer(Modifier.width(10.dp))
                        Text(fmtSize(a.size), fontSize = 12.sp, color = g.fgMuted)
                    }
                }
            }
        }
    }
    Spacer(Modifier.height(8.dp))
}

/** 读取所选文件的显示名与大小；大小未知时无法按 Content-Length 上传，直接报错 */
private fun describeDocument(resolver: ContentResolver, uri: Uri): Pair<String, Long> {
    var displayName: String? = null
    var size = -1L
    resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
        if (c.moveToFirst()) {
            displayName = c.getString(0)
            if (!c.isNull(1)) size = c.getLong(1)
        }
    }
    if (size < 0) {
        size = resolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: -1L
    }
    require(size >= 0) { tr("无法读取文件大小") }
    val fileName = displayName?.takeIf { it.isNotBlank() } ?: uri.lastPathSegment?.substringAfterLast('/') ?: "asset"
    return fileName to size
}

@Composable
fun AutoMergeDialog(busy: Boolean, onDismiss: () -> Unit, methods: List<String> = AUTO_MERGE_METHODS, onEnable: (String) -> Unit) {
    val g = Gh.c
    var method by remember(methods) { mutableStateOf(methods.firstOrNull().orEmpty()) }
    val labels = mapOf(
        "MERGE" to tr("合并提交"),
        "SQUASH" to tr("压缩合并"),
        "REBASE" to tr("变基合并"),
    )
    GhDialog(tr("开启自动合并？"), onDismiss, confirm = tr("开启自动合并"), confirmEnabled = !busy && method in methods, onConfirm = { onEnable(method) }) {
        Column {
            Text(
                tr("所有必需的检查和审查通过后，GitHub 会按你选择的方式自动合并。"),
                fontSize = 13.sp, color = g.fgMuted,
            )
            Spacer(Modifier.height(8.dp))
            methods.forEach { m ->
                RadioRow(method == m, labels[m].orEmpty()) { method = m }
            }
        }
    }
}

private fun yesNo(enabled: Boolean?): String = when (enabled) {
    true -> tr("是")
    false -> tr("否")
    null -> tr("未知")
}
