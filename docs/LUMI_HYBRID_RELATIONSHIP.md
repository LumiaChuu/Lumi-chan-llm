# Lumi Hybrid Relationship

## Product decision

- Relationship: Hybrid Relationship (close companion + virtual romantic partner).
- Interaction behavior: Lumi may take initiative when context makes it useful.
- Memory: relationship history and meaningful milestones persist across app restarts.

## Implemented in 0.7.0

1. Pure Kotlin domain model and deterministic progression engine (`RelationshipProfile`, `RelationshipEngine`) with existing unit tests.
2. Encrypted persistence via `LumiRelationshipStore` (AES-256-GCM, Android Keystore, `AtomicFile`, app-private `lumi_relationship.enc`).
3. Prompt integration: `LumiContextBuilder` adds a bounded `<relationship_context>` block ahead of behavior, mood, and memory. It states closeness, meaningful interaction count, and recent milestones, and forbids inventing memories.
4. Four-category relationship memory in the existing encrypted memory store (`Personal`, `Episodic`, `Relationship`, `Contextual`) with legacy category migration (`Preferensi` → Personal, `Proyek` → Contextual), category-aware lexical retrieval, and explicit update/dedupe/delete/forget flows.
5. Proactive initiative scheduler built on `AlarmManager` + `BroadcastReceiver` (no background service): scheduled/contextual greetings, reminder follow-up, project progress, conversation continuation, and milestone celebration, with persisted plan/delivery state, quiet hours, frequency, permission checks, boot/time/timezone re-arming, and duplicate prevention.
6. ViewModel wiring: conversation signals update behavior/mood, meaningful interactions and achievement memories update the relationship profile, memory changes refresh relationship milestones and initiative context, and both local and cloud prompts receive the same relationship/behavior context.

## Progression rules

- Message count alone does not increase closeness; only explicit emotional, appreciative, achievement, or memory-sharing signals count (`RelationshipEngine.isMeaningfulInteraction`).
- Meaningful interactions and explicitly recorded milestones are separate events.
- Duplicate milestone IDs are ignored, and at most 40 milestones are kept.
- User corrections never increase closeness.
- Milestone count, title length, and closeness are bounded.
- Relationship context is factual and must not cause Lumi to invent memories or claim biological feelings. Explicit `Ingat:` memories are the only source of remembered personal content.
- Prompt block: `<relationship_context>` (relationship type, closeness stage, meaningful interaction count, recent milestones) followed by `<lumi_behavior>` and existing `<lumi_affect>`/`<user_memory>`.

## Performance and compatibility

- No additional model, network request, embedding model, or inference pass.
- Works with local GGUF and Cloud API providers identically; nothing provider-specific is stored in the profile.
- Existing response filter, persona identity, chat-history format, and user prompt ordering (latest message last) are preserved.
- `LumiRelationshipStore` uses a synchronous DataStore-free encrypted file with `AtomicFile` to avoid extra database dependencies.

## Device verification still required

Unit tests and CI run on JVM/GitHub Actions. On-device verification is required for Android Keystore encryption across relaunches and app updates, profile restoration after process death, and actual notification/alarm timing across reboot, timezone changes, and Doze.
