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

/** A saved, encrypted conversation snapshot. */
internal data class LumiChatSession(
    val id: String,
    val title: String,
    val updatedAt: Long,
    val messages: List<ChatMessage>,
    val pinned: Boolean = false,
)

/**
 * Stores inactive conversations in one AES-256-GCM encrypted, app-private file.
 * The active transcript remains in LumiChatHistoryStore for backward compatibility.
 */
internal class LumiChatArchiveStore(context: Context) {
    private val archiveFile = File(context.filesDir, FILE_NAME)
    private val file = AtomicFile(archiveFile)
    private val mutex = Mutex()

    suspend fun load(): List<LumiChatSession> = mutex.withLock {
        withContext(Dispatchers.IO) { loadInternal() }
    }

    suspend fun save(sessions: List<LumiChatSession>) = mutex.withLock {
        withContext(Dispatchers.IO) { saveInternal(sessions) }
    }

    private fun loadInternal(): List<LumiChatSession> {
        val bytes = try {
            file.openRead().use { it.readBytes() }
        } catch (error: FileNotFoundException) {
            if (archiveFile.exists()) throw IOException("Arsip chat ada tetapi tidak dapat dibaca.", error)
            return emptyList()
        }
        if (bytes.size <= MAGIC.size + IV_BYTES || !bytes.startsWith(MAGIC)) {
            throw IOException("Arsip chat Lumi tidak valid atau tidak terenkripsi.")
        }
        val iv = bytes.copyOfRange(MAGIC.size, MAGIC.size + IV_BYTES)
        val encrypted = bytes.copyOfRange(MAGIC.size + IV_BYTES, bytes.size)
        val plain = try {
            Cipher.getInstance(TRANSFORMATION).run {
                init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(TAG_BITS, iv))
                doFinal(encrypted)
            }
        } catch (error: Exception) {
            throw IOException("Arsip chat tidak dapat didekripsi.", error)
        }
        try {
            val array = JSONArray(plain.toString(Charsets.UTF_8))
            buildList {
                for (index in 0 until array.length()) {
                    val item = array.optJSONObject(index)
                        ?: throw IOException("Sesi arsip ke-$index tidak valid.")
                    val id = item.optString("id")
                    val title = item.optString("title")
                    val updatedAt = item.optLong("updatedAt", 0L)
                    if (id.isBlank() || title.isBlank() || updatedAt <= 0L) {
                        throw IOException("Metadata sesi arsip ke-$index tidak valid.")
                    }
                    val messagesJson = item.optJSONArray("messages")
                        ?: throw IOException("Pesan sesi arsip ke-$index tidak valid.")
                    val messages = boundMessages(buildList {
                        for (messageIndex in 0 until messagesJson.length()) {
                            val message = messagesJson.optJSONObject(messageIndex)
                                ?: throw IOException("Pesan arsip tidak valid.")
                            val messageId = message.optString("id")
                            val text = message.optString("text")
                            if (messageId.isBlank() || text.isBlank()) throw IOException("Pesan arsip kosong.")
                            add(ChatMessage(messageId, text.take(MAX_MESSAGE_CHARS), message.optBoolean("fromUser")))
                        }
                    })
                    add(LumiChatSession(id, title.take(MAX_TITLE_CHARS), updatedAt, messages, item.optBoolean("pinned")))
                }
            }.sortedWith(compareByDescending<LumiChatSession> { it.pinned }.thenByDescending { it.updatedAt })
                .take(MAX_SESSIONS)
        } catch (error: Exception) {
            throw IOException("Format arsip chat Lumi tidak valid.", error)
        }
    }

    private fun saveInternal(sessions: List<LumiChatSession>) {
        val array = JSONArray()
        sessions.sortedWith(compareByDescending<LumiChatSession> { it.pinned }.thenByDescending { it.updatedAt }).take(MAX_SESSIONS).forEach { session ->
            val messages = JSONArray()
            boundMessages(session.messages).forEach { message ->
                messages.put(
                    JSONObject()
                        .put("id", message.id)
                        .put("text", message.text.take(MAX_MESSAGE_CHARS))
                        .put("fromUser", message.fromUser),
                )
            }
            array.put(
                JSONObject()
                    .put("id", session.id)
                    .put("title", session.title.take(MAX_TITLE_CHARS))
                    .put("updatedAt", session.updatedAt)
                    .put("pinned", session.pinned)
                    .put("messages", messages),
            )
        }
        try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
            val encrypted = cipher.doFinal(array.toString().toByteArray(Charsets.UTF_8))
            val output = ByteArrayOutputStream(MAGIC.size + cipher.iv.size + encrypted.size)
            output.write(MAGIC)
            output.write(cipher.iv)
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
            throw IOException("Tidak dapat menyimpan arsip chat Lumi.", error)
        }
    }

    private fun boundMessages(messages: List<ChatMessage>): List<ChatMessage> {
        var remainingChars = MAX_TOTAL_CHARS
        val bounded = ArrayList<ChatMessage>(MAX_MESSAGES)
        messages.asReversed()
            .asSequence()
            .filter { it.text.isNotBlank() }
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
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (keyStore.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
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
        const val FILE_NAME = "lumi_chat_archive.enc"
        const val KEY_ALIAS = "lumi_chat_archive_v1"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_BYTES = 12
        const val TAG_BITS = 128
        const val MAX_SESSIONS = 100
        const val MAX_MESSAGES = 80
        const val MAX_MESSAGE_CHARS = 4_000
        const val MAX_TOTAL_CHARS = 32_000
        const val MAX_TITLE_CHARS = 80
        val MAGIC = byteArrayOf(0x4c, 0x55, 0x4d, 0x49, 0x41, 0x52, 0x30, 0x31)
    }
}
