package com.mobilegh.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScopeVisibilityTest {
    @Test fun unknownScopesKeepScopeGatedEntriesVisible() {
        assertTrue(canReadProjects(null))
        assertTrue(canReadPackages(null))
        assertTrue(canReadAnyDeveloperKeys(null))
        assertTrue(canReadEmails(null))
        assertTrue(canManageBlocks(null))
        assertTrue(canUseCodespaces(null))
    }

    @Test fun knownScopesGateProjectsAndPackages() {
        assertFalse(canReadProjects(setOf("repo")))
        assertTrue(canReadProjects(setOf("read:project")))
        assertTrue(canReadProjects(setOf("project")))
        assertFalse(canReadPackages(setOf("repo")))
        assertTrue(canReadPackages(setOf("read:packages")))
        assertTrue(canReadPackages(setOf("write:packages")))
    }

    @Test fun developerKeyScopesAreIndependentAndAnyReadableKeyIsEnough() {
        val auth = setOf("read:public_key")
        val signing = setOf("write:ssh_signing_key")
        val gpg = setOf("admin:gpg_key")
        val missing = setOf("repo")
        assertTrue(canReadSshAuthKeys(auth))
        assertFalse(canReadSshSigningKeys(auth))
        assertFalse(canReadGpgKeys(auth))
        assertTrue(canReadAnyDeveloperKeys(auth))
        assertTrue(canReadSshSigningKeys(signing))
        assertTrue(canReadAnyDeveloperKeys(signing))
        assertTrue(canReadGpgKeys(gpg))
        assertTrue(canReadAnyDeveloperKeys(gpg))
        assertFalse(canReadAnyDeveloperKeys(missing))
        assertTrue(canReadSshAuthKeys(setOf("admin:public_key")))
        assertTrue(canReadSshSigningKeys(setOf("read:ssh_signing_key")))
        assertTrue(canReadGpgKeys(setOf("write:gpg_key")))
    }

    @Test fun emailBlockAndCodespaceScopesAreGated() {
        assertTrue(canReadEmails(setOf("user")))
        assertTrue(canReadEmails(setOf("user:email")))
        assertFalse(canReadEmails(setOf("repo")))
        assertTrue(canManageBlocks(setOf("user")))
        assertFalse(canManageBlocks(setOf("user:email")))
        assertTrue(canUseCodespaces(setOf("codespace")))
        assertFalse(canUseCodespaces(setOf("repo")))
    }

    @Test fun installedAppsRequireUnknownScopesAndAUserToServerToken() {
        assertTrue(canReadInstalledApps("ghu_abc", null))
        assertFalse(canReadInstalledApps(null, null))
        assertFalse(canReadInstalledApps("ghp_abc", null))
        assertFalse(canReadInstalledApps("gho_abc", null))
        assertFalse(canReadInstalledApps("ghu_abc", setOf("repo")))
    }

    @Test fun repositoryDeletionAndEnterpriseManagementAreScopeGated() {
        assertTrue(canDeleteRepo(null))
        assertTrue(canDeleteRepo(setOf("delete_repo")))
        assertFalse(canDeleteRepo(setOf("repo")))
        assertTrue(canManageEnterprise(null))
        assertTrue(canManageEnterprise(setOf("admin:enterprise")))
        assertFalse(canManageEnterprise(setOf("repo")))
    }
}
