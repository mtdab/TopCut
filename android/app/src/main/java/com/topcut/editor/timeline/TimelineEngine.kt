package com.topcut.editor.timeline

/**
 * Pure timeline editing operations. Every operation returns a new snapshot and
 * leaves the supplied Timeline untouched, so callers can safely persist only
 * successfully validated results.
 *
 * Times are expressed in microseconds. Clips may overlap; gaps are preserved.
 */
object TimelineEngine {
    const val MIN_SPLIT_SEGMENT_US: Long = 100_000L

    fun isValid(timeline: Timeline): Boolean {
        val trackIds = HashSet<String>()
        val clipIds = HashSet<String>()
        for (track in timeline.tracks) {
            if (track.id.isBlank() || !trackIds.add(track.id)) return false
            for (clip in track.clips) {
                if (clip.id.isBlank() || !clipIds.add(clip.id)) return false
                if (!isValidClip(clip)) return false
            }
        }
        return timeline.durationUs >= 0L &&
            timeline.playheadUs >= 0L &&
            timeline.playheadUs <= timeline.durationUs
    }

    fun addTrack(timeline: Timeline, track: TimelineTrack): Timeline? {
        if (track.id.isBlank() || timeline.tracks.any { it.id == track.id }) return null
        val tracks = copyTracks(timeline)
        tracks.add(track.copy(clips = track.clips.map { it.copy() }.toMutableList()))
        return rebuild(tracks, timeline.playheadUs)
    }

    fun addClip(timeline: Timeline, trackId: String, clip: TimelineClip): Timeline? {
        if (!isValidClip(clip) || timeline.tracks.any { track ->
                track.clips.any { it.id == clip.id }
            }) return null
        val targetIndex = timeline.tracks.indexOfFirst { it.id == trackId }
        if (targetIndex < 0 || timeline.tracks[targetIndex].locked) return null

        val tracks = copyTracks(timeline)
        val target = tracks[targetIndex]
        target.clips.add(clip.copy(trackIndex = targetIndex))
        target.clips.sortBy { it.startUs }
        return rebuild(tracks, timeline.playheadUs)
    }

    fun removeClip(timeline: Timeline, clipId: String): Timeline? {
        val location = findClip(timeline, clipId) ?: return null
        if (timeline.tracks[location.first].locked) return null
        val tracks = copyTracks(timeline)
        tracks[location.first].clips.removeAll { it.id == clipId }
        return rebuild(tracks, timeline.playheadUs)
    }

    fun moveClip(
        timeline: Timeline,
        clipId: String,
        targetTrackId: String,
        newStartUs: Long
    ): Timeline? {
        if (newStartUs < 0L) return null
        val source = findClip(timeline, clipId) ?: return null
        val targetIndex = timeline.tracks.indexOfFirst { it.id == targetTrackId }
        if (targetIndex < 0 || timeline.tracks[source.first].locked ||
            timeline.tracks[targetIndex].locked) return null

        val original = timeline.tracks[source.first].clips[source.second]
        if (newStartUs > Long.MAX_VALUE - original.durationUs) return null

        val tracks = copyTracks(timeline)
        tracks[source.first].clips.removeAll { it.id == clipId }
        tracks[targetIndex].clips.add(
            original.copy(startUs = newStartUs, trackIndex = targetIndex)
        )
        tracks[targetIndex].clips.sortBy { it.startUs }
        return rebuild(tracks, timeline.playheadUs)
    }

    /**
     * Trims the leading edge while preserving the clip's source-to-timeline
     * mapping. Moving the start right advances sourceStartUs; moving it left
     * reveals earlier source media when that range remains non-negative.
     */
    fun trimStart(
        timeline: Timeline,
        clipId: String,
        newStartUs: Long,
        newDurationUs: Long
    ): Timeline? {
        val location = findClip(timeline, clipId) ?: return null
        if (timeline.tracks[location.first].locked || newStartUs < 0L ||
            newDurationUs <= 0L || newStartUs > Long.MAX_VALUE - newDurationUs) return null
        val original = timeline.tracks[location.first].clips[location.second]
        val delta = try {
            Math.subtractExact(newStartUs, original.startUs)
        } catch (_: ArithmeticException) {
            return null
        }
        val newSourceStart = try {
            Math.addExact(original.sourceStartUs, delta)
        } catch (_: ArithmeticException) {
            return null
        }
        if (newSourceStart < 0L) return null

        val tracks = copyTracks(timeline)
        val target = tracks[location.first]
        val index = target.clips.indexOfFirst { it.id == clipId }
        target.clips[index] = original.copy(
            startUs = newStartUs,
            sourceStartUs = newSourceStart,
            durationUs = newDurationUs
        )
        target.clips.sortBy { it.startUs }
        return rebuild(tracks, timeline.playheadUs)
    }

    fun trimEnd(
        timeline: Timeline,
        clipId: String,
        newDurationUs: Long
    ): Timeline? {
        val location = findClip(timeline, clipId) ?: return null
        if (timeline.tracks[location.first].locked || newDurationUs <= 0L) return null
        val original = timeline.tracks[location.first].clips[location.second]
        if (original.startUs > Long.MAX_VALUE - newDurationUs) return null

        val tracks = copyTracks(timeline)
        val target = tracks[location.first]
        val index = target.clips.indexOfFirst { it.id == clipId }
        target.clips[index] = original.copy(durationUs = newDurationUs)
        return rebuild(tracks, timeline.playheadUs)
    }

    fun splitClip(
        timeline: Timeline,
        clipId: String,
        playheadUs: Long,
        secondClipId: String
    ): Timeline? {
        val location = findClip(timeline, clipId) ?: return null
        if (timeline.tracks[location.first].locked || secondClipId.isBlank() ||
            timeline.tracks.any { track -> track.clips.any { it.id == secondClipId } }) return null
        val original = timeline.tracks[location.first].clips[location.second]
        if (playheadUs < original.startUs || original.startUs > Long.MAX_VALUE - original.durationUs) {
            return null
        }
        val offset = playheadUs - original.startUs
        val remaining = original.durationUs - offset
        if (offset < MIN_SPLIT_SEGMENT_US || remaining < MIN_SPLIT_SEGMENT_US) return null
        if (original.sourceStartUs > Long.MAX_VALUE - offset) return null

        val tracks = copyTracks(timeline)
        val target = tracks[location.first]
        target.clips.removeAll { it.id == clipId }
        target.clips.add(original.copy(durationUs = offset))
        target.clips.add(
            original.copy(
                id = secondClipId,
                startUs = playheadUs,
                sourceStartUs = original.sourceStartUs + offset,
                durationUs = remaining
            )
        )
        target.clips.sortBy { it.startUs }
        return rebuild(tracks, timeline.playheadUs)
    }

    fun seek(timeline: Timeline, positionUs: Long): Timeline {
        val duration = calculatedDuration(timeline.tracks)
        return Timeline(
            tracks = copyTracks(timeline),
            durationUs = duration,
            playheadUs = positionUs.coerceIn(0L, duration)
        )
    }

    private fun isValidClip(clip: TimelineClip): Boolean =
        clip.id.isNotBlank() &&
            clip.startUs >= 0L &&
            clip.sourceStartUs >= 0L &&
            clip.durationUs > 0L &&
            clip.startUs <= Long.MAX_VALUE - clip.durationUs &&
            clip.sourceStartUs <= Long.MAX_VALUE - clip.durationUs

    private fun findClip(timeline: Timeline, clipId: String): Pair<Int, Int>? {
        timeline.tracks.forEachIndexed { trackIndex, track ->
            val clipIndex = track.clips.indexOfFirst { it.id == clipId }
            if (clipIndex >= 0) return trackIndex to clipIndex
        }
        return null
    }

    private fun copyTracks(timeline: Timeline): MutableList<TimelineTrack> =
        timeline.tracks.map { track ->
            track.copy(clips = track.clips.map { it.copy() }.toMutableList())
        }.toMutableList()

    private fun calculatedDuration(tracks: List<TimelineTrack>): Long =
        tracks.asSequence()
            .flatMap { it.clips.asSequence() }
            .map { it.endUs }
            .maxOrNull() ?: 0L

    private fun rebuild(tracks: MutableList<TimelineTrack>, playheadUs: Long): Timeline {
        val duration = calculatedDuration(tracks)
        return Timeline(
            tracks = tracks,
            durationUs = duration,
            playheadUs = playheadUs.coerceIn(0L, duration)
        )
    }
}
