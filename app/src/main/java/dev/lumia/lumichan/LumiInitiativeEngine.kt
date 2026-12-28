package dev.lumia.lumichan

import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Locale

enum class LumiInitiativeKind(val label: String) {
    MILESTONE_CELEBRATION("Pencapaian"),
    REMINDER_FOLLOW_UP("Tindak lanjut pengingat"),
    PROJECT_PROGRESS("Progres proyek"),
    CONVERSATION_CONTINUATION("Lanjutan obrolan"),
    CONTEXTUAL_GREETING("Sapaan kontekstual"),
    SCHEDULED_GREETING("Sapaan terjadwal"),
}

internal data class LumiDeliveredInitiative(
    val eventId: String,
    val kind: LumiInitiativeKind,
    val deliveredAtMillis: Long,
)

internal data class LumiInitiativeSnapshot(
    val lastChatAtMillis: Long? = null,
    val lastReminderMessage: String? = null,
    val lastReminderAtMillis: Long? = null,
    val projectTopic: String? = null,
    val conversationTopic: String? = null,
    val pendingMilestoneTitle: String? = null,
    val hasProjectMemory: Boolean = false,
    val hasRelationshipMemory: Boolean = false,
)

internal data class LumiInitiativeContext(
    val nowMillis: Long,
    val lastDeliveredAtMillis: Long? = null,
    val lastChatAtMillis: Long? = null,
    val delivered: List<LumiDeliveredInitiative> = emptyList(),
    val hasProjectMemory: Boolean = false,
    val hasRelationshipMemory: Boolean = false,
    val projectTopic: String? = null,
    val conversationTopic: String? = null,
    val lastReminderMessage: String? = null,
    val lastReminderAtMillis: Long? = null,
    val pendingMilestoneTitle: String? = null,
    val behaviorMode: LumiBehaviorMode = LumiBehaviorMode.GENKI,
)

internal data class LumiInitiativePlan(
    val kind: LumiInitiativeKind,
    val title: String,
    val message: String,
    val scheduledAtMillis: Long,
    val eventId: String,
    val reference: String? = null,
)

internal data class LumiScheduledInitiative(
    val eventId: String,
    val kind: LumiInitiativeKind,
    val title: String,
    val message: String,
    val scheduledAtMillis: Long,
    val reference: String? = null,
)

/**
 * Pure initiative planner. It decides what kind of proactive message is
 * appropriate, when it may be sent, and guarantees quiet-hour, frequency, and
 * per-day duplicate protection without waking a background LLM.
 */
internal object LumiInitiativeEngine {
    private const val MIN_LEAD_MS = 5L * 60L * 1000L
    private const val FOLLOW_UP_LEAD_MS = 15L * 60L * 1000L
    private const val REFLECTION_LEAD_MS = 45L * 60L * 1000L
    private const val CONVERSATION_RECENT_MS = 24L * 60L * 60L * 1000L
    private const val REMINDER_FOLLOW_UP_WINDOW_MS = 3L * 60L * 60L * 1000L
    private const val MAX_HINT_LENGTH = 64
    private const val MAX_MESSAGE_LENGTH = 260

    private val achievementRegex = Regex(
        """\b(berhasil|lulus|menang|juara|diterima kerja|diterima di|selesai juga|milestone|akhirnya jadi|akhirnya bisa|passed|got the job|promotion|naik jabatan)\b""",
        RegexOption.IGNORE_CASE,
    )
    private val negatedAchievementRegex = Regex(
        """\b(tidak|nggak|ngga|gak|belum|gagal)\s+(berhasil|lulus|menang|juara|diterima|selesai)\b""",
        RegexOption.IGNORE_CASE,
    )

    private data class Candidate(
        val kind: LumiInitiativeKind,
        val reference: String? = null,
        val leadMillis: Long,
    )

    fun plan(
        context: LumiInitiativeContext,
        preferences: LumiPersonalityPreferences,
        zone: ZoneId = ZoneId.systemDefault(),
    ): LumiInitiativePlan? {
        val prefs = preferences.normalized()
        val initiativePrefs = prefs.initiative
        if (!initiativePrefs.enabled) return null

        val now = context.nowMillis
        val nowZdt = Instant.ofEpochMilli(now).atZone(zone)
        val today: LocalDate = nowZdt.toLocalDate()
        val deliveredKindsToday = context.delivered
            .filter {
                val deliveredDate = Instant.ofEpochMilli(it.deliveredAtMillis).atZone(zone).toLocalDate()
                deliveredDate == today
            }
            .map { it.kind }
            .toSet()

        val candidates = buildList {
            context.pendingMilestoneTitle
                ?.takeIf { it.isNotBlank() }
                ?.let { add(Candidate(LumiInitiativeKind.MILESTONE_CELEBRATION, sanitizeHint(it), FOLLOW_UP_LEAD_MS)) }
            context.lastReminderMessage
                ?.takeIf { it.isNotBlank() }
                ?.takeIf {
                    val firedAt = context.lastReminderAtMillis
                    firedAt == null || (now >= firedAt && now - firedAt <= REMINDER_FOLLOW_UP_WINDOW_MS)
                }
                ?.let { add(Candidate(LumiInitiativeKind.REMINDER_FOLLOW_UP, sanitizeHint(it), FOLLOW_UP_LEAD_MS)) }
            if (!context.projectTopic.isNullOrBlank() || context.hasProjectMemory) {
                val topic = context.projectTopic?.takeIf { it.isNotBlank() } ?: "proyek Lumi"
                add(Candidate(LumiInitiativeKind.PROJECT_PROGRESS, sanitizeHint(topic), REFLECTION_LEAD_MS))
            }
            val chatRecent = context.lastChatAtMillis?.let { now >= it && now - it <= CONVERSATION_RECENT_MS } == true
            if (chatRecent) {
                val topic = context.conversationTopic?.takeIf { it.isNotBlank() } ?: "obrolan kita tadi"
                add(Candidate(LumiInitiativeKind.CONVERSATION_CONTINUATION, sanitizeHint(topic), REFLECTION_LEAD_MS))
            }
            if (context.hasRelationshipMemory || context.hasProjectMemory) {
                add(Candidate(LumiInitiativeKind.CONTEXTUAL_GREETING, null, 0L))
            }
            add(Candidate(LumiInitiativeKind.SCHEDULED_GREETING, null, 0L))
        }.distinctBy { it.kind }

        val available = candidates.filter { it.kind !in deliveredKindsToday }
        val effectiveIntervalMs = effectiveIntervalMinutes(initiativePrefs) * 60_000L
        val lastDelivered = context.lastDeliveredAtMillis?.takeIf { it > 0L }
        if (available.isEmpty()) {
            // Everything suitable for today already happened; prepare tomorrow's greeting
            // and still honor quiet hours and the minimum frequency interval.
            val tomorrow = today.plusDays(1)
            val desiredGreeting = atLocalTime(tomorrow, 9 * 60, zone)
            val frequencyEarliest = lastDelivered?.let { it + effectiveIntervalMs }
            var scheduled = maxOf(desiredGreeting, frequencyEarliest ?: desiredGreeting, now + MIN_LEAD_MS)
            scheduled = nextAllowedTime(scheduled, initiativePrefs, zone)
            return buildPlan(
                kind = LumiInitiativeKind.SCHEDULED_GREETING,
                reference = null,
                scheduledAtMillis = scheduled,
                context = context,
                behavior = context.behaviorMode,
                zone = zone,
            )
        }
        val chosen = available.first()
        var desired = now + chosen.leadMillis
        if (chosen.leadMillis == 0L) {
            desired = nextGreetingSlot(nowZdt, zone)
        }

        val frequencyEarliest = lastDelivered?.let { it + effectiveIntervalMs }
        var scheduled = maxOf(desired, frequencyEarliest ?: (now + MIN_LEAD_MS), now + MIN_LEAD_MS)
        scheduled = nextAllowedTime(scheduled, initiativePrefs, zone)
        return buildPlan(chosen.kind, chosen.reference, scheduled, context, context.behaviorMode, zone)
    }

    fun effectiveIntervalMinutes(initiative: LumiInitiativePreferences): Long {
        val base = initiative.frequency.baseIntervalMinutes.toDouble()
        // Lower intensity stretches the interval; higher intensity brings it closer to base.
        val factor = 1.0 + (100 - initiative.intensity.coerceIn(0, 100)) / 100.0
        return (base * factor).toLong().coerceAtLeast(60L)
    }

    fun isQuietTime(
        epochMillis: Long,
        initiative: LumiInitiativePreferences,
        zone: ZoneId = ZoneId.systemDefault(),
    ): Boolean = isMinuteInQuietHours(minuteOfDay(epochMillis, zone), initiative)

    fun isQuietMinute(minuteOfDay: Int, initiative: LumiInitiativePreferences): Boolean =
        isMinuteInQuietHours(minuteOfDay, initiative)

    private fun isMinuteInQuietHours(minuteOfDay: Int, initiative: LumiInitiativePreferences): Boolean {
        val start = initiative.quietHoursStartMinute
        val end = initiative.quietHoursEndMinute
        if (start == end) return false
        return if (start < end) {
            minuteOfDay in start until end
        } else {
            minuteOfDay >= start || minuteOfDay < end
        }
    }

    /** Moves a desired time forward to the first allowed minute after quiet hours. */
    fun nextAllowedTime(
        epochMillis: Long,
        initiative: LumiInitiativePreferences,
        zone: ZoneId = ZoneId.systemDefault(),
    ): Long {
        if (!isQuietTime(epochMillis, initiative, zone)) return epochMillis
        val zdt = Instant.ofEpochMilli(epochMillis).atZone(zone)
        val minute = zdt.hour * 60 + zdt.minute
        val start = initiative.quietHoursStartMinute
        val end = initiative.quietHoursEndMinute
        val endDate = if (start > end && minute >= start) {
            zdt.toLocalDate().plusDays(1)
        } else {
            zdt.toLocalDate()
        }
        return atLocalTime(endDate, end, zone)
    }

    fun isAchievementMemory(text: String): Boolean {
        val normalized = text.trim()
        if (normalized.isBlank()) return false
        if (negatedAchievementRegex.containsMatchIn(normalized)) return false
        return achievementRegex.containsMatchIn(normalized)
    }

    fun deliveredKindsOn(
        delivered: List<LumiDeliveredInitiative>,
        epochMillis: Long,
        zone: ZoneId = ZoneId.systemDefault(),
    ): Set<LumiInitiativeKind> {
        val date = Instant.ofEpochMilli(epochMillis).atZone(zone).toLocalDate()
        return delivered.filter {
            Instant.ofEpochMilli(it.deliveredAtMillis).atZone(zone).toLocalDate() == date
        }.map { it.kind }.toSet()
    }

    fun sanitizeHint(value: String, maxLength: Int = MAX_HINT_LENGTH): String = value
        .replace(Regex("[\\r\\n\\u0000-\\u001f]+"), " ")
        .replace(Regex("\\s+"), " ")
        .replace("<", "‹")
        .replace(">", "›")
        .replace("\"", "'")
        .trim()
        .take(maxLength)
        .trimEnd(' ', '.', ',', ':', ';', '-')

    private fun buildPlan(
        kind: LumiInitiativeKind,
        reference: String?,
        scheduledAtMillis: Long,
        context: LumiInitiativeContext,
        behavior: LumiBehaviorMode,
        zone: ZoneId,
    ): LumiInitiativePlan {
        val date = Instant.ofEpochMilli(scheduledAtMillis).atZone(zone).toLocalDate()
        val eventId = "${kind.name.lowercase(Locale.ROOT)}:$date"
        val message = messageFor(kind, reference, scheduledAtMillis, context, behavior, zone)
        return LumiInitiativePlan(
            kind = kind,
            title = titleFor(kind),
            message = sanitizeHint(message, MAX_MESSAGE_LENGTH),
            scheduledAtMillis = scheduledAtMillis,
            eventId = eventId,
            reference = reference,
        )
    }

    private fun titleFor(kind: LumiInitiativeKind): String = when (kind) {
        LumiInitiativeKind.MILESTONE_CELEBRATION -> "Lumi-chan ♡ Selamat!"
        LumiInitiativeKind.REMINDER_FOLLOW_UP -> "Lumi-chan ♡ Pengingat"
        LumiInitiativeKind.PROJECT_PROGRESS -> "Lumi-chan ♡ Progres"
        LumiInitiativeKind.CONVERSATION_CONTINUATION -> "Lumi-chan ♡ Lanjut ngobrol"
        LumiInitiativeKind.CONTEXTUAL_GREETING,
        LumiInitiativeKind.SCHEDULED_GREETING,
        -> "Lumi-chan ♡ Sapaan"
    }

    private fun messageFor(
        kind: LumiInitiativeKind,
        reference: String?,
        scheduledAtMillis: Long,
        context: LumiInitiativeContext,
        behavior: LumiBehaviorMode,
        zone: ZoneId,
    ): String {
        val zdt = Instant.ofEpochMilli(scheduledAtMillis).atZone(zone)
        val period = greetingPeriod(zdt.hour)
        // Calm mode shares Focus's quieter wording: no exclamations or playful emoji.
        val focusStyle = behavior == LumiBehaviorMode.FOCUS || behavior == LumiBehaviorMode.CALM
        return when (kind) {
            LumiInitiativeKind.MILESTONE_CELEBRATION -> {
                val achievement = reference ?: "pencapaianmu"
                if (focusStyle) {
                    "Ororaiss, Lumi ingat kamu pernah mencatat \"$achievement\". Selamat, ya. Lumi turut bangga atas pencapaian itu."
                } else {
                    "Ororaiss! Lumi ingat kamu pernah bilang \"$achievement\"~ Selamat ya! Lumi turut bangga! 🌟"
                }
            }
            LumiInitiativeKind.REMINDER_FOLLOW_UP -> {
                val reminder = reference ?: "pengingat tadi"
                if (focusStyle) {
                    "Ororaiss, pengingat \"$reminder\" tadi sudah muncul. Semoga semuanya berjalan lancar."
                } else {
                    "Ororaiss~ tadi Lumi sudah mengingatkan soal \"$reminder\". Jangan lupa dikerjakan ya~ Lumi cek sebentar! ♡"
                }
            }
            LumiInitiativeKind.PROJECT_PROGRESS -> {
                val topic = reference ?: "proyek Lumi"
                if (focusStyle) {
                    "Ororaiss, bagaimana progres \"$topic\"? Kalau ada error atau log CI, kirim saja; Lumi bantu analisis."
                } else {
                    "Ororaiss~ masih lanjut \"$topic\"? Gimana progresnya? Lumi penasaran pengen tahu perkembangannya! 🔍"
                }
            }
            LumiInitiativeKind.CONVERSATION_CONTINUATION -> {
                val topic = reference ?: "obrolan kita tadi"
                if (focusStyle) {
                    "Ororaiss, kalau mau lanjut membahas \"$topic\", Lumi siap kapan pun."
                } else {
                    "Ororaiss~ tadi kita sempat ngobrol soal \"$topic\". Mau lanjut cerita? Lumi masih penasaran~ ♡"
                }
            }
            LumiInitiativeKind.CONTEXTUAL_GREETING -> {
                val topic = reference?.takeIf { it.isNotBlank() }
                when {
                    topic != null -> "Ororaiss~ $period! Lumi masih ingat \"$topic\". Gimana kabarnya hari ini? Ada yang mau kita lanjutkan? ✨"
                    context.hasRelationshipMemory -> "Ororaiss~ $period! Lumi kangen ngobrol sama kamu. Gimana harimu? ♡"
                    else -> "Ororaiss~ $period! Semoga harimu menyenangkan. Lumi di sini kalau mau cerita~ ✨"
                }
            }
            LumiInitiativeKind.SCHEDULED_GREETING -> {
                val variant = (((zdt.toLocalDate().toEpochDay() % 3L) + 3L) % 3L).toInt()
                if (focusStyle) {
                    "$period, Ororaiss. Lumi siap kalau kamu mau kerja atau ngobrol."
                } else when (variant) {
                    0 -> "Ororaiss~ $period! Gimana kabarmu hari ini? Lumi udah siap nemenin~ ✨"
                    1 -> "$period, Ororaiss! Hehe~ semoga harimu lancar dan seru. Ada cerita baru?"
                    else -> "Ororaiss~ $period! Lumi di sini, kangen ngobrol sama kamu~ ♡"
                }
            }
        }
    }

    private fun greetingPeriod(hour: Int): String = when (hour) {
        in 4..10 -> "Selamat pagi"
        in 11..14 -> "Selamat siang"
        in 15..17 -> "Selamat sore"
        else -> "Selamat malam"
    }

    private fun nextGreetingSlot(now: ZonedDateTime, zone: ZoneId): Long {
        val minutes = listOf(9 * 60, 14 * 60 + 30, 19 * 60 + 30)
        val today = now.toLocalDate()
        val nowMinute = now.hour * 60 + now.minute
        val nextToday = minutes.firstOrNull { it > nowMinute }
        return if (nextToday != null) {
            atLocalTime(today, nextToday, zone)
        } else {
            atLocalTime(today.plusDays(1), 9 * 60, zone)
        }
    }

    private fun minuteOfDay(epochMillis: Long, zone: ZoneId): Int {
        val zdt = Instant.ofEpochMilli(epochMillis).atZone(zone)
        return zdt.hour * 60 + zdt.minute
    }

    private fun atLocalTime(date: LocalDate, minuteOfDay: Int, zone: ZoneId): Long {
        val hour = (minuteOfDay / 60).coerceIn(0, 23)
        val minute = (minuteOfDay % 60).coerceIn(0, 59)
        return ZonedDateTime.of(date, LocalTime.of(hour, minute), zone).toInstant().toEpochMilli()
    }
}
