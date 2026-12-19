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
5. Stream a short response and verify the UI updates token-by-token.
6. Cancel generation mid-response and confirm native generation stops cleanly.
7. Unload/reload repeatedly; check for leaks and crashes.
8. Run a sustained generation test and monitor thermal throttling.
9. Repeat after app process restart and with airplane mode enabled.
10. Open **Kepribadian**, change each slider/frequency/quiet-hours value, save, and confirm values survive an app restart; verify the header shows the selected behavior mode alongside mood.
11. Send technical, curious, affectionate, and playful messages; confirm mode changes are sensible, do not dump internal labels/numbers into chat, and persist across restart.
12. Enable initiative notifications, grant `POST_NOTIFICATIONS`, and confirm the `Inisiatif Lumi` channel exists and one initiative fires without a background service; check quiet hours (default 22:00–07:00), disabled state cancellation, duplicate-free delivery, and re-arming after reboot/timezone change.
13. Add explicit memories in each category (`Personal`, `Episodic`, `Relationship`, `Contextual`), verify legacy-category load after upgrade, dedupe/update, forget/delete, and that achievements create a relationship milestone shown without invented memories.
14. Switch between local GGUF and Cloud API mode and confirm `<lumi_behavior>`, `<relationship_context>`, `<lumi_affect>`, and memory guidance are applied consistently with no identity/meta leakage.

Do not increase context or add acceleration flags until the baseline is stable. Do not infer performance from RAM capacity alone.
