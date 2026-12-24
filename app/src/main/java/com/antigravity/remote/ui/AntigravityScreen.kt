package com.antigravity.remote.ui

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.view.View
import android.view.ViewGroup
import android.webkit.PermissionRequest
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.antigravity.remote.data.PreferencesManager
import com.antigravity.remote.ui.theme.BgDark
import com.antigravity.remote.ui.theme.PrimaryAccent
import com.antigravity.remote.ui.theme.SurfaceDark
import com.antigravity.remote.ui.theme.TextPrimary
import com.antigravity.remote.ui.theme.TextSecondary
import com.antigravity.remote.webview.AntigravityChromeClient
import com.antigravity.remote.webview.AntigravityWebViewClient
import com.antigravity.remote.webview.JsDialogRequest
import com.antigravity.remote.webview.PopupWindowState
import com.antigravity.remote.webview.WebViewConfigurator
import kotlinx.coroutines.launch

private val OpenInBrowserIcon: ImageVector by lazy {
    ImageVector.Builder(
        name = "OpenInBrowser",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f
    ).apply {
        path(
            stroke = SolidColor(Color.White),
            strokeLineWidth = 2f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round
        ) {
            moveTo(14f, 4f)
            lineTo(20f, 4f)
            lineTo(20f, 10f)
            moveTo(10f, 14f)
            lineTo(20f, 4f)
            moveTo(18f, 13f)
            lineTo(18f, 19f)
            lineTo(5f, 19f)
            lineTo(5f, 6f)
            lineTo(11f, 6f)
        }
    }.build()
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AntigravityScreen(
    preferencesManager: PreferencesManager,
    pendingDeepLink: String?,
    onConsumeDeepLink: () -> Unit,
    onRequestWebPermission: (PermissionRequest) -> Unit,
    onLaunchFilePicker: (Intent, Boolean, ValueCallback<Array<Uri>>) -> Unit,
    onExitApp: () -> Unit
) {
    val context = LocalContext.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()

    val prefs by preferencesManager.appPreferences.collectAsState(initial = null)
    val currentPrefs = prefs
    if (currentPrefs == null) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(BgDark)
        )
        return
    }

    SideEffect {
        view.keepScreenOn = currentPrefs.keepScreenOn
    }

    var webViewInstance by remember { mutableStateOf<WebView?>(null) }
    var webViewGeneration by remember { mutableIntStateOf(0) }
    var recoveryUrl by remember { mutableStateOf<String?>(null) }
    var popupStack by remember { mutableStateOf<List<PopupWindowState>>(emptyList()) }
    var customView by remember { mutableStateOf<View?>(null) }
    var customViewCallback by remember { mutableStateOf<WebChromeClient.CustomViewCallback?>(null) }
    var jsDialogRequest by remember { mutableStateOf<JsDialogRequest?>(null) }

    var loadProgress by remember { mutableIntStateOf(100) }
    var canGoBack by remember { mutableStateOf(false) }
    var canGoForward by remember { mutableStateOf(false) }
    var currentWebUrl by remember { mutableStateOf<String?>(null) }
    var showSettingsDialog by remember { mutableStateOf(false) }
    var lastBackPressTime by remember { mutableLongStateOf(0L) }

    val isKeyboardVisible = WindowInsets.isImeVisible

    fun closePopup(targetId: Long? = null) {
        val toClose = if (targetId != null) {
            popupStack.firstOrNull { it.id == targetId }
        } else {
            popupStack.lastOrNull()
        } ?: return

        popupStack = popupStack.filterNot { it.id == toClose.id }
        (toClose.webView.parent as? ViewGroup)?.removeView(toClose.webView)
        runCatching { toClose.webView.destroy() }
    }

    fun exitFullscreen() {
        customViewCallback?.onCustomViewHidden()
        customView = null
        customViewCallback = null
    }

    LaunchedEffect(pendingDeepLink, webViewInstance) {
        val url = pendingDeepLink ?: return@LaunchedEffect
        val wv = webViewInstance ?: return@LaunchedEffect
        wv.loadUrl(url)
        currentWebUrl = url
        onConsumeDeepLink()
    }

    DisposableEffect(customView != null) {
        val window = (context as? Activity)?.window
        if (window != null) {
            val controller = WindowCompat.getInsetsController(window, view)
            if (customView != null) {
                controller.systemBarsBehavior =
                    WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                controller.hide(WindowInsetsCompat.Type.systemBars())
            } else {
                controller.show(WindowInsetsCompat.Type.systemBars())
            }
        }
        onDispose {
            if (customView != null && window != null) {
                WindowCompat.getInsetsController(window, view)
                    .show(WindowInsetsCompat.Type.systemBars())
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            popupStack.forEach { state ->
                (state.webView.parent as? ViewGroup)?.removeView(state.webView)
                runCatching { state.webView.destroy() }
            }
            popupStack = emptyList()
            webViewInstance?.let { wv ->
                (wv.parent as? ViewGroup)?.removeView(wv)
                runCatching { wv.destroy() }
            }
            webViewInstance = null
        }
    }

    val activePopup = popupStack.lastOrNull()

    BackHandler(enabled = true) {
        when {
            customView != null -> exitFullscreen()
            activePopup != null -> {
                if (activePopup.webView.canGoBack()) {
                    activePopup.webView.goBack()
                } else {
                    closePopup(activePopup.id)
                }
            }
            webViewInstance?.canGoBack() == true -> {
                webViewInstance?.goBack()
            }
            else -> {
                val now = System.currentTimeMillis()
                if (now - lastBackPressTime < 2000L) {
                    onExitApp()
                } else {
                    lastBackPressTime = now
                    Toast.makeText(context, "Натисніть ще раз для виходу", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    Box(modifier = Modifier.fillMaxSize().background(BgDark)) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(BgDark)
                .statusBarsPadding()
                .imePadding()
        ) {
            if (activePopup == null && loadProgress in 1..99) {
                LinearProgressIndicator(
                    progress = { loadProgress / 100f },
                    modifier = Modifier.fillMaxWidth(),
                    color = PrimaryAccent,
                    trackColor = SurfaceDark
                )
            }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
                key(webViewGeneration) {
                    AndroidView(
                        modifier = Modifier.fillMaxSize(),
                        factory = { ctx ->
                            val startUrl = pendingDeepLink ?: recoveryUrl ?: currentPrefs.currentUrl
                            WebView(ctx).apply {
                                WebViewConfigurator.configure(this, currentPrefs.isDesktopMode)
                                webViewClient = AntigravityWebViewClient(
                                    onNavigationStateChanged = { back, forward, url, _ ->
                                        canGoBack = back
                                        canGoForward = forward
                                        if (!url.isNullOrBlank()) {
                                            currentWebUrl = url
                                        }
                                    },
                                    onRendererCrashed = { lastUrl ->
                                        recoveryUrl = lastUrl ?: currentPrefs.currentUrl
                                        webViewInstance = null
                                        popupStack.forEach { state ->
                                            (state.webView.parent as? ViewGroup)?.removeView(state.webView)
                                            runCatching { state.webView.destroy() }
                                        }
                                        popupStack = emptyList()
                                        Toast.makeText(
                                            ctx,
                                            "Відновлення сесії Antigravity…",
                                            Toast.LENGTH_SHORT
                                        ).show()
                                        webViewGeneration++
                                    }
                                )
                                webChromeClient = AntigravityChromeClient(
                                    onProgressChangedCallback = { progress -> loadProgress = progress },
                                    onRequestWebPermission = onRequestWebPermission,
                                    onLaunchFileChooser = onLaunchFilePicker,
                                    onOpenPopupWindow = { state ->
                                        popupStack = popupStack + state
                                    },
                                    onUpdatePopupWindow = { id, updater ->
                                        popupStack = popupStack.map { existing ->
                                            if (existing.id == id) updater(existing) else existing
                                        }
                                    },
                                    onClosePopupWindow = { targetId ->
                                        closePopup(targetId)
                                    },
                                    onShowCustomViewCallback = { fullscreenView, callback ->
                                        customViewCallback?.onCustomViewHidden()
                                        customView = fullscreenView
                                        customViewCallback = callback
                                    },
                                    onHideCustomViewCallback = {
                                        customView = null
                                        customViewCallback = null
                                    },
                                    onShowJsDialog = { dialog ->
                                        jsDialogRequest?.cancel()
                                        jsDialogRequest = dialog
                                    }
                                )
                                loadUrl(startUrl)
                                currentWebUrl = startUrl
                                recoveryUrl = null
                                if (pendingDeepLink != null) {
                                    onConsumeDeepLink()
                                }
                                webViewInstance = this
                            }
                        },
                        update = { wv ->
                            WebViewConfigurator.applyDesktopMode(wv, currentPrefs.isDesktopMode)
                        }
                    )
                }

                activePopup?.let { popup ->
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(BgDark)
                            .navigationBarsPadding()
                    ) {
                        Surface(
                            color = SurfaceDark,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 4.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                if (popup.canGoBack) {
                                    IconButton(onClick = { popup.webView.goBack() }) {
                                        Icon(
                                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                            contentDescription = "Back",
                                            tint = TextPrimary
                                        )
                                    }
                                }

                                Column(
                                    modifier = Modifier
                                        .weight(1f)
                                        .padding(horizontal = 8.dp)
                                ) {
                                    Text(
                                        text = popup.title.ifBlank { "Авторизація" },
                                        color = TextPrimary,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    val hostSubtitle = runCatching {
                                        Uri.parse(popup.url).host.orEmpty().ifBlank { popup.url }
                                    }.getOrDefault(popup.url)
                                    if (hostSubtitle.isNotBlank()) {
                                        Text(
                                            text = hostSubtitle,
                                            color = TextSecondary,
                                            fontSize = 11.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }

                                IconButton(onClick = { popup.webView.reload() }) {
                                    Icon(
                                        imageVector = Icons.Default.Refresh,
                                        contentDescription = "Reload",
                                        tint = TextPrimary
                                    )
                                }

                                if (popup.url.startsWith("http://") || popup.url.startsWith("https://")) {
                                    IconButton(
                                        onClick = {
                                            runCatching {
                                                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(popup.url))
                                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                                context.startActivity(intent)
                                            }
                                        }
                                    ) {
                                        Icon(
                                            imageVector = OpenInBrowserIcon,
                                            contentDescription = "Open in browser",
                                            tint = TextPrimary,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                }

                                IconButton(onClick = { closePopup(popup.id) }) {
                                    Icon(
                                        imageVector = Icons.Default.Close,
                                        contentDescription = "Close",
                                        tint = TextPrimary
                                    )
                                }
                            }
                        }

                        if (popup.progress in 1..99) {
                            LinearProgressIndicator(
                                progress = { popup.progress / 100f },
                                modifier = Modifier.fillMaxWidth(),
                                color = PrimaryAccent,
                                trackColor = SurfaceDark
                            )
                        }

                        key(popup.id) {
                            AndroidView(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxWidth(),
                                factory = {
                                    (popup.webView.parent as? ViewGroup)?.removeView(popup.webView)
                                    popup.webView
                                }
                            )
                        }
                    }
                }
            }

            AnimatedVisibility(visible = !isKeyboardVisible && activePopup == null) {
                BottomControlBar(
                    canGoBack = canGoBack,
                    canGoForward = canGoForward,
                    isDesktopMode = currentPrefs.isDesktopMode,
                    onBackClick = { webViewInstance?.goBack() },
                    onForwardClick = { webViewInstance?.goForward() },
                    onHomeClick = {
                        scope.launch {
                            preferencesManager.resetToDefault()
                            webViewInstance?.loadUrl(PreferencesManager.DEFAULT_URL)
                        }
                    },
                    onReloadClick = { webViewInstance?.reload() },
                    onToggleDesktopMode = {
                        scope.launch {
                            val nextMode = !currentPrefs.isDesktopMode
                            preferencesManager.setDesktopMode(nextMode)
                            webViewInstance?.let {
                                WebViewConfigurator.applyDesktopMode(it, nextMode)
                                it.reload()
                            }
                        }
                    },
                    onSettingsClick = { showSettingsDialog = true }
                )
            }
        }

        customView?.let { fullscreenView ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black)
            ) {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = {
                        (fullscreenView.parent as? ViewGroup)?.removeView(fullscreenView)
                        fullscreenView
                    }
                )
            }
        }
    }

    if (showSettingsDialog) {
        UrlSettingsDialog(
            currentUrl = currentWebUrl ?: webViewInstance?.url ?: currentPrefs.currentUrl,
            urlHistory = currentPrefs.urlHistory,
            keepScreenOn = currentPrefs.keepScreenOn,
            onToggleKeepScreenOn = { enabled ->
                scope.launch {
                    preferencesManager.setKeepScreenOn(enabled)
                }
            },
            onDismiss = { showSettingsDialog = false },
            onApplyUrl = { newUrl ->
                showSettingsDialog = false
                scope.launch {
                    preferencesManager.setCurrentUrl(newUrl)
                    webViewInstance?.loadUrl(newUrl)
                }
            },
            onResetDefault = {
                showSettingsDialog = false
                scope.launch {
                    preferencesManager.resetToDefault()
                    webViewInstance?.loadUrl(PreferencesManager.DEFAULT_URL)
                }
            },
            onClearSession = {
                showSettingsDialog = false
                popupStack.forEach { state ->
                    (state.webView.parent as? ViewGroup)?.removeView(state.webView)
                    runCatching { state.webView.destroy() }
                }
                popupStack = emptyList()
                WebViewConfigurator.clearSessionAndCache(webViewInstance)
                Toast.makeText(context, "Кеш та сесію очищено", Toast.LENGTH_SHORT).show()
                webViewInstance?.reload()
            }
        )
    }

    jsDialogRequest?.let { dialog ->
        var promptText by remember(dialog) {
            mutableStateOf((dialog as? JsDialogRequest.Prompt)?.defaultValue.orEmpty())
        }

        DisposableEffect(dialog) {
            onDispose {
                dialog.cancel()
            }
        }

        AlertDialog(
            onDismissRequest = {
                dialog.cancel()
                jsDialogRequest = null
            },
            containerColor = SurfaceDark,
            title = {
                Text(
                    text = when (dialog) {
                        is JsDialogRequest.Alert -> "Повідомлення"
                        is JsDialogRequest.Confirm -> "Підтвердження"
                        is JsDialogRequest.BeforeUnload -> "Покинути сторінку?"
                        is JsDialogRequest.Prompt -> "Введіть значення"
                    },
                    color = TextPrimary,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold
                )
            },
            text = {
                Column {
                    if (dialog.message.isNotBlank()) {
                        Text(
                            text = dialog.message,
                            color = TextPrimary,
                            fontSize = 14.sp
                        )
                    }
                    if (dialog is JsDialogRequest.Prompt) {
                        OutlinedTextField(
                            value = promptText,
                            onValueChange = { promptText = it },
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 12.dp)
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        when (dialog) {
                            is JsDialogRequest.Prompt -> dialog.confirmWithText(promptText)
                            else -> dialog.confirm()
                        }
                        jsDialogRequest = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = PrimaryAccent)
                ) {
                    Text(if (dialog is JsDialogRequest.BeforeUnload) "Покинути" else "OK")
                }
            },
            dismissButton = if (dialog !is JsDialogRequest.Alert) {
                {
                    TextButton(
                        onClick = {
                            dialog.cancel()
                            jsDialogRequest = null
                        }
                    ) {
                        Text("Скасувати", color = TextSecondary)
                    }
                }
            } else {
                null
            }
        )
    }
}
