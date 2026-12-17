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
}
