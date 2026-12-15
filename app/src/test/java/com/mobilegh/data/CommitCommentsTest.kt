package com.mobilegh.data

import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class CommitCommentsTest {
    private val sha = "123abcd".padEnd(40, '0')
    private val file = CommitFile(
        filename = "src/new file.kt", previousFilename = "src/old.kt", status = "renamed",
        additions = 2, deletions = 1, changes = 3,
        patch = "@@ -39,3 +39,3 @@ fun first()\n before\n-old\n+new\n after\n@@ -88 +88,2 @@\n \n+last",
    )

    private fun rows(candidate: CommitFile = file) =
        CommitCommentLine.parse(Commit(sha = sha, files = listOf(candidate)), candidate)

    @Test fun positionsCountContextAndLaterHunkHeadersButNotTheFirstHeader() {
        val choices = rows().filter { it.selectable }
        assertEquals(listOf(2, 3, 7), choices.map { it.position })
        assertEquals(listOf("old", "new", "last"), choices.map { it.text })
        assertEquals(listOf(40, null, null), choices.map { it.oldNo })
        assertEquals(listOf(null, 40, 89), choices.map { it.newNo })
        val payload = CommitComments.commentBody(sha.take(7), null, "Reply", choices.last())
        assertEquals(mapOf("body" to JsonPrimitive("Reply"), "path" to JsonPrimitive(file.filename),
            "position" to JsonPrimitive(7)), payload)
        assertEquals(JsonPrimitive(2), CommitComments.commentBody(sha, null, "Reply", choices.first())["position"])
    }

    @Test fun noNewlineMarkersCountForPositionButCannotReceiveComments() {
        val patch = "@@ -8 +8 @@\r\n-old\r\n\\ No newline at end of file\r\n+new\r\n\\ No newline at end of file\r\n"
        val parsed = rows(file.copy(patch = patch, additions = 1, changes = 2))
        assertEquals(listOf(1, 3), parsed.filter { it.selectable }.map { it.position })
        assertEquals("new", parsed[3].text)
        assertFalse(parsed[2].selectable)
        assertFalse(parsed[4].selectable)
    }

    @Test fun zeroLengthSidesAndBlankChangesUseTheCorrectFileSide() {
        val removed = file.copy(status = "removed", patch = "@@ -1 +0,0 @@\n-", additions = 0, changes = 1)
        val deletion = rows(removed).single { it.selectable }
        assertEquals(1, deletion.position)
        assertEquals(1, deletion.oldNo)
        assertNull(deletion.newNo)
        val added = file.copy(status = "added", patch = "@@ -0,0 +1,2 @@\n+\n+++code", deletions = 0, changes = 2)
        val choices = rows(added).filter { it.selectable }
        assertEquals(listOf(1, 2), choices.map { it.position })
        assertEquals(listOf(1, 2), choices.map { it.newNo })
        assertEquals(listOf("", "++code"), choices.map { it.text })
    }

    @Test fun incompleteOrInconsistentPatchNeverExposesEvenAnEarlierValidHunk() {
        val patch = requireNotNull(file.patch)
        listOf(
            file.copy(patch = patch.substringBefore("\n+last")),
            file.copy(patch = patch.substringBefore("\n@@")),
            file.copy(patch = patch.replace("+39,3", "+39,4")),
            file.copy(patch = patch.replace("+88,2", "+88,3")),
            file.copy(patch = patch.replace("+88,2", "+88")),
            file.copy(patch = patch.replace("-88", "-12")),
            file.copy(patch = patch.replace("-88", "-2147483648")),
            file.copy(patch = patch.replace("+88,2", "+2147483647,2")),
            file.copy(patch = patch.replace("-88", "-0")),
            file.copy(patch = "$patch\n..."),
            file.copy(patch = "$patch\n\\ invalid"),
            file.copy(additions = 1, deletions = 2),
            file.copy(changes = 4),
        ).forEach { assertTrue(it.toString(), rows(it).isEmpty()) }
    }

    @Test fun rejectBinaryMissingContextOnlyAndForeignFiles() {
        listOf(null, "", "Binary files differ", "GIT binary patch", "+raw", "@@@ -1 +1 @@@\n+text",
            "@@ -1 +1 @@\n ctx", file.patch + "\u0000").forEach { patch ->
            assertTrue(rows(file.copy(patch = patch)).isEmpty())
        }
        assertTrue(rows(file.copy(filename = "../other")).isEmpty())
        assertTrue(CommitCommentLine.parse(Commit(sha = sha, files = listOf(file)), file.copy(filename = "other")).isEmpty())
    }

    @Test fun cannotSubmitNotesContextMismatchedRevisionsOrRetargetAnEdit() {
        val parsed = rows()
        val change = parsed.first { it.selectable }
        parsed.filterNot { it.selectable }.forEach { row ->
            assertThrows(IllegalArgumentException::class.java) { CommitComments.commentBody(sha, null, "note", row) }
        }
        listOf("", "123abc", "123abcd/other", "123abcf").forEach { revision ->
            assertThrows(IllegalArgumentException::class.java) { CommitComments.commentBody(revision, null, "note", change) }
        }
        assertThrows(IllegalArgumentException::class.java) { CommitComments.commentBody(sha, 42, "note", change) }
        assertThrows(IllegalArgumentException::class.java) { CommitComments.commentBody(sha, null, "  ", change) }
    }

    @Test fun plainCommentsAndEditsKeepTheirBodyOnlyPayload() {
        val expected = mapOf("body" to JsonPrimitive("**note**"))
        assertEquals(expected, CommitComments.commentBody(sha, null, "**note**"))
        assertEquals(expected, CommitComments.commentBody(sha, 42, "**note**"))
        assertThrows(IllegalArgumentException::class.java) { CommitComments.commentBody(sha, 0, "note") }
        assertThrows(IllegalArgumentException::class.java) { CommitComments.commentBody(sha, null, " ") }
    }
}
