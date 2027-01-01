package com.topcut.editor.effects

import android.content.Context
import org.json.JSONObject

class EffectRepository(context: Context) {
    private val preferences = context.getSharedPreferences(
        "topcut_effects",
        Context.MODE_PRIVATE
    )

    fun save(effect: ClipEffect) {
        preferences.edit()
            .putString(effect.clipId, effect.toJson().toString())
            .apply()
    }

    fun load(clipId: String): ClipEffect? {
        val raw = preferences.getString(clipId, null) ?: return null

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

    fun list(): List<ClipEffect> {
        return preferences.all.keys.mapNotNull { load(it) }
    }

    fun delete(clipId: String) {
        preferences.edit().remove(clipId).apply()
    }
}
