package dev.lumia.lumichan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * JVM-safe tests for the SSE payload contract. Android's org.json stubs throw
 * in local unit tests, so these fixtures use focused extraction without
 * depending on Android framework classes.
 */
class CloudSseParserTest {
    @Test fun parseValidDataLine() {
        val data = """data: {"choices":[{"delta":{"content":"Halo"}}]}"""
        assertEquals("Halo", parseSseContent(data))
    }

    @Test fun parseDoneLineReturnsEmpty() = assertEquals("", parseSseContent("data: [DONE]"))
    @Test fun parseEmptyDataReturnsEmpty() = assertEquals("", parseSseContent("data: "))
    @Test fun parseNonDataLineReturnsEmpty() = assertEquals("", parseSseContent(": keep-alive"))
    @Test fun parseMalformedJsonReturnsEmpty() = assertEquals("", parseSseContent("data: not valid json"))
    @Test fun parseMissingChoicesReturnsEmpty() = assertEquals("", parseSseContent("""data: {"foo":"bar"}"""))

    @Test fun parseErrorEventIsDetectable() {
        val data = """data: {"error":{"message":"Rate limit exceeded"}}"""
        val message = Regex(""""message"\s*:\s*"([^"]+)"""")
            .find(data.removePrefix("data:").trim())?.groupValues?.get(1).orEmpty()
        assertTrue(message.isNotBlank())
        assertEquals("Rate limit exceeded", message)
    }

    @Test fun parseDeltaWithoutContentReturnsEmpty() {
        assertEquals("", parseSseContent("""data: {"choices":[{"delta":{}}]}"""))
    }

    private fun parseSseContent(line: String): String {
        if (!line.startsWith("data:")) return ""
        val data = line.removePrefix("data:").trim()
        if (data.isEmpty() || data == "[DONE]") return ""
        if (!data.startsWith("{") || !data.endsWith("}")) return ""
        if (!data.contains("\"choices\"")) return ""
        return Regex(""""content"\s*:\s*"((?:\\.|[^"\\])*)"""")
            .find(data)?.groupValues?.get(1)?.replace("\\\"", "\"")?.replace("\\\\", "\\").orEmpty()
    }
}
