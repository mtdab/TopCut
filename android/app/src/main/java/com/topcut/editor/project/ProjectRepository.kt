package com.topcut.editor.project

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.util.UUID

class ProjectRepository(context: Context) {

    private val projectDirectory = File(
        context.filesDir,
        "projects"
    ).apply {
        mkdirs()
    }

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

    fun save(project: Project) {
        project.updatedAt = System.currentTimeMillis()

        val file = projectFile(project.id)
        val temporaryFile = File(projectDirectory, "${project.id}.tmp")

        temporaryFile.writeText(
            project.toJson().toString(2)
        )

        if (file.exists() && !file.delete()) {
            temporaryFile.delete()
            throw IllegalStateException("Cannot replace project file")
        }

        if (!temporaryFile.renameTo(file)) {
            temporaryFile.delete()
            throw IllegalStateException("Cannot save project")
        }
    }

    fun load(id: String): Project? {
        val file = projectFile(id)
        if (!file.exists()) return null

        return try {
            Project.fromJson(
                JSONObject(file.readText())
            )
        } catch (_: Exception) {
            null
        }
    }

    fun list(): List<Project> {
        return projectDirectory
            .listFiles()
            ?.filter {
                it.isFile && it.extension == "json"
            }
            ?.mapNotNull { file ->
                try {
                    Project.fromJson(
                        JSONObject(file.readText())
                    )
                } catch (_: Exception) {
                    null
                }
            }
            ?.sortedByDescending { it.updatedAt }
            ?: emptyList()
    }

    fun delete(id: String): Boolean {
        val file = projectFile(id)
        return !file.exists() || file.delete()
    }

    private fun projectFile(id: String): File {
        require(id.matches(Regex("[a-fA-F0-9-]{36}"))) {
            "Invalid project ID"
        }

        return File(projectDirectory, "$id.json")
    }
}
