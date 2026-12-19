package dev.lumia.lumichan

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatHistoryRecoveryPolicyTest {

    @Test
    fun permitsPersistenceWhenHistoryIsHealthy() {
        assertTrue(ChatHistoryRecoveryPolicy.canPersist(recoveryRequired = false))
    }

    @Test
    fun blocksAutosaveWhenHistoryNeedsRecovery() {
        assertFalse(ChatHistoryRecoveryPolicy.canPersist(recoveryRequired = true))
    }

    @Test
    fun blocksImplicitClearWhenHistoryNeedsRecovery() {
        assertFalse(
            ChatHistoryRecoveryPolicy.canPersist(
                recoveryRequired = true,
                explicitUserReset = false,
            ),
        )
    }

    @Test
    fun permitsReplacementOnlyAfterExplicitUserReset() {
        assertTrue(
            ChatHistoryRecoveryPolicy.canPersist(
                recoveryRequired = true,
                explicitUserReset = true,
            ),
        )
    }
}
