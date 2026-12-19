package dev.lumia.lumichan

import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

data class LumiReminder(
    val id: String,
    val message: String,
    val triggerAtMillis: Long,
    val createdAtMillis: Long,
)

/** Commands Lumi can execute safely on the device without an LLM call. */
sealed interface LumiCommand {
    data class Reminder(val triggerAtMillis: Long, val message: String) : LumiCommand
    data class ReminderClarification(val question: String) : LumiCommand
    data class SetAlarm(val triggerAtMillis: Long, val label: String?) : LumiCommand
    data class SetTimer(val durationSeconds: Int, val label: String?) : LumiCommand
    data class OpenApp(val query: String) : LumiCommand
    data class OpenUrl(val url: String) : LumiCommand
    data class WebSearch(val query: String) : LumiCommand
    data class SendSms(val number: String, val body: String) : LumiCommand
    data class Dial(val number: String) : LumiCommand
    data class OpenSettings(val target: String) : LumiCommand
}

internal fun formatReminderTime(
    epochMillis: Long,
    zone: ZoneId = ZoneId.systemDefault(),
): String = try {
    DateTimeFormatter.ofPattern("EEEE, d MMM yyyy · HH:mm", Locale.forLanguageTag("id-ID"))
        .format(Instant.ofEpochMilli(epochMillis).atZone(zone))
} catch (_: Exception) {
    Instant.ofEpochMilli(epochMillis).atZone(zone).toString()
}

/**
 * Deterministic Indonesian/English parser for reminders and useful Android
 * utilities. Unknown or conversational phrases return null so Lumi answers
 * them normally through the model.
 */
internal object LumiCommandParser {
    private const val DAY_MILLIS = 24L * 60L * 60L * 1000L
    private const val MAX_RELATIVE_MILLIS = 365L * DAY_MILLIS
    private const val DEFAULT_REMINDER = "Pengingat dari Lumi"

    private data class TimeMatch(val triggerAtMillis: Long, val range: IntRange)
    private data class DurationMatch(val durationMillis: Long, val range: IntRange)

    private data class AbsolutePattern(
        val regex: Regex,
        val hourGroup: Int,
        val minuteGroup: Int,
        val periodGroups: List<Int>,
        val dateGroups: List<Int>,
    )

    private val relativeRegex = Regex(
        """(?:dalam\s+|in\s+)?(\d+)\s*(detik|dtk|menit|mnt|jam|hari|minggu|seconds?|secs?|minutes?|mins?|hours?|hrs?|days?)\b(?:\s*(\d+)\s*(menit|mnt|minutes?|mins?)\b)?(?:\s*(?:lagi|kemudian|from\s+now))?""",
        RegexOption.IGNORE_CASE,
    )
    private val halfHourRegex = Regex(
        """setengah\s+jam(?:\s+(?:lagi|kemudian))?\b""",
        RegexOption.IGNORE_CASE,
    )
    private val halfMinuteRegex = Regex(
        """setengah\s+menit(?:\s+(?:lagi|kemudian))?\b""",
        RegexOption.IGNORE_CASE,
    )

    private val absolutePatterns = listOf(
        AbsolutePattern(
            regex = Regex(
                """\b(hari\s+ini|besok|lusa|nanti|today|tomorrow)(?:\s+(pagi|siang|sore|malam))?\s*(?:jam|pukul|at)?\s*(\d{1,2})(?:[:.](\d{2}))?\s*(pagi|siang|sore|malam|am|pm)?\b""",
                RegexOption.IGNORE_CASE,
            ),
            hourGroup = 3,
            minuteGroup = 4,
            periodGroups = listOf(2, 5),
            dateGroups = listOf(1),
        ),
        AbsolutePattern(
            regex = Regex(
                """(?:jam|pukul)\s*(\d{1,2})(?:[:.](\d{2}))?\s*(pagi|siang|sore|malam|am|pm)?(?:\s+(hari\s+ini|besok|lusa|today|tomorrow))?\b""",
                RegexOption.IGNORE_CASE,
            ),
            hourGroup = 1,
            minuteGroup = 2,
            periodGroups = listOf(3),
            dateGroups = listOf(4),
        ),
        AbsolutePattern(
            regex = Regex(
                """(?<!\d)(\d{1,2})[:.](\d{2})\s*(pagi|siang|sore|malam|am|pm)?(?:\s+(hari\s+ini|besok|lusa|today|tomorrow))?\b""",
                RegexOption.IGNORE_CASE,
            ),
            hourGroup = 1,
            minuteGroup = 2,
            periodGroups = listOf(3),
            dateGroups = listOf(4),
        ),
        AbsolutePattern(
            regex = Regex(
                """\bat\s+(\d{1,2})(?::(\d{2}))?\s*(am|pm)?(?:\s+(today|tomorrow))?\b""",
                RegexOption.IGNORE_CASE,
            ),
            hourGroup = 1,
            minuteGroup = 2,
            periodGroups = listOf(3),
            dateGroups = listOf(4),
        ),
    )

    private val bareHourRegex = Regex(
        """^\s*(\d{1,2})(?:[:.](\d{2}))?\s*(pagi|siang|sore|malam|am|pm)?\b""",
        RegexOption.IGNORE_CASE,
    )

    private val reminderIntro = Regex(
        """^\s*(?:tolong\s+|please\s+)?(?:ingatkan(?:lah)?(?:\s+(?:aku|saya|gue|gw))?|ingetin(?:\s+(?:aku|saya|gue|gw))?|buat(?:kan)?\s+pengingat(?:\s+untuk)?|pengingat(?:\s+untuk)?|remind\s+me|set\s+(?:a\s+)?reminder)\b[\s,:;\-]*""",
        RegexOption.IGNORE_CASE,
    )
    private val alarmIntro = Regex(
        """^\s*(?:tolong\s+|please\s+)?(?:pasang(?:kan)?|set|buat(?:kan)?|bikin|nyalakan|aktifkan)?\s*alarm\b[\s,:;\-]*""",
        RegexOption.IGNORE_CASE,
    )
    private val timerIntro = Regex(
        """^\s*(?:tolong\s+|please\s+)?(?:pasang(?:kan)?|set|buat(?:kan)?|bikin|mulai|jalankan|nyalakan)?\s*timer\b[\s,:;\-]*""",
        RegexOption.IGNORE_CASE,
    )
    private val smsRegex = Regex(
        """^\s*(?:tolong\s+|please\s+)?(?:kirim(?:kan)?|buat(?:kan)?|tulis(?:kan)?)\s+(?:sms|pesan(?:\s+singkat)?)(?:\s+ke)?\s+(?:nomor\s+)?(\+?\d[\d\s\-]{5,}\d)\s*[,:;\-]?\s*(?:isi(?:nya)?|berisi|dengan)?\s*(.+)\z""",
        RegexOption.IGNORE_CASE,
    )
    private val smsEnglishRegex = Regex(
        """^\s*(?:please\s+)?send\s+(?:an?\s+)?(?:sms|text)(?:\s+message)?\s+to\s+(\+?\d[\d\s\-]{5,}\d)\s*[,:;\-]?\s*(?:saying|with|:)?\s*(.+)\z""",
        RegexOption.IGNORE_CASE,
    )
    private val dialRegex = Regex(
        """^\s*(?:tolong\s+|please\s+)?(?:telepon|telpon|panggil|dial|buka\s+dialer(?:\s+untuk)?)\s+(?:nomor\s+)?(\+?\d[\d\s\-]{5,}\d)\s*[.!?]*\s*\z""",
        RegexOption.IGNORE_CASE,
    )
    private val searchRegexes = listOf(
        Regex(
            """^\s*(?:tolong\s+|please\s+)?(?:cari(?:kan)?|search)\s+(?:di\s+)?(?:google|internet)\s+(.+)\z""",
            RegexOption.IGNORE_CASE,
        ),
        Regex(
            """^\s*(?:tolong\s+|please\s+)?google\s+(.+)\z""",
            RegexOption.IGNORE_CASE,
        ),
    )
    private val urlRegex = Regex(
        """^\s*(?:tolong\s+|please\s+)?buka(?:kan)?\s+(?:tautan\s+|link\s+|url\s+|website\s+|situs\s+)?(https?://\S+|(?:www\.)?[a-z0-9][a-z0-9-]*(?:\.[a-z0-9-]+)+(?:/\S*)?)\s*[.!?]*\s*\z""",
        RegexOption.IGNORE_CASE,
    )
    private val settingsOpenRegex = Regex(
        """^\s*(?:tolong\s+|please\s+)?buka(?:kan)?\s+(?:menu\s+|pengaturan\s+|setelan\s+|settings\s+)?(wifi|wi-fi|bluetooth|suara|sound|layar|display|lokasi|location|baterai|battery|pengaturan|setelan|settings)\s*\z""",
        RegexOption.IGNORE_CASE,
    )
    private val explicitAppRegex = Regex(
        """^\s*(?:tolong\s+|please\s+)?buka(?:kan)?\s+aplikasi\s+(.+)\z""",
        RegexOption.IGNORE_CASE,
    )
    private val openAnythingRegex = Regex(
        """^\s*(?:tolong\s+|please\s+)?buka(?:kan)?\s+(.+)\z""",
        RegexOption.IGNORE_CASE,
    )
    private val connectorPrefixRegex = Regex(
        """^(?:untuk|buat|agar|supaya|bahwa|ya|yaa|dong|deh|sih|to|about|tentang|that|please|tolong)\b[\s,:;\-]*""",
        RegexOption.IGNORE_CASE,
    )
    private val trailingPolitenessRegex = Regex(
        """\s+(?:ya|yaa|dong|deh|please|tolong)\s*[.!?]*\z""",
        RegexOption.IGNORE_CASE,
    )

    fun parse(
        text: String,
        nowMillis: Long,
        zone: ZoneId = ZoneId.systemDefault(),
    ): LumiCommand? {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return null
        return parseReminder(trimmed, nowMillis, zone)
            ?: parseAlarm(trimmed, nowMillis, zone)
            ?: parseTimer(trimmed, nowMillis)
            ?: parseSms(trimmed)
            ?: parseDial(trimmed)
            ?: parseSearch(trimmed)
            ?: parseOpen(trimmed)
    }

    private fun parseReminder(text: String, nowMillis: Long, zone: ZoneId): LumiCommand? {
        val intro = reminderIntro.find(text)?.takeIf { it.range.first == 0 } ?: return null
        val remainder = text.substring(intro.range.last + 1).trim()
        if (remainder.isEmpty()) {
            return LumiCommand.ReminderClarification(reminderClarification())
        }
        val time = parseTime(remainder, nowMillis, zone, allowBareHour = false)
            ?: return LumiCommand.ReminderClarification(reminderClarification())
        val message = remainingText(remainder, time.range).ifBlank { DEFAULT_REMINDER }
        return LumiCommand.Reminder(
            triggerAtMillis = time.triggerAtMillis,
            message = message.take(MAX_MESSAGE_LENGTH),
        )
    }

    private fun parseAlarm(text: String, nowMillis: Long, zone: ZoneId): LumiCommand? {
        val intro = alarmIntro.find(text)?.takeIf { it.range.first == 0 } ?: return null
        val remainder = text.substring(intro.range.last + 1).trim()
        if (remainder.isEmpty()) return null
        parseRelative(remainder)?.let { relative ->
            if (relative.durationMillis <= 0L) return null
            val seconds = relative.durationMillis / 1000L
            if (seconds > Int.MAX_VALUE.toLong()) return null
            val label = remainingText(remainder, relative.range).ifBlank { null }
            return LumiCommand.SetTimer(seconds.toInt(), label?.take(MAX_MESSAGE_LENGTH))
        }
        val time = parseTime(remainder, nowMillis, zone, allowBareHour = true) ?: return null
        val label = remainingText(remainder, time.range).ifBlank { null }
        return LumiCommand.SetAlarm(time.triggerAtMillis, label?.take(MAX_MESSAGE_LENGTH))
    }

    private fun parseTimer(text: String, nowMillis: Long): LumiCommand? {
        val intro = timerIntro.find(text)?.takeIf { it.range.first == 0 } ?: return null
        val remainder = text.substring(intro.range.last + 1).trim()
        if (remainder.isEmpty()) return null
        val relative = parseRelative(remainder) ?: return null
        if (relative.durationMillis <= 0L) return null
        val seconds = relative.durationMillis / 1000L
        if (seconds > Int.MAX_VALUE.toLong()) return null
        val label = remainingText(remainder, relative.range).ifBlank { null }
        return LumiCommand.SetTimer(seconds.toInt(), label?.take(MAX_MESSAGE_LENGTH))
    }

    private fun parseSms(text: String): LumiCommand? {
        val match = smsRegex.matchEntire(text) ?: smsEnglishRegex.matchEntire(text) ?: return null
        val number = normalizePhone(match.groupValues[1])
        val body = match.groupValues[2].trim()
        if (number.isBlank() || body.isBlank()) return null
        return LumiCommand.SendSms(number, body.take(MAX_MESSAGE_LENGTH))
    }

    private fun parseDial(text: String): LumiCommand? {
        val match = dialRegex.matchEntire(text) ?: return null
        val number = normalizePhone(match.groupValues[1])
        if (number.isBlank()) return null
        return LumiCommand.Dial(number)
    }

    private fun parseSearch(text: String): LumiCommand? {
        val query = searchRegexes.firstNotNullOfOrNull { regex ->
            regex.matchEntire(text)?.groupValues?.getOrNull(1)?.trim()?.takeIf { it.isNotBlank() }
        } ?: return null
        return LumiCommand.WebSearch(query.take(MAX_MESSAGE_LENGTH))
    }

    private fun parseOpen(text: String): LumiCommand? {
        urlRegex.matchEntire(text)?.let { match ->
            val raw = match.groupValues[1].trim().trimEnd('.', ',', '!', '?')
            if (raw.isNotBlank()) {
                val url = if (raw.startsWith("http://", ignoreCase = true) ||
                    raw.startsWith("https://", ignoreCase = true)
                ) {
                    raw
                } else {
                    "https://$raw"
                }
                return LumiCommand.OpenUrl(url)
            }
        }

        settingsOpenRegex.matchEntire(text)?.let { match ->
            val target = when (match.groupValues[1].lowercase(Locale.ROOT)) {
                "wi-fi" -> "wifi"
                "sound" -> "suara"
                "display" -> "layar"
                "location" -> "lokasi"
                "battery" -> "baterai"
                "pengaturan", "setelan", "settings" -> "pengaturan"
                else -> match.groupValues[1].lowercase(Locale.ROOT)
            }
            return LumiCommand.OpenSettings(target)
        }

        explicitAppRegex.matchEntire(text)?.let { match ->
            val query = match.groupValues[1]
                .replace(trailingPolitenessRegex, "")
                .trim()
                .trim('"', '\'', '.', ',', '!', '?')
            if (query.isNotBlank()) return LumiCommand.OpenApp(query.take(MAX_MESSAGE_LENGTH))
        }

        openAnythingRegex.matchEntire(text)?.let { match ->
            val candidate = match.groupValues[1]
                .replace(trailingPolitenessRegex, "")
                .trim()
                .trim('"', '\'', '.', ',', '!', '?')
            if (LumiAppCatalog.isKnown(candidate)) {
                return LumiCommand.OpenApp(candidate.take(MAX_MESSAGE_LENGTH))
            }
        }
        return null
    }

    private fun parseTime(
        text: String,
        nowMillis: Long,
        zone: ZoneId,
        allowBareHour: Boolean,
    ): TimeMatch? {
        for (pattern in absolutePatterns) {
            val match = pattern.regex.find(text) ?: continue
            val hour = match.groupValues[pattern.hourGroup].toIntOrNull() ?: continue
            val minute = match.groupValues[pattern.minuteGroup].toIntOrNull() ?: 0
            val period = pattern.periodGroups
                .asSequence()
                .map { match.groupValues.getOrNull(it).orEmpty() }
                .firstOrNull { it.isNotBlank() }
            val dateWord = pattern.dateGroups
                .asSequence()
                .map { match.groupValues.getOrNull(it).orEmpty() }
                .firstOrNull { it.isNotBlank() }
            val trigger = absoluteTrigger(nowMillis, zone, hour, minute, period, dateWord) ?: continue
            return TimeMatch(trigger, match.range)
        }

        parseRelative(text)?.let { relative ->
            return TimeMatch(nowMillis + relative.durationMillis, relative.range)
        }

        if (allowBareHour) {
            val match = bareHourRegex.find(text) ?: return null
            val hour = match.groupValues[1].toIntOrNull() ?: return null
            val minute = match.groupValues[2].toIntOrNull() ?: 0
            val period = match.groupValues[3].takeIf { it.isNotBlank() }
            val trigger = absoluteTrigger(nowMillis, zone, hour, minute, period, dateWordRaw = null)
                ?: return null
            return TimeMatch(trigger, match.range)
        }
        return null
    }

    private fun absoluteTrigger(
        nowMillis: Long,
        zone: ZoneId,
        rawHour: Int,
        minute: Int,
        periodRaw: String?,
        dateWordRaw: String?,
    ): Long? {
        if (rawHour !in 0..23 || minute !in 0..59) return null
        val now = Instant.ofEpochMilli(nowMillis).atZone(zone)
        val dateWord = dateWordRaw?.lowercase(Locale.ROOT)?.replace(Regex("""\s+"""), " ")
        val offsetDays = when (dateWord) {
            "besok", "tomorrow" -> 1L
            "lusa" -> 2L
            else -> 0L
        }
        var hour = rawHour
        when (periodRaw?.lowercase(Locale.ROOT)) {
            "pagi" -> if (hour == 12) hour = 0
            "siang", "sore" -> if (hour in 1..11) hour += 12
            "malam" -> hour = if (hour == 12) 0 else if (hour in 1..11) hour + 12 else hour
            "am" -> if (hour == 12) hour = 0
            "pm" -> if (hour in 1..11) hour += 12
            else -> Unit
        }

        val baseDate = now.toLocalDate().plusDays(offsetDays)
        val base = ZonedDateTime.of(baseDate, LocalTime.of(hour, minute), zone)
        val candidates = buildList {
            add(base)
            // Without an explicit period, a small hour may mean morning or evening.
            if (periodRaw.isNullOrBlank() && rawHour in 1..11) {
                add(base.plusHours(12))
            }
        }
        return candidates
            .map { it.toInstant().toEpochMilli() }
            .filter { it > nowMillis }
            .minOrNull()
            ?: base.plusDays(1).toInstant().toEpochMilli()
    }

    private fun parseRelative(text: String): DurationMatch? {
        halfHourRegex.find(text)?.let { return DurationMatch(30L * 60L * 1000L, it.range) }
        halfMinuteRegex.find(text)?.let { return DurationMatch(30L * 1000L, it.range) }
        val match = relativeRegex.find(text) ?: return null
        val amount = match.groupValues[1].toLongOrNull() ?: return null
        val unitMillis = unitToMillis(match.groupValues[2]) ?: return null
        var total = safeMultiply(amount, unitMillis) ?: return null
        val extraAmount = match.groupValues.getOrNull(3)?.toLongOrNull()
        val extraUnit = match.groupValues.getOrNull(4)?.takeIf { it.isNotBlank() }
            ?.let(::unitToMillis)
        if (extraAmount != null && extraUnit != null) {
            total = safeAdd(total, safeMultiply(extraAmount, extraUnit) ?: return null) ?: return null
        }
        if (total <= 0L) return null
        // Avoid absurd schedules such as overflowing years.
        if (total > MAX_RELATIVE_MILLIS) return null
        return DurationMatch(total, match.range)
    }

    private fun unitToMillis(unit: String): Long? = when (unit.lowercase(Locale.ROOT)) {
        "detik", "dtk", "second", "seconds", "sec", "secs" -> 1_000L
        "menit", "mnt", "minute", "minutes", "min", "mins" -> 60_000L
        "jam", "hour", "hours", "hr", "hrs" -> 60L * 60L * 1000L
        "hari", "day", "days" -> DAY_MILLIS
        "minggu" -> 7L * DAY_MILLIS
        else -> null
    }

    private fun safeMultiply(a: Long, b: Long): Long? {
        if (a == 0L || b == 0L) return 0L
        if (a > Long.MAX_VALUE / b) return null
        return a * b
    }

    private fun safeAdd(a: Long, b: Long): Long? {
        if (a > Long.MAX_VALUE - b) return null
        return a + b
    }

    private fun remainingText(source: String, timeRange: IntRange): String {
        if (timeRange.first !in source.indices || timeRange.last !in source.indices) {
            return source.trim()
        }
        var cleaned = source.removeRange(timeRange.first, timeRange.last + 1)
        cleaned = cleaned.replace(Regex("""\s+"""), " ").trim(' ', ',', '.', ':', ';', '-', '!', '?')
        while (true) {
            val next = cleaned.replace(connectorPrefixRegex, "")
                .trim(' ', ',', '.', ':', ';', '-', '!', '?')
            if (next == cleaned) break
            cleaned = next
        }
        return cleaned.trim(' ', ',', '.', ':', ';', '-', '!', '?')
    }

    private fun normalizePhone(value: String): String {
        val trimmed = value.trim()
        val hasPlus = trimmed.startsWith("+")
        val digits = trimmed.filter(Char::isDigit)
        return if (hasPlus) "+$digits" else digits
    }

    private fun reminderClarification(): String =
        "Kapan aku harus mengingatkanmu? Contoh: \"ingatkan aku 10 menit lagi untuk minum obat\" atau \"ingatkan aku besok jam 7 pagi untuk bangun\"."

    private const val MAX_MESSAGE_LENGTH = 240
}
