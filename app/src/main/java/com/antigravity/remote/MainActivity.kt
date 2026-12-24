package com.antigravity.remote

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.webkit.CookieManager
import android.webkit.PermissionRequest
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.antigravity.remote.data.PreferencesManager
import com.antigravity.remote.ui.AntigravityScreen
import com.antigravity.remote.ui.theme.AntigravityTheme
import com.antigravity.remote.webview.UrlHelper
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.File

class MainActivity : ComponentActivity() {

    private lateinit var preferencesManager: PreferencesManager
    private val pendingDeepLink = MutableStateFlow<String?>(null)

    private var fileUploadCallback: ValueCallback<Array<Uri>>? = null
    private var pendingCameraFile: File? = null
    private var pendingCameraUri: Uri? = null
    private var pendingWebPermissionRequest: PermissionRequest? = null

    private val fileChooserLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val callback = fileUploadCallback ?: return@registerForActivityResult
        fileUploadCallback = null

        val cameraFile = pendingCameraFile
        val cameraUri = pendingCameraUri
        pendingCameraFile = null
        pendingCameraUri = null

        val data = result.data
        val clipData = data?.clipData
        val results: Array<Uri>? = when {
            result.resultCode != RESULT_OK -> null
            clipData != null && clipData.itemCount > 0 -> {
                Array(clipData.itemCount) { i -> clipData.getItemAt(i).uri }
            }
            data?.data != null -> arrayOf(data.data!!)
            cameraUri != null && cameraFile != null && cameraFile.exists() && cameraFile.length() > 0L -> {
                arrayOf(cameraUri)
            }
            else -> WebChromeClient.FileChooserParams.parseResult(result.resultCode, data)
        }
        callback.onReceiveValue(results)
    }

    private val webPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        val request = pendingWebPermissionRequest ?: return@registerForActivityResult
        pendingWebPermissionRequest = null
        grantPermittedWebResources(request)
    }

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        preferencesManager = PreferencesManager(applicationContext)
        requestNotificationPermissionIfNeeded()
        handleIncomingIntent(intent)

        setContent {
            val deepLink by pendingDeepLink.collectAsState()
            AntigravityTheme {
                AntigravityScreen(
                    preferencesManager = preferencesManager,
                    pendingDeepLink = deepLink,
                    onConsumeDeepLink = { pendingDeepLink.value = null },
                    onRequestWebPermission = ::handleWebPermissionRequest,
                    onLaunchFilePicker = ::launchFileChooser,
                    onExitApp = { finish() }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent == null) return
        when (intent.action) {
            Intent.ACTION_VIEW -> {
                val url = UrlHelper.extractAntigravityDeepLink(intent.dataString)
                if (!url.isNullOrBlank()) {
                    pendingDeepLink.value = url
                }
            }
            Intent.ACTION_SEND -> {
                if (intent.type?.startsWith("text/") == true) {
                    val text = intent.getStringExtra(Intent.EXTRA_TEXT)
                    val deepLink = UrlHelper.extractAntigravityDeepLink(text)
                    if (!deepLink.isNullOrBlank()) {
                        pendingDeepLink.value = deepLink
                    } else if (!text.isNullOrBlank()) {
                        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        clipboard.setPrimaryClip(ClipData.newPlainText("Antigravity prompt", text))
                        Toast.makeText(
                            this,
                            "Текст скопійовано — вставте у поле чату Antigravity",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            }
        }
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    private fun handleWebPermissionRequest(request: PermissionRequest) {
        runOnUiThread {
            val missingPermissions = mutableListOf<String>()
            val requestedResources = request.resources ?: emptyArray()

            if (PermissionRequest.RESOURCE_AUDIO_CAPTURE in requestedResources &&
                ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED
            ) {
                missingPermissions.add(Manifest.permission.RECORD_AUDIO)
            }

            if (PermissionRequest.RESOURCE_VIDEO_CAPTURE in requestedResources &&
                ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED
            ) {
                missingPermissions.add(Manifest.permission.CAMERA)
            }

            if (missingPermissions.isEmpty()) {
                grantPermittedWebResources(request)
            } else {
                pendingWebPermissionRequest?.deny()
                pendingWebPermissionRequest = request
                webPermissionLauncher.launch(missingPermissions.toTypedArray())
            }
        }
    }

    private fun grantPermittedWebResources(request: PermissionRequest) {
        val grantedResources = request.resources.orEmpty().filter { resource ->
            when (resource) {
                PermissionRequest.RESOURCE_AUDIO_CAPTURE -> {
                    ContextCompat.checkSelfPermission(
                        this,
                        Manifest.permission.RECORD_AUDIO
                    ) == PackageManager.PERMISSION_GRANTED
                }
                PermissionRequest.RESOURCE_VIDEO_CAPTURE -> {
                    ContextCompat.checkSelfPermission(
                        this,
                        Manifest.permission.CAMERA
                    ) == PackageManager.PERMISSION_GRANTED
                }
                PermissionRequest.RESOURCE_MIDI_SYSEX,
                PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID -> true
                else -> false
            }
        }

        if (grantedResources.isNotEmpty()) {
            request.grant(grantedResources.toTypedArray())
        } else {
            request.deny()
        }
    }

    private fun launchFileChooser(
        baseIntent: Intent,
        allowImages: Boolean,
        callback: ValueCallback<Array<Uri>>
    ) {
        fileUploadCallback?.onReceiveValue(null)
        fileUploadCallback = callback
        pendingCameraFile = null
        pendingCameraUri = null

        val chooser = Intent.createChooser(baseIntent, "Оберіть файл")
        val hasCameraPermission = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.CAMERA
        ) == PackageManager.PERMISSION_GRANTED

        if (allowImages && hasCameraPermission) {
            runCatching {
                val capturesDir = File(cacheDir, "camera_captures").apply { mkdirs() }
                val photoFile = File(capturesDir, "photo_${System.currentTimeMillis()}.jpg")
                val photoUri = FileProvider.getUriForFile(
                    this,
                    "$packageName.fileprovider",
                    photoFile
                )
                val cameraIntent = Intent(MediaStore.ACTION_IMAGE_CAPTURE).apply {
                    putExtra(MediaStore.EXTRA_OUTPUT, photoUri)
                    addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                pendingCameraFile = photoFile
                pendingCameraUri = photoUri
                chooser.putExtra(Intent.EXTRA_INITIAL_INTENTS, arrayOf(cameraIntent))
            }
        }

        try {
            fileChooserLauncher.launch(chooser)
        } catch (_: Exception) {
            fileUploadCallback?.onReceiveValue(null)
            fileUploadCallback = null
            pendingCameraFile = null
            pendingCameraUri = null
        }
    }

    override fun onPause() {
        super.onPause()
        CookieManager.getInstance().flush()
    }

    override fun onStop() {
        super.onStop()
        CookieManager.getInstance().flush()
    }

    override fun onDestroy() {
        fileUploadCallback?.onReceiveValue(null)
        fileUploadCallback = null
        pendingWebPermissionRequest?.deny()
        pendingWebPermissionRequest = null
        super.onDestroy()
    }
}
