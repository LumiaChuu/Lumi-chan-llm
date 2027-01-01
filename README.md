# Lumi-chan LLM

Android-first local AI companion with an optional, explicitly configured cloud API mode. Initial target: POCO F5 (Snapdragon 7+ Gen 2, 8 GB RAM).

## Current implementation

- Kawaii pastel Jetpack Compose chat UI backed by `LumiChatViewModel` (`StateFlow` UI state), with Lumi avatar in the header/status card/chat bubbles and a custom launcher icon built from `lumi.png`
- **Local inference:** GGUF import through Android Storage Access Framework with progress, cancellation, free-space check, streaming copy, and GGUF header validation
- Model library in app-private storage with listing, switching, deletion, and rollback to the previous model if a new one fails to load
- **Cloud inference (opt-in):** OpenAI, OpenRouter, Google Gemini (OpenAI-compatible endpoint), and custom HTTPS OpenAI-compatible endpoints via the **API** dialog
- API profile and key encrypted with AES-256-GCM using an Android Keystore key; saving is read back and verified, errors stay visible in the **API** dialog, and the dialog clearly shows when a key is stored instead of leaving the field blank. A second app-private recovery copy protects against Android Keystore key invalidation; the key is never shown in UI state or diagnostics
- **Lumi entity persona:** canonical persona in `LumiPersona.kt` v9 (creator Ororaiss, Indonesian voice, Lumi as a continuous entity who never self-identifies as an AI/model/bot, healthy boundaries, living emotions, and real Android utilities). Legacy AI-identity and v8 prompts are migrated automatically on upgrade
- **Dynamic personality & initiative system (0.7.0):** deterministic behavior engine (`LumiBehaviorEngine.kt`) selects Focus / Curious / Affection / Genki from conversation signals, mood/memory context, and user preference weights, while six simulated emotional parameters (energy, affection, curiosity, playfulness, focus, initiative in 0.0–1.0) transition smoothly and persist across restarts; a private `<lumi_behavior>` prompt block guides both local GGUF and Cloud API models without replacing Lumi's identity. Configurable in the **Kepribadian** dialog (Genki 85%, Affection 85%, Curious 75%, Playful 70%, Focus 95%, Initiative 70%, frequency Jarang/Seimbang/Sering, quiet hours 22:00–07:00, enable/disable). See `docs/LUMI_PERSONALITY_AND_INITIATIVE.md`
- **Proactive initiatives (Android-native, no background service):** `AlarmManager` + `BroadcastReceiver` schedule at most one pending initiative for scheduled greeting, contextual greeting, reminder follow-up, project progress, conversation continuation, and milestone celebration with a dedicated **Inisiatif Lumi** notification channel, persisted plan/delivery state, duplicate prevention per kind per day, frequency/intensity spacing, quiet hours, notification permission checks, and boot/time/timezone/app-update re-arming
- **Emotions that feel human:** persistent affective state (`LumiEmotion.kt`, 11 feelings) reacts to Ororaiss's messages, fades naturally over time, appears as a visible mood badge/avatar tint, and is injected into each prompt as private `<lumi_affect>` guidance without exposing labels or scores
- **Reminders & Android utilities:** natural Indonesian/English chat commands create persisted one-shot reminders (`AlarmManager`, notification channel, boot/time-change rescheduling, Android 13+ notification permission request, exact-alarm permission helper) and execute safe utilities (open installed apps/validated http/https URLs/settings, web search, set alarm/timer via system Clock, open SMS draft, open dialer). A reminder is removed only after its notification posts; failed/revoked delivery keeps it persisted for retry on startup/boot/time-change. Management UI is available in the **Pengingat** chip. Fired reminders also feed context for one-shot initiative follow-up notifications
- **Chat without a loaded model:** reminder and utility commands still work even before a GGUF is imported or when Cloud API is not configured
- **Encrypted memory & relationship profile:** explicit `Ingat:` / `Lupakan:` / `Hapus semua ingatan` commands, four memory categories (Personal, Episodic, Relationship, Contextual) with legacy migration, normalized dedupe/update, bounded category-aware retrieval, review/delete UI; aggregate relationship profile (closeness, meaningful interactions, milestones) persisted in encrypted `lumi_relationship.enc` and injected via `<relationship_context>` (see `docs/LUMI_COMPANION_MEMORY.md` and `docs/LUMI_HYBRID_RELATIONSHIP.md`)
- **Encrypted chat history:** active transcript persisted across launches and bounded recent context rehydrated into the first prompt after a model load; corrupt history enters recovery mode and failed clears keep the old transcript (see `docs/LUMI_CHAT_HISTORY.md`)
- **Fail-closed storage & stability hardening:** unreadable personal-data stores are never silently treated as empty — startup warns, preserves original files, blocks conflicting mutations, removes empty assistant placeholders on cancel/failure, serializes commands against busy state, verifies reminder delivery before deletion, and validates utility URLs (`docs/LUMI_STABILITY_HARDENING.md`)
- Streamed reasoning-filter guards so explicit reasoning markers are not shown in chat
- Privacy-conscious diagnostics log (device/memory/error metadata only, never chat text, memories, prompts, or API keys) with export through the document picker
- llama.cpp Android binding pinned via the project fork (`LumiaChuu/llama.cpp`) with a mobile memory patch (no extra CPU weight-copy buffers, 4096 context, Q8_0 KV cache, 256-token batches)
- RAM preflight only **warns** about large GGUF files (for example 7B Q4 on an 8 GB phone); loading is never blocked, so big models may be slow or get the app closed by Android
- Legacy native-library packaging (`extractNativeLibs=true`) verified in CI so GGML CPU backends can be loaded with `dlopen()`
- Unit tests run in CI

**Validation status:** the debug APK builds and JVM unit tests pass in GitHub Actions. Native model loading for the 2.7–2.8 GB 4B Q4/Q5 test models was verified directly against the packaged arm64 libraries (`~2.9–3.1 GB` RSS with the memory patch at 4096 context and Q8_0 KV); full UI/device behavior after a new install, generation quality, switching, cancellation, sustained inference, Keystore encryption across relaunch, and real cloud API calls still require user-side verification. Cloud API calls need user-supplied credentials and are not exercised by unit tests.

## Architecture notes

- `LumiChatViewModel` owns chat state and all runtime operations; `MainActivity` only renders state and forwards events.
- Native llama.cpp keeps conversation state in memory only and the pinned binding cannot save/restore its KV cache. After a fresh model load the UI restores the encrypted transcript and rehydrates a bounded recent portion into the next prompt. Starting a new chat or changing/reloading a model clears the active transcript.
- Switching between cloud and local reloads the local model so the native context matches the visible transcript.
- The upstream inference engine is a process-wide singleton whose `destroy()` permanently cancels its internal scope, so the app switches models with `unloadModel()` + `loadModel()` and never calls `destroy()`.
- Imported models live in `filesDir/models` under sanitized display names; duplicate names get a numeric suffix.
- The relationship core (`RelationshipEngine`, `RelationshipProfile`, `LumiRelationshipStore`) is wired into inference and persistence: explicit meaningful-interaction signals update the profile, achievement memories record milestones, and the encrypted profile is restored on launch and injected as bounded `<relationship_context>` guidance (`docs/LUMI_HYBRID_RELATIONSHIP.md`).
- Behavior mode selection and simulated emotional state are owned by the app (`LumiBehaviorEngine`, `LumiPersonalityStore`), not delegated to the LLM; every chat turn transitions state deterministically and injects a compact `<lumi_behavior>` block that the model only expresses as Lumi. Initiative notifications are computed by `LumiInitiativeEngine` and scheduled by `LumiInitiativeScheduler` via `AlarmManager` with a manifest-registered receiver and SharedPreferences state (`lumi_personality`, `lumi_initiative`), avoiding any long-lived background process.
- Cloud mode is stateless on-device: each request sends the system prompt, bounded recent transcript, approved memory context, and the latest user message directly to the selected provider.

## Target device profile

| Item | Target |
|---|---|
| Device | POCO F5 |
| SoC | Snapdragon 7+ Gen 2 |
| RAM | 8 GB |
| Model class | 1.5B–3B instruct GGUF Q4 recommended; 4B Q4/Q5 works when memory allows; 7B Q4 is rejected |
| Initial context | 4096 tokens (patched binding), 256-token batches, Q8_0 KV cache |
| Backend | CPU-first; acceleration evaluated separately |

Actual performance depends on model architecture, quantization, context/KV cache, Android memory pressure, and native build flags.

## Requirements

- Android Studio with Android SDK Platform 36
- JDK 17
- Gradle 8.14.3
- Android NDK 29.0.13113456
- CMake 3.31.6
- Android 13 (API 33) or newer

The official Android binding currently requires minSdk 33; the app minimum was raised accordingly.

## Get the source

The runtime is a pinned submodule. Clone with submodules:

```bash
git clone --recurse-submodules https://github.com/LumiaChuu/Lumi-chan-llm.git
cd Lumi-chan-llm
```

If the repository was cloned without submodules:

```bash
git submodule update --init --recursive
```

Open the root project in Android Studio, sync Gradle, and run the `:app` configuration on an API 33+ device. With Gradle 8.14.3 installed, the unit tests and debug APK tasks are:

```bash
gradle :app:testDebugUnitTest
gradle :app:assembleDebug
```

## llama.cpp revision

Upstream: https://github.com/ggml-org/llama.cpp

Pinned fork: https://github.com/LumiaChuu/llama.cpp branch `lumi/android-runtime-optimizations`, commit `4dfa1281a5c7616a91ef0e7c5642036be8b1b05b`.

The fork's Android binding adds mobile memory/runtime optimizations plus `cancelGeneration()`, `resetConversation()`, and `replaceSystemPrompt()` in the Kotlin `InferenceEngine` interface. Context/thread/temperature controls are intentionally not presented as working in the UI. `ModelMemoryGuard` additionally rejects models larger than 45% of device RAM (and loads when available RAM is below 900 MB) before calling native code.

## Privacy

- **Local mode is fully offline** and works with the declared `INTERNET` permission unused.
- **Cloud mode is opt-in only:** choosing a provider, entering an API key, and saving the configuration sends prompts, bounded conversation context, and approved memories to that provider. No automatic fallback or silent upload exists.
- API keys, memories, and chat transcripts are stored in app-private storage encrypted with AES-256-GCM keys held by Android Keystore. This protects data at rest, not against a compromised/rooted device or malicious code running in the app. Do not store passwords, recovery codes, or other secrets.
- On-device diagnostics never record chat messages, memories, prompts, or API keys. Export is explicit through the document picker.

## Features and commands

- **Kepribadian:** dialog for behavior intensity sliders (Genki, Affection, Curious, Playful, Focus), initiative intensity, frequency (Jarang/Seimbang/Sering), and quiet hours; saving requests notification permission if initiative is enabled and not yet allowed.
- **Memori:** `Ingat: ...`, `Lupakan: ...`, `Hapus semua ingatan`; four categories (Personal/Episodic/Relationship/Contextual); review/delete via the **Memori** action.
- **Reminders:** `ingatkan aku 10 menit lagi untuk minum obat`, `ingatkan aku besok jam 7 pagi untuk bangun`; repeating ones with `ingatkan aku setiap hari jam 7 pagi ...` or `setiap senin jam 8 ...` (daily/weekly with a clock time). Notifications have **Tunda 10 mnt** and **Selesai** actions. View/delete and check notification/exact-alarm permissions via the **Pengingat** action.
- **Catatan:** `Catatan: beli susu besok` in chat, or share text from any app to Lumi-chan via the Android share menu. Notes are listed (and deleted) via the **Catatan** action; they are stored in app-private storage (not Keystore-encrypted, and not part of the backup).
- **Ringkasan hari ini:** `ringkasan hari ini` / `agenda pagi` lists today's remaining reminders offline. Reminders postponed 3+ times get a gentle nudge in the notification and the summary.
- **Ringkasan pagi otomatis:** opt-in in **Pengaturan → Ringkasan pagi** (06:00–09:00 or off). A daily notification lists today's remaining reminders and the note count; it is built on the device, offline, and re-armed after reboot/time change. Needs notification permission.
- **Sapaan berkesinambungan:** after 3+ hours away, Lumi's first line refers to how the last chat ended (checks in gently if you sounded tired/stressed, notes a late night, or picks up the last topic; commands such as notes are never quoted).
- **Avatar berekspresi:** the header and the live status avatar show one of 14 faces (neutral, happy, laughing, excited, wink, pouty, shy, sad, crying, angry, sleepy, thinking, confused, surprised) cut from Lumi's labelled expression sheet, chosen from her current mood and its strength (a strong playful mood laughs, a mild one winks; deep sadness cries; pouting shows the pouty face).
- **Avatar hidup (gratis, tanpa Live2D):** the header avatar breathes gently, blinks at random intervals and bounces slightly while Lumi is replying; it follows the system "remove animations" setting. Built from the expression faces, no extra SDK or license.
- **Gerakan ekspresif:** faces now crossfade, pop with a spring when the expression changes, sway gently, and have small gestures per mood (hop when laughing/excited, shake when angry/pouty, droop when sad, slow nod when sleepy, head tilt when thinking/confused, small head bob while replying). All of it respects the system "remove animations" setting.
- **Ritme hari:** Lumi's tone shifts with the time of day (fresh morning, relaxed afternoon, warm evening, soft and sleepy late night); her idle face turns sleepy after midnight. She looks confused when a command or reply fails, and surprised when you return after 3+ days away.
- **Hubungan yang tumbuh:** her way of speaking follows closeness (shy and polite at first, then relaxed, teasing, and very open), plus a few small quirks (likes cute things, chatting and stars; dislikes boring things and bugs).
- **Model cadangan (API):** optional second model ID in the **API** dialog, used once if the primary fails with 402/404/429/5xx before replying.
- **Tema ungu:** the whole UI now uses a lavender/purple palette matching the app icon.
- **Cek pembaruan:** **Pengaturan → Cek pembaruan** asks the public GitHub Releases API for the latest tag and links to the release page when a newer one exists. It never downloads or installs anything.
- **Tes koneksi model:** the **API** dialog has a button that sends one tiny request with the typed key/model/base URL, so mistakes show up before saving.
- **Widget layar utama:** add the "Lumi-chan" widget; it shows her face for the time of day and one line per day, and opens the chat when tapped.
- **Ketuk avatar:** tapping the header avatar makes her react (surprised, shy, wink, pouty, finally angry if you keep poking).
- **Level kedekatan:** a heart bar under the title shows the closeness level (Baru kenal → Mulai akrab → Dekat → Sangat dekat); a level-up shows in the status line.
- **Hari spesial:** once a day she greets New Year's Eve/Day and "days together" milestones (7, 30, 100, 200, 365, ... days since the first recorded milestone).
- **Koleksi ekspresi:** tap the level bar to open the gallery of the 14 faces; each unlocks the first time you see it.
- **Kesadaran Lumi (opsional, mati secara default):** **Pengaturan → Kesadaran Lumi** has three switches. *Baterai*: Lumi gently mentions charging at 20% or less. *Kalender*: she sees up to three remaining events of today (needs the calendar read permission; titles only). *Cuaca*: current weather from Open-Meteo using your coarse location rounded to 0.1° (needs the approximate-location permission; last known location only). Only short hints are added to the prompt; with a Cloud API they are sent to that provider.
- **Kebiasaan begadang:** if you chatted between 00:00 and 05:00 on 3 of the last 7 days, Lumi is a little gentler about rest at night. Only the dates are kept on the device.
- **Fokus bareng Lumi:** the **Fokus** chip starts a 15/25/45 minute session with a countdown on the chip and a celebration when it ends. The timer runs while the app is open.
- **Omikuji:** type `omikuji` or `ramalan hari ini` for a fortune (six levels, lucky colour and item); it stays the same all day. Offline, for fun.
- **Suit lawan Lumi:** `suit batu`, `suit gunting` or `suit kertas`; she reacts with a matching face (laughs when she wins, pouts when she loses).
- **Panggilan khusus:** `panggil aku Rina` makes Lumi use that name now and then; `lupakan panggilan` removes it. Only letters, digits, spaces and . _ - are kept (24 characters max). The name is stored on the device and added to the prompt.
- **Tanpa batas ukuran model:** a GGUF is never refused for being too big. If it is large for your RAM (over 45%, or less than 900 MB free) a heads-up appears on the model card. The weights are memory-mapped, so a big model may load but run slowly, and Android may close the app if memory runs out.
- **Impor model lebih cepat:** a GGUF is copied descriptor-to-descriptor in 16 MB chunks (stream copy with a 1 MB buffer as fallback), instead of reading through the content provider in 128 KB pieces.
- **Mode Tenang & gaya bicara:** Lumi switches to a calm, gentle mode when you sound tired or stressed (or it is very late at night). Formality, emoji level and reply length are set in **Kepribadian → Gaya bicara**.
- **Cadangan terenkripsi:** **Pengaturan → Cadangkan & pulihkan data Lumi** writes memories, relationship profile, reminders and personality to a file encrypted with your password (PBKDF2-SHA256 + AES-256-GCM). Chat history and API keys are not included. Restoring merges (newer memories win, nothing is deleted). The password cannot be recovered.
- **Android utilities:** `pasang timer 5 menit untuk masak`, `pasang alarm jam 6 pagi`, `buka WhatsApp`, `buka google.com`, `cari di google anime terbaik`, `kirim sms ke 0812... isi halo`, `telepon 0812...`, `buka wifi`.
- **Cloud/local switch:** **API** dialog; shows saved provider/key status and active mode, surfaces save/verification errors, and keeps the dialog open until the save succeeds. "Hapus API" removes the encrypted credentials and returns to local mode.
- **Diagnostics:** **Pengaturan → Ekspor log diagnostik**.
- **New chat:** `+` action clears the active transcript (and reloads the local model if loaded) only after the persisted history clear succeeds; on failure the old transcript stays visible and on disk.

## Publishing a GitHub Release

APKs are distributed **only through GitHub Releases**. The **Android build** workflow does not upload Actions artifacts, so it is not affected by Actions artifact storage quota.

**Automatic (recommended):** bump `versionCode` and `versionName` in `app/build.gradle.kts` and merge to `main`. When a push to `main` passes the unit tests and the tag `v<versionName>` does not exist yet, the workflow publishes that Release. Pushes that do not change the version (the tag already exists) are plain build/test runs and publish nothing.

**Manual:** open **Actions → Android build → Run workflow**, enable `publish_release`, and enter the tag (for example `v0.8.1` or `v0.8.1-rc1`). The tag must match `versionName`, and the run fails if the tag or release already exists; the workflow never overwrites a tag or release.

For every Release the workflow rebuilds the debug APK from the tested commit, checks that native libraries are extracted, creates the Release with `app-debug.apk`, `SHA256SUMS` and `build-info.txt`, then downloads the published APK and re-verifies its SHA-256. The APK is signed with the committed public debug key so updates install over each other. Pull requests only build and test.

## Model suggestions for a 7–8 GB phone

The engine is text-only (no image input), so pick plain **Instruct** GGUF files (not VL, not Thinking) in **Q4_K_M**, about 2–2.5 GB for a 3–4B model. Models with newer architectures may fail to load if the pinned llama.cpp does not support them yet. Uncensored/abliterated community models that fit:

- Qwen3-4B abliterated (mlabonne), e.g. `bartowski/mlabonne_Qwen3-4B-abliterated-GGUF`
- Gemma-3-4B-it abliterated (huihui-ai), look for a GGUF conversion
- Qwen3-4B-Instruct-Uncensored (n0ctyx)

These are third-party models; their behavior and licenses are the model authors' responsibility.

## Docs

- `docs/LUMI_CHAT_HISTORY.md`
- `docs/LUMI_COMPANION_MEMORY.md`
- `docs/LUMI_CLOUD_API.md`
- `docs/LUMI_HYBRID_RELATIONSHIP.md`
- `docs/LUMI_PERSONALITY_AND_INITIATIVE.md`
- `docs/LUMI_EMOTIONS_AND_UTILITIES.md`
- `docs/LUMI_STABILITY_HARDENING.md`

## License

No project license has been selected yet. The llama.cpp submodule retains its upstream license and notices; see `THIRD_PARTY_NOTICES.md` and review third-party licensing before distribution.
