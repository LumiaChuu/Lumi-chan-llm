# Lumi-chan LLM

Android-first, fully offline local AI assistant. Initial target: POCO F5 (Snapdragon 7+ Gen 2, 8 GB RAM).

## Current implementation

- Jetpack Compose chat UI backed by a `LumiChatViewModel` (`StateFlow` UI state)
- GGUF import through Android Storage Access Framework with progress, cancellation, free-space check, and streaming copy
- GGUF header validation (magic, format version, tensor/metadata counts) before a model enters the library
- Model copy into app-private storage with `.part` temp files and cleanup on failure/cancellation
- Model library with listing, switching, and deletion, plus rollback to the previous model if a new one fails to load
- Active model and custom system prompt persisted in DataStore and restored on next launch
- Privacy-conscious diagnostics log (device/memory/error metadata only, never chat text) with export through the document picker
- llama.cpp Android binding pinned as a Git submodule
- Kotlin adapter for model loading, system prompt, token streaming, and cleanup
- Legacy native-library packaging (`extractNativeLibs=true`) verified in CI so GGML CPU backends can be loaded with `dlopen()`
- Unit tests for GGUF header validation run in CI

**Validation status:** the debug APK builds and unit tests pass in GitHub Actions. Physical-device behavior has not yet been verified on a POCO F5; treat model loading, switching, cancellation, and sustained inference as requiring on-device validation.

## Architecture notes

- `LumiChatViewModel` owns chat state and all runtime operations; `MainActivity` only renders state and forwards events.
- Native llama.cpp keeps conversation context in memory only and the pinned binding cannot save/restore or selectively clear it. Every model (re)load therefore starts a fresh native context, and the UI conversation is reset at the same time so the visible history never claims memory the model does not have. Conversation messages are session-only (they survive configuration changes, not process death).
- The upstream inference engine is a process-wide singleton whose `destroy()` permanently cancels its internal scope, so the app switches models with `unloadModel()` + `loadModel()` and never calls `destroy()`.
- Imported models live in `filesDir/models` under sanitized display names; duplicate names get a numeric suffix.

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

The app consumes the upstream Android library in examples/llama.android/lib. Its public Kotlin API currently exposes model loading, one system prompt immediately after loading, token streaming, benchmark, and cleanup. It does not expose public controls for context size, thread count, or sampling temperature; those UI controls are intentionally not presented as functional.

## Roadmap

- [x] Android project scaffold and Compose UI
- [x] Local GGUF import
- [x] Pinned llama.cpp Android binding
- [x] Kotlin inference adapter
- [x] Token streaming and Flow cancellation path
- [x] Debug APK build verification in GitHub Actions
- [ ] POCO F5 profiling: speed, RAM, thermals, battery
- [x] GGUF header validation during import (magic, version, tensor/metadata counts)
- [x] Safe temporary-file import with cleanup on failure/cancellation and import progress
- [x] Model unload/reset before switching with rollback to the previous model on failure
- [x] Model library listing, switching, and deletion
- [x] Active model and system prompt persistence across launches
- [ ] Persistent conversation history (requires native context save/restore or replay)
- [ ] Offline vision and speech

## Privacy

The app manifest declares no INTERNET permission. Model inference is local; no cloud fallback is implemented. Import uses Android's document picker and stores the copied model in app-private storage.

## Diagnostics

The app keeps a bounded (512 KB) diagnostics log in app-private storage (`filesDir/diagnostics/lumi-debug.log`). It records event names, device/build metadata, available memory, model file name/size, and exception type/message for import, load, inference, delete, and prompt failures. Chat messages, user prompts, and system prompts are never logged.

Export it from **Pengaturan → Ekspor log diagnostik**; the log is written only to the document you choose through Android's document picker.

## License

No project license has been selected yet. The llama.cpp submodule retains its upstream license and notices; see `THIRD_PARTY_NOTICES.md` and review third-party licensing before distribution.
