package dev.lumia.lumichan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class LumiPersonalityAndBehaviorTest {

    @Test
    fun defaultPreferencesMatchRequestedBaseline() {
        val prefs = LumiPersonalityPreferences()
        assertEquals(85, prefs.genkiIntensity)
        assertEquals(85, prefs.affectionIntensity)
        assertEquals(75, prefs.curiosityIntensity)
        assertEquals(70, prefs.playfulnessIntensity)
        assertEquals(95, prefs.focusIntensity)

        val initiative = prefs.initiative
        assertTrue(initiative.enabled)
        assertEquals(70, initiative.intensity)
        assertEquals(LumiInitiativeFrequency.BALANCED, initiative.frequency)
        assertEquals(22 * 60, initiative.quietHoursStartMinute)
        assertEquals(7 * 60, initiative.quietHoursEndMinute)
        assertEquals(prefs, prefs.normalized())
    }

    @Test
    fun preferenceConstructorsRejectOutOfRangeValues() {
        assertThrows(IllegalArgumentException::class.java) {
            LumiInitiativePreferences(intensity = 101)
        }
        assertThrows(IllegalArgumentException::class.java) {
            LumiInitiativePreferences(quietHoursStartMinute = -1)
        }
        assertThrows(IllegalArgumentException::class.java) {
            LumiInitiativePreferences(quietHoursEndMinute = 24 * 60)
        }
        assertThrows(IllegalArgumentException::class.java) {
            LumiPersonalityPreferences(genkiIntensity = -1)
        }
        assertThrows(IllegalArgumentException::class.java) {
            LumiPersonalityPreferences(focusIntensity = 150)
        }
    }

    @Test
    fun contextSignalsClassifyTechnicalQuestionAffectionPlayfulAndProject() {
        val now = 1_800_000_000_000L

        val technical = LumiBehaviorEngine.analyze(
            LumiBehaviorContext(userText = "Ada error exception di build Gradle-nya", nowMillis = now)
        )
        assertTrue(technical.technical)
        assertFalse(technical.greeting)

        val smallTalk = LumiBehaviorEngine.analyze(
            LumiBehaviorContext(userText = "Halo Lumi!", nowMillis = now)
        )
        assertTrue(smallTalk.greeting)
        assertFalse(smallTalk.technical)
        assertFalse(smallTalk.question)

        val question = LumiBehaviorEngine.analyze(
            LumiBehaviorContext(userText = "Kenapa build-nya gagal?", nowMillis = now)
        )
        assertTrue(question.question)
        assertTrue(question.technical)

        val affection = LumiBehaviorEngine.analyze(
            LumiBehaviorContext(userText = "aku sayang kamu banget", nowMillis = now)
        )
        assertTrue(affection.affection)

        val playful = LumiBehaviorEngine.analyze(
            LumiBehaviorContext(userText = "wkwk lucu banget", nowMillis = now)
        )
        assertTrue(playful.playful)

        val celebration = LumiBehaviorEngine.analyze(
            LumiBehaviorContext(userText = "akhirnya bisa juga rilis!", nowMillis = now)
        )
        assertTrue(celebration.celebration)

        val project = LumiBehaviorEngine.analyze(
            LumiBehaviorContext(
                userText = "lanjut kerjakan project ini",
                hasProjectMemory = true,
                nowMillis = now,
            )
        )
        assertTrue(project.projectFocus)
    }

    @Test
    fun behaviorSelectionIsDeterministicAndResolvesMixedContextByScore() {
        val prefs = LumiPersonalityPreferences()
        val previous = LumiEmotionalState()
        val mixedSignals = LumiBehaviorEngine.analyze(
            LumiBehaviorContext(
                userText = "sayang, tolong cek error exception di kode ini ya?",
                nowMillis = 10L,
            )
        )
        assertTrue(mixedSignals.technical)
        assertTrue(mixedSignals.question)
        assertTrue(mixedSignals.affection)

        val first = LumiBehaviorEngine.selectMode(previous, mixedSignals, prefs)
        val second = LumiBehaviorEngine.selectMode(previous, mixedSignals, prefs)
        assertEquals(LumiBehaviorMode.FOCUS, first)
        assertEquals(first, second)

        val questionOnly = LumiBehaviorEngine.analyze(
            LumiBehaviorContext(userText = "Kenapa langit biru?", nowMillis = 10L)
        )
        assertEquals(
            LumiBehaviorMode.CURIOUS,
            LumiBehaviorEngine.selectMode(previous, questionOnly, prefs),
        )

        val affectionOnly = LumiBehaviorEngine.analyze(
            LumiBehaviorContext(userText = "aku sayang kamu", nowMillis = 10L)
        )
        assertEquals(
            LumiBehaviorMode.AFFECTION,
            LumiBehaviorEngine.selectMode(previous, affectionOnly, prefs),
        )

        val playfulOnly = LumiBehaviorEngine.analyze(
            LumiBehaviorContext(userText = "wkwk lucu", nowMillis = 10L)
        )
        assertEquals(
            LumiBehaviorMode.GENKI,
            LumiBehaviorEngine.selectMode(previous, playfulOnly, prefs),
        )
    }

    @Test
    fun behaviorModeHoldsForTwoTurnsBeforeAdaptingToNeutralConversation() {
        val prefs = LumiPersonalityPreferences()
        val neutral = LumiBehaviorContext(userText = "oke", nowMillis = 1_000L)

        val afterFirst = LumiBehaviorEngine.transition(
            previous = LumiEmotionalState(
                behavior = LumiBehaviorMode.AFFECTION,
                turnsInMode = 0,
            ),
            context = neutral,
            prefs = prefs,
        )
        assertEquals(LumiBehaviorMode.AFFECTION, afterFirst.behavior)
        assertEquals(1, afterFirst.turnsInMode)

        val afterSecond = LumiBehaviorEngine.transition(
            previous = afterFirst,
            context = neutral.copy(nowMillis = 2_000L),
            prefs = prefs,
        )
        assertEquals(LumiBehaviorMode.AFFECTION, afterSecond.behavior)
        assertEquals(2, afterSecond.turnsInMode)

        val afterThird = LumiBehaviorEngine.transition(
            previous = afterSecond,
            context = neutral.copy(nowMillis = 3_000L),
            prefs = prefs,
        )
        assertEquals(LumiBehaviorMode.GENKI, afterThird.behavior)
        assertEquals(0, afterThird.turnsInMode)
        assertEquals(3_000L, afterThird.updatedAtMillis)

        val afterFourth = LumiBehaviorEngine.transition(
            previous = afterThird,
            context = neutral.copy(nowMillis = 4_000L),
            prefs = prefs,
        )
        assertEquals(LumiBehaviorMode.GENKI, afterFourth.behavior)
        assertEquals(1, afterFourth.turnsInMode)
        assertEquals(4_000L, afterFourth.updatedAtMillis)
    }

    @Test
    fun strongSignalSwitchesImmediatelyEvenInsideMinimumHold() {
        val prefs = LumiPersonalityPreferences()
        val mostlyFocused = LumiEmotionalState(
            behavior = LumiBehaviorMode.GENKI,
            turnsInMode = 0,
        )
        val switched = LumiBehaviorEngine.transition(
            previous = mostlyFocused,
            context = LumiBehaviorContext(
                userText = "tolong debug exception di kode Kotlin ini",
                nowMillis = 500L,
            ),
            prefs = prefs,
        )
        assertEquals(LumiBehaviorMode.FOCUS, switched.behavior)
        assertEquals(0, switched.turnsInMode)
    }

    @Test
    fun emotionalStateTransitionsAreBoundedAndGradual() {
        val extremeLow = LumiEmotionalState(
            behavior = LumiBehaviorMode.GENKI,
            energy = 0.0,
            affection = 0.0,
            curiosity = 0.0,
            playfulness = 0.0,
            focus = 1.0,
            initiative = 0.0,
            turnsInMode = 0,
        )
        val prefs = LumiPersonalityPreferences()
        val next = LumiBehaviorEngine.transition(
            previous = extremeLow,
            context = LumiBehaviorContext(
                userText = "error exception build gagal",
                nowMillis = 100L,
            ),
            prefs = prefs,
        )

        val values = listOf(
            next.energy,
            next.affection,
            next.curiosity,
            next.playfulness,
            next.focus,
            next.initiative,
        )
        assertTrue(values.all { it in 0.0..1.0 })
        assertEquals(0.22, next.energy, 0.000001)
        assertEquals(0.22, next.affection, 0.000001)
        assertEquals(0.22, next.curiosity, 0.000001)
        assertEquals(0.164, next.playfulness, 0.000001)
        assertEquals(0.906, next.focus, 0.000001)
        assertEquals(0.22, next.initiative, 0.000001)
        assertEquals(100L, next.updatedAtMillis)

        var state = extremeLow.copy(behavior = LumiBehaviorMode.FOCUS, focus = 0.0)
        val context = LumiBehaviorContext(
            userText = "wkwk lucu banget",
            nowMillis = 200L,
        )
        repeat(20) {
            val updated = LumiBehaviorEngine.transition(state, context, prefs)
            assertTrue(
                listOf(
                    updated.energy,
                    updated.affection,
                    updated.curiosity,
                    updated.playfulness,
                    updated.focus,
                    updated.initiative,
                ).all { value -> value in 0.0..1.0 },
            )
            state = updated
        }
        assertEquals(LumiBehaviorMode.GENKI, state.behavior)
        assertTrue(state.playfulness > 0.55)
    }

    @Test
    fun disabledInitiativePreferenceLowersInitiativeParameterTarget() {
        val disabled = LumiPersonalityPreferences(
            initiative = LumiInitiativePreferences(enabled = false, intensity = 100),
        )
        val next = LumiBehaviorEngine.transition(
            previous = LumiEmotionalState(initiative = 0.8),
            context = LumiBehaviorContext(userText = "halo", nowMillis = 1L),
            prefs = disabled,
        )
        // Target becomes 0.05, and one smooth step moves down by at most 0.22.
        assertEquals(0.58, next.initiative, 0.000001)
    }

    @Test
    fun emotionalStateRestoreClampsInvalidValuesAndFallsBackToGenki() {
        val restored = LumiEmotionalState.restored(
            behaviorName = "TIDAK_ADA",
            energy = 5f,
            affection = -1f,
            curiosity = Float.NaN,
            playfulness = 0.5f,
            focus = 9f,
            initiative = null,
            turnsInMode = -3,
            updatedAtMillis = -10L,
        )
        assertEquals(LumiBehaviorMode.GENKI, restored.behavior)
        assertEquals(1.0, restored.energy, 0.0)
        assertEquals(0.0, restored.affection, 0.0)
        assertEquals(0.0, restored.curiosity, 0.0)
        assertEquals(0.5, restored.playfulness, 0.0)
        assertEquals(1.0, restored.focus, 0.0)
        assertEquals(0.60, restored.initiative, 0.0001)
        assertEquals(0, restored.turnsInMode)
        assertEquals(0L, restored.updatedAtMillis)

        val known = LumiEmotionalState.restored(
            behaviorName = "FOCUS",
            energy = 0.4f,
            affection = 0.3f,
            curiosity = 0.2f,
            playfulness = 0.1f,
            focus = 0.9f,
            initiative = 0.8f,
            turnsInMode = 4,
            updatedAtMillis = 123L,
        )
        assertEquals(LumiBehaviorMode.FOCUS, known.behavior)
        assertEquals(4, known.turnsInMode)
        assertEquals(123L, known.updatedAtMillis)
        assertEquals(0.9, known.focus, 0.0001)
    }

    @Test
    fun behaviorPromptIsBoundedSafeAndHidesSystemDetailsFromUser() {
        val state = LumiEmotionalState(
            behavior = LumiBehaviorMode.FOCUS,
            energy = 0.42,
            affection = 0.30,
            curiosity = 0.46,
            playfulness = 0.16,
            focus = 0.91,
            initiative = 0.70,
        )
        val prompt = LumiPersonalityPromptBuilder.build(state, LumiPersonalityPreferences())

        assertTrue(prompt.startsWith("<lumi_behavior mode=\"focus\">"))
        assertTrue(prompt.endsWith("</lumi_behavior>"))
        assertEquals(1, Regex("</lumi_behavior>").findAll(prompt).count())
        assertTrue(prompt.contains("Fokus"))
        assertTrue(prompt.contains("Prioritaskan akurasi"))
        assertTrue(prompt.contains("Jangan menyebut nama mode, angka parameter"))
        assertTrue(prompt.contains("Jangan mengarang pengalaman atau perasaan biologis"))
        assertTrue(prompt.contains("genki=85"))
        assertFalse(prompt.contains("adalah AI"))

        val gentle = LumiPersonalityPromptBuilder.build(
            state.copy(behavior = LumiBehaviorMode.AFFECTION),
            null,
        )
        assertTrue(gentle.contains("<lumi_behavior mode=\"affection\">"))
        assertTrue(gentle.contains("Lembut"))
        assertFalse(gentle.contains("genki=85"))
        assertNotEquals(prompt, gentle)
    }

    @Test
    fun contextBuilderInjectsBehaviorRelationshipAndMemoryBeforeLatestMessage() {
        val memory = LumiMemory(
            id = "rel-1",
            category = LumiMemoryCategory.RELATIONSHIP.key,
            content = "Aku nyaman ngobrol sama kamu",
            updatedAt = 1L,
        )
        val profile = RelationshipProfile(
            closeness = 20,
            meaningfulInteractions = 3,
            milestones = listOf(RelationshipMilestone("m1", "Momen kecil", 1L)),
        )
        val result = LumiContextBuilder.buildUserPrompt(
            message = "Halo Lumi!",
            memories = listOf(memory),
            mood = LumiMoodState(
                emotion = LumiEmotion.HAPPY,
                intensity = 60,
                reason = "senang",
                updatedAtMillis = 1L,
            ),
            behavior = LumiEmotionalState(behavior = LumiBehaviorMode.AFFECTION),
            personality = LumiPersonalityPreferences(),
            relationship = profile,
        )

        assertTrue(result.contains("<relationship_context>"))
        assertTrue(result.contains("<lumi_behavior mode=\"affection\">"))
        assertTrue(result.contains("<lumi_affect>"))
        assertTrue(result.contains("<user_memory>"))
        assertTrue(result.contains("[Relationship] Aku nyaman ngobrol sama kamu"))
        assertTrue(result.contains("PESAN TERBARU:"))
        assertTrue(result.endsWith("Halo Lumi!"))
        assertTrue(
            result.indexOf("<relationship_context>") < result.indexOf("<lumi_behavior"),
        )
        assertTrue(
            result.indexOf("<lumi_behavior") < result.indexOf("<lumi_affect>"),
        )
    }
}
