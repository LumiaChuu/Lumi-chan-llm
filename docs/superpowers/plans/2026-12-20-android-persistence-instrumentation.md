# Android Persistence Instrumentation Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Verify Lumi's encrypted chat-history persistence using Android's real Keystore and AtomicFile APIs, and enforce the tests in emulator CI.

**Architecture:** Add an Android instrumentation test source set that exercises the production `LumiChatHistoryStore` with an isolated app test context. Extend the existing Android build workflow with an emulator-backed instrumentation step while preserving JVM tests and APK packaging checks.

**Tech Stack:** Kotlin 2.3.0, Android Gradle Plugin 8.13.2, Android SDK 36, AndroidX Test, JUnit 4, Gradle 8.14.3, GitHub Actions emulator runner.

**Spec:** `docs/superpowers/specs/2026-12-20-android-persistence-instrumentation-design.md`

## Global Constraints

- Namespace/application ID: `dev.lumia.lumichan`.
- Current minimum SDK: 33; compile/target SDK: 36.
- Existing persistence implementation uses Android `AtomicFile` and AES-GCM backed by Android Keystore.
- Keep work on `audit/stability-cleanup-2026-12-20`; do not merge to `main`.
- Do not change production persistence behavior unless a failing instrumentation test demonstrates a specific defect.
- Emulator success must not be described as physical-device validation.

## Review Focus

- **No persisted file yet:** `load()` returns an empty list without creating a phantom transcript.
- **Empty or boundary-size transcript:** round-trip behavior remains valid for empty input and bounded history limits.
- **Corrupt header, truncated IV/ciphertext, or modified ciphertext:** load fails safely and does not return fabricated messages.
- **Repeated saves:** each save uses a fresh AES-GCM IV and the latest complete transcript is restored.
- **Test isolation:** tests do not depend on execution order or leak transcript data between cases.

---

### Task 1: Add Android instrumentation test infrastructure and persistence tests

**Files:**
- Modify: `gradle/libs.versions.toml`
- Modify: `app/build.gradle.kts`
- Create: `app/src/androidTest/java/dev/lumia/lumichan/LumiChatHistoryStoreInstrumentedTest.kt`

**Interfaces:**
- Production API under test: `LumiChatHistoryStore(Context).save(List<ChatMessage>)` and `load(): List<ChatMessage>`.
- Tests use AndroidX `AndroidJUnit4`, `ApplicationProvider`, and the instrumentation target context's private files directory.
- Do not expose production internals or add test-only bypasses for encryption.

- [ ] **Step 1: Add AndroidX test dependencies and runner configuration**
  - Add version-catalog aliases for AndroidX Test runner, core, and JUnit extension using mutually compatible stable versions.
  - Set `testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"` in `defaultConfig`.
  - Add the required `androidTestImplementation` dependencies only.

- [ ] **Step 2: Write failing instrumentation tests**
  - `saveThenLoadFromFreshStoreRestoresConversation`: save multiple user/assistant messages; instantiate a new store; assert exact IDs, text, and sender flags are restored in order.
  - `persistedFileDoesNotContainPlaintextMessages`: save unique sentinel strings; read `filesDir/lumi_chat_history.enc`; assert neither sentinel appears in the raw bytes decoded as ISO-8859-1.
  - `repeatedSaveRestoresOnlyLatestCompleteTranscript`: save transcript A, then transcript B; fresh store must return B.
  - `missingHistoryLoadsAsEmptyList`: fresh isolated context/store returns empty list.
  - `corruptHistoryFailsWithoutReturningMessages`: write invalid/truncated bytes to the production history filename; assert `load()` throws `IOException`.
  - `historyBoundsAreAppliedOnRealAndroidStorage`: save more than the production limit and assert the restored list respects the documented maximum (80 messages) and retains the newest messages.

- [ ] **Step 3: Run instrumentation tests and verify the expected initial failures**
  - Run: `gradle :app:connectedDebugAndroidTest --stacktrace`
  - Expected: test sources compile and execute; any failures must be attributable to incorrect assumptions or an actual production defect, not missing runner/dependency setup. Record the actual output; do not fabricate a red test result.

- [ ] **Step 4: Make only test-harness corrections or evidence-backed production fixes**
  - If tests reveal an API/behavior mismatch, compare it to the design spec and existing production contract first.
  - Do not weaken encryption, validation, or recovery behavior to satisfy tests.
  - If a production defect is confirmed, add a focused regression test before changing production code.

- [ ] **Step 5: Run instrumentation and JVM tests**
  - Run: `gradle :app:connectedDebugAndroidTest :app:testDebugUnitTest --stacktrace`
  - Expected: both tasks complete successfully on the configured Android emulator; report exact task outcomes.

- [ ] **Step 6: Commit the instrumentation test infrastructure**
  - Commit only the version catalog, app Gradle configuration, test source, and any evidence-backed production fix.
  - Suggested message: `test: cover encrypted chat history on Android`.

### Task 2: Add emulator instrumentation to GitHub Actions

**Files:**
- Modify: `.github/workflows/android-build.yml`

**Interfaces:**
- Preserve the existing JDK 17, SDK 36, NDK 29.0.13113456, CMake 3.31.6, and Gradle 8.14.3 setup.
- Use `reactivecircus/android-emulator-runner@v2` with an Android API image supported by the workflow and compatible with minSdk 33.
- Execute `gradle :app:connectedDebugAndroidTest --stacktrace` inside the emulator runner step.

- [ ] **Step 1: Add emulator execution after Android toolchain setup**
  - Configure a reproducible x86_64 emulator profile, API 35 or 36, Google APIs image, and a suitable device profile.
  - Keep emulator execution bounded by the existing job timeout and avoid parallel emulator startup.
  - Ensure the emulator step runs instrumentation tests, not just APK assembly.

- [ ] **Step 2: Preserve instrumentation reports on failure**
  - Add an `if: always()` artifact upload for `app/build/reports/androidTests` and relevant connected test result directories.
  - Missing report files must not mask the original test failure.

- [ ] **Step 3: Validate workflow YAML and run the complete CI workflow**
  - Run the workflow through GitHub Actions on the branch.
  - Expected: JVM unit tests, emulator instrumentation tests, debug APK build, and native-library extraction assertion all pass.
  - If emulator startup or test execution fails, diagnose the actual runner output; do not treat a build-only success as instrumentation success.

- [ ] **Step 4: Commit the CI workflow change**
  - Commit only `.github/workflows/android-build.yml`.
  - Suggested message: `ci: run Android persistence tests on emulator`.

### Task 3: Final verification and PR review

**Files:**
- Review: all files changed by Tasks 1 and 2.
- Update: PR #18 description only if required to reflect the actual new coverage.

- [ ] **Step 1: Inspect the final diff**
  - Check dependency compatibility, test isolation, assertion quality, workflow permissions, and accidental unrelated changes.
  - Confirm no production behavior changed without a regression test.

- [ ] **Step 2: Confirm all required CI checks**
  - Confirm JVM unit tests, emulator instrumentation, APK build, and manifest extraction assertion have successful conclusions.
  - Record run URL and commit SHA.

- [ ] **Step 3: Report limitations honestly**
  - State that emulator tests passed only if the actual CI job reports success.
  - Explicitly note that physical-device validation remains separate.
  - Leave PR #18 unmerged pending the user's explicit decision.
