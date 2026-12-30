package dev.lumia.lumichan

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONObject
import java.io.IOException
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * AES-256-GCM encrypted API profile storage.
 *
 * Primary copy is protected by an Android Keystore key. A second recovery
 * copy encrypted with a random app-private AES-256-GCM key stored in the same
 * SharedPreferences is kept for devices where the Keystore key becomes
 * unusable across updates/reboots (this relies on Android app sandboxing and
 * is weaker than Keystore-only protection against a compromised/rooted device).
 * Saves are read back immediately so a silent persistence failure is surfaced
 * to the user.
 */
internal class CloudApiKeyStore(context: Context) {
    private val preferences = context.applicationContext
        .getSharedPreferences(STORE_NAME, Context.MODE_PRIVATE)

    @Synchronized
    fun save(config: CloudApiConfig) {
        val normalized = config.normalized()
        normalized.validate()
        val payload = JSONObject()
            .put("provider", normalized.provider.name)
            .put("baseUrl", normalized.baseUrl)
            .put("model", normalized.model)
            .put("fallbackModel", normalized.fallbackModel)
            .put("apiKey", normalized.apiKey)
            .toString()
            .toByteArray(Charsets.UTF_8)

        val fallback = encryptWithFallbackKey(payload)
        var primary: String? = null
        var primaryFailure: Throwable? = null
        try {
            primary = encryptWithKeystore(payload)
        } catch (error: Exception) {
            primaryFailure = error
        }

        val editor = preferences.edit()
        if (primary != null) editor.putString(ENCRYPTED_PROFILE, primary)
        else editor.remove(ENCRYPTED_PROFILE)
        editor.putString(FALLBACK_PROFILE, fallback)
        check(editor.commit()) { "Profil API tidak dapat disimpan." }

        val verified = load()
        check(verified == normalized) {
            val detail = primaryFailure?.let { " (${it.javaClass.simpleName})" }.orEmpty()
            "Profil API gagal diverifikasi setelah disimpan$detail."
        }
    }

    @Synchronized
    fun load(): CloudApiConfig? {
        val primaryEncoded = preferences.getString(ENCRYPTED_PROFILE, null)
        val fallbackEncoded = preferences.getString(FALLBACK_PROFILE, null)
        if (primaryEncoded == null && fallbackEncoded == null) return null
        if (primaryEncoded != null) {
            val primary = runCatching {
                parseConfig(decryptWithKeystore(primaryEncoded))
            }.getOrNull()
            if (primary != null) return primary
        }
        if (fallbackEncoded != null) {
            val fallback = runCatching {
                parseConfig(decryptWithFallbackKey(fallbackEncoded))
            }.getOrNull()
            if (fallback != null) return fallback
        }
        // Distinguish "no profile saved" from "saved profile exists but cannot
        // be decrypted/parsed". Returning null here would make startup look
        // unconfigured and a later save would overwrite the stored profile.
        throw IOException("Profil API tersimpan tidak dapat dibaca; data lama dipertahankan.")
    }

    @Synchronized
    fun clear() {
        check(
            preferences.edit()
                .remove(ENCRYPTED_PROFILE)
                .remove(FALLBACK_PROFILE)
                .remove(FALLBACK_KEY)
                .commit()
        ) { "Profil API tidak dapat dihapus dari penyimpanan." }
    }

    private fun parseConfig(bytes: ByteArray): CloudApiConfig? = try {
        val json = JSONObject(String(bytes, Charsets.UTF_8))
        CloudApiConfig(
            provider = CloudApiProvider.fromId(json.getString("provider")),
            baseUrl = json.getString("baseUrl"),
            model = json.getString("model"),
            apiKey = json.getString("apiKey"),
            fallbackModel = json.optString("fallbackModel", ""),
        ).normalized().also { it.validate() }
    } catch (_: Exception) {
        null
    }

    private fun encryptWithKeystore(payload: ByteArray): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val encrypted = cipher.doFinal(payload)
        return Base64.encodeToString(cipher.iv + encrypted, Base64.NO_WRAP)
    }

    private fun decryptWithKeystore(encoded: String): ByteArray {
        val packed = Base64.decode(encoded, Base64.NO_WRAP)
        require(packed.size > GCM_IV_BYTES + GCM_TAG_BYTES / 8) { "Encrypted API profile is invalid." }
        val iv = packed.copyOfRange(0, GCM_IV_BYTES)
        val ciphertext = packed.copyOfRange(GCM_IV_BYTES, packed.size)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
        return cipher.doFinal(ciphertext)
    }

    private fun encryptWithFallbackKey(payload: ByteArray): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateFallbackKey())
        val encrypted = cipher.doFinal(payload)
        return Base64.encodeToString(cipher.iv + encrypted, Base64.NO_WRAP)
    }

    private fun decryptWithFallbackKey(encoded: String): ByteArray {
        val packed = Base64.decode(encoded, Base64.NO_WRAP)
        require(packed.size > GCM_IV_BYTES + GCM_TAG_BITS / 8) { "Fallback API profile is invalid." }
        val iv = packed.copyOfRange(0, GCM_IV_BYTES)
        val ciphertext = packed.copyOfRange(GCM_IV_BYTES, packed.size)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateFallbackKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
        return cipher.doFinal(ciphertext)
    }

    private fun getOrCreateFallbackKey(): SecretKey {
        val stored = preferences.getString(FALLBACK_KEY, null)
        if (stored != null) {
            val bytes = runCatching { Base64.decode(stored, Base64.NO_WRAP) }.getOrNull()
            if (bytes != null && bytes.size == FALLBACK_KEY_BYTES) {
                return SecretKeySpec(bytes, "AES")
            }
        }
        val bytes = ByteArray(FALLBACK_KEY_BYTES).also { SecureRandom().nextBytes(it) }
        check(
            preferences.edit()
                .putString(FALLBACK_KEY, Base64.encodeToString(bytes, Base64.NO_WRAP))
                .commit()
        ) { "Kunci cadangan profil API tidak dapat disimpan." }
        return SecretKeySpec(bytes, "AES")
    }

    private fun getOrCreateKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEY_STORE).apply { load(null) }
        (keyStore.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEY_STORE)
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setRandomizedEncryptionRequired(true)
                .build()
        )
        return generator.generateKey()
    }

    private companion object {
        const val STORE_NAME = "lumi_cloud_api_secure"
        const val ENCRYPTED_PROFILE = "encrypted_profile_v1"
        const val FALLBACK_PROFILE = "encrypted_profile_fallback_v1"
        const val FALLBACK_KEY = "fallback_key_v1"
        const val KEY_ALIAS = "lumi_cloud_api_aes_v1"
        const val ANDROID_KEY_STORE = "AndroidKeyStore"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val GCM_IV_BYTES = 12
        const val GCM_TAG_BYTES = 128
        const val GCM_TAG_BITS = 128
        const val FALLBACK_KEY_BYTES = 32
    }
}
