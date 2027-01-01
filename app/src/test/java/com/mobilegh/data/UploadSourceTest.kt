package com.mobilegh.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UploadSourceTest {
    @Test fun hiddenDirectoriesAreIncludedExceptGitInternals() {
        assertTrue(UploadSource.shouldRecurseDirectory(".github"))
        assertTrue(UploadSource.shouldRecurseDirectory(".config"))
        assertFalse(UploadSource.shouldRecurseDirectory(".git"))
    }

    @Test fun exactFileLimitStillReportsObservedTruncation() {
        val group = UploadSource.Group()
        repeat(UploadSource.MAX_FOLDER_FILES) {
            group.add(UploadSource.Entry(it.toString(), "file-$it.txt", 1L))
        }
        group.add(UploadSource.Entry("last", "extra.txt", 1L))
        val selection = GitUpload.triage(group.entries.map { it.target("docs") })
        assertEquals(UploadSource.MAX_FOLDER_FILES, selection.files.size)
        assertEquals("docs/extra.txt", selection.excluded.single().path)
        assertTrue(selection.excluded.single().skip!!.contains("超过"))
        val reduced = GitUpload.triage(group.entries.drop(1).map { it.target("docs") })
        assertEquals("last", reduced.files.last().uri)
        assertTrue(reduced.excluded.isEmpty())
    }

    @Test fun removingOnlyTheOuterFolderKeepsWorkflowAndRechecksEarlierDestinations() {
        val entry = UploadSource.Entry("uri", "app/.github/workflows/ci.yml", 5L)
        assertEquals("app/.github/workflows/ci.yml", entry.target("").path)
        assertEquals("docs/.github/workflows/ci.yml", entry.target("docs", true).path)
        val previous = UploadSource.Entry("first", ".github/workflows/ci.yml", 2L)
        val result = GitUpload.triage(listOf(previous.target(""), entry.target("", true)))
        assertEquals("first", result.files.single().uri)
        assertTrue(result.excluded.single().skip!!.contains("重复"))
        val invalid = UploadSource.Entry("", "app/cloud", 0, "loading").target("docs", true)
        assertEquals("docs/cloud", invalid.path)
        assertEquals("loading", invalid.skip)
    }

    @Test fun incompleteDirectoriesAndInvalidNamesReachTheReportWithTheirPaths() {
        val group = UploadSource.Group()
        group.exclude(".github/workflows", "loading")
        group.add(UploadSource.Entry("bad", "../bad", 1L))
        group.add(UploadSource.Entry("ok", ".github/ci.yml", 2L))
        val selection = GitUpload.triage(group.entries.map { it.target("dir") })
        assertEquals(listOf("dir/.github/workflows", "dir/../bad"), selection.excluded.map { it.path })
        assertEquals("loading", selection.excluded.first().skip)
        assertEquals("dir/.github/ci.yml", selection.files.single().path)
    }
}
