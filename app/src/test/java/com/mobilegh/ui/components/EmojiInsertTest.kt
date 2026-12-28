package com.mobilegh.ui.components

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import com.mobilegh.data.GitHubEmoji
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class EmojiInsertTest {
    private fun insert(value: TextFieldValue, name: String) = insertEmoji(value, requireNotNull(GitHubEmoji.find(name)))

    @Test fun replacesReversedSelectionAndFinishesComposition() {
        val original = TextFieldValue("前abc后", TextRange(4, 1), TextRange(1, 4))
        val next = insert(original, "otter")
        assertEquals("前🦦后", next.text)
        assertEquals(TextRange(3), next.selection)
        assertNull(next.composition)
    }

    @Test fun consecutiveEmojiUseUtf16CursorOffsetsAndPreserveSurroundingText() {
        val original = TextFieldValue("a\nb", TextRange(2))
        val result = insert(insert(insert(original, "woman_technologist"), "heart"), "+1")
        val before = "a\n👩\u200D💻❤️👍"
        assertEquals(before + "b", result.text)
        assertEquals(TextRange(before.length), result.selection)
    }

    @Test fun reopenedDraftAppendsToExistingText() {
        val draft = editorValue("Earlier 🦦")
        assertEquals("Earlier 🦦🚀", insert(draft, "rocket").text)
    }

    @Test fun imageOnlyEmojiUseTheGitHubShortcode() {
        val result = insert(TextFieldValue("Hello!", TextRange(5)), "octocat")
        assertEquals("Hello:octocat:!", result.text)
        assertEquals(TextRange(14), result.selection)
    }
}
