# Android AI engine integration

## Runtime choice

The app uses the official Android binding in llama.cpp's examples/llama.android/lib module.

- Upstream: https://github.com/ggml-org/llama.cpp
- Pinned fork: https://github.com/LumiaChuu/llama.cpp
- Patch branch/commit: `lumi/android-memory-fix` / `d6352eb8c0d9af25d09466f74e4b3ed32af81679` (based on upstream `08c00f2becc85024ef5cb4d705e402bf9a65b0a0`)
- Submodule path: third_party/llama.cpp
- Android library namespace: com.arm.aichat

The fork's only change is in `examples/llama.android/lib/src/main/cpp/ai_chat.cpp`: set `use_extra_bufts = false` (the default KleidiAI/REPACK buffers copied 2.7+ GB of weights into anonymous RAM and caused force-closes on 8 GB phones), reduce context to 4096, batch/ubatch to 256, use a Q8_0 KV cache, and null model/context pointers after unload.

The root Gradle settings include the upstream library module directly. Keep the submodule pinned; do not track moving master for reproducible native builds.

## Public Kotlin API used

- AiChat.getInferenceEngine(context)
- InferenceEngine.loadModel(path)
- InferenceEngine.setSystemPrompt(prompt)
- InferenceEngine.sendUserPrompt(message, predictLength)
- InferenceEngine.cleanUp()
- InferenceEngine.destroy()

The app-facing adapter is LlamaCppEngine. It waits for the upstream asynchronous initialization state before loading a model. Token output is exposed as Kotlin Flow<String>; cancelling collection is the supported generation cancellation path in this upstream API.

The upstream engine requires the system prompt to be set immediately after model load. Updating the prompt therefore unloads and reloads the model.

## Known upstream API limitations

The public Kotlin API at the pinned revision still does not expose runtime knobs:
- Context size is fixed at 4096 by the patched native binding.
- CPU thread count is fixed to 2–4 (CPU cores minus headroom).
- Sampling temperature is fixed at 0.3.
- System prompt update requires unloading and reloading the model.
- There is no separate explicit stop-generation method; cancelling the Flow is the supported path.

Do not show these as working controls unless the adapter is later extended against a verified native API. The current UI only exposes the supported system prompt.

## Android build requirements

The pinned upstream Android library currently specifies:
- minSdk 33
- compileSdk 36
- NDK 29.0.13113456
- CMake 3.31.6
- JDK 17
- Gradle wrapper 8.14.3

The app minSdk is aligned to API 33. Confirm the Android SDK, NDK, and CMake packages are installed before syncing.

## Memory profile and model guard

On the 2026-12-19 device profile (Android 15, 7.35 GB usable RAM, ~3.2–4.2 GB available):

| Model | File size | Measured peak RSS (patched binding, 4096 ctx, Q8 KV, batch 256) |
|---|---|---|
| Qwen3.5-4B Q4_K_M | 2.71 GB | ~2.86 GB |
| Gemma-3-4B Q5_K_M | 2.83 GB | ~3.12 GB |
| DukunLM-7B Q4_K_M | 4.08 GB | rejected by `ModelMemoryGuard` (larger than 45% of total RAM) |

- Begin with a 1.5B–3B instruct GGUF in Q4; 4B Q4/Q5 can work when memory allows, while 7B Q4 is rejected on 8 GB devices.
- `ModelMemoryGuard.rejectReason` runs before import copying (when document size is known) and before every native model load; rejected models never call `llama_model_load_from_file`.
- Recommended message: use a 1.5B–3B Q4 model or Cloud API, or close background apps to free RAM.
- Start with CPU inference. Treat Adreno acceleration as a separate compatibility experiment.
- Record model load time, token generation rate, RSS/native memory, thermal throttling, and battery drain.
- Do not infer performance from RAM capacity alone.

## Offline behavior

The app has no INTERNET permission and does not implement cloud inference. Model files are imported through Android's document picker and copied into app-private storage. Initial source checkout and Gradle/native dependency resolution still require network access; the installed app's model inference is intended to work offline.

## App state and packaging notes

- `LumiChatViewModel` keeps UI state in a `StateFlow` and is the only caller of `LocalLlmEngine`. `MainActivity` contains composables only.
- Imported models live in `filesDir/models`. Imports are streamed to `<name>.gguf.part` with progress/cancellation, validated by `GgufValidator` (magic, version 1..3, non-zero tensor and metadata counts), memory-guarded, then renamed.
- The native binding uses a 4096-token context with a Q8_0 KV cache, 256-token batches, and mmap-backed weights without extra weight-copy buffers.
- The active model path and system prompt are persisted with DataStore and restored on launch. Conversation messages are session-only: llama.cpp context is not persisted and cannot be restored by the pinned binding, so the UI conversation resets whenever the native context resets (model load, switch, prompt change, or New chat).
- The upstream `InferenceEngine` is a process-wide singleton and its `destroy()` permanently cancels the binding's internal scope. The app therefore never calls `destroy()`; it switches models with `unloadModel()` + `loadModel()`.
- `app/build.gradle.kts` sets `packaging.jniLibs.useLegacyPackaging = true` and the manifest declares `android:extractNativeLibs="true"`. CI verifies both the manifest attribute and the packaged GGML CPU backend in the debug APK.
