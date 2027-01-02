package com.mobilegh.ui.components

import android.net.Uri
import android.view.LayoutInflater
import android.view.ViewGroup
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerControlView
import androidx.media3.ui.PlayerView
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.io.InputStream
import com.mobilegh.R
import com.mobilegh.data.VideoRoute
import com.mobilegh.i18n.tr
import com.mobilegh.ui.theme.Gh
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

object VideoViewer {
    var url by mutableStateOf<String?>(null)
        private set

    fun open(src: String) {
        if (src.isBlank() || src.startsWith("data:")) return
        InlinePlayback.stopAll()
        url = src
    }

    fun close() { url = null }
}

@Composable
fun VideoViewerHost() {
    val src = VideoViewer.url ?: return
    VideoDialog(onClose = VideoViewer::close) { VideoViewerContent(src) }
}

@Composable
private fun VideoDialog(onClose: () -> Unit, content: @Composable () -> Unit) {
    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
        content = content,
    )
}

/** [onPlayer] 只给测试用：拿到播放器后可以读播放状态，正常使用不传。 */
@Composable
internal fun VideoViewerContent(src: String, onPlayer: (ExoPlayer) -> Unit = {}) {
    val player = rememberVideoPlayer(src)
    DisposableEffect(player) {
        onPlayer(player)
        onDispose { }
    }
    FullVideo(src, player, VideoViewer::close)
}

/** 弹窗/卡片内嵌的视频预览（不重复画全屏顶栏与状态栏留白，避免遮挡画面和出现无效关闭键）。 */
@Composable
internal fun EmbeddedVideoPreview(src: String, modifier: Modifier = Modifier) {
    val player = rememberVideoPlayer(src)
    VideoSurface(player, modifier, watchUrl = src)
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
private class OkHttpMediaDataSource(private val client: OkHttpClient) : BaseDataSource(/* isNetwork = */ true) {
    private var currentUri: Uri? = null
    private var response: Response? = null
    private var stream: InputStream? = null
    private var bytesRemaining: Long = 0L
    private var opened = false

    override fun open(dataSpec: DataSpec): Long {
        currentUri = dataSpec.uri
        transferInitializing(dataSpec)
        val reqBuilder = Request.Builder()
            .url(dataSpec.uri.toString())
            .header("User-Agent", "MobileGH/1.0 (Android)")
            .header("Accept-Encoding", "identity")
        dataSpec.httpRequestHeaders.forEach { (k, v) -> reqBuilder.header(k, v) }
        val pos = dataSpec.position
        val len = dataSpec.length
        if (pos > 0L || len != C.LENGTH_UNSET.toLong()) {
            val range = if (len != C.LENGTH_UNSET.toLong()) "bytes=$pos-${pos + len - 1}" else "bytes=$pos-"
            reqBuilder.header("Range", range)
        }
        val resp = try {
            client.newCall(reqBuilder.build()).execute()
        } catch (e: IOException) {
            throw HttpDataSource.HttpDataSourceException.createForIOException(e, dataSpec, HttpDataSource.HttpDataSourceException.TYPE_OPEN)
        }
        response = resp
        if (!resp.isSuccessful) {
            val code = resp.code
            val msg = resp.message
            val headers = resp.headers.toMultimap()
            closeQuietly()
            throw HttpDataSource.InvalidResponseCodeException(code, msg, null, headers, dataSpec, ByteArray(0))
        }
        val body = resp.body
        val input = body.byteStream()
        stream = input
        val contentLength = body.contentLength()
        // 服务端忽略 Range 返回 200 时，需要自行跳过前 pos 字节才能准确 seek（与 Media3 OkHttpDataSource 一致）
        val bytesToSkip = if (resp.code == 200 && pos > 0L) pos else 0L
        if (bytesToSkip > 0L) {
            var remaining = bytesToSkip
            val skipBuf = ByteArray(8192)
            try {
                while (remaining > 0L) {
                    val skipped = input.read(skipBuf, 0, minOf(skipBuf.size.toLong(), remaining).toInt())
                    if (skipped == -1) {
                        closeQuietly()
                        throw androidx.media3.datasource.DataSourceException(PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE)
                    }
                    remaining -= skipped
                }
            } catch (e: IOException) {
                closeQuietly()
                throw HttpDataSource.HttpDataSourceException.createForIOException(e, dataSpec, HttpDataSource.HttpDataSourceException.TYPE_OPEN)
            }
        }
        bytesRemaining = when {
            len != C.LENGTH_UNSET.toLong() -> len
            contentLength >= 0L -> (contentLength - bytesToSkip).coerceAtLeast(0L)
            else -> C.LENGTH_UNSET.toLong()
        }
        opened = true
        transferStarted(dataSpec)
        return bytesRemaining
    }

    override fun getResponseHeaders(): Map<String, List<String>> = response?.headers?.toMultimap().orEmpty()

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (bytesRemaining == 0L) return C.RESULT_END_OF_INPUT
        val toRead = if (bytesRemaining == C.LENGTH_UNSET.toLong()) length else minOf(length.toLong(), bytesRemaining).toInt()
        val read = stream?.read(buffer, offset, toRead) ?: return C.RESULT_END_OF_INPUT
        if (read == -1) return C.RESULT_END_OF_INPUT
        if (bytesRemaining != C.LENGTH_UNSET.toLong()) bytesRemaining -= read
        bytesTransferred(read)
        return read
    }

    override fun getUri(): Uri? = response?.request?.url?.toString()?.let(Uri::parse) ?: currentUri

    override fun close() {
        currentUri = null
        closeQuietly()
        if (opened) {
            opened = false
            transferEnded()
        }
    }

    private fun closeQuietly() {
        runCatching { stream?.close() }
        stream = null
        runCatching { response?.close() }
        response = null
    }
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
private fun rememberVideoPlayer(src: String): ExoPlayer {
    val context = LocalContext.current
    val player = remember(src, context) {
        val httpFactory = DataSource.Factory { OkHttpMediaDataSource(VideoRoute.streamClient) }
        val dataSourceFactory = DefaultDataSource.Factory(context, httpFactory)
        ExoPlayer.Builder(context)
            .setMediaSourceFactory(DefaultMediaSourceFactory(dataSourceFactory))
            .setAudioAttributes(AudioAttributes.DEFAULT, true)
            .build()
    }
    var direct by remember(player) { mutableStateOf(false) }
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                if (player.currentMediaItem?.localConfiguration?.uri?.toString()?.let { it != src } == true) direct = true
            }
        }
        player.addListener(listener)
        onDispose {
            player.removeListener(listener)
            player.release()
        }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { player.pause() }
    LaunchedEffect(player, direct) {
        val playable = if (direct) src else try {
            VideoRoute.pick(src)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            src
        }
        withContext(Dispatchers.Main.immediate) {
            val position = if (direct) player.currentPosition else 0L
            player.setMediaItem(MediaItem.fromUri(Uri.parse(playable)), position)
            player.prepare()
            player.playWhenReady = true
        }
    }
    return player
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
private fun VideoSurface(
    player: ExoPlayer,
    modifier: Modifier = Modifier,
    watchUrl: String,
    onExpand: (() -> Unit)? = null,
    onAspectRatio: ((Float) -> Unit)? = null,
) {
    val context = LocalContext.current
    var failed by remember(player) { mutableStateOf(player.playerError != null) }
    DisposableEffect(player, onAspectRatio) {
        val listener = object : Player.Listener {
            override fun onPlayerErrorChanged(error: PlaybackException?) { failed = error != null }
            override fun onVideoSizeChanged(videoSize: VideoSize) {
                val ratio = videoAspectRatio(
                    (videoSize.width * videoSize.pixelWidthHeightRatio).toInt(),
                    videoSize.height,
                )
                if (ratio != null) onAspectRatio?.invoke(ratio)
            }
        }
        player.addListener(listener)
        val current = player.videoSize
        videoAspectRatio((current.width * current.pixelWidthHeightRatio).toInt(), current.height)
            ?.let { onAspectRatio?.invoke(it) }
        onDispose { player.removeListener(listener) }
    }
    Box(modifier.background(Color.Black), contentAlignment = Alignment.Center) {
        AndroidView(
            factory = { context ->
                if (onExpand != null) {
                    LayoutInflater.from(context).inflate(R.layout.inline_video_player, null) as PlayerView
                } else {
                    PlayerView(context).apply {
                        setShowPreviousButton(false)
                        setShowNextButton(false)
                    }
                }
            },
            update = { view ->
                view.player = player
                val timeline = view.findViewById<PlayerControlView>(R.id.inline_video_timeline)
                timeline?.player = player
                val expandBtn = timeline?.findViewById<android.view.View>(R.id.inline_video_fullscreen)
                if (onExpand != null) {
                    expandBtn?.visibility = android.view.View.VISIBLE
                    expandBtn?.setOnClickListener { onExpand() }
                } else {
                    expandBtn?.visibility = android.view.View.GONE
                    expandBtn?.setOnClickListener(null)
                }
            },
            onRelease = { view ->
                val timeline = view.findViewById<PlayerControlView>(R.id.inline_video_timeline)
                timeline?.findViewById<android.view.View>(R.id.inline_video_fullscreen)?.setOnClickListener(null)
                timeline?.player = null
                view.player = null
            },
            modifier = Modifier.matchParentSize(),
        )
        if (failed) Column(
            verticalArrangement = Arrangement.spacedBy(8.dp), horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (externalLinkKind(watchUrl) == ExternalLinkKind.Web) {
                GhButton(tr("打开原视频"), primary = true, icon = R.drawable.oc_link_external) {
                    context.openBrowser(watchUrl)
                }
            }
            GhButton(tr("重试"), icon = R.drawable.oc_sync) {
                player.prepare()
                player.play()
            }
        }
    }
}

@Composable
private fun FullVideo(src: String, player: ExoPlayer, onClose: () -> Unit, watchUrl: String = src) {
    val ctx = LocalContext.current
    val fileName = remember(src) { src.substringBefore('?').substringAfterLast('/').ifBlank { "video.mp4" } }
    Column(Modifier.fillMaxSize().background(Color.Black).navigationBarsPadding()) {
        // 全屏对话框不会自动避开系统栏：顶部让出状态栏，底部让出导航栏，否则关闭按钮会被时间和图标挡住
        Row(
            Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OcButton(R.drawable.oc_x, onClose, Color.White, description = tr("关闭"))
            Text(
                fileName, Modifier.weight(1f).padding(horizontal = 6.dp),
                color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Medium,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            OcButton(R.drawable.oc_download, { ctx.downloadFile(src, fileName, isPrivate = false, mimeType = "video/mp4") }, Color.White, description = tr("保存到本机"))
        }
        VideoSurface(player, Modifier.fillMaxWidth().weight(1f), watchUrl)
    }
}

@Composable
internal fun InlineVideo(
    src: String,
    modifier: Modifier,
    watchUrl: String = src,
    onAspectRatio: ((Float) -> Unit)? = null,
    preview: @Composable () -> Unit,
) = key(src) {
    val session = rememberInlinePlayback()
    val started = session.active
    var expanded by remember { mutableStateOf(false) }
    val player = if (started) rememberVideoPlayer(src) else null
    InlineMediaFrame(modifier, session, expanded, preview) {
        if (player != null) VideoSurface(
            player,
            Modifier.fillMaxSize(),
            watchUrl,
            onExpand = { expanded = true },
            onAspectRatio = onAspectRatio,
        )
    }
    if (expanded && player != null) VideoDialog({ expanded = false }) {
        FullVideo(src, player, { expanded = false }, watchUrl)
    }
}

private class InlinePlayback {
    companion object {
        private var current by mutableStateOf<InlinePlayback?>(null)
        fun stopAll() { current = null }
    }
    val active get() = current === this
    fun start() { current = this }
    fun stop() { if (active) current = null }
}

@Composable
private fun rememberInlinePlayback(): InlinePlayback {
    val session = remember { InlinePlayback() }
    DisposableEffect(session) { onDispose { session.stop() } }
    return session
}

@Composable
private fun InlineMediaFrame(
    modifier: Modifier,
    session: InlinePlayback,
    expanded: Boolean,
    preview: @Composable () -> Unit,
    surface: @Composable () -> Unit,
) {
    Box(modifier.onImageVisibilityChanged { if (!it && !expanded) session.stop() }, contentAlignment = Alignment.Center) {
        if (expanded) return@Box
        if (session.active) {
            surface()
        } else {
            Box(
                Modifier.matchParentSize().clickable(onClickLabel = tr("播放"), role = Role.Button, onClick = session::start),
                contentAlignment = Alignment.Center,
            ) {
                Box(Modifier.matchParentSize()) { preview() }
                Box(
                    Modifier.size(56.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.6f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Oc(R.drawable.oc_play, Color.White, 24.dp, contentDescription = tr("播放"))
                }
            }
        }
    }
}


/** Only the validated ID, start time and application ID enter the local player document. */
internal fun youTubeEmbedHtml(id: String, origin: String, startSeconds: Int): String {
    require(Regex("[A-Za-z0-9_-]{11}").matches(id))
    require(Regex("https://[A-Za-z0-9_.-]+").matches(origin))
    return """
        <!doctype html><html><head><meta name="viewport" content="width=device-width,initial-scale=1">
        <meta name="referrer" content="strict-origin-when-cross-origin">
        <style>html,body,#p{margin:0;width:100%;height:100%;background:#000;overflow:hidden}</style></head>
        <body><div id="p"></div><script>
        var player;
        function failed(){document.title='player-error'}
        function onYouTubeIframeAPIReady(){
            player=new YT.Player('p',{width:'100%',height:'100%',videoId:'$id',
                playerVars:{origin:'$origin',playsinline:1,fs:0,autoplay:1,rel:0,start:${startSeconds.coerceAtLeast(0)}},
                events:{onReady:function(){document.title='player-ready'},onError:failed}});
        }
        </script><script src="https://www.youtube.com/iframe_api" onerror="failed()"></script></body></html>
    """.trimIndent()
}

private enum class EmbedState { Loading, Ready, OpenExternally }

@Composable
internal fun InlineYouTube(
    id: String,
    title: String,
    modifier: Modifier,
    startSeconds: Int = 0,
    preview: @Composable () -> Unit,
) = key(id, startSeconds) {
    val session = rememberInlinePlayback()
    var expanded by remember { mutableStateOf(false) }
    var state by remember { mutableStateOf(EmbedState.Loading) }
    val context = LocalContext.current
    val watchUrl = "https://youtu.be/$id" + if (startSeconds > 0) "?t=$startSeconds" else ""
    val web = if (session.active && state != EmbedState.OpenExternally) remember(context) {
        val origin = "https://${context.packageName}"
        WebView(context).apply {
            setBackgroundColor(android.graphics.Color.BLACK)
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            settings.mediaPlaybackRequiresUserGesture = false
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                    if (!request.isForMainFrame) return request.url.scheme != "https"
                    if (request.hasGesture() && request.url.scheme == "https") {
                        ExternalLinkDialog.show(request.url.toString(), title)
                    }
                    return true
                }
            }
            // No JavaScript bridge is exposed to the embedded frames.
            webChromeClient = object : WebChromeClient() {
                override fun onReceivedTitle(view: WebView, value: String?) {
                    when (value) {
                        "player-ready" -> state = EmbedState.Ready
                        "player-error" -> state = EmbedState.OpenExternally
                    }
                }
            }
            loadDataWithBaseURL("$origin/", youTubeEmbedHtml(id, origin, startSeconds), "text/html", "utf-8", null)
        }
    } else null
    if (web != null) {
        DisposableEffect(web) {
            onDispose {
                web.webChromeClient = null
                (web.parent as? ViewGroup)?.removeView(web)
                web.stopLoading()
                web.destroy()
            }
        }
        LaunchedEffect(web) {
            delay(15_000)
            if (state == EmbedState.Loading) state = EmbedState.OpenExternally
        }
        LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
            web.evaluateJavascript("if(window.player && player.pauseVideo)player.pauseVideo()", null)
        }
    }
    if (!session.active && state == EmbedState.Ready) LaunchedEffect(Unit) { state = EmbedState.Loading }
    val surface: @Composable () -> Unit = {
        if (web != null) {
            AndroidView(
                factory = { FrameLayout(it) },
                update = { frame ->
                    if (web.parent !== frame) {
                        (web.parent as? ViewGroup)?.removeView(web)
                        frame.addView(web, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
                    }
                },
                onRelease = { it.removeAllViews() },
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
                GhButton(tr("前往 YouTube 观看"), primary = true, icon = R.drawable.oc_link_external) {
                    context.openBrowser(watchUrl)
                }
            }
        }
    }
    Column(Modifier.fillMaxWidth()) {
        InlineMediaFrame(modifier, session, expanded, preview, surface)
        if (state != EmbedState.OpenExternally) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Row(
                    Modifier.clip(RoundedCornerShape(8.dp)).clickable(role = Role.Button) {
                        session.start()
                        expanded = true
                    }.heightIn(min = 44.dp).padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Oc(R.drawable.oc_screen_full, Gh.c.accent, 16.dp)
                    Spacer(Modifier.width(6.dp))
                    Text(tr("放大播放"), color = Gh.c.accent, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                }
                Spacer(Modifier.weight(1f))
                OcButton(R.drawable.oc_link_external, { context.openBrowser(watchUrl) }, Gh.c.fgMuted, description = tr("前往 YouTube 观看"))
            }
        }
    }
    if (expanded && session.active) VideoDialog({ expanded = false }) {
        Column(Modifier.fillMaxSize().background(Color.Black).navigationBarsPadding()) {
            Row(
                Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OcButton(R.drawable.oc_x, { expanded = false }, Color.White, description = tr("关闭"))
                Text(
                    title.ifBlank { "YouTube" }, Modifier.weight(1f).padding(horizontal = 6.dp),
                    color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Medium,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                OcButton(R.drawable.oc_link_external, { context.openBrowser(watchUrl) }, Color.White, description = tr("前往 YouTube 观看"))
            }
            Box(Modifier.fillMaxWidth().weight(1f)) { surface() }
        }
    }
}
