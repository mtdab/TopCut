package com.topcut.editor.media

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

class MediaRepository(context: Context, ownerId: String) {
    init {
        require(com.topcut.editor.account.AccountWorkspaceIds.isValid(ownerId)) { "Invalid workspace ID" }
    }
    private val preferences = context.getSharedPreferences(
        "topcut_media_$ownerId",
        Context.MODE_PRIVATE
    )

    @Synchronized
    fun save(items: JSONArray) {
        val current = load()
        val merged = linkedMapOf<String, JSONObject>()

        for (i in 0 until current.length()) {
            val item = current.optJSONObject(i) ?: continue
            val uri = item.optString("uri")
            if (uri.isNotBlank()) merged[uri] = item
        }

        for (i in 0 until items.length()) {
            val item = items.optJSONObject(i) ?: continue
            val uri = item.optString("uri")
            if (uri.isNotBlank()) merged[uri] = item
        }

        val result = JSONArray()
        merged.values.forEach { result.put(it) }

        preferences.edit()
            .putString("items", result.toString())
            .apply()
    }

    @Synchronized
    fun load(): JSONArray {
        return try {
            JSONArray(preferences.getString("items", "[]"))
        } catch (_: Exception) {
            JSONArray()
        }
    }

    @Synchronized
    fun rename(uri: String, newName: String): Boolean {
        if (uri.isBlank() || newName.isBlank()) return false

        val current = load()
        var found = false

        for (i in 0 until current.length()) {
            val item = current.optJSONObject(i) ?: continue
            if (item.optString("uri") == uri) {
                item.put("name", newName.trim())
                found = true
                break
            }
        }

        if (found) {
            preferences.edit()
                .putString("items", current.toString())
                .apply()
        }

        return found
    }

    @Synchronized
    fun remove(uri: String) {
        val current = load()
        val result = JSONArray()

        for (i in 0 until current.length()) {
            val item = current.optJSONObject(i) ?: continue
            if (item.optString("uri") != uri) result.put(item)
        }

        preferences.edit()
            .putString("items", result.toString())
            .apply()
    }
}
