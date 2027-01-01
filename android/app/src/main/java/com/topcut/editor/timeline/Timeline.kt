package com.topcut.editor.timeline

data class TimelineClip(
    val id: String,
    val mediaUri: String,
    val mediaType: String,
    var startUs: Long = 0L,
    var sourceStartUs: Long = 0L,
    var durationUs: Long = 5_000_000L,
    var trackIndex: Int = 0
) {
    val endUs: Long
        get() = startUs + durationUs
}

data class TimelineTrack(
    val id: String,
    var name: String,
    var type: TrackType,
    var muted: Boolean = false,
    var locked: Boolean = false,
    val clips: MutableList<TimelineClip> = mutableListOf()
)

enum class TrackType {
    VIDEO,
    AUDIO,
    IMAGE,
    TEXT
}

data class Timeline(
    val tracks: MutableList<TimelineTrack> = mutableListOf(),
    var durationUs: Long = 0L,
    var playheadUs: Long = 0L
) {
    fun addTrack(track: TimelineTrack) {
        tracks.add(track)
    }

    fun addClip(trackId: String, clip: TimelineClip): Boolean {
        val track = tracks.find { it.id == trackId } ?: return false
        if (track.locked || clip.durationUs <= 0L) return false

        track.clips.add(clip)
        track.clips.sortBy { it.startUs }
        durationUs = maxOf(durationUs, clip.endUs)
        return true
    }

    fun removeClip(clipId: String): Boolean {
        var removed = false

        tracks.forEach { track ->
            removed = track.clips.removeAll { it.id == clipId } || removed
        }

        durationUs = tracks
            .flatMap { it.clips }
            .maxOfOrNull { it.endUs } ?: 0L

        return removed
    }
}
