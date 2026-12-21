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

private fun packagePath(kind: ProjectOwnerKind, login: String, repo: String = ""): String = when (kind) {
    ProjectOwnerKind.User -> if (Session.login.equals(login, true)) "/user/packages" else "/users/${Api.encodePath(login)}/packages"
    ProjectOwnerKind.Org -> "/orgs/${Api.encodePath(login)}/packages"
    ProjectOwnerKind.Repo -> "/users/${Api.encodePath(login)}/packages"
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
    suspend fun list(kind: ProjectOwnerKind, login: String, repo: String = "", type: String = "container", page: Int = 1, force: Boolean = false): List<GitHubPackage> {
        val path = "${packagePath(kind, login, repo)}?package_type=${Api.q(packageTypeName(type))}&per_page=100&page=$page"
        val rows = Api.get<List<GitHubPackage>>(path, force)
        return if (kind == ProjectOwnerKind.Repo && repo.isNotBlank()) rows.filter { it.belongsToRepository(repo) } else rows
    }

    suspend fun versions(kind: ProjectOwnerKind, login: String, packageName: String, type: String = "container", page: Int = 1, force: Boolean = false): List<GitHubPackageVersion> {
        val owner = when (kind) {
            ProjectOwnerKind.User -> if (Session.login.equals(login, true)) "user" else "users/${Api.encodePath(login)}"
            ProjectOwnerKind.Org -> "orgs/${Api.encodePath(login)}"
            ProjectOwnerKind.Repo -> "users/${Api.encodePath(login)}"
        }
        val path = "/$owner/packages/${Api.encodePath(packageTypeName(type))}/${Api.encodePath(packageName)}/versions?per_page=100&page=$page"
        return Api.get(path, force)
    }

    suspend fun deleteVersion(kind: ProjectOwnerKind, login: String, packageName: String, type: String, versionId: Long) {
        require(versionId > 0)
        val owner = when (kind) {
            ProjectOwnerKind.User -> if (Session.login.equals(login, true)) "user" else "users/${Api.encodePath(login)}"
            ProjectOwnerKind.Org -> "orgs/${Api.encodePath(login)}"
            ProjectOwnerKind.Repo -> "users/${Api.encodePath(login)}"
        }
        Api.exec("DELETE", "/$owner/packages/${Api.encodePath(packageTypeName(type))}/${Api.encodePath(packageName)}/versions/$versionId")
    }
}
