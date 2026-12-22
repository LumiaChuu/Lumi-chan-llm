# Phase 4F — SAF Import Integration & Startup Recovery

Builds on Phase 4E (`LumiAvatarPackageImporter`). Nothing in the 4E security limits was
relaxed.

## What the user can do

Chip **Avatar** → **Pilih ZIP** → the system document picker → the archive is extracted
in the background, structurally checked, and reported as success or a safe error.

A successful import means *"extracted safely and structurally complete"*. It does **not**
mean the model is loaded or can be rendered. No Cubism SDK exists in the app yet, and the
avatar runtime state (`LumiAvatarRuntimeReducer`) is deliberately **not touched** by this
flow: nothing here can set `modelAvailable` or `READY`.

## Architecture

| Layer | File | Role |
|---|---|---|
| Pure JVM | `LumiAvatarImportController` | State machine `IDLE → PICKING → IMPORTING → VALIDATING → SUCCESS \| ERROR`, single-flight, cancellation |
| Pure JVM | `LumiAvatarManifestResolver` | `.model3.json` text → `LumiAvatarModelPackageDescriptor` |
| Pure JVM | `LumiAvatarPackageVerifier` | Reads the manifest, runs `LumiAvatarModelPackageValidator` through a package-confined file access |
| Pure JVM | `LumiAvatarStartupRecovery` | Idempotent, non-blocking purge of interrupted staging |
| Android | `LumiAvatarImportViewModel` | `AndroidViewModel` host: app-private paths, `ContentResolver.openInputStream`, diagnostics |
| Android | `AvatarImportDialog` | Compose rendering only |
| Android | `MainActivity` (22 lines) | Chip, `OpenDocument` launcher, dialog |

The existing pattern was followed: `AndroidViewModel` + `StateFlow`, `viewModelScope`,
`Dispatchers.IO`, `ActivityResultContracts.OpenDocument`. No DI framework and no new
dependency were added. `CloudSseParser.MiniJsonParser` changed from `private` to
`internal` (visibility only) so the resolver can reuse the repo's strict, depth-limited
parser instead of pulling in a JSON library.

## SAF rules

- `OpenDocument` with MIME filter `application/zip` and `application/x-zip-compressed`.
  Providers that label ZIPs differently will not show them; content is verified after
  extraction either way.
- No storage permission, no persisted URI grant. The URI is never converted to a path.
- Content is read only through `ContentResolver.openInputStream()`. A `null` URI
  (cancelled picker), a `null` stream, a thrown `SecurityException`/`IOException`, and a
  mid-read failure all end as a safe error or a quiet return to IDLE.
- All extraction runs on `Dispatchers.IO`; the stream is closed on every path.

## Lifecycle

- **No double import.** While PICKING/IMPORTING/VALIDATING, `requestPick()` returns false and
  stale or duplicate picker results are dropped.
- **Cancellation** (button, or ViewModel cleared) stops the read within one buffer, the
  importer removes its staging, and a package committed just before cancellation is
  deleted. A cancelled job can never publish state afterwards (generation guard).
- **Configuration change:** the ViewModel keeps the controller, so a rotation neither loses
  state nor restarts the import. Hiding the dialog does not cancel.
- **Process death** during PICKING loses the pending pick (the user re-picks); during an
  import it leaves hidden staging that the next start purges.

## Startup recovery

`LumiAvatarRecoveryHolder` shares one `LumiAvatarStartupRecovery` per process; the
ViewModel starts it when the screen is created. It:

- runs on `Dispatchers.IO` and returns immediately (UI start is not blocked);
- purges only `.<id>.importing` *directories* inside `filesDir/avatar/packages`, never
  through symbolic links, never a committed package;
- is idempotent (a second run removes nothing);
- logs failures as fixed event names only (`avatar_staging_purge_failed`,
  `avatar_staging_purged:<count>`), never a path or exception text, and never fails startup;
- is awaited by the controller before any import starts, so cleanup cannot race a live import.

## Validation pipeline

1. Importer extracts (Phase 4E guarantees).
2. `LumiAvatarManifestResolver` reads **only** `FileReferences.Moc`, `.Textures`, `.Physics`.
   References must be plain relative paths (no absolute, drive, backslash, `.`/`..`); they are
   rejected, never normalized. Manifest ≤ 1 MiB, UTF-8, ≤ 64 textures.
3. `LumiAvatarModelPackageValidator` checks each referenced file exists, is non-empty and has
   the expected extension. File access is confined to the package root, resolves one
   segment at a time and never follows symlinks.
4. Valid → SUCCESS. Invalid/unreadable → the extracted package is **deleted** and the user sees
   a safe message.

What is **not** validated (and not claimed): that the `.moc3` is a real Cubism moc, that the
textures decode, motions/expressions/hit areas, or SDK compatibility.

## Known limits and remaining risk

- Every successful import creates a new package; nothing selects an "active" package or
  removes old ones yet, so repeated imports consume storage (each bounded by the 4E limits).
- Opening the document (`openInputStream`) can block on a slow provider and cannot be
  interrupted; cancellation then takes effect when it returns, and its late result is ignored.
- The Compose/ViewModel layer is verified by compilation and CI only; it has no on-device
  or instrumented test here.
- The dialog copy is Indonesian, matching the rest of the app; no localization layer exists.
- The Cubism SDK/Core is not included and requires its own licensing decision.
