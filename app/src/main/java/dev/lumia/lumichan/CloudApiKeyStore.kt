package dev.lumia.lumichan

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONObject
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** AES-256-GCM encrypted API profile storage backed by an Android Keystore key. */
internal class CloudApiKeyStore(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences(STORE_NAME, Context.MODE_PRIVATE)

    @Synchronized
    fun save(config: CloudApiConfig) {
        config.validate()
        val payload = JSONObject()
            .put("provider", config.provider.name)
            .put("baseUrl", config.baseUrl.trim())
            .put("model", config.model.trim())
            .put("apiKey", config.apiKey)
            .toString()
            .toByteArray(Charsets.UTF_8)

        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val encrypted = cipher.doFinal(payload)
        val packed = cipher.iv + encrypted
        check(preferences.edit().putString(ENCRYPTED_PROFILE, Base64.encodeToString(packed, Base64.NO_WRAP)).commit()) {
            "Profil API tidak dapat disimpan."
        }
    }

    @Synchronized
    fun load(): CloudApiConfig? {
        val encoded = preferences.getString(ENCRYPTED_PROFILE, null) ?: return null
        return try {
            val packed = Base64.decode(encoded, Base64.NO_WRAP)
            require(packed.size > GCM_IV_BYTES + GCM_TAG_BYTES / 8) { "Encrypted API profile is invalid." }
            val iv = packed.copyOfRange(0, GCM_IV_BYTES)
            val ciphertext = packed.copyOfRange(GCM_IV_BYTES, packed.size)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(GCM_TAG_BYTES, iv))
            val json = JSONObject(String(cipher.doFinal(ciphertext), Charsets.UTF_8))
            CloudApiConfig(
                provider = CloudApiProvider.fromId(json.getString("provider")),
                baseUrl = json.getString("baseUrl"),
                model = json.getString("model"),
                apiKey = json.getString("apiKey"),
            ).also { it.validate() }
        } catch (_: Exception) {
            // Never expose ciphertext, key material, or credentials in diagnostics.
            null
        }
    }

    @Synchronized
    fun clear() {
        preferences.edit().remove(ENCRYPTED_PROFILE).commit()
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
        const val KEY_ALIAS = "lumi_cloud_api_aes_v1"
        const val ANDROID_KEY_STORE = "AndroidKeyStore"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val GCM_IV_BYTES = 12
        const val GCM_TAG_BYTES = 128
    }
}
