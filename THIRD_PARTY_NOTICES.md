# Third-party notices

This project includes the following third-party component:

- **llama.cpp** — https://github.com/ggml-org/llama.cpp
  - Included as the pinned Git submodule `third_party/llama.cpp` from the project fork https://github.com/LumiaChuu/llama.cpp (branch `lumi/android-memory-fix`, commit `d6352eb8c0d9af25d09466f74e4b3ed32af81679`, based on upstream `08c00f2becc85024ef5cb4d705e402bf9a65b0a0`).
  - Local modification in `examples/llama.android/lib/src/main/cpp/ai_chat.cpp`: disable extra KleidiAI/REPACK CPU weight buffers, 4096 context, 256-token batch, Q8_0 KV cache, and clear stale native pointers on unload.
  - The Android library module `examples/llama.android/lib` is built as part of the app.
  - Upstream license and copyright notices are retained in the submodule's `LICENSE` file.

No license has been chosen yet for the application code in this repository itself.
