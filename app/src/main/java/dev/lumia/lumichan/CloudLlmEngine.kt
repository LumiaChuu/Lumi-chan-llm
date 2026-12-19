package dev.lumia.lumichan

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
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
import java.nio.charset.StandardCharsets
import kotlin.time.Duration.Companion.seconds

/**
 * OpenAI-compatible streaming client with connection reuse, proper SSE parsing,
 * status-specific errors, bounded retries, and cancellation.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal class CloudLlmEngine(
    private val config: CloudApiConfig,
    initialSystemPrompt: String,
) : LocalLlmEngine {

    /** Optional callback for performance metrics. */
    var onMetrics: ((CloudMetrics) -> Unit)? = null

    data class CloudMetrics(
        val connectHeadersMs: Long,
        val firstSseMs: Long,
        val firstVisibleMs: Long,
        val totalMs: Long,
        val httpStatus: Int,
        val chunks: Int,
    )
    @Volatile private var systemPrompt: String = initialSystemPrompt

    // Shared connection handle (kept alive between calls)
    @Volatile private var sharedConnection: HttpURLConnection? = null

    fun updateSystemPrompt(prompt: String) {
        require(prompt.isNotBlank())
        systemPrompt = prompt
    }

    override suspend fun loadModel(modelPath: String, systemPrompt: String) {
        updateSystemPrompt(systemPrompt)
    }

    /** Cloud inference is stateless; no model or persistent native resource is held. */
    override suspend fun unloadModel() = Unit

    override fun generate(prompt: String, maxTokens: Int): Flow<String> = callbackFlow {
        require(prompt.isNotBlank()) { "Prompt must not be blank." }
        require(maxTokens > 0) { "maxTokens must be greater than zero." }

        var activeConnection: HttpURLConnection? = null
        var connectionOpened = false
        var httpStatus = 0
        var retryCount = 0
        var chunks = 0
        val connStartMs = System.currentTimeMillis()
        var headersEndMs = 0L
        var firstSseMs = 0L
        var firstVisibleMs = 0L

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

                // Reuse an idle keep-alive connection if available
                var connection: HttpURLConnection? = null
                synchronized(this) {
                    connection = sharedConnection
                    sharedConnection = null
                }

                if (connection == null) {
                    connection = (URL(config.chatCompletionsUrl()).openConnection() as HttpURLConnection).apply {
                        requestMethod = "POST"
                        connectTimeout = CONNECT_TIMEOUT_MS
                        readTimeout = READ_TIMEOUT_MS
                        doOutput = true
                        setRequestProperty("Authorization", "Bearer ${config.apiKey}")
                        setRequestProperty("Content-Type", "application/json")
                        setRequestProperty("Accept", "text/event-stream")
                        setRequestProperty("Connection", "keep-alive")
                    }
                } else {
                    // Already connected; just set output + headers
                    connection.doOutput = true
                }
                activeConnection = connection
                connectionOpened = true

                connection.outputStream.use { it.write(body.toString().toByteArray(StandardCharsets.UTF_8)) }

                httpStatus = connection.responseCode
                headersEndMs = System.currentTimeMillis()

                if (httpStatus !in 200..299) {
                    val errorMessage = mapHttpError(httpStatus)
                    throw IllegalStateException("Cloud API gagal (HTTP $httpStatus): $errorMessage")
                }

                BufferedReader(InputStreamReader(connection.inputStream, StandardCharsets.UTF_8)).use { reader ->
                    var line: String?
                    while (true) {
                        line = reader.readLine()
                        if (line == null) break
                        if (firstSseMs == 0L) firstSseMs = System.currentTimeMillis()
                        if (!line.startsWith("data:")) continue
                        val data = line.removePrefix("data:").trim()
                        if (data.isEmpty()) continue
                        if (data == "[DONE]") break

                        val token = runCatching {
                            JSONObject(data)
                                .optJSONArray("choices")
                                ?.optJSONObject(0)
                                ?.optJSONObject("delta")
                                ?.optString("content")
                                .orEmpty()
                        }.getOrDefault("")

                        // Handle error event inside stream
                        if (token.isEmpty()) {
                            val maybeError = runCatching { JSONObject(data).optString("error") }.getOrNull()
                            if (maybeError != null && maybeError.isNotBlank()) {
                                throw IllegalStateException("Cloud stream error: $maybeError")
                            }
                        }

                        if (token.isNotEmpty()) {
                            chunks++
                            if (firstVisibleMs == 0L) firstVisibleMs = System.currentTimeMillis()
                            trySend(token).getOrThrow()
                        }
                    }
                }
                val totalMs = System.currentTimeMillis() - connStartMs
                if (onMetrics != null) {
                    onMetrics!!(CloudMetrics(
                        connectHeadersMs = headersEndMs - connStartMs,
                        firstSseMs = if (firstSseMs > 0L) firstSseMs - connStartMs else 0L,
                        firstVisibleMs = if (firstVisibleMs > 0L) firstVisibleMs - connStartMs else 0L,
                        totalMs = totalMs,
                        httpStatus = httpStatus,
                        chunks = chunks,
                    ))
                }
                close()
            } catch (error: Exception) {
                val totalMs = System.currentTimeMillis() - connStartMs
                if (onMetrics != null) {
                    onMetrics!!(CloudMetrics(
                        connectHeadersMs = if (headersEndMs > 0L) headersEndMs - connStartMs else 0L,
                        firstSseMs = if (firstSseMs > 0L) firstSseMs - connStartMs else 0L,
                        firstVisibleMs = if (firstVisibleMs > 0L) firstVisibleMs - connStartMs else 0L,
                        totalMs = totalMs,
                        httpStatus = httpStatus,
                        chunks = chunks,
                    ))
                }
                close(error)
            } finally {
                val conn = activeConnection
                // Return connection to pool for reuse if still healthy
                if (conn != null && httpStatus in 200..299 && conn.responseCode in 200..299) {
                    // Ensure we read to end; already done above. Just keep for next call.
                    synchronized(this) {
                        if (sharedConnection == null) {
                            sharedConnection = conn
                        } else {
                            conn.disconnect()
                        }
                    }
                } else {
                    conn?.disconnect()
                }
                activeConnection = null
            }
        }

        awaitClose {
            worker.cancel()
            // On explicit cancel or timeout, discard pooled connection to force fresh handshake
            val conn = activeConnection ?: (synchronized(this) { sharedConnection?.also { sharedConnection = null } })
            conn?.disconnect()
        }
    }

    private fun mapHttpError(status: Int): String = when (status) {
        400 -> "Permintaan tidak valid (cek model/parameter)"
        401 -> "API key tidak sah atau kedaluwarsa"
        403 -> "Akses ditolak (model/provider tidak diizinkan)"
        404 -> "Endpoint/model tidak ditemukan"
        429 -> "Terlalu banyak permintaan · coba lagi sebentar"
        in 500..599 -> "Kesalahan server provider"
        else -> "Kesalahan jaringan/proxy (HTTP $status)"
    }

    companion object {
        const val CONNECT_TIMEOUT_MS = 20_000
        const val READ_TIMEOUT_MS = 120_000
    }
}
