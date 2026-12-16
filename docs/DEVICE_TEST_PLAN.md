# POCO F5 device test plan

Target: Snapdragon 7+ Gen 2, 8 GB RAM.

Record:
- Model architecture, quantization, filename, and file size
- llama.cpp commit and native build flags
- Context, thread count, and batch settings
- Load time and generated tokens/second
- Peak memory (including native allocations where observable)
- Temperature/throttling and battery drain
- Crash/ANR behavior across repeated load/generate/unload cycles

Sequence:
1. Cold start without a model.
2. Import a local GGUF and verify the private copy.
3. Load a small model at 2,048 context.
4. Stream a short response.
5. Cancel generation mid-response.
6. Unload/reload repeatedly.
7. Try 4,096 context only if memory headroom is safe.

Do not infer performance from RAM capacity alone.
