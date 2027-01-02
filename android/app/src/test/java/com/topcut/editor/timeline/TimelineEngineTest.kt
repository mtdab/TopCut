package com.topcut.editor.timeline

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TimelineEngineTest {
    private fun baseTimeline(): Timeline = Timeline(
        tracks = mutableListOf(
            TimelineTrack("v1", "Video 1", TrackType.VIDEO),
            TimelineTrack("a1", "Audio 1", TrackType.AUDIO)
        ),
        durationUs = 5_000_000L,
        playheadUs = 1_000_000L
    ).also {
        it.tracks[0].clips.add(
            TimelineClip("clip-a", "content://a", "video", 0L, 0L, 2_000_000L, 0)
        )
        it.tracks[0].clips.add(
            TimelineClip("clip-b", "content://b", "video", 3_000_000L, 500_000L, 2_000_000L, 0)
        )
    }

    @Test
    fun validatesUniqueIdsAndSafeClipTiming() {
        assertTrue(TimelineEngine.isValid(baseTimeline()))
        val duplicate = baseTimeline()
        duplicate.tracks[1].clips.add(
            TimelineClip("clip-a", "content://x", "audio", 0L, 0L, 1L, 1)
        )
        assertFalse(TimelineEngine.isValid(duplicate))
        val overflow = baseTimeline()
        overflow.tracks[0].clips[0].startUs = Long.MAX_VALUE
        assertFalse(TimelineEngine.isValid(overflow))
    }

    @Test
    fun addClipSortsByStartAndPreservesGaps() {
        val original = baseTimeline()
        val updated = TimelineEngine.addClip(
            original, "v1",
            TimelineClip("clip-c", "content://c", "video", 2_500_000L, 0L, 250_000L)
        )
        assertEquals(listOf("clip-a", "clip-c", "clip-b"),
            updated?.tracks?.get(0)?.clips?.map { it.id })
        assertEquals(5_000_000L, updated?.durationUs)
        assertEquals(2, original.tracks[0].clips.size)
    }

    @Test
    fun moveClipChangesTrackAndTimeWithoutChangingSourceRange() {
        val updated = TimelineEngine.moveClip(baseTimeline(), "clip-a", "a1", 4_000_000L)
        val moved = updated?.tracks?.get(1)?.clips?.single()
        assertEquals(4_000_000L, moved?.startUs)
        assertEquals(0L, moved?.sourceStartUs)
        assertEquals(2_000_000L, moved?.durationUs)
        assertEquals(6_000_000L, updated?.durationUs)
    }

    @Test
    fun lockedTracksRejectMutations() {
        val timeline = baseTimeline()
        timeline.tracks[1].locked = true
        assertNull(TimelineEngine.moveClip(timeline, "clip-a", "a1", 0L))
        assertNull(TimelineEngine.addClip(
            timeline, "a1", TimelineClip("new", "content://x", "audio", 0L, 0L, 1L)
        ))
    }

    @Test
    fun trimStartKeepsSourceMappingAndTrimEndUpdatesDuration() {
        val trimmedStart = TimelineEngine.trimStart(
            baseTimeline(), "clip-a", 500_000L, 1_000_000L
        )
        val clip = trimmedStart?.tracks?.get(0)?.clips?.first()
        assertEquals(500_000L, clip?.startUs)
        assertEquals(500_000L, clip?.sourceStartUs)
        assertEquals(1_000_000L, clip?.durationUs)

        val trimmedEnd = TimelineEngine.trimEnd(baseTimeline(), "clip-a", 750_000L)
        assertEquals(750_000L, trimmedEnd?.tracks?.get(0)?.clips?.first()?.durationUs)
    }

    @Test
    fun splitCreatesTwoContiguousClipsAndAdvancesSourceOffset() {
        val updated = TimelineEngine.splitClip(
            baseTimeline(), "clip-a", 750_000L, "clip-a-right"
        )
        val clips = updated?.tracks?.get(0)?.clips
        assertEquals(3, clips?.size)
        assertEquals(750_000L, clips?.get(0)?.durationUs)
        assertEquals(750_000L, clips?.get(1)?.startUs)
        assertEquals(750_000L, clips?.get(1)?.sourceStartUs)
        assertEquals(1_250_000L, clips?.get(1)?.durationUs)
    }

    @Test
    fun splitRejectsSegmentsShorterThanMinimumAndDuplicateIds() {
        assertNull(TimelineEngine.splitClip(baseTimeline(), "clip-a", 50_000L, "right"))
        assertNull(TimelineEngine.splitClip(baseTimeline(), "clip-a", 1_950_000L, "right"))
        assertNull(TimelineEngine.splitClip(baseTimeline(), "clip-a", 1_000_000L, "clip-b"))
    }

    @Test
    fun removeRecalculatesDurationAndSeekClampsPlayhead() {
        val shortened = TimelineEngine.removeClip(baseTimeline(), "clip-b")
        assertEquals(2_000_000L, shortened?.durationUs)
        assertEquals(2_000_000L, shortened?.playheadUs)

        val sought = TimelineEngine.seek(baseTimeline(), 99_000_000L)
        assertEquals(5_000_000L, sought.playheadUs)
    }

    @Test
    fun rejectsMissingTracksClipsAndInvalidTiming() {
        val timeline = baseTimeline()
        assertNull(TimelineEngine.addClip(
            timeline, "missing", TimelineClip("new", "content://x", "video", 0L, 0L, 1L)
        ))
        assertNull(TimelineEngine.moveClip(timeline, "missing", "v1", 0L))
        assertNull(TimelineEngine.trimEnd(timeline, "clip-a", 0L))
        assertNull(TimelineEngine.moveClip(timeline, "clip-a", "v1", -1L))
    }
}
