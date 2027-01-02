package com.topcut.editor.timeline

object TimelineMath {
    data class SeekTarget(
        val clipIndex: Int,
        val clipPositionMs: Long,
        val timelinePositionMs: Long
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
        val index = clipStartsMs.indices.firstOrNull { candidate ->
            val start = clipStartsMs[candidate].coerceAtLeast(0L)
            val duration = clipDurationsMs[candidate]
            position < start + duration
        } ?: clipStartsMs.lastIndex

        val start = clipStartsMs[index].coerceAtLeast(0L)
        val duration = clipDurationsMs[index]
        val offset = (position - start).coerceIn(0L, duration - 1L)

        return SeekTarget(
            clipIndex = index,
            clipPositionMs = offset,
            timelinePositionMs = start + offset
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
