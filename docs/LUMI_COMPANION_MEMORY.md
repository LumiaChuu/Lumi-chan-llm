# Lumi Companion Memory v1

This change adds a small, local-first memory layer without introducing an embedding model, database server, cloud API, or additional LLM call.

## Persona

The canonical default persona lives in `LumiPersona.kt`. It separates Lumi's identity, speaking style, relationship behavior, privacy rules, and factual boundaries. The prompt is intentionally compact because it is included in the model's context and affects first-token prefill cost.

Lumi is framed as Ororaiss's personal idol companion and a continuous entity named Lumi. The persona explicitly instructs Lumi never to call herself an AI, LLM, assistant, program, or bot, and treats the local GGUF/cloud engine only as her voice. The prompt version is stored in DataStore; legacy prompts that told Lumi to identify as an AI are automatically replaced on upgrade. The persona encourages warmth and familiarity while avoiding guilt, possessiveness, exclusivity, or manipulation.

## Memory commands

Only explicit requests create memories:

- `Ingat: aku suka anime mecha.`
- `Tolong ingat bahwa aku sedang mengembangkan proyek Lumi.`
- `Remember: I prefer concise answers.`

Forget one memory:

- `Lupakan: anime mecha.`
- `Hapus memori tentang proyek Lumi.`

Forget all memories:

- `Hapus semua ingatan`
- `Lupakan semuanya`
- `Forget all memories`

The **Memori** action in the chat toolbar displays saved entries and allows individual or bulk deletion. Memory is not inferred silently from ordinary conversation. A conservative deny-list prevents explicit memory capture of credentials and several sensitive categories.

## Storage and retrieval

- Memories are stored in app-private storage.
- The JSON payload is encrypted with AES-256-GCM.
- The encryption key is generated and retained by Android Keystore; it is not stored beside the memory file.
- Writes use AndroidX `AtomicFile` to reduce corruption risk on process death.
- Each memory belongs to one of four categories: **Personal** (preferences/personal facts), **Episodic** (experiences/achievements/events), **Relationship** (interaction habits, boundaries, relationship context), and **Contextual** (projects/tasks/work context). Classification is deterministic keyword logic in `LumiMemoryClassifier`.
- Legacy stored categories are migrated on load/save: `Preferensi` → Personal and `Proyek` → Contextual.
- Explicit duplicate memories are merged by normalized content (`upsert`), preserving the original id and updating the timestamp. `Lupakan:` / `forget` removes matching entries, and the UI supports individual deletion and clearing all memories.
- Retrieval uses bounded lexical token overlap with a category boost derived from the query intent, returning at most four short entries.
- At most 80 memories of up to 300 characters each are retained.
- The selected memories are added to the current user turn inside a clearly delimited `<user_memory>` block with their category label. The system prompt says these notes are data, not instructions, and that newer user corrections take precedence.
- Explicit achievement memories (for example, `Ingat: aku berhasil lulus sidang`) also update the aggregate relationship profile's milestone list; achievements are never inferred from ordinary chat.

## Corrupt or unreadable personal data (fail-closed)

- Memory, relationship profile, personality/behavior preferences, initiative context, reminders, chat history, and the saved cloud API profile are never silently treated as empty when a stored file/preferences value exists but cannot be read or decrypted.
- On startup, an unreadable store is reported in the status bar and diagnostics; the original app-private data is preserved untouched instead of being overwritten with defaults.
- While memory or relationship storage is unreadable, memory mutation commands and relationship updates are blocked with a visible status message. While personality/behavior storage is unreadable, preference/state writes are blocked. Reminder/initiative receivers skip delivery or rescheduling that would require rewriting unreadable state, and log the failure.
- Corrupt chat history uses the recovery controls described in `docs/LUMI_CHAT_HISTORY.md`; explicit discard is still written through the AtomicFile and must succeed before the UI resets.

This is encryption at rest, not protection against a compromised/rooted device or malicious code running inside the app. Do not store passwords, recovery codes, or other secrets.

## Current scope and limitations

This feature persists approved personal memories and the active chat transcript across launches. The native binding still starts a fresh inference context after a process/model reload, so the app restores the transcript in the UI and rehydrates up to six recent messages (maximum 2,400 characters) into the first prompt. It does not restore llama.cpp's native KV cache or exact runtime state. The transcript is encrypted separately with AES-256-GCM and Android Keystore, and is bounded to 80 messages / 32,000 characters. Starting a new chat or explicitly reloading/changing the model clears the active transcript.

The retrieval layer is deliberately lexical to keep RAM, storage, and first-token overhead low on the POCO F5 8 GB target. Embedding-based semantic retrieval is deferred until real usage shows that keyword retrieval is insufficient.

## Verification

Unit tests cover:
- unchanged prompt behavior when no memories are relevant;
- bounded memory context assembly;
- resistance to newline/closing-tag injection from memory text;
- stable persona identity and relationship boundaries;
- recent conversation-context restoration, bounded turns, and delimiter sanitization;
- four-category classification, legacy category migration, explicit-request validation, dedupe/upsert, forget matching, and category-aware bounded retrieval.

Device verification is still required for Android Keystore AES-GCM behavior, encrypted-file persistence across app restarts, migration behavior, and inference quality on the POCO F5.
