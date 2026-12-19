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
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Encrypted app-private persistence for the relationship memory profile.
 * Follows the same AES-256-GCM + Android Keystore pattern as chat/memory data.
 */
internal class LumiRelationshipStore(context: Context) {
    private val file = AtomicFile(File(context.filesDir, FILE_NAME))

    suspend fun load(): RelationshipProfile = withContext(Dispatchers.IO) {
        val raw = readDecryptedOrLegacy() ?: return@withContext RelationshipProfile()
        try {
            val json = JSONObject(raw)
            val milestonesJson = json.optJSONArray("milestones") ?: JSONArray()
            val milestones = buildList {
                for (index in 0 until milestonesJson.length()) {
                    val item = milestonesJson.optJSONObject(index) ?: continue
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
            RelationshipProfile(
                closeness = json.optInt("closeness", 0)
                    .coerceIn(RelationshipProfile.MIN_CLOSENESS, RelationshipProfile.MAX_CLOSENESS),
                meaningfulInteractions = json.optInt("meaningfulInteractions", 0).coerceAtLeast(0),
                milestones = milestones,
                updatedAtEpochMillis = json.optLong("updatedAtEpochMillis", 0L).coerceAtLeast(0L),
            )
        } catch (error: Exception) {
            throw IOException("Tidak dapat membaca memori hubungan Lumi.", error)
        }
    }

    suspend fun save(profile: RelationshipProfile) = withContext(Dispatchers.IO) {
        val milestones = JSONArray()
        profile.milestones.forEach { milestone ->
            milestones.put(
                JSONObject()
                    .put("id", milestone.id)
                    .put("title", milestone.title.take(RelationshipMilestone.MAX_TITLE_LENGTH))
                    .put("occurredAt", milestone.occurredAtEpochMillis),
            )
        }
        val json = JSONObject()
            .put("schemaVersion", profile.schemaVersion)
            .put("relationshipType", profile.relationshipType.name)
            .put("closeness", profile.closeness)
            .put("meaningfulInteractions", profile.meaningfulInteractions)
            .put("milestones", milestones)
            .put("updatedAtEpochMillis", profile.updatedAtEpochMillis)
        writeEncrypted(json.toString().toByteArray(Charsets.UTF_8))
    }

    private fun readDecryptedOrLegacy(): String? {
        val bytes = try {
            file.openRead().use { it.readBytes() }
        } catch (_: FileNotFoundException) {
            return null
        }
        if (!bytes.startsWith(MAGIC)) {
            val legacy = bytes.toString(Charsets.UTF_8)
            runCatching { JSONObject(legacy) }.getOrElse { error ->
                throw IOException("File memori hubungan tidak valid atau terpotong.", error)
            }
            writeEncrypted(bytes)
            return legacy
        }
        if (bytes.size <= MAGIC.size + GCM_IV_BYTES) {
            throw IOException("File memori hubungan tidak valid.")
        }
        val iv = bytes.copyOfRange(MAGIC.size, MAGIC.size + GCM_IV_BYTES)
        val encrypted = bytes.copyOfRange(MAGIC.size + GCM_IV_BYTES, bytes.size)
        return try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
            cipher.doFinal(encrypted).toString(Charsets.UTF_8)
        } catch (error: Exception) {
            throw IOException("Memori hubungan tidak dapat didekripsi; kunci perangkat mungkin berubah.", error)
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
            throw IOException("Tidak dapat mengenkripsi memori hubungan Lumi.", error)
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

    private companion object {
        const val FILE_NAME = "lumi_relationship.enc"
        const val KEY_ALIAS = "lumi_relationship_profile_v1"
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val GCM_IV_BYTES = 12
        const val GCM_TAG_BITS = 128
        val MAGIC = byteArrayOf(0x4c, 0x55, 0x4d, 0x52, 0x45, 0x4c, 0x31, 0x00)
    }
}
