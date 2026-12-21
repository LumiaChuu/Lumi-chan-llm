# Phase 4E — Safe Cubism Package Archive Import

## Scope

This phase adds a renderer-independent ZIP import boundary for user-provided
Live2D/Cubism packages. It extracts archives into a caller-provided app-private
package directory and publishes the package only after extraction and structural
verification succeed.

Import success means **"the archive was extracted safely"**. It does not mean the
package is valid, complete, or renderable.

## What the importer enforces

Archive contents are untrusted. Limits are measured on the decompressed stream;
sizes reported in ZIP headers are never trusted.

- **Entry names** — rejected before any write: absolute paths, Windows drive
  paths (`C:/x`, `c:x`), backslashes, NUL and other control characters, blank
  names, empty/`.`/`..` segments, segments over 255 UTF-8 bytes, names over 512
  characters, and nesting deeper than 16 levels.
- **Confinement does not rely on canonical-path string comparison.** Directories
  are created one segment at a time and each level is checked with
  `NOFOLLOW_LINKS`; files are opened with `CREATE_NEW` + `NOFOLLOW_LINKS`. Only
  regular files and directories are ever created, so a ZIP "symlink" entry is
  written as a plain data file and can never become a link.
- **Duplicates never overwrite.** Exact duplicate entries, names that collide
  after case/Unicode (NFC) folding, and file-versus-directory conflicts are
  rejected.
- **Resource limits** — entry count, per-entry bytes, and total bytes, all
  checked while streaming (overflow-safe), so a small archive that inflates
  enormously is stopped at the limit.
- **Exactly one `.model3.json`** (case-insensitive suffix) must exist.
- **Atomic commit** — everything is extracted into a hidden
  `.<id>.importing` directory inside the packages root, verified (only regular
  files/directories, file count and byte total match what was extracted), then
  published with a single `ATOMIC_MOVE`. `REPLACE_EXISTING` is never used, so an
  existing package can never be overwritten. The package directory does not exist
  until the commit succeeds.
- **Cleanup** — on every failure path the staging directory is removed with a
  delete that never follows symbolic links. `purgeInterruptedImports()` removes
  staging directories left by a process killed mid-import (cleanup cannot run on
  process death); call it once at startup, before starting any import.
- **Concurrency** — staging is created with an atomic `createDirectory`, so two
  imports of the same package ID cannot share a staging area; the loser gets
  `DESTINATION_EXISTS` and does not touch the winner's staging.
- **Streams** — the archive stream and the `ZipInputStream` are always closed. A
  failing `close()` never turns a success into a failure.
- **Error reporting** — failures are a coarse enum
  (`INVALID_PACKAGE_ID`, `DESTINATION_EXISTS`, `INVALID_ARCHIVE_PATH`,
  `DUPLICATE_ENTRY`, `TOO_MANY_ENTRIES`, `ENTRY_TOO_LARGE`, `PACKAGE_TOO_LARGE`,
  `EMPTY_ARCHIVE`, `CORRUPT_ARCHIVE`, `INVALID_MANIFEST_COUNT`, `IO_FAILURE`).
  Results carry no paths, entry names, or exception messages. Failures of the
  caller's input stream (for example a revoked SAF grant) are `IO_FAILURE`;
  anything the ZIP decoder itself rejects (garbage, truncation, bad CRC, non-ZIP
  bytes) is `CORRUPT_ARCHIVE`.

## Security and integration contract

- The destination must be an app-private directory owned by Lumi. Do not pass
  shared storage or a user-selected arbitrary directory.
- The caller owns the Storage Access Framework picker and supplies the opened
  `InputStream`; the importer closes it.
- The package ID is an internal identifier (`[A-Za-z0-9_-]{1,64}`), not a
  user-controlled path.
- The importer is not a JSON parser, Cubism validator, or renderer. Finding one
  manifest filename does not validate its contents or referenced assets.
- A subsequent manifest adapter must parse the actual JSON, resolve every
  referenced file relative to the manifest directory, reject unsupported
  references, and pass only package-relative paths to
  `LumiAvatarModelPackageValidator`.
- The Android file-access adapter must still confine every read to the package
  root, including symlinks, before reading it. Extraction guarantees no links are
  created, but reads are a separate trust boundary.
- Only after package validation and a successful Cubism SDK load may the app set
  `modelAvailable=true` or transition the runtime to `READY`.
- No Cubism SDK/Core binaries, proprietary model files, or generated model assets
  are included.

## Known limits and residual risk

- Staging lives inside the packages root. An attacker who can write into that
  directory concurrently (same UID, or a shared directory) is outside the threat
  model. The post-extraction tree verification is defense in depth, not a
  substitute for an app-private directory.
- Between the final verification walk and the rename there is a small window in
  which a same-UID process could alter staging. This is the same boundary as
  above.
- Process death mid-import leaves a hidden staging directory until
  `purgeInterruptedImports()` runs. It is never visible as a package.
- ZIP64 and encrypted entries are whatever `java.util.zip.ZipInputStream`
  supports; unsupported archives surface as `CORRUPT_ARCHIVE`.
- Not yet wired to the UI/SAF flow; that is the next integration step.

## Validation

JVM unit tests (`LumiAvatarPackageImporterTest`) cover: successful extraction
(including nested and explicit directory entries and the exact-limit boundary),
missing/multiple manifests, traversal, absolute/Windows/backslash/NUL/dot paths,
over-long names and depth, symlink-entry handling, duplicate and case-folded
entries, file/directory conflicts, entry-count/per-entry/total limits, a
decompression bomb, invalid limits, empty/garbage/zero-byte/truncated/bad-CRC
archives, invalid and reused package IDs, stale staging, planted symlinks,
filesystem failure, mid-stream I/O failure, stream closing, staging and commit
visibility (including a concurrent import), retry after failure, crash-leftover
purge, and compatibility with `LumiAvatarModelPackageValidator`.

The repository CI remains the authoritative Android/Gradle build check.
