# Agentic Code — Implementation Prompt: Lumi Full-Body Live2D Cubism

Implement Live2D avatar integration for the existing Lumi-chan LLM Android repository. Follow docs/avatar/LUMI_LIVE2D_RIGGING_SPEC.md as the character and asset contract.

## Non-negotiable rules

1. Inspect the repository and current branch before editing. Historical design baseline was commit 34f7843. The current handoff baseline is commit 1be3272 on branch main, with these avatar documents untracked locally. Re-check the actual repository state before editing; do not assume either baseline is unchanged.
2. Preserve all existing features: chat streaming, local llama.cpp inference, external API providers, thinking/response filtering, chat-history persistence/recovery, memory, relationship engine, initiative behavior and settings.
3. Do not fabricate a Cubism model, SDK API, model asset, test result or CI result.
4. Do not add paid services or require desktop access for Android app runtime.
5. Keep renderer optional. A missing/invalid model must never prevent chat from starting or responding.
6. Do not commit secrets, API keys, signing credentials or private model assets.
7. Work in small commits or a dedicated feature branch. Never force-push. Do not merge if checks fail.

## Phase A — Reconnaissance

Read the actual files, at minimum:
- app/build.gradle.kts
- settings.gradle.kts
- gradle/libs.versions.toml
- app/src/main/AndroidManifest.xml
- MainActivity.kt
- LumiChatViewModel.kt
- LumiEmotion.kt
- LumiPersonality.kt
- any existing avatar/image/animation UI and tests.

Confirm actual package names, lifecycle ownership, Compose structure, min/target SDK, NDK/ABI, Gradle/AGP/Kotlin versions and existing test commands. Report findings before adding dependencies.

## Phase B — SDK and license feasibility gate

Investigate the current official Live2D Cubism SDK for Android/Native and its official sample repository/documentation. Verify:
- current SDK release and supported Android APIs/ABIs;
- native library packaging requirements;
- renderer initialization and lifecycle APIs from actual headers/samples;
- model file requirements;
- license and redistribution obligations;
- whether the SDK can be built and tested in this repository's Termux/CI environment.

Do not infer compatibility from a Java sample alone. Do not copy SDK binaries or source into the repository unless the license explicitly permits it. If SDK acquisition, license, ABI or build compatibility cannot be verified, stop the SDK integration phase and deliver a written blocker report plus a renderer interface/test doubles only. Do not silently substitute another format and call it Cubism.

## Phase C — Architecture

Implement a small renderer abstraction matching existing project conventions. Suggested responsibilities (adapt names as needed):
- avatar semantic state and emotion enum;
- avatar controller/state holder;
- renderer interface;
- model/asset repository;
- Compose avatar surface;
- lifecycle-aware render coordinator.

The semantic interface must not expose Cubism-specific types to the chat ViewModel. Keep Cubism SDK code behind the renderer adapter. Avoid introducing a new DI framework or architecture layer without strong need.

Suggested semantic state:
- emotion: NEUTRAL by default;
- isSpeaking;
- speaking level or phoneme event only if actual audio data exists;
- optional gaze/head input;
- renderer/model status.

All state changes must be thread-safe and lifecycle-aware. Use existing state-management patterns where possible.

## Phase D — Emotion mapping

Inspect LumiEmotion.kt and the actual response pipeline. Reuse existing emotion output; do not add a second LLM request. Map supported emotions to avatar presets:
NEUTRAL, HAPPY, EXCITED, SHY, LAUGHING, SAD, THINKING, CONFUSED, SURPRISED, ANGRY, SLEEPY.

Unknown/null values map to NEUTRAL. Expression changes must be non-blocking, deterministic, cancellable and testable. Do not infer emotion from hidden chain-of-thought or expose internal reasoning; use only supported emotion metadata or visible response signals.

## Phase E — Rendering and assets

Only implement actual Cubism model loading after a valid, licensed model package is supplied and validated. Expected asset package and IDs are defined in the rigging spec.

Until then:
- support a static fallback using the existing Lumi avatar asset;
- show a clear model-not-installed state in development settings;
- keep the renderer interface ready for a Cubism adapter;
- do not create fake .moc3, .model3.json, physics or motion assets;
- do not claim blinking, physics, lip sync or full-body rigging if those features are not backed by a valid model/runtime.

If an optional prototype renderer is implemented, label it accurately as a static/2D fallback and keep it isolated from the Cubism implementation.

## Phase F — UI and lifecycle

Add a minimal avatar surface that fits the existing Compose design. Provide:
- safe static fallback;
- loading/error state;
- enable/disable setting;
- lifecycle-aware start/pause/resume/dispose;
- no duplicate frame loops;
- no main-thread file I/O or model loading;
- accessible content description and reasonable layout behavior.

Do not redesign unrelated chat UI.

## Phase G — Performance and resilience

- Keep rendering independent from inference.
- Avoid per-frame allocations.
- Bound frame delta time and animation values.
- Release native resources deterministically.
- Pause when not visible or app is backgrounded.
- Recover from renderer initialization/model-load failure.
- Ensure chat and persistence work with avatar disabled, absent or broken.

## Phase H — Tests

Add unit tests for:
- emotion mapping and unknown fallback;
- state transitions;
- cancellation;
- model-missing fallback;
- renderer failure isolation;
- lifecycle/render coordinator behavior where testable.

Run the repository's existing unit tests and build using the actual supported environment. If Termux cannot build a native SDK component, document that limitation and use CI only if its workflow is available and passes. Never report unrun checks as passed.

## Phase I — Completion report

Report:
1. files changed;
2. architecture decisions;
3. SDK/version/license evidence;
4. whether a real Cubism model is present and validated;
5. build/test commands and exact results;
6. CI status and commit SHA;
7. known limitations and next asset requirements.

Do not merge automatically. Ask for review before merge.

## Definition of done

- Existing chat and persistence regression tests pass.
- Avatar failure cannot crash or block chat.
- Semantic emotion mapping is tested.
- Renderer lifecycle is safe.
- No fake Cubism assets or unsupported APIs.
- Real Cubism support is claimed only after loading a real exported model in the official-compatible runtime.
