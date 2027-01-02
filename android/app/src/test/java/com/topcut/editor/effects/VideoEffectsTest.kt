package com.topcut.editor.effects

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoEffectsTest {
    @Test
    fun keyframesInterpolateValuesBetweenFrames() {
        val track = KeyframeTrack()
        track.add(Keyframe(0L, "brightness", 0f))
        track.add(Keyframe(1_000L, "brightness", 100f))

        assertEquals(0f, track.valueAt("brightness", 0L, 12f), 0.001f)
        assertEquals(50f, track.valueAt("brightness", 500L, 12f), 0.001f)
        assertEquals(100f, track.valueAt("brightness", 1_500L, 12f), 0.001f)
    }

    @Test
    fun keyframeAtSamePropertyAndTimeReplacesPreviousValue() {
        val track = KeyframeTrack()
        track.add(Keyframe(200L, "contrast", 90f))
        track.add(Keyframe(200L, "contrast", 130f))

        val frames = track.all()
        assertEquals(1, frames.size)
        assertEquals(130f, frames.single().value, 0.001f)
    }

    @Test
    fun unrelatedPropertiesRemainIndependent() {
        val track = KeyframeTrack()
        track.add(Keyframe(0L, "brightness", 10f))
        track.add(Keyframe(0L, "saturation", 150f))

        assertEquals(10f, track.valueAt("brightness", 0L, 0f), 0.001f)
        assertEquals(150f, track.valueAt("saturation", 0L, 100f), 0.001f)
        assertTrue(track.all().all { it.timeMs >= 0L })
    }
}
