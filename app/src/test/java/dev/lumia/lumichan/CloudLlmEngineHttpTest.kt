package dev.lumia.lumichan

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetSocketAddress
import java.net.URL
import java.net.HttpURLConnection
import java.nio.charset.StandardCharsets
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Exercises the production CloudLlmEngine HTTP request/streaming path against
 * an in-process JDK HTTP server. The production config remains HTTPS-validated;
 * the injected connection factory maps only the test connection to localhost HTTP
 * so tests do not depend on certificates or external provider credentials.
 */
class CloudLlmEngineHttpTest {

    @Test
    fun sendsOpenAiCompatibleRequestForEveryConfiguredProvider() = runBlocking {
        MockServer { exchange, _ -> exchange.respond(200, SSE_HELLO) }.use { server ->
            val paths = mapOf(
                CloudApiProvider.OPENAI to "/v1",
                CloudApiProvider.OPENROUTER to "/api/v1",
                CloudApiProvider.GEMINI to "/v1beta/openai",
                CloudApiProvider.CUSTOM to "/compat/v1",
            )
            paths.forEach { (provider, basePath) ->
                val config = server.config(provider, basePath)
                val engine = server.engine(config)
                assertEquals(listOf("Halo"), engine.generate("uji prompt", 123).toList())
            }

            assertEquals(4, server.requests.size)
            paths.values.forEachIndexed { index, basePath ->
                val request = server.requests[index]
                assertEquals("POST", request.method)
                assertEquals("$basePath/chat/completions", request.path)
                assertEquals("Bearer test-secret", request.authorization)
                assertTrue(request.contentType.startsWith("application/json"))
                assertTrue(request.accept.contains("text/event-stream"))
                val payload = JSONObject(request.body)
                val expectedModel = paths.keys.elementAt(index).defaultModel.ifBlank { "custom-test-model" }
                assertEquals(expectedModel, payload.getString("model"))
                assertEquals(123, payload.getInt("max_tokens"))
                assertTrue(payload.getBoolean("stream"))
                val messages = payload.getJSONArray("messages")
                assertEquals(2, messages.length())
                assertEquals("system", messages.getJSONObject(0).getString("role"))
                assertEquals("system test", messages.getJSONObject(0).getString("content"))
                assertEquals("user", messages.getJSONObject(1).getString("role"))
                assertEquals("uji prompt", messages.getJSONObject(1).getString("content"))
            }
        }
    }

    @Test
    fun streamsMultipleChunksAndStopsAtDone() = runBlocking {
        val body = sse("Hai") + sse(" Lumi") + "data: [DONE]\n\n" + sse("ignored")
        MockServer { exchange, _ -> exchange.respond(200, body) }.use { server ->
            assertEquals(listOf("Hai", " Lumi"), server.engine().generate("prompt", 32).toList())
        }
    }

    @Test
    fun emptyAndMalformedSseCompleteWithoutContent() = runBlocking {
        listOf("", "event: ping\n\n", "data: not-json\n\n", "data: {}\n\n").forEach { body ->
            MockServer { exchange, _ -> exchange.respond(200, body) }.use { server ->
                assertTrue(server.engine().generate("prompt", 32).toList().isEmpty())
            }
        }
    }

    @Test
    fun permanentHttpErrorsAreNotRetriedAndDoNotExposeResponseBody() = runBlocking {
        listOf(400, 401, 403, 404, 408, 500).forEach { status ->
            val secretBody = "provider-secret-body test-secret prompt-private"
            MockServer { exchange, _ -> exchange.respond(status, secretBody, "application/json") }.use { server ->
                val engine = server.engine()
                val error = runCatching { engine.generate("prompt-private", 32).toList() }.exceptionOrNull()
                assertNotNull("Expected HTTP $status failure", error)
                val failure = requireNotNull(error)
                assertTrue(failure.message.orEmpty().contains("HTTP $status"))
                assertFalse(failure.message.orEmpty().contains(secretBody))
                assertFalse(failure.message.orEmpty().contains("test-secret"))
                assertEquals("HTTP $status must not retry", 1, server.requests.size)
            }
        }
    }

    @Test
    fun retriesEveryConfiguredTransientStatusAtMostTwice() = runBlocking {
        listOf(429, 502, 503, 504).forEach { transientStatus ->
            val attempts = AtomicInteger()
            MockServer { exchange, _ ->
                if (attempts.incrementAndGet() <= 2) exchange.respond(transientStatus, "temporarily unavailable")
                else exchange.respond(200, SSE_HELLO)
            }.use { server ->
                val metrics = CompletableDeferred<CloudLlmEngine.CloudMetrics>()
                val engine = server.engine().also { it.onMetrics = { metrics.complete(it) } }
                assertEquals(listOf("Halo"), engine.generate("prompt", 32).toList())
                assertEquals("HTTP $transientStatus retry count", 3, server.requests.size)
                assertEquals(2, withTimeout(2_000) { metrics.await() }.retries)
            }
        }
    }

    @Test
    fun readTimeoutIsBoundedAndUsesExistingIoRetryLimit() = runBlocking {
        MockServer({ exchange, _ ->
            exchange.responseHeaders.add("Content-Type", "text/event-stream")
            exchange.sendResponseHeaders(200, 0)
            try {
                Thread.sleep(500)
                exchange.responseBody.write(SSE_HELLO.toByteArray(StandardCharsets.UTF_8))
            } catch (_: Exception) {
                // The client read timeout may close the exchange before the delayed body.
            } finally {
                runCatching { exchange.close() }
            }
        }).use { server ->
            val error = runCatching {
                server.engine(readTimeoutMs = 100).generate("prompt", 32).toList()
            }.exceptionOrNull()
            assertNotNull("Expected bounded read timeout", error)
            assertEquals("I/O retry limit should be respected", 3, server.requests.size)
        }
    }

    @Test
    fun streamErrorEventFailsWithoutLeakingRequestSecrets() = runBlocking {
        val body = "data: {\"error\":{\"message\":\"provider stream rejected\"}}\n\n"
        MockServer { exchange, _ -> exchange.respond(200, body) }.use { server ->
            val error = runCatching { server.engine().generate("private prompt", 32).toList() }.exceptionOrNull()
            assertNotNull(error)
            val failure = requireNotNull(error)
            assertTrue(failure.message.orEmpty().contains("provider stream rejected"))
            assertFalse(failure.message.orEmpty().contains("test-secret"))
            assertFalse(failure.message.orEmpty().contains("private prompt"))
        }
    }

    @Test
    fun interruptedConnectionFailsAfterPreservingReceivedChunks() = runBlocking {
        val partialBody = sse("partial").toByteArray(StandardCharsets.UTF_8)
        MockServer({ exchange, _ ->
            exchange.responseHeaders.add("Content-Type", "text/event-stream")
            // Advertise more bytes than are sent to simulate a dropped connection.
            exchange.sendResponseHeaders(200, partialBody.size.toLong() + 100L)
            exchange.responseBody.use { it.write(partialBody) }
        }).use { server ->
            val received = mutableListOf<String>()
            val error = runCatching {
                server.engine().generate("prompt", 32).toList(received)
            }.exceptionOrNull()
            assertEquals(listOf("partial"), received)
            assertNotNull("Truncated response must not be reported as a clean completion", error)
        }
    }

    @Test
    fun cancellationDisconnectsAnActiveRequest() = runBlocking {
        val requestStarted = CountDownLatch(1)
        MockServer({ exchange, _ ->
            exchange.responseHeaders.add("Content-Type", "text/event-stream")
            exchange.sendResponseHeaders(200, 0)
            requestStarted.countDown()
            try {
                Thread.sleep(10_000)
                exchange.responseBody.write(sse("late").toByteArray(StandardCharsets.UTF_8))
            } catch (_: Exception) {
                // Client cancellation is expected to close the exchange.
            } finally {
                runCatching { exchange.close() }
            }
        }).use { server ->
            val engine = server.engine()
            val job = launch { runCatching { engine.generate("prompt", 32).toList() } }
            assertTrue("request did not reach mock server", requestStarted.await(2, TimeUnit.SECONDS))
            engine.cancelGeneration()
            withTimeout(3_000) { job.join() }
            assertTrue(job.isCompleted)
        }
    }

    @Test
    fun concurrentGenerationsCompleteIndependently() = runBlocking {
        val bothStarted = CountDownLatch(2)
        MockServer({ exchange, _ ->
            bothStarted.countDown()
            bothStarted.await(2, TimeUnit.SECONDS)
            exchange.respond(200, SSE_HELLO)
        }).use { server ->
            val engine = server.engine()
            val first = async { engine.generate("first", 32).toList() }
            val second = async { engine.generate("second", 32).toList() }
            assertEquals(listOf("Halo"), withTimeout(4_000) { first.await() })
            assertEquals(listOf("Halo"), withTimeout(4_000) { second.await() })
            assertEquals(2, server.requests.size)
        }
    }

    private class MockServer(
        handler: (HttpExchange, Int) -> Unit,
    ) : AutoCloseable {
        private val executor = Executors.newCachedThreadPool()
        private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val requests = CopyOnWriteArrayList<CapturedRequest>()
        private val count = AtomicInteger()
        private val port: Int

        init {
            server.executor = executor
            server.createContext("/") { exchange ->
                val request = CapturedRequest(
                    method = exchange.requestMethod,
                    path = exchange.requestURI.path,
                    authorization = exchange.requestHeaders.getFirst("Authorization").orEmpty(),
                    contentType = exchange.requestHeaders.getFirst("Content-Type").orEmpty(),
                    accept = exchange.requestHeaders.getFirst("Accept").orEmpty(),
                    body = exchange.requestBody.use { String(it.readBytes(), StandardCharsets.UTF_8) },
                )
                requests += request
                handler(exchange, count.incrementAndGet())
            }
            server.start()
            port = server.address.port
        }

        fun config(
            provider: CloudApiProvider = CloudApiProvider.CUSTOM,
            basePath: String = "/v1",
        ) = CloudApiConfig(
            provider = provider,
            baseUrl = "https://127.0.0.1:$port$basePath",
            model = provider.defaultModel.ifBlank { "custom-test-model" },
            apiKey = "test-secret",
        )

        fun engine(
            config: CloudApiConfig = config(),
            readTimeoutMs: Int = CloudLlmEngine.READ_TIMEOUT_MS,
        ) = CloudLlmEngine(
            config = config,
            initialSystemPrompt = "system test",
            openConnection = { url ->
                URL("http", url.host, port, url.file).openConnection() as HttpURLConnection
            },
            readTimeoutMs = readTimeoutMs,
        )

        override fun close() {
            server.stop(0)
            executor.shutdownNow()
        }
    }

    private data class CapturedRequest(
        val method: String,
        val path: String,
        val authorization: String,
        val contentType: String,
        val accept: String,
        val body: String,
    )

    private fun HttpExchange.respond(status: Int, body: String, contentType: String = "text/event-stream") {
        val bytes = body.toByteArray(StandardCharsets.UTF_8)
        responseHeaders.add("Content-Type", contentType)
        sendResponseHeaders(status, bytes.size.toLong())
        responseBody.use { it.write(bytes) }
    }

    private fun sse(content: String) =
        "data: {\"choices\":[{\"delta\":{\"content\":\"$content\"}}]}\n\n"

    private companion object {
        const val SSE_HELLO = "data: {\"choices\":[{\"delta\":{\"content\":\"Halo\"}}]}\n\ndata: [DONE]\n\n"
    }
}
