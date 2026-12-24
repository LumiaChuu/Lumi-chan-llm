# Phase 4H.17 — Private draft release APK delivery

Status: **implemented, statically validated, NOT runtime-tested.** No release has been created, no APK uploaded,
no workflow run triggered. Nothing in this document says the release upload/download path works until a manual run
proves it.

## 1. Why

Actions artifact upload keeps failing with `Artifact storage quota has been hit` (runs `51333974538`, `51456533121`,
`51581198078`), even after 62 old artifacts were deleted. See `PHASE4H_APK_DELIVERY_RECOVERY.md`.
This workflow delivers the debug APK as an unpublished GitHub **draft release** instead.
`android-build.yml` is unchanged and keeps its own artifact delivery.

## 2. Architecture (`.github/workflows/android-draft-release.yml`)

| Item | Value |
|---|---|
| Trigger | `workflow_dispatch` only (no push, pull_request, schedule, tag) |
| Input | `commit_sha`: full 40-char SHA, empty = current `main` HEAD |
| Workflow permissions | `contents: read` |
| Job `prepare` | `contents: read`. Checks out `main`, validates the SHA format, existence and that it is an ancestor of `main` HEAD. Outputs `sha`, `short_sha`, `tag`. |
| Job `release` | The only job with `contents: write`. Needs `prepare`. |
| Guard | Both jobs run only if `github.ref == refs/heads/main`, so a modified copy of the workflow on another branch cannot run. |
| Concurrency | Group `android-draft-release`, no cancel. One run at a time. |

`release` steps, in order: checkout the exact validated SHA (submodules, no persisted credentials), confirm `HEAD == SHA`,
refuse if the release or tag already exists, JDK 17, debug key check, Android SDK/NDK/CMake (same versions as
`android-build.yml`), unit tests, `assembleDebug`, native library extraction check, copy APK to
`lumi-chan-debug-<sha12>.apk` and write the `.sha256` sidecar (verified with `sha256sum -c`), create the draft,
upload both assets, download both back, compare, update the release notes, final status check.

The APK path is the one already used by `android-build.yml`: `app/build/outputs/apk/debug/app-debug.apk`.

### Why build and release are one job

The APK cannot be passed between jobs without an Actions artifact, and artifact storage is the blocked resource.
So the single job that needs the token also builds. Mitigations: checkout does not persist credentials; `GH_TOKEN` is
set only on the steps that call the GitHub API (5 steps); no `set -x`; user input only reaches scripts through
environment variables after a strict regex check; no new third-party action. The actions used (`checkout@v5`,
`setup-java@v5`, `setup-android@v4`, `setup-gradle@v4`) are the same ones as in `android-build.yml`; they are tag-pinned, not SHA-pinned,
and they do receive the job's default token. If you prefer two jobs, that needs a handoff through Actions artifacts
once quota allows (decision for the owner).

## 3. Release identity and behavior

- Tag name: `lumi-debug-apk-<first 12 hex of commit SHA>` (not a version tag). Release name: `Lumi debug APK <sha12> (draft)`.
- Created with `draft: true`, `prerelease: true`, `target_commitish` = the full validated SHA.
- Before building and again before creating, the workflow lists all releases (including drafts) and checks the git tag.
  If either exists the run fails. It never edits or replaces an existing release or asset.
- Notes contain commit, APK name, size, SHA-256, "DEBUG build, not production-signed", the public debug key note and
  verification status. Download verification starts as PENDING and is changed to SUCCESS only after the download check.
- The workflow never publishes and never deletes. An incomplete draft is left as is and its URL is printed in the run summary.

## 4. Assets and checksum

- `lumi-chan-debug-<sha12>.apk`
- `lumi-chan-debug-<sha12>.apk.sha256` (content: `<sha256>  lumi-chan-debug-<sha12>.apk`)

Verification chain: APK non-empty, size and SHA-256 recorded, `sha256sum -c` before upload, upload response must
say `state: uploaded` with the exact size, then both assets are downloaded through the authenticated API
(`Accept: application/octet-stream`), and size, SHA-256 and the sidecar are compared with the build values.

Required statuses (any missing, unknown or non-SUCCESS value fails the run): `BUILD_SUCCESS`, `CHECKSUM_SUCCESS`,
`DRAFT_RELEASE_CREATED`, `ASSET_UPLOAD_SUCCESS`, `ASSET_DOWNLOAD_SUCCESS`, `DOWNLOAD_CHECKSUM_SUCCESS`.

## 5. How to run (after the PR is merged, owner decision)

A new workflow file can only be dispatched from `main`, so it cannot be tested before merge.

1. GitHub → Actions → "Android draft release" → Run workflow → branch `main`, leave `commit_sha` empty (or give a full SHA on main).
2. Wait for the run; check the summary shows all six statuses SUCCESS.
3. Open Releases (visible to people with write access) and find the draft `Lumi debug APK <sha12> (draft)`.

Required repository permission: the person running it needs write access; the workflow token needs `contents: write`
(set on the job, not the repository). If the repository's default workflow permission is set to read-only, job-level `permissions` still applies.

## 6. Download and verify on Android

Private repository access is required; nothing is public.

1. In the phone browser, sign in to github.com with the owner account, open the repository's Releases page, open the draft, and download both assets.
2. Compare the SHA-256 shown in the release notes (and in the run summary) with the downloaded APK, using a checksum app, or on a computer: `sha256sum -c lumi-chan-debug-<sha12>.apk.sha256`.
3. Installing needs "install unknown apps" for the browser/file manager. This is a debug APK signed with the public debug key committed in the repo, not a production release.

Command line alternative: `gh release download` may not find drafts by tag, so use the asset API with the release and asset IDs.

## 7. Failure behavior

| Failure | Result |
|---|---|
| Invalid, missing or off-main SHA | `prepare` fails, nothing built |
| Release or tag already exists | fails before building, nothing changed |
| Tests, build or native check fail | no release created |
| Checksum fails | no upload |
| Release creation fails | stop |
| Upload response not `uploaded` or size differs | fail, draft left for a human |
| Download or checksum mismatch | fail, notes stay PENDING, draft left for a human |

## 8. Verification actually done (static only)

- `actionlint` (with shellcheck) on the new file: clean.
- Trigger audit: `workflow_dispatch` only. Permissions: workflow `contents: read`, `prepare` read, only `release` has write; no `actions`, `packages` or other scopes.
- Shell logic exercised locally against a scratch git repo: SHA resolution (empty, older main commit, side-branch commit, malformed, too short, nonexistent), release lookup filter, status validator (all pass, partial, missing file, bad value), notes update, sidecar tamper detection.
- `git diff --check` clean; `android-build.yml` and application code untouched.
- Not run: any GitHub API call of this workflow.

## 9. Unverified assumptions and limits

- **Release assets and quota:** the GitHub pages read say release files must be under 2 GiB each, with no limit on total release size or bandwidth. None of the pages
  read states whether release assets count toward Actions/Packages storage. This is **not confirmed**; do not assume it is excluded.
- Draft visibility: the REST docs say only users with push access receive draft releases in listings. This workflow assumes the same for the web UI.
- Whether creating a draft with `tag_name` creates the git tag immediately is not stated in the pages read. The release identity check covers both the release and the tag.
- The upload (`uploads.github.com`) and download (`Accept: application/octet-stream`) calls follow common usage but were not runtime-tested here.
- The build is not guaranteed bit-for-bit reproducible, so a new run may yield a different SHA-256 than earlier builds. Compare against the same run's output.
- Branch protection or environments (a required reviewer before the job runs) are not configured by this change.
- Duplicated build steps may drift from `android-build.yml`; keep them in sync.
- Device installation and runtime behavior of the APK on the POCO F5 are not covered.
