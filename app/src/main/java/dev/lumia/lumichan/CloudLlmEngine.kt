package dev.lumia.lumichan

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicBoolean

internal sealed interface CloudSseEvent {
    data object Ignore : CloudSseEvent
    data object Done : CloudSseEvent
    data class Content(val text: String) : CloudSseEvent
    data class Error(val message: String) : CloudSseEvent
}

/**
 * Pure-Kotlin parser for OpenAI-compatible Server-Sent Event (SSE) lines.
 * Kept independent from `org.json` so JVM unit tests exercise the exact
 * production parser without Android SDK stubs.
 */
internal object CloudSseParser {
    private const val MAX_JSON_DEPTH = 32

    fun parseLine(line: String): CloudSseEvent {
        if (!line.startsWith("data:")) return parseBareJsonLine(line)
        val raw = line.removePrefix("data:")
        val data = if (raw.startsWith(" ")) raw.substring(1).trim() else raw.trim()
        if (data.isEmpty()) return CloudSseEvent.Ignore
        if (data == "[DONE]") return CloudSseEvent.Done

        val root = runCatching { MiniJsonParser(data).parse() }.getOrNull() as? Map<*, *>
            ?: return CloudSseEvent.Ignore
        return interpret(root, allowFullMessage = false)
    }

    /**
     * Some providers and proxies answer HTTP 200 with a plain single-line JSON
     * body instead of an event stream: either an error object or a complete,
     * non-streamed chat completion. Without this the app would silently show an
     * empty reply. Pretty-printed or non-JSON lines are still ignored.
     */
    private fun parseBareJsonLine(line: String): CloudSseEvent {
        val trimmed = line.trim()
        if (!trimmed.startsWith("{")) return CloudSseEvent.Ignore
        val root = runCatching { MiniJsonParser(trimmed).parse() }.getOrNull() as? Map<*, *>
            ?: return CloudSseEvent.Ignore
        return interpret(root, allowFullMessage = true)
    }

    private fun interpret(root: Map<*, *>, allowFullMessage: Boolean): CloudSseEvent {
        val errorValue = root["error"]
        when (errorValue) {
            is String -> if (errorValue.isNotBlank()) return CloudSseEvent.Error(errorValue)
            is Map<*, *> -> {
                val message = (errorValue["message"] as? String)?.takeIf { it.isNotBlank() }
                    ?: "Cloud stream error"
                return CloudSseEvent.Error(message)
            }
        }

        val choices = root["choices"] as? List<*> ?: return CloudSseEvent.Ignore
        val firstChoice = choices.firstOrNull() as? Map<*, *> ?: return CloudSseEvent.Ignore
        val payload = (firstChoice["delta"] as? Map<*, *>)
            ?: (if (allowFullMessage) firstChoice["message"] as? Map<*, *> else null)
            ?: return CloudSseEvent.Ignore
        val content = payload["content"] as? String ?: return CloudSseEvent.Ignore
        return if (content.isNotEmpty()) CloudSseEvent.Content(content) else CloudSseEvent.Ignore
    }

    /**
     * Strict, depth-limited JSON parser shared with the avatar manifest resolver
     * (visibility only; behavior unchanged). Throws [IllegalArgumentException] on
     * any malformed input.
     */
    internal class MiniJsonParser(private val input: String) {
        private var index = 0

        fun parse(): Any? {
            val value = parseValue(depth = 0)
            skipWhitespace()
            if (index != input.length) {
                throw IllegalArgumentException("Unexpected trailing JSON content")
            }
            return value
        }

        private fun parseValue(depth: Int): Any? {
            if (depth > MAX_JSON_DEPTH) {
                throw IllegalArgumentException("JSON nesting too deep")
            }
            skipWhitespace()
            if (index >= input.length) {
                throw IllegalArgumentException("Unexpected end of JSON")
            }
            return when (input[index]) {
                '{' -> parseObject(depth + 1)
                '[' -> parseArray(depth + 1)
                '"' -> parseString()
                't' -> parseLiteral("true", true)
                'f' -> parseLiteral("false", false)
                'n' -> parseLiteral("null", null)
                '-', in '0'..'9' -> parseNumber()
                else -> throw IllegalArgumentException("Unexpected JSON token")
            }
        }

        private fun parseObject(depth: Int): Map<String, Any?> {
            index++ // '{'
            val map = LinkedHashMap<String, Any?>()
            skipWhitespace()
            if (index < input.length && input[index] == '}') {
                index++
                return map
            }
            while (true) {
                skipWhitespace()
                if (index >= input.length || input[index] != '"') {
                    throw IllegalArgumentException("Expected object key")
                }
                val key = parseString()
                skipWhitespace()
                if (index >= input.length || input[index] != ':') {
                    throw IllegalArgumentException("Expected ':' after object key")
                }
                index++
                map[key] = parseValue(depth)
                skipWhitespace()
                if (index >= input.length) {
                    throw IllegalArgumentException("Unterminated JSON object")
                }
                when (input[index]) {
                    ',' -> index++
                    '}' -> {
                        index++
                        return map
                    }
                    else -> throw IllegalArgumentException("Expected ',' or '}' in object")
                }
            }
        }

        private fun parseArray(depth: Int): List<Any?> {
            index++ // '['
            val list = ArrayList<Any?>()
            skipWhitespace()
            if (index < input.length && input[index] == ']') {
                index++
                return list
            }
            while (true) {
                list.add(parseValue(depth))
                skipWhitespace()
                if (index >= input.length) {
                    throw IllegalArgumentException("Unterminated JSON array")
                }
                when (input[index]) {
                    ',' -> index++
                    ']' -> {
                        index++
                        return list
                    }
                    else -> throw IllegalArgumentException("Expected ',' or ']' in array")
                }
            }
        }

        private fun parseString(): String {
            index++ // opening '"'
            val out = StringBuilder()
            while (index < input.length) {
                val ch = input[index++]
                when (ch) {
                    '"' -> return out.toString()
                    '\\' -> {
                        if (index >= input.length) {
                            throw IllegalArgumentException("Unterminated escape sequence")
                        }
                        when (val esc = input[index++]) {
                            '"', '\\', '/' -> out.append(esc)
                            'b' -> out.append('\b')
                            'f' -> out.append('\u000C')
                            'n' -> out.append('\n')
                            'r' -> out.append('\r')
                            't' -> out.append('\t')
                            'u' -> {
                                if (index + 4 > input.length) {
                                    throw IllegalArgumentException("Invalid unicode escape")
                                }
                                val hex = input.substring(index, index + 4)
                                val code = hex.toIntOrNull(16)
                                    ?: throw IllegalArgumentException("Invalid unicode hex")
                                out.append(code.toChar())
                                index += 4
                            }
                            else -> throw IllegalArgumentException("Invalid escape character")
                        }
                    }
                    else -> {
                        if (ch.code < 0x20) {
                            throw IllegalArgumentException("Unescaped control character in string")
                        }
                        out.append(ch)
                    }
                }
            }
            throw IllegalArgumentException("Unterminated JSON string")
        }

        private fun parseLiteral(expected: String, value: Any?): Any? {
            if (!input.startsWith(expected, startIndex = index)) {
                throw IllegalArgumentException("Invalid JSON literal")
            }
            index += expected.length
            return value
        }

        private fun parseNumber(): Number {
            val start = index
            if (input[index] == '-') index++
            if (index >= input.length || !input[index].isDigit()) {
                throw IllegalArgumentException("Invalid JSON number")
            }
            if (input[index] == '0') {
                index++
            } else {
                while (index < input.length && input[index].isDigit()) index++
            }
            var isFloating = false
            if (index < input.length && input[index] == '.') {
                isFloating = true
                index++
                if (index >= input.length || !input[index].isDigit()) {
                    throw IllegalArgumentException("Invalid JSON fraction")
                }
                while (index < input.length && input[index].isDigit()) index++
            }
            if (index < input.length && (input[index] == 'e' || input[index] == 'E')) {
                isFloating = true
                index++
                if (index < input.length && (input[index] == '+' || input[index] == '-')) index++
                if (index >= input.length || !input[index].isDigit()) {
                    throw IllegalArgumentException("Invalid JSON exponent")
                }
                while (index < input.length && input[index].isDigit()) index++
            }
            val token = input.substring(start, index)
            return if (isFloating) token.toDouble() else token.toLongOrNull() ?: token.toDouble()
        }

        private fun skipWhitespace() {
            while (index < input.length) {
                when (input[index]) {
                    ' ', '\t', '\r', '\n' -> index++
                    else -> return
                }
            }
        }
    }
}

/**
 * OpenAI-compatible streaming client with JVM keep-alive socket reuse,
 * SSE parsing, status-specific errors, bounded pre-stream retries, and
 * thread-safe cancellation.
 */
@OptIn(ExperimentalCoroutinesApi::class)
/** An HTTP failure from the provider; the status lets callers decide whether to try a fallback model. */
internal class CloudHttpException(val status: Int, message: String) : IllegalStateException(message)

internal class CloudLlmEngine(
    private val config: CloudApiConfig,
    initialSystemPrompt: String,
    private val openConnection: (URL) -> HttpURLConnection = {
        it.openConnection() as HttpURLConnection
    },
    private val readTimeoutMs: Int = READ_TIMEOUT_MS,
) : LocalLlmEngine {

    /** Optional callback for performance metrics. */
    @Volatile var onMetrics: ((CloudMetrics) -> Unit)? = null

    /** Called with (failedModel, fallbackModel, httpStatus) right before the fallback model is tried. */
    @Volatile var onFallback: ((String, String, Int) -> Unit)? = null

    data class CloudMetrics(
        val connectHeadersMs: Long,
        val firstSseMs: Long,
        val firstVisibleMs: Long,
        val totalMs: Long,
        val httpStatus: Int,
        val chunks: Int,
        val retries: Int = 0,
    )

    @Volatile private var systemPrompt: String = initialSystemPrompt
    private val connectionLock = Any()
    private var activeConnection: HttpURLConnection? = null
    private var activeCancelFlag: AtomicBoolean? = null

    fun updateSystemPrompt(prompt: String) {
        require(prompt.isNotBlank())
        systemPrompt = prompt
    }

    override suspend fun loadModel(modelPath: String, systemPrompt: String) {
        updateSystemPrompt(systemPrompt)
    }

    /** Cloud inference is stateless; no model or persistent native resource is held. */
    override suspend fun unloadModel() {
        cancelGeneration()
    }

    override fun cancelGeneration() {
        val connToDisconnect: HttpURLConnection?
        synchronized(connectionLock) {
            activeCancelFlag?.set(true)
            connToDisconnect = activeConnection
            activeConnection = null
        }
        disconnectAsync(connToDisconnect)
    }

    override suspend fun resetConversation() = Unit

    override suspend fun replaceSystemPrompt(systemPrompt: String) {
        updateSystemPrompt(systemPrompt)
    }

    /**
     * Streams a reply. If the main model is unavailable (see [FALLBACK_STATUSES]) before any text was
     * produced and a fallback model is configured, the same prompt is retried once with that model.
     */
    override fun generate(prompt: String, maxTokens: Int): Flow<String> = flow {
        var emitted = false
        try {
            generateOnce(config, prompt, maxTokens).collect {
                emitted = true
                emit(it)
            }
        } catch (error: CloudHttpException) {
            val alternative = config.fallbackModel.trim()
            if (emitted || alternative.isBlank() || alternative == config.model || error.status !in FALLBACK_STATUSES) {
                throw error
            }
            onFallback?.invoke(config.model, alternative, error.status)
            generateOnce(config.copy(model = alternative, fallbackModel = ""), prompt, maxTokens).collect { emit(it) }
        }
    }

    private fun generateOnce(cfg: CloudApiConfig, prompt: String, maxTokens: Int): Flow<String> = callbackFlow {
        require(prompt.isNotBlank()) { "Prompt must not be blank." }
        require(maxTokens > 0) { "maxTokens must be greater than zero." }

        val requestCancelled = AtomicBoolean(false)
        // The connection this request opened. The shared activeConnection slot may already belong to a
        // newer concurrent request by the time this one closes, so cleanup must only touch its own.
        val ownConnection = java.util.concurrent.atomic.AtomicReference<HttpURLConnection?>(null)
        synchronized(connectionLock) {
            activeCancelFlag = requestCancelled
        }

        var httpStatus = 0
        var retries = 0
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
                val payloadBytes = JSONObject()
                    .put("model", cfg.model)
                    .put("messages", messages)
                    .put("max_tokens", maxTokens)
                    .put("stream", true)
                    .toString()
                    .toByteArray(StandardCharsets.UTF_8)
                val endpointUrl = URL(cfg.chatCompletionsUrl())

                var attempt = 0
                while (true) {
                    if (requestCancelled.get()) throw CancellationException("Cloud request cancelled")

                    var connection: HttpURLConnection? = null
                    var keepConnectionAlive = false
                    try {
                        // Always open a fresh HttpURLConnection instance; draining and closing
                        // the response stream lets the platform HTTP pool reuse keep-alive sockets.
                        connection = openConnection(endpointUrl).apply {
                            requestMethod = "POST"
                            connectTimeout = CONNECT_TIMEOUT_MS
                            readTimeout = readTimeoutMs
                            doOutput = true
                            setFixedLengthStreamingMode(payloadBytes.size)
                            setRequestProperty("Authorization", "Bearer ${cfg.apiKey}")
                            setRequestProperty("Content-Type", "application/json")
                            setRequestProperty("Accept", "text/event-stream")
                            setRequestProperty("Connection", "keep-alive")
                        }
                        synchronized(connectionLock) {
                            if (requestCancelled.get()) {
                                throw CancellationException("Cloud request cancelled")
                            }
                            activeConnection = connection
                            ownConnection.set(connection)
                        }

                        connection.outputStream.use { it.write(payloadBytes) }

                        httpStatus = connection.responseCode
                        headersEndMs = System.currentTimeMillis()

                        if (httpStatus !in 200..299) {
                            // Drain the error stream so sockets do not linger. A bounded copy is kept
                            // only so a short, sanitized provider message can be shown for request
                            // errors (see httpFailureMessage); other bodies are never surfaced.
                            val errorBody = runCatching {
                                connection.errorStream?.use { readBounded(it, ERROR_BODY_LIMIT_BYTES) }
                            }.getOrNull()
                            if (isTransientStatus(httpStatus) && attempt < MAX_RETRIES && !requestCancelled.get()) {
                                disconnectAsync(clearActiveIfSame(connection))
                                connection = null
                                attempt++
                                retries = attempt
                                delay(RETRY_BACKOFF_MS * attempt)
                                continue
                            }
                            throw CloudHttpException(httpStatus, httpFailureMessage(cfg, httpStatus, errorBody))
                        }

                        BufferedReader(
                            InputStreamReader(connection.inputStream, StandardCharsets.UTF_8)
                        ).use { reader ->
                            while (true) {
                                if (requestCancelled.get()) {
                                    throw CancellationException("Cloud request cancelled")
                                }
                                val line = reader.readLine() ?: break
                                if (firstSseMs == 0L) firstSseMs = System.currentTimeMillis()
                                when (val event = CloudSseParser.parseLine(line)) {
                                    CloudSseEvent.Ignore -> Unit
                                    CloudSseEvent.Done -> break
                                    is CloudSseEvent.Error -> {
                                        throw IllegalStateException("Cloud stream error: ${event.message}")
                                    }
                                    is CloudSseEvent.Content -> {
                                        chunks++
                                        if (firstVisibleMs == 0L) {
                                            firstVisibleMs = System.currentTimeMillis()
                                        }
                                        send(event.text)
                                    }
                                }
                            }
                        }

                        keepConnectionAlive = !requestCancelled.get()
                        break
                    } catch (error: CancellationException) {
                        throw error
                    } catch (error: IOException) {
                        if (requestCancelled.get()) {
                            throw CancellationException("Cloud request cancelled", error)
                        }
                        if (chunks == 0 && attempt < MAX_RETRIES) {
                            disconnectAsync(clearActiveIfSame(connection))
                            connection = null
                            attempt++
                            retries = attempt
                            delay(RETRY_BACKOFF_MS * attempt)
                            continue
                        }
                        throw error
                    } finally {
                        val released = clearActiveIfSame(connection)
                        if (!keepConnectionAlive) {
                            disconnectAsync(released ?: connection)
                        }
                    }
                }

                emitMetrics(connStartMs, headersEndMs, firstSseMs, firstVisibleMs, httpStatus, chunks, retries)
                close()
            } catch (error: CancellationException) {
                close()
                throw error
            } catch (error: Exception) {
                emitMetrics(connStartMs, headersEndMs, firstSseMs, firstVisibleMs, httpStatus, chunks, retries)
                close(error)
            } finally {
                synchronized(connectionLock) {
                    if (activeCancelFlag === requestCancelled) {
                        activeCancelFlag = null
                    }
                }
            }
        }

        awaitClose {
            requestCancelled.set(true)
            val connToDisconnect: HttpURLConnection?
            synchronized(connectionLock) {
                if (activeCancelFlag === requestCancelled) {
                    activeCancelFlag = null
                }
                connToDisconnect = ownConnection.get()
                if (activeConnection === connToDisconnect) activeConnection = null
            }
            worker.cancel()
            disconnectAsync(connToDisconnect)
        }
    }

    private fun clearActiveIfSame(connection: HttpURLConnection?): HttpURLConnection? {
        if (connection == null) return null
        return synchronized(connectionLock) {
            if (activeConnection === connection) {
                activeConnection = null
                connection
            } else {
                null
            }
        }
    }

    /**
     * Disconnects off the calling thread. HttpURLConnection.disconnect() can be a no-op when it lands while the
     * response stream is still being set up, which would leave a cancelled request blocked in a read until the
     * server speaks, so it is repeated a few times shortly afterwards (disconnecting twice is harmless).
     */
    private fun disconnectAsync(connection: HttpURLConnection?) {
        if (connection == null) return
        disconnectScope.launch {
            repeat(DISCONNECT_ATTEMPTS) { attempt ->
                if (attempt > 0) delay(DISCONNECT_RETRY_MS)
                runCatching { connection.disconnect() }
            }
        }
    }

    private fun emitMetrics(
        connStartMs: Long,
        headersEndMs: Long,
        firstSseMs: Long,
        firstVisibleMs: Long,
        httpStatus: Int,
        chunks: Int,
        retries: Int,
    ) {
        val callback = onMetrics ?: return
        val totalMs = System.currentTimeMillis() - connStartMs
        callback(
            CloudMetrics(
                connectHeadersMs = if (headersEndMs > 0L) headersEndMs - connStartMs else 0L,
                firstSseMs = if (firstSseMs > 0L) firstSseMs - connStartMs else 0L,
                firstVisibleMs = if (firstVisibleMs > 0L) firstVisibleMs - connStartMs else 0L,
                totalMs = totalMs,
                httpStatus = httpStatus,
                chunks = chunks,
                retries = retries,
            )
        )
    }

    private fun isTransientStatus(status: Int): Boolean =
        status == 429 || status == 502 || status == 503 || status == 504

    /** Reads the whole stream (so the socket can be reused) but keeps at most [limit] bytes. */
    private fun readBounded(stream: InputStream, limit: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(2048)
        while (true) {
            val read = stream.read(buffer)
            if (read < 0) break
            val room = limit - out.size()
            if (room > 0) out.write(buffer, 0, minOf(read, room))
        }
        return out.toByteArray()
    }

    private fun httpFailureMessage(config: CloudApiConfig, status: Int, body: ByteArray?): String {
        val parts = mutableListOf("Cloud API gagal (HTTP $status): ${mapHttpError(status)}")
        if (status in DETAIL_STATUSES) {
            extractProviderDetail(body, config.apiKey)?.let { parts += "Pesan provider: $it" }
        }
        if (status == 404 &&
            config.provider == CloudApiProvider.OPENROUTER &&
            config.model.trim().endsWith(":free")
        ) {
            parts += OPENROUTER_FREE_HINT
        }
        return parts.joinToString(" · ")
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

    private val disconnectScope = kotlinx.coroutines.CoroutineScope(
        kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO,
    )

    companion object {
        private const val DISCONNECT_ATTEMPTS = 4
        private const val DISCONNECT_RETRY_MS = 250L
        /** Statuses that mean "this model is unavailable right now", worth trying the fallback model for. */
        val FALLBACK_STATUSES = setOf(402, 404, 429, 500, 502, 503, 504)

        const val CONNECT_TIMEOUT_MS = 20_000
        const val READ_TIMEOUT_MS = 120_000
        const val MAX_RETRIES = 2
        const val RETRY_BACKOFF_MS = 500L

        private const val ERROR_BODY_LIMIT_BYTES = 16 * 1024
        private const val MAX_PROVIDER_DETAIL_CHARS = 200

        // Only errors about the request itself carry a message that is safe and
        // useful to show. 401/403 bodies may echo key fragments or user input.
        private val DETAIL_STATUSES = setOf(400, 404, 422)

        private const val OPENROUTER_FREE_HINT =
            "Model gratis OpenRouter bisa 404 bila model sudah dihapus atau privasi akun " +
                "menolak endpoint gratis (openrouter.ai/settings/privacy). Coba model lain di dialog API."

        private val whitespaceRun = Regex("[\\p{Cntrl}\\s]+")
        private val opaqueToken = Regex("[A-Za-z0-9_-]{40,}")

        /**
         * Extracts a short, safe-to-display message from a provider's JSON error body
         * (`{"error":{"message":"..."}}`, `{"error":"..."}` or `{"message":"..."}`).
         * Non-JSON bodies yield null. The configured API key and any long opaque
         * token are redacted, whitespace is collapsed and the result is truncated.
         */
        internal fun extractProviderDetail(body: ByteArray?, apiKey: String): String? {
            if (body == null || body.isEmpty()) return null
            val text = String(body, StandardCharsets.UTF_8).trim()
            if (!text.startsWith("{")) return null
            val raw = runCatching {
                val root = JSONObject(text)
                when (val error = root.opt("error")) {
                    is JSONObject -> error.optString("message", "")
                    is String -> error
                    else -> root.optString("message", "")
                }
            }.getOrNull() ?: return null

            var cleaned = raw
            if (apiKey.length >= 4) cleaned = cleaned.replace(apiKey, "[disamarkan]")
            cleaned = cleaned.replace(opaqueToken, "[disamarkan]")
            cleaned = cleaned.replace(whitespaceRun, " ").trim()
            if (cleaned.isEmpty()) return null
            return if (cleaned.length > MAX_PROVIDER_DETAIL_CHARS) {
                cleaned.take(MAX_PROVIDER_DETAIL_CHARS).trimEnd() + "…"
            } else {
                cleaned
            }
        }
    }
}
