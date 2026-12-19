# Third-party notices

This project includes the following third-party component:

- **llama.cpp** — https://github.com/ggml-org/llama.cpp
  - Included as the pinned Git submodule `third_party/llama.cpp` from the project fork https://github.com/LumiaChuu/llama.cpp (branch `lumi/android-runtime-optimizations`, commit `4dfa1281a5c7616a91ef0e7c5642036be8b1b05b`).
  - Local modifications in the fork's Android binding (`examples/llama.android/lib`) include mobile memory/runtime optimizations and Kotlin runtime helpers (`cancelGeneration`, `resetConversation`, `replaceSystemPrompt`).
  - The Android library module `examples/llama.android/lib` is built as part of the app.
  - Upstream license and copyright notices are retained in the submodule's `LICENSE` file.

No license has been chosen yet for the application code in this repository itself.
