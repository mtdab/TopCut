package com.topcut.editor

import android.util.LruCache
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.GoogleAuthProvider
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import android.media.MediaCodecList

import android.net.Uri
import androidx.media3.effect.Presentation
import androidx.media3.common.MimeTypes
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ProgressHolder
import android.os.Looper
import android.os.SystemClock
import android.os.Handler
import java.util.concurrent.CountDownLatch
import java.io.FileInputStream
import java.io.File
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.VideoEncoderSettings
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.Composition
import android.provider.MediaStore
import android.os.Environment
import android.os.Build
import android.os.StatFs
import android.content.ContentValues
import java.io.ByteArrayOutputStream
import android.util.Base64
import android.media.MediaMetadataRetriever
import android.graphics.BitmapFactory
import android.graphics.Bitmap
import android.graphics.Outline
import android.view.View
import android.view.ViewOutlineProvider
import android.os.Bundle
import android.provider.OpenableColumns
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import com.topcut.editor.project.Project
import com.topcut.editor.account.AccountProfile
import com.topcut.editor.account.AccountRepository
import androidx.activity.result.contract.ActivityResultContracts
import androidx.webkit.WebViewAssetLoader
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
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
import com.topcut.editor.project.EditorLayerJson
import com.topcut.editor.project.EditorLayerRules
import com.topcut.editor.effects.EffectRepository
import com.topcut.editor.effects.EffectSettings
import com.topcut.editor.effects.KeyframeTrack
import com.topcut.editor.effects.ClipEffect
import com.topcut.editor.timeline.TimelineMath

@OptIn(UnstableApi::class)
class MainActivity : ComponentActivity() {

    private val thumbnailCache = object : LruCache<String, String>(8 * 1024 * 1024) {
        override fun sizeOf(key: String, value: String): Int {
            return value.length * 2
        }
    }


    private lateinit var webView: WebView
    private lateinit var root: FrameLayout
    private lateinit var playerView: PlayerView
    private lateinit var player: ExoPlayer
    private lateinit var projectRepository: ProjectRepository
    private lateinit var mediaRepository: MediaRepository
    private lateinit var effectRepository: EffectRepository
    private lateinit var accountRepository: AccountRepository

    private var nativeProjects by mutableStateOf<List<Project>>(emptyList())
    private var nativeMedia by mutableStateOf<List<ImportedMedia>>(emptyList())
    private var nativeAccount by mutableStateOf(AccountProfile.legacyGuest())
    private var nativeAccounts by mutableStateOf<List<AccountProfile>>(listOf(AccountProfile.legacyGuest()))
    private var nativeDestination by mutableStateOf(NativeDestination.HOME)
    private var pendingEditorProject: Project? = null
    private var nativeEditorProject by mutableStateOf<Project?>(null)
    private var nativePreviewPositionMs by mutableStateOf(0L)
    private var nativePreviewDurationMs by mutableStateOf(0L)
    private var nativeExportProgress by mutableStateOf(-1)
    private var nativeExportStatus by mutableStateOf("")
    private var webViewReady = false
    private var googleSignInInProgress = false

    @Volatile private var previewDuration = 0L
    @Volatile private var previewPosition = 0L
    private var timelinePreviewActive = false
    private var previewClipDurationsMs: List<Long> = emptyList()
    private var previewClipStartsMs: List<Long> = emptyList()
    private var previewCurrentClipIndex = -1
    private var previewGapEndMs: Long? = null
    private var previewGapStartPositionMs = 0L
    private var previewGapStartedElapsedMs = 0L
    private var previewGapRunnable: Runnable? = null
    private var timelinePreviewWantsPlayback = false
    private var activeExportTransformer: Transformer? = null
    private var activeExportOutput: File? = null
    @Volatile private var exportSaving = false
    private val exportProgressHandler = Handler(Looper.getMainLooper())
    private val exportProgressRunnable = object : Runnable {
        override fun run() {
            val transformer = activeExportTransformer ?: return
            try {
                val holder = ProgressHolder()
                if (transformer.getProgress(holder) == Transformer.PROGRESS_STATE_AVAILABLE) {
                    notifyExportProgress(holder.progress.coerceIn(0, 100))
                }
            } catch (_: Exception) {}
            if (activeExportTransformer != null) {
                exportProgressHandler.postDelayed(this, 500L)
            }
        }
    }

    @Volatile
    private var activityDestroyed = false

    private val previewCacheRunnable = object : Runnable {
        override fun run() {
            if (activityDestroyed) return

            if (::player.isInitialized) {
                try {
                    if (timelinePreviewActive &&
                        previewClipDurationsMs.isNotEmpty() &&
                        previewClipStartsMs.size == previewClipDurationsMs.size) {
                        previewDuration = previewClipStartsMs.indices.maxOfOrNull {
                            previewClipStartsMs[it] + previewClipDurationsMs[it]
                        } ?: 0L

                        val gapEnd = previewGapEndMs
                        if (gapEnd != null) {
                            if (timelinePreviewWantsPlayback) {
                                val elapsed = (SystemClock.elapsedRealtime() -
                                    previewGapStartedElapsedMs).coerceAtLeast(0L)
                                previewPosition = (previewGapStartPositionMs + elapsed)
                                    .coerceAtMost(gapEnd)
                            }
                        } else {
                            val index = player.currentMediaItemIndex.coerceIn(
                                0, previewClipDurationsMs.lastIndex
                            )
                            previewPosition = TimelineMath.timelinePositionForPlayer(
                                previewClipStartsMs,
                                previewClipDurationsMs,
                                index,
                                player.currentPosition.coerceAtLeast(0L)
                            )
                        }
                    } else {
                        previewPosition = player.currentPosition.coerceAtLeast(0L)
                        previewDuration =
                            player.duration.takeIf { it > 0L } ?: 0L
                    }
                } catch (_: Exception) {}
            }
            nativePreviewPositionMs = previewPosition
            nativePreviewDurationMs = previewDuration
            exportProgressHandler.postDelayed(this, 100L)
        }
    }

    private fun clearPreviewGap() {
        previewGapRunnable?.let(exportProgressHandler::removeCallbacks)
        previewGapRunnable = null
        previewGapEndMs = null
    }

    private fun schedulePreviewGapResume() {
        val gapEnd = previewGapEndMs ?: return
        previewGapRunnable?.let(exportProgressHandler::removeCallbacks)

        val remainingMs = (gapEnd - previewPosition).coerceAtLeast(0L)
        previewGapStartPositionMs = previewPosition
        previewGapStartedElapsedMs = SystemClock.elapsedRealtime()

        val task = Runnable {
            if (!timelinePreviewActive || previewGapEndMs != gapEnd) {
                return@Runnable
            }
            previewPosition = gapEnd
            previewGapEndMs = null
            previewGapRunnable = null
            playerView.visibility = android.view.View.VISIBLE
            if (timelinePreviewWantsPlayback) player.play()
        }
        previewGapRunnable = task
        exportProgressHandler.postDelayed(task, remainingMs)
    }

    private fun beginPreviewGap(
        gapStartMs: Long,
        gapEndMs: Long,
        positionMs: Long,
        shouldResume: Boolean
    ) {
        clearPreviewGap()
        previewGapEndMs = gapEndMs
        previewPosition = positionMs.coerceIn(gapStartMs, gapEndMs)
        timelinePreviewWantsPlayback = shouldResume
        playerView.visibility = android.view.View.GONE
        if (shouldResume) schedulePreviewGapResume()
    }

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
                val mimeType = contentResolver.getType(uri) ?: "unknown"
                put("uri", uri.toString())
                put("name", getFileName(uri))
                put("mimeType", mimeType)
                put("size", getFileSize(uri))
                put("durationMs", getMediaDurationMs(uri, mimeType))
            })
        }

        if (::mediaRepository.isInitialized) mediaRepository.save(mediaArray)
        if (::projectRepository.isInitialized) refreshNativeState()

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

        accountRepository = AccountRepository(this)
        accountRepository.migrateLegacyGuestData()
        nativeAccounts = accountRepository.listAccounts()
        nativeAccount = accountRepository.activeAccount()
        bindRepositoriesForAccount(nativeAccount)

        player = ExoPlayer.Builder(this).build()
        player.setVideoEffects(emptyList())
        player.addListener(object : Player.Listener {
            override fun onMediaItemTransition(
                mediaItem: MediaItem?,
                reason: Int
            ) {
                if (!timelinePreviewActive ||
                    reason != Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) return

                val nextIndex = player.currentMediaItemIndex
                val previousIndex = previewCurrentClipIndex
                if (nextIndex < 0 || previousIndex < 0 ||
                    nextIndex <= previousIndex ||
                    nextIndex >= previewClipStartsMs.size) {
                    previewCurrentClipIndex = nextIndex
                    return
                }

                val previousEnd = previewClipStartsMs[previousIndex] +
                    previewClipDurationsMs[previousIndex]
                val nextStart = previewClipStartsMs[nextIndex]
                previewCurrentClipIndex = nextIndex
                applyTimelineClipEffect(nextIndex)

                if (nextStart > previousEnd) {
                    player.pause()
                    beginPreviewGap(
                        previousEnd,
                        nextStart,
                        previousEnd,
                        shouldResume = true
                    )
                }
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_ENDED &&
                    timelinePreviewActive &&
                    previewClipStartsMs.isNotEmpty() &&
                    previewClipStartsMs.size == previewClipDurationsMs.size) {
                    val last = previewClipStartsMs.lastIndex
                    previewPosition = previewClipStartsMs[last] +
                        previewClipDurationsMs[last]
                    timelinePreviewWantsPlayback = false
                    clearPreviewGap()
                }
            }
        })
        exportProgressHandler.post(previewCacheRunnable)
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
                override fun onPageFinished(view: WebView?, url: String?) {
                    super.onPageFinished(view, url)
                    webViewReady = true
                    flushPendingEditorProject()
                }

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

        refreshNativeState()
        setContent {
            TopCutNativeApp(
                projects = nativeProjects,
                mediaItems = nativeMedia,
                currentAccount = nativeAccount,
                accounts = nativeAccounts,
                destination = nativeDestination,
                editorView = root,
                onNavigate = { page -> nativeDestination = page },
                onCreateProject = { name ->
                    try {
                        val project = projectRepository.create(name)
                        refreshNativeState()
                        openNativeEditor(project)
                    } catch (error: Exception) {
                        android.widget.Toast.makeText(this, error.message ?: "Project creation failed", android.widget.Toast.LENGTH_LONG).show()
                    }
                },
                onOpenProject = { project -> openNativeEditor(project) },
                onRenameProject = { project, name ->
                    try {
                        projectRepository.rename(project.id, name)
                        refreshNativeState()
                    } catch (error: Exception) {
                        android.widget.Toast.makeText(this, error.message ?: "Rename failed", android.widget.Toast.LENGTH_SHORT).show()
                    }
                },
                onDuplicateProject = { project ->
                    TopCutBridge().duplicateProject(project.id)
                    refreshNativeState()
                },
                onDeleteProject = { project ->
                    if (TopCutBridge().deleteProject(project.id)) refreshNativeState()
                    else android.widget.Toast.makeText(this, "Could not delete project", android.widget.Toast.LENGTH_SHORT).show()
                },
                onImportMedia = { mediaPicker.launch(arrayOf("image/*", "video/*", "audio/*")) },
                onCreateGuestWorkspace = { name ->
                    try {
                        val created = accountRepository.createGuestWorkspace(name)
                        activateAccount(created.id)
                    } catch (error: Exception) {
                        android.widget.Toast.makeText(this, error.message ?: "Workspace creation failed", android.widget.Toast.LENGTH_LONG).show()
                    }
                },
                onSwitchAccount = { accountId ->
                    try {
                        if (!activateAccount(accountId)) {
                            android.widget.Toast.makeText(this, "Workspace is unavailable", android.widget.Toast.LENGTH_SHORT).show()
                        }
                    } catch (error: Exception) {
                        android.widget.Toast.makeText(this, error.message ?: "Could not switch workspace", android.widget.Toast.LENGTH_LONG).show()
                    }
                },
                onGoogleSignInRequest = { requestGoogleSignIn() },
                onClearCache = { TopCutBridge().clearTemporaryCache() },
                onCloseEditor = { closeNativeEditor() },
                editorProject = nativeEditorProject,
                previewView = playerView,
                previewPositionMs = nativePreviewPositionMs,
                previewDurationMs = nativePreviewDurationMs,
                exportProgress = nativeExportProgress,
                exportStatus = nativeExportStatus,
                onSaveEditorProject = { project ->
                    try {
                        projectRepository.save(project)
                        nativeEditorProject = project
                        refreshNativeState()
                        true
                    } catch (_: Exception) { false }
                },
                onPreviewTimeline = { project ->
                    val loaded = TopCutBridge().loadTimelinePreview(org.json.JSONArray().apply {
                        project.clips.forEach { put(org.json.JSONObject(it.toString())) }
                    }.toString())
                    if (loaded) applyTimelineClipEffect(0)
                    loaded
                },
                onTogglePreview = { shouldPlay ->
                    if (shouldPlay) TopCutBridge().playPreview() else TopCutBridge().pausePreview()
                },
                onSeekPreview = { positionMs -> TopCutBridge().seekTimelinePreview(positionMs) },
                onLoadClipEffect = { clipId ->
                    effectRepository.load(nativeEditorProject?.id.orEmpty(), clipId)?.settings ?: EffectSettings()
                },
                onSaveClipEffect = { clipId, settings ->
                    val projectId = nativeEditorProject?.id.orEmpty()
                    val old = effectRepository.load(projectId, clipId)
                    effectRepository.save(projectId, ClipEffect(clipId, settings, old?.keyframes ?: KeyframeTrack()))
                },
                onApplyPreviewEffect = { settings -> updatePreviewEffects(settings.toJson()) },
                onExportProject = { project, outputHeight, outputFps, bitrate ->
                    val config = org.json.JSONObject()
                        .put("projectId", project.id)
                        .put("width", (outputHeight * project.width.toFloat() / project.height).toInt().coerceAtLeast(128))
                        .put("height", outputHeight)
                        .put("fps", outputFps)
                        .put("bitrate", bitrate)
                        .put("format", "mp4")
                    exportTimeline(org.json.JSONArray().apply {
                        project.clips.forEach { put(org.json.JSONObject(it.toString())) }
                    }.toString(), config.toString())
                }
            )
        }
    }


    private fun requestGoogleSignIn() {
        if (googleSignInInProgress) return
        googleSignInInProgress = true

        lifecycleScope.launch {
            try {
                // This callback is invoked by an explicit "Sign in with Google" button.
                // Use Google's dedicated button flow so users can choose an account even
                // when Credential Manager's account bottom sheet has no eligible entries.
                val signInOption = GetSignInWithGoogleOption.Builder(
                    getString(R.string.topcut_web_client_id)
                ).build()
                val request = GetCredentialRequest.Builder()
                    .addCredentialOption(signInOption)
                    .build()
                val credentialResult = CredentialManager.create(this@MainActivity)
                    .getCredential(this@MainActivity, request)
                val credential = credentialResult.credential

                if (credential !is CustomCredential ||
                    credential.type != GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
                    googleSignInInProgress = false
                    android.widget.Toast.makeText(
                        this@MainActivity,
                        "Google tidak mengembalikan kredensial yang valid.",
                        android.widget.Toast.LENGTH_LONG
                    ).show()
                    return@launch
                }

                val googleToken = GoogleIdTokenCredential.createFrom(credential.data)
                val firebaseCredential = GoogleAuthProvider.getCredential(googleToken.idToken, null)
                FirebaseAuth.getInstance()
                    .signInWithCredential(firebaseCredential)
                    .addOnCompleteListener(this@MainActivity) { task ->
                        googleSignInInProgress = false
                        if (!task.isSuccessful) {
                            android.widget.Toast.makeText(
                                this@MainActivity,
                                "Login Google gagal: ${task.exception?.localizedMessage ?: "coba lagi."}",
                                android.widget.Toast.LENGTH_LONG
                            ).show()
                            return@addOnCompleteListener
                        }

                        val user = task.result?.user
                        if (user == null) {
                            android.widget.Toast.makeText(
                                this@MainActivity,
                                "Firebase tidak mengembalikan profil akun.",
                                android.widget.Toast.LENGTH_LONG
                            ).show()
                            return@addOnCompleteListener
                        }

                        try {
                            val profile = accountRepository.getOrCreateGoogleWorkspace(
                                firebaseUid = user.uid,
                                displayName = user.displayName,
                                email = user.email
                            )
                            if (activateAccount(profile.id)) {
                                android.widget.Toast.makeText(
                                    this@MainActivity,
                                    "Berhasil masuk sebagai ${profile.displayName}.",
                                    android.widget.Toast.LENGTH_SHORT
                                ).show()
                            } else {
                                android.widget.Toast.makeText(
                                    this@MainActivity,
                                    "Akun terverifikasi, tetapi workspace tidak dapat dibuka.",
                                    android.widget.Toast.LENGTH_LONG
                                ).show()
                            }
                        } catch (error: Exception) {
                            android.widget.Toast.makeText(
                                this@MainActivity,
                                error.localizedMessage ?: "Workspace Google gagal disiapkan.",
                                android.widget.Toast.LENGTH_LONG
                            ).show()
                        }
                    }
            } catch (error: GetCredentialCancellationException) {
                googleSignInInProgress = false
                showGoogleSignInDiagnostic(error, "Credential Manager")
            } catch (error: Exception) {
                googleSignInInProgress = false
                showGoogleSignInDiagnostic(error, "Google Sign-In")
            }
        }
    }

    private fun showGoogleSignInDiagnostic(error: Throwable, stage: String) {
        // Keep diagnostics useful on devices where third-party app Logcat access is restricted.
        // Never include credential payloads or Google/Firebase ID tokens in this report.
        android.util.Log.e("TopCutGoogleAuth", "$stage failed: ${error.javaClass.name}", error)

        val causes = generateSequence(error as Throwable?) { it.cause }
            .take(5)
            .mapIndexed { index, cause ->
                val message = cause.message?.takeIf { it.isNotBlank() } ?: "(tanpa pesan)"
                "${index + 1}. ${cause.javaClass.name}: $message"
            }
            .joinToString("\n")

        val stack = error.stackTrace
            .take(6)
            .joinToString("\n") { "at $it" }

        val diagnostic = """
            Tahap: $stage
            Exception: ${error.javaClass.name}

            Rantai error:
            $causes

            Lokasi kode:
            $stack
        """.trimIndent().take(2400)

        android.app.AlertDialog.Builder(this)
            .setTitle("Diagnostik Google Sign-In")
            .setMessage(diagnostic)
            .setPositiveButton("Tutup", null)
            .setNeutralButton("Salin detail") { _, _ ->
                val clipboard = getSystemService(android.content.Context.CLIPBOARD_SERVICE)
                    as android.content.ClipboardManager
                clipboard.setPrimaryClip(
                    android.content.ClipData.newPlainText("TopCut Google Sign-In diagnostic", diagnostic)
                )
                android.widget.Toast.makeText(
                    this,
                    "Detail diagnostik disalin.",
                    android.widget.Toast.LENGTH_SHORT
                ).show()
            }
            .show()
    }

    private fun bindRepositoriesForAccount(account: AccountProfile) {
        projectRepository = ProjectRepository(this, account.id)
        mediaRepository = MediaRepository(this, account.id)
        effectRepository = EffectRepository(this, account.id)
    }

    private fun activateAccount(accountId: String): Boolean {
        val selected = accountRepository.switchAccount(accountId) ?: return false

        pendingEditorProject = null
        if (::player.isInitialized) {
            try {
                clearPreviewGap()
                timelinePreviewActive = false
                timelinePreviewWantsPlayback = false
                player.stop()
                player.clearMediaItems()
            } catch (_: Exception) {}
        }

        bindRepositoriesForAccount(selected)
        nativeAccount = selected
        nativeAccounts = accountRepository.listAccounts()
        nativeDestination = NativeDestination.HOME
        synchronized(thumbnailCache) { thumbnailCache.evictAll() }

        // Reload the trusted local editor page so no previous workspace's in-memory
        // project or media state remains attached after a workspace switch.
        if (::webView.isInitialized) {
            webView.post {
                if (!isFinishing && !isDestroyed) {
                    webView.loadUrl("https://$APP_ASSET_HOST/assets/web/index.html")
                }
            }
        }
        refreshNativeState()
        return true
    }

    private fun refreshNativeState() {
        if (::projectRepository.isInitialized) nativeProjects = projectRepository.list()
        if (::mediaRepository.isInitialized) {
            val items = mediaRepository.load()
            nativeMedia = (0 until items.length()).mapNotNull { index ->
                val item = items.optJSONObject(index) ?: return@mapNotNull null
                val uri = item.optString("uri", "")
                if (uri.isBlank()) return@mapNotNull null
                ImportedMedia(
                    uri = uri,
                    name = item.optString("name", "Untitled media"),
                    mimeType = item.optString("mimeType", "application/octet-stream"),
                    size = item.optLong("size", 0L).coerceAtLeast(0L),
                    durationMs = item.optLong("durationMs", 0L).coerceAtLeast(0L)
                )
            }
        }
    }

    private fun openNativeEditor(project: Project) {
        pendingEditorProject = null
        nativeEditorProject = projectRepository.load(project.id) ?: project
        if (::root.isInitialized && ::playerView.isInitialized) {
            (playerView.parent as? android.view.ViewGroup)?.removeView(playerView)
        }
        nativeDestination = NativeDestination.EDITOR
        nativeEditorProject?.let { project ->
            val loaded = TopCutBridge().loadTimelinePreview(org.json.JSONArray().apply {
                project.clips.forEach { clip -> put(org.json.JSONObject(clip.toString())) }
            }.toString())
            if (loaded) applyTimelineClipEffect(0)
        }
    }

    private fun flushPendingEditorProject() {
        val project = pendingEditorProject ?: return
        if (!webViewReady || !::webView.isInitialized) return
        pendingEditorProject = null
        val json = project.toJson().toString()
        webView.post {
            if (!isFinishing && !isDestroyed) {
                webView.evaluateJavascript("window.openEditor && window.openEditor($json);", null)
            }
        }
    }

    private fun closeNativeEditor() {
        if (::player.isInitialized) {
            player.pause()
            player.clearMediaItems()
            player.setVideoEffects(emptyList())
        }
        if (::playerView.isInitialized && ::root.isInitialized) {
            (playerView.parent as? android.view.ViewGroup)?.removeView(playerView)
            root.addView(playerView, FrameLayout.LayoutParams(1, 1))
            playerView.visibility = android.view.View.GONE
        }
        nativeEditorProject = null
        pendingEditorProject = null
        nativeDestination = NativeDestination.HOME
        refreshNativeState()
    }

    private fun onLegacyEditorClosed() {
        pendingEditorProject = null
        nativeDestination = NativeDestination.HOME
        refreshNativeState()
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
        if (!::player.isInitialized) return
        val wasPlaying = player.isPlaying || timelinePreviewWantsPlayback
        val itemIndex = player.currentMediaItemIndex
        val itemPosition = player.currentPosition.coerceAtLeast(0L)
        val isInGap = timelinePreviewActive && previewGapEndMs != null
        try {
            // Reconfigure the effect graph while paused, then restore the exact
            // player item/position and playback intent. This avoids mutating the
            // active frame-processing graph during a running playback callback.
            player.pause()
            player.setVideoEffects(buildVideoEffects(settings))
            if (!isInGap && itemIndex >= 0 && itemIndex < player.mediaItemCount) {
                player.seekTo(itemIndex, itemPosition)
            }
            if (wasPlaying && !isInGap) player.play()
        } catch (_: Exception) {
            // A device that cannot initialize an effect keeps the previous frame pipeline.
            if (wasPlaying && !isInGap) {
                try { player.play() } catch (_: Exception) {}
            }
        }
    }

    private fun applyTimelineClipEffect(index: Int) {
        val project = nativeEditorProject ?: return
        val videoClips = project.clips.filter {
            it.optString("track") == "video" &&
                it.optString("mimeType").startsWith("video/") &&
                it.optString("uri").isNotBlank()
        }.sortedBy { it.optLong("startUs", 0L) }
        val clip = videoClips.getOrNull(index) ?: return
        val settings = effectRepository.load(project.id, clip.optString("id"))?.settings
            ?: EffectSettings()
        updatePreviewEffects(settings.toJson())
    }

    private fun updatePlayerBounds(x: Float, y: Float, width: Float, height: Float) {
        val density = resources.displayMetrics.density
        val left = (x * density).toInt()
        val top = (y * density).toInt()
        val w = (width * density).toInt()
        val h = (height * density).toInt()

        if (w <= 0 || h <= 0 ||
            (timelinePreviewActive && previewGapEndMs != null)) {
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

    private fun getMediaDurationMs(uri: Uri, mimeType: String): Long {
        if (!mimeType.startsWith("video/") &&
            !mimeType.startsWith("audio/")) return 0L

        val retriever = MediaMetadataRetriever()

        return try {
            retriever.setDataSource(this, uri)
            retriever.extractMetadata(
                MediaMetadataRetriever.METADATA_KEY_DURATION
            )?.toLongOrNull()?.coerceAtLeast(0L) ?: 0L
        } catch (_: Exception) {
            0L
        } finally {
            try {
                retriever.release()
            } catch (_: Exception) {}
        }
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


    private fun notifyExportProgress(progress: Int) {
        nativeExportProgress = progress.coerceIn(0, 100)
        nativeExportStatus = if (progress >= 100) "Finalizing export…" else "Exporting video…"
        if (!::webView.isInitialized) return
        webView.post {
            if (!isFinishing && !isDestroyed) {
                webView.evaluateJavascript(
                    "window.onTopCutExportProgress && window.onTopCutExportProgress(" + progress + ");",
                    null
                )
            }
        }
    }

    private fun notifyExportSaving() {
        nativeExportStatus = "Saving video to gallery…"
        if (!::webView.isInitialized) return
        webView.post {
            if (!isFinishing && !isDestroyed) {
                webView.evaluateJavascript(
                    "window.onTopCutExportSaving && window.onTopCutExportSaving();",
                    null
                )
            }
        }
    }

    private fun notifyExportFinished(success: Boolean, message: String) {
        nativeExportProgress = -1
        nativeExportStatus = message
        runOnUiThread {
            android.widget.Toast.makeText(this, message, android.widget.Toast.LENGTH_LONG).show()
        }
        if (!::webView.isInitialized) return
        val json = JSONObject().put("success", success).put("message", message)
        webView.post {
            if (!isFinishing && !isDestroyed) {
                webView.evaluateJavascript(
                    "window.onTopCutExportFinished && window.onTopCutExportFinished(" + json.toString() + ");",
                    null
                )
            }
        }
    }

    private fun saveExportToMediaStore(source: File, displayName: String, format: String): String {
        val audioOnly = format == "m4a"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val collection = if (audioOnly) MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
                else MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            val values = ContentValues().apply {
                put(if (audioOnly) MediaStore.Audio.Media.DISPLAY_NAME else MediaStore.Video.Media.DISPLAY_NAME, displayName)
                put(if (audioOnly) MediaStore.Audio.Media.MIME_TYPE else MediaStore.Video.Media.MIME_TYPE,
                    if (audioOnly) "audio/mp4" else "video/mp4")
                put(if (audioOnly) MediaStore.Audio.Media.RELATIVE_PATH else MediaStore.Video.Media.RELATIVE_PATH,
                    if (audioOnly) Environment.DIRECTORY_MUSIC + "/TopCut"
                    else Environment.DIRECTORY_MOVIES + "/TopCut")
                put(if (audioOnly) MediaStore.Audio.Media.IS_PENDING else MediaStore.Video.Media.IS_PENDING, 1)
            }
            val uri = contentResolver.insert(collection, values)
                ?: throw IllegalStateException("Cannot create output media entry")
            try {
                contentResolver.openOutputStream(uri)?.use { output ->
                    source.inputStream().use { input -> input.copyTo(output) }
                } ?: throw IllegalStateException("Cannot open output stream")
                val completed = ContentValues().apply {
                    put(if (audioOnly) MediaStore.Audio.Media.IS_PENDING else MediaStore.Video.Media.IS_PENDING, 0)
                }
                contentResolver.update(uri, completed, null, null)
                return uri.toString()
            } catch (error: Exception) {
                contentResolver.delete(uri, null, null)
                throw error
            }
        }

        val directory = getExternalFilesDir(
            if (audioOnly) Environment.DIRECTORY_MUSIC else Environment.DIRECTORY_MOVIES
        ) ?: throw IllegalStateException("Output storage unavailable")
        if (!directory.exists()) directory.mkdirs()
        val destination = File(directory, displayName)
        source.inputStream().use { input ->
            destination.outputStream().use { output -> input.copyTo(output) }
        }
        return destination.absolutePath
    }

    private fun buildExportVideoEffects(
        projectId: String,
        clipId: String,
        localTimeMs: Long,
        width: Int,
        height: Int
    ): List<androidx.media3.common.Effect> {
        val saved = effectRepository.load(projectId, clipId)
        val settings = saved?.settings
        val keyframes = saved?.keyframes
        val brightness = keyframes?.valueAt("brightness", localTimeMs, settings?.brightness ?: 0f)
            ?: (settings?.brightness ?: 0f)
        val contrast = keyframes?.valueAt("contrast", localTimeMs, settings?.contrast ?: 100f)
            ?: (settings?.contrast ?: 100f)
        val saturation = keyframes?.valueAt("saturation", localTimeMs, settings?.saturation ?: 100f)
            ?: (settings?.saturation ?: 100f)
        val json = JSONObject()
            .put("brightness", brightness)
            .put("contrast", contrast)
            .put("saturation", saturation)
        return buildVideoEffects(json).toMutableList().apply {
            add(Presentation.createForWidthAndHeight(
                width, height, Presentation.LAYOUT_SCALE_TO_FIT
            ))
        }
    }

    private fun findCompatibleH264MaxBitrate(
        width: Int,
        height: Int,
        fps: Int
    ): Int {
        return try {
            MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
                .asSequence()
                .filter { it.isEncoder }
                .filter { info ->
                    info.supportedTypes.any {
                        it.equals(MimeTypes.VIDEO_H264, ignoreCase = true)
                    }
                }
                .mapNotNull { info ->
                    try {
                        val capabilities = info.getCapabilitiesForType(MimeTypes.VIDEO_H264)
                        val video = capabilities.videoCapabilities ?: return@mapNotNull null

                        if (video.areSizeAndRateSupported(
                                width,
                                height,
                                fps.toDouble()
                            )
                        ) {
                            video.bitrateRange.upper
                        } else {
                            null
                        }
                    } catch (_: Exception) {
                        null
                    }
                }
                .maxOrNull() ?: 0
        } catch (_: Exception) {
            0
        }
    }

    private fun exportTimeline(clipsJson: String, configJson: String): Boolean {
        if (activeExportTransformer != null || exportSaving) {
            notifyExportFinished(false, "An export is already running.")
            return false
        }

        val config = try { JSONObject(configJson) } catch (_: Exception) {
            notifyExportFinished(false, "Invalid export settings.")
            return false
        }
        val format = config.optString("format", "mp4").lowercase()
        if (format != "mp4" && format != "m4a") {
            notifyExportFinished(false, "Unsupported format. Choose MP4 or M4A.")
            return false
        }
        val audioOnly = format == "m4a"
        val projectId = config.optString("projectId", "")
        if (projectId.isBlank() || projectRepository.load(projectId) == null) {
            notifyExportFinished(false, "The active project could not be found.")
            return false
        }
        val width = config.optInt("width", 1920).coerceIn(128, 7680)
        val height = config.optInt("height", 1080).coerceIn(128, 7680)
        val fps = config.optInt("fps", 30).coerceIn(1, 240)
        val requestedBitrate = config.optInt("bitrate", 0).coerceAtLeast(0)
        var effectiveVideoBitrate = 0

        val videoEncoderSettings = if (!audioOnly) {
            val maximum = findCompatibleH264MaxBitrate(width, height, fps)

            if (maximum <= 0) {
                notifyExportFinished(
                    false,
                    "This device's H.264 encoder does not report support for ${width}x${height} at ${fps} FPS. Try a lower resolution or frame rate."
                )
                return false
            }

            effectiveVideoBitrate = if (requestedBitrate <= 0) {
                maximum
            } else {
                minOf(requestedBitrate, maximum)
            }

            VideoEncoderSettings.Builder()
                .setBitrate(effectiveVideoBitrate)
                .build()
        } else {
            null
        }

        val requestedName = config.optString("fileName", "TopCut_Export")
        val extension = if (audioOnly) ".m4a" else ".mp4"
        val baseName = requestedName.replace(Regex("[^a-zA-Z0-9._-]"), "_")
            .substringBeforeLast('.', requestedName).ifBlank { "TopCut_Export" }
        val safeName = baseName + extension
        val output = File(cacheDir, "topcut_export_" + System.currentTimeMillis() + ".mp4")
        val sequences = mutableListOf<EditedMediaItemSequence>()
        var estimatedTimelineDurationUs = 0L

        try {
            val array = JSONArray(clipsJson)
            val clipsByTrack = linkedMapOf(
                "video" to mutableListOf<JSONObject>(),
                "video2" to mutableListOf<JSONObject>(),
                "audio" to mutableListOf<JSONObject>()
            )

            for (i in 0 until array.length()) {
                val clip = array.optJSONObject(i) ?: continue
                val track = clip.optString("track", "")
                val mime = clip.optString("mimeType", "")
                val isVideoSource = mime.startsWith("video/")
                val isAudioSource = mime.startsWith("audio/")
                if (track !in clipsByTrack || (!isVideoSource && !isAudioSource)) continue
                if ((track == "video" || track == "video2") && !isVideoSource) continue

                val uriString = clip.optString("uri", "")
                if (uriString.isBlank()) continue
                val durationUs = clip.optLong("durationUs", 0L)
                if (durationUs <= 0L) continue
                clipsByTrack.getValue(track).add(clip)
            }

            // A sequence represents one timeline track. Items inside it are sequential;
            // separate sequences are composed in parallel (VIDEO 2 overlays VIDEO 1).
            for (track in listOf("video", "video2", "audio")) {
                val trackClips = clipsByTrack.getValue(track)
                    .sortedBy { it.optLong("startUs", 0L).coerceAtLeast(0L) }
                if (trackClips.isEmpty()) continue

                val sequenceBuilder = EditedMediaItemSequence.Builder()
                var trackCursorUs = 0L

                for (clip in trackClips) {
                    val uriString = clip.optString("uri", "")
                    val startUs = clip.optLong("startUs", 0L).coerceAtLeast(0L)
                    val sourceStartUs = clip.optLong("sourceStartUs", 0L).coerceAtLeast(0L)
                    val durationUs = clip.optLong("durationUs", 0L).coerceAtLeast(0L)
                    if (durationUs <= 0L) continue

                    if (startUs < trackCursorUs) {
                        throw IllegalArgumentException(
                            "Clips overlap on ${track.uppercase()} . Move one clip so clips on the same track do not overlap."
                        )
                    }
                    if (startUs > trackCursorUs) {
                        sequenceBuilder.addGap(startUs - trackCursorUs)
                    }

                    estimatedTimelineDurationUs = maxOf(
                        estimatedTimelineDurationUs,
                        startUs + durationUs
                    )

                    val clipId = clip.optString("id", "")
                    val isVideoSource = clip.optString("mimeType", "").startsWith("video/")
                    val savedEffect = if (!audioOnly && isVideoSource) {
                        effectRepository.load(projectId, clipId)
                    } else null
                    val durationMs = durationUs / 1000L
                    val audioSettings = clip.optJSONObject("audioSettings") ?: JSONObject()
                    val muted = audioSettings.optBoolean("muted", false)
                    val sourceHasVideo = clip.optString("mimeType", "").startsWith("video/")
                    if (muted && (audioOnly || track == "audio" || !sourceHasVideo)) {
                        trackCursorUs = startUs + durationUs
                        continue
                    }
                    val boundaries = mutableListOf(0L, durationMs)
                    if (savedEffect != null) {
                        savedEffect.keyframes.all().forEach { frame ->
                            if (frame.timeMs > 0L && frame.timeMs < durationMs) {
                                boundaries.add(frame.timeMs)
                            }
                        }
                    }

                    val sortedBoundaries = boundaries.distinct().sorted()
                    for (segmentIndex in 0 until sortedBoundaries.size - 1) {
                        val segmentStartMs = sortedBoundaries[segmentIndex]
                        val segmentEndMs = sortedBoundaries[segmentIndex + 1]
                        if (segmentEndMs <= segmentStartMs) continue

                        val media = MediaItem.Builder()
                            .setUri(Uri.parse(uriString))
                            .setClippingConfiguration(
                                MediaItem.ClippingConfiguration.Builder()
                                    .setStartPositionMs(sourceStartUs / 1000L + segmentStartMs)
                                    .setEndPositionMs(sourceStartUs / 1000L + segmentEndMs)
                                    .build()
                            )
                            .build()
                        val sampleTimeMs = (segmentStartMs + segmentEndMs) / 2L
                        val videoEffects = if (!audioOnly && isVideoSource) {
                            buildExportVideoEffects(
                                projectId, clipId, sampleTimeMs, width, height
                            )
                        } else emptyList()
                        val editedBuilder = EditedMediaItem.Builder(media)
                            .setRemoveVideo(audioOnly || track == "audio")
                            .setRemoveAudio(muted && !audioOnly)
                            .setEffects(Effects(emptyList(), videoEffects))
                        if (!audioOnly && isVideoSource) editedBuilder.setFrameRate(fps)
                        sequenceBuilder.addItem(editedBuilder.build())
                    }

                    trackCursorUs = startUs + durationUs
                }

                val sequence = sequenceBuilder.build()
                if (sequence.editedMediaItems.isNotEmpty()) sequences.add(sequence)
            }
        } catch (error: Exception) {
            output.delete()
            notifyExportFinished(false, "Could not prepare timeline: " + error.message)
            return false
        }

        if (sequences.isEmpty()) {
            output.delete()
            notifyExportFinished(false,
                if (audioOnly) "No audio-capable clips found. Add source video with audio or clips on AUDIO 1."
                else "No video clips found on VIDEO 1 or VIDEO 2.")
            return false
        }

        if (!audioOnly && estimatedTimelineDurationUs > 0L) {
            val reserveBytes = 128L * 1024L * 1024L
            val estimatedOutputBytes = (
                effectiveVideoBitrate.toDouble() *
                estimatedTimelineDurationUs.toDouble() /
                8_000_000.0 * 2.2
            ).toLong().coerceAtLeast(0L)

            val requiredFreeBytes = estimatedOutputBytes
                .coerceAtMost(Long.MAX_VALUE - reserveBytes) + reserveBytes

            val availableBytes = try {
                StatFs(cacheDir.absolutePath).availableBytes
            } catch (_: Exception) {
                0L
            }

            if (availableBytes < requiredFreeBytes) {
                output.delete()
                val requiredMb = requiredFreeBytes / (1024L * 1024L)
                val availableMb = availableBytes / (1024L * 1024L)
                notifyExportFinished(
                    false,
                    "Not enough free storage. Estimated requirement: " +
                    "${requiredMb} MB; available: ${availableMb} MB. " +
                    "Free storage or choose a lower bitrate/resolution."
                )
                return false
            }
        }

        return try {
            val compositionBuilder = Composition.Builder(sequences)
            if (audioOnly) compositionBuilder.experimentalSetForceAudioTrack(true)
            val composition = compositionBuilder.build()
            val transformerBuilder = Transformer.Builder(this)
                .setAudioMimeType(MimeTypes.AUDIO_AAC)
                .addListener(object : Transformer.Listener {
                    override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                        exportProgressHandler.removeCallbacks(exportProgressRunnable)
                        if (exportSaving) return
                        exportSaving = true
                        notifyExportSaving()
                        Thread({
                            var saveError: Exception? = null
                            try {
                                saveExportToMediaStore(output, safeName, format)
                            } catch (error: Exception) {
                                saveError = error
                            }
                            runOnUiThread {
                                output.delete()
                                activeExportTransformer = null
                                activeExportOutput = null
                                exportSaving = false
                                if (saveError == null) {
                                    notifyExportProgress(100)
                                    notifyExportFinished(
                                        true,
                                        if (audioOnly) {
                                            "M4A export complete. Saved to Music/TopCut."
                                        } else {
                                            "MP4 export complete. Saved to Movies/TopCut. Encoder bitrate: ${effectiveVideoBitrate / 1_000_000} Mbps."
                                        }
                                    )
                                } else {
                                    notifyExportFinished(
                                        false,
                                        "Render finished, but saving failed: " + saveError?.message
                                    )
                                }
                            }
                        }, "TopCut-MediaStore-Save").start()
                    }

                    override fun onError(
                        composition: Composition,
                        exportResult: ExportResult,
                        exportException: ExportException
                    ) {
                        exportProgressHandler.removeCallbacks(exportProgressRunnable)
                        if (exportSaving) return
                        activeExportTransformer = null
                        activeExportOutput = null
                        output.delete()
                        notifyExportFinished(false,
                            "Export failed: " + (exportException.message ?: "Unsupported media or codec."))
                    }
                })
            if (!audioOnly) {
                transformerBuilder.setVideoMimeType(MimeTypes.VIDEO_H264)

                val settings = videoEncoderSettings
                    ?: throw IllegalStateException("Video encoder settings are missing.")

                transformerBuilder.setEncoderFactory(
                    DefaultEncoderFactory.Builder(this)
                        .setRequestedVideoEncoderSettings(settings)
                        .setEnableFallback(false)
                        .build()
                )
            }

            val transformer = transformerBuilder.build()
            activeExportTransformer = transformer
            activeExportOutput = output
            transformer.start(composition, output.absolutePath)
            exportProgressHandler.removeCallbacks(exportProgressRunnable)
            exportProgressHandler.post(exportProgressRunnable)
            notifyExportProgress(0)
            true
        } catch (error: Exception) {
            exportProgressHandler.removeCallbacks(exportProgressRunnable)
            activeExportTransformer = null
            activeExportOutput = null
            output.delete()
            notifyExportFinished(false, "Could not start export: " + error.message)
            false
        }
    }

    private fun cancelTimelineExport() {
        if (exportSaving) {
            notifyExportSaving()
            return
        }
        val transformer = activeExportTransformer ?: return
        exportProgressHandler.removeCallbacks(exportProgressRunnable)
        activeExportTransformer = null
        try { transformer.cancel() } catch (_: Exception) {}
        activeExportOutput?.delete()
        activeExportOutput = null
        notifyExportFinished(false, "Export cancelled.")
    }

    inner class TopCutBridge {
        @JavascriptInterface
        fun notifyEditorClosed() {
            runOnUiThread { onLegacyEditorClosed() }
        }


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
                if (project != null) {
                    val source = projectRepository.load(id)
                    val idMap = source?.clips.orEmpty().zip(project.clips)
                        .mapNotNull { (oldClip, newClip) ->
                            val oldId = oldClip.optString("id", "")
                            val newId = newClip.optString("id", "")
                            if (oldId.isNotBlank() && newId.isNotBlank()) oldId to newId else null
                        }.toMap()
                    if (!effectRepository.copyProjectEffects(id, project.id, idMap)) {
                        projectRepository.delete(project.id)
                        return JSONObject().put("ok", false)
                            .put("error", "Could not copy project effects").toString()
                    }
                }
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
                val deleted = projectRepository.delete(id)
                if (deleted) effectRepository.deleteProject(id)
                deleted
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
                val seenIds = HashSet<String>()

                for (index in 0 until incoming.length()) {
                    val incomingClip = incoming.optJSONObject(index) ?: return false
                    val clip = EditorLayerJson.normalizeClip(incomingClip)
                    val id = clip.optString("id")
                    val uri = clip.optString("uri")
                    val track = clip.optString("track")
                    val startUs = clip.optLong("startUs", 0L)
                    val sourceStartUs = clip.optLong("sourceStartUs", 0L)
                    val durationUs = clip.optLong("durationUs", 0L)
                    val sourceDurationUs = clip.optLong("sourceDurationUs", 0L)

                    if (id.isBlank() || (track != "text" && uri.isBlank())) return false
                    if (track == "text" && clip.optString("text").isBlank()) return false
                    if (!seenIds.add(id)) return false
                    if (track !in setOf("video", "video2", "audio", "text")) return false
                    if (!TimelineMath.isValidClipTiming(
                            startUs,
                            sourceStartUs,
                            durationUs,
                            sourceDurationUs
                        )) return false

                    clips.add(clip)
                }

                if (!EditorLayerRules.hasValidParentGraph(clips.map(EditorLayerJson::identity))) {
                    return false
                }
                project.clips = clips
                projectRepository.save(project)
                true
            } catch (_: Exception) {
                false
            }
        }

        @JavascriptInterface
        fun listMedia(): String {
            val items = mediaRepository.load()
            var changed = false

            for (index in 0 until items.length()) {
                val item = items.optJSONObject(index) ?: continue
                val uriString = item.optString("uri", "")
                val mimeType = item.optString("mimeType", "")

                if (uriString.isBlank()) continue
                if (!mimeType.startsWith("video/") &&
                    !mimeType.startsWith("audio/")) continue

                if (item.optLong("durationMs", 0L) <= 0L) {
                    val duration = getMediaDurationMs(
                        Uri.parse(uriString),
                        mimeType
                    )

                    if (duration > 0L) {
                        item.put("durationMs", duration)
                        changed = true
                    }
                }
            }

            if (changed) mediaRepository.save(items)
            return items.toString()
        }

        fun getMediaThumbnail(uri: String): String {
            synchronized(thumbnailCache) {
                thumbnailCache.get(uri)?.let { return it }
            }

            val thumbnail = createMediaThumbnail(uri)

            if (thumbnail.isNotEmpty()) {
                synchronized(thumbnailCache) {
                    thumbnailCache.put(uri, thumbnail)
                }
            }

            return thumbnail
        }

        fun renameMedia(uri: String, newName: String): Boolean {
            return try {
                val renamed = mediaRepository.rename(uri, newName)
                if (renamed) {
                    synchronized(thumbnailCache) {
                        thumbnailCache.remove(uri)
                    }
                }
                renamed
            } catch (_: Exception) {
                false
            }
        }

        fun removeMedia(uri: String): Boolean {
            return try {
                mediaRepository.remove(uri)

                synchronized(thumbnailCache) {
                    thumbnailCache.remove(uri)
                }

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
                    if (clip.optLong("startUs", 0L) < 0L) continue
                    clips.add(JSONObject(clip.toString()))
                }

                clips.sortBy { it.optLong("startUs", 0L) }
                if (clips.isEmpty()) return false

                val items = mutableListOf<MediaItem>()
                val starts = mutableListOf<Long>()
                val durations = mutableListOf<Long>()

                clips.forEach { clip ->
                    val sourceStartMs =
                        (clip.optLong("sourceStartUs", 0L) / 1000L).coerceAtLeast(0L)
                    val durationMs =
                        (clip.optLong("durationUs", 0L) / 1000L).coerceAtLeast(1L)
                    val timelineStartMs =
                        (clip.optLong("startUs", 0L) / 1000L).coerceAtLeast(0L)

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
                    starts.add(timelineStartMs)
                    durations.add(durationMs)
                }

                runOnUiThread {
                    try {
                        clearPreviewGap()
                        timelinePreviewActive = true
                        timelinePreviewWantsPlayback = false
                        previewCurrentClipIndex = 0
                        previewClipStartsMs = starts
                        previewClipDurationsMs = durations
                        previewDuration = starts.indices.maxOfOrNull {
                            starts[it] + durations[it]
                        } ?: 0L
                        previewPosition = starts.firstOrNull() ?: 0L
                        playerView.visibility = android.view.View.VISIBLE
                        player.setMediaItems(items, 0, 0L)
                        player.prepare()
                        player.playWhenReady = false
                    } catch (_: Exception) {
                        timelinePreviewActive = false
                        clearPreviewGap()
                        previewCurrentClipIndex = -1
                        previewClipStartsMs = emptyList()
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
                if (!timelinePreviewActive ||
                    previewClipDurationsMs.isEmpty() ||
                    previewClipStartsMs.size != previewClipDurationsMs.size) {
                    return@runOnUiThread
                }

                val shouldResume = timelinePreviewWantsPlayback || player.playWhenReady
                val target = TimelineMath.seekTarget(
                    previewClipStartsMs,
                    previewClipDurationsMs,
                    positionMs
                ) ?: return@runOnUiThread

                if (target.isGap) {
                    previewCurrentClipIndex = target.clipIndex
                    player.seekTo(target.clipIndex, 0L)
                    player.pause()
                    beginPreviewGap(
                        target.gapStartMs ?: 0L,
                        target.gapEndMs ?: target.timelinePositionMs,
                        target.timelinePositionMs,
                        shouldResume
                    )
                } else {
                    clearPreviewGap()
                    timelinePreviewWantsPlayback = shouldResume
                    previewCurrentClipIndex = target.clipIndex
                    previewPosition = target.timelinePositionMs
                    playerView.visibility = android.view.View.VISIBLE
                    player.seekTo(target.clipIndex, target.clipPositionMs)
                    if (shouldResume) player.play()
                }
            }
        }

        @JavascriptInterface
        fun loadPreview(uri: String) {
            runOnUiThread {
                try {
                    clearPreviewGap()
                    timelinePreviewWantsPlayback = false
                    previewCurrentClipIndex = -1
                    timelinePreviewActive = false
                    previewClipDurationsMs = emptyList()
                    previewClipStartsMs = emptyList()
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
            runOnUiThread {
                if (timelinePreviewActive && previewGapEndMs != null) {
                    timelinePreviewWantsPlayback = true
                    schedulePreviewGapResume()
                } else {
                    if (timelinePreviewActive) timelinePreviewWantsPlayback = true
                    player.play()
                }
            }
        }

        @JavascriptInterface
        fun pausePreview() {
            runOnUiThread {
                timelinePreviewWantsPlayback = false
                val gapEnd = previewGapEndMs
                if (gapEnd != null && previewGapRunnable != null) {
                    val elapsed = (SystemClock.elapsedRealtime() -
                        previewGapStartedElapsedMs).coerceAtLeast(0L)
                    previewPosition = (previewGapStartPositionMs + elapsed)
                        .coerceAtMost(gapEnd)
                    previewGapRunnable?.let(exportProgressHandler::removeCallbacks)
                    previewGapRunnable = null
                }
                player.pause()
            }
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
        fun setPreviewTransform(
            x: Float, y: Float, scaleX: Float, scaleY: Float,
            rotation: Float, rotationX: Float, rotationY: Float, opacity: Float
        ): Boolean {
            val values = listOf(x, y, scaleX, scaleY, rotation, rotationX, rotationY, opacity)
            if (values.any { !it.isFinite() }) return false
            runOnUiThread {
                val density = resources.displayMetrics.density
                playerView.pivotX = playerView.width / 2f
                playerView.pivotY = playerView.height / 2f
                playerView.translationX = x.coerceIn(-10000f, 10000f) * density
                playerView.translationY = y.coerceIn(-10000f, 10000f) * density
                playerView.scaleX = scaleX.coerceIn(0.01f, 10f)
                playerView.scaleY = scaleY.coerceIn(0.01f, 10f)
                playerView.rotation = rotation.coerceIn(-3600f, 3600f)
                playerView.rotationX = rotationX.coerceIn(-80f, 80f)
                playerView.rotationY = rotationY.coerceIn(-80f, 80f)
                playerView.alpha = opacity.coerceIn(0f, 1f)
            }
            return true
        }

        @JavascriptInterface
        fun setPreviewMask(type: String): Boolean {
            val maskType = type.lowercase()
            if (maskType !in setOf("none", "rectangle", "rounded", "ellipse")) return false
            runOnUiThread {
                playerView.outlineProvider = object : ViewOutlineProvider() {
                    override fun getOutline(view: View, outline: Outline) {
                        when (maskType) {
                            "rounded" -> outline.setRoundRect(
                                0, 0, view.width, view.height,
                                minOf(view.width, view.height) * 0.12f
                            )
                            "ellipse" -> outline.setOval(0, 0, view.width, view.height)
                            else -> outline.setRect(0, 0, view.width, view.height)
                        }
                    }
                }
                playerView.clipToOutline = maskType != "none"
                playerView.invalidateOutline()
            }
            return true
        }

        @JavascriptInterface
        fun clearTemporaryCache(): Boolean {
            return try {
                synchronized(thumbnailCache) { thumbnailCache.evictAll() }
                if (activeExportTransformer == null && !exportSaving) {
                    cacheDir.listFiles()
                        ?.filter { it.isFile && it.name.startsWith("topcut_export_") }
                        ?.forEach { it.delete() }
                }
                true
            } catch (_: Exception) {
                false
            }
        }

        @JavascriptInterface
        fun hidePreview() {
            runOnUiThread {
                player.pause()
                player.clearMediaItems()
                playerView.translationX = 0f
                playerView.translationY = 0f
                playerView.scaleX = 1f
                playerView.scaleY = 1f
                playerView.rotation = 0f
                playerView.rotationX = 0f
                playerView.rotationY = 0f
                playerView.alpha = 1f
                playerView.clipToOutline = false
                clearPreviewGap()
                timelinePreviewWantsPlayback = false
                previewCurrentClipIndex = -1
                timelinePreviewActive = false
                previewClipDurationsMs = emptyList()
                previewClipStartsMs = emptyList()
                previewPosition = 0L
                previewDuration = 0L
                playerView.visibility = android.view.View.GONE
            }
        }

        @JavascriptInterface
        fun getPreviewPosition(): Long {
            return previewPosition
        }

        @JavascriptInterface
        fun getPreviewDuration(): Long {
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
        fun loadClipEffect(projectId: String, clipId: String): String {
            return try {
                effectRepository.load(projectId, clipId)?.toJson()?.toString() ?: "null"
            } catch (_: Exception) {
                "null"
            }
        }

        @JavascriptInterface
        fun saveClipEffect(projectId: String, clipId: String, payload: String): Boolean {
            return try {
                val json = JSONObject(payload)
                val settings = EffectSettings.fromJson(
                    json.optJSONObject("settings") ?: JSONObject()
                )
                val keyframes = KeyframeTrack.load(
                    json.optJSONArray("keyframes") ?: JSONArray()
                )

                effectRepository.save(
                    projectId,
                    ClipEffect(
                        clipId = clipId,
                        settings = settings,
                        keyframes = keyframes
                    )
                )
            } catch (_: Exception) {
                false
            }
        }

        @JavascriptInterface
        fun copyClipEffect(projectId: String, sourceClipId: String, targetClipId: String): Boolean {
            return try {
                effectRepository.copyClip(projectId, sourceClipId, targetClipId)
            } catch (_: Exception) {
                false
            }
        }

        @JavascriptInterface
        fun splitClipEffect(
            projectId: String,
            sourceClipId: String,
            targetClipId: String,
            splitAtMs: Long
        ): Boolean {
            return try {
                effectRepository.splitClip(
                    projectId,
                    sourceClipId,
                    targetClipId,
                    splitAtMs
                )
            } catch (_: Exception) {
                false
            }
        }

        @JavascriptInterface
        fun deleteClipEffect(projectId: String, clipId: String): Boolean {
            return try {
                effectRepository.delete(projectId, clipId)
            } catch (_: Exception) {
                false
            }
        }

        @JavascriptInterface
        fun startExport(clipsJson: String, configJson: String): Boolean {
            val result = java.util.concurrent.atomic.AtomicBoolean(false)
            val completed = CountDownLatch(1)

            runOnUiThread {
                try {
                    result.set(exportTimeline(clipsJson, configJson))
                } catch (_: Exception) {
                    result.set(false)
                } finally {
                    completed.countDown()
                }
            }

            return try {
                completed.await()
                result.get()
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                false
            }
        }

        @JavascriptInterface
        fun cancelExport() {
            runOnUiThread { cancelTimelineExport() }
        }


    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        if (::webView.isInitialized) {
            webView.post {
                if (!activityDestroyed) {
                    webView.evaluateJavascript(
                        "window.dispatchEvent(new Event('resize'));",
                        null
                    )
                }
            }
        }
    }

    override fun onPause() {
        if (::player.isInitialized) player.pause()
        super.onPause()
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)

        if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
            synchronized(thumbnailCache) {
                thumbnailCache.evictAll()
            }
        }
    }

    override fun onDestroy() {
        activityDestroyed = true
        exportProgressHandler.removeCallbacks(exportProgressRunnable)
        exportProgressHandler.removeCallbacks(previewCacheRunnable)
        clearPreviewGap()

        // Once rendering has completed, the background MediaStore copy owns
        // the temporary output. Do not cancel or delete it during Activity teardown.
        if (!exportSaving) {
            try {
                activeExportTransformer?.cancel()
            } catch (_: Exception) {}

            activeExportOutput?.let {
                try {
                    if (it.exists()) it.delete()
                } catch (_: Exception) {}
            }
        }
        activeExportTransformer = null
        activeExportOutput = null

        synchronized(thumbnailCache) {
            thumbnailCache.evictAll()
        }

        if (::webView.isInitialized) {
            webView.removeJavascriptInterface("TopCutAndroid")
            webView.stopLoading()
            webView.destroy()
        }

        if (::player.isInitialized) {
            try {
                player.stop()
                player.clearMediaItems()
                player.release()
            } catch (_: Exception) {}
        }
        super.onDestroy()
    }
}
