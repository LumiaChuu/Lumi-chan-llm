package dev.lumia.lumichan

import java.net.URI
import java.util.Locale

/**
 * Validates user-requested web URLs before handing them to an Android VIEW
 * intent. Only absolute HTTP(S) URLs with a non-empty host are accepted;
 * credentials, whitespace, control characters, and other schemes are rejected.
 */
internal object LumiUrlPolicy {
    private const val MAX_URL_LENGTH = 2_048

    fun safeWebUrl(raw: String): String? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || trimmed.length > MAX_URL_LENGTH) return null
        if (trimmed.any { it.isWhitespace() || it.isISOControl() }) return null
        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return null
        if (!uri.isAbsolute) return null
        val scheme = uri.scheme?.lowercase(Locale.ROOT)
        if (scheme != "https" && scheme != "http") return null
        if (uri.rawUserInfo != null) return null
        val host = uri.host
        if (host.isNullOrBlank()) return null
        return trimmed
    }
}
