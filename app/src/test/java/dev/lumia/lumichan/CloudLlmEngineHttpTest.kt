package dev.lumia.lumichan

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit

/** Exercises the production CloudLlmEngine transport against a local HTTP server. */
class CloudLlmEngineHttpTest {

    @Test
    fun sendsOpenAiCompatibleRequestForEveryConfiguredProvider() = runBlocking {
        withServer { server ->
            repeat(4) { server.enqueue(sseResponse(SSE_HELLO)) }
            val paths = linkedMapOf(
                CloudApiProvider.OPENAI to "/v1",
                CloudApiProvider.OPENROUTER to "/api/v1",
                CloudApiProvider.GEMINI to "/v1beta/openai",
                CloudApiProvider.CUSTOM to "/compat/v1",
            )
            paths.forEach { (provider, basePath) ->
                val config = config(server, provider, basePath)
                assertEquals(listOf("Halo"), engine(server, config).generate("uji prompt", 123).toList())
            }

            paths.entries.forEach { (provider, basePath) ->
                val request = requireNotNull(server.takeRequest(1, TimeUnit.SECONDS))
                assertEquals("POST", request.method)
                assertEquals("$basePath/chat/completions", request.path)
                assertEquals("Bearer test-secret", request.getHeader("Authorization"))
                assertTrue(request.getHeader("Content-Type").orEmpty().startsWith("application/json"))
                assertTrue(request.getHeader("Accept").orEmpty().contains("text/event-stream"))
                val payload = JSONObject(request.body.readUtf8())
                assertEquals(provider.defaultModel.ifBlank { "custom-test-model" }, payload.getString("model"))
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
        withServer { server ->
            server.enqueue(sseResponse(sse("Hai") + sse(" Lumi") + "data: [DONE]\n\n" + sse("ignored")))
            assertEquals(listOf("Hai", " Lumi"), engine(server).generate("prompt", 32).toList())
        }
    }

    @Test
    fun emptyAndMalformedSseCompleteWithoutContent() = runBlocking {
        listOf("", "event: ping\n\n", "data: not-json\n\n", "data: {}\n\n").forEach { body ->
            withServer { server ->
                server.enqueue(sseResponse(body))
                assertTrue(engine(server).generate("prompt", 32).toList().isEmpty())
            }
        }
    }

    @Test
    fun httpOkWithPlainJsonErrorBodyFailsInsteadOfReturningEmptyReply() = runBlocking {
        withServer { server ->
            server.enqueue(
                MockResponse().setHeader("Content-Type", "application/json")
                    .setBody("""{"error":{"message":"model not available"}}"""),
            )
            val error = runCatching { engine(server).generate("prompt", 32).toList() }.exceptionOrNull()
            assertNotNull("Expected plain JSON error to surface", error)
            assertTrue(requireNotNull(error).message.orEmpty().contains("model not available"))
        }
    }

    @Test
    fun httpOkWithNonStreamedCompletionBodyReturnsItsContent() = runBlocking {
        withServer { server ->
            server.enqueue(
                MockResponse().setHeader("Content-Type", "application/json")
                    .setBody("""{"choices":[{"message":{"role":"assistant","content":"Halo"}}]}"""),
            )
            assertEquals(listOf("Halo"), engine(server).generate("prompt", 32).toList())
        }
    }

    @Test
    fun permanentHttpErrorsAreNotRetriedAndDoNotExposeResponseBody() = runBlocking {
        listOf(400, 401, 403, 404, 408, 500).forEach { status ->
            withServer { server ->
                val secretBody = "provider-secret-body test-secret prompt-private"
                server.enqueue(MockResponse().setResponseCode(status).setHeader("Content-Type", "application/json").setBody(secretBody))
                val error = runCatching { engine(server).generate("prompt-private", 32).toList() }.exceptionOrNull()
                assertNotNull("Expected HTTP $status failure", error)
                val failure = requireNotNull(error)
                assertTrue(failure.message.orEmpty().contains("HTTP $status"))
                assertFalse(failure.message.orEmpty().contains(secretBody))
                assertFalse(failure.message.orEmpty().contains("test-secret"))
                assertNotNull("Expected exactly one HTTP $status request", server.takeRequest(1, TimeUnit.SECONDS))
                assertEquals(null, server.takeRequest(100, TimeUnit.MILLISECONDS))
            }
        }
    }

    @Test
    fun requestErrorsShowTheProvidersOwnShortMessage() = runBlocking {
        withServer { server ->
            server.enqueue(
                MockResponse().setResponseCode(404).setHeader("Content-Type", "application/json")
                    .setBody("""{"error":{"message":"No endpoints found matching your data policy (Free model publication)","code":404}}"""),
            )
            val error = runCatching { engine(server).generate("prompt", 32).toList() }.exceptionOrNull()
            val message = requireNotNull(error).message.orEmpty()
            assertTrue(message, message.contains("HTTP 404"))
            assertTrue(message, message.contains("Pesan provider: No endpoints found matching your data policy"))
            assertEquals(1, server.requestCount)
        }
    }

    @Test
    fun providerMessageIsRedactedOfApiKeyAndLongTokens() = runBlocking {
        withServer { server ->
            val longToken = "x".repeat(60)
            server.enqueue(
                MockResponse().setResponseCode(400).setHeader("Content-Type", "application/json")
                    .setBody("""{"error":{"message":"bad key test-secret and token $longToken"}}"""),
            )
            val error = runCatching { engine(server).generate("prompt", 32).toList() }.exceptionOrNull()
            val message = requireNotNull(error).message.orEmpty()
            assertFalse(message, message.contains("test-secret"))
            assertFalse(message, message.contains(longToken))
            assertTrue(message, message.contains("[disamarkan]"))
        }
    }

    @Test
    fun authErrorsNeverShowTheProviderMessage() = runBlocking {
        listOf(401, 403).forEach { status ->
            withServer { server ->
                server.enqueue(
                    MockResponse().setResponseCode(status).setHeader("Content-Type", "application/json")
                        .setBody("""{"error":{"message":"Incorrect API key provided: sk-abc***xyz"}}"""),
                )
                val error = runCatching { engine(server).generate("prompt", 32).toList() }.exceptionOrNull()
                val message = requireNotNull(error).message.orEmpty()
                assertTrue(message, message.contains("HTTP $status"))
                assertFalse(message, message.contains("Pesan provider"))
                assertFalse(message, message.contains("sk-abc"))
            }
        }
    }

    @Test
    fun openRouterFreeModel404AddsAccountHintButPaidModelDoesNot() = runBlocking {
        val openRouter = CloudApiProvider.OPENROUTER
        withServer { server ->
            server.enqueue(MockResponse().setResponseCode(404).setBody("not json"))
            val freeConfig = config(server, openRouter).copy(model = "deepseek/deepseek-chat-v3-0324:free")
            val error = runCatching { engine(server, freeConfig).generate("prompt", 32).toList() }.exceptionOrNull()
            val message = requireNotNull(error).message.orEmpty()
            assertTrue(message, message.contains("openrouter.ai/settings/privacy"))
            assertFalse(message, message.contains("Pesan provider"))
        }
        withServer { server ->
            server.enqueue(MockResponse().setResponseCode(404).setBody("not json"))
            val error = runCatching { engine(server, config(server, openRouter)).generate("prompt", 32).toList() }.exceptionOrNull()
            assertFalse(requireNotNull(error).message.orEmpty().contains("openrouter.ai/settings/privacy"))
        }
    }

    @Test
    fun extractProviderDetailHandlesSupportedShapesAndRejectsTheRest() {
        fun detail(body: String?) = CloudLlmEngine.extractProviderDetail(body?.toByteArray(), "test-secret")

        assertEquals("model not found", detail("""{"error":{"message":"model not found"}}"""))
        assertEquals("model not found", detail("""{"error":"model not found"}"""))
        assertEquals("model not found", detail("""{"message":"model not found"}"""))
        assertEquals("a b c", detail("""{"error":{"message":"  a\n\tb   c  "}}"""))
        assertEquals(null, detail(null))
        assertEquals(null, detail(""))
        assertEquals(null, detail("plain text secret-body"))
        assertEquals(null, detail("""{"error":{"code":404}}"""))
        assertEquals(null, detail("""{"error":null}"""))
        assertEquals(null, detail("""{"error":{"message":"   "}}"""))
        assertEquals(null, detail("""{"error":"""))

        val truncated = requireNotNull(detail("""{"error":{"message":"${"word ".repeat(100)}"}}"""))
        assertTrue(truncated.length <= 201)
        assertTrue(truncated.endsWith("…"))
    }

    @Test
    fun retriesEveryConfiguredTransientStatusAtMostTwice() = runBlocking {
        listOf(429, 502, 503, 504).forEach { transientStatus ->
            withServer { server ->
                server.enqueue(MockResponse().setResponseCode(transientStatus).setBody("temporarily unavailable"))
                server.enqueue(MockResponse().setResponseCode(transientStatus).setBody("temporarily unavailable"))
                server.enqueue(sseResponse(SSE_HELLO))
                val metrics = CompletableDeferred<CloudLlmEngine.CloudMetrics>()
                val cloudEngine = engine(server).also { it.onMetrics = { metrics.complete(it) } }
                assertEquals(listOf("Halo"), cloudEngine.generate("prompt", 32).toList())
                repeat(3) { assertNotNull(server.takeRequest(1, TimeUnit.SECONDS)) }
                assertEquals(2, withTimeout(2_000) { metrics.await() }.retries)
            }
        }
    }

    @Test
    fun readTimeoutIsBoundedAndUsesExistingIoRetryLimit() = runBlocking {
        withServer { server ->
            repeat(3) {
                server.enqueue(
                    sseResponse(SSE_HELLO).setBodyDelay(500, TimeUnit.MILLISECONDS),
                )
            }
            val error = runCatching {
                engine(server, readTimeoutMs = 100).generate("prompt", 32).toList()
            }.exceptionOrNull()
            assertNotNull("Expected bounded read timeout", error)
            repeat(3) { assertNotNull("Expected I/O retry ${it + 1}", server.takeRequest(1, TimeUnit.SECONDS)) }
        }
    }

    @Test
    fun streamErrorEventFailsWithoutLeakingRequestSecrets() = runBlocking {
        withServer { server ->
            server.enqueue(sseResponse("data: {\"error\":{\"message\":\"provider stream rejected\"}}\n\n"))
            val error = runCatching { engine(server).generate("private prompt", 32).toList() }.exceptionOrNull()
            assertNotNull(error)
            val failure = requireNotNull(error)
            assertTrue(failure.message.orEmpty().contains("provider stream rejected"))
            assertFalse(failure.message.orEmpty().contains("test-secret"))
            assertFalse(failure.message.orEmpty().contains("private prompt"))
        }
    }

    @Test
    fun interruptedConnectionUsesBoundedIoRetryPolicy() = runBlocking {
        withServer { server ->
            repeat(3) {
                server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST))
            }
            val error = runCatching { engine(server).generate("prompt", 32).toList() }.exceptionOrNull()
            assertNotNull("Interrupted connection must fail after bounded retries", error)
            repeat(3) { assertNotNull("Expected connection attempt ${it + 1}", server.takeRequest(1, TimeUnit.SECONDS)) }
            assertEquals(null, server.takeRequest(100, TimeUnit.MILLISECONDS))
        }
    }

    @Test
    fun cancellationDisconnectsAnActiveRequest() = runBlocking {
        withServer { server ->
            // Send headers immediately, then hold the SSE body open so cancellation
            // exercises disconnecting a request blocked while reading its response.
            server.enqueue(sseResponse(SSE_HELLO).setBodyDelay(30, TimeUnit.SECONDS))
            val cloudEngine = engine(server)
            val job = launch(Dispatchers.Default) { runCatching { cloudEngine.generate("prompt", 32).toList() } }
            assertNotNull("request did not reach mock server", server.takeRequest(5, TimeUnit.SECONDS))
            cloudEngine.cancelGeneration()
            // Far below the 30 s body delay (so only a real disconnect can finish it) yet generous for loaded CI runners.
            withTimeout(15_000) { job.join() }
            assertTrue(job.isCompleted)
        }
    }

    @Test
    fun concurrentGenerationsCompleteIndependently() = runBlocking {
        withServer { server ->
            server.enqueue(sseResponse(SSE_HELLO))
            server.enqueue(sseResponse(SSE_HELLO))
            val cloudEngine = engine(server)
            val first = async { cloudEngine.generate("first", 32).toList() }
            val second = async { cloudEngine.generate("second", 32).toList() }
            // Generous: this only guards against a deadlock, and shared CI runners can stall for seconds.
            assertEquals(listOf("Halo"), withTimeout(15_000) { first.await() })
            assertEquals(listOf("Halo"), withTimeout(15_000) { second.await() })
            val requests = listOf(
                requireNotNull(server.takeRequest(1, TimeUnit.SECONDS)),
                requireNotNull(server.takeRequest(1, TimeUnit.SECONDS)),
            )
            assertEquals(setOf("first", "second"), requests.map { JSONObject(it.body.readUtf8()).getJSONArray("messages").getJSONObject(1).getString("content") }.toSet())
        }
    }

    @Test
    fun fallbackModelIsUsedOnceWhenPrimaryFails() = runBlocking {
        withServer { server ->
            server.enqueue(MockResponse().setResponseCode(404).setBody("no such model"))
            server.enqueue(sseResponse(SSE_HELLO))
            val cfg = config(server).copy(fallbackModel = "backup-model")
            val cloudEngine = engine(server, cfg)
            var seen: Triple<String, String, Int>? = null
            cloudEngine.onFallback = { from, to, status -> seen = Triple(from, to, status) }
            assertEquals(listOf("Halo"), cloudEngine.generate("prompt", 32).toList())
            val first = requireNotNull(server.takeRequest(1, TimeUnit.SECONDS))
            val second = requireNotNull(server.takeRequest(1, TimeUnit.SECONDS))
            assertEquals("custom-test-model", JSONObject(first.body.readUtf8()).getString("model"))
            assertEquals("backup-model", JSONObject(second.body.readUtf8()).getString("model"))
            assertEquals(Triple("custom-test-model", "backup-model", 404), seen)
        }
    }

    @Test
    fun fallbackIsNotUsedForAuthErrorsOrWhenUnset() = runBlocking {
        withServer { server ->
            server.enqueue(MockResponse().setResponseCode(401).setBody("bad key"))
            val cfg = config(server).copy(fallbackModel = "backup-model")
            val error = runCatching { engine(server, cfg).generate("prompt", 32).toList() }.exceptionOrNull()
            assertNotNull(error)
            assertNotNull(server.takeRequest(1, TimeUnit.SECONDS))
            assertEquals(null, server.takeRequest(100, TimeUnit.MILLISECONDS))
        }
        withServer { server ->
            server.enqueue(MockResponse().setResponseCode(404).setBody("no such model"))
            val error = runCatching { engine(server).generate("prompt", 32).toList() }.exceptionOrNull()
            assertNotNull(error)
            assertNotNull(server.takeRequest(1, TimeUnit.SECONDS))
            assertEquals(null, server.takeRequest(100, TimeUnit.MILLISECONDS))
        }
    }

    @Test
    fun fallbackFailureSurfacesTheFallbackError() = runBlocking {
        withServer { server ->
            server.enqueue(MockResponse().setResponseCode(404).setBody("x"))
            server.enqueue(MockResponse().setResponseCode(404).setBody("y"))
            val cfg = config(server).copy(fallbackModel = "backup-model")
            val error = runCatching { engine(server, cfg).generate("prompt", 32).toList() }.exceptionOrNull()
            assertNotNull(error)
            assertNotNull(server.takeRequest(1, TimeUnit.SECONDS))
            assertNotNull(server.takeRequest(1, TimeUnit.SECONDS))
            assertEquals(null, server.takeRequest(100, TimeUnit.MILLISECONDS))
        }
    }

    private suspend fun withServer(block: suspend (MockWebServer) -> Unit) {
        MockWebServer().use { server ->
            server.start()
            block(server)
        }
    }

    private fun config(
        server: MockWebServer,
        provider: CloudApiProvider = CloudApiProvider.CUSTOM,
        basePath: String = "/v1",
    ) = CloudApiConfig(
        provider = provider,
        baseUrl = "https://127.0.0.1:${server.port}$basePath",
        model = provider.defaultModel.ifBlank { "custom-test-model" },
        apiKey = "test-secret",
    )

    private fun engine(
        server: MockWebServer,
        config: CloudApiConfig = config(server),
        readTimeoutMs: Int = CloudLlmEngine.READ_TIMEOUT_MS,
    ) = CloudLlmEngine(
        config = config,
        initialSystemPrompt = "system test",
        openConnection = { url ->
            URL(server.url(url.file).toString()).openConnection() as HttpURLConnection
        },
        readTimeoutMs = readTimeoutMs,
    )

    private fun sseResponse(body: String) =
        MockResponse().setHeader("Content-Type", "text/event-stream").setBody(body)

    private fun sse(content: String) =
        "data: {\"choices\":[{\"delta\":{\"content\":\"$content\"}}]}\n\n"

    private companion object {
        const val SSE_HELLO = "data: {\"choices\":[{\"delta\":{\"content\":\"Halo\"}}]}\n\ndata: [DONE]\n\n"
    }
}
