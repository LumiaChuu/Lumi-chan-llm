package dev.lumia.lumichan

import android.content.Context
import androidx.core.util.AtomicFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException

internal data class ChatMessage(
    val text: String,
    val fromUser: Boolean
)

internal data class ChatConversation(
    val id: String,
    val title: String,
    val updatedAt: Long,
    val messages: List<ChatMessage>
)

/**
 * Private, crash-safe persistence for local conversations.
 *
 * Chat content stays on-device in app-private storage. AtomicFile prevents a
 * process death during a write from leaving a partially-written history file.
 */
internal class ConversationStore(context: Context) {
    private val file = AtomicFile(File(context.filesDir, "conversations.json"))

    suspend fun load(): List<ChatConversation> = withContext(Dispatchers.IO) {
        val json = try {
            file.openRead().bufferedReader(Charsets.UTF_8).use { it.readText() }
        } catch (_: java.io.FileNotFoundException) {
            return@withContext emptyList()
        }

        try {
            val root = JSONArray(json)
            buildList {
                for (index in 0 until root.length()) {
                    val item = root.optJSONObject(index) ?: continue
                    val rawMessages = item.optJSONArray("messages") ?: JSONArray()
                    val messages = buildList {
                        for (messageIndex in 0 until rawMessages.length()) {
                            val raw = rawMessages.optJSONObject(messageIndex) ?: continue
                            val text = raw.optString("text")
                            if (text.isNotBlank()) {
                                add(
                                    ChatMessage(
                                        text = text,
                                        fromUser = raw.optBoolean("fromUser")
                                    )
                                )
                            }
                        }
                    }
                    if (messages.isNotEmpty()) {
                        add(
                            ChatConversation(
                                id = item.optString("id"),
                                title = item.optString("title", "Percakapan"),
                                updatedAt = item.optLong("updatedAt"),
                                messages = messages
                            )
                        )
                    }
                }
            }.sortedByDescending { it.updatedAt }
        } catch (error: Exception) {
            throw IOException("Tidak dapat membaca riwayat percakapan.", error)
        }
    }

    suspend fun save(conversations: List<ChatConversation>) = withContext(Dispatchers.IO) {
        val root = JSONArray()
        conversations.forEach { conversation ->
            val messages = JSONArray()
            conversation.messages.forEach { message ->
                if (message.text.isNotBlank()) {
                    messages.put(
                        JSONObject()
                            .put("text", message.text)
                            .put("fromUser", message.fromUser)
                    )
                }
            }
            root.put(
                JSONObject()
                    .put("id", conversation.id)
                    .put("title", conversation.title)
                    .put("updatedAt", conversation.updatedAt)
                    .put("messages", messages)
            )
        }

        var output: java.io.FileOutputStream? = null
        try {
            val stream = file.startWrite()
            output = stream
            stream.write(root.toString().toByteArray(Charsets.UTF_8))
            stream.fd.sync()
            file.finishWrite(stream)
        } catch (error: Exception) {
            output?.let(file::failWrite)
            throw IOException("Tidak dapat menyimpan riwayat percakapan.", error)
        }
    }
}
