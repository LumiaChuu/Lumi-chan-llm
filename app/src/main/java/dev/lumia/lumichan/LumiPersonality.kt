package dev.lumia.lumichan

/**
 * Lumi's dynamic behavior modes. Mode selection is handled deterministically
 * by the app; the model only expresses the selected mode in conversation.
 */
enum class LumiBehaviorMode(
    val label: String,
    val emoji: String,
    val priority: Int,
) {
    FOCUS("Fokus", "🎯", 0),
    CURIOUS("Penasaran", "🔍", 1),
    AFFECTION("Sayang", "💕", 2),
    GENKI("Ceria", "✨", 3),

    /** Gentle, low-energy mode chosen when the user sounds tired, stressed or it is very late. */
    CALM("Tenang", "🌙", 4),
}

/** How formal Lumi's wording is. Names stay stable because they are persisted. */
enum class LumiFormality(val label: String, val guidance: String) {
    CASUAL("Santai", "bahasa santai dan akrab seperti teman dekat (aku/kamu, boleh singkatan umum)"),
    NEUTRAL("Netral", "bahasa sehari-hari yang sopan namun tetap hangat"),
    POLITE("Sopan", "bahasa yang sopan dan rapi, hindari slang dan singkatan"),
}

enum class LumiEmojiLevel(val label: String, val guidance: String) {
    FEW("Sedikit", "emoji sangat jarang (paling banyak satu per balasan, boleh tanpa emoji)"),
    NORMAL("Sedang", "emoji secukupnya, satu atau dua per balasan bila cocok"),
    MANY("Banyak", "emoji ekspresif dan sering, selama tidak mengganggu keterbacaan"),
}

enum class LumiReplyLength(val label: String, val guidance: String) {
    SHORT("Singkat", "balasan singkat: biasanya 1-3 kalimat kecuali diminta rinci"),
    MEDIUM("Sedang", "balasan sedang: seperlunya, ringkas tetapi lengkap"),
    LONG("Panjang", "balasan lebih panjang dan mendalam bila topiknya mendukung"),
}

/** How plainly Lumi talks. BLUNT drops padding and lectures and allows casual rough language. */
enum class LumiCandor(val label: String) {
    STANDARD("Biasa"),
    BLUNT("Blak-blakan"),
}

/** Wording preferences. Only affects style and tone, never facts or Lumi's care for the person. */
data class LumiSpeakingStyle(
    val formality: LumiFormality = LumiFormality.NEUTRAL,
    val emoji: LumiEmojiLevel = LumiEmojiLevel.NORMAL,
    val length: LumiReplyLength = LumiReplyLength.MEDIUM,
    val candor: LumiCandor = LumiCandor.STANDARD,
)

enum class LumiInitiativeFrequency(
    val label: String,
    val baseIntervalMinutes: Int,
) {
    RARE("Jarang", 12 * 60),
    BALANCED("Seimbang", 6 * 60),
    FREQUENT("Sering", 3 * 60),
}

/** Initiative settings are also mirrored to synchronous app-private storage for alarms. */
data class LumiInitiativePreferences(
    val enabled: Boolean = true,
    val intensity: Int = 70,
    val frequency: LumiInitiativeFrequency = LumiInitiativeFrequency.BALANCED,
    val quietHoursStartMinute: Int = 22 * 60,
    val quietHoursEndMinute: Int = 7 * 60,
) {
    init {
        require(intensity in 0..100) { "Initiative intensity must be between 0 and 100." }
        require(quietHoursStartMinute in 0..MAX_MINUTE_OF_DAY) { "Quiet hours start is out of range." }
        require(quietHoursEndMinute in 0..MAX_MINUTE_OF_DAY) { "Quiet hours end is out of range." }
    }

    fun normalized(): LumiInitiativePreferences = copy(
        intensity = intensity.coerceIn(0, 100),
        quietHoursStartMinute = quietHoursStartMinute.coerceIn(0, MAX_MINUTE_OF_DAY),
        quietHoursEndMinute = quietHoursEndMinute.coerceIn(0, MAX_MINUTE_OF_DAY),
    )

    companion object {
        const val MAX_MINUTE_OF_DAY = 24 * 60 - 1
    }
}

/** User-controlled personality intensities (0-100). */
data class LumiPersonalityPreferences(
    val genkiIntensity: Int = 85,
    val affectionIntensity: Int = 85,
    val curiosityIntensity: Int = 75,
    val playfulnessIntensity: Int = 70,
    val focusIntensity: Int = 95,
    val initiative: LumiInitiativePreferences = LumiInitiativePreferences(),
    val speakingStyle: LumiSpeakingStyle = LumiSpeakingStyle(),
) {
    init {
        require(genkiIntensity in 0..100) { "Genki intensity must be between 0 and 100." }
        require(affectionIntensity in 0..100) { "Affection intensity must be between 0 and 100." }
        require(curiosityIntensity in 0..100) { "Curiosity intensity must be between 0 and 100." }
        require(playfulnessIntensity in 0..100) { "Playfulness intensity must be between 0 and 100." }
        require(focusIntensity in 0..100) { "Focus intensity must be between 0 and 100." }
    }

    fun normalized(): LumiPersonalityPreferences = copy(
        genkiIntensity = genkiIntensity.coerceIn(0, 100),
        affectionIntensity = affectionIntensity.coerceIn(0, 100),
        curiosityIntensity = curiosityIntensity.coerceIn(0, 100),
        playfulnessIntensity = playfulnessIntensity.coerceIn(0, 100),
        focusIntensity = focusIntensity.coerceIn(0, 100),
        initiative = initiative.normalized(),
    )
}

/**
 * Simulation parameters in the 0.0-1.0 range. These are behavioral controls,
 * not claims about biological emotions. Transitions are bounded and persisted.
 */
data class LumiEmotionalState(
    val behavior: LumiBehaviorMode = LumiBehaviorMode.GENKI,
    val energy: Double = 0.62,
    val affection: Double = 0.55,
    val curiosity: Double = 0.58,
    val playfulness: Double = 0.55,
    val focus: Double = 0.35,
    val initiative: Double = 0.60,
    val turnsInMode: Int = 0,
    val updatedAtMillis: Long = 0L,
) {
    init {
        require(energy.isUnitInterval()) { "Energy must be between 0.0 and 1.0." }
        require(affection.isUnitInterval()) { "Affection must be between 0.0 and 1.0." }
        require(curiosity.isUnitInterval()) { "Curiosity must be between 0.0 and 1.0." }
        require(playfulness.isUnitInterval()) { "Playfulness must be between 0.0 and 1.0." }
        require(focus.isUnitInterval()) { "Focus must be between 0.0 and 1.0." }
        require(initiative.isUnitInterval()) { "Initiative must be between 0.0 and 1.0." }
        require(turnsInMode >= 0) { "Turns in mode cannot be negative." }
        require(updatedAtMillis >= 0L) { "Timestamp cannot be negative." }
    }

    companion object {
        fun restored(
            behaviorName: String?,
            energy: Float?,
            affection: Float?,
            curiosity: Float?,
            playfulness: Float?,
            focus: Float?,
            initiative: Float?,
            turnsInMode: Int?,
            updatedAtMillis: Long?,
        ): LumiEmotionalState = LumiEmotionalState(
            behavior = LumiBehaviorMode.entries.firstOrNull { it.name == behaviorName }
                ?: LumiBehaviorMode.GENKI,
            energy = (energy ?: 0.62f).toDouble().clampUnit(),
            affection = (affection ?: 0.55f).toDouble().clampUnit(),
            curiosity = (curiosity ?: 0.58f).toDouble().clampUnit(),
            playfulness = (playfulness ?: 0.55f).toDouble().clampUnit(),
            focus = (focus ?: 0.35f).toDouble().clampUnit(),
            initiative = (initiative ?: 0.60f).toDouble().clampUnit(),
            turnsInMode = (turnsInMode ?: 0).coerceAtLeast(0),
            updatedAtMillis = (updatedAtMillis ?: 0L).coerceAtLeast(0L),
        )
    }
}

private fun Double.isUnitInterval(): Boolean = !isNaN() && this in 0.0..1.0
private fun Double.clampUnit(): Double = if (isNaN()) 0.0 else coerceIn(0.0, 1.0)
