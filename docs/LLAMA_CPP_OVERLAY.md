# llama.cpp Android overlay

This project keeps the llama.cpp submodule pinned at `08c00f2becc85024ef5cb4d705e402bf9a65b0a0`. Do not edit the submodule revision to apply these compatibility fixes.

The root Gradle task `applyLlamaCppOverlay` copies the maintained overrides from `patches/llama.cpp` into the pinned submodule before the `:llama` Kotlin/native build tasks run.

## Included fixes

- Enables Jinja chat-template rendering and passes `enable_thinking = false` through `common_chat_format_single`, which is required for Qwen3.5 templates that support the thinking flag.
- Corrects the native generation stop position so the user prompt length is not counted twice.
- Rejects oversized prompts instead of truncating the token stream while retaining a different full message in the logical chat history.
- Commits partial assistant output on cancellation or token-limit completion, keeping native history aligned with text already emitted to the UI.
- Keeps the upstream source revision unchanged; the overlay is reapplied automatically during builds.

## Build

Run the normal Android build, for example:

```bash
./gradlew :app:assembleDebug
```

The first build requires the llama.cpp submodule to be initialized. The overlay task writes patched source files into the local submodule working tree; those generated modifications are not commits to the submodule and can be recreated from this directory at any time.

## Verification note

The patch is source-reviewed against the pinned upstream revision. A full Android/NDK build and on-device Qwen3.5 inference test are still required before treating runtime behavior as verified.
