package dev.lumia.lumichan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LumiUrlPolicyTest {

    @Test
    fun acceptsValidHttpAndHttpsUrls() {
        assertEquals("https://example.com/path?q=1#top", LumiUrlPolicy.safeWebUrl(" https://example.com/path?q=1#top "))
        assertEquals("HTTP://EXAMPLE.COM", LumiUrlPolicy.safeWebUrl("HTTP://EXAMPLE.COM"))
        assertEquals("http://localhost:8080/x", LumiUrlPolicy.safeWebUrl("http://localhost:8080/x"))
        assertEquals("https://[::1]/", LumiUrlPolicy.safeWebUrl("https://[::1]/"))
    }

    @Test
    fun rejectsNonWebOrRelativeSchemes() {
        assertNull(LumiUrlPolicy.safeWebUrl(""))
        assertNull(LumiUrlPolicy.safeWebUrl("   "))
        assertNull(LumiUrlPolicy.safeWebUrl("/relative/path"))
        assertNull(LumiUrlPolicy.safeWebUrl("example.com"))
        assertNull(LumiUrlPolicy.safeWebUrl("javascript:alert(1)"))
        assertNull(LumiUrlPolicy.safeWebUrl("file:///data/data/x"))
        assertNull(LumiUrlPolicy.safeWebUrl("data:text/html,hi"))
        assertNull(LumiUrlPolicy.safeWebUrl("ftp://example.com/file"))
        assertNull(LumiUrlPolicy.safeWebUrl("intent://example.com/#Intent;scheme=https;end"))
    }

    @Test
    fun rejectsUrlsWithMissingHostOrCredentials() {
        assertNull(LumiUrlPolicy.safeWebUrl("https://"))
        assertNull(LumiUrlPolicy.safeWebUrl("https:///path"))
        assertNull(LumiUrlPolicy.safeWebUrl("https://user:pass@example.com/"))
        assertNull(LumiUrlPolicy.safeWebUrl("https://user@example.com/"))
    }

    @Test
    fun rejectsEmbeddedWhitespaceControlCharsAndOverlongInput() {
        assertNull(LumiUrlPolicy.safeWebUrl("https://example.com/a b"))
        assertNull(LumiUrlPolicy.safeWebUrl("https://example.com/a\nb"))
        assertNull(LumiUrlPolicy.safeWebUrl("https://example.com/\u0000"))
        assertNull(LumiUrlPolicy.safeWebUrl("https://example.com/" + "a".repeat(2_100)))
    }

    @Test
    fun rejectsMalformedPortOrHostSyntax() {
        assertNull(LumiUrlPolicy.safeWebUrl("https://example.com:bad/"))
        assertNull(LumiUrlPolicy.safeWebUrl("https://exa mple.com/"))
        assertNull(LumiUrlPolicy.safeWebUrl("https://[::1/"))
    }
}
