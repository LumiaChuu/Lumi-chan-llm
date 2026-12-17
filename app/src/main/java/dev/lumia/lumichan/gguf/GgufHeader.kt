package dev.lumia.lumichan.gguf

import java.io.IOException

/**
 * Parsed fixed-size header of a GGUF model file.
 *
 * Layout (little-endian):
 * - 4 bytes  magic "GGUF"
 * - 4 bytes  uint32 version (1..3)
 * - 8 bytes  uint64 tensor count
 * - 8 bytes  uint64 metadata key/value count
 */
data class GgufHeader(
    val version: Int,
    val tensorCount: Long,
    val kvCount: Long,
) {
    companion object {
        const val HEADER_SIZE = 24
        const val MIN_VERSION = 1
        const val MAX_VERSION = 3
    }
}

class InvalidGgufException(message: String) : IOException(message)
