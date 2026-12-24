# Phase 4H — Deterministic ZIP Fixture Generator

Generates the ZIP test fixtures for
`docs/testing/PHASE4H_ANDROID_DEVICE_TEST_PLAN.md` (Phase 4H.26) using
**Kotlin/JDK only**: no Gradle, no Android SDK/NDK, no network downloads,
and no imports from production Lumi code. The tool only *produces* fixture
inputs plus an integrity manifest; judging import behaviour remains the
job of the production importer tests and the on-device procedure.

## Prerequisites

Tested on Termux (Android/arm64) with:

- OpenJDK 21 (`java -version` → `openjdk 21.0.13.1`); OpenJDK 17 is also
  installed on the test device but was not used for the recorded runs.
- Kotlin compiler 2.5.0 (`kotlinc`), e.g. Termux packages `openjdk-21`
  and `kotlin`. On Termux, `kotlinc` may print a harmless
  `UnsatisfiedLinkError` warning about `jansi` (a missing glibc native
  library) before compiling; compilation still succeeds.
- Optional, only for independent cross-checks in a shell: `python3`
  (standard library only), `sha256sum`, `unzip`. The generator itself
  never needs them.

Runs are single-process and sequential. The generator JVM is capped with
`-Xmx128m`; all large payloads are streamed in bounded chunks. Do not run
several generator JVMs in parallel on a low-RAM device.

## How to run

From the repository root:

```sh
# Convenience wrapper: builds build/fixtures.jar when missing/stale, then runs it.
tools/phase4h-fixtures/run.sh --output "$TMPDIR/lumi-phase4h-fixtures"
```

`build/fixtures.jar` is a generated artifact (safe to delete; the wrapper
rebuilds it). Equivalent manual build:

```sh
mkdir -p tools/phase4h-fixtures/build
kotlinc -J-Xmx512m -include-runtime -d tools/phase4h-fixtures/build/fixtures.jar \
    tools/phase4h-fixtures/src/*.kt
java -Xmx128m -jar tools/phase4h-fixtures/build/fixtures.jar --help
```

### CLI

| Option | Meaning |
| --- | --- |
| `--output DIR` | Output directory. Default: `$TMPDIR/lumi-phase4h-fixtures` (the JVM temp dir, e.g. Termux `…/files/usr/tmp/…`), i.e. **outside the repository**. `~` expansion is supported. |
| `--include-large` | Also generate the large group (`oversized-entry.zip`, `large-valid.zip`). Without it they are skipped. |
| `--only NAME` | Generate exactly one fixture by exact file name (e.g. `--only valid.zip`). A large-group name also requires `--include-large`. |
| `--force` | Replace files that this generator previously created in the same output directory (see Safety). |
| `-h`, `--help` | Print usage. |

Exit codes: `0` success, `1` generation/verification failure,
`2` usage or safety refusal.

Option values must not start with `-`: a missing value, or a following
option-like token such as `--force`, is rejected before the filesystem is
touched (use `./-name` for a relative path beginning with a dash). This
applies to both `--output DIR` and `--output=DIR` forms.

Examples:

```sh
# Default set (14 fixtures, no large group)
tools/phase4h-fixtures/run.sh --output "$TMPDIR/lumi-phase4h-fixtures"

# Everything, including the large group (16 fixtures)
tools/phase4h-fixtures/run.sh --output "$TMPDIR/lumi-phase4h-fixtures-large" --include-large

# Single fixture
tools/phase4h-fixtures/run.sh --output "$TMPDIR/lumi-one" --only traversal.zip

# Regenerate into a directory this tool already populated
tools/phase4h-fixtures/run.sh --output "$TMPDIR/lumi-phase4h-fixtures" --force
```

## Fixtures

Payloads are synthetic and deterministic: `.moc3`/`.png` contents are a
fixed header plus bytes from `java.util.Random` with fixed seeds
(master seed `20261224`), and ZIP entry timestamps are fixed to
`2020-01-01T00:00:00Z`. They are **not** renderable Cubism assets — the
production importer and validator are structural only, which is all these
fixtures need.

Fixture sizes below are the production importer defaults verified at
baseline HEAD `fbb787c` (`LumiAvatarImportLimits` in
`LumiAvatarPackageImporter.kt`): **2048 entries, 128 MiB per entry,
512 MiB total**. If those defaults change, the oversized/many-entries/
large-valid fixtures must be re-checked.

| Fixture | Construction | Test plan case(s) |
| --- | --- | --- |
| `valid.zip` | `m.model3.json` (`Moc: m.moc3`, `Textures: [t0.png]`) + `t0.png` (16 KiB) + `m.moc3`; all present, non-empty | T2, T7 (repeat), T12, T14 |
| `valid-nested.zip` | Same package under `nested/` (`nested/m.model3.json` → `textures/t0.png`), with explicit `nested/` and `nested/textures/` directory entries | §3 fixture; no dedicated T-case (exercise via a T2-style valid import) |
| `not-zip.bin` | Fixed plain-text payload, no ZIP structure | T3 |
| `empty.zip` | Valid ZIP with zero entries (22-byte end-of-central-directory) | §3 fixture; no dedicated T-case (closest: T3/T4 procedure; importer reports `EMPTY_ARCHIVE`, distinct from corrupt) |
| `truncated.zip` | First half of `valid.zip` bytes, cut inside the `t0.png` entry data (see Limitations) | T4 |
| `corrupt.zip` | Same entry contents as `valid.zip` stored uncompressed, with one `t0.png` payload byte flipped so its CRC fails; central directory stays readable | T4 |
| `invalid-structure.zip` | `m.model3.json` referencing `m.moc3` (absent) + `t0.png`. Passes the importer stage; the resolver/validator stage rejects it and the controller deletes the package | T5, T12 |
| `no-manifest.zip` | Only `t0.png` | T5 |
| `two-manifests.zip` | Two `*.model3.json` files plus referenced moc/texture | T5 |
| `traversal.zip` | Raw entry names `../escape.txt` and `/tmp/escape.txt` preserved verbatim (+ a manifest) | T6 |
| `duplicate.zip` | Two exact `t0.png` entries (created via a same-length placeholder name patched in both ZIP headers, since `java.util.zip` refuses duplicate names) **plus** a `T0.PNG` case-collision entry | T7 |
| `case-collision.zip` | `Textures/T0.png` + `Textures/t0.png` (names differ only by capitalization, **no exact duplicate**) + `m.model3.json` referencing the lowercase texture + `m.moc3`; isolated case-collision selection | T7 |
| `oversized-entry.zip` | `t0.png` of **129 MiB uncompressed** (128 MiB limit + 1 MiB), streamed from a reusable 8 KiB seeded block. The fixture *file* is <1 MiB because the repetitive payload DEFLATEs efficiently — the limit is exceeded on the decompressed stream during import, which is how the importer measures it | T8 |
| `many-entries.zip` | **2049 entries** total (manifest + moc + texture + 2046 fillers), exactly one above the 2048 limit | T8 |
| `large-valid.zip` | Valid package with a **64 MiB** `t0.png` (within the 128 MiB/512 MiB limits), streamed; fixture file <1 MiB compressed, decompresses to 64 MiB on import | T8, T9, T10, T11, T14 |
| `repeat-source.zip` | Byte-for-byte copy of the `valid.zip` in the same output directory (regenerated deterministically if `--only repeat-source.zip` is used without one) | T7 |

Fixture count deliberately does not equal the T1–T14 count: some cases
(T1 install/navigation, T13 permissions) need no fixture, `large-valid.zip`
serves five cases, and two §3 fixtures (`valid-nested.zip`, `empty.zip`)
have no dedicated T-case in the plan — see the table. That is a plan gap
to ratify, not something this tool invents mappings for.

Case-collision isolation (Phase 4H.31): `case-collision.zip` covers the
second selection of T7 step 1 in isolation. It contains no exact
duplicate; the production importer's case-folded entry registry rejects
it at the second texture entry. The regression suite proves this by
compiling the actual production `LumiAvatarPackageImporter` (read-only
source, pure JVM) together with `tests/CaseCollisionImportCheck.kt` and
asserting a `DUPLICATE_ENTRY` rejection with an empty packages
directory — importer logic is never copied into the tool. On-device T7
execution with both fixtures still remains. `duplicate.zip` is retained
unchanged as the exact-duplicate selection; it also contains a trailing
`T0.PNG` entry, but the importer stops at the exact duplicate first,
which is precisely why the isolated fixture exists.

## Manifest and verifying SHA-256

Each run writes two integrity files (neither lists a hash of itself):

- `fixtures-manifest.tsv` — tab-separated columns:
  `name`, `size_bytes`, `sha256`, `category`, `large` (`yes`/`no`),
  `description`. Header lines record the seed and fixed ZIP time; there
  are intentionally **no timestamps**, so identical selections produce
  identical manifests. The manifest describes the fixtures selected for
  that run.
- `SHA256SUMS.txt` — standard `sha256sum` format
  (`<hash>␣␣<name>` per fixture), in canonical fixture order.

Verify after copying fixtures anywhere:

```sh
cd <output-dir>
sha256sum -c SHA256SUMS.txt
```

## Built-in verification

After writing files and before writing manifests, the generator checks
each artefact's internal shape (not just existence): entry names/order,
non-empty entries and manifest content for `valid.zip`; central-directory
readability plus a failing full read for `corrupt.zip`; `ZipFile`
rejection plus a failing full stream read for `truncated.zip`; preserved
traversal names; exact and case-folded duplicates in `duplicate.zip`;
2049 entries in `many-entries.zip`; streamed uncompressed sizes for the
large group; and SHA-256 equality of `repeat-source.zip` with both the
sibling `valid.zip` and a freshly generated `valid.zip`. Any failure
exits `1` and no manifest is written.

Reproducibility check (run twice with identical options, compare):

```sh
run.sh --output /tmp/fixtures-a
run.sh --output /tmp/fixtures-b
diff /tmp/fixtures-a/SHA256SUMS.txt /tmp/fixtures-b/SHA256SUMS.txt   # expect no difference
diff /tmp/fixtures-a/fixtures-manifest.tsv /tmp/fixtures-b/fixtures-manifest.tsv
```

## Safety

- Output must not be the filesystem root, a path with fewer than two
  components, the home or working directory, or an ancestor of either.
- Every existing component of the output path (root through the final
  directory) must be a real directory — never a symbolic link (final,
  ancestor, or intermediate) and never a regular file. The component walk
  runs before creation and again afterwards; target files likewise must
  not be symbolic links, and links are never followed or replaced.
- Existing files are never overwritten unless `--force` is passed **and**
  the directory carries this generator's marker file
  (`.lumi-phase4h-fixtures-owner`, exact expected content) **and** the
  target name is a known generated name. A pre-existing empty directory
  is claimed by writing the marker. Foreign files are left untouched.
- The output directory is never deleted, recursively or otherwise. If
  generation fails mid-file, only that one partial file created by the
  current run is removed.
- This is an accident/planted-symlink guard for a single-user Termux
  tool, not protection against a concurrent attacker who can write to
  the output directory. Residual TOCTOU risk: Java NIO provides no
  atomic check-and-create (no `mkdirat`/`openat`-style guarantee on
  Android filesystems), so a path component swapped between a check and
  directory/file creation could still redirect writes. The pre- and
  post-creation component walks narrow that window; they do not
  eliminate it, and this tool does not claim race-proof safety.

## Regression tests

```sh
tools/phase4h-fixtures/tests/regression.sh
```

Covers the Phase 4H.28 hardening: symlink shapes that must be rejected
without writing through (final/ancestor/intermediate/existing-subdir/
outside-target links, regular file as a path component) with normal
absolute and nested paths as positive controls, plus CLI cases where
option-like tokens must not be consumed as values for `--output`/`--only`
(including `--option=value` forms and `--help`). It also generates
`case-collision.zip` and verifies the actual production importer rejects
it with `DUPLICATE_ENTRY` (Phase 4H.31; see above). It runs in a private
mktemp sandbox and needs no network, Gradle, or Android SDK.

## Limitations and determinism guarantees

- **Guaranteed reproducible** (same JDK, same timezone): fixture contents
  for a fixed selection — fixed seed, stable entry order, fixed ZIP
  timestamps, fixed compression level (6).
- **May vary by environment**: ZIP entries store DOS timestamps, which
  are derived from the fixed epoch value in the *local timezone* with
  2-second granularity, and DEFLATED bytes depend on the JDK's deflater
  implementation/version. Cross-machine or cross-JDK byte equality is
  therefore best-effort; verify with the manifest hashes rather than
  assuming. `java.util.Random` output is specification-stable.
- **`truncated.zip` boundary note**: the plan says "first half of
  `valid.zip` bytes". With an earlier entry layout that half landed
  exactly on an entry boundary, where `ZipInputStream` ends silently —
  the production importer would then have accepted a partial package
  (manifest intact, texture missing) instead of reporting corruption,
  contradicting T4. `valid.zip` was therefore laid out with its 16 KiB
  texture in the middle so the literal half-way cut falls deep inside
  that entry's data (cut at byte 10459 of 20919; entry data spans about
  176–16565), where streaming reads fail with `EOFException` — the same
  mechanism as the production truncated-archive unit test.
- **`corrupt.zip` construction note**: entry *contents* are identical to
  `valid.zip`, but they are written STORED and one payload byte is
  flipped, so the failure is deterministically a CRC mismatch rather
  than dependent on how an inflater reacts to a flipped DEFLATE byte.
- `invalid-structure.zip` is expected to succeed in the importer stage
  and fail in the resolver/validator stage (device result:
  `PACKAGE_INVALID`, package deleted) — it must not be "fixed" to fail
  earlier, or T5/T12 stop testing that path.
- `large-valid.zip` is within all importer limits (64 MiB texture), so
  T8 expects a clean success; if import of the decompressed 64 MiB is
  too fast on the POCO F5 to rotate/cancel mid-flight (T9–T11 timing),
  the plan itself says to record that limitation rather than inflating
  the fixture past the 128 MiB entry limit.
