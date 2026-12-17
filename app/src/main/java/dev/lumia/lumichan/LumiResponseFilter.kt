package dev.lumia.lumichan

/**
 * Removes explicitly marked reasoning blocks from streamed model output.
 *
 * The parser is deliberately marker-based: it does not guess from ordinary
 * words such as "thinking" or "analysis", which could be legitimate answers.
 * It supports markers split across arbitrary token/chunk boundaries.
 */
internal class LumiResponseFilter {
    private val pending = StringBuilder()
    private var insideReasoning = false

    fun append(chunk: String): String {
        if (chunk.isEmpty()) return ""

        pending.append(chunk)
        val visible = StringBuilder()

        while (pending.isNotEmpty()) {
            if (insideReasoning) {
                val closingIndex = indexOfIgnoreCase(pending, CLOSE_MARKER)
                if (closingIndex >= 0) {
                    pending.delete(0, closingIndex + CLOSE_MARKER.length)
                    insideReasoning = false
                    continue
                }

                // Keep only a possible partial closing marker between chunks.
                val retained = minOf(pending.length, CLOSE_MARKER.length - 1)
                pending.delete(0, pending.length - retained)
                break
            }

            val openingIndex = indexOfIgnoreCase(pending, OPEN_MARKER)
            if (openingIndex >= 0) {
                visible.append(pending, 0, openingIndex)
                pending.delete(0, openingIndex + OPEN_MARKER.length)
                insideReasoning = true
                continue
            }

            // Delay a short suffix so a marker split across chunks is not leaked.
            val safeLength = pending.length - (OPEN_MARKER.length - 1)
            if (safeLength > 0) {
                visible.append(pending, 0, safeLength)
                pending.delete(0, safeLength)
            }
            break
        }

        return visible.toString()
    }

    /**
     * Flushes ordinary buffered text. An unterminated reasoning block is
     * discarded rather than exposed at end-of-generation.
     */
    fun finish(): String {
        if (insideReasoning) {
            pending.clear()
            insideReasoning = false
            return ""
        }

        return pending.toString().also { pending.clear() }
    }

    companion object {
        private const val OPEN_MARKER = "<think>"
        private const val CLOSE_MARKER = "</think>"

        fun sanitizeComplete(text: String): String {
            val filter = LumiResponseFilter()
            return filter.append(text) + filter.finish()
        }

        private fun indexOfIgnoreCase(value: CharSequence, needle: String): Int {
            if (needle.length > value.length) return -1
            for (start in 0..(value.length - needle.length)) {
                var matches = true
                for (offset in needle.indices) {
                    if (!value[start + offset].equals(needle[offset], ignoreCase = true)) {
                        matches = false
                        break
                    }
                }
                if (matches) return start
            }
            return -1
        }
    }
}
