package dev.lumia.lumichan

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import androidx.core.util.AtomicFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.security.KeyStore
import java.util.Locale
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

data class LumiMemory(
    val id: String,
    val category: String,
    val content: String,
    val updatedAt: Long,
)

/**
 * User-approved long-term memories, encrypted with an AES-256-GCM key held by
 * Android Keystore. Unencrypted legacy payloads at this path are migrated on read.
 */
internal class LumiMemoryStore(context: Context) {
    private val file = AtomicFile(File(context.filesDir, FILE_NAME))

    suspend fun load(): List<LumiMemory> = withContext(Dispatchers.IO) {
        val raw = readDecryptedOrLegacy() ?: return@withContext emptyList()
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
                                category = item.optString("category", "Personal"),
                                content = content.take(MAX_CONTENT_LENGTH),
                                updatedAt = item.optLong("updatedAt"),
                            ),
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
                    .put("category", memory.category.take(40))
                    .put("content", content)
                    .put("updatedAt", memory.updatedAt),
            )
        }
        writeEncrypted(array.toString().toByteArray(Charsets.UTF_8))
    }

    /**
     * Only an explicit "ingat/catat/remember" request creates a memory.
     * Sensitive categories and credentials are deliberately excluded.
     */
    fun isExplicitMemoryRequest(text: String): Boolean {
        val patterns = listOf(
            Regex("(?i)^\\s*(?:tolong\\s+)?(?:ingat(?:lah)?(?:\\s+bahwa)?|catat(?:lah)?(?:\\s+bahwa)?)\\s*[:,-]?\\s*(.+)$"),
            Regex("(?i)^\\s*(?:please\\s+)?remember(?:\\s+that)?\\s*[:,-]?\\s*(.+)$"),
        )
        return patterns.any { it.matches(text.trim()) }
    }

    fun extractExplicitRequest(text: String): LumiMemory? {
        val patterns = listOf(
            Regex("(?i)^\\s*(?:tolong\\s+)?(?:ingat(?:lah)?(?:\\s+bahwa)?|catat(?:lah)?(?:\\s+bahwa)?)\\s*[:,-]?\\s*(.+)$"),
            Regex("(?i)^\\s*(?:please\\s+)?remember(?:\\s+that)?\\s*[:,-]?\\s*(.+)$"),
        )
        val content = patterns.firstNotNullOfOrNull { pattern ->
            pattern.matchEntire(text.trim())?.groupValues?.getOrNull(1)
        }?.trim()?.trimEnd('.', '!', '?') ?: return null

        if (content.length !in 4..MAX_CONTENT_LENGTH) return null
        val normalized = content.lowercase(Locale.ROOT)
        val containsSensitiveData = SENSITIVE_TERMS.any { term ->
            val normalizedTerm = normalize(term)
            if (' ' in normalizedTerm) normalized.contains(normalizedTerm)
            else normalized.split(' ').contains(normalizedTerm)
        }
        if (containsSensitiveData) return null

        val category = when {
            PROJECT_TERMS.any(normalized::contains) -> "Proyek"
            PREFERENCE_TERMS.any(normalized::contains) -> "Preferensi"
            else -> "Personal"
        }
        return LumiMemory(UUID.randomUUID().toString(), category, content, System.currentTimeMillis())
    }

    fun extractForgetQuery(text: String): String? {
        val pattern = Regex("(?i)^\\s*(?:tolong\\s+)?(?:lupakan|hapus\\s+(?:ingatan|memori)(?:\\s+tentang)?|forget)\\s*[:,-]?\\s*(.+)$")
        val query = pattern.matchEntire(text.trim())?.groupValues?.getOrNull(1)?.trim()
            ?.trimEnd('.', '!', '?') ?: return null
        return query.takeIf { it.length >= 3 && it.length <= MAX_CONTENT_LENGTH }
    }

    fun isForgetAllRequest(text: String): Boolean {
        val command = Regex(
            "(?i)^\\s*(?:tolong\\s+)?(?:hapus semua (?:ingatan|memori)|lupakan semuanya|lupakan semua yang kamu ingat|forget all memories)\\s*[.!?]*$",
        )
        return command.matches(text.trim())
    }

    fun upsert(existing: List<LumiMemory>, candidate: LumiMemory): List<LumiMemory> {
        val key = normalize(candidate.content)
        val previous = existing.firstOrNull { normalize(it.content) == key }
        val merged = if (previous == null) existing + candidate
        else existing.filterNot { it.id == previous.id } + candidate.copy(id = previous.id)
        return merged.sortedByDescending { it.updatedAt }.take(MAX_MEMORIES)
    }

    fun forget(existing: List<LumiMemory>, query: String): List<LumiMemory> {
        val normalized = normalize(query)
        if (normalized.isBlank()) return existing
        return existing.filterNot { memory ->
            val content = normalize(memory.content)
            content == normalized || content.contains(normalized) || normalized.contains(content)
        }
    }

    /** Bounded lexical retrieval: no embedding model and no extra LLM call. */
    fun relevant(memories: List<LumiMemory>, query: String, limit: Int = 4): List<LumiMemory> {
        val asksForMemoryOverview = listOf(
            "apa yang kamu ingat", "apa saja yang kamu ingat", "ingat tentang aku",
            "apa yang kamu ketahui tentang aku", "what do you remember",
        ).any(query.lowercase(Locale.ROOT)::contains)
        if (asksForMemoryOverview) {
            return memories.sortedByDescending { it.updatedAt }.take(limit.coerceIn(1, MAX_RETRIEVAL))
        }
        val queryTerms = terms(query)
        if (queryTerms.isEmpty()) return emptyList()
        return memories.mapNotNull { memory ->
            val memoryTerms = terms(memory.content + " " + memory.category)
            val overlap = queryTerms.count { it in memoryTerms }
            if (overlap == 0) null else memory to overlap
        }.sortedWith(
            compareByDescending<Pair<LumiMemory, Int>> { it.second }
                .thenByDescending { it.first.updatedAt },
        ).take(limit.coerceIn(1, MAX_RETRIEVAL)).map { it.first }
    }

    private fun readDecryptedOrLegacy(): String? {
        val bytes = try {
            file.openRead().use { it.readBytes() }
        } catch (_: FileNotFoundException) {
            return null
        }
        if (!bytes.startsWith(MAGIC)) {
            val legacy = bytes.toString(Charsets.UTF_8)
            // Migrate atomically; if encryption fails, fail closed instead of
            // continuing to use plaintext personal memories.
            writeEncrypted(bytes)
            return legacy
        }
        if (bytes.size <= MAGIC.size + GCM_IV_BYTES) {
            throw IOException("File memori terenkripsi tidak valid.")
        }
        val iv = bytes.copyOfRange(MAGIC.size, MAGIC.size + GCM_IV_BYTES)
        val encrypted = bytes.copyOfRange(MAGIC.size + GCM_IV_BYTES, bytes.size)
        return try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
            cipher.doFinal(encrypted).toString(Charsets.UTF_8)
        } catch (error: Exception) {
            throw IOException("Memori tidak dapat didekripsi; kunci perangkat mungkin berubah.", error)
        }
    }

    private fun writeEncrypted(plain: ByteArray) {
        try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
            val encrypted = cipher.doFinal(plain)
            val iv = cipher.iv
            require(iv.size == GCM_IV_BYTES) { "Ukuran IV AES-GCM tidak valid." }
            val output = ByteArrayOutputStream(MAGIC.size + iv.size + encrypted.size)
            output.write(MAGIC)
            output.write(iv)
            output.write(encrypted)
            val stream = file.startWrite()
            try {
                stream.write(output.toByteArray())
                stream.fd.sync()
                file.finishWrite(stream)
            } catch (error: Exception) {
                file.failWrite(stream)
                throw error
            }
        } catch (error: Exception) {
            throw IOException("Tidak dapat mengenkripsi memori Lumi.", error)
        }
    }

    private fun getOrCreateKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        (keyStore.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setKeySize(256)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build(),
        )
        return generator.generateKey()
    }

    private fun normalize(value: String): String =
        value.lowercase(Locale.ROOT).replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()

    private fun terms(value: String): Set<String> =
        normalize(value).split(' ').filter { it.length >= 3 && it !in STOP_WORDS }.toSet()

    private fun ByteArray.startsWith(prefix: ByteArray): Boolean =
        size >= prefix.size && prefix.indices.all { this[it] == prefix[it] }

    private companion object {
        const val FILE_NAME = "lumi_memories.enc"
        const val KEY_ALIAS = "lumi_companion_memory_v1"
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val GCM_IV_BYTES = 12
        const val GCM_TAG_BITS = 128
        const val MAX_MEMORIES = 80
        const val MAX_CONTENT_LENGTH = 300
        const val MAX_RETRIEVAL = 4
        val MAGIC = byteArrayOf(0x4c, 0x55, 0x4d, 0x49, 0x45, 0x4e, 0x43, 0x31)
        val SENSITIVE_TERMS = setOf(
            "password", "kata sandi", "pin", "otp", "rekening", "kartu kredit",
            "nomor ktp", "alamat rumah", "lokasi rumah", "diagnosis", "penyakit",
            "obat", "medis", "kesehatan", "terapi", "depresi", "agama",
            "keyakinan", "politik", "orientasi seksual",
        )
        val PROJECT_TERMS = setOf("proyek", "project", "repository", "repo", "aplikasi", "github")
        val PREFERENCE_TERMS = setOf("aku suka", "saya suka", "favorit", "lebih suka", "preferensi")
        val STOP_WORDS = setOf(
            "yang", "dan", "atau", "untuk", "dari", "dengan", "aku", "saya", "kamu",
            "dia", "ini", "itu", "adalah", "akan", "bisa", "lebih", "the", "and",
            "for", "with", "that", "this", "you", "your",
        )
    }
}
