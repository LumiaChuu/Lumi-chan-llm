package dev.lumia.lumichan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class LumiAwarenessTest {
    private val zone = ZoneId.of("Asia/Jakarta")
    private fun at(d: Int, h: Int) = ZonedDateTime.of(2026, 12, d, h, 0, 0, 0, zone).toInstant().toEpochMilli()

    @Test
    fun defaultsAreAllOff() {
        assertEquals(AwarenessPrefs(false, false, false), AwarenessPrefs())
    }

    @Test
    fun batteryHintOnlyWhenLowAndNotCharging() {
        assertNull(LumiBatteryHint.hint(50, false))
        assertNull(LumiBatteryHint.hint(5, true))
        assertNull(LumiBatteryHint.hint(-1, false))
        assertTrue(LumiBatteryHint.hint(15, false)!!.contains("15%"))
        assertTrue(LumiBatteryHint.hint(8, false)!!.contains("mengisi daya"))
    }

    @Test
    fun weatherParsingDescriptionAndRounding() {
        val json = """{"current":{"temperature_2m":27.6,"precipitation":1.2,"weather_code":61}}"""
        val info = LumiWeatherHint.parse(json)!!
        assertEquals("hujan", LumiWeatherHint.describe(info.code))
        assertTrue(LumiWeatherHint.isWet(info))
        val hint = LumiWeatherHint.hint(info)
        assertTrue(hint.contains("28°C") && hint.contains("payung"))
        assertNull(LumiWeatherHint.parse("garbage"))
        assertNull(LumiWeatherHint.parse("{}"))
        assertEquals(-6.2, LumiWeatherHint.roundCoord(-6.2349), 1e-9)
        assertEquals(106.8, LumiWeatherHint.roundCoord(106.8456), 1e-9)
        val dry = LumiWeatherHint.parse("""{"current":{"temperature_2m":30.0,"weather_code":0}}""")!!
        assertFalse(LumiWeatherHint.hint(dry).contains("payung"))
    }

    @Test
    fun calendarHintSanitizesLimitsAndFormats() {
        assertNull(LumiCalendarHint.hint(emptyList(), zone))
        val events = listOf(
            LumiCalendarHint.Event("Rapat <tim>\nbaru", at(30, 15), false),
            LumiCalendarHint.Event("Libur", at(30, 0), true),
            LumiCalendarHint.Event("  ", at(30, 9), false),
            LumiCalendarHint.Event("A", at(30, 10), false),
            LumiCalendarHint.Event("B", at(30, 11), false),
            LumiCalendarHint.Event("C", at(30, 12), false),
        )
        val hint = LumiCalendarHint.hint(events, zone)!!
        assertTrue(hint.contains("Rapat ‹tim› baru (15:00)"))
        assertTrue(hint.contains("Libur (seharian)"))
        assertFalse(hint.contains("<tim>"))
        assertFalse(hint.contains("C ("))
    }

    @Test
    fun habitsCountRecentLateNightsOnly() {
        val keys = LumiHabits.windowKeys(at(30, 12), zone)
        assertEquals(7, keys.size)
        assertEquals("20261230", keys.first())
        var days = emptySet<String>()
        days = LumiHabits.record(days, "20261230", keys)
        days = LumiHabits.record(days, "20261229", keys)
        assertFalse(LumiHabits.isNightOwl(days, keys))
        days = LumiHabits.record(days, "20261228", keys)
        assertTrue(LumiHabits.isNightOwl(days, keys))
        // Old days fall out of the window.
        val later = LumiHabits.windowKeys(at(30, 12) + 10L * 24 * 3600 * 1000, zone)
        assertFalse(LumiHabits.isNightOwl(days, later))
        assertTrue(LumiHabits.record(setOf("20200101"), "20261230", keys).none { it == "20200101" })
    }

    @Test
    fun focusFormatting() {
        assertEquals("25:00", LumiFocus.format(1500))
        assertEquals("00:09", LumiFocus.format(9))
        assertEquals("00:00", LumiFocus.format(-4))
        assertNotNull(LumiFocus.startMessage(25))
        assertTrue(LumiFocus.doneMessage(25).contains("25 menit"))
        assertEquals(listOf(15, 25, 45), LumiFocus.PRESET_MINUTES)
    }
}
