package com.mobilegh.ui.components

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import com.mobilegh.data.Session
import com.mobilegh.i18n.tr

/** Android 原生 SAF 文件选择器（DocumentsUI）包名：GMS 设备为前者，AOSP / 国产 ROM 为后者。 */
internal val NATIVE_DOCUMENTS_UI_PACKAGES = listOf(
    "com.google.android.documentsui",
    "com.android.documentsui",
)

/** 在不依赖 Android Framework 的情况下按优先级挑选可用的原生 DocumentsUI 包名。 */
internal fun selectNativeDocumentsUiPackage(
    preferNative: Boolean,
    isPackageUsable: (String) -> Boolean,
): String? {
    if (!preferNative) return null
    return NATIVE_DOCUMENTS_UI_PACKAGES.firstOrNull(isPackageUsable)
}

internal fun applyNativeDocumentsUi(
    context: Context,
    intent: Intent,
    preferNative: Boolean = Session.preferNativeFilePicker,
): Intent {
    val pm = context.packageManager
    val pkg = selectNativeDocumentsUiPackage(preferNative) { candidatePkg ->
        val probe = Intent(intent).setPackage(candidatePkg)
        val info = pm.resolveActivity(probe, PackageManager.MATCH_DEFAULT_ONLY)
        val ai = info?.activityInfo
        ai != null && ai.exported && ai.enabled && (ai.applicationInfo?.enabled != false)
    }
    if (pkg != null) intent.setPackage(pkg)
    return intent
}

/** 优先调用 Android 原生 DocumentsUI 的单文件选择契约，不可用时自动退回系统默认选择器。 */
open class NativeOpenDocumentContract : ActivityResultContracts.OpenDocument() {
    override fun createIntent(context: Context, input: Array<String>): Intent =
        applyNativeDocumentsUi(context, super.createIntent(context, input))
}

/** 优先调用 Android 原生 DocumentsUI 的多文件选择契约，不可用时自动退回系统默认选择器。 */
open class NativeOpenMultipleDocumentsContract : ActivityResultContracts.OpenMultipleDocuments() {
    override fun createIntent(context: Context, input: Array<String>): Intent =
        applyNativeDocumentsUi(context, super.createIntent(context, input))
}

/** 优先调用 Android 原生 DocumentsUI 的目录选择契约，不可用时自动退回系统默认选择器。 */
open class NativeOpenDocumentTreeContract : ActivityResultContracts.OpenDocumentTree() {
    override fun createIntent(context: Context, input: Uri?): Intent =
        applyNativeDocumentsUi(context, super.createIntent(context, input))
}

/** 先尝试原生 DocumentsUI；若被系统策略拦截则自动回退无包名的标准 SAF 选择器。 */
class NativePickerLauncher<I>(
    private val primary: (I) -> Unit,
    private val fallback: (I) -> Unit,
    private val onUnavailable: (() -> Unit)? = null,
) {
    fun launch(input: I) {
        try {
            primary(input)
        } catch (_: Exception) {
            try {
                fallback(input)
            } catch (e: Exception) {
                val handler = onUnavailable ?: throw e
                handler()
            }
        }
    }
}

@Composable
fun rememberNativeOpenDocument(
    rethrowOnUnavailable: Boolean = false,
    onResult: (Uri?) -> Unit,
): NativePickerLauncher<Array<String>> {
    val ctx = rememberCtx()
    val primary = rememberLauncherForActivityResult(NativeOpenDocumentContract(), onResult)
    val fallback = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument(), onResult)
    return remember(primary, fallback, ctx, rethrowOnUnavailable) {
        NativePickerLauncher(
            primary = { primary.launch(it) },
            fallback = { fallback.launch(it) },
            onUnavailable = if (rethrowOnUnavailable) null else ({ ctx.toast(tr("这台设备没有可用的文件选择器")) }),
        )
    }
}

@Composable
fun rememberNativeOpenMultipleDocuments(
    rethrowOnUnavailable: Boolean = false,
    onResult: (List<Uri>) -> Unit,
): NativePickerLauncher<Array<String>> {
    val ctx = rememberCtx()
    val primary = rememberLauncherForActivityResult(NativeOpenMultipleDocumentsContract(), onResult)
    val fallback = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments(), onResult)
    return remember(primary, fallback, ctx, rethrowOnUnavailable) {
        NativePickerLauncher(
            primary = { primary.launch(it) },
            fallback = { fallback.launch(it) },
            onUnavailable = if (rethrowOnUnavailable) null else ({ ctx.toast(tr("这台设备没有可用的文件选择器")) }),
        )
    }
}

@Composable
fun rememberNativeOpenDocumentTree(
    rethrowOnUnavailable: Boolean = false,
    onResult: (Uri?) -> Unit,
): NativePickerLauncher<Uri?> {
    val ctx = rememberCtx()
    val primary = rememberLauncherForActivityResult(NativeOpenDocumentTreeContract(), onResult)
    val fallback = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree(), onResult)
    return remember(primary, fallback, ctx, rethrowOnUnavailable) {
        NativePickerLauncher(
            primary = { primary.launch(it) },
            fallback = { fallback.launch(it) },
            onUnavailable = if (rethrowOnUnavailable) null else ({ ctx.toast(tr("这台设备没有可用的目录选择器")) }),
        )
    }
}

/**
 * 评论附件专用：优先使用 Android 原生照片/视频选择器（点按即可直接单选或多选），
 * 设备不支持 Photo Picker 时自动回退到原生 DocumentsUI 多选文件选择器。
 */
@Composable
fun rememberNativePickMultipleVisualMedia(
    onResult: (List<Uri>) -> Unit,
): () -> Unit {
    val ctx = rememberCtx()
    val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(), onResult)
    val documentFallback = rememberNativeOpenMultipleDocuments(onResult = onResult)
    return remember(photoPicker, documentFallback, ctx) {
        {
            if (ActivityResultContracts.PickVisualMedia.isPhotoPickerAvailable(ctx)) {
                try {
                    photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo))
                } catch (_: Exception) {
                    documentFallback.launch(arrayOf("image/*", "video/*"))
                }
            } else {
                documentFallback.launch(arrayOf("image/*", "video/*"))
            }
        }
    }
}

/**
 * 头像等单图场景专用：使用 Android 原生照片选择器单选，不支持时自动回退到原生 DocumentsUI 单文件选择。
 */
@Composable
fun rememberNativePickSingleImage(
    onResult: (Uri?) -> Unit,
): () -> Unit {
    val ctx = rememberCtx()
    val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia(), onResult)
    val documentFallback = rememberNativeOpenDocument(onResult = onResult)
    return remember(photoPicker, documentFallback, ctx) {
        {
            if (ActivityResultContracts.PickVisualMedia.isPhotoPickerAvailable(ctx)) {
                try {
                    photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                } catch (_: Exception) {
                    documentFallback.launch(arrayOf("image/*"))
                }
            } else {
                documentFallback.launch(arrayOf("image/*"))
            }
        }
    }
}
