package com.mobilegh.data

import com.mobilegh.i18n.tr
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.contentOrNull

@Serializable
data class GitHubPackageRepository(val id: Long = 0, val name: String = "", val fullName: String? = null)

@Serializable
data class GitHubPackage(
    val id: Long = 0,
    val name: String = "",
    @SerialName("package_type") val packageType: String = "",
    val url: String? = null,
    val htmlUrl: String? = null,
    val repository: GitHubPackageRepository? = null,
    val owner: User? = null,
    @SerialName("version_count") val versionCount: Int = 0,
    val createdAt: String? = null,
    val updatedAt: String? = null,
    val metadata: JsonObject? = null,
)

@Serializable
data class GitHubPackageVersion(
    val id: Long = 0,
    val name: String = "",
    val url: String? = null,
    val packageHtmlUrl: String? = null,
    val createdAt: String? = null,
    val updatedAt: String? = null,
    val metadata: JsonObject? = null,
)

fun GitHubPackageVersion.containerTags(): List<String> =
    metadata?.get("container")?.jsonObject?.get("tags")?.jsonArray?.mapNotNull { it.jsonPrimitive.contentOrNull } ?: emptyList()

internal fun packageOwnerSegment(kind: ProjectOwnerKind, login: String, isOrgOwner: Boolean = false): String = when (kind) {
    ProjectOwnerKind.User -> if (Session.login.equals(login, true)) "user" else "users/${Api.encodeSegment(login)}"
    ProjectOwnerKind.Org -> "orgs/${Api.encodeSegment(login)}"
    ProjectOwnerKind.Repo -> when {
        isOrgOwner -> "orgs/${Api.encodeSegment(login)}"
        Session.login.equals(login, true) -> "user"
        else -> "users/${Api.encodeSegment(login)}"
    }
}

fun packageTypeName(type: String): String = type.trim().lowercase().let {
    if (it in setOf("container", "npm", "maven", "rubygems", "docker", "nuget")) it else "container"
}

fun packagePullCommand(type: String, owner: String, packageName: String, version: String? = null): String {
    val name = packageName.trim().trimStart('/').lowercase()
    val suffix = version?.trim()?.takeIf { it.isNotEmpty() }?.let { ":$it" }.orEmpty()
    return when (packageTypeName(type)) {
        "container", "docker" -> "docker pull ghcr.io/${owner.lowercase()}/$name$suffix"
        "npm" -> "npm install $name${version?.let { "@$it" }.orEmpty()}"
        "maven" -> "implementation(\"$name${version?.let { ":$it" }.orEmpty()}\")"
        "rubygems" -> "gem install $name${version?.let { " -v $it" }.orEmpty()}"
        "nuget" -> "dotnet add package $name${version?.let { " --version $it" }.orEmpty()}"
        else -> name
    }
}

fun GitHubPackage.belongsToRepository(repo: String): Boolean = repository?.name.equals(repo, true) ||
    repository?.fullName?.substringAfterLast('/')?.equals(repo, true) == true

object Packages {
    private suspend fun ownerSegment(kind: ProjectOwnerKind, login: String, repo: String = ""): String {
        if (kind != ProjectOwnerKind.Repo) return packageOwnerSegment(kind, login)
        val isOrg = if (repo.isNotBlank()) {
            runCatching { GitHub.repo(login, repo).owner.type.equals("Organization", true) }.getOrDefault(false)
        } else {
            runCatching { GitHub.user(login).type.equals("Organization", true) }.getOrDefault(false)
        }
        return packageOwnerSegment(kind, login, isOrgOwner = isOrg)
    }

    suspend fun list(kind: ProjectOwnerKind, login: String, repo: String = "", type: String = "container", page: Int = 1, force: Boolean = false): List<GitHubPackage> {
        val owner = ownerSegment(kind, login, repo)
        val pkgType = Api.q(packageTypeName(type))
        if (kind == ProjectOwnerKind.Repo && repo.isNotBlank()) {
            val all = mutableListOf<GitHubPackage>()
            for (p in page..(page + 4)) {
                val batch = Api.get<List<GitHubPackage>>("/$owner/packages?package_type=$pkgType&per_page=100&page=$p", force)
                all += batch.filter { it.belongsToRepository(repo) }
                if (batch.size < 100) break
            }
            return all
        }
        return Api.get("/$owner/packages?package_type=$pkgType&per_page=100&page=$page", force)
    }

    suspend fun versions(kind: ProjectOwnerKind, login: String, packageName: String, type: String = "container", page: Int = 1, force: Boolean = false, repo: String = ""): List<GitHubPackageVersion> {
        val owner = ownerSegment(kind, login, repo)
        val path = "/$owner/packages/${Api.encodeSegment(packageTypeName(type))}/${Api.encodeSegment(packageName)}/versions?per_page=100&page=$page"
        return Api.get(path, force)
    }

    suspend fun deleteVersion(kind: ProjectOwnerKind, login: String, packageName: String, type: String, versionId: Long, repo: String = "") {
        require(versionId > 0)
        val owner = ownerSegment(kind, login, repo)
        Api.exec("DELETE", "/$owner/packages/${Api.encodeSegment(packageTypeName(type))}/${Api.encodeSegment(packageName)}/versions/$versionId")
        Api.invalidate("/$owner/packages")
    }
}
