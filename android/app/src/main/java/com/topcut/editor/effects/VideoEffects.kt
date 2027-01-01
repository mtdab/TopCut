package com.topcut.editor.effects

import org.json.JSONArray
import org.json.JSONObject

data class EffectSettings(
    val brightness: Float = 0f,
    val contrast: Float = 1f,
    val saturation: Float = 1f,
    val temperature: Float = 0f,
    val tint: Float = 0f,
    val filter: String = "none"
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("brightness", brightness.toDouble())
        put("contrast", contrast.toDouble())
        put("saturation", saturation.toDouble())
        put("temperature", temperature.toDouble())
        put("tint", tint.toDouble())
        put("filter", filter)
    }

    companion object {
        fun fromJson(json: JSONObject) = EffectSettings(
            brightness = json.optDouble("brightness", 0.0).toFloat(),
            contrast = json.optDouble("contrast", 1.0).toFloat(),
            saturation = json.optDouble("saturation", 1.0).toFloat(),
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
    fun toJson(): JSONObject = JSONObject().apply {
        put("timeMs", timeMs)
        put("property", property)
        put("value", value.toDouble())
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
        frames.removeAll {
            it.timeMs == timeMs && it.property == property
        }
    }

    fun all(): List<Keyframe> = frames.toList()

    fun valueAt(property: String, timeMs: Long): Float? {
        val points = frames
            .filter { it.property == property }
            .sortedBy { it.timeMs }

        if (points.isEmpty()) return null
        if (timeMs <= points.first().timeMs) return points.first().value
        if (timeMs >= points.last().timeMs) return points.last().value

        val rightIndex = points.indexOfFirst { it.timeMs >= timeMs }
        val left = points[rightIndex - 1]
        val right = points[rightIndex]

        val span = (right.timeMs - left.timeMs).toFloat()
        if (span <= 0f) return right.value

        val progress = (timeMs - left.timeMs) / span
        return left.value + (right.value - left.value) * progress
    }

    fun toJson(): JSONArray = JSONArray().apply {
        frames.forEach { put(it.toJson()) }
    }

    fun load(json: JSONArray) {
        frames.clear()
        for (i in 0 until json.length()) {
            val item = json.optJSONObject(i) ?: continue
            add(
                Keyframe(
                    timeMs = item.optLong("timeMs"),
                    property = item.optString("property"),
                    value = item.optDouble("value").toFloat()
                )
            )
        }
    }
}

data class ClipEffect(
    val clipId: String,
    var settings: EffectSettings = EffectSettings(),
    val keyframes: KeyframeTrack = KeyframeTrack()
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("clipId", clipId)
        put("settings", settings.toJson())
        put("keyframes", keyframes.toJson())
    }
}
