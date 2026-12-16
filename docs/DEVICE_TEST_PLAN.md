# POCO F5 device test plan

Target: POCO F5, Snapdragon 7+ Gen 2, 8 GB RAM.

## Record

- Android build/version and available memory
- Model architecture, quantization, filename, and file size
- llama.cpp commit and native build flags
- Upstream default context behavior
- Load time and generated tokens/second
- Peak memory (including native allocations where observable)
- Temperature/throttling and battery drain
- Crash/ANR behavior across repeated load/generate/unload cycles

## Sequence

1. Install the debug build on Android API 33+.
2. Cold start without a model; confirm native runtime initialization.
3. Import a local GGUF and verify the private copy.
4. Load a small instruct model and record load time/memory.
5. Immediately after a fresh load, ask `siapa penciptamu?` as the first user turn. Verify that the answer identifies Ororaiss; this isolates system-prompt delivery from conversational history.
6. Stream a short response and verify the UI updates token-by-token.
7. Cancel generation mid-response and confirm native generation stops cleanly.
8. Unload/reload repeatedly; check for leaks and crashes.
9. Run a sustained generation test and monitor thermal throttling.
10. Repeat after app process restart and with airplane mode enabled.

Do not increase context or add acceleration flags until the baseline is stable. Do not infer performance from RAM capacity alone.
