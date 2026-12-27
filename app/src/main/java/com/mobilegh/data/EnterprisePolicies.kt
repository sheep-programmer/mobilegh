package com.mobilegh.data

import com.mobilegh.i18n.tr
import com.mobilegh.i18n.trf
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

private val enterpriseSlug = Regex("[A-Za-z0-9]+(?:-[A-Za-z0-9]+)*")
private val booleanChoices = listOf("true", "false")

internal fun validEnterpriseSlug(slug: String): Boolean = enterpriseSlug.matches(slug)

internal fun enterpriseAccessError(token: String?, scopes: Set<String>?): String? = when {
    token.isNullOrBlank() -> tr("请先登录 GitHub")
    token.startsWith("github_pat_") || token.startsWith("ghu_") || token.startsWith("ghs_") ->
        tr("企业 Actions 策略不支持细粒度 PAT 或 GitHub App 令牌")
    scopes != null && "admin:enterprise" !in scopes -> tr("当前令牌缺少 admin:enterprise 权限")
    else -> null
}

internal enum class EnterprisePolicyGroup(val suffix: String) {
    Actions(""),
    Selected("/selected-actions"),
    Workflow("/workflow"),
    Approval("/fork-pr-contributor-approval"),
    Retention("/artifact-and-log-retention"),
    Runners("/self-hosted-runners"),
    ;

    val fields get() = EnterprisePolicy.entries.filter { it.group == this }
}

internal enum class EnterprisePolicy(
    val group: EnterprisePolicyGroup,
    val field: String,
    val choices: List<String> = booleanChoices,
) {
    Organizations(EnterprisePolicyGroup.Actions, "enabled_organizations", listOf("all", "selected", "none")),
    Allowed(EnterprisePolicyGroup.Actions, "allowed_actions", listOf("all", "local_only", "selected")),
    Pinning(EnterprisePolicyGroup.Actions, "sha_pinning_required"),
    GitHubOwned(EnterprisePolicyGroup.Selected, "github_owned_allowed"),
    Verified(EnterprisePolicyGroup.Selected, "verified_allowed"),
    Patterns(EnterprisePolicyGroup.Selected, "patterns_allowed", emptyList()),
    Token(EnterprisePolicyGroup.Workflow, "default_workflow_permissions", listOf("read", "write")),
    PullRequests(EnterprisePolicyGroup.Workflow, "can_approve_pull_request_reviews"),
    ForkApproval(EnterprisePolicyGroup.Approval, "approval_policy", listOf(
        "first_time_contributors_new_to_github", "first_time_contributors", "all_external_contributors",
    )),
    Days(EnterprisePolicyGroup.Retention, "days", emptyList()),
    Runners(EnterprisePolicyGroup.Runners, "disable_self_hosted_runners_for_all_orgs"),
    ;

    fun value(source: JsonObject): String? {
        val element = source[field]
        if (this == Patterns) {
            val patterns = element as? JsonArray ?: return null
            return patterns.map { item ->
                if (item !is JsonPrimitive || !item.isString || item.content.isBlank() ||
                    '\n' in item.content || '\r' in item.content) return null
                item.content
            }.joinToString("\n")
        }
        val raw = element as? JsonPrimitive ?: return null
        return when {
            this == Days -> raw.takeUnless { it.isString }?.intOrNull?.takeIf { it > 0 }?.toString()
            choices == booleanChoices -> raw.takeUnless { it.isString }?.booleanOrNull?.toString()
            else -> raw.content.takeIf { raw.isString && it in choices }
        }
    }

    fun validationError(input: String, source: JsonObject): String? = when (this) {
        Days -> {
            val days = input.toIntOrNull()
            val limit = (source["maximum_allowed_days"] as? JsonPrimitive)?.intOrNull
            when {
                days == null || days < 1 -> tr("天数必须是大于 0 的整数")
                limit != null && days > limit -> trf("不能超过 {0} 天", limit)
                else -> null
            }
        }
        Patterns -> if (input.isNotEmpty() && input.lines().any { line ->
            line.isBlank() || line != line.trim() || ',' in line || line.any { it.isISOControl() }
        }) tr("每行填写一条规则，不能有空行、逗号或首尾空格") else null
        else -> if (input in choices) null else tr("请选择")
    }

    fun body(source: JsonObject, input: String): JsonObject {
        val old = checkNotNull(value(source)) { tr("无法读取返回的数据，请稍后再试") }
        val error = validationError(input, source)
        require(error == null) { error.orEmpty() }
        require(old != input && (this != Days || old.toInt() != input.toInt())) { tr("策略未改变") }
        return buildJsonObject {
            if (group == EnterprisePolicyGroup.Actions && this@EnterprisePolicy != Organizations) {
                put(Organizations.field, checkNotNull(Organizations.value(source)) { tr("无法读取返回的数据，请稍后再试") })
            }
            when {
                this@EnterprisePolicy == Days -> put(field, input.toInt())
                this@EnterprisePolicy == Patterns -> put(field, JsonArray(
                    if (input.isEmpty()) emptyList() else input.lines().map { JsonPrimitive(it) },
                ))
                choices == booleanChoices -> put(field, input.toBooleanStrict())
                else -> put(field, input)
            }
        }
    }
}

internal data class EnterpriseOrganization(val id: Long, val login: String)

internal class EnterprisePoliciesClient(
    val slug: String,
    private val active: () -> Boolean,
    private val fetch: suspend (String) -> JsonObject = { Api.get<JsonObject>(it, force = true) },
    private val send: suspend (ActionRequest) -> Unit = { request ->
        val response = Api.ensureOk(Api.call(request.method, request.path, request.body))
        check(response.code == 204) { tr("未能确认策略是否生效，请刷新后核对") }
    },
) {
    init {
        require(validEnterpriseSlug(slug)) { tr("请输入有效的企业网址标识（slug）") }
    }

    private val base = "/enterprises/$slug/actions/permissions"
    private val selectedOrganizations = "$base/organizations"

    private fun requireAccount() {
        check(active()) { tr("账号已切换或登录已过期，请重新打开页面") }
    }

    private suspend fun get(path: String): JsonObject {
        requireAccount()
        val result = fetch(path)
        requireAccount()
        return result
    }

    private suspend fun write(request: ActionRequest) {
        requireAccount()
        send(request)
        requireAccount()
    }

    suspend fun load(group: EnterprisePolicyGroup): JsonObject {
        val result = get(base + group.suffix)
        check(if (group == EnterprisePolicyGroup.Actions) EnterprisePolicy.Organizations.value(result) != null
            else group.fields.any { it.value(result) != null }) { tr("无法读取返回的数据，请稍后再试") }
        return result
    }

    suspend fun save(policy: EnterprisePolicy, source: JsonObject, input: String) {
        val body = policy.body(source, input)
        if (policy.group == EnterprisePolicyGroup.Selected) requireSelected(EnterprisePolicy.Allowed)
        val current = load(policy.group)
        check(policy.value(current) == policy.value(source) &&
            (policy.group != EnterprisePolicyGroup.Actions ||
                EnterprisePolicy.Organizations.value(current) == EnterprisePolicy.Organizations.value(source))) {
            tr("企业策略已改变，请刷新后核对")
        }
        write(ActionRequest("PUT", base + policy.group.suffix, body))
    }

    private suspend fun requireSelected(policy: EnterprisePolicy) {
        check(policy.value(load(EnterprisePolicyGroup.Actions)) == "selected") {
            tr("企业策略已改变，请刷新后核对")
        }
    }

    private fun organization(raw: JsonObject): EnterpriseOrganization {
        val id = (raw["id"] as? JsonPrimitive)?.takeUnless { it.isString }?.longOrNull
        val login = (raw["login"] as? JsonPrimitive)?.takeIf { it.isString }?.content
        check(id != null && id > 0 && login != null && OrganizationCreator.isValidOrgLogin(login)) {
            tr("无法读取返回的数据，请稍后再试")
        }
        return EnterpriseOrganization(id, login)
    }

    suspend fun organizations(): List<EnterpriseOrganization> {
        val result = linkedMapOf<Long, EnterpriseOrganization>()
        var page = 1
        var total: Int? = null
        while (true) {
            val response = get("$selectedOrganizations?per_page=100&page=$page")
            val count = (response["total_count"] as? JsonPrimitive)?.intOrNull
            val batch = response["organizations"] as? JsonArray
            check(batch != null && count != null && count >= 0 && (total == null || total == count)) {
                tr("企业组织列表不完整，请刷新后重试")
            }
            total = count
            for (item in batch) {
                val org = organization(checkNotNull(item as? JsonObject) { tr("无法读取返回的数据，请稍后再试") })
                check(result.put(org.id, org) == null) { tr("企业组织列表不完整，请刷新后重试") }
            }
            if (result.size == count) return result.values.toList()
            check(batch.isNotEmpty() && result.size < count) { tr("企业组织列表不完整，请刷新后重试") }
            page++
        }
    }

    suspend fun setOrganization(login: String, removeId: Long? = null) {
        require(OrganizationCreator.isValidOrgLogin(login)) { tr("组织名称格式无效") }
        val org = organization(get("/orgs/$login"))
        check(org.login.equals(login, ignoreCase = true) && (removeId == null || org.id == removeId)) {
            tr("企业组织列表不完整，请刷新后重试")
        }
        requireSelected(EnterprisePolicy.Organizations)
        write(ActionRequest(if (removeId == null) "PUT" else "DELETE", "$selectedOrganizations/${org.id}"))
    }
}
