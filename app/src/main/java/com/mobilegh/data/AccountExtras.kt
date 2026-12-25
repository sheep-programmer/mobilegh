package com.mobilegh.data

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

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

internal fun emailsBatchPayload(email: String) = buildJsonObject {
    put("emails", buildJsonArray { add(JsonPrimitive(email.trim())) })
}

internal fun emailVisibilityPayload(visibility: String) = buildJsonObject {
    put("visibility", visibility.trim().lowercase())
}

internal fun socialAccountUrlsPayload(url: String) = buildJsonObject {
    put("account_urls", buildJsonArray { add(JsonPrimitive(url.trim())) })
}

internal fun orgInvitationPayload(inviteeId: Long?, email: String?, role: String) = buildJsonObject {
    inviteeId?.takeIf { it > 0 }?.let { put("invitee_id", it) }
    email?.trim()?.takeIf { it.isNotEmpty() }?.let { put("email", it) }
    put("role", role)
}

object AccountExtras {
    suspend fun emails(force: Boolean = false): List<AccountEmail> = Api.get("/user/emails?per_page=100", force)
    suspend fun addEmail(email: String) {
        Api.exec("POST", "/user/emails", emailsBatchPayload(email))
        Api.invalidate("/user/emails")
    }
    suspend fun deleteEmail(email: String) {
        Api.exec("DELETE", "/user/emails", emailsBatchPayload(email))
        Api.invalidate("/user/emails")
    }
    suspend fun setEmailVisibility(visibility: String) {
        Api.exec("PATCH", "/user/email/visibility", emailVisibilityPayload(visibility))
        Api.invalidate("/user/emails")
    }

    suspend fun blockedUsers(force: Boolean = false): List<BlockedAccount> = Api.get("/user/blocks?per_page=100", force)
    suspend fun isBlocked(login: String): Boolean = Api.exists("/user/blocks/${Api.encodeSegment(login)}")
    suspend fun unblock(login: String) {
        Api.exec("DELETE", "/user/blocks/${Api.encodeSegment(login)}")
        Api.invalidate("/user/blocks")
        RepoWrite.socialChanged(login)
    }
    suspend fun block(login: String) {
        Api.exec("PUT", "/user/blocks/${Api.encodeSegment(login)}")
        Api.invalidate("/user/blocks")
        RepoWrite.socialChanged(login)
    }

    suspend fun installations(force: Boolean = false): List<AppInstallation> = Api.get<AppInstallations>("/user/installations?per_page=100", force).installations
    suspend fun socialAccounts(force: Boolean = false): List<SocialAccount> = Api.get("/user/social_accounts?per_page=100", force)
    suspend fun addSocialAccount(url: String): List<SocialAccount> =
        Api.send<List<SocialAccount>>("POST", "/user/social_accounts", socialAccountUrlsPayload(url))
            .also { Api.invalidate("/user/social_accounts") }
    suspend fun removeSocialAccount(url: String) {
        Api.exec("DELETE", "/user/social_accounts", socialAccountUrlsPayload(url))
        Api.invalidate("/user/social_accounts")
    }

    suspend fun publicizeMembership(org: String, username: String) =
        Api.exec("PUT", "/orgs/${Api.encodeSegment(org)}/public_members/${Api.encodeSegment(username)}")
    suspend fun concealMembership(org: String, username: String) =
        Api.exec("DELETE", "/orgs/${Api.encodeSegment(org)}/public_members/${Api.encodeSegment(username)}")
    suspend fun isPublicMember(org: String, username: String): Boolean =
        Api.exists("/orgs/${Api.encodeSegment(org)}/public_members/${Api.encodeSegment(username)}")
    suspend fun orgInvitations(org: String, force: Boolean = false): List<OrganizationInvitation> =
        Api.get("/orgs/${Api.encodeSegment(org)}/invitations?per_page=100", force)
    suspend fun inviteToOrg(org: String, login: String?, email: String?, role: String): OrganizationInvitation {
        val inviteeId = login?.trim()?.takeIf { it.isNotEmpty() }?.let { GitHub.user(it).id }
        return Api.send<OrganizationInvitation>(
            "POST",
            "/orgs/${Api.encodeSegment(org)}/invitations",
            orgInvitationPayload(inviteeId, email, role),
        ).also { Api.invalidate("/orgs/${Api.encodeSegment(org)}/invitations") }
    }
    suspend fun deleteOrgInvitation(org: String, id: Long) {
        Api.exec("DELETE", "/orgs/${Api.encodeSegment(org)}/invitations/$id")
        Api.invalidate("/orgs/${Api.encodeSegment(org)}/invitations")
    }
}
