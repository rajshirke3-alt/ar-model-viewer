package com.arviewer.glb

import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.view.View
import android.os.Message
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.ProgressBar
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.webkit.WebViewAssetLoader
import com.google.android.material.button.MaterialButton
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream

/**
 * AR Model Viewer
 *
 * Architecture:
 *  - A local WebView hosts Google's <model-viewer> web component, which natively
 *    handles GLB parsing/rendering, pinch-zoom/drag rotation, scaling, and AR
 *    (via WebXR / Scene Viewer / Quick Look) with automatic feature detection.
 *  - GLB files picked by the user are validated (magic-number + size checks),
 *    copied into app-private storage, and served to the WebView over a safe
 *    https://appassets.androidx.startup.local/ virtual domain using
 *    WebViewAssetLoader — avoiding file:// and CORS restrictions entirely.
 *  - AR requires no ARCore at install/runtime: manifest declares AR features as
 *    optional, and the web layer hides the AR button and falls back to a fully
 *    interactive 3D viewer whenever `canActivateAR` is false.
 */
class MainActivity : AppCompatActivity() {

    private lateinit var webView: WebView
    private lateinit var uploadButton: MaterialButton
    private lateinit var progressBar: ProgressBar
    private lateinit var assetLoader: WebViewAssetLoader

    private val modelsDirName = "models"
    private val currentModelFileName = "current_model.glb"
    private val maxFileSizeBytes = 300L * 1024 * 1024 // 300 MB hard ceiling
    private val warnFileSizeBytes = 150L * 1024 * 1024 // 150 MB soft warning

    private val pickGlbLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri == null) return@registerForActivityResult
        handlePickedFile(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        webView = findViewById(R.id.webView)
        uploadButton = findViewById(R.id.uploadButton)
        progressBar = findViewById(R.id.copyProgress)

        assetLoader = WebViewAssetLoader.Builder()
            .setDomain("appassets.androidx.startup.local")
            .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(this))
            .addPathHandler(
                "/models/",
                WebViewAssetLoader.InternalStoragePathHandler(this, modelsDir())
            )
            .build()

        setupWebView()
        setupUploadButton()

        webView.loadUrl("https://appassets.androidx.startup.local/assets/web/index.html")
    }

    private fun modelsDir(): File {
        val dir = File(filesDir, modelsDirName)
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    private fun setupWebView() {
        val settings: WebSettings = webView.settings
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.allowFileAccess = false
        settings.allowContentAccess = false
        settings.cacheMode = WebSettings.LOAD_DEFAULT
        settings.mediaPlaybackRequiresUserGesture = false

        webView.addJavascriptInterface(JsBridge(), "AndroidBridge")

        // model-viewer launches Scene Viewer AR via an intent:// URL opened in a NEW
        // window (target="_blank"), not a normal same-window navigation. A plain
        // WebView silently drops new-window requests unless we handle them, which is
        // why "View in AR" can appear to do nothing without this. We spin up a
        // throwaway WebView just to catch that URL and hand it to Android.
        settings.setSupportMultipleWindows(true)
        settings.javaScriptCanOpenWindowsAutomatically = true

        webView.webChromeClient = object : WebChromeClient() {
            override fun onCreateWindow(
                view: WebView,
                isDialog: Boolean,
                isUserGesture: Boolean,
                resultMsg: Message
            ): Boolean {
                val throwawayWebView = WebView(this@MainActivity)
                throwawayWebView.webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(
                        v: WebView,
                        request: WebResourceRequest
                    ): Boolean {
                        handleArIntentUrl(request.url.toString())
                        return true
                    }
                }
                val transport = resultMsg.obj as WebView.WebViewTransport
                transport.webView = throwawayWebView
                resultMsg.sendToTarget()
                return true
            }
        }

        webView.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(
                view: WebView,
                request: WebResourceRequest
            ): WebResourceResponse? {
                return assetLoader.shouldInterceptRequest(request.url)
            }

            override fun shouldOverrideUrlLoading(
                view: WebView,
                request: WebResourceRequest
            ): Boolean {
                val url = request.url.toString()
                if (url.startsWith("intent://")) {
                    handleArIntentUrl(url)
                    return true
                }
                return false
            }

            override fun onReceivedError(
                view: WebView?,
                request: WebResourceRequest?,
                error: android.webkit.WebResourceError?
            ) {
                super.onReceivedError(view, request, error)
                Log.e("ARModelViewer", "WebView error: ${error?.description}")
            }
        }
    }

    /**
     * Parses an intent:// AR-launch URL (from Scene Viewer / model-viewer) and either
     * launches the AR viewer app, falls back to its browser_fallback_url, or shows a
     * clean message — used whether the URL arrives via same-window navigation or the
     * new-window path (see WebChromeClient.onCreateWindow above).
     */
    private fun handleArIntentUrl(url: String) {
        try {
            val intent = Intent.parseUri(url, Intent.URI_INTENT_SCHEME)
            intent.addCategory(Intent.CATEGORY_BROWSABLE)
            intent.component = null
            intent.selector = null
            if (intent.resolveActivity(packageManager) != null) {
                startActivity(intent)
            } else {
                val fallbackUrl = intent.getStringExtra("browser_fallback_url")
                if (fallbackUrl != null) {
                    webView.loadUrl(fallbackUrl)
                } else {
                    Toast.makeText(
                        this,
                        "AR viewer isn't available on this device.",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        } catch (e: Exception) {
            Log.e("ARModelViewer", "Failed to launch AR intent", e)
            Toast.makeText(this, "Couldn't launch AR viewer.", Toast.LENGTH_LONG).show()
        }
    }

    /** Minimal JS<->Kotlin bridge so the web layer can pull localized strings and report state. */
    inner class JsBridge {
        @JavascriptInterface
        fun getEmptyHint(): String = getString(R.string.hint_no_model)

        @JavascriptInterface
        fun getLoadErrorText(): String = getString(R.string.toast_load_error)

        @JavascriptInterface
        fun getArNotSupportedText(): String = getString(R.string.ar_not_supported)

        @JavascriptInterface
        fun onModelLoaded() {
            runOnUiThread { /* hook for analytics/state if needed later */ }
        }

        @JavascriptInterface
        fun onModelError(type: String) {
            runOnUiThread {
                Toast.makeText(
                    this@MainActivity,
                    getString(R.string.toast_load_error),
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    private fun setupUploadButton() {
        uploadButton.setOnClickListener {
            try {
                pickGlbLauncher.launch(arrayOf("*/*"))
            } catch (e: Exception) {
                Log.e("ARModelViewer", "File picker launch failed", e)
                Toast.makeText(this, "Couldn't open file picker: ${e.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun handlePickedFile(uri: Uri) {
        progressBar.visibility = View.VISIBLE
        uploadButton.isEnabled = false

        Thread {
            var success = false
            var errorMsg: String? = null
            try {
                val displayName = queryDisplayName(uri) ?: ""
                val looksLikeGlb = displayName.lowercase().endsWith(".glb") ||
                        displayName.lowercase().endsWith(".gltf") ||
                        displayName.isEmpty() // some pickers don't return a name; fall back to content sniff

                if (!looksLikeGlb && displayName.isNotEmpty()) {
                    errorMsg = getString(R.string.toast_invalid_file)
                } else {
                    val sizeBytes = querySize(uri)
                    if (sizeBytes != null && sizeBytes > maxFileSizeBytes) {
                        errorMsg = "This file is too large (over 300 MB) to load reliably."
                    } else {
                        val destFile = File(modelsDir(), currentModelFileName)
                        val ok = copyAndValidateGlb(uri, destFile)
                        if (ok) {
                            success = true
                            if (sizeBytes != null && sizeBytes > warnFileSizeBytes) {
                                errorMsg = getString(R.string.toast_file_too_large) // reused as a warning, non-fatal
                            }
                        } else {
                            errorMsg = getString(R.string.toast_invalid_file)
                        }
                    }
                }
            } catch (e: IOException) {
                Log.e("ARModelViewer", "IO error copying model", e)
                errorMsg = getString(R.string.toast_load_error)
            } catch (e: SecurityException) {
                Log.e("ARModelViewer", "Permission error reading file", e)
                errorMsg = "Permission denied while reading that file."
            } catch (e: Exception) {
                Log.e("ARModelViewer", "Unexpected error", e)
                errorMsg = getString(R.string.toast_load_error)
            }

            val finalSuccess = success
            val finalError = errorMsg
            runOnUiThread {
                progressBar.visibility = View.GONE
                uploadButton.isEnabled = true

                if (finalError != null && !finalSuccess) {
                    Toast.makeText(this, finalError, Toast.LENGTH_LONG).show()
                    return@runOnUiThread
                }
                if (finalError != null && finalSuccess) {
                    // Soft warning (e.g., large file) — still proceed to load.
                    Toast.makeText(this, finalError, Toast.LENGTH_LONG).show()
                }
                if (finalSuccess) {
                    val ts = System.currentTimeMillis()
                    val modelUrl =
                        "https://appassets.androidx.startup.local/models/$currentModelFileName?t=$ts"
                    val js = "loadModel(${jsStringLiteral(modelUrl)});"
                    webView.evaluateJavascript(js, null)
                }
            }
        }.start()
    }

    /**
     * Copies the picked file to app-private storage while validating it's a real
     * glTF-Binary file (checks the "glTF" magic header), not just trusting the
     * file extension. This is the core "fool-proof" safety check.
     */
    private fun copyAndValidateGlb(uri: Uri, destFile: File): Boolean {
        val input: InputStream = contentResolver.openInputStream(uri) ?: return false
        input.use { inStream ->
            val header = ByteArray(4)
            val readCount = inStream.read(header)

            val isGlb = readCount == 4 &&
                    header[0] == 0x67.toByte() && // 'g'
                    header[1] == 0x6C.toByte() && // 'l'
                    header[2] == 0x54.toByte() && // 'T'
                    header[3] == 0x46.toByte()    // 'F'

            // Allow plain-text .gltf (JSON) as a lenient fallback since some users
            // may pick a .gltf; model-viewer can still attempt to load it, though
            // GLB is the primary supported/validated format.
            val isPossiblyGltfJson = !isGlb && header.isNotEmpty() &&
                    (header[0] == '{'.code.toByte())

            if (!isGlb && !isPossiblyGltfJson) {
                return false
            }

            FileOutputStream(destFile).use { out ->
                out.write(header, 0, readCount)
                val buffer = ByteArray(64 * 1024)
                var bytes = inStream.read(buffer)
                while (bytes >= 0) {
                    out.write(buffer, 0, bytes)
                    bytes = inStream.read(buffer)
                }
            }
        }
        return destFile.exists() && destFile.length() > 0
    }

    private fun queryDisplayName(uri: Uri): String? {
        return try {
            contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                val nameIndex = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                if (cursor.moveToFirst() && nameIndex >= 0) cursor.getString(nameIndex) else null
            }
        } catch (e: Exception) {
            null
        }
    }

    private fun querySize(uri: Uri): Long? {
        return try {
            contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                val sizeIndex = cursor.getColumnIndex(android.provider.OpenableColumns.SIZE)
                if (cursor.moveToFirst() && sizeIndex >= 0 && !cursor.isNull(sizeIndex)) {
                    cursor.getLong(sizeIndex)
                } else null
            }
        } catch (e: Exception) {
            null
        }
    }

    private fun jsStringLiteral(s: String): String {
        val escaped = s.replace("\\", "\\\\").replace("\"", "\\\"")
        return "\"$escaped\""
    }

    override fun onDestroy() {
        webView.destroy()
        super.onDestroy()
    }
}
