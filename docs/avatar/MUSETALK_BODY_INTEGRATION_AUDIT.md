# Audit Integrasi MuseTalk-Body untuk Avatar Lumi

- **Tanggal audit:** 23 Desember 2026
- **Repositori yang diaudit:** `LumiaChuu/Lumi-chan-llm` — `origin/main` `4413f4f232a2d5c48453c7624905016cb3cd59f3` (21 Desember 2026, `feat(avatar): validate Cubism model packages`)
- **Referensi utama:** `Hexagon0423/muse-talk-body` — `main` `7a51a164f21a973502d62ea984029679cac7f53c` (commit bertanggal 2026-12-23 +0900 / 2026-12-22T16:12:35Z)
- **Referensi upstream:** `nyosegawa/muse-talk` — `main` `c1e803d65892ca8b90f7077e8ec1f0e74874257e` (22 Desember 2026)
- **Lingkup:** audit komparatif read-only terhadap arsitektur, fitur, lisensi/aset, kesiapan Android, roadmap, pengujian, dan risiko integrasi avatar. Tidak ada perubahan kode produksi, dependency Gradle, workflow CI, aset, atau PR.
- **Batasan integritas:** tidak mengunduh/mengkloning `body.data`, bobot model TTS, aset sampel, Cubism SDK/Core proprietary, atau model `.moc3`; klon referensi hanya dibaca di direktori sementara dan tidak di-commit. Dokumen ini ditulis di branch dokumentasi terpisah (`docs/avatar-musetalk-audit`).

> **Kesimpulan singkat:** MuseTalk-Body berguna sebagai **referensi konsep** untuk kontrak stage semantik, timing per-kalimat, fallback, dan pemisahan audio-envelope dari renderer. MuseTalk-Body **bukan** kandidat dependency atau basis kode untuk Lumi. Lumi tetap aplikasi Android native Jetpack Compose; `LumiEmotion`/`LumiMoodState` tetap sumber kebenaran emosi; Live2D Cubism tetap renderer utama; TTS dan lip-sync tidak dibuat sebelum ada pipeline suara Lumi yang nyata. Keputusan **Phase 3 NO-GO tetap berlaku**.

---

## 1. Ringkasan eksekutif

| Aspek | Temuan |
|---|---|
| Apa itu MuseTalk-Body | Fork web/React dari `nyosegawa/muse-talk` (Apache-2.0): ruang percakapan berbasis browser yang dibuat agen Muse. Fork menambahkan satu commit di atas upstream untuk menampilkan "3D body" dari pack opaque `body.data` (~11 MB, bukan di repo) di dalam `<iframe>`. |
| Apa yang bukan | Bukan Live2D Cubism, bukan SDK Android, bukan mesin TTS native, dan bukan proyek `MuseTalk` audio-driven talking-face milik pihak lain. `body.data` bukan format standar 3D/Live2D. |
| Fitur yang benar-benar ada di kode fork | Loader `ZBODY1\n` + iframe + Blob URL + import map; pengiriman `{mood, emotion}` dan `{level}` ke `BodyStage`; fallback gambar wajah; dan integrasi ke pipeline percakapan/voice upstream. |
| Fitur yang tidak dapat diaudit | Breathing, blinking, dan gerakan mulut berada di dalam pack `body.data` yang opaque; tidak ada source pack di repo. Klaim implementasi detail tersebut harus dianggap **UNVERIFIED**. |
| Pipeline suara MuseTalk | Server/VM: `irodori-cpu` menghasilkan WAV per kalimat; fallback `chibi-tts` via WASM/Node. Browser: `AudioContext` + `AnalyserNode`, RMS `audioLevel()` dipakai untuk menggerakkan level mulut. Tidak ada pipeline ini di Lumi. |
| Arsitektur Lumi (`4413f4f`) | Kotlin/Compose; `LumiEmotion` 11 emosi dan `LumiMoodState` persisten; `ChatUiState.avatarState` diturunkan lewat `LumiAvatarExpressionMapper.fromMood`; avatar masih `R.drawable.lumi_avatar` statis. Sudah ada `LumiAvatarSemanticState`, `LumiAvatarRuntimeReducer`, dan `LumiAvatarModelPackageValidator`; PR24/PR25 masih draft. |
| Suara/TTS Lumi | Tidak ada TTS, audio playback, perekaman, atau pipeline voice di `origin/main`; tidak ada permission `RECORD_AUDIO`, dependency TTS/audio, atau deklarasi OpenGL ES. Status `speaking`/level/lip-sync belum punya sumber data. |
| Rekomendasi | Ambil konsep secara selektif: kontrak input semantik, fallback/timeout/cleanup, envelope audio abstrak, dan disiplin paket/provenance. Tolak `body.data`, iframe tanpa sandbox, TalkStore/server Node, TTS Python/WASM, 10-emosi MuseTalk sebagai pengganti mood Lumi, serta aset/voice sampel. |
| Lisensi | Kode MuseTalk-Body/upstream Apache-2.0; **aset, `body.data`, bobot model, dan hak suara terpisah**. Irodori-TTS memakai MIT + pembatasan etis (tanpa impersonasi tanpa persetujuan); chibi-tts/chibi-yomi/chibi-asr mencantumkan Apache-2.0, tetapi hak suara/output tetap terpisah. Aset sampel tidak otomatis Apache-2.0. Jangan menyalin aset/`body.data`. |
| Keputusan akhir | **Tidak mengadopsi kode/aset MuseTalk-Body.** Lanjutkan desain Lumi Avatar Presentation Engine di atas fondasi Lumi yang ada; mulai Phase 4G (governance/lisensi/kontrak) tanpa membuka implementasi Cubism nyata sampai seluruh gerbang GO Phase 3 terpenuhi. |

---

## 2. Reconnaissance repositori

### 2.1 Versi, lisensi, dan status

| Repositori | Commit/ref yang diaudit | Lisensi metadata | Catatan |
|---|---|---|---|
| `LumiaChuu/Lumi-chan-llm` | `origin/main` `4413f4f232a2d5c48453c7624905016cb3cd59f3` | Belum ada lisensi proyek; `THIRD_PARTY_NOTICES.md` hanya mencantumkan llama.cpp | `origin/main` dua commit di depan `main` lokal lama; PR20–PR23 sudah merged. |
| `Hexagon0423/muse-talk-body` | `main` `7a51a164f21a973502d62ea984029679cac7f53c` | GitHub metadata `Apache-2.0`; `LICENSE` Apache-2.0; tidak ada file `NOTICE` | Satu commit di atas upstream `c1e803d`; README menyatakan kode Apache-2.0 dan bobot model berlisensi terpisah. |
| `nyosegawa/muse-talk` | `main` `c1e803d65892ca8b90f7077e8ec1f0e74874257e` | GitHub metadata `Apache-2.0`; `LICENSE` Apache-2.0 | Basis fork. |
| `nyosegawa/irodori-cpu` | Referensi yang dirujuk README/script MuseTalk | GitHub metadata `Apache-2.0` | Runtime/desktop; bukan dependency Lumi. |
| `simulacra-inc/chibi-tts` | Referensi fallback di `scripts/fetch-chibi.py` | GitHub metadata `Apache-2.0`; README/kartu HF mencantumkan Apache-2.0 | Bobot/revisi di-pin oleh script; bukan dependency Lumi. |

Fork MuseTalk-Body hanya mengubah/menambah 11 file dibanding upstream:

```text
README.md
scripts/speak-reply.py
skills/muse-talk/SKILL.md
skills/muse-talk/references/body.md
skills/muse-talk/references/faces.md
skills/muse-talk/references/space.md
skills/muse-talk/references/voice.md
template/client/build.mjs
template/client/src/skin/Stage.tsx
template/client/src/skin/body.ts          (baru)
template/server/src/character.json
```

Catatan reconnaissance:
- `body.data` tidak ada di repo fork maupun upstream; dokumen `skills/muse-talk/references/body.md` menyatakan file tersebut diberikan pengguna dan harus disimpan di luar repo (`/home/hatch/muse-talk-data/body/body.data`), lalu disalin ke `<space>/body/body.data` saat build.
- Fork tidak menambahkan `NOTICE`; atribusi Apache dilakukan lewat komentar file (`Stage.tsx` menyebut “Derived from muse-talk's skin/Stage.tsx (Apache License 2.0)”) dan README yang menyebut upstream.
- `scripts/speak-reply.py` pada fork memakai folder kerja `~/muse-talk-body/run` dan port `47125` agar bisa berjalan berdampingan dengan upstream.

### 2.2 Status PR Lumi yang relevan (read-only)

| PR | Judul | Status | Head/base | Catatan |
|---|---|---|---|---|
| #20 | `feat(avatar): add renderer-independent emotion mapping` | MERGED | `8483aa72` → `main` | Menambahkan semantic bridge (`LumiAvatarExpression`, mapper). |
| #21 | `feat(avatar): expose reactive expression state in chat UI` | MERGED | `bf4d2a0a` → `main` | `ChatUiState.avatarState` diturunkan dari mood. |
| #22 | `feat(avatar): add renderer runtime lifecycle policy` | MERGED | `2556004f` → `main` | `LumiAvatarRuntimeReducer`. |
| #23 | `feat(avatar): validate Cubism model packages before runtime` | MERGED | `95699f02` → `main` | `LumiAvatarModelPackageValidator` menjadi bagian `origin/main` `4413f4f`. |
| #24 | `feat(avatar): add safe Cubism package archive import` | OPEN, draft | `06c97507` → `main`; mergeState CLEAN; CI `build-debug` pass | Menambah `LumiAvatarPackageImporter.kt`, tes, dan dokumen Phase 4E. |
| #25 | `feat(avatar): SAF archive import and startup recovery (Phase 4F)` | OPEN, draft | `2205ee74` → `feat/avatar-package-import`; mergeState UNSTABLE; CI `build-debug` fail (run `51037401754`) | Menambah import controller/SAF, manifest resolver, package verifier, startup recovery, ViewModel/dialog UI; juga mengubah visibilitas satu baris `CloudLlmEngine.kt`. |

PR24/PR25 tidak diubah, tidak di-merge, dan tidak dijadikan dasar klaim “avatar siap”. Status PR25 yang gagal CI berarti Phase 4F belum build-clean.

### 2.3 Struktur riil kedua proyek

**MuseTalk-Body (web/space):**
- `template/client/src/core/`: `talk.ts`, `audio.ts`, `voice.ts`, `faces.ts` (percakapan, audio, pemilihan suara, wajah).
- `template/client/src/skin/`: `Stage.tsx`, `body.ts`, style/aset wajah dan latar.
- `template/server/src/`: `actions.ts`, `talk.ts`, `schema.ts`, `privileged.ts`, `character.json` (agen, SQLite/Drizzle, handler privileged).
- `scripts/`: `speak-reply.py`, `fetch-chibi.py`, `faces.py`.
- `skills/muse-talk/`: instruksi agen dan referensi `body.md`, `voice.md`, `space.md`, `faces.md`.
- `examples/sakasegawa/`: karakter sampel, wajah hasil generasi, dan panduan pembuatan.

**Lumi (`origin/main` `4413f4f`):**
- `app/src/main/java/dev/lumia/lumichan/`: `MainActivity.kt`, `LumiChatViewModel.kt`, `LumiEmotion.kt`, `LumiBehaviorEngine.kt`, `LumiPersonality.kt`, `LumiPersona.kt`, `LlamaCppEngine.kt`, `LocalLlmEngine.kt`, `CloudLlmEngine.kt`, `LumiConversationContextBuilder.kt`, `LumiResponseFilter.kt`, `data/LumiPreferences.kt`, dan lain-lain.
- `app/src/main/java/dev/lumia/lumichan/avatar/`: `LumiAvatarExpression.kt`, `LumiAvatarRuntimePolicy.kt`, `LumiAvatarModelPackageValidator.kt`.
- `app/src/test/java/dev/lumia/lumichan/`: termasuk `ChatUiStateAvatarTest.kt` dan tes `avatar/`.
- `docs/avatar/`: `AGENTIC_CODE_IMPLEMENTATION_PROMPT.md`, `LIVE2D_PHASE3_FEASIBILITY_REPORT.md`, `LUMI_LIVE2D_RIGGING_SPEC.md`, `PHASE4D_MODEL_PACKAGE_VALIDATION.md`.
- `third_party/llama.cpp`: submodule fork untuk inferensi lokal; bukan TTS/audio.

---

## 3. Arsitektur MuseTalk-Body

### 3.1 Pemisahan upstream, Muse Agent, dan perubahan fork

1. **Upstream `nyosegawa/muse-talk`** menyediakan template “Muse space”: halaman React, server action, SQLite, skill/agen, dan pipeline suara kalimat-per-kalimat. Muse (agen) menulis balasan berstruktur `{emotion, text}` per kalimat, membuat 10 gambar ekspresi, lalu memilih/membuat suara.
2. **Muse Agent** bukan runtime aplikasi Android. Di MuseTalk, agen dijalankan lewat `spawnTask` dan dipandu `replyPrompt()`/`warmPrompt()` di `template/server/src/talk.ts`; agen memanggil `saveReply` dan menjalankan `scripts/speak-reply.py` di VM.
3. **Fork MuseTalk-Body** hanya menambahkan stage body. Ia mengganti pemakaian tampilan wajah di `Stage.tsx` dengan body pack, menambah loader `body.ts`, menyalin `body.data` saat build (`build.mjs`), serta mengubah folder kerja/port skrip suara. Logika percakapan, emosi, dan suara tetap warisan upstream.

### 3.2 `Stage.tsx` dan `body.ts`

**`template/client/src/skin/Stage.tsx`:**
- `useBody(mood, emotion)` memanggil `mountBody(element, new URL("./assets/body.data", location.href))` sekali saat mount; status lokal `loading | ready | failed`.
- Saat body siap, `status` menjadi `ready`; bila gagal, `status` menjadi `failed` dan `Stage` menampilkan fallback `<img src={faceOf(emotion)}>` di dalam kotak body (kelas `.spare`).
- Effect kedua memanggil `body.current?.stage()?.set({ mood, emotion })` setiap `mood`/`emotion`/`status` berubah.
- Saat `mood === "speaking"` dan `status === "ready"`, loop `requestAnimationFrame` membaca `audioLevel()` lalu menghaluskan `level = level * 0.7 + audioLevel() * 0.3`, mengirim `stage().set({ level })`, dan menulis CSS `--level`. Cleanup membatalkan frame dan mereset level ke 0.
- Bubble percakapan tetap di bawah stage; `mood === "waiting"` menampilkan titik-titik, selain itu teks `line` (dengan key per baris) tampil. Body tidak di-remount saat kalimat berganti.

**`template/client/src/skin/body.ts`:**
- Format pack: magic `ZBODY1\n`, diikuti `uint32` little-endian panjang index, lalu JSON index `{v, made, entry, imports, files}`; setiap baris file `[path, type, offset, length]` menunjuk byte di buffer.
- `mountBody` mengambil seluruh pack via `fetch`, memeriksa magic dan panjang minimum, membuat `Blob` URL untuk semua file non-entry, membangun import map dari `index.imports`, lalu menyisipkan script pemuat `window.__bodyFiles` + import map di penanda `<!--BODY-BOOT-->` pada halaman `index.entry`. Halaman ditulis ke `frame.srcdoc`.
- Kontrak pesan: iframe mengirim `{zbody: "ready", loadMs}` atau `{zbody: "error", error}` via `postMessage`; listener memeriksa `event.source === frame.contentWindow` dan `event.data.zbody`.
- Timeout `START_LIMIT_MS = 45000`; komentar menyebut cold start di ponsel pernah 26 detik. Setelah timeout, promise gagal, iframe dibuang, dan stage menampilkan fallback wajah.
- `dispose()` menghapus iframe, melepas semua `Blob` URL (`URL.revokeObjectURL`), dan listener/timeout dibersihkan. `stage()` mengakses `frame.contentWindow.__stage` untuk memanggil `set`, serta menyediakan `ready`, `loadMs`, `error`, `frames`, `misses()`, `errors()`.
- **Tidak ada atribut `sandbox`** pada iframe. Halaman dan JavaScript di dalam pack berjalan same-origin dengan `srcdoc` dan dapat mengakses `window.parent`; pack adalah kode arbitrary yang dipercaya penuh. Loader juga tidak memvalidasi path, tipe file, atau ukuran selain parsing awal.

**`template/client/build.mjs`:**
- Jika `<template>/body/body.data` ada, file disalin ke `dist/assets/body.data`; jika tidak, build hanya memberi peringatan dan stage memakai wajah. Tidak ada validasi isi pack saat build.

### 3.3 Alur percakapan, emosi, suara, dan TTS

**Klien — `template/client/src/core/`:**
- `talk.ts` (`TalkStore`): state `mood: idle | waiting | speaking`, `emotion` (10 nilai), `line`, `turns`, `voiceSource: irodori | chibi | text | null`, `needsTap`, `voiceOn`. Konstanta `POLL_REPLY = 1000`, `REPLY_TIMEOUT = 120000`, `RESUME_WITHIN = 180000`, `REST_AFTER = 5000`, `FIRST_WAIT = 10000`, `NEXT_WAIT = 8000`, `REPLAY_WAIT = 1500`.
- `send()` mengirim teks ke `api.talk`, lalu polling `api.getTurn` sampai `segments` siap (maks 1–3 kalimat per prompt; server membatasi `saveReply` maksimal 8 segmen).
- `say()` mengiterasi segmen. Untuk tiap segmen: mengambil suara (kalau `voiceOn`), menjalankan preload segmen berikutnya sambil segmen sekarang diputar, menetapkan `mood = speaking`, `emotion = segment.emotion`, `line = segment.text`, lalu memutar buffer audio atau menunggu `readingTime(text) = 600 + text.length * 110` ms jika tidak ada suara. Setelah selesai, `rest()` men-set `idle` dan mengembalikan emosi ke `neutral` setelah 5 detik.
- `voice.ts`: `agentVoice()` polling `api.readVoice` setiap 450 ms sampai batas waktu; jika `status.json` menunjukkan `starting`/`error`, langsung menyerah ke fallback. Sekali fallback `chibi-tts` dipakai, sisa balasan memakai fallback yang sama (`spare = true`). Terakhir, bila `chibiSpeak` gagal, teks tetap tampil tanpa suara (`source: "text"`).
- `audio.ts`: satu `AudioContext` (dibuat/di-unlock dari tap), satu `AnalyserNode` (`fftSize = 1024`), decode WAV base64 atau PCM `Int16`, `playBuffer()`, `stopAudio()`. `audioLevel()` menghitung RMS `sqrt(mean(sample^2)) * 4` dari 1024 sampel, di-clamp 0..1; ini angka amplitudo mentah, bukan fonem/viseme.

**Server — `template/server/src/`:**
- `talk.ts`: daftar `EMOTIONS` 10 nilai: `neutral`, `happy`, `laugh`, `shy`, `surprised`, `sad`, `angry`, `thinking`, `troubled`, `sleepy`; tipe `Segment = {emotion, text}`; `replyPrompt()` menyuruh agen menulis 1–3 kalimat, memanggil `saveReply`, menjalankan `speak-reply.py` dengan `--seg 'emotion:teks'`, lalu opsional `remember`.
- `actions.ts`: `getState`, `talk` (menyimpan turn lalu `ctx.agent.spawnTask`), `warmVoice`, `saveReply` (normalisasi emosi tak dikenal ke `neutral`, teks kosong dibuang), `clearHistory`, `setSetting`, `readVoice` dan `chibiSpeak` (privileged).
- `schema.ts`: tabel SQLite `turns` (`userText`, `createdAt`, `dispatched`, `segments`, `repliedAt`, `error`), `memories`, `settings`.
- `privileged.ts`: `readVoice` membaca `<space>/shared/voice/turn-<id>-<n>.wav` dengan regex nama file; `chibiSpeak` memuat `chibi-runtime/js/tts.mjs` dan model dari `<space>/voice/chibi`.
- `character.json`: nama, persona, gaya bicara, sapaan, `voice.irodori.voiceFile` (path eksternal di VM), model `irodori-tts-v5-mf`, `voice.chibi.voice: "mio"`, `styleByEmotion` 9 gaya instruksi.

**Skrip — `scripts/`:**
- `speak-reply.py`: menjalankan `irodori-cpu serve <model> --threads 2 --port 47125 --add-voice ...` di VM, menulis WAV secara atomik ke `<space>/shared/voice/`, menulis `status.json` (`starting|ready|error`), memakai `instructions` dari `styleByEmotion`. Hanya Python stdlib.
- `fetch-chibi.py`: mengunduh file `chibi-tts-int4.gguf`, `chibi-yomi-int4.gguf`, `words.tsv` dari Hugging Face dengan revisi dan SHA-256 tetap (ukuran masing-masing 3.100.096; 6.764.960; 193.974 byte).
- `faces.py`: membuat grid koordinat dan crop wajah 512×512 WebP dengan Pillow; membantu agen membuat 10 wajah ekspresi.

### 3.4 Idle, breathing, blinking, dan mulut

Semua gerakan tubuh **tidak diimplementasikan di kode repo**. Komentar `body.ts` menyatakan “Inside the frame her own driver keeps her breathing and blinking, and takes what the stage tells it through `stage().set(...)`”. Repo hanya:
- memuat `body.data`,
- mengirim `{mood, emotion}` saat berubah,
- mengirim `{level}` (RMS audio) selama `speaking`,
- menampilkan `faceOf(emotion)` bila body gagal.

Karena `body.data` opaque dan tidak ada di repo, kualitas breathing/blinking, ekspresi wajah 3D, mapping 10 emosi ke animasi, dan ketahanan pack tidak dapat diverifikasi. Pack ini juga bukan `.moc3`/Cubism dan bukan format 3D universal; isinya adalah halaman + JavaScript + parts/pictures (komentar `body.ts` menyebut three.js, modul, parts, pictures; slide `body.md` melarang membongkar/mengubahnya).

### 3.5 Fallback dan isolasi kegagalan

- Kegagalan load, pack tidak ada, format salah, timeout 45 detik, atau error di dalam iframe -> status `failed`, wajah `faceOf(emotion)` tampil, chat/bubble tetap berjalan.
- Cleanup unmount memanggil `dispose()`; race setelah unmount dicegah dengan flag `gone`.
- Tidak ada fallback banjir log/error ke pengguna; error hanya `console.error`.
- Tidak ada retry otomatis untuk pack yang gagal.

### 3.6 Identitas karakter

- Identitas MuseTalk ada di `character.json` per space (nama, persona, gaya bicara, sapaan, konfigurasi suara, path instalasi) dan di memori/settings SQLite.
- Wajah ekspresi berada di folder karakter sebagai 10 gambar WebP; `examples/sakasegawa` adalah karakter contoh.
- Body adalah pack eksternal terpisah (`body.data`) yang melekat ke space, bukan bagian dari repo atau format portabel.
- Mood stage (`idle/waiting/speaking`) bersifat sementara di `TalkStore`; tidak ada persistensi emosi jangka panjang seperti `LumiMoodState`.

---

## 4. Arsitektur Lumi

### 4.1 Baseline Android

- Native Android Kotlin + Jetpack Compose Material 3, package `dev.lumia.lumichan`; `compileSdk = 36`, `targetSdk = 36`, `minSdk = 33`, ABI hanya `arm64-v8a`; AGP `8.13.2`, Kotlin `2.3.0`, Gradle `8.14.3`, JDK toolchain 17.
- `MainActivity` mengamati `LumiChatViewModel` dan merender UI; `LumiChatViewModel` adalah `AndroidViewModel` dengan `ChatUiState` sebagai `StateFlow`.
- Modul native `:llama` (llama.cpp) dan `CloudLlmEngine` menyediakan LLM lokal/cloud; tidak ada dependency Cubism, TTS, audio, atau OpenGL selain yang melekat pada Compose.
- `AndroidManifest.xml` pada `origin/main` hanya meminta `INTERNET`, `POST_NOTIFICATIONS`, `RECEIVE_BOOT_COMPLETED`, `SCHEDULE_EXACT_ALARM`, `VIBRATE`, dan `SET_ALARM`; tidak ada `RECORD_AUDIO`, dan tidak ada `<uses-feature android:glEsVersion ...>`.

### 4.2 Emosi, mood, dan state avatar yang sudah ada

**Sumber kebenaran emosi:**

- `LumiEmotion` (`LumiEmotion.kt`) memiliki 11 nilai: `CALM`, `HAPPY`, `EXCITED`, `PLAYFUL`, `SHY`, `AFFECTIONATE`, `CARING`, `SAD`, `WORRIED`, `PROUD`, `POUT`, masing-masing dengan label Indonesia, emoji, dan tone.
- `LumiMoodState(emotion, intensity 0..100, reason, updatedAtMillis)`.
- `LumiEmotionEngine` murni deterministik: `analyze(text, current, now)` berbasis regex/trigger, `decayOverTime(state, now)`, `restore(...)`. Mood dianalisis dari pesan pengguna dan disimpan di DataStore melalui `LumiChatViewModel.persistMood()` (`MOOD_EMOTION`, `MOOD_INTENSITY`, `MOOD_REASON`, `MOOD_UPDATED_AT`).
- `LumiBehaviorEngine`/`LumiEmotionalState` adalah lapisan perilaku terpisah dari mood; keduanya sudah ada dan tidak boleh digabung dengan sistem emosi MuseTalk.

**Avatar semantik yang sudah ada:**

- `ChatUiState` memiliki `mood: LumiMoodState` dan properti turunan:
  ```kotlin
  val avatarState: LumiAvatarSemanticState
      get() = LumiAvatarExpressionMapper.fromMood(mood)
  ```
  `avatarState` tidak pernah dipersistensi terpisah; tes `ChatUiStateAvatarTest` memastikan avatar mengikuti perubahan mood tanpa persistensi terpisah dan `reason` privat tidak ikut ke avatar.
- `LumiAvatarExpression` memiliki 11 ID semantik milik Lumi (bukan ID Cubism): `NEUTRAL`, `HAPPY`, `EXCITED`, `SHY`, `LAUGHING`, `SAD`, `THINKING`, `CONFUSED`, `SURPRISED`, `ANGRY`, `SLEEPY`.
- Mapping aktual `LumiAvatarExpressionMapper.fromMood`:

| `LumiEmotion` | `LumiAvatarExpression` |
|---|---|
| `CALM` | `NEUTRAL` |
| `HAPPY`, `PROUD` | `HAPPY` |
| `EXCITED` | `EXCITED` |
| `PLAYFUL` | `LAUGHING` |
| `SHY`, `AFFECTIONATE` | `SHY` |
| `CARING` | `NEUTRAL` |
| `SAD` | `SAD` |
| `WORRIED` | `THINKING` |
| `POUT` | `ANGRY` |

- `LumiAvatarSemanticState` hanya membawa `expression` dan `intensity` yang di-clamp 0..100; `reason`/prompt privat sengaja tidak diteruskan. Komentar di kode menegaskan `SURPRISED`/`SLEEPY` belum diproduksi oleh mood engine saat ini dan tidak boleh ditebak.

**Runtime policy:**

- `LumiAvatarRuntimePolicy.kt`: `LumiAvatarRuntimeStatus` (`DISABLED`, `MODEL_MISSING`, `READY_TO_LOAD`, `LOADING`, `READY`, `ERROR`), `LumiAvatarRuntimeFailure` (`INITIALIZATION_FAILED`), `LumiAvatarRuntimeState` (`enabled`, `visible`, `modelAvailable`, `status`, `failure`) dengan properti `shouldInitialize`, `shouldRender`, `shouldPause`, `shouldDispose`.
- `LumiAvatarRuntimeEvent` (`SetEnabled`, `SetVisible`, `SetModelAvailable`, `LoadStarted`, `LoadSucceeded`, `LoadFailed`, `Retry`) direduksi oleh `LumiAvatarRuntimeReducer.reduce` murni tanpa Android/GL/Cubism. Ini sudah menjadi fondasi lifecycle renderer.

**Validasi paket:**

- `LumiAvatarModelPackageValidator.kt`: `LumiAvatarModelPackageDescriptor`, `LumiAvatarModelFileAccess`, `LumiAvatarModelPackageIssueCode`, `LumiAvatarModelPackageIssue`, `LumiAvatarModelPackageValidation`, `LumiAvatarModelPackageValidator.validate`. Memvalidasi manifest `.model3.json`, `.moc3`, tekstur PNG, physics opsional bila dideklarasikan, path relatif aman, ekstensi, dan ukuran non-kosong. Ini bukan parser Cubism/renderer.

**Pekerjaan draft PR24/PR25:**

- PR24 menambah `LumiAvatarPackageImporter.kt` (`LumiAvatarImportLimits`, `LumiAvatarImportFailure`, `LumiAvatarImportResult`, `LumiAvatarPackageImporter`), tes, dan dokumen Phase 4E; CI `build-debug` pass.
- PR25 menambah `LumiAvatarImportController.kt` (`LumiAvatarArchiveOpener`, `LumiAvatarImportPhase`, `LumiAvatarImportError`, `LumiAvatarValidatedPackage`, `LumiAvatarImportUiState`, `LumiAvatarImportController`), `LumiAvatarManifestResolver.kt`, `LumiAvatarPackageVerifier.kt`, `LumiAvatarStartupRecovery.kt`, `LumiAvatarImportViewModel.kt`, `AvatarImportDialog.kt`, serta perubahan visibilitas satu baris di `CloudLlmEngine.kt`. CI `build-debug`-nya gagal (`51037401754`), jadi belum terverifikasi build-clean.

### 4.3 UI, lifecycle, dan ketiadaan audio/TTS

- `MainActivity.kt`: composable `LumiAvatar(size, modifier, ringColor)` merender `Image(painterResource(R.drawable.lumi_avatar))` dalam lingkaran dengan border warna mood. Dipakai di header (46 dp), kartu status (36 dp), dan gelembung pesan Lumi (34 dp); kartu status juga menampilkan `state.avatarState.expression.label`.
- `moodTint(mood)` dan `moodIntensityLabel(intensity)` hanya mengubah warna/label.
- Lifecycle Compose di `MainActivity` memakai `DisposableEffect` + `LifecycleEventObserver` pada dua tempat (sekitar baris 292–301 dan 1438–1442), tetapi hanya bereaksi pada `ON_RESUME` untuk notifikasi/refresh terkait; belum ada koordinasi avatar.
- Tidak ada renderer avatar, `GLSurfaceView`, `AndroidView`, atau inisialisasi GL. `LumiAvatarRuntimeReducer` belum terhubung ke host Android.
- Tidak ditemukan pemakaian `TextToSpeech`, `AudioTrack`, `AudioRecord`, `MediaPlayer`, `MediaRecorder`, `ExoPlayer`, `SpeechRecognizer`, `RecognizerIntent`, atau API playback/voice lain di kode aplikasi. Tidak ada TTS/audio pipeline; `LumiPersona` hanya menyebut LLM lokal/cloud sebagai “voice/medium” secara metaforis.
- Tidak ada segmentasi balasan per kalimat dengan emosi per segmen seperti `Segment` MuseTalk; streaming UI adalah teks LLM biasa; `ChatUiState` mengekspos `isGenerating`, `mood`, `behaviorState`, dan pesan, bukan antrean kalimat/emosi per kalimat.

### 4.4 Identitas persisten

- Persona/nama Lumi ada di kode/prompt (`LumiPersona`, `LumiPersonality`, preferensi); mood dipersistensi di DataStore; riwayat/memori/behavior juga dipersistensi oleh `LumiChatViewModel`.
- Avatar statis berasal dari resource `R.drawable.lumi_avatar`; tidak ada model/rig atau identitas visual eksternal yang dimuat saat runtime.
- Dengan demikian Lumi sudah memiliki sumber identitas/emosi yang lebih kuat daripada MuseTalk (mood jangka panjang + memori/persona), tetapi belum memiliki renderer visual dinamis.

---

## 5. Perbandingan fitur

| Fitur | MuseTalk-Body | Lumi `origin/main` | Implikasi |
|---|---|---|---|
| **Character stage** | Stage web penuh; body opaque di iframe dalam kotak 2:3 (`--h: clamp(220px, 54dvh, 640px)`), bubble di bawahnya. | Avatar bulat statis `R.drawable.lumi_avatar` di header, status, bubble; belum ada panel stage. | Jangan meniru iframe; jika nanti ada stage, buat satu panel opsional di Compose di luar `LazyColumn` dengan satu surface GL. |
| **Idle** | `mood` `idle` diteruskan ke pack body; setelah balasan `REST_AFTER = 5s` emosi kembali `neutral`; gerakan idle detail ada di pack opaque. | `CALM`/`NEUTRAL` ditampilkan statis; tidak ada animasi idle. | Konsep “presentation idle vs persisted mood” berguna; jangan mengganti `LumiMoodState`. |
| **Breathing / blinking** | Diklaim dilakukan driver di dalam `body.data`; tidak ada source di repo; **UNVERIFIED**. | Tidak ada. | Jangan klaim/port; nanti di Cubism bergantung pada parameter/fisika/motion model nyata. |
| **Emotion mapping** | 10 emosi (`neutral`, `happy`, `laugh`, `shy`, `surprised`, `sad`, `angry`, `thinking`, `troubled`, `sleepy`) dari agen per kalimat; fallback memakai `faceOf(emotion)`. | 11 `LumiEmotion` persisten → `LumiAvatarExpressionMapper` → 11 ID semantik; `avatarState` turunan. | **Pertahankan** kosakata/mapper Lumi; jangan mengganti dengan 10 emosi MuseTalk atau menduplikasi mood. |
| **Sentence-level emotion** | `saveReply` menyimpan `segments` `{emotion,text}` (maks 8); `say()` mengubah `emotion`/`line` tiap kalimat; agen menulis 1–3 kalimat. | Tidak ada emosi per kalimat; mood berubah dari pesan pengguna via `LumiEmotionEngine`. | Bisa jadi referensi riset presentasi nanti, tetapi bukan bagian Phase 4G–4K dan tidak boleh mengubah sumber kebenaran mood tanpa desain baru. |
| **Audio-driven mouth** | `audioLevel()` RMS dari `AnalyserNode` (fftSize 1024), smoothing `0.7/0.3`, dikirim sebagai `{level}` selama speaking. | Tidak ada audio/suara; tidak ada sumber level. | Jangan implementasi lip-sync sekarang; jika TTS Lumi ada, mulai dari envelope RMS dari PCM nyata; viseme/ML ditunda sampai ada justifikasi. |
| **Voice integration** | `irodori-cpu` di VM menghasilkan WAV per kalimat; fallback `chibi-tts` via WASM/Node; browser decode/play `AudioContext`; auto-unlock butuh tap. | Tidak ada TTS/audio; hanya LLM lokal llama.cpp/cloud dan teks. | Jangan menambahkan TTS dari MuseTalk; Lumi tidak boleh punya dua sistem suara/mood. Pipeline suara adalah keputusan produk terpisah. |
| **Fallback renderer** | Jika body gagal/timeout/pack tidak ada, tampil `faceOf(emotion)` (gambar wajah 512×512) dan chat tetap hidup. | Selalu avatar statis `lumi_avatar`; fallback alami. | Pertahankan avatar statis sebagai fallback default; runtime reducer sudah mendukung fallback ini. |
| **Android lifecycle** | React effect mount/dispose, iframe/rAF/timeout cleanup di browser; tidak ada integrasi Activity/Process Android. | Compose `MainActivity` + `LifecycleEventObserver` hanya untuk `ON_RESUME` notifikasi; runtime reducer ada tetapi belum dihubungkan ke renderer. | Host Android harus memetakan visibility/lifecycle ke `LumiAvatarRuntimeReducer`, pause/resume/dispose satu surface, dan menutup model saat background/error. |
| **Persistent character identity** | `character.json` per space + SQLite turns/memories/settings + 10 wajah per karakter + `body.data` eksternal + path voice di VM. | Persona/memori/riwayat/behavior/mood di aplikasi + resource avatar statis; tidak ada model eksternal. | Lumi sudah lebih persisten secara emosi/identitas; aset visual/rig dan hak suara harus punya provenance dan lisensi sendiri. |

---

## 6. Konsep yang dapat digunakan kembali

Semua poin di bawah adalah **konsep/desain**, bukan penyalinan kode:

1. **Kontrak stage semantik yang pasif.** Stage MuseTalk hanya menerima `mood`, `emotion`, `level`; ia tidak mengenal percakapan/LLM. Lumi sudah lebih maju dengan `LumiAvatarSemanticState` dan `LumiAvatarRuntimeReducer`; pertahankan batas ini dan tambahkan hanya field presentasi yang benar-benar diperlukan (misalnya envelope suara di masa depan), bukan tipe SDK.
2. **Pemisahan state presentasi sementara dari state mood persisten.** `TalkStore` memakai mood sementara (`idle/waiting/speaking`) dan reset ke netral setelah jeda; Lumi harus tetap memakai `LumiMoodState` sebagai sumber persisten dan hanya menurunkan state presentasi.
3. **Urutan presentasi per kalimat dan preload.** Gagasan memecah balasan menjadi kalimat dengan emosi/teks dan menyiapkan audio kalimat berikutnya sambil memutar kalimat sekarang berguna sebagai referensi desain bila Lumi kelak punya TTS; sekarang belum ada data/segmen di Lumi sehingga tidak boleh dibuat seolah-olah sudah ada.
4. **Envelope audio terpisah dari renderer.** `audioLevel()` adalah fungsi matematis murni dari sampel audio; renderer hanya menerima level 0..1. Untuk Android, pisahkan `SpeechEnvelopeSource` dari renderer/Cubism; smoothing dan gate dapat diuji tanpa device.
5. **Timeout, cleanup, dan fallback eksplisit.** Status `loading/ready/failed`, batas waktu, pembuangan resource (iframe/Blob URL di web; model/GL di Android), dan fallback gambar statis adalah pola yang akan diadopsi ulang di controller/renderer Lumi (bukan kode `body.ts`).
6. **Provenance dan integritas paket.** Pin revisi/ukuran/hash pada `fetch-chibi.py` dan penulisan atomik `speak-reply.py` menunjukkan pentingnya checksum dan file utuh; di Lumi ini sejalan dengan validator/importer paket yang sudah ada dan tetap harus menjaga path traversal/symlink/batas ukuran di PR24/PR25.
7. **Isolasi kegagalan.** Kegagalan avatar tidak boleh memblokir chat, LLM, atau persistensi. Error SDK harus ditangkap dan diklasifikasikan ke failure aman (`INITIALIZATION_FAILED` dan sejenisnya).
8. **Dokumentasi varian yang jelas.** README fork mencatat perubahan terhadap upstream dan batas lisensi kode vs model; praktik baik untuk setiap aset/komponen pihak ketiga yang nanti dipertimbangkan, meskipun Lumi belum memiliki lisensi proyek.

---

## 7. Komponen yang perlu ditulis ulang (jika konsepnya diadopsi)

| Komponen MuseTalk-Body | Alasan tidak dipakai langsung | Pengganti di sisi Lumi (rencana; belum diimplementasikan) |
|---|---|---|
| `Stage.tsx` / `useBody` | React DOM, iframe, CSS web, bukan Compose/Android lifecycle. | Host Compose opsional + controller yang membaca `LumiAvatarSemanticState` dan `LumiAvatarRuntimeReducer`; avatar kecil tetap `LumiAvatar` statis. |
| `body.ts` (loader `ZBODY1`) | Format proprietary/opaque, iframe tanpa sandbox, tidak ada di repo, tidak ada lisensi; bukan Cubism. | Validasi paket lewat `LumiAvatarModelPackageValidator` + importer/SAF (PR24/PR25); adapter Cubism hanya setelah GO; tidak ada loader `body.data`. |
| `audio.ts` (`AnalyserNode`, `audioLevel`) | Web Audio tidak ada di Android native; Lumi belum punya audio. | Antarmuka `SpeechEnvelopeSource` abstrak; implementasi Android hanya dibuat setelah pipeline TTS/audio nyata ada (RMS dari PCM/AudioTrack/MediaPlayer/Visualizer), dengan gate/smoothing teruji. |
| `TalkStore.say()` | Polling server, DOM/audio browser, state mood sementara; Lumi sudah punya ViewModel/streaming sendiri. | Jika kelak perlu presentasi per kalimat, turunkan dari respons LLM nyata di lapisan presentasi; jangan ubah `LumiMoodState`/`LumiEmotionEngine` dan jangan menambah TTS di sini. |
| `faceOf()` / fallback wajah | Mengandalkan 10 gambar WebP sampel yang lisensinya tidak jelas. | Fallback `R.drawable.lumi_avatar` yang sudah ada; status error/disabled dari runtime reducer. |
| `character.json` / skill agen / SQLite | Model deployment web Muse, agen eksternal, dan path VM; Lumi punya ViewModel, DataStore, persona, dan memori sendiri. | Persona/preferensi Lumi yang ada; metadata provenance/lisensi aset model terpisah; tidak memindahkan SQLite/Drizzle/agent prompt. |
| `build.mjs` copy `body.data` | Menyalin pack opaque ke aset build; tidak ada validasi; melanggar batas aset. | Tidak ada; paket Cubism divalidasi/diimpor lewat alur Paket Model Lumi di luar build publik. |
| `scripts/speak-reply.py`, `fetch-chibi.py`, privileged TTS | Desktop/Node/WASM, bobot/model eksternal, hak suara, tidak native Android, dan Lumi belum memutuskan TTS. | Tidak di-port. Jika Lumi kelak memilih TTS, evaluasi terpisah: runtime Android, lisensi bobot/model suara, consent, watermark, kualitas, memori, dan integrasi playback. |

---

## 8. Komponen yang tidak boleh diadopsi

1. **`body.data` dan isinya.** Tidak ada di repo, tidak jelas asal/lisensinya, opaque, ~11 MB, format buatan sendiri (`ZBODY1\n`), bukan Cubism/standar 3D, dan tidak dapat diaudit keamanannya. Jangan mengunduh, membongkar, menyalin, atau meng-commit.
2. **Iframe `srcdoc` tanpa `sandbox` + Blob URL + import map.** Di web, pack punya akses same-origin ke parent. Di WebView/Compose, menjalankan JavaScript pack arbitrary dengan bridge/asset loader berisiko tinggi (XSS/code execution, kebocoran data, bypass kebijakan). Jangan dibawa ke Android.
3. **Arsitektur web React/TalkStore/server action/SQLite/Drizzle/`spawnTask`.** Lumi sudah punya ViewModel, streaming, persistensi DataStore, memori, dan orkestrasi LLM sendiri; menduplikasi akan menciptakan dua sumber state dan melanggar desain aplikasi.
4. **Pipeline TTS `irodori-cpu` + `chibi-tts` + bobot model + runtime Python/WASM/Node.** Bukan runtime Android native, menambah ukuran/memori/kompleksitas, memiliki pembatasan etis/lisensi suara, dan Lumi belum memiliki kebutuhan/pipeline TTS yang disetujui. Jangan menambah TTS kedua.
5. **10 emosi MuseTalk sebagai pengganti 11 `LumiEmotion`.** Akan merusak persistensi mood, `LumiEmotionEngine`, `LumiBehaviorEngine`, dan mapping avatar yang sudah diuji. Jangan memakai kosakata MuseTalk sebagai state utama Lumi.
6. **Body 3D three.js/WebGL sebagai renderer utama.** Live2D Cubism tetap renderer utama sesuai rigging spec dan keputusan Phase 3; abstraksi boleh menyiapkan renderer 3D masa depan tanpa mengimplementasikannya sekarang.
7. **Aset sampel `examples/sakasegawa`, wajah 10 ekspresi, gambar latar, `docs/images`, dan file suara eksternal.** Tidak ada lisensi aset spesifik; kemungkinan memiliki hak karakter/wajah/suara terpisah. Jangan menyalin atau menganggapnya Apache-2.0.
8. **Skrip/skill agen MuseTalk dan prompt `replyPrompt()`.** Bukan bagian runtime Lumi dan bergantung pada ekosistem Muse/VM.
9. **Auto-unlock audio via tap dan perilaku autoplay browser.** Tidak relevan di Android native; jika nanti ada audio, gunakan AudioFocus/lifecycle Android yang benar.

---

## 9. Kompatibilitas Android dan evaluasi lip-sync

### 9.1 MuseTalk-Body sebagai WebView/native host

Secara teknis, aplikasi Android dapat membungkus halaman web di WebView dan memuat `body.data` lewat `WebViewAssetLoader`/Blob URL, tetapi itu **bukan integrasi yang disarankan**:

- Tidak ada modul Android/Compose di repo MuseTalk-Body; yang ada hanya aplikasi web React dan server Node/Python.
- `body.data` adalah kode/halaman opaque yang dieksekusi di iframe tanpa sandbox; di WebView ia dapat mengakses bridge JavaScript, storage, atau origin aplikasi bila tidak diisolasi ketat. Isolasi penuh (origin terpisah, tanpa bridge, CSP ketat, ukuran dan tipe file divalidasi) tetap tidak menyelesaikan masalah lisensi dan ketiadaan isi pack di repo.
- Biaya runtime tinggi: fetch ~11 MB ke `ArrayBuffer`, membuat banyak `Blob` URL, memuat three.js/aset di dalam iframe, merender WebGL, sementara aplikasi juga menjalankan llama.cpp di perangkat 8 GB. Ini menggerus memori/GPU/baterai dan menyulitkan pengukuran bersama inferensi lokal.
- Lifecycle Android (background/foreground, process kill, audio focus, rotasi) tidak ditangani oleh React effect/iframe; perlu host native tambahan yang menambah lapisan wrapper tanpa manfaat renderer.
- Autoplay/audio browser membutuhkan tap; pipeline audionya sendiri (webkit/web audio) tidak kompatibel dengan rencana audio native Android.
- Secara arsitektur, Live2D Cubism Java R5 dengan `GLSurfaceView` di Compose lebih dekat dengan target Lumi, sudah menjadi kandidat utama Phase 3, dan tidak menambah browser runtime.

**Kesimpulan:** jangan membangun host WebView untuk MuseTalk-Body. Konsepnya diambil, implementasinya ditulis ulang di Android/Cubism setelah gerbang GO.

### 9.2 Batas Cubism dan toolchain Android (fakta Phase 3 yang masih berlaku)

- Cubism 5 SDK for Java R5 (`5-r.5`) dan Native R5 tetap kandidat resmi; **Java R5 preferensi utama** karena SDK-nya berupa Java + Core AAR, contoh Android memakai `GLSurfaceView`/OpenGL ES 2 (`android:glEsVersion="0x00020000"`), dan tidak memerlukan NDK/CMake untuk komponen SDK (README resmi). Ini lebih sederhana daripada Native R5 yang butuh JNI/C++/CMake dan Core static library per ABI.
- Lumi memakai `arm64-v8a`, compile/target SDK 36, minSdk 33, JDK 17; Java R5 mendokumentasikan dukungan API 21+, ARM64/x86/x86_64, dan sampel diuji pada API 36 (Pixel 9/Pixel 7a, termasuk penanda 16 KB page). Namun **belum ada build APK dengan SDK/Core atau uji perangkat** di repo ini.
- Untuk perangkat target **POCO F5 (Snapdragon 7+ Gen 2, RAM 8 GB)**: belum ada angka terukur untuk memori/GPU/waktu muat/panas bersama llama.cpp. Karena itu:
  - avatar harus default **off** dan panel opsional;
  - hanya satu `GLSurfaceView` untuk avatar penuh (avatar kecil tetap gambar statis, tidak membuat surface GL baru);
  - model dimuat malas saat panel terlihat dan setting aktif;
  - pause/resume/dispose mengikuti `LumiAvatarRuntimeReducer` + lifecycle Compose;
  - texture/atlas, ukuran APK/aset, dan konsumsi memori harus diukur terhadap anggaran sebelum default dinyalakan.
- Termux/Android lokal tetap tidak dapat menjadi lingkungan penuh untuk NDK/CMake/GL instrumentasi; CI Ubuntu dapat menjadi tempat build proof setelah lisensi disetujui, tetapi uji runtime tetap butuh perangkat/emulator ARM64. Phase 3 **NO-GO** tidak berubah.

### 9.3 Evaluasi RMS/amplitudo vs phoneme/viseme untuk lip-sync

Prasyarat: **Lumi belum memiliki audio/TTS sama sekali**, jadi lip-sync saat ini harus tetap tidak diimplementasikan dan tidak diklaim. Evaluasi berikut untuk keputusan masa depan bila pipeline suara nyata sudah ada.

| Dimensi | RMS / amplitude envelope (seperti `audioLevel()` MuseTalk) | Phoneme/viseme |
|---|---|---|
| Input | Sampel PCM/playback nyata (mis. PCM dari TTS/AudioTrack/MediaPlayer/Visualizer). | Teks + phoneme/timestamp dari TTS, atau model recognition/alignment; viseme per fonem (A/I/U/E/O, konsonan). |
| Kompleksitas | Rendah: hitung RMS per jendela, gate, clamp, smoothing attack/release. | Tinggi: butuh model/aligner atau TTS yang mengeluarkan timestamp fonem; mapping fonem→bentuk mulut; sinkronisasi waktu. |
| CPU/memori/baterai | Sangat ringan, cocok untuk Snapdragon 7+ Gen 2 sambil llama.cpp berjalan. | Ringan–sedang bila TTS sudah memberi timestamp; lebih berat jika perlu model ML terpisah (mengurangi memori/CPU untuk LLM). |
| Akurasi visual | Hanya buka-tutup/energi mulut; tidak membedakan bentuk vokal; perlu kalibrasi agar tidak “ngomong palsu” saat hening/noise. | Lebih ekspresif dan akurat secara fonetik bila model Cubism punya parameter bentuk mulut yang sesuai; bergantung kualitas TTS/timestamp. |
| Kecocokan dengan Cubism | Langsung ke parameter `MouthOpenY`/lip-sync standar; tidak perlu aset tambahan. | Perlu parameter/frame mulut (A/I/U/E/O) yang benar-benar di-author di model; jika hanya mouth-open, manfaatnya terbatas. |
| Data/lisensi/privasi | Hanya memproses audio yang sudah diputar di app; tidak ada data model baru. | Model/aligner/timestamp bisa menambah lisensi, ukuran, dan isu privasi data suara. |
| Rekomendasi | **Pilih ini lebih dulu** setelah TTS Lumi ada; mulai dari envelope PCM nyata, gate noise, smoothing, dan kalibrasi pada perangkat F5; simpan kontrak `SpeechEnvelopeSource` agar bisa diganti. | **Tunda** sebagai opsi fase lanjut; hanya jika model Cubism punya viseme nyata, TTS memberi timestamp/ML murah, dan pengukuran F5 menunjukkan anggaran cukup. |

Catatan implementasi RMS: jangan menyalin rumus `*4` dan smoothing `0.7/0.3` mentah-mentah sebagai “kebenaran”; keduanya heuristik web. Di Android, envelope harus berasal dari PCM/sumber audio nyata (bukan timer tanpa audio), ternormalisasi 0..1, berhenti saat pause/stop, dan diuji dengan sinyal sintetis (hening, sinus, impuls, clipping) sebelum dihubungkan ke parameter mulut. Jika tidak ada audio, nilai harus 0 dan status speaking tidak boleh aktif.

---

## 10. Lisensi dan aset

### 10.1 Kode

- **MuseTalk-Body dan upstream MuseTalk:** Apache License 2.0 (`LICENSE`, metadata GitHub). Fork tidak menyertakan `NOTICE`; atribusi ada di README dan komentar `Stage.tsx`. Lisensi Apache mewajibkan retensi lisensi/copyright dan atribusi yang berlaku bila kode disalin/dimodifikasi. Rekomendasi audit: **jangan menyalin kode**; gunakan hanya konsep dan referensi dokumen ini. Jika suatu saat ada bagian yang benar-benar disalin, wajib dilakukan review lisensi, mempertahankan header/atribusi, dan mencatat perubahan.
- **Lumi:** belum ada lisensi proyek; `THIRD_PARTY_NOTICES.md` hanya mencantumkan llama.cpp. Sebelum memasukkan komponen pihak ketiga apa pun, pilih lisensi proyek dan pastikan tidak bertentangan dengan lisensi pihak ketiga/Live2D.

### 10.2 Bobot model dan runtime TTS (tidak diadopsi)

| Komponen | Lisensi yang dilaporkan | Catatan/risiko |
|---|---|---|
| `irodori-cpu` (repo/script) | GitHub metadata `Apache-2.0` | Runtime untuk Linux x86_64/arm64 glibc atau macOS Apple Silicon; bukan aplikasi Android native. |
| Irodori-TTS v5 / PDD / model terkait | Kartu model Hugging Face (mis. `Aratako/Irodori-TTS-v5-Small-MF`) menyatakan **MIT**, disertai **ethical restrictions**: tidak boleh clone/impersonasi suara tanpa persetujuan eksplisit, anti-penipuan, dan watermarking (SilentCipher). | Lisensi model dan pembatasan etis harus diverifikasi untuk versi/revisi yang benar-benar dipakai; README `irodori-cpu` menyebut model Irodori-TTS MIT. Jangan menganggap kode Apache = bebas etika. |
| `chibi-tts`, `chibi-yomi`, `chibi-asr` | README/kartu Hugging Face mencantumkan Apache-2.0 untuk kode dan bobot; metadata repo `chibi-tts` Apache-2.0. | README mencatat data pelatihan/teacher speech dari Irodori-TTS (MIT) dan acknowledgements dataset; hak suara/output tetap harus ditilai terpisah. `fetch-chibi.py` mem-pin revisi + SHA-256 untuk `chibi-tts` dan `chibi-yomi`. |
| Hak suara | Terpisah dari lisensi kode/bobot. | Rekaman suara, voice cloning, dan output TTS memerlukan persetujuan pemilik suara dan kepatuhan pembatasan etis; jangan memakai nama/suara sampel tanpa izin. |

**Keputusan:** tidak ada bobot model, runtime TTS, atau skrip suara MuseTalk yang diunduh/di-commit/dijadikan dependency Lumi dalam audit ini. Jika Lumi kelak mengevaluasi TTS, itu keputusan produk/lisensi tersendiri, bukan bagian integrasi avatar.

### 10.3 Aset visual, `body.data`, dan karakter sampel

- **`body.data`:** tidak ada di repo; tidak ada lisensi/asal yang dapat diverifikasi. Perlakukan sebagai **all-rights-reserved/tidak diketahui**; jangan diunduh, dibongkar, disalin, atau di-commit.
- **Wajah sampel (`examples/sakasegawa/faces/*.webp`, `template/client/src/character/faces/*.webp`), gambar latar (`template/client/src/skin/assets/*.webp`), dan gambar dokumentasi (`docs/images/*.webp`):** berada di repo Apache-2.0, tetapi tidak ada pernyataan lisensi khusus aset. Apache-2.0 atas kode tidak otomatis melisensikan aset gambar/karakter/wajah; apalagi karakter atau wajah dapat memiliki hak terpisah. **Jangan menyalin atau menganggapnya Apache-2.0.**
- **Karakter sampel “逆瀬川ちゃん”/sakasegawa dan konfigurasi suaranya:** identitas, desain, dan gaya voice adalah aset/hak tersendiri; file suara (`/home/hatch/irodori/voices/sakasegawa.voice.gguf`) berada di luar repo dan tidak boleh diasumsikan tersedia. Jangan menyalin persona/styleByEmotion/voice sebagai aset Lumi.
- **Aset Lumi (`R.drawable.lumi_avatar` dan PSD/desain Lumi):** hak dan provenance harus dicatat terpisah; ini penting sebelum rigging Cubism dan distribusi.
- **Atribusi:** jangan menuliskan “semua aset MuseTalk Apache-2.0”. Matriks kode vs bobot vs aset vs hak suara harus dipertahankan di dokumen proyek dan `THIRD_PARTY_NOTICES.md` bila ada komponen baru.

### 10.4 SDK Live2D/Core dan kebijakan repo publik

- Cubism Core proprietary (Live2D Proprietary Software License Agreement); pada Java R5 hanya `android/Live2DCubismCore.aar` yang tercantum di `Core/RedistributableFiles.txt`; pada Native R5 `Core/RedistributableFiles.txt` mencantumkan library Android `.so`/`.a` termasuk `lib/android/arm64-v8a/libLive2DCubismCore.a`. Redistribusi terikat syarat EULA (antara lain sebagai bagian karya turunan, kewajiban persetujuan end user/ketentuan setara, indemnifikasi, “as is”, larangan modifikasi/reverse engineering, dan larangan kombinasi dengan excluded license).
- Publikasi aplikasi AI/chatbot perlu memeriksa apakah tergolong **Expandable Application**; jika ya, Live2D mensyaratkan review/persetujuan dan perjanjian publikasi khusus sebelum rilis, dan perjanjian publikasi perlu diselesaikan paling lambat satu bulan sebelum rilis menurut halaman Release License. Status hukum Lumi **belum ditentukan** dan tidak boleh diasumsikan pengecualian.
- **Kebijakan default aman untuk repo publik Lumi:**
  1. repo publik hanya memuat **kode integrasi/dokumentasi/tes/mock yang ditulis proyek** — bukan AAR/static library Core, bukan salinan source SDK/framework proprietary, bukan model Cubism/PSD proprietary, bukan artefak hasil download SDK;
  2. artefak berlisensi (SDK/Core, model rig-ready, PSD/final asset) disimpan **di luar version control** atau di pipeline privat/terotorisasi setelah review syarat Live2D;
  3. build publik tidak boleh mengunduh/menyematkan Core secara otomatis tanpa dasar lisensi tertulis dan mekanisme yang disetujui;
  4. jangan membuat `.moc3`/`.model3.json`/prefix/placeholder palsu untuk mengelabui validator atau CI;
  5. jangan menerapkan lisensi open-source repo ke Core/SDK proprietary, dan perbarui `THIRD_PARTY_NOTICES.md` sebelum integrasi nyata.
- Ini adalah rekomendasi teknis/kepatuhan untuk audit, bukan nasihat hukum; klasifikasi Expandable Application dan syarat distribusi harus dikonfirmasi ke Live2D atau peninjau berwenang sebelum rilis.

---

## 11. Arsitektur yang diusulkan: Lumi Avatar Presentation Engine

Nama ini adalah **lapisan presentasi semantik**, bukan mesin mood baru. Tujuannya mempertahankan `LumiEmotion`/`LumiMoodState` sebagai satu-satunya sumber emosi, memakai fondasi avatar Lumi yang sudah ada, dan menjaga renderer tetap dapat diganti.

```text
LumiChatViewModel / ChatUiState
  ├── mood: LumiMoodState (persisted, LumiEmotionEngine)  <-- SATU-SATUNYA sumber kebenaran emosi
  ├── isGenerating, messages, behaviorState ...
  └── avatarState: LumiAvatarSemanticState (derived getter saat ini)
            │  LumiAvatarExpressionMapper.fromMood(mood)
            ▼
LumiAvatarPresentationController (pure Kotlin; debounce; no SDK types)
  ├── membaca avatarState + isGenerating/opsional activity presentasi
  ├── memanggil LumiAvatarRuntimeReducer (enabled/visible/modelAvailable/status)
  └── opsional: SpeechEnvelopeSource (hanya jika ada audio Lumi nyata)
            │
            ▼
LumiAvatarRenderer (interface, bebas Cubism/Android/GL)
  ├── StaticAvatarFallbackRenderer (R.drawable.lumi_avatar yang sudah ada)
  ├── CubismJavaAvatarRenderer (Fase setelah GO; Java R5; GLSurfaceView)
  └── Future3DAvatarRenderer (hanya kontrak abstrak; TIDAK diimplementasikan)
```

Prinsip desain:

1. **Tidak ada mood kedua.** Jangan menambahkan enum emosi MuseTalk, `TalkStore`, atau penyimpanan mood baru. `LumiMoodState` tetap dipersistensi dan `LumiAvatarSemanticState` tetap diturunkan. Jika suatu saat perlu aktivitas presentasi (mis. `THINKING` saat `isGenerating`), jadikan field presentasi turunan yang tidak mengubah/menyimpan mood.
2. **Kontrak semantik tetap milik Lumi.** `LumiAvatarExpression` (11 ID) adalah kosakata Lumi; adapter Cubism nanti memetakan ID ini ke expression/parameter aktual model setelah manifest nyata tersedia. Emosi tak dikenal jatuh ke `NEUTRAL`; `intensity` tetap 0..100 dan tidak meneruskan `reason` privat.
3. **Renderer agnostik dan tersembunyi di balik antarmuka.** `LumiAvatarRenderer` hanya menerima state semantik dan lifecycle; tidak ada tipe `CubismModel`/`GLSurfaceView`/path `.moc3` di ViewModel atau `ChatUiState`. Renderer menangkap semua exception dan melaporkan kegagalan aman.
4. **Paket tervalidasi sebelum `modelAvailable`.** Hanya `LumiAvatarModelPackageValidator` (dan importer/SAF PR24/PR25 setelah stabil) yang boleh menyatakan paket lengkap; status `READY` baru setelah runtime benar-benar memuat model. Avatar default **off**; fallback statis selalu tersedia.
5. **Satu surface, lifecycle ketat.** Host Compose memakai satu `AndroidView` berisi `GLSurfaceView` hanya untuk panel avatar penuh; avatar kecil di header/kartu/bubble tetap `LumiAvatar` statis. `LumiAvatarRuntimeReducer` menjadi dasar pause/resume/dispose; file I/O di `Dispatchers.IO`; operasi GL/Cubism di thread render sesuai SDK; `DisposableEffect` + `LifecycleEventObserver` memanggil pause/resume/dispose.
6. **Tidak ada TTS atau klaim lip-sync di lapisan avatar.** Avatar tidak memiliki mesin TTS, tidak memanggil `irodori-cpu`/`chibi-tts`, dan tidak membuat audio. Jika kelak Lumi punya audio nyata, `SpeechEnvelopeSource` boleh menyuplai level 0..1 dari PCM nyata; `CubismJavaAvatarRenderer` memakainya untuk parameter mouth-open. Viseme/ML tetap di luar cakupan sampai ada justifikasi.
7. **Kesiapan 3D tanpa implementasi 3D.** Antarmuka dan reducer tidak boleh mengunci ke Live2D; `Future3DAvatarRenderer` hanya placeholder konseptual. Tidak ada three.js/WebView/`body.data` di roadmap implementasi.
8. **Placement UI.** Panel avatar opsional di luar `LazyColumn` (misalnya expandable panel di atas chat atau kartu khusus), rasio portrait mengikuti kanvas rig, status terlihat pengguna (`nonaktif`, `model belum ada`, `memuat`, `gagal`, fallback statis). Jangan menampilkan fitur yang tidak didukung model.

---

## 12. Roadmap Phase 4G–4K

Catatan: seluruh tahap di bawah tetap berada di bawah keputusan **Phase 3 NO-GO**. Phase 4G berupa pekerjaan dokumentasi/keputusan dapat dimulai; pekerjaan implementasi SDK/Cubism (4H ke atas) baru boleh dimulai setelah seluruh kriteria GO Phase 3 terpenuhi dan disetujui pemilik proyek. PR24/PR25 tetap draft dan PR25 yang gagal CI harus diperbaiki terpisah tanpa merge otomatis.

| Fase | Lingkup | Deliverable | Exit gate |
|---|---|---|---|
| **4G — Governance & kontrak** | Review lisensi Live2D/Release License/Expandable Application; putuskan kebijakan repo publik dan penyimpanan artefak; pilih lisensi proyek/notices; kunci kontrak `LumiAvatarSemanticState`/runtime reducer/expression ID; siapkan rencana rigging desktop & bukti hak aset. | Dokumen keputusan lisensi/distribusi, kebijakan artefak, kontrak API avatar final, checklist provenance aset, tidak ada binari SDK/model di repo. | Keputusan tertulis; kriteria GO 1 jelas; tidak ada klaim GO sampai 4H–4J terbukti. |
| **4H — Build proof SDK berlisensi + kerangka host** | Setelah GO/lisensi: build Cubism Java R5 di lingkungan privat/terotorisasi dengan AGP/Gradle/JDK repo; APK proof; tambah `LumiAvatarRenderer` + `StaticAvatarFallbackRenderer` dan wiring controller reducer di balik flag default off. | Log build CI/lingkungan berizin, APK tanpa artefak proprietary di repo publik, unit test mapper/runtime/fallback, adapter skeleton tanpa klaim runtime. | Kriteria GO 3 (build CI) + tidak ada regresi llama.cpp/`extractNativeLibs`; artefak tetap di luar repo publik. |
| **4I — Paket Cubism rig-ready + import tervalidasi** | Artwork/rigging di desktop (PSD berlapis → Cubism Editor/rigger berizin); ekspor `.moc3`/`.model3.json`/tekstur/physics/expression/motion bila perlu; selesaikan jalur impor/SAF (PR24/PR25) dan recovery; verifikasi path/checksum/ukuran; cocokkan ID ekspresi dengan model nyata. | Paket model valid + laporan verifikasi, integrasi validator/importer/SAF di tes JVM, manifest ID final, checklist hak aset. | Kriteria GO 2 (aset valid) + tes importer/validator lulus; tidak ada file palsu/placeholder Cubism. |
| **4J — Runtime perangkat & anggaran performa** | Implementasi `CubismJavaAvatarRenderer` dengan satu `GLSurfaceView` di Compose; lifecycle pause/resume/dispose via reducer; fallback statis; uji di perangkat arm64 target (POCO F5 8 GB) dan API 36/16 KB page; ukur memori/waktu muat/FPS/panas saat llama.cpp aktif. | APK debug/release teruji, instrumen/laporan performa, panduan troubleshooting, default off sampai lolos anggaran. | Kriteria GO 4 & 5 (runtime + performa) + tidak ada regresi chat/inferensi. |
| **4K — Presentasi sadar-suara (kondisional)** | Hanya jika pipeline TTS/audio Lumi nyata sudah disetujui terpisah: implementasi `SpeechEnvelopeSource` dari PCM nyata; RMS/envelope lebih dulu; kalibrasi gate/smoothing; opsi viseme/ML hanya jika model punya parameter dan anggaran F5 terbukti; review lisensi suara/notices/QA rilis. Jika TTS belum ada, 4K menjadi stabilisasi/rolling opsional avatar tanpa audio. | Implementasi envelope + tes sinyal sintetis/perangkat, dokumentasi lisensi suara, QA rilis. | Ada sumber audio nyata; tidak menambah TTS kedua; pengukuran memori/latensi; persetujuan rilis. |

---

## 13. Strategi pengujian

### 13.1 Tes JVM tanpa SDK/perangkat (dapat dijalankan di CI saat ini)

- **Mapper emosi:** exhaustive semua 11 `LumiEmotion` → `LumiAvatarExpression` yang diharapkan; clamp intensity 0/35/100 dan nilai tidak valid; `ChatUiState.avatarState` mengikuti perubahan mood tanpa persistensi terpisah; `reason` privat tidak pernah masuk `LumiAvatarSemanticState`.
- **Runtime reducer:** semua transisi `LumiAvatarRuntimeEvent` (enable/disable, visible, modelAvailable, LoadStarted/Succeeded/Failed, Retry) dan invariant `shouldInitialize`, `shouldRender`, `shouldPause`, `shouldDispose`; tidak ada inisialisasi saat disabled/model hilang/error; dispose saat model dicabut.
- **Validator/importer/SAF (PR24/PR25):** path traversal/absolut/backslash/dot, ekstensi salah, manifest kosong, `.moc3` kosong, tekstur kosong, physics opsional, zip bomb/batas ukuran, symlink/escape root, cleanup file parsial, startup recovery, error messages aman. Perbaiki kegagalan CI PR25 secara terpisah sebelum mengandalkan Phase 4F.
- **Kontrak arsitektur:** tidak ada import tipe Cubism/GL/audio di ViewModel/`ChatUiState`; tidak ada pemanggilan LLM/TTS dari mapper/controller; tidak ada file `body.data`, model `.moc3`, atau bobot model di repo (guard CI berbasis ekstensi/ukuran/daftar file); `LumiMoodState` tetap satu-satunya sumber emosi (tes regresi).
- **Tes aset/kebijakan:** pastikan dokumen lisensi/matriks tersedia; pastikan tidak ada AAR/static lib/SDK proprietary atau aset baru tanpa catatan provenance.
- **Audio envelope (hanya jika ada sumber audio):** tes fungsi RMS pada PCM sintetis (hening=0, sinus, impuls, clipping), gate/smoothing selalu 0..1, berhenti saat pause/stop, tidak bergerak tanpa audio.

### 13.2 Tes integrasi/berlisensi (hanya setelah GO, lingkungan berizin)

- Muat model Cubism valid dari paket terotorisasi; pastikan status `READY` hanya setelah runtime sukses; fallback statis saat model hilang/rusak/timeout.
- Lifecycle Compose: background/foreground, rotasi/config change, panel disembunyikan, process recreation, `dispose` tanpa kebocoran EGL/texture/handle native; satu surface saja saat recomposition.
- Perangkat target POCO F5 (Snapdragon 7+ Gen 2, 8 GB RAM) dan emulator/perangkat API 36: tampil benar, 16 KB page, tidak crash; ukur cold load, memori total/delta, FPS, panas, baterai, dan dampak pada llama.cpp/streaming chat; ukur APK/aset delta.
- Import SAF end-to-end: pilih zip, validasi, gagal aman, pulihkan startup, cabut model.
- Jika TTS hadir: sinkronisasi audio/mulut, interruption/audio focus, pausing, aksesibilitas teks; bandingkan RMS vs viseme hanya setelah data pengukuran nyata.

### 13.3 Target terukur yang harus ditetapkan sebelum default on

Target angka final belum ditetapkan karena belum ada model/audio/build; usulan gerbang awal yang wajib diukur pada perangkat target: cold load avatar ≤ 3 detik (setelah aset di perangkat), tidak ada ANR/frame drop berat, memori tambahan avatar dalam anggaran yang disepakati bersama llama.cpp (diukur, bukan diasumsikan), FPS stabil saat idle/speaking, dan chat/inferensi tidak melambat di luar batas toleransi. Semua angka harus berasal dari pengukuran nyata pada F5/8 GB, bukan dari spesifikasi atau sampel web.

### 13.4 Keterbatasan pengujian saat audit

- Tidak ada perangkat/emulator terhubung; Termux tidak memiliki CMake/Ninja/NDK lengkap untuk build native/GL; CI repo saat ini hanya JVM unit test + assembleDebug (dan PR25 sedang gagal).
- Tidak ada SDK/Core/model/audio di repo; semua pengujian renderer/Cubism/audio di atas bersifat rencana sampai blocker ditutup.

---

## 14. Risiko

| Risiko | Dampak | Mitigasi |
|---|---|---|
| Salah menganggap aset/`body.data` Apache-2.0 atau menyalin aset sampel | Pelanggaran hak cipta/karakter/suara; masalah publikasi repo publik | Pisahkan matriks kode/bobot/aset/suara; jangan salin `body.data`/aset sampel; catat provenance; jangan commit artefak proprietary. |
| Klasifikasi Expandable Application/AI chatbot Live2D belum pasti | Rilis tertunda/ditolak; syarat publikasi tambahan | Selesaikan review Live2D sebelum implementasi/rilis; jangan asumsikan pengecualian; siapkan perjanjian publikasi lebih awal. |
| Memasukkan AAR/Core/SDK ke repo publik | Melanggar EULA/Release License dan kebijakan repo | Kebijakan artefak di luar VCS/pipeline privat setelah review; hanya kode integrasi proyek di repo publik. |
| `body.data`/iframe membawa kode arbitrary ke Android | Eksekusi kode/XSS/kebocoran data; APK membengkak | Tolak total; tidak ada WebView host; jika perlu renderer Android, gunakan Cubism/Renderer interface tervalidasi. |
| TTS MuseTalk/iRodori/chibi diadopsi tanpa keputusan | Bobot/lisensi suara, memori, runtime desktop, duplikasi TTS, impersonasi tanpa izin | Tolak untuk sekarang; keputusan TTS terpisah dengan lisensi/consent/watermark dan evaluasi Android. |
| Menduplikasi mood/emosi | State avatar/mood tidak konsisten, regresi perilaku/persistensi | Pertahankan `LumiMoodState`/`LumiEmotionEngine`; `avatarState` turunan; tes regresi; jangan buat enum/mood kedua. |
| Overclaim lip-sync/breathing/blinking | Fitur palsu/kepercayaan pengguna turun; tes tidak bisa membuktikan | Jangan klaim tanpa model/audio nyata; tandai `UNVERIFIED`; mulai RMS hanya setelah TTS ada; breathing/blink menunggu model Cubism nyata. |
| Performa/memori pada POCO F5 8 GB bersama llama.cpp | OOM, lag chat, panas/baterai boros | Default off; satu surface; lazy load; ukur pada perangkat nyata; tetapkan anggaran; pause saat background/tidak terlihat. |
| Lifecycle GL/Compose bocor atau multi-surface | Crash/konteks hilang/boros GPU | `LumiAvatarRuntimeReducer`; `DisposableEffect`; satu `GLSurfaceView`; tes lifecycle; fallback statis. |
| Build SDK/Core belum terbukti dengan AGP 8.13.2/Gradle 8.14.3/JDK 17 | Integrasi gagal di CI atau APK | Build proof berlisensi di lingkungan terotorisasi; jangan commit artefak; verifikasi APK/16 KB page/llama.cpp. |
| Ketergantungan artefak proprietary/Live2D | Tidak open-source, aturan pembaruan/modifikasi ketat | Kelola sebagai artefak berlisensi terpisah; jangan modifikasi/reverse engineer; dokumentasikan versi. |
| PR25 gagal CI / PR24-25 draft dijadikan dasar | Phase 4F tidak build-clean; bug importer masuk main | Jaga batas audit; perbaiki terpisah oleh pemilik; jangan merge otomatis/ubah status PR. |
| Termux/Android tidak bisa authoring Cubism | Blocker jangka panjang; desain menunggu | Jalur artwork/rigging desktop dengan Cubism Editor/rigger berlisensi; Termux hanya untuk dokumentasi/verifikasi teks. |
| Kebingungan istilah MuseTalk-Body vs Live2D/3D | Salah pilih renderer/format | Dokumentasikan perbedaan; `body.data` bukan Cubism/3D standar; Cubism tetap utama. |

---

## 15. Rekomendasi akhir

1. **Tidak mengadopsi kode, aset, TTS, atau `body.data` MuseTalk-Body.** Jangan clone sebagai dependency, jangan port iframe/loader, jangan salin skrip/skill/aset. Gunakan hanya konsep yang tercantum di Bagian 6.
2. **Pertahankan Lumi sebagai aplikasi Android native Jetpack Compose** dan pertahankan `LumiEmotion`/`LumiMoodState`/`LumiEmotionEngine` sebagai satu-satunya sumber emosi persisten. Jangan menciptakan mood/emosi kedua atau TTS kedua.
3. **Bangun di atas fondasi avatar Lumi yang sudah ada:** `LumiAvatarExpression`/`LumiAvatarExpressionMapper`, `LumiAvatarRuntimeReducer`, `LumiAvatarModelPackageValidator`, dan (setelah stabil) PR24/PR25. Tambahkan hanya lapisan presentasi semantik/antarmuka renderer yang belum ada; status default off; fallback `R.drawable.lumi_avatar` selalu dipertahankan.
4. **Live2D Cubism tetap renderer utama.** Cuba Java R5 lebih dulu setelah lisensi/model siap; Native R5 hanya fallback dengan biaya JNI/CMake. Abstraksi boleh menyediakan kontrak untuk renderer 3D masa depan, tetapi tidak mengimplementasikan 3D/three.js/WebView sekarang.
5. **Pertahankan Phase 3 NO-GO.** Selesaikan dulu: dasar tertulis lisensi/distribusi/Expandable Application dan kebijakan artefak repo publik; paket model Cubism rig-ready berlisensi; build CI dengan SDK di lingkungan berizin; uji runtime ARM64; anggaran performa di F5/8 GB. Phase 4G (governance/kontrak) boleh dimulai; implementasi Cubism nyata menunggu GO.
6. **Jalur artwork/rigging harus desktop.** Siapkan PSD berlapis sesuai `LUMI_LIVE2D_RIGGING_SPEC.md` di desktop, gunakan Cubism Editor/rigger berotorisasi (mengetahui batas FREE/PRO), hasilkan paket `.moc3`/`.model3.json`/tekstur/ekspresi nyata, lalu validasi dengan pipeline Lumi. Jangan membuat aset Cubism palsu di Termux.
7. **Tunda lip-sync.** Karena belum ada audio/TTS Lumi, jangan aktifkan status speaking/lip-sync. Jika kelak TTS Lumi ada, mulai dari envelope RMS dari PCM nyata dengan gate/smoothing yang teruji; pertimbangkan viseme hanya setelah model punya parameter bentuk mulut dan pengukuran F5 membuktikan anggaran cukup.
8. **Langkah berikutnya:** (a) selesaikan keputusan lisensi/distribusi/Expandable Application dan kebijakan artefak publik; (b) stabilkan PR24/PR25 secara terpisah tanpa merge otomatis; (c) siapkan aset desktop/rigging dan verifikasi hak aset; (d) lakukan build proof SDK di lingkungan berizin dan uji perangkat; (e) perbarui laporan Phase 3 dan roadmap setelah ada bukti nyata.

**Keputusan audit:** **NO-GO untuk integrasi MuseTalk-Body maupun implementasi Cubism nyata saat ini**; lanjutkan desain/hibrida Lumi yang mempertahankan sistem mood yang ada, dengan Live2D Cubism sebagai renderer utama di masa depan dan tanpa menambah TTS atau salinan aset pihak ketiga.
