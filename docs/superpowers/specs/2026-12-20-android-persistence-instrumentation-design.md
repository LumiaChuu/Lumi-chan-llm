# Android persistence instrumentation and emulator CI design

Date: 2026-12-20
Repository: `LumiaChuu/Lumi-chan-llm`
Target branch: `audit/stability-cleanup-2026-12-20`

## Intent

Add Android instrumentation coverage for the real chat-history persistence path and run it on an Android emulator in GitHub Actions. The motivating regression report is that the user's chat history disappeared. Existing JVM unit tests exercise validation and recovery policy, but they do not execute Android Keystore or `AtomicFile`; therefore they cannot establish that encrypted history survives on-device storage and app-process recreation.

## Goals

- Exercise the production `LumiChatHistoryStore` against Android Keystore and Android filesystem APIs.
- Verify a saved transcript can be read by a newly constructed store instance using the same application storage and Keystore.
- Verify stored bytes do not contain known plaintext message content.
- Verify malformed/corrupted persisted data is handled safely and does not silently produce fabricated history.
- Verify persistence failures do not cause destructive deletion of the last recoverable stored data.
- Run instrumentation tests on a reproducible emulator in CI, while retaining existing JVM tests and APK build checks.

## Non-goals

- Do not redesign the persistence format or change user-facing chat behavior unless tests expose a confirmed defect.
- Do not claim that emulator coverage proves every OEM/device implementation is identical.
- Do not add broad end-to-end UI tests, model inference tests, or live cloud-provider tests in this change.
- Do not merge the pull request automatically.

## Approaches considered

1. **Android instrumentation tests on an emulator (recommended and selected).** This exercises the actual Android Keystore and `AtomicFile` implementation used by the app. It costs additional CI time and requires AndroidX test dependencies, but directly addresses the gap behind the reported data-loss symptom.
2. **JVM tests with storage/crypto abstractions.** Faster and easier to run, but tests a substitute implementation and cannot validate Android Keystore or `AtomicFile`. It is insufficient as the only new coverage for this regression.
3. **Manual device-only verification.** Useful as supplementary validation, but not repeatable or enforced by CI; it would leave future changes without automated protection.

## Proposed test coverage

- Round-trip: write a representative bounded conversation, construct a fresh store instance, and verify the transcript and metadata are restored.
- Encryption-at-rest: inspect the persisted file and assert that unique plaintext sentinel strings are absent. Do not assert a fixed ciphertext format.
- Reopen/recreation: verify a new store instance in the same app sandbox can decrypt previously written data. Treat this as store recreation, not proof of an OS process kill; add a separate process-restart CI check only if the current store API permits a reliable, non-flaky harness.
- Corruption: alter or truncate persisted bytes and verify the store follows its documented recovery/error policy without returning fabricated messages.
- Failure safety: exercise available error/recovery paths and verify a failed write/read does not proactively erase the previous recoverable file.
- Isolation: clear test data and use unique test records so tests do not depend on user data or each other.

Tests should use the production store API and Android test context. Any test-only seams must be minimal and must not weaken production encryption or error handling.

## CI design

- Keep the existing JVM unit-test and debug APK build steps.
- Add AndroidX instrumentation runner and test dependencies using versions compatible with the project's Android Gradle Plugin and SDK setup.
- Add an emulator job (or a clearly isolated emulator step) using a supported Android API image compatible with `minSdk 33`, and execute `gradle :app:connectedDebugAndroidTest`.
- Preserve failure logs and upload the Android test report/artifacts on failure where practical.
- Pin action versions and emulator parameters; avoid changing NDK/native build configuration unrelated to this test work.
- CI success means the configured emulator instrumentation suite and existing build checks passed; it does not mean physical-device validation has occurred.

## Constraints and implementation calls

- App namespace/application ID: `dev.lumia.lumichan`.
- Current minimum SDK: 33; compile/target SDK: 36.
- Current test suite uses JUnit for JVM tests; no `androidTest` source set is present.
- Existing persistence implementation uses Android `AtomicFile` and AES-GCM backed by Android Keystore. Tests should validate that implementation rather than replacing it.
- Keep work on the existing audit branch / PR branch. Do not merge to `main` without explicit user approval.
- If a test reveals a production defect, stop and report the evidence before making a behavior-changing fix; update the design and tests accordingly.

## Acceptance criteria

1. Instrumentation tests compile and execute on the configured emulator.
2. Round-trip, encryption-at-rest, corruption/recovery, and relevant failure-safety cases pass.
3. Existing JVM tests and debug APK build still pass.
4. CI reports instrumentation results separately and retains actionable failure output.
5. No claim is made about physical-device testing unless it is actually performed.
