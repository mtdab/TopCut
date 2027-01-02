package com.topcut.editor.effects

import android.content.Context
import org.json.JSONObject

class EffectRepository(context: Context, ownerId: String) {
    init {
        require(com.topcut.editor.account.AccountWorkspaceIds.isValid(ownerId)) { "Invalid workspace ID" }
    }
    private val preferences = context.getSharedPreferences(
        "topcut_effects_$ownerId",
        Context.MODE_PRIVATE
    )

    private fun scopedKey(projectId: String, clipId: String): String {
        require(projectId.isNotBlank()) { "Project ID cannot be blank" }
        require(clipId.isNotBlank()) { "Clip ID cannot be blank" }
        return "project:$projectId:clip:$clipId"
    }

    @Synchronized
    fun save(projectId: String, effect: ClipEffect): Boolean {
        return preferences.edit()
            .putString(scopedKey(projectId, effect.clipId), effect.toJson().toString())
            .commit()
    }

    @Synchronized
    fun load(projectId: String, clipId: String): ClipEffect? {
        val key = scopedKey(projectId, clipId)
        var raw = preferences.getString(key, null)

        // One-time best-effort migration of legacy clipId-only records.
        // Old records cannot identify their original project, so the first
        // project that loads the matching clip claims that legacy record.
        if (raw == null) {
            val legacy = preferences.getString(clipId, null) ?: return null
            raw = legacy
            preferences.edit()
                .putString(key, legacy)
                .remove(clipId)
                .commit()
        }

        return decode(clipId, raw)
    }

    private fun decode(clipId: String, raw: String): ClipEffect? {
        return try {
            val json = JSONObject(raw)
            val settings = EffectSettings.fromJson(
                json.optJSONObject("settings") ?: JSONObject()
            )
            val keyframes = KeyframeTrack.load(
                json.optJSONArray("keyframes") ?: org.json.JSONArray()
            )
            ClipEffect(clipId, settings, keyframes)
        } catch (_: Exception) {
            null
        }
    }

    @Synchronized
    fun copyClip(projectId: String, sourceClipId: String, targetClipId: String): Boolean {
        val source = load(projectId, sourceClipId) ?: return true
        val copied = ClipEffect(targetClipId, source.settings, source.keyframes)
        return save(projectId, copied)
    }

    @Synchronized
    fun copyProjectEffects(
        sourceProjectId: String,
        targetProjectId: String,
        clipIdMap: Map<String, String>
    ): Boolean {
        return clipIdMap.all { (sourceClipId, targetClipId) ->
            val source = load(sourceProjectId, sourceClipId)
            source == null || save(
                targetProjectId,
                ClipEffect(targetClipId, source.settings, source.keyframes)
            )
        }
    }

    @Synchronized
    fun splitClip(
        projectId: String,
        sourceClipId: String,
        targetClipId: String,
        splitAtMs: Long
    ): Boolean {
        if (splitAtMs < 0L) return false
        val source = load(projectId, sourceClipId) ?: return true
        val frames = source.keyframes.all()
        if (frames.isEmpty()) {
            return save(projectId, ClipEffect(targetClipId, source.settings))
        }

        val properties = frames.map { it.property }.distinct()
        val firstTrack = KeyframeTrack()
        val secondTrack = KeyframeTrack()

        properties.forEach { property ->
            val fallback = when (property) {
                "brightness" -> source.settings.brightness
                "contrast" -> source.settings.contrast
                "saturation" -> source.settings.saturation
                "temperature" -> source.settings.temperature
                "tint" -> source.settings.tint
                else -> 0f
            }
            val boundaryValue = source.keyframes.valueAt(
                property,
                splitAtMs,
                fallback
            )

            frames.filter {
                it.property == property && it.timeMs < splitAtMs
            }.forEach(firstTrack::add)
            firstTrack.add(Keyframe(splitAtMs, property, boundaryValue))

            secondTrack.add(Keyframe(0L, property, boundaryValue))
            frames.filter {
                it.property == property && it.timeMs > splitAtMs
            }.forEach { frame ->
                secondTrack.add(
                    Keyframe(
                        frame.timeMs - splitAtMs,
                        frame.property,
                        frame.value
                    )
                )
            }
        }

        val firstEffect = ClipEffect(sourceClipId, source.settings, firstTrack)
        val secondEffect = ClipEffect(targetClipId, source.settings, secondTrack)

        if (!save(projectId, secondEffect)) return false
        if (!save(projectId, firstEffect)) {
            delete(projectId, targetClipId)
            return false
        }
        return true
    }

    @Synchronized
    fun delete(projectId: String, clipId: String): Boolean {
        return preferences.edit().remove(scopedKey(projectId, clipId)).commit()
    }

    @Synchronized
    fun deleteProject(projectId: String): Boolean {
        val prefix = "project:$projectId:clip:"
        val editor = preferences.edit()
        preferences.all.keys.filter { it.startsWith(prefix) }.forEach(editor::remove)
        return editor.commit()
    }

    @Synchronized
    fun list(projectId: String): List<ClipEffect> {
        val prefix = "project:$projectId:clip:"
        return preferences.all.keys
            .filter { it.startsWith(prefix) }
            .mapNotNull { key ->
                val clipId = key.removePrefix(prefix)
                preferences.getString(key, null)?.let { decode(clipId, it) }
            }
    }
}
