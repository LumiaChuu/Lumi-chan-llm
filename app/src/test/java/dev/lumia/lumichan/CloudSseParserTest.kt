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
