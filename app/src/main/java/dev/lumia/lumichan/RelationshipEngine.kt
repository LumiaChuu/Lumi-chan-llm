package dev.lumia.lumichan

/** Pure deterministic state transitions; safe to unit-test without Android APIs. */
internal object RelationshipEngine {
    private const val MEANINGFUL_INTERACTION_INCREMENT = 1
    private const val MILESTONE_INCREMENT = 3
    private const val CORRECTION_INCREMENT = 0

    fun apply(
        profile: RelationshipProfile,
        event: RelationshipEvent,
        nowEpochMillis: Long,
    ): RelationshipProfile {
        require(nowEpochMillis >= 0L) { "Timestamp cannot be negative." }

        val updated = when (event) {
            RelationshipEvent.MeaningfulInteraction -> profile.copy(
                closeness = (profile.closeness + MEANINGFUL_INTERACTION_INCREMENT)
                    .coerceAtMost(RelationshipProfile.MAX_CLOSENESS),
                meaningfulInteractions = profile.meaningfulInteractions + 1,
            )
            is RelationshipEvent.MilestoneRecorded -> {
                val existing = profile.milestones.any { it.id == event.milestone.id }
                if (existing) profile
                else profile.copy(
                    closeness = (profile.closeness + MILESTONE_INCREMENT)
                        .coerceAtMost(RelationshipProfile.MAX_CLOSENESS),
                    milestones = (profile.milestones + event.milestone)
                        .takeLast(RelationshipProfile.MAX_MILESTONES),
                )
            }
            RelationshipEvent.UserCorrectedRelationshipContext -> profile.copy(
                closeness = (profile.closeness + CORRECTION_INCREMENT)
                    .coerceIn(RelationshipProfile.MIN_CLOSENESS, RelationshipProfile.MAX_CLOSENESS),
            )
        }

        return updated.copy(updatedAtEpochMillis = maxOf(profile.updatedAtEpochMillis, nowEpochMillis))
    }
}
