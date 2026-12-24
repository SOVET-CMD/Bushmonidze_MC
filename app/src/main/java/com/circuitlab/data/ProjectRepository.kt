package com.circuitlab.data

import android.content.Context
import com.circuitlab.domain.model.Project
import java.io.File

/**
 * Локальное хранилище проектов: JSON-файлы в filesDir/projects/.
 * Никакой сети — всё офлайн.
 */
class ProjectRepository(context: Context) {

    private val directory = File(context.filesDir, "projects").apply { mkdirs() }

    /** Список проектов, отсортированный по времени обновления (новые сверху). */
    fun list(): List<Project> {
        return directory.listFiles { f -> f.isFile && f.extension == "json" }
            ?.mapNotNull { file ->
                runCatching { CircuitJson.fromJson(file.readText()) }.getOrNull()
            }
            ?.sortedByDescending { it.updatedAt }
            ?: emptyList()
    }

    fun load(name: String): Project? {
        val file = fileFor(name)
        if (!file.exists()) return null
        return runCatching { CircuitJson.fromJson(file.readText()) }.getOrNull()
    }

    fun save(project: Project) {
        fileFor(project.name).writeText(CircuitJson.toJson(project))
    }

    fun delete(name: String) {
        fileFor(name).delete()
    }

    /** Создаёт примеры при первом запуске, если проектов ещё нет. */
    fun ensureExamples() {
        if (directory.listFiles { f -> f.extension == "json" }?.isNotEmpty() == true) return
        val now = System.currentTimeMillis()
        Examples.all().forEachIndexed { index, (name, circuit) ->
            save(Project(name = name, circuit = circuit, updatedAt = now - index))
        }
    }

    private fun fileFor(name: String): File {
        val safe = name.replace(Regex("[^A-Za-zА-Яа-я0-9 _-]"), "_").trim()
        val fileName = if (safe.isEmpty()) "project" else safe
        return File(directory, "$fileName.json")
    }
}
