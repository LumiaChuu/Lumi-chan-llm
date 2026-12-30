package dev.lumia.lumichan.avatar

import dev.lumia.lumichan.LumiEmotion
import dev.lumia.lumichan.LumiMoodState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class LumiAvatarExpressionTest {
    @Test
    fun mapsEveryExistingMoodExplicitly() {
        val expected = mapOf(
            LumiEmotion.CALM to LumiAvatarExpression.NEUTRAL,
            LumiEmotion.HAPPY to LumiAvatarExpression.HAPPY,
            LumiEmotion.EXCITED to LumiAvatarExpression.EXCITED,
            LumiEmotion.PLAYFUL to LumiAvatarExpression.WINK,
            LumiEmotion.SHY to LumiAvatarExpression.SHY,
            LumiEmotion.AFFECTIONATE to LumiAvatarExpression.SHY,
            LumiEmotion.CARING to LumiAvatarExpression.NEUTRAL,
            LumiEmotion.SAD to LumiAvatarExpression.SAD,
            LumiEmotion.WORRIED to LumiAvatarExpression.THINKING,
            LumiEmotion.PROUD to LumiAvatarExpression.HAPPY,
            LumiEmotion.POUT to LumiAvatarExpression.POUTY,
        )

        val actual = LumiEmotion.entries.associateWith { emotion ->
            LumiAvatarExpressionMapper.fromMood(LumiMoodState(emotion = emotion)).expression
        }

        assertEquals(expected, actual)
    }

    @Test
    fun preservesMoodIntensityAndDoesNotExposePrivateReason() {
        val result = LumiAvatarExpressionMapper.fromMood(
            LumiMoodState(
                emotion = LumiEmotion.HAPPY,
                intensity = 84,
                reason = "private prompt context must not be forwarded",
            ),
        )

        assertEquals(LumiAvatarExpression.HAPPY, result.expression)
        assertEquals(84, result.intensity)
    }

    @Test
    fun semanticStateDefaultsToNeutral() {
        assertEquals(
            LumiAvatarSemanticState(
                expression = LumiAvatarExpression.NEUTRAL,
                intensity = 35,
            ),
            LumiAvatarSemanticState(),
        )
    }

    @Test
    fun semanticStateRejectsIntensityOutsideSupportedRange() {
        assertThrows(IllegalArgumentException::class.java) {
            LumiAvatarSemanticState(intensity = -1)
        }
        assertThrows(IllegalArgumentException::class.java) {
            LumiAvatarSemanticState(intensity = 101)
        }
    }

    @Test
    fun strongPlayfulMoodLaughsAndStrongSadnessCries() {
        fun expressionFor(emotion: LumiEmotion, intensity: Int) =
            LumiAvatarExpressionMapper.fromMood(LumiMoodState(emotion = emotion, intensity = intensity)).expression

        assertEquals(LumiAvatarExpression.WINK, expressionFor(LumiEmotion.PLAYFUL, 69))
        assertEquals(LumiAvatarExpression.LAUGHING, expressionFor(LumiEmotion.PLAYFUL, 70))
        assertEquals(LumiAvatarExpression.SAD, expressionFor(LumiEmotion.SAD, 79))
        assertEquals(LumiAvatarExpression.CRYING, expressionFor(LumiEmotion.SAD, 80))
        assertEquals(LumiAvatarExpression.CRYING, expressionFor(LumiEmotion.SAD, 100))
    }

    @Test
    fun futureOnlyExpressionsAreNotGuessedFromCurrentMood() {
        val mappedExpressions = LumiEmotion.entries
            .map { LumiAvatarExpressionMapper.fromMood(LumiMoodState(emotion = it)).expression }
            .toSet()

        assertEquals(false, LumiAvatarExpression.SURPRISED in mappedExpressions)
        assertEquals(false, LumiAvatarExpression.CONFUSED in mappedExpressions)
        assertEquals(false, LumiAvatarExpression.SLEEPY in mappedExpressions)
    }
}
