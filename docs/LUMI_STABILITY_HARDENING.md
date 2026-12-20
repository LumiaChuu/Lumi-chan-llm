# Lumi stability & data-safety hardening

This document summarizes the stability/data-integrity hardening pass on top of v0.8.0. Priority order: **stability > data integrity > security > correctness > performance > features > visual polish**.

## Failure-closed local persistence

- **Chat history:** corrupt/unreadable `lumi_chat_history.enc` enters recovery mode instead of being overwritten with a greeting or empty transcript. Autosave is paused until recovery succeeds or the user explicitly discards the old history; the discard write must succeed before the UI resets. If clearing history fails during New Chat / model reload / model switch, the old transcript stays visible and on disk, the status bar reports the failure, and local inference rehydrates it on the next prompt.
- **Chat command concurrency:** command handling marks the ViewModel busy synchronously before any IO coroutine runs and always clears busy state in `finally`, including cancellation. Command coroutines no longer swallow `CancellationException`. Cancelled or failed generations remove an empty assistant placeholder before saving, while preserving already-streamed partial text.
- **Memory & relationship stores:** read/decrypt failures throw instead of returning empty/default values. Startup surfaces a warning naming the affected stores and keeps the original data; memory/relationship mutation commands are blocked while unreadable. Relationship updates also skip writing during that state.
- **Personality & behavior stores:** unreadable preferences/state throw and are isolated at startup; preference/state saves are blocked until readable. Mood, prompt migration, and active-model preference writes are skipped when the DataStore preferences could not be read.
- **Initiative store:** corrupt snapshot, delivered markers, or pending plan throw instead of silently defaulting. Scheduler and receivers log and skip planning/delivery/writes that could overwrite corrupt data or bypass quiet hours/disabled settings. Boot receivers log reschedule failures instead of swallowing them.
- **Cloud API profile:** if encrypted profile bytes exist but neither the Keystore copy nor recovery copy decrypts/parses, `load()` throws and startup reports the unreadable profile instead of treating the app as unconfigured. `clear()` verifies its synchronous `commit()` result.
- **Reminders:** unreadable reminder JSON throws rather than looking empty (which would let a later add/remove overwrite recoverable reminders). Reminder removal happens only after notification posting succeeds. Rescheduling notifies overdue reminders of any age and keeps them persisted until notification posting succeeds; no 24-hour discard window. Boot/time-change/startup rescheduling failures are logged.

## Security hardening

- User-requested links now pass through `LumiUrlPolicy`: absolute `http`/`https` only, non-empty host, no embedded credentials, no whitespace/control characters, max 2,048 characters, and strict `java.net.URI` parsing before Android `Uri.parse` / VIEW intent creation.
- URL policy and persistence/reschedule/session-transition policies are isolated as pure JVM-testable objects (`LumiUrlPolicy`, `LumiPersistencePolicy`).

## Conversation/runtime consistency

- Cloud → local model switching preserves the visible transcript and sets the history-rehydration flag for the next local prompt; switching local models or reloading a local model clears persisted history first and only shows the fresh greeting if the clear succeeded.
- `RuntimeLoadOutcome` reports whether history was actually cleared so every model/load/delete path updates UI and rehydration flags consistently.
- Explicit "New chat" and "discard unreadable history" serialize clearing with history saves through the existing mutex and reset runtime state only after the persisted transcript was cleared.

## Verification

### Local (this environment, Termux aarch64)

- The environment has no connected Android device/emulator (`adb devices` empty, `/dev/kvm` absent), so instrumentation and real-device tests could not be executed here.
- Android SDK Platform 36 and Build-Tools 36.0.0 were installed locally to verify Kotlin compilation and JVM unit tests. Because the Maven `aapt2` binary is x86_64-only, Gradle was invoked with the native Termux arm64 `aapt2` override:
  - `gradle :app:compileDebugKotlin -Pandroid.aapt2FromMavenOverride=$PREFIX/bin/aapt2` → **BUILD SUCCESSFUL**
  - `gradle :app:testDebugUnitTest -Pandroid.aapt2FromMavenOverride=$PREFIX/bin/aapt2` → **BUILD SUCCESSFUL**, 21 suites / **153 tests, 0 failures, 0 errors, 0 skipped**
- New regression tests:
  - `LumiPersistencePolicyTest` (persistence health gating, failed-store warning, reminder reschedule policy, chat session policy)
  - `LumiUrlPolicyTest` (allowed URL forms and rejection of non-web/malformed/credential/control-character/overlong URLs)
- The existing `ChatHistoryRecoveryPolicyTest` and all other 19 test suites also pass under Gradle.
- `:app:assembleDebug` was not run locally because the Android NDK/CMake host toolchains require x86_64 Linux and cannot execute in this arm64 Termux environment. CI workflow `.github/workflows/android-build.yml` runs `gradle :app:testDebugUnitTest` and `gradle :app:assembleDebug` on `ubuntu-24.04`.
- Device verification steps for the fail-closed and delivery changes are recorded in `docs/DEVICE_TEST_PLAN.md`.

### Device checks still required

1. Force-stop/relaunch with an existing chat, memory, relationship, personality, reminder, cloud profile, and initiative state; verify all survive unchanged.
2. Corrupt each app-private store (or simulate decryption failure) and verify startup warning, data preservation, blocked mutations, and recovery after restoring/fixing storage.
3. Deny/revoke notification permission, let a reminder become overdue, reboot/time-change, then grant permission and verify the reminder stays persisted until notification succeeds.
4. Stop generation before first token and mid-stream; verify no blank assistant bubble is stored and partial text is preserved.
5. Clear history failure simulation: verify New Chat/model switch keeps old transcript visible and persisted instead of showing a misleading greeting.
6. Test URL utility commands with valid links and rejected schemes/credentials.
