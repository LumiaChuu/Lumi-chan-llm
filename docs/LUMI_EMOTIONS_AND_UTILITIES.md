# Lumi emotions, reminders & Android utilities (0.6.0)

## Emotions

- `LumiEmotion` defines 11 feelings: tenang, senang, antusias, jahil, malu, sayang, prihatin, sedih, khawatir, bangga, kesal.
- `LumiMoodState` stores the current emotion, intensity (0–100), a short private trigger reason, and timestamp. It is persisted in DataStore (`MOOD_*` keys) and restored on launch with time-based fading.
- `LumiEmotionEngine` deterministically reacts to Ororaiss's messages (affection, praise, thanks, sadness, jokes, harsh words, excitement, apologies) using bounded regex triggers. Repeated same-emotion messages strengthen the feeling; neutral messages and time passing gently return Lumi to calm.
- The UI shows the mood as a pastel badge in the status card, in the header subtitle, and as an avatar ring tint. Raw labels/numbers are never read out by Lumi.
- `LumiMoodPromptBuilder` adds a private `<lumi_affect>` block to each model turn with the emotion name/emoji, intensity label, sanitized trigger, and natural-expression guidance. The persona v9 requires feelings to be expressed through tone and reactions while staying kind, honest, and non-manipulative (no guilt, threats, exclusivity, or attention demands).
- Mood is only best-effort persisted; failure to save mood never breaks chat.

## Reminders

- Commands (Indonesian/English): `ingatkan aku 10 menit lagi untuk minum obat`, `ingatkan aku untuk minum obat 10 menit lagi`, `ingatkan aku besok jam 7 pagi untuk bangun`, `ingatkan aku jam 15:30 untuk rapat`, `set reminder in 5 minutes ...`.
- Relative durations (`detik`, `menit`, `jam`, `hari`, `minggu`, `seconds`, `minutes`, `hours`, `days`, `setengah jam/menit`) and absolute times (`pagi/siang/sore/malam`, `am/pm`, `jam/pukul HH:mm`, `besok/tomorrow`, `lusa`, `hari ini`) are parsed deterministically in the device timezone without calling the LLM.
- Missing/ambiguous time returns a friendly clarification question instead of guessing.
- Reminders are stored as JSON in app-private SharedPreferences (`lumi_reminders`) with deterministic IDs, scheduled with `AlarmManager.setExactAndAllowWhileIdle` when exact alarms are permitted, falling back to `setAndAllowWhileIdle`.
- `LumiReminderReceiver` removes the fired reminder and posts a high-priority notification in channel `Pengingat Lumi` (small icon `ic_stat_lumi`). `LumiReminderBootReceiver` re-arms future reminders and notifies recent missed ones (within 24 h) after reboot, time/timezone change, or app update.
- Android 13+ `POST_NOTIFICATIONS` is requested when reminders exist or via the **Pengingat** dialog. The dialog also shows whether exact alarms are allowed and offers a shortcut to the system permission screen (`SCHEDULE_EXACT_ALARM`).
- Starting the app cleans up overdue reminders from the list and re-arms upcoming ones. The **Pengingat** chip lists active reminders and lets the user delete them (cancelling the alarm).

## Android utilities

Executed as standard Android intents with no hidden/dangerous actions:
- Open installed apps by common name (`buka WhatsApp`, `buka kamera`, `buka aplikasi ...`) using a catalog plus launcher-app label lookup.
- Open HTTP/HTTPS links (`buka google.com`), open Android settings screens (`buka wifi`, `buka bluetooth`, etc.), Google web search (`cari di google ...`).
- Set system alarm/timer via `AlarmClock` intents (`pasang alarm jam 6 pagi`, `pasang timer 5 menit untuk masak`).
- Compose an SMS draft (`kirim sms ke 0812... isi ...`) using `smsto:` and open the dialer (`telepon ...`) — Lumi never sends or calls silently; the user confirms in the system UI.
- Unknown conversational text returns `null` from the parser and goes to the model normally. Utility commands also work without any model/cloud configured, and the UI input/send buttons stay enabled so commands can be typed before importing a GGUF.

## Permissions

Manifest additions: `POST_NOTIFICATIONS`, `RECEIVE_BOOT_COMPLETED`, `SCHEDULE_EXACT_ALARM`, `SET_ALARM`, `VIBRATE`. No contacts, SMS-send, or call permissions are requested.
