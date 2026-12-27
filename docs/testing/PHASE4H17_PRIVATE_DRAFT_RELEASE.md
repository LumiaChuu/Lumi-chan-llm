# Phase 4H.17 — Private draft release APK delivery

Status: **implemented, statically validated, NOT runtime-tested. Token isolation hardened in Phase 4H.18; GitHub App setup still required.** No release has been created, no APK uploaded,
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
| Job `release` | `contents: read` (GITHUB_TOKEN is read-only). Needs `prepare`. Release writes use a separate GitHub App installation token (section 2.1). |
| Guard | Both jobs run only if `github.ref == refs/heads/main`, so a modified copy of the workflow on another branch cannot run. |
| Concurrency | Group `android-draft-release`, no cancel. One run at a time. |

`release` steps, in order: checkout the exact validated SHA (submodules, no persisted credentials), confirm `HEAD == SHA`,
refuse if the release or tag already exists, JDK 17, debug key check, Android SDK/NDK/CMake (same versions as
`android-build.yml`), unit tests, `assembleDebug`, native library extraction check, copy APK to
`lumi-chan-debug-<sha12>.apk` and write the `.sha256` sidecar (verified with `sha256sum -c`), create the draft,
upload both assets, download both back, compare, update the release notes, final status check.

The APK path is the one already used by `android-build.yml`: `app/build/outputs/apk/debug/app-debug.apk`.

### 2.1 Token architecture (hardened in Phase 4H.18)

**Before (PR head `5d3fe13`):** the `release` job had `permissions: contents: write`. That makes the job's `GITHUB_TOKEN` write-capable for
the whole job, and every action in it (checkout, setup-java, setup-android, setup-gradle) receives that token through `github.token`, whether or not
`GH_TOKEN` is set in a step. Hiding the `GH_TOKEN` environment variable did not change that.

**Now:** every job, and the workflow, has `contents: read` only. Writes use a separate token:

1. First step: check that both App secrets exist. If not, the run fails with a clear message before anything is built or created.
2. Checkout, JDK, SDK/NDK, Gradle, unit tests, build, native check and checksum all run with no write-capable token and no App secret in their environment.
3. Then one step, `actions/create-github-app-token` pinned to commit `f418cff399f7aef4c2f0ad47e25ca7a6abbdd6fc` (v3.4.0), creates an installation token limited to
   this repository (`owner` and `repositories` inputs) and `permission-contents: write` only. This is the only step that receives the private key.
4. Only four steps reference `steps.app_token.outputs.token`: create the draft, upload assets, download assets back, update the release notes.
5. No action step runs after the token step. Earlier actions' post-job cleanup cannot read another step's outputs. The token action revokes the token in its post step when the job ends.
6. The final status step uses no token.

The read-only `GITHUB_TOKEN` is still used by one early step (read-only listing of published releases and the tag check, for fail-fast). It cannot see draft releases, so the authoritative collision check runs again with the App token right before the draft is created.

The build and release remain in one job because the APK cannot move to another job without an Actions artifact, the quota-blocked resource.

### 2.2 GitHub App setup (manual, required before the first run)

Not done by this change. No credential exists yet and none is stored in the repository.

1. GitHub → Settings → Developer settings → GitHub Apps → New GitHub App (owned by the repository owner account). Name e.g. `lumi-release-bot`. No webhook. Homepage URL: any.
2. Repository permissions: **Contents: Read and write**. Everything else: no access (Metadata read is implicit). No account or organization permissions. No events.
3. "Where can this GitHub App be installed?": **Only on this account**.
4. Create the App, note its **Client ID** (shown on the App page), then "Generate a private key" and keep the downloaded `.pem` file private.
5. Install the App on the account with **Only select repositories → Lumi-chan-llm**.
6. Repository → Settings → Secrets and variables → Actions → New repository secret:
   - `LUMI_RELEASE_APP_CLIENT_ID` = the Client ID
   - `LUMI_RELEASE_APP_PRIVATE_KEY` = the full contents of the `.pem` file (including the BEGIN/END lines)
7. Delete the local `.pem` after storing it, or keep it in a password manager. Rotate it by generating a new key and deleting the old one in the App settings.

The workflow requests `permission-contents: write` and this repository only, so even if the App were granted more, the token would be limited to that.
`app-id` is deprecated in the pinned action version; this workflow uses `client-id`.

Cost and maintenance: one App, one long-lived private key stored as a secret, manual rotation. A fine-grained personal access token was considered as a fallback: it is simpler,
but it is tied to a person, is long-lived, has no per-run token, and is exposed to the same job without the App's short-lived scope, so it was not chosen.

### 2.3 Audit of the pinned token action (`actions/create-github-app-token` v3.4.0)

Read from the source at the pinned commit (GitHub-owned `actions` organization, commit is on its `main`, tag `v3.4.0`):

- Inputs used: `client-id`, `private-key`, `owner`, `repositories`, `permission-contents`. Without any `permission-*` input a token would inherit all App permissions; this workflow sets one.
- Behavior: signs an App JWT, looks up the repository installation, requests an installation token limited to the named repository and the given permissions, calls `core.setSecret` on the token, sets it as output, and in the post step calls `DELETE /installation/token` to revoke it (a revocation failure is only a warning).
- Network: only the GitHub API URL (`github.api_url`). No other hosts found in the bundle.
- A missing private key or client ID makes the action fail with a clear error before any API call.
- v3.5.0 (released 2026-12-18) adds OIDC support and was not chosen because it is days old.

Not verified: the committed `dist/` bundle was **not** rebuilt from source and compared (the package registry needed for `npm ci` was not reachable from this environment), so the bundle is trusted by commit pin, not by independent reproduction.
The bundle contains `child_process` via the bundled `@actions/exec` library; the action's own code does not call it.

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

Required: the person running it needs write access to the repository, and the GitHub App secrets from section 2.2 must exist. The workflow token itself stays read-only.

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
- Trigger audit: `workflow_dispatch` only.
- Permission audit (script over the parsed YAML): workflow, `prepare` and `release` are all `contents: read`; the only `write` in the file is `permission-contents: write`, an input to the App token action, not a GITHUB_TOKEN permission.
- Token exposure audit: `steps.app_token.outputs.token` is referenced by exactly 4 steps (create draft, upload, download, notes); `secrets.*` is referenced by exactly 2 steps (credential check, token creation); `github.token` by 1 step (read-only listing); no action step follows the token step; no `set -x`; nothing echoes a token.
- Missing-secret path: credential check logic tested for all four present/missing combinations (fails unless both are set); it runs before checkout and build.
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
- The GitHub App, its installation and both secrets do not exist yet; the first run will fail at the credential check until they are created.
- Token creation happens after the build, so a wrong key or missing installation is only detected after the build (no release is created in that case).
- That the App token works with `uploads.github.com` and the draft release endpoints, and that the Client ID works as the App identifier in the pinned action, are expected from the documentation but were not runtime-tested.
- Branch protection or environments (a required reviewer before the job runs) are not configured by this change.
- The committed debug keystore (`keystore/lumi-debug.keystore`, password `android`) is a **public debug signing key on purpose**, not a secret. Anyone can sign an APK with it, so the APK is a development build only and must never be treated as a trusted production release.
- Duplicated build steps may drift from `android-build.yml`; keep them in sync.
- Device installation and runtime behavior of the APK on the POCO F5 are not covered.
