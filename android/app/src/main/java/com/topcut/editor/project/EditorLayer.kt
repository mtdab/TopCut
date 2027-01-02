package com.topcut.editor.project

import org.json.JSONArray
import org.json.JSONObject

data class LayerIdentity(val id: String, val parentId: String?)

data class LayerTransform(
    val x: Float = 0f,
    val y: Float = 0f,
    val scaleX: Float = 1f,
    val scaleY: Float = 1f,
    val rotation: Float = 0f,
    val rotationX: Float = 0f,
    val rotationY: Float = 0f,
    val opacity: Float = 1f,
    val anchorX: Float = 0.5f,
    val anchorY: Float = 0.5f
) {
    fun normalized() = copy(
        x = x.coerceIn(-10000f, 10000f),
        y = y.coerceIn(-10000f, 10000f),
        scaleX = scaleX.coerceIn(0.01f, 10f),
        scaleY = scaleY.coerceIn(0.01f, 10f),
        rotation = rotation.coerceIn(-3600f, 3600f),
        rotationX = rotationX.coerceIn(-80f, 80f),
        rotationY = rotationY.coerceIn(-80f, 80f),
        opacity = opacity.coerceIn(0f, 1f),
        anchorX = anchorX.coerceIn(0f, 1f),
        anchorY = anchorY.coerceIn(0f, 1f)
    )
}

object EditorLayerRules {
    fun hasValidParentGraph(layers: List<LayerIdentity>): Boolean {
        if (layers.size > 512) return false
        val ids = layers.map { it.id }
        if (ids.any { it.isBlank() } || ids.toSet().size != ids.size) return false

        val parents = layers.associate { it.id to it.parentId?.takeIf(String::isNotBlank) }
        if (parents.any { (id, parent) ->
                parent != null && (parent == id || !parents.containsKey(parent))
            }) return false

        val state = HashMap<String, Int>()
        fun visit(id: String): Boolean {
            when (state[id]) {
                1 -> return false
                2 -> return true
            }
            state[id] = 1
            val parent = parents[id]
            if (parent != null && !visit(parent)) return false
            state[id] = 2
            return true
        }
        return ids.all(::visit)
    }
}

object EditorLayerJson {
    private val validEasing = setOf("linear", "easeIn", "easeOut", "easeInOut", "hold")

    private fun finite(json: JSONObject, key: String, fallback: Float): Float {
        val value = json.optDouble(key, fallback.toDouble())
        return if (value.isFinite()) value.toFloat() else fallback
    }

    private fun transformJson(source: JSONObject?): JSONObject {
        val raw = source ?: JSONObject()
        val value = LayerTransform(
            x = finite(raw, "x", 0f),
            y = finite(raw, "y", 0f),
            scaleX = finite(raw, "scaleX", 1f),
            scaleY = finite(raw, "scaleY", 1f),
            rotation = finite(raw, "rotation", 0f),
            rotationX = finite(raw, "rotationX", 0f),
            rotationY = finite(raw, "rotationY", 0f),
            opacity = finite(raw, "opacity", 1f),
            anchorX = finite(raw, "anchorX", 0.5f),
            anchorY = finite(raw, "anchorY", 0.5f)
        ).normalized()
        return JSONObject().apply {
            put("x", value.x); put("y", value.y)
            put("scaleX", value.scaleX); put("scaleY", value.scaleY)
            put("rotation", value.rotation)
            put("rotationX", value.rotationX); put("rotationY", value.rotationY)
            put("opacity", value.opacity)
            put("anchorX", value.anchorX); put("anchorY", value.anchorY)
        }
    }

    fun normalizeClip(source: JSONObject): JSONObject {
        val clip = JSONObject(source.toString())
        clip.put("layerSchemaVersion", 2)
        clip.put("transform", transformJson(clip.optJSONObject("transform")))

        val rawParent = clip.opt("parentId")
        val parentId = rawParent?.takeUnless { it == JSONObject.NULL }?.toString()
            ?.takeIf { it.isNotBlank() && it != "null" }
        clip.put("parentId", parentId ?: JSONObject.NULL)

        val keyframes = JSONArray()
        val sourceFrames = clip.optJSONArray("transformKeyframes") ?: JSONArray()
        val seen = HashSet<Long>()
        for (index in 0 until minOf(sourceFrames.length(), 1000)) {
            val frame = sourceFrames.optJSONObject(index) ?: continue
            val timeMs = frame.optLong("timeMs", -1L)
            if (timeMs < 0L || !seen.add(timeMs)) continue
            val easing = frame.optString("easing", "linear")
                .takeIf { it in validEasing } ?: "linear"
            keyframes.put(JSONObject().apply {
                put("timeMs", timeMs)
                put("easing", easing)
                put("transform", transformJson(frame.optJSONObject("transform")))
            })
        }
        clip.put("transformKeyframes", keyframes)

        val rawMask = clip.optJSONObject("mask") ?: JSONObject()
        val maskType = rawMask.optString("type", "none")
            .takeIf { it in setOf("none", "rectangle", "rounded", "ellipse") } ?: "none"
        clip.put("mask", JSONObject().apply {
            put("type", maskType)
            put("feather", finite(rawMask, "feather", 0f).coerceIn(0f, 100f))
            put("x", finite(rawMask, "x", 0f).coerceIn(0f, 1f))
            put("y", finite(rawMask, "y", 0f).coerceIn(0f, 1f))
            put("width", finite(rawMask, "width", 1f).coerceIn(0.01f, 1f))
            put("height", finite(rawMask, "height", 1f).coerceIn(0.01f, 1f))
        })

        val rawAudio = clip.optJSONObject("audioSettings") ?: JSONObject()
        clip.put("audioSettings", JSONObject().apply {
            put("volume", finite(rawAudio, "volume", 1f).coerceIn(0f, 1f))
            put("muted", rawAudio.optBoolean("muted", false))
            put("fadeInMs", rawAudio.optLong("fadeInMs", 0L).coerceIn(0L, 30000L))
            put("fadeOutMs", rawAudio.optLong("fadeOutMs", 0L).coerceIn(0L, 30000L))
        })
        return clip
    }

    fun identity(clip: JSONObject): LayerIdentity {
        val rawParent = clip.opt("parentId")
        val parentId = rawParent?.takeUnless { it == JSONObject.NULL }?.toString()
            ?.takeIf { it.isNotBlank() && it != "null" }
        return LayerIdentity(clip.optString("id", ""), parentId)
    }
}
