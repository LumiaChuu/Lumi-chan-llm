package dev.lumia.lumichan

import dev.lumia.lumichan.avatar.LumiAvatarExpression
import java.time.Instant
import java.time.ZoneId

/** Time-of-day tone hints and the "long absence" rule. Pure and deterministic. */
internal object LumiDayRhythm {
    const val LONG_ABSENCE_MILLIS = 3L * 24 * 60 * 60 * 1000
    const val FLASH_MILLIS = 4_000L

    enum class Phase { MORNING, AFTERNOON, EVENING, LATE_NIGHT }

    fun phase(nowMillis: Long, zone: ZoneId): Phase {
        val hour = Instant.ofEpochMilli(nowMillis).atZone(zone).hour
        return when (hour) {
            in 0..4 -> Phase.LATE_NIGHT
            in 5..10 -> Phase.MORNING
            in 11..17 -> Phase.AFTERNOON
            else -> Phase.EVENING
        }
    }

    fun instruction(nowMillis: Long, zone: ZoneId): String {
        val tone = when (phase(nowMillis, zone)) {
            Phase.MORNING -> "Pagi hari: nada segar dan menyemangati, boleh menanyakan rencana hari ini."
            Phase.AFTERNOON -> "Siang hari: nada ceria dan santai, jaga jawaban tetap ringan."
            Phase.EVENING -> "Malam hari: nada lebih hangat dan tenang, boleh menanyakan bagaimana harinya."
            Phase.LATE_NIGHT -> "Larut malam: nada pelan dan lembut, sedikit mengantuk, ingatkan istirahat dengan halus tanpa menggurui."
        }
        return "<day_rhythm>\n$tone\n</day_rhythm>"
    }

    fun isLongAbsence(lastChatAtMillis: Long?, nowMillis: Long): Boolean =
        lastChatAtMillis != null && lastChatAtMillis > 0L && nowMillis - lastChatAtMillis >= LONG_ABSENCE_MILLIS

    /** Idle neutral face becomes sleepy at late night; emotional faces are never overridden. */
    fun applyRhythm(expression: LumiAvatarExpression, nowMillis: Long, zone: ZoneId): LumiAvatarExpression =
        if (expression == LumiAvatarExpression.NEUTRAL && phase(nowMillis, zone) == Phase.LATE_NIGHT) {
            LumiAvatarExpression.SLEEPY
        } else {
            expression
        }
}
