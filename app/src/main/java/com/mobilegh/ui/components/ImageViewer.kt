package com.mobilegh.ui.components

import android.Manifest
import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.graphics.drawable.Drawable
import android.media.MediaScannerConnection
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Base64
import android.view.MotionEvent
import android.view.ViewGroup
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.mobilegh.R
import com.mobilegh.data.AppLog
import com.mobilegh.data.ImageContent
import com.mobilegh.data.ImageFetch
import com.mobilegh.ui.theme.Gh
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import com.mobilegh.i18n.tr
import com.mobilegh.i18n.trf

/** 全局图片查看器状态：任何页面调用 [open] 即可全屏查看，宿主组件 [ImageViewerHost] 放在 AppRoot */
object ImageViewer {
    var url by mutableStateOf<String?>(null)
        private set
    var title by mutableStateOf("")
        private set
    var linkUrl by mutableStateOf<String?>(null)
        private set

    fun open(src: String, alt: String = "", link: String? = null) {
        if (src.isBlank() || src.startsWith("data:")) return
        url = src
        title = alt.ifBlank { fileName(src) }
        linkUrl = link
    }

    fun close() {
        url = null
        linkUrl = null
    }

    fun fileName(src: String): String =
        src.substringBefore('?').substringBefore('#').trimEnd('/').substringAfterLast('/')
            .let { runCatching { java.net.URLDecoder.decode(it, "UTF-8") }.getOrDefault(it) }
            .ifBlank { "image" }
}

@Composable
fun ImageViewerHost() {
    val url = ImageViewer.url ?: return
    Dialog(
        onDismissRequest = ImageViewer::close,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        key(url) { ImageViewerContent(url, ImageViewer.title) }
    }
}

private data class ViewerImage(
    val data: ImageFetch.Result,
    val mime: String?,
    val bitmap: ImageBitmap? = null,
    val html: String? = null,
    val animatedSvg: Images.AnimatedSvgData? = null,
    val drawable: Drawable? = null,
    val webAspect: Float? = null,
)

private fun decodeViewerImage(data: ImageFetch.Result, url: String): ViewerImage {
    val bytes = data.bytes
    val mime = ImageContent.mimeOf("", bytes) ?: data.mime
    if (mime == "image/svg+xml") {
        Images.animatedSvg(bytes, url)?.let { return ViewerImage(data, mime, animatedSvg = it) }
    }
    if (ImageContent.isAnimatedImage(bytes)) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            Images.decodeAnimatedDrawable(bytes, 2048)?.let { return ViewerImage(data, mime, drawable = it) }
        }
    } else if (mime != "image/avif") {
        Images.decode(bytes, 4096)?.let { return ViewerImage(data, mime, bitmap = it) }
    }
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    val aspect = if (bounds.outWidth > 0 && bounds.outHeight > 0) bounds.outWidth.toFloat() / bounds.outHeight else null
    return ViewerImage(data, mime, html = webImageHtml(bytes, mime), webAspect = aspect)
}

private data class ImageLoadState(val image: ViewerImage? = null, val complete: Boolean = false)

private data class ImageSaveRequest(val bytes: ByteArray, val mime: String?, val name: String)

private val REMOTE_ANIM_URL = Regex("\\.(gif|webp)([?#]|$)", RegexOption.IGNORE_CASE)

/**
 * 超过图片链路上限（24 MB）的动图：不再读进内存，改由 WebView 直接加载原地址（动画保留）。
 * 字节为空表示「远程加载」，保存交给下载器按文件流式写盘，分享不可用。
 */
private fun remoteGif(url: String): ViewerImage? {
    val ext = REMOTE_ANIM_URL.find(url)?.groupValues?.getOrNull(1)?.lowercase() ?: return null
    val mime = if (ext == "webp") "image/webp" else "image/gif"
    return ViewerImage(ImageFetch.Result(ByteArray(0), mime), mime, null, remoteImgHtml(url))
}

private fun remoteImgHtml(url: String): String = """<!DOCTYPE html><html><head><meta name="viewport" content="width=device-width,initial-scale=1,maximum-scale=5"></head>""" +
    "<body style=\"margin:0;background:transparent;height:100vh;display:flex;align-items:center;justify-content:center\">" +
    "<img src=\"${escapeHtml(url)}\" style=\"max-width:100%;max-height:100%\"></body></html>"

@Composable
private fun ImageViewerContent(url: String, title: String) {
    val ctx = rememberCtx()
    val scope = rememberCoroutineScope()
    var reload by remember { mutableIntStateOf(0) }
    var showBars by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    var pendingSave by remember { mutableStateOf<ImageSaveRequest?>(null) }
    var renderFailed by remember(reload) { mutableStateOf(false) }
    // produceState 的 initialValue 不会在 key 改变时自动重置；重建 State，避免沿用旧图/失败结果。
    val result by key(reload) {
        produceState(ImageLoadState(), url) {
            val image = try {
                val data = withContext(Dispatchers.IO) { ImageFetch.fetchResilient(url, force = reload > 0) }
                if (data != null) withContext(Dispatchers.Default) { decodeViewerImage(data, url) } else remoteGif(url)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLog.warn("image", tr("加载图片失败"), e)
                null
            } catch (e: OutOfMemoryError) {
                AppLog.warn("image", tr("图片过大，无法显示"), e)
                null
            }
            value = ImageLoadState(image, complete = true)
        }
    }
    val image = result.image
    val data = image?.data
    val mime = image?.mime
    var showSource by remember { mutableStateOf(false) }
    if (showSource && data != null) {
        val source by produceState<String?>(null, data) {
            value = withContext(Dispatchers.Default) { data.bytes.toString(Charsets.UTF_8) }
        }
        source?.let { CodeZoomDialog(it, "xml") { showSource = false } }
    }
    val failed = (image == null && result.complete) || renderFailed

    fun save(request: ImageSaveRequest) {
        busy = true
        scope.launch {
            try {
                val exported = withContext(Dispatchers.Default) {
                    AnimatedGifExporter.prepareForGallery(request.bytes, request.mime)
                }
                val finalName = if (exported.convertedToGif) saveName(url, title, exported.mime) else request.name
                val where = withContext(Dispatchers.IO) { saveImage(ctx, exported.bytes, exported.mime, finalName) }
                ctx.toast(
                    when {
                        where == null -> tr("保存失败")
                        exported.convertedToGif -> trf("已转换为 GIF，保存到 {0}", where)
                        else -> trf("已保存到 {0}", where)
                    },
                )
            } finally {
                busy = false
            }
        }
    }
    val storagePermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val request = pendingSave
        pendingSave = null
        if (granted && request != null) save(request)
        else {
            busy = false
            if (request != null) ctx.toast(tr("请在系统设置中允许访问存储空间，再保存到相册。"))
        }
    }

    var topHeight by remember { mutableIntStateOf(0) }
    var bottomHeight by remember { mutableIntStateOf(0) }
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        if (image == null || failed) {
            Box(
                Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures(onTap = { ImageViewer.close() }) },
                contentAlignment = Alignment.Center,
            ) {
                if (failed) {
                    Column(Modifier.padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(tr("图片加载失败"), color = Color.White, fontSize = 16.sp)
                        Spacer(Modifier.height(16.dp))
                        GhButton(tr("重试"), icon = R.drawable.oc_sync) { reload++ }
                    }
                } else {
                    CircularProgressIndicator(Modifier.size(36.dp), color = Color.White)
                }
            }
        } else {
            ZoomableImage(
                image,
                topInset = if (showBars) topHeight else 0,
                bottomInset = if (showBars) bottomHeight else 0,
                onFailure = { renderFailed = true; showBars = true },
                onLongPress = { showBars = !showBars },
            )
        }

        if (showBars) {
            val link = ImageViewer.linkUrl
            Row(
                Modifier.fillMaxWidth().onSizeChanged { topHeight = it.height }.background(Color(0x99000000)).statusBarsPadding().padding(horizontal = 4.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OcButton(R.drawable.oc_x, ImageViewer::close, Color.White)
                Text(
                    title, color = Color.White, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(horizontal = 4.dp),
                )
                if (mime == "image/svg+xml" && data != null) {
                    OcButton(R.drawable.oc_code, { showSource = true }, Color.White, description = tr("查看源码"))
                }
                if (!link.isNullOrBlank()) {
                    val nav = com.mobilegh.nav.LocalNav.current
                    Row(
                        Modifier
                            .clip(androidx.compose.foundation.shape.RoundedCornerShape(14.dp))
                            .background(Color(0x33FFFFFF))
                            .clickable {
                                ImageViewer.close()
                                openHtmlLink(ctx, nav, link, title)
                            }
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Oc(R.drawable.oc_link, Color.White, 14.dp)
                        Spacer(Modifier.width(4.dp))
                        Text(tr("打开链接"), color = Color.White, fontSize = 12.sp)
                    }
                    Spacer(Modifier.width(4.dp))
                }
                MoreMenu(
                    buildList {
                        add(MenuAction(tr("复制图片链接")) { ctx.copy(url, tr("链接已复制")) })
                        if (!link.isNullOrBlank()) {
                            add(MenuAction(tr("复制链接")) { ctx.copy(link, tr("链接已复制")) })
                        }
                    },
                    tint = Color.White,
                )
            }
            if (data != null) {
                ButtonRowAdaptive(
                    Modifier.align(Alignment.BottomCenter).fillMaxWidth().onSizeChanged { bottomHeight = it.height }.background(Color(0x99000000)).navigationBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    spacing = 12.dp,
                ) {
                    GhButton(tr("保存到相册"), primary = true, icon = R.drawable.oc_download, enabled = !busy) {
                        if (data.bytes.isEmpty()) {
                            // 超大 GIF 没有读进内存：交给下载器流式写到「下载」文件夹
                            ctx.downloadFile(url, saveName(url, title, mime), isPrivate = false, mimeType = mime)
                            return@GhButton
                        }
                        val request = ImageSaveRequest(data.bytes, mime, saveName(url, title, mime))
                        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P &&
                            ContextCompat.checkSelfPermission(ctx, Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED
                        ) {
                            pendingSave = request
                            busy = true
                            try {
                                storagePermission.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                            } catch (e: Exception) {
                                pendingSave = null
                                busy = false
                                AppLog.warn("image", tr("无法申请存储权限"), e)
                                ctx.toast(tr("无法申请存储权限"))
                            }
                        } else save(request)
                    }
                    if (data.bytes.isNotEmpty()) GhButton(tr("分享"), icon = R.drawable.oc_share_android, enabled = !busy) {
                        busy = true
                        scope.launch {
                            try {
                                val exported = withContext(Dispatchers.Default) {
                                    AnimatedGifExporter.prepareForGallery(data.bytes, mime)
                                }
                                shareImage(ctx, exported.bytes, exported.mime, saveName(url, title, exported.mime))
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                AppLog.warn("image", tr("分享图片失败"), e)
                                ctx.toast(tr("分享失败"))
                            } finally {
                                busy = false
                            }
                        }
                    }
                }
            }
        }
    }
}

internal fun clampImageOffset(offset: Offset, scale: Float, viewport: IntSize, fitted: IntSize): Offset {
    if (scale <= 1f || viewport.width == 0 || viewport.height == 0) return Offset.Zero
    val horizontal = (fitted.width * scale - viewport.width).coerceAtLeast(0f) / 2f
    val vertical = (fitted.height * scale - viewport.height).coerceAtLeast(0f) / 2f
    return Offset(offset.x.coerceIn(-horizontal, horizontal), offset.y.coerceIn(-vertical, vertical))
}

@Composable
private fun ZoomableImage(image: ViewerImage, topInset: Int, bottomInset: Int, onFailure: () -> Unit, onLongPress: () -> Unit) {
    val bitmap = image.bitmap
    val svg = image.animatedSvg
    val drawable = image.drawable
    val aspectRatio = svg?.aspectRatio
        ?: drawable?.let { it.intrinsicWidth.toFloat() / it.intrinsicHeight.coerceAtLeast(1) }
        ?: bitmap?.let { it.width.toFloat() / it.height }
        ?: image.webAspect
    ImageZoomFrame(image, aspectRatio, Modifier, ImageViewer::close, onLongPress, topInset, bottomInset) {
        if (svg != null) {
            AnimatedSvgBox(svg, playing = true, modifier = Modifier.fillMaxSize().background(Gh.c.canvas))
        } else if (drawable != null) {
            AnimatedImageBox(drawable, playing = true, contentDescription = null, modifier = Modifier.fillMaxSize())
        } else if (bitmap != null) {
            val background = if (image.mime == "image/svg+xml") Modifier.background(Color.White) else Modifier
            Image(bitmap, null, background.fillMaxSize(), contentScale = ContentScale.Fit)
        } else if (image.html != null) {
            WebImage(image.html, onFailure)
        }
    }
}

@Composable
internal fun ImageZoomFrame(
    image: Any,
    aspectRatio: Float?,
    modifier: Modifier,
    onTap: () -> Unit,
    onLongPress: (() -> Unit)? = null,
    topInset: Int = 0,
    bottomInset: Int = 0,
    content: @Composable () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var animation by remember(image) { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    var scale by remember(image) { mutableFloatStateOf(1f) }
    var offset by remember(image) { mutableStateOf(Offset.Zero) }
    var box by remember { mutableStateOf(IntSize.Zero) }
    var fitted by remember { mutableStateOf(IntSize.Zero) }
    val tap by rememberUpdatedState(onTap)
    val longPress by rememberUpdatedState(onLongPress)
    val center by rememberUpdatedState(Offset(box.width / 2f, topInset + box.height / 2f))
    val density = LocalDensity.current

    fun clamp(value: Offset, factor: Float) = clampImageOffset(value, factor, box, fitted)

    Box(
        modifier.fillMaxSize()
            .pointerInput(image) {
                detectTapGestures(
                    onTap = { tap() },
                    onLongPress = if (onLongPress == null) null else { _ -> longPress?.invoke() },
                    onDoubleTap = { point ->
                        animation?.cancel()
                        val from = scale
                        val start = offset
                        val target = if (from > 1.05f) 1f else
                            (box.width.toFloat() / fitted.width.coerceAtLeast(1)).coerceIn(2.5f, 8f)
                        val end = clamp((start + center - point) * (target / from) + point - center, target)
                        animation = scope.launch {
                            animate(0f, 1f, animationSpec = tween(200)) { fraction, _ ->
                                scale = from + (target - from) * fraction
                                offset = clamp(start + (end - start) * fraction, scale)
                            }
                        }
                    },
                )
            }
            .pointerInput(image) {
                detectTransformGestures { centroid, pan, zoom, _ ->
                    animation?.cancel()
                    val ns = (scale * zoom).coerceIn(1f, 8f)
                    // 以双指中心为锚点缩放，再叠加拖动
                    val anchored = (offset - (centroid - center)) * (ns / scale) + (centroid - center)
                    offset = clamp(anchored + pan, ns)
                    scale = ns
                }
            }
            .padding(top = with(density) { topInset.toDp() }, bottom = with(density) { bottomInset.toDp() })
            .clipToBounds()
            .onSizeChanged { animation?.cancel(); box = it; offset = clamp(offset, scale) },
    ) {
        Box(
            Modifier.align(Alignment.Center).onSizeChanged { fitted = it; offset = clamp(offset, scale) }.graphicsLayer {
                scaleX = scale; scaleY = scale
                translationX = offset.x; translationY = offset.y
            }.let { layer ->
                if (aspectRatio != null && aspectRatio.isFinite() && aspectRatio > 0f) layer.aspectRatio(aspectRatio)
                    else layer.fillMaxSize()
            },
            contentAlignment = Alignment.Center,
        ) {
            content()
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun WebImage(html: String, onFailure: () -> Unit) {
    val lifecycleOwner = LocalLifecycleOwner.current
    val failure by rememberUpdatedState(onFailure)
    val webRef = remember { arrayOfNulls<ViewerWebView>(1) }
    DisposableEffect(Unit) {
        onDispose {
            webRef[0]?.release()
            webRef[0] = null
        }
    }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            webRef[0]?.takeUnless { it.released }?.let { view ->
                try {
                    when (event) {
                        Lifecycle.Event.ON_RESUME -> view.onResume()
                        Lifecycle.Event.ON_PAUSE -> view.onPause()
                        else -> Unit
                    }
                } catch (e: Exception) {
                    view.release()
                    if (webRef[0] === view) webRef[0] = null
                    AppLog.warn("image", tr("图片 WebView 生命周期调用失败"), e)
                    failure()
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }
    AndroidView(
        factory = { c ->
            FrameLayout(c).apply {
                try {
                    val view = ViewerWebView(c)
                    webRef[0] = view
                    view.apply {
                        setBackgroundColor(android.graphics.Color.BLACK)
                        settings.javaScriptEnabled = true
                        settings.setSupportZoom(false)
                        settings.displayZoomControls = false
                        settings.useWideViewPort = true
                        settings.loadWithOverviewMode = true
                        settings.allowFileAccess = false
                        settings.allowContentAccess = false
                        settings.blockNetworkLoads = true
                        addJavascriptInterface(object {
                            @android.webkit.JavascriptInterface
                            fun failed() { post { if (!released) failure() } }
                        }, "ImageEvents")
                        webViewClient = object : WebViewClient() {
                            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                                // 已退出的渲染器不能复用；只清理此回调给出的实例。
                                (view as? ViewerWebView)?.release()
                                if (webRef[0] === view) webRef[0] = null
                                AppLog.warn("image", tr("图片渲染进程退出：didCrash=") + detail.didCrash())
                                failure()
                                return true
                            }
                        }
                    }
                    addView(view, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
                    if (lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) view.onResume()
                    else view.onPause()
                    view.loadDataWithBaseURL(null, html, "text/html", "utf-8", null)
                } catch (e: Exception) {
                    webRef[0]?.release()
                    webRef[0] = null
                    AppLog.warn("image", tr("无法创建图片 WebView"), e)
                    // factory 正在构建 AndroidView，下一次主线程消息再切换到错误界面。
                    post { failure() }
                }
            }
        },
        onRelease = { container ->
            (container.getChildAt(0) as? ViewerWebView)?.let { view ->
                view.release()
                if (webRef[0] === view) webRef[0] = null
            }
        },
        modifier = Modifier.fillMaxSize(),
    )
}

private class ViewerWebView(context: Context) : WebView(context) {
    var released = false
        private set

    override fun onTouchEvent(event: MotionEvent) = false

    fun release() {
        if (released) return
        released = true
        runCatching { (parent as? ViewGroup)?.removeView(this) }
        // 渲染器崩溃后个别调用也可能失败，不能因此跳过后续销毁。
        runCatching { stopLoading() }
        runCatching { removeJavascriptInterface("ImageEvents") }
        runCatching { removeAllViews() }
        runCatching { destroy() }
    }
}

/** 在后台线程准备 data URL，避免大 GIF/SVG 的 Base64 编码阻塞主线程。 */
private fun webImageHtml(bytes: ByteArray, mime: String?): String {
    val b64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
    val type = mime?.takeIf { Regex("image/[a-zA-Z0-9.+-]+").matches(it) } ?: "image/png"
    return """<html><head><meta name="viewport" content="width=device-width,initial-scale=1,minimum-scale=1,maximum-scale=8,user-scalable=yes">
        <style>html,body{margin:0;width:100%;height:100%;background:#000}
        img{width:100%;height:100%;object-fit:contain;background:${if (type == "image/svg+xml") "#fff" else "transparent"}}</style></head>
        <body><img onerror="ImageEvents.failed()" src="data:$type;base64,$b64"></body></html>"""
}

private fun saveName(url: String, title: String, mime: String?): String {
    val ext = ImageFetch.extOf(mime)
    val base = ImageViewer.fileName(url).substringBeforeLast('.').ifBlank { title }
        .replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_").take(80).ifBlank { "image" }
    return "${base}_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(8)}.$ext"
}

/** 保存到系统相册（Pictures/MobileGH）；返回给用户看的保存位置，失败返回 null */
private fun saveImage(ctx: Context, bytes: ByteArray, mime: String?, name: String): String? = try {
    val type = ImageContent.mimeOf("", bytes) ?: mime ?: "image/png"
    val expectedExt = ImageFetch.extOf(type)
    val finalName = if (name.endsWith(".$expectedExt", ignoreCase = true)) name else "${name.substringBeforeLast('.')}.$expectedExt"
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        val svg = type == "image/svg+xml"
        val collection = if (svg) MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        else MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val dir = (if (svg) Environment.DIRECTORY_DOWNLOADS else Environment.DIRECTORY_PICTURES) + "/MobileGH"
        val nowMs = System.currentTimeMillis()
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, finalName)
            put(MediaStore.MediaColumns.MIME_TYPE, type)
            put(MediaStore.MediaColumns.RELATIVE_PATH, dir)
            put(MediaStore.MediaColumns.DATE_ADDED, nowMs / 1000L)
            put(MediaStore.MediaColumns.DATE_MODIFIED, nowMs / 1000L)
            if (!svg) put(MediaStore.Images.Media.DATE_TAKEN, nowMs)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val resolver = ctx.contentResolver
        val uri = resolver.insert(collection, values) ?: error(tr("无法创建文件"))
        var published = false
        try {
            resolver.openOutputStream(uri)?.use {
                it.write(bytes)
                it.flush()
            } ?: error(tr("无法写入文件"))
            values.clear()
            values.put(MediaStore.MediaColumns.IS_PENDING, 0)
            values.put(MediaStore.MediaColumns.MIME_TYPE, type)
            check(resolver.update(uri, values, null, null) > 0) { tr("无法发布图片") }
            published = true
            dir
        } finally {
            if (!published) runCatching { resolver.delete(uri, null, null) }
                .onFailure { AppLog.warn("image", tr("无法清理保存失败的图片"), it) }
        }
    } else {
        check(ContextCompat.checkSelfPermission(ctx, Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED) {
            tr("没有写入相册的权限")
        }
        @Suppress("DEPRECATION")
        val dir = File(Environment.getExternalStoragePublicDirectory(
            if (type == "image/svg+xml") Environment.DIRECTORY_DOWNLOADS else Environment.DIRECTORY_PICTURES,
        ), "MobileGH")
        check((dir.exists() || dir.mkdirs()) && dir.isDirectory) { tr("保存目录不可用") }
        val f = File(dir, finalName)
        check(f.createNewFile()) { tr("文件已存在") }
        var saved = false
        try {
            f.outputStream().use { it.write(bytes) }
            MediaScannerConnection.scanFile(ctx, arrayOf(f.absolutePath), arrayOf(type), null)
            saved = true
            dir.absolutePath
        } finally {
            if (!saved && !f.delete() && f.exists()) AppLog.warn("image", tr("无法清理保存失败的文件"))
        }
    }
} catch (e: Exception) {
    AppLog.warn("image", tr("保存图片失败：") + name, e)
    null
}

private suspend fun shareImage(ctx: Context, bytes: ByteArray, mime: String?, name: String) = withContext(Dispatchers.IO) {
    val dir = File(ctx.cacheDir, "shared")
    check((dir.exists() || dir.mkdirs()) && dir.isDirectory) { tr("分享目录不可用") }
    // 独立文件供接收应用异步读取，后一次分享不能删除前一次的文件。
    val f = File(dir, name)
    check(f.createNewFile()) { tr("分享文件已存在") }
    var launched = false
    try {
        f.outputStream().use { it.write(bytes) }
        val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".fileprovider", f)
        withContext(Dispatchers.Main.immediate) {
            val send = Intent(Intent.ACTION_SEND)
                .setType(mime ?: "image/*")
                .putExtra(Intent.EXTRA_STREAM, uri)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                .apply { clipData = ClipData.newRawUri("image", uri) }
            ctx.startActivity(Intent.createChooser(send, tr("分享图片")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            launched = true
        }
    } catch (e: Exception) {
        // Intent 已发出后，即使查看器协程被取消，也要保留接收应用正在读取的文件。
        if (!launched && !f.delete() && f.exists()) AppLog.warn("image", tr("无法清理分享失败的文件"))
        throw e
    }
}
