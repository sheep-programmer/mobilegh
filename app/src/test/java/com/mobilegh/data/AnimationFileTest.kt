package com.mobilegh.data

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AnimationFileTest {
    @get:Rule val temp = TemporaryFolder()
    private val gif = AnimatedImageFormats.encodeGif89a(
        2, 2, listOf(GifFrameData(IntArray(4) { -1 }, 100), GifFrameData(IntArray(4) { -65536 }, 100)),
    )

    @Test fun chunkedResponseHandsTheWholePrefixAndNextByteToDisk() {
        var result: AnimationFile? = null
        gif.inputStream().use { input ->
            assertNull(ImageContent.readLimited(input, 32, onOverflow = { head, next ->
                result = AnimationFile.receive(temp.root, input, -1, null, head, next)
            }))
        }
        val saved = checkNotNull(result)
        assertEquals("image/gif", saved.mime)
        assertArrayEquals(gif, saved.file.readBytes())
    }

    @Test fun invalidOrInterruptedTransfersLeaveNoFiles() {
        for (bytes in listOf(gif.dropLast(1).toByteArray(), ByteArray(120), "<html>".repeat(10).toByteArray())) {
            assertNull(AnimationFile.receive(temp.root, bytes.inputStream(), -1, null))
        }
        assertNull(AnimationFile.receive(temp.root, gif.inputStream(), gif.size + 100L, null))
        assertNull(AnimationFile.receive(temp.root, gif.inputStream(), AnimationFile.LIMIT + 1L, null))
        assertTrue(temp.root.listFiles()!!.isEmpty())
    }
}
