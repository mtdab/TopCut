package com.topcut.editor.timeline

object TimelineMath {
    /**
     * Horizontal scroll needed to keep a timeline position under a fixed
     * centered playhead. pixelsPerSecond is the current visual timeline scale.
     */
    fun centeredScrollOffsetPx(
        positionMs: Long,
        pixelsPerSecond: Float,
        viewportWidthPx: Int
    ): Int {
        if (viewportWidthPx <= 0 || !pixelsPerSecond.isFinite() || pixelsPerSecond <= 0f) return 0
        val positionPx = (positionMs.coerceAtLeast(0L) / 1000.0) * pixelsPerSecond
        return (positionPx - viewportWidthPx / 2.0).coerceAtLeast(0.0)
            .coerceAtMost(Int.MAX_VALUE.toDouble()).toInt()
    }

    data class SeekTarget(
        val clipIndex: Int,
        val clipPositionMs: Long,
        val timelinePositionMs: Long,
        val isGap: Boolean = false,
        val gapStartMs: Long? = null,
        val gapEndMs: Long? = null
    )

    fun seekTarget(
        clipStartsMs: List<Long>,
        clipDurationsMs: List<Long>,
        timelinePositionMs: Long
    ): SeekTarget? {
        if (clipStartsMs.isEmpty() ||
            clipStartsMs.size != clipDurationsMs.size ||
            clipDurationsMs.any { it <= 0L }) {
            return null
        }

        val position = timelinePositionMs.coerceAtLeast(0L)
        for (index in clipStartsMs.indices) {
            val start = clipStartsMs[index].coerceAtLeast(0L)
            val duration = clipDurationsMs[index]
            val end = start + duration

            if (position < start) {
                val previousEnd = if (index == 0) 0L else {
                    clipStartsMs[index - 1].coerceAtLeast(0L) +
                        clipDurationsMs[index - 1]
                }
                if (position >= previousEnd) {
                    return SeekTarget(
                        clipIndex = index,
                        clipPositionMs = 0L,
                        timelinePositionMs = position,
                        isGap = true,
                        gapStartMs = previousEnd,
                        gapEndMs = start
                    )
                }
            }

            if (position < end) {
                val offset = (position - start).coerceAtLeast(0L)
                return SeekTarget(index, offset, start + offset)
            }
        }

        val last = clipStartsMs.lastIndex
        val lastStart = clipStartsMs[last].coerceAtLeast(0L)
        val lastDuration = clipDurationsMs[last]
        val lastOffset = (lastDuration - 1L).coerceAtLeast(0L)
        return SeekTarget(
            clipIndex = last,
            clipPositionMs = lastOffset,
            timelinePositionMs = lastStart + lastOffset
        )
    }

    fun timelinePositionForPlayer(
        clipStartsMs: List<Long>,
        clipDurationsMs: List<Long>,
        clipIndex: Int,
        playerPositionMs: Long
    ): Long {
        val start = clipStartsMs.getOrNull(clipIndex)?.coerceAtLeast(0L) ?: return 0L
        val duration = clipDurationsMs.getOrNull(clipIndex)?.coerceAtLeast(1L)
            ?: return start
        return start + playerPositionMs.coerceIn(0L, duration)
    }

    fun isValidClipTiming(
        startUs: Long,
        sourceStartUs: Long,
        durationUs: Long,
        sourceDurationUs: Long
    ): Boolean {
        if (startUs < 0L || sourceStartUs < 0L || durationUs <= 0L) return false
        if (startUs > Long.MAX_VALUE - durationUs) return false
        if (sourceDurationUs > 0L) {
            if (sourceStartUs > sourceDurationUs) return false
            if (durationUs > sourceDurationUs - sourceStartUs) return false
        }
        return true
    }
}
