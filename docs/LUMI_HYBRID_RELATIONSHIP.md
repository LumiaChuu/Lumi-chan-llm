# Lumi Hybrid Relationship

## Product decision

- Relationship: Hybrid Relationship (close companion + virtual romantic partner).
- Interaction behavior: Lumi may take initiative when context makes it useful.
- Memory: relationship history and meaningful milestones should persist across app restarts.

## Implementation stages

1. Relationship domain model and deterministic progression engine.
2. Encrypted persistence and schema migration.
3. Prompt integration with bounded relationship context.
4. Initiative scheduler for relevant follow-ups while the app is active.
5. Optional Android notifications using WorkManager, controlled by an explicit local preference.
6. Device-level persistence and behavior verification.

## Current implementation scope

The first stage introduces a pure Kotlin profile model, event-based progression, and a compact prompt-context builder. It does not yet persist the profile or connect it to inference. This separation keeps the first change small and testable.

## Progression rules

- Message count alone does not increase closeness.
- Meaningful interactions and explicitly recorded milestones are separate events.
- Duplicate milestone IDs are ignored.
- User corrections never increase closeness.
- Milestone count, title length, and closeness are bounded.
- Relationship context is factual and must not cause Lumi to invent memories or claim human feelings.

## Performance and compatibility

- No additional model, network request, embedding model, or inference pass.
- The existing Gemma GGUF, llama.cpp runtime, response filter, and chat-history format are unchanged.
- Prompt integration must remain compact to avoid worsening first-message latency.

## Verification still required

Unit tests must pass in CI. Persistence, app relaunch restoration, and real-device behavior must be verified on the target Android device before this stage is considered complete.
