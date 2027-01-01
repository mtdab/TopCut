package com.topcut.editor.effects

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

class EffectRepository(context: Context) {
    private val prefs = context.getSharedPreferences(
        "topcut_effects",
        Context.MODE_PRIVATE
    )

    fun save(effect: ClipEffect) {
        prefs.edit()
            .putString(effect.clipId, effect.toJson().toString())
            .apply()
    }

    fun load(clipId: String): ClipEffect? {
        val raw = prefs.getString(clipId, null) ?: return null

        return try {
            val json = JSONObject(raw)
            val effect = ClipEffect(
                clipId = json.optString("clipId", clipId),
                settings = EffectSettings.fromJson(
                    json.optJSONObject("settings") ?: JSONObject()
                )
            )
            effect.keyframes.load(
                json.optJSONArray("keyframes") ?: JSONArray()
            )
            effect
        } catch (_: Exception) {
            null
        }
    }

    fun list(): List<ClipEffect> {
        return prefs.all.keys.mapNotNull { load(it) }
    }

    fun delete(clipId: String) {
        prefs.edit().remove(clipId).apply()
    }
}
