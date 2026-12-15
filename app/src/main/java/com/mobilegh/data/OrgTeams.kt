package com.mobilegh.data

import com.mobilegh.i18n.tr
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

@Serializable
internal sealed interface OrgTeamRow {
    val key: String
}

@Serializable
internal data class OrgTeam(
    val slug: String,
    val name: String,
    val description: String?,
    val secret: Boolean,
) : OrgTeamRow {
    override val key get() = slug.lowercase()
}

internal enum class OrgTeamRole(val value: String) {
    Member("member"), Maintainer("maintainer"),
}

@Serializable
internal data class OrgTeamMember(val user: User, val role: OrgTeamRole) : OrgTeamRow {
    override val key get() = user.login.lowercase()
}

internal data class OrgTeamPage(
    val org: String,
    val team: OrgTeam?,
    val writable: Boolean,
    val rows: List<OrgTeamRow>,
    val total: Int,
    val next: String?,
)

internal data class OrgTeamMembership(val role: OrgTeamRole, val pending: Boolean)

internal fun teamLogin(input: String): String? =
    input.trim().removePrefix("@").takeIf { it.matches(Regex("[a-zA-Z0-9](?:[a-zA-Z0-9_-]{0,37}[a-zA-Z0-9])?")) }

internal fun teamWriteScope(scopes: Set<String>?): Boolean =
    scopes == null || scopes.any { it == "repo" || it == "write:org" || it == "admin:org" }

internal class OrgTeamsClient(
    private val viewer: String,
    private val active: () -> Boolean,
    private val graph: suspend (String, Map<String, Any?>) -> JsonObject = { query, variables ->
        Api.graphqlRoot(query, variables, force = true)
    },
    private val rest: suspend (String, String, JsonObject?) -> Resp = { method, path, body ->
        Api.call(method, path, body, force = true)
    },
) {
    private companion object {
        const val TEAM = "slug name description privacy"
        const val PAGE = "totalCount pageInfo { hasNextPage endCursor }"
        const val TEAMS = "query OrgTeams(\$org:String!, \$after:String) { viewer { login } organization(login:\$org) { " +
            "login viewerCanCreateTeams teams(first:30, after:\$after) { $PAGE nodes { $TEAM } } } }"
        const val MEMBERS = "query OrgTeamMembers(\$org:String!, \$slug:String!, \$after:String, \$kind:TeamMembershipType!) { " +
            "viewer { login } organization(login:\$org) { login team(slug:\$slug) { $TEAM viewerCanAdminister " +
            "members(first:30, after:\$after, membership:\$kind) { $PAGE edges { role node { login avatarUrl name } } } } } }"
        val SLUG = Regex("""[\p{L}\p{N}_.-]+""")
        val ORG = Regex("[A-Za-z0-9][A-Za-z0-9-]{0,38}")
    }

    private fun checkAccount() {
        check(active() && viewer.isNotBlank()) { tr("账号已切换或登录已过期，请重新打开页面") }
    }

    private fun invalid(): Nothing = error(tr("数据格式异常，请稍后重试"))

    private fun slug(value: String?): String = value?.takeIf {
        it != "." && it != ".." && SLUG.matches(it)
    } ?: invalid()

    private fun team(node: JsonObject) = OrgTeam(
        slug(node.str("slug")), node.str("name")?.takeIf { it.isNotBlank() } ?: invalid(),
        node.str("description"), when (node.str("privacy")) {
            "SECRET" -> true
            "VISIBLE" -> false
            else -> invalid()
        },
    )

    private fun role(node: JsonObject) =
        OrgTeamRole.entries.firstOrNull { it.value.equals(node.str("role"), true) } ?: invalid()

    private fun member(edge: JsonObject): OrgTeamMember {
        val node = edge.obj("node") ?: invalid()
        val login = node.str("login")?.takeIf { teamLogin(it) == it } ?: invalid()
        return OrgTeamMember(User(login = login, avatarUrl = node.str("avatarUrl").orEmpty(), name = node.str("name")), role(edge))
    }

    suspend fun page(org: String, teamSlug: String?, after: String?, inherited: Boolean = false): OrgTeamPage {
        checkAccount()
        require(ORG.matches(org)) { tr("组织名称格式无效") }
        val variables = buildMap<String, Any?> {
            put("org", org)
            put("after", after)
            if (teamSlug != null) {
                put("slug", slug(teamSlug))
                put("kind", if (inherited) "CHILD_TEAM" else "IMMEDIATE")
            }
        }
        val response = graph(if (teamSlug == null) TEAMS else MEMBERS, variables)
        checkAccount()
        response.arr("errors")?.firstOrNull()?.let { failure ->
            val reason = failure.str("message")
            throw ApiException(400, DeviceAuth.insufficientScopes(reason) ?: reason ?: tr("GraphQL 错误"))
        }
        val data = response.obj("data") ?: invalid()
        check(viewer.equals(data.obj("viewer").str("login"), true)) { tr("账号已切换，请重新打开页面") }
        val organization = data.obj("organization") ?: unavailable()
        if (!org.equals(organization.str("login"), true)) invalid()
        val container = if (teamSlug == null) organization else organization.obj("team") ?: unavailable()
        val selected = if (teamSlug == null) null else team(container)
        if (!teamSlug.equals(selected?.slug, true)) invalid()
        val permission = if (selected == null) "viewerCanCreateTeams" else "viewerCanAdminister"
        val connection = container.obj(if (selected == null) "teams" else "members") ?: invalid()
        val rows = connection.arr(if (selected == null) "nodes" else "edges")?.map { item ->
            val node = item as? JsonObject ?: invalid()
            if (selected == null) team(node) else member(node)
        } ?: invalid()
        val info = connection.obj("pageInfo") ?: invalid()
        val next = when (info.bool("hasNextPage")) {
            true -> info.str("endCursor")?.takeIf { rows.isNotEmpty() && it.isNotBlank() && it != after } ?: invalid()
            false -> null
            null -> invalid()
        }
        val total = connection.int("totalCount")?.takeIf { it >= 0 } ?: invalid()
        return OrgTeamPage(org, selected, !inherited && container[permission] == JsonPrimitive(true), rows, total, next)
    }

    private fun unavailable(): Nothing = throw ApiException(404, tr("未找到内容（可能不存在或 Token 没有权限）"))

    private fun path(page: OrgTeamPage): String {
        checkAccount()
        check(page.writable) { tr("当前登录授权权限不足") }
        require(ORG.matches(page.org)) { tr("组织名称格式无效") }
        return "/orgs/${page.org}/teams"
    }

    private suspend fun request(method: String, path: String, body: JsonObject? = null): Resp {
        checkAccount()
        val response = rest(method, path, body)
        checkAccount()
        return response
    }

    suspend fun create(page: OrgTeamPage, name: String, description: String, secret: Boolean): String {
        val base = path(page)
        require(page.team == null && name.isNotBlank()) { tr("请输入团队名称") }
        val response = Api.ensureOk(request("POST", base, buildJsonObject {
            put("name", name.trim())
            if (description.isNotBlank()) put("description", description.trim())
            put("privacy", if (secret) "secret" else "closed")
        }))
        if (response.code != 201) invalid()
        return slug(Api.plain.parseToJsonElement(response.body).str("slug"))
    }

    private fun membership(response: Resp): OrgTeamMembership {
        val result = Api.plain.parseToJsonElement(Api.ensureOk(response).body) as? JsonObject ?: invalid()
        val pending = when (result.str("state")) {
            "active" -> false
            "pending" -> true
            else -> invalid()
        }
        return OrgTeamMembership(role(result), pending)
    }

    private suspend fun membershipPath(page: OrgTeamPage, input: String, previous: OrgTeamRole?): String {
        val base = path(page)
        val team = page.team ?: invalid()
        val login = requireNotNull(teamLogin(input)) { tr("GitHub 用户名格式无效") }
        val target = "$base/${Api.encodePath(slug(team.slug))}/memberships/$login"
        val response = request("GET", target)
        if (previous == null && response.code == 404) return target
        val current = membership(response)
        check(!current.pending) { tr("该用户已有待处理的邀请") }
        check(previous != null) { tr("该用户已是团队成员") }
        check(previous == current.role) { tr("成员角色已变更，请刷新后重试") }
        return target
    }

    suspend fun setMember(
        page: OrgTeamPage, input: String, role: OrgTeamRole, previous: OrgTeamRole? = null,
    ): OrgTeamMembership {
        val target = membershipPath(page, input, previous)
        return membership(request("PUT", target, buildJsonObject { put("role", role.value) }))
    }

    suspend fun remove(page: OrgTeamPage, member: OrgTeamMember) {
        val target = membershipPath(page, member.user.login, member.role)
        val response = Api.ensureOk(request("DELETE", target))
        if (response.code != 204) invalid()
    }
}
