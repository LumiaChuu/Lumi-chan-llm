package dev.lumia.lumichan

import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LumiInitiativeEngineTest {
    private val zone: ZoneId = ZoneId.of("Asia/Jakarta")
    private val defaultPrefs = LumiPersonalityPreferences()

    private fun at(
        year: Int,
        month: Int,
        day: Int,
        hour: Int,
        minute: Int = 0,
    ): Long = ZonedDateTime.of(year, month, day, hour, minute, 0, 0, zone)
        .toInstant()
        .toEpochMilli()

    private fun minute(amount: Int): Long = amount * 60_000L
    private fun hour(amount: Int): Long = amount * 60L * 60_000L

    @Test
    fun frequencyOptionsKeepRequestedBaseIntervalsWithIntensityScaling() {
        assertEquals(12 * 60, LumiInitiativeFrequency.RARE.baseIntervalMinutes)
        assertEquals(6 * 60, LumiInitiativeFrequency.BALANCED.baseIntervalMinutes)
        assertEquals(3 * 60, LumiInitiativeFrequency.FREQUENT.baseIntervalMinutes)

        fun interval(frequency: LumiInitiativeFrequency, intensity: Int): Long =
            LumiInitiativeEngine.effectiveIntervalMinutes(
                LumiInitiativePreferences(frequency = frequency, intensity = intensity),
            )

        assertEquals(720L, interval(LumiInitiativeFrequency.RARE, 100))
        assertEquals(360L, interval(LumiInitiativeFrequency.BALANCED, 100))
        assertEquals(180L, interval(LumiInitiativeFrequency.FREQUENT, 100))
        assertEquals(468L, interval(LumiInitiativeFrequency.BALANCED, 70))
        assertEquals(720L, interval(LumiInitiativeFrequency.BALANCED, 0))
        assertTrue(
            interval(LumiInitiativeFrequency.BALANCED, 10) >
                interval(LumiInitiativeFrequency.BALANCED, 90),
        )
    }

    @Test
    fun defaultQuietHoursWrapMidnightFromTenPmToSevenAm() {
        val initiative = defaultPrefs.initiative
        assertEquals(22 * 60, initiative.quietHoursStartMinute)
        assertEquals(7 * 60, initiative.quietHoursEndMinute)

        assertTrue(LumiInitiativeEngine.isQuietTime(at(2026, 1, 10, 22, 0), initiative, zone))
        assertTrue(LumiInitiativeEngine.isQuietTime(at(2026, 1, 10, 23, 30), initiative, zone))
        assertTrue(LumiInitiativeEngine.isQuietTime(at(2026, 1, 11, 0, 0), initiative, zone))
        assertTrue(LumiInitiativeEngine.isQuietTime(at(2026, 1, 11, 2, 15), initiative, zone))
        assertTrue(LumiInitiativeEngine.isQuietTime(at(2026, 1, 11, 6, 59), initiative, zone))

        assertFalse(LumiInitiativeEngine.isQuietTime(at(2026, 1, 11, 7, 0), initiative, zone))
        assertFalse(LumiInitiativeEngine.isQuietTime(at(2026, 1, 10, 21, 59), initiative, zone))
        assertFalse(LumiInitiativeEngine.isQuietTime(at(2026, 1, 10, 12, 0), initiative, zone))
    }

    @Test
    fun nextAllowedTimeMovesQuietMomentsToQuietHoursEnd() {
        val initiative = defaultPrefs.initiative

        val lateEvening = at(2026, 1, 10, 23, 30)
        assertEquals(
            at(2026, 1, 11, 7, 0),
            LumiInitiativeEngine.nextAllowedTime(lateEvening, initiative, zone),
        )

        val earlyMorning = at(2026, 1, 11, 2, 15)
        assertEquals(
            at(2026, 1, 11, 7, 0),
            LumiInitiativeEngine.nextAllowedTime(earlyMorning, initiative, zone),
        )

        val daytime = at(2026, 1, 10, 12, 0)
        assertEquals(daytime, LumiInitiativeEngine.nextAllowedTime(daytime, initiative, zone))

        // Equal start/end means quiet hours are disabled.
        val noQuiet = LumiInitiativePreferences(
            quietHoursStartMinute = 12 * 60,
            quietHoursEndMinute = 12 * 60,
        )
        assertFalse(LumiInitiativeEngine.isQuietTime(daytime, noQuiet, zone))
        assertEquals(daytime, LumiInitiativeEngine.nextAllowedTime(daytime, noQuiet, zone))
    }

    @Test
    fun quietHoursFollowTheGivenTimeZone() {
        val lateEveningInJakarta = at(2026, 1, 10, 22, 30)
        assertTrue(
            LumiInitiativeEngine.isQuietTime(
                lateEveningInJakarta,
                defaultPrefs.initiative,
                zone,
            ),
        )
        assertFalse(
            LumiInitiativeEngine.isQuietTime(
                lateEveningInJakarta,
                defaultPrefs.initiative,
                ZoneId.of("UTC"),
            ),
        )
    }

    @Test
    fun disabledInitiativeNeverProducesAPlan() {
        val plan = LumiInitiativeEngine.plan(
            context = LumiInitiativeContext(
                nowMillis = at(2026, 1, 10, 10, 0),
                pendingMilestoneTitle = "Lulus sidang",
            ),
            preferences = LumiPersonalityPreferences(
                initiative = LumiInitiativePreferences(enabled = false),
            ),
            zone = zone,
        )
        assertNull(plan)
    }

    @Test
    fun plansMilestoneCelebrationAndAdaptsMessageToBehaviorMode() {
        val now = at(2026, 1, 10, 10, 0)
        val context = LumiInitiativeContext(
            nowMillis = now,
            pendingMilestoneTitle = "Lulus sidang skripsi",
            behaviorMode = LumiBehaviorMode.FOCUS,
        )

        val focused = LumiInitiativeEngine.plan(context, defaultPrefs, zone)!!
        assertEquals(LumiInitiativeKind.MILESTONE_CELEBRATION, focused.kind)
        assertEquals("milestone_celebration:2026-01-10", focused.eventId)
        assertEquals(now + minute(15), focused.scheduledAtMillis)
        assertTrue(focused.message.contains("Lulus sidang skripsi"))
        assertTrue(focused.message.contains("Selamat, ya."))
        assertFalse(focused.message.contains("🌟"))

        val genki = LumiInitiativeEngine.plan(
            context.copy(behaviorMode = LumiBehaviorMode.GENKI),
            defaultPrefs,
            zone,
        )!!
        assertEquals(LumiInitiativeKind.MILESTONE_CELEBRATION, genki.kind)
        assertTrue(genki.message.contains("Selamat ya!"))
        assertEquals(focused.scheduledAtMillis, genki.scheduledAtMillis)
        assertNotEquals(focused.message, genki.message)
    }

    @Test
    fun todayDeliveredKindIsNotRepeatedOnTheSameDay() {
        val now = at(2026, 1, 10, 10, 0)
        val delivered = listOf(
            LumiDeliveredInitiative(
                eventId = "milestone_celebration:2026-01-10",
                kind = LumiInitiativeKind.MILESTONE_CELEBRATION,
                deliveredAtMillis = at(2026, 1, 10, 9, 30),
            ),
        )

        val plan = LumiInitiativeEngine.plan(
            context = LumiInitiativeContext(
                nowMillis = now,
                pendingMilestoneTitle = "Lulus sidang",
                delivered = delivered,
                lastDeliveredAtMillis = delivered.first().deliveredAtMillis,
            ),
            preferences = LumiPersonalityPreferences(
                initiative = LumiInitiativePreferences(
                    frequency = LumiInitiativeFrequency.FREQUENT,
                    intensity = 100,
                ),
            ),
            zone = zone,
        )!!

        assertNotEquals(LumiInitiativeKind.MILESTONE_CELEBRATION, plan.kind)
        assertEquals(LumiInitiativeKind.SCHEDULED_GREETING, plan.kind)
        assertEquals(at(2026, 1, 10, 14, 30), plan.scheduledAtMillis)
        assertEquals("scheduled_greeting:2026-01-10", plan.eventId)
    }

    @Test
    fun allKindsDeliveredTodayPreparesTomorrowMorningGreeting() {
        val delivered = LumiInitiativeKind.entries.mapIndexed { index, kind ->
            LumiDeliveredInitiative(
                eventId = "${kind.name.lowercase()}:2026-01-10",
                kind = kind,
                deliveredAtMillis = at(2026, 1, 10, 8, index),
            )
        }

        val plan = LumiInitiativeEngine.plan(
            context = LumiInitiativeContext(
                nowMillis = at(2026, 1, 10, 12, 0),
                pendingMilestoneTitle = "Lulus sidang",
                delivered = delivered,
                lastDeliveredAtMillis = delivered.maxOf { it.deliveredAtMillis },
            ),
            preferences = defaultPrefs,
            zone = zone,
        )!!

        assertEquals(LumiInitiativeKind.SCHEDULED_GREETING, plan.kind)
        assertEquals(at(2026, 1, 11, 9, 0), plan.scheduledAtMillis)
        assertEquals("scheduled_greeting:2026-01-11", plan.eventId)
    }

    @Test
    fun allKindsDeliveredPlanStillHonorsQuietHoursAndFrequencySpacing() {
        val delivered = LumiInitiativeKind.entries.mapIndexed { index, kind ->
            LumiDeliveredInitiative(
                eventId = "${kind.name.lowercase()}:2026-01-10",
                kind = kind,
                deliveredAtMillis = at(2026, 1, 10, 10, index),
            )
        }

        val quietPrefs = LumiPersonalityPreferences(
            initiative = LumiInitiativePreferences(
                frequency = LumiInitiativeFrequency.BALANCED,
                intensity = 100,
                quietHoursStartMinute = 19 * 60,
                quietHoursEndMinute = 10 * 60,
            ),
        )
        val quietPlan = LumiInitiativeEngine.plan(
            context = LumiInitiativeContext(
                nowMillis = at(2026, 1, 10, 12, 0),
                pendingMilestoneTitle = "Lulus sidang",
                delivered = delivered,
                lastDeliveredAtMillis = delivered.maxOf { it.deliveredAtMillis },
            ),
            preferences = quietPrefs,
            zone = zone,
        )!!

        // Tomorrow's 09:00 greeting sits inside 19:00-10:00 quiet hours, so it shifts to 10:00.
        assertEquals(LumiInitiativeKind.SCHEDULED_GREETING, quietPlan.kind)
        assertEquals(at(2026, 1, 11, 10, 0), quietPlan.scheduledAtMillis)
        assertFalse(
            LumiInitiativeEngine.isQuietTime(
                quietPlan.scheduledAtMillis,
                quietPrefs.initiative,
                zone,
            ),
        )

        val lateDelivered = LumiInitiativeKind.entries.mapIndexed { index, kind ->
            LumiDeliveredInitiative(
                eventId = "${kind.name.lowercase()}:2026-01-10",
                kind = kind,
                deliveredAtMillis = at(2026, 1, 10, 23, 5 - index),
            )
        }
        val sparsePrefs = LumiPersonalityPreferences(
            initiative = LumiInitiativePreferences(
                frequency = LumiInitiativeFrequency.RARE,
                intensity = 100,
                quietHoursStartMinute = 0,
                quietHoursEndMinute = 0,
            ),
        )
        val spacedPlan = LumiInitiativeEngine.plan(
            context = LumiInitiativeContext(
                nowMillis = at(2026, 1, 10, 23, 30),
                delivered = lateDelivered,
                lastDeliveredAtMillis = lateDelivered.maxOf { it.deliveredAtMillis },
            ),
            preferences = sparsePrefs,
            zone = zone,
        )!!

        // 12-hour Rare spacing pushes tomorrow's 09:00 greeting to 11:05.
        assertEquals(LumiInitiativeKind.SCHEDULED_GREETING, spacedPlan.kind)
        assertEquals(at(2026, 1, 11, 11, 5), spacedPlan.scheduledAtMillis)
        assertEquals("scheduled_greeting:2026-01-11", spacedPlan.eventId)
    }

    @Test
    fun initiativeSpacingRespectsFrequencyAndLastDelivery() {
        val now = at(2026, 1, 10, 10, 0)
        val last = at(2026, 1, 10, 9, 0)
        val delivered = listOf(
            LumiDeliveredInitiative(
                eventId = "scheduled_greeting:2026-01-10",
                kind = LumiInitiativeKind.SCHEDULED_GREETING,
                deliveredAtMillis = last,
            ),
        )

        val plan = LumiInitiativeEngine.plan(
            context = LumiInitiativeContext(
                nowMillis = now,
                delivered = delivered,
                hasProjectMemory = true,
                lastDeliveredAtMillis = last,
            ),
            preferences = LumiPersonalityPreferences(
                initiative = LumiInitiativePreferences(
                    frequency = LumiInitiativeFrequency.BALANCED,
                    intensity = 100,
                ),
            ),
            zone = zone,
        )!!

        assertEquals(LumiInitiativeKind.PROJECT_PROGRESS, plan.kind)
        assertEquals(last + hour(6), plan.scheduledAtMillis)
        assertEquals("project_progress:2026-01-10", plan.eventId)
        assertTrue(plan.message.contains("proyek Lumi"))
    }

    @Test
    fun planNeverSchedulesInsideQuietHours() {
        val now = at(2026, 1, 10, 21, 50)
        val plan = LumiInitiativeEngine.plan(
            context = LumiInitiativeContext(
                nowMillis = now,
                pendingMilestoneTitle = "Lulus sidang",
            ),
            preferences = defaultPrefs,
            zone = zone,
        )!!

        // Desired 22:05 falls in quiet hours, so the plan moves to 07:00 next day.
        assertEquals(at(2026, 1, 11, 7, 0), plan.scheduledAtMillis)
        assertFalse(
            LumiInitiativeEngine.isQuietTime(
                plan.scheduledAtMillis,
                defaultPrefs.initiative,
                zone,
            ),
        )
    }

    @Test
    fun reminderFollowUpIsOfferedOnlyWithinTheRecentWindow() {
        val now = at(2026, 1, 10, 10, 0)
        val recent = LumiInitiativeEngine.plan(
            context = LumiInitiativeContext(
                nowMillis = now,
                lastReminderMessage = "minum obat",
                lastReminderAtMillis = now - hour(1),
            ),
            preferences = defaultPrefs,
            zone = zone,
        )!!
        assertEquals(LumiInitiativeKind.REMINDER_FOLLOW_UP, recent.kind)
        assertTrue(recent.message.contains("minum obat"))
        assertEquals(now + minute(15), recent.scheduledAtMillis)

        val stale = LumiInitiativeEngine.plan(
            context = LumiInitiativeContext(
                nowMillis = now,
                lastReminderMessage = "minum obat",
                lastReminderAtMillis = now - hour(4),
            ),
            preferences = defaultPrefs,
            zone = zone,
        )!!
        assertNotEquals(LumiInitiativeKind.REMINDER_FOLLOW_UP, stale.kind)
        assertEquals(LumiInitiativeKind.SCHEDULED_GREETING, stale.kind)
    }

    @Test
    fun recentConversationAndRelationshipMemorySelectDifferentInitiativeKinds() {
        val now = at(2026, 1, 10, 10, 0)
        val continuation = LumiInitiativeEngine.plan(
            context = LumiInitiativeContext(
                nowMillis = now,
                lastChatAtMillis = now - minute(30),
                conversationTopic = "belajar Kotlin",
            ),
            preferences = defaultPrefs,
            zone = zone,
        )!!
        assertEquals(LumiInitiativeKind.CONVERSATION_CONTINUATION, continuation.kind)
        assertEquals(now + minute(45), continuation.scheduledAtMillis)
        assertTrue(continuation.message.contains("belajar Kotlin"))

        val contextualGreeting = LumiInitiativeEngine.plan(
            context = LumiInitiativeContext(
                nowMillis = now,
                hasRelationshipMemory = true,
                conversationTopic = "belajar Kotlin",
            ),
            preferences = defaultPrefs,
            zone = zone,
        )!!
        assertEquals(LumiInitiativeKind.CONTEXTUAL_GREETING, contextualGreeting.kind)
        assertEquals(at(2026, 1, 10, 14, 30), contextualGreeting.scheduledAtMillis)
        assertTrue(contextualGreeting.message.contains("kangen ngobrol"))
    }

    @Test
    fun scheduledGreetingFollowsLocalGreetingSlotsAndPeriod() {
        val afternoon = LumiInitiativeEngine.plan(
            context = LumiInitiativeContext(nowMillis = at(2026, 1, 10, 10, 0)),
            preferences = defaultPrefs,
            zone = zone,
        )!!
        assertEquals(LumiInitiativeKind.SCHEDULED_GREETING, afternoon.kind)
        assertEquals(at(2026, 1, 10, 14, 30), afternoon.scheduledAtMillis)
        assertTrue(afternoon.message.contains("Selamat siang"))

        val evening = LumiInitiativeEngine.plan(
            context = LumiInitiativeContext(nowMillis = at(2026, 1, 10, 20, 0)),
            preferences = defaultPrefs,
            zone = zone,
        )!!
        assertEquals(at(2026, 1, 11, 9, 0), evening.scheduledAtMillis)
        assertTrue(evening.message.contains("Selamat pagi"))
    }

    @Test
    fun sanitizeHintRemovesMarkupControlsAndTruncates() {
        val sanitized = LumiInitiativeEngine.sanitizeHint(
            "  <b>proyek</b>\n\"Lumi\"\u0000  " + "x".repeat(100),
        )
        assertFalse(sanitized.contains("<"))
        assertFalse(sanitized.contains(">"))
        assertFalse(sanitized.contains("\""))
        assertFalse(sanitized.contains("\n"))
        assertFalse(sanitized.contains("\u0000"))
        assertTrue(sanitized.length <= 64)
        assertEquals("proyek", LumiInitiativeEngine.sanitizeHint("\n proyek...\n"))
    }

    @Test
    fun achievementMemoriesExcludeNegations() {
        assertTrue(LumiInitiativeEngine.isAchievementMemory("Aku berhasil lulus sidang kemarin"))
        assertTrue(LumiInitiativeEngine.isAchievementMemory("akhirnya bisa rilis aplikasi"))
        assertFalse(LumiInitiativeEngine.isAchievementMemory("Aku tidak berhasil lulus"))
        assertFalse(LumiInitiativeEngine.isAchievementMemory("belum menang"))
        assertFalse(LumiInitiativeEngine.isAchievementMemory("gagal menang"))
        assertFalse(LumiInitiativeEngine.isAchievementMemory("hari ini hujan"))
        assertFalse(LumiInitiativeEngine.isAchievementMemory("   "))
    }

    @Test
    fun deliveredKindsAreGroupedByLocalCalendarDay() {
        val delivered = listOf(
            LumiDeliveredInitiative(
                "a",
                LumiInitiativeKind.SCHEDULED_GREETING,
                at(2026, 1, 10, 23, 50),
            ),
            LumiDeliveredInitiative(
                "b",
                LumiInitiativeKind.PROJECT_PROGRESS,
                at(2026, 1, 11, 0, 10),
            ),
        )

        assertEquals(
            setOf(LumiInitiativeKind.SCHEDULED_GREETING),
            LumiInitiativeEngine.deliveredKindsOn(
                delivered,
                at(2026, 1, 10, 12, 0),
                zone,
            ),
        )
        assertEquals(
            setOf(LumiInitiativeKind.PROJECT_PROGRESS),
            LumiInitiativeEngine.deliveredKindsOn(
                delivered,
                at(2026, 1, 11, 12, 0),
                zone,
            ),
        )
    }

    @Test
    fun scheduledGreetingsRotateAcrossConsecutiveDays() {
        val messages = (10..12).map { day ->
            val plan = LumiInitiativeEngine.plan(
                context = LumiInitiativeContext(nowMillis = at(2026, 1, day, 8, 0)),
                preferences = defaultPrefs,
                zone = zone,
            )!!
            assertEquals(LumiInitiativeKind.SCHEDULED_GREETING, plan.kind)
            plan.message
        }

        assertEquals(3, messages.toSet().size)
    }
}
