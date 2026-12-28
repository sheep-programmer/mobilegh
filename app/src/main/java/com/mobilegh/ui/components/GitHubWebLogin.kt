package com.mobilegh.ui.components

import android.content.Context
import android.graphics.Bitmap
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.mobilegh.R
import com.mobilegh.data.MobileApprovalOAuth
import com.mobilegh.data.Session
import com.mobilegh.data.GitHubSession
import com.mobilegh.i18n.trf
import com.mobilegh.i18n.tr
import com.mobilegh.ui.theme.Gh
import kotlinx.coroutines.delay

/**
 * 应用内的 GitHub 网页会话登录，用于附件上传及网页端独有功能（如删除编辑历史）。
 * 在应用里打开 github.com 登录页，用户自己输入账号密码（应用不接触密码）；登录成功后
 * WebView 的 cookie 即为网页会话，只随 github.com 网页私有请求发送。
 */
object GitHubWebLogin {
    var url by mutableStateOf<String?>(null)
        private set
    var title by mutableStateOf<String?>(null)
        private set
    internal var generation = -1
        private set
    internal var requestId by mutableIntStateOf(0)
        private set
    private var onDone: (() -> Unit)? = null
    private var onDismiss: (() -> Unit)? = null

    /** Only resume the pending operation for the same account that requested it. */
    fun verify(onDismiss: (() -> Unit)? = null, done: () -> Unit = {}) {
        val login = Session.login
        if (login == null || url != null) {
            onDismiss?.invoke()
            return
        }
        request(trf("验证 GitHub 账号 @{0}", login), onDismiss = onDismiss, done = done)
    }

    /** 需要登录时调用：打开登录页，登录成功后执行 [done]（只执行一次） */
    fun request(
        customTitle: String? = null,
        urlToOpen: String = "https://github.com/login",
        onDismiss: (() -> Unit)? = null,
        done: () -> Unit = {},
    ) {
        GitHubSession.browserOpened()
        generation = Session.generation
        requestId++
        this.onDone = done
        this.onDismiss = onDismiss
        this.title = customTitle
        this.url = urlToOpen
    }

    fun close() {
        if (url == null) return
        val dismiss = onDismiss
        url = null
        title = null
        onDone = null
        onDismiss = null
        if (generation == Session.generation) {
            GitHubSession.browserClosed()
            dismiss?.invoke()
        } else GitHubSession.browserFinished()
    }

    /**
     * 授权已在页面内走完（拿到回调）时关闭窗口：不触发 [onDismiss]。
     * [close] 会通知“用户中途退出”并取消未完成的授权；若在刚开始兑换 Token 时调用它，
     * 会把这次兑换连同 pending 记录一起取消，表现为 2FA 通过、点继续后又回到登录页。
     */
    fun finish() {
        GitHubSession.browserFinished()
        url = null
        title = null
        onDone = null
        onDismiss = null
    }

    internal fun loggedIn() {
        if (url == null || generation != Session.generation || !GitHubSession.liveMatches(Session.login)) return
        GitHubSession.browserClosed()
        val callback = onDone
        url = null
        title = null
        onDone = null
        onDismiss = null
        callback?.invoke()
    }
}

/** 只复用尚未导航过的空白实例，登录过的 WebView 随窗口销毁。 */
private class LoginWebViewSlot {
    private var blank: WebView? = null

    fun prepare(context: Context) {
        if (blank == null) blank = runCatching { WebView(context) }.getOrNull()
    }

    fun take(context: Context): WebView = blank?.also { blank = null } ?: WebView(context)

    fun dispose() {
        blank?.destroy()
        blank = null
    }
}

private class LoginBrowser(private val requestId: Int, private val address: String) : WebViewClient() {
    private var web: WebView? = null
    private var committed = false
    private var pendingNavigation = false
    var canGoBack by mutableStateOf(false)
        private set
    var progress by mutableIntStateOf(0)
        private set
    var showLoading by mutableStateOf(true)
        private set

    private fun active(view: WebView) =
        view === web && requestId == GitHubWebLogin.requestId && GitHubWebLogin.url != null &&
            GitHubWebLogin.generation == Session.generation

    fun open(view: WebView) {
        web = view
        view.settings.allowFileAccess = false
        view.settings.allowContentAccess = false
        view.settings.javaScriptEnabled = true
        view.settings.domStorageEnabled = true
        CookieManager.getInstance().apply {
            setAcceptCookie(true)
            setAcceptThirdPartyCookies(view, true)
        }
        view.webViewClient = this
        view.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView, newProgress: Int) {
                if (active(view)) progress = newProgress
            }
        }
        view.loadUrl(address)
    }

    fun release(view: WebView) {
        if (web === view) web = null
        view.stopLoading()
        view.webChromeClient = null
        view.webViewClient = WebViewClient()
        view.destroy()
    }

    fun close() {
        if (requestId == GitHubWebLogin.requestId) GitHubWebLogin.close()
    }

    fun back() {
        val view = web ?: return close()
        if (!active(view)) return
        when {
            // 新链接还没提交到历史时，先停止这次跳转，保留当前的登录表单。
            pendingNavigation -> {
                pendingNavigation = false
                view.stopLoading()
                progress = 100
                canGoBack = view.canGoBack()
            }
            view.canGoBack() -> view.goBack()
            else -> close()
        }
    }

    override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
        if (!active(view)) return
        pendingNavigation = pendingNavigation || committed
        canGoBack = pendingNavigation || view.canGoBack()
        progress = 0
    }

    override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) {
        if (!active(view)) return
        pendingNavigation = false
        canGoBack = view.canGoBack()
    }

    override fun onPageCommitVisible(view: WebView, url: String?) {
        if (!active(view)) return
        committed = true
        pendingNavigation = false
        canGoBack = view.canGoBack()
        showLoading = false
    }

    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
        if (!request.isForMainFrame || !active(view)) return false
        if (handleRedirect(view, request.url.toString())) return true
        // 收到响应前可能还没有 onPageStarted，点链接时就记录这次前进。
        if (request.hasGesture() && (request.url.scheme == "https" || request.url.scheme == "http")) {
            pendingNavigation = true
            canGoBack = true
        }
        return false
    }

    @Deprecated("Deprecated in Java")
    override fun shouldOverrideUrlLoading(view: WebView, url: String?): Boolean =
        url != null && handleRedirect(view, url)

    private fun handleRedirect(view: WebView, url: String): Boolean {
        if (!active(view) || !MobileApprovalOAuth.state.value.waitingForBrowser || !MobileApprovalOAuth.handles(url)) return false
        MobileApprovalOAuth.complete(view.context, url)
        GitHubWebLogin.finish()
        return true
    }

    override fun onPageFinished(view: WebView, url: String?) {
        if (!active(view) || url != view.url) return
        committed = true
        pendingNavigation = false
        canGoBack = view.canGoBack()
        showLoading = false
        progress = 100
        if (address != "https://github.com/login") return
        val location = runCatching { java.net.URI(url) }.getOrNull() ?: return
        if (location.scheme == "https" && location.rawAuthority == "github.com" &&
            !location.path.startsWith("/login") && !location.path.startsWith("/sessions")) {
            GitHubWebLogin.loggedIn()
        }
    }
}

@Composable
fun GitHubWebLoginHost() {
    val context = LocalContext.current
    val slot = remember(context) { LoginWebViewSlot() }
    DisposableEffect(slot) { onDispose { slot.dispose() } }
    val address = GitHubWebLogin.url
    val signedOut = Session.token == null
    LaunchedEffect(slot, address, signedOut) {
        if (!signedOut) slot.dispose()
        else if (address == null) {
            // 原生登录页先显示。只初始化控件，点击授权后才访问登录站点。
            delay(150)
            if (GitHubWebLogin.url == null) slot.prepare(context)
        }
    }
    if (address == null) return
    val id = GitHubWebLogin.requestId
    if (GitHubWebLogin.generation != Session.generation) {
        LaunchedEffect(id) { if (id == GitHubWebLogin.requestId) GitHubWebLogin.finish() }
        return
    }
    if (GitHubSession.changing) return
    key(id) {
        val browser = remember { LoginBrowser(id, address) }
        val g = Gh.c
        Dialog(
            onDismissRequest = browser::back,
            properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
        ) {
            Column(Modifier.fillMaxSize().background(g.canvas)) {
                Row(
                    Modifier.fillMaxWidth().statusBarsPadding().background(g.canvasSubtle).padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (browser.canGoBack) OcButton(R.drawable.oc_arrow_left, browser::back, g.fg)
                    Text(
                        GitHubWebLogin.title ?: tr("登录 GitHub 上传附件"),
                        Modifier.padding(horizontal = 6.dp).weight(1f),
                        color = g.fg, fontSize = 15.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    OcButton(R.drawable.oc_x, browser::close, g.fg, description = tr("关闭"))
                }
                if (browser.progress < 100) {
                    LinearProgressIndicator(
                        progress = { browser.progress.coerceIn(8, 100) / 100f },
                        modifier = Modifier.fillMaxWidth().height(2.dp),
                        color = g.accent,
                        trackColor = g.canvasSubtle,
                    )
                } else HDivider()
                Box(Modifier.fillMaxSize().navigationBarsPadding(), contentAlignment = Alignment.Center) {
                    AndroidView(
                        factory = { slot.take(it).also(browser::open) },
                        modifier = Modifier.fillMaxSize(),
                        onRelease = browser::release,
                    )
                    if (browser.showLoading) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            CircularProgressIndicator(Modifier.size(32.dp), strokeWidth = 3.dp, color = g.accent)
                            Spacer(Modifier.height(12.dp))
                            Text(tr("正在加载 GitHub 页面…"), color = g.fgMuted, fontSize = 14.sp)
                        }
                    }
                }
            }
        }
    }
}
