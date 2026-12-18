package dev.lumia.lumichan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RelationshipEngineTest {
    @Test
    fun ordinaryMeaningfulInteractionProgressesGradually() {
        val initial = RelationshipProfile()
        val updated = RelationshipEngine.apply(
            initial,
            RelationshipEvent.MeaningfulInteraction,
            nowEpochMillis = 100L,
        )

        assertEquals(1, updated.closeness)
        assertEquals(1, updated.meaningfulInteractions)
        assertEquals(100L, updated.updatedAtEpochMillis)
    }

    @Test
    fun duplicateMilestoneDoesNotIncreaseClosenessTwice() {
        val milestone = RelationshipMilestone("m1", "Percakapan pertama", 50L)
        val once = RelationshipEngine.apply(
            RelationshipProfile(),
            RelationshipEvent.MilestoneRecorded(milestone),
            nowEpochMillis = 100L,
        )
        val twice = RelationshipEngine.apply(
            once,
            RelationshipEvent.MilestoneRecorded(milestone),
            nowEpochMillis = 200L,
        )

        assertEquals(3, twice.closeness)
        assertEquals(1, twice.milestones.size)
    }

    @Test
    fun closenessNeverExceedsMaximum() {
        val initial = RelationshipProfile(closeness = 100)
        val updated = RelationshipEngine.apply(
            initial,
            RelationshipEvent.MeaningfulInteraction,
            nowEpochMillis = 10L,
        )

        assertEquals(RelationshipProfile.MAX_CLOSENESS, updated.closeness)
    }

    @Test
    fun userCorrectionDoesNotArtificiallyIncreaseCloseness() {
        val initial = RelationshipProfile(closeness = 40)
        val updated = RelationshipEngine.apply(
            initial,
            RelationshipEvent.UserCorrectedRelationshipContext,
            nowEpochMillis = 10L,
        )

        assertEquals(40, updated.closeness)
    }

    @Test
    fun relationshipPromptIncludesHybridIdentityAndSanitizesMultilineMarkup() {
        val profile = RelationshipProfile(
            closeness = 50,
            meaningfulInteractions = 12,
            milestones = listOf(RelationshipMilestone("m1", "Momen <penting>\nbersama", 1L)),
        )

        val prompt = RelationshipPromptBuilder.build(profile)

        assertTrue(prompt.contains("Hybrid Relationship"))
        assertTrue(prompt.contains("Interaksi bermakna tercatat: 12"))
        assertTrue(prompt.contains("‹penting› bersama"))
        assertFalse(prompt.contains("<penting>"))
        assertTrue(prompt.contains("jangan mengarang kenangan"))
    }
}
