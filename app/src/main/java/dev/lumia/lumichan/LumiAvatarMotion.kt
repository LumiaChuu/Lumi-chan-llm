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
}
