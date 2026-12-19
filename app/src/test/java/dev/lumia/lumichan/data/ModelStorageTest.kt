package dev.lumia.lumichan.data

import org.junit.Assert.assertEquals
import org.junit.Test

class ModelStorageTest {

    @Test
    fun stripGgufSuffixIsCaseInsensitive() {
        assertEquals("qwen", ModelStorage.stripGgufSuffix("qwen.gguf"))
        assertEquals("qwen", ModelStorage.stripGgufSuffix("qwen.GGUF"))
        assertEquals("qwen", ModelStorage.stripGgufSuffix("qwen.GgUf"))
        assertEquals("qwen.bin", ModelStorage.stripGgufSuffix("qwen.bin"))
    }

    @Test
    fun sanitizeModelFileNameNormalizesExtensionAndUnsafeChars() {
        assertEquals("my_model.gguf", ModelStorage.sanitizeModelFileName("dir/my model.GGUF"))
        assertEquals("model.gguf", ModelStorage.sanitizeModelFileName("   "))
        assertEquals("model.gguf", ModelStorage.sanitizeModelFileName(null))
        assertEquals("nested_name.gguf", ModelStorage.sanitizeModelFileName("C:\\tmp\\nested:name.gguf"))
    }
}
