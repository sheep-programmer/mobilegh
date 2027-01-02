package com.mobilegh.ui.components

import com.mobilegh.ui.theme.Mono
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.foundation.Image
import android.annotation.SuppressLint
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredHeight
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.mobilegh.R
import com.mobilegh.data.AppLog
import com.mobilegh.data.ImageFetch
import com.mobilegh.data.MediaProxy
import com.mobilegh.nav.Links
import com.mobilegh.nav.LocalNav
import com.mobilegh.nav.Navigator
import com.mobilegh.nav.Screen
import com.mobilegh.ui.theme.Gh
import com.mobilegh.i18n.tr
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.defaultMinSize
import com.mobilegh.i18n.trf

/**
 * Compose 把宽高打包进同一个 long，要求两者的位数之和不超过 31。所以「安全的最大高度」
 * 取决于组件实际宽度：手机（宽 < 8191px）可以到约 26 万像素，平板（宽 8192–32766px）
 * 就只剩约 6.5 万像素。这里按宽度分档取保守值，既不会触发 Constraints 崩溃，
 * 也不会像以前那样把长 README 硬截在 12000dp。
 */
internal fun maxViewHeightPx(widthPx: Int): Int = when {
    widthPx < 8191 -> 240_000
    widthPx < 32767 -> 60_000
    widthPx < 65535 -> 30_000
    else -> 8_000
}

/** WebView 的最大高度（dp）。JS 回报的 CSS 像素等同于 dp，按密度换算后才是 Compose 的像素。 */
internal fun htmlMaxHeightDp(density: Float, widthPx: Int): Int =
    (maxViewHeightPx(widthPx) / density).toInt()

/** JS 回报的内容高度（CSS 像素，等同 dp）夹在 [24, maxDp] 之间：未加载时至少 24dp，异常高度不超过上限。 */
internal fun htmlContentHeightDp(reportedPx: Int, maxDp: Int): Int = reportedPx.coerceIn(24, maxDp)

/**
 * 显示网页内容（排版完成后调用，之后再调用无效）。
 * 不做淡入：占位色块与网页内容必须在同一帧切换，否则中间会出现一帧空白。
 */
internal fun WebView.revealHtml() {
    if (alpha < 1f) alpha = 1f
}

/**
 * 网页还没排版好时的初始高度（dp）：按纯文字长度与图片数量估算，避免从 24dp 开始、排完再整块长高。
 * 估算只用来占位，排版完成后 JS 回报的真实高度会替换它。
 */
internal fun htmlEstimateHeightDp(html: String, widthDp: Int, maxDp: Int): Int {
    val text = html.replace(Regex("<[^>]+>"), "").length
    val charsPerLine = (widthDp / 8).coerceAtLeast(10)
    val lines = (text + charsPerLine - 1) / charsPerLine
    val images = Regex("<img[\\s>]").findAll(html).count()
    return (lines * 22 + images * 160 + 16).coerceIn(48, maxDp)
}

/**
 * WebView 量好的内容高度（dp）按内容缓存。HtmlView 滚出列表后会被销毁，再滚回来时重新组合，
 * 没有这份缓存就会从 24dp 重新长高，前后位置跟着变。键由内容、基址、屏宽、字号组成，内容变了高度自然失效。
 */
internal object HtmlHeightCache {
    private const val MAX_ENTRIES = 400
    private val map = object : LinkedHashMap<String, Int>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Int>?): Boolean = size > MAX_ENTRIES
    }

    @Synchronized
    fun get(key: String): Int? = map[key]

    @Synchronized
    fun put(key: String, heightDp: Int) {
        map[key] = heightDp
    }
}

/** 高度缓存的键。哈希碰撞只会让首帧高度略有偏差，之后 JS 回报会纠正，所以用哈希而不保存整段 HTML。 */
internal fun htmlHeightKey(doc: String, baseUrl: String, screenWidthDp: Int, textZoom: Int): String =
    "${doc.hashCode()}:${doc.length}:$baseUrl:$screenWidthDp:$textZoom"

/** 请求 HtmlView 滚到某个标题锚点。每次请求都是新对象，同一个标题再次点击也会生效。 */
class HtmlAnchorRequest(val anchor: String)

/** README 目录的一项：标题层级、文字，以及页内锚点（去掉 GitHub 加的 user-content- 前缀）。 */
data class ReadmeHeading(val level: Int, val text: String, val anchor: String)

private val headingTag = Regex("(?is)<h([1-6])\\b[^>]*>(.*?)</h\\1\\s*>")
private val headingAnchor = Regex("""(?<![\w-])id="(?:user-content-)?([^"]+)"""")
/**
 * GitHub 现在的标题结构是 `<div class="markdown-heading"><h2>…</h2><a id="user-content-…"></a></div>`：
 * 锚点是 h2 的兄弟节点，不在 h2 内部。所以标题标签之后还要看同一层容器里紧随的 anchor。
 */
private val headingAnchorAfter = Regex("""(?is)\s*<a\b[^>]*\bid="(?:user-content-)?([^"]+)"[^>]*>""")
private val headingWrapper = Regex("""(?is)<div\b[^>]*class="[^"]*markdown-heading[^"]*"[^>]*>.*?</div>\s*""")
private val htmlTagRegex = Regex("<[^>]+>")
private val spaceRun = Regex("\\s+")

/**
 * 从 GitHub 渲染好的 README HTML 字符串里取出标题，给「目录」用。只读标题标签和锚点，不改动 README 的渲染。
 * 没有锚点的标题无法跳转，直接跳过；文字去掉标签并还原常见实体。
 */
internal fun readmeHeadings(html: String): List<ReadmeHeading> =
    headingTag.findAll(html).mapNotNull { m ->
        val anchor = headingAnchor.find(m.value)?.groupValues?.get(1)
            ?: headingAnchorAfter.matchAt(html, m.range.last + 1)?.groupValues?.get(1)
            ?: return@mapNotNull null
        val text = unescapeBasicEntities(htmlTagRegex.replace(m.groupValues[2], "")).replace(spaceRun, " ").trim()
        if (text.isEmpty()) null else ReadmeHeading(m.groupValues[1].toInt(), text, anchor)
    }.toList()

/** 还原标题里最常见的实体；&amp; 放在最后，避免把 &amp;lt; 连续还原两次。 */
private fun unescapeBasicEntities(s: String): String = s
    .replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"")
    .replace("&#39;", "'").replace("&#x27;", "'").replace("&amp;", "&")

/** 滚动到锚点的脚本：找到标题后经 Bridge.a 把位置交给原生列表，与点击页内锚点走同一条路径。 */
internal fun headingScrollScript(anchor: String): String =
    "(function(){var id=${jsStringLiteral(anchor)};" +
        "var t=document.getElementById('user-content-'+id)||document.getElementById(id);" +
        "if(t){Bridge.a(Math.round(t.getBoundingClientRect().top+window.scrollY));}})();"

/** 外部链接的分类：网页在浏览器打开，mailto / tel 交给系统应用，其余不支持。 */
internal enum class ExternalLinkKind { Web, Mail, Phone, Other }

internal fun externalLinkKind(url: String): ExternalLinkKind =
    when (url.substringBefore(':', "").lowercase()) {
        "http", "https" -> ExternalLinkKind.Web
        "mailto" -> ExternalLinkKind.Mail
        "tel" -> ExternalLinkKind.Phone
        else -> ExternalLinkKind.Other
    }

/** 渲染进程退出后，同一个页面最多自动重建 WebView 的次数 */
private const val MAX_RENDER_RETRIES = 2

/** 网页里点击链接后的去向。WebView 自己不跳转：GitHub 内部地址走原生页面，其余交给浏览器或系统应用。 */
internal sealed interface WebLinkAction {
    data class Native(val screen: Screen) : WebLinkAction
    data object Browser : WebLinkAction
    data object System : WebLinkAction
    data object Unsupported : WebLinkAction
}

internal fun webLinkAction(url: String, activeApiHost: String = "api.github.com"): WebLinkAction {
    Links.route(url, activeApiHost)?.let { return WebLinkAction.Native(it) }
    return when (externalLinkKind(url)) {
        ExternalLinkKind.Web -> WebLinkAction.Browser
        ExternalLinkKind.Mail, ExternalLinkKind.Phone -> WebLinkAction.System
        ExternalLinkKind.Other -> WebLinkAction.Unsupported
    }
}

/**
 * 渲染 GitHub 返回的 HTML（README、Issue、Release 等），使用 GitHub 的 markdown 样式。
 * WebView 高度随内容自适应，放在可滚动容器中使用。
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun WebHtmlView(
    html: String,
    modifier: Modifier = Modifier,
    baseUrl: String = "https://github.com/",
    onAnchor: ((Int) -> Unit)? = null,
    /** 非空时滚动到该标题（目录点击）；结果经 onAnchor 交给外层列表定位 */
    anchorRequest: HtmlAnchorRequest? = null,
    /**
     * 为 true 时 WebView 按完整内容高度布局，不受父级最大高度约束（requiredHeight）。
     * 父级若要折叠，应在外层 clipToBounds 裁剪；这样 WebView 自身没有可滚动的范围，不会出现内部滚动。
     * 为 false 时高度仍受父级约束（Modifier.height），其他调用方行为不变。
     */
    fullHeight: Boolean = false,
    standalone: Boolean = false,
) {
    val nav = LocalNav.current
    val dark = Gh.c.dark
    // Compose 的约束以物理像素编码；可用高度取决于组件宽度，需等测量后才知道。
    val density = LocalDensity.current.density
    val textZoom = (LocalDensity.current.fontScale * 100).toInt().coerceAtLeast(1)
    var measuredWidth by remember { mutableIntStateOf(0) }
    var renderEpoch by remember { mutableIntStateOf(0) }
    val maxHeight = remember(density, measuredWidth) { htmlMaxHeightDp(density, measuredWidth) }
    val heightLimit by rememberUpdatedState(maxHeight)
    val anchor by rememberUpdatedState(onAnchor)
    val doc = remember(html, dark) { wrapHtml(html, dark) }
    val screenWidthDp = LocalConfiguration.current.screenWidthDp
    val cacheKey = remember(doc, baseUrl, screenWidthDp, textZoom) { htmlHeightKey(doc, baseUrl, screenWidthDp, textZoom) }
    val cacheKeyState = rememberUpdatedState(cacheKey)
    // 之前滚出屏幕时留下的快照：有的话先显示它，WebView 重新排版好之后再覆盖
    val snapshot = remember(cacheKey, standalone) { if (standalone) null else HtmlSnapshotCache.get(cacheKey) }
    // 高度先取缓存；没有缓存时用估算值占位。列表项滚出再滚回时 WebView 会重建，若从小高度重新长高，内容就会跳动
    val estimatedDp = remember(html, screenWidthDp, maxHeight) { htmlEstimateHeightDp(html, screenWidthDp, maxHeight) }
    var height by remember { mutableIntStateOf(HtmlHeightCache.get(cacheKey) ?: estimatedDp) }
    LaunchedEffect(cacheKey) { HtmlHeightCache.get(cacheKey)?.let { height = it } }
    // 网页内容是否已经排版好并显示：没有快照、也没排好时，正文区域显示静态占位，而不是透明的空白
    val webReady = remember { mutableStateOf(false) }
    // 在 AndroidView 释放已脱离视图树的实例后销毁，避免提前 destroy 仍附着的 WebView。
    val webRef = remember { arrayOfNulls<WebView>(1) }
    // 追踪延迟任务（0=显隐兜底，1=快照截取），释放 WebView 时必须一并取消，防止销毁后再调用 draw() 引发 SIGSEGV。
    val pendingCallbacks = remember { arrayOfNulls<Runnable>(2) }
    /** 代码块「放大」：非空时弹出全屏代码视图 */
    val codeZoom = remember { mutableStateOf<String?>(null) }
    /** 图表全屏查看（mermaid、GeoJSON、TopoJSON、STL）：非空时弹出 */
    val diagramZoom = remember { mutableStateOf<DiagramRequest?>(null) }
    LaunchedEffect(anchorRequest) {
        val req = anchorRequest ?: return@LaunchedEffect
        webRef[0]?.evaluateJavascript(headingScrollScript(req.anchor), null)
    }
    // 渲染进程退出后换一个 key 重建 WebView；最多重建两次，避免某个页面反复崩溃时无限循环
    key(renderEpoch) {
        val createWebView = rememberDocumentWebViewFactory()
        Box(
            modifier
                .fillMaxWidth()
                .onSizeChanged { if (it.width != measuredWidth) measuredWidth = it.width }
                // Modifier.height 会把高度夹进父级的最大约束；fullHeight 时改用 requiredHeight，由外层裁剪。
                .then(
                    htmlContentHeightDp(height, maxHeight).dp.let { h ->
                        when {
                            standalone -> Modifier.fillMaxSize()
                            fullHeight -> Modifier.requiredHeight(h)
                            else -> Modifier.height(h)
                        }
                    },
                ),
        ) {
        // 加载占位：静态的骨架条，不做动画。快照或排版完成后直接替换，只发生这一次切换，中间不会出现空白
        if (snapshot == null && !webReady.value) SkeletonLoader(Skeleton.Text, Modifier.fillMaxSize(), announce = false)
        // 快照只在网页排好之前占位。网页背景是透明的，排好后若仍垫着快照，高度一变两者错位就会出现重影
        if (!webReady.value) snapshot?.let { bitmap ->
            Image(bitmap.asImageBitmap(), contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
        }
        AndroidView(
            factory = { c ->
                createWebView(c).apply {
                    webRef[0] = this
                    setBackgroundColor(0)
                    // 内容排版完成前保持透明，再淡入：否则滚动时能看见未排版的半成品页面（列表里的闪烁）
                    alpha = 0f
                    // 兜底：页面没报告高度时也要显示出来；销毁或脱离窗口后不再执行
                    val revealTask = Runnable {
                        if (webRef[0] === this@apply && isAttachedToWindow) {
                            revealHtml()
                            webReady.value = true
                        }
                    }
                    pendingCallbacks[0] = revealTask
                    postDelayed(revealTask, 1500)
                    isVerticalScrollBarEnabled = false
                    isHorizontalScrollBarEnabled = false
                    overScrollMode = WebView.OVER_SCROLL_NEVER
                    // 页面高度跟随内容（ResizeObserver 上报），WebView 本身不该滚动。若上报的高度偶尔比内容矮，
                    // 手指在正文上拖动会让它内部滚动，顶部就被裁掉；这里把内部滚动位置钉在 0。
                    if (!standalone) setOnScrollChangeListener { _, _, y, _, _ -> if (y != 0) scrollTo(0, 0) }
                    settings.javaScriptEnabled = true
                    settings.mediaPlaybackRequiresUserGesture = true
                    settings.allowFileAccess = false
                    settings.allowContentAccess = false
                    settings.textZoom = textZoom
                    // 长按正文里的链接：弹出复制 / 分享 / 浏览器打开。正文选词交给应用内菜单
                    setOnLongClickListener {
                        val hit = hitTestResult
                        val target = hit.extra
                        if (hit.type == WebView.HitTestResult.SRC_ANCHOR_TYPE && !target.isNullOrBlank() &&
                            (target.startsWith("https://") || target.startsWith("http://"))
                        ) {
                            LinkMenu.show(target)
                            true
                        } else {
                            false
                        }
                    }
                    addJavascriptInterface(object {
                        /** 同一个 WebView 只记一次：页面里有循环图片时高度会反复超限 */
                        @Volatile private var warned = false

                        @JavascriptInterface
                        fun h(v: Int) = post {
                            if (webRef[0] !== this@apply) return@post
                            // JS 返回的是内容像素；异常页面/循环图片可能回报几十万像素，
                            // 直接换算成 dp 会触发 Compose Constraints 崩溃。
                            if (v > heightLimit && !warned) {
                                warned = true
                                AppLog.warn("webview", tr("HTML 高度异常：") + v + tr("px，已限制"))
                            }
                            val measured = v.coerceIn(24, heightLimit)
                            height = measured
                            HtmlHeightCache.put(cacheKeyState.value, measured)
                            this@apply.revealHtml()
                            webReady.value = true
                            // 排版完成后在主线程上把网页画进位图，供再次滚入时作为占位（只画 WebView 自己，不带屏幕上的其它控件）
                            if (!standalone) {
                                pendingCallbacks[1]?.let { this@apply.removeCallbacks(it) }
                                val snapshotTask = Runnable {
                                    if (webRef[0] === this@apply && this@apply.isAttachedToWindow) {
                                        this@apply.captureSnapshot(cacheKeyState.value)
                                    }
                                }
                                pendingCallbacks[1] = snapshotTask
                                this@apply.postDelayed(snapshotTask, 300)
                            }
                        }

                        @JavascriptInterface
                        fun a(y: Int) = post { if (webRef[0] === this@apply) anchor?.invoke(y) }

                        /** 点击网页里的图片：打开全屏查看器 */
                        @JavascriptInterface
                        fun img(src: String, alt: String) = post { if (webRef[0] === this@apply) ImageViewer.open(src, alt) }

                        /** 从单独的放大键打开原生播放器 */
                        @JavascriptInterface
                        fun video(src: String) = post {
                            // 网页已经释放（滚出屏幕）时忽略，避免给已销毁的页面打开播放器
                            if (webRef[0] === this@apply) VideoViewer.open(src)
                        }

                        /** 代码块「复制」：代码文本作为参数传入，不拼进 JS 源码 */
                        @JavascriptInterface
                        fun copyCode(text: String) = post { if (webRef[0] === this@apply) c.copySource(text) }

                        /** 代码块「放大」：全屏查看，横向、纵向都能滚动 */
                        @JavascriptInterface
                        fun zoomCode(text: String) = post { if (webRef[0] === this@apply) codeZoom.value = text }

                        /** 图表「放大」：全屏查看，可缩放、拖动或旋转，并能切换到源码 */
                        @JavascriptInterface
                        fun diagram(kind: String, src: String) = post { if (webRef[0] === this@apply && kind in diagramKinds) diagramZoom.value = DiagramRequest(kind, src) }
                    }, "Bridge")
                    webViewClient = GhWebClient(c, nav) { if (renderEpoch < MAX_RENDER_RETRIES) renderEpoch++ }
                }
            },
            onRelease = { wv ->
                // 重建时新的 WebView 可能先于旧的释放登记；只清理自己，并取消待执行的延迟回调，
                // 避免已销毁的 WebView 稍后执行 captureSnapshot -> draw() 触发原生空指针崩溃。
                if (webRef[0] === wv) {
                    webRef[0] = null
                    pendingCallbacks[0]?.let { wv.removeCallbacks(it) }
                    pendingCallbacks[1]?.let { wv.removeCallbacks(it) }
                    pendingCallbacks[0] = null
                    pendingCallbacks[1] = null
                }
                wv.setOnScrollChangeListener(null)
                wv.setOnLongClickListener(null)
                wv.webViewClient = WebViewClient()
                wv.removeJavascriptInterface("Bridge")
                wv.stopLoading()
                wv.destroy()
            },
            update = { wv ->
                if (wv.settings.textZoom != textZoom) wv.settings.textZoom = textZoom
                val contentKey = doc to baseUrl
                if (wv.tag != contentKey) {
                    wv.tag = contentKey
                    wv.loadDataWithBaseURL(baseUrl, doc, "text/html", "utf-8", null)
                }
            },
            modifier = Modifier.fillMaxSize(),
        )
        }
    }
    codeZoom.value?.let { code -> CodeZoomDialog(code) { codeZoom.value = null } }
    diagramZoom.value?.let { req -> DiagramZoomDialog(req.kind, req.src, dark) { diagramZoom.value = null } }
}

internal fun Context.copySource(source: String) {
    // Avoid sending oversized text through the system clipboard's Binder transaction.
    if (source.length > 400_000) {
        toast(tr("源码太长，无法全部复制。请分段选择。"))
        return
    }
    try {
        copy(source)
    } catch (_: Exception) {
        toast(tr("无法复制源码，请重试"))
    }
}

/** 代码块全屏查看：默认自动换行；右上角三个点可切换换行、调整字号，设置会记住。 */
@Composable
internal fun CodeZoomDialog(code: String, language: String? = null, onDismiss: () -> Unit) {
    val ctx = rememberCtx()
    val g = Gh.c
    val prefs = remember { ctx.getSharedPreferences("code_view", Context.MODE_PRIVATE) }
    var wrap by remember { mutableStateOf(prefs.getBoolean("wrap", true)) }
    var showLineNumbers by remember { mutableStateOf(prefs.getBoolean("line_numbers", true)) }
    var fontSp by remember { mutableIntStateOf(prefs.getInt("font", 13)) }
    var menu by remember { mutableStateOf(false) }
    val vertical = rememberScrollState()
    val horizontal = rememberScrollState()
    val sc = syntaxColors(g)
    // Large SVGs often contain thousands of path elements. Keep them out of the eager column.
    val useLazyLines = remember(code) { code.length > 32_768 || code.count { it == '\n' } >= 500 }
    val highlightedLines = remember(code, language, g.dark) {
        if (useLazyLines) emptyList()
        else if (!language.isNullOrBlank() && language != "text") {
            highlightLines(code, language, sc)
        } else {
            code.split('\n').map { AnnotatedString(it) }
        }
    }
    val codeTextStyle = TextStyle(
        fontFamily = Mono,
        fontSize = fontSp.sp,
        // 同一逻辑行内部折行更紧凑，与行间分隔拉开对比，一眼分清哪几行属于同一行代码
        lineHeight = (fontSp * 1.24f).sp,
    )
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val digitW = remember(measurer, fontSp) { measurer.measure("0", codeTextStyle.copy(fontWeight = FontWeight.SemiBold)).size.width }
    val gutterChars = highlightedLines.size.toString().length.coerceAtLeast(2)
    val gutterWidth = with(density) { (digitW * gutterChars).toDp() } + 22.dp
    val codeBg = codeBlockSurface(g)
    val codeAltBg = if (g.dark) androidx.compose.ui.graphics.Color(0xFF1A2029) else androidx.compose.ui.graphics.Color(0xFFE9EEF3)
    val gutterBg = codeLineNumberBg(g)
    val gutterAltBg = if (g.dark) androidx.compose.ui.graphics.Color(0xFF232B37) else androidx.compose.ui.graphics.Color(0xFFDCE2EA)
    val gutterFg = codeLineNumberFg(g)
    val gutterBorder = g.borderMuted.copy(alpha = 0.85f)
    val rowDivider = g.borderMuted.copy(alpha = 0.45f)
    val blockShape = RoundedCornerShape(6.dp)
    fun setFont(v: Int) {
        fontSp = v.coerceIn(10, 22)
        prefs.edit().putInt("font", fontSp).apply()
    }
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Column(Modifier.fillMaxSize().background(g.canvas).statusBarsPadding().navigationBarsPadding()) {
            Row(
                Modifier.fillMaxWidth().background(g.canvasSubtle).padding(horizontal = 4.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OcButton(R.drawable.oc_x, onDismiss, g.fg, description = tr("关闭"))
                Row(
                    Modifier.weight(1f).padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(tr("代码"), color = g.fg, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    if (!language.isNullOrBlank() && language != "text") {
                        Text(
                            language.lowercase(),
                            color = gutterFg,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier
                                .clip(RoundedCornerShape(5.dp))
                                .background(gutterBg)
                                .padding(horizontal = 6.dp, vertical = 2.dp),
                        )
                    }
                }
                OcButton(R.drawable.oc_copy, { ctx.copySource(code) }, g.fg, description = tr("复制"))
                Box {
                    OcButton(R.drawable.oc_kebab_horizontal, { menu = true }, g.fg, description = tr("更多"))
                    CardDropdownMenu(
                        expanded = menu,
                        onDismissRequest = { menu = false },
                        actions = listOf(
                            MenuAction(tr("显示行号"), icon = R.drawable.oc_list_ordered, checked = showLineNumbers) {
                                showLineNumbers = !showLineNumbers
                                prefs.edit().putBoolean("line_numbers", showLineNumbers).apply()
                            },
                            MenuAction(tr("自动换行"), icon = R.drawable.oc_wrap_text, checked = wrap) {
                                wrap = !wrap
                                prefs.edit().putBoolean("wrap", wrap).apply()
                            },
                            MenuAction(trf("增大字号（当前 {0}）", fontSp), icon = R.drawable.oc_unfold) { setFont(fontSp + 1) },
                            MenuAction(trf("缩小字号（当前 {0}）", fontSp), icon = R.drawable.oc_fold) { setFont(fontSp - 1) },
                        ),
                    )
                }
            }
            HDivider()
            if (useLazyLines) {
                val lines by androidx.compose.runtime.produceState<List<AnnotatedString>?>(null, code, language, g.dark) {
                    value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                        highlightLines(code, language.orEmpty(), sc)
                    }
                }
                lines?.let { CodeView(it, wrap, Modifier.weight(1f), showLineNumbers, fontSizeSp = fontSp) }
                    ?: Loading(Modifier.fillMaxSize())
                return@Column
            }
            val vFling = rememberDampedFlingBehavior()
            val scroll = if (wrap) {
                Modifier.columnScrollbar(vertical).verticalScroll(vertical, flingBehavior = vFling)
            } else {
                Modifier.columnScrollbar(vertical).verticalScroll(vertical, flingBehavior = vFling)
            }
            Box(Modifier.weight(1f).fillMaxWidth().then(scroll).padding(12.dp)) {
                SelectionContainer {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .clip(blockShape)
                            .background(codeBg)
                            .border(1.dp, g.borderMuted, blockShape)
                            .then(if (wrap) Modifier else Modifier.horizontalScrollWithBar(horizontal)),
                    ) {
                        highlightedLines.forEachIndexed { idx, line ->
                            val isLast = idx == highlightedLines.lastIndex
                            val isOdd = idx % 2 == 1
                            val rowTopPad = if (idx == 0) 6.dp else 4.dp
                            val rowBottomPad = if (isLast) 6.dp else 4.dp
                            Row(
                                Modifier
                                    .then(if (wrap) Modifier.fillMaxWidth() else Modifier)
                                    .height(IntrinsicSize.Min)
                                    .background(if (isOdd) codeAltBg else codeBg)
                                    .drawBehind {
                                        if (!isLast) {
                                            drawLine(
                                                color = rowDivider,
                                                start = Offset(0f, size.height - 0.5.dp.toPx()),
                                                end = Offset(size.width, size.height - 0.5.dp.toPx()),
                                                strokeWidth = 0.75.dp.toPx(),
                                            )
                                        }
                                    },
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                if (showLineNumbers) {
                                    DisableSelection {
                                        Box(
                                            modifier = Modifier
                                                .width(gutterWidth)
                                                .fillMaxHeight()
                                                .background(if (isOdd) gutterAltBg else gutterBg)
                                                .drawBehind {
                                                    drawLine(
                                                        color = gutterBorder,
                                                        start = Offset(size.width - 0.5.dp.toPx(), 0f),
                                                        end = Offset(size.width - 0.5.dp.toPx(), size.height),
                                                        strokeWidth = 1.dp.toPx(),
                                                    )
                                                    if (!isLast) {
                                                        drawLine(
                                                            color = rowDivider,
                                                            start = Offset(0f, size.height - 0.5.dp.toPx()),
                                                            end = Offset(size.width, size.height - 0.5.dp.toPx()),
                                                            strokeWidth = 0.75.dp.toPx(),
                                                        )
                                                    }
                                                }
                                                .padding(horizontal = 6.dp, vertical = 4.dp),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Text(
                                                (idx + 1).toString(),
                                                style = codeTextStyle.copy(fontWeight = FontWeight.SemiBold),
                                                color = gutterFg,
                                                textAlign = TextAlign.Center,
                                            )
                                        }
                                    }
                                }
                                Text(
                                    line,
                                    modifier = Modifier
                                        .then(if (wrap) Modifier.weight(1f) else Modifier)
                                        .padding(start = 12.dp, end = 12.dp, top = rowTopPad, bottom = rowBottomPad),
                                    style = codeTextStyle,
                                    color = g.fg,
                                    softWrap = wrap,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/** 全屏预览只接受已支持的图表和公式类型。 */
private val diagramKinds = setOf("mermaid", "stl", "geojson", "topojson", "math")
internal data class DiagramRequest(val kind: String, val src: String)

/**
 * 图表全屏查看：mermaid、GeoJSON、TopoJSON 支持拖动平移、双指或滚轮缩放；STL 支持拖动旋转、缩放。
 * 顶栏可缩放、重置、查看或复制源码。
 */
@Composable
internal fun DiagramZoomDialog(kind: String, source: String, dark: Boolean, onDismiss: () -> Unit) {
    val ctx = rememberCtx()
    val nav = LocalNav.current
    val g = Gh.c
    var showSource by remember { mutableStateOf(false) }
    val viewer = remember { arrayOfNulls<WebView>(1) }
    var zoomReady by remember(kind, source, showSource) { mutableStateOf(false) }
    val sourceVertical = rememberScrollState()
    val sourceHorizontal = rememberScrollState()
    fun js(script: String) {
        viewer[0]?.evaluateJavascript(script, null)
    }
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Column(Modifier.fillMaxSize().background(g.canvas).statusBarsPadding().navigationBarsPadding()) {
            Row(
                Modifier.fillMaxWidth().background(g.canvasSubtle).padding(horizontal = 4.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OcButton(R.drawable.oc_x, onDismiss, g.fg, description = tr("关闭"))
                Text(
                    when (kind) {
                        "mermaid" -> "Mermaid"
                        "geojson" -> "GeoJSON"
                        "topojson" -> "TopoJSON"
                        "math" -> "LaTeX"
                        "stl" -> "STL"
                        else -> tr("图表")
                    }, color = g.fg, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(horizontal = 4.dp),
                )
                if (!showSource) {
                    ZoomStep("+", zoomReady) { js("zoomIn()") }
                    ZoomStep(tr("重置"), zoomReady) { js("resetView()") }
                    ZoomStep("−", zoomReady) { js("zoomOut()") }
                }
                OcButton(if (showSource) R.drawable.oc_book else R.drawable.oc_code, { showSource = !showSource },
                    if (showSource) g.accent else g.fg, description = if (showSource) tr("查看图表") else tr("查看源码"))
                OcButton(R.drawable.oc_copy, { ctx.copySource(source) }, g.fg, description = tr("复制源码"))
            }
            HDivider()
            if (showSource) {
                SelectionContainer {
                    val srcFling = rememberDampedFlingBehavior()
                    Box(
                        Modifier.weight(1f).fillMaxWidth()
                            .columnScrollbar(sourceVertical).verticalScroll(sourceVertical, flingBehavior = srcFling)
                            .horizontalScroll(sourceHorizontal, flingBehavior = srcFling)
                            .padding(16.dp),
                    ) {
                        Text(
                            source, color = g.fg, fontFamily = Mono,
                            fontSize = 13.sp, lineHeight = 19.sp, softWrap = false,
                        )
                    }
                }
            } else {
                val createWebView = rememberDocumentWebViewFactory()
                AndroidView(
                    factory = { c ->
                        createWebView(c).apply {
                            setBackgroundColor(0)
                            isVerticalScrollBarEnabled = false
                            isHorizontalScrollBarEnabled = false
                            overScrollMode = WebView.OVER_SCROLL_NEVER
                            settings.javaScriptEnabled = true
                            settings.allowFileAccess = false
                            settings.allowContentAccess = false
                            addJavascriptInterface(object {
                                @JavascriptInterface fun ready() = post {
                                    if (viewer[0] === this@apply) zoomReady = true
                                }
                            }, "DiagramViewer")
                            webViewClient = GhWebClient(c, nav)
                            loadDataWithBaseURL("https://github.com/", diagramViewerHtml(kind, source, dark), "text/html", "utf-8", null)
                        }.also { viewer[0] = it }
                    },
                    onRelease = { wv ->
                        if (viewer[0] === wv) viewer[0] = null
                        wv.webViewClient = WebViewClient()
                        wv.removeJavascriptInterface("DiagramViewer")
                        wv.stopLoading()
                        wv.destroy()
                    },
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                )
            }
        }
    }
}

@Composable
private fun ZoomStep(label: String, enabled: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.defaultMinSize(minWidth = 40.dp, minHeight = 40.dp).clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = if (enabled) Gh.c.fg else Gh.c.fgMuted.copy(alpha = 0.55f), fontSize = 15.sp, fontWeight = FontWeight.Medium)
    }
}

/** 全屏查看页：按类型加载对应的库。STL 用三维轨道视角；其余是 SVG，可拖动和缩放。 */
internal fun diagramViewerHtml(kind: String, source: String, dark: Boolean): String {
    val script = when (kind) {
        "math" -> KATEX_JS_URL
        "stl" -> STL_SCRIPT_URL
        "geojson", "topojson" -> GEO_SCRIPT_URL
        else -> MERMAID_SCRIPT_URL
    }
    return """
<!DOCTYPE html><html><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1,maximum-scale=1,user-scalable=no">
<style>
html,body{margin:0;height:100%;overflow:hidden;background:transparent;}
#stage{position:fixed;left:0;top:0;right:0;bottom:0;overflow:hidden;touch-action:none;-webkit-user-select:none;user-select:none;}
#box{position:absolute;left:0;top:0;transform-origin:0 0;}
#box svg{display:block;}
#msg{padding:16px;font:14px/1.5 sans-serif;color:#d1242f;}
</style>
${if (kind == "math") "<link rel='stylesheet' href='$KATEX_CSS_URL'>" else ""}
<script src='$script'></script></head>
<body><div id="stage"><div id="box"></div></div>
<script>
${DIAGRAM_JS}
(function(){
  var KIND=${jsStringLiteral(kind)};
  var SRC=${jsStringLiteral(source)};
  var DARK=$dark;
  var stage=document.getElementById('stage'), box=document.getElementById('box');
  function showError(e){var m=document.createElement('div');m.id='msg';m.textContent=String((e&&e.message)||e);stage.innerHTML='';stage.appendChild(m);}
  if(KIND==='stl'){
    try{
      var h=stlMount(stage,SRC,DARK);
      window.zoomIn=function(){h.zoom(1.25);};
      window.zoomOut=function(){h.zoom(0.8);};
      window.resetView=function(){h.reset();};
      DiagramViewer.ready();
    }catch(e){showError(e);}
    return;
  }
  var S={k:1,x:0,y:0}, W=0, H=0, MIN=0.2, MAX=8;
  function apply(){box.style.transform='translate('+S.x+'px,'+S.y+'px) scale('+S.k+')';}
  function fit(){
    var vw=stage.clientWidth, vh=stage.clientHeight;
    if(!W||!H||!vw||!vh) return;
    var k=Math.min(Math.max(1,vw-16)/W,Math.max(1,vh-16)/H,2);
    MIN=Math.min(0.2,k);
    S.k=k; S.x=(vw-W*k)/2; S.y=Math.max(8,(vh-H*k)/2); apply();
  }
  function zoomAt(px,py,f){
    var nk=Math.min(MAX,Math.max(MIN,S.k*f)); var q=nk/S.k;
    S.x=px-(px-S.x)*q; S.y=py-(py-S.y)*q; S.k=nk; apply();
  }
  window.zoomIn=function(){var r=stage.getBoundingClientRect();zoomAt(r.width/2,r.height/2,1.25);};
  window.zoomOut=function(){var r=stage.getBoundingClientRect();zoomAt(r.width/2,r.height/2,0.8);};
  window.resetView=fit;
  // 单指或鼠标拖动平移；双指捏合缩放并跟随两指中点平移
  var P={}, lastD=0, lastM=null;
  function pts(){var a=[];for(var k in P)a.push(P[k]);return a;}
  function pinchStart(){var a=pts();if(a.length>=2){lastD=Math.hypot(a[0][0]-a[1][0],a[0][1]-a[1][1]);lastM=[(a[0][0]+a[1][0])/2,(a[0][1]+a[1][1])/2];}}
  stage.addEventListener('pointerdown',function(e){
    P[e.pointerId]=[e.clientX,e.clientY];
    try{stage.setPointerCapture(e.pointerId);}catch(x){}
    pinchStart();
  });
  stage.addEventListener('pointermove',function(e){
    if(!P[e.pointerId]) return;
    var prev=P[e.pointerId]; P[e.pointerId]=[e.clientX,e.clientY];
    var a=pts();
    if(a.length===1){S.x+=e.clientX-prev[0];S.y+=e.clientY-prev[1];apply();}
    else if(a.length>=2){
      var d=Math.hypot(a[0][0]-a[1][0],a[0][1]-a[1][1]);
      var m=[(a[0][0]+a[1][0])/2,(a[0][1]+a[1][1])/2];
      if(lastD>0) zoomAt(m[0],m[1],d/lastD);
      S.x+=m[0]-lastM[0];S.y+=m[1]-lastM[1];apply();
      lastD=d; lastM=m;
    }
  });
  function up(e){if(!P[e.pointerId]) return;delete P[e.pointerId];pinchStart();}
  stage.addEventListener('pointerup',up);
  stage.addEventListener('pointercancel',up);
  stage.addEventListener('wheel',function(e){e.preventDefault();zoomAt(e.clientX,e.clientY,e.deltaY<0?1.1:0.9);},{passive:false});
  window.addEventListener('resize',fit);
  if(KIND==='math'){
    try{
      box.style.color=DARK?'#f0f6fc':'#1f2328';
      box.style.whiteSpace='nowrap';
      katex.render(SRC,box,{displayMode:false,throwOnError:false});
      function measureMath(){W=box.scrollWidth;H=box.scrollHeight;fit();}
      measureMath();
      document.fonts.ready.then(function(){measureMath();DiagramViewer.ready();});
    }catch(e){showError(e);}
    return;
  }
  renderSvg(KIND,SRC,DARK).then(function(svg){
    box.innerHTML=svg;
    var s=box.querySelector('svg');
    if(!s) throw new Error('no svg');
    var vb=s.viewBox&&s.viewBox.baseVal;
    if(vb&&vb.width){W=vb.width;H=vb.height;}else{var bb=s.getBBox();W=bb.width;H=bb.height;}
    s.setAttribute('width',W); s.setAttribute('height',H); s.style.maxWidth='none';s.style.width=W+'px';s.style.height=H+'px';
    fit();
    requestAnimationFrame(function(){fit();DiagramViewer.ready();});
  }).catch(showError);
})();
</script></body></html>
"""
}

// WebView 的 @font-face 需要 TTF 字节流。该资源是独立字体文件，不能换成字体族 XML。
@SuppressLint("ResourceType")
internal fun Context.openWebCodeFont() = resources.openRawResource(R.font.jetbrains_mono_nl_regular)

class GhWebClient(
    private val ctx: Context,
    private val nav: Navigator,
    /** 渲染进程退出后由外层决定是否重建 WebView；为空时当前卡片留空。 */
    private val onRenderGone: (() -> Unit)? = null,
) : WebViewClient() {
    /** Chromium 渲染进程崩溃或被系统回收时，返回 true 让 App 继续运行；已退出的 WebView 不能复用，由外层释放。 */
    override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
        AppLog.error("webview", tr("网页渲染进程退出：didCrash=") + detail.didCrash())
        onRenderGone?.invoke()
        return true
    }

    /** 应用内置的前端库与 KaTeX 字体：只放行白名单里的文件，读取失败或不在白名单时返回 404。 */
    private fun builtinAsset(path: String?): WebResourceResponse {
        val rel = path?.removePrefix("/").orEmpty()
        val stream = runCatching {
            when {
                rel == "code.ttf" -> ctx.openWebCodeFont()
                BUILTIN_WEB_ASSET.matches(rel) -> ctx.assets.open("web/$rel")
                else -> null
            }
        }.getOrNull()
        if (stream == null) return WebResourceResponse("text/plain", "utf-8", 404, "Not Found", emptyMap(), null)
        val mime = when {
            rel.endsWith(".css") -> "text/css"
            rel.endsWith(".woff2") -> "font/woff2"
            rel.endsWith(".ttf") -> "font/ttf"
            else -> "application/javascript"
        }
        // 字体是跨域加载的，需要 CORS 头才能生效
        return WebResourceResponse(mime, "utf-8", stream).apply { responseHeaders = mapOf("Access-Control-Allow-Origin" to "*") }
    }

    /** 页面内的链接点击一律在这里接管，WebView 不会自己加载新页面（否则会在应用里打开内嵌网页）。 */
    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
        // 子框架的跳转保持系统默认，避免页面内部的 about:blank、data: 等误触发提示或页面跳转
        if (!request.isForMainFrame) return false
        val url = request.url.toString()
        openHtmlLink(ctx, nav, url)
        return true
    }

    /**
     * 接管网页里的图片请求：仓库内图片转成 raw 地址，按节点依次尝试加速，
     * 并校验返回的确实是图片；私有仓库的图片直连并带 Token。
     */
    override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
        // 应用内置的前端库：映射到本地资源，见 builtinAsset
        if (request.url.host == WEB_ASSET_HOST) return builtinAsset(request.url.path)
        if (request.isForMainFrame || request.method != "GET") return null
        val url = request.url.toString()
        val target = ImageFetch.normalize(url)
        val host = request.url.host ?: return null
        val handled = target.startsWith("https://raw.githubusercontent.com/") ||
            (host == "githubusercontent.com" || host.endsWith(".githubusercontent.com")) ||
            (host == "github.com" && url.contains("/user-attachments/"))
        if (!handled) return null
        // 视频交给 WebView 自己的媒体栈：它会按 Range 边下边播，并自己处理解码与缓冲。
        // 经应用转发（WebResourceResponse）时播放器会一直停在缓冲状态，所以这里必须放行。
        val range = request.requestHeaders.entries.firstOrNull { it.key.equals("Range", true) }?.value
        if (MediaProxy.wants(url, range)) return null
        val r = ImageFetch.fetchResilient(target)
            // 图片链路拿不到（超过 16 MB 的大 GIF、镜像全部失败）时，改从源站流式转发
            ?: return mediaResponse(url, null)
                ?: WebResourceResponse("text/plain", "utf-8", 404, "Not Found", emptyMap(), java.io.ByteArrayInputStream(ByteArray(0)))
        // 带上长度和缓存头：WebView 能提前排版并复用已解码的图片，滚动时不必再走一遍拦截器。
        val headers = mapOf(
            "Content-Length" to r.bytes.size.toString(),
            "Cache-Control" to "max-age=600",
            "Access-Control-Allow-Origin" to "*",
        )
        return WebResourceResponse(
            r.mime ?: ImageFetch.mimeOf(target, r.bytes), null, 200, "OK", headers,
            java.io.ByteArrayInputStream(r.bytes),
        )
    }
    /** 流式转发：body 是流，WebView 读完或关闭时才断开源站连接，不会整段读进内存。 */
    private fun mediaResponse(url: String, range: String?): WebResourceResponse? {
        val s = MediaProxy.open(url, range) ?: return null
        return WebResourceResponse(s.mime ?: "application/octet-stream", null, s.code, s.reason, s.headers, s.body)
    }
}

fun escapeHtml(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

/**
 * 把任意文本转成可直接写进 JS 源码的双引号字面量。除 JSON 字符串规则外，
 * 还转义 < > & 和行分隔符，避免文本里的 </script> 提前结束脚本。
 */
internal fun jsStringLiteral(s: String): String {
    val sb = StringBuilder(s.length + 2).append('"')
    for (ch in s) {
        when {
            ch == '"' -> sb.append("\\\"")
            ch == '\\' -> sb.append("\\\\")
            ch == '\n' -> sb.append("\\n")
            ch == '\r' -> sb.append("\\r")
            ch == '\t' -> sb.append("\\t")
            ch < ' ' || ch == '<' || ch == '>' || ch == '&' || ch == '\u2028' || ch == '\u2029' ->
                sb.append("\\u").append(ch.code.toString(16).padStart(4, '0'))
            else -> sb.append(ch)
        }
    }
    return sb.append('"').toString()
}

/** 图表与公式的公共脚本：README 页面和全屏查看器共用。这里不使用 Kotlin 字符串模板，正则里的美元符号用 \x24 表示。 */
private val DIAGRAM_JS = """
  var mmInit=false, mmSeq=0;
  function srcOf(box){
    var t=box.querySelector&&box.querySelector('.js-render-enrichment-target');
    if(t&&t.getAttribute('data-json')){try{var d=JSON.parse(t.getAttribute('data-json'));if(d&&typeof d.data==='string') return d.data;}catch(e){}}
    var pre=box.tagName==='PRE'?box:box.querySelector('pre');
    if(!pre) return '';
    return box.hasAttribute('data-source-file')?pre.textContent:pre.textContent.replace(/\n$/,'');
  }
  // 返回 Promise<svg 字符串>。mermaid 用 mermaid.js；GeoJSON/TopoJSON 用 d3-geo 投影（不加载在线底图）。
  function renderSvg(kind,src,dark){
    if(kind==='mermaid'){
      if(!mmInit){mermaid.initialize({startOnLoad:false,securityLevel:'strict',theme:dark?'dark':'default'});mmInit=true;}
      return mermaid.render('mmd'+(++mmSeq),src).then(function(res){return res.svg;});
    }
    return new Promise(function(resolve){
      var data=JSON.parse(src), fc=data;
      if(kind==='topojson'){
        var feats=[], objs=data.objects||{};
        Object.keys(objs).forEach(function(k){var f=GeoRender.feature(data,objs[k]);feats=feats.concat(f.type==='FeatureCollection'?f.features:[f]);});
        fc={type:'FeatureCollection',features:feats};
      }
      var W=800,H=500;
      var path=GeoRender.geoPath(GeoRender.geoMercator().fitSize([W,H],fc));
      var d=path(fc)||'';
      var fill=dark?'#1f3b63':'#ddf4ff', stroke=dark?'#58a6ff':'#0969da';
      resolve('<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 '+W+' '+H+'" style="width:100%;height:auto;display:block"><path d="'+d+'" fill="'+fill+'" fill-opacity="0.6" stroke="'+stroke+'" stroke-width="1.2" fill-rule="evenodd"/></svg>');
    });
  }
  // 数学公式：<math-renderer> 里是原始 LaTeX（$...$ 或 $$...$$），交给 KaTeX 渲染。
  function tapDiagram(node,open){
    node.setAttribute('role','button');node.tabIndex=0;
    node.style.cursor='zoom-in';
    var start=null,moved=false;
    node.addEventListener('pointerdown',function(e){
      if(!e.isPrimary){moved=true;return;}
      start=[e.clientX,e.clientY];moved=false;
    });
    node.addEventListener('pointermove',function(e){
      if(start && Math.hypot(e.clientX-start[0],e.clientY-start[1])>8) moved=true;
    });
    node.addEventListener('pointercancel',function(){moved=true;});
    node.addEventListener('click',function(e){
      e.preventDefault();e.stopPropagation();
      if(!moved || e.detail===0) open();
    },true);
    node.addEventListener('keydown',function(e){
      if(e.key==='Enter'||e.key===' '){e.preventDefault();open();}
    });
  }
  function renderMath(){
    if(!window.katex) return;
    document.querySelectorAll('math-renderer').forEach(function(m){
      var t=m.textContent.trim(), display=m.classList.contains('js-display-math'), tex=t;
      if(/^\x24\x24[\s\S]*\x24\x24$/.test(t)){tex=t.slice(2,-2);display=true;}
      else if(/^\x24[\s\S]*\x24$/.test(t)){tex=t.slice(1,-1);}
      try{
        katex.render(tex.trim(),m,{displayMode:display,throwOnError:false});
        tapDiagram(m,function(){Bridge.diagram('math',tex.trim());});
      }catch(e){m.textContent=tex;}
    });
  }
  function stlMount(el,src,dark){
    if(!window.StlView) throw new Error('three.js');
    return StlView(el,src,dark);
  }
  """

/** 应用内置的前端库（见 assets/web/THIRD_PARTY_LICENSES.txt）。WebView 把这些地址映射到本地资源，不走网络。 */
internal const val WEB_ASSET_HOST = "appassets.androidplatform.net"
internal const val MERMAID_SCRIPT_URL = "https://$WEB_ASSET_HOST/mermaid/mermaid.min.js"
internal const val KATEX_JS_URL = "https://$WEB_ASSET_HOST/katex/katex.min.js"
internal const val KATEX_CSS_URL = "https://$WEB_ASSET_HOST/katex/katex.min.css"
internal const val GEO_SCRIPT_URL = "https://$WEB_ASSET_HOST/geo.min.js"
internal const val STL_SCRIPT_URL = "https://$WEB_ASSET_HOST/stl.min.js"

/** 只放行内置的前端库和 KaTeX 字体，其他路径一律 404。 */
private val BUILTIN_WEB_ASSET = Regex("(mermaid/mermaid\\.min\\.js|geo\\.min\\.js|stl\\.min\\.js|katex/katex\\.min\\.(js|css)|katex/fonts/KaTeX_[A-Za-z0-9_-]+\\.woff2)")

/** 只有页面里真的有对应内容时才加载对应的库（mermaid 约 3.5 MB，只在需要时下载到 WebView）。 */
fun wrapHtml(body: String, dark: Boolean): String {
    val tags = buildString {
        if (body.contains("math-renderer")) {
            append("<link rel='stylesheet' href='$KATEX_CSS_URL'>")
            append("<script src='$KATEX_JS_URL'></script>")
        }
        if (Regex("mermaid", RegexOption.IGNORE_CASE).containsMatchIn(body)) append("<script src='$MERMAID_SCRIPT_URL'></script>")
        if (Regex("""(?:data-type|lang)=["'](?:geojson|topojson)["']|(?:language-|highlight-source-)(?:geojson|topojson)""", RegexOption.IGNORE_CASE).containsMatchIn(body)) append("<script src='$GEO_SCRIPT_URL'></script>")
        if (Regex("""(?:data-type|lang)=["']stl["']|(?:language-|highlight-source-)stl""", RegexOption.IGNORE_CASE).containsMatchIn(body)) append("<script src='$STL_SCRIPT_URL'></script>")
    }
    return wrapHtmlDocument(fixCjkAutolinks(body), dark, tags)
}

/** 全角标点：GitHub 的自动链接会把紧跟在网址后面的全角标点也算进网址（如「网址，基于」）。 */
internal val CJK_LINK_CUT = Regex("[，。！？；：、）》」』】]")
private val AUTOLINK_ANCHOR = Regex("<a href=\"([^\"]*)\">(https?://[^<]*)</a>")

/**
 * 把被全角标点「吸进」网址的自动链接截断：链接只包到第一个全角标点之前，后面的文字恢复成普通文字。
 * 只处理链接文字本身就是网址的情况；其它链接原样保留。
 */
internal fun fixCjkAutolinks(html: String): String = AUTOLINK_ANCHOR.replace(html) { m ->
    val href = m.groupValues[1]
    val text = m.groupValues[2]
    val cut = CJK_LINK_CUT.find(text)?.range?.first ?: return@replace m.value
    val url = text.substring(0, cut)
    val rest = text.substring(cut)
    val encodedRest = java.net.URLEncoder.encode(rest, "UTF-8")
    val newHref = when {
        href.endsWith(encodedRest) -> href.dropLast(encodedRest.length)
        href.startsWith(url) -> url
        else -> href
    }
    "<a href=\"$newHref\">$url</a>$rest"
}

private fun wrapHtmlDocument(body: String, dark: Boolean, extraTags: String): String = """
<!DOCTYPE html><html><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1,maximum-scale=1">
<style>${if (dark) DARK_VARS else LIGHT_VARS}$MARKDOWN_CSS</style>$extraTags</head>
<body><div id="c" class="markdown-body" data-expand-label="${escapeHtml(tr("放大播放"))}">$body</div>
<script>
(function(){
  var c=document.getElementById('c');
  // 代码块：外面包一层相对定位的容器，右上角放「复制」「放大」按钮。
  // 按钮文字由 jsStringLiteral 转义后注入；代码文本只在点击时作为 Bridge 参数传给原生，不拼进脚本。
  var CB={copy:${jsStringLiteral(tr("复制"))},zoom:${jsStringLiteral(tr("放大"))},source:${jsStringLiteral(tr("源码"))},diagram:${jsStringLiteral(tr("图表"))},error:${jsStringLiteral(tr("图表无法渲染："))}};
  var tool=function(label,fn){var b=document.createElement('button');b.type='button';b.className='cb-btn';b.textContent=label;
    b.addEventListener('click',function(e){e.preventDefault();e.stopPropagation();fn();});return b;};
  // 代码块：工具栏放在代码上方、不覆盖代码，所以单行代码的末尾也不会被挡住。
  function diagramKind(pre){
    var section=pre.closest('section[data-type]');
    var code=pre.querySelector('code');
    var lang=(section&&section.getAttribute('data-type'))||pre.getAttribute('lang')||'';
    var classes=pre.className+' '+(code?code.className:'')+' '+pre.parentElement.className;
    var m=classes.match(/(?:^|\s)(?:language-|highlight-source-)(mermaid|geojson|topojson|stl)(?:\s|$)/i);
    lang=(lang||(m&&m[1])||'').toLowerCase();
    return ['mermaid','geojson','topojson','stl'].indexOf(lang)!==-1?lang:null;
  }
  var diagrams=new Map();
  document.querySelectorAll('pre').forEach(function(p){
    var kind=diagramKind(p);
    if(kind){diagrams.set(p.closest('section[data-type]')||p,kind);return;}
    var w=document.createElement('div');w.className='cb-wrap';
    p.parentNode.insertBefore(w,p);
    var code=function(){return p.textContent.replace(/\n$/,'');};
    var t=document.createElement('div');t.className='cb-tools';
    t.appendChild(tool(CB.copy,function(){try{Bridge.copyCode(code());}catch(x){}}));
    t.appendChild(tool(CB.zoom,function(){try{Bridge.zoomCode(code());}catch(x){}}));
    w.appendChild(t); w.appendChild(p);
  });
  // 图表与公式：mermaid、GeoJSON/TopoJSON 渲染成 SVG，STL 用 three.js 渲染，数学公式用 KaTeX。
  // 源码保留在隐藏的 pre 里，「源码」按钮切换；「放大」交给原生全屏查看器。
  var DARK_MODE=${if (dark) "true" else "false"};
  ${DIAGRAM_JS}
  function mountDiagram(kind,box){
    var pre=box.tagName==='PRE'?box:box.querySelector('pre');
    if(!pre) pre=document.createElement('pre');
    var src=srcOf(box);
    if(!src) return;
    pre.textContent=src;
    var w=document.createElement('div');w.className='cb-wrap mm-wrap';
    var t=document.createElement('div');t.className='cb-tools';
    var canvas=document.createElement('div');canvas.className='mm-canvas';
    if(kind==='stl') canvas.style.height='340px';
    var handle=null, srcMode=false, drawn=false;
    var toggle=null;
    var fail=function(e){var m=document.createElement('div');m.className='mm-err';m.textContent=CB.error+String((e&&e.message)||e).slice(0,300);w.insertBefore(m,canvas);canvas.style.display='none';pre.style.display='block';if(toggle) toggle.style.display='none';r();};
    var draw=function(){
      try{
        if(kind==='stl'){ if(!handle) handle=stlMount(canvas,src,DARK_MODE); }
        else if(!drawn){
          drawn=true;
          renderSvg(kind,src,DARK_MODE).then(function(svg){canvas.innerHTML=svg;r();},fail);
        }
      }catch(e){fail(e);}
    };
    toggle=tool(CB.source,function(){
      srcMode=!srcMode;
      canvas.style.display=srcMode?'none':'';
      pre.style.display=srcMode?'block':'none';
      toggle.textContent=srcMode?CB.diagram:CB.source;
      if(srcMode&&handle){handle.dispose();handle=null;}
      if(!srcMode) draw();
      r();
    });
    function openDiagram(){Bridge.diagram(kind,src);}
    tapDiagram(canvas,openDiagram);
    canvas.setAttribute('aria-label',CB.zoom+' '+kind);
    t.appendChild(tool(CB.copy,function(){Bridge.copyCode(src);}));
    t.appendChild(toggle);
    t.appendChild(tool(CB.zoom,openDiagram));
    pre.style.display='none';
    box.parentNode.replaceChild(w,box);
    w.appendChild(t); w.appendChild(canvas); w.appendChild(pre);
    draw();
  }
  renderMath();
  document.querySelectorAll('section[data-type] .js-render-enrichment-target[data-json]').forEach(function(target){
    var section=target.closest('section[data-type]'),kind=section.getAttribute('data-type').toLowerCase();
    if(['mermaid','geojson','topojson','stl'].indexOf(kind)!==-1) diagrams.set(section,kind);
  });
  diagrams.forEach(mountDiagram);
  // ResizeObserver 每次布局都会回调；高度没变就不往原生层报，否则每次重排都打一条日志
  var last=-1;
  // 内容高度 = 容器盒子与所有子元素底边的最大值：绝对定位、负边距等溢出的图片也要算进去，否则会被裁掉一半
  function ext(){var b=c.getBoundingClientRect();var m=b.height;var all=c.getElementsByTagName('*');for(var i=0;i<all.length;i++){var y=all[i].getBoundingClientRect().bottom-b.top;if(y>m)m=y;}return m;}
  function r(){var v=Math.ceil(ext())+2;if(v===last)return;last=v;Bridge.h(v);}
  new ResizeObserver(r).observe(c); r();
  // 首次排版时图片高度还是 0，照片加载完会把内容撑高十几万像素。等到 load 事件再报一次，
  // 否则原生层会按占位高度分配 WebView，页面底部的内容就再也滚不到。
  window.addEventListener('load',r);
  setTimeout(r,1500); setTimeout(r,4000);
  var IMG=/\.(png|jpe?g|gif|webp|svg|avif|bmp)([?#]|$)/i;
  document.addEventListener('click',function(e){
    if(e.target.closest('video')) return;
    var img=e.target.closest('img');
    if(img&&!img.closest('.tl-head')){
      var la=img.closest('a'), lh=la?(la.getAttribute('href')||''):'';
      // 图片本身或链接指向图片文件时打开查看器；徽章等链接到别处的图片照常跳转
      if(!la||IMG.test(lh)||la.href===img.src||/\/(blob|raw)\//.test(lh)&&IMG.test(lh)){
        e.preventDefault(); e.stopPropagation();
        try{Bridge.img(img.currentSrc||img.src, img.getAttribute('alt')||'');}catch(x){}
        return;
      }
    }
    var a=e.target.closest('a'); if(!a) return;
    var h=a.getAttribute('href')||'';
    if(h.charAt(0)==='#'){
      e.preventDefault();
      var id=decodeURIComponent(h.substring(1));
      var t=document.getElementById('user-content-'+id)||document.getElementById(id)||document.getElementsByName(id)[0];
      if(t){Bridge.a(Math.round(t.getBoundingClientRect().top+window.scrollY));}
    }
  },true);
  document.querySelectorAll('video').forEach(function(v){
    v.controls=true; if(v.controlsList)v.controlsList.add('nofullscreen');
    v.setAttribute('playsinline',''); v.setAttribute('preload','metadata');
    var w=document.createElement('span'); w.className='vid-wrap';
    v.parentNode.insertBefore(w,v); w.appendChild(v);
    var expand=document.createElement('button'); expand.type='button'; expand.textContent='⛶';
    expand.setAttribute('aria-label',c.getAttribute('data-expand-label'));
    expand.addEventListener('click',function(e){
      e.preventDefault(); e.stopPropagation();
      var src=v.currentSrc||v.src||((v.querySelector('source')||{}).src)||'';
      if(src){v.pause(); try{Bridge.video(src);}catch(x){}}
    });
    w.appendChild(expand);
  });
  document.querySelectorAll('img').forEach(function(i){i.addEventListener('load',r);});
})();
</script></body></html>
"""

private const val LIGHT_VARS = """
:root{--fg:#1f2328;--muted:#59636e;--accent:#0969da;--border:#d1d9e0;--border-muted:#d1d9e0b3;--subtle:#f6f8fa;
--code-bg:#818b981f;--canvas:#ffffff;--success:#1a7f37;--danger:#d1242f;--done:#8250df;--attention:#9a6700;
--pl-c:#59636e;--pl-k:#cf222e;--pl-s:#0a3069;--pl-c1:#0550ae;--pl-en:#6639ba;--pl-e:#953800;--pl-ent:#0550ae;--pl-v:#953800;--pl-smi:#1f2328;--pl-sr:#116329;
--pl-mi1-bg:#dafbe1;--pl-mi1:#116329;--pl-md-bg:#ffebe9;--pl-md:#82071e;--pl-mh:#0550ae;}"""

private const val DARK_VARS = """
:root{--fg:#f0f6fc;--muted:#9198a1;--accent:#4493f8;--border:#3d444d;--border-muted:#3d444db3;--subtle:#151b23;
--code-bg:#656c7633;--canvas:#0d1117;--success:#3fb950;--danger:#f85149;--done:#ab7df8;--attention:#d29922;
--pl-c:#9198a1;--pl-k:#ff7b72;--pl-s:#a5d6ff;--pl-c1:#79c0ff;--pl-en:#d2a8ff;--pl-e:#ffa657;--pl-ent:#7ee787;--pl-v:#ffa657;--pl-smi:#f0f6fc;--pl-sr:#7ee787;
--pl-mi1-bg:#0f5323;--pl-mi1:#aff5b4;--pl-md-bg:#67060c;--pl-md:#ffdcd7;--pl-mh:#1f6feb;}"""

private const val MARKDOWN_CSS = """
html,body{margin:0;padding:0;background:transparent;}
.markdown-body{color:var(--fg);font-family:-apple-system,BlinkMacSystemFont,"Segoe UI","Noto Sans",Helvetica,Arial,sans-serif;
font-size:15px;line-height:1.6;word-wrap:break-word;padding:0 16px 8px 16px;display:flow-root;}
.markdown-body>*:first-child,.markdown-body article>*:first-child,.markdown-body .markdown-heading:first-child>*{margin-top:0!important;}
a{color:var(--accent);text-decoration:none;}
p,blockquote,ul,ol,dl,table,pre,details{margin-top:0;margin-bottom:14px;}
h1,h2,h3,h4,h5,h6{margin-top:22px;margin-bottom:14px;font-weight:600;line-height:1.25;}
h1{font-size:1.75em;padding-bottom:.3em;border-bottom:1px solid var(--border-muted);}
h2{font-size:1.4em;padding-bottom:.3em;border-bottom:1px solid var(--border-muted);}
h3{font-size:1.2em;}h4{font-size:1em;}h5{font-size:.9em;}h6{font-size:.85em;color:var(--muted);}
.markdown-heading{position:relative;}
.anchor,.octicon-link{display:none!important;}
img{max-width:100%;box-sizing:border-box;background:transparent;}
/* 视频按容器宽度缩放；否则会按原始分辨率渲染，右侧被裁掉 */
video{max-width:100%;height:auto;box-sizing:border-box;background:#000;display:block;}
.vid-wrap{position:relative;display:block;max-width:100%;line-height:0;}
.vid-wrap>button{position:absolute;top:6px;right:6px;width:36px;height:36px;border:0;border-radius:50%;background:rgba(0,0,0,.66);color:#fff;cursor:pointer;}
iframe{max-width:100%;}
a img{display:inline-block;}
p img[align=right]{margin-left:8px;}
hr{height:.25em;padding:0;margin:24px 0;background:var(--border);border:0;}
blockquote{margin-left:0;margin-right:0;padding:0 1em;color:var(--muted);border-left:.25em solid var(--border);}
ul,ol{padding-left:2em;}li+li{margin-top:.25em;}
@font-face{font-family:MobileCode;src:url('https://$WEB_ASSET_HOST/code.ttf') format('truetype');}
code,tt,kbd,pre,samp{font-family:MobileCode,ui-monospace,SFMono-Regular,"SF Mono",Menlo,Consolas,"Liberation Mono",monospace;}
code,tt{padding:.2em .4em;margin:0;font-size:85%;white-space:break-spaces;background:var(--code-bg);border-radius:6px;}
pre{padding:14px;overflow:auto;font-size:85%;line-height:1.45;background:var(--subtle);border-radius:6px;word-wrap:normal;}
pre code,pre tt{padding:0;margin:0;background:transparent;border:0;white-space:pre;font-size:100%;}
.highlight{margin-bottom:14px;}.highlight pre{margin-bottom:0;}
.cb-wrap{margin:0 0 14px;}.cb-wrap>pre{margin:0;}.mm-canvas{overflow-x:auto;text-align:center;padding:8px 0;}.mm-canvas svg{max-width:100%;height:auto;}.mm-err{color:#d1242f;font-size:12px;padding:6px 0;}
.cb-tools{display:flex;justify-content:flex-end;gap:4px;padding:0 0 6px;}
.cb-btn{font:500 12px/1.2 -apple-system,BlinkMacSystemFont,"Segoe UI","Noto Sans",Helvetica,Arial,sans-serif;padding:3px 8px;margin:0;border:1px solid var(--border);border-radius:6px;background:var(--canvas);color:var(--muted);cursor:pointer;}
.cb-btn:active{color:var(--fg);background:var(--subtle);}
kbd{display:inline-block;padding:3px 5px;font-size:11px;line-height:10px;color:var(--fg);vertical-align:middle;background:var(--subtle);border:1px solid var(--border);border-bottom-color:var(--border);border-radius:6px;box-shadow:inset 0 -1px 0 var(--border);}
table{border-spacing:0;border-collapse:collapse;display:block;width:max-content;max-width:100%;overflow:auto;}
table th{font-weight:600;}
table th,table td{padding:6px 13px;border:1px solid var(--border);}
table tr{background:var(--canvas);border-top:1px solid var(--border-muted);}
table tr:nth-child(2n){background:var(--subtle);}
details summary{cursor:pointer;}
.task-list-item{list-style-type:none;}.task-list-item input{margin:0 .3em .25em -1.4em;vertical-align:middle;}
.contains-task-list{padding-left:2em;}
.markdown-alert{padding:8px 16px;margin-bottom:14px;border-left:.25em solid var(--border);}
.markdown-alert>:last-child{margin-bottom:0;}
.markdown-alert-title{display:flex;align-items:center;font-weight:500;line-height:1;margin-bottom:6px!important;}
.markdown-alert-title svg{margin-right:8px;fill:currentColor;}
.markdown-alert-note{border-left-color:var(--accent);}.markdown-alert-note .markdown-alert-title{color:var(--accent);}
.markdown-alert-tip{border-left-color:var(--success);}.markdown-alert-tip .markdown-alert-title{color:var(--success);}
.markdown-alert-important{border-left-color:var(--done);}.markdown-alert-important .markdown-alert-title{color:var(--done);}
.markdown-alert-warning{border-left-color:var(--attention);}.markdown-alert-warning .markdown-alert-title{color:var(--attention);}
.markdown-alert-caution{border-left-color:var(--danger);}.markdown-alert-caution .markdown-alert-title{color:var(--danger);}
.footnotes{font-size:12px;color:var(--muted);border-top:1px solid var(--border);}
.pl-c{color:var(--pl-c);}.pl-c1,.pl-s .pl-v{color:var(--pl-c1);}.pl-e,.pl-en{color:var(--pl-en);}
.pl-smi,.pl-s .pl-s1{color:var(--pl-smi);}.pl-ent{color:var(--pl-ent);}.pl-k{color:var(--pl-k);}
.pl-s,.pl-pds,.pl-s .pl-pse .pl-s1,.pl-sr,.pl-sr .pl-cce,.pl-sr .pl-sre,.pl-sr .pl-sra{color:var(--pl-s);}
.pl-v,.pl-smw{color:var(--pl-v);}.pl-mh,.pl-mh .pl-en,.pl-ms{font-weight:bold;color:var(--pl-mh);}
.pl-mi1{color:var(--pl-mi1);background:var(--pl-mi1-bg);}.pl-md{color:var(--pl-md);background:var(--pl-md-bg);}
.pl-mb{font-weight:bold;}.pl-mi{font-style:italic;}.pl-sr .pl-cce{font-weight:bold;color:var(--pl-sr);}
.user-mention,.team-mention{font-weight:600;color:var(--fg);}
.emoji{height:1.2em;width:1.2em;vertical-align:middle;}
g-emoji{font-size:1.1em;vertical-align:-0.05em;}
.octicon{fill:currentColor;vertical-align:text-bottom;}
.snippet-clipboard-content .zeroclipboard-container,.zeroclipboard-container{display:none;}
.container-lg{max-width:none!important;padding:0!important;}
/* 讨论串 */
.tl{margin:0 -16px;}
.tl-item{border:1px solid var(--border);border-radius:8px;margin:0 12px 14px 12px;overflow:hidden;background:var(--canvas);}
.tl-head{display:flex;align-items:center;gap:8px;padding:8px 12px;background:var(--subtle);border-bottom:1px solid var(--border);font-size:13px;color:var(--muted);}
.tl-head img{width:22px;height:22px;border-radius:50%;}
.tl-head b{color:var(--fg);}
.tl-badge{margin-left:auto;border:1px solid var(--border);border-radius:2em;padding:0 7px;font-size:11px;}
.tl-body{padding:12px;}
.tl-body>*:last-child{margin-bottom:0;}
.tl-empty{color:var(--muted);font-style:italic;}
.tl-event{display:flex;align-items:center;gap:8px;margin:0 12px 14px 28px;font-size:13px;color:var(--muted);}
.tl-event .dot{width:10px;height:10px;border-radius:50%;background:var(--border);}
.tl-event.approved .dot{background:var(--success);}.tl-event.changes .dot{background:var(--danger);}
"""
