package com.mobilegh.ui.components

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** File/folder pickers should prefer Android's native DocumentsUI and fall back safely when unavailable. */
class CommentAttachmentPickerTest {
    private val repoRoot by lazy {
        var dir = File(System.getProperty("user.dir") ?: ".").absoluteFile
        while (!File(dir, "app/src/main/java/com/mobilegh/ui/components").isDirectory && dir.parentFile != null) {
            dir = checkNotNull(dir.parentFile)
        }
        check(dir.isDirectory)
        dir
    }

    @Test fun attachmentsAndUploadScreensUseNativeDocumentsUiPickers() {
        val commentSource = File(repoRoot, "app/src/main/java/com/mobilegh/ui/components/CommentAttachment.kt").readText()
        assertTrue(commentSource.contains("rememberNativePickMultipleVisualMedia"))
        assertFalse(commentSource.contains("ActivityResultContracts.OpenDocument()"))

        val avatarSource = File(repoRoot, "app/src/main/java/com/mobilegh/ui/screens/AccountFeatureScreens.kt").readText()
        assertTrue(avatarSource.contains("rememberNativePickSingleImage"))

        val uploadSource = File(repoRoot, "app/src/main/java/com/mobilegh/ui/screens/FileUploadScreen.kt").readText()
        assertTrue(uploadSource.contains("rememberNativeOpenMultipleDocuments"))
        assertTrue(uploadSource.contains("rememberNativeOpenDocumentTree"))

        val fontSource = File(repoRoot, "app/src/main/java/com/mobilegh/ui/screens/ReaderFontSettings.kt").readText()
        assertTrue(fontSource.contains("rememberNativeOpenDocument"))

        val manifest = File(repoRoot, "app/src/main/AndroidManifest.xml").readText()
        assertTrue(manifest.contains("com.google.android.documentsui"))
        assertTrue(manifest.contains("com.android.documentsui"))
    }

    @Test fun selectsGmsThenAospDocumentsUiOnlyWhenPreferred() {
        assertEquals(
            "com.google.android.documentsui",
            selectNativeDocumentsUiPackage(preferNative = true) { it in NATIVE_DOCUMENTS_UI_PACKAGES },
        )
        assertEquals(
            "com.android.documentsui",
            selectNativeDocumentsUiPackage(preferNative = true) { it == "com.android.documentsui" },
        )
        assertNull(selectNativeDocumentsUiPackage(preferNative = true) { false })
        assertNull(selectNativeDocumentsUiPackage(preferNative = false) { true })
    }

    @Test fun pickerLauncherFallsBackWhenPrimaryThrows() {
        val calls = mutableListOf<String>()
        val launcher = NativePickerLauncher<String>(
            primary = { calls += "primary:$it"; throw SecurityException("blocked by ROM") },
            fallback = { calls += "fallback:$it" },
        )
        launcher.launch("*/*")
        assertEquals(listOf("primary:*/*", "fallback:*/*"), calls)
    }

    @Test fun pickerLauncherInvokesUnavailableOrRethrowsWhenBothFail() {
        var unavailable = 0
        NativePickerLauncher<String>(
            primary = { throw IllegalStateException("no primary") },
            fallback = { throw IllegalStateException("no fallback") },
            onUnavailable = { unavailable++ },
        ).launch("*/*")
        assertEquals(1, unavailable)

        assertThrows(IllegalStateException::class.java) {
            NativePickerLauncher<String>(
                primary = { throw IllegalStateException("no primary") },
                fallback = { throw IllegalStateException("no fallback") },
                onUnavailable = null,
            ).launch("*/*")
        }
    }

    @Test fun uploadPlaceholdersInsertAndReplaceInPlaceWithoutBreakingTyping() {
        val placeholders = buildUploadPlaceholders(listOf("shot.png", "shot.png", "clip.mp4"))
        assertEquals(
            listOf(
                """<!-- Uploading "shot.png"... -->""",
                """<!-- Uploading "shot.png" (2)... -->""",
                """<!-- Uploading "clip.mp4"... -->""",
            ),
            placeholders,
        )
        // 用户先选了 3 个文件，占位符立刻按独立段落插入；接着用户在占位符下面继续打字
        val initial = insertUploadPlaceholders(TextFieldValue("前文", TextRange(2)), placeholders)
        assertEquals(
            "前文\n\n<!-- Uploading \"shot.png\"... -->\n\n<!-- Uploading \"shot.png\" (2)... -->\n\n<!-- Uploading \"clip.mp4\"... -->\n\n",
            initial.text,
        )
        assertEquals(initial.text.length, initial.selection.start)

        val typed = initial.copy(
            text = initial.text + "继续打字不被打断",
            selection = TextRange((initial.text + "继续打字不被打断").length),
        )
        // 第 1 个上传成功：原地替换，光标仍停在 "继续打字不被打断" 末尾
        val afterFirst = replaceUploadPlaceholder(
            typed,
            placeholders[0],
            "![shot.png](https://github.com/user-attachments/assets/11111111-1111-1111-1111-111111111111)",
        )
        assertTrue(afterFirst.text.endsWith("\n\n继续打字不被打断"))
        assertEquals(afterFirst.text.length, afterFirst.selection.start)
        assertTrue(placeholders[1] in afterFirst.text)

        // 第 2 个上传失败：只清理对应占位符行，不破坏用户文字和光标
        val afterFail = replaceUploadPlaceholder(afterFirst, placeholders[1], null)
        assertFalse(placeholders[1] in afterFail.text)
        assertTrue(afterFail.text.endsWith("\n\n继续打字不被打断"))
        assertEquals(afterFail.text.length, afterFail.selection.start)

        // 用户若主动删掉第 3 个占位符，上传完成后不再强行插回
        val userDeletedThird = afterFail.copy(text = afterFail.text.replace(placeholders[2], ""))
        val afterThird = replaceUploadPlaceholder(
            userDeletedThird,
            placeholders[2],
            "https://github.com/user-attachments/assets/33333333-3333-3333-3333-333333333333",
        )
        assertEquals(userDeletedThird.text, afterThird.text)

        // 裸视频链接紧贴前后正文替换时自动补足空行，避免 GitHub 把视频退化成纯链接
        val tight = TextFieldValue("说明文字\n<!-- Uploading \"demo.mp4\"... -->\n补充文字", TextRange(42))
        val replacedVideo = replaceUploadPlaceholder(
            tight,
            """<!-- Uploading "demo.mp4"... -->""",
            "https://github.com/user-attachments/assets/40a002b1-2c15-49a8-9d2b-c6996374ec35",
        )
        assertEquals(
            "说明文字\n\nhttps://github.com/user-attachments/assets/40a002b1-2c15-49a8-9d2b-c6996374ec35\n\n补充文字",
            replacedVideo.text,
        )
    }

    @Test fun deletingAttachmentLinkFromTextRemovesItFromPreviewStrip() {
        val url1 = "https://github.com/user-attachments/assets/11111111-1111-1111-1111-111111111111"
        val url2 = "https://github.com/user-attachments/assets/22222222-2222-2222-2222-222222222222"
        val uploaded = listOf(
            UploadedAttachment(url1, "a.png", isVideo = false, localUri = "content://a"),
            UploadedAttachment(url2, "b.mp4", isVideo = true, localUri = "content://b"),
        )
        val bothText = "![a.png]($url1)\n$url2"
        assertEquals(listOf(url1, url2), parseEditorAttachments(bothText, uploaded).map { it.url })

        // 删除第一张图链接：预览条立刻只剩第二项
        assertEquals(listOf(url2), parseEditorAttachments(url2, uploaded).map { it.url })

        // 清空全部文本：预览条立刻清空
        assertTrue(parseEditorAttachments("", uploaded).isEmpty())
    }
}
