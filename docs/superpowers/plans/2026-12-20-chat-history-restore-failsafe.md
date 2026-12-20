# Chat History Restore Fail-Safe Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox syntax for tracking.

**Goal:** Prevent Lumi from overwriting unreadable encrypted chat history unless the user explicitly chooses to start a new chat.

**Architecture:** Preserve the encrypted AtomicFile store and treat load exceptions as a recovery-required UI state. Guard ordinary save/clear paths, add retry and explicit destructive-reset actions, and test the write policy independently of Android storage.

**Tech Stack:** Kotlin, Android ViewModel, Jetpack Compose, JUnit 4, Gradle 8.14.3.

**Spec:** docs/superpowers/specs/2026-12-20-chat-history-restore-failsafe-design.md

## Global Constraints
- Keep AES-GCM format, AtomicFile, history bounds, local GGUF and Cloud API flows unchanged.
- Do not overwrite or delete unreadable history automatically.
- Only explicit user confirmation may replace unreadable history.
- Keep all implementation on fix/history-restore-failsafe; do not alter PR #14's branch/worktree.

## Review Focus
- No history file: show greeting without recovery warning.
- Decryption/format failure: preserve original file and block autosave.
- Retry still failing: remain in recovery state without mutating the file.
- Retry succeeds: restore transcript and resume normal persistence.
- Explicit reset with or without a loaded model: clear recovery state only after new history file is successfully written.

### Task 1: Recovery write policy
**Files:** Create ChatHistoryRecoveryPolicy.kt and ChatHistoryRecoveryPolicyTest.kt.
**Interface:** ChatHistoryRecoveryPolicy.canPersist(recoveryRequired: Boolean, explicitUserReset: Boolean = false): Boolean.
- [ ] Write failing tests for normal writes, blocked autosave, blocked implicit clear, and explicitly confirmed reset.
- [x] Confirm missing policy with a Kotlin compile-time RED check; Gradle focused task was attempted but blocked by missing Android SDK/NDK.
- [x] Implement the pure rule !recoveryRequired || explicitUserReset.
- [x] Re-run all four policy cases through an isolated Kotlin/JUnit-compatible runner; all passed.
- [x] Commit policy and test (94338f7).

### Task 2: ViewModel recovery lifecycle
**Files:** Modify LumiChatViewModel.kt and LumiChatHistoryStore.kt; create ChatHistoryRecordValidator.kt; extend ChatHistoryRecoveryPolicyTest.kt and create ChatHistoryRecordValidatorTest.kt.
**Interfaces:** Add historyRecoveryRequired: Boolean and historyRecoveryError: String? to ChatUiState; add retryChatHistoryRestore() and discardUnreadableHistoryAndStartNewChat(); change clearChatHistory(explicitUserReset: Boolean = false): Boolean.
- [x] Add tests for write-permission combinations and strict persisted-record validation (string ID, nonblank text, boolean sender flag).
- [x] Verify the new validator test fails to compile before implementation (unresolved validator symbol).
- [x] Change initialization so only load exceptions set recovery-required; missing-file behavior stays unchanged. Reject malformed JSON records rather than silently skipping them.
- [x] Guard saveChatHistory() and implicit clearChatHistory(); re-check inside mutex before writing.
- [x] Implement retry; clear recovery state only after successful load.
- [x] Implement explicit reset; delegate to existing startNewChat() only after empty history is saved successfully.
- [ ] Run :app:testDebugUnitTest (blocked: Android SDK/NDK unavailable in Termux).

### Task 3: Recovery UI and full verification
**Files:** Modify MainActivity.kt.
- [x] Add compact warning banner explaining original history is preserved and normal saving is paused.
- [x] Add retry and explicit destructive-reset buttons; allow recovery action even without loaded model.
- [ ] Run :app:testDebugUnitTest (blocked: Android SDK/NDK unavailable in Termux).
- [ ] Run :app:assembleDebug (blocked: Android SDK/NDK unavailable in Termux).
- [x] Review git diff --check, status, complete diff; confirm only approved worktree changed.
- [x] Commit UI and integration changes (de2f37c).
