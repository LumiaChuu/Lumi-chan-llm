package dev.lumia.lumichan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class LumiDiagnosticsTest {

    @Test
    fun sanitizeCollapsesNewlines() {
        val result = LumiDiagnostics.sanitize("first line\nsecond line\r\nthird")
        assertFalse(result.contains('\n'))
        assertFalse(result.contains('\r'))
        assertEquals("first line second line  third", result)
    }

    @Test
    fun sanitizeTrimsAndLimitsLength() {
        val result = LumiDiagnostics.sanitize("   " + "x".repeat(400) + "   ", maxLength = 50)
        assertEquals(50, result.length)
        assertEquals("x".repeat(50), result)
    }

    @Test
    fun sanitizeHandlesEmptyValues() {
        assertEquals("", LumiDiagnostics.sanitize(""))
        assertEquals("", LumiDiagnostics.sanitize("   "))
    }

    @Test
    fun filterPerformanceEntriesKeepsOnlyPerfBlocks() {
        val raw = """
            ----- 2026-01-10T10:00:00Z -----
            event=Model loaded
            model=qwen.gguf

            ----- 2026-01-10T10:00:05Z -----
            event=perf_local,cold=true,init_ms=10

            ----- 2026-01-10T10:00:09Z -----
            event=perf_cloud,provider=OpenAI,http=200

            ----- 2026-01-10T10:00:12Z -----
            event=Inference failed
        """.trimIndent()

        val filtered = LumiDiagnostics.filterPerformanceEntries(raw)
        assertFalse(filtered.contains("Model loaded"))
        assertFalse(filtered.contains("Inference failed"))
        assertEquals(
            "----- 2026-01-10T10:00:05Z -----\nevent=perf_local,cold=true,init_ms=10\n\n----- 2026-01-10T10:00:09Z -----\nevent=perf_cloud,provider=OpenAI,http=200\n",
            filtered,
        )
        assertEquals("", LumiDiagnostics.filterPerformanceEntries("event=Model loaded\n\nevent=Other"))
    }
}
