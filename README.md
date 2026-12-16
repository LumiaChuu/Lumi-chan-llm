# Lumi-chan LLM

Android-first, offline local AI assistant. Initial target: POCO F5 (Snapdragon 7+ Gen 2, 8 GB RAM).

> Early scaffold: Compose UI and local GGUF import are established. Native llama.cpp inference is not wired yet; generation is not available in this initial commit.

## Goals
- Offline chat without cloud inference, accounts, or API keys.
- Local GGUF import and model lifecycle management.
- Streaming generation through a native inference adapter.
- Custom personality and multilingual prompts.
- Conversation history; later, offline vision and speech.

## Initial device profile
| Item | Target |
|---|---|
| Device | POCO F5 |
| SoC | Snapdragon 7+ Gen 2 |
| RAM | 8 GB |
| Model class | 1.5B–3B instruct, GGUF Q4 |
| Initial context | 2,048 tokens; profile before trying 4,096 |
| Backend | CPU first; acceleration evaluated separately |

Actual performance depends on model architecture, quantization, context/KV cache, Android memory pressure, and runtime build.

## Layout
- `app/`: Android app (Kotlin + Jetpack Compose)
- `docs/`: engine architecture and device test plan
- `core/`, `native/`: planned modules

## Build
Requirements: Android Studio, Android SDK 35, JDK 17.
Open the repository in Android Studio, sync Gradle, then run `:app` on a device/emulator.

## Status
- [x] Android project scaffold
- [x] Compose chat shell
- [x] Import local `.gguf` via Storage Access Framework
- [x] Copy model to app-private storage
- [x] No INTERNET permission in manifest
- [x] App-facing inference adapter contract
- [ ] Pinned llama.cpp native build and working inference adapter
- [ ] Token streaming and cancellation
- [ ] Room conversation history
- [ ] Model metadata validation, deletion, and switching
- [ ] Offline vision and speech

## llama.cpp
Planned upstream: https://github.com/ggml-org/llama.cpp and its Android example/docs. Pin and verify an upstream revision and Kotlin API before implementing the concrete adapter; do not assume moving master is stable.

## Privacy
The manifest currently declares no network permission. Model import uses Android's document picker and stores the copy in app-private files. No cloud fallback is planned.

## License
No license has been selected. Until one is added, normal copyright restrictions apply.
