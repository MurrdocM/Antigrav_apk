package com.antigravity.remote.webview

import android.annotation.SuppressLint
import android.app.DownloadManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.URLUtil
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.widget.Toast
import androidx.webkit.ServiceWorkerControllerCompat
import androidx.webkit.UserAgentMetadata
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewFeature
import com.antigravity.remote.R
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.Executors

object WebViewConfigurator {

    private const val DOWNLOAD_BRIDGE_NAME = "AntigravityBlobDownloader"
    private const val DOWNLOAD_NAME_TTL_MS = 10_000L
    private val mainHandler = Handler(Looper.getMainLooper())
    private val downloadExecutor = Executors.newSingleThreadExecutor()

    private val DOWNLOAD_HOOK_JS = """
        (function() {
            if (window.__antigravityDownloadHookInstalled) return;
            window.__antigravityDownloadHookInstalled = true;
            document.addEventListener('click', function(event) {
                var target = event.target;
                if (!target || !target.closest) return;
                var link = target.closest('a[download]');
                if (!link) return;
                var name = link.getAttribute('download');
                if (name && window.$DOWNLOAD_BRIDGE_NAME && window.$DOWNLOAD_BRIDGE_NAME.rememberDownloadName) {
                    window.$DOWNLOAD_BRIDGE_NAME.rememberDownloadName(name);
                }
            }, true);
        })();
    """.trimIndent()

    @SuppressLint("SetJavaScriptEnabled")
    fun configure(webView: WebView, isDesktopMode: Boolean) {
        webView.layoutParams = ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        )

        val cookieManager = CookieManager.getInstance()
        cookieManager.setAcceptCookie(true)
        cookieManager.setAcceptThirdPartyCookies(webView, true)

        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            javaScriptCanOpenWindowsAutomatically = true
            setSupportMultipleWindows(true)
            allowFileAccess = true
            allowContentAccess = true
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            mediaPlaybackRequiresUserGesture = false
            cacheMode = WebSettings.LOAD_DEFAULT
            setSupportZoom(true)
            builtInZoomControls = true
            displayZoomControls = false
        }

        enableModernWebViewFeatures(webView)
        applyDesktopMode(webView, isDesktopMode)

        val downloader = BlobDownloader(webView.context.applicationContext)
        webView.addJavascriptInterface(downloader, DOWNLOAD_BRIDGE_NAME)
        setupDownloadListener(webView, downloader)
    }

    private fun enableModernWebViewFeatures(webView: WebView) {
        runCatching {
            if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_AUTHENTICATION)) {
                WebSettingsCompat.setWebAuthenticationSupport(
                    webView.settings,
                    WebSettingsCompat.WEB_AUTHENTICATION_SUPPORT_FOR_APP
                )
            }
        }
        runCatching {
            if (WebViewFeature.isFeatureSupported(WebViewFeature.BACK_FORWARD_CACHE)) {
                WebSettingsCompat.setBackForwardCacheEnabled(webView.settings, true)
            }
        }
        runCatching {
            if (WebViewFeature.isFeatureSupported(WebViewFeature.SERVICE_WORKER_BASIC_USAGE)) {
                ServiceWorkerControllerCompat.getInstance().serviceWorkerWebSettings.apply {
                    allowContentAccess = true
                    allowFileAccess = true
                    cacheMode = WebSettings.LOAD_DEFAULT
                }
            }
        }
    }

    fun applyDesktopMode(webView: WebView, isDesktop: Boolean) {
        val currentTag = webView.getTag(R.id.tag_desktop_mode) as? Boolean
        if (currentTag == isDesktop) return

        val defaultUa = WebSettings.getDefaultUserAgent(webView.context)
        val chromeVersion = UserAgentHelper.extractChromeVersion(defaultUa)
        val chromeMajor = UserAgentHelper.extractChromeMajor(chromeVersion)

        webView.settings.apply {
            userAgentString = if (isDesktop) {
                UserAgentHelper.buildDesktopUserAgent(defaultUa)
            } else {
                UserAgentHelper.buildMobileUserAgent(defaultUa)
            }
            useWideViewPort = true
            loadWithOverviewMode = isDesktop
            textZoom = 100
        }

        applyClientHints(webView, isDesktop, chromeMajor, chromeVersion)
        webView.setTag(R.id.tag_desktop_mode, isDesktop)
    }

    private fun applyClientHints(
        webView: WebView,
        isDesktop: Boolean,
        chromeMajor: String,
        chromeVersion: String
    ) {
        runCatching {
            if (!WebViewFeature.isFeatureSupported(WebViewFeature.USER_AGENT_METADATA)) return
            val brands = listOf(
                UserAgentMetadata.BrandVersion.Builder()
                    .setBrand("Not_A Brand")
                    .setMajorVersion("24")
                    .setFullVersion("24.0.0.0")
                    .build(),
                UserAgentMetadata.BrandVersion.Builder()
                    .setBrand("Chromium")
                    .setMajorVersion(chromeMajor)
                    .setFullVersion(chromeVersion)
                    .build(),
                UserAgentMetadata.BrandVersion.Builder()
                    .setBrand("Google Chrome")
                    .setMajorVersion(chromeMajor)
                    .setFullVersion(chromeVersion)
                    .build()
            )
            val platformVersion = if (isDesktop) {
                "6.12.0"
            } else {
                Build.VERSION.RELEASE.orEmpty().ifEmpty { "15.0.0" }
            }
            val metadata = UserAgentMetadata.Builder()
                .setBrandVersionList(brands)
                .setFullVersion(chromeVersion)
                .setPlatform(if (isDesktop) "Linux" else "Android")
                .setPlatformVersion(platformVersion)
                .setArchitecture(if (isDesktop) "x86" else "arm")
                .setBitness(64)
                .setModel(if (isDesktop) "" else Build.MODEL.orEmpty())
                .setMobile(!isDesktop)
                .setWow64(false)
                .setFormFactors(
                    listOf(
                        if (isDesktop) {
                            UserAgentMetadata.FORM_FACTOR_DESKTOP
                        } else {
                            UserAgentMetadata.FORM_FACTOR_MOBILE
                        }
                    )
                )
                .build()
            WebSettingsCompat.setUserAgentMetadata(webView.settings, metadata)
        }
    }

    fun injectDownloadHelperJs(webView: WebView?) {
        webView?.evaluateJavascript(DOWNLOAD_HOOK_JS, null)
    }

    private fun setupDownloadListener(webView: WebView, downloader: BlobDownloader) {
        val appContext = webView.context.applicationContext
        webView.setDownloadListener { url, userAgent, contentDisposition, mimeType, _ ->
            if (url.isNullOrBlank()) return@setDownloadListener

            val rememberedName = downloader.consumeRememberedDownloadName()
            val guessedFallback = URLUtil.guessFileName(url, contentDisposition, mimeType)

            if (url.startsWith("data:", ignoreCase = true)) {
                val targetName = rememberedName ?: guessedFallback
                downloadExecutor.execute {
                    val decoded = DownloadHelper.decodeDataUrl(url)
                    if (decoded == null) {
                        showToast("Помилка декодування файлу", appContext)
                        return@execute
                    }
                    val effectiveMime = mimeType?.takeIf { it.isNotBlank() } ?: decoded.mimeType
                    val finalName = DownloadHelper.sanitizeFileName(
                        rawName = targetName,
                        fallbackUrl = null,
                        contentDisposition = contentDisposition,
                        mimeType = effectiveMime
                    )
                    saveAndNotify(appContext, decoded.bytes, finalName, effectiveMime)
                }
                return@setDownloadListener
            }

            if (url.startsWith("blob:", ignoreCase = true)) {
                val quotedUrl = JSONObject.quote(url)
                val quotedName = JSONObject.quote(rememberedName ?: guessedFallback)
                val quotedMime = JSONObject.quote(mimeType.orEmpty())
                val js = """
                    (function() {
                        try {
                            var xhr = new XMLHttpRequest();
                            xhr.open('GET', $quotedUrl, true);
                            xhr.responseType = 'blob';
                            xhr.onload = function() {
                                if (xhr.status === 200 || xhr.status === 0) {
                                    var blob = xhr.response;
                                    var reader = new FileReader();
                                    reader.onloadend = function() {
                                        window.$DOWNLOAD_BRIDGE_NAME.saveBase64(
                                            String(reader.result || ''),
                                            $quotedName,
                                            (blob && blob.type) ? blob.type : $quotedMime
                                        );
                                    };
                                    reader.onerror = function() {
                                        window.$DOWNLOAD_BRIDGE_NAME.onDownloadError('FileReader failed');
                                    };
                                    reader.readAsDataURL(blob);
                                } else {
                                    window.$DOWNLOAD_BRIDGE_NAME.onDownloadError('HTTP ' + xhr.status);
                                }
                            };
                            xhr.onerror = function() {
                                window.$DOWNLOAD_BRIDGE_NAME.onDownloadError('XHR failed');
                            };
                            xhr.send();
                        } catch (e) {
                            window.$DOWNLOAD_BRIDGE_NAME.onDownloadError(String(e));
                        }
                    })();
                """.trimIndent()
                webView.evaluateJavascript(js, null)
                return@setDownloadListener
            }

            val fileName = DownloadHelper.sanitizeFileName(
                rawName = rememberedName,
                fallbackUrl = url,
                contentDisposition = contentDisposition,
                mimeType = mimeType
            )
            try {
                val cookies = CookieManager.getInstance().getCookie(url)
                val request = DownloadManager.Request(Uri.parse(url)).apply {
                    if (!mimeType.isNullOrBlank()) setMimeType(mimeType)
                    if (!cookies.isNullOrEmpty()) addRequestHeader("cookie", cookies)
                    if (!userAgent.isNullOrEmpty()) addRequestHeader("User-Agent", userAgent)
                    setTitle(fileName)
                    setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                    setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, fileName)
                }
                val dm = appContext.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
                dm.enqueue(request)
                showToast("Завантаження: $fileName", appContext)
            } catch (e: Exception) {
                try {
                    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    appContext.startActivity(intent)
                } catch (_: Exception) {
                    showToast("Помилка завантаження: ${e.localizedMessage}", appContext)
                }
            }
        }
    }

    fun clearSessionAndCache(webView: WebView?) {
        CookieManager.getInstance().removeAllCookies(null)
        CookieManager.getInstance().flush()
        WebStorage.getInstance().deleteAllData()
        webView?.clearCache(true)
        webView?.clearHistory()
        webView?.clearFormData()
    }

    private fun saveAndNotify(
        context: Context,
        bytes: ByteArray,
        fileName: String,
        mimeType: String
    ) {
        try {
            val savedName = saveBytesToDownloads(context, bytes, fileName, mimeType)
            showToast("Збережено в Downloads: $savedName", context)
        } catch (e: Exception) {
            showToast("Помилка збереження файлу: ${e.localizedMessage ?: "невідома"}", context)
        }
    }

    private fun saveBytesToDownloads(
        context: Context,
        bytes: ByteArray,
        fileName: String,
        mimeType: String
    ): String {
        val safeMime = mimeType.substringBefore(';').trim().ifEmpty { "application/octet-stream" }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                put(MediaStore.Downloads.MIME_TYPE, safeMime)
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: throw IllegalStateException("Не вдалося створити запис у Downloads")
            try {
                resolver.openOutputStream(uri)?.use { stream ->
                    stream.write(bytes)
                } ?: throw IllegalStateException("Не вдалося відкрити потік запису")
                val doneValues = ContentValues().apply {
                    put(MediaStore.Downloads.IS_PENDING, 0)
                }
                resolver.update(uri, doneValues, null, null)
                val actualName = resolver.query(
                    uri,
                    arrayOf(MediaStore.Downloads.DISPLAY_NAME),
                    null,
                    null,
                    null
                )?.use { cursor ->
                    if (cursor.moveToFirst()) cursor.getString(0) else null
                }
                return actualName ?: fileName
            } catch (e: Exception) {
                resolver.delete(uri, null, null)
                throw e
            }
        } else {
            @Suppress("DEPRECATION")
            val downloadsDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
            if (!downloadsDir.exists()) {
                downloadsDir.mkdirs()
            }
            val targetFile = deduplicateFile(downloadsDir, fileName)
            FileOutputStream(targetFile).use { it.write(bytes) }
            return targetFile.name
        }
    }

    private fun deduplicateFile(dir: File, fileName: String): File {
        var candidate = File(dir, fileName)
        if (!candidate.exists()) return candidate
        val dotIndex = fileName.lastIndexOf('.')
        val base = if (dotIndex > 0) fileName.substring(0, dotIndex) else fileName
        val ext = if (dotIndex > 0) fileName.substring(dotIndex) else ""
        var counter = 1
        while (candidate.exists()) {
            candidate = File(dir, "$base ($counter)$ext")
            counter++
        }
        return candidate
    }

    private fun showToast(message: String, context: Context) {
        mainHandler.post {
            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
        }
    }

    class BlobDownloader(private val context: Context) {
        @Volatile
        private var lastClickedDownloadName: String? = null

        @Volatile
        private var lastClickedAtMs: Long = 0L

        @JavascriptInterface
        fun rememberDownloadName(name: String) {
            if (name.isNotBlank()) {
                lastClickedDownloadName = name.trim()
                lastClickedAtMs = System.currentTimeMillis()
            }
        }

        fun consumeRememberedDownloadName(): String? {
            val name = lastClickedDownloadName ?: return null
            val ageMs = System.currentTimeMillis() - lastClickedAtMs
            lastClickedDownloadName = null
            lastClickedAtMs = 0L
            return if (ageMs in 0..DOWNLOAD_NAME_TTL_MS) name else null
        }

        @JavascriptInterface
        fun saveBase64(dataUrl: String, suggestedName: String, mimeTypeHint: String) {
            val remembered = consumeRememberedDownloadName()
            downloadExecutor.execute {
                val decoded = DownloadHelper.decodeDataUrl(dataUrl)
                if (decoded == null) {
                    showToast("Помилка збереження файлу", context)
                    return@execute
                }
                val effectiveMime = mimeTypeHint.ifBlank { decoded.mimeType }
                val finalName = DownloadHelper.sanitizeFileName(
                    rawName = remembered ?: suggestedName,
                    fallbackUrl = null,
                    contentDisposition = null,
                    mimeType = effectiveMime
                )
                saveAndNotify(context, decoded.bytes, finalName, effectiveMime)
            }
        }

        @JavascriptInterface
        fun onDownloadError(errorMsg: String) {
            showToast("Помилка завантаження: $errorMsg", context)
        }
    }
}
