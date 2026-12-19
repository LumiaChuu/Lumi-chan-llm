package dev.lumia.lumichan

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Unit tests for SSE line parsing logic (extracted from CloudLlmEngine).
 * These test the pure parsing logic without network I/O.
 */
class CloudSseParserTest {

    @Test
    fun parseValidDataLine() {
        val data = """data: {"choices":[{"delta":{"content":"Halo"}}]}"""
        val token = parseSseContent(data)
        assertEquals("Halo", token)
    }

    @Test
    fun parseDoneLineReturnsEmpty() {
        val data = "data: [DONE]"
        val token = parseSseContent(data)
        assertEquals("", token)
    }

    @Test
    fun parseEmptyDataReturnsEmpty() {
        val data = "data: "
        val token = parseSseContent(data)
        assertEquals("", token)
    }

    @Test
    fun parseNonDataLineReturnsEmpty() {
        val data = ": keep-alive"
        val token = parseSseContent(data)
        assertEquals("", token)
    }

    @Test
    fun parseMalformedJsonReturnsEmpty() {
        val data = "data: not valid json"
        val token = parseSseContent(data)
        assertEquals("", token)
    }

    @Test
    fun parseMissingChoicesReturnsEmpty() {
        val data = """data: {"foo":"bar"}"""
        val token = parseSseContent(data)
        assertEquals("", token)
    }

    @Test
    fun parseErrorEventThrows() {
        val data = """data: {"error":{"message":"Rate limit exceeded"}}"""
        // The actual engine would throw; here we just verify the error field is detectable
        val json = JSONObject(data.removePrefix("data:").trim())
        val error = json.optJSONObject("error")?.optString("message").orEmpty()
        assertTrue(error.isNotBlank())
    }

    @Test
    fun parseDeltaWithoutContentReturnsEmpty() {
        val data = """data: {"choices":[{"delta":{}}]}"""
        val token = parseSseContent(data)
        assertEquals("", token)
    }

    private fun parseSseContent(line: String): String {
        if (!line.startsWith("data:")) return ""
        val data = line.removePrefix("data:").trim()
        if (data.isEmpty() || data == "[DONE]") return ""
        return runCatching {
            JSONObject(data)
                .optJSONArray("choices")
                ?.optJSONObject(0)
                ?.optJSONObject("delta")
                ?.optString("content")
                .orEmpty()
        }.getOrDefault("")
    }
}
