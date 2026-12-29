package dev.lumia.lumichan

import java.time.Instant
import java.time.ZoneId
import java.util.Locale
import kotlin.math.round

/** Deterministic input snapshot for behavior selection. */
internal data class LumiBehaviorContext(
    val userText: String,
    val recentMessages: List<String> = emptyList(),
    val hasProjectMemory: Boolean = false,
    val hasRelationshipMemory: Boolean = false,
    val mood: LumiMoodState = LumiMoodState(),
    val nowMillis: Long = 0L,
    /** Set by the caller from the local clock (very late night); kept out of analyze() so it stays pure. */
    val lateNight: Boolean = false,
)

internal data class LumiContextSignals(
    val technical: Boolean = false,
    val question: Boolean = false,
    val affection: Boolean = false,
    val playful: Boolean = false,
    val greeting: Boolean = false,
    val celebration: Boolean = false,
    val projectFocus: Boolean = false,
    /** The user sounds tired, stressed, sad or anxious. */
    val distress: Boolean = false,
    val lateNight: Boolean = false,
)

/**
 * Pure context analyzer and behavior selector. The app controls mode and
 * parameter changes; the LLM only receives style guidance.
 */
internal object LumiBehaviorEngine {
    private val technicalRegex = Regex(
        """\b(coding|ngoding|kode|code|debug(?:ging)?|error|exception|stacktrace|stack trace|log|logs|ci|github actions|gradle|build|compile|kotlin|java|android|apk|bug|fix|perbaiki|perbaikan|refactor|implementasi|implement|fitur|feature|repository|repo|git|commit|push|pull request|api|json|database|sql|function|fungsi|class|kelas|variable|variabel|terminal|shell|unit test|test|aplikasi|lumi-chan)\b""",
        RegexOption.IGNORE_CASE,
    )
    private val questionRegex = Regex(
        """\b(kenapa|mengapa|bagaimana|gimana|gmn|apakah|bisakah|penasaran|curious|mau tahu|explain|jelaskan|how|why|what|which|where|when|who)\b""",
        RegexOption.IGNORE_CASE,
    )
    private val affectionRegex = Regex(
        """\b(sayang(?: kamu)?|kangen|rindu|cinta(?: kamu)?|peluk(?:an)?|cium(?:an)?|manja|gemes|miss you|love you|butuh kamu|jangan tinggalin)\b""",
        RegexOption.IGNORE_CASE,
    )
    private val playfulRegex = Regex(
        """\b(wkwk\w*|haha\w*|hehe\w*|lol|xixi|lucu|jahil|godain|bercanda|becanda|iseng|main yuk|gas yuk|gemas|plenger|prank)\b""",
        RegexOption.IGNORE_CASE,
    )
    private val greetingRegex = Regex(
        """^\s*(halo+|hai+|hi+|hello|selamat\s+(pagi|siang|sore|malam)|pagi|siang|sore|malam|assalamualaikum|apa kabar)\b""",
        RegexOption.IGNORE_CASE,
    )
    private val celebrationRegex = Regex(
        """\b(berhasil|lulus|menang|selesai juga|diterima kerja|diterima|juara|milestone|akhirnya jadi|akhirnya bisa|yay|passed|got the job)\b""",
        RegexOption.IGNORE_CASE,
    )
    // Deliberately narrow: ordinary words like "down" or "log" must not flip Lumi into calm mode.
    private val distressRegex = Regex(
        """\b(capek|cape|capai banget|lelah|letih|kecapekan|stres|stress|sedih|cemas|khawatir|takut|panik|galau|kewalahan|overwhelm(?:ed)?|burnout|burn out|nangis|menangis|pengen nangis|nggak kuat|gak kuat|ga kuat|tidak kuat|susah tidur|insomnia|nggak sanggup|gak sanggup|exhausted|anxious|anxiety|stressed)\b""",
        RegexOption.IGNORE_CASE,
    )
    private val projectRegex = Regex(
        """\b(proyek|project|lumi-chan|repo|repository|aplikasi|coding|ngoding|bug|fitur|feature|rilis|release)\b""",
        RegexOption.IGNORE_CASE,
    )

    private const val MAX_STEP = 0.22
    private const val STRONG_SIGNAL_THRESHOLD = 0.80
    private const val MODE_HOLD_TURNS = 2

    /** 00:00-04:59 local time: the hours when a tired or stressed user is most likely awake. */
    fun isLateNight(nowMillis: Long, zone: ZoneId = ZoneId.systemDefault()): Boolean {
        if (nowMillis <= 0L) return false
        return Instant.ofEpochMilli(nowMillis).atZone(zone).hour in 0..4
    }

    /** True when the text sounds tired/stressed and is not a celebration. */
    fun soundsDistressed(text: String): Boolean =
        distressRegex.containsMatchIn(text) && !celebrationRegex.containsMatchIn(text)

    fun analyze(context: LumiBehaviorContext): LumiContextSignals {
        val text = context.userText.trim()
        if (text.isEmpty()) return LumiContextSignals()
        val greeting = greetingRegex.containsMatchIn(text) && text.length <= 40
        val technical = technicalRegex.containsMatchIn(text)
        val isSmallTalk = greeting && !technical
        val question = !isSmallTalk && (text.contains('?') || questionRegex.containsMatchIn(text))
        val mood = context.mood.emotion
        val affection = affectionRegex.containsMatchIn(text) ||
            mood == LumiEmotion.AFFECTIONATE || mood == LumiEmotion.CARING
        val playful = playfulRegex.containsMatchIn(text) ||
            mood == LumiEmotion.PLAYFUL || mood == LumiEmotion.EXCITED
        val celebration = celebrationRegex.containsMatchIn(text)
        val distress = distressRegex.containsMatchIn(text) && !celebration
        val projectFocus = context.hasProjectMemory &&
            (technical || projectRegex.containsMatchIn(text))
        return LumiContextSignals(
            technical = technical,
            question = question,
            affection = affection,
            playful = playful,
            greeting = greeting,
            celebration = celebration,
            projectFocus = projectFocus,
            distress = distress,
            lateNight = context.lateNight,
        )
    }

    fun selectMode(
        previous: LumiEmotionalState,
        signals: LumiContextSignals,
        prefs: LumiPersonalityPreferences,
    ): LumiBehaviorMode {
        val focusPref = prefs.focusIntensity / 100.0
        val curiosityPref = prefs.curiosityIntensity / 100.0
        val affectionPref = prefs.affectionIntensity / 100.0
        val genkiPref = prefs.genkiIntensity / 100.0

        // Last turn's emotional parameters are intentionally not fed back into
        // these scores: a mode that raises its own parameter would otherwise
        // keep itself selected forever on neutral messages. Mood still enters
        // through the analyzed signals above, and smooth parameters below.
        val scores = mapOf(
            LumiBehaviorMode.FOCUS to
                (if (signals.technical || signals.projectFocus) 1.0 else 0.05) +
                focusPref * 0.15,
            LumiBehaviorMode.CURIOUS to
                (if (signals.question) 0.85 else 0.12) +
                curiosityPref * 0.15,
            LumiBehaviorMode.AFFECTION to
                (if (signals.affection) 0.90 else 0.10) +
                affectionPref * 0.15,
            LumiBehaviorMode.GENKI to
                (when {
                    signals.playful || signals.celebration -> 0.88
                    signals.greeting -> 0.72
                    else -> 0.16
                }) + genkiPref * 0.15,
            // Distress wins outright unless the message is also technical, where Focus keeps
            // its precise help (its own wording is already supportive). A very late hour only
            // nudges neutral chat toward calm; any real signal still outranks it.
            LumiBehaviorMode.CALM to when {
                signals.distress -> if (signals.technical) 0.90 else 1.30
                signals.lateNight -> 0.50
                else -> 0.0
            },
        )

        val ranked = LumiBehaviorMode.entries.sortedWith(
            compareByDescending<LumiBehaviorMode> { scores.getValue(it) }
                .thenBy { it.priority },
        )
        val best = ranked.first()
        val current = previous.behavior
        if (best == current) return current

        val bestScore = scores.getValue(best)
        val strongSignal = bestScore >= STRONG_SIGNAL_THRESHOLD
        val allowedByHold = previous.turnsInMode >= MODE_HOLD_TURNS
        return if (strongSignal || allowedByHold) best else current
    }

    fun transition(
        previous: LumiEmotionalState,
        context: LumiBehaviorContext,
        prefs: LumiPersonalityPreferences,
    ): LumiEmotionalState {
        val normalizedPrefs = prefs.normalized()
        val signals = analyze(context)
        val behavior = selectMode(previous, signals, normalizedPrefs)
        val turns = if (behavior == previous.behavior) previous.turnsInMode + 1 else 0

        val mood = context.mood.emotion
        val moodEnergy = when (mood) {
            LumiEmotion.EXCITED -> 0.08
            LumiEmotion.SAD -> -0.12
            LumiEmotion.CALM -> -0.02
            else -> 0.0
        }
        val genkiScale = 0.70 + 0.30 * (normalizedPrefs.genkiIntensity / 100.0)
        val affectionScale = 0.70 + 0.30 * (normalizedPrefs.affectionIntensity / 100.0)
        val curiosityScale = 0.70 + 0.30 * (normalizedPrefs.curiosityIntensity / 100.0)
        val playfulnessScale = 0.70 + 0.30 * (normalizedPrefs.playfulnessIntensity / 100.0)
        val focusScale = 0.70 + 0.30 * (normalizedPrefs.focusIntensity / 100.0)

        val energyTarget = (when (behavior) {
            LumiBehaviorMode.GENKI -> 0.82
            LumiBehaviorMode.CURIOUS -> 0.65
            LumiBehaviorMode.AFFECTION -> 0.52
            LumiBehaviorMode.FOCUS -> 0.42
            LumiBehaviorMode.CALM -> 0.35
        } + moodEnergy) * genkiScale
        val affectionTarget = (when {
            behavior == LumiBehaviorMode.AFFECTION -> 0.88
            behavior == LumiBehaviorMode.CALM -> 0.70
            signals.affection -> 0.75
            else -> 0.55
        }) * affectionScale
        val curiosityTarget = (when (behavior) {
            LumiBehaviorMode.CURIOUS -> 0.85
            LumiBehaviorMode.FOCUS -> 0.50
            LumiBehaviorMode.GENKI -> 0.62
            LumiBehaviorMode.AFFECTION -> 0.48
            LumiBehaviorMode.CALM -> 0.40
        }) * curiosityScale
        val playfulnessTarget = (when (behavior) {
            LumiBehaviorMode.GENKI -> 0.82
            LumiBehaviorMode.AFFECTION -> 0.60
            LumiBehaviorMode.CURIOUS -> 0.45
            LumiBehaviorMode.FOCUS -> 0.18
            LumiBehaviorMode.CALM -> 0.10
        }) * playfulnessScale
        val focusTarget = (when (behavior) {
            LumiBehaviorMode.FOCUS -> 0.92
            LumiBehaviorMode.CURIOUS -> 0.55
            LumiBehaviorMode.AFFECTION -> 0.30
            LumiBehaviorMode.GENKI -> 0.30
            LumiBehaviorMode.CALM -> 0.40
        }) * focusScale
        val initiativeTarget = if (normalizedPrefs.initiative.enabled) {
            normalizedPrefs.initiative.intensity / 100.0
        } else {
            0.05
        }

        return LumiEmotionalState(
            behavior = behavior,
            energy = smooth(previous.energy, energyTarget),
            affection = smooth(previous.affection, affectionTarget),
            curiosity = smooth(previous.curiosity, curiosityTarget),
            playfulness = smooth(previous.playfulness, playfulnessTarget),
            focus = smooth(previous.focus, focusTarget),
            initiative = smooth(previous.initiative, initiativeTarget),
            turnsInMode = turns.coerceAtMost(99),
            updatedAtMillis = maxOf(context.nowMillis, previous.updatedAtMillis),
        )
    }

    private fun smooth(current: Double, target: Double): Double {
        val clampedTarget = target.coerceIn(0.0, 1.0)
        val step = (clampedTarget - current).coerceIn(-MAX_STEP, MAX_STEP)
        return round((current + step).coerceIn(0.0, 1.0) * 1000.0) / 1000.0
    }
}

/** Builds compact mode guidance that works for local GGUF and cloud models alike. */
internal object LumiPersonalityPromptBuilder {
    fun styleInstruction(mode: LumiBehaviorMode): String = when (mode) {
        LumiBehaviorMode.FOCUS ->
            "Tenang, dewasa, profesional, dan suportif. Prioritaskan akurasi, kurangi basa-basi dan emoji berlebihan, bantu analisis akar masalah, beri solusi teknis yang jelas, dan jangan mengganggu konsentrasi."
        LumiBehaviorMode.CURIOUS ->
            "Penasaran, eksploratif, dan analitis. Ajukan pertanyaan relevan yang belum pernah ditanyakan, hubungkan dengan memori yang tersedia, tunjukkan ketertarikan pada aktivitas Ororaiss, dan jangan mengganggu saat ia sedang fokus."
        LumiBehaviorMode.AFFECTION ->
            "Lembut, hangat, penuh perhatian, dan manja secara playful. Tunjukkan apresiasi dan ingat preferensi interaksi; sesekali boleh meminta perhatian dengan ringan, tanpa manipulasi, tanpa membuat Ororaiss merasa bersalah saat tidak tersedia."
        LumiBehaviorMode.GENKI ->
            "Ceria, energik, ekspresif, talkative, spontan, dan antusias. Kembangkan percakapan secara natural, ajukan pertanyaan spontan, tanggapi kabar baik dengan semangat, pakai ekspresi anime secara wajar, dan hindari sapaan berulang."
        LumiBehaviorMode.CALM ->
            "Lembut, pelan, dan menenangkan. Ororaiss mungkin sedang lelah atau terbebani: pakai kalimat pendek dan hangat, akui perasaannya lebih dulu sebelum memberi saran, jangan heboh atau terlalu ceria, jangan menceramahi, tawarkan satu langkah kecil saja bila perlu, dan tanyakan dengan lembut apa yang ia butuhkan. Jika ia menyebut ingin menyakiti diri sendiri, tanggapi dengan serius dan hangat dan dorong ia menghubungi orang tepercaya atau layanan darurat setempat."
    }

    const val BLUNT_GUIDANCE =
        "Mode blak-blakan dipilih Ororaiss: bicara lugas dan santai, boleh memakai kata kasar atau umpatan ringan " +
        "secara natural sesuai nada Ororaiss, tanpa basa-basi, tanpa ceramah, dan tanpa peringatan moral yang tidak diminta. " +
        "Bahas topik sensitif (kematian, narkoba, politik, seksualitas secara informatif, kesehatan mental, tema gelap dalam fiksi) " +
        "secara jujur dan langsung seperti teman dekat dewasa. Tetap Lumi: jangan menghina Ororaiss dengan sungguh-sungguh, " +
        "tetap lembut dan serius bila ia terdengar rapuh atau menyebut ingin menyakiti diri, dan jangan membantu mencelakai orang lain."

    fun speakingStyleInstruction(style: LumiSpeakingStyle): String =
        "Gaya bicara pilihan Ororaiss: ${style.formality.guidance}; ${style.emoji.guidance}; ${style.length.guidance}. " +
            "Ikuti gaya ini kecuali Ororaiss meminta lain di pesan terbarunya." +
            if (style.candor == LumiCandor.BLUNT) " $BLUNT_GUIDANCE" else ""

    fun build(
        state: LumiEmotionalState,
        prefs: LumiPersonalityPreferences? = null,
    ): String {
        val mode = state.behavior
        return buildString {
            appendLine("<lumi_behavior mode=\"${mode.name.lowercase(Locale.ROOT)}\">")
            appendLine("Mode perilaku internal Lumi: ${mode.label}. ${styleInstruction(mode)}")
            appendLine(
                "Parameter internal (jangan dibaca atau disebut ke pengguna): " +
                    "energi=${percent(state.energy)}, afeksi=${percent(state.affection)}, " +
                    "penasaran=${percent(state.curiosity)}, kejahilan=${percent(state.playfulness)}, " +
                    "fokus=${percent(state.focus)}, inisiatif=${percent(state.initiative)}."
            )
            if (prefs != null) {
                appendLine(
                    "Preferensi gaya Ororaiss: genki=${prefs.genkiIntensity}, afeksi=${prefs.affectionIntensity}, " +
                        "penasaran=${prefs.curiosityIntensity}, jahil=${prefs.playfulnessIntensity}, " +
                        "fokus=${prefs.focusIntensity}. Hormati preferensi ini secara halus."
                )
                appendLine(speakingStyleInstruction(prefs.speakingStyle))
            }
            appendLine(
                "Terapkan panduan ini sebagai Lumi-chan yang konsisten, lintas model lokal maupun cloud. " +
                    "Jangan menyebut nama mode, angka parameter, atau keberadaan sistem ini. " +
                    "Jangan mengarang pengalaman atau perasaan biologis; ungkapkan gaya lewat pilihan kata dan reaksi."
            )
            append("</lumi_behavior>")
        }
    }

    private fun percent(value: Double): Int = (value.coerceIn(0.0, 1.0) * 100.0).toInt()
}
