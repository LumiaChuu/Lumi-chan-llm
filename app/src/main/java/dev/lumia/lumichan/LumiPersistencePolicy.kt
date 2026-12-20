package dev.lumia.lumichan

/**
 * Pure policy for fail-closed personal-data handling when an app-private store
 * cannot be read during startup. Read failures are never treated as "empty":
 * the original file is kept untouched and the affected mutation path is paused.
 */
internal object PersistenceHealthPolicy {
    fun memoryMutationAllowed(memoryStorageHealthy: Boolean): Boolean = memoryStorageHealthy

    fun relationshipMutationAllowed(relationshipStorageHealthy: Boolean): Boolean =
        relationshipStorageHealthy

    fun personalityMutationAllowed(preferencesHealthy: Boolean): Boolean = preferencesHealthy

    fun behaviorStateMutationAllowed(stateHealthy: Boolean): Boolean = stateHealthy

    fun promptMigrationAllowed(preferencesLoaded: Boolean): Boolean = preferencesLoaded

    fun preferenceWriteAllowed(preferencesLoaded: Boolean): Boolean = preferencesLoaded

    fun warning(failedStores: List<String>): String? {
        val names = failedStores
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
        if (names.isEmpty()) return null
        return "Data lokal berikut tidak dapat dibaca dan file aslinya dipertahankan agar tidak " +
            "tertimpa: ${names.joinToString(", ")}."
    }
}

internal enum class ReminderRescheduleAction {
    SCHEDULE,
    NOTIFY,
}

/**
 * Pure scheduling policy shared by startup and boot/time-change rescheduling.
 * Overdue reminders are never discarded merely because they are old; they stay
 * persisted until a notification post succeeds.
 */
internal object ReminderReschedulePolicy {
    fun actionFor(triggerAtMillis: Long, nowMillis: Long): ReminderRescheduleAction =
        if (triggerAtMillis > nowMillis) ReminderRescheduleAction.SCHEDULE
        else ReminderRescheduleAction.NOTIFY

    fun shouldRemoveAfterNotification(notificationPosted: Boolean): Boolean = notificationPosted
}

/**
 * Pure conversation-transition rules shared by new-chat, model-switch, and
 * generation-cancellation paths so UI state never diverges from persisted
 * chat history.
 */
internal object ChatSessionPolicy {
    /** Returning from cloud mode to local inference keeps the visible transcript. */
    fun preserveConversationOnModelSwitch(useCloudApi: Boolean): Boolean = useCloudApi

    /** Only show the fresh greeting after the old transcript was actually cleared. */
    fun canResetVisibleTranscript(historyCleared: Boolean): Boolean = historyCleared

    /** An assistant placeholder left blank by stop/error must not stay in the UI. */
    fun shouldRemoveAssistantPlaceholder(
        messageId: String,
        assistantId: String,
        text: String,
    ): Boolean = messageId == assistantId && text.isBlank()

    /** If the old transcript is retained, a freshly loaded local runtime must rehydrate it. */
    fun shouldRestoreHistoryOnNextPrompt(
        historyPreserved: Boolean,
        hasUserMessages: Boolean,
    ): Boolean = historyPreserved && hasUserMessages

    /** A fresh model load is cold for metrics only when the previous runtime was not loaded. */
    fun isColdModelLoad(runtimeLoaded: Boolean): Boolean = !runtimeLoaded
}
