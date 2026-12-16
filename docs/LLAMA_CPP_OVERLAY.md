# llama.cpp Android overlay

This project keeps the llama.cpp submodule pinned at `08c00f2becc85024ef5cb4d705e402bf9a65b0a0`. Do not edit the submodule revision to apply these compatibility fixes.

The root Gradle task `applyLlamaCppOverlay` copies the maintained overrides from `patches/llama.cpp` into the pinned submodule before the `:llama` Kotlin/native build tasks run.

## Included fixes

- Enables Jinja chat-template rendering and passes `enable_thinking = false` through `common_chat_format_single`, which is required for Qwen3.5 templates that support the thinking flag.
- Corrects the native generation stop position so the user prompt length is not counted twice.
- Rejects oversized prompts instead of truncating the token stream while retaining a different full message in the logical chat history.
- Commits partial assistant output on cancellation or token-limit completion, keeping native history aligned with text already emitted to the UI.
- Keeps the upstream source revision unchanged; the overlay is reapplied automatically during builds.

## System-prompt delivery and Gemma 3

The app's persona prompt follows this path:

1. `MainActivity` initializes the editable prompt from `LumiPersona.SYSTEM_PROMPT`.
2. Model import and model reload pass that prompt to `LlamaCppEngine.loadModel`.
3. `LlamaCppEngine` awaits model loading, then calls `InferenceEngine.setSystemPrompt` immediately afterward, as required by the binding API.
4. The native `processSystemPrompt` handler resets the previous conversation and stores the prompt as the first `system` message when the GGUF has an explicit chat template.
5. The first and subsequent user turns are formatted through the model's GGUF Jinja chat template with the stored system message in conversation history.

Gemma 3's chat format supports a leading system message: its template folds that content into the prefix of the first user turn. Therefore the app does not need a Gemma-specific prompt bypass or a hard-coded model-name check. The updated Lumi persona makes creator identity facts explicit and marks them as fixed character facts, while allowing fictional invention only inside explicitly fictional roleplay.

The first-turn formatter must carry the stored `system` message into the same Jinja render as the first `user` message. It deliberately skips rendering a system-only prefix (some templates reject that input), but it must not drop the pending system message. A runtime guard checks that each pending system message's content appears in the complete first-turn rendering; if a template omits it, native generation is rejected and the Kotlin Flow surfaces the error to the UI instead of silently generating an un-persona-guided answer.

A successful call to `setSystemPrompt` confirms that the prompt was accepted by the native binding; it does not guarantee that every model will follow every instruction. Creator identity and roleplay consistency must still be verified with on-device prompts after loading the target GGUF.

## Build

Run the normal Android build, for example:

```bash
./gradlew :app:assembleDebug
```

The first build requires the llama.cpp submodule to be initialized. The overlay task writes patched source files into the local submodule working tree; those generated modifications are not commits to the submodule and can be recreated from this directory at any time.

## Verification note

The patch is source-reviewed against the pinned upstream revision. A full Android/NDK build and on-device inference test with the selected Gemma 3 GGUF are still required before treating runtime behavior as verified.
