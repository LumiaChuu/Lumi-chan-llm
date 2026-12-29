package dev.lumia.lumichan

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class LumiCalmModeAndStyleTest {
    private val prefs = LumiPersonalityPreferences()
    private val zone: ZoneId = ZoneId.of("Asia/Jakarta")

    private fun signals(text: String, lateNight: Boolean = false) = LumiBehaviorEngine.analyze(
        LumiBehaviorContext(userText = text, nowMillis = 10L, lateNight = lateNight),
    )

    private fun context(text: String, lateNight: Boolean = false) =
        LumiBehaviorContext(userText = text, nowMillis = 10L, lateNight = lateNight)

    // ---- detection ----

    @Test
    fun tiredOrStressedMessagesAreDetectedAsDistress() {
        listOf(
            "aku capek banget hari ini",
            "lagi stres sama kerjaan",
            "I feel so anxious right now",
            "pengen nangis rasanya",
            "gak kuat lagi",
            "susah tidur akhir-akhir ini",
        ).forEach { text ->
            assertTrue("expected distress: $text", signals(text).distress)
        }
    }

    @Test
    fun ordinaryTechnicalOrNeutralMessagesAreNotDistress() {
        listOf(
            "tolong lihat log build di github actions",
            "turunkan volume down sedikit",
            "halo Lumi",
            "kenapa langit biru?",
            "download file backup dulu",
        ).forEach { text ->
            assertFalse("unexpected distress: $text", signals(text).distress)
        }
    }

    @Test
    fun celebrationWithATiredWordIsNotTreatedAsDistress() {
        val s = signals("akhirnya berhasil lulus, capek tapi lega")
        assertTrue(s.celebration)
        assertFalse(s.distress)
    }

    // ---- selection ----

    @Test
    fun distressSwitchesToCalmImmediately() {
        val chosen = LumiBehaviorEngine.selectMode(LumiEmotionalState(), signals("aku capek banget"), prefs)
        assertEquals(LumiBehaviorMode.CALM, chosen)
    }

    @Test
    fun distressInsideATechnicalMessageKeepsFocus() {
        val s = signals("capek debug error exception ini")
        assertTrue(s.distress)
        assertTrue(s.technical)
        assertEquals(LumiBehaviorMode.FOCUS, LumiBehaviorEngine.selectMode(LumiEmotionalState(), s, prefs))
    }

    @Test
    fun lateNightAloneOnlyNudgesNeutralChatAfterTheHoldPeriod() {
        val neutral = signals("oke", lateNight = true)
        val fresh = LumiEmotionalState()
        // Not a strong signal: a mode that was just entered is kept.
        assertEquals(LumiBehaviorMode.GENKI, LumiBehaviorEngine.selectMode(fresh, neutral, prefs))
        val settled = fresh.copy(turnsInMode = 2)
        assertEquals(LumiBehaviorMode.CALM, LumiBehaviorEngine.selectMode(settled, neutral, prefs))
    }

    @Test
    fun realSignalsStillOutrankLateNight() {
        val settled = LumiEmotionalState(turnsInMode = 5)
        assertEquals(
            LumiBehaviorMode.CURIOUS,
            LumiBehaviorEngine.selectMode(settled, signals("kenapa langit biru?", lateNight = true), prefs),
        )
        assertEquals(
            LumiBehaviorMode.GENKI,
            LumiBehaviorEngine.selectMode(settled, signals("halo", lateNight = true), prefs),
        )
    }

    @Test
    fun neutralChatNeverPicksCalmWithoutASignal() {
        val settled = LumiEmotionalState(turnsInMode = 9)
        val chosen = LumiBehaviorEngine.selectMode(settled, signals("oke"), prefs)
        assertTrue(chosen != LumiBehaviorMode.CALM)
    }

    @Test
    fun calmFadesOutGraduallyAfterTheUserMovesOn() {
        var state = LumiBehaviorEngine.transition(LumiEmotionalState(), context("aku capek banget"), prefs)
        assertEquals(LumiBehaviorMode.CALM, state.behavior)
        // Two neutral turns keep the gentle tone, the third lets go.
        state = LumiBehaviorEngine.transition(state, context("oke"), prefs)
        assertEquals(LumiBehaviorMode.CALM, state.behavior)
        state = LumiBehaviorEngine.transition(state, context("oke"), prefs)
        assertEquals(LumiBehaviorMode.CALM, state.behavior)
        state = LumiBehaviorEngine.transition(state, context("oke"), prefs)
        assertTrue(state.behavior != LumiBehaviorMode.CALM)
    }

    @Test
    fun calmLowersEnergyAndPlayfulnessWithinValidRanges() {
        val before = LumiEmotionalState(energy = 0.9, playfulness = 0.9)
        val after = LumiBehaviorEngine.transition(before, context("aku capek banget"), prefs)
        assertEquals(LumiBehaviorMode.CALM, after.behavior)
        assertTrue(after.energy < before.energy)
        assertTrue(after.playfulness < before.playfulness)
        listOf(after.energy, after.affection, after.curiosity, after.playfulness, after.focus, after.initiative)
            .forEach { assertTrue(it in 0.0..1.0) }
    }

    @Test
    fun calmStateSurvivesPersistenceRestore() {
        val restored = LumiEmotionalState.restored("CALM", 0.3f, 0.7f, 0.4f, 0.1f, 0.4f, 0.6f, 1, 5L)
        assertEquals(LumiBehaviorMode.CALM, restored.behavior)
    }

    // ---- late-night clock ----

    @Test
    fun lateNightCoversMidnightToBeforeFiveLocalTime() {
        fun at(hour: Int, minute: Int = 0) =
            ZonedDateTime.of(2026, 12, 28, hour, minute, 0, 0, zone).toInstant().toEpochMilli()
        assertTrue(LumiBehaviorEngine.isLateNight(at(0), zone))
        assertTrue(LumiBehaviorEngine.isLateNight(at(2, 30), zone))
        assertTrue(LumiBehaviorEngine.isLateNight(at(4, 59), zone))
        assertFalse(LumiBehaviorEngine.isLateNight(at(5), zone))
        assertFalse(LumiBehaviorEngine.isLateNight(at(12), zone))
        assertFalse(LumiBehaviorEngine.isLateNight(at(23, 59), zone))
        assertFalse(LumiBehaviorEngine.isLateNight(0L, zone))
    }

    // ---- prompt ----

    @Test
    fun calmPromptCarriesGentleGuidanceAndASafetyNote() {
        val prompt = LumiPersonalityPromptBuilder.build(LumiEmotionalState(behavior = LumiBehaviorMode.CALM), prefs)
        assertTrue(prompt.contains("mode=\"calm\""))
        assertTrue(prompt.contains("Tenang"))
        assertTrue(prompt.contains("menyakiti diri sendiri"))
    }

    @Test
    fun speakingStyleAppearsInThePromptOnlyWhenPreferencesAreGiven() {
        val state = LumiEmotionalState()
        val style = LumiSpeakingStyle(LumiFormality.POLITE, LumiEmojiLevel.FEW, LumiReplyLength.SHORT)
        val withStyle = LumiPersonalityPromptBuilder.build(state, prefs.copy(speakingStyle = style))
        assertTrue(withStyle.contains(LumiFormality.POLITE.guidance))
        assertTrue(withStyle.contains(LumiEmojiLevel.FEW.guidance))
        assertTrue(withStyle.contains(LumiReplyLength.SHORT.guidance))

        val withoutPrefs = LumiPersonalityPromptBuilder.build(state, null)
        assertFalse(withoutPrefs.contains("Gaya bicara pilihan"))
    }

    // ---- storage format ----

    @Test
    fun preferencesJsonRoundTripKeepsSpeakingStyle() {
        val original = prefs.copy(
            genkiIntensity = 40,
            speakingStyle = LumiSpeakingStyle(LumiFormality.CASUAL, LumiEmojiLevel.MANY, LumiReplyLength.LONG),
        )
        val decoded = LumiPersonalityJson.decodePreferences(
            JSONObject(LumiPersonalityJson.encodePreferences(original).toString()),
        )
        assertEquals(original.normalized(), decoded)
    }

    @Test
    fun legacyPreferencesWithoutStyleLoadWithDefaults() {
        val legacy = JSONObject()
            .put("genki", 50)
            .put("initiative", JSONObject().put("enabled", false).put("frequency", "RARE"))
        val decoded = LumiPersonalityJson.decodePreferences(legacy)
        assertEquals(50, decoded.genkiIntensity)
        assertEquals(LumiSpeakingStyle(), decoded.speakingStyle)
        assertFalse(decoded.initiative.enabled)
        assertEquals(LumiInitiativeFrequency.RARE, decoded.initiative.frequency)
    }

    @Test
    fun unknownStyleValuesAndOutOfRangeNumbersAreSanitized() {
        val json = JSONObject()
            .put("genki", 999)
            .put("focus", -5)
            .put("style", JSONObject().put("formality", "ROYAL").put("emoji", "MANY").put("length", 7))
        val decoded = LumiPersonalityJson.decodePreferences(json)
        assertEquals(100, decoded.genkiIntensity)
        assertEquals(0, decoded.focusIntensity)
        assertEquals(LumiFormality.NEUTRAL, decoded.speakingStyle.formality)
        assertEquals(LumiEmojiLevel.MANY, decoded.speakingStyle.emoji)
        assertEquals(LumiReplyLength.MEDIUM, decoded.speakingStyle.length)
    }

    @Test
    fun bluntCandorAddsGuidanceAndKeepsCareClauseAndStandardDoesNot() {
        val standard = LumiPersonalityPromptBuilder.speakingStyleInstruction(LumiSpeakingStyle())
        assertTrue(!standard.contains("blak-blakan"))
        val blunt = LumiPersonalityPromptBuilder.speakingStyleInstruction(LumiSpeakingStyle(candor = LumiCandor.BLUNT))
        assertTrue(blunt.contains("blak-blakan"))
        assertTrue(blunt.contains("menyakiti diri"))
        assertTrue(blunt.contains("kata kasar"))
    }

    @Test
    fun candorSurvivesJsonRoundTripAndOldDataDefaultsToStandard() {
        val prefs = LumiPersonalityPreferences(speakingStyle = LumiSpeakingStyle(candor = LumiCandor.BLUNT))
        val decoded = LumiPersonalityJson.decodePreferences(LumiPersonalityJson.encodePreferences(prefs))
        assertEquals(LumiCandor.BLUNT, decoded.speakingStyle.candor)
        val old = LumiPersonalityJson.encodePreferences(prefs)
        old.getJSONObject("style").remove("candor")
        assertEquals(LumiCandor.STANDARD, LumiPersonalityJson.decodePreferences(old).speakingStyle.candor)
    }
}
