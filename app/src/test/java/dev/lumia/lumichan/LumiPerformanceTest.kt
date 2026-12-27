package dev.lumia.lumichan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LumiPerformanceTest {

    @Test
    fun formatLocalProducesKeyValuePairs() {
        val line = LumiPerformance.formatLocal(
            cold = true,
            initMs = 1234,
            loadMs = 5678,
            prefillMs = 200,
            ttftRawMs = 300,
            ttftVisibleMs = 350,
            totalMs = 4500,
            rawPieces = 120,
            visibleChars = 480,
            modelName = "qwen3.5-4b-q4",
            preparationMs = 700,
            requestTtftVisibleMs = 1050,
            requestTotalMs = 5200,
            historyRehydrated = true,
            promptChars = 1800,
        )

        assertTrue(line.startsWith("perf_local"))
        assertTrue(line.contains("cold=true"))
        assertTrue(line.contains("init_ms=1234"))
        assertTrue(line.contains("load_ms=5678"))
        assertTrue(line.contains("prefill_ms=200"))
        assertTrue(line.contains("ttft_raw_ms=300"))
        assertTrue(line.contains("ttft_vis_ms=350"))
        assertTrue(line.contains("total_ms=4500"))
        assertTrue(line.contains("prep_ms=700"))
        assertTrue(line.contains("request_ttft_vis_ms=1050"))
        assertTrue(line.contains("request_total_ms=5200"))
        assertTrue(line.contains("history_rehydrated=true"))
        assertTrue(line.contains("prompt_chars=1800"))
        assertTrue(line.contains("raw_pieces=120"))
        assertTrue(line.contains("vis_chars=480"))
        assertTrue(line.contains("model=qwen3.5-4b-q4"))
    }

    @Test
    fun formatLocalColdFalseIncludesFalseFlag() {
        val line = LumiPerformance.formatLocal(
            cold = false,
            initMs = 0,
            loadMs = 0,
            prefillMs = 150,
            ttftRawMs = 200,
            ttftVisibleMs = 250,
            totalMs = 3000,
            rawPieces = 80,
            visibleChars = 320,
            modelName = "gemma-2b",
        )

        assertTrue(line.contains("cold=false"))
    }

    @Test
    fun formatCloudProducesKeyValuePairs() {
        val line = LumiPerformance.formatCloud(
            provider = "OpenRouter",
            model = "openai/gpt-4o-mini",
            connectHeadersMs = 450,
            firstSseMs = 520,
            ttftVisibleMs = 600,
            totalMs = 3500,
            httpStatus = 200,
            retries = 1,
            chunks = 42,
            preparationMs = 900,
            requestTtftVisibleMs = 1500,
            requestTotalMs = 4400,
            historyRehydrated = true,
            promptChars = 2200,
        )

        assertTrue(line.startsWith("perf_cloud"))
        assertTrue(line.contains("provider=OpenRouter"))
        assertTrue(line.contains("model=openai/gpt-4o-mini"))
        assertTrue(line.contains("conn_headers_ms=450"))
        assertTrue(line.contains("first_sse_ms=520"))
        assertTrue(line.contains("ttft_vis_ms=600"))
        assertTrue(line.contains("total_ms=3500"))
        assertTrue(line.contains("prep_ms=900"))
        assertTrue(line.contains("request_ttft_vis_ms=1500"))
        assertTrue(line.contains("request_total_ms=4400"))
        assertTrue(line.contains("history_rehydrated=true"))
        assertTrue(line.contains("prompt_chars=2200"))
        assertTrue(line.contains("http=200"))
        assertTrue(line.contains("retries=1"))
        assertTrue(line.contains("chunks=42"))
    }

    @Test
    fun formatCloudSanitizesCommasInModelName() {
        val line = LumiPerformance.formatCloud(
            provider = "Custom",
            model = "model,with,commas",
            connectHeadersMs = 100,
            firstSseMs = 200,
            ttftVisibleMs = 300,
            totalMs = 1000,
            httpStatus = 200,
            retries = 0,
            chunks = 10,
        )

        assertTrue(line.contains("model=model_with_commas"))
    }

    @Test
    fun exportJoinsRecordedEventsWithNewline() {
        val first = LumiPerformance.formatLocal(
            cold = false,
            initMs = 1,
            loadMs = 2,
            prefillMs = 3,
            ttftRawMs = 4,
            ttftVisibleMs = 5,
            totalMs = 6,
            rawPieces = 7,
            visibleChars = 8,
            modelName = "export-test-a",
        )
        val second = LumiPerformance.formatLocal(
            cold = false,
            initMs = 1,
            loadMs = 2,
            prefillMs = 3,
            ttftRawMs = 4,
            ttftVisibleMs = 5,
            totalMs = 6,
            rawPieces = 7,
            visibleChars = 8,
            modelName = "export-test-b",
        )
        LumiPerformance.record(first)
        LumiPerformance.record(second)

        val exported = LumiPerformance.export()
        assertTrue(exported.contains("$first\n$second"))
    }
}
