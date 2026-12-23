# Phase 4H.8 — APK Delivery Recovery

Status: **DELIVERY BLOCKED** (needs owner decision). Build, tests and checksum are fine.
Phase 4H.9 audit results are in section 7.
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
2. Concurrency: pull requests still supersede each other per ref. Push and manual runs use a group per
   commit SHA and `cancel-in-progress` is off for them, so a newer push to main neither cancels a running
   main run nor replaces a pending one (GitHub drops older *pending* runs in a shared group even without
   cancel; this was found in the 4H.9 audit, see section 7). Two manual runs on the same SHA are queued and the
   second fails on the duplicate artifact name, which is reported, not hidden.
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

## 7. Phase 4H.9 audit (PR #27)

### 7.1 PR and CI (actual results)

- PR #27: open, draft, base `main` (`62bcbb13`, unchanged), 0 reviews, mergeable (state `unstable` while CI ran).
- CI run `51339792466` on head `61b1b9d` (event `pull_request`): **success**. Unit tests, debug APK build, native library
  check and checksum generation ran and passed.
- Upload debug APK: **SKIPPED** (expected for pull requests). Download and SHA-256 verification steps: **SKIPPED**.
  **The artifact verification has therefore NOT been run.** A green PR run does not prove it works.
  It can only run on a push to main or a manual run, and both need free artifact storage first.

### 7.2 Workflow security audit

| Item | Finding |
|---|---|
| Permissions | Top level `contents: read`, no job overrides. Download of an artifact from the same run needs nothing more. Not widened. |
| `GITHUB_TOKEN` | Not referenced explicitly. No secrets used. |
| Fork PRs | Fork runs get a read-only token and no secrets, and PR runs never upload. The repository is private. |
| Artifact name and path | Name is `lumi-chan-debug-apk-<GITHUB_SHA>` (no user-controlled input); download path is the fixed `delivered-apk`. |
| Empty or invalid checksum | Empty expected size or SHA never equals the real values, so the verify step fails (fail-closed). |
| Job dependency | Verify job needs build job and runs with `always()`. Download/verify run only when upload succeeded. |
| Verify when upload is skipped | PR: only the "not required" step runs. Push or dispatch: the job fails unless delivery status is `success`. |
| **Bug found (low)** | The verify job decided "not required" from build job outputs. If the build job died before publishing outputs on a push to main, they were empty and the verify job printed "not required" and passed. The workflow was still red because the build job failed. Fixed: the decision is now keyed on `github.event_name`, and an unknown status fails. |
| **Bug found (medium, in this PR)** | Group `android-build-<ref>` with `cancel-in-progress: false` still replaces older pending runs. Fixed with a per-SHA group for non-PR events (section 4). |

Fixes are in the second commit on the same branch (no force-push). They were checked with `actionlint`, YAML parse and
`git diff --check` only; they have not run on a push or dispatch.

### 7.3 Artifact inventory (read-only)

Source: GitHub REST `actions/artifacts`, listed 2026-12-23. 65 artifacts, none expired, all named `lumi-chan-debug-apk`.
Total 5,003,595,354 bytes (4,771.8 MiB), average 73.4 MiB, range 51,107,832 to 80,293,938 bytes.
Created 2026-12-16 (20), 12-17 (8), 12-18 (8), 12-19 (9), 12-20 (19), 12-21 (1). The API gives the workflow run id and
head SHA, which are listed; they were not otherwise verified. The API does not give per-artifact download counts or who
downloaded them. The plan's storage limit is unknown to me (billing endpoints are blocked).

### 7.4 Cleanup recommendation (NOT executed)

Recommended by you: keep the 3 newest, delete the other 62.
- Keep: the 3 newest (rows 1-3 below), 224.3 MiB.
- Delete candidates: 62 artifacts, 4,547.5 MiB (about 95% of the total).
- Caveats: none of the 3 newest is the current `main` (`62bcbb13`): they are builds of `06c9750` (PR #24 branch),
  `4413f4f` (older main) and `95699f0` (avatar validation branch). They are fixed older debug builds. If you need an APK of
  current `main`, it has to be rebuilt after space is freed. Whether the remaining 224.3 MiB plus new 7-day APKs (about 124 MB
  each) fit depends on the plan limit, which I could not read.
- Nothing has been deleted. Deleting is permanent. Tell me which IDs, or approve "delete rows 4-65", and I will delete only those.

| # | Artifact ID | MiB | Created (UTC) | Expires (UTC) | Branch | Head SHA | Run ID | Proposal |
|---|---|---|---|---|---|---|---|---|
| 1 | 17430835165 | 74.8 | 2026-12-21T10:47 | 2027-03-21 | feat/avatar-package-import | 06c97507 | 50780328267 | KEEP |
| 2 | 17389677315 | 74.8 | 2026-12-20T21:48 | 2027-03-20 | main | 4413f4f2 | 50682693976 | KEEP |
| 3 | 17386447594 | 74.8 | 2026-12-20T20:41 | 2027-03-20 | feat/avatar-model-package-validation | 95699f02 | 50675708938 | KEEP |
| 4 | 17383141409 | 74.8 | 2026-12-20T19:14 | 2027-03-20 | feat/avatar-model-package-validation | f801e400 | 50665758123 | delete? |
| 5 | 17380283949 | 74.8 | 2026-12-20T18:28 | 2027-03-20 | main | 3787ad9a | 50660964025 | delete? |
| 6 | 17378532178 | 74.8 | 2026-12-20T17:28 | 2027-03-20 | feat/avatar-runtime-policy | 2556004f | 50654403721 | delete? |
| 7 | 17378520066 | 74.8 | 2026-12-20T17:20 | 2027-03-20 | main | 6bc70e6c | 50654024424 | delete? |
| 8 | 17377017794 | 74.8 | 2026-12-20T16:59 | 2027-03-20 | feat/avatar-viewmodel-bridge | bf4d2a0a | 50651090752 | delete? |
| 9 | 17376334214 | 74.8 | 2026-12-20T16:47 | 2027-03-20 | main | 2a9daf3b | 50650544800 | delete? |
| 10 | 17374841747 | 74.8 | 2026-12-20T16:03 | 2027-03-20 | feat/avatar-semantic-bridge | 8483aa72 | 50645806468 | delete? |
| 11 | 17370740261 | 74.8 | 2026-12-20T14:21 | 2027-03-20 | main | 5402891e | 50634867755 | delete? |
| 12 | 17368493772 | 74.8 | 2026-12-20T13:55 | 2027-03-20 | main | 1be32728 | 50631597480 | delete? |
| 13 | 17367935104 | 74.8 | 2026-12-20T13:11 | 2027-03-20 | audit/stability-hardening-phase1 | fb477ba6 | 50627603019 | delete? |
| 14 | 17366462967 | 74.8 | 2026-12-20T12:51 | 2027-03-20 | audit/stability-hardening-phase1 | fb477ba6 | 50626077866 | delete? |
| 15 | 17364966279 | 74.7 | 2026-12-20T12:09 | 2027-03-20 | main | 460d7975 | 50621507018 | delete? |
| 16 | 17355028795 | 74.7 | 2026-12-20T08:07 | 2027-03-20 | audit/stability-cleanup-2026-12-20 | 3e96e644 | 50598316607 | delete? |
| 17 | 17353518683 | 74.7 | 2026-12-20T07:25 | 2027-03-20 | main | e4be1e2b | 50593945279 | delete? |
| 18 | 17339424228 | 74.7 | 2026-12-20T01:02 | 2027-03-20 | perf/parallel-startup-initialization | d6e8adfe | 50561257765 | delete? |
| 19 | 17337484738 | 74.7 | 2026-12-20T00:17 | 2027-03-20 | main | 631dcf99 | 50556797558 | delete? |
| 20 | 17338380692 | 74.7 | 2026-12-20T00:17 | 2027-03-20 | perf/request-latency-profiling | c6fc873a | 50556886711 | delete? |
| 21 | 17337650939 | 74.7 | 2026-12-19T23:55 | 2027-03-19 | fix/history-restore-failsafe | d9aa4bc9 | 50554817654 | delete? |
| 22 | 17335928516 | 74.7 | 2026-12-19T23:37 | 2027-03-19 | main | f6676623 | 50552279131 | delete? |
| 23 | 17335535502 | 74.7 | 2026-12-19T23:03 | 2027-03-19 | perf/request-latency-profiling | 677ee98f | 50549448286 | delete? |
| 24 | 17334200234 | 74.7 | 2026-12-19T22:25 | 2027-03-19 | fix/history-restore-failsafe | bc074eea | 50544975531 | delete? |
| 25 | 17321372259 | 74.7 | 2026-12-19T17:27 | 2027-03-19 | arena/a676a4c1-lumi-chan-llm | 791832ad | 50515849172 | delete? |
| 26 | 17317404233 | 74.7 | 2026-12-19T16:09 | 2027-03-19 | fix/v0.8.1-ci-inference-audit | 6a17334c | 50507056027 | delete? |
| 27 | 17302414778 | 74.7 | 2026-12-19T09:29 | 2027-03-19 | main | 0e643837 | 50468741386 | delete? |
| 28 | 17298608904 | 74.6 | 2026-12-19T07:37 | 2027-03-19 | main | 0470f1fb | 50458751114 | delete? |
| 29 | 17296051879 | 74.5 | 2026-12-19T06:24 | 2027-03-19 | main | 8de323d8 | 50451731571 | delete? |
| 30 | 17259321091 | 73.9 | 2026-12-18T19:09 | 2027-03-18 | main | 129af393 | 50364814948 | delete? |
| 31 | 17249472655 | 73.9 | 2026-12-18T17:24 | 2027-03-18 | main | cd1800f4 | 50344485590 | delete? |
| 32 | 17245939297 | 73.9 | 2026-12-18T16:50 | 2027-03-18 | main | 89167ade | 50337858795 | delete? |
| 33 | 17247315297 | 73.9 | 2026-12-18T16:44 | 2027-03-18 | feat/lumi-hybrid-relationship-core | c741987d | 50336736355 | delete? |
| 34 | 17245330568 | 73.9 | 2026-12-18T16:19 | 2027-03-18 | feat/lumi-cloud-api-providers | a4e504cb | 50333107166 | delete? |
| 35 | 17224996745 | 73.9 | 2026-12-18T12:13 | 2027-03-18 | feat/lumi-cloud-api-providers | 97925185 | 50289913309 | delete? |
| 36 | 17223804942 | 73.9 | 2026-12-18T12:01 | 2027-03-18 | feat/lumi-hybrid-relationship-core | 9bdd992d | 50287599568 | delete? |
| 37 | 17208090299 | 73.9 | 2026-12-18T08:05 | 2027-03-18 | feat/lumi-companion-memory-v1 | 3e7c2efa | 50250302163 | delete? |
| 38 | 17175483263 | 73.9 | 2026-12-17T23:36 | 2027-03-17 | feat/lumi-companion-memory-v1 | d3596616 | 50181645563 | delete? |
| 39 | 17172054769 | 73.9 | 2026-12-17T22:58 | 2027-03-17 | feat/lumi-companion-memory-v1 | 42fac555 | 50173794245 | delete? |
| 40 | 17168204354 | 73.9 | 2026-12-17T22:05 | 2027-03-17 | feat/lumi-companion-memory-v1 | ed18d5d9 | 50166128787 | delete? |
| 41 | 17163095878 | 73.8 | 2026-12-17T20:46 | 2027-03-17 | main | 290edbee | 50151495056 | delete? |
| 42 | 17161259528 | 73.8 | 2026-12-17T20:33 | 2027-03-17 | feat/diagnostics-export | 915654b8 | 50149704008 | delete? |
| 43 | 17159488645 | 73.8 | 2026-12-17T20:18 | 2027-03-17 | main | b7720a1e | 50146629935 | delete? |
| 44 | 17157058195 | 73.8 | 2026-12-17T19:46 | 2027-03-17 | feat/overhaul-chat-state | 2926dff4 | 50139343335 | delete? |
| 45 | 17087364694 | 76.6 | 2026-12-17T06:33 | 2027-03-17 | fix/qwen35-thinking-and-stream-state | 06aa49f3 | 49991503922 | delete? |
| 46 | 17041349771 | 76.6 | 2026-12-16T19:51 | 2027-03-16 | fix/qwen35-thinking-and-stream-state | 703755a9 | 49887593086 | delete? |
| 47 | 17038295399 | 76.6 | 2026-12-16T18:59 | 2027-03-16 | fix/qwen35-thinking-and-stream-state | a3054f4f | 49876710613 | delete? |
| 48 | 17034051130 | 76.6 | 2026-12-16T18:22 | 2027-03-16 | fix/qwen35-thinking-and-stream-state | 73a9a520 | 49868905267 | delete? |
| 49 | 17030996033 | 76.5 | 2026-12-16T17:53 | 2027-03-16 | fix/qwen35-thinking-and-stream-state | 7a96c195 | 49862863263 | delete? |
| 50 | 17028272016 | 76.5 | 2026-12-16T17:31 | 2027-03-16 | fix/qwen35-thinking-and-stream-state | 24512ff5 | 49858212663 | delete? |
| 51 | 17003697261 | 76.5 | 2026-12-16T13:10 | 2027-03-16 | fix/qwen35-thinking-and-stream-state | 66466f6c | 49802693879 | delete? |
| 52 | 16999057222 | 76.5 | 2026-12-16T12:43 | 2027-03-16 | fix/qwen35-thinking-and-stream-state | f11e5613 | 49797639321 | delete? |
| 53 | 16996912335 | 73.8 | 2026-12-16T12:18 | 2027-03-16 | fix/qwen35-thinking-and-stream-state | afcf2820 | 49793133580 | delete? |
| 54 | 16995804744 | 73.8 | 2026-12-16T12:00 | 2027-03-16 | fix/qwen35-thinking-and-stream-state | 5a633160 | 49789412409 | delete? |
| 55 | 16991204585 | 73.8 | 2026-12-16T11:23 | 2027-03-16 | fix/qwen35-thinking-and-stream-state | fbb9c362 | 49783613933 | delete? |
| 56 | 16986610444 | 48.7 | 2026-12-16T10:10 | 2027-03-16 | experiment/static-cpu-backend | 8bdaf1bf | 49770495727 | delete? |
| 57 | 16975443033 | 68.2 | 2026-12-16T08:05 | 2027-03-16 | fix/native-log-jni-crash | c863625c | 49748106128 | delete? |
| 58 | 16974199352 | 68.2 | 2026-12-16T07:43 | 2027-03-16 | feat/local-debug-diagnostics | d530a742 | 49744991167 | delete? |
| 59 | 16973307202 | 68.2 | 2026-12-16T07:21 | 2027-03-16 | feat/local-debug-diagnostics | 0d532ab8 | 49741673781 | delete? |
| 60 | 16971072900 | 68.2 | 2026-12-16T06:53 | 2027-03-16 | feat/local-debug-diagnostics | 475c8d71 | 49737522621 | delete? |
| 61 | 16968755208 | 68.2 | 2026-12-16T05:59 | 2027-03-16 | main | 2be2d949 | 49729671185 | delete? |
| 62 | 16968126215 | 68.2 | 2026-12-16T05:57 | 2027-03-16 | fix/runtime-model-unload | 2d02ec67 | 49729450507 | delete? |
| 63 | 16956746626 | 68.2 | 2026-12-16T02:41 | 2027-03-16 | main | c8c3b0eb | 49701535687 | delete? |
| 64 | 16956650885 | 68.2 | 2026-12-16T02:39 | 2027-03-16 | main | 50a15e2f | 49701433272 | delete? |
| 65 | 16955502133 | 68.2 | 2026-12-16T02:32 | 2027-03-16 | main | 2ad56636 | 49700930922 | delete? |

### 7.5 Still needs your approval

1. Which artifacts to delete (or the retention/billing change you prefer).
2. Whether to merge PR #27 (not merged; still draft).
3. Any GitHub Release (none created).

Device installation: NOT RUN.


## 8. Phase 4H.10 cleanup dry-run (re-verified 2026-12-24, NOTHING DELETED)

Earlier sections are kept unchanged. This section replaces nothing; it records a fresh check against GitHub.

| Item | Result |
|---|---|
| PR #27 | open, draft, mergeable `clean`, head `99ec4ae6d21fd2ce4e6ea96842a6e55ad3d2febf`, base `62bcbb13a2cb5ebcc9e451a04a202e7e955f65f0` (main unchanged) |
| Latest CI on that head | run `51343473900`: success (upload and download/verify steps SKIPPED, as expected for a PR) |
| Active artifacts | 65 (0 expired); listing identical to section 7.3; the 65 IDs in this document equal the 65 IDs returned by the API |
| Kept | `17430835165`, `17389677315`, `17386447594` (3 newest, 235,235,827 bytes = 224.3 MiB) |
| Delete candidates | 62 (4,768,359,527 bytes = 4,547.5 MiB = 4.768 GB) |
| Per-candidate check | Each of the 62 was fetched individually: ID, name, size, created, expires, run ID and head SHA all match the listing; none expired; no duplicates; none of the 3 kept IDs is in the list; all are named `lumi-chan-debug-apk` |
| Commit existence | 23 candidates' head SHAs are in the local clone; the other 38 distinct SHAs are not fetched locally but all 38 exist on GitHub (checked by API). The SHA is metadata only; deletion does not depend on it |
| Mismatches with the documentation | none |

### 8.1 Quota (uncertain)

- The limit of the plan could not be read (billing endpoints blocked). Not known.
- Arithmetic only: after deleting the 62, usage would be 235,235,827 bytes. One new APK of 124,385,457 bytes gives 359,621,284 bytes;
  two give 484,006,741 bytes. Whether that fits is **unknown**.
- Observation, not a fact: the quota was reported as hit at about 5.0 GB listed (5,003,595,354 bytes), so the limit may be near that,
  but GitHub says usage is recalculated only every 6-12 hours, so the listed size and the billed size can differ.
- After deletion, GitHub may need 6-12 hours before uploads work again.

### 8.2 Planned operation (NOT executed, needs explicit approval)

Only `DELETE /repos/LumiaChuu/Lumi-chan-llm/actions/artifacts/{id}` for the 62 IDs below, one by one, re-checking before each call that the ID is still
in this list, is active, and is not one of the 3 kept IDs. No other endpoint, no release, tag, retention or billing change.

```
17383141409
17380283949
17378532178
17378520066
17377017794
17376334214
17374841747
17370740261
17368493772
17367935104
17366462967
17364966279
17355028795
17353518683
17339424228
17337484738
17338380692
17337650939
17335928516
17335535502
17334200234
17321372259
17317404233
17302414778
17298608904
17296051879
17259321091
17249472655
17245939297
17247315297
17245330568
17224996745
17223804942
17208090299
17175483263
17172054769
17168204354
17163095878
17161259528
17159488645
17157058195
17087364694
17041349771
17038295399
17034051130
17030996033
17028272016
17003697261
16999057222
16996912335
16995804744
16991204585
16986610444
16975443033
16974199352
16973307202
16971072900
16968755208
16968126215
16956746626
16956650885
16955502133
```

Reply with explicit approval (for example "approve delete of the 62 IDs in section 8.2") before anything is deleted.


## 9. Phase 4H.12 cleanup execution (approved by the owner)

Earlier sections are unchanged. The owner approved deleting exactly the 62 IDs in section 8.2.

- Executed: 2026-12-23T22:10:30Z to 2026-12-23T22:12:14Z (UTC), one `DELETE /repos/LumiaChuu/Lumi-chan-llm/actions/artifacts/{id}` per ID.
- Before each DELETE the artifact was fetched and its metadata compared with the dry-run listing; no mismatch, nothing stopped.
- Result: 62 of 62 returned HTTP 204. No retry was needed. No failures.
- Bytes deleted: 4,768,359,527 (4,547.5 MiB).
- Kept and re-verified active after deletion: `17430835165`, `17389677315`, `17386447594` (235,235,827 bytes, 224.3 MiB).
- Post-delete listing (paginated API): 3 artifacts remain, exactly the kept IDs, metadata unchanged; none of the 62 targets is listed;
  spot-check GET of three deleted IDs returned 404.
- No release, retention, billing, visibility or `main` change; PR #27 not merged.

**Not established:** whether storage quota is available again. GitHub recalculates usage only every 6-12 hours, and the plan limit is unknown.
APK delivery has **not** been run or verified; the artifact upload/download verification is still untested.

| # | Artifact ID | HTTP | Time (UTC) |
|---|---|---|---|
| 1 | 17383141409 | 204 | 2026-12-23T22:10:30Z |
| 2 | 17380283949 | 204 | 2026-12-23T22:10:32Z |
| 3 | 17378532178 | 204 | 2026-12-23T22:10:34Z |
| 4 | 17378520066 | 204 | 2026-12-23T22:10:36Z |
| 5 | 17377017794 | 204 | 2026-12-23T22:10:37Z |
| 6 | 17376334214 | 204 | 2026-12-23T22:10:39Z |
| 7 | 17374841747 | 204 | 2026-12-23T22:10:41Z |
| 8 | 17370740261 | 204 | 2026-12-23T22:10:42Z |
| 9 | 17368493772 | 204 | 2026-12-23T22:10:44Z |
| 10 | 17367935104 | 204 | 2026-12-23T22:10:46Z |
| 11 | 17366462967 | 204 | 2026-12-23T22:10:47Z |
| 12 | 17364966279 | 204 | 2026-12-23T22:10:49Z |
| 13 | 17355028795 | 204 | 2026-12-23T22:10:51Z |
| 14 | 17353518683 | 204 | 2026-12-23T22:10:52Z |
| 15 | 17339424228 | 204 | 2026-12-23T22:10:54Z |
| 16 | 17337484738 | 204 | 2026-12-23T22:10:56Z |
| 17 | 17338380692 | 204 | 2026-12-23T22:10:57Z |
| 18 | 17337650939 | 204 | 2026-12-23T22:10:59Z |
| 19 | 17335928516 | 204 | 2026-12-23T22:11:01Z |
| 20 | 17335535502 | 204 | 2026-12-23T22:11:03Z |
| 21 | 17334200234 | 204 | 2026-12-23T22:11:04Z |
| 22 | 17321372259 | 204 | 2026-12-23T22:11:06Z |
| 23 | 17317404233 | 204 | 2026-12-23T22:11:08Z |
| 24 | 17302414778 | 204 | 2026-12-23T22:11:09Z |
| 25 | 17298608904 | 204 | 2026-12-23T22:11:11Z |
| 26 | 17296051879 | 204 | 2026-12-23T22:11:13Z |
| 27 | 17259321091 | 204 | 2026-12-23T22:11:14Z |
| 28 | 17249472655 | 204 | 2026-12-23T22:11:16Z |
| 29 | 17245939297 | 204 | 2026-12-23T22:11:18Z |
| 30 | 17247315297 | 204 | 2026-12-23T22:11:20Z |
| 31 | 17245330568 | 204 | 2026-12-23T22:11:21Z |
| 32 | 17224996745 | 204 | 2026-12-23T22:11:23Z |
| 33 | 17223804942 | 204 | 2026-12-23T22:11:25Z |
| 34 | 17208090299 | 204 | 2026-12-23T22:11:26Z |
| 35 | 17175483263 | 204 | 2026-12-23T22:11:28Z |
| 36 | 17172054769 | 204 | 2026-12-23T22:11:30Z |
| 37 | 17168204354 | 204 | 2026-12-23T22:11:31Z |
| 38 | 17163095878 | 204 | 2026-12-23T22:11:33Z |
| 39 | 17161259528 | 204 | 2026-12-23T22:11:35Z |
| 40 | 17159488645 | 204 | 2026-12-23T22:11:37Z |
| 41 | 17157058195 | 204 | 2026-12-23T22:11:38Z |
| 42 | 17087364694 | 204 | 2026-12-23T22:11:40Z |
| 43 | 17041349771 | 204 | 2026-12-23T22:11:42Z |
| 44 | 17038295399 | 204 | 2026-12-23T22:11:44Z |
| 45 | 17034051130 | 204 | 2026-12-23T22:11:45Z |
| 46 | 17030996033 | 204 | 2026-12-23T22:11:47Z |
| 47 | 17028272016 | 204 | 2026-12-23T22:11:49Z |
| 48 | 17003697261 | 204 | 2026-12-23T22:11:50Z |
| 49 | 16999057222 | 204 | 2026-12-23T22:11:52Z |
| 50 | 16996912335 | 204 | 2026-12-23T22:11:54Z |
| 51 | 16995804744 | 204 | 2026-12-23T22:11:55Z |
| 52 | 16991204585 | 204 | 2026-12-23T22:11:57Z |
| 53 | 16986610444 | 204 | 2026-12-23T22:11:59Z |
| 54 | 16975443033 | 204 | 2026-12-23T22:12:00Z |
| 55 | 16974199352 | 204 | 2026-12-23T22:12:02Z |
| 56 | 16973307202 | 204 | 2026-12-23T22:12:04Z |
| 57 | 16971072900 | 204 | 2026-12-23T22:12:05Z |
| 58 | 16968755208 | 204 | 2026-12-23T22:12:07Z |
| 59 | 16968126215 | 204 | 2026-12-23T22:12:09Z |
| 60 | 16956746626 | 204 | 2026-12-23T22:12:11Z |
| 61 | 16956650885 | 204 | 2026-12-23T22:12:12Z |
| 62 | 16955502133 | 204 | 2026-12-23T22:12:14Z |
