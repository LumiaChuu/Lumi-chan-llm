# Lumi chat history

## Behavior

- The active conversation is saved automatically after each message.
- The latest 80 non-empty messages are retained; the combined stored text is bounded to 32,000 characters.
- Chat history is stored in app-private storage and encrypted with AES-256-GCM using a separate Android Keystore key.
- The transcript is restored in the chat UI after the app is reopened.
- Because the current llama.cpp Android binding cannot restore its native KV cache or conversation state, Lumi rehydrates only a bounded recent transcript (up to six messages / 2,400 characters) into the first prompt after a fresh model load.
- Starting a new chat clears the active transcript and resets the runtime. Changing or reloading a local model also starts a fresh conversation; switching between local and cloud preserves the visible transcript and rehydrates it when returning to local inference.
- A new-chat or local model switch only replaces the transcript/UI when clearing the stored history actually succeeds. If the old file cannot be cleared, the old transcript stays visible and persisted, the status bar reports the failure, and the next local prompt rehydrates the preserved history when needed.
- Stopping or failing a generation removes an empty assistant placeholder from the UI and saved transcript; any partial reply already streamed is preserved.

## Privacy and failure handling

- Chat text is not sent to a server by this feature.
- The encryption key is non-exportable and managed by Android Keystore.
- If the key is invalidated or the encrypted file is corrupt, the app records a diagnostic event, enters history recovery mode, and shows recovery/discard controls instead of silently overwriting the file. Automatic transcript saves are paused while recovery is required; only an explicit user reset or successful recovery clears/restores the state.
- If writing the reset/clear fails, the previously committed history file is retained and the UI does not pretend the conversation was erased.
- The history store uses AndroidX AtomicFile so interrupted writes do not replace a previously committed transcript with a partial file.
- History is bounded to avoid unbounded storage growth on devices with limited memory and storage.

## Verification still required

- Run Android unit tests and build the debug APK in GitHub Actions.
- Verify persistence and decryption across force-stop / relaunch on a physical device.
- Verify that the first prompt after relaunch correctly uses the recent transcript without unacceptable prefill latency.
- Confirm that new-chat and model-switch actions clear the active transcript as expected.
