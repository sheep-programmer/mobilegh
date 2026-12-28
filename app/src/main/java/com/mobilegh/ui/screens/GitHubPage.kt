package com.mobilegh.ui.screens

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.view.View
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

internal enum class PageFailure { SignIn, Unavailable }

// Older Android System WebViews fail while starting GitHub's page components.
// Supply only the missing standard method and only on github.com.
private const val PROMISE_COMPAT = """
    if (typeof Promise.withResolvers !== 'function') {
      Object.defineProperty(Promise, 'withResolvers', {
        configurable: true, writable: true, value: function () {
          let resolve, reject;
          const promise = new this((ok, fail) => { resolve = ok; reject = fail; });
          return {promise, resolve, reject};
        }
      });
    }
"""

internal suspend fun WebView.evaluatePage(script: String) = suspendCancellableCoroutine<String?> { cont ->
    evaluateJavascript(script) { result -> if (cont.isActive) cont.resume(result) }
}

internal class GitHubPage(val url: String) : WebViewClient() {
    var ready by mutableStateOf(false)
    var failure by mutableStateOf<PageFailure?>(null)
    var web by mutableStateOf<WebView?>(null)
    fun matches(address: String?) = address?.substringBefore('#') == url

    private fun reject(address: String?) {
        ready = false
        failure = if (address?.startsWith("https://github.com/login") == true) PageFailure.SignIn
            else PageFailure.Unavailable
    }

    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
        if (!request.isForMainFrame || matches(request.url.toString())) return false
        reject(request.url.toString())
        return true
    }

    override fun onPageStarted(view: WebView, address: String?, favicon: Bitmap?) {
        ready = false
        if (!matches(address)) {
            view.stopLoading()
            reject(address)
        }
    }

    override fun onPageCommitVisible(view: WebView, address: String?) {
        if (matches(address) && matches(view.url)) ready = true
    }

    override fun onPageFinished(view: WebView, address: String?) {
        if (matches(address) && matches(view.url)) ready = true
    }

    override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
        if (request.isForMainFrame) reject(request.url.toString())
    }

    override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
        web = null
        failure = PageFailure.Unavailable
        return true
    }

    @SuppressLint("SetJavaScriptEnabled")
    fun open(view: WebView) {
        web = view
        view.webViewClient = this
        view.settings.apply {
            allowFileAccess = false
            allowContentAccess = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            javaScriptEnabled = true
            domStorageEnabled = true
            blockNetworkImage = true
            cacheMode = WebSettings.LOAD_DEFAULT
        }
        view.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        view.isFocusable = false
        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            WebViewCompat.addDocumentStartJavaScript(view, PROMISE_COMPAT, setOf("https://github.com"))
        }
        view.loadUrl(url)
    }

    fun close(view: WebView) {
        if (web === view) {
            web = null
            view.stopLoading()
            view.webViewClient = WebViewClient()
        }
        view.destroy()
    }
}

/** Keep the official page mounted for dynamic content, outside the native scroll/focus order. */
@Composable
internal fun GitHubPageView(page: GitHubPage) {
    AndroidView(
        factory = { context ->
            try {
                WebView(context).also(page::open)
            } catch (_: RuntimeException) {
                // Some devices ship without an active WebView provider.
                page.failure = PageFailure.Unavailable
                View(context)
            }
        },
        modifier = Modifier.alpha(0f).layout { measurable, constraints ->
            // A one-pixel viewport causes the page to discard nearly every log line.
            val height = 480.dp.roundToPx()
            val child = measurable.measure(constraints.copy(minHeight = height, maxHeight = height))
            layout(child.width, 0) { child.place(0, 0) }
        },
        onRelease = { view -> if (view is WebView) page.close(view) },
    )
}
