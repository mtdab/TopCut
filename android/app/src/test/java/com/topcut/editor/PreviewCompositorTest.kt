package com.topcut.editor

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

class PreviewCompositorTest {
    private fun clip(id: String, mime: String, track: String, start: Long, duration: Long) =
        JSONObject().put("id", id).put("mimeType", mime).put("track", track)
            .put("startUs", start).put("durationUs", duration)

    @Test fun includesOnlyLayersActiveAtPlayhead() {
        val clips = listOf(
            clip("image", "image/png", "video2", 1_000_000, 2_000_000),
            clip("text", "text/plain", "text", 2_000_000, 1_000_000),
            clip("audio", "audio/mpeg", "audio", 0, 5_000_000),
            clip("future", "image/jpeg", "video2", 4_000_000, 1_000_000)
        )
        assertEquals(listOf("image"), PreviewCompositor.activeVisualLayers(clips, 1_500_000).map { it.optString("id") })
        assertEquals(listOf("image", "text"), PreviewCompositor.activeVisualLayers(clips, 2_500_000).map { it.optString("id") })
        assertEquals(emptyList<String>(), PreviewCompositor.activeVisualLayers(clips, 3_000_000).map { it.optString("id") })
    }

    @Test fun sortsOverlaysByTrackAndStableTimelineOrder() {
        val clips = listOf(
            clip("text", "text/plain", "text", 0, 5_000_000),
            clip("image-b", "image/png", "video2", 1_000_000, 5_000_000),
            clip("image-a", "image/png", "video2", 0, 5_000_000)
        )
        assertEquals(
            listOf("image-a", "image-b", "text"),
            PreviewCompositor.activeVisualLayers(clips, 2_000_000).map { it.optString("id") }
        )
    }
}
