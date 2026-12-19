package dev.lumia.lumichan.data

import android.content.Context
import java.io.File

data class ModelEntry(
    val name: String,
    val path: String,
    val sizeBytes: Long,
)

/**
 * Owns the app-private model directory (`filesDir/models`).
 *
 * Only files inside this directory can be listed or deleted. Imports are written
 * to `*.part` first and renamed once they pass validation, so partially copied
 * or stale files never show up in the library.
 */
class ModelStorage(context: Context) {
    private val appContext = context.applicationContext
    val modelsDir: File = File(appContext.filesDir, "models")

    init {
        if (!modelsDir.exists()) {
            modelsDir.mkdirs()
        }
    }

    fun listModels(): List<ModelEntry> {
        val files = modelsDir.listFiles() ?: return emptyList()
        return files.asSequence()
            .filter { it.isFile && it.name.endsWith(".gguf", ignoreCase = true) }
            .sortedWith(compareByDescending<File> { it.lastModified() }.thenBy { it.name })
            .map { ModelEntry(name = it.name, path = it.absolutePath, sizeBytes = it.length()) }
            .toList()
    }

    fun exists(path: String): Boolean {
        val file = File(path)
        return file.isFile && file.length() > 0L
    }

    fun freeSpaceBytes(): Long = modelsDir.usableSpace

    fun uniqueDestination(preferredName: String?): File {
        val safeName = sanitizeFileName(preferredName)
        val stem = stripGgufSuffix(safeName)
        var candidate = File(modelsDir, safeName)
        var suffix = 2
        while (candidate.exists() || tempFileFor(candidate).exists()) {
            candidate = File(modelsDir, "$stem-$suffix.gguf")
            suffix++
        }
        return candidate
    }

    fun tempFileFor(destination: File): File = File(modelsDir, "${destination.name}.part")

    fun delete(path: String): Boolean {
        val file = File(path)
        val parent = file.parentFile ?: return false
        if (parent.canonicalPath != modelsDir.canonicalPath) return false
        return file.delete()
    }

    fun cleanupStaleParts() {
        modelsDir.listFiles()
            ?.filter { it.isFile && it.name.endsWith(".part") }
            ?.forEach { it.delete() }
    }

    fun sanitizeFileName(raw: String?): String = sanitizeModelFileName(raw)

    companion object {
        internal fun stripGgufSuffix(name: String): String =
            if (name.endsWith(".gguf", ignoreCase = true)) name.dropLast(5) else name

        internal fun sanitizeModelFileName(raw: String?): String {
            val base = raw.orEmpty().substringAfterLast('/').substringAfterLast('\\').trim()
            val cleaned = buildString {
                for (char in base) {
                    append(if (char.isLetterOrDigit() || char == '.' || char == '_' || char == '-') char else '_')
                }
            }.trim('.', '_')
            val stem = stripGgufSuffix(cleaned).trim('.', '_').take(80).ifBlank { "model" }
            return "$stem.gguf"
        }
    }
}
