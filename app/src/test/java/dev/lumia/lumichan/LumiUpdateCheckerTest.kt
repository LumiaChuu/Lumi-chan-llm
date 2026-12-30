package dev.lumia.lumichan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LumiUpdateCheckerTest {
    @Test
    fun compareHandlesPrefixAndLengths() {
        assertTrue(LumiUpdateChecker.compareVersions("v0.13.0", "0.12.3") > 0)
        assertTrue(LumiUpdateChecker.compareVersions("0.9.0", "0.10.0") < 0)
        assertEquals(0, LumiUpdateChecker.compareVersions("v1.0", "1.0.0"))
    }

    @Test
    fun parseReportsAvailableOnlyForNewerAndTrustedUrl() {
        val json = """{"tag_name":"v0.14.0","html_url":"https://github.com/LumiaChuu/Lumi-chan-llm/releases/tag/v0.14.0"}"""
        val r = LumiUpdateChecker.parse(json, "0.13.0")
        assertEquals(LumiUpdateChecker.Result.Available("0.14.0", "https://github.com/LumiaChuu/Lumi-chan-llm/releases/tag/v0.14.0"), r)
        assertEquals(LumiUpdateChecker.Result.UpToDate("0.14.0"), LumiUpdateChecker.parse(json, "0.14.0"))
        val evil = """{"tag_name":"v9.0.0","html_url":"https://evil.example/x"}"""
        assertEquals(LumiUpdateChecker.Result.UpToDate("0.13.0"), LumiUpdateChecker.parse(evil, "0.13.0"))
    }

    @Test
    fun parseRejectsGarbage() {
        assertTrue(LumiUpdateChecker.parse("not json", "0.1") is LumiUpdateChecker.Result.Failed)
        assertTrue(LumiUpdateChecker.parse("{}", "0.1") is LumiUpdateChecker.Result.Failed)
    }
}
