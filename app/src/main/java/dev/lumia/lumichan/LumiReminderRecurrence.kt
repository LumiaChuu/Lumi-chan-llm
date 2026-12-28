package dev.lumia.lumichan

import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/** Pure date math for repeating reminders. */
internal object LumiReminderRecurrence {
    /**
     * The first occurrence strictly after [nowMillis], keeping the wall-clock time of
     * [triggerAtMillis] in [zone] (so a 07:00 reminder stays at 07:00 across DST changes).
     * Several missed occurrences, for example after the phone was off for days, collapse
     * into one next occurrence instead of firing repeatedly. Returns null for [ReminderRepeat.NONE].
     */
    fun nextTriggerAfter(
        triggerAtMillis: Long,
        repeat: ReminderRepeat,
        nowMillis: Long,
        zone: ZoneId = ZoneId.systemDefault(),
    ): Long? {
        val stepDays = when (repeat) {
            ReminderRepeat.NONE -> return null
            ReminderRepeat.DAILY -> 1L
            ReminderRepeat.WEEKLY -> 7L
        }
        var next = Instant.ofEpochMilli(triggerAtMillis).atZone(zone).plusDays(stepDays)
        if (next.toInstant().toEpochMilli() <= nowMillis) {
            val today = Instant.ofEpochMilli(nowMillis).atZone(zone).toLocalDate()
            val daysBehind = ChronoUnit.DAYS.between(next.toLocalDate(), today)
            val wholeSteps = daysBehind / stepDays
            if (wholeSteps > 0) next = next.plusDays(wholeSteps * stepDays)
            while (next.toInstant().toEpochMilli() <= nowMillis) {
                next = next.plusDays(stepDays)
            }
        }
        return next.toInstant().toEpochMilli()
    }

    /** Copy of [reminder] moved to its next occurrence after [nowMillis], or null if it does not repeat. */
    fun advance(
        reminder: LumiReminder,
        nowMillis: Long,
        zone: ZoneId = ZoneId.systemDefault(),
    ): LumiReminder? {
        val next = nextTriggerAfter(reminder.triggerAtMillis, reminder.repeat, nowMillis, zone) ?: return null
        return reminder.copy(triggerAtMillis = next, snoozeCount = 0)
    }
}

/** JSON (de)serialization of reminders, shared by app storage and backups. */
internal object ReminderJson {
    const val MAX_MESSAGE_CHARS = 240

    fun encode(reminders: List<LumiReminder>): JSONArray {
        val array = JSONArray()
        reminders.forEach { reminder ->
            array.put(
                JSONObject()
                    .put("id", reminder.id)
                    .put("message", reminder.message.take(MAX_MESSAGE_CHARS))
                    .put("triggerAt", reminder.triggerAtMillis)
                    .put("createdAt", reminder.createdAtMillis)
                    .put("repeat", reminder.repeat.name)
                    .put("snoozes", reminder.snoozeCount),
            )
        }
        return array
    }

    /** Throws on malformed JSON; entries that are individually invalid are skipped. */
    fun decode(array: JSONArray): List<LumiReminder> = buildList {
        for (index in 0 until array.length()) {
            val item = array.optJSONObject(index) ?: continue
            val id = item.optString("id")
            val message = item.optString("message").trim()
            val triggerAt = item.optLong("triggerAt", 0L)
            val createdAt = item.optLong("createdAt", 0L)
            if (id.isNotBlank() && message.isNotBlank() && triggerAt > 0L) {
                add(
                    LumiReminder(
                        id = id,
                        message = message.take(MAX_MESSAGE_CHARS),
                        triggerAtMillis = triggerAt,
                        createdAtMillis = createdAt,
                        repeat = ReminderRepeat.fromStorage(item.optString("repeat")),
                        snoozeCount = item.optInt("snoozes", 0).coerceIn(0, 99),
                    ),
                )
            }
        }
    }.sortedBy { it.triggerAtMillis }
}
