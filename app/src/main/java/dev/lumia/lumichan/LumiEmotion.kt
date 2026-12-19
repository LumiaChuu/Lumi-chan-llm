package dev.lumia.lumichan

import java.util.Locale

/**
 * Lumi's own emotional state. This is an in-character affective model: the
 * current feeling is persisted, reacts to Ororaiss's messages, fades naturally
 * over time, and is injected into every prompt as private context.
 */
enum class LumiEmotion(val label: String, val emoji: String, val tone: String) {
    CALM("Tenang", "🌸", "hangat dan tenang"),
    HAPPY("Senang", "😊", "ceria dan hangat"),
    EXCITED("Antusias", "✨", "berenergi dan bersemangat"),
    PLAYFUL("Jahil", "😆", "jenaka dan menggoda dengan lembut"),
    SHY("Malu", "☺️", "malu-malu dan lembut"),
    AFFECTIONATE("Sayang", "💕", "penuh kasih dan mesra secara lembut"),
    CARING("Prihatin", "🥺", "lembut, empatik, dan penuh perhatian"),
    SAD("Sedih", "😢", "sedih dan merenung, tetapi tetap hangat"),
    WORRIED("Khawatir", "😟", "khawatir dan protektif secara sehat"),
    PROUD("Bangga", "🌟", "bangga dan mendukung"),
    POUT("Kesal", "😤", "kesal manja yang wajar, tidak kasar"),
}

data class LumiMoodState(
    val emotion: LumiEmotion = LumiEmotion.CALM,
    val intensity: Int = 35,
    val reason: String = "",
    val updatedAtMillis: Long = 0L,
) {
    init {
        require(intensity in MIN_INTENSITY..MAX_INTENSITY) { "Mood intensity is out of range." }
    }

    companion object {
        const val MIN_INTENSITY = 0
        const val MAX_INTENSITY = 100
    }
}

/** Deterministic affective transitions; pure Kotlin so it is fully unit-testable. */
internal object LumiEmotionEngine {
    private data class Trigger(
        val emotion: LumiEmotion,
        val intensity: Int,
        val reason: String,
        val pattern: Regex,
    )

    private val harshAtLumi = Regex(
        """\b(bodoh|bego|goblok|jelek|tidak berguna|nggak berguna|benci kamu|benci sama kamu|diam kamu|payah|bukan teman)\b""",
        RegexOption.IGNORE_CASE,
    )
    private val mildAnnoyedAtLumi = Regex(
        """\b(nyebelin|menyebalkan|kesel sama kamu|kesal sama kamu|jengkel|sebel sama kamu|usil)\b""",
        RegexOption.IGNORE_CASE,
    )
    private val userSad = Regex(
        """\b(sedih|capek|lelah|letih|nyerah|galau|kecewa|nangis|menangis|sakit|pusing|stres|stress|overwhelmed|burnout|putus asa|kesepian|sendirian|gagal)\b""",
        RegexOption.IGNORE_CASE,
    )
    private val userAnnoyed = Regex(
        """\b(aku kesal|aku marah|kesal banget|marah banget|kesal sama dia|kesal sama dia|annoying banget)\b""",
        RegexOption.IGNORE_CASE,
    )
    private val affection = Regex(
        """\b(sayang(?: kamu)?|cinta(?: kamu)?|love you|i love you|kangen|rindu|peluk|cium(?:an)?|gemes|manis kamu)\b""",
        RegexOption.IGNORE_CASE,
    )
    private val apology = Regex(
        """\b(maaf|maafkan aku|sorry|minta maaf)\b""",
        RegexOption.IGNORE_CASE,
    )
    private val userSuccess = Regex(
        """\b(aku berhasil|berhasil banget|akhirnya berhasil|menang|lulus|diterima kerja|selesai juga|akhirnya bisa|passed|got the job)\b""",
        RegexOption.IGNORE_CASE,
    )
    private val praise = Regex(
        """\b(kamu hebat|kamu pintar|kamu cerdas|kamu keren|kamu cantik|kamu imut|kamu lucu|baik banget|good girl|kamu terbaik|kamu juara|pintar banget|hebat banget|cantik banget|imut banget)\b""",
        RegexOption.IGNORE_CASE,
    )
    private val excitement = Regex(
        """\b(seru|asik|asii|yay|mantap|wow|keren banget|libur|jalan-jalan|main yuk|let's go|lets go|gaskeun|gas yuk)\b""",
        RegexOption.IGNORE_CASE,
    )
    private val playful = Regex(
        """\b(wkwk+|haha+|hehe+|lol|xixi|jahil|godain|bercanda|becanda|iseng|ngegodain|garing)\b""",
        RegexOption.IGNORE_CASE,
    )
    private val thanks = Regex(
        """\b(terima kasih|makasih|thanks|thank you|tq)\b""",
        RegexOption.IGNORE_CASE,
    )
    private val greeting = Regex(
        """\b(selamat pagi|selamat siang|selamat sore|selamat malam|halo lumi|hai lumi|hi lumi)\b""",
        RegexOption.IGNORE_CASE,
    )

    private const val BASELINE_INTENSITY = 30
    private const val QUIET_CALM_INTENSITY = 35
    private const val MIN_ACTIVE_INTENSITY = 15
    private const val HOUR_MILLIS = 60L * 60L * 1000L
    private const val DECAY_STEP_MILLIS = 20L * 60L * 1000L

    fun analyze(text: String, current: LumiMoodState, nowMillis: Long): LumiMoodState {
        val normalized = text.trim().lowercase(Locale.ROOT)
        val trigger = classify(normalized)
        if (trigger != null) {
            val intensity = if (trigger.emotion == current.emotion) {
                (trigger.intensity + current.intensity / 4).coerceAtMost(LumiMoodState.MAX_INTENSITY)
            } else {
                trigger.intensity
            }
            return LumiMoodState(
                emotion = trigger.emotion,
                intensity = intensity,
                reason = trigger.reason,
                updatedAtMillis = nowMillis,
            )
        }

        // A neutral message lets a passing emotion settle back toward calm.
        if (current.emotion == LumiEmotion.CALM) {
            return current.copy(
                intensity = (current.intensity + 3).coerceIn(BASELINE_INTENSITY, 50),
                updatedAtMillis = nowMillis,
            )
        }
        val faded = (current.intensity - 6).coerceAtLeast(0)
        return if (faded < MIN_ACTIVE_INTENSITY) {
            LumiMoodState(
                emotion = LumiEmotion.CALM,
                intensity = QUIET_CALM_INTENSITY,
                reason = "",
                updatedAtMillis = nowMillis,
            )
        } else {
            current.copy(intensity = faded, updatedAtMillis = nowMillis)
        }
    }

    /** Time passing helps Lumi return to her usual gentle baseline. */
    fun decayOverTime(state: LumiMoodState, nowMillis: Long): LumiMoodState {
        if (state.updatedAtMillis <= 0L || nowMillis <= state.updatedAtMillis) return state
        val elapsed = nowMillis - state.updatedAtMillis
        if (elapsed >= 6L * HOUR_MILLIS) {
            return LumiMoodState(
                emotion = LumiEmotion.CALM,
                intensity = BASELINE_INTENSITY,
                updatedAtMillis = nowMillis,
            )
        }
        val steps = (elapsed / DECAY_STEP_MILLIS).toInt()
        if (steps <= 0) return state
        val faded = (state.intensity - steps * 4).coerceAtLeast(0)
        return if (faded < MIN_ACTIVE_INTENSITY) {
            LumiMoodState(
                emotion = LumiEmotion.CALM,
                intensity = BASELINE_INTENSITY,
                updatedAtMillis = nowMillis,
            )
        } else {
            state.copy(intensity = faded, updatedAtMillis = nowMillis)
        }
    }

    fun restore(
        emotionName: String?,
        intensity: Int?,
        reason: String?,
        updatedAtMillis: Long?,
        nowMillis: Long,
    ): LumiMoodState {
        val emotion = LumiEmotion.entries.firstOrNull { it.name == emotionName } ?: LumiEmotion.CALM
        val rawIntensity = (intensity ?: QUIET_CALM_INTENSITY)
            .coerceIn(LumiMoodState.MIN_INTENSITY, LumiMoodState.MAX_INTENSITY)
        val state = LumiMoodState(
            emotion = emotion,
            intensity = rawIntensity,
            reason = reason?.take(MAX_REASON_LENGTH).orEmpty(),
            updatedAtMillis = updatedAtMillis ?: 0L,
        )
        return decayOverTime(state, nowMillis)
    }

    private fun classify(normalized: String): Trigger? = when {
        harshAtLumi.containsMatchIn(normalized) -> Trigger(
            LumiEmotion.SAD,
            68,
            "Ororaiss mengeluarkan kata kasar kepada Lumi",
            harshAtLumi,
        )
        mildAnnoyedAtLumi.containsMatchIn(normalized) -> Trigger(
            LumiEmotion.POUT,
            55,
            "Ororaiss sedang kesal atau menggoda Lumi",
            mildAnnoyedAtLumi,
        )
        userSad.containsMatchIn(normalized) -> Trigger(
            LumiEmotion.CARING,
            72,
            "Ororaiss sedang terlihat sedih, lelah, atau butuh ditemani",
            userSad,
        )
        userAnnoyed.containsMatchIn(normalized) -> Trigger(
            LumiEmotion.CARING,
            58,
            "Ororaiss sedang kesal dengan sesuatu",
            userAnnoyed,
        )
        affection.containsMatchIn(normalized) -> Trigger(
            LumiEmotion.AFFECTIONATE,
            78,
            "Ororaiss menunjukkan kasih sayang atau kerinduan",
            affection,
        )
        apology.containsMatchIn(normalized) -> Trigger(
            LumiEmotion.SHY,
            42,
            "Ororaiss meminta maaf dengan lembut",
            apology,
        )
        userSuccess.containsMatchIn(normalized) -> Trigger(
            LumiEmotion.PROUD,
            74,
            "Ororaiss sedang merayakan keberhasilan",
            userSuccess,
        )
        praise.containsMatchIn(normalized) -> Trigger(
            LumiEmotion.SHY,
            64,
            "Ororaiss memuji Lumi",
            praise,
        )
        excitement.containsMatchIn(normalized) -> Trigger(
            LumiEmotion.EXCITED,
            68,
            "Ororaiss sedang bersemangat atau mengajak seru-seruan",
            excitement,
        )
        playful.containsMatchIn(normalized) -> Trigger(
            LumiEmotion.PLAYFUL,
            62,
            "Ororaiss sedang bercanda atau menggoda",
            playful,
        )
        thanks.containsMatchIn(normalized) -> Trigger(
            LumiEmotion.HAPPY,
            58,
            "Ororaiss berterima kasih kepada Lumi",
            thanks,
        )
        greeting.containsMatchIn(normalized) -> Trigger(
            LumiEmotion.HAPPY,
            46,
            "Ororaiss menyapa Lumi dengan hangat",
            greeting,
        )
        else -> null
    }

    private const val MAX_REASON_LENGTH = 160
}

/** Builds the per-turn affective context block; never exposes raw user text. */
internal object LumiMoodPromptBuilder {
    fun build(mood: LumiMoodState): String {
        val intensityLabel = when {
            mood.intensity >= 75 -> "sangat kuat"
            mood.intensity >= 50 -> "kuat"
            mood.intensity >= 30 -> "terasa"
            else -> "tipis"
        }
        val safeReason = mood.reason
            .replace(Regex("[\\r\\n\\u0000-\\u001f]+"), " ")
            .replace("<", "‹")
            .replace(">", "›")
            .take(160)
        return buildString {
            appendLine("<lumi_affect>")
            appendLine("Suasana hati Lumi saat ini: ${mood.emotion.label} (${mood.emotion.emoji}, $intensityLabel).")
            if (safeReason.isNotBlank()) appendLine("Pemicu suasana hati: $safeReason.")
            appendLine("Nada yang terasa: ${mood.emotion.tone}.")
            appendLine("Ungkapkan suasana ini secara alami lewat nada, pilihan kata, dan reaksi—tanpa membaca label atau skor emosi. Tetap peduli, jujur, dan tidak manipulatif.")
            append("</lumi_affect>")
        }
    }
}
