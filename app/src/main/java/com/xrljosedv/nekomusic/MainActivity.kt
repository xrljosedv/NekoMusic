package com.xrljosedv.nekomusic

import android.Manifest
import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.webkit.WebViewAssetLoader
import com.xrljosedv.nekomusic.bridge.NekoBridge
import com.xrljosedv.nekomusic.data.AuthStorage
import com.xrljosedv.nekomusic.service.MusicPlayerService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream

class MainActivity : AppCompatActivity() {

    private lateinit var webView: WebView
    private lateinit var authStorage: AuthStorage
    private lateinit var mediaDir: File
    private val uiScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    private var playerService: MusicPlayerService? = null
    private var serviceBound = false
    private var pendingPlayRequest: Triple<String, String, Int>? = null

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            val binder = service as? MusicPlayerService.LocalBinder ?: return
            playerService = binder.getService()
            serviceBound = true
            playerService?.onStateChanged = { stateJson ->
                pushPlayerState(stateJson)
            }
            pendingPlayRequest?.let { (t, q, idx) ->
                pendingPlayRequest = null
                playerService?.playTrackWithQueue(t, q, idx)
            }
            playerService?.getCurrentState()?.let { pushPlayerState(it) }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            serviceBound = false
            playerService = null
        }
    }

    private val notificationPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }

    private val imagePickerLauncher = registerForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        if (uri != null) {
            savePickedBackground(uri)
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT

        authStorage = AuthStorage(this)
        mediaDir = File(filesDir, "nekomedia").apply { mkdirs() }

        requestNotificationPermissionIfNeeded()

        val serviceIntent = Intent(this, MusicPlayerService::class.java)
        startService(serviceIntent)
        bindService(serviceIntent, serviceConnection, Context.BIND_AUTO_CREATE)

        val assetLoader = WebViewAssetLoader.Builder()
            .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(this))
            .addPathHandler("/files/", WebViewAssetLoader.InternalStoragePathHandler(this, mediaDir))
            .build()

        webView = WebView(this).apply {
            setBackgroundColor(Color.parseColor("#0C0818"))
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.databaseEnabled = true
            settings.allowFileAccess = false
            settings.mediaPlaybackRequiresUserGesture = false
            settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            settings.useWideViewPort = true
            settings.loadWithOverviewMode = true
            settings.cacheMode = WebSettings.LOAD_DEFAULT
            overScrollMode = WebView.OVER_SCROLL_NEVER

            webChromeClient = WebChromeClient()
            webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(
                    view: WebView?,
                    request: WebResourceRequest
                ): WebResourceResponse? {
                    return assetLoader.shouldInterceptRequest(request.url)
                }
            }

            addJavascriptInterface(
                NekoBridge(this@MainActivity, authStorage, uiScope),
                "NekoNative"
            )
        }

        setContentView(webView)
        webView.loadUrl("https://appassets.androidplatform.net/assets/www/index.html")

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                webView.evaluateJavascript(
                    "(function(){ return window.handleAndroidBack ? window.handleAndroidBack() : false; })()"
                ) { result ->
                    if (result != "true") {
                        moveTaskToBack(true)
                    }
                }
            }
        })
    }

    override fun onResume() {
        super.onResume()
        playerService?.getCurrentState()?.let { pushPlayerState(it) }
    }

    fun ensureServiceStartedAndPlay(trackJson: String, queueJson: String, index: Int) {
        val intent = Intent(this, MusicPlayerService::class.java)
        try {
            ContextCompat.startForegroundService(this, intent)
        } catch (_: Exception) {
            startService(intent)
        }
        val svc = playerService
        if (svc != null) {
            svc.playTrackWithQueue(trackJson, queueJson, index)
        } else {
            pendingPlayRequest = Triple(trackJson, queueJson, index)
            bindService(intent, serviceConnection, Context.BIND_AUTO_CREATE)
        }
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notificationPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    fun getPlayerService(): MusicPlayerService? = playerService

    fun launchBackgroundPicker() {
        imagePickerLauncher.launch("image/*")
    }

    fun resetCustomBackground() {
        val bgFile = File(mediaDir, "custom_bg.jpg")
        if (bgFile.exists()) bgFile.delete()
        val settings = authStorage.getSettings().put("customBg", "")
        authStorage.saveSettings(settings.toString())
        evalJs("window.onCustomBackgroundReady && window.onCustomBackgroundReady('')")
    }

    private fun savePickedBackground(uri: Uri) {
        uiScope.launch(Dispatchers.IO) {
            try {
                contentResolver.openInputStream(uri)?.use { stream ->
                    val decoded = BitmapFactory.decodeStream(stream) ?: return@use
                    val maxDim = 1600
                    val scale = minOf(
                        maxDim.toFloat() / decoded.width.coerceAtLeast(1),
                        maxDim.toFloat() / decoded.height.coerceAtLeast(1),
                        1.0f
                    )
                    val target = if (scale < 1.0f) {
                        Bitmap.createScaledBitmap(
                            decoded,
                            (decoded.width * scale).toInt(),
                            (decoded.height * scale).toInt(),
                            true
                        )
                    } else {
                        decoded
                    }
                    val outFile = File(mediaDir, "custom_bg.jpg")
                    FileOutputStream(outFile).use { fos ->
                        target.compress(Bitmap.CompressFormat.JPEG, 88, fos)
                    }
                    if (target !== decoded) target.recycle()
                    decoded.recycle()

                    val url = "https://appassets.androidplatform.net/files/custom_bg.jpg?t=${System.currentTimeMillis()}"
                    val settings = authStorage.getSettings().put("customBg", url)
                    authStorage.saveSettings(settings.toString())
                    evalJs("window.onCustomBackgroundReady && window.onCustomBackgroundReady(${JSONObject.quote(url)})")
                }
            } catch (_: Exception) {
            }
        }
    }

    fun openBrowserUrl(url: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (_: Exception) {
        }
    }

    fun deliverAsyncResult(callbackId: String, jsonPayload: String) {
        val safeId = JSONObject.quote(callbackId)
        val safePayload = JSONObject.quote(jsonPayload)
        evalJs("window.__nekoResolve && window.__nekoResolve($safeId, $safePayload)")
    }

    private fun pushPlayerState(stateJson: JSONObject) {
        val safe = JSONObject.quote(stateJson.toString())
        evalJs("window.onPlayerStateUpdate && window.onPlayerStateUpdate($safe)")
    }

    private fun evalJs(script: String) {
        runOnUiThread {
            if (::webView.isInitialized) {
                webView.evaluateJavascript(script, null)
            }
        }
    }

    override fun onDestroy() {
        if (serviceBound) {
            playerService?.onStateChanged = null
            unbindService(serviceConnection)
            serviceBound = false
        }
        uiScope.cancel()
        super.onDestroy()
    }
}
