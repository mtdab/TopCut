package com.topcut.editor.effects

import org.json.JSONArray
import org.json.JSONObject

data class EffectSettings(
    val brightness: Float = 0f,
    val contrast: Float = 100f,
    val saturation: Float = 100f,
    val temperature: Float = 0f,
    val tint: Float = 0f,
    val filter: String = "none"
) {
    fun toJson() = JSONObject().apply {
        put("brightness", brightness)
        put("contrast", contrast)
        put("saturation", saturation)
        put("temperature", temperature)
        put("tint", tint)
        put("filter", filter)
    }

    companion object {
        fun fromJson(json: JSONObject) = EffectSettings(
            brightness = json.optDouble("brightness", 0.0).toFloat(),
            contrast = json.optDouble("contrast", 100.0).toFloat(),
            saturation = json.optDouble("saturation", 100.0).toFloat(),
            temperature = json.optDouble("temperature", 0.0).toFloat(),
            tint = json.optDouble("tint", 0.0).toFloat(),
            filter = json.optString("filter", "none")
        )
    }
}

data class Keyframe(
    val timeMs: Long,
    val property: String,
    val value: Float
) {
    fun toJson() = JSONObject().apply {
        put("timeMs", timeMs)
        put("property", property)
        put("value", value)
    }
}

class KeyframeTrack {
    private val frames = mutableListOf<Keyframe>()

    fun add(frame: Keyframe) {
        frames.removeAll {
            it.timeMs == frame.timeMs && it.property == frame.property
        }
        frames.add(frame)
        frames.sortBy { it.timeMs }
    }

    fun remove(timeMs: Long, property: String) {
        frames.removeAll { it.timeMs == timeMs && it.property == property }
    }

    fun all(): List<Keyframe> = frames.toList()

    fun valueAt(property: String, timeMs: Long, fallback: Float): Float {
        val matching = frames.filter { it.property == property }.sortedBy { it.timeMs }
        if (matching.isEmpty()) return fallback

        val before = matching.lastOrNull { it.timeMs <= timeMs }
        val after = matching.firstOrNull { it.timeMs >= timeMs }

        if (before == null) return after!!.value
        if (after == null) return before.value
        if (before.timeMs == after.timeMs) return before.value

        val progress = (timeMs - before.timeMs).toFloat() /
            (after.timeMs - before.timeMs).toFloat()

        return before.value + (after.value - before.value) * progress
    }

    fun toJson() = JSONArray().apply {
        frames.forEach { put(it.toJson()) }
    }

    companion object {
        fun load(array: JSONArray): KeyframeTrack {
            val track = KeyframeTrack()

            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                val time = item.optLong("timeMs", 0L)

                if (item.has("property")) {
                    track.add(
                        Keyframe(
                            time,
                            item.optString("property"),
                            item.optDouble("value", 0.0).toFloat()
                        )
                    )
                } else {
                    // Supports the grouped keyframe format from the earlier editor UI.
                    val settings = item.optJSONObject("settings") ?: continue
                    val keys = settings.keys()
                    while (keys.hasNext()) {
                        val key = keys.next()
                        if (key == "filter") continue
                        if (settings.has(key)) {
                            track.add(
                                Keyframe(
                                    time,
                                    key,
                                    settings.optDouble(key, 0.0).toFloat()
                                )
                            )
                        }
                    }
                }
            }

            return track
        }
    }
}

data class ClipEffect(
    val clipId: String,
    val settings: EffectSettings = EffectSettings(),
    val keyframes: KeyframeTrack = KeyframeTrack()
) {
    fun toJson() = JSONObject().apply {
        put("clipId", clipId)
        put("settings", settings.toJson())
        put("keyframes", keyframes.toJson())
    }
}
