package com.topcut.editor

import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.webkit.WebViewAssetLoader
import org.json.JSONArray
import org.json.JSONObject
import com.topcut.editor.media.MediaRepository
import com.topcut.editor.project.ProjectRepository

class MainActivity : ComponentActivity() {

    private lateinit var webView: WebView
    private lateinit var projectRepository: ProjectRepository
    private lateinit var mediaRepository: MediaRepository

    companion object {
        private const val APP_ASSET_HOST = "appassets.androidplatform.net"
    }

    private val mediaPicker = registerForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        val mediaArray = JSONArray()

        uris.forEach { uri ->
            try {
                contentResolver.takePersistableUriPermission(
                    uri,
                    android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            } catch (_: Exception) {
                // Temporary access may still be available.
            }

            val item = JSONObject().apply {
                put("uri", uri.toString())
                put("name", getFileName(uri))
                put("mimeType", contentResolver.getType(uri) ?: "unknown")
                put("size", getFileSize(uri))
            }

            mediaArray.put(item)
        }

        if (::mediaRepository.isInitialized) {
            mediaRepository.save(mediaArray)
        }

        if (::webView.isInitialized) {
            webView.post {
                if (!isFinishing && !isDestroyed) {
                    webView.evaluateJavascript(
                        "window.onMediaSelected && window.onMediaSelected($mediaArray);",
                        null
                    )
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        projectRepository = ProjectRepository(this)
        mediaRepository = MediaRepository(this)

        val assetLoader = WebViewAssetLoader.Builder()
            .addPathHandler(
                "/assets/",
                WebViewAssetLoader.AssetsPathHandler(this)
            )
            .build()

        webView = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            settings.blockNetworkLoads = true
            settings.javaScriptCanOpenWindowsAutomatically = false
            settings.setSupportMultipleWindows(false)

            webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(
                    view: WebView?,
                    request: WebResourceRequest
                ) = assetLoader.shouldInterceptRequest(request.url)

                override fun shouldOverrideUrlLoading(
                    view: WebView?,
                    request: WebResourceRequest
                ): Boolean {
                    val url = request.url
                    return !(
                        url.scheme == "https" &&
                        url.host == APP_ASSET_HOST
                    )
                }
            }

            addJavascriptInterface(TopCutBridge(), "TopCutAndroid")
            loadUrl("https://$APP_ASSET_HOST/assets/web/index.html")
        }

        setContentView(webView)
    }

    private fun getFileName(uri: Uri): String {
        var result = "Unknown media"

        try {
            contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val index = cursor.getColumnIndex(
                        OpenableColumns.DISPLAY_NAME
                    )
                    if (index >= 0) {
                        result = cursor.getString(index) ?: result
                    }
                }
            }
        } catch (_: Exception) {
            // Keep fallback filename.
        }

        return result
    }

    private fun getFileSize(uri: Uri): Long {
        return try {
            contentResolver.query(
                uri,
                arrayOf(OpenableColumns.SIZE),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val index = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (index >= 0) cursor.getLong(index) else -1L
                } else {
                    -1L
                }
            } ?: -1L
        } catch (_: Exception) {
            -1L
        }
    }

    inner class TopCutBridge {
        @JavascriptInterface
        fun createProject(name: String): String {
            return try {
                val project = projectRepository.create(name)
                JSONObject()
                    .put("ok", true)
                    .put("project", project.toJson())
                    .toString()
            } catch (e: Exception) {
                JSONObject()
                    .put("ok", false)
                    .put("error", e.message ?: "Project creation failed")
                    .toString()
            }
        }

        @JavascriptInterface
        fun listProjects(): String {
            return try {
                JSONArray().apply {
                    projectRepository.list().forEach { put(it.toJson()) }
                }.toString()
            } catch (_: Exception) {
                "[]"
            }
        }

        @JavascriptInterface
        fun listMedia(): String {
            return mediaRepository.load().toString()
        }

        @JavascriptInterface
        fun importMedia() {
            runOnUiThread {
                mediaPicker.launch(
                    arrayOf("image/*", "video/*", "audio/*")
                )
            }
        }
    }

    override fun onDestroy() {
        if (::webView.isInitialized) {
            webView.removeJavascriptInterface("TopCutAndroid")
            webView.stopLoading()
            webView.destroy()
        }

        super.onDestroy()
    }
}
