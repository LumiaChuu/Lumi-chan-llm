package dev.lumia.lumichan

/**
 * Removes explicitly marked reasoning blocks from streamed model output.
 *
 * Only explicit structural markers and a leading "Thinking Process:" heading
 * are recognized. Ordinary words such as "thinking" and "analysis" remain
 * untouched. Markers may be split across arbitrary streaming chunks.
 */
internal class LumiResponseFilter {
    private val pending = StringBuilder()
    private var insideReasoning = false
    private var closingMarker = CLOSE_MARKER
    private var atResponseStart = true

    fun append(chunk: String): String {
        if (chunk.isEmpty()) return ""

        pending.append(chunk)
        val visible = StringBuilder()

        while (pending.isNotEmpty()) {
            if (insideReasoning) {
                val closingIndex = indexOfIgnoreCase(pending, closingMarker)
                if (closingIndex >= 0) {
                    pending.delete(0, closingIndex + closingMarker.length)
                    insideReasoning = false
                    closingMarker = CLOSE_MARKER
                    continue
                }

                // Retain a possible partial closing marker across chunks.
                val retained = minOf(pending.length, closingMarker.length - 1)
                pending.delete(0, pending.length - retained)
                break
            }

            val openingIndex = indexOfIgnoreCase(pending, OPEN_MARKER)
            if (openingIndex >= 0) {
                visible.append(pending, 0, openingIndex)
                pending.delete(0, openingIndex + OPEN_MARKER.length)
                insideReasoning = true
                closingMarker = CLOSE_MARKER
                atResponseStart = false
                continue
            }

            if (atResponseStart) {
                val headerStart = firstNonWhitespaceIndex(pending)
                if (headerStart >= 0) {
                    val available = pending.length - headerStart
                    if (available < THINKING_HEADER.length &&
                        prefixMatches(pending, headerStart, THINKING_HEADER, available)
                    ) {
                        // The stream may still be completing a leading reasoning heading.
                        break
                    }
                    if (startsWithIgnoreCase(pending, headerStart, THINKING_HEADER)) {
                        pending.delete(0, headerStart + THINKING_HEADER.length)
                        insideReasoning = true
                        closingMarker = FINAL_ANSWER_MARKER
                        atResponseStart = false
                        continue
                    }
                    atResponseStart = false
                }
            }

            // Hold only enough suffix to detect a marker split across chunks.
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
            closingMarker = CLOSE_MARKER
            return ""
        }

        return pending.toString().also { pending.clear() }
    }

    companion object {
        private const val OPEN_MARKER = "<think>"
        private const val CLOSE_MARKER = "</think>"
        private const val THINKING_HEADER = "Thinking Process:"
        private const val FINAL_ANSWER_MARKER = "Final Answer:"

        fun sanitizeComplete(text: String): String {
            val filter = LumiResponseFilter()
            return filter.append(text) + filter.finish()
        }

        private fun firstNonWhitespaceIndex(value: CharSequence): Int {
            for (index in value.indices) {
                if (!value[index].isWhitespace()) return index
            }
            return -1
        }

        private fun prefixMatches(
            value: CharSequence,
            start: Int,
            expected: String,
            length: Int,
        ): Boolean {
            for (offset in 0 until length) {
                if (!value[start + offset].equals(expected[offset], ignoreCase = true)) return false
            }
            return true
        }

        private fun startsWithIgnoreCase(value: CharSequence, start: Int, expected: String): Boolean {
            if (value.length - start < expected.length) return false
            for (offset in expected.indices) {
                if (!value[start + offset].equals(expected[offset], ignoreCase = true)) return false
            }
            return true
        }

        private fun indexOfIgnoreCase(value: CharSequence, needle: String): Int {
            if (needle.length > value.length) return -1
            for (start in 0..(value.length - needle.length)) {
                if (startsWithIgnoreCase(value, start, needle)) return start
            }
            return -1
        }
    }
}
