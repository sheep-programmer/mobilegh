package com.mobilegh.data

import com.mobilegh.i18n.tr
import com.mobilegh.nav.Links
import com.mobilegh.nav.Screen
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

@Serializable
internal data class Codespace(
    val id: Long,
    val name: String,
    val owner: User,
    val repository: Repo,
    val state: String,
    val displayName: String? = null,
    val gitStatus: CodespaceGitStatus? = null,
    val machine: CodespaceMachine? = null,
    val location: String? = null,
    val billableOwner: User? = null,
    val createdAt: String? = null,
    val lastUsedAt: String? = null,
    val idleTimeoutMinutes: Int? = null,
    val retentionExpiresAt: String? = null,
    val pendingOperation: Boolean = false,
    val pendingOperationDisabledReason: String? = null,
) {
    val title get() = displayName?.takeIf { it.isNotBlank() } ?: name
    val transitioning get() = pendingOperation || state in transitionalStates

    fun allows(action: CodespaceAction): Boolean = when (action) {
        CodespaceAction.Start -> !pendingOperation && state == "Shutdown"
        CodespaceAction.Stop -> !pendingOperation && state == "Available"
        CodespaceAction.Delete -> state != "Deleted" && state != "Moved"
    }
}

@Serializable
internal data class CodespaceGitStatus(
    val ref: String? = null,
    val hasUncommittedChanges: Boolean? = null,
    val hasUnpushedChanges: Boolean? = null,
    val ahead: Int? = null,
) {
    val atRisk get() = hasUncommittedChanges == true || hasUnpushedChanges == true || (ahead ?: 0) > 0
}

@Serializable
internal data class CodespaceMachine(val name: String = "", val displayName: String? = null)

@Serializable
private data class CodespacesPage(val totalCount: Int, val codespaces: List<Codespace>)

internal enum class CodespaceAction { Start, Stop, Delete }

internal fun codespaceRepository(value: String): Screen.Repo? =
    (Links.fromInput(value) as? Screen.Repo)?.takeIf { "${it.owner}/${it.name}" == value }

internal fun filterCodespaces(items: List<Codespace>, query: String): List<Codespace> {
    val tokens = CodeReading.splitQueryTokens(query)
    if (tokens.isEmpty()) return items
    return items.filter {
        CodeReading.matchesAllTokens(tokens, it.repository.fullName, it.name, it.displayName, it.gitStatus?.ref)
    }
}

private const val USER_CODESPACES = "/user/codespaces"
private const val PAGE_SIZE = 100
private val codespaceName = Regex("[a-zA-Z0-9][a-zA-Z0-9_-]*")
private val transitionalStates = setOf("Created", "Queued", "Provisioning", "Starting", "ShuttingDown", "Exporting", "Updating", "Rebuilding")

internal class CodespacesClient(
    private val login: String,
    private val active: () -> Boolean,
    private val request: suspend (String, String, JsonObject?) -> Resp = { method, path, body ->
        Api.call(method, path, body, force = true)
    },
) {
    private fun requireAccount() {
        check(login.isNotBlank() && active()) { tr("账号已切换或登录已过期，请重新打开页面") }
    }

    private fun repository(value: String) = requireNotNull(codespaceRepository(value)) { tr("无效的仓库地址") }

    private fun verify(space: Codespace, repo: String? = null) {
        check(space.id > 0 && codespaceName.matches(space.name) && space.owner.login.equals(login, true) &&
            space.state.isNotBlank() && space.repository.fullName.isNotBlank() &&
            (repo == null || space.repository.fullName.equals(repo, true))) {
            tr("工作区信息不匹配，请刷新后重试")
        }
    }

    private suspend fun call(method: String, path: String, body: JsonObject? = null): Resp {
        requireAccount()
        val response = request(method, path, body)
        requireAccount()
        return try {
            Api.ensureOk(response)
        } catch (error: ApiException) {
            val hint = when (error.code) {
                402 -> tr("请检查 Codespaces 的用量和计费设置。")
                403, 404 -> tr("请检查仓库访问权限、组织策略和 Codespaces 授权。OAuth 或经典 PAT 需要 codespace 权限。")
                else -> throw error
            }
            throw ApiException(error.code, "${error.message}\n$hint")
        }
    }

    suspend fun list(repo: String? = null): List<Codespace> {
        val base = if (repo == null) USER_CODESPACES else {
            repository(repo)
            "/repos/$repo/codespaces"
        }
        val result = linkedMapOf<Long, Codespace>()
        var page = 1
        while (true) {
            val path = "$base?per_page=$PAGE_SIZE&page=$page"
            val batch = Api.decodeJson<CodespacesPage>(path, call("GET", path).body)
            requireAccount()
            check(batch.totalCount >= 0) { tr("GitHub 列表已变化，请刷新") }
            val previous = result.size
            for (space in batch.codespaces) {
                verify(space, repo)
                result[space.id] = space
            }
            if (result.size >= batch.totalCount) return result.values.toList()
            check(result.size > previous) { tr("GitHub 列表已变化，请刷新") }
            page++
        }
    }

    suspend fun detail(selected: Codespace): Codespace {
        verify(selected)
        val path = "$USER_CODESPACES/${selected.name}"
        val space = Api.decodeJson<Codespace>(path, call("GET", path).body)
        requireAccount()
        verify(space, selected.repository.fullName)
        check(space.id == selected.id && space.name == selected.name) { tr("工作区信息不匹配，请刷新后重试") }
        return space
    }

    suspend fun repositories(page: Int): List<String> {
        requireAccount()
        val repos = GitHub.myRepos("owner,collaborator,organization_member", "pushed", "all", page, true)
        requireAccount()
        return repos.map { it.fullName }
    }

    suspend fun branches(repo: String, page: Int): List<String> {
        val target = repository(repo)
        requireAccount()
        val branches = GitHub.branches(target.owner, target.name, page, force = true)
        requireAccount()
        return branches.map { it.name }
    }

    suspend fun create(repo: String, branch: String) {
        repository(repo)
        require(RepoWrite.validBranch(branch) && branch != "HEAD" && !branch.startsWith("refs/")) {
            tr("分支名称无效")
        }
        val response = call("POST", "/repos/$repo/codespaces", buildJsonObject {
            put("ref", branch)
            put("multi_repo_permissions_opt_out", true)
        })
        check(response.code == 201 || response.code == 202) { tr("无法确认操作结果，请先刷新工作区列表") }
    }

    suspend fun change(space: Codespace, action: CodespaceAction) {
        verify(space)
        check(space.allows(action)) { tr("工作区状态已变化，请刷新后重试") }
        val latest = detail(space)
        check(latest.state == space.state && latest.allows(action) &&
            (action != CodespaceAction.Delete || latest.gitStatus == space.gitStatus)) {
            tr("工作区状态已变化，请刷新后重试")
        }
        val path = "$USER_CODESPACES/${space.name}"
        val response = when (action) {
            CodespaceAction.Start -> call("POST", "$path/start")
            CodespaceAction.Stop -> call("POST", "$path/stop")
            CodespaceAction.Delete -> call("DELETE", path)
        }
        val accepted = when (action) {
            CodespaceAction.Delete -> response.code == 202 || response.code == 204
            CodespaceAction.Start, CodespaceAction.Stop -> response.code == 200 || response.code == 202
        }
        check(accepted) { tr("无法确认操作结果，请先刷新工作区列表") }
    }
}
