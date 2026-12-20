package dev.lumia.lumichan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LumiPersistencePolicyTest {

    @Test
    fun persistenceHealthAllowsMutationsOnlyWhenStoreLoaded() {
        assertTrue(PersistenceHealthPolicy.memoryMutationAllowed(true))
        assertFalse(PersistenceHealthPolicy.memoryMutationAllowed(false))
        assertTrue(PersistenceHealthPolicy.relationshipMutationAllowed(true))
        assertFalse(PersistenceHealthPolicy.relationshipMutationAllowed(false))
        assertTrue(PersistenceHealthPolicy.personalityMutationAllowed(true))
        assertFalse(PersistenceHealthPolicy.personalityMutationAllowed(false))
        assertTrue(PersistenceHealthPolicy.behaviorStateMutationAllowed(true))
        assertFalse(PersistenceHealthPolicy.behaviorStateMutationAllowed(false))
        assertTrue(PersistenceHealthPolicy.preferenceWriteAllowed(true))
        assertFalse(PersistenceHealthPolicy.preferenceWriteAllowed(false))
        assertTrue(PersistenceHealthPolicy.promptMigrationAllowed(true))
        assertFalse(PersistenceHealthPolicy.promptMigrationAllowed(false))
    }

    @Test
    fun persistenceWarningIsAbsentWithoutFailures() {
        assertNull(PersistenceHealthPolicy.warning(emptyList()))
        assertNull(PersistenceHealthPolicy.warning(listOf("", "   ")))
    }

    @Test
    fun persistenceWarningNamesFailedStoresOnceAndKeepsOriginals() {
        val warning = PersistenceHealthPolicy.warning(
            listOf("memori", "profil hubungan", "memori", " "),
        )
        assertEquals(
            "Data lokal berikut tidak dapat dibaca dan file aslinya dipertahankan agar tidak " +
                "tertimpa: memori, profil hubungan.",
            warning,
        )
    }

    @Test
    fun futureReminderIsScheduledAndPastOrDueReminderIsNotified() {
        assertEquals(
            ReminderRescheduleAction.SCHEDULE,
            ReminderReschedulePolicy.actionFor(triggerAtMillis = 2_000L, nowMillis = 1_000L),
        )
        assertEquals(
            ReminderRescheduleAction.NOTIFY,
            ReminderReschedulePolicy.actionFor(triggerAtMillis = 1_000L, nowMillis = 1_000L),
        )
        assertEquals(
            ReminderRescheduleAction.NOTIFY,
            ReminderReschedulePolicy.actionFor(triggerAtMillis = 500L, nowMillis = 1_000L),
        )
    }

    @Test
    fun reminderIsRemovedOnlyAfterNotificationIsPosted() {
        assertTrue(ReminderReschedulePolicy.shouldRemoveAfterNotification(notificationPosted = true))
        assertFalse(ReminderReschedulePolicy.shouldRemoveAfterNotification(notificationPosted = false))
    }

    @Test
    fun cloudToLocalModelSwitchPreservesConversation() {
        assertTrue(ChatSessionPolicy.preserveConversationOnModelSwitch(useCloudApi = true))
        assertFalse(ChatSessionPolicy.preserveConversationOnModelSwitch(useCloudApi = false))
    }

    @Test
    fun visibleTranscriptResetsOnlyAfterHistoryClearSucceeded() {
        assertTrue(ChatSessionPolicy.canResetVisibleTranscript(historyCleared = true))
        assertFalse(ChatSessionPolicy.canResetVisibleTranscript(historyCleared = false))
    }

    @Test
    fun blankAssistantPlaceholderIsRemovedButPartialReplyIsKept() {
        assertTrue(
            ChatSessionPolicy.shouldRemoveAssistantPlaceholder(
                messageId = "assistant-1",
                assistantId = "assistant-1",
                text = "",
            ),
        )
        assertTrue(
            ChatSessionPolicy.shouldRemoveAssistantPlaceholder(
                messageId = "assistant-1",
                assistantId = "assistant-1",
                text = "   ",
            ),
        )
        assertFalse(
            ChatSessionPolicy.shouldRemoveAssistantPlaceholder(
                messageId = "assistant-1",
                assistantId = "assistant-1",
                text = "Halo",
            ),
        )
        assertFalse(
            ChatSessionPolicy.shouldRemoveAssistantPlaceholder(
                messageId = "user-1",
                assistantId = "assistant-1",
                text = "",
            ),
        )
    }

    @Test
    fun retainedTranscriptNeedsRehydrationOnlyWhenUserMessagesExist() {
        assertTrue(
            ChatSessionPolicy.shouldRestoreHistoryOnNextPrompt(
                historyPreserved = true,
                hasUserMessages = true,
            ),
        )
        assertFalse(
            ChatSessionPolicy.shouldRestoreHistoryOnNextPrompt(
                historyPreserved = true,
                hasUserMessages = false,
            ),
        )
        assertFalse(
            ChatSessionPolicy.shouldRestoreHistoryOnNextPrompt(
                historyPreserved = false,
                hasUserMessages = true,
            ),
        )
    }

    @Test
    fun firstModelLoadIsColdOnlyWhenRuntimeWasNotLoaded() {
        assertTrue(ChatSessionPolicy.isColdModelLoad(runtimeLoaded = false))
        assertFalse(ChatSessionPolicy.isColdModelLoad(runtimeLoaded = true))
    }
}
