package dev.lumia.lumichan

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import androidx.core.util.AtomicFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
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
 * Persists the active conversation in app-private storage.
 *
 * The transcript is encrypted with an AES-256-GCM key held by Android Keystore.
 * Only the most recent bounded portion is retained to avoid unbounded storage.
 */
internal class LumiChatHistoryStore(context: Context) {
    private val historyFile = File(context.filesDir, FILE_NAME)
    private val file = AtomicFile(historyFile)
    private val ioMutex = Mutex()

    suspend fun load(): List<ChatMessage> = ioMutex.withLock {
        withContext(Dispatchers.IO) {
            loadInternal()
        }
    }

    private fun loadInternal(): List<ChatMessage> {
        val bytes = try {
            file.openRead().use { it.readBytes() }
        } catch (error: FileNotFoundException) {
            if (historyFile.exists()) {
                throw IOException("File riwayat chat ada tetapi tidak dapat dibaca.", error)
            }
            return emptyList()
        }

        if (bytes.size <= MAGIC.size + GCM_IV_BYTES || !bytes.startsWith(MAGIC)) {
            throw IOException("File riwayat chat Lumi tidak valid atau tidak terenkripsi.")
        }

        val iv = bytes.copyOfRange(MAGIC.size, MAGIC.size + GCM_IV_BYTES)
        val encrypted = bytes.copyOfRange(MAGIC.size + GCM_IV_BYTES, bytes.size)
        val plain = try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
            cipher.doFinal(encrypted)
        } catch (error: Exception) {
            throw IOException("Riwayat chat tidak dapat didekripsi.", error)
        }

        try {
            val array = JSONArray(plain.toString(Charsets.UTF_8))
            return buildList {
                for (index in 0 until array.length()) {
                    val item = array.optJSONObject(index)
                        ?: throw IOException("Rekaman riwayat chat ke-$index tidak valid.")
                    val record = ChatHistoryRecordValidator.validate(
                        id = item.opt("id"),
                        text = item.opt("text"),
                        fromUser = item.opt("fromUser"),
                    ) ?: throw IOException("Isi rekaman riwayat chat ke-$index tidak valid.")
                    add(
                        ChatMessage(
                            id = record.id,
                            text = record.text.take(MAX_MESSAGE_CHARS),
                            fromUser = record.fromUser,
                        ),
                    )
                }
            }.takeLast(MAX_MESSAGES)
        } catch (error: Exception) {
            throw IOException("Format riwayat chat Lumi tidak valid.", error)
        }
    }

    suspend fun save(messages: List<ChatMessage>) = ioMutex.withLock {
        withContext(Dispatchers.IO) {
            saveInternal(messages)
        }
    }

    private fun saveInternal(messages: List<ChatMessage>) {
        val bounded = boundMessages(messages)
        val array = JSONArray()
        bounded.forEach { message ->
            array.put(
                JSONObject()
                    .put("id", message.id)
                    .put("text", message.text)
                    .put("fromUser", message.fromUser),
            )
        }

        try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
            val encrypted = cipher.doFinal(array.toString().toByteArray(Charsets.UTF_8))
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
            throw IOException("Tidak dapat menyimpan riwayat chat Lumi.", error)
        }
    }

    private fun boundMessages(messages: List<ChatMessage>): List<ChatMessage> {
        var remainingChars = MAX_TOTAL_CHARS
        val bounded = ArrayList<ChatMessage>(MAX_MESSAGES)
        messages.asReversed()
            .asSequence()
            .filter { it.text.isNotBlank() }
            .filterNot { it.text.startsWith(GREETING_PREFIX) }
            .take(MAX_MESSAGES)
            .forEach { message ->
                if (remainingChars <= 0) return@forEach
                val text = message.text.takeLast(minOf(message.text.length, MAX_MESSAGE_CHARS, remainingChars))
                if (text.isNotBlank()) {
                    bounded += message.copy(text = text)
                    remainingChars -= text.length
                }
            }
        return bounded.asReversed()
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
        const val FILE_NAME = "lumi_chat_history.enc"
        const val KEY_ALIAS = "lumi_chat_history_v1"
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val GCM_IV_BYTES = 12
        const val GCM_TAG_BITS = 128
        const val MAX_MESSAGES = 80
        const val MAX_MESSAGE_CHARS = 4_000
        const val MAX_TOTAL_CHARS = 32_000
        const val GREETING_PREFIX = "Hai! Aku Lumi-chan"
        val MAGIC = byteArrayOf(0x4c, 0x55, 0x4d, 0x49, 0x43, 0x48, 0x30, 0x31)
    }
}
