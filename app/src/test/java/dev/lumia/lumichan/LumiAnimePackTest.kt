package dev.lumia.lumichan

import dev.lumia.lumichan.avatar.LumiAvatarExpression
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class LumiAnimePackTest {
    private val zone = ZoneId.of("Asia/Jakarta")
    private fun at(y: Int, m: Int, d: Int, h: Int = 12) =
        ZonedDateTime.of(y, m, d, h, 0, 0, 0, zone).toInstant().toEpochMilli()

    @Test
    fun levelsFollowThresholds() {
        assertEquals(1, LumiLevel.of(0).index)
        assertEquals("Mulai akrab", LumiLevel.of(15).name)
        assertEquals("Dekat", LumiLevel.of(45).name)
        assertEquals("Sangat dekat", LumiLevel.of(75).name)
        assertEquals(4, LumiLevel.of(100).index)
        assertEquals(0.5f, LumiLevel.of(30).progress, 0.001f)
        assertEquals(0f, LumiLevel.of(-5).progress, 0.001f)
    }

    @Test
    fun pokeEscalatesAndResetsAfterIdle() {
        assertEquals(LumiAvatarExpression.SURPRISED, LumiPoke.reaction(1).expression)
        assertEquals(LumiAvatarExpression.POUTY, LumiPoke.reaction(4).expression)
        assertEquals(LumiAvatarExpression.ANGRY, LumiPoke.reaction(9).expression)
        assertEquals(3, LumiPoke.nextCount(2, 1_000L, 5_000L))
        assertEquals(1, LumiPoke.nextCount(5, 1_000L, 1_000L + LumiPoke.RESET_AFTER_MILLIS + 1))
        assertEquals(1, LumiPoke.nextCount(0, 0L, 5_000L))
    }

    @Test
    fun specialDaysAndMilestones() {
        assertNotNull(LumiSpecialDays.message(at(2026, 12, 31), zone, null))
        assertNotNull(LumiSpecialDays.message(at(2027, 1, 1), zone, null))
        assertNull(LumiSpecialDays.message(at(2027, 3, 3), zone, null))
        val first = at(2026, 12, 20)
        assertEquals(100, LumiSpecialDays.daysTogether(first, at(2027, 3, 30), zone))
        assertTrue(LumiSpecialDays.message(at(2027, 3, 30), zone, first)!!.contains("100 hari"))
        assertNull(LumiSpecialDays.message(at(2027, 3, 31), zone, first))
        assertNull(LumiSpecialDays.daysTogether(at(2027, 5, 1), at(2027, 3, 1), zone))
        assertEquals("20261231", LumiSpecialDays.dayKey(at(2026, 12, 31), zone))
    }

    @Test
    fun collectionRoundTripsAndIgnoresUnknownNames() {
        val set = setOf(LumiAvatarExpression.WINK, LumiAvatarExpression.CRYING)
        assertEquals(set, LumiExpressionCollection.parse(LumiExpressionCollection.serialize(set)))
        assertEquals(setOf(LumiAvatarExpression.HAPPY), LumiExpressionCollection.parse("HAPPY,BOGUS, "))
        assertEquals(emptySet<LumiAvatarExpression>(), LumiExpressionCollection.parse(null))
    }

    @Test
    fun widgetLineIsStablePerDayAndFaceFollowsNight() {
        val a = LumiWidgetContent.lineFor(at(2026, 12, 30, 8), zone)
        assertEquals(a, LumiWidgetContent.lineFor(at(2026, 12, 30, 20), zone))
        assertEquals(LumiAvatarExpression.SLEEPY, LumiWidgetContent.expressionFor(at(2026, 12, 30, 2), zone))
        assertEquals(LumiAvatarExpression.HAPPY, LumiWidgetContent.expressionFor(at(2026, 12, 30, 12), zone))
    }
}
