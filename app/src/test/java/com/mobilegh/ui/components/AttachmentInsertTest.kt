package com.mobilegh.ui.components

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import org.junit.Assert.assertEquals
import org.junit.Test
import com.mobilegh.data.CommentAttachments
import com.mobilegh.data.WebSessionMissing
import com.mobilegh.nav.Entry
import com.mobilegh.nav.Screen
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNull

class AttachmentInsertTest {
    @get:org.junit.Rule val main = com.mobilegh.MainDispatcherRule()

    @Test fun namesAndUnknownLengthsAreValidatedBeforeUploading() {
        assertEquals("photo.jpg", CommentAttachments.normalizedName("photo.png", "image/jpeg"))
        val jpeg = byteArrayOf(0xff.toByte(), 0xd8.toByte(), 0xff.toByte()) + ByteArray(12)
        assertEquals("photo.jpg", CommentAttachments.normalizedName("photo.png", "image/png", jpeg))
        assertEquals("image.png", CommentAttachments.normalizedName("folder/image", "image/png"))
        assertEquals("a_b_.png", CommentAttachments.normalizedName("a[b].png", "image/png"))
        assertEquals(3, CommentAttachments.readAttachment("abc".byteInputStream()).size)
        assertTrue(runCatching { CommentAttachments.readAttachment("".byteInputStream()) }.isFailure)
        val big = ByteArray(CommentAttachments.MAX_SIZE.toInt() + 1)
        assertTrue(runCatching { CommentAttachments.readAttachment(big.inputStream()) }.isFailure)
    }

    @Test fun loginContinuesOnceAndDismissDoesNotRetry() = runBlocking {
        val entry = Entry(Screen.Root)
        val attempts = mutableListOf<Boolean>()
        val result = entry.uploadWithLogin({ true }) {
            attempts += it
            if (!it) throw WebSessionMissing()
            "uploaded"
        }
        assertEquals("uploaded", result)
        assertEquals(listOf(false, true), attempts)
        var prompts = 0
        val cancelled = entry.uploadWithLogin({ false }) { assertTrue(!it); throw WebSessionMissing() }
        assertNull(cancelled)
        val failure = runCatching {
            entry.uploadWithLogin({ prompts++; true }) { throw WebSessionMissing() }
        }.exceptionOrNull()
        assertTrue(failure is WebSessionMissing)
        assertEquals(1, prompts)
        entry.dispose()
    }

    @Test fun imagesUseMarkdownImageSyntax() {
        assertEquals("![a.png](https://github.com/user-attachments/assets/1)", attachmentMarkdown("https://github.com/user-attachments/assets/1", "a.png"))
    }

    @Test fun videosInsertTheBareLinkSoGitHubPlaysThem() {
        assertEquals("https://github.com/user-attachments/assets/2", attachmentMarkdown("https://github.com/user-attachments/assets/2", "clip.MP4"))
    }

    @Test fun insertsAtTheCursorWithLineBreaksAndKeepsTheCursorAfterIt() {
        val v = TextFieldValue("前文后文", TextRange(2))
        val out = insertAtCursor(v, "![x](u)")
        assertEquals("前文\n![x](u)\n后文", out.text)
        assertEquals(TextRange(2 + "\n![x](u)\n".length), out.selection)
    }

    @Test fun noExtraLeadingBreakWhenAlreadyAtALineStart() {
        val out = insertAtCursor(TextFieldValue("", TextRange(0)), "![x](u)")
        assertEquals("![x](u)\n", out.text)
        val afterNewline = insertAtCursor(TextFieldValue("a\n", TextRange(2)), "S")
        assertEquals("a\nS\n", afterNewline.text)
    }
}
