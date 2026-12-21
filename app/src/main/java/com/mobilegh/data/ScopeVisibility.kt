package com.mobilegh.data

/**
 * Visibility for entries whose API endpoint requires a particular OAuth scope.
 * A null scope set means the token's scopes are unknown, so the entry remains
 * visible and the endpoint can provide the authoritative result.
 */
fun canReadProjects(scopes: Set<String>?): Boolean =
    scopes == null || "project" in scopes || "read:project" in scopes

fun canReadPackages(scopes: Set<String>?): Boolean =
    scopes == null || "read:packages" in scopes || "write:packages" in scopes

fun canReadSshAuthKeys(scopes: Set<String>?): Boolean =
    scopes == null || "read:public_key" in scopes || "write:public_key" in scopes || "admin:public_key" in scopes

fun canReadSshSigningKeys(scopes: Set<String>?): Boolean =
    scopes == null || "read:ssh_signing_key" in scopes || "write:ssh_signing_key" in scopes || "admin:ssh_signing_key" in scopes

fun canReadGpgKeys(scopes: Set<String>?): Boolean =
    scopes == null || "read:gpg_key" in scopes || "write:gpg_key" in scopes || "admin:gpg_key" in scopes

fun canReadAnyDeveloperKeys(scopes: Set<String>?): Boolean =
    canReadSshAuthKeys(scopes) || canReadSshSigningKeys(scopes) || canReadGpgKeys(scopes)

fun canReadEmails(scopes: Set<String>?): Boolean =
    scopes == null || "user" in scopes || "user:email" in scopes

fun canManageBlocks(scopes: Set<String>?): Boolean =
    scopes == null || "user" in scopes

fun canUseCodespaces(scopes: Set<String>?): Boolean =
    scopes == null || "codespace" in scopes

fun canReadInstalledApps(token: String?, scopes: Set<String>?): Boolean =
    token != null && scopes == null && !token.startsWith("ghp_") && !token.startsWith("gho_")

fun canDeleteRepo(scopes: Set<String>?): Boolean =
    scopes == null || "delete_repo" in scopes

fun canManageEnterprise(scopes: Set<String>?): Boolean =
    scopes == null || "admin:enterprise" in scopes
