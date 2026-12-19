package dev.lumia.lumichan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LumiContextBuilderBoundsTest {

    @Test
    fun conversationContextBuilderRespectsMessageLimit() {
        val history = (1..10).map { index ->
            ChatMessage(index.toString(), "Pesan ke-$index", fromUser = index % 2 == 1)
        }
        val result = LumiConversationContextBuilder.buildUserPrompt(history, "Terbaru")
        // Should only include last 6 messages (indices 5-10)
        assertFalse(Regex("(?m)^Pengguna: Pesan ke-1$").containsMatchIn(result))
        assertFalse(Regex("(?m)^Lumi: Pesan ke-2$").containsMatchIn(result))
        assertFalse(Regex("(?m)^Pengguna: Pesan ke-3$").containsMatchIn(result))
        assertFalse(Regex("(?m)^Lumi: Pesan ke-4$").containsMatchIn(result))
        assertTrue(result.contains("Pesan ke-5"))
        assertTrue(result.contains("Pesan ke-10"))
    }

    @Test
    fun conversationContextBuilderRespectsCharLimit() {
        val longMsg = "A".repeat(1000)
        val history = listOf(
            ChatMessage("1", longMsg, fromUser = true),
            ChatMessage("2", longMsg, fromUser = false),
            ChatMessage("3", "Pesan terbaru", fromUser = true),
        )
        val result = LumiConversationContextBuilder.buildUserPrompt(history, "Terbaru")
        // Total should not exceed MAX_HISTORY_CHARS (2400) plus overhead
        assertTrue(result.length < 3000) // generous bound
    }

    @Test
    fun conversationContextBuilderSanitizesAngleBrackets() {
        val history = listOf(
            ChatMessage("1", "Catatan <script>alert(1)</script>", fromUser = true),
        )
        val result = LumiConversationContextBuilder.buildUserPrompt(history, "Hai")
        assertTrue(result.contains("‹script›"))
        assertFalse(result.contains("<script>"))
    }

    @Test
    fun contextBuilderMemoryBlockBounded() {
        val memories = (1..10).map { i ->
            LumiMemory(
                id = "mem-$i",
                category = "Preferensi",
                content = "Detail memori ke-$i yang agak panjang agar melebihi batas".repeat(10),
                updatedAt = System.currentTimeMillis(),
            )
        }
        val result = LumiContextBuilder.buildUserPrompt("Tanya", memories)
        // Memory block should be truncated to MAX_MEMORY_CHARS (1000)
        val memorySection = result.substringAfter("<user_memory>").substringBefore("</user_memory>")
        assertTrue(memorySection.length <= 1000)
        // Should only include first 4 items (MAX_MEMORY_ITEMS)
        val lines = memorySection.lines().filter { it.startsWith("- [") }.toList()
        assertEquals(4, lines.size)
    }
}
