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
}
