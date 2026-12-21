package com.mobilegh.data

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.JsonPrimitive

fun emailPayload(email: String) = buildJsonObject { put("email", email.trim()) }

/** Small account and organization endpoints kept separate from the established account feature model. */
@Serializable
data class AccountEmail(
    val email: String = "",
    val primary: Boolean = false,
    val verified: Boolean = false,
    val visibility: String? = null,
)

@Serializable
data class BlockedAccount(
    val login: String = "",
    val id: Long = 0,
    val avatarUrl: String = "",
    val htmlUrl: String = "",
)

@Serializable
data class SocialAccount(val provider: String = "", val url: String = "")

@Serializable
data class AppInstallationAccount(val login: String = "", val avatarUrl: String = "", val htmlUrl: String = "")

@Serializable
data class AppInstallation(
    val id: Long = 0,
    val appSlug: String? = null,
    val htmlUrl: String? = null,
    val repositorySelection: String = "selected",
    val suspendedAt: String? = null,
    val suspendedBy: User? = null,
    val account: AppInstallationAccount? = null,
)

@Serializable
data class AppInstallations(val installations: List<AppInstallation> = emptyList())

@Serializable
data class OrganizationInvitation(
    val id: Long = 0,
    val email: String? = null,
    val login: String? = null,
    val role: String = "direct_member",
    val failed: Boolean = false,
    val createdAt: String? = null,
    val inviter: User? = null,
)

object AccountExtras {
    suspend fun emails(force: Boolean = false): List<AccountEmail> = Api.get("/user/emails?per_page=100", force)
    suspend fun addEmail(email: String) = Api.exec("POST", "/user/emails", buildJsonObject {
        put("emails", kotlinx.serialization.json.buildJsonArray { add(JsonPrimitive(email)) })
    })
    suspend fun deleteEmail(email: String) = Api.exec("DELETE", "/user/emails/${Api.encodePath(email)}")
    suspend fun setEmailVisibility(email: String, visibility: String) = Api.exec(
        "PATCH", "/user/email/visibility", buildJsonObject { put("email", email); put("visibility", visibility) },
    )

    suspend fun blockedUsers(force: Boolean = false): List<BlockedAccount> = Api.get("/user/blocks?per_page=100", force)
    suspend fun isBlocked(login: String): Boolean = Api.exists("/user/blocks/${Api.encodePath(login)}")
    suspend fun unblock(login: String) = Api.exec("DELETE", "/user/blocks/${Api.encodePath(login)}")
    suspend fun block(login: String) = Api.exec("PUT", "/user/blocks/${Api.encodePath(login)}")

    suspend fun installations(force: Boolean = false): List<AppInstallation> = Api.get<AppInstallations>("/user/installations?per_page=100", force).installations
    suspend fun socialAccounts(force: Boolean = false): List<SocialAccount> = Api.get("/user/social_accounts?per_page=100", force)
    suspend fun addSocialAccount(provider: String, url: String): SocialAccount = Api.send(
        "POST", "/user/social_accounts", buildJsonObject { put("provider", provider); put("url", url) },
    )
    suspend fun removeSocialAccount(provider: String) = Api.exec("DELETE", "/user/social_accounts/${Api.encodePath(provider)}")

    suspend fun publicizeMembership(org: String, username: String) = Api.exec("PUT", "/orgs/${Api.encodePath(org)}/public_members/${Api.encodePath(username)}")
    suspend fun concealMembership(org: String, username: String) = Api.exec("DELETE", "/orgs/${Api.encodePath(org)}/public_members/${Api.encodePath(username)}")
    suspend fun isPublicMember(org: String, username: String): Boolean = Api.exists("/orgs/${Api.encodePath(org)}/public_members/${Api.encodePath(username)}")
    suspend fun orgInvitations(org: String, force: Boolean = false): List<OrganizationInvitation> = Api.get("/orgs/${Api.encodePath(org)}/invitations?per_page=100", force)
    suspend fun inviteToOrg(org: String, login: String?, email: String?, role: String): OrganizationInvitation = Api.send(
        "POST", "/orgs/${Api.encodePath(org)}/invitations", buildJsonObject {
            login?.takeIf { it.isNotBlank() }?.let { put("invitee_id", it) }
            email?.takeIf { it.isNotBlank() }?.let { put("email", it) }
            put("role", role)
        },
    )
    suspend fun deleteOrgInvitation(org: String, id: Long) = Api.exec("DELETE", "/orgs/${Api.encodePath(org)}/invitations/$id")
}
