# Lumi-chan LLM

Android-first, fully offline local AI assistant. Initial target: POCO F5 (Snapdragon 7+ Gen 2, 8 GB RAM).

## Current implementation

- Jetpack Compose chat UI
- GGUF import through Android Storage Access Framework
- Model copy into app-private storage
- llama.cpp Android binding pinned as a Git submodule
- Kotlin adapter for model loading, system prompt, token streaming, and cleanup
- Chat UI connected to the local inference adapter

**Validation status:** the debug APK has successfully built in GitHub Actions. Physical-device behavior has not yet been verified on a POCO F5; treat model loading, switching, cancellation, and sustained inference as requiring on-device validation.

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

Open the root project in Android Studio, sync Gradle, and run the :app configuration on an API 33+ device. With Gradle 8.14.3 installed, the debug APK task is:

```bash
gradle :app:assembleDebug
```

## llama.cpp revision

Upstream: https://github.com/ggml-org/llama.cpp (maintained app fork: https://github.com/LumiaChuu/llama.cpp)

Pinned fork commit: 5360630478776a03990629c45f8ad863edffd776 (based on upstream 08c00f2becc85024ef5cb4d705e402bf9a65b0a0)

The app consumes the upstream Android library in examples/llama.android/lib. Its public Kotlin API currently exposes model loading, one system prompt immediately after loading, token streaming, benchmark, and cleanup. It does not expose public controls for context size, thread count, or sampling temperature; those UI controls are intentionally not presented as functional.

## Roadmap

- [x] Android project scaffold and Compose UI
- [x] Local GGUF import
- [x] Pinned llama.cpp Android binding
- [x] Kotlin inference adapter
- [x] Token streaming and Flow cancellation path
- [x] Debug APK build verification in GitHub Actions
- [ ] POCO F5 profiling: speed, RAM, thermals, battery
- [x] GGUF magic-header validation during import
- [x] Safe temporary-file import with cleanup on failure
- [x] Model unload/reset before switching (CI build pending for latest fix)
- [ ] Model library listing and deletion
- [ ] Persistent conversation history
- [ ] Offline vision and speech

## Diagnostics

- App-side model load, inference, and system-prompt failures are recorded in app-private storage (`filesDir/diagnostics/lumi-debug.log`).
- The **Export Logs** action in the top bar exports the report through Android's document picker.
- Reports include exception details, device/Android metadata, available memory, and model filename/size. Chat messages, user prompts, and full model paths are not recorded.
- Reports are capped at approximately 512 KiB and rotated by truncating the previous log when the cap is exceeded.
- Native `llama.cpp` model-load diagnostics are captured separately in `filesDir/diagnostics/llama-native.log` and included in exports. Capture is limited to model loading, capped at approximately 512 KiB, and local filesystem paths are redacted.

## Privacy

The app manifest declares no INTERNET permission. Model inference is local; no cloud fallback is implemented. Import uses Android's document picker and stores the copied model in app-private storage. Diagnostic files remain in app-private storage unless the user explicitly exports them.

## License

No project license has been selected yet. The llama.cpp submodule retains its upstream license and notices; review third-party licensing before distribution.
