# Android AI engine integration plan

## Adapter boundary
The UI depends on `LocalLlmEngine`, not directly on JNI. Implement the concrete adapter only after pinning a llama.cpp revision and verifying its Android Kotlin API.

## POCO F5 profile
- Begin with a 1.5B–3B instruct GGUF in Q4.
- Start at 2,048 context tokens.
- Measure process/native memory and thermal behavior before trying 4,096.
- Start with CPU inference. Treat Adreno acceleration as a separate compatibility experiment.
- Run loading and generation off the main thread.
- Support cancellation and deterministic resource release.

## Adapter requirements
1. Validate the GGUF file before load.
2. Load from app-private storage.
3. Stream generated token text as Kotlin Flow.
4. Propagate native errors.
5. Cancel generation and unload model/context.
6. Never silently fall back to cloud inference.

## Upstream references
- https://github.com/ggml-org/llama.cpp
- https://github.com/ggml-org/llama.cpp/tree/master/examples/llama.android
- https://github.com/ggml-org/llama.cpp/blob/master/docs/android.md

Pin a tested commit and record NDK/CMake versions before native integration. The upstream default branch may change.
