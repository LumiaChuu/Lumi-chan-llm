package dev.lumia.lumichan.gguf

import java.io.File
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Validates the GGUF header before a model file is allowed into the model library.
 *
 * The previous implementation only compared the 4-byte magic. This parser also
 * checks the format version and that the file actually declares tensors and
 * metadata, which catches truncated files, HTML error pages, and unrelated
 * GGML/GGMF files before the native runtime tries to load them.
 */
object GgufValidator {
    private val MAGIC = byteArrayOf(0x47, 0x47, 0x55, 0x46) // "GGUF"

    fun parseHeader(bytes: ByteArray): GgufHeader {
        if (bytes.size < GgufHeader.HEADER_SIZE) {
            throw InvalidGgufException(
                "Header GGUF tidak lengkap (${bytes.size} dari ${GgufHeader.HEADER_SIZE} byte)."
            )
        }
        for (index in MAGIC.indices) {
            if (bytes[index] != MAGIC[index]) {
                throw InvalidGgufException("File bukan GGUF yang valid (magic header tidak cocok).")
            }
        }

        val buffer = ByteBuffer.wrap(bytes, MAGIC.size, GgufHeader.HEADER_SIZE - MAGIC.size)
            .order(ByteOrder.LITTLE_ENDIAN)
        val version = buffer.int
        val tensorCount = buffer.long
        val kvCount = buffer.long

        if (version !in GgufHeader.MIN_VERSION..GgufHeader.MAX_VERSION) {
            throw InvalidGgufException("Versi GGUF tidak didukung: $version.")
        }
        if (tensorCount <= 0L) {
            throw InvalidGgufException("File GGUF tidak berisi tensor.")
        }
        if (kvCount <= 0L) {
            throw InvalidGgufException("File GGUF tidak memiliki metadata.")
        }

        return GgufHeader(version = version, tensorCount = tensorCount, kvCount = kvCount)
    }

    fun validate(file: File): GgufHeader {
        if (!file.isFile) {
            throw InvalidGgufException("File model tidak ditemukan atau bukan file biasa.")
        }
        if (file.length() < GgufHeader.HEADER_SIZE) {
            throw InvalidGgufException(
                "File terlalu kecil untuk menjadi model GGUF (${file.length()} byte)."
            )
        }
        val headerBytes = ByteArray(GgufHeader.HEADER_SIZE)
        file.inputStream().use { input ->
            readFully(input, headerBytes)
        }
        return parseHeader(headerBytes)
    }

    private fun readFully(input: InputStream, target: ByteArray) {
        var offset = 0
        while (offset < target.size) {
            val read = input.read(target, offset, target.size - offset)
            if (read < 0) break
            offset += read
        }
        if (offset < target.size) {
            throw InvalidGgufException("Header GGUF terpotong.")
        }
    }
}
