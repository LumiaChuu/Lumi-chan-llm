package dev.lumia.lumichan

import android.content.Context
import androidx.core.util.AtomicFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.Locale

internal data class LumiMemory(
    val id: String,
    val category: String,
    val content: String,
    val updatedAt: Long
)

/**
 * User-curated, app-private long-term memory.
 *
 * Memories are never extracted or saved automatically in v1. This avoids
 * silently retaining sensitive information; the user explicitly adds and
 * removes every entry. Writes use AtomicFile for crash-safe replacement.
 */
internal class MemoryStore(context: Context) {
    private val file = AtomicFile(File(context.filesDir, "lumi_memories.json"))

    suspend fun load(): List<LumiMemory> = withContext(Dispatchers.IO) {
        val raw = try {
            file.openRead().bufferedReader(Charsets.UTF_8).use { it.readText() }
        } catch (_: java.io.FileNotFoundException) {
            return@withContext emptyList()
        }

        try {
            val array = JSONArray(raw)
            buildList {
                for (index in 0 until array.length()) {
                    val item = array.optJSONObject(index) ?: continue
                    val id = item.optString("id")
                    val content = item.optString("content").trim()
                    if (id.isNotBlank() && content.isNotBlank()) {
                        add(
                            LumiMemory(
                                id = id,
                                category = item.optString("category", "Umum"),
                                content = content.take(MAX_CONTENT_LENGTH),
                                updatedAt = item.optLong("updatedAt")
                            )
                        )
                    }
                }
            }.sortedByDescending { it.updatedAt }.take(MAX_MEMORIES)
        } catch (error: Exception) {
            throw IOException("Tidak dapat membaca memori Lumi.", error)
        }
    }

    suspend fun save(memories: List<LumiMemory>) = withContext(Dispatchers.IO) {
        require(memories.size <= MAX_MEMORIES) { "Maksimal $MAX_MEMORIES memori." }
        val array = JSONArray()
        memories.forEach { memory ->
            val content = memory.content.trim()
            require(content.isNotBlank()) { "Isi memori tidak boleh kosong." }
            require(content.length <= MAX_CONTENT_LENGTH) {
                "Isi memori maksimal $MAX_CONTENT_LENGTH karakter."
            }
            array.put(
                JSONObject()
                    .put("id", memory.id)
                    .put("category", memory.category)
                    .put("content", content)
                    .put("updatedAt", memory.updatedAt)
            )
        }

        var output: java.io.FileOutputStream? = null
        try {
            val stream = file.startWrite()
            output = stream
            stream.write(array.toString().toByteArray(Charsets.UTF_8))
            stream.fd.sync()
            file.finishWrite(stream)
        } catch (error: Exception) {
            output?.let(file::failWrite)
            throw IOException("Tidak dapat menyimpan memori Lumi.", error)
        }
    }

    /**
     * Extract a memory only when the user explicitly asks Lumi to remember it.
     * The heuristic runs locally, stores only user-authored text, and rejects
     * common sensitive-data topics rather than silently retaining them.
     */
    fun extractExplicitRequest(text: String): LumiMemory? {
        val patterns = listOf(
            Regex("(?i)^\\\\s*(?:tolong\\\\s+)?(?:ingat(?:lah)?(?:\\\\s+bahwa)?|catat(?:lah)?(?:\\\\s+bahwa)?)\\\\s*[:,-]?\\\\s*(.+)$"),
            Regex("(?i)^\\\\s*(?:please\\\\s+)?remember(?:\\\\s+that)?\\\\s*[:,-]?\\\\s*(.+)$"),
            Regex("(?i)^\\\\s*save\\\\s+(?:this\\\\s+)?memory\\\\s*[:,-]?\\\\s*(.+)$")
        )
        val content = patterns.firstNotNullOfOrNull { pattern ->
            pattern.matchEntire(text.trim())?.groupValues?.getOrNull(1)
        }?.trim()?.trimEnd('.', '!', '?', ' ', '\\n') ?: return null

        if (content.length !in 4..MAX_CONTENT_LENGTH) return null
        val normalized = content.lowercase(Locale.ROOT)
        if (SENSITIVE_TERMS.any { term -> normalized.contains(term) }) return null

        val category = when {
            PROJECT_TERMS.any { term -> normalized.contains(term) } -> "Proyek"
            PREFERENCE_TERMS.any { term -> normalized.contains(term) } -> "Preferensi"
            else -> "Personal"
        }
        return LumiMemory(
            id = java.util.UUID.randomUUID().toString(),
            category = category,
            content = content,
            updatedAt = System.currentTimeMillis()
        )
    }

    /** Merge near-identical explicit memories and keep the newest version. */
    fun upsert(memories: List<LumiMemory>, candidate: LumiMemory): List<LumiMemory> {
        val key = normalizeForDeduplication(candidate.content)
        val existing = memories.firstOrNull { normalizeForDeduplication(it.content) == key }
        val merged = if (existing == null) {
            memories + candidate
        } else {
            memories.filterNot { it.id == existing.id } + candidate.copy(id = existing.id)
        }
        return merged.sortedByDescending { it.updatedAt }.take(MAX_MEMORIES)
    }

    private fun normalizeForDeduplication(value: String): String =
        value.lowercase(Locale.ROOT).replace(Regex("[^\\\\p{L}\\\\p{N}]+"), " ").trim()

    /**
     * Lightweight lexical retrieval: bounded, deterministic and does not
     * invoke the LLM or add work to the model's first-token prefill.
     */
    fun relevant(memories: List<LumiMemory>, query: String, limit: Int = 5): List<LumiMemory> {
        val queryTerms = terms(query)
        if (queryTerms.isEmpty()) return emptyList()
        return memories.mapNotNull { memory ->
            val memoryTerms = terms(memory.content + " " + memory.category)
            val score = queryTerms.count { it in memoryTerms }
            if (score == 0) null else memory to score
        }.sortedWith(compareByDescending<Pair<LumiMemory, Int>> { it.second }
            .thenByDescending { it.first.updatedAt })
            .take(limit)
            .map { it.first }
    }

    private fun terms(value: String): Set<String> =
        value.lowercase(Locale.ROOT)
            .split(Regex("[^\\p{L}\\p{N}]+"))
            .filter { it.length >= 3 && it !in STOP_WORDS }
            .toSet()

    private companion object {
        const val MAX_MEMORIES = 100
        const val MAX_CONTENT_LENGTH = 500
        val SENSITIVE_TERMS = setOf(
            "penyakit", "diagnosis", "obat", "medis", "kesehatan", "terapi", "depresi",
            "agama", "keyakinan", "politik", "partai", "orientasi seksual", "seksualitas",
            "kata sandi", "password", "pin", "rekening", "kartu kredit", "nomor ktp",
            "alamat rumah", "lokasi rumah"
        )
        val PROJECT_TERMS = setOf("proyek", "project", "sedang mengerjakan", "sedang membuat", "repository", "repo", "aplikasi", "github")
        val PREFERENCE_TERMS = setOf("aku suka", "saya suka", "favorit", "lebih suka", "prefer", "kesukaan")
        val STOP_WORDS = setOf(
            "yang", "dan", "atau", "untuk", "dari", "dengan", "aku", "saya",
            "kamu", "dia", "ini", "itu", "adalah", "akan", "bisa", "lebih",
            "the", "and", "for", "with", "that", "this", "you", "your"
        )
    }
}
