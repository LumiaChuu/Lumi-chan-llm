# Lumi-chan LLM

Android-first local AI companion with an optional, explicitly configured cloud API mode. Initial target: POCO F5 (Snapdragon 7+ Gen 2, 8 GB RAM).

## Current implementation

- Jetpack Compose chat UI backed by `LumiChatViewModel` (`StateFlow` UI state)
- **Local inference:** GGUF import through Android Storage Access Framework with progress, cancellation, free-space check, streaming copy, and GGUF header validation
- Model library in app-private storage with listing, switching, deletion, and rollback to the previous model if a new one fails to load
- **Cloud inference (opt-in):** OpenAI, OpenRouter, Google Gemini (OpenAI-compatible endpoint), and custom HTTPS OpenAI-compatible endpoints via the **API** dialog
- API profile and key encrypted with AES-256-GCM using an Android Keystore key; the key is never shown in UI state or diagnostics
- **Lumi persona:** canonical companion persona in `LumiPersona.kt` (creator Ororaiss, Indonesian voice, honest AI boundaries)
- **Encrypted memory:** explicit `Ingat:` / `Lupakan:` / `Hapus semua ingatan` commands, bounded lexical retrieval, review/delete UI (see `docs/LUMI_COMPANION_MEMORY.md`)
- **Encrypted chat history:** active transcript persisted across launches and bounded recent context rehydrated into the first prompt after a model load (see `docs/LUMI_CHAT_HISTORY.md`)
- Streamed reasoning-filter guards so explicit reasoning markers are not shown in chat
- Privacy-conscious diagnostics log (device/memory/error metadata only, never chat text, memories, prompts, or API keys) with export through the document picker
- llama.cpp Android binding pinned as a Git submodule
- Legacy native-library packaging (`extractNativeLibs=true`) verified in CI so GGML CPU backends can be loaded with `dlopen()`
- Unit tests run in CI

**Validation status:** the debug APK builds and JVM unit tests pass in GitHub Actions. Physical-device behavior (model loading, switching, cancellation, sustained inference, Keystore encryption across relaunch, and real cloud API calls) requires on-device verification. Cloud API calls need user-supplied credentials and are not exercised by unit tests.

## Architecture notes

- `LumiChatViewModel` owns chat state and all runtime operations; `MainActivity` only renders state and forwards events.
- Native llama.cpp keeps conversation state in memory only and the pinned binding cannot save/restore its KV cache. After a fresh model load the UI restores the encrypted transcript and rehydrates a bounded recent portion into the next prompt. Starting a new chat or changing/reloading a model clears the active transcript.
- Switching between cloud and local reloads the local model so the native context matches the visible transcript.
- The upstream inference engine is a process-wide singleton whose `destroy()` permanently cancels its internal scope, so the app switches models with `unloadModel()` + `loadModel()` and never calls `destroy()`.
- Imported models live in `filesDir/models` under sanitized display names; duplicate names get a numeric suffix.
- The relationship core (`RelationshipEngine`, `RelationshipProfile`) is an isolated, tested Phase 1 foundation and is not yet wired into inference or persistence (`docs/LUMI_HYBRID_RELATIONSHIP.md`).
- Cloud mode is stateless on-device: each request sends the system prompt, bounded recent transcript, approved memory context, and the latest user message directly to the selected provider.

## Target device profile

| Item | Target |
|---|---|
| Device | POCO F5 |
| SoC | Snapdragon 7+ Gen 2 |
| RAM | 8 GB |
| Model class | 1.5B–3B instruct, GGUF Q4 |
| Initial context | Upstream default; profile memory before increasing |
| Backend | CPU-first; acceleration evaluated separately |

Actual performance depends on model architecture, quantization, context/KV cache, Android memory pressure, and native build flags.

## Requirements

- Android Studio with Android SDK Platform 36
- JDK 17
- Gradle 8.14.3
- Android NDK 29.0.13113456
- CMake 3.31.6
- Android 13 (API 33) or newer

The official Android binding currently requires minSdk 33; the app minimum was raised accordingly.

## Get the source

The runtime is a pinned submodule. Clone with submodules:

```bash
git clone --recurse-submodules https://github.com/LumiaChuu/Lumi-chan-llm.git
cd Lumi-chan-llm
```

If the repository was cloned without submodules:

```bash
git submodule update --init --recursive
```

Open the root project in Android Studio, sync Gradle, and run the `:app` configuration on an API 33+ device. With Gradle 8.14.3 installed, the unit tests and debug APK tasks are:

```bash
gradle :app:testDebugUnitTest
gradle :app:assembleDebug
```

## llama.cpp revision

Upstream: https://github.com/ggml-org/llama.cpp

Pinned commit: 08c00f2becc85024ef5cb4d705e402bf9a65b0a0

The app consumes the upstream Android library in examples/llama.android/lib. Its public Kotlin API currently exposes model loading, one system prompt immediately after loading, token streaming, benchmark, and cleanup. It does not expose public controls for context size, thread count, or sampling temperature; those UI controls are intentionally not presented as functional. The upstream context size therefore applies to local inference.

## Privacy

- **Local mode is fully offline** and works with the declared `INTERNET` permission unused.
- **Cloud mode is opt-in only:** choosing a provider, entering an API key, and saving the configuration sends prompts, bounded conversation context, and approved memories to that provider. No automatic fallback or silent upload exists.
- API keys, memories, and chat transcripts are stored in app-private storage encrypted with AES-256-GCM keys held by Android Keystore. This protects data at rest, not against a compromised/rooted device or malicious code running in the app. Do not store passwords, recovery codes, or other secrets.
- On-device diagnostics never record chat messages, memories, prompts, or API keys. Export is explicit through the document picker.

## Features and commands

- **Memory:** `Ingat: ...`, `Lupakan: ...`, `Hapus semua ingatan`; review/delete via the bookmark (Memori) action.
- **Cloud/local switch:** **API** dialog; shows saved provider and active mode. "Hapus API" removes the encrypted credentials and returns to local mode.
- **Diagnostics:** **Pengaturan → Ekspor log diagnostik**.
- **New chat:** `+` action clears the active transcript (and reloads the local model if loaded).

## Docs

- `docs/LUMI_CHAT_HISTORY.md`
- `docs/LUMI_COMPANION_MEMORY.md`
- `docs/LUMI_CLOUD_API.md`
- `docs/LUMI_HYBRID_RELATIONSHIP.md`

## License

No project license has been selected yet. The llama.cpp submodule retains its upstream license and notices; see `THIRD_PARTY_NOTICES.md` and review third-party licensing before distribution.
