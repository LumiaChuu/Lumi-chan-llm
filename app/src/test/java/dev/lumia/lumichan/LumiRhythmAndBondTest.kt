package dev.lumia.lumichan

import dev.lumia.lumichan.avatar.LumiAvatarExpression
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class LumiRhythmAndBondTest {
    private val zone = ZoneId.of("Asia/Jakarta")
    private fun at(hour: Int) = ZonedDateTime.of(2026, 12, 30, hour, 0, 0, 0, zone).toInstant().toEpochMilli()

    @Test
    fun phasesFollowLocalHour() {
        assertEquals(LumiDayRhythm.Phase.LATE_NIGHT, LumiDayRhythm.phase(at(2), zone))
        assertEquals(LumiDayRhythm.Phase.MORNING, LumiDayRhythm.phase(at(7), zone))
        assertEquals(LumiDayRhythm.Phase.AFTERNOON, LumiDayRhythm.phase(at(14), zone))
        assertEquals(LumiDayRhythm.Phase.EVENING, LumiDayRhythm.phase(at(21), zone))
    }

    @Test
    fun instructionIsWrappedAndDiffersByPhase() {
        val night = LumiDayRhythm.instruction(at(2), zone)
        val morning = LumiDayRhythm.instruction(at(7), zone)
        assertTrue(night.startsWith("<day_rhythm>") && night.endsWith("</day_rhythm>"))
        assertTrue(night != morning)
    }

    @Test
    fun rhythmOnlyMakesNeutralSleepyAtLateNight() {
        assertEquals(LumiAvatarExpression.SLEEPY, LumiDayRhythm.applyRhythm(LumiAvatarExpression.NEUTRAL, at(2), zone))
        assertEquals(LumiAvatarExpression.NEUTRAL, LumiDayRhythm.applyRhythm(LumiAvatarExpression.NEUTRAL, at(14), zone))
        assertEquals(LumiAvatarExpression.HAPPY, LumiDayRhythm.applyRhythm(LumiAvatarExpression.HAPPY, at(2), zone))
    }

    @Test
    fun longAbsenceNeedsThreeDaysAndAKnownLastChat() {
        val now = at(12)
        val day = 24L * 60 * 60 * 1000
        assertTrue(LumiDayRhythm.isLongAbsence(now - 3 * day, now))
        assertFalse(LumiDayRhythm.isLongAbsence(now - 2 * day, now))
        assertFalse(LumiDayRhythm.isLongAbsence(null, now))
        assertFalse(LumiDayRhythm.isLongAbsence(0L, now))
    }

    @Test
    fun contextBuilderAddsRhythmOnlyWhenGiven() {
        assertEquals("halo", LumiContextBuilder.buildUserPrompt("halo", emptyList()))
        val withRhythm = LumiContextBuilder.buildUserPrompt("halo", emptyList(), rhythm = "<day_rhythm>x</day_rhythm>")
        assertTrue(withRhythm.contains("<day_rhythm>x</day_rhythm>"))
        assertTrue(withRhythm.endsWith("PESAN TERBARU:\nhalo"))
    }

    @Test
    fun toneChangesWithCloseness() {
        val tones = listOf(0, 20, 50, 80).map { RelationshipPromptBuilder.toneFor(it) }
        assertEquals(4, tones.toSet().size)
        assertTrue(tones[0].contains("hindari panggilan sayang"))
    }

    @Test
    fun promptIncludesToneAndQuirks() {
        val prompt = RelationshipPromptBuilder.build(RelationshipProfile(closeness = 80))
        assertTrue(prompt.contains("Gaya bicara untuk tahap ini"))
        assertTrue(prompt.contains("Ciri khas Lumi"))
        assertTrue(prompt.contains("sangat dekat"))
    }
}
