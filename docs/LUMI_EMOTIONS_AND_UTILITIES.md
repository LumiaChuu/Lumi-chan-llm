# Lumi emotions, reminders & Android utilities (0.7.0)

## Dynamic personality, simulated emotional state & initiatives (0.7.0)

See `docs/LUMI_PERSONALITY_AND_INITIATIVE.md` for the behavior modes (Focus/Curious/Affection/Genki), bounded simulated emotional parameters, the **Kepribadian** settings dialog, four-category relationship memory, and the `AlarmManager`-based initiative notification system (`Inisiatif Lumi` channel, quiet hours 22:00–07:00, frequency, duplicate prevention, boot/timezone re-arming). The existing `<lumi_affect>` mood block is unchanged and coexists with the new `<lumi_behavior>` and `<relationship_context>` blocks.

## Emotions

- `LumiEmotion` defines 11 feelings: tenang, senang, antusias, jahil, malu, sayang, prihatin, sedih, khawatir, bangga, kesal.
- `LumiMoodState` stores the current emotion, intensity (0–100), a short private trigger reason, and timestamp. It is persisted in DataStore (`MOOD_*` keys) and restored on launch with time-based fading.
- `LumiEmotionEngine` deterministically reacts to Ororaiss's messages (affection, praise, thanks, sadness, jokes, harsh words, excitement, apologies) using bounded regex triggers. Repeated same-emotion messages strengthen the feeling; neutral messages and time passing gently return Lumi to calm.
- The UI shows the mood as a pastel badge in the status card, in the header subtitle, and as an avatar ring tint. Raw labels/numbers are never read out by Lumi.
- `LumiMoodPromptBuilder` adds a private `<lumi_affect>` block to each model turn with the emotion name/emoji, intensity label, sanitized trigger, and natural-expression guidance. The persona v9 requires feelings to be expressed through tone and reactions while staying kind, honest, and non-manipulative (no guilt, threats, exclusivity, or attention demands).
- Mood is best-effort persisted; a write failure never breaks chat. If the preferences file itself was unreadable at startup, mood/prompt/active-model writes are skipped to avoid overwriting the preserved data, and the UI warns.

## Reminders

- Commands (Indonesian/English): `ingatkan aku 10 menit lagi untuk minum obat`, `ingatkan aku untuk minum obat 10 menit lagi`, `ingatkan aku besok jam 7 pagi untuk bangun`, `ingatkan aku jam 15:30 untuk rapat`, `set reminder in 5 minutes ...`.
- Relative durations (`detik`, `menit`, `jam`, `hari`, `minggu`, `seconds`, `minutes`, `hours`, `days`, `setengah jam/menit`) and absolute times (`pagi/siang/sore/malam`, `am/pm`, `jam/pukul HH:mm`, `besok/tomorrow`, `lusa`, `hari ini`) are parsed deterministically in the device timezone without calling the LLM.
- Missing/ambiguous time returns a friendly clarification question instead of guessing.
- Reminders are stored as JSON in app-private SharedPreferences (`lumi_reminders`) with deterministic IDs, scheduled with `AlarmManager.setExactAndAllowWhileIdle` when exact alarms are permitted, falling back to `setAndAllowWhileIdle`.
- `LumiReminderReceiver` posts a high-priority notification in channel `Pengingat Lumi` (small icon `ic_stat_lumi`) and removes the reminder only after Android accepts the notification. If notification permission is revoked or posting fails, the reminder stays persisted and is retried on the next startup/boot/time-change reschedule. A successfully fired reminder is recorded in `lumi_initiative` so the initiative engine can offer a one-shot follow-up. `LumiReminderBootReceiver` re-arms future reminders and notifies overdue ones (including ones older than 24 hours) after reboot, time/timezone change, or app update, still removing them only after successful notification. It also refreshes initiatives: boot/app update re-arms the persisted plan or notifies a recent missed one (within 6 h), while clock/timezone changes recompute the next initiative in the new local time.
- Android 13+ `POST_NOTIFICATIONS` is requested when reminders exist, when saving personality settings with initiative enabled, or via the **Pengingat** dialog. The dialog also shows whether exact alarms are allowed and offers a shortcut to the system permission screen (`SCHEDULE_EXACT_ALARM`). The initiative scheduler falls back to inexact `setAndAllowWhileIdle` when exact alarms are not permitted.
- Starting the app re-arms upcoming reminders and notifies overdue ones through the same delivery policy; overdue reminders are not silently discarded. The **Pengingat** chip lists active reminders and lets the user delete them (cancelling the alarm). If the stored reminder list cannot be read, the app preserves the original data, shows a warning, and refuses reminder mutations/rescheduling until readable; the **Pengingat** chip continues to show the last known in-memory list when available.

## Android utilities

Executed as standard Android intents with no hidden/dangerous actions:
- Open installed apps by common name (`buka WhatsApp`, `buka kamera`, `buka aplikasi ...`) using a catalog plus launcher-app label lookup.
- Open HTTP/HTTPS links (`buka google.com`), open Android settings screens (`buka wifi`, `buka bluetooth`, etc.), Google web search (`cari di google ...`). Links are validated first: only absolute `http://`/`https://` URLs with a non-empty host, no embedded credentials, no whitespace/control characters, and at most 2,048 characters are passed to an Android VIEW intent; `javascript:`, `file:`, `data:`, `intent:`, relative links, and malformed URLs are rejected.
- Set system alarm/timer via `AlarmClock` intents (`pasang alarm jam 6 pagi`, `pasang timer 5 menit untuk masak`).
- Compose an SMS draft (`kirim sms ke 0812... isi ...`) using `smsto:` and open the dialer (`telepon ...`) — Lumi never sends or calls silently; the user confirms in the system UI.
- Unknown conversational text returns `null` from the parser and goes to the model normally. Utility commands also work without any model/cloud configured, and the UI input/send buttons stay enabled so commands can be typed before importing a GGUF.

## Permissions

Manifest additions: `POST_NOTIFICATIONS`, `RECEIVE_BOOT_COMPLETED`, `SCHEDULE_EXACT_ALARM`, `SET_ALARM`, `VIBRATE`. `LumiInitiativeReceiver` is declared non-exported and only receives explicit alarms. No contacts, SMS-send, call, background-service, or WorkManager permissions/processes are used.
