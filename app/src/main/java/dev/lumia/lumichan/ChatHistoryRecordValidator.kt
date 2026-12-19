package dev.lumia.lumichan

internal data class ValidChatHistoryRecord(
    val id: String,
    val text: String,
    val fromUser: Boolean,
)

internal object ChatHistoryRecordValidator {
    fun validate(
        id: Any?,
        text: Any?,
        fromUser: Any?,
    ): ValidChatHistoryRecord? {
        val validId = id as? String ?: return null
        val validText = text as? String ?: return null
        val validSender = fromUser as? Boolean ?: return null
        if (validId.isBlank() || validText.isBlank()) return null

        return ValidChatHistoryRecord(
            id = validId,
            text = validText,
            fromUser = validSender,
        )
    }
}
