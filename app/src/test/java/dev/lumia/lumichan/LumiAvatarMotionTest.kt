package dev.lumia.lumichan

import dev.lumia.lumichan.avatar.LumiAvatarExpression
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LumiAvatarMotionTest {
    @Test
    fun onlyOpenEyedExpressionsBlink() {
        assertTrue(LumiAvatarMotion.canBlink(LumiAvatarExpression.NEUTRAL))
        assertTrue(LumiAvatarMotion.canBlink(LumiAvatarExpression.THINKING))
        assertFalse(LumiAvatarMotion.canBlink(LumiAvatarExpression.HAPPY))
        assertFalse(LumiAvatarMotion.canBlink(LumiAvatarExpression.SLEEPY))
        assertFalse(LumiAvatarMotion.canBlink(LumiAvatarExpression.LAUGHING))
    }

    @Test
    fun blinkDelayStaysInRangeAndClampsInput() {
        assertEquals(LumiAvatarMotion.MIN_BLINK_DELAY_MILLIS, LumiAvatarMotion.nextBlinkDelayMillis(0f))
        assertEquals(LumiAvatarMotion.MAX_BLINK_DELAY_MILLIS, LumiAvatarMotion.nextBlinkDelayMillis(1f))
        assertEquals(LumiAvatarMotion.MIN_BLINK_DELAY_MILLIS, LumiAvatarMotion.nextBlinkDelayMillis(-5f))
        assertEquals(LumiAvatarMotion.MAX_BLINK_DELAY_MILLIS, LumiAvatarMotion.nextBlinkDelayMillis(9f))
        val mid = LumiAvatarMotion.nextBlinkDelayMillis(0.5f)
        assertTrue(mid > LumiAvatarMotion.MIN_BLINK_DELAY_MILLIS && mid < LumiAvatarMotion.MAX_BLINK_DELAY_MILLIS)
    }

    @Test
    fun scaleAndLiftAreSmallAndOnlyTalkWhenSpeaking() {
        assertEquals(1f, LumiAvatarMotion.scale(0f, 1f, speaking = false), 1e-6f)
        assertEquals(1.025f, LumiAvatarMotion.scale(1f, 1f, speaking = false), 1e-6f)
        assertEquals(1.055f, LumiAvatarMotion.scale(1f, 1f, speaking = true), 1e-6f)
        assertEquals(0f, LumiAvatarMotion.lift(1f, speaking = false), 1e-6f)
        assertEquals(-0.03f, LumiAvatarMotion.lift(1f, speaking = true), 1e-6f)
        assertEquals(1.055f, LumiAvatarMotion.scale(7f, 7f, speaking = true), 1e-6f)
    }
}
