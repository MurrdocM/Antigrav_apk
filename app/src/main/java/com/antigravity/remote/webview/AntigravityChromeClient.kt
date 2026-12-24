package com.antigravity.remote.webview

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.os.Message
import android.view.View
import android.webkit.JsPromptResult
import android.webkit.JsResult
import android.webkit.PermissionRequest
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebView
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

data class PopupWindowState(
    val id: Long,
    val webView: WebView,
    val title: String = "",
    val url: String = "",
    val progress: Int = 0,
    val canGoBack: Boolean = false
)

sealed class JsDialogRequest(
    open val message: String,
    protected val result: JsResult
) {
    protected val handled = AtomicBoolean(false)

    fun confirm() {
        if (handled.compareAndSet(false, true)) {
            result.confirm()
        }
    }

    fun cancel() {
        if (handled.compareAndSet(false, true)) {
            result.cancel()
        }
    }

    class Alert(message: String, result: JsResult) : JsDialogRequest(message, result)
    class Confirm(message: String, result: JsResult) : JsDialogRequest(message, result)
    class BeforeUnload(message: String, result: JsResult) : JsDialogRequest(message, result)
    class Prompt(
        message: String,
        val defaultValue: String,
        private val promptResult: JsPromptResult
    ) : JsDialogRequest(message, promptResult) {
        fun confirmWithText(value: String) {
            if (handled.compareAndSet(false, true)) {
                promptResult.confirm(value)
            }
        }
    }
}

class AntigravityChromeClient(
    private val onProgressChangedCallback: (Int) -> Unit,
    private val onTitleChangedCallback: (String) -> Unit = {},
    private val onRequestWebPermission: (PermissionRequest) -> Unit,
    private val onLaunchFileChooser: (Intent, Boolean, ValueCallback<Array<Uri>>) -> Unit,
    private val onOpenPopupWindow: (PopupWindowState) -> Unit,
    private val onUpdatePopupWindow: (Long, (PopupWindowState) -> PopupWindowState) -> Unit,
    private val onClosePopupWindow: (Long?) -> Unit,
    private val onShowCustomViewCallback: (View, CustomViewCallback) -> Unit,
    private val onHideCustomViewCallback: () -> Unit,
    private val onShowJsDialog: (JsDialogRequest) -> Unit,
    private val popupId: Long? = null
) : WebChromeClient() {

    companion object {
        private val nextPopupId = AtomicLong(1L)
    }

    override fun onProgressChanged(view: WebView?, newProgress: Int) {
        super.onProgressChanged(view, newProgress)
        onProgressChangedCallback(newProgress)
    }

    override fun onReceivedTitle(view: WebView?, title: String?) {
        super.onReceivedTitle(view, title)
        if (!title.isNullOrBlank()) {
            onTitleChangedCallback(title)
        }
    }

    override fun onPermissionRequest(request: PermissionRequest?) {
        if (request != null) {
            onRequestWebPermission(request)
        }
    }

    override fun onShowFileChooser(
        webView: WebView?,
        filePathCallback: ValueCallback<Array<Uri>>?,
        fileChooserParams: FileChooserParams?
    ): Boolean {
        if (filePathCallback == null) return false

        val acceptTypes = fileChooserParams?.acceptTypes
        val (primaryMime, extraMimes) = FileChooserHelper.resolveMimeTypes(acceptTypes)
        val allowImages = FileChooserHelper.acceptsImages(acceptTypes)
        val allowMultiple = fileChooserParams?.mode == FileChooserParams.MODE_OPEN_MULTIPLE

        val intent = Intent(Intent.ACTION_GET_CONTENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = primaryMime
            if (!extraMimes.isNullOrEmpty()) {
                putExtra(Intent.EXTRA_MIME_TYPES, extraMimes)
            }
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, allowMultiple)
        }

        onLaunchFileChooser(intent, allowImages, filePathCallback)
        return true
    }

    override fun onShowCustomView(view: View?, callback: CustomViewCallback?) {
        if (view != null && callback != null) {
            onShowCustomViewCallback(view, callback)
        } else {
            super.onShowCustomView(view, callback)
        }
    }

    override fun onHideCustomView() {
        super.onHideCustomView()
        onHideCustomViewCallback()
    }

    override fun onJsAlert(
        view: WebView?,
        url: String?,
        message: String?,
        result: JsResult?
    ): Boolean {
        if (result == null) return false
        onShowJsDialog(JsDialogRequest.Alert(message.orEmpty(), result))
        return true
    }

    override fun onJsConfirm(
        view: WebView?,
        url: String?,
        message: String?,
        result: JsResult?
    ): Boolean {
        if (result == null) return false
        onShowJsDialog(JsDialogRequest.Confirm(message.orEmpty(), result))
        return true
    }

    override fun onJsPrompt(
        view: WebView?,
        url: String?,
        message: String?,
        defaultValue: String?,
        result: JsPromptResult?
    ): Boolean {
        if (result == null) return false
        onShowJsDialog(
            JsDialogRequest.Prompt(
                message = message.orEmpty(),
                defaultValue = defaultValue.orEmpty(),
                promptResult = result
            )
        )
        return true
    }

    override fun onJsBeforeUnload(
        view: WebView?,
        url: String?,
        message: String?,
        result: JsResult?
    ): Boolean {
        if (result == null) return false
        onShowJsDialog(JsDialogRequest.BeforeUnload(message.orEmpty(), result))
        return true
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreateWindow(
        view: WebView?,
        isDialog: Boolean,
        isUserGesture: Boolean,
        resultMsg: Message?
    ): Boolean {
        val context = view?.context ?: return false
        val transport = resultMsg?.obj as? WebView.WebViewTransport ?: return false

        val childId = nextPopupId.getAndIncrement()
        val popupWebView = WebView(context)
        WebViewConfigurator.configure(popupWebView, isDesktopMode = false)

        popupWebView.webViewClient = AntigravityWebViewClient(
            onNavigationStateChanged = { canGoBack, _, currentUrl, title ->
                onUpdatePopupWindow(childId) { state ->
                    state.copy(
                        canGoBack = canGoBack,
                        url = currentUrl ?: state.url,
                        title = if (!title.isNullOrBlank()) title else state.title
                    )
                }
            },
            onRendererCrashed = {
                onClosePopupWindow(childId)
            }
        )

        popupWebView.webChromeClient = AntigravityChromeClient(
            onProgressChangedCallback = { progress ->
                onUpdatePopupWindow(childId) { it.copy(progress = progress) }
            },
            onTitleChangedCallback = { title ->
                onUpdatePopupWindow(childId) { it.copy(title = title) }
            },
            onRequestWebPermission = onRequestWebPermission,
            onLaunchFileChooser = onLaunchFileChooser,
            onOpenPopupWindow = onOpenPopupWindow,
            onUpdatePopupWindow = onUpdatePopupWindow,
            onClosePopupWindow = onClosePopupWindow,
            onShowCustomViewCallback = onShowCustomViewCallback,
            onHideCustomViewCallback = onHideCustomViewCallback,
            onShowJsDialog = onShowJsDialog,
            popupId = childId
        )

        onOpenPopupWindow(PopupWindowState(id = childId, webView = popupWebView))

        transport.webView = popupWebView
        resultMsg.sendToTarget()
        return true
    }

    override fun onCloseWindow(window: WebView?) {
        super.onCloseWindow(window)
        onClosePopupWindow(popupId)
    }
}
