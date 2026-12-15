package com.mobilegh.data

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class WatchedRepositoriesTest {
    private fun repo(id: Long) = Repo(
        id = id, owner = User(login = "octocat"), name = "repo-$id", fullName = "octocat/repo-$id",
    )

    @Test fun loadsAllPagesAndDeduplicatesByStableId() = runBlocking {
        val paths = mutableListOf<String>()
        val client = WatchedRepositoriesClient(active = { true }, fetch = { path ->
            paths += path
            if (paths.size == 1) (1L..100L).map(::repo) else listOf(repo(100), repo(101))
        })
        assertEquals((1L..101L).toList(), client.list().map { it.id })
        assertEquals(listOf("/user/subscriptions?per_page=100&page=1", "/user/subscriptions?per_page=100&page=2"), paths)
    }

    @Test fun repeatedFullPageCannotLoopForever() {
        val client = WatchedRepositoriesClient(active = { true }, fetch = { (1L..100L).map(::repo) })
        assertThrows(IllegalStateException::class.java) { runBlocking { client.list() } }
    }

    @Test fun searchIncludesOwnerNameAndDescription() {
        val repos = listOf(repo(1), repo(2).copy(description = "Android viewer"))
        assertEquals(repos, filterWatchedRepositories(repos, "  "))
        assertEquals(repos, filterWatchedRepositories(repos, " OCTOCAT "))
        assertEquals(repos.take(1), filterWatchedRepositories(repos, "octocat/REPO-1"))
        assertEquals(repos.takeLast(1), filterWatchedRepositories(repos, "android"))
        assertEquals(repos.takeLast(1), filterWatchedRepositories(repos, "OCTOCAT  viewer"))
        assertEquals(emptyList<Repo>(), filterWatchedRepositories(repos, "absent"))
    }

    @Test fun mismatchedRepositoryIdentityIsNotCached() {
        val client = WatchedRepositoriesClient(active = { true }, fetch = {
            listOf(repo(1).copy(fullName = "another/repository"))
        })
        assertThrows(IllegalStateException::class.java) { runBlocking { client.list() } }
    }

    @Test fun cancelAndRestoreUseTheSameRepositoryEndpoint() = runBlocking {
        val changes = mutableListOf<Pair<String, Boolean>>()
        val client = WatchedRepositoriesClient(active = { true }, change = { path, watching ->
            changes += path to watching
        })
        client.set(repo(9), false)
        client.set(repo(9), true)
        val path = "/repos/octocat/repo-9/subscription"
        assertEquals(listOf(path to false, path to true), changes)
    }

    @Test fun rejectsInactiveAccountsBeforeSendingRequests() {
        val client = WatchedRepositoriesClient(active = { false },
            fetch = { throw AssertionError("unexpected read") },
            change = { _, _ -> throw AssertionError("unexpected write") })
        assertThrows(IllegalStateException::class.java) { runBlocking { client.list() } }
        assertThrows(IllegalStateException::class.java) { runBlocking { client.set(repo(9), true) } }
    }

    @Test fun switchedAccountsCannotPublishResults() {
        var active = true
        val client = WatchedRepositoriesClient(active = { active }, fetch = {
            active = false
            listOf(repo(1))
        }, change = { _, _ -> active = false })
        assertThrows(IllegalStateException::class.java) { runBlocking { client.list() } }
        active = true
        assertThrows(IllegalStateException::class.java) { runBlocking { client.set(repo(1), false) } }
    }

    @Test fun permissionFailuresPropagateWithoutRetry() {
        var attempts = 0
        val client = WatchedRepositoriesClient(active = { true }, change = { _, _ ->
            attempts++
            throw ApiException(403, "forbidden")
        })
        val failure = assertThrows(ApiException::class.java) { runBlocking { client.set(repo(9), false) } }
        assertEquals(403, failure.code)
        assertEquals(1, attempts)
    }
}
