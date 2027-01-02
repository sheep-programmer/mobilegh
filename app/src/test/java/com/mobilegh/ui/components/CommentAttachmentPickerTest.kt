package com.mobilegh.ui.components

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
}
