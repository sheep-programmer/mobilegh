package com.mobilegh.data

import com.mobilegh.i18n.tr
import com.mobilegh.i18n.trf
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

internal fun Repo.canSyncFork(): Boolean =
    fork && !parent?.fullName.isNullOrBlank() && permissions?.push == true && !archived && !disabled

internal fun Repo.canRenameBranch(branch: Branch): Boolean =
    !archived && !disabled && permissions?.push == true &&
        (permissions.admin || (branch.name != defaultBranch && !branch.protected))

private val objectIdPattern = Regex("[0-9a-fA-F]{40}")

internal fun validBranchRename(old: String, proposed: String): Boolean =
    old != proposed && RepoWrite.validBranch(proposed) && proposed != "HEAD" &&
        !proposed.startsWith("refs/") && !objectIdPattern.matches(proposed) &&
        proposed.split('/').none { it.startsWith('.') || it.endsWith(".lock") }

internal fun branchApiPath(owner: String, name: String, branch: String): String =
    "/repos/$owner/$name/branches/${Api.encodePath(branch).replace("/", "%2F")}"

internal fun forkSyncError(error: ApiException, branch: String): String = when (error.code) {
    409 -> trf("分支 {0} 与上游有合并冲突（409），同步未完成。请在本地合并上游、解决冲突后再推送，或通过拉取请求处理。未强制覆盖分支。", branch)
    403 -> tr("请检查分支保护规则和 Contents 写入权限。") + "\n" + error.message
    else -> error.message
}

internal object BranchOperations {
    suspend fun loadBranch(owner: String, name: String, branch: String): Branch =
        Api.get<Branch>(branchApiPath(owner, name, branch), force = true).also {
            check(it.name == branch) { tr("分支已变化，请刷新后重试") }
        }

    suspend fun sync(
        owner: String,
        name: String,
        branch: String,
        post: suspend (String, JsonObject) -> JsonObject? = { path, body -> Api.sendWrite<JsonObject>("POST", path, body) },
    ): String? {
        require(branch.isNotBlank()) { tr("请选择目标分支") }
        val result = try {
            post("/repos/$owner/$name/merge-upstream", buildJsonObject {
                put("branch", branch)
            })
        } catch (error: ApiException) {
            throw ApiException(error.code, forkSyncError(error, branch))
        }
        RepoWrite.changed(owner, name)
        return result.str("merge_type")
    }

    suspend fun rename(
        owner: String,
        name: String,
        branch: String,
        proposed: String,
        isDefault: Boolean,
        post: suspend (String, JsonObject) -> Unit = { path, body -> Api.exec("POST", path, body) },
    ) {
        require(validBranchRename(branch, proposed)) { tr("分支名称无效") }
        try {
            post("${branchApiPath(owner, name, branch)}/rename", buildJsonObject {
                put("new_name", proposed)
            })
        } catch (error: ApiException) {
            val reason = when {
                RepoWrite.isAlreadyExists(error) -> trf("分支 {0} 已存在", proposed)
                error.code == 403 -> tr("请检查分支规则和 Contents 写入权限。重命名默认分支还需 Administration 写入权限。") + "\n" + error.message
                else -> throw error
            }
            throw ApiException(error.code, reason)
        }
        if (isDefault) RepoWrite.reposChanged()
        RepoWrite.changed(owner, name, RepoWrite.ISSUES)
        RepoWrite.changed(owner, name)
    }
}
