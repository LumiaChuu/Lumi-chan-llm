package dev.lumia.lumichan

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class LumiNotesTest {
    private val utc: ZoneId = ZoneId.of("UTC")
    private val now = ZonedDateTime.of(2026, 3, 10, 8, 0, 0, 0, utc).toInstant().toEpochMilli()
    private val hour = 60L * 60 * 1000

    private fun at(hours: Long) = now + hours * hour

    private fun reminder(id: String, message: String, triggerAt: Long, snoozes: Int = 0) = LumiReminder(
        id = id,
        message = message,
        triggerAtMillis = triggerAt,
        createdAtMillis = 1L,
        snoozeCount = snoozes,
    )

    // ---- parser ----

    @Test
    fun noteCommandIsParsed() {
        assertEquals(LumiCommand.Note("beli susu besok"), LumiCommandParser.parse("Catatan: beli susu besok", now, utc))
        assertEquals(LumiCommand.Note("ide judul"), LumiCommandParser.parse("catat: ide judul", now, utc))
    }

    @Test
    fun noteKeepsLineBreaksAndWinsOverReminderWording() {
        assertEquals(LumiCommand.Note("a\nb"), LumiCommandParser.parse("Catatan: a\nb", now, utc))
        val command = LumiCommandParser.parse("catatan: ingatkan aku jam 5 sore beli roti", now, utc)
        assertTrue(command is LumiCommand.Note)
    }

    @Test
    fun emptyOrColonlessNoteIsNotANote() {
        assertFalse(LumiCommandParser.parse("catatan:", now, utc) is LumiCommand.Note)
        assertFalse(LumiCommandParser.parse("catatan penting hari ini", now, utc) is LumiCommand.Note)
    }

    @Test
    fun summaryCommandIsParsed() {
        assertEquals(LumiCommand.DailySummary, LumiCommandParser.parse("ringkasan hari ini", now, utc))
        assertEquals(LumiCommand.DailySummary, LumiCommandParser.parse("Agenda pagi!", now, utc))
        assertEquals(LumiCommand.DailySummary, LumiCommandParser.parse("tolong rangkuman hari ini", now, utc))
        assertFalse(LumiCommandParser.parse("ringkasan buku ini", now, utc) is LumiCommand.DailySummary)
    }

    // ---- NoteJson ----

    @Test
    fun cleanTrimsCapsAndRejectsBlank() {
        assertNull(NoteJson.clean("   \u0000 \t  "))
        assertEquals("halo dunia", NoteJson.clean("  halo \u0001\u0001 dunia  "))
        assertEquals(NoteJson.MAX_TEXT_CHARS, NoteJson.clean("x".repeat(5_000))!!.length)
    }

    @Test
    fun jsonRoundTripKeepsFieldsNewestFirst() {
        val notes = listOf(
            LumiNote("a", "lama", 10L),
            LumiNote("b", "baru", 20L, shared = true),
        )
        val decoded = NoteJson.decode(NoteJson.encode(notes))
        assertEquals(listOf("b", "a"), decoded.map { it.id })
        assertTrue(decoded.first().shared)
        assertFalse(decoded.last().shared)
    }

    @Test
    fun decodeSkipsInvalidEntriesAndCaps() {
        val array = JSONArray()
            .put(JSONObject().put("id", "").put("text", "tanpa id"))
            .put(JSONObject().put("id", "kosong").put("text", "   "))
            .put("bukan objek")
        repeat(130) { array.put(JSONObject().put("id", "n$it").put("text", "t$it").put("createdAt", it.toLong())) }
        val decoded = NoteJson.decode(array)
        assertEquals(NoteJson.MAX_NOTES, decoded.size)
        assertEquals("n129", decoded.first().id)
        assertTrue(decoded.none { it.id == "" || it.id == "kosong" })
    }

    // ---- summary ----

    @Test
    fun summaryListsOnlyRemainingRemindersOfToday() {
        val text = LumiDailySummary.build(
            reminders = listOf(
                reminder("1", "minum obat", at(1)),
                reminder("2", "olahraga", at(10)),
                reminder("3", "sudah lewat", at(-1)),
                reminder("4", "besok saja", at(30)),
            ),
            noteCount = 0,
            nowMillis = now,
            zone = utc,
        )
        assertTrue(text.contains("2 pengingat"))
        assertTrue(text.contains("• 09:00 — minum obat"))
        assertTrue(text.contains("• 18:00 — olahraga"))
        assertFalse(text.contains("sudah lewat"))
        assertFalse(text.contains("besok saja"))
        assertFalse(text.contains("catatan"))
    }

    @Test
    fun summaryHandlesEmptyDayAndMentionsNotes() {
        val text = LumiDailySummary.build(emptyList(), noteCount = 2, nowMillis = now, zone = utc)
        assertTrue(text.contains("belum ada pengingat"))
        assertTrue(text.contains("2 catatan"))
    }

    @Test
    fun summaryGentlyMentionsOftenPostponedReminders() {
        val text = LumiDailySummary.build(
            reminders = listOf(reminder("1", "tugas", at(48), snoozes = LumiReminderNudge.THRESHOLD)),
            noteCount = 0,
            nowMillis = now,
            zone = utc,
        )
        assertTrue(text.contains("\"tugas\""))
        assertTrue(text.contains("dicicil"))
    }

    // ---- nudge ----

    @Test
    fun nudgeAppearsOnlyAfterRepeatedPostponing() {
        assertNull(LumiReminderNudge.suffix(0))
        assertNull(LumiReminderNudge.suffix(2))
        assertTrue(LumiReminderNudge.suffix(3)!!.contains("3 kali"))
        assertNotNull(LumiReminderNudge.suffix(5))
        assertTrue(LumiReminderNudge.suffix(5)!!.contains("5 menit"))
    }
}
