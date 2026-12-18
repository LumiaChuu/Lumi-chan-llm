package dev.lumia.lumichan

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL

/** OpenAI-compatible streaming client for OpenAI, OpenRouter, Gemini and custom endpoints. */
internal class CloudLlmEngine(
    private val config: CloudApiConfig,
    initialSystemPrompt: String,
) : LocalLlmEngine {
    @Volatile private var systemPrompt: String = initialSystemPrompt

    fun updateSystemPrompt(prompt: String) {
        require(prompt.isNotBlank())
        systemPrompt = prompt
    }

    override suspend fun loadModel(modelPath: String, systemPrompt: String) {
        updateSystemPrompt(systemPrompt)
    }

    override fun generate(prompt: String, maxTokens: Int): Flow<String> = callbackFlow {
        require(prompt.isNotBlank()) { "Prompt must not be blank." }
        require(maxTokens > 0) { "maxTokens must be greater than zero." }

        var activeConnection: HttpURLConnection? = null
        val worker = launch(Dispatchers.IO) {
            try {
                val messages = JSONArray()
                    .put(JSONObject().put("role", "system").put("content", systemPrompt))
                    .put(JSONObject().put("role", "user").put("content", prompt))
                val body = JSONObject()
                    .put("model", config.model)
                    .put("messages", messages)
                    .put("max_tokens", maxTokens)
                    .put("stream", true)

                val connection = (URL(config.chatCompletionsUrl()).openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = CONNECT_TIMEOUT_MS
                    readTimeout = READ_TIMEOUT_MS
                    doOutput = true
                    setRequestProperty("Authorization", "Bearer ${config.apiKey}")
                    setRequestProperty("Content-Type", "application/json")
                    setRequestProperty("Accept", "text/event-stream")
                }
                activeConnection = connection
                connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }

                val status = connection.responseCode
                if (status !in 200..299) {
                    val errorBody = connection.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty()
                    val safeMessage = runCatching {
                        JSONObject(errorBody).optJSONObject("error")?.optString("message")
                    }.getOrNull()?.takeIf { it.isNotBlank() } ?: "HTTP $status"
                    throw IllegalStateException("Cloud API gagal ($safeMessage). Periksa provider, model, dan API key.")
                }

                BufferedReader(InputStreamReader(connection.inputStream, Charsets.UTF_8)).use { reader ->
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (!line.startsWith("data:")) continue
                        val data = line.removePrefix("data:").trim()
                        if (data.isEmpty() || data == "[DONE]") continue
                        val token = runCatching {
                            JSONObject(data)
                                .optJSONArray("choices")
                                ?.optJSONObject(0)
                                ?.optJSONObject("delta")
                                ?.optString("content")
                                .orEmpty()
                        }.getOrDefault("")
                        if (token.isNotEmpty()) trySend(token).getOrThrow()
                    }
                }
                close()
            } catch (error: Exception) {
                close(error)
            } finally {
                activeConnection?.disconnect()
                activeConnection = null
            }
        }

        awaitClose {
            worker.cancel()
            activeConnection?.disconnect()
        }
    }

    private companion object {
        const val CONNECT_TIMEOUT_MS = 20_000
        const val READ_TIMEOUT_MS = 120_000
    }
}
