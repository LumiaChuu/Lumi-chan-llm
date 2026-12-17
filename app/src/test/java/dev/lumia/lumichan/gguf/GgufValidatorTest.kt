package dev.lumia.lumichan.gguf

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

class GgufValidatorTest {

    private fun headerBytes(
        magic: String = "GGUF",
        version: Int = 3,
        tensors: Long = 291L,
        kvPairs: Long = 27L,
    ): ByteArray {
        val buffer = ByteBuffer.allocate(GgufHeader.HEADER_SIZE).order(ByteOrder.LITTLE_ENDIAN)
        buffer.put(magic.toByteArray(Charsets.US_ASCII))
        buffer.putInt(version)
        buffer.putLong(tensors)
        buffer.putLong(kvPairs)
        return buffer.array()
    }

    @Test
    fun parsesValidHeader() {
        val header = GgufValidator.parseHeader(headerBytes())
        assertEquals(3, header.version)
        assertEquals(291L, header.tensorCount)
        assertEquals(27L, header.kvCount)
    }

    @Test
    fun acceptsLegacyVersions() {
        assertEquals(1, GgufValidator.parseHeader(headerBytes(version = 1)).version)
        assertEquals(2, GgufValidator.parseHeader(headerBytes(version = 2)).version)
    }

    @Test
    fun rejectsWrongMagic() {
        assertThrows(InvalidGgufException::class.java) {
            GgufValidator.parseHeader(headerBytes(magic = "GGML"))
        }
    }

    @Test
    fun rejectsTruncatedHeader() {
        assertThrows(InvalidGgufException::class.java) {
            GgufValidator.parseHeader(ByteArray(10))
        }
    }

    @Test
    fun rejectsUnsupportedVersion() {
        assertThrows(InvalidGgufException::class.java) {
            GgufValidator.parseHeader(headerBytes(version = 0))
        }
        assertThrows(InvalidGgufException::class.java) {
            GgufValidator.parseHeader(headerBytes(version = 4))
        }
    }

    @Test
    fun rejectsZeroTensors() {
        assertThrows(InvalidGgufException::class.java) {
            GgufValidator.parseHeader(headerBytes(tensors = 0L))
        }
    }

    @Test
    fun rejectsZeroMetadata() {
        assertThrows(InvalidGgufException::class.java) {
            GgufValidator.parseHeader(headerBytes(kvPairs = 0L))
        }
    }

    @Test
    fun validateReadsARealFile() {
        val file = File.createTempFile("valid-model", ".gguf")
        try {
            file.writeBytes(headerBytes() + ByteArray(64))
            val header = GgufValidator.validate(file)
            assertEquals(3, header.version)
            assertEquals(291L, header.tensorCount)
        } finally {
            file.delete()
        }
    }

    @Test
    fun validateRejectsShortFile() {
        val file = File.createTempFile("short-model", ".gguf")
        try {
            file.writeBytes("GGUF".toByteArray())
            assertThrows(InvalidGgufException::class.java) {
                GgufValidator.validate(file)
            }
        } finally {
            file.delete()
        }
    }

    @Test
    fun validateRejectsMissingFile() {
        val file = File("definitely-not-a-real-model-file.gguf")
        assertThrows(InvalidGgufException::class.java) {
            GgufValidator.validate(file)
        }
    }
}
