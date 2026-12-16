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
        val STOP_WORDS = setOf(
            "yang", "dan", "atau", "untuk", "dari", "dengan", "aku", "saya",
            "kamu", "dia", "ini", "itu", "adalah", "akan", "bisa", "lebih",
            "the", "and", "for", "with", "that", "this", "you", "your"
        )
    }
}
