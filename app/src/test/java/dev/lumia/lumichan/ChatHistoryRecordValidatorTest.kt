package dev.lumia.lumichan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ChatHistoryRecordValidatorTest {

    @Test
    fun acceptsACompletePersistedMessage() {
        assertEquals(
            ValidChatHistoryRecord(id = "message-1", text = "Halo", fromUser = true),
            ChatHistoryRecordValidator.validate("message-1", "Halo", true),
        )
    }

    @Test
    fun rejectsMissingOrNonStringIdentifiers() {
        assertNull(ChatHistoryRecordValidator.validate(null, "Halo", true))
        assertNull(ChatHistoryRecordValidator.validate(42, "Halo", true))
    }

    @Test
    fun rejectsBlankOrNonStringMessageText() {
        assertNull(ChatHistoryRecordValidator.validate("message-1", "  ", true))
        assertNull(ChatHistoryRecordValidator.validate("message-1", 12, true))
    }

    @Test
    fun rejectsMissingOrNonBooleanSenderFlag() {
        assertNull(ChatHistoryRecordValidator.validate("message-1", "Halo", null))
        assertNull(ChatHistoryRecordValidator.validate("message-1", "Halo", "true"))
    }
}
