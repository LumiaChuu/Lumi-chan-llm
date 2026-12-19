# Chat History Restore Fail-Safe Design

## Problem
LumiChatViewModel.initialize() currently converts every chatHistoryStore.load() failure into an empty transcript. A later autosave can replace the unreadable encrypted file, turning a recoverable decryption or format error into permanent transcript loss.

## Approved behavior
1. A missing history file remains a normal first-launch state and shows the greeting.
2. A successfully decoded file restores the transcript as before.
3. A load/decryption/format failure, including malformed individual message records, sets an explicit recovery-required state. Invalid records must not be silently skipped. Keep the original encrypted file untouched; do not silently reset, autosave, clear, or replace it.
4. Provide retry. Success restores the transcript; failure keeps recovery-required state and preserves the file.
5. Provide a clearly destructive, explicit “start new chat” action. Only after the user taps it may Lumi replace unreadable history and proceed with the existing new-chat runtime reset.
6. Existing automatic history clears (for example model lifecycle changes) must not bypass the recovery guard.

## Scope and compatibility
- Keep AES-GCM format, AtomicFile implementation, history limits, model runtime, API mode, and existing chat behavior unchanged.
- No migration or dependency changes.
- Work only on fix/history-restore-failsafe; do not modify the original worktree or PR #14.
- Surface recovery state in ChatUiState and a compact Compose banner.
- Never delete or rename the original file during automatic recovery.

## Verification
- Unit-test recovery write policy: normal state permits writes; recovery-required blocks ordinary writes; explicit user reset permits replacement.
- Run :app:testDebugUnitTest and :app:assembleDebug with workflow-pinned Gradle 8.14.3.
- Review diff and verify original worktree/PR #14 remain unchanged.
