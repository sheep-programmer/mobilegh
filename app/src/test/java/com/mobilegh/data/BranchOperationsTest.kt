package com.mobilegh.data

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class BranchOperationsTest {
    private val writer = Repo(permissions = Permissions(push = true))
    private val admin = writer.copy(permissions = Permissions(push = true, admin = true))
    private val feature = Branch(name = "feature/mobile")

    @Test fun syncRequiresWritableForkWithKnownUpstream() {
        val fork = writer.copy(fork = true, parent = Repo(fullName = "upstream/project"))
        assertTrue(fork.canSyncFork())
        assertFalse(fork.copy(fork = false).canSyncFork())
        assertFalse(fork.copy(parent = null).canSyncFork())
        assertFalse(fork.copy(permissions = Permissions(pull = true)).canSyncFork())
        assertFalse(fork.copy(archived = true).canSyncFork())
        assertFalse(fork.copy(disabled = true).canSyncFork())
    }

    @Test fun conflictStopsAfterOneRequestWithoutForceOrRefUpdates() {
        var calls = 0
        val error = assertThrows(ApiException::class.java) {
            runBlocking {
                BranchOperations.sync("me", "project", feature.name) { path, body ->
                    calls++
                    assertEquals("/repos/me/project/merge-upstream", path)
                    assertEquals(setOf("branch"), body.keys)
                    assertEquals(feature.name, body.str("branch"))
                    throw ApiException(409, "Conflict")
                }
            }
        }
        assertEquals(1, calls)
        assertEquals(409, error.code)
        assertTrue(error.message.contains(feature.name))
        assertTrue(error.message.contains("409"))
    }

    @Test fun renameRequiresAdminForDefaultAndProtectedBranches() {
        val default = Branch(name = writer.defaultBranch)
        val protectedBranch = feature.copy(protected = true)
        assertTrue(writer.canRenameBranch(feature))
        assertFalse(writer.canRenameBranch(default))
        assertFalse(writer.canRenameBranch(protectedBranch))
        assertTrue(admin.canRenameBranch(default))
        assertTrue(admin.canRenameBranch(protectedBranch))
        assertFalse(admin.copy(archived = true).canRenameBranch(default))
        assertFalse(admin.copy(disabled = true).canRenameBranch(feature))
        assertFalse(Repo().canRenameBranch(feature))
    }

    @Test fun renameChecksEveryRefComponentAndRejectsReservedNames() {
        listOf(
            "", "main", ".hidden", "a/.hidden", "a.lock/b", "feature//test", "bug..fix", "a@{1}",
            "refs/heads/main", "HEAD", "-bad", "a b", "a".repeat(40),
        ).forEach { assertFalse(it, validBranchRename("main", it)) }
        assertTrue(validBranchRename("main", "feature/界面+1"))
        assertTrue(validBranchRename("main", "Main"))
    }

    @Test fun renameEscapesSlashAndPlusAndSendsOnlyNewName() {
        val error = assertThrows(ApiException::class.java) {
            runBlocking {
                BranchOperations.rename("me", "project", "feature/a+b", "next/ui", false) { path, body ->
                    assertEquals("/repos/me/project/branches/feature%2Fa%2Bb/rename", path)
                    assertEquals(setOf("new_name"), body.keys)
                    assertEquals("next/ui", body.str("new_name"))
                    throw ApiException(422, "Reference already exists")
                }
            }
        }
        assertEquals(422, error.code)
        assertTrue(error.message.contains("next/ui"))
    }
}
