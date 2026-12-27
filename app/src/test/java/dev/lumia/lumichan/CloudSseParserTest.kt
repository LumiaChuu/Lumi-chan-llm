package dev.lumia.lumichan

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Unit tests for [CloudSseParser] using the production pure-Kotlin parser
 * (no `org.json` Android stub dependency).
 */
class CloudSseParserTest {

    @Test
    fun parseValidDataLine() {
        val data = """data: {"choices":[{"delta":{"content":"Halo"}}]}"""
        assertEquals(CloudSseEvent.Content("Halo"), CloudSseParser.parseLine(data))
    }

    @Test
    fun parseValidDataLineWithEscapesAndUnicode() {
        val data = """data: {"choices":[{"delta":{"content":"Hai \"Lumi\"!\n\\ \u2665"}}]}"""
        assertEquals(CloudSseEvent.Content("Hai \"Lumi\"!\n\\ \u2665"), CloudSseParser.parseLine(data))
    }

    @Test
    fun parseDoneLineReturnsDone() {
        assertEquals(CloudSseEvent.Done, CloudSseParser.parseLine("data: [DONE]"))
    }

    @Test
    fun parseEmptyDataReturnsIgnore() {
        assertEquals(CloudSseEvent.Ignore, CloudSseParser.parseLine("data: "))
    }

    @Test
    fun parseNonDataLineReturnsIgnore() {
        assertEquals(CloudSseEvent.Ignore, CloudSseParser.parseLine(": keep-alive"))
    }

    @Test
    fun parseMalformedJsonReturnsIgnore() {
        assertEquals(CloudSseEvent.Ignore, CloudSseParser.parseLine("data: not valid json"))
    }

    @Test
    fun parseMissingChoicesReturnsIgnore() {
        val data = """data: {"foo":"bar"}"""
        assertEquals(CloudSseEvent.Ignore, CloudSseParser.parseLine(data))
    }

    @Test
    fun parseNullContentReturnsIgnore() {
        val data = """data: {"choices":[{"delta":{"content":null}}]}"""
        assertEquals(CloudSseEvent.Ignore, CloudSseParser.parseLine(data))
    }

    @Test
    fun parseObjectErrorEventReturnsError() {
        val data = """data: {"error":{"message":"Rate limit exceeded"}}"""
        assertEquals(
            CloudSseEvent.Error("Rate limit exceeded"),
            CloudSseParser.parseLine(data),
        )
    }

    @Test
    fun parseStringErrorEventReturnsError() {
        val data = """data: {"error":"Service unavailable"}"""
        assertEquals(
            CloudSseEvent.Error("Service unavailable"),
            CloudSseParser.parseLine(data),
        )
    }

    @Test
    fun bareJsonErrorBodyReturnsError() {
        assertEquals(
            CloudSseEvent.Error("Invalid model"),
            CloudSseParser.parseLine("""{"error":{"message":"Invalid model","code":400}}"""),
        )
        assertEquals(
            CloudSseEvent.Error("Quota exceeded"),
            CloudSseParser.parseLine("""  {"error":"Quota exceeded"}  """),
        )
    }

    @Test
    fun bareJsonNonStreamedCompletionReturnsContent() {
        val body = """{"choices":[{"message":{"role":"assistant","content":"Halo Lumi"}}]}"""
        assertEquals(CloudSseEvent.Content("Halo Lumi"), CloudSseParser.parseLine(body))
    }

    @Test
    fun fullMessageIsOnlyAcceptedForBareJsonNotForDataLines() {
        val body = """{"choices":[{"message":{"content":"x"}}]}"""
        assertEquals(CloudSseEvent.Ignore, CloudSseParser.parseLine("data: $body"))
    }

    @Test
    fun bareNonJsonOrPartialLinesAreIgnored() {
        listOf("event: ping", "{", "}", "  ", "[1,2]", """{"choices":""", "plain text").forEach {
            assertEquals("line=$it", CloudSseEvent.Ignore, CloudSseParser.parseLine(it))
        }
    }

    @Test
    fun parseDeltaWithoutContentReturnsIgnore() {
        val data = """data: {"choices":[{"delta":{}}]}"""
        assertEquals(CloudSseEvent.Ignore, CloudSseParser.parseLine(data))
    }

    @Test
    fun parseDeeplyNestedJsonReturnsIgnoreWithoutOverflow() {
        val nested = "[".repeat(40) + "]".repeat(40)
        assertEquals(CloudSseEvent.Ignore, CloudSseParser.parseLine("data: $nested"))
    }
}
