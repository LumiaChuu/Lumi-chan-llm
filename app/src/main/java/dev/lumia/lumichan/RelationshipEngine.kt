package dev.lumia.lumichan

/** Pure deterministic state transitions; safe to unit-test without Android APIs. */
internal object RelationshipEngine {
    private const val MEANINGFUL_INTERACTION_INCREMENT = 1
    private const val MILESTONE_INCREMENT = 3
    private const val CORRECTION_INCREMENT = 0

    private val meaningfulSignal = Regex(
        """\b(?:terima\s+kasih|makasih|thanks|thank\s+you|sayang(?:\s+kamu)?|kangen|rindu|cinta(?:\s+kamu)?|aku\s+(?:nyaman|percaya|sedih|capek|lelah|khawatir|takut|bahagia|bangga)|berhasil|lulus|menang|akhirnya\s+(?:bisa|jadi)|peluk(?:an)?|maaf(?:kan)?\s+aku)\b|\bingat(?:lah)?(?:\s+bahwa)?\s*:""",
        RegexOption.IGNORE_CASE,
    )
    private val negatedAchievementSignal = Regex(
        """\b(?:tidak|nggak|ngga|gak|belum)\s+(?:berhasil|lulus|menang)(?:\s+(?:berhasil|lulus|menang))?|\bgagal\s+(?:berhasil|lulus|menang)\b""",
        RegexOption.IGNORE_CASE,
    )

    /**
     * Message volume alone never counts; only explicit emotional, appreciative,
     * achievement, or memory-sharing signals count as meaningful interactions.
     */
    fun isMeaningfulInteraction(text: String): Boolean {
        val trimmed = text.trim()
        if (trimmed.length < 3) return false
        val withoutNegatedAchievements = negatedAchievementSignal.replace(trimmed, " ")
        return meaningfulSignal.containsMatchIn(withoutNegatedAchievements)
    }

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
