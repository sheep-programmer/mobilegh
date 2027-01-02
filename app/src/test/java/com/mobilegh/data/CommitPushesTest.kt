package com.mobilegh.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertNotEquals
import org.junit.Test

class CommitPushesTest {
    private fun c(sha: String, login: String?, at: String, message: String = "m", parent: String? = null) = Commit(
        sha = sha,
        commit = CommitInfo(message = message, author = GitActor(name = login, date = at)),
        author = login?.let { User(login = it) },
        parents = parent?.let { listOf(ShaRef(it)) } ?: emptyList(),
    )

    @Test fun commitsBySameAuthorWithinWindowFormOnePush() {
        val list = listOf(
            c("c3", "mona", "2026-11-07T10:05:00Z", "3"),
            c("c2", "mona", "2026-11-07T10:03:00Z", "2"),
            c("c1", "mona", "2026-11-07T10:00:00Z", "1", parent = "base"),
        )
        val p = splitPushes("refs/heads/main", list)
        assertEquals(1, p.size)
        assertEquals("main", p[0].ref)
        assertEquals(3, p[0].commitCount)
        assertEquals("c3", p[0].headSha)
        assertEquals("3", p[0].headMessage)
        assertEquals("base", p[0].baseSha)
        assertEquals("mona", p[0].authorLogin)
    }

    @Test fun gapOrDifferentAuthorStartsNewPush() {
        val gap = listOf(
            c("b", "mona", "2026-11-07T12:00:00Z"),
            c("a", "mona", "2026-11-07T09:00:00Z"), // 3 小时间隔
        )
        assertEquals(listOf(1, 1), splitPushes("refs/heads/main", gap).map { it.commitCount })

        val other = listOf(
            c("b", "hacker", "2026-11-07T10:00:30Z"),
            c("a", "mona", "2026-11-07T10:00:00Z"),
        )
        assertEquals(listOf(1, 1), splitPushes("refs/heads/main", other).map { it.commitCount })
    }

    @Test fun tagRefAndMissingParentAreHandled() {
        val p = splitPushes("refs/tags/v1.0", listOf(c("a", "mona", "2026-11-07T10:00:00Z"))).single()
        assertEquals("v1.0", p.ref)
        assertEquals(true, p.isTag)
        assertNull(p.baseSha)
    }

    @Test fun pushKeysStayUniqueWhenBranchesAndTagsShareACommit() {
        val commit = c("209c9250f7436c9d8e5b801d4af6a7144bbb3a6e", "mona", "2026-11-14T12:00:00Z")
        val main = splitPushes("refs/heads/main", listOf(commit)).single()
        val feature = splitPushes("refs/heads/feature", listOf(commit)).single()
        val tag = splitPushes("refs/tags/main", listOf(commit)).single()

        assertNotEquals(main.stableKey(), feature.stableKey())
        assertNotEquals(main.stableKey(), tag.stableKey())
        assertEquals(3, listOf(main, feature, tag).map { it.stableKey() }.distinct().size)
    }

    @Test fun emptyAndUnknownTimesStayUsable() {
        assertEquals(emptyList<CommitPush>(), splitPushes("refs/heads/main", emptyList()))
        val noTime = listOf(Commit(sha = "x"), Commit(sha = "y"))
        assertEquals(2, splitPushes("refs/heads/main", noTime).size)
    }

    @Test fun recentBranchOrderPrioritizesActivityAndDefaultAheadOfAlphabeticalBranches() {
        val shaA = "a".repeat(40)
        val shaB = "b".repeat(40)
        val activity = listOf(
            RepositoryEvent(1, "push", "refs/heads/pages", "2027-01-01T10:39:13Z", after = shaA),
            RepositoryEvent(2, "branch_deletion", "refs/heads/deleted-branch", "2026-12-20T08:00:00Z"),
            RepositoryEvent(3, "push", "refs/heads/deleted-branch", "2026-12-19T08:00:00Z", after = shaB),
            RepositoryEvent(4, "force_push", "refs/heads/patch-1", "2026-12-18T06:28:33Z", after = shaB),
        )
        val restBranches = listOf(
            Branch("134_0_6998_178"),
            Branch("ci"),
            Branch("master"),
            Branch("pages"),
        )
        val ordered = recentBranchOrder(activity, defaultBranch = "master", restBranches = restBranches)
        assertEquals(listOf("pages", "patch-1", "master", "134_0_6998_178", "ci"), ordered.map { it.name })
    }

    @Test fun applyActivityPushTimesUpdatesStaleCommitDateAndPrefersCommitterDate() {
        val sha = "2c8f81ccee170497ac60651337ffd25c10dffa93"
        val commit = Commit(
            sha = sha,
            commit = CommitInfo(
                message = "Update filters",
                author = GitActor(name = "uazo", date = "2026-01-01T00:00:00Z"),
                committer = GitActor(name = "uazo", date = "2026-12-30T10:00:00Z"),
            ),
            author = User(login = "uazo"),
        )
        val split = splitPushes("refs/heads/pages", listOf(commit))
        assertEquals("2026-12-30T10:00:00Z", split.single().at)

        val activityTimes = activityPushTimes(
            listOf(RepositoryEvent(1, "push", "refs/heads/pages", "2027-01-01T10:39:13Z", after = sha))
        )
        val enriched = applyActivityPushTimes(split, activityTimes)
        assertEquals("2027-01-01T10:39:13Z", enriched.single().at)
    }
}
