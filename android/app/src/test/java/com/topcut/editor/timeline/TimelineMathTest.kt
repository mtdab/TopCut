package com.topcut.editor.timeline

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TimelineMathTest {
    @Test
    fun centeredPlayheadScrollKeepsTimelinePositionAtViewportCenter() {
        assertEquals(0, TimelineMath.centeredScrollOffsetPx(0L, 42f, 400))
        assertEquals(640, TimelineMath.centeredScrollOffsetPx(20_000L, 42f, 400))
        assertEquals(1_700, TimelineMath.centeredScrollOffsetPx(10_000L, 180f, 200))
    }

    @Test
    fun centeredPlayheadScrollHandlesInvalidViewportAndScale() {
        assertEquals(0, TimelineMath.centeredScrollOffsetPx(10_000L, 42f, 0))
        assertEquals(0, TimelineMath.centeredScrollOffsetPx(10_000L, 0f, 400))
        assertEquals(0, TimelineMath.centeredScrollOffsetPx(-1L, 42f, 400))
    }

    @Test
    fun seekInsideGapRetainsTimelinePositionAndIdentifiesGapBounds() {
        val result = TimelineMath.seekTarget(
            clipStartsMs = listOf(0L, 2_000L, 5_500L),
            clipDurationsMs = listOf(1_000L, 1_500L, 2_000L),
            timelinePositionMs = 1_500L
        )

        assertEquals(1, result?.clipIndex)
        assertEquals(0L, result?.clipPositionMs)
        assertEquals(1_500L, result?.timelinePositionMs)
        assertTrue(result?.isGap == true)
        assertEquals(1_000L, result?.gapStartMs)
        assertEquals(2_000L, result?.gapEndMs)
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
        assertFalse(result?.isGap == true)
    }

    @Test
    fun seekBeforeFirstClipReturnsInitialGap() {
        val result = TimelineMath.seekTarget(
            listOf(500L),
            listOf(2_000L),
            100L
        )

        assertEquals(0, result?.clipIndex)
        assertTrue(result?.isGap == true)
        assertEquals(100L, result?.timelinePositionMs)
        assertEquals(0L, result?.gapStartMs)
        assertEquals(500L, result?.gapEndMs)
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
