package dev.lumia.lumichan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class LumiMorningAndContinuityTest {
    private val utc: ZoneId = ZoneId.of("UTC")
    private val hour = 60L * 60 * 1000

    private fun millis(y: Int, mo: Int, d: Int, h: Int, mi: Int, zone: ZoneId = utc) =
        ZonedDateTime.of(y, mo, d, h, mi, 0, 0, zone).toInstant().toEpochMilli()

    // ---- morning scheduling ----

    @Test
    fun nextTriggerIsTodayWhenTimeIsStillAhead() {
        val now = millis(2026, 3, 10, 5, 30)
        assertEquals(millis(2026, 3, 10, 7, 0), LumiMorningScheduler.nextTriggerMillis(now, 7 * 60, utc))
    }

    @Test
    fun nextTriggerIsTomorrowWhenTimeHasPassedOrIsNow() {
        val after = millis(2026, 3, 10, 7, 30)
        assertEquals(millis(2026, 3, 11, 7, 0), LumiMorningScheduler.nextTriggerMillis(after, 7 * 60, utc))
        val exactly = millis(2026, 3, 10, 7, 0)
        assertEquals(millis(2026, 3, 11, 7, 0), LumiMorningScheduler.nextTriggerMillis(exactly, 7 * 60, utc))
    }

    @Test
    fun nextTriggerKeepsWallClockTimeAcrossDst() {
        val ny = ZoneId.of("America/New_York")
        // US clocks jump forward on 2026-03-08; 07:00 local must stay 07:00 local.
        val saturdayEvening = millis(2026, 3, 7, 20, 0, ny)
        assertEquals(millis(2026, 3, 8, 7, 0, ny), LumiMorningScheduler.nextTriggerMillis(saturdayEvening, 7 * 60, ny))
    }

    @Test
    fun nextTriggerCoercesOutOfRangeMinutes() {
        val now = millis(2026, 3, 10, 0, 0)
        assertEquals(millis(2026, 3, 10, 23, 59), LumiMorningScheduler.nextTriggerMillis(now, 99_999, utc))
    }

    @Test
    fun prefsNormalizeAndFormat() {
        assertEquals(1439, MorningSummaryPrefs(true, 5_000).normalized().minuteOfDay)
        assertEquals(0, MorningSummaryPrefs(true, -5).normalized().minuteOfDay)
        assertEquals("07:00", MorningSummaryPrefs.formatMinute(7 * 60))
        assertEquals("06:05", MorningSummaryPrefs.formatMinute(6 * 60 + 5))
        assertTrue(!MorningSummaryPrefs().enabled)
    }

    // ---- continuity ----

    private val chatAt = millis(2026, 3, 10, 14, 0)

    @Test
    fun noGreetingWhenGapIsShortOrDataMissing() {
        assertNull(LumiContinuity.greeting("lagi bikin aplikasi android", chatAt, chatAt + 2 * hour, utc))
        assertNull(LumiContinuity.greeting(null, chatAt, chatAt + 10 * hour, utc))
        assertNull(LumiContinuity.greeting("   ", chatAt, chatAt + 10 * hour, utc))
        assertNull(LumiContinuity.greeting("lagi bikin aplikasi android", 0L, chatAt + 10 * hour, utc))
    }

    @Test
    fun distressedEndingIsAskedAboutGently() {
        val text = LumiContinuity.greeting("aku capek banget hari ini", chatAt, chatAt + 20 * hour, utc)
        assertNotNull(text)
        assertTrue(text!!.contains("gimana perasaanmu"))
    }

    @Test
    fun lateNightEndingMentionsRest() {
        val lateAt = millis(2026, 3, 10, 2, 0)
        val text = LumiContinuity.greeting("lagi bikin aplikasi android", lateAt, lateAt + 9 * hour, utc)
        assertTrue(text!!.contains("larut malam"))
    }

    @Test
    fun topicGreetingUsesTimeLabel() {
        val topic = "lagi bikin aplikasi android"
        assertTrue(LumiContinuity.greeting(topic, chatAt, chatAt + 5 * hour, utc)!!.startsWith("Tadi kita sempat bahas \"$topic\""))
        assertTrue(LumiContinuity.greeting(topic, chatAt, chatAt + 30 * hour, utc)!!.startsWith("Kemarin kita sempat bahas"))
        assertTrue(LumiContinuity.greeting(topic, chatAt, chatAt + 100 * hour, utc)!!.startsWith("Sudah beberapa hari ya! Terakhir kita sempat bahas"))
    }

    @Test
    fun longTopicIsTruncatedAndCommandsAreNotQuoted() {
        val long = "bikin aplikasi android " + "x".repeat(200)
        val text = LumiContinuity.greeting(long, chatAt, chatAt + 5 * hour, utc)!!
        assertTrue(text.contains("…"))
        assertTrue(text.length < 200)

        val command = LumiContinuity.greeting("Catatan: password wifi rumah", chatAt, chatAt + 5 * hour, utc)!!
        assertTrue(command.startsWith("Selamat datang kembali"))
        assertTrue(!command.contains("wifi"))
    }

    @Test
    fun distressDetectorIgnoresCelebrations() {
        assertTrue(LumiBehaviorEngine.soundsDistressed("aku lelah sekali"))
        assertTrue(!LumiBehaviorEngine.soundsDistressed("hari ini biasa saja"))
    }
}
