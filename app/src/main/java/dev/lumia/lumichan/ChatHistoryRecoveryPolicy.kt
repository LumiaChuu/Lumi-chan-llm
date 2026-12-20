package dev.lumia.lumichan

/**
 * Centralizes the rule that unreadable persisted history must never be
 * overwritten by an implicit save or lifecycle clear.
 */
internal object ChatHistoryRecoveryPolicy {
    fun canPersist(
        recoveryRequired: Boolean,
        explicitUserReset: Boolean = false,
    ): Boolean = !recoveryRequired || explicitUserReset
}
