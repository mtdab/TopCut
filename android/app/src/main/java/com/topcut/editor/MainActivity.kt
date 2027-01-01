package com.topcut.editor

import android.net.Uri
import java.io.FileInputStream
import java.io.File
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.Composition
import android.provider.MediaStore
import android.os.Environment
import android.os.Build
import android.content.ContentValues
import java.io.ByteArrayOutputStream
import android.util.Base64
import android.media.MediaMetadataRetriever
import android.graphics.BitmapFactory
import android.graphics.Bitmap
import android.os.Bundle
import android.provider.OpenableColumns
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.webkit.WebViewAssetLoader
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import androidx.media3.effect.HslAdjustment
import androidx.media3.effect.Contrast
import androidx.media3.effect.Brightness
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.Effect
import org.json.JSONArray
import org.json.JSONObject
import com.topcut.editor.media.MediaRepository
import com.topcut.editor.project.ProjectRepository
import com.topcut.editor.effects.EffectRepository
import com.topcut.editor.effects.EffectSettings
import com.topcut.editor.effects.KeyframeTrack
import com.topcut.editor.effects.ClipEffect

@OptIn(UnstableApi::class)
class MainActivity : ComponentActivity() {
    private lateinit var webView: WebView
    private lateinit var root: FrameLayout
    private lateinit var playerView: PlayerView
    private lateinit var player: ExoPlayer
    private lateinit var projectRepository: ProjectRepository
    private lateinit var mediaRepository: MediaRepository
    private lateinit var effectRepository: EffectRepository

    @Volatile private var previewDuration = 0L
    @Volatile private var previewPosition = 0L
    private var timelinePreviewActive = false
    private var previewClipDurationsMs: List<Long> = emptyList()
    private var activeExportTransformer: Transformer? = null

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
            } catch (_: Exception) {}

            mediaArray.put(JSONObject().apply {
                put("uri", uri.toString())
                put("name", getFileName(uri))
                put("mimeType", contentResolver.getType(uri) ?: "unknown")
                put("size", getFileSize(uri))
            })
        }

        if (::mediaRepository.isInitialized) mediaRepository.save(mediaArray)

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
        effectRepository = EffectRepository(this)

        player = ExoPlayer.Builder(this).build()
        player.setVideoEffects(emptyList())
        playerView = PlayerView(this).apply {
            player = this@MainActivity.player
            useController = false
            setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
            visibility = android.view.View.GONE
        }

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
                    return !(url.scheme == "https" && url.host == APP_ASSET_HOST)
                }
            }

            addJavascriptInterface(TopCutBridge(), "TopCutAndroid")
            loadUrl("https://$APP_ASSET_HOST/assets/web/index.html")
        }

        root = FrameLayout(this).apply {
            addView(
                webView,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
                )
            )
            addView(playerView, FrameLayout.LayoutParams(1, 1))
        }

        setContentView(root)
    }


    private fun buildVideoEffects(settings: JSONObject): List<Effect> {
        val brightness = (
            settings.optDouble("brightness", 0.0).toFloat() / 100f
        ).coerceIn(-1f, 1f)

        val contrast = (
            (settings.optDouble("contrast", 100.0).toFloat() - 100f) / 100f
        ).coerceIn(-1f, 1f)

        val saturation = (
            settings.optDouble("saturation", 100.0).toFloat() - 100f
        ).coerceIn(-100f, 100f)

        return buildList {
            if (brightness != 0f) add(Brightness(brightness))
            if (contrast != 0f) add(Contrast(contrast))
            if (saturation != 0f) {
                add(
                    HslAdjustment.Builder()
                        .adjustSaturation(saturation)
                        .build()
                )
            }
        }
    }

    private fun updatePreviewEffects(settings: JSONObject) {
        try {
            player.setVideoEffects(buildVideoEffects(settings))
        } catch (_: Exception) {
            // Keep playback alive if a device cannot initialize the effect pipeline.
        }
    }

    private fun updatePlayerBounds(x: Float, y: Float, width: Float, height: Float) {
        val density = resources.displayMetrics.density
        val left = (x * density).toInt()
        val top = (y * density).toInt()
        val w = (width * density).toInt()
        val h = (height * density).toInt()

        if (w <= 0 || h <= 0) {
            playerView.visibility = android.view.View.GONE
            return
        }

        val params = FrameLayout.LayoutParams(w, h).apply {
            leftMargin = left
            topMargin = top
        }

        playerView.layoutParams = params
    }


    private fun createMediaThumbnail(uriString: String): String {
        var bitmap: Bitmap? = null

        try {
            val uri = Uri.parse(uriString)
            val mime = contentResolver.getType(uri) ?: ""

            if (mime.startsWith("video/")) {
                val retriever = MediaMetadataRetriever()
                try {
                    retriever.setDataSource(this, uri)
                    bitmap = retriever.getFrameAtTime(
                        0L,
                        MediaMetadataRetriever.OPTION_CLOSEST_SYNC
                    )
                } finally {
                    retriever.release()
                }
            } else if (mime.startsWith("image/")) {
                val bounds = BitmapFactory.Options().apply {
                    inJustDecodeBounds = true
                }

                contentResolver.openInputStream(uri)?.use {
                    BitmapFactory.decodeStream(it, null, bounds)
                }

                var sample = 1
                while (bounds.outWidth / sample > 480 ||
                    bounds.outHeight / sample > 480) {
                    sample *= 2
                }

                val options = BitmapFactory.Options().apply {
                    inSampleSize = sample
                    inPreferredConfig = Bitmap.Config.RGB_565
                }

                contentResolver.openInputStream(uri)?.use {
                    bitmap = BitmapFactory.decodeStream(it, null, options)
                }
            }

            val source = bitmap ?: return ""
            val maxSide = 480
            val scale = minOf(
                1f,
                maxSide.toFloat() / maxOf(source.width, source.height)
            )

            val output = if (scale < 1f) {
                Bitmap.createScaledBitmap(
                    source,
                    (source.width * scale).toInt().coerceAtLeast(1),
                    (source.height * scale).toInt().coerceAtLeast(1),
                    true
                )
            } else {
                source
            }

            val stream = ByteArrayOutputStream()
            output.compress(Bitmap.CompressFormat.JPEG, 72, stream)

            if (output !== source) output.recycle()
            source.recycle()
            bitmap = null

            return "data:image/jpeg;base64," +
                Base64.encodeToString(stream.toByteArray(), Base64.NO_WRAP)
        } catch (_: Exception) {
            bitmap?.recycle()
            return ""
        }
    }

    private fun getFileName(uri: Uri): String {
        var result = "Unknown media"

        try {
            contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME),
                null, null, null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (index >= 0) result = cursor.getString(index) ?: result
                }
            }
        } catch (_: Exception) {}

        return result
    }

    private fun getFileSize(uri: Uri): Long {
        return try {
            contentResolver.query(
                uri,
                arrayOf(OpenableColumns.SIZE),
                null, null, null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val index = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (index >= 0) cursor.getLong(index) else -1L
                } else -1L
            } ?: -1L
        } catch (_: Exception) {
            -1L
        }
    }


    private fun notifyExportFinished(success: Boolean, message: String) {
        if (!::webView.isInitialized) return
        val json = JSONObject()
            .put("success", success)
            .put("message", message)
        webView.post {
            if (!isFinishing && !isDestroyed) {
                webView.evaluateJavascript(
                    "window.onTopCutExportFinished && window.onTopCutExportFinished(${json});",
                    null
                )
            }
        }
    }

    private fun saveExportToMovies(source: File, displayName: String): String {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, displayName)
                put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                put(
                    MediaStore.Video.Media.RELATIVE_PATH,
                    Environment.DIRECTORY_MOVIES + "/TopCut"
                )
                put(MediaStore.Video.Media.IS_PENDING, 1)
            }

            val uri = contentResolver.insert(
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                values
            ) ?: throw IllegalStateException("Cannot create output media entry")

            try {
                contentResolver.openOutputStream(uri)?.use { output ->
                    FileInputStream(source).use { input ->
                        input.copyTo(output)
                    }
                } ?: throw IllegalStateException("Cannot open output stream")

                val completed = ContentValues().apply {
                    put(MediaStore.Video.Media.IS_PENDING, 0)
                }
                contentResolver.update(uri, completed, null, null)
                return uri.toString()
            } catch (error: Exception) {
                contentResolver.delete(uri, null, null)
                throw error
            }
        }

        val directory = getExternalFilesDir(Environment.DIRECTORY_MOVIES)
            ?: throw IllegalStateException("Movie storage unavailable")
        if (!directory.exists()) directory.mkdirs()

        val destination = File(directory, displayName)
        FileInputStream(source).use { input ->
            destination.outputStream().use { output -> input.copyTo(output) }
        }
        return destination.absolutePath
    }

    private fun exportTimelineMp4(clipsJson: String, requestedName: String): Boolean {
        if (activeExportTransformer != null) return false

        val clips = try {
            val array = JSONArray(clipsJson)
            val result = mutableListOf<EditedMediaItem>()

            for (i in 0 until array.length()) {
                val clip = array.optJSONObject(i) ?: continue
                if (clip.optString("track") != "video") continue

                val mime = clip.optString("mimeType", "")
                if (!mime.startsWith("video/")) continue

                val uriString = clip.optString("uri", "")
                if (uriString.isBlank()) continue

                val sourceStartMs =
                    (clip.optLong("sourceStartUs", 0L) / 1000L).coerceAtLeast(0L)
                val durationMs =
                    (clip.optLong("durationUs", 0L) / 1000L).coerceAtLeast(0L)

                val mediaBuilder = MediaItem.Builder()
                    .setUri(Uri.parse(uriString))

                if (durationMs > 0L) {
                    mediaBuilder.setClippingConfiguration(
                        MediaItem.ClippingConfiguration.Builder()
                            .setStartPositionMs(sourceStartMs)
                            .setEndPositionMs(sourceStartMs + durationMs)
                            .build()
                    )
                }

                result.add(
                    EditedMediaItem.Builder(mediaBuilder.build()).build()
                )
            }
            result
        } catch (error: Exception) {
            notifyExportFinished(false, "Invalid timeline: ${error.message}")
            return false
        }

        if (clips.isEmpty()) {
            notifyExportFinished(false, "No supported video clips on VIDEO 1.")
            return false
        }

        val safeName = requestedName
            .replace(Regex("[^a-zA-Z0-9._-]"), "_")
            .removeSuffix(".mp4")
            .ifBlank { "TopCut_Export" } + ".mp4"

        val output = File(cacheDir, "topcut_export_${System.currentTimeMillis()}.mp4")

        return try {
            val sequence = EditedMediaItemSequence.Builder(clips).build()
            val composition = Composition.Builder(sequence).build()

            val transformer = Transformer.Builder(this)
                .addListener(object : Transformer.Listener {
                    override fun onCompleted(
                        composition: Composition,
                        exportResult: ExportResult
                    ) {
                        try {
                            val savedUri = saveExportToMovies(output, safeName)
                            output.delete()
                            activeExportTransformer = null
                            notifyExportFinished(
                                true,
                                "Export complete! Saved to Movies/TopCut.\\n$savedUri"
                            )
                        } catch (error: Exception) {
                            activeExportTransformer = null
                            notifyExportFinished(
                                false,
                                "Render finished, but saving failed: ${error.message}"
                            )
                        }
                    }

                    override fun onError(
                        composition: Composition,
                        exportResult: ExportResult,
                        exportException: ExportException
                    ) {
                        activeExportTransformer = null
                        output.delete()
                        notifyExportFinished(
                            false,
                            "Export failed: ${exportException.message ?: "Unknown rendering error"}"
                        )
                    }
                })
                .build()

            activeExportTransformer = transformer
            transformer.start(composition, output.absolutePath)
            true
        } catch (error: Exception) {
            activeExportTransformer = null
            output.delete()
            notifyExportFinished(false, "Could not start export: ${error.message}")
            false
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
        fun renameProject(id: String, name: String): String {
            return try {
                val project = projectRepository.rename(id, name)
                JSONObject().put("ok", project != null)
                    .put("project", project?.toJson()).toString()
            } catch (e: Exception) {
                JSONObject().put("ok", false)
                    .put("error", e.message ?: "Rename failed").toString()
            }
        }

        @JavascriptInterface
        fun duplicateProject(id: String): String {
            return try {
                val project = projectRepository.duplicate(id)
                JSONObject().put("ok", project != null)
                    .put("project", project?.toJson()).toString()
            } catch (e: Exception) {
                JSONObject().put("ok", false)
                    .put("error", e.message ?: "Duplicate failed").toString()
            }
        }

        @JavascriptInterface
        fun deleteProject(id: String): Boolean {
            return try {
                projectRepository.delete(id)
            } catch (_: Exception) {
                false
            }
        }

        @JavascriptInterface
        fun updateProjectSettings(
            id: String,
            width: Int,
            height: Int,
            frameRate: Int
        ): String {
            return try {
                val project = projectRepository.updateSettings(
                    id, width, height, frameRate
                )
                JSONObject().put("ok", project != null)
                    .put("project", project?.toJson()).toString()
            } catch (e: Exception) {
                JSONObject().put("ok", false)
                    .put("error", e.message ?: "Settings failed").toString()
            }
        }

        @JavascriptInterface
        fun loadTimeline(projectId: String): String {
            return try {
                val project = projectRepository.load(projectId)
                val result = JSONArray()
                project?.clips?.forEach { clip ->
                    result.put(JSONObject(clip.toString()))
                }
                result.toString()
            } catch (_: Exception) {
                "[]"
            }
        }

        @JavascriptInterface
        fun saveTimeline(projectId: String, clipsJson: String): Boolean {
            return try {
                val project = projectRepository.load(projectId) ?: return false
                val incoming = JSONArray(clipsJson)
                val clips = mutableListOf<JSONObject>()

                for (index in 0 until incoming.length()) {
                    val clip = incoming.optJSONObject(index) ?: continue
                    val id = clip.optString("id")
                    val uri = clip.optString("uri")
                    val track = clip.optString("track")
                    val duration = clip.optLong("durationUs", 0L)

                    if (id.isBlank() || uri.isBlank()) continue
                    if (track !in setOf("video", "video2", "audio", "text")) continue
                    if (duration <= 0L) continue

                    clips.add(JSONObject(clip.toString()))
                }

                project.clips = clips
                projectRepository.save(project)
                true
            } catch (_: Exception) {
                false
            }
        }

        @JavascriptInterface
        fun listMedia(): String = mediaRepository.load().toString()

        @JavascriptInterface
        fun getMediaThumbnail(uri: String): String {
            return createMediaThumbnail(uri)
        }

        @JavascriptInterface
        fun renameMedia(uri: String, newName: String): Boolean {
            return try {
                mediaRepository.rename(uri, newName)
            } catch (_: Exception) {
                false
            }
        }

        @JavascriptInterface
        fun removeMedia(uri: String): Boolean {
            return try {
                mediaRepository.remove(uri)
                try {
                    contentResolver.releasePersistableUriPermission(
                        Uri.parse(uri),
                        android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION
                    )
                } catch (_: Exception) {}
                true
            } catch (_: Exception) {
                false
            }
        }

        @JavascriptInterface
        fun importMedia() {
            runOnUiThread {
                mediaPicker.launch(arrayOf("image/*", "video/*", "audio/*"))
            }
        }

        @JavascriptInterface
        fun loadTimelinePreview(clipsJson: String): Boolean {
            return try {
                val incoming = JSONArray(clipsJson)
                val clips = mutableListOf<JSONObject>()

                for (index in 0 until incoming.length()) {
                    val clip = incoming.optJSONObject(index) ?: continue
                    if (clip.optString("track") != "video") continue
                    if (!clip.optString("mimeType").startsWith("video/")) continue
                    if (clip.optString("uri").isBlank()) continue
                    if (clip.optLong("durationUs", 0L) <= 0L) continue
                    clips.add(JSONObject(clip.toString()))
                }

                clips.sortBy { it.optLong("startUs", 0L) }
                if (clips.isEmpty()) return false

                val items = mutableListOf<MediaItem>()
                val durations = mutableListOf<Long>()

                clips.forEach { clip ->
                    val sourceStartMs =
                        (clip.optLong("sourceStartUs", 0L) / 1000L).coerceAtLeast(0L)
                    val durationMs =
                        (clip.optLong("durationUs", 0L) / 1000L).coerceAtLeast(1L)

                    val clipping = MediaItem.ClippingConfiguration.Builder()
                        .setStartPositionMs(sourceStartMs)
                        .setEndPositionMs(sourceStartMs + durationMs)
                        .build()

                    items.add(
                        MediaItem.Builder()
                            .setUri(Uri.parse(clip.optString("uri")))
                            .setClippingConfiguration(clipping)
                            .build()
                    )
                    durations.add(durationMs)
                }

                runOnUiThread {
                    try {
                        timelinePreviewActive = true
                        previewClipDurationsMs = durations
                        previewDuration = durations.sum()
                        previewPosition = 0L
                        playerView.visibility = android.view.View.VISIBLE
                        player.setMediaItems(items, 0, 0L)
                        player.prepare()
                        player.playWhenReady = false
                    } catch (_: Exception) {
                        timelinePreviewActive = false
                        previewClipDurationsMs = emptyList()
                    }
                }
                true
            } catch (_: Exception) {
                false
            }
        }

        @JavascriptInterface
        fun seekTimelinePreview(positionMs: Long) {
            runOnUiThread {
                if (!timelinePreviewActive || previewClipDurationsMs.isEmpty()) {
                    return@runOnUiThread
                }

                var remaining = positionMs.coerceAtLeast(0L)
                val total = previewClipDurationsMs.sum()
                remaining = remaining.coerceAtMost((total - 1L).coerceAtLeast(0L))

                var index = 0
                while (index < previewClipDurationsMs.lastIndex &&
                    remaining >= previewClipDurationsMs[index]) {
                    remaining -= previewClipDurationsMs[index]
                    index++
                }

                player.seekTo(index, remaining)
            }
        }

        @JavascriptInterface
        fun loadPreview(uri: String) {
            runOnUiThread {
                try {
                    timelinePreviewActive = false
                    previewClipDurationsMs = emptyList()
                    playerView.visibility = android.view.View.VISIBLE
                    player.setMediaItem(MediaItem.fromUri(Uri.parse(uri)))
                    player.prepare()
                    player.playWhenReady = false
                } catch (_: Exception) {
                    playerView.visibility = android.view.View.GONE
                }
            }
        }

        @JavascriptInterface
        fun playPreview() {
            runOnUiThread { player.play() }
        }

        @JavascriptInterface
        fun pausePreview() {
            runOnUiThread { player.pause() }
        }

        @JavascriptInterface
        fun seekPreview(position: Long) {
            runOnUiThread {
                if (timelinePreviewActive) {
                    seekTimelinePreview(position)
                } else {
                    player.seekTo(position.coerceAtLeast(0L))
                }
            }
        }

        @JavascriptInterface
        fun setPreviewBounds(x: Float, y: Float, width: Float, height: Float) {
            runOnUiThread { updatePlayerBounds(x, y, width, height) }
        }

        @JavascriptInterface
        fun hidePreview() {
            runOnUiThread {
                player.pause()
                player.clearMediaItems()
                timelinePreviewActive = false
                previewClipDurationsMs = emptyList()
                previewPosition = 0L
                previewDuration = 0L
                playerView.visibility = android.view.View.GONE
            }
        }

        @JavascriptInterface
        fun getPreviewPosition(): Long {
            if (timelinePreviewActive && previewClipDurationsMs.isNotEmpty()) {
                val index = player.currentMediaItemIndex.coerceIn(
                    0, previewClipDurationsMs.lastIndex
                )
                previewPosition = previewClipDurationsMs.take(index).sum() +
                    player.currentPosition.coerceAtLeast(0L)
            } else {
                previewPosition = player.currentPosition.coerceAtLeast(0L)
            }
            return previewPosition
        }

        @JavascriptInterface
        fun getPreviewDuration(): Long {
            previewDuration = if (timelinePreviewActive) {
                previewClipDurationsMs.sum()
            } else {
                player.duration.takeIf { it > 0 } ?: 0L
            }
            return previewDuration
        }

        // Effects persistence bridge
        @JavascriptInterface
        fun applyPreviewEffects(payload: String): Boolean {
            return try {
                val settings = JSONObject(payload)
                runOnUiThread {
                    updatePreviewEffects(settings)
                }
                true
            } catch (_: Exception) {
                false
            }
        }

        @JavascriptInterface
        fun loadClipEffect(clipId: String): String {
            return try {
                effectRepository.load(clipId)?.toJson()?.toString() ?: "null"
            } catch (_: Exception) {
                "null"
            }
        }

        @JavascriptInterface
        fun saveClipEffect(clipId: String, payload: String): Boolean {
            return try {
                val json = JSONObject(payload)
                val settings = EffectSettings.fromJson(
                    json.optJSONObject("settings") ?: JSONObject()
                )
                val keyframes = KeyframeTrack.load(
                    json.optJSONArray("keyframes") ?: JSONArray()
                )

                effectRepository.save(
                    ClipEffect(
                        clipId = clipId,
                        settings = settings,
                        keyframes = keyframes
                    )
                )
                true
            } catch (_: Exception) {
                false
            }
        }

        @JavascriptInterface
        fun deleteClipEffect(clipId: String): Boolean {
            return try {
                effectRepository.delete(clipId)
                true
            } catch (_: Exception) {
                false
            }
        }

        @JavascriptInterface
        fun startExport(clipsJson: String, fileName: String): Boolean {
            return try {
                runOnUiThread {
                    exportTimelineMp4(clipsJson, fileName)
                }
                true
            } catch (_: Exception) {
                false
            }
        }


    }

    override fun onPause() {
        if (::player.isInitialized) player.pause()
        super.onPause()
    }

    override fun onDestroy() {
        if (::webView.isInitialized) {
            webView.removeJavascriptInterface("TopCutAndroid")
            webView.stopLoading()
            webView.destroy()
        }

        if (::player.isInitialized) player.release()
        super.onDestroy()
    }
}
