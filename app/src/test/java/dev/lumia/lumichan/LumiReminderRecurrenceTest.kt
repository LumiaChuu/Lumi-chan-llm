package dev.lumia.lumichan

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.ZoneId
import java.time.ZonedDateTime

class LumiReminderRecurrenceTest {
    private val zone: ZoneId = ZoneId.of("Asia/Jakarta")

    private fun at(year: Int = 2026, month: Int = 12, day: Int, hour: Int = 7, minute: Int = 0): Long =
        ZonedDateTime.of(year, month, day, hour, minute, 0, 0, zone).toInstant().toEpochMilli()

    private fun parse(text: String, now: Long = at(day = 19, hour = 10)) =
        LumiCommandParser.parse(text, now, zone)

    // ---- parser ----

    @Test
    fun dailyReminderKeepsClockTimeAndMessage() {
        // 2026-12-19 is a Saturday; 10:00 is after 07:00, so the first run is tomorrow.
        val command = parse("ingatkan aku setiap hari jam 7 pagi untuk minum vitamin")
        assertEquals(
            LumiCommand.Reminder(at(day = 20), "minum vitamin", ReminderRepeat.DAILY),
            command,
        )
    }

    @Test
    fun dailyPeriodPhraseIsRewrittenIntoAClockTime() {
        val command = parse("ingatkan aku setiap malam jam 9 untuk tidur") as LumiCommand.Reminder
        assertEquals(ReminderRepeat.DAILY, command.repeat)
        assertEquals(at(day = 19, hour = 21), command.triggerAtMillis)
        assertEquals("tidur", command.message)
    }

    @Test
    fun weeklyOnNamedDayAlignsToThatWeekday() {
        // Saturday 2026-12-19 10:00 -> next Monday is 2026-12-21.
        val command = parse("ingatkan aku setiap senin jam 8 pagi untuk rapat") as LumiCommand.Reminder
        assertEquals(ReminderRepeat.WEEKLY, command.repeat)
        assertEquals(at(day = 21, hour = 8), command.triggerAtMillis)
        assertEquals("rapat", command.message)
        assertEquals(DayOfWeek.MONDAY, java.time.Instant.ofEpochMilli(command.triggerAtMillis).atZone(zone).dayOfWeek)
    }

    @Test
    fun weeklyOnTodayWeekdayBeforeTheTimeKeepsToday() {
        // Saturday 09:00 asks for "setiap sabtu jam 10": today 10:00 is still ahead.
        val command = parse("ingatkan aku setiap sabtu jam 10 untuk olahraga", at(day = 19, hour = 9)) as LumiCommand.Reminder
        assertEquals(at(day = 19, hour = 10), command.triggerAtMillis)
    }

    @Test
    fun weeklyOnTodayWeekdayAfterTheTimeMovesToNextWeek() {
        val command = parse("ingatkan aku setiap sabtu jam 8 pagi untuk olahraga") as LumiCommand.Reminder
        assertEquals(at(day = 26, hour = 8), command.triggerAtMillis)
    }

    @Test
    fun hariMingguMeansSundayButBareMingguMeansWeek() {
        val sunday = parse("ingatkan aku setiap hari minggu jam 8 pagi untuk ibadah") as LumiCommand.Reminder
        assertEquals(DayOfWeek.SUNDAY, java.time.Instant.ofEpochMilli(sunday.triggerAtMillis).atZone(zone).dayOfWeek)
        assertEquals("ibadah", sunday.message)

        val week = parse("ingatkan aku setiap minggu jam 8 pagi untuk cuci baju") as LumiCommand.Reminder
        assertEquals(ReminderRepeat.WEEKLY, week.repeat)
        assertEquals("cuci baju", week.message)
    }

    @Test
    fun englishRepeatPhrasesWork() {
        val daily = parse("remind me every day at 7 am to stretch") as LumiCommand.Reminder
        assertEquals(ReminderRepeat.DAILY, daily.repeat)
        assertEquals(at(day = 20), daily.triggerAtMillis)

        val weekly = parse("remind me every friday at 6 pm to call mom") as LumiCommand.Reminder
        assertEquals(ReminderRepeat.WEEKLY, weekly.repeat)
        assertEquals(DayOfWeek.FRIDAY, java.time.Instant.ofEpochMilli(weekly.triggerAtMillis).atZone(zone).dayOfWeek)
    }

    @Test
    fun repeatWithoutAClockTimeAsksForClarification() {
        assertTrue(parse("ingatkan aku setiap hari untuk minum") is LumiCommand.ReminderClarification)
        assertTrue(parse("ingatkan aku setiap hari 10 menit lagi") is LumiCommand.ReminderClarification)
    }

    @Test
    fun intervalRepeatsAreRefusedInsteadOfSilentlyBecomingOneShot() {
        val command = parse("ingatkan aku setiap 2 jam untuk minum air")
        assertTrue(command is LumiCommand.ReminderClarification)
    }

    @Test
    fun plainReminderStillDoesNotRepeat() {
        val now = at(day = 19, hour = 10)
        val command = parse("ingatkan aku besok jam 7 pagi untuk bangun", now) as LumiCommand.Reminder
        assertEquals(ReminderRepeat.NONE, command.repeat)
    }

    // ---- recurrence math ----

    @Test
    fun dailyAdvancesToTomorrowAtTheSameWallClockTime() {
        val next = LumiReminderRecurrence.nextTriggerAfter(at(day = 20), ReminderRepeat.DAILY, at(day = 20, minute = 1), zone)
        assertEquals(at(day = 21), next)
    }

    @Test
    fun weeklyAdvancesBySevenDays() {
        val next = LumiReminderRecurrence.nextTriggerAfter(at(day = 21), ReminderRepeat.WEEKLY, at(day = 21, minute = 1), zone)
        assertEquals(at(day = 28), next)
    }

    @Test
    fun missedOccurrencesCollapseIntoOneNextRun() {
        // Phone was off for ten days; only the next future occurrence is returned.
        val now = at(day = 30, hour = 12)
        val next = LumiReminderRecurrence.nextTriggerAfter(at(day = 20), ReminderRepeat.DAILY, now, zone)
        assertEquals(at(year = 2026, month = 12, day = 31), next)
        assertTrue(next!! > now)
    }

    @Test
    fun missedWeeklyOccurrencesKeepTheWeekday() {
        val now = at(year = 2027, month = 2, day = 3, hour = 12)
        val first = at(day = 21, hour = 8) // Monday
        val next = LumiReminderRecurrence.nextTriggerAfter(first, ReminderRepeat.WEEKLY, now, zone)!!
        val local = java.time.Instant.ofEpochMilli(next).atZone(zone)
        assertEquals(DayOfWeek.MONDAY, local.dayOfWeek)
        assertEquals(8, local.hour)
        assertTrue(next > now)
        assertTrue(next - now <= 7L * 24 * 3600 * 1000)
    }

    @Test
    fun wallClockTimeSurvivesDaylightSavingChange() {
        val newYork = ZoneId.of("America/New_York")
        fun ny(month: Int, day: Int, hour: Int) =
            ZonedDateTime.of(2026, month, day, hour, 0, 0, 0, newYork).toInstant().toEpochMilli()
        // US DST starts 2026-03-08: 07:00 on Mar 7 -> 07:00 on Mar 8, not 06:00 or 08:00.
        val next = LumiReminderRecurrence.nextTriggerAfter(ny(3, 7, 7), ReminderRepeat.DAILY, ny(3, 7, 8), newYork)
        assertEquals(ny(3, 8, 7), next)
    }

    @Test
    fun oneShotReminderHasNoNextTrigger() {
        assertNull(LumiReminderRecurrence.nextTriggerAfter(at(day = 20), ReminderRepeat.NONE, at(day = 21), zone))
        val reminder = LumiReminder("a", "m", at(day = 20), 0L)
        assertNull(LumiReminderRecurrence.advance(reminder, at(day = 21), zone))
    }

    @Test
    fun advanceResetsSnoozeCountAndKeepsIdentity() {
        val reminder = LumiReminder("id1", "vitamin", at(day = 20), 5L, ReminderRepeat.DAILY, snoozeCount = 3)
        val next = LumiReminderRecurrence.advance(reminder, at(day = 20, minute = 5), zone)!!
        assertEquals("id1", next.id)
        assertEquals("vitamin", next.message)
        assertEquals(0, next.snoozeCount)
        assertEquals(at(day = 21), next.triggerAtMillis)
    }

    // ---- storage format ----

    @Test
    fun jsonRoundTripKeepsRepeatAndSnoozeCount() {
        val reminders = listOf(
            LumiReminder("b", "later", at(day = 22), 2L, ReminderRepeat.WEEKLY, 2),
            LumiReminder("a", "sooner", at(day = 20), 1L),
        )
        val decoded = ReminderJson.decode(JSONArray(ReminderJson.encode(reminders).toString()))
        assertEquals(listOf("a", "b"), decoded.map { it.id }) // sorted by trigger time
        assertEquals(ReminderRepeat.WEEKLY, decoded[1].repeat)
        assertEquals(2, decoded[1].snoozeCount)
        assertEquals(ReminderRepeat.NONE, decoded[0].repeat)
    }

    @Test
    fun legacyRecordsWithoutRepeatFieldsLoadAsOneShot() {
        val legacy = JSONArray().put(
            JSONObject().put("id", "x").put("message", "old").put("triggerAt", 123L).put("createdAt", 1L),
        )
        val decoded = ReminderJson.decode(legacy).single()
        assertEquals(ReminderRepeat.NONE, decoded.repeat)
        assertEquals(0, decoded.snoozeCount)
    }

    @Test
    fun unknownRepeatValueAndInvalidEntriesAreHandledSafely() {
        val array = JSONArray()
            .put(JSONObject().put("id", "ok").put("message", "m").put("triggerAt", 5L).put("repeat", "YEARLY"))
            .put(JSONObject().put("id", "").put("message", "m").put("triggerAt", 5L))
            .put(JSONObject().put("id", "nomsg").put("message", "  ").put("triggerAt", 5L))
            .put(JSONObject().put("id", "notime").put("message", "m").put("triggerAt", 0L))
            .put("not an object")
            .put(JSONObject().put("id", "big").put("message", "m").put("triggerAt", 6L).put("snoozes", 5000))
        val decoded = ReminderJson.decode(array)
        assertEquals(listOf("ok", "big"), decoded.map { it.id })
        assertEquals(ReminderRepeat.NONE, decoded[0].repeat)
        assertEquals(99, decoded[1].snoozeCount)
    }

    @Test
    fun scheduleTextDescribesRepeatRules() {
        val daily = LumiReminder("1", "m", at(day = 20), 0L, ReminderRepeat.DAILY)
        assertTrue(formatReminderSchedule(daily, zone).startsWith("Setiap hari pukul 07:00"))
        val weekly = LumiReminder("2", "m", at(day = 21, hour = 8), 0L, ReminderRepeat.WEEKLY)
        assertTrue(formatReminderSchedule(weekly, zone).startsWith("Setiap Senin pukul 08:00"))
        val once = LumiReminder("3", "m", at(day = 21, hour = 8), 0L)
        assertEquals(formatReminderTime(once.triggerAtMillis, zone), formatReminderSchedule(once, zone))
    }
}
