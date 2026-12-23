# Phase 4H.8 — APK Delivery Recovery

Status: **DELIVERY BLOCKED** (needs owner decision). Build, tests and checksum are fine.
This document records only what was actually checked on 2026-12-23.

## 1. Evidence

CI run `51333974538`, commit `62bcbb13a2cb5ebcc9e451a04a202e7e955f65f0` (push to main):

| Stage | Result |
|---|---|
| Unit tests, native verification, extractNativeLibs check | SUCCESS (build-debug job SUCCESS) |
| APK size / SHA-256 recorded | `124385457` bytes / `bc76d28bec4a8a117092506f9b2c99653dabec5542842983ca367f828c901844` (matches the CI log; `app-debug.apk: OK`) |
| Upload debug APK | **FAILED** — `Failed to CreateArtifact: Artifact storage quota has been hit` |
| Verify debug APK delivery | FAILED (correct: no artifact exists) |

Five states are kept separate:

| State | Status |
|---|---|
| Build success | YES |
| Artifact upload success | **NO** |
| Artifact downloadable | **NO** (the run has 0 artifacts; runner is gone, the APK cannot be recovered) |
| APK integrity verified | Only the checksum recorded during the build. The file itself no longer exists. |
| Installable on Android | NOT RUN |

## 2. Root cause

- The repository holds 65 live Actions artifacts, about 4,771 MB, all named `lumi-chan-debug-apk`
  (old name, no commit SHA), created 2026-12-16 to 2026-12-21.
- They were uploaded with the default 90-day retention. They expire between
  2027-03-16 and 2027-03-21. **Waiting for GitHub's 6-12 hour recalculation will not free any space**, because
  nothing expires before then.
- The current APK is about 124 MB (earlier ones were about 74 MB), so each upload is larger.
- The workflow on main already limits uploads to push-to-main and manual runs, with
  `retention-days: 7` (commit `497de99`). That prevents new growth but does not release the old artifacts.
- Plan and quota size could not be read: the Actions billing/retention endpoints are blocked for this session.

Related finding: run `51318608137` (commit `16a6f52`, the PR #25 merge) was reported **green**
although it has **no artifact**. Its workflow had `continue-on-error: true` on the upload and
no verify job, so the upload failure was hidden. Commit `497de99` (verify job) fixes this for
later runs. A run is "deliverable" only if the verify job passes.

## 3. Options

| | A. Wait for recalculation | B. Actions artifact after quota is free | C. Private GitHub Release asset | D. Other |
|---|---|---|---|---|
| Cost | Free | Free within quota; needs space | Release assets do not use the Actions artifact quota (to confirm in the owner's plan) | Depends |
| Works now | **No** — nothing expires before March 2027 | Only after space is freed | Yes, but **needs owner approval** to create a release | None found already available and verifiable |
| Access | — | Repo members with read access | Repo members with read access (repo is private) | — |
| Risk | Blocked for about 3 months | Deleting old artifacts is destructive (needs approval) | A release/tag is a publication step; wrong visibility would expose a debug APK | Third-party hosting is not approved |
| Maintenance | — | Low (7-day retention) | Needs a manual or scripted step plus cleanup policy | — |

Nothing was deleted, no release was created, no retention or billing setting was changed.

## 4. What was implemented (branch `ci/phase4h8-apk-delivery-verify`, no merge)

Only `.github/workflows/android-build.yml`:

1. Verify job now **downloads the artifact back** and checks size, SHA-256 and the `.sha256` file against
   the build job's values. "Uploaded" is no longer reported as "delivered".
2. `cancel-in-progress` applies only to pull requests. A newer push to main can no longer cancel
   an earlier main run before it reports its delivery status.
3. Unchanged: permissions stay `contents: read`; no release, no external upload; PRs skip upload and report
   SKIPPED; artifact name contains the commit SHA; upload failure stays visible; retention stays 7 days;
   all tests and checks stay.

Not validated at runtime: the new download/verify steps could not run because no upload can succeed
until storage is available. Only static validation was done (`actionlint`, YAML parse, `git diff --check`).
The first real run after quota is freed is the test.

## 5. Owner decisions needed (nothing is done without them)

1. **Free quota** — choose one:
   a. Delete some or all of the 65 old artifacts (you decide which; they are all debug builds from 2026-12-16 to 2026-12-21).
   b. Change the repository retention / billing setting yourself.
2. **Or** approve a one-time **private** GitHub Release (draft) for the 124385457-byte build. This needs a rebuild,
   because the original APK no longer exists. Say so explicitly if you want it.
3. After either, re-run the workflow with `workflow_dispatch` on `main`.

## 6. How to download and verify once an artifact exists

```
gh run download <run-id> -n lumi-chan-debug-apk-<commit-sha> -D apk
cd apk && sha256sum -c app-debug.apk.sha256
sha256sum app-debug.apk   # compare with the SHA-256 in the run summary
```

Installation on the POCO F5 follows `PHASE4H_ANDROID_DEVICE_TEST_PLAN.md`. Do not start Phase 5 (Live2D)
before that device test has been run.
