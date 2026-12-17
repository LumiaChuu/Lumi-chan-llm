# Android AI engine integration

## Runtime choice

The app uses the official Android binding in llama.cpp's examples/llama.android/lib module.

- Upstream: https://github.com/ggml-org/llama.cpp
- Pinned revision: 08c00f2becc85024ef5cb4d705e402bf9a65b0a0
- Submodule path: third_party/llama.cpp
- Android library namespace: com.arm.aichat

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

The public Kotlin API at the pinned revision does not expose:
- Context size
- CPU thread count
- Sampling temperature
- A separate explicit stop-generation method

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

## POCO F5 profile

- Begin with a 1.5B–3B instruct GGUF in Q4.
- Measure memory at the upstream default context before tuning.
- Start with CPU inference. Treat Adreno acceleration as a separate compatibility experiment.
- Record model load time, token generation rate, RSS/native memory, thermal throttling, and battery drain.
- Do not infer performance from RAM capacity alone.

## Offline behavior

The app has no INTERNET permission and does not implement cloud inference. Model files are imported through Android's document picker and copied into app-private storage. Initial source checkout and Gradle/native dependency resolution still require network access; the installed app's model inference is intended to work offline.

## App state and packaging notes

- `LumiChatViewModel` keeps UI state in a `StateFlow` and is the only caller of `LocalLlmEngine`. `MainActivity` contains composables only.
- Imported models live in `filesDir/models`. Imports are streamed to `<name>.gguf.part` with progress/cancellation, validated by `GgufValidator` (magic, version 1..3, non-zero tensor and metadata counts), then renamed.
- The active model path and system prompt are persisted with DataStore and restored on launch. Conversation messages are session-only: llama.cpp context is not persisted and cannot be restored by the pinned binding, so the UI conversation resets whenever the native context resets (model load, switch, prompt change, or New chat).
- The upstream `InferenceEngine` is a process-wide singleton and its `destroy()` permanently cancels the binding's internal scope. The app therefore never calls `destroy()`; it switches models with `unloadModel()` + `loadModel()`.
- `app/build.gradle.kts` sets `packaging.jniLibs.useLegacyPackaging = true` and the manifest declares `android:extractNativeLibs="true"`. CI verifies both the manifest attribute and the packaged GGML CPU backend in the debug APK.
