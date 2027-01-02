package com.topcut.editor

import org.json.JSONObject

/**
 * Resolves visual overlay clips active at a timeline position.
 * The primary video remains owned by Media3; image and text layers are
 * composed above it by the native Compose preview.
 */
object PreviewCompositor {
    fun activeVisualLayers(clips: List<JSONObject>, positionUs: Long): List<JSONObject> {
        val position = positionUs.coerceAtLeast(0L)
        return clips.withIndex()
            .filter { (_, clip) ->
                val start = clip.optLong("startUs", 0L).coerceAtLeast(0L)
                val duration = clip.optLong("durationUs", 0L).coerceAtLeast(0L)
                val active = duration > 0L && position >= start && position < start + duration
                val mime = clip.optString("mimeType")
                val track = clip.optString("track")
                active && (mime.startsWith("image/") || mime == "text/plain" || track == "text")
            }
            .sortedWith(compareBy<IndexedValue<JSONObject>>(
                { overlayTrackOrder(it.value.optString("track")) },
                { it.value.optLong("startUs", 0L) },
                { it.index }
            ))
            .map { it.value }
    }

    private fun overlayTrackOrder(track: String): Int = when (track) {
        "video" -> 0
        "video2", "overlay" -> 1
        "text" -> 2
        else -> 3
    }
}
