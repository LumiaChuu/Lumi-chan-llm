package dev.lumia.lumichan

import org.json.JSONArray
import org.json.JSONObject
import java.security.GeneralSecurityException
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/** User-facing failure while creating, reading or restoring a backup. The message is safe to show. */
internal class LumiBackupException(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * Password-based encryption for backup files. The device Keystore key never leaves the phone,
 * so a backup has to be protected by something the user can carry: a password.
 *
 * Envelope (UTF-8 JSON): {"app","format","kdf","iter","salt","iv","ct"} with AES-256-GCM and a key
 * from PBKDF2-HMAC-SHA256. The header is authenticated as AAD, so edits to it are detected.
 */
internal object LumiBackupCrypto {
    const val FORMAT_VERSION = 1
    const val DEFAULT_ITERATIONS = 310_000
    const val MIN_ITERATIONS = 100_000
    const val MAX_ITERATIONS = 1_500_000
    const val MIN_PASSWORD_LENGTH = 8
    const val MAX_BACKUP_BYTES = 2 * 1024 * 1024

    private const val APP_ID = "lumi-chan"
    private const val KDF_NAME = "PBKDF2WithHmacSHA256"
    private const val SALT_BYTES = 16
    private const val IV_BYTES = 12
    private const val KEY_BITS = 256
    private const val TAG_BITS = 128
    private const val AAD = "lumi-chan-backup-v1"

    fun encrypt(
        plain: ByteArray,
        password: CharArray,
        iterations: Int = DEFAULT_ITERATIONS,
        random: SecureRandom = SecureRandom(),
    ): ByteArray {
        if (password.size < MIN_PASSWORD_LENGTH) {
            throw LumiBackupException("Kata sandi minimal $MIN_PASSWORD_LENGTH karakter.")
        }
        require(iterations in MIN_ITERATIONS..MAX_ITERATIONS) { "Iterasi KDF di luar batas." }
        val salt = ByteArray(SALT_BYTES).also(random::nextBytes)
        val iv = ByteArray(IV_BYTES).also(random::nextBytes)
        val ciphertext = try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, deriveKey(password, salt, iterations), GCMParameterSpec(TAG_BITS, iv))
            cipher.updateAAD(AAD.toByteArray(Charsets.UTF_8))
            cipher.doFinal(plain)
        } catch (error: GeneralSecurityException) {
            throw LumiBackupException("Enkripsi cadangan gagal di perangkat ini.", error)
        }
        val b64 = Base64.getEncoder()
        return JSONObject()
            .put("app", APP_ID)
            .put("format", FORMAT_VERSION)
            .put("kdf", KDF_NAME)
            .put("iter", iterations)
            .put("salt", b64.encodeToString(salt))
            .put("iv", b64.encodeToString(iv))
            .put("ct", b64.encodeToString(ciphertext))
            .toString()
            .toByteArray(Charsets.UTF_8)
    }

    fun decrypt(blob: ByteArray, password: CharArray): ByteArray {
        if (blob.size > MAX_BACKUP_BYTES) throw LumiBackupException("File terlalu besar untuk berkas cadangan Lumi.")
        val header = try {
            JSONObject(String(blob, Charsets.UTF_8))
        } catch (error: Exception) {
            throw LumiBackupException("Ini bukan berkas cadangan Lumi.", error)
        }
        if (header.optString("app") != APP_ID) throw LumiBackupException("Ini bukan berkas cadangan Lumi.")
        if (header.optInt("format", -1) != FORMAT_VERSION) {
            throw LumiBackupException("Versi cadangan tidak didukung oleh aplikasi ini.")
        }
        if (header.optString("kdf") != KDF_NAME) throw LumiBackupException("Metode kunci cadangan tidak dikenal.")
        val iterations = header.optInt("iter", -1)
        if (iterations !in MIN_ITERATIONS..MAX_ITERATIONS) {
            throw LumiBackupException("Berkas cadangan rusak (parameter kunci tidak valid).")
        }
        val decoder = Base64.getDecoder()
        val salt: ByteArray
        val iv: ByteArray
        val ciphertext: ByteArray
        try {
            salt = decoder.decode(header.getString("salt"))
            iv = decoder.decode(header.getString("iv"))
            ciphertext = decoder.decode(header.getString("ct"))
        } catch (error: Exception) {
            throw LumiBackupException("Berkas cadangan rusak.", error)
        }
        if (salt.size != SALT_BYTES || iv.size != IV_BYTES) throw LumiBackupException("Berkas cadangan rusak.")
        return try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, deriveKey(password, salt, iterations), GCMParameterSpec(TAG_BITS, iv))
            cipher.updateAAD(AAD.toByteArray(Charsets.UTF_8))
            cipher.doFinal(ciphertext)
        } catch (error: AEADBadTagException) {
            throw LumiBackupException("Kata sandi salah atau berkas cadangan rusak.", error)
        } catch (error: GeneralSecurityException) {
            throw LumiBackupException("Kata sandi salah atau berkas cadangan rusak.", error)
        }
    }

    private fun deriveKey(password: CharArray, salt: ByteArray, iterations: Int): SecretKeySpec {
        val spec = PBEKeySpec(password, salt, iterations, KEY_BITS)
        try {
            val bytes = SecretKeyFactory.getInstance(KDF_NAME).generateSecret(spec).encoded
            return SecretKeySpec(bytes, "AES")
        } finally {
            spec.clearPassword()
        }
    }
}

/** Everything that makes Lumi "Lumi" for this user. Chat transcripts and API keys are never included. */
internal data class LumiBackup(
    val createdAtMillis: Long,
    val appVersion: String,
    val memories: List<LumiMemory>,
    val relationship: RelationshipProfile,
    val reminders: List<LumiReminder>,
    val personality: LumiPersonalityPreferences,
)

internal object LumiBackupCodec {
    const val SCHEMA = 1
    private const val MAX_ENTRIES_IN_FILE = 1_000
    const val MAX_REMINDERS = 200

    fun encode(backup: LumiBackup): ByteArray {
        val memories = JSONArray()
        backup.memories.forEach { memory ->
            memories.put(
                JSONObject()
                    .put("id", memory.id)
                    .put("category", memory.category)
                    .put("content", memory.content)
                    .put("updatedAt", memory.updatedAt),
            )
        }
        val milestones = JSONArray()
        backup.relationship.milestones.forEach { milestone ->
            milestones.put(
                JSONObject()
                    .put("id", milestone.id)
                    .put("title", milestone.title)
                    .put("occurredAt", milestone.occurredAtEpochMillis),
            )
        }
        return JSONObject()
            .put("schema", SCHEMA)
            .put("createdAt", backup.createdAtMillis)
            .put("appVersion", backup.appVersion)
            .put("memories", memories)
            .put(
                "relationship",
                JSONObject()
                    .put("closeness", backup.relationship.closeness)
                    .put("meaningfulInteractions", backup.relationship.meaningfulInteractions)
                    .put("updatedAt", backup.relationship.updatedAtEpochMillis)
                    .put("milestones", milestones),
            )
            .put("reminders", ReminderJson.encode(backup.reminders))
            .put("personality", LumiPersonalityJson.encodePreferences(backup.personality))
            .toString()
            .toByteArray(Charsets.UTF_8)
    }

    fun decode(bytes: ByteArray): LumiBackup {
        val root = try {
            JSONObject(String(bytes, Charsets.UTF_8))
        } catch (error: Exception) {
            throw LumiBackupException("Isi cadangan tidak dapat dibaca.", error)
        }
        if (root.optInt("schema", -1) != SCHEMA) {
            throw LumiBackupException("Versi isi cadangan tidak didukung oleh aplikasi ini.")
        }
        try {
            return LumiBackup(
                createdAtMillis = root.optLong("createdAt", 0L).coerceAtLeast(0L),
                appVersion = root.optString("appVersion", "?").take(32),
                memories = decodeMemories(root.optJSONArray("memories")),
                relationship = decodeRelationship(root.optJSONObject("relationship")),
                reminders = ReminderJson.decode(boundedArray(root.optJSONArray("reminders")))
                    .take(MAX_REMINDERS),
                personality = root.optJSONObject("personality")
                    ?.let(LumiPersonalityJson::decodePreferences)
                    ?: LumiPersonalityPreferences(),
            )
        } catch (error: LumiBackupException) {
            throw error
        } catch (error: Exception) {
            throw LumiBackupException("Isi cadangan rusak.", error)
        }
    }

    private fun boundedArray(array: JSONArray?): JSONArray {
        val safe = array ?: return JSONArray()
        if (safe.length() > MAX_ENTRIES_IN_FILE) throw LumiBackupException("Isi cadangan tidak wajar (terlalu banyak data).")
        return safe
    }

    private fun decodeMemories(array: JSONArray?): List<LumiMemory> {
        val safe = boundedArray(array)
        return buildList {
            for (index in 0 until safe.length()) {
                val item = safe.optJSONObject(index) ?: continue
                val id = item.optString("id").trim()
                val content = item.optString("content").trim()
                if (id.isBlank() || id.length > 100 || content.isBlank()) continue
                add(
                    LumiMemory(
                        id = id,
                        category = LumiMemoryCategory.fromStored(
                            item.optString("category", LumiMemoryCategory.PERSONAL.key),
                        ).key,
                        content = content.take(LumiMemoryStore.MAX_CONTENT_LENGTH),
                        updatedAt = item.optLong("updatedAt", 0L).coerceAtLeast(0L),
                    ),
                )
            }
        }.sortedByDescending { it.updatedAt }.take(LumiMemoryStore.MAX_MEMORIES)
    }

    private fun decodeRelationship(json: JSONObject?): RelationshipProfile {
        if (json == null) return RelationshipProfile()
        val items = boundedArray(json.optJSONArray("milestones"))
        val milestones = buildList {
            for (index in 0 until items.length()) {
                val item = items.optJSONObject(index) ?: continue
                val id = item.optString("id").trim()
                val title = item.optString("title")
                    .replace(Regex("[\\r\\n\\u0000-\\u001f]+"), " ")
                    .trim()
                    .take(RelationshipMilestone.MAX_TITLE_LENGTH)
                val occurredAt = item.optLong("occurredAt", 0L)
                if (id.isNotBlank() && title.isNotBlank() && occurredAt >= 0L) {
                    runCatching { add(RelationshipMilestone(id, title, occurredAt)) }
                }
            }
        }.takeLast(RelationshipProfile.MAX_MILESTONES)
        return RelationshipProfile(
            closeness = json.optInt("closeness", 0)
                .coerceIn(RelationshipProfile.MIN_CLOSENESS, RelationshipProfile.MAX_CLOSENESS),
            meaningfulInteractions = json.optInt("meaningfulInteractions", 0).coerceAtLeast(0),
            milestones = milestones,
            updatedAtEpochMillis = json.optLong("updatedAt", 0L).coerceAtLeast(0L),
        )
    }
}

/**
 * Restoring merges instead of overwriting, so importing an older backup never wipes newer data.
 * Personality preferences are the one exception: they are settings, and the backup's value replaces them.
 */
internal object LumiBackupMerge {
    /** Union by id; the entry with the newer [LumiMemory.updatedAt] wins, ties keep the current one. */
    fun memories(current: List<LumiMemory>, incoming: List<LumiMemory>): List<LumiMemory> {
        val byId = LinkedHashMap<String, LumiMemory>()
        current.forEach { byId[it.id] = it }
        incoming.forEach { candidate ->
            val existing = byId[candidate.id]
            if (existing == null || candidate.updatedAt > existing.updatedAt) byId[candidate.id] = candidate
        }
        return byId.values.sortedByDescending { it.updatedAt }.take(LumiMemoryStore.MAX_MEMORIES)
    }

    /** Keeps the progress of both sides: highest closeness and interaction count, union of milestones. */
    fun relationship(current: RelationshipProfile, incoming: RelationshipProfile): RelationshipProfile {
        val milestones = (current.milestones + incoming.milestones)
            .distinctBy { it.id }
            .sortedBy { it.occurredAtEpochMillis }
            .takeLast(RelationshipProfile.MAX_MILESTONES)
        return RelationshipProfile(
            closeness = maxOf(current.closeness, incoming.closeness),
            meaningfulInteractions = maxOf(current.meaningfulInteractions, incoming.meaningfulInteractions),
            milestones = milestones,
            updatedAtEpochMillis = maxOf(current.updatedAtEpochMillis, incoming.updatedAtEpochMillis),
        )
    }

    /**
     * Union by id; a reminder that already exists locally is kept as is. Past one-shot reminders from a
     * backup are dropped, and repeating ones are moved to their next future occurrence.
     */
    fun reminders(
        current: List<LumiReminder>,
        incoming: List<LumiReminder>,
        nowMillis: Long,
        zone: java.time.ZoneId = java.time.ZoneId.systemDefault(),
    ): List<LumiReminder> {
        val known = current.map { it.id }.toSet()
        val additions = incoming.asSequence()
            .filter { it.id !in known }
            .mapNotNull { reminder ->
                when {
                    reminder.triggerAtMillis > nowMillis -> reminder
                    reminder.repeat != ReminderRepeat.NONE -> LumiReminderRecurrence.advance(reminder, nowMillis, zone)
                    else -> null
                }
            }
            .toList()
        return (current + additions)
            .sortedBy { it.triggerAtMillis }
            .take(LumiBackupCodec.MAX_REMINDERS)
    }
}
