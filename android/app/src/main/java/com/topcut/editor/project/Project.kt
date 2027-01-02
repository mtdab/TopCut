package com.topcut.editor.project

import org.json.JSONArray
import org.json.JSONObject

data class Project(
    val id: String,
    var name: String,
    val createdAt: Long,
    var updatedAt: Long,
    var width: Int = 1920,
    var height: Int = 1080,
    var frameRate: Int = 30,
    var clips: MutableList<JSONObject> = mutableListOf()
) {
    fun toJson(): JSONObject {
        val clipArray = JSONArray()
        clips.forEach { clipArray.put(it) }

        return JSONObject().apply {
            put("schemaVersion", 2)
            put("id", id)
            put("name", name)
            put("createdAt", createdAt)
            put("updatedAt", updatedAt)
            put("width", width)
            put("height", height)
            put("frameRate", frameRate)
            put("clips", clipArray)
        }
    }

    companion object {
        fun fromJson(json: JSONObject): Project {
            val clips = mutableListOf<JSONObject>()
            val array = json.optJSONArray("clips") ?: JSONArray()

            for (i in 0 until array.length()) {
                array.optJSONObject(i)?.let { clips.add(it) }
            }

            return Project(
                id = json.getString("id"),
                name = json.optString("name", "Untitled Project"),
                createdAt = json.optLong("createdAt"),
                updatedAt = json.optLong("updatedAt"),
                width = json.optInt("width", 1920),
                height = json.optInt("height", 1080),
                frameRate = json.optInt("frameRate", 30),
                clips = clips
            )
        }
    }
}
