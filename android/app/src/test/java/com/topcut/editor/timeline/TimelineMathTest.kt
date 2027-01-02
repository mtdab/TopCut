package com.topcut.editor.timeline

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TimelineMathTest {
    @Test
    fun seekMapsTimelineGapsToNextClipWithoutLosingStartOffset() {
        val result = TimelineMath.seekTarget(
            clipStartsMs = listOf(0L, 2_000L, 5_500L),
            clipDurationsMs = listOf(1_000L, 1_500L, 2_000L),
            timelinePositionMs = 1_500L
        )

        assertEquals(1, result?.clipIndex)
        assertEquals(0L, result?.clipPositionMs)
        assertEquals(2_000L, result?.timelinePositionMs)
    }

    @Test
    fun seekWithinClipKeepsItsTimelineOffset() {
        val result = TimelineMath.seekTarget(
            listOf(0L, 2_000L),
            listOf(1_000L, 1_500L),
            2_750L
        )

        assertEquals(1, result?.clipIndex)
        assertEquals(750L, result?.clipPositionMs)
        assertEquals(2_750L, result?.timelinePositionMs)
    }

    @Test
    fun seekAfterTimelineClampsToLastClipEnd() {
        val result = TimelineMath.seekTarget(
            listOf(0L, 2_000L),
            listOf(1_000L, 1_500L),
            9_000L
        )

        assertEquals(1, result?.clipIndex)
        assertEquals(1_499L, result?.clipPositionMs)
        assertEquals(3_499L, result?.timelinePositionMs)
    }

    @Test
    fun rejectsInvalidSourceRangesAndNegativeTimelineValues() {
        assertFalse(TimelineMath.isValidClipTiming(-1L, 0L, 1L, 0L))
        assertFalse(TimelineMath.isValidClipTiming(0L, -1L, 1L, 0L))
        assertFalse(TimelineMath.isValidClipTiming(0L, 9_000L, 2_000L, 10_000L))
        assertFalse(TimelineMath.isValidClipTiming(0L, 0L, 0L, 0L))
        assertTrue(TimelineMath.isValidClipTiming(500L, 4_000L, 6_000L, 10_000L))
    }

    @Test
    fun emptySeekTimelineReturnsNull() {
        assertNull(TimelineMath.seekTarget(emptyList(), emptyList(), 0L))
    }
}
