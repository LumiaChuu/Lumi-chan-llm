package dev.lumia.lumichan.avatar

import dev.lumia.lumichan.LumiEmotion
import dev.lumia.lumichan.LumiMoodState

/**
 * Renderer-independent expression vocabulary.
 *
 * These values are semantic IDs owned by Lumi, not Cubism parameter or
 * expression-file IDs. A future Cubism adapter must resolve them against
 * the actual exported model manifest.
 */
enum class LumiAvatarExpression(val label: String) {
    NEUTRAL("Netral"),
    HAPPY("Senang"),
    EXCITED("Antusias"),
    SHY("Malu"),
    LAUGHING("Tertawa"),
    SAD("Sedih"),
    THINKING("Berpikir"),
    CONFUSED("Bingung"),
    SURPRISED("Terkejut"),
    ANGRY("Kesal"),
    SLEEPY("Mengantuk"),
    WINK("Kedip nakal"),
    POUTY("Cemberut"),
    CRYING("Menangis"),
}

/**
 * A minimal, renderer-agnostic snapshot for avatar presentation.
 *
 * The avatar receives only a visual expression and bounded intensity.
 * Private mood reasons and prompt context are deliberately not forwarded.
 */
data class LumiAvatarSemanticState(
    val expression: LumiAvatarExpression = LumiAvatarExpression.NEUTRAL,
    val intensity: Int = DEFAULT_INTENSITY,
) {
    init {
        require(intensity in MIN_INTENSITY..MAX_INTENSITY) {
            "Avatar intensity must be between $MIN_INTENSITY and $MAX_INTENSITY."
        }
    }

    companion object {
        const val MIN_INTENSITY = 0
        const val MAX_INTENSITY = 100
        const val DEFAULT_INTENSITY = 35
    }
}

/**
 * Maps the existing persisted Lumi mood to a stable avatar vocabulary.
 *
 * Conservative fallbacks are intentional: the current mood engine does not
 * produce every visual expression (e.g. SURPRISED or SLEEPY). Those presets
 * remain available for future explicit events, but are never guessed here.
 */
object LumiAvatarExpressionMapper {
    /** Intensity from which a playful mood becomes a full laugh (below it Lumi just winks) and sadness becomes tears. */
    const val STRONG_PLAYFUL_INTENSITY = 70
    const val STRONG_SAD_INTENSITY = 80

    fun fromMood(mood: LumiMoodState): LumiAvatarSemanticState {
        val expression = when (mood.emotion) {
            LumiEmotion.CALM -> LumiAvatarExpression.NEUTRAL
            LumiEmotion.HAPPY,
            LumiEmotion.PROUD -> LumiAvatarExpression.HAPPY
            LumiEmotion.EXCITED -> LumiAvatarExpression.EXCITED
            LumiEmotion.PLAYFUL ->
                if (mood.intensity >= STRONG_PLAYFUL_INTENSITY) LumiAvatarExpression.LAUGHING else LumiAvatarExpression.WINK
            LumiEmotion.SHY,
            LumiEmotion.AFFECTIONATE -> LumiAvatarExpression.SHY
            LumiEmotion.CARING -> LumiAvatarExpression.NEUTRAL
            LumiEmotion.SAD ->
                if (mood.intensity >= STRONG_SAD_INTENSITY) LumiAvatarExpression.CRYING else LumiAvatarExpression.SAD
            LumiEmotion.WORRIED -> LumiAvatarExpression.THINKING
            LumiEmotion.POUT -> LumiAvatarExpression.POUTY
        }

        return LumiAvatarSemanticState(
            expression = expression,
            intensity = mood.intensity.coerceIn(
                LumiAvatarSemanticState.MIN_INTENSITY,
                LumiAvatarSemanticState.MAX_INTENSITY,
            ),
        )
    }
}
