package com.mobilegh.data

import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DirectoryCommitsTest {
    @Test fun reorderingKeepsOnlyCommitsForMatchingPathsAndNonemptyRevisions() {
        val old = listOf(Content("A", "A", "a"), Content("B", "B", "b"), Content("C", "C", ""))
        val commits = old.associate { it.path to Commit(sha = "commit-${it.path}") }
        val rows = listOf(Content("B", "B", "changed"), old.first(), old.last(), Content("D", "D", "b"))
        assertEquals(mapOf("A" to commits.getValue("A")), DirectoryCommits.unchanged(old, rows, commits))
    }

    @Test fun nestedPathsAreVariablesAndMissingRowsKeepTheirOwnIndices() {
        val paths = listOf("src", "src/a\"b.kt", "src/文件.kt")
        val query = DirectoryCommits.query(paths)
        assertFalse(query.contains("src"))
        assertTrue(query.contains("f0:history(first:1,path:\$p0)"))
        assertTrue(query.contains("f2:history(first:1,path:\$p2)"))
        val head = Api.plain.parseToJsonElement(
            """{"oid":"unrelated","f0":{"nodes":[{"oid":"dir","message":"Folder"}]},"f1":{"nodes":[]},"f2":{"nodes":[{"oid":"file","message":"Subject\nBody","authoredDate":"A","committedDate":"B","author":{"name":"Octo","user":{"login":"octo","avatarUrl":"avatar"}}}]}}""",
        ).jsonObject
        val result = DirectoryCommits.parse(paths, head)
        assertEquals(listOf("src", "src/文件.kt"), result.keys.toList())
        assertEquals("dir", result["src"]?.sha)
        val file = result.getValue(paths[2])
        assertEquals("Subject\nBody", file.commit.message)
        assertEquals("A", file.commit.author?.date)
        assertEquals("Octo", file.commit.author?.name)
        assertEquals("B", file.commit.committer?.date)
        assertEquals("octo", file.author?.login)
        assertEquals("avatar", file.author?.avatarUrl)
    }

    @Test fun rootUsesTheHeadAndIgnoresPartialNodes() {
        val paths = listOf("", "file", "docs")
        assertFalse(DirectoryCommits.query(paths).contains("\$p0"))
        val head = Api.plain.parseToJsonElement(
            """{"oid":"head","message":"Latest","f1":null,"f2":{"nodes":[{"oid":"missing-message"}]}}""",
        ).jsonObject
        val result = DirectoryCommits.parse(paths, head)
        assertEquals(listOf(""), result.keys.toList())
        assertEquals("head", result.getValue("").sha)
    }
}
