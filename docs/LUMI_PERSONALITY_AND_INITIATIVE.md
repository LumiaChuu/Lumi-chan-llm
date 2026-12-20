# Lumi dynamic personality & initiative (0.7.0)

This layer adds deterministic behavior selection, a simulated emotional state, four-category relationship memory, and Android-native proactive initiatives without changing the core promise: the model is Lumi's voice, while the app controls behavior state and timing. It works identically for local GGUF and Cloud API modes.

## Behavior modes

The app analyzes each user message and state snapshot deterministically (`LumiBehaviorEngine`), then selects exactly one internal behavior mode:

| Mode | Focus of expression |
|---|---|
| Focus (`FOCUS`) | Calm, accurate, concise technical help; fewer emojis and less small talk |
| Curious (`CURIOUS`) | Exploratory, analytical, asks relevant follow-up questions |
| Affection (`AFFECTION`) | Gentle, warm, attentive, lightly playful; never manipulative or guilt-inducing |
| Genki (`GENKI`) | Cheerful, energetic, expressive, spontaneous |

- Selection is driven by explicit signals (technical/code wording, questions, affection, jokes/playfulness, greetings, celebrations, project memory), mood-derived signals, and user preference weights. Ties prefer Focus > Curious > Affection > Genki.
- Strong signals switch immediately. Otherwise a mode is held for at least two turns (`MODE_HOLD_TURNS = 2`) before adapting to the highest-scoring mode, preventing rapid oscillation. Last turn's emotional parameters are deliberately not fed back into mode scores, so a mode cannot keep itself selected forever on neutral messages; the held turns still converge smoothly toward the selected mode's targets.
- The selected mode never changes Lumi's identity. It adds a compact private `<lumi_behavior mode="...">` prompt block to each model turn, after existing relationship context and before mood guidance/memory/latest message. The prompt tells the model not to mention mode names, parameter values, or system internals.

## Simulated emotional state

`LumiEmotionalState` stores six bounded parameters in `0.0–1.0`: `energy`, `affection`, `curiosity`, `playfulness`, `focus`, and `initiative`, plus the current mode, turns in mode, and timestamp.

- Transitions are smooth: each turn moves any parameter by at most `0.22` toward a mode/mood/preference-derived target, then clamps to `[0, 1]` and rounds to three decimals.
- State is persisted synchronously in app-private SharedPreferences (`lumi_personality`) so it survives restarts and can be read by broadcast receivers without launching the UI.
- The state is a behavioral control simulation. Prompts require Lumi to express it through tone and reactions and forbid claiming biological feelings or fabricated experiences.

## User settings (Kepribadian chip)

The **Kepribadian** dialog exposes sliders and controls for all requested values; defaults are 85% Genki, 85% Affection, 75% Curiosity, 70% Playfulness, 95% Focus, 70% Initiative intensity, frequency **Seimbang (Balanced)**, initiative notifications enabled, and quiet hours 22:00–07:00. Values can be set to 0–100; frequency choices are Jarang (12 h), Seimbang (6 h), and Sering (3 h).

`effectiveIntervalMinutes` scales the frequency base by `1 + (100 - intensity) / 100`, so lower intensity stretches the minimum gap between initiatives. Quiet hours wrap across midnight and can be disabled by setting equal start/end hours.

## Four-category relationship memory

`LumiMemoryCategory` maps stored memories into Personal, Episodic, Relationship, and Contextual. Legacy categories are migrated safely on load/save (`Preferensi` → Personal, `Proyek` → Contextual). Only explicit `Ingat:`/`Remember:` messages create memories; classification is deterministic keyword logic (`LumiMemoryClassifier`), sensitive data remains filtered, duplicates are merged by normalized content in `upsert`, and entries can be forgotten individually or in bulk. Retrieval is bounded lexical scoring with a category boost based on query intent.

The aggregate relationship profile (closeness, meaningful interaction count, milestones) is stored separately in encrypted `lumi_relationship.enc` via `LumiRelationshipStore` (AES-256-GCM + Android Keystore, `AtomicFile`). Message volume alone never increments closeness: only explicit emotional, appreciative, achievement, or memory-sharing signals count (`RelationshipEngine.isMeaningfulInteraction`). Explicit achievement memories also record a milestone (at most one per memory id). Prompt context is added through `<relationship_context>` and explicitly forbids inventing memories.

## Proactive initiative system (no background service)

`LumiInitiativeEngine` plans at most one pending initiative using `AlarmManager` and a manifest-registered `BroadcastReceiver`; there is no long-running background process, WorkManager worker, or background LLM call.

Six initiative kinds are supported: scheduled greeting, contextual greeting, reminder follow-up (within 3 hours of a reminder firing), project progress/reply prompt, conversation continuation, and milestone celebration. Messages are deterministic Indonesian templates styled by the current behavior mode (Focus style is more concise), sanitized and length-bounded.

Scheduling rules:

- Only scheduled when initiative is enabled **and** notification permission/app notifications are available.
- Frequency minimum spacing uses the persisted last delivery time and effective interval.
- Default quiet hours 22:00–07:00 are enforced both when planning (moves to the end of quiet hours in the local timezone) and again in the receiver before posting.
- Duplicate prevention uses persisted delivered markers (`kind:localDate` event IDs, last 60 kept); a kind already delivered today is skipped.
- If all kinds were already delivered today, the next plan is tomorrow's 09:00 greeting in the active timezone, shifted past quiet hours and the minimum frequency interval if needed.
- The pending plan and delivery history are persisted in app-private SharedPreferences (`lumi_initiative`).
- The existing exported boot receiver covers boot/update and clock changes: `BOOT_COMPLETED` and `MY_PACKAGE_REPLACED` re-arm the persisted pending plan (or notify a recent missed one within 6 hours), while `TIME_SET` and `TIMEZONE_CHANGED` recompute the next plan from persisted context in the new local time/timezone so greeting slots, quiet hours, and frequency spacing stay accurate.
- Disabling initiative or losing notification permission cancels the pending alarm and clears the pending plan; re-enabling / granting permission triggers recomputation from persisted context. A delivery is only marked as delivered if posting actually succeeds; otherwise the next plan is recomputed.
- If stored personality preferences, behavior state, initiative snapshot, pending plan, or delivered markers cannot be read, the scheduler/receiver logs a diagnostic event and skips writes/delivery instead of falling back to defaults that could overwrite data or bypass disabled/quiet-hour settings. A later refresh succeeds automatically once the store is readable again.

Notifications use a dedicated high-importance channel **Inisiatif Lumi** (`lumi_initiative`), separate from the reminder channel. The receiver never posts without `POST_NOTIFICATIONS` and app notification enablement.

## Verification

JVM unit tests cover defaults and bounds, deterministic mode selection and hold/strong-signal transitions, emotional-state bounds/restore/rounding, prompt guidance hygiene, memory category migration/classification/forgetting/dedupe/retrieval, relationship interaction gating, frequency scaling, quiet hours and timezone handling, every initiative kind, reminder follow-up window, per-day dedupe, frequency spacing, all-kinds-delivered quiet-hour shifting, and sanitization.

CI builds the debug APK and runs unit tests. Real-device verification is still required for AlarmManager timing, reboot/timezone receivers, notification channel behavior, permission prompts, and upgrade-over-install persistence.
