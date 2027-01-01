package dev.lumia.lumichan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class LumiCommandParserTest {
    private val zone: ZoneId = ZoneId.of("Asia/Jakarta")

    private fun at(
        year: Int = 2026,
        month: Int = 12,
        day: Int = 19,
        hour: Int = 10,
        minute: Int = 0,
    ): Long = ZonedDateTime.of(year, month, day, hour, minute, 0, 0, zone)
        .toInstant()
        .toEpochMilli()

    private fun parse(text: String, nowMillis: Long = at()) =
        LumiCommandParser.parse(text, nowMillis, zone)

    @Test
    fun parsesRelativeReminderWithMessage() {
        val now = at()
        val command = parse("ingatkan aku 10 menit lagi untuk minum obat", now)
        assertEquals(
            LumiCommand.Reminder(
                triggerAtMillis = now + 10L * 60_000L,
                message = "minum obat",
            ),
            command,
        )
    }

    @Test
    fun parsesRelativeReminderWhenTimeFollowsMessage() {
        val now = at()
        val command = parse("ingatkan aku untuk minum obat 10 menit lagi", now)
        assertEquals(
            LumiCommand.Reminder(
                triggerAtMillis = now + 10L * 60_000L,
                message = "minum obat",
            ),
            command,
        )
    }

    @Test
    fun parsesAbsoluteTomorrowReminder() {
        val command = parse("ingatkan aku besok jam 7 pagi untuk bangun")
        assertEquals(
            LumiCommand.Reminder(
                triggerAtMillis = at(day = 20, hour = 7),
                message = "bangun",
            ),
            command,
        )
    }

    @Test
    fun absoluteDateTakesPrecedenceOverDurationInsideMessage() {
        val command = parse("ingatkan aku besok jam 7 pagi untuk olahraga 30 menit")
        assertEquals(
            LumiCommand.Reminder(
                triggerAtMillis = at(day = 20, hour = 7),
                message = "olahraga 30 menit",
            ),
            command,
        )
    }

    @Test
    fun parsesClockReminderLaterToday() {
        val command = parse("ingatkan aku jam 15:30 untuk rapat")
        assertEquals(
            LumiCommand.Reminder(
                triggerAtMillis = at(hour = 15, minute = 30),
                message = "rapat",
            ),
            command,
        )
    }

    @Test
    fun missingTimeAsksForClarificationInsteadOfGuessing() {
        val command = parse("ingatkan aku nanti ya")
        assertTrue(command is LumiCommand.ReminderClarification)
    }

    @Test
    fun blankReminderMessageUsesFriendlyDefault() {
        val now = at()
        val command = parse("ingatkan aku 5 menit lagi", now)
        assertEquals(
            LumiCommand.Reminder(
                triggerAtMillis = now + 5L * 60_000L,
                message = "Pengingat dari Lumi",
            ),
            command,
        )
    }

    @Test
    fun parsesTimerWithLabel() {
        assertEquals(
            LumiCommand.SetTimer(durationSeconds = 300, label = "masak"),
            parse("pasang timer 5 menit untuk masak"),
        )
    }

    @Test
    fun parsesAlarmForNextMorning() {
        val now = at(hour = 5)
        assertEquals(
            LumiCommand.SetAlarm(triggerAtMillis = at(hour = 6), label = null),
            parse("pasang alarm jam 6 pagi", now),
        )
    }

    @Test
    fun relativeAlarmBecomesTimer() {
        val now = at()
        assertEquals(
            LumiCommand.SetTimer(durationSeconds = 600, label = null),
            parse("pasang alarm 10 menit lagi", now),
        )
    }

    @Test
    fun parsesOpenKnownAppAndUrlAndSettings() {
        assertEquals(LumiCommand.OpenApp("whatsapp"), parse("buka whatsapp"))
        assertEquals(
            LumiCommand.OpenUrl("https://example.com/lumi"),
            parse("buka https://example.com/lumi"),
        )
        assertEquals(LumiCommand.OpenSettings("wifi"), parse("buka wifi"))
    }

    @Test
    fun parsesSearchSmsAndDial() {
        assertEquals(LumiCommand.WebSearch("anime terbaik"), parse("cari di google anime terbaik"))
        assertEquals(
            LumiCommand.SendSms(number = "081234567890", body = "halo lumi"),
            parse("kirim sms ke 081234567890 isi halo lumi"),
        )
        assertEquals(LumiCommand.Dial("081234567890"), parse("telepon 081234567890"))
    }

    @Test
    fun parsesMapSearchAndNavigationRequests() {
        assertEquals(LumiCommand.MapSearch("Monas", navigate = false), parse("buka maps ke Monas"))
        assertEquals(LumiCommand.MapSearch("Stasiun Depok Baru", navigate = true), parse("navigasi ke Stasiun Depok Baru"))
        assertEquals(LumiCommand.MapSearch("Bandung", navigate = true), parse("rute ke Bandung"))
    }

    @Test
    fun parsesEmailDraftWithoutSendingIt() {
        assertEquals(
            LumiCommand.EmailDraft(
                address = "test@example.com",
                subject = "Halo",
                body = "Apa kabar?",
            ),
            parse("buat email ke test@example.com subjek Halo isi Apa kabar?"),
        )
        assertEquals(
            LumiCommand.EmailDraft("test@example.com", "", ""),
            parse("buat email ke test@example.com"),
        )
    }

    @Test
    fun conversationalTextIsNotTreatedAsACommand() {
        assertNull(parse("halo Lumi, apa kabar hari ini?"))
        assertNull(parse("ceritakan dong tentang dirimu"))
        assertNull(parse("buka pikiranmu tentang hal itu"))
    }
}
