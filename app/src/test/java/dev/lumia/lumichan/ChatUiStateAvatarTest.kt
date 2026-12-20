package dev.lumia.lumichan

import dev.lumia.lumichan.avatar.LumiAvatarExpression
import org.junit.Assert.assertEquals
import org.junit.Test

class ChatUiStateAvatarTest {
    @Test
    fun avatarStateDefaultsToNeutral() {
        val state = ChatUiState()

        assertEquals(LumiAvatarExpression.NEUTRAL, state.avatarState.expression)
    }

    @Test
    fun avatarStateTracksMoodUpdatesWithoutSeparatePersistence() {
        val initial = ChatUiState()
        val updated = initial.copy(
            mood = LumiMoodState(
                emotion = LumiEmotion.EXCITED,
                intensity = 82,
                reason = "private context must stay outside avatar state",
            ),
        )

        assertEquals(LumiAvatarExpression.NEUTRAL, initial.avatarState.expression)
        assertEquals(LumiAvatarExpression.EXCITED, updated.avatarState.expression)
        assertEquals(82, updated.avatarState.intensity)
    }

    @Test
    fun avatarExpressionHasLocalizedDisplayLabel() {
        assertEquals("Tertawa", LumiAvatarExpression.LAUGHING.label)
        assertEquals("Terkejut", LumiAvatarExpression.SURPRISED.label)
    }
}
