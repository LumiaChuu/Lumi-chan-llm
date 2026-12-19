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
 * Four relationship-memory categories. Legacy categories ("Preferensi",
 * "Proyek") are mapped safely when old memories are loaded/saved.
 */
enum class LumiMemoryCategory(val key: String, val label: String) {
    PERSONAL("Personal", "Personal"),
    EPISODIC("Episodic", "Pengalaman"),
    RELATIONSHIP("Relationship", "Hubungan"),
    CONTEXTUAL("Contextual", "Konteks proyek");

    companion object {
        fun fromStored(raw: String?): LumiMemoryCategory = when (raw?.trim()?.lowercase(Locale.ROOT)) {
            "episodic", "pengalaman", "kejadian" -> EPISODIC
            "relationship", "hubungan", "relasi" -> RELATIONSHIP
            "contextual", "kontekstual", "proyek", "project", "konteks" -> CONTEXTUAL
            else -> PERSONAL
        }

        fun preferredForQuery(query: String): LumiMemoryCategory? {
            val normalized = query.trim()
            if (normalized.isBlank()) return null
            return when {
                LumiMemoryClassifier.isAchievement(normalized) ||
                    normalized.contains("pencapaian", ignoreCase = true) -> EPISODIC
                LumiMemoryClassifier.isRelationship(normalized) -> RELATIONSHIP
                LumiMemoryClassifier.isContextual(normalized) -> CONTEXTUAL
                else -> null
            }
        }
    }
}

/** Deterministic, non-LLM classification of explicit user memory requests. */
internal object LumiMemoryClassifier {
    private val achievementRegex = Regex(
        """\b(berhasil|lulus|menang|juara|diterima kerja|diterima di|selesai juga|akhirnya bisa|akhirnya jadi|milestone|passed|got the job|promotion|naik jabatan|wisuda|pencapaian|prestasi)\b""",
        RegexOption.IGNORE_CASE,
    )
    private val negatedAchievementRegex = Regex(
        """\b(tidak|nggak|ngga|gak|belum|gagal)\s+(berhasil|lulus|menang|juara|diterima|selesai)\b""",
        RegexOption.IGNORE_CASE,
    )
    private val eventRegex = Regex(
        """\b(kemarin|tadi malam|hari ini|minggu lalu|bulan lalu|tahun lalu|pertama kali|ulang tahun|liburan|perjalanan|momen|kejadian|acara|konser|wawancara|presentasi|ujian|sidang|milestone)\b""",
        RegexOption.IGNORE_CASE,
    )
    private val relationshipRegex = Regex(
        """\b(hubungan kita|kita berdua|kamu dan aku|aku dan kamu|kangen|rindu|sayang kamu|aku sayang|cinta kita|perasaan(?:ku|mu)?|nyaman ngobrol|batas(?:ku)?|privasi(?:ku)?|kebiasaan kita|rutinitas kita|cara kamu|gaya kamu|aku suka kalau kamu|aku senang kalau kamu|kita selalu|kita sering|panggil aku|panggilanmu|panggilanku)\b""",
        RegexOption.IGNORE_CASE,
    )
    private val contextualRegex = Regex(
        """\b(proyek|project|repo|repository|koding|coding|ngoding|aplikasi|fitur|feature|bug|rilis|release|github|tugas|pekerjaan|kerja|deadline|kantor|sekolah|kuliah|belajar|jadwal|target|rencana|laporan|client|klien)\b""",
        RegexOption.IGNORE_CASE,
    )
    private val preferenceRegex = Regex(
        """\b(aku suka|saya suka|aku lebih suka|saya lebih suka|favorit|kesukaan|hobi|kebiasaan(?:ku| saya)?)\b""",
        RegexOption.IGNORE_CASE,
    )

    fun classify(content: String): LumiMemoryCategory {
        val normalized = content.trim()
        if (normalized.isBlank()) return LumiMemoryCategory.PERSONAL
        return when {
            isAchievement(normalized) -> LumiMemoryCategory.EPISODIC
            relationshipRegex.containsMatchIn(normalized) -> LumiMemoryCategory.RELATIONSHIP
            contextualRegex.containsMatchIn(normalized) -> LumiMemoryCategory.CONTEXTUAL
            eventRegex.containsMatchIn(normalized) -> LumiMemoryCategory.EPISODIC
            preferenceRegex.containsMatchIn(normalized) -> LumiMemoryCategory.PERSONAL
            else -> LumiMemoryCategory.PERSONAL
        }
    }

    fun isAchievement(text: String): Boolean {
        val normalized = text.trim()
        if (normalized.isBlank()) return false
        if (negatedAchievementRegex.containsMatchIn(normalized)) return false
        return achievementRegex.containsMatchIn(normalized)
    }

    fun isRelationship(text: String): Boolean = relationshipRegex.containsMatchIn(text.trim())

    fun isContextual(text: String): Boolean = contextualRegex.containsMatchIn(text.trim())
}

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
                                category = LumiMemoryCategory.fromStored(
                                    item.optString("category", LumiMemoryCategory.PERSONAL.key),
                                ).key,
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
                    .put("category", LumiMemoryCategory.fromStored(memory.category).key)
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
    fun isExplicitMemoryRequest(text: String): Boolean =
        matchesExplicitMemoryRequest(text)

    fun extractExplicitRequest(text: String): LumiMemory? {
        val content = extractExplicitMemoryContent(text) ?: return null
        val category = LumiMemoryClassifier.classify(content).key
        return LumiMemory(UUID.randomUUID().toString(), category, content, System.currentTimeMillis())
    }

    fun extractForgetQuery(text: String): String? = extractForgetQueryText(text)

    fun isForgetAllRequest(text: String): Boolean = isForgetAllCommand(text)

    fun upsert(existing: List<LumiMemory>, candidate: LumiMemory): List<LumiMemory> =
        upsertMemories(existing, candidate)

    fun forget(existing: List<LumiMemory>, query: String): List<LumiMemory> =
        forgetMemories(existing, query)

    /** Bounded lexical retrieval: no embedding model and no extra LLM call. */
    fun relevant(memories: List<LumiMemory>, query: String, limit: Int = 4): List<LumiMemory> =
        relevantMemories(memories, query, limit)

    private fun readDecryptedOrLegacy(): String? {
        val bytes = try {
            file.openRead().use { it.readBytes() }
        } catch (_: FileNotFoundException) {
            return null
        }
        if (!bytes.startsWith(MAGIC)) {
            val legacy = bytes.toString(Charsets.UTF_8)
            // Validate legacy JSON shape before encrypting so corrupt bytes are not
            // silently turned into an unreadable encrypted payload.
            runCatching { JSONArray(legacy) }.getOrElse { error ->
                throw IOException("File memori tidak valid atau terpotong.", error)
            }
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

    private fun ByteArray.startsWith(prefix: ByteArray): Boolean =
        size >= prefix.size && prefix.indices.all { this[it] == prefix[it] }

    companion object {
        const val FILE_NAME = "lumi_memories.enc"
        const val KEY_ALIAS = "lumi_companion_memory_v1"
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val GCM_IV_BYTES = 12
        const val GCM_TAG_BITS = 128
        const val MAX_MEMORIES = 80
        const val MAX_CONTENT_LENGTH = 300
        const val MAX_RETRIEVAL = 4

        fun matchesExplicitMemoryRequest(text: String): Boolean = patterns.any {
            it.matches(text.trim())
        }

        fun extractExplicitMemoryContent(text: String): String? {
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
            return content.takeIf { !containsSensitiveData }
        }

        fun extractForgetQueryText(text: String): String? {
            val query = forgetPattern.matchEntire(text.trim())?.groupValues?.getOrNull(1)?.trim()
                ?.trimEnd('.', '!', '?') ?: return null
            return query.takeIf { it.length >= 3 && it.length <= MAX_CONTENT_LENGTH }
        }

        fun isForgetAllCommand(text: String): Boolean = forgetAllPattern.matches(text.trim())

        fun upsertMemories(existing: List<LumiMemory>, candidate: LumiMemory): List<LumiMemory> {
            val key = normalize(candidate.content)
            val previous = existing.firstOrNull { normalize(it.content) == key }
            val merged = if (previous == null) existing + candidate
            else existing.filterNot { it.id == previous.id } + candidate.copy(id = previous.id)
            return merged.sortedByDescending { it.updatedAt }.take(MAX_MEMORIES)
        }

        fun forgetMemories(existing: List<LumiMemory>, query: String): List<LumiMemory> {
            val normalized = normalize(query)
            if (normalized.isBlank()) return existing
            return existing.filterNot { memory ->
                val content = normalize(memory.content)
                content == normalized || content.contains(normalized) || normalized.contains(content)
            }
        }

        fun relevantMemories(
            memories: List<LumiMemory>,
            query: String,
            limit: Int = 4,
        ): List<LumiMemory> {
            val asksForMemoryOverview = listOf(
                "apa yang kamu ingat", "apa saja yang kamu ingat", "ingat tentang aku",
                "apa yang kamu ketahui tentang aku", "what do you remember",
            ).any(query.lowercase(Locale.ROOT)::contains)
            if (asksForMemoryOverview) {
                return memories.sortedByDescending { it.updatedAt }.take(limit.coerceIn(1, MAX_RETRIEVAL))
            }
            val queryTerms = terms(query)
            if (queryTerms.isEmpty()) return emptyList()
            val preferredCategory = LumiMemoryCategory.preferredForQuery(query)
            return memories.mapNotNull { memory ->
                val memoryTerms = terms(memory.content + " " + memory.category)
                val overlap = queryTerms.count { it in memoryTerms }
                val categoryBoost = if (
                    preferredCategory != null &&
                    LumiMemoryCategory.fromStored(memory.category) == preferredCategory
                ) {
                    1
                } else {
                    0
                }
                val score = overlap + categoryBoost
                if (score == 0) null else memory to score
            }.sortedWith(
                compareByDescending<Pair<LumiMemory, Int>> { it.second }
                    .thenByDescending { it.first.updatedAt },
            ).take(limit.coerceIn(1, MAX_RETRIEVAL)).map { it.first }
        }

        private val patterns = listOf(
            Regex("(?i)^\\s*(?:tolong\\s+)?(?:ingat(?:lah)?(?:\\s+bahwa)?|catat(?:lah)?(?:\\s+bahwa)?)\\s*[:,-]?\\s*(.+)$"),
            Regex("(?i)^\\s*(?:please\\s+)?remember(?:\\s+that)?\\s*[:,-]?\\s*(.+)$"),
        )
        private val forgetPattern = Regex(
            "(?i)^\\s*(?:tolong\\s+)?(?:lupakan|hapus\\s+(?:ingatan|memori)(?:\\s+tentang)?|forget)\\s*[:,-]?\\s*(.+)$",
        )
        private val forgetAllPattern = Regex(
            "(?i)^\\s*(?:tolong\\s+)?(?:hapus semua (?:ingatan|memori)|lupakan semuanya|lupakan semua yang kamu ingat|forget all memories)\\s*[.!?]*$",
        )

        private fun normalize(value: String): String =
            value.lowercase(Locale.ROOT).replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()

        private fun terms(value: String): Set<String> =
            normalize(value).split(' ').filter { it.length >= 3 && it !in STOP_WORDS }.toSet()

        val MAGIC = byteArrayOf(0x4c, 0x55, 0x4d, 0x49, 0x45, 0x4e, 0x43, 0x31)
        val SENSITIVE_TERMS = setOf(
            "password", "kata sandi", "pin", "otp", "rekening", "kartu kredit",
            "nomor ktp", "alamat rumah", "lokasi rumah", "diagnosis", "penyakit",
            "obat", "medis", "kesehatan", "terapi", "depresi", "agama",
            "keyakinan", "politik", "orientasi seksual",
        )
        val STOP_WORDS = setOf(
            "yang", "dan", "atau", "untuk", "dari", "dengan", "aku", "saya", "kamu",
            "dia", "ini", "itu", "adalah", "akan", "bisa", "lebih", "the", "and",
            "for", "with", "that", "this", "you", "your",
        )
    }
}
