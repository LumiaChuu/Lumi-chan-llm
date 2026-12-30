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

    @Test
    fun offsetsAreSmallAndExpressionSpecific() {
        val phases = (0..20).map { it / 20f }
        LumiAvatarExpression.values().forEach { e ->
            phases.forEach { a ->
                phases.forEach { w ->
                    val o = LumiAvatarMotion.offset(e, a, w, speaking = true)
                    assertTrue("$e dx", kotlin.math.abs(o.dx) <= 0.03f)
                    assertTrue("$e dy", o.dy in -0.06f..0.03f)
                    assertTrue("$e rot", kotlin.math.abs(o.rotation) <= 8f)
                }
            }
        }
        // Laughing hops upward, sadness droops, angry shakes sideways, neutral never moves vertically.
        assertTrue(LumiAvatarMotion.offset(LumiAvatarExpression.LAUGHING, 0.25f, 0f).dy < -0.04f)
        assertEquals(0.02f, LumiAvatarMotion.offset(LumiAvatarExpression.SAD, 0f, 0f).dy, 1e-6f)
        assertTrue(kotlin.math.abs(LumiAvatarMotion.offset(LumiAvatarExpression.ANGRY, 1f / 16f, 0f).dx) > 0.01f)
        assertEquals(0f, LumiAvatarMotion.offset(LumiAvatarExpression.NEUTRAL, 0.3f, 0.3f).dy, 1e-6f)
    }

    @Test
    fun offsetClampsPhasesAndPopStartsAboveOne() {
        assertEquals(
            LumiAvatarMotion.offset(LumiAvatarExpression.NEUTRAL, 1f, 1f),
            LumiAvatarMotion.offset(LumiAvatarExpression.NEUTRAL, 9f, 9f),
        )
        LumiAvatarExpression.values().forEach { assertTrue(LumiAvatarMotion.popStartScale(it) > 1f) }
        assertTrue(LumiAvatarMotion.popStartScale(LumiAvatarExpression.SURPRISED) > LumiAvatarMotion.popStartScale(LumiAvatarExpression.NEUTRAL))
    }
}
