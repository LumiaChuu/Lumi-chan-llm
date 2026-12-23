# Phase 4H — Android Device Validation Plan (POCO F5)

Status: **READY — NOT RUN**. No physical Android device or emulator was attached to
the Phase 4H working environment, so none of the device cases below have been executed
or claimed as passed.

## 1. Purpose and scope

Validate the shipped avatar package import flow on a physical ARM64 Android device,
primarily **Xiaomi POCO F5 (HyperOS, arm64-v8a)**, while preserving the existing
Lumi safety model:

- The only file source is the Android system document picker (`OpenDocument` / SAF).
- The app receives a one-off content URI stream; it does not request broad storage
  permissions and never treats a URI as a filesystem path.
- Imported packages are stored only in app-private storage:
  `filesDir/avatar/packages/<packageId>`.
- Import is structural validation only: **no Cubism SDK, model load, Live2D runtime,
  `modelAvailable`, or `READY` state is validated by this plan**.

This plan covers Phase 4H.3 items 1–13 and Phase 4H.4 readiness.

## 2. Environment and prerequisites

| Item | Requirement |
| --- | --- |
| Device | Physical POCO F5, ARM64 (`adb shell getprop ro.product.cpu.abi` reports `arm64-v8a`), Android 13+ (`minSdk 33`) |
| Host | Linux/macOS/Windows host with Android platform-tools (`adb`) |
| Build | Debug APK produced by CI `build-debug` for the target commit, with matching `app-debug.apk.sha256` |
| App ID | `dev.lumia.lumichan` |
| Test files | Prepared ZIP fixtures (section 3), copied to the device's shared storage or a synced provider so SAF can pick them |
| Test device state | Dedicated test device recommended; do not use a primary personal device for force-stop/crash checks without backing up its data |
| Evidence | `adb` logs, screenshots/screen recording where useful, and checksum captured in the report template |

Before installing, verify the APK artifact was actually uploaded and downloaded from
the successful workflow run. Do **not** assume an APK exists if the `Verify debug APK
delivery` job failed or `actions/artifacts` returned zero artifacts: in that case record
artifact delivery as **BLOCKED** and do not substitute an older or unverified APK unless
its commit and SHA-256 are explicitly recorded.

```bash
# From the host; expected SHA-256 must match the workflow summary and .sha256 file.
sha256sum -c app-debug.apk.sha256
adb devices
adb shell getprop ro.product.cpu.abi
adb shell getprop ro.build.version.sdk
```

### 3. Required test fixtures

Create these fixtures on the host and copy them to the test device. A normal Cubism-like
package contains exactly one `*.model3.json` and referenced non-empty files (`.moc3`,
textures). Fixtures are test data only and must not be real user assets.

| Fixture | Construction |
| --- | --- |
| `valid.zip` | `m.model3.json` referencing `m.moc3` and `t0.png`; all three files present and non-empty |
| `valid-nested.zip` | Same manifest under a nested directory plus an explicit directory entry and a nested texture path |
| `not-zip.bin` | Plain text renamed `.bin` or selected as any non-ZIP file |
| `empty.zip` | Valid ZIP with zero entries |
| `truncated.zip` | First half of `valid.zip` bytes |
| `corrupt.zip` | `valid.zip` with payload bytes modified so CRC fails |
| `invalid-structure.zip` | Manifest present, but missing referenced `m.moc3` and/or texture |
| `no-manifest.zip` | Only a `.png` entry |
| `two-manifests.zip` | Two `*.model3.json` files |
| `traversal.zip` | Entries such as `../escape.txt` and `/tmp/escape.txt` (generate with a ZIP tool that allows raw entry names) |
| `duplicate.zip` | Two entries with the same name (raw ZIP patch), plus a case-collision variant such as `T0.PNG` / `t0.png` |
| `oversized-entry.zip` | One entry larger than the import per-entry limit (test with a large repetitive entry) |
| `many-entries.zip` | More than 2,048 entries |
| `large-valid.zip` | A valid package with large (tens of MB) textures so the importing phase lasts long enough to rotate/force-stop/cancel during it |
| `repeat-source.zip` | A second copy of `valid.zip` or the same `valid.zip` selected again |

Expected app-private location after a successful import:

```bash
adb shell run-as dev.lumia.lumichan ls -la files/avatar/packages
```

Temporary staging directories, if observed mid-import, have names matching
`.<packageId>.importing`. They must disappear after completion, failure, cancel, or
the next launch.

## 4. Test procedure

For each case record result as **PASS**, **FAIL**, **BLOCKED**, or **NOT RUN**. Capture
`logcat` for the whole session:

```bash
adb logcat -c
adb logcat -v threadtime > phase4h-device-logcat.txt
```

### T1 — Install, launch, and navigation

1. Run `adb install -r app-debug.apk` (or install the downloaded APK with the package
   installer).
2. Launch `dev.lumia.lumichan`.
3. Wait for the chat screen to load and open the **Avatar** chip/dialog.
4. Rotate the device and return to portrait.

**Expected:** install succeeds with the debug signing key; app launches to the chat
screen; Avatar dialog opens with the "Pilih ZIP" action; no crash/ANR; rotation does
not lose the screen or cause a duplicate dialog. **PASS** requires no crash/ANR and
the expected UI. **FAIL** on install error, launch crash, ANR, or missing Avatar
action.

### T2 — SAF selection: valid ZIP

1. Open Avatar → **Pilih ZIP**.
2. In the system document picker, select `valid.zip` from a SAF provider/location.
3. Observe phase changes and wait for completion.
4. Check `files/avatar/packages` with `run-as`.

**Expected:** system `OpenDocument` picker appears; app shows importing/validating
progress and then success ("Paket berhasil diimpor dan lengkap secara struktur…").
Exactly one new package directory exists with `m.model3.json`, `m.moc3`, and `t0.png`;
no `.importing` directory remains. **PASS** requires success + expected private files
+ no staging leftover. The app must not show a loaded Live2D model or claim runtime
READY.

### T3 — Non-ZIP selection

1. Choose **Pilih ZIP**, select `not-zip.bin` (or a text/PDF/image file).
2. Observe result and inspect package directory.

**Expected:** user-visible error categorized as corrupt archive
(`ARCHIVE_CORRUPT` message); no package directory and no staging directory remains;
app stays responsive. **PASS** requires safe error and zero leftovers.

### T4 — Corrupt or truncated ZIP

1. Select `truncated.zip`, then repeat with `corrupt.zip`.
2. Inspect package directory and logs.

**Expected:** each fails with safe corrupt-archive error; no partially committed
package; no staging leftover; no path or exception details in UI/logcat diagnostics.
**PASS** requires both cases clean. **FAIL** if a partial package remains, app crashes,
or exception text/paths leak.

### T5 — Invalid package structure and missing manifest

1. Select `invalid-structure.zip` (valid extraction, incomplete model contents).
2. Acknowledge the error and repeat with `no-manifest.zip` and `two-manifests.zip`.

**Expected:** `invalid-structure.zip` reports invalid/incomplete package and the
extracted package is deleted (no directory remains). `no-manifest.zip` and
`two-manifests.zip` report manifest-count error. All leave no package or staging
leftover. **PASS** requires correct error category and full cleanup.

### T6 — Path traversal and unsafe names

1. Select `traversal.zip`.
2. Inspect app-private directory and shared storage paths outside the app sandbox.
3. If possible, inspect logs for any file creation outside packages root.

**Expected:** rejected as unsafe archive; no `escape.txt` in the app packages parent,
shared storage, or `/tmp`; no package or staging leftover. **PASS** requires rejection
and no out-of-root write. **FAIL** on any file escape or crash.

### T7 — Duplicate entries, case collisions, and repeat import

1. Select `duplicate.zip`, then the case-collision variant.
2. Select `valid.zip` twice in a row (and select `repeat-source.zip`).

**Expected:** duplicate/case-collision archives are rejected as unsafe with no
overwrites. Two sequential imports of the same valid archive succeed as two
independent package directories (unless a deliberate fixed-ID collision test is
performed); both contain complete files; neither overwrites the other; no staging
remains. **PASS** requires both duplicate rejection and repeat-import independence.

### T8 — Size and entry-count limits

1. Select `oversized-entry.zip`, then `many-entries.zip`.
2. Select `large-valid.zip` if it is within configured limits.

**Expected:** over-limit fixtures fail as too large with no package/staging leftovers;
`large-valid.zip` either succeeds cleanly or fails as too large based on configured
limits, never as a crash/OOM. **PASS** requires bounded failure (or clean success for
valid within-limit data) and no ANR.

### T9 — Cancel during import

1. Start importing `large-valid.zip` to ensure the importing phase is visible.
2. Tap **Batalkan** (or dismiss/rotate only if explicitly testing busy dialog
   behavior; dismiss does not cancel a running import).
3. Wait several seconds, then inspect packages root.

**Expected:** UI returns to idle without error; staging directory is removed; if the
import had already committed, the package is deleted and never exposed as success.
No success result appears after cancel. **PASS** requires cancel + cleanup with no
late result. Repeat with cancel during validating if timing allows.

### T10 — Rotation while import is running

1. Start `large-valid.zip`.
2. While the dialog shows importing/validating, rotate the device to landscape and
   back to portrait (enable auto-rotate on device first).
3. Let import finish; verify state and files.

**Expected:** import continues across configuration changes; success/error state is
retained by the ViewModel; no duplicate import starts; no duplicate package; no
staging remains; no crash/ANR. **PASS** requires exactly one import result and clean
files. If rotation timing is too short on the fixture, use a larger valid fixture and
record the timing limitation.

### T11 — Process death / force-stop during import and startup recovery

1. Start `large-valid.zip`.
2. Quickly run `adb shell am force-stop dev.lumia.lumichan` while it is importing
   (or kill the process during import and confirm in logcat that the process died).
3. Relaunch the app, open Avatar, then perform one valid import.

**Expected:** after relaunch, startup recovery removes any leftover
`.importing` staging directories, keeps previously committed packages intact, and
allows the new valid import to succeed. **PASS** requires no orphan staging after
startup, preserved existing packages, and successful new import. Also test a normal
force-stop/restart outside an import to confirm committed packages survive.

### T12 — Deletion of invalid packages and error recovery

1. Select `invalid-structure.zip` and acknowledge the error.
2. Select `valid.zip`; acknowledge success.
3. Select `invalid-structure.zip` again, then select `valid.zip` again.
4. Check packages root after each step.

**Expected:** invalid packages never remain after their error; previously committed
valid packages are untouched by later failures; subsequent valid imports succeed;
no staging leftover. **PASS** requires clean deletion and repeated recovery.

### T13 — Permissions and privacy spot check

1. Before/after install, inspect the app's permission list:
   `adb shell dumpsys package dev.lumia.lumichan | grep -E "requested permissions|android.permission"`.
2. Trigger SAF import and inspect diagnostics/logcat for URI paths or file names.

**Expected:** no broad storage permission (`READ_WRITE_EXTERNAL_STORAGE`,
`MANAGE_EXTERNAL_STORAGE`, etc.) is requested; SAF works through the system picker;
no URI/path or exception text appears in app diagnostics/logcat beyond Android
system logs. **PASS** requires both. **FAIL** on missing SAF behavior or leaked path
details from Lumi logs.

### T14 — Crash, ANR, and memory observation

1. Keep `adb logcat` running for all cases above.
2. Check crash buffer and ANR traces after each case:

```bash
adb logcat -b crash -d
adb shell dumpsys activity processes | grep -A 2 dev.lumia.lumichan
```

3. Measure memory before import, during `large-valid.zip`, and after cleanup:

```bash
adb shell dumpsys meminfo dev.lumia.lumichan
```

**Expected:** no Lumi crash, no ANR ("Application Not Responding"), no ANR trace for
`dev.lumia.lumichan` in `/data/anr` (where accessible); native/Java memory returns to a
reasonable baseline after import/cancel/error rather than climbing on repeated runs.
Record actual PSS/RSS numbers and any process-growth notes. **PASS** requires no
crash/ANR and no unbounded memory growth across 3+ repeated `valid.zip` imports and
cancellations.

## 5. Overall gate criteria

Device validation is **PASS** only when:

- T1–T14 are recorded with results and evidence.
- T2/T3/T4/T5/T6/T7/T8/T9/T11/T12 all pass their safety/cleanup expectations.
- No crash or ANR is observed for `dev.lumia.lumichan`.
- APK SHA-256 matches the uploaded CI artifact summary.
- No claim is made about Cubism model loading or Live2D runtime READY state.
- Any unexecuted case is marked **NOT RUN** or **BLOCKED**, not PASS.

## 6. Report template

Copy this table into the Phase 4H device report and attach `phase4h-device-logcat.txt`
plus screenshots/recordings where useful.

```markdown
# Phase 4H Device Validation Report

- Date/time:
- Tester:
- Device model / Android / HyperOS build:
- ABI (`ro.product.cpu.abi`):
- App commit / versionName / versionCode:
- APK source run ID / artifact name:
- APK SHA-256 (verified):
- Host adb version:
- Environment notes:

| ID | Test | Result (PASS/FAIL/BLOCKED/NOT RUN) | Evidence / notes |
| --- | --- | --- | --- |
| T1 | Install, launch, navigation | | |
| T2 | SAF valid ZIP import | | |
| T3 | Non-ZIP selection | | |
| T4 | Corrupt/truncated ZIP | | |
| T5 | Invalid structure/manifest cases | | |
| T6 | Traversal/unsafe names | | |
| T7 | Duplicate/collision/repeat import | | |
| T8 | Size/entry limits | | |
| T9 | Cancel during import | | |
| T10 | Rotation during import | | |
| T11 | Force-stop/recovery | | |
| T12 | Invalid deletion/error recovery | | |
| T13 | Permissions/privacy | | |
| T14 | Crash/ANR/memory | | |

## Failures, blockers, and follow-ups

- ...

## Evidence attachments

- Logcat file:
- Screenshots/video:
- Package directory listings:
- Memory samples:
```
