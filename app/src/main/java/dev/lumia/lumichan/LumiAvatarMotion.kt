package dev.lumia.lumichan

import dev.lumia.lumichan.avatar.LumiAvatarExpression

/** Pure timing/eligibility rules for the avatar's idle animation (kept out of Compose so they are testable). */
internal object LumiAvatarMotion {
    const val BLINK_MILLIS = 120L
    const val MIN_BLINK_DELAY_MILLIS = 2_500L
    const val MAX_BLINK_DELAY_MILLIS = 6_000L

    /** Expressions whose eyes are open, where a quick eyes-closed frame reads as a blink. */
    fun canBlink(expression: LumiAvatarExpression): Boolean = when (expression) {
        LumiAvatarExpression.NEUTRAL,
        LumiAvatarExpression.THINKING,
        LumiAvatarExpression.CONFUSED,
        LumiAvatarExpression.SHY,
        LumiAvatarExpression.ANGRY,
        LumiAvatarExpression.POUTY,
        -> true
        LumiAvatarExpression.HAPPY,
        LumiAvatarExpression.EXCITED,
        LumiAvatarExpression.LAUGHING,
        LumiAvatarExpression.SAD,
        LumiAvatarExpression.SURPRISED,
        LumiAvatarExpression.SLEEPY,
        LumiAvatarExpression.WINK,
        LumiAvatarExpression.CRYING,
        -> false
    }

    /** Maps a random value in [0, 1) to a delay between blinks. Out-of-range input is clamped. */
    fun nextBlinkDelayMillis(random01: Float): Long {
        val t = random01.coerceIn(0f, 1f)
        return MIN_BLINK_DELAY_MILLIS + ((MAX_BLINK_DELAY_MILLIS - MIN_BLINK_DELAY_MILLIS) * t).toLong()
    }

    /** Scale of the idle "breathing" (breath in 0..1) plus a quicker pulse while Lumi is replying (talk in 0..1). */
    fun scale(breath: Float, talk: Float, speaking: Boolean): Float =
        1f + 0.025f * breath.coerceIn(0f, 1f) + if (speaking) 0.03f * talk.coerceIn(0f, 1f) else 0f

    /** Upward lift as a fraction of the avatar size while speaking. */
    fun lift(talk: Float, speaking: Boolean): Float = if (speaking) -0.03f * talk.coerceIn(0f, 1f) else 0f

    /** Offset as fractions of the avatar size (dx, dy) plus rotation in degrees. */
    data class Offset(val dx: Float, val dy: Float, val rotation: Float)

    const val ACTION_PERIOD_MILLIS = 1_000
    const val SWAY_PERIOD_MILLIS = 5_000

    /**
     * Gentle idle sway for every face plus a per-expression gesture. [action] and [sway] are looping phases in 0..1
     * (one cycle of [ACTION_PERIOD_MILLIS] / [SWAY_PERIOD_MILLIS]); [speaking] adds a small head bob.
     */
    fun offset(expression: LumiAvatarExpression, action: Float, sway: Float, speaking: Boolean = false): Offset {
        val a = action.coerceIn(0f, 1f)
        val w = sway.coerceIn(0f, 1f)
        val tau = (2.0 * Math.PI).toFloat()
        var dx = 0.006f * kotlin.math.sin(tau * w)
        var dy = 0f
        var rot = 1.5f * kotlin.math.sin(tau * w)
        when (expression) {
            LumiAvatarExpression.LAUGHING,
            LumiAvatarExpression.EXCITED -> dy -= 0.05f * kotlin.math.abs(kotlin.math.sin(tau * a * 0.5f * 2f))
            LumiAvatarExpression.ANGRY -> dx += 0.015f * kotlin.math.sin(tau * a * 4f)
            LumiAvatarExpression.POUTY -> dx += 0.008f * kotlin.math.sin(tau * a * 3f)
            LumiAvatarExpression.SAD,
            LumiAvatarExpression.CRYING -> dy += 0.02f
            LumiAvatarExpression.SLEEPY -> rot += 4f * kotlin.math.sin(tau * w * 0.5f)
            LumiAvatarExpression.WINK -> rot += 3f * kotlin.math.sin(tau * w)
            LumiAvatarExpression.CONFUSED,
            LumiAvatarExpression.THINKING -> rot += 3f * kotlin.math.sin(tau * w * 2f)
            else -> Unit
        }
        if (speaking) rot += 1.2f * kotlin.math.sin(tau * a * 2f)
        return Offset(dx, dy, rot)
    }

    /** Starting scale of the spring "pop" played when the face changes. */
    fun popStartScale(expression: LumiAvatarExpression): Float = when (expression) {
        LumiAvatarExpression.SURPRISED -> 1.22f
        LumiAvatarExpression.EXCITED,
        LumiAvatarExpression.LAUGHING -> 1.16f
        LumiAvatarExpression.SLEEPY,
        LumiAvatarExpression.SAD -> 1.04f
        else -> 1.12f
    }
}
