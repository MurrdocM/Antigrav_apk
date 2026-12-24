package com.antigravity.remote.webview

import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Bitmap
import android.text.TextUtils
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import com.antigravity.remote.data.PreferencesManager
import org.json.JSONObject

class AntigravityWebViewClient(
    private val onNavigationStateChanged: (
        canGoBack: Boolean,
        canGoForward: Boolean,
        currentUrl: String?,
        title: String?
    ) -> Unit,
    private val onRendererCrashed: (lastUrl: String?) -> Unit = {}
) : WebViewClient() {

    override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
        super.onPageStarted(view, url, favicon)
        view?.let { onNavigationStateChanged(it.canGoBack(), it.canGoForward(), url ?: it.url, it.title) }
    }

    override fun onPageFinished(view: WebView?, url: String?) {
        super.onPageFinished(view, url)
        CookieManager.getInstance().flush()
        WebViewConfigurator.injectDownloadHelperJs(view)
        view?.let { onNavigationStateChanged(it.canGoBack(), it.canGoForward(), url ?: it.url, it.title) }
    }

    override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
        super.doUpdateVisitedHistory(view, url, isReload)
        view?.let { onNavigationStateChanged(it.canGoBack(), it.canGoForward(), url ?: it.url, it.title) }
    }

    override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
        val uri = request?.url ?: return false
        val scheme = uri.scheme?.lowercase() ?: return false

        if (scheme == "http" || scheme == "https") {
            return false
        }

        val context = view?.context ?: return true
        if (scheme == "intent") {
            try {
                val intent = Intent.parseUri(uri.toString(), Intent.URI_INTENT_SCHEME).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    component = null
                    selector = null
                }
                try {
                    context.startActivity(intent)
                } catch (_: ActivityNotFoundException) {
                    val fallbackUrl = intent.getStringExtra("browser_fallback_url")
                    if (!fallbackUrl.isNullOrEmpty()) {
                        view.loadUrl(fallbackUrl)
                    }
                } catch (_: SecurityException) {
                    val fallbackUrl = intent.getStringExtra("browser_fallback_url")
                    if (!fallbackUrl.isNullOrEmpty()) {
                        view.loadUrl(fallbackUrl)
                    }
                }
            } catch (_: Exception) {
            }
            return true
        }

        try {
            val intent = Intent(Intent.ACTION_VIEW, uri).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        } catch (_: Exception) {
        }
        return true
    }

    override fun onRenderProcessGone(view: WebView?, detail: RenderProcessGoneDetail?): Boolean {
        val lastUrl = view?.url
        (view?.parent as? ViewGroup)?.removeView(view)
        runCatching { view?.destroy() }
        onRendererCrashed(lastUrl)
        return true
    }

    override fun onReceivedError(
        view: WebView?,
        request: WebResourceRequest?,
        error: WebResourceError?
    ) {
        super.onReceivedError(view, request, error)
        if (request?.isForMainFrame != true) return
        if (error?.errorCode == ERROR_UNSUPPORTED_SCHEME) return

        val failingUrl = request.url?.toString().orEmpty()
        val errorDesc = error?.description?.toString().orEmpty()
        val escapedUrl = TextUtils.htmlEncode(failingUrl)
        val escapedDesc = TextUtils.htmlEncode(errorDesc)
        val jsRetryUrl = JSONObject.quote(failingUrl)
        val jsHomeUrl = JSONObject.quote(PreferencesManager.DEFAULT_URL)

        val html = """
            <html>
            <head>
                <meta name="viewport" content="width=device-width, initial-scale=1.0">
                <style>
                    body { background:#0D0E12; color:#E2E2E9; font-family:sans-serif; display:flex; flex-direction:column; align-items:center; justify-content:center; height:90vh; text-align:center; padding:20px; margin:0; }
                    h2 { color:#7C4DFF; margin-bottom:8px; }
                    p { color:#90929C; font-size:14px; word-break:break-all; max-width:340px; }
                    .actions { display:flex; gap:12px; margin-top:20px; flex-wrap:wrap; justify-content:center; }
                    button { padding:12px 22px; background:#7C4DFF; color:#FFF; border:none; border-radius:8px; font-size:15px; font-weight:bold; }
                    button.secondary { background:#16181F; color:#E2E2E9; border:1px solid #90929C55; }
                </style>
            </head>
            <body>
                <h2>Немає з'єднання</h2>
                <p>$escapedDesc</p>
                <p>$escapedUrl</p>
                <div class="actions">
                    <button onclick='location.replace($jsRetryUrl)'>Повторити</button>
                    <button class="secondary" onclick='location.replace($jsHomeUrl)'>На головну</button>
                </div>
            </body>
            </html>
        """.trimIndent()
        view?.loadDataWithBaseURL(failingUrl, html, "text/html", "UTF-8", failingUrl)
    }
}
