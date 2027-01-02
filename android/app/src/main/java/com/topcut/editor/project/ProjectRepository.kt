package com.topcut.editor.project

import android.content.Context
import android.util.AtomicFile
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

class ProjectRepository(context: Context, ownerId: String) {

    init {
        require(com.topcut.editor.account.AccountWorkspaceIds.isValid(ownerId)) { "Invalid workspace ID" }
    }

    private val projectDirectory = File(context.filesDir, "accounts/$ownerId/projects").apply {
        if (!exists() && !mkdirs()) {
            throw IllegalStateException("Cannot create project directory")
        }
    }

    @Synchronized
    fun create(name: String): Project {
        val now = System.currentTimeMillis()
        val project = Project(
            id = UUID.randomUUID().toString(),
            name = name.ifBlank { "Untitled Project" },
            createdAt = now,
            updatedAt = now
        )
        save(project)
        return project
    }

    @Synchronized
    fun save(project: Project) {
        project.updatedAt = System.currentTimeMillis()
        val atomicFile = AtomicFile(projectFile(project.id))
        var stream: FileOutputStream? = null
        try {
            stream = atomicFile.startWrite()
            stream.write(project.toJson().toString(2).toByteArray(Charsets.UTF_8))
            stream.flush()
            stream.fd.sync()
            atomicFile.finishWrite(stream)
            stream = null
        } catch (error: Exception) {
            stream?.let { atomicFile.failWrite(it) }
            throw IllegalStateException("Cannot save project safely", error)
        }
    }

    @Synchronized
    fun load(id: String): Project? {
        val file = projectFile(id)
        if (!file.exists()) return null
        return try {
            Project.fromJson(JSONObject(AtomicFile(file).openRead().bufferedReader(Charsets.UTF_8).use { it.readText() }))
        } catch (_: Exception) {
            null
        }
    }

    @Synchronized
    fun list(): List<Project> {
        return projectDirectory.listFiles()
            ?.filter { it.isFile && it.extension == "json" }
            ?.mapNotNull { file ->
                try {
                    Project.fromJson(JSONObject(AtomicFile(file).openRead().bufferedReader(Charsets.UTF_8).use { it.readText() }))
                } catch (_: Exception) {
                    null
                }
            }
            ?.sortedByDescending { it.updatedAt }
            ?: emptyList()
    }

    @Synchronized
    fun rename(id: String, name: String): Project? {
        val clean = name.trim()
        require(clean.isNotEmpty()) { "Project name cannot be empty" }
        require(clean.length <= 80) { "Project name is too long" }
        val project = load(id) ?: return null
        project.name = clean
        save(project)
        return project
    }

    @Synchronized
    fun duplicate(id: String): Project? {
        val source = load(id) ?: return null
        val now = System.currentTimeMillis()
        val copiedClips = source.clips.map { original ->
            JSONObject(original.toString()).apply {
                // A duplicated project must not share clip identifiers with its source.
                put("id", "clip-" + UUID.randomUUID().toString())
            }
        }.toMutableList()
        val clipIdMap = source.clips.zip(copiedClips).mapNotNull { (oldClip, newClip) ->
            val oldId = oldClip.optString("id", "")
            val newId = newClip.optString("id", "")
            if (oldId.isNotBlank() && newId.isNotBlank()) oldId to newId else null
        }.toMap()
        copiedClips.forEachIndexed { index, copied ->
            val rawParent = source.clips[index].opt("parentId")
            val oldParent = rawParent?.takeUnless { it == JSONObject.NULL }?.toString()
            copied.put("parentId", oldParent?.let { clipIdMap[it] } ?: JSONObject.NULL)
        }
        val copy = source.copy(
            id = UUID.randomUUID().toString(),
            name = (source.name + " Copy").take(80),
            createdAt = now,
            updatedAt = now,
            clips = copiedClips
        )
        save(copy)
        return copy
    }

    @Synchronized
    fun updateSettings(id: String, width: Int, height: Int, frameRate: Int): Project? {
        require(width in 128..7680) { "Invalid width" }
        require(height in 128..4320) { "Invalid height" }
        require(frameRate in 1..120) { "Invalid frame rate" }
        val project = load(id) ?: return null
        project.width = width
        project.height = height
        project.frameRate = frameRate
        save(project)
        return project
    }

    @Synchronized
    fun delete(id: String): Boolean {
        val file = projectFile(id)
        AtomicFile(file).delete()
        return true
    }

    private fun projectFile(id: String): File {
        require(id.matches(Regex("[a-fA-F0-9-]{36}"))) { "Invalid project ID" }
        return File(projectDirectory, "$id.json")
    }
}
