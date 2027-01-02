package com.topcut.editor

import android.view.View
import android.net.Uri
import android.widget.ImageView
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.key
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.topcut.editor.effects.EffectSettings
import com.topcut.editor.project.Project
import com.topcut.editor.timeline.*
import org.json.JSONObject
import java.util.UUID
import kotlin.math.roundToLong
import kotlin.math.roundToInt

private val EditorBg = Color(0xFF101116)
private val EditorPanel = Color(0xFF1B1D25)
private val EditorPanel2 = Color(0xFF252834)
private val EditorText = Color(0xFFF3F4F8)
private val EditorMuted = Color(0xFF9297A8)
private val EditorAccent = Color(0xFF8B72FF)
private val EditorMint = Color(0xFF55D6C2)

private enum class EditorTool { NONE, MEDIA, AUDIO, TEXT, EFFECTS, ADJUST, OVERLAY, EXPORT }

@Composable
fun NativeEditorScreen(
    project: Project,
    mediaItems: List<ImportedMedia>,
    previewView: View,
    previewPositionMs: Long,
    previewDurationMs: Long,
    exportProgress: Int,
    exportStatus: String,
    onBack: () -> Unit,
    onImportMedia: () -> Unit,
    onSaveProject: (Project) -> Boolean,
    onPreviewTimeline: (Project) -> Boolean,
    onTogglePlayback: (Boolean) -> Unit,
    onSeek: (Long) -> Unit,
    onLoadEffect: (String) -> EffectSettings,
    onSaveEffect: (String, EffectSettings) -> Boolean,
    onApplyEffect: (EffectSettings) -> Unit,
    onExport: (Project, Int, Int, Int) -> Unit
) {
    var working by remember(project.id, project.updatedAt) { mutableStateOf(project.deepCopy()) }
    var timeline by remember(project.id, project.updatedAt) { mutableStateOf(timelineFromProject(project)) }
    var selectedId by remember(project.id) { mutableStateOf<String?>(null) }
    var selectedTool by remember { mutableStateOf(EditorTool.NONE) }
    var playing by remember { mutableStateOf(false) }
    var zoom by remember { mutableFloatStateOf(42f) }
    var effect by remember(project.id) { mutableStateOf(EffectSettings()) }
    var textDialog by remember { mutableStateOf(false) }
    var pendingTextAdd by remember { mutableStateOf<(String) -> Unit>({}) }
    var textValue by remember { mutableStateOf("Your text") }
    var exportDialog by remember { mutableStateOf(false) }
    var resolution by remember { mutableIntStateOf(1080) }
    var fps by remember { mutableIntStateOf(30) }
    var message by remember { mutableStateOf("") }

    val selectedClip = working.clips.firstOrNull { it.optString("id") == selectedId }
    val durationUs = timeline.durationUs.coerceAtLeast(1L)
    val scale = zoom.coerceIn(12f, 180f)
    val timelineScroll = rememberScrollState()
    var timelineViewportWidthPx by remember { mutableIntStateOf(0) }
    val density = LocalDensity.current.density
    val selectedIsVideo = selectedClip?.optString("mimeType", "")?.startsWith("video/") == true
    val selectedIsAudio = selectedClip?.optString("mimeType", "")?.startsWith("audio/") == true
    LaunchedEffect(previewPositionMs, playing, scale, density, timelineViewportWidthPx) {
        if (playing) {
            val positionUs = previewPositionMs.coerceAtLeast(0L) * 1000L
            timeline = TimelineEngine.seek(timeline, positionUs)
            // Keep the active time under the fixed playhead: the layer content
            // scrolls left as playback advances instead of the playhead drifting.
            val viewport = timelineViewportWidthPx
            if (viewport > 0) {
                val target = TimelineMath.centeredScrollOffsetPx(previewPositionMs, scale * density, viewport)
                timelineScroll.scrollTo(target)
            }
        }
    }

    fun persist(next: Project) {
        if (onSaveProject(next)) {
            working = next.deepCopy()
            timeline = timelineFromProject(next)
            message = "Project tersimpan"
        } else message = "Gagal menyimpan perubahan"
    }

    fun refreshPreview(next: Project) {
        persist(next)
        onPreviewTimeline(next)
    }

    fun addMedia(item: ImportedMedia, track: String) {
        val duration = if (item.mimeType.startsWith("image/")) 5_000_000L else item.durationMs * 1000L
        if (duration <= 0L) { message = "Durasi media tidak terbaca"; return }
        val start = working.clips.filter { it.optString("track") == track }
            .maxOfOrNull { it.optLong("startUs") + it.optLong("durationUs") } ?: 0L
        val clip = JSONObject().apply {
            put("id", "clip-" + UUID.randomUUID().toString())
            put("name", item.name)
            put("uri", item.uri)
            put("mimeType", item.mimeType)
            put("track", track)
            put("startUs", start)
            put("sourceStartUs", 0L)
            put("sourceDurationUs", item.durationMs * 1000L)
            put("durationUs", duration)
            put("projectId", working.id)
            put("parentId", JSONObject.NULL)
            put("transform", JSONObject())
            put("transformKeyframes", org.json.JSONArray())
            put("mask", JSONObject().put("type", "none"))
            put("audioSettings", JSONObject().put("volume", 1.0).put("muted", false))
        }
        val next = working.deepCopy().apply { clips.add(clip) }
        selectedId = clip.optString("id")
        refreshPreview(next)
        selectedTool = EditorTool.NONE
    }

    fun applyTimeline(nextTimeline: Timeline) {
        val next = working.deepCopy()
        val mapped = nextTimeline.tracks.flatMap { track -> track.clips.map { clip ->
            val original = next.clips.firstOrNull { it.optString("id") == clip.id }
            val template = original ?: next.clips.firstOrNull {
                it.optString("uri") == clip.mediaUri && it.optString("mimeType") == clip.mediaType
            }
            (template?.let { JSONObject(it.toString()) } ?: JSONObject().apply {
                put("id", clip.id); put("name", "Clip"); put("uri", clip.mediaUri)
                put("mimeType", clip.mediaType); put("sourceDurationUs", 0L)
                put("projectId", next.id); put("parentId", JSONObject.NULL)
                put("transform", JSONObject()); put("transformKeyframes", org.json.JSONArray())
                put("mask", JSONObject().put("type", "none"))
                put("audioSettings", JSONObject().put("volume", 1.0).put("muted", false))
            }).apply {
                put("id", clip.id)
                put("startUs", clip.startUs)
                put("sourceStartUs", clip.sourceStartUs)
                put("durationUs", clip.durationUs)
                put("track", track.id)
            }
        } }
        next.clips = mapped.toMutableList()
        refreshPreview(next)
    }

    Column(Modifier.fillMaxSize().background(EditorBg)) {
        Row(
            Modifier.fillMaxWidth().height(48.dp).padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("‹", color = EditorText, fontSize = 30.sp, modifier = Modifier.clickable(onClick = onBack).padding(end = 12.dp))
            Column(Modifier.weight(1f)) {
                Text(working.name, color = EditorText, fontWeight = FontWeight.Bold, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("${working.width}×${working.height} · ${working.frameRate} FPS", color = EditorMuted, fontSize = 9.sp)
            }
            TextButton(onClick = { exportDialog = true }) {
                Text("EXPORT", color = EditorText, fontWeight = FontWeight.Bold, fontSize = 11.sp)
            }
        }

        // Preview stays mounted above the timeline; no page-level vertical scrolling.
        Box(
            Modifier.fillMaxWidth().weight(0.40f).padding(horizontal = 12.dp, vertical = 5.dp)
                .clip(RoundedCornerShape(12.dp)).background(Color.Black),
            contentAlignment = Alignment.Center
        ) {
            Box(
                Modifier.fillMaxHeight().aspectRatio(9f / 16f).clip(RoundedCornerShape(4.dp)),
                contentAlignment = Alignment.Center
            ) {
                AndroidView(factory = { previewView }, modifier = Modifier.fillMaxSize())
                val activeVisualLayers = remember(working.clips, timeline.playheadUs) {
                    PreviewCompositor.activeVisualLayers(working.clips, timeline.playheadUs)
                }
                activeVisualLayers.forEach { layer ->
                    val mime = layer.optString("mimeType")
                    val transform = layer.optJSONObject("transform") ?: JSONObject()
                    val x = transform.optDouble("x", 0.0).toFloat()
                    val y = transform.optDouble("y", 0.0).toFloat()
                    val sx = transform.optDouble("scaleX", 1.0).toFloat().coerceIn(0.01f, 10f)
                    val sy = transform.optDouble("scaleY", 1.0).toFloat().coerceIn(0.01f, 10f)
                    val rotation = transform.optDouble("rotation", 0.0).toFloat()
                    val opacity = transform.optDouble("opacity", 1.0).toFloat().coerceIn(0f, 1f)
                    val layerModifier = Modifier.fillMaxSize().graphicsLayer {
                        translationX = x * density
                        translationY = y * density
                        scaleX = sx
                        scaleY = sy
                        rotationZ = rotation
                        alpha = opacity
                    }
                    if (mime.startsWith("image/")) {
                        key(layer.optString("id"), layer.optString("uri")) {
                            AndroidView(
                                factory = { context ->
                                    ImageView(context).apply {
                                        scaleType = ImageView.ScaleType.FIT_CENTER
                                        setImageURI(Uri.parse(layer.optString("uri")))
                                        contentDescription = layer.optString("name", "Overlay image")
                                    }
                                },
                                modifier = layerModifier
                            )
                        }
                    } else if (mime == "text/plain" || layer.optString("track") == "text") {
                        val value = layer.optString("text").ifBlank { layer.optString("name") }
                        if (value.isNotBlank()) {
                            Text(
                                value,
                                color = Color.White,
                                fontSize = 24.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.align(Alignment.Center)
                                    .graphicsLayer {
                                        translationX = x * density
                                        translationY = y * density
                                        scaleX = sx
                                        scaleY = sy
                                        rotationZ = rotation
                                        alpha = opacity
                                    }
                                    .background(Color(0x66000000), RoundedCornerShape(6.dp))
                                    .padding(10.dp)
                            )
                        }
                    }
                }
                if (working.clips.none { it.optString("mimeType").startsWith("video/") || it.optString("mimeType").startsWith("image/") }) {
                    Text("Tambahkan media untuk melihat preview", color = EditorMuted, fontSize = 12.sp)
                }
            }
            Surface(
                color = Color(0x99000000), shape = RoundedCornerShape(30.dp),
                modifier = Modifier.align(Alignment.BottomCenter).padding(8.dp)
                    .clickable { playing = !playing; onTogglePlayback(playing) }
            ) {
                Text(if (playing) "Ⅱ" else "▶", color = Color.White, modifier = Modifier.padding(horizontal = 18.dp, vertical = 8.dp), fontSize = 18.sp)
            }
        }

        if (exportStatus.isNotBlank()) {
            Column(Modifier.fillMaxWidth().background(EditorPanel2).padding(horizontal = 12.dp, vertical = 5.dp)) {
                Text(exportStatus, color = EditorText, fontSize = 9.sp)
                if (exportProgress >= 0) {
                    Box(Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(4.dp)).background(Color(0xFF383B48))) {
                        Box(Modifier.fillMaxWidth((exportProgress / 100f).coerceIn(0f, 1f)).fillMaxHeight().background(EditorAccent))
                    }
                }
            }
        }
        Row(
            Modifier.fillMaxWidth().background(EditorPanel).padding(horizontal = 12.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(formatEditorTime(timeline.playheadUs), color = EditorText, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.weight(1f))
            Text(formatEditorTime(maxOf(timeline.durationUs, previewDurationMs * 1000L)), color = EditorMuted, fontSize = 11.sp)
            TextButton(onClick = { zoom = (zoom * 1.2f).coerceAtMost(180f) }) { Text("＋", color = EditorText) }
            TextButton(onClick = { zoom = (zoom / 1.2f).coerceAtLeast(12f) }) { Text("－", color = EditorText) }
        }

        Column(
            Modifier.fillMaxWidth().weight(0.60f).background(EditorPanel)
        ) {
            Row(
                Modifier.fillMaxWidth().height(36.dp).padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("TIMELINE", color = EditorMuted, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.weight(1f))
                Text("${working.clips.size} clips · cubit untuk zoom", color = EditorMuted, fontSize = 9.sp)
            }
            Box(
                Modifier.weight(1f).fillMaxWidth()
                    .pointerInput(Unit) {
                        detectTransformGestures { _, _, zoomChange, _ ->
                            // Pinch changes only the timeline's visual pixels-per-second.
                            // Clip start/duration values remain untouched.
                            zoom = (zoom * zoomChange).coerceIn(12f, 180f)
                        }
                    }
                    .drawWithContent {
                        drawContent()
                        val labelWidth = 62.dp.toPx()
                        val x = labelWidth + (size.width - labelWidth) * 0.5f
                        drawLine(
                            color = EditorMint.copy(alpha = 0.9f),
                            start = Offset(x, 0f),
                            end = Offset(x, size.height),
                            strokeWidth = 1.dp.toPx()
                        )
                    }
            ) {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                val trackNames = listOf("video" to "VIDEO", "video2" to "OVERLAY", "audio" to "AUDIO", "text" to "TEXT")
                trackNames.forEach { (trackId, label) ->
                    Row(Modifier.fillMaxWidth().height(58.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.width(62.dp).fillMaxHeight().background(EditorPanel2), contentAlignment = Alignment.Center) {
                            Text(label, color = EditorMuted, fontSize = 8.sp, fontWeight = FontWeight.Bold)
                        }
                        Row(
                            Modifier.weight(1f).fillMaxHeight().horizontalScroll(timelineScroll)
                                .onSizeChanged { timelineViewportWidthPx = it.width }
                                .background(Color(0xFF14161D)).padding(vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            val clips = working.clips.filter { it.optString("track") == trackId }.sortedBy { it.optLong("startUs") }
                            clips.forEach { clip ->
                                val startWidth = (clip.optLong("startUs").coerceAtLeast(0L) / 1_000_000f * scale).dp
                                val clipWidth = (clip.optLong("durationUs").coerceAtLeast(100_000L) / 1_000_000f * scale).dp.coerceAtLeast(54.dp)
                                Spacer(Modifier.width(startWidth))
                                val selected = clip.optString("id") == selectedId
                                Box(
                                    Modifier.width(clipWidth).fillMaxHeight().padding(horizontal = 1.dp)
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(if (selected) EditorAccent else if (trackId == "audio") Color(0xFF287B75) else Color(0xFF365C9D))
                                        .clickable {
                                            selectedId = clip.optString("id")
                                            effect = onLoadEffect(selectedId!!)
                                            onApplyEffect(effect)
                                        }
                                        .pointerInput(clip.optString("id"), scale) {
                                            var dragTotal = 0f
                                            detectDragGestures(onDragEnd = {
                                                val fresh = timelineFromProject(working)
                                                val existing = fresh.tracks.firstOrNull { t -> t.clips.any { it.id == clip.optString("id") } }
                                                if (existing != null) {
                                                    val deltaUs = (dragTotal / density * 1_000_000f / scale).roundToLong()
                                                    val moved = TimelineEngine.moveClip(fresh, clip.optString("id"), existing.id, (clip.optLong("startUs") + deltaUs).coerceAtLeast(0L))
                                                    if (moved != null) applyTimeline(moved)
                                                }
                                                dragTotal = 0f
                                            }) { change, dragAmount ->
                                                change.consume()
                                                dragTotal += dragAmount.x
                                            }
                                        },
                                    contentAlignment = Alignment.CenterStart
                                ) {
                                    Text(clip.optString("name", "Clip"), Modifier.padding(horizontal = 6.dp), color = Color.White, fontSize = 9.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                            // Trailing room lets the final clips pass beneath the centered playhead.
                            Spacer(Modifier.width(with(LocalDensity.current) { timelineViewportWidthPx.toDp() / 2 }))
                        }
                    }
                }
            }
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Playhead", color = EditorMuted, fontSize = 9.sp)
                Slider(
                    value = timeline.playheadUs.toFloat().coerceIn(0f, timeline.durationUs.coerceAtLeast(1L).toFloat()),
                    onValueChange = { value ->
                        timeline = TimelineEngine.seek(timeline, value.toLong())
                        onSeek(value.toLong() / 1000L)
                    },
                    valueRange = 0f..timeline.durationUs.coerceAtLeast(1L).toFloat(),
                    modifier = Modifier.weight(1f)
                )
            }
        }

        if (selectedTool != EditorTool.NONE) {
            EditorToolPanel(
                tool = selectedTool,
                selectedClip = selectedClip,
                mediaItems = mediaItems,
                effect = effect,
                onEffectChange = { value ->
                    effect = value
                    onApplyEffect(value)
                    selectedId?.let { onSaveEffect(it, value) }
                },
                onAddMedia = { item, track -> addMedia(item, track) },
                onImportMedia = onImportMedia,
                onToggleMute = {
                    val id = selectedId
                    if (id != null) {
                        val next = working.deepCopy()
                        val target = next.clips.firstOrNull { it.optString("id") == id }
                        if (target != null) {
                            val audio = target.optJSONObject("audioSettings") ?: JSONObject()
                            audio.put("muted", !audio.optBoolean("muted", false))
                            target.put("audioSettings", audio)
                            refreshPreview(next)
                        }
                    }
                },
                onSplit = {
                    val id = selectedId
                    val secondId = "clip-" + UUID.randomUUID()
                    val split = id?.let { TimelineEngine.splitClip(timelineFromProject(working), it, timeline.playheadUs, secondId) }
                    if (split != null) {
                        if (id != null) onSaveEffect(secondId, onLoadEffect(id))
                        applyTimeline(split)
                    } else message = "Geser playhead minimal 0,1 detik dari ujung klip"
                },
                onDelete = {
                    val id = selectedId
                    val removed = id?.let { TimelineEngine.removeClip(timelineFromProject(working), it) }
                    if (removed != null) {
                        onSaveEffect(id, EffectSettings())
                        applyTimeline(removed)
                        selectedId = null
                    }
                },
                onTrimStart = {
                    val id = selectedId
                    val clip = selectedClip
                    if (id != null && clip != null) {
                        val oldDuration = clip.optLong("durationUs")
                        if (oldDuration <= 200_000L) {
                            message = "Klip terlalu pendek untuk dipangkas lagi"
                        } else {
                            val delta = (oldDuration / 10L).coerceAtLeast(100_000L).coerceAtMost(oldDuration - 100_000L)
                            val trimmed = TimelineEngine.trimStart(timelineFromProject(working), id, clip.optLong("startUs") + delta, oldDuration - delta)
                            if (trimmed != null) applyTimeline(trimmed)
                        }
                    }
                },
                onTrim = {
                    val id = selectedId
                    val clip = selectedClip
                    if (id != null && clip != null) {
                        val newDuration = (clip.optLong("durationUs") * 0.85f).roundToLong().coerceAtLeast(100_000L)
                        val trimmed = TimelineEngine.trimEnd(timelineFromProject(working), id, newDuration)
                        if (trimmed != null) applyTimeline(trimmed)
                    }
                },
                onAddTextRequest = { pendingTextAdd = { value ->
                    val start = timeline.durationUs
                    val clip = JSONObject().apply {
                        put("id", "text-" + UUID.randomUUID().toString()); put("name", value.take(48)); put("text", value)
                        put("uri", ""); put("mimeType", "text/plain"); put("track", "text")
                        put("startUs", start); put("sourceStartUs", 0L); put("sourceDurationUs", 0L)
                        put("durationUs", 3_000_000L); put("projectId", working.id); put("parentId", JSONObject.NULL)
                    }
                    refreshPreview(working.deepCopy().apply { clips.add(clip) }); selectedId = clip.optString("id")
                }; textDialog = true },
                onMessage = { if (it.isBlank()) selectedTool = EditorTool.NONE else message = it }
            )
        }

        Row(
            Modifier.fillMaxWidth().background(Color(0xFF151720)).padding(horizontal = 4.dp, vertical = 7.dp),
            horizontalArrangement = Arrangement.SpaceEvenly
        ) {
            listOf(
                EditorTool.MEDIA to "Media", EditorTool.AUDIO to "Audio",
                EditorTool.TEXT to "Text", EditorTool.EFFECTS to "Effects",
                EditorTool.ADJUST to "Adjust", EditorTool.OVERLAY to "Overlay"
            ).forEach { (tool, label) ->
                Column(
                    Modifier.weight(1f).clickable { selectedTool = if (selectedTool == tool) EditorTool.NONE else tool },
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(when (tool) { EditorTool.MEDIA -> "▧"; EditorTool.AUDIO -> "♫"; EditorTool.TEXT -> "T"; EditorTool.EFFECTS -> "✦"; EditorTool.ADJUST -> "☷"; else -> "▣" }, color = if (selectedTool == tool) EditorAccent else EditorText, fontSize = 19.sp)
                    Text(label, color = if (selectedTool == tool) EditorAccent else EditorMuted, fontSize = 9.sp)
                }
            }
        }
        if (message.isNotBlank()) Text(message, Modifier.fillMaxWidth().background(EditorPanel2).padding(5.dp), color = EditorMint, fontSize = 9.sp)
    }

    if (textDialog) AlertDialog(
        onDismissRequest = { textDialog = false },
        title = { Text("Tambah teks") },
        text = { OutlinedTextField(textValue, { textValue = it.take(120) }, label = { Text("Konten teks") }) },
        confirmButton = { TextButton(onClick = { if (textValue.isNotBlank()) { pendingTextAdd(textValue.trim()); textDialog = false } }) { Text("Simpan") } },
        dismissButton = { TextButton(onClick = { textDialog = false }) { Text("Batal") } }
    )
    if (exportDialog) AlertDialog(
        onDismissRequest = { exportDialog = false },
        title = { Text("Export video") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Resolusi")
                Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    listOf(720, 1080, 1440, 2160).forEach { value ->
                        FilterChip(resolution == value, { resolution = value }, label = { Text("${value}p") })
                    }
                }
                Text("Frame rate")
                Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    listOf(24, 30, 60).forEach { value ->
                        FilterChip(fps == value, { fps = value }, label = { Text("$value") })
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { exportDialog = false; onExport(working, resolution, fps, 8_000_000) }) { Text("Export") } },
        dismissButton = { TextButton(onClick = { exportDialog = false }) { Text("Batal") } }
    )
}


@Composable
private fun EditorToolPanel(
    tool: EditorTool,
    selectedClip: JSONObject?,
    mediaItems: List<ImportedMedia>,
    effect: EffectSettings,
    onEffectChange: (EffectSettings) -> Unit,
    onAddMedia: (ImportedMedia, String) -> Unit,
    onImportMedia: () -> Unit,
    onToggleMute: () -> Unit,
    onSplit: () -> Unit,
    onDelete: () -> Unit,
    onTrim: () -> Unit,
    onTrimStart: () -> Unit,
    onAddTextRequest: () -> Unit,
    onMessage: (String) -> Unit
) {
    Column(
        Modifier.fillMaxWidth().heightIn(max = 190.dp).background(EditorPanel2)
            .verticalScroll(rememberScrollState()).padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(7.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(tool.name, color = EditorText, fontSize = 11.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.weight(1f))
            Text("✕", color = EditorMuted, modifier = Modifier.clickable { onMessage("") })
        }
        when (tool) {
            EditorTool.MEDIA, EditorTool.AUDIO, EditorTool.OVERLAY -> {
                val target = when (tool) { EditorTool.AUDIO -> "audio"; EditorTool.OVERLAY -> "video2"; else -> "video" }
                val items = mediaItems.filter {
                    when (tool) {
                        EditorTool.AUDIO -> it.mimeType.startsWith("audio/")
                        EditorTool.OVERLAY -> it.mimeType.startsWith("video/") || it.mimeType.startsWith("image/")
                        else -> it.mimeType.startsWith("video/") || it.mimeType.startsWith("image/")
                    }
                }
                Button(onClick = onImportMedia) { Text("＋ Impor media") }
                if (items.isEmpty()) Text("Belum ada media yang sesuai. Impor media terlebih dahulu.", color = EditorMuted, fontSize = 10.sp)
                if (selectedClip != null && (selectedClip.optString("track") == "audio" || selectedClip.optString("mimeType").startsWith("video/"))) {
                    val muted = selectedClip.optJSONObject("audioSettings")?.optBoolean("muted", false) ?: false
                    OutlinedButton(onClick = onToggleMute) { Text(if (muted) "Unmute selected clip" else "Mute selected clip") }
                }
                items.forEach { item ->
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(7.dp)).background(EditorPanel).clickable { onAddMedia(item, target) }.padding(9.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(if (item.mimeType.startsWith("audio/")) "♫" else "▣", color = EditorAccent)
                        Spacer(Modifier.width(8.dp))
                        Text(item.name, color = EditorText, fontSize = 10.sp, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("ADD", color = EditorMint, fontSize = 9.sp)
                    }
                }
            }
            EditorTool.TEXT -> {
                Text("Tambah layer teks ke timeline.", color = EditorMuted, fontSize = 10.sp)
                Button(onClick = onAddTextRequest) { Text("＋ Tambah teks") }
            }
            EditorTool.EFFECTS, EditorTool.ADJUST -> {
                if (selectedClip == null || !selectedClip.optString("mimeType").startsWith("video/")) {
                    Text("Pilih klip video di timeline untuk mengatur efek.", color = EditorMuted, fontSize = 10.sp)
                } else {
                    EffectSlider("Brightness", effect.brightness, -100f, 100f) { onEffectChange(effect.copy(brightness = it)) }
                    EffectSlider("Contrast", effect.contrast, 0f, 200f) { onEffectChange(effect.copy(contrast = it)) }
                    EffectSlider("Saturation", effect.saturation, 0f, 200f) { onEffectChange(effect.copy(saturation = it)) }
                }
            }
            else -> {
                Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    Button(onClick = onSplit, enabled = selectedClip != null) { Text("Split") }
                    Button(onClick = onTrimStart, enabled = selectedClip != null) { Text("Trim start") }
                    Button(onClick = onTrim, enabled = selectedClip != null) { Text("Trim end") }
                    Button(onClick = onDelete, enabled = selectedClip != null, colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF9F3549))) { Text("Delete") }
                }
                if (selectedClip == null) Text("Pilih klip untuk mengakses operasi timeline.", color = EditorMuted, fontSize = 10.sp)
            }
        }
    }
}

@Composable
private fun EffectSlider(label: String, value: Float, min: Float, max: Float, onChange: (Float) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = EditorText, fontSize = 9.sp, modifier = Modifier.width(76.dp))
        Slider(value.coerceIn(min, max), onChange, valueRange = min..max, modifier = Modifier.weight(1f))
        Text(value.roundToInt().toString(), color = EditorMuted, fontSize = 9.sp, modifier = Modifier.width(28.dp))
    }
}

private fun timelineFromProject(project: Project): Timeline {
    val ids = listOf("video", "video2", "audio", "text")
    val tracks = ids.mapIndexed { index, id ->
        TimelineTrack(id, id.uppercase(), when (id) {
            "audio" -> TrackType.AUDIO
            "text" -> TrackType.TEXT
            "video2" -> TrackType.IMAGE
            else -> TrackType.VIDEO
        }, clips = project.clips.filter { it.optString("track") == id }.mapNotNull { json ->
            val idValue = json.optString("id")
            val duration = json.optLong("durationUs", 0L)
            if (idValue.isBlank() || duration <= 0L) null else TimelineClip(
                idValue, json.optString("uri"), json.optString("mimeType"),
                json.optLong("startUs", 0L), json.optLong("sourceStartUs", 0L),
                duration, index
            )
        }.toMutableList())
    }.toMutableList()
    val duration = tracks.flatMap { it.clips }.maxOfOrNull { it.endUs } ?: 0L
    return Timeline(tracks, duration, 0L)
}

private fun Project.deepCopy(): Project = copy(clips = clips.map { JSONObject(it.toString()) }.toMutableList())

private fun formatEditorTime(us: Long): String {
    val total = (us.coerceAtLeast(0L) / 1_000_000L)
    return "%02d:%02d.%02d".format(total / 60, total % 60, (us / 10_000L) % 100)
}
