package dev.lumia.lumichan

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONArray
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
        val profiles = loadAll().toMutableMap()
        profiles[normalized.provider] = normalized
        val payload = JSONObject()
            .put("activeProvider", normalized.provider.name)
            .put("profiles", JSONArray().apply {
                profiles.values.forEach { profile ->
                    put(
                        JSONObject()
                            .put("provider", profile.provider.name)
                            .put("baseUrl", profile.baseUrl)
                            .put("model", profile.model)
                            .put("fallbackModel", profile.fallbackModel)
                            .put("apiKey", profile.apiKey),
                    )
                }
            })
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

        val verified = load(normalized.provider)
        check(verified == normalized) {
            val detail = primaryFailure?.let { " (${it.javaClass.simpleName})" }.orEmpty()
            "Profil API gagal diverifikasi setelah disimpan$detail."
        }
    }

    @Synchronized
    fun load(): CloudApiConfig? {
        val stored = loadStored() ?: return null
        return stored.profiles[stored.activeProvider] ?: stored.profiles.values.firstOrNull()
    }

    /** Returns the saved profile for one provider without exposing its key to UI state. */
    @Synchronized
    fun load(provider: CloudApiProvider): CloudApiConfig? = loadStored()?.profiles?.get(provider)

    @Synchronized
    fun loadAll(): Map<CloudApiProvider, CloudApiConfig> = loadStored()?.profiles.orEmpty()

    private fun loadStored(): StoredProfiles? {
        val primaryEncoded = preferences.getString(ENCRYPTED_PROFILE, null)
        val fallbackEncoded = preferences.getString(FALLBACK_PROFILE, null)
        if (primaryEncoded == null && fallbackEncoded == null) return null
        if (primaryEncoded != null) {
            val primary = runCatching { parseProfiles(decryptWithKeystore(primaryEncoded)) }.getOrNull()
            if (primary != null) return primary
        }
        if (fallbackEncoded != null) {
            val fallback = runCatching { parseProfiles(decryptWithFallbackKey(fallbackEncoded)) }.getOrNull()
            if (fallback != null) return fallback
        }
        throw IOException("Profil API tersimpan tidak dapat dibaca; data lama dipertahankan.")
    }

    @Synchronized
    fun clear(provider: CloudApiProvider) {
        val existing = loadStored() ?: return
        val remaining = existing.profiles - provider
        if (remaining.isEmpty()) {
            clear()
            return
        }
        val nextActive = existing.activeProvider.takeIf { it != provider && remaining.containsKey(it) }
            ?: remaining.keys.first()
        saveProfiles(remaining, nextActive)
    }

    private fun saveProfiles(
        profiles: Map<CloudApiProvider, CloudApiConfig>,
        activeProvider: CloudApiProvider,
    ) {
        val payload = JSONObject()
            .put("activeProvider", activeProvider.name)
            .put("profiles", JSONArray().apply {
                profiles.values.forEach { profile ->
                    put(
                        JSONObject()
                            .put("provider", profile.provider.name)
                            .put("baseUrl", profile.baseUrl)
                            .put("model", profile.model)
                            .put("fallbackModel", profile.fallbackModel)
                            .put("apiKey", profile.apiKey),
                    )
                }
            })
            .toString()
            .toByteArray(Charsets.UTF_8)
        val fallback = encryptWithFallbackKey(payload)
        val primary = runCatching { encryptWithKeystore(payload) }.getOrNull()
        val editor = preferences.edit()
        if (primary != null) editor.putString(ENCRYPTED_PROFILE, primary)
        else editor.remove(ENCRYPTED_PROFILE)
        editor.putString(FALLBACK_PROFILE, fallback)
        check(editor.commit()) { "Profil API tidak dapat disimpan." }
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

    private data class StoredProfiles(
        val activeProvider: CloudApiProvider,
        val profiles: Map<CloudApiProvider, CloudApiConfig>,
    )

    /** Reads both the legacy single-profile format and the current multi-profile format. */
    private fun parseProfiles(bytes: ByteArray): StoredProfiles? = try {
        val json = JSONObject(String(bytes, Charsets.UTF_8))
        val profiles = LinkedHashMap<CloudApiProvider, CloudApiConfig>()
        val array = json.optJSONArray("profiles")
        if (array != null) {
            for (index in 0 until array.length()) {
                val item = array.getJSONObject(index)
                val config = CloudApiConfig(
                    provider = CloudApiProvider.fromId(item.getString("provider")),
                    baseUrl = item.getString("baseUrl"),
                    model = item.getString("model"),
                    apiKey = item.getString("apiKey"),
                    fallbackModel = item.optString("fallbackModel", ""),
                ).normalized().also { it.validate() }
                profiles[config.provider] = config
            }
            if (profiles.isEmpty()) return null
            val active = CloudApiProvider.fromId(json.optString("activeProvider", profiles.keys.first().name))
            StoredProfiles(active.takeIf { profiles.containsKey(it) } ?: profiles.keys.first(), profiles)
        } else {
            // One-time migration from the original encrypted single-profile payload.
            val config = CloudApiConfig(
                provider = CloudApiProvider.fromId(json.getString("provider")),
                baseUrl = json.getString("baseUrl"),
                model = json.getString("model"),
                apiKey = json.getString("apiKey"),
                fallbackModel = json.optString("fallbackModel", ""),
            ).normalized().also { it.validate() }
            StoredProfiles(config.provider, mapOf(config.provider to config))
        }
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
