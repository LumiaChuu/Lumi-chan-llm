package dev.lumia.lumichan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Test

class CloudApiConfigTest {
    @Test
    fun providerDefaultsUseSupportedOpenAiCompatibleEndpoints() {
        assertEquals("https://api.openai.com/v1/chat/completions", CloudApiConfig(
            CloudApiProvider.OPENAI, CloudApiProvider.OPENAI.defaultBaseUrl,
            CloudApiProvider.OPENAI.defaultModel, "secret"
        ).chatCompletionsUrl())
        assertEquals("https://openrouter.ai/api/v1/chat/completions", CloudApiConfig(
            CloudApiProvider.OPENROUTER, CloudApiProvider.OPENROUTER.defaultBaseUrl,
            CloudApiProvider.OPENROUTER.defaultModel, "secret"
        ).chatCompletionsUrl())
        assertEquals("https://generativelanguage.googleapis.com/v1beta/openai/chat/completions", CloudApiConfig(
            CloudApiProvider.GEMINI, CloudApiProvider.GEMINI.defaultBaseUrl,
            CloudApiProvider.GEMINI.defaultModel, "secret"
        ).chatCompletionsUrl())
        assertEquals("https://api.groq.com/openai/v1/chat/completions", CloudApiConfig(
            CloudApiProvider.GROQ, CloudApiProvider.GROQ.defaultBaseUrl,
            CloudApiProvider.GROQ.defaultModel, "secret"
        ).chatCompletionsUrl())
    }

    @Test
    fun migratesKnownMalformedOpenRouterNemotronModelId() {
        val legacy = CloudApiConfig(
            provider = CloudApiProvider.OPENROUTER,
            baseUrl = CloudApiProvider.OPENROUTER.defaultBaseUrl,
            model = " nvidia_nemotron-3-ultra-550b-a55b:free ",
            apiKey = "secret",
        )

        assertEquals(
            "nvidia/nemotron-3-ultra-550b-a55b:free",
            legacy.normalized().model,
        )

        // Do not rewrite unrelated model IDs or profiles from other providers.
        assertEquals(
            "vendor_model:free",
            legacy.copy(model = "vendor_model:free").normalized().model,
        )
        assertEquals(
            "nvidia_nemotron-3-ultra-550b-a55b:free",
            legacy.copy(provider = CloudApiProvider.CUSTOM).normalized().model,
        )
    }

    @Test
    fun malformedEndpointUrlsFailWithIllegalArgumentNotUriSyntaxException() {
        listOf(
            "https://exa mple.com/v1",
            "https://example.com/v1 beta",
            "https://[::1/v1",
            "https:// ",
        ).forEach { endpoint ->
            assertThrows("endpoint=$endpoint", IllegalArgumentException::class.java) {
                CloudApiConfig(CloudApiProvider.CUSTOM, endpoint, "model", "secret").validate()
            }
            assertThrows("endpoint=$endpoint", IllegalArgumentException::class.java) {
                CloudApiConfig(CloudApiProvider.CUSTOM, endpoint, "model", "secret").chatCompletionsUrl()
            }
        }
    }

    @Test
    fun rejectsInsecureOrIncompleteProfiles() {
        assertThrows(IllegalArgumentException::class.java) {
            CloudApiConfig(CloudApiProvider.CUSTOM, "http://example.com/v1", "model", "secret").validate()
        }
        assertThrows(IllegalArgumentException::class.java) {
            CloudApiConfig(CloudApiProvider.OPENAI, CloudApiProvider.OPENAI.defaultBaseUrl, "model", "").validate()
        }
    }

    @Test
    fun normalizesProfileFieldsAndRedactsKeyFromToString() {
        val config = CloudApiConfig(
            CloudApiProvider.OPENAI,
            " https://api.openai.com/v1/ ",
            " gpt-4o-mini ",
            " sk-secret-value ",
        ).normalized()
        assertEquals("https://api.openai.com/v1", config.baseUrl)
        assertEquals("gpt-4o-mini", config.model)
        assertEquals("sk-secret-value", config.apiKey)
        assertFalse(config.toString().contains("sk-secret-value"))
        assertEquals("https://api.openai.com/v1/chat/completions", config.chatCompletionsUrl())
        assertThrows(IllegalArgumentException::class.java) {
            config.copy(apiKey = "").validate()
        }
    }

    @Test
    fun fallbackModelIsTrimmedDroppedWhenSameAndBounded() {
        val base = CloudApiConfig(CloudApiProvider.OPENAI, "https://api.openai.com/v1", "gpt-4o-mini", "k")
        assertEquals("gpt-4o", base.copy(fallbackModel = " gpt-4o ").normalized().fallbackModel)
        assertEquals("", base.copy(fallbackModel = " gpt-4o-mini ").normalized().fallbackModel)
        assertEquals("", base.normalized().fallbackModel)
        assertThrows(IllegalArgumentException::class.java) {
            base.copy(fallbackModel = "x".repeat(201)).validate()
        }
    }
}
