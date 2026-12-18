package dev.lumia.lumichan

/**
 * Persistent domain model for Lumi's hybrid companion/romantic relationship.
 *
 * This model deliberately stores observable interaction history, not claims
 * about human emotions. Persistence is supplied by the repository layer.
 */
internal data class RelationshipProfile(
    val schemaVersion: Int = CURRENT_SCHEMA_VERSION,
    val relationshipType: RelationshipType = RelationshipType.HYBRID,
    val closeness: Int = 0,
    val meaningfulInteractions: Int = 0,
    val milestones: List<RelationshipMilestone> = emptyList(),
    val updatedAtEpochMillis: Long = 0L,
) {
    init {
        require(schemaVersion == CURRENT_SCHEMA_VERSION) { "Unsupported relationship profile version." }
        require(closeness in MIN_CLOSENESS..MAX_CLOSENESS) { "Closeness is out of range." }
        require(meaningfulInteractions >= 0) { "Interaction count cannot be negative." }
        require(milestones.size <= MAX_MILESTONES) { "Too many relationship milestones." }
    }

    companion object {
        const val CURRENT_SCHEMA_VERSION = 1
        const val MIN_CLOSENESS = 0
        const val MAX_CLOSENESS = 100
        const val MAX_MILESTONES = 40
    }
}

internal enum class RelationshipType {
    HYBRID,
}

internal data class RelationshipMilestone(
    val id: String,
    val title: String,
    val occurredAtEpochMillis: Long,
) {
    init {
        require(id.isNotBlank()) { "Milestone id cannot be blank." }
        require(title.isNotBlank()) { "Milestone title cannot be blank." }
        require(title.length <= MAX_TITLE_LENGTH) { "Milestone title is too long." }
    }

    companion object {
        const val MAX_TITLE_LENGTH = 120
    }
}

/** Events are explicit signals; ordinary message volume never increases closeness. */
internal sealed interface RelationshipEvent {
    data object MeaningfulInteraction : RelationshipEvent
    data class MilestoneRecorded(val milestone: RelationshipMilestone) : RelationshipEvent
    data object UserCorrectedRelationshipContext : RelationshipEvent
}
