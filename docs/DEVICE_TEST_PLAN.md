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


## Performance Baseline & After (v0.8.0)

Record the following on POCO F5 (Android 15, 8 GB RAM) for **both** the v0.7.0 APK and the v0.8.0 APK. Label each result clearly as `ACTUAL` (measured on device), `ESTIMASI` (derived from code/logs), or `BELUM TERUKUR`.

### Cold Start (app process fresh, no model loaded)
- `init_total_ms`: Time from app launch to first UI interactive (LumiDiagnostics `perf_local cold=true,init_ms=...`)
- `model_load_ms`: Time to load GGUF + prepare context + prefill system prompt
- `available_memory_before_load` / `after_load`: From `available_memory_bytes` in diagnostics

### Local Inference (Qwen3.5-4B-Q4_K_M or configured model)
For each turn, export diagnostics and record:
- `prefill_ms`: Time from generate start to first raw token (includes user prompt decode)
- `ttft_raw_ms`: Same as prefill_ms (first raw token arrival)
- `ttft_vis_ms`: Time to first visible token after reasoning filter
- `total_ms`: End-to-end response time
- `raw_pieces`: Number of raw token chunks emitted by native
- `vis_chars`: Visible characters after filter
- `shift_count` (if logged): Number of context shifts during conversation
- Peak RSS (via `adb shell dumpsys meminfo` or `Debug.MemoryInfo`)

**Scenarios:**
1. Short prompt (≤50 chars), first turn after load
2. Medium prompt (200-500 chars) with memories
3. Long conversation (10+ turns) — observe context shift behavior, no empty responses
4. Stop generation mid-prefill (tap Stop while "Lumi sedang mengetik…" with empty bubble)
5. Stop generation mid-stream
6. New Chat (fast reset) — measure time to ready
7. Switch system prompt (fast replaceSystemPrompt) — measure time
8. Switch model (local→cloud→local) — measure reload vs fast reset

### Cloud Inference (OpenAI / OpenRouter / Gemini / Custom)
For each turn, export diagnostics and record:
- `conn_headers_ms`: TCP+TLS+HTTP headers time
- `first_sse_ms`: Time to first `data:` line
- `ttft_vis_ms`: Time to first visible token
- `total_ms`: End-to-end
- `http_status`: 200/401/429/5xx
- `chunks`: Number of SSE content chunks
- Connection reuse: Does 2nd turn show lower `conn_headers_ms`?

**Scenarios:**
1. First turn (cold connection)
2. Second turn within 30s (keep-alive reuse expected)
3. Turn after 5min idle (connection may be closed by provider)
4. 429 retry (if provider returns it)
5. Invalid API key (401) — verify user-facing message
6. Network timeout — verify graceful error

### UI Responsiveness
- Token stream at ~30-50 chars/s: no jank, smooth scroll
- Auto-scroll: only when user at bottom; respects manual scroll-up
- Sanitization: no per-token recomposition of old bubbles
- RAM during sustained 5-min generation: no unbounded growth

### Stability (repeated cycles)
- Load → generate 5 turns → unload → reload → generate 5 turns (repeat 10×)
- Check for: crashes, ANR, memory leaks (rising native heap), orphan inference (engine state stuck)

### Export & Logs
- Export diagnostics after each scenario via Settings → "Ekspor log diagnostik"
- Verify log contains `perf_local` / `perf_cloud` lines without prompts or API keys
- Share log for analysis
